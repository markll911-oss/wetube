package com.wetube.app.ui

import com.wetube.app.data.t
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import coil.compose.AsyncImage
import com.wetube.app.data.formatDuration
import com.wetube.app.player.PlayerConnection
import kotlinx.coroutines.delay

/** The "audio only" view: large artwork, a big progress bar and clear controls. */
@Composable
fun MusicPlayer(colors: ArtColors, modifier: Modifier = Modifier) {
    val state by PlayerConnection.state.collectAsState()
    val c by PlayerConnection.controller.collectAsState()
    val cur = state.current ?: return
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(c) {
        while (true) {
            c?.let { if (!dragging) { pos = it.currentPosition; dur = it.duration.coerceAtLeast(0) } }
            delay(500)
        }
    }
    // The artwork breathes slightly while playing.
    val artScale by animateFloatAsState(if (state.isPlaying) 1f else 0.92f, label = "art")

    BoxWithConstraints(
        modifier.background(Brush.verticalGradient(listOf(colors.deep, colors.deep.copy(alpha = 0.35f), Color.Transparent)))
    ) {
        val art = min(maxWidth * 0.62f, 340.dp)
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(art).scale(artScale).shadow(24.dp, RoundedCornerShape(28.dp))
                    .clip(RoundedCornerShape(28.dp)).background(Color(0xFF263038)),
                contentAlignment = Alignment.Center,
            ) {
                if (cur.thumbnail != null) AsyncImage(cur.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(Icons.Default.MusicNote, null, Modifier.size(art / 3), tint = colors.accent)
                if (state.buffering) CircularProgressIndicator(color = colors.accent)
            }
            Text(cur.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp))
            if (cur.uploader.isNotBlank()) Text(cur.uploader, fontSize = 14.sp, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)

            // Progress always runs left-to-right, like time.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Slider(
                        value = if (dragging) dragValue else if (dur > 0) pos.toFloat() / dur else 0f,
                        onValueChange = { dragging = true; dragValue = it },
                        onValueChangeFinished = { c?.seekTo((dragValue * dur).toLong()); pos = (dragValue * dur).toLong(); dragging = false },
                        colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent),
                    )
                    Row(Modifier.fillMaxWidth()) {
                        Text(formatDuration((if (dragging) (dragValue * dur).toLong() else pos) / 1000), fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(if (dur > 0) formatDuration(dur / 1000) else "", fontSize = 12.sp)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { c?.seekToPreviousMediaItem() }) { Icon(Icons.Default.SkipPrevious, t("السابق", "Previous"), Modifier.size(34.dp)) }
                        IconButton(onClick = { c?.seekBack() }) { Icon(Icons.Default.Replay10, t("رجوع 10 ثوان", "Back 10 s"), Modifier.size(30.dp)) }
                        FilledIconButton(
                            onClick = { c?.let { if (it.isPlaying) it.pause() else it.play() } },
                            modifier = Modifier.size(76.dp), shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.accent, contentColor = Color(0xFF101418)),
                        ) { Icon(if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, t("تشغيل/إيقاف", "Play/Pause"), Modifier.size(44.dp)) }
                        IconButton(onClick = { c?.seekForward() }) { Icon(Icons.Default.Forward10, t("تقديم 10 ثوان", "Forward 10 s"), Modifier.size(30.dp)) }
                        IconButton(onClick = { c?.seekToNextMediaItem() }, enabled = state.index < state.count - 1) { Icon(Icons.Default.SkipNext, t("التالي", "Next"), Modifier.size(34.dp)) }
                    }
                }
            }
        }
    }
}
