package com.wetube.app.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Share
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.material.icons.filled.Settings
import com.wetube.app.data.t
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.wetube.app.data.VideoItem
import com.wetube.app.data.formatDuration

/** Actions offered from the "more" menu of a video. */
class VideoActions(
    val onPlayAudio: (VideoItem) -> Unit,
    val onQueue: (VideoItem) -> Unit,
    val onAddToPlaylist: (VideoItem) -> Unit,
    val onDownload: (VideoItem) -> Unit,
    val onOpenChannel: (String) -> Unit = {},
    val onSaveToGallery: (VideoItem) -> Unit = {},
    /** Set only where items can be deleted (saved files); shows "Delete" in the ⋮ menu. */
    val onDelete: ((VideoItem) -> Unit)? = null,
) {
    fun withDelete(f: (VideoItem) -> Unit) = VideoActions(onPlayAudio, onQueue, onAddToPlaylist, onDownload, onOpenChannel, onSaveToGallery, f)
}

@Composable
fun Thumb(url: String?, duration: Long, modifier: Modifier = Modifier, audio: Boolean = false, progressKey: String? = null,
          radius: androidx.compose.ui.unit.Dp = ThumbRadius) {
    val progressMap by com.wetube.app.data.LibraryStore.progress.collectAsState()
    val watched = progressKey?.let { progressMap[it] }
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(radius))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(
                if (audio) Icons.Default.MusicNote else Icons.Default.QueueMusic, null,
                Modifier.align(Alignment.Center).size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val d = formatDuration(duration)
        if (d.isNotEmpty()) {
            Text(
                d, color = Color.White, fontSize = 12.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).padding(bottom = if ((watched ?: 0f) > 0f) 8.dp else 0.dp)
                    .background(Color(0xD90E1B1C), RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 1.dp)
            )
        }
        if (watched != null && watched > 0f) WatchedBar(watched, Modifier.align(Alignment.BottomCenter))
    }
}

/**
 * A video's title. The text keeps its own direction and sits on the side the interface starts from: an English title
 * cut with "…" in the Arabic interface used to lose its first letters.
 */
@Composable
fun VideoTitle(text: String, size: Int, line: Int, modifier: Modifier = Modifier, maxLines: Int = 2,
               weight: FontWeight = FontWeight.SemiBold, color: Color = Color.Unspecified) {
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    Text(text, modifier = modifier.fillMaxWidth(), color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis, fontWeight = weight,
        fontSize = size.sp, lineHeight = line.sp,
        textAlign = if (rtl) androidx.compose.ui.text.style.TextAlign.Right else androidx.compose.ui.text.style.TextAlign.Left,
        style = androidx.compose.material3.LocalTextStyle.current.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content))
}

/** One corner radius for every video picture, and one for the cards around them. */
val ThumbRadius = 14.dp
val CardRadius = 18.dp

/** How much of the video was watched: a rounded bar set in from the rounded corners, so they don't cut it. */
@Composable
fun WatchedBar(fraction: Float, modifier: Modifier = Modifier) {
    val round = RoundedCornerShape(2.dp)
    Box(modifier.padding(horizontal = 10.dp, vertical = 7.dp).fillMaxWidth().height(4.dp).clip(round).background(Color(0x80FFFFFF))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).clip(round).background(MaterialTheme.colorScheme.primary))
    }
}

/** Clickable that gives slightly under the finger. */
@Composable
fun Modifier.pressable(shape: androidx.compose.ui.graphics.Shape, onClick: () -> Unit): Modifier {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.98f else 1f,
        androidx.compose.animation.core.tween(140, easing = androidx.compose.animation.core.CubicBezierEasing(0.23f, 1f, 0.32f, 1f)), label = "press")
    return this.graphicsLayer { scaleX = scale; scaleY = scale }.clip(shape)
        .clickable(source, androidx.compose.foundation.LocalIndication.current, onClick = onClick)
}

