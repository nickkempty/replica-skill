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

object Uploads {
    const val KEY_URIS = "uris"
    const val KEY_CATEGORY = "category"
    const val P_DONE = "done"
    const val P_TOTAL = "total"
    const val TAG = "relay-upload"

    /** Queues the photos for sending; returns the id of the first batch so the UI can follow it. */
    fun enqueue(ctx: Context, uris: List<Uri>, category: String): UUID? {
        var first: UUID? = null
        uris.chunked(50).forEach { batch ->
            val req = OneTimeWorkRequestBuilder<UploadWorker>()
                .setInputData(
                    workDataOf(
                        KEY_URIS to batch.map { it.toString() }.toTypedArray(),
                        KEY_CATEGORY to category
                    )
                )
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
                .addTag(TAG)
                .build()
            WorkManager.getInstance(ctx).enqueue(req)
            if (first == null) first = req.id
        }
        return first
    }
}

class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val uris = inputData.getStringArray(Uploads.KEY_URIS)?.map(Uri::parse).orEmpty()
        if (uris.isEmpty()) return Result.success()
        val category = inputData.getString(Uploads.KEY_CATEGORY) ?: CATEGORIES.first()
        val prefs = Prefs(ctx)
        val client = PcClient(prefs)
        val giveUp = runAttemptCount >= 6

        try {
            val host = withContext(Dispatchers.IO) { client.ping() }
            if (host == null) {
                return if (giveUp) {
                    Notifier.failed(ctx, id, "ติดต่อ ${prefs.pcName} ไม่ได้ ตรวจว่า Relay และ Tailscale บน PC เปิดอยู่")
                    cleanup(uris)
                    Result.failure()
                } else {
                    Notifier.waiting(ctx, id, uris.size, prefs.pcName)
                    Result.retry()
                }
            }
            for ((i, uri) in uris.withIndex()) {
                Notifier.progress(ctx, id, i, uris.size, prefs.pcName)
                setProgress(workDataOf(Uploads.P_DONE to i, Uploads.P_TOTAL to uris.size))
                withContext(Dispatchers.IO) {
                    val payload = Media.read(ctx, uri)
                    client.upload(host, payload, category)
                }
            }
            setProgress(workDataOf(Uploads.P_DONE to uris.size, Uploads.P_TOTAL to uris.size))
            Notifier.done(ctx, id, uris.size, category, prefs.pcName)
            cleanup(uris)
            return Result.success()
        } catch (e: CancellationException) {
            Notifier.clear(ctx, id)
            cleanup(uris)
            throw e
        } catch (e: IOException) {
            // The PC dedupes identical files, so retrying the whole batch is safe.
            return if (giveUp) {
                Notifier.failed(ctx, id, e.message ?: "ส่งไม่สำเร็จ")
                cleanup(uris)
                Result.failure()
            } else {
                Notifier.waiting(ctx, id, uris.size, prefs.pcName)
                Result.retry()
            }
        } catch (e: Exception) {
            Notifier.failed(ctx, id, e.message ?: "ส่งไม่สำเร็จ")
            cleanup(uris)
            return Result.failure()
        }
    }

    private fun cleanup(uris: List<Uri>) {
        uris.filter { it.scheme == ContentResolver.SCHEME_FILE }.forEach { u -> u.path?.let { File(it).delete() } }
    }
}

/**
 * Wakes when the photo library changes (no background service needed), sends new
 * screenshots to the PC, then re-arms itself.
 */
class ScreenshotWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val prefs = Prefs(ctx)
        if (!prefs.autoScreenshots || !prefs.isPaired) return Result.success()
        val fresh = withContext(Dispatchers.IO) { Media.screenshotsAfter(ctx, prefs.lastScreenshotId) }
        if (fresh.isNotEmpty()) {
            prefs.lastScreenshotId = fresh.maxOf { it.first }
            Uploads.enqueue(ctx, fresh.map { it.second }, SCREENSHOT_CATEGORY)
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
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "การส่งรูป", NotificationManager.IMPORTANCE_LOW)
            )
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

    fun progress(ctx: Context, workId: UUID, done: Int, total: Int, pc: String) {
        val cancel = WorkManager.getInstance(ctx).createCancelPendingIntent(workId)
        post(
            ctx, workId, builder(ctx)
                .setContentTitle("กำลังส่ง ${done + 1}/$total รูปไป $pc")
                .setProgress(total, done, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, "ยกเลิกการส่ง", cancel)
        )
    }

    fun waiting(ctx: Context, workId: UUID, total: Int, pc: String) {
        val cancel = WorkManager.getInstance(ctx).createCancelPendingIntent(workId)
        post(
            ctx, workId, builder(ctx)
                .setContentTitle("รอ $pc ออนไลน์")
                .setContentText("$total รูปจะส่งอัตโนมัติเมื่อเชื่อมต่อได้")
                .setOnlyAlertOnce(true)
                .addAction(0, "ยกเลิกการส่ง", cancel)
        )
    }

    fun done(ctx: Context, workId: UUID, sent: Int, category: String, pc: String) {
        post(
            ctx, workId, builder(ctx)
                .setContentTitle("ส่งแล้ว $sent รูป")
                .setContentText("ถึง $pc · หมวด $category")
                .setAutoCancel(true)
                .setTimeoutAfter(8000)
        )
    }

    fun failed(ctx: Context, workId: UUID, msg: String) {
        post(ctx, workId, builder(ctx).setContentTitle("ส่งไม่สำเร็จ").setContentText(msg).setAutoCancel(true))
    }

    fun clear(ctx: Context, workId: UUID) {
        NotificationManagerCompat.from(ctx).cancel(workId.hashCode())
    }
}

/** Puts "PC ที่ทำงาน" in the top row of Android's share sheet, like Quick Share. */
object ShareShortcut {
    private const val CATEGORY = "app.relay.photodrop.category.SHARE_TARGET"

    fun publish(ctx: Context, prefs: Prefs) {
        val label = prefs.pcName
        val shortcut = ShortcutInfoCompat.Builder(ctx, "pc")
            .setShortLabel(label)
            .setLongLabel("ส่งไป $label")
            .setIcon(IconCompat.createWithResource(ctx, R.mipmap.ic_launcher))
            .setIntent(Intent(ctx, ShareActivity::class.java).setAction(Intent.ACTION_SEND))
            .setLongLived(true)
            .setCategories(setOf(CATEGORY))
            .build()
        ShortcutManagerCompat.pushDynamicShortcut(ctx, shortcut)
    }

    fun remove(ctx: Context) = ShortcutManagerCompat.removeAllDynamicShortcuts(ctx)
}
