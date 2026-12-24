package com.wetube.app.player

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import com.wetube.app.data.t

/** Picks the video quality of the playing stream (Auto = adapt to the connection). */
object Quality {
    data class Option(val height: Int, val groupIndex: Int, val trackIndex: Int)

    /** The number a quality is known by: the short side, so an upright 480x854 video is "480p", not "854p". */
    private fun lines(width: Int, height: Int) = if (width in 1 until height) width else height

    fun options(p: Player): List<Option> {
        val out = mutableListOf<Option>()
        p.currentTracks.groups.forEachIndexed { gi, g ->
            if (g.type != C.TRACK_TYPE_VIDEO) return@forEachIndexed
            for (ti in 0 until g.length) {
                val h = g.getTrackFormat(ti).let { lines(it.width, it.height) }
                if (h > 0 && g.isTrackSupported(ti)) out.add(Option(h, gi, ti))
            }
        }
        return out.distinctBy { it.height }.sortedByDescending { it.height }
    }

    /** null = Auto. */
    fun current(p: Player): Int? {
        val overrides = p.trackSelectionParameters.overrides.values.filter { it.type == C.TRACK_TYPE_VIDEO }
        val o = overrides.firstOrNull() ?: return null
        return o.trackIndices.firstOrNull()?.let { o.mediaTrackGroup.getFormat(it).let { f -> lines(f.width, f.height) } }
    }

    fun playingHeight(p: Player): Int = p.videoSize.let { lines(it.width, it.height) }

    fun select(p: Player, option: Option?) {
        val b = p.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        if (option != null) {
            val g = p.currentTracks.groups.getOrNull(option.groupIndex) ?: return
            b.addOverride(TrackSelectionOverride(g.mediaTrackGroup, option.trackIndex))
        }
        p.trackSelectionParameters = b.build()
    }

    fun label(p: Player): String = current(p)?.let { "${it}p" } ?: t("تلقائي", "Auto") +
        (playingHeight(p).takeIf { it > 0 }?.let { " (${it}p)" } ?: "")

    /** Shows a small popup with the available qualities next to [anchor]. */
    fun showMenu(anchor: android.view.View, p: Player, onChanged: () -> Unit = {}) {
        val opts = options(p)
        val menu = android.widget.PopupMenu(anchor.context, anchor)
        val cur = current(p)
        menu.menu.add(0, -1, 0, (if (cur == null) "✓ " else "") + t("تلقائي", "Auto"))
        opts.forEachIndexed { i, o -> menu.menu.add(0, i, i + 1, (if (cur == o.height) "✓ " else "") + "${o.height}p") }
        if (opts.isEmpty()) menu.menu.add(0, -2, 1, t("لا توجد جودات أخرى لهذا الفيديو", "No other qualities for this video")).isEnabled = false
        menu.setOnMenuItemClickListener { mi ->
            when {
                mi.itemId == -1 -> select(p, null)
                mi.itemId >= 0 -> select(p, opts[mi.itemId])
            }
            onChanged(); true
        }
        menu.show()
    }
}
