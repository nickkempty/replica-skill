package app.relay.photodrop

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Must match CATEGORIES in relay/windows/core/src/lib.rs. */
val CATEGORIES = listOf("งาน", "ใบเสร็จ", "ไวท์บอร์ด", "ส่วนตัว", "ภาพหน้าจอ")
const val SCREENSHOT_CATEGORY = "ภาพหน้าจอ"

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("relay", Context.MODE_PRIVATE)

    var hosts: List<String>
        get() = sp.getString("hosts", "").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("hosts", v.joinToString(",")).apply()
    var port: Int
        get() = sp.getInt("port", 47800)
        set(v) = sp.edit().putInt("port", v).apply()
    var token: String
        get() = sp.getString("token", "").orEmpty()
        set(v) = sp.edit().putString("token", v).apply()
    var pcName: String
        get() = sp.getString("pcName", "").orEmpty().ifBlank { "PC ที่ทำงาน" }
        set(v) = sp.edit().putString("pcName", v).apply()
    var lastCategory: String
        get() = sp.getString("lastCategory", CATEGORIES.first()).orEmpty().takeIf { it in CATEGORIES } ?: CATEGORIES.first()
        set(v) = sp.edit().putString("lastCategory", v).apply()
    var autoScreenshots: Boolean
        get() = sp.getBoolean("autoScreenshots", false)
        set(v) = sp.edit().putBoolean("autoScreenshots", v).apply()
    var lastScreenshotId: Long
        get() = sp.getLong("lastScreenshotId", 0L)
        set(v) = sp.edit().putLong("lastScreenshotId", v).apply()

    val isPaired: Boolean get() = hosts.isNotEmpty() && token.isNotEmpty()

    /** Accepts the link the PC shows: relay://pair?h=ip1,ip2&p=47800&t=token&n=name */
    fun applyPairing(link: String): Boolean {
        val uri = runCatching { Uri.parse(link.trim()) }.getOrNull() ?: return false
        if (uri.scheme != "relay" || uri.host != "pair") return false
        val h = uri.getQueryParameter("h")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val t = uri.getQueryParameter("t").orEmpty()
        if (h.isEmpty() || t.length < 16) return false
        hosts = h
        token = t
        port = uri.getQueryParameter("p")?.toIntOrNull() ?: 47800
        pcName = uri.getQueryParameter("n").orEmpty()
        return true
    }

    fun clearPairing() {
        sp.edit().remove("hosts").remove("token").remove("pcName").apply()
    }
}

/** Tailscale hands out addresses from 100.64.0.0/10. */
fun isTailscale(host: String): Boolean {
    val p = host.split('.').mapNotNull { it.toIntOrNull() }
    return p.size == 4 && p[0] == 100 && p[1] in 64..127
}

data class Payload(val name: String, val mime: String, val bytes: ByteArray)

class PcClient(private val prefs: Prefs) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.MINUTES)
        .build()

    private fun url(host: String, path: String) =
        HttpUrl.Builder().scheme("http").host(host).port(prefs.port).addPathSegments(path)

    /** Returns the first address that answers (Tailscale first, then Wi-Fi), or null. Blocking. */
    fun ping(): String? {
        for (host in prefs.hosts) {
            try {
                val req = Request.Builder().url(url(host, "api/ping").build())
                    .header("Authorization", "Bearer ${prefs.token}").build()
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

    /**
     * Keeps the saved addresses current: the PC reports its addresses (Tailscale first),
     * so a phone paired on Wi-Fi alone starts working over Tailscale after one Wi-Fi contact.
     */
    private fun learn(info: JSONObject, reached: String) {
        info.optString("name").takeIf { it.isNotBlank() }?.let { prefs.pcName = it }
        val arr = info.optJSONArray("hosts") ?: return
        val fromPc = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        if (fromPc.isEmpty()) return
        val merged = (fromPc + reached + prefs.hosts).distinct()
            .sortedBy { if (isTailscale(it)) 0 else 1 }
            .take(8)
        if (merged != prefs.hosts) prefs.hosts = merged
    }

    /** Blocking. Throws IOException on any failure. */
    fun upload(host: String, p: Payload, category: String) {
        val u = url(host, "api/upload")
            .addQueryParameter("category", category)
            .addQueryParameter("name", p.name)
            .build()
        val req = Request.Builder().url(u)
            .header("Authorization", "Bearer ${prefs.token}")
            .post(p.bytes.toRequestBody(p.mime.toMediaTypeOrNull()))
            .build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("PC ตอบกลับ ${r.code}")
        }
    }
}

object Media {
    private val images: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    fun recent(ctx: Context, limit: Int = 300): List<Uri> {
        val out = ArrayList<Uri>()
        ctx.contentResolver.query(
            images, arrayOf(MediaStore.Images.Media._ID), null, null,
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            while (c.moveToNext() && out.size < limit) out += ContentUris.withAppendedId(images, c.getLong(id))
        }
        return out
    }

    fun maxId(ctx: Context): Long {
        ctx.contentResolver.query(
            images, arrayOf(MediaStore.Images.Media._ID), null, null,
            "${MediaStore.Images.Media._ID} DESC"
        )?.use { c -> if (c.moveToFirst()) return c.getLong(0) }
        return 0L
    }

    /** Screenshots added after [afterId], oldest first, as (id, uri). */
    fun screenshotsAfter(ctx: Context, afterId: Long): List<Pair<Long, Uri>> {
        val out = ArrayList<Pair<Long, Uri>>()
        ctx.contentResolver.query(
            images,
            arrayOf(MediaStore.Images.Media._ID),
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

    fun displayName(cr: ContentResolver, uri: Uri): String? {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return File(uri.path ?: return null).name.substringAfter("__")
        return runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun mimeOf(cr: ContentResolver, uri: Uri, name: String): String =
        (if (uri.scheme == ContentResolver.SCHEME_FILE) null else cr.getType(uri))
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "image/jpeg"

    /** Reads a photo for upload. HEIC/HEIF is converted to JPEG so Windows can show and copy it. */
    fun read(ctx: Context, uri: Uri): Payload {
        val cr = ctx.contentResolver
        val name = displayName(cr, uri) ?: "photo_${System.currentTimeMillis()}.jpg"
        val mime = mimeOf(cr, uri, name)
        val heif = mime.contains("heic") || mime.contains("heif") ||
            name.endsWith(".heic", true) || name.endsWith(".heif", true)
        if (heif) {
            val src = if (uri.scheme == ContentResolver.SCHEME_FILE) ImageDecoder.createSource(File(uri.path!!))
            else ImageDecoder.createSource(cr, uri)
            val bmp = ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
            bmp.recycle()
            return Payload(name.substringBeforeLast('.') + ".jpg", "image/jpeg", out.toByteArray())
        }
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("อ่านรูปไม่ได้")
        return Payload(name, mime, bytes)
    }

    /** Shared items are only readable while the share screen is open, so keep a private copy. */
    fun copyToCache(ctx: Context, uris: List<Uri>): List<Uri> {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        return uris.mapNotNull { u ->
            runCatching {
                val name = (displayName(ctx.contentResolver, u) ?: "photo.jpg").replace(Regex("[/\\\\]"), "_")
                val f = File(dir, "${UUID.randomUUID()}__$name")
                ctx.contentResolver.openInputStream(u)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
                Uri.fromFile(f)
            }.getOrNull()
        }
    }
}
