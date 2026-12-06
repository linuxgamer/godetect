package dev.godetect.tf2demo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.FileProvider
import java.io.File

/**
 * Records the screen (the 3D player) into an MP4 while a media projection is
 * granted. A foreground service keeps the projection alive when the activity
 * is not in front.
 */
class ClipService : Service() {

    private var recorder: MediaRecorder? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRecording()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                startForegroundNotification()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
                val path = intent.getStringExtra(EXTRA_PATH)
                if (data == null || path.isNullOrBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startRecording(resultCode, data, File(path))
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                getString(R.string.clip_channel),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification: Notification = builder
            .setContentTitle(getString(R.string.clip_recording))
            .setSmallIcon(R.drawable.ic_record)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startRecording(resultCode: Int, data: Intent, target: File) {
        target.parentFile?.mkdirs()
        val metrics = resources.displayMetrics
        // Keep the clip at a size encoders and messengers are happy with.
        val scale = minOf(1f, 1920f / metrics.widthPixels, 1080f / metrics.heightPixels)
        val width = ((metrics.widthPixels * scale).toInt() / 2 * 2).coerceAtLeast(2)
        val height = ((metrics.heightPixels * scale).toInt() / 2 * 2).coerceAtLeast(2)
        @Suppress("DEPRECATION")
        val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            MediaRecorder()
        }
        try {
            mediaRecorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mediaRecorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            mediaRecorder.setVideoSize(width, height)
            mediaRecorder.setVideoFrameRate(60)
            mediaRecorder.setVideoEncodingBitRate(14_000_000)
            mediaRecorder.setOutputFile(target.absolutePath)
            mediaRecorder.prepare()
        } catch (error: Exception) {
            runCatching { mediaRecorder.release() }
            stopSelf()
            return
        }
        recorder = mediaRecorder
        val manager = getSystemService(MediaProjectionManager::class.java) ?: return stopSelf()
        val mediaProjection = manager.getMediaProjection(resultCode, data) ?: return stopSelf()
        mediaProjection.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    stopRecording()
                }
            },
            Handler(Looper.getMainLooper()),
        )
        projection = mediaProjection
        display = mediaProjection.createVirtualDisplay(
            "GoDetectClip",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            mediaRecorder.surface,
            null,
            null,
        )
        try {
            mediaRecorder.start()
            recording = true
            lastFile = target
        } catch (error: Exception) {
            stopRecording()
        }
    }

    private fun stopRecording() {
        recording = false
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { display?.release() }
        display = null
        runCatching { projection?.stop() }
        projection = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private companion object {
        const val CHANNEL = "godetect_clips"
        const val NOTIFICATION_ID = 42
    }
}

const val ACTION_START = "dev.godetect.tf2demo.clip.START"
const val ACTION_STOP = "dev.godetect.tf2demo.clip.STOP"
const val EXTRA_RESULT_CODE = "result_code"
const val EXTRA_DATA = "result_data"
const val EXTRA_PATH = "path"

private var recording = false
private var lastFile: File? = null

object ClipRecorder {
    fun isRecording(): Boolean = recording

    fun lastClip(): File? = lastFile?.takeIf { it.exists() }

    fun start(context: Context, resultCode: Int, data: Intent, target: File) {
        val intent = Intent(context, ClipService::class.java).apply {
            action = ACTION_START
            putExtra(EXTRA_RESULT_CODE, resultCode)
            putExtra(EXTRA_DATA, data)
            putExtra(EXTRA_PATH, target.absolutePath)
        }
        context.startForegroundService(intent)
    }

    fun stop(context: Context) {
        context.startService(
            Intent(context, ClipService::class.java).apply { action = ACTION_STOP }
        )
    }

    fun share(context: Context, file: File) {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(share, context.getString(R.string.clip_share))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }


}
