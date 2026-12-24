package com.wetube.app.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.media.AudioManager
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.wetube.app.player.VideoShape
import kotlin.math.abs

/**
 * PlayerView with gestures: double-tap left/right side to jump 10 s, swipe up/down on the left
 * half for brightness and on the right half for volume.
 */
@UnstableApi
class GesturePlayerView(context: Context) : PlayerView(context) {
    companion object {
        /** Fill the screen (zoom) instead of showing the whole picture; kept while the app runs. */
        @Volatile var fill = false
        /** The same choice for upright videos on an upright screen; null = not chosen, so they fill by themselves. */
        @Volatile var fillVertical: Boolean? = null
    }

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2
    private val label = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 20f
        setPadding(36, 18, 36, 18)
        setBackgroundColor(0x99000000.toInt())
        visibility = GONE
    }
    private val hide = Runnable { label.visibility = GONE }

    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var leftSide = false
    private var startValue = 0f

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            val p = player ?: return false
            if (e.x < width / 2f) { p.seekBack(); flash("⏪ 10") } else { p.seekForward(); flash("10 ⏩") }
            return true
        }
    })

    /**
     * Pinch with two fingers, like YouTube: spread to fill the whole screen (the picture is cropped a little on
     * long phone screens), pinch in to see the whole picture again. The choice is kept for the next videos.
     */
    private var pinch = 1f
    private var pinching = false
    private val scaler = android.view.ScaleGestureDetector(context, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean { pinch = 1f; pinching = true; return true }
        override fun onScale(d: android.view.ScaleGestureDetector): Boolean { pinch *= d.scaleFactor; return true }
        override fun onScaleEnd(d: android.view.ScaleGestureDetector) {
            if (pinch > 1.08f && resizeMode != AspectRatioFrameLayout.RESIZE_MODE_ZOOM) {
                choose(true)
                flash(com.wetube.app.data.t("ملء الشاشة", "Zoomed to fill"))
            } else if (pinch < 0.92f && resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT) {
                choose(false)
                flash(com.wetube.app.data.t("الحجم الأصلي", "Original size"))
            }
        }
    })

    init {
        overlayFrameLayout?.addView(label, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    private val shapeListener = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) = applyFill()
    }

    override fun setPlayer(player: Player?) {
        this.player?.removeListener(shapeListener)
        super.setPlayer(player)
        if (isAttachedToWindow) player?.addListener(shapeListener)
        applyFill()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        player?.let { it.removeListener(shapeListener); it.addListener(shapeListener) }
        applyFill()
    }

    override fun onDetachedFromWindow() {
        player?.removeListener(shapeListener)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { applyFill() }
    }

    private fun videoRatio() = player?.let { VideoShape.ratio(it.videoSize) }

    /** Fill or show the whole picture, depending on the shape of the video and of the screen. */
    private fun applyFill() {
        if (width == 0 || height == 0) return
        val ratio = videoRatio() ?: return
        val zoom = when {
            !VideoShape.isVertical(ratio) -> fill
            height > width -> fillVertical ?: VideoShape.fillsByItself(ratio, width.toFloat() / height)
            // An upright video in a wide view: filling it would leave only a narrow strip of the picture.
            else -> false
        }
        resizeMode = if (zoom) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    /** The user pinched: keep the choice for the next videos of the same shape. */
    private fun choose(zoom: Boolean) {
        val ratio = videoRatio()
        if (ratio == null || !VideoShape.isVertical(ratio)) fill = zoom
        else if (height > width) fillVertical = zoom
        resizeMode = if (zoom) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    init {
        // When the picture is larger than the screen, keep the subtitles inside the part that shows.
        findViewById<android.view.View>(androidx.media3.ui.R.id.exo_content_frame)?.addOnLayoutChangeListener { frame, _, _, _, _, _, _, _, _ ->
            val x = ((frame.width - width) / 2).coerceAtLeast(0)
            val y = ((frame.height - height) / 2).coerceAtLeast(0)
            subtitleView?.let { if (it.paddingLeft != x || it.paddingTop != y) post { it.setPadding(x, y, x, y) } }
        }
    }

    private fun flash(text: String) {
        label.text = text
        label.visibility = VISIBLE
        removeCallbacks(hide)
        postDelayed(hide, 700)
    }

    private fun window() = (context as? Activity)?.window

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        scaler.onTouchEvent(ev)
        if (ev.pointerCount > 1 || pinching) {
            // Two fingers: a pinch, not a tap or a brightness/volume drag.
            if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN && !dragging) {
                dragging = true
                val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(cancel); cancel.recycle()
            }
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) { pinching = false; dragging = false }
            return true
        }
        detector.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; dragging = false
                leftSide = ev.x < width / 2f
                startValue = if (leftSide) {
                    val b = window()?.attributes?.screenBrightness ?: -1f
                    if (b < 0) 0.5f else b
                } else {
                    audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = downY - ev.y
                if (!dragging && abs(dy) > slop && abs(dy) > abs(ev.x - downX) * 1.5f && height > 0) {
                    dragging = true
                    // Tell the controller the touch is over, we take it from here.
                    val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel); cancel.recycle()
                }
                if (dragging) {
                    val v = (startValue + dy / (height * 0.8f)).coerceIn(0f, 1f)
                    if (leftSide) {
                        window()?.let { w -> w.attributes = w.attributes.apply { screenBrightness = v.coerceAtLeast(0.01f) } }
                        flash(com.wetube.app.data.t("السطوع", "Brightness") + "  ${(v * 100).toInt()}%")
                    } else {
                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (v * max).toInt(), 0)
                        flash(com.wetube.app.data.t("الصوت", "Volume") + "  ${(v * 100).toInt()}%")
                    }
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) { dragging = false; return true }
        }
        return super.dispatchTouchEvent(ev)
    }

    // Mouse (Chromebook): moving the pointer shows the controls; the pointer hides with them.
    private var lastHover = 0L
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_HOVER_MOVE || ev.actionMasked == MotionEvent.ACTION_HOVER_ENTER) {
            val now = android.os.SystemClock.uptimeMillis()
            if (useController && now - lastHover > 150) { lastHover = now; showController(); pointerFor(true) }
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    private fun pointerFor(visible: Boolean) {
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            pointerIcon = if (visible) null else android.view.PointerIcon.getSystemIcon(context, android.view.PointerIcon.TYPE_NULL)
        }
    }

    init {
        setControllerVisibilityListener(ControllerVisibilityListener { v -> pointerFor(v == VISIBLE) })
        // A light dark veil behind the controls instead of the heavy default one.
        findViewById<android.view.View>(androidx.media3.ui.R.id.exo_controls_background)?.setBackgroundColor(0x40000000)
    }
}
