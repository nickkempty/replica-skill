package app.relay.photodrop

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Must match CATEGORIES in relay/windows/core/src/lib.rs. */
val CATEGORIES = listOf("งาน", "ใบเสร็จ", "ไวท์บอร์ด", "ส่วนตัว", "ภาพหน้าจอ")
const val SCREENSHOT_CATEGORY = "ภาพหน้าจอ"

enum class Kind { IMAGE, VIDEO, AUDIO, PDF, OTHER }

fun kindOf(mime: String?, name: String): Kind {
    val m = mime.orEmpty()
    val ext = name.substringAfterLast('.', "").lowercase()
    return when {
        m.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "tif", "tiff", "avif", "ico") -> Kind.IMAGE
        m.startsWith("video/") || ext in setOf("mp4", "mov", "m4v", "mkv", "webm", "avi", "3gp", "wmv", "flv", "mpg", "mpeg", "ts", "mts") -> Kind.VIDEO
        m.startsWith("audio/") || ext in setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr", "wma", "aiff") -> Kind.AUDIO
        m == "application/pdf" || ext == "pdf" -> Kind.PDF
        else -> Kind.OTHER
    }
}

/** A paired PC. `id` is derived from its token so re-pairing the same PC updates it. */
data class Pc(val id: String, val name: String, val hosts: List<String>, val port: Int, val token: String) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("hosts", JSONArray(hosts)).put("port", port).put("token", token)

    companion object {
        fun fromJson(o: JSONObject) = Pc(
            id = o.getString("id"),
            name = o.optString("name").ifBlank { "PC" },
            hosts = o.optJSONArray("hosts")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
            port = o.optInt("port", 47800),
            token = o.getString("token"),
        )
    }
}

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("relay", Context.MODE_PRIVATE)

    init {
        // v1.x stored a single PC in flat keys.
        if (!sp.contains("pcs") && sp.getString("token", "").orEmpty().isNotEmpty()) {
            val token = sp.getString("token", "")!!
            val pc = Pc(
                id = token.take(12),
                name = sp.getString("pcName", "").orEmpty().ifBlank { "PC ที่ทำงาน" },
                hosts = sp.getString("hosts", "").orEmpty().split(',').filter { it.isNotBlank() },
                port = sp.getInt("port", 47800),
                token = token,
            )
            sp.edit().putString("pcs", JSONArray(listOf(pc.toJson())).toString()).putString("selectedPc", pc.id).apply()
        }
    }

    var pcs: List<Pc>
        get() = runCatching {
            val a = JSONArray(sp.getString("pcs", "[]"))
            (0 until a.length()).map { Pc.fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        set(v) = sp.edit().putString("pcs", JSONArray(v.map { it.toJson() }).toString()).apply()

    var selectedPcId: String
        get() = sp.getString("selectedPc", "").orEmpty()
        set(v) = sp.edit().putString("selectedPc", v).apply()

    val selectedPc: Pc? get() = pcs.let { all -> all.firstOrNull { it.id == selectedPcId } ?: all.firstOrNull() }
    fun pc(id: String?): Pc? = pcs.firstOrNull { it.id == id } ?: selectedPc
    val isPaired: Boolean get() = pcs.isNotEmpty()

    fun upsert(pc: Pc) {
        pcs = pcs.filterNot { it.id == pc.id } + pc
    }

    fun remove(id: String) {
        pcs = pcs.filterNot { it.id == id }
        if (selectedPcId == id) selectedPcId = pcs.firstOrNull()?.id.orEmpty()
    }

    var lastCategory: String
        get() = sp.getString("lastCategory", CATEGORIES.first()).orEmpty().takeIf { it in CATEGORIES } ?: CATEGORIES.first()
        set(v) = sp.edit().putString("lastCategory", v).apply()
    var autoScreenshots: Boolean
        get() = sp.getBoolean("autoScreenshots", false)
        set(v) = sp.edit().putBoolean("autoScreenshots", v).apply()
    var lastScreenshotId: Long
        get() = sp.getLong("lastScreenshotId", 0L)
        set(v) = sp.edit().putLong("lastScreenshotId", v).apply()

    /** Accepts the link the PC shows: relay://pair?h=ip1,ip2&p=47800&t=token&n=name. Returns the PC. */
    fun applyPairing(link: String): Pc? {
        val uri = runCatching { Uri.parse(link.trim()) }.getOrNull() ?: return null
        if (uri.scheme != "relay" || uri.host != "pair") return null
        val h = uri.getQueryParameter("h")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val t = uri.getQueryParameter("t").orEmpty()
        if (h.isEmpty() || t.length < 16) return null
        val pc = Pc(
            id = t.take(12),
            name = uri.getQueryParameter("n").orEmpty().ifBlank { "PC" },
            hosts = h,
            port = uri.getQueryParameter("p")?.toIntOrNull() ?: 47800,
            token = t,
        )
        upsert(pc)
        selectedPcId = pc.id
        return pc
    }
}

/** Tailscale hands out addresses from 100.64.0.0/10. */
fun isTailscale(host: String): Boolean {
    val p = host.split('.').mapNotNull { it.toIntOrNull() }
    return p.size == 4 && p[0] == 100 && p[1] in 64..127
}

/** This phone's Tailscale address while the Tailscale app is connected (its VPN is up). */
fun phoneTailscaleIp(): String? = runCatching {
    java.net.NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<java.net.Inet4Address>()
        .mapNotNull { it.hostAddress }
        .firstOrNull { isTailscale(it) }
}.getOrNull()

data class HostCheck(val host: String, val ok: Boolean, val ms: Long) {
    val tailscale get() = isTailscale(host)
}

/** What the connection test found, in plain words. */
data class Diagnosis(val ok: Boolean, val anywhere: Boolean, val title: String, val advice: String, val checks: List<HostCheck>, val phoneIp: String?)

fun diagnose(checks: List<HostCheck>, phoneIp: String?): Diagnosis {
    val ts = checks.filter { it.tailscale }
    val lan = checks.filterNot { it.tailscale }
    return when {
        ts.any { it.ok } -> Diagnosis(true, true, "พร้อมส่งจากทุกที่", "เชื่อมต่อผ่าน Tailscale ได้ ใช้เน็ตมือถือหรือ Wi‑Fi ไหนก็ส่งได้", checks, phoneIp)
        ts.isEmpty() -> Diagnosis(
            lan.any { it.ok }, false, "ยังไม่มีที่อยู่ Tailscale ของ PC",
            "ติดตั้งและล็อกอิน Tailscale บน PC ให้ครบตามรายการในหน้าจับคู่ของ YeetFlip บน PC แล้วสแกน QR ใหม่ (หรือต่อ Wi‑Fi เดียวกันหนึ่งครั้ง แอปจะจำที่อยู่ Tailscale ให้เอง)",
            checks, phoneIp,
        )
        phoneIp == null -> Diagnosis(
            lan.any { it.ok }, false, "Tailscale บนโทรศัพท์ยังไม่ได้เปิด",
            "เปิดแอป Tailscale บนโทรศัพท์ ล็อกอินบัญชีเดียวกับ PC แล้วกดให้ขึ้น Connected จากนั้นกดทดสอบอีกครั้ง",
            checks, phoneIp,
        )
        lan.any { it.ok } -> Diagnosis(
            true, false, "Firewall บน PC บล็อกการเชื่อมต่อผ่าน Tailscale",
            "บน PC เปิด YeetFlip › กดการ์ดอุปกรณ์มุมล่างซ้าย › กด “อนุญาตใน Firewall” แล้วกด “ใช่”",
            checks, phoneIp,
        )
        else -> Diagnosis(
            false, false, "ติดต่อ PC ไม่ได้",
            "ตรวจว่า PC เปิดอยู่ YeetFlip ทำงานอยู่ (ไอคอนข้างนาฬิกา) และ Tailscale บน PC ขึ้น Connected ถ้ายังไม่ได้ ให้กด “อนุญาตใน Firewall” ในหน้าจับคู่บน PC",
            checks, phoneIp,
        )
    }
}

/** File metadata the app needs before sending or converting. */
data class Item(val uri: Uri, val name: String, val mime: String, val size: Long, val kind: Kind)

/** Streams a content or file Uri as an HTTP body without loading it into memory. */
class UriBody(private val ctx: Context, private val uri: Uri, private val type: String, private val length: Long) : RequestBody() {
    override fun contentType(): MediaType? = type.toMediaTypeOrNull()
    override fun contentLength(): Long = length
    override fun writeTo(sink: BufferedSink) {
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("อ่านไฟล์ไม่ได้")
        input.source().use { sink.writeAll(it) }
    }
}

class PcClient(private val prefs: Prefs, private var pc: Pc) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.MINUTES)
        .build()

    val name: String get() = pc.name

    private fun url(host: String, path: String) =
        HttpUrl.Builder().scheme("http").host(host).port(pc.port).addPathSegments(path)

    /** Returns the first address that answers (Tailscale first, then Wi-Fi), or null. Blocking. */
    fun ping(): String? {
        for (host in pc.hosts) {
            try {
                val req = Request.Builder().url(url(host, "api/ping").build()).header("Authorization", "Bearer ${pc.token}").build()
                http.newCall(req).execute().use { r ->
                    if (r.isSuccessful) {
                        runCatching { learn(JSONObject(r.body!!.string()), host) }
                        return host
                    }
                }
            } catch (_: IOException) {
            }
        }
        return null
    }

    /** Tries every saved address on its own and times it. Blocking. */
    fun checkAll(): List<HostCheck> = pc.hosts.map { host ->
        val t0 = System.currentTimeMillis()
        val ok = try {
            val req = Request.Builder().url(url(host, "api/ping").build()).header("Authorization", "Bearer ${pc.token}").build()
            http.newCall(req).execute().use { r ->
                if (r.isSuccessful) runCatching { learn(JSONObject(r.body!!.string()), host) }
                r.isSuccessful
            }
        } catch (_: IOException) {
            false
        }
        HostCheck(host, ok, System.currentTimeMillis() - t0)
    }

    /** Keeps this PC's saved name and addresses current (Tailscale first). */
    private fun learn(info: JSONObject, reached: String) {
        val name = info.optString("name").ifBlank { pc.name }
        val arr = info.optJSONArray("hosts")
        val fromPc = if (arr == null) emptyList() else (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        val merged = (fromPc + reached + pc.hosts).distinct().sortedBy { if (isTailscale(it)) 0 else 1 }.take(8)
        val updated = pc.copy(name = name, hosts = merged)
        if (updated != pc) {
            pc = updated
            prefs.upsert(updated)
        }
    }

    /** Blocking. Throws IOException on any failure. */
    fun upload(ctx: Context, host: String, item: Item, category: String) {
        val u = url(host, "api/upload").addQueryParameter("category", category).addQueryParameter("name", item.name).build()
        val req = Request.Builder().url(u).header("Authorization", "Bearer ${pc.token}")
            .post(UriBody(ctx, item.uri, item.mime, item.size)).build()
        http.newCall(req).execute().use { r -> if (!r.isSuccessful) throw IOException("PC ตอบกลับ ${r.code}") }
    }

    /** Sends a file to the PC to convert and saves the result into [outDir]. Blocking. */
    fun convert(ctx: Context, host: String, item: Item, target: String, outDir: File): File {
        val u = url(host, "api/convert").addQueryParameter("target", target).addQueryParameter("name", item.name).build()
        val req = Request.Builder().url(u).header("Authorization", "Bearer ${pc.token}")
            .post(UriBody(ctx, item.uri, item.mime, item.size)).build()
        val slow = http.newBuilder().readTimeout(30, TimeUnit.MINUTES).build()
        slow.newCall(req).execute().use { r ->
            if (!r.isSuccessful) {
                val msg = runCatching { JSONObject(r.body!!.string()).optString("error") }.getOrNull()
                throw IOException(msg?.ifBlank { null } ?: "PC แปลงไม่สำเร็จ (${r.code})")
            }
            val name = r.header("X-Relay-Name")?.let { URLDecoder.decode(it, "UTF-8") }
                ?: (item.name.substringBeforeLast('.') + "." + target)
            val out = File(outDir, "${UUID.randomUUID()}__${Media.safe(name)}")
            r.body!!.byteStream().use { input -> out.outputStream().use { input.copyTo(it) } }
            return out
        }
    }
}

