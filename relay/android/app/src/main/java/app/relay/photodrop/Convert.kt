package app.relay.photodrop

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import java.util.UUID

/** One slice of the conversion wheel. Ids match relay/windows/core/src/convert.rs. */
data class Target(val id: String, val label: String, val sub: String, val ext: String)

object Targets {
    private fun t(id: String, label: String, ext: String = id, sub: String = "") = Target(id, label, sub, ext)

    // Clockwise from the top, as on the PC.
    private val IMAGE = listOf(t("png", "PNG"), t("jpg", "JPG"), t("webp", "WEBP"), t("pdf", "PDF"), t("tiff", "TIFF"), t("bmp", "BMP"), t("ico", "ICO"), t("jpg70", "JPG", "jpg", "70%"))
    private val PDF = listOf(t("jpg", "JPG"), t("png", "PNG"), t("webp", "WEBP"), t("jpg70", "JPG", "jpg", "70%"))
    private val VIDEO = listOf(t("mp4", "MP4"), t("mp4_720", "MP4", "mp4", "720p"), t("webm", "WEBM"), t("mov", "MOV"), t("gif", "GIF"), t("mp3", "MP3"), t("mkv", "MKV"), t("avi", "AVI"))
    private val AUDIO = listOf(t("mp3", "MP3"), t("m4a", "M4A"), t("wav", "WAV"), t("ogg", "OGG"), t("flac", "FLAC"), t("opus", "OPUS"))

    /** Slices for this kind, leaving out the format the file already has. */
    fun forItem(kind: Kind, name: String): List<Target> {
        val src = name.substringAfterLast('.', "").lowercase().let { if (it == "jpeg") "jpg" else if (it == "tif") "tiff" else it }
        val list = when (kind) {
            Kind.IMAGE -> IMAGE
            Kind.PDF -> PDF
            Kind.VIDEO -> VIDEO
            Kind.AUDIO -> AUDIO
            Kind.OTHER -> emptyList()
        }
        return list.filterNot { it.sub.isEmpty() && it.ext == src }
    }

    /** Conversions the phone can do by itself, offline. Everything else goes through a PC. */
    fun isLocal(kind: Kind, id: String) = when (kind) {
        Kind.IMAGE -> id in setOf("png", "jpg", "webp", "pdf", "jpg70")
        Kind.PDF -> id in setOf("jpg", "png", "webp", "jpg70")
        else -> false
    }
}

/** A finished conversion waiting to be saved: a temp file plus the name the user sees. */
data class Output(val file: File, val name: String)

object LocalConvert {
    private fun out(dir: File, name: String) = File(dir, "${UUID.randomUUID()}__${Media.safe(name)}")

    private fun decode(ctx: Context, uri: Uri, maxSide: Int = 8000): Bitmap {
        val src = if (uri.scheme == "file") ImageDecoder.createSource(File(uri.path!!)) else ImageDecoder.createSource(ctx.contentResolver, uri)
        return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val big = maxOf(w, h)
            if (big > maxSide) decoder.setTargetSize(w * maxSide / big, h * maxSide / big)
        }
    }

    private fun writeBitmap(bmp: Bitmap, id: String, file: File) {
        val (format, quality) = when (id) {
            "png" -> Bitmap.CompressFormat.PNG to 100
            "webp" -> (if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP) to 90
            "jpg70" -> Bitmap.CompressFormat.JPEG to 70
            else -> Bitmap.CompressFormat.JPEG to 92
        }
        val toWrite = if (format == Bitmap.CompressFormat.JPEG && bmp.hasAlpha()) onWhite(bmp) else bmp
        file.outputStream().use { if (!toWrite.compress(format, quality, it)) throw IOException("บันทึกไฟล์ไม่ได้") }
        if (toWrite !== bmp) toWrite.recycle()
    }

    private fun onWhite(bmp: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
        return out
    }

    private fun outName(base: String, target: Target): String {
        val stem = base.substringBeforeLast('.')
        val tag = if (target.sub.isNotEmpty()) " " + target.sub.filter { it.isLetterOrDigit() } else ""
        return "$stem$tag.${target.ext}"
    }

    fun convert(ctx: Context, item: Item, target: Target, dir: File, progress: (Float) -> Unit): List<Output> = when (item.kind) {
        Kind.IMAGE -> listOf(image(ctx, item, target, dir))
        Kind.PDF -> pdf(ctx, item, target, dir, progress)
        else -> throw IOException("แปลงบนโทรศัพท์ไม่ได้")
    }

    private fun image(ctx: Context, item: Item, target: Target, dir: File): Output {
        val bmp = decode(ctx, item.uri)
        val name = outName(item.name, target)
        val file = out(dir, name)
        try {
            if (target.id == "pdf") {
                val doc = PdfDocument()
                val pw = (bmp.width * 0.75f).toInt().coerceAtLeast(1)
                val ph = (bmp.height * 0.75f).toInt().coerceAtLeast(1)
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, 1).create())
                page.canvas.drawBitmap(bmp, null, Rect(0, 0, pw, ph), null)
                doc.finishPage(page)
                file.outputStream().use { doc.writeTo(it) }
                doc.close()
            } else {
                writeBitmap(bmp, target.id, file)
            }
        } finally {
            bmp.recycle()
        }
        return Output(file, name)
    }

    private fun pdf(ctx: Context, item: Item, target: Target, dir: File, progress: (Float) -> Unit): List<Output> {
        val pfd = if (item.uri.scheme == "file") ParcelFileDescriptor.open(File(item.uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
        else ctx.contentResolver.openFileDescriptor(item.uri, "r") ?: throw IOException("เปิด PDF ไม่ได้")
        pfd.use { fd ->
            val renderer = try { PdfRenderer(fd) } catch (e: Exception) { throw IOException("เปิด PDF นี้ไม่ได้ (อาจมีรหัสผ่าน)") }
            renderer.use { r ->
                val count = r.pageCount
                return (0 until count).map { i ->
                    r.openPage(i).use { page ->
                        // 200 dpi, longest side capped at 4000 px.
                        var w = page.width * 200 / 72
                        var h = page.height * 200 / 72
                        val big = maxOf(w, h)
                        if (big > 4000) { w = w * 4000 / big; h = h * 4000 / big }
                        val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val stem = item.name.substringBeforeLast('.')
                        val name = outName(if (count == 1) item.name else "$stem p${i + 1}.pdf", target)
                        val file = out(dir, name)
                        writeBitmap(bmp, target.id, file)
                        bmp.recycle()
                        progress((i + 1f) / count)
                        Output(file, name)
                    }
                }
            }
        }
    }

    /** HEIC/HEIF photos become JPEG before sending, so every PC can open and copy them. */
    fun jpegForUpload(ctx: Context, item: Item, dir: File): Item? {
        val heif = item.mime.contains("heic") || item.mime.contains("heif") ||
            item.name.endsWith(".heic", true) || item.name.endsWith(".heif", true)
        if (!heif) return null
        val o = image(ctx, item, Target("jpg", "JPG", "", "jpg"), dir)
        return Item(Uri.fromFile(o.file), o.name, "image/jpeg", o.file.length(), Kind.IMAGE)
    }
}
