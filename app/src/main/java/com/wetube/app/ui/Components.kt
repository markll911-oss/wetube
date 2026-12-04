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
fun Thumb(url: String?, duration: Long, modifier: Modifier = Modifier, audio: Boolean = false, progressKey: String? = null) {
    val progressMap by com.wetube.app.data.LibraryStore.progress.collectAsState()
    val watched = progressKey?.let { progressMap[it] }
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .shadow(6.dp, RoundedCornerShape(16.dp), clip = false)
            .clip(RoundedCornerShape(16.dp))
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
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }
        if (watched != null && watched > 0f) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x66000000)))
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(watched).height(4.dp).background(MaterialTheme.colorScheme.secondary))
        }
    }
}

@Composable
fun VideoCard(item: VideoItem, onClick: () -> Unit, actions: VideoActions?, modifier: Modifier = Modifier) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.97f else 1f, label = "press")
    Column(modifier.graphicsLayer { scaleX = scale; scaleY = scale }.clip(RoundedCornerShape(18.dp))
        .clickable(interactionSource = src, indication = androidx.compose.foundation.LocalIndication.current, onClick = onClick).padding(8.dp)) {
        Thumb(item.thumbnail, item.durationSec, Modifier.fillMaxWidth(), item.localIsAudio, item.key)
        Row(Modifier.padding(top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 15.sp)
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
        modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(16.dp))
            .background(if (highlighted) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(item.thumbnail, item.durationSec, Modifier.width(150.dp), item.localIsAudio, item.key)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 14.sp)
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
    Text(text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = modifier.padding(horizontal = 12.dp, vertical = 10.dp))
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

/** A small drawn illustration for empty pages: soft glowing disc, orbiting dots and the page's icon. */
@Composable
fun EmptyArt(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val primary = MaterialTheme.colorScheme.primary
    val second = MaterialTheme.colorScheme.secondary
    val float = androidx.compose.animation.core.rememberInfiniteTransition(label = "empty")
    val dy by float.animateFloat(-6f, 6f, androidx.compose.animation.core.infiniteRepeatable(
        androidx.compose.animation.core.tween(1800), androidx.compose.animation.core.RepeatMode.Reverse), label = "dy")
    Box(Modifier.size(170.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val c = center; val r = size.minDimension / 2
            drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(primary.copy(alpha = 0.35f), primary.copy(alpha = 0.0f)), c, r), r, c)
            drawCircle(primary.copy(alpha = 0.18f), r * 0.55f, c)
            drawCircle(primary.copy(alpha = 0.5f), r * 0.55f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx(),
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 12f))))
            drawCircle(second, 6.dp.toPx(), androidx.compose.ui.geometry.Offset(c.x + r * 0.72f, c.y - r * 0.38f))
            drawCircle(primary, 4.dp.toPx(), androidx.compose.ui.geometry.Offset(c.x - r * 0.75f, c.y + r * 0.30f))
            drawCircle(second.copy(alpha = 0.6f), 3.dp.toPx(), androidx.compose.ui.geometry.Offset(c.x - r * 0.35f, c.y - r * 0.78f))
        }
        Box(Modifier.offset(y = dy.dp).size(76.dp).clip(androidx.compose.foundation.shape.CircleShape)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(primary, primary.copy(alpha = 0.7f)))),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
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
 * Full-width feed card: big edge-to-edge thumbnail, bold title, channel avatar with
 * views and age, and quick actions (save, download, share, more).
 */
@Composable
fun FeedCard(item: VideoItem, onClick: () -> Unit, actions: VideoActions?, edgeToEdge: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(if (edgeToEdge) 0.dp else 16.dp)
    Column(
        modifier.fillMaxWidth().padding(bottom = 14.dp)
            .then(if (edgeToEdge) Modifier else Modifier.padding(horizontal = 6.dp))
            .clip(RoundedCornerShape(if (edgeToEdge) 0.dp else 18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).sharedVideo(item.url).clip(shape).background(Color.Black)) {
            if (item.thumbnail != null) coil.compose.AsyncImage(item.thumbnail, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
            val d = formatDuration(item.durationSec)
            if (d.isNotEmpty()) Text(
                d, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
            )
            val progressMap by com.wetube.app.data.LibraryStore.progress.collectAsState()
            val watched = progressMap[item.key]
            if (watched != null && watched > 0f) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color(0x66FFFFFF)))
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(watched).height(3.dp).background(MaterialTheme.colorScheme.primary))
            }
        }
        Text(
            item.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
            fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp),
        )
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .clickable(enabled = item.uploaderUrl != null && actions != null) { item.uploaderUrl?.let { actions?.onOpenChannel?.invoke(it) } },
                contentAlignment = Alignment.Center,
            ) {
                if (item.uploaderAvatar != null) coil.compose.AsyncImage(item.uploaderAvatar, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Text(item.uploader.take(1).uppercase(), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                if (item.uploader.isNotBlank()) Text(item.uploader, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Default, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val meta = listOf(if (com.wetube.app.data.Dailymotion.isDm(item.url)) "Dailymotion" else "", compactViews(item.viewCount).let { if (it.isEmpty()) "" else "▷ $it" }, shortAge(item)).filter { it.isNotBlank() }.joinToString("   ")
                if (meta.isNotBlank()) Text(meta, maxLines = 1, fontSize = 14.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Default, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (actions != null) {
                IconButton(onClick = { actions.onAddToPlaylist(item) }) { Icon(Icons.Outlined.BookmarkBorder, t("حفظ", "Save")) }
                MoreMenu(item, actions)
            }
        }
    }
}
