package com.example.fastget

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.*
import java.io.File

class DownloadService : Service() {

    companion object {
        private const val ACTION_START = "fastget.START"
        private const val ACTION_CANCEL_ITEM = "fastget.CANCEL_ITEM"
        private const val ACTION_CANCEL_ALL = "fastget.CANCEL_ALL"
        private const val EXTRA_ID = "id"
        private const val CHANNEL = "downloads"
        private const val NOTIF_ONGOING = 1
        private const val NOTIF_DONE = 2

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(
                ctx, Intent(ctx, DownloadService::class.java).setAction(ACTION_START)
            )
        }

        fun cancelItem(ctx: Context, id: Long) {
            ctx.startService(
                Intent(ctx, DownloadService::class.java)
                    .setAction(ACTION_CANCEL_ITEM).putExtra(EXTRA_ID, id)
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    private var itemJob: Job? = null
    @Volatile private var currentId = -1L
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var lastNotify = 0L
    private val downloader = SegmentedDownloader()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                ServiceCompat.startForeground(
                    this, NOTIF_ONGOING, buildNotification("FastGet", "Starting…", 0f, true),
                    if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
                )
                if (worker?.isActive != true) worker = scope.launch { runQueue() }
            }
            ACTION_CANCEL_ITEM -> {
                cancelItem(intent.getLongExtra(EXTRA_ID, -1L))
                if (worker?.isActive != true) stopSelf()
            }
            ACTION_CANCEL_ALL -> {
                DownloadQueue.items.value.forEach { cancelItem(it.id) }
                if (worker?.isActive != true) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    // ---------------- queue loop ----------------

    private suspend fun runQueue() = coroutineScope {
        acquireWakeLock()
        val ticker = launch { DownloadQueue.items.collect { refreshNotification(it) } }
        val dir = (getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir)
            .also { it.mkdirs() }
        try {
            while (true) {
                val item = DownloadQueue.nextQueued() ?: break
                currentId = item.id
                DownloadQueue.update(item.id) { it.copy(status = Status.RUNNING, info = "Starting…") }

                itemJob = launch {
                    try {
                        if (DownloadQueue.isDirect(item.url)) downloadDirect(item, dir)
                        else downloadYtDlp(item, dir)
                        DownloadQueue.update(item.id) {
                            it.copy(status = Status.DONE, progress = 1f, info = "Completed")
                        }
                    } catch (e: CancellationException) {
                        markCancelled(item.id)
                        throw e
                    } catch (e: Exception) {
                        if (!isActive) markCancelled(item.id)
                        else DownloadQueue.update(item.id) {
                            it.copy(status = Status.FAILED, info = e.message?.take(120) ?: "Failed")
                        }
                    }
                }
                itemJob?.join()
                currentId = -1L
            }
        } finally {
            ticker.cancel()
            releaseWakeLock()
            finishUp()
        }
    }

    private fun markCancelled(id: Long) =
        DownloadQueue.update(id) { it.copy(status = Status.CANCELLED, info = "Cancelled") }

    private fun cancelItem(id: Long) {
        val item = DownloadQueue.find(id) ?: return
        when (item.status) {
            Status.QUEUED -> markCancelled(id)
            Status.RUNNING -> {
                if (currentId == id) {
                    itemJob?.cancel()
                    try { YoutubeDL.getInstance().destroyProcessById("fastget-$id") } catch (_: Exception) {}
                }
            }
            else -> {}
        }
    }

    // ---------------- engines ----------------

    private suspend fun downloadDirect(item: Item, dir: File) {
        val dest = uniqueFile(dir, item.name)
        DownloadQueue.update(item.id) { it.copy(name = dest.name) }
        val t0 = System.currentTimeMillis()
        var last = 0L
        downloader.download(item.url, dest, threads = 8) { done, total ->
            val now = System.currentTimeMillis()
            if (now - last > 250) {
                last = now
                val secs = ((now - t0) / 1000.0).coerceAtLeast(0.1)
                val p = if (total > 0) done.toFloat() / total else 0f
                val pct = if (total > 0) "%.0f%%  •  ".format(p * 100) else ""
                DownloadQueue.update(item.id) {
                    it.copy(progress = p, info = "$pct%.2f MB/s".format(done / 1e6 / secs))
                }
            }
        }
    }

    private fun downloadYtDlp(item: Item, dir: File) {
        DownloadQueue.update(item.id) { it.copy(info = "Preparing engine…") }
        YoutubeDL.getInstance().init(application)
        FFmpeg.getInstance().init(application)

        val req = YoutubeDLRequest(item.url).apply {
            addOption("-o", "${dir.absolutePath}/%(title).80s.%(ext)s")
            addOption("-f", "bv*[height<=1080]+ba/b")
            addOption("--merge-output-format", "mp4")
            addOption("--concurrent-fragments", "8")
            addOption("--no-mtime")
            addOption("--no-playlist")
        }
        val dest = Regex("""Destination: (.+)""")
        val merged = Regex("""into "(.+)"""")
        YoutubeDL.getInstance().execute(req, "fastget-${item.id}") { p, eta, line ->
            val newName = (merged.find(line) ?: dest.find(line))?.groupValues?.get(1)
                ?.let { File(it).name }
            val info = if (p < 0f) "Working…" else "%.0f%%  •  ETA %ds".format(p, eta)
            DownloadQueue.update(item.id) {
                it.copy(
                    progress = (p / 100f).coerceIn(0f, 1f),
                    info = info,
                    name = newName ?: it.name
                )
            }
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        var i = 1
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        while (f.exists()) {
            f = File(dir, "$base ($i)$ext")
            i++
        }
        return f
    }

    // ---------------- notifications ----------------

    private fun refreshNotification(list: List<Item>) {
        val running = list.firstOrNull { it.status == Status.RUNNING } ?: return
        val now = System.currentTimeMillis()
        if (now - lastNotify < 500) return
        lastNotify = now
        val waiting = list.count { it.status == Status.QUEUED }
        val title = if (waiting > 0) "FastGet · $waiting waiting" else "FastGet"
        notify(
            NOTIF_ONGOING,
            buildNotification(title, "${running.name} — ${running.info}", running.progress, true)
        )
    }

    private fun finishUp() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        val list = DownloadQueue.items.value
        val done = list.count { it.status == Status.DONE }
        val failed = list.count { it.status == Status.FAILED }
        if (done + failed > 0) {
            val text = buildString {
                append("$done completed")
                if (failed > 0) append(", $failed failed")
            }
            notify(NOTIF_DONE, buildNotification("FastGet", text, 1f, false))
        }
        stopSelf()
    }

    private fun buildNotification(title: String, text: String, p: Float, ongoing: Boolean): Notification {
        val cancelAll = PendingIntent.getService(
            this, 0,
            Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL_ALL),
            PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(
                if (ongoing) android.R.drawable.stat_sys_download
                else android.R.drawable.stat_sys_download_done
            )
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setAutoCancel(!ongoing)
            .apply {
                if (ongoing) {
                    setProgress(100, (p * 100).toInt(), p <= 0f)
                    addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel all", cancelAll)
                }
            }
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun notify(id: Int, n: Notification) {
        try { NotificationManagerCompat.from(this).notify(id, n) } catch (_: Exception) {}
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FastGet:download")
            .apply { acquire(2 * 60 * 60 * 1000L) }
    }

    private fun releaseWakeLock() {
        if (wakeLock?.isHeld == true) wakeLock?.release()
    }

    override fun onDestroy() {
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }
}
