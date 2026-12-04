package com.wetube.app.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TimeBar
import com.wetube.app.data.YouTubeRepo
import org.schabi.newpipe.extractor.stream.Frameset
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Shows a small picture of the video above the seek bar while scrubbing, from YouTube's
 * storyboard sprite sheets (the same previews YouTube shows).
 */
@UnstableApi
class SeekPreview(private val view: PlayerView) : TimeBar.OnScrubListener {
    private val dp = view.resources.displayMetrics.density
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val sheets = LruCache<String, Bitmap>(6)
    private var frames: Frameset? = null
    private var framesFor: String? = null
    private var lastPos = -1L

    private val image = ImageView(view.context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val time = TextView(view.context).apply {
        setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER
        setShadowLayer(4f, 0f, 1f, Color.BLACK)
    }
    private val boxW = (176 * dp).toInt()
    private val boxH = (99 * dp).toInt()
    private val box = LinearLayout(view.context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(image, LinearLayout.LayoutParams(boxW, boxH))
        addView(time, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (4 * dp).toInt() })
        image.background = GradientDrawable().apply { setColor(Color.BLACK); cornerRadius = 10 * dp; setStroke((2 * dp).toInt(), Color.WHITE) }
        image.clipToOutline = true
        visibility = View.GONE
        elevation = 12 * dp
    }

    init {
        view.addView(box, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
        view.findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)?.addListener(this)
    }

    private fun currentUrl(): String? {
        val id = view.player?.currentMediaItem?.mediaId ?: return null
        return if (MediaIds.isYouTube(id) && !MediaIds.isAudioOnly(id)) MediaIds.youTubeUrl(id) else null
    }

    private fun loadFrames(url: String) {
        if (framesFor == url) return
        framesFor = url; frames = null
        io.execute {
            val f = runCatching {
                val list = YouTubeRepo.streamInfoBlocking(url).previewFrames.orEmpty().filter { it.urls.isNotEmpty() }
                list.filter { it.frameWidth <= 400 }.maxByOrNull { it.frameWidth } ?: list.firstOrNull()
            }.getOrNull()
            main.post { if (framesFor == url) frames = f }
        }
    }

    override fun onScrubStart(timeBar: TimeBar, position: Long) {
        currentUrl()?.let { loadFrames(it) }
        onScrubMove(timeBar, position)
    }

    override fun onScrubMove(timeBar: TimeBar, position: Long) {
        lastPos = position
        val bar = timeBar as? View ?: return
        time.text = fmt(position)
        place(bar, position)
        val fs = frames
        if (fs == null) { image.visibility = View.GONE; box.visibility = View.VISIBLE; return }
        image.visibility = View.VISIBLE; box.visibility = View.VISIBLE
        val b = runCatching { fs.getFrameBoundsAt(position) }.getOrNull() ?: return
        val sheetUrl = fs.urls.getOrNull(b[0]) ?: return
        val sheet = sheets.get(sheetUrl)
        if (sheet != null) { crop(sheet, b); return }
        io.execute {
            val bmp = runCatching {
                (URL(sheetUrl).openConnection() as HttpURLConnection).run {
                    connectTimeout = 8000; readTimeout = 8000
                    inputStream.use { BitmapFactory.decodeStream(it) }
                }
            }.getOrNull() ?: return@execute
            sheets.put(sheetUrl, bmp)
            main.post { if (lastPos == position && box.visibility == View.VISIBLE) crop(bmp, b) }
        }
    }

    private fun crop(sheet: Bitmap, b: IntArray) {
        val l = b[1].coerceIn(0, sheet.width - 1); val t = b[2].coerceIn(0, sheet.height - 1)
        val w = (b[3] - b[1]).coerceIn(1, sheet.width - l); val h = (b[4] - b[2]).coerceIn(1, sheet.height - t)
        runCatching { image.setImageBitmap(Bitmap.createBitmap(sheet, l, t, w, h)) }
    }

    private fun place(bar: View, position: Long) {
        val dur = view.player?.duration?.takeIf { it > 0 } ?: return
        val barLoc = IntArray(2); val viewLoc = IntArray(2)
        bar.getLocationInWindow(barLoc); view.getLocationInWindow(viewLoc)
        val x = barLoc[0] - viewLoc[0] + bar.width * (position.toFloat() / dur)
        val w = if (box.width > 0) box.width else boxW
        val h = if (box.height > 0) box.height else boxH + (24 * dp).toInt()
        box.translationX = (x - w / 2f).coerceIn(8 * dp, view.width - w - 8 * dp)
        box.translationY = (barLoc[1] - viewLoc[1] - h - 10 * dp).coerceAtLeast(0f)
    }

    override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) {
        box.visibility = View.GONE; lastPos = -1
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000; val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}
