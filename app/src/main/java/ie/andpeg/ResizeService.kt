package ie.andpeg

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.provider.MediaStore
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * The current resize, if any. The service below updates [state] and the screen
 * (MainActivity.kt) just draws whatever it says.
 */
object ResizeJob {
    sealed interface State {
        data object Idle : State
        data class Running(val progress: Float) : State      // 0..1
        data class Done(val uri: Uri, val name: String, val sizeBytes: Long) : State
        data class Failed(val message: String) : State
    }

    var state by mutableStateOf<State>(State.Idle)

    @Volatile var cancelled = false
    @Volatile var timedOut = false
    @Volatile var process: Process? = null
    lateinit var video: VideoInfo
    lateinit var plan: ResizePlan

    fun start(context: Context, video: VideoInfo, plan: ResizePlan) {
        if (state is State.Running) return
        this.video = video
        this.plan = plan
        cancelled = false
        timedOut = false
        process = null
        state = State.Running(0f)
        ContextCompat.startForegroundService(context, Intent(context, ResizeService::class.java))
    }

    fun cancel() {
        cancelled = true
        process?.destroy()
    }
}

/**
 * Does the resizing. It's a "foreground service" (the kind with a notification)
 * because Android stops ordinary apps from working once you leave them or the
 * screen goes off.
 */
class ResizeService : Service() {

    private companion object {
        const val TAG = "Andpeg"
        const val CHANNEL = "resize"
        const val NOTIFICATION_RUNNING = 1
        const val NOTIFICATION_FINISHED = 2
        const val MAX_ATTEMPTS = 3
    }

    private class Cancelled : Exception()

    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var lastPercent = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Resizing", NotificationManager.IMPORTANCE_LOW)
        )
        notifications.cancel(NOTIFICATION_FINISHED)
        startForeground(
            NOTIFICATION_RUNNING, runningNotification(0),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        thread(name = "resize") { work() }
        return START_NOT_STICKY
    }

    /**
     * Android 15+ only allows about 6 hours of this a day, unless the app is
     * opened again. We have a few seconds to stop, or Android crashes the app.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        ResizeJob.timedOut = true
        ResizeJob.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun work() {
        // Keeps the processor going with the screen off.
        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Andpeg:resize")
        wakeLock.acquire(6 * 60 * 60 * 1000L)
        val workDir = File(cacheDir, "work")
        val result = try {
            workDir.deleteRecursively()
            workDir.mkdirs()
            val output = File(workDir, "output.mp4")
            resize(ResizeJob.video, ResizeJob.plan, workDir, output)
            save(output, ResizePlan.outputName(ResizeJob.video.name))
        } catch (e: Exception) {
            if (ResizeJob.timedOut) {
                ResizeJob.State.Failed(
                    "It took too long, so Android stopped it. Try a shorter clip or a lower resolution."
                )
            } else if (e is Cancelled || ResizeJob.cancelled) {
                ResizeJob.State.Idle
            } else {
                Log.w(TAG, "Resize failed", e)
                ResizeJob.State.Failed(e.message ?: e.toString())
            }
        } finally {
            workDir.deleteRecursively()
            wakeLock.release()
        }

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (!MainActivity.isOnScreen) notifyFinished(result)
        stopSelf()
        ResizeJob.state = result
    }

    private fun resize(video: VideoInfo, plan: ResizePlan, workDir: File, output: File) {
        val passLog = File(workDir, "pass").path
        val limit = plan.limitBytes
        val target = plan.targetBytes

        fun ffmpeg(pass: Int?, bitrate: Long?, from: Float, to: Float) {
            if (ResizeJob.cancelled) throw Cancelled()
            Ffmpeg.run(
                this, video.uri, plan.ffmpegArgs(pass, bitrate, passLog, output.path),
                onStarted = {
                    ResizeJob.process = it
                    // In case Cancel was tapped just before this.
                    if (ResizeJob.cancelled) it.destroy()
                },
                onProgress = { ms ->
                    val done = (ms.toFloat() / plan.durationMs).coerceIn(0f, 1f)
                    showProgress(from + (to - from) * done)
                }
            )
            if (ResizeJob.cancelled) throw Cancelled()
        }

        if (limit == null || target == null) {
            ffmpeg(pass = null, bitrate = null, from = 0f, to = 1f)
            return
        }

        // Pass 1 is the quicker one, so give it less of the progress bar.
        ffmpeg(pass = 1, bitrate = plan.videoBitrate, from = 0f, to = 0.35f)

        // The safety margin nearly always does the job first time. But staying
        // under the limit is the whole point, so check, and if it's over then
        // squeeze harder and redo pass 2.
        var bitrate = plan.videoBitrate!!
        for (attempt in 1..MAX_ATTEMPTS) {
            ffmpeg(pass = 2, bitrate = bitrate, from = 0.35f, to = 1f)
            Log.i(TAG, "Attempt $attempt: ${output.length()} bytes, limit $limit")
            if (output.length() <= limit) return
            bitrate = (bitrate * 0.9 * target / output.length()).toLong().coerceAtLeast(1000)
        }
        throw IOException(
            "Couldn't get it under the size limit. Try a shorter clip, a lower resolution or shrinking the audio."
        )
    }

    /** Copies the finished video to the phone's Movies/Andpeg folder. */
    private fun save(file: File, name: String): ResizeJob.State.Done {
        val resolver = contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Andpeg")
            put(MediaStore.Video.Media.IS_PENDING, 1)    // hidden until it's complete
        }
        val uri = resolver.insert(
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values
        ) ?: throw IOException("Couldn't save to the Movies folder.")
        try {
            val stream = resolver.openOutputStream(uri)
                ?: throw IOException("Couldn't save to the Movies folder.")
            stream.use { to -> file.inputStream().use { from -> from.copyTo(to) } }
            if (ResizeJob.cancelled) throw Cancelled()
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }

        // If the name was taken, Android will have added a number to it.
        val savedName = resolver.query(
            uri, arrayOf(MediaStore.Video.Media.DISPLAY_NAME), null, null, null
        )?.use { if (it.moveToFirst()) it.getString(0) else null } ?: name
        return ResizeJob.State.Done(uri, savedName, file.length())
    }

    // --- Notifications ---

    private fun showProgress(progress: Float) {
        ResizeJob.state = ResizeJob.State.Running(progress)
        val percent = (progress * 100).toInt()
        if (percent != lastPercent) {
            lastPercent = percent
            notifications.notify(NOTIFICATION_RUNNING, runningNotification(percent))
        }
    }

    private fun runningNotification(percent: Int): Notification =
        notification("Resizing video", "$percent%")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .build()

    /** Tell the user how it went, if they've gone off to do something else. */
    private fun notifyFinished(result: ResizeJob.State) {
        val (title, text) = when (result) {
            is ResizeJob.State.Done -> "Video resized" to result.name
            is ResizeJob.State.Failed -> "Resizing failed" to result.message
            else -> return
        }
        notifications.notify(
            NOTIFICATION_FINISHED, notification(title, text).setAutoCancel(true).build()
        )
    }

    private fun notification(title: String, text: String) =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                )
            )
}
