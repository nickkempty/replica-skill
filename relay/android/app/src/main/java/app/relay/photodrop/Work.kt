package app.relay.photodrop

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit

object Jobs {
    const val KEY_URIS = "uris"
    const val KEY_CATEGORY = "category"
    const val KEY_PC = "pc"
    const val KEY_TARGET = "target"
    const val P_DONE = "done"
    const val P_TOTAL = "total"
    const val OUT_SAVED = "saved"
    const val OUT_URIS = "outUris"

    private fun data(uris: List<Uri>, vararg extra: Pair<String, String>) =
        workDataOf(KEY_URIS to uris.map { it.toString() }.toTypedArray(), *extra)

    /** Queues files to send to [pcId]; returns the first batch's id so the UI can follow it. */
    fun send(ctx: Context, uris: List<Uri>, category: String, pcId: String): UUID? {
        var first: UUID? = null
        uris.chunked(50).forEach { batch ->
            val req = OneTimeWorkRequestBuilder<UploadWorker>()
                .setInputData(data(batch, KEY_CATEGORY to category, KEY_PC to pcId))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueue(req)
            if (first == null) first = req.id
        }
        return first
    }

    /** Queues a conversion; results are saved on the phone. [pcId] is used for video and audio. */
    fun convert(ctx: Context, uris: List<Uri>, target: String, pcId: String): UUID? {
        var first: UUID? = null
        uris.chunked(50).forEach { batch ->
            val req = OneTimeWorkRequestBuilder<ConvertWorker>()
                .setInputData(data(batch, KEY_TARGET to target, KEY_PC to pcId))
                .build()
            WorkManager.getInstance(ctx).enqueue(req)
            if (first == null) first = req.id
        }
        return first
    }
}

private fun cleanup(uris: List<Uri>) {
    uris.filter { it.scheme == ContentResolver.SCHEME_FILE }.forEach { u -> u.path?.let { File(it).delete() } }
}

class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val uris = inputData.getStringArray(Jobs.KEY_URIS)?.map(Uri::parse).orEmpty()
        if (uris.isEmpty()) return Result.success()
        val category = inputData.getString(Jobs.KEY_CATEGORY) ?: CATEGORIES.first()
        val prefs = Prefs(ctx)
        val pc = prefs.pc(inputData.getString(Jobs.KEY_PC)) ?: return Result.failure()
        val client = PcClient(prefs, pc)
        val giveUp = runAttemptCount >= 6
        val tmp = File(ctx.cacheDir, "upload").apply { mkdirs() }

        try {
            val host = withContext(Dispatchers.IO) { client.ping() }
            if (host == null) {
                return if (giveUp) {
                    Notifier.failed(ctx, id, "ติดต่อ ${client.name} ไม่ได้ ตรวจว่า YeetFlip และ Tailscale บน PC เปิดอยู่")
                    cleanup(uris)
                    Result.failure()
                } else {
                    Notifier.waiting(ctx, id, uris.size, client.name)
                    Result.retry()
                }
            }
            for ((i, uri) in uris.withIndex()) {
                Notifier.progress(ctx, id, "กำลังส่ง ${i + 1}/${uris.size} ไฟล์ไป ${client.name}", i, uris.size)
                setProgress(workDataOf(Jobs.P_DONE to i, Jobs.P_TOTAL to uris.size))
                withContext(Dispatchers.IO) {
                    val item = Media.describe(ctx, uri)
                    val jpeg = LocalConvert.jpegForUpload(ctx, item, tmp)
                    try {
                        client.upload(ctx, host, jpeg ?: item, category)
                    } finally {
                        jpeg?.uri?.path?.let { File(it).delete() }
                    }
                }
            }
            setProgress(workDataOf(Jobs.P_DONE to uris.size, Jobs.P_TOTAL to uris.size))
            Notifier.done(ctx, id, "ส่งแล้ว ${uris.size} ไฟล์", "ถึง ${client.name} · หมวด $category")
            cleanup(uris)
            return Result.success()
        } catch (e: CancellationException) {
            Notifier.clear(ctx, id)
            cleanup(uris)
            throw e
        } catch (e: IOException) {
            // The PC skips files it already has, so retrying the whole batch is safe.
            return if (giveUp) {
                Notifier.failed(ctx, id, e.message ?: "ส่งไม่สำเร็จ")
                cleanup(uris)
                Result.failure()
            } else {
                Notifier.waiting(ctx, id, uris.size, client.name)
                Result.retry()
            }
        } catch (e: Exception) {
            Notifier.failed(ctx, id, e.message ?: "ส่งไม่สำเร็จ")
            cleanup(uris)
            return Result.failure()
        }
    }
}

