package com.wetube.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import com.wetube.app.data.Episodes
import com.wetube.app.data.LibraryStore
import com.wetube.app.data.VideoItem
import com.wetube.app.data.YouTubeRepo
import com.wetube.app.data.t
import com.wetube.app.data.formatDuration
import kotlinx.coroutines.launch

private fun subs(n: Long): String = when {
    n < 0 -> ""
    n >= 1_000_000 -> t("%.1f مليون مشترك", "%.1fM subscribers").format(n / 1_000_000.0)
    n >= 1_000 -> t("%.0f ألف مشترك", "%.0fK subscribers").format(n / 1_000.0)
    else -> t("$n مشترك", "$n subscribers")
}

/** Channel page laid out like a video site: top bar, tabs, and on Home one section per series. */
@Composable
fun ChannelScreen(url: String, actions: VideoActions, onBack: () -> Unit, onOpen: (VideoItem) -> Unit,
                  onPlayList: (List<VideoItem>, Int, Boolean) -> Unit, onOpenSeries: (VideoItem) -> Unit = {}, embedded: Boolean = false) {
    val scope = rememberCoroutineScope()
    var page by remember(url) { mutableStateOf<YouTubeRepo.ChannelPage?>(null) }
    var videos by remember(url) { mutableStateOf<List<VideoItem>>(emptyList()) }
    var next by remember(url) { mutableStateOf<org.schabi.newpipe.extractor.Page?>(null) }
    var dmNext by remember(url) { mutableStateOf(0) }
    var error by remember(url) { mutableStateOf<String?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var tab by remember(url) { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val subsList by LibraryStore.subscriptions.collectAsState()
    val list = rememberLazyListState()
    // The channel's own playlists (one per series), with the first videos of each.
    var playlists by remember(url) { mutableStateOf<List<YouTubeRepo.PlaylistRef>?>(null) }
    var plVideos by remember(url) { mutableStateOf<Map<String, List<VideoItem>>>(emptyMap()) }
    var openList by remember(url) { mutableStateOf<YouTubeRepo.PlaylistRef?>(null) }
    var openVideos by remember { mutableStateOf<List<VideoItem>?>(null) }
    var descOpen by remember { mutableStateOf(false) }
    var live by remember(url) { mutableStateOf<List<VideoItem>?>(null) }
    var liveNext by remember(url) { mutableStateOf<org.schabi.newpipe.extractor.Page?>(null) }

    suspend fun more(): Boolean {
        val p = page ?: return false
        if (dmNext > 0) {
            val user = com.wetube.app.data.Dailymotion.userOf(url) ?: return false
            val r = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.wetube.app.data.Dailymotion.channelVideos(user, dmNext) } }.getOrNull()
            if (r == null) { dmNext = 0; return false }
            videos = (videos + r.first).distinctBy { it.url }; dmNext = if (r.second) dmNext + 1 else 0
            return true
        }
        val n = next ?: return false
        val tb = p.tab ?: return false
        val r = runCatching { YouTubeRepo.channelMore(tb, n) }.getOrNull() ?: return false
        videos = (videos + r.first).distinctBy { it.url }; next = r.second
        return true
    }
    fun loadMore() {
        if (loadingMore) return
        if (tab == 2) {
            val lt = page?.liveTab ?: return; val n = liveNext ?: return
            loadingMore = true
            scope.launch {
                runCatching { YouTubeRepo.channelMore(lt, n) }.onSuccess { (m, nx) -> live = ((live ?: emptyList()) + m).distinctBy { it.url }; liveNext = nx }
                loadingMore = false
            }
            return
        }
        loadingMore = true
        scope.launch { more(); loadingMore = false }
    }

    LaunchedEffect(url) {
        runCatching { YouTubeRepo.channel(url) }
            .onSuccess { page = it; videos = it.videos; next = it.next; dmNext = it.dmNext }
            .onFailure { error = it.message ?: t("تعذّر فتح القناة", "Could not open the channel") }
        val tabLh = page?.playlistsTab
        if (tabLh != null) {
            val pls = runCatching { YouTubeRepo.channelPlaylists(tabLh) }.getOrDefault(emptyList()).filter { it.count != 0L }
            playlists = pls
            val sem = kotlinx.coroutines.sync.Semaphore(3)
            kotlinx.coroutines.coroutineScope {
                pls.take(15).forEach { pl ->
                    launch {
                        sem.acquire()
                        try {
                            runCatching { YouTubeRepo.playlistVideos(pl.url) }.getOrNull()?.let { vs ->
                                if (vs.isNotEmpty()) plVideos = plVideos + (pl.url to vs)
                            }
                        } finally { sem.release() }
                    }
                }
            }
        } else playlists = emptyList()
        // No playlists (e.g. Dailymotion): read a few more pages and group the videos by series.
        if (playlists.isNullOrEmpty()) {
            loadingMore = true
            repeat(3) { if (!more()) return@repeat }
            loadingMore = false
        }
    }
    LaunchedEffect(tab, page) {
        val lt = page?.liveTab
        if (tab != 2 || live != null) return@LaunchedEffect
        if (lt == null) { if (page != null) live = emptyList(); return@LaunchedEffect }
        runCatching { YouTubeRepo.channelTab(lt) }.onSuccess { live = it.first; liveNext = it.second }.onFailure { live = emptyList() }
    }
    LaunchedEffect(openList) {
        openVideos = null
        val pl = openList ?: return@LaunchedEffect
        openVideos = plVideos[pl.url]
        openVideos = runCatching { YouTubeRepo.playlistVideos(pl.url, all = true) }.getOrNull() ?: openVideos ?: emptyList()
    }
    LaunchedEffect(list, tab) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (tab in 1..2 && last >= list.layoutInfo.totalItemsCount - 5) loadMore()
        }
    }

    val p = page
    val (series, other) = remember(videos) { Episodes.sections(videos) }
    val shownVideos = if (query.isBlank()) videos else videos.filter { it.title.contains(query.trim(), ignoreCase = true) }

    Column(Modifier.fillMaxSize()) {
        // Top bar: back, channel name (or search field), search.
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!embedded || openList != null || searching)
                IconButton(onClick = { if (openList != null) openList = null else if (searching) { searching = false; query = "" } else onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("رجوع", "Back")) }
            if (searching) OutlinedTextField(query, { query = it; tab = 1 }, singleLine = true, shape = RoundedCornerShape(50),
                placeholder = { Text(t("ابحث في القناة", "Search this channel")) }, modifier = Modifier.weight(1f).height(52.dp),
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, null) } })
            else Text(openList?.name ?: p?.channel?.name ?: "", fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
            if (!searching) IconButton(onClick = { searching = true }) { Icon(Icons.Default.Search, t("بحث", "Search")) }
        }
        androidx.activity.compose.BackHandler(enabled = openList != null) { openList = null }
        val ol = openList
        if (ol != null) {
            val vs = openVideos
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(t("${vs?.size ?: ol.count} فيديو", "${vs?.size ?: ol.count} videos"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!vs.isNullOrEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onPlayList(vs, 0, false) }) { Icon(Icons.Default.PlayArrow, null); Text(t(" تشغيل الكل", " Play all")) }
                            androidx.compose.material3.OutlinedButton(onClick = { onPlayList(vs, 0, true) }) { Icon(Icons.Default.Headphones, null); Text(t(" صوت فقط", " Audio only")) }
                        }
                    }
                }
                if (vs == null) items(6) { CompactSkeleton() }
                else items(vs.size, key = { "o" + vs[it].url + it }) { i -> CompactVideoRow(vs[i], { onPlayList(vs, i, false) }, actions) }
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
            if (!searching) item {
                Column {
                    p?.banner?.let {
                        AsyncImage(it, null, Modifier.fillMaxWidth().padding(horizontal = 12.dp).aspectRatio(6f).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                    }
                    if (p != null) Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(p.channel.avatar, null, Modifier.size(64.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(p.channel.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            val info = listOf(p.handle, subs(p.subscribers)).filter { it.isNotBlank() }.joinToString(" · ")
                            Text(info, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (p != null && !p.description.isNullOrBlank()) Text(p.description!!, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (descOpen) 20 else 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).clickable { descOpen = !descOpen })
                    if (p != null) {
                        val subscribed = subsList.any { it.url == p.channel.url }
                        if (subscribed) FilledTonalButton(onClick = { LibraryStore.toggleSubscription(p.channel) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { Text(t("مشترك", "Subscribed")) }
                        else Button(onClick = { LibraryStore.toggleSubscription(p.channel) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface)) {
                            Text(t("اشتراك", "Subscribe"), fontWeight = FontWeight.Bold)
                        }
                    } else if (error != null) EmptyHint(t("ما زبط التحميل: $error", "Couldn't load: $error"))
                }
            }
            // Tabs.
            item {
                val tabs = listOf(t("الرئيسية", "Home"), t("الفيديوهات", "Videos"), t("مباشر", "Live"), t("المسلسلات", "Shows"))
                Column(Modifier.padding(top = 8.dp)) {
                    LazyRow(contentPadding = PaddingValues(horizontal = 8.dp)) {
                        items(tabs.size) { i ->
                            Column(Modifier.clickable { tab = i }.padding(horizontal = 14.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(tabs[i], fontSize = 16.sp, fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Medium,
                                    color = if (tab == i) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                                Box(Modifier.padding(top = 8.dp).width(48.dp).height(3.dp).clip(RoundedCornerShape(2.dp))
                                    .background(if (tab == i) MaterialTheme.colorScheme.onSurface else Color.Transparent))
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                }
            }
            if (p == null && error == null) items(5) { CompactSkeleton() }
            when (tab) {
                0 -> {
                    // Newest video, big, at the top.
                    videos.firstOrNull()?.let { v -> item(key = "featured") {
                        FeedCard(v, { onOpen(v) }, actions)
                    } }
                    val pls = playlists
                    if (!pls.isNullOrEmpty()) {
                        pls.forEach { pl ->
                            val vs = plVideos[pl.url]
                            if (vs != null) item(key = "pl-" + pl.url) { SeriesSection(pl.name, vs, actions, { v -> onPlayList(vs, vs.indexOf(v).coerceAtLeast(0), false) }, null) { openList = pl } }
                        }
                        if (plVideos.size < minOf(pls.size, 15)) items(3) { CompactSkeleton() }
                    } else {
                        series.forEach { (name, eps) ->
                            item(key = "sec-$name") { SeriesSection(name, eps, actions, { v -> onPlayList(eps, eps.indexOf(v).coerceAtLeast(0), false) }, onOpenSeries) }
                        }
                        if (other.isNotEmpty()) item(key = "sec-other") {
                            SeriesSection(if (series.isEmpty()) t("أحدث الفيديوهات", "Latest videos") else t("فيديوهات أخرى", "Other videos"), other.drop(if (series.isEmpty()) 1 else 0), actions, onOpen, null) { tab = 1 }
                        }
                        if (loadingMore || playlists == null) items(2) { CompactSkeleton() }
                    }
                }
                1 -> {
                    if (searching && query.isNotBlank() && shownVideos.isEmpty()) item { EmptyHint(t("ما فيه نتائج في الفيديوهات المحملة من القناة", "No matches among the loaded videos")) }
                    items(shownVideos, key = { "v" + it.url }) { v -> CompactVideoRow(v, { onOpen(v) }, actions) }
                    if (loadingMore) items(3) { CompactSkeleton() }
                }
                2 -> {
                    val lv = live
                    when {
                        lv == null -> items(4) { CompactSkeleton() }
                        lv.isEmpty() -> item { EmptyHint(t("ما فيه بث مباشر في هذي القناة", "No live streams on this channel"), icon = androidx.compose.material.icons.Icons.Default.LiveTv) }
                        else -> items(lv, key = { "l" + it.url }) { v -> CompactVideoRow(v, { onOpen(v) }, actions) }
                    }
                    if (loadingMore) items(2) { CompactSkeleton() }
                }
                else -> {
                    val pls = playlists
                    if (!pls.isNullOrEmpty()) items(pls, key = { "pp" + it.url }) { pl ->
                        Row(Modifier.fillMaxWidth().clickable { openList = pl }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(160.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(ThumbRadius)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                                AsyncImage(pl.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                if (pl.count > 0) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color(0xCC000000), RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                    Text(t("${pl.count} فيديو", "${pl.count} videos"), color = Color.White, fontSize = 12.sp)
                                }
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(pl.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                Text(t("عرض القائمة كاملة", "View full playlist"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    } else if (series.isEmpty() && p != null && !loadingMore) item { EmptyHint(t("ما لقيت مسلسلات في هذي القناة", "No series found on this channel")) }
                    if (pls.isNullOrEmpty()) items(series, key = { "s" + it.first }) { (name, eps) ->
                        Row(Modifier.fillMaxWidth().clickable { onOpenSeries(eps.first()) }.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(160.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(ThumbRadius)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                                AsyncImage(eps.last().thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color(0xCC000000), RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                    Text(t("${eps.size} حلقة", "${eps.size} eps"), color = Color.White, fontSize = 12.sp)
                                }
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                Text(t("عرض كل الحلقات بالترتيب", "View all episodes in order"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One series on the channel's Home tab: title with ›, four episodes, and a chevron to show the rest. */
@Composable
private fun SeriesSection(name: String, eps: List<VideoItem>, actions: VideoActions, onOpen: (VideoItem) -> Unit,
                          onOpenSeries: ((VideoItem) -> Unit)?, onTitle: (() -> Unit)? = null) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().animateContentSize().padding(top = 14.dp)) {
        Row(Modifier.clickable { if (onOpenSeries != null) onOpenSeries(eps.first()) else onTitle?.invoke() }.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(name, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(26.dp))
        }
        val shown = if (expanded) eps else eps.take(4)
        shown.forEach { v -> CompactVideoRow(v, { onOpen(v) }, actions) }
        if (eps.size > 4) Box(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
            Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, t("المزيد", "More"), Modifier.size(28.dp))
        }
    }
}

/** List row: thumbnail on the side, two-line title, channel, "views · age", and the ⋯ menu. */
@Composable
fun CompactVideoRow(item: VideoItem, onClick: () -> Unit, actions: VideoActions?) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.weight(0.45f).aspectRatio(16f / 9f).clip(RoundedCornerShape(ThumbRadius)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            if (item.thumbnail != null) AsyncImage(item.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            val d = formatDuration(item.durationSec)
            if (d.isEmpty() && !item.isLocal) Row(Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0xFFCC0000), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(androidx.compose.material.icons.Icons.Default.Sensors, null, Modifier.size(12.dp), tint = Color.White)
                Text(t(" مباشر", " LIVE"), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            if (d.isNotEmpty()) Text(d, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color(0xCC000000), RoundedCornerShape(7.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
            val progressMap by LibraryStore.progress.collectAsState()
            val w = progressMap[item.key]
            if (w != null && w > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(w).height(3.dp).background(MaterialTheme.colorScheme.primary))
        }
        Column(Modifier.weight(0.55f).padding(start = 12.dp)) {
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
            if (item.uploader.isNotBlank()) Text(item.uploader, maxLines = 1, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            val meta = listOf(compactViews(item.viewCount), shortAge(item)).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) Text(meta, maxLines = 1, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (actions != null) MoreMenu(item, actions)
    }
}

@Composable
private fun CompactSkeleton() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Box(Modifier.weight(0.45f).aspectRatio(16f / 9f).clip(RoundedCornerShape(ThumbRadius)).background(MaterialTheme.colorScheme.surfaceContainerHighest))
        Column(Modifier.weight(0.55f).padding(start = 12.dp)) {
            Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest))
            Box(Modifier.padding(top = 8.dp).fillMaxWidth(0.6f).height(12.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest))
        }
    }
}
