package com.wetube.app.ui

import com.wetube.app.data.t
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.wetube.app.data.LibraryStore
import com.wetube.app.data.VideoItem
import com.wetube.app.data.YouTubeRepo
import kotlinx.coroutines.launch

private fun subs(n: Long): String = when {
    n < 0 -> ""
    n >= 1_000_000 -> t("%.1f مليون مشترك", "%.1fM subscribers").format(n / 1_000_000.0)
    n >= 1_000 -> t("%.0f ألف مشترك", "%.0fK subscribers").format(n / 1_000.0)
    else -> t("$n مشترك", "$n subscribers")
}

@Composable
fun ChannelScreen(url: String, actions: VideoActions, onBack: () -> Unit, onOpen: (VideoItem) -> Unit,
                  onPlayList: (List<VideoItem>, Int, Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var page by remember(url) { mutableStateOf<YouTubeRepo.ChannelPage?>(null) }
    var videos by remember(url) { mutableStateOf<List<VideoItem>>(emptyList()) }
    var next by remember(url) { mutableStateOf<org.schabi.newpipe.extractor.Page?>(null) }
    var error by remember(url) { mutableStateOf<String?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var dmNext by remember(url) { mutableStateOf(0) }
    val subsList by LibraryStore.subscriptions.collectAsState()
    val grid = rememberLazyGridState()

    LaunchedEffect(url) {
        runCatching { YouTubeRepo.channel(url) }
            .onSuccess { page = it; videos = it.videos; next = it.next; dmNext = it.dmNext }
            .onFailure { error = it.message ?: t("تعذّر فتح القناة", "Could not open the channel") }
    }
    LaunchedEffect(grid, page) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            val p = page ?: return@collect
            if (!loadingMore && dmNext > 0 && last >= grid.layoutInfo.totalItemsCount - 6) {
                val user = com.wetube.app.data.Dailymotion.userOf(url) ?: return@collect
                loadingMore = true
                scope.launch {
                    runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.wetube.app.data.Dailymotion.channelVideos(user, dmNext) } }
                        .onSuccess { (more, has) -> videos = (videos + more).distinctBy { it.url }; dmNext = if (has) dmNext + 1 else 0 }
                        .onFailure { dmNext = 0 }
                    loadingMore = false
                }
                return@collect
            }
            val n = next ?: return@collect
            val tab = p.tab ?: return@collect
            if (!loadingMore && last >= grid.layoutInfo.totalItemsCount - 6) {
                loadingMore = true
                scope.launch {
                    runCatching { YouTubeRepo.channelMore(tab, n) }.onSuccess { (more, nx) ->
                        videos = (videos + more).distinctBy { it.url }; next = nx
                    }
                    loadingMore = false
                }
            }
        }
    }

    LazyVerticalGrid(GridCells.Adaptive(280.dp), Modifier.fillMaxSize(), state = grid, contentPadding = PaddingValues(8.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("رجوع", "Back")) }
                }
                page?.banner?.let {
                    AsyncImage(it, null, Modifier.fillMaxWidth().aspectRatio(6f).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop)
                }
                val p = page
                if (p != null) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(p.channel.avatar, null, Modifier.size(72.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(p.channel.name, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text(subs(p.subscribers), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val subscribed = subsList.any { it.url == p.channel.url }
                        if (subscribed) OutlinedButton(onClick = { LibraryStore.toggleSubscription(p.channel) }) { Text(t("مشترك ✓", "Subscribed ✓")) }
                        else Button(onClick = { LibraryStore.toggleSubscription(p.channel) }) { Text(t("اشتراك", "Subscribe")) }
                    }
                    if (videos.isNotEmpty()) Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onPlayList(videos, 0, false) }) { Icon(Icons.Default.PlayArrow, null); Text(t(" تشغيل الكل", " Play all")) }
                        OutlinedButton(onClick = { onPlayList(videos, 0, true) }) { Icon(Icons.Default.Headphones, null); Text(t(" صوت فقط", " Audio only")) }
                    }
                } else if (error != null) EmptyHint(t("حدث خطأ: $error", "Error: $error"))
            }
        }
        if (page == null && error == null) items(8) { VideoCardSkeleton() }
        items(videos, key = { it.url }) { v -> FeedCard(v, { onOpen(v) }, actions, edgeToEdge = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600) }
        if (loadingMore) items(2) { VideoCardSkeleton() }
    }
}
