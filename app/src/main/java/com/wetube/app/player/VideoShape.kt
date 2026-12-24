package com.wetube.app.player

import androidx.media3.common.VideoSize

/** Upright (vertical) videos, like Shorts and phone dramas. */
object VideoShape {
    /** Width / height of the picture, or null while the size is not known yet. */
    fun ratio(s: VideoSize): Float? =
        if (s.width > 0 && s.height > 0) s.width * s.pixelWidthHeightRatio / s.height else null

    fun isVertical(ratio: Float) = ratio < 0.95f

    /**
     * An upright video on an upright screen fills it by itself when only a little of the sides is cut:
     * a 9:16 video on a long phone keeps about 80% of its width.
     */
    fun fillsByItself(ratio: Float, viewRatio: Float) =
        isVertical(ratio) && minOf(ratio / viewRatio, viewRatio / ratio) >= 0.7f
}
