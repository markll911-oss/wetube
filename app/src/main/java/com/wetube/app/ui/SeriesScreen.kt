package com.wetube.app.ui

import androidx.compose.material.icons.filled.Movie
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.wetube.app.data.Episodes
import com.wetube.app.data.VideoItem
import com.wetube.app.data.t

/** A card in search results that stands for a whole series. */
@Composable
fun SeriesCard(g: Episodes.Group, modifier: Modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(CardRadius),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier,
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                AsyncImage(g.thumbnail, null, Modifier.width(150.dp).size(150.dp, 84.dp).clip(RoundedCornerShape(ThumbRadius)), contentScale = ContentScale.Crop)
                Surface(color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.7f), shape = RoundedCornerShape(topStart = ThumbRadius, bottomEnd = ThumbRadius),
                    modifier = Modifier.align(Alignment.BottomEnd)) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistPlay, null, Modifier.padding(4.dp).size(22.dp), tint = androidx.compose.ui.graphics.Color.White)
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(t("مسلسل", "Series"), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Text(g.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(t("اضغط لعرض كل الحلقات بالترتيب", "Tap to see all episodes in order"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** All episodes of a series, in order. */
@Composable
fun SeriesScreen(seed: VideoItem, actions: VideoActions, onBack: () -> Unit,
                 onPlayList: (List<VideoItem>, Int, Boolean) -> Unit) {
    var eps by remember(seed.url) { mutableStateOf<List<Pair<Int, VideoItem>>?>(null) }
    var searching by remember(seed.url) { mutableStateOf(true) }
    var askDownload by remember { mutableStateOf(false) }
    LaunchedEffect(seed.url) {
        searching = true
        val all = runCatching { Episodes.find(seed, rounds = 8) { partial -> eps = partial } }.getOrDefault(emptyList())
        eps = all.ifEmpty { eps?.takeIf { it.isNotEmpty() } ?: listOfNotNull(Episodes.number(seed.title)?.let { it to seed }) }
        searching = false
    }
    val list = eps
    val videos = list?.map { it.second } ?: emptyList()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(Modifier.padding(8.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("رجوع", "Back")) }
                Text(Episodes.seriesName(seed.title), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp))
                if (list != null) {
                    val last = list.maxOfOrNull { it.first } ?: 0
                    val gaps = (1..last).count { n -> list.none { it.first == n } }
                    Text(t("${list.size} حلقة", "${list.size} episodes") +
                        (if (searching) t(" · جاري البحث عن الحلقات الناقصة في يوتيوب وDailymotion وOK.ru وVK وOdysee وarchive.org…", " · finding missing episodes on YouTube, Dailymotion, OK.ru, VK, Odysee and archive.org…")
                         else if (gaps > 0) t(" · ما لقيت $gaps حلقة", " · $gaps not found") else ""),
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                    if (searching) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp))
                }
                if (videos.isNotEmpty()) Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onPlayList(videos, 0, false) }) { Icon(Icons.Default.PlayArrow, null); Text(t(" تشغيل من الحلقة الأولى", " Play from episode 1")) }
                    OutlinedButton(onClick = { onPlayList(videos, 0, true) }) { Icon(Icons.Default.Headphones, null); Text(t(" صوت فقط", " Audio only")) }
                }
                if (videos.size >= 2 && !searching) OutlinedButton(onClick = { askDownload = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Icon(Icons.Default.Download, null); Text(t(" تحميل المسلسل كامل (${videos.size} حلقة)", " Download whole series (${videos.size} episodes)"))
                }
                if (askDownload) DownloadSeriesDialog(Episodes.seriesName(seed.title), videos) { askDownload = false }
            }
        }
        if (list == null) {
            item { Text(t("جاري جمع الحلقات…", "Collecting episodes…"), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(6) { VideoCardSkeleton(Modifier.padding(8.dp)) }
        } else if (list.isEmpty()) item { EmptyHint(t("ما لقيت حلقات لهذا المسلسل", "No episodes found"), icon = androidx.compose.material.icons.Icons.Default.Movie) }
        else itemsIndexed(list, key = { _, e -> e.second.url }) { i, (n, v) ->
            Row(Modifier.fillMaxWidth().clickable { onPlayList(videos, i, false) }.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("$n", fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(36.dp), color = MaterialTheme.colorScheme.primary)
                Thumb(v.thumbnail, v.durationSec, Modifier.width(150.dp), progressKey = v.key)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(t("الحلقة $n", "Episode $n"), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (v.uploader.isNotBlank()) Text(v.uploader, maxLines = 1, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                MoreMenu(v, actions)
            }
        }
    }
}


/** Downloads every episode in order and keeps them together in a playlist named after the series. */
@Composable
private fun DownloadSeriesDialog(name: String, episodes: List<VideoItem>, onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val choices = listOf(
        Triple(t("فيديو 720p", "Video 720p"), com.wetube.app.data.DownloadKind.VIDEO, 720),
        Triple(t("فيديو 480p (أصغر حجم)", "Video 480p (smaller)"), com.wetube.app.data.DownloadKind.VIDEO, 480),
        Triple(t("فيديو 360p (أقل حجم)", "Video 360p (smallest)"), com.wetube.app.data.DownloadKind.VIDEO, 360),
        Triple(t("صوت فقط MP3", "Audio only MP3"), com.wetube.app.data.DownloadKind.MP3, 0),
    )
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("تحميل المسلسل كامل", "Download whole series")) },
        text = {
            Column {
                Text(t("$name · ${episodes.size} حلقة. تتحمل وحدة ورا الثانية بالترتيب، وتنحط في قائمة باسم المسلسل في «قوائمي»، وتبقى ظاهرة في التحميلات بعد.",
                    "$name · ${episodes.size} episodes. They download one after another in order, go into a playlist named after the series, and stay in Downloads too."),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                choices.forEach { (label, kind, h) ->
                    Row(Modifier.fillMaxWidth().clickable {
                        val lib = com.wetube.app.data.LibraryStore
                        val have = lib.downloads.value.filter { d -> (kind == com.wetube.app.data.DownloadKind.VIDEO) == (d.kind == com.wetube.app.data.DownloadKind.VIDEO) }
                            .associateBy { it.sourceUrl }
                        val ordered = episodes.map { e -> have[e.url]?.toVideoItem() ?: e }
                        val pl = lib.playlists.value.firstOrNull { it.keep && it.name == name }
                            ?: lib.createPlaylist(name, ordered, keep = true)
                        ordered.forEach { v -> if (v.isLocal) lib.addLocalToPlaylist(pl.id, v) }
                        val todo = ordered.filter { !it.isLocal }
                        todo.forEach { e -> com.wetube.app.download.DownloadQueue.enqueue(ctx, e, kind, h, pl.id) }
                        android.widget.Toast.makeText(ctx, t("بدأ تحميل ${todo.size} حلقة ← «$name»", "Downloading ${todo.size} episodes → \"$name\""), android.widget.Toast.LENGTH_LONG).show()
                        onDismiss()
                    }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (kind == com.wetube.app.data.DownloadKind.MP3) Icons.Default.Headphones else Icons.Default.Download, null, tint = MaterialTheme.colorScheme.primary)
                        Text("  $label", fontSize = 16.sp)
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(t("إلغاء", "Cancel")) } },
    )
}