/** Converts on the phone when it can (images, PDF); otherwise asks the PC and brings the result back. */
class ConvertWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val uris = inputData.getStringArray(Jobs.KEY_URIS)?.map(Uri::parse).orEmpty()
        val targetId = inputData.getString(Jobs.KEY_TARGET) ?: return Result.failure()
        val prefs = Prefs(ctx)
        val pc = prefs.pc(inputData.getString(Jobs.KEY_PC))
        val dir = File(ctx.cacheDir, "convert").apply { mkdirs() }
        var saved = 0
        val savedUris = ArrayList<Uri>()
        var label = targetId.uppercase()
        var host: String? = null
        val client = pc?.let { PcClient(prefs, it) }

        try {
            for ((i, uri) in uris.withIndex()) {
                val item = withContext(Dispatchers.IO) { Media.describe(ctx, uri) }
                val target = Targets.forItem(item.kind, item.name).firstOrNull { it.id == targetId } ?: continue
                label = target.label + if (target.sub.isNotEmpty()) " " + target.sub else ""
                Notifier.progress(ctx, id, "กำลังแปลง ${item.name} → $label", i, uris.size)
                setProgress(workDataOf(Jobs.P_DONE to i, Jobs.P_TOTAL to uris.size))
                val outputs = withContext(Dispatchers.IO) {
                    if (Targets.isLocal(item.kind, target.id)) {
                        LocalConvert.convert(ctx, item, target, dir) {}
                    } else {
                        val c = client ?: throw IOException("ต้องจับคู่ PC ก่อน วิดีโอและเสียงแปลงผ่าน PC")
                        val h = host ?: c.ping() ?: throw IOException("แปลง ${item.name} ต้องเปิด YeetFlip บน ${c.name}")
                        host = h
                        val f = c.convert(ctx, h, item, target.id, dir)
                        listOf(Output(f, f.name.substringAfter("__")))
                    }
                }
                withContext(Dispatchers.IO) {
                    for (o in outputs) {
                        savedUris += Media.saveToDevice(ctx, o.file, o.name)
                        o.file.delete()
                        saved++
                    }
                }
            }
            if (saved == 0) {
                Notifier.failed(ctx, id, "ไฟล์ที่เลือกแปลงเป็น $label ไม่ได้")
                return Result.failure()
            }
            Notifier.converted(ctx, id, savedUris)
            cleanup(uris)
            return Result.success(
                workDataOf(Jobs.OUT_SAVED to saved, Jobs.OUT_URIS to savedUris.take(60).map { it.toString() }.toTypedArray())
            )
        } catch (e: CancellationException) {
            Notifier.clear(ctx, id)
            throw e
        } catch (e: Exception) {
            Notifier.failed(ctx, id, e.message ?: "แปลงไม่สำเร็จ")
            cleanup(uris)
            return Result.failure()
        } finally {
            dir.listFiles()?.forEach { it.delete() }
        }
    }
}

/**
 * Wakes when the photo library changes (no background service needed), sends new
 * screenshots to the selected PC, then re-arms itself.
 */
class ScreenshotWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val prefs = Prefs(ctx)
        val pc = prefs.selectedPc
        if (!prefs.autoScreenshots || pc == null) return Result.success()
        val fresh = withContext(Dispatchers.IO) { Media.screenshotsAfter(ctx, prefs.lastScreenshotId) }
        if (fresh.isNotEmpty()) {
            prefs.lastScreenshotId = fresh.maxOf { it.first }
            Jobs.send(ctx, fresh.map { it.second }, SCREENSHOT_CATEGORY, pc.id)
        }
        arm(ctx, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }

    companion object {
        private const val NAME = "relay-screenshots"

        fun arm(ctx: Context, policy: ExistingWorkPolicy) {
            val constraints = Constraints.Builder()
                .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
                .setTriggerContentUpdateDelay(Duration.ofSeconds(2))
                .setTriggerContentMaxDelay(Duration.ofSeconds(10))
                .build()
            val req = OneTimeWorkRequestBuilder<ScreenshotWorker>().setConstraints(constraints).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(NAME, policy, req)
        }

        fun enable(ctx: Context) {
            val prefs = Prefs(ctx)
            prefs.lastScreenshotId = Media.maxId(ctx)
            prefs.autoScreenshots = true
            arm(ctx, ExistingWorkPolicy.REPLACE)
        }

        fun disable(ctx: Context) {
            Prefs(ctx).autoScreenshots = false
            WorkManager.getInstance(ctx).cancelUniqueWork(NAME)
        }
    }
}

object Notifier {
    private const val CHANNEL = "transfers"

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "การส่งและแปลงไฟล์", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun builder(ctx: Context) = NotificationCompat.Builder(ctx, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_relay)
        .setColor(ContextCompat.getColor(ctx, R.color.relay_accent))

    @SuppressLint("MissingPermission")
    private fun post(ctx: Context, workId: UUID, b: NotificationCompat.Builder) {
        ensureChannel(ctx)
        val allowed = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (allowed) NotificationManagerCompat.from(ctx).notify(workId.hashCode(), b.build())
    }