object Media {
    private val files: Uri = MediaStore.Files.getContentUri("external")

    data class Entry(val uri: Uri, val kind: Kind, val durationMs: Long)

    /** Recent photos and videos, newest first. */
    fun recent(ctx: Context, limit: Int = 600): List<Entry> {
        val out = ArrayList<Entry>()
        val cols = arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.Video.VideoColumns.DURATION)
        val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val args = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
        ctx.contentResolver.query(files, cols, sel, args, "${MediaStore.Files.FileColumns.DATE_ADDED} DESC")?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val type = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val dur = c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
            while (c.moveToNext() && out.size < limit) {
                val isVideo = c.getInt(type) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                out += Entry(
                    ContentUris.withAppendedId(base, c.getLong(id)),
                    if (isVideo) Kind.VIDEO else Kind.IMAGE,
                    if (isVideo && dur >= 0) c.getLong(dur) else 0L,
                )
            }
        }
        return out
    }

    fun maxId(ctx: Context): Long {
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID), null, null,
            "${MediaStore.Images.Media._ID} DESC"
        )?.use { c -> if (c.moveToFirst()) return c.getLong(0) }
        return 0L
    }

    /** Screenshots added after [afterId], oldest first, as (id, uri). */
    fun screenshotsAfter(ctx: Context, afterId: Long): List<Pair<Long, Uri>> {
        val out = ArrayList<Pair<Long, Uri>>()
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        ctx.contentResolver.query(
            images, arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media._ID} > ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
            arrayOf(afterId.toString(), "%Screenshots%"),
            "${MediaStore.Images.Media._ID} ASC"
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out += id to ContentUris.withAppendedId(images, id)
            }
        }
        return out
    }

    fun safe(name: String): String = name.replace(Regex("[/\\\\:*?\"<>|]"), "_").ifBlank { "file" }

    /** Name, type and size of any content or file Uri. */
    fun describe(ctx: Context, uri: Uri): Item {
        val cr = ctx.contentResolver
        var name: String? = null
        var size = -1L
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val f = File(uri.path!!)
            name = f.name.substringAfter("__")
            size = f.length()
        } else {
            runCatching {
                cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        name = c.getString(0)
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
            }
        }
        val n = name ?: "file_${System.currentTimeMillis()}"
        val mime = (if (uri.scheme == ContentResolver.SCHEME_FILE) null else cr.getType(uri))
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        return Item(uri, n, mime, size, kindOf(mime, n))
    }

    /** Shared or picked items are only readable while that screen is open, so keep a private copy. */
    fun copyToCache(ctx: Context, uris: List<Uri>): List<Uri> {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        return uris.mapNotNull { u ->
            runCatching {
                val name = safe(describe(ctx, u).name)
                val f = File(dir, "${UUID.randomUUID()}__$name")
                ctx.contentResolver.openInputStream(u)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
                Uri.fromFile(f)
            }.getOrNull()
        }
    }

    /** Puts a converted file where the user will look for it: Pictures, Movies, Music or Download / Relay. */
    fun saveToDevice(ctx: Context, file: File, displayName: String): Uri {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(displayName.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        val (collection, dir) = when (kindOf(mime, displayName)) {
            Kind.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "Pictures/YeetFlip"
            Kind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "Movies/YeetFlip"
            Kind.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "Music/YeetFlip"
            else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to "Download/YeetFlip"
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val cr = ctx.contentResolver
        val uri = cr.insert(collection, values) ?: throw IOException("บันทึก $displayName ไม่ได้")
        cr.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }
}
