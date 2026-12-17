package com.wetube.app.download

import com.wetube.app.data.t
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.wetube.app.App
import com.wetube.app.R
import com.wetube.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Keeps downloads running while the app is in the background. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    private var lastWasYouTube = false

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Android 15 lets a download service run about 6 hours a day; when that is used up it must stop or the app
     * is closed. Stop cleanly: the running download is paused and the queue continues when the app opens again.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        worker?.cancel()
        DownloadQueue.pauseForTimeLimit()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** The newest start request: the service only stops itself when no newer one has come in. */
    @Volatile private var lastStartId = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        val started = runCatching { ServiceCompat.startForeground(this, NOTIF_ID, build(t("جارٍ التحميل", "Downloading"), "", 0f), type) }
        // Android refused (app in the background or time limit used up): the queue is kept for next time.
        if (started.isFailure) { stopSelf(); return START_NOT_STICKY }
        if (worker?.isActive != true) {
            worker = scope.launch {
                val notifier = launch {
                    DownloadQueue.jobs.collectLatest { jobs ->
                        val running = jobs.firstOrNull { it.state == JobState.RUNNING } ?: return@collectLatest
                        val left = jobs.count { it.state == JobState.QUEUED }
                        val text = "${(running.progress * 100).toInt()}% · " + running.stage + if (left > 0) t(" · $left في الانتظار", " · $left waiting") else ""
                        runCatching {
                            NotificationManagerCompat.from(this@DownloadService)
                                .notify(NOTIF_ID, build(running.item.title, text, running.progress))
                        }
                    }
                }
                while (true) {
                    if (DownloadQueue.nextQueued() == null) {
                        // A download added right now sent a new start: keep going instead of stopping with it queued.
                        if (stopSelfResult(lastStartId)) break else { kotlinx.coroutines.delay(200); continue }
                    }
                    // Wi-Fi only / night only: wait here (the queue stays) until the rule is met.
                    var why = blockedReason()
                    while (why != null && DownloadQueue.nextQueued() != null) {
                        runCatching { NotificationManagerCompat.from(this@DownloadService).notify(NOTIF_ID, build(t("التحميل ينتظر", "Downloads waiting"), why, 0f)) }
                        DownloadQueue.setWaiting(why)
                        kotlinx.coroutines.delay(30_000)
                        why = blockedReason()
                    }
                    val next = DownloadQueue.nextQueued() ?: continue
                    // A short gap between YouTube downloads, so a whole series doesn't look like a robot to YouTube.
                    if (!com.wetube.app.data.MoreSources.isExtra(next.item.url) && !com.wetube.app.data.Dailymotion.isDm(next.item.url) && lastWasYouTube)
                        kotlinx.coroutines.delay(4_000)
                    lastWasYouTube = !com.wetube.app.data.MoreSources.isExtra(next.item.url) && !com.wetube.app.data.Dailymotion.isDm(next.item.url)
                    try { DownloadQueue.run(this@DownloadService, next) } catch (e: Throwable) {
                        // A download must never take the whole app down: mark it failed and go on.
                        com.wetube.app.CrashLog.save(this@DownloadService, e)
                        DownloadQueue.failUnexpected(next.id, e)
                    }
                }
                notifier.cancel()
                ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
        }
        return START_NOT_STICKY
    }

    private fun build(title: String, text: String, progress: Float): Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java).putExtra("tab", "downloads"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, App.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(open)
            .setProgress(100, (progress * 100).toInt(), progress <= 0f)
            .build()
    }

    private fun blockedReason(): String? {
        val s = com.wetube.app.data.Settings
        if (s.wifiOnly.value) {
            val cm = getSystemService(android.net.ConnectivityManager::class.java)
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            val wifi = caps != null && (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))
            if (!wifi) return t("ينتظر الواي فاي", "Waiting for Wi-Fi")
        }
        if (s.nightOnly.value) {
            val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            if (h >= 6) return t("يبدأ بالليل (12 إلى 6 الصبح)", "Starts at night (12 to 6 AM)")
        }
        return null
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object { const val NOTIF_ID = 42 }
}