    fun progress(ctx: Context, workId: UUID, title: String, done: Int, total: Int) {
        val cancel = WorkManager.getInstance(ctx).createCancelPendingIntent(workId)
        post(
            ctx, workId, builder(ctx).setContentTitle(title).setProgress(total, done, false)
                .setOngoing(true).setOnlyAlertOnce(true).addAction(0, "ยกเลิก", cancel)
        )
    }

    fun waiting(ctx: Context, workId: UUID, total: Int, pc: String) {
        val cancel = WorkManager.getInstance(ctx).createCancelPendingIntent(workId)
        post(
            ctx, workId, builder(ctx).setContentTitle("รอ $pc ออนไลน์")
                .setContentText("$total ไฟล์จะส่งอัตโนมัติเมื่อเชื่อมต่อได้").setOnlyAlertOnce(true).addAction(0, "ยกเลิก", cancel)
        )
    }

    fun done(ctx: Context, workId: UUID, title: String, text: String) {
        post(ctx, workId, builder(ctx).setContentTitle(title).setContentText(text).setAutoCancel(true).setTimeoutAfter(10000))
    }

    /** "แปลงเสร็จ": tap opens the file, with a Share button and where it was saved. */
    fun converted(ctx: Context, workId: UUID, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val first = uris.first()
        val open = android.app.PendingIntent.getActivity(
            ctx, workId.hashCode(), Results.viewIntent(ctx, first),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val share = android.app.PendingIntent.getActivity(
            ctx, workId.hashCode() + 1, Results.shareIntent(ctx, uris),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = "${Results.folderOf(ctx, first)} · แตะเพื่อเปิด"
        post(
            ctx, workId, builder(ctx)
                .setContentTitle(if (uris.size == 1) "แปลงเสร็จแล้ว" else "แปลงเสร็จ ${uris.size} ไฟล์")
                .setContentText(text)
                .setContentIntent(open)
                .addAction(0, "แชร์", share)
                .setAutoCancel(true)
        )
    }

    fun failed(ctx: Context, workId: UUID, msg: String) {
        post(ctx, workId, builder(ctx).setContentTitle("ไม่สำเร็จ").setContentText(msg).setStyle(NotificationCompat.BigTextStyle().bigText(msg)).setAutoCancel(true))
    }

    fun clear(ctx: Context, workId: UUID) {
        NotificationManagerCompat.from(ctx).cancel(workId.hashCode())
    }
}

/** Opening, sharing and describing converted files. */
object Results {
    private fun mime(ctx: Context, uri: Uri) = ctx.contentResolver.getType(uri) ?: "*/*"

    fun viewIntent(ctx: Context, uri: Uri): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime(ctx, uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun shareIntent(ctx: Context, uris: List<Uri>): Intent {
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]).setType(mime(ctx, uris[0]))
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)).setType("*/*")
        }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, "แชร์ไฟล์ที่แปลงแล้ว").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Where the file landed, in the words the Gallery / My Files app uses. */
    fun folderOf(ctx: Context, uri: Uri): String {
        val m = mime(ctx, uri)
        return when {
            m.startsWith("image/") -> "อัลบั้ม YeetFlip ในแกลเลอรี"
            m.startsWith("video/") -> "อัลบั้ม YeetFlip ในแกลเลอรี (Movies/YeetFlip)"
            m.startsWith("audio/") -> "My Files › Music › YeetFlip"
            else -> "My Files › Download › YeetFlip"
        }
    }

    fun open(ctx: Context, uri: Uri): Boolean = try {
        ctx.startActivity(viewIntent(ctx, uri)); true
    } catch (_: android.content.ActivityNotFoundException) {
        false
    }
}

/** Each paired PC appears in the top row of Android's share sheet, like Quick Share. */
object ShareShortcut {
    private const val CATEGORY = "app.relay.photodrop.category.SHARE_TARGET"
    const val EXTRA_PC = "app.relay.photodrop.PC"

    fun sync(ctx: Context, prefs: Prefs) {
        ShortcutManagerCompat.removeAllDynamicShortcuts(ctx)
        prefs.pcs.forEach { pc ->
            val shortcut = ShortcutInfoCompat.Builder(ctx, "pc-${pc.id}")
                .setShortLabel(pc.name)
                .setLongLabel("ส่งไป ${pc.name}")
                .setIcon(IconCompat.createWithResource(ctx, R.mipmap.ic_launcher))
                .setIntent(Intent(ctx, ShareActivity::class.java).setAction(Intent.ACTION_SEND).putExtra(EXTRA_PC, pc.id))
                .setLongLived(true)
                .setCategories(setOf(CATEGORY))
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(ctx, shortcut)
        }
    }
}