@Composable
fun VideoCard(item: VideoItem, onClick: () -> Unit, actions: VideoActions?, modifier: Modifier = Modifier) {
    Column(modifier.pressable(RoundedCornerShape(CardRadius), onClick).padding(6.dp)) {
        Thumb(item.thumbnail, item.durationSec, Modifier.fillMaxWidth(), item.localIsAudio, item.key)
        Row(Modifier.padding(top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                VideoTitle(item.title, 15, 21)
                if (item.uploader.isNotBlank()) {
                    Text(item.uploader, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (actions != null) MoreMenu(item, actions)
        }
    }
}

@Composable
fun VideoRow(item: VideoItem, onClick: () -> Unit, actions: VideoActions?, modifier: Modifier = Modifier,
             highlighted: Boolean = false, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(CardRadius))
            .background(if (highlighted) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(item.thumbnail, item.durationSec, Modifier.width(150.dp), item.localIsAudio, item.key)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            VideoTitle(item.title, 14, 20)
            if (item.uploader.isNotBlank()) Text(item.uploader, maxLines = 1, fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
        if (actions != null) MoreMenu(item, actions)
    }
}

@Composable
fun MoreMenu(item: VideoItem, actions: VideoActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, t("خيارات", "Options")) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(t("تشغيل كصوت فقط", "Play as audio only")) }, leadingIcon = { Icon(Icons.Default.Headphones, null) },
                onClick = { open = false; actions.onPlayAudio(item) })
            DropdownMenuItem(text = { Text(t("إضافة إلى قائمة الانتظار", "Add to queue")) }, leadingIcon = { Icon(Icons.Default.QueueMusic, null) },
                onClick = { open = false; actions.onQueue(item) })
            DropdownMenuItem(text = { Text(t("إضافة إلى قائمة تشغيل", "Add to playlist")) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                onClick = { open = false; actions.onAddToPlaylist(item) })
            if (item.isLocal) DropdownMenuItem(text = { Text(t("حفظ في الاستوديو", "Save to gallery")) },
                leadingIcon = { Icon(Icons.Default.PhotoLibrary, null) },
                onClick = { open = false; actions.onSaveToGallery(item) })
            actions.onDelete?.let { del ->
                DropdownMenuItem(text = { Text(t("حذف", "Delete"), color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { open = false; del(item) })
            }
            item.uploaderUrl?.let { u ->
                DropdownMenuItem(text = { Text(t("فتح القناة", "Open channel")) }, leadingIcon = { Icon(Icons.Default.AccountCircle, null) },
                    onClick = { open = false; actions.onOpenChannel(u) })
            }
            if (!item.isLocal) DropdownMenuItem(text = { Text(t("تحميل", "Download")) }, leadingIcon = { Icon(Icons.Default.Download, null) },
                onClick = { open = false; actions.onDownload(item) })
            if (!item.isLocal && item.url.isNotBlank()) {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                DropdownMenuItem(text = { Text(t("مشاركة", "Share")) }, leadingIcon = { Icon(Icons.Outlined.Share, null) },
                    onClick = {
                        open = false
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(android.content.Intent.EXTRA_SUBJECT, item.title).putExtra(android.content.Intent.EXTRA_TEXT, item.url)
                        ctx.startActivity(android.content.Intent.createChooser(send, t("مشاركة", "Share")))
                    })
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.padding(start = 14.dp, end = 14.dp, top = 20.dp, bottom = 8.dp))
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector? = null) {
    if (icon == null) {
        Box(modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
        }
        return
    }
    Column(modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        EmptyArt(icon)
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 18.dp))
    }
}

/**
 * Plain line drawing for empty pages: the page's icon inside a thin frame, with a short amber stroke
 * under it. No glow, no floating, no gradients.
 */
@Composable
fun EmptyArt(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val line = MaterialTheme.colorScheme.outline
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(72.dp)
                .border(1.5.dp, line, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(Modifier.padding(top = 10.dp).size(width = 22.dp, height = 3.dp).clip(RoundedCornerShape(2.dp))
            .background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
fun Gap(h: Int = 8) = Spacer(Modifier.height(h.dp))

val RowGap = Arrangement.spacedBy(8.dp)


/** Settings gear shown in the top corner of the main screens. */
@androidx.compose.runtime.Composable
fun GearButton(onClick: () -> Unit) {
    androidx.compose.material3.IconButton(onClick = onClick) {
        androidx.compose.material3.Icon(
            androidx.compose.material.icons.Icons.Default.Settings,
            com.wetube.app.data.t("الإعدادات", "Settings"),
            tint = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}


/** Short view count like 1.1M or 134K. */
fun compactViews(n: Long): String = when {
    n < 0 -> ""
    n >= 1_000_000_000 -> String.format(java.util.Locale.US, "%.1fB", n / 1e9).replace(".0B", "B")
    n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1e6).replace(".0M", "M")
    n >= 1_000 -> String.format(java.util.Locale.US, "%.0fK", n / 1e3)
    else -> n.toString()
}

/** "3w ago" style age from an epoch time, or the text YouTube gave. */
fun shortAge(item: VideoItem): String {
    if (item.uploadedAt > 0) {
        val d = (System.currentTimeMillis() - item.uploadedAt) / 86_400_000L
        return when {
            d < 1 -> t("اليوم", "today")
            d < 7 -> t("قبل $d يوم", "${d}d ago")
            d < 30 -> t("قبل ${d / 7} أسبوع", "${d / 7}w ago")
            d < 365 -> t("قبل ${d / 30} شهر", "${d / 30}mo ago")
            else -> t("قبل ${d / 365} سنة", "${d / 365}y ago")
        }
    }
    return item.uploadedText ?: ""
}

/**
 * Feed card: big rounded thumbnail, bold title, channel avatar with
 * views and age, and quick actions (save, download, share, more).
 */
@Composable
fun FeedCard(item: VideoItem, onClick: () -> Unit, actions: VideoActions?, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(CardRadius)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 18.dp).pressable(shape, onClick),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).sharedVideo(item.url).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            if (item.thumbnail != null) coil.compose.AsyncImage(item.thumbnail, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
            val progressMap by com.wetube.app.data.LibraryStore.progress.collectAsState()
            val watched = progressMap[item.key] ?: 0f
            val d = formatDuration(item.durationSec)
            if (d.isEmpty() && !item.isLocal && item.url.isNotBlank()) Text(t("مباشر", "LIVE"), color = Color(0xFF0E1B1C), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(Amber, RoundedCornerShape(7.dp)).padding(horizontal = 8.dp, vertical = 1.dp))
            if (d.isNotEmpty()) Text(
                d, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp).padding(bottom = if (watched > 0f) 8.dp else 0.dp)
                    .background(Color(0xD90E1B1C), RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
            )
            if (watched > 0f) WatchedBar(watched, Modifier.align(Alignment.BottomCenter))
        }
        // Avatar on the side, then title and "channel · views · age", then the menu.
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.Top) {
            Box(
                Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable(enabled = item.uploaderUrl != null && actions != null) { item.uploaderUrl?.let { actions?.onOpenChannel?.invoke(it) } },
                contentAlignment = Alignment.Center,
            ) {
                if (item.uploaderAvatar != null) coil.compose.AsyncImage(item.uploaderAvatar, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Text(item.uploader.take(1).uppercase(), fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                VideoTitle(item.title, 15, 21)
                val meta = listOf(item.uploader, com.wetube.app.data.MoreSources.label(item.url),
                    compactViews(item.viewCount).let { if (it.isEmpty()) "" else t("$it مشاهدة", "$it views") }, shortAge(item))
                    .filter { it.isNotBlank() }.joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            }
            if (actions != null) MoreMenu(item, actions)
        }
    }
}
