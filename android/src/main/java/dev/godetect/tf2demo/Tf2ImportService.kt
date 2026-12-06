package dev.godetect.tf2demo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException

/**
 * Copies the parts of a TF2 install the 3D player needs (top-level VPKs and
 * tf/maps BSP files) from a SAF tree into app storage. A foreground service keeps
 * the multi-GB copy alive while the user leaves the screen.
 */
class Tf2ImportService : Service() {
    private var worker: Thread? = null
    @Volatile private var cancelled = false
    private var lastNotification = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.assets_channel), NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            cancelled = true
            return START_NOT_STICKY
        }
        val tree = intent?.getStringExtra(EXTRA_TREE)?.let(Uri::parse) ?: return START_NOT_STICKY
        cancelled = false
        startForegroundCompat(buildNotification(getString(R.string.assets_preparing), 0))
        if (worker?.isAlive != true) {
            worker = Thread({ runImport(tree) }, "tf2-assets").apply { start() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelled = true
        super.onDestroy()
    }

    private fun runImport(tree: Uri) {
        try {
            val root = DocumentFile.fromTreeUri(this, tree)
                ?: throw IOException(getString(R.string.assets_bad_folder))
            val tf = root.findFile("tf")
            val hl2 = root.findFile("hl2")
            if (tf?.isDirectory != true || hl2?.isDirectory != true) {
                throw IOException(getString(R.string.assets_bad_folder))
            }

            val destination = AssetStore.root(this)
            val items = mutableListOf<CopyItem>()
            tf.listFiles().filter { it.isFile && it.name?.endsWith(".vpk", true) == true }.forEach {
                val name = it.name ?: "asset.vpk"
                items += CopyItem(it.uri, File(destination, "tf/$name"), it.length())
            }
            tf.findFile("maps")?.listFiles()
                ?.filter { it.isFile && it.name?.endsWith(".bsp", true) == true }
                ?.forEach {
                    val name = it.name ?: "map.bsp"
                    items += CopyItem(it.uri, File(destination, "tf/maps/$name"), it.length())
                }
            hl2.listFiles().filter { it.isFile && it.name?.endsWith(".vpk", true) == true }.forEach {
                val name = it.name ?: "asset.vpk"
                items += CopyItem(it.uri, File(destination, "hl2/$name"), it.length())
            }
            if (items.isEmpty()) throw IOException(getString(R.string.assets_bad_folder))

            destination.mkdirs()
            val total = items.sumOf { it.size }
            val free = StatFs(destination.absolutePath).availableBytes
            if (total > 0 && free < total + (256L shl 20)) {
                throw IOException(getString(R.string.assets_no_space, total / (1L shl 20), free / (1L shl 20)))
            }

            File(destination, "tf/maps").mkdirs()
            File(destination, "hl2").mkdirs()
            var doneBytes = 0L
            items.forEachIndexed { index, item ->
                if (cancelled) throw IOException(getString(R.string.assets_cancelled))
                update(
                    getString(R.string.assets_copying, item.destination.name),
                    doneBytes,
                    total,
                    index,
                    items.size,
                )
                item.destination.parentFile?.mkdirs()
                val temporary = File(item.destination.parentFile, "${item.destination.name}.part")
                contentResolver.openInputStream(item.source)?.use { input ->
                    temporary.outputStream().use { output ->
                        val buffer = ByteArray(1 shl 20)
                        while (true) {
                            if (cancelled) throw IOException(getString(R.string.assets_cancelled))
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            doneBytes += read
                            maybeNotify(getString(R.string.assets_copying, item.destination.name), doneBytes, total)
                        }
                    }
                } ?: throw IOException("cannot open ${item.destination.name}")
                if (!temporary.renameTo(item.destination)) {
                    temporary.copyTo(item.destination, overwrite = true)
                    temporary.delete()
                }
            }
            val missing = AssetStore.missing(this)
            if (missing.isNotEmpty()) {
                throw IOException(getString(R.string.assets_missing, missing.joinToString(", ")))
            }
            File(destination, ".complete").writeText(System.currentTimeMillis().toString())
            AssetImportState.progress.value = AssetImportState.Progress(
                finished = true,
                bytesDone = doneBytes,
                bytesTotal = total,
                filesDone = items.size,
                filesTotal = items.size,
                label = getString(R.string.assets_done),
            )
            notifyFinal(getString(R.string.assets_done))
        } catch (error: Exception) {
            AssetImportState.progress.value = AssetImportState.Progress(
                error = error.message ?: error.toString(),
            )
            notifyFinal(error.message ?: getString(R.string.assets_failed))
        } finally {
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun update(label: String, done: Long, total: Long, filesDone: Int, filesTotal: Int) {
        AssetImportState.progress.value = AssetImportState.Progress(
            running = true,
            label = label,
            bytesDone = done,
            bytesTotal = total,
            filesDone = filesDone,
            filesTotal = filesTotal,
        )
        maybeNotify(label, done, total)
    }

    private fun maybeNotify(label: String, done: Long, total: Long) {
        val now = System.currentTimeMillis()
        if (now - lastNotification < 750) return
        lastNotification = now
        val percent = if (total > 0) ((done * 100) / total).toInt() else 0
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(label, percent))
    }

    private fun notifyFinal(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(getString(R.string.assets_title))
                .setContentText(text)
                .setContentIntent(openIntent())
                .setAutoCancel(true)
                .build()
        )
    }

    private fun buildNotification(text: String, percent: Int): Notification {
        val cancel = PendingIntent.getService(
            this,
            2,
            Intent(this, Tf2ImportService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.assets_title))
            .setContentText(text)
            .setContentIntent(openIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent.coerceIn(0, 100), false)
            .addAction(0, getString(android.R.string.cancel), cancel)
            .build()
    }

    private fun openIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, AssetsActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun startForegroundCompat(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, android.app.Service.STOP_FOREGROUND_DETACH)
    }

    private data class CopyItem(val source: Uri, val destination: File, val size: Long)

    companion object {
        private const val CHANNEL = "tf2-assets"
        private const val NOTIFICATION_ID = 41
        private const val EXTRA_TREE = "tree"
        private const val ACTION_CANCEL = "dev.godetect.tf2demo.CANCEL_ASSETS"

        fun start(context: Context, tree: Uri) {
            val intent = Intent(context, Tf2ImportService::class.java)
                .putExtra(EXTRA_TREE, tree.toString())
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, Tf2ImportService::class.java).setAction(ACTION_CANCEL))
        }
    }
}
