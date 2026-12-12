package com.wetube.app

import com.wetube.app.data.t
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.wetube.app.data.LibraryStore
import com.wetube.app.net.NewPipeDownloader
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.util.Locale

class App : Application(), coil.ImageLoaderFactory {
    override fun newImageLoader(): coil.ImageLoader =
        coil.ImageLoader.Builder(this).crossfade(350).build()

    override fun onCreate() {
        super.onCreate()
        instance = this
        CrashLog.install(this)
        val locale = Locale.getDefault()
        val country = locale.country.ifBlank { "US" }
        NewPipe.init(
            NewPipeDownloader(),
            Localization(locale.language.ifBlank { "en" }, country),
            ContentCountry(country),
        )
        LibraryStore.init(this)
        com.wetube.app.data.Settings.init(this)
        Thread { com.wetube.app.data.OfflineSubs.cleanUp() }.start()
        com.wetube.app.download.DownloadQueue.restore(this)
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_DOWNLOADS, t("التحميلات", "Downloads"), NotificationManager.IMPORTANCE_LOW)
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_UPDATES, "التحديثات · Updates", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }

    companion object {
        const val CHANNEL_DOWNLOADS = "downloads"
        const val CHANNEL_UPDATES = "updates"
        lateinit var instance: App
            private set
    }
}
