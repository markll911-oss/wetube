package com.wetube.app.ui

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.CloudOff
import com.wetube.app.data.t
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wetube.app.data.LibraryStore
import com.wetube.app.data.SearchPage
import com.wetube.app.data.VideoItem
import com.wetube.app.data.YouTubeRepo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val moviesWords = Regex(
    "فيلم|افلام|أفلام|مسلسل|مسلسلات|حلقة|حلقه|الحلقة|الحلقه|سهرة|سهره|movie|film|series|episode|drama|season|web ?series",
    RegexOption.IGNORE_CASE,
)

/** A search for movies or series: the words say so, or the results are episodes of a series. */
private fun isMoviesQuery(q: String, results: List<VideoItem>) =
    moviesWords.containsMatchIn(q) || results.count { com.wetube.app.data.Episodes.number(it.title) != null } >= 3

/**
 * Movies and series searches: long videos first (20 minutes or more), then normal clips, and short clips
 * (under 4 minutes) last, each group in the order the search found them. Live or unknown length goes with the clips.
 */
private fun byLength(items: List<VideoItem>): List<VideoItem> = items.sortedBy { v ->
    when {
        v.durationSec >= 20 * 60 -> 0
        v.durationSec in 1 until 4 * 60 -> 2
        else -> 1
    }
}

/** Search + home feed. State lives here so it survives switching tabs. */
class HomeState {
    var query by mutableStateOf("")
    var shownQuery by mutableStateOf("")
    var results by mutableStateOf<List<VideoItem>>(emptyList())
    var page by mutableStateOf<SearchPage?>(null)
    var loading by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var trending by mutableStateOf<List<VideoItem>?>(null)
    var feed by mutableStateOf<List<VideoItem>?>(null)
    var feedFor by mutableStateOf<List<String>>(emptyList())
    /** Hide short clips in search results (keep videos of 20 minutes or more). */
    var fullOnly by mutableStateOf(false)
}

@Composable
private fun RowSection(title: String, items: List<VideoItem>, actions: VideoActions, onOpen: (VideoItem) -> Unit) {
    Column {
        SectionTitle(title)
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = PaddingValues(horizontal = 6.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
        ) {
            items(items.size, key = { items[it].key + title }) { i ->
                VideoCard(items[i], { onOpen(items[i]) }, actions, Modifier.width(260.dp))
            }
        }
    }
}

@Composable
fun HomeScreen(state: HomeState, actions: VideoActions, onOpen: (VideoItem) -> Unit,
               onOpenPlaylist: (String) -> Unit = {}, onPlayList: (List<VideoItem>, Int, Boolean) -> Unit = { _, _, _ -> },
               onSettings: () -> Unit = {}, onOpenSeries: (VideoItem) -> Unit = {}, onOpenLive: () -> Unit = {}) {
    val playlists by LibraryStore.playlists.collectAsState()
    val subs by LibraryStore.subscriptions.collectAsState()
    val progress by LibraryStore.progress.collectAsState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val history by LibraryStore.history.collectAsState()
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var fieldFocused by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState()

    fun search(q: String) {
        val text = q.trim()
        if (text.isEmpty()) return
        suggestions = emptyList()
        focus.clearFocus()
        val link = YouTubeRepo.normalizeVideoUrl(text)
        if (link != null) {
            onOpen(VideoItem(url = link, title = "…"))
            return
        }
        state.query = text
        state.shownQuery = text
        state.loading = true
        state.error = null
        scope.launch {
            runCatching { YouTubeRepo.search(text) }
                .onSuccess { state.page = it; state.results = com.wetube.app.data.dedupe(it.items) }
                .onFailure { state.error = it.message ?: t("تعذّر البحث", "Search failed"); state.results = emptyList() }
            state.loading = false
            grid.scrollToItem(0)
            // Searching for series: read two more pages so every series in the results gets its card.
            var pg = state.page
            if (pg != null && com.wetube.app.data.Episodes.groups(state.results).isNotEmpty()) repeat(2) {
                val cur = pg ?: return@repeat
                if (!cur.hasMore || state.shownQuery != text) return@repeat
                val more = runCatching { YouTubeRepo.searchMore(cur) }.getOrNull() ?: return@repeat
                if (state.shownQuery != text) return@repeat
                state.page = more; pg = more
                state.results = com.wetube.app.data.dedupe(state.results + more.items)
            }
        }
    }

    fun loadMore() {
        val p = state.page ?: return
        if (!p.hasMore) return
        if (state.loadingMore) return
        state.loadingMore = true
        scope.launch {
            runCatching { YouTubeRepo.searchMore(p) }.onSuccess {
                state.page = it
                state.results = com.wetube.app.data.dedupe(state.results + it.items)
            }
            state.loadingMore = false
        }
    }

    LaunchedEffect(Unit) {
        if (state.trending == null) state.trending = runCatching { YouTubeRepo.trending() }.getOrDefault(emptyList())
    }
    LaunchedEffect(subs) {
        val urls = subs.map { it.url }
        if (urls.isEmpty()) { state.feed = null; return@LaunchedEffect }
        if (state.feed == null || state.feedFor != urls) {
            state.feedFor = urls
            state.feed = runCatching { YouTubeRepo.feed(subs) }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(state.query, fieldFocused) {
        if (!fieldFocused || state.query.isBlank() || state.query == state.shownQuery) { suggestions = emptyList(); return@LaunchedEffect }
        delay(250)
        suggestions = YouTubeRepo.suggestions(state.query).take(8)
    }
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (state.shownQuery.isNotEmpty() && last >= grid.layoutInfo.totalItemsCount - 6) loadMore()
        }
    }

    val nowPlaying by com.wetube.app.player.PlayerConnection.state.collectAsState()
    var searchOpen by remember { mutableStateOf(false) }
    val searchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val showSearch = searchOpen || state.query.isNotEmpty() || state.shownQuery.isNotEmpty()
    Column(Modifier.fillMaxSize()) {
        // Top bar: the WeTube logo, then search and settings.
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.Image(
                androidx.compose.ui.res.painterResource(com.wetube.app.R.drawable.logo_round), "WeTube",
                Modifier.size(32.dp).clip(androidx.compose.foundation.shape.CircleShape),
            )
            // Two-tone wordmark: "Tube" in the amber of the logo's play triangle.
            Text(androidx.compose.ui.text.buildAnnotatedString {
                    append("We")
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = Amber)); append("Tube"); pop()
                }, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
                modifier = Modifier.padding(start = 8.dp).weight(1f),
                style = androidx.compose.ui.text.TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr))
            IconButton(onClick = {
                if (showSearch) { searchOpen = false; state.query = ""; state.shownQuery = ""; state.results = emptyList(); focus.clearFocus() }
                else searchOpen = true
            }) { Icon(if (showSearch) Icons.Default.Clear else Icons.Default.Search, t("بحث", "Search"), Modifier.size(26.dp)) }
            GearButton(onSettings)
        }
        // Topic chips, like a video site's home page.
        if (!searchOpen) {
            val topics = listOf(
                t("الكل", "All") to "", t("مسلسلات", "Series") to t("مسلسل مترجم الحلقة", "drama episode"),
                t("مسلسلات باكستانية", "Pakistani dramas") to "مسلسل باكستاني مترجم الحلقة",
                t("أغاني", "Music") to t("اغاني", "music"), t("أفلام", "Movies") to t("فيلم كامل", "full movie"),
                t("مباشر", "Live") to "\u0000live",
            )
            // Text tabs with an amber underline under the chosen one, over a hairline.
            Box {
            androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 8.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp)) {
                items(topics.size) { i ->
                    val (label, q) = topics[i]
                    val selected = if (q.isEmpty()) state.shownQuery.isEmpty() else state.shownQuery == q
                    Column(Modifier.clip(RoundedCornerShape(6.dp))
                        .clickable {
                            if (q == "\u0000live") onOpenLive()
                            else if (q.isEmpty()) { state.query = ""; state.shownQuery = ""; state.results = emptyList() }
                            else { search(q); state.query = "" }
                        }.padding(horizontal = 8.dp).padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.padding(top = 6.dp).height(2.dp).width(if (selected) 28.dp else 0.dp)
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(1.dp)))
                    }
                }
            }
            androidx.compose.material3.HorizontalDivider(Modifier.align(Alignment.BottomCenter), thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        LaunchedEffect(searchOpen) { if (searchOpen) runCatching { searchFocus.requestFocus() } }
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { KeyShortcuts.typing = false } }
        val searchAsk by KeyShortcuts.focusSearch.collectAsState()
        LaunchedEffect(searchAsk) { if (searchAsk > 0) { searchOpen = true; kotlinx.coroutines.delay(150); runCatching { searchFocus.requestFocus() } } }
        androidx.compose.animation.AnimatedVisibility(showSearch) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = { state.query = it },
                    placeholder = { Text(t("دوّر على فيديو، أو الصق رابط", "Search, or paste a link")) },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (state.query.isNotEmpty()) IconButton(onClick = { state.query = "" }) { Icon(Icons.Default.Clear, t("مسح", "Clear")) }
                            // Voice search (Arabic or English): the spoken words are searched right away.
                            VoiceSearchButton { spoken -> state.query = spoken; search(spoken) }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search(state.query) }),
                    modifier = Modifier.weight(1f).focusRequester(searchFocus)
                        .onFocusChanged { fieldFocused = it.isFocused; KeyShortcuts.typing = it.isFocused }
                        .onPreviewKeyEvent {
                            // Physical keyboard: Enter searches, Esc closes suggestions.
                            if (it.type == KeyEventType.KeyUp && (it.key == Key.Enter || it.key == Key.NumPadEnter)) {
                                search(state.query); true
                            } else if (it.type == KeyEventType.KeyUp && it.key == Key.Escape) {
                                suggestions = emptyList(); focus.clearFocus(); true
                            } else false
                        },
                )
              }
                if (suggestions.isNotEmpty()) {
                    Surface(tonalElevation = 6.dp, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        Column {
                            suggestions.forEach { s ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { state.query = s; search(s) }.padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("   $s")
                                }
                            }
                        }
                    }
                }
            }
        }
        }

        when {
            state.loading -> LazyVerticalGrid(GridCells.Adaptive(280.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp)) {
                items(12) { VideoCardSkeleton() }
            }
            state.error != null -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                EmptyHint(t("ما زبط البحث: ${state.error}", "Search didn't work: ${state.error}"), icon = androidx.compose.material.icons.Icons.Default.CloudOff)
                Button(onClick = { search(state.shownQuery) }) { Text(t("إعادة المحاولة", "Try again")) }
            }
            else -> {
                val showingSearch = state.shownQuery.isNotEmpty()
                val list = if (showingSearch) state.results.let { r ->
                    // "Full episodes": hide clips under 20 minutes (videos with unknown length stay).
                    if (state.fullOnly) r.filter { it.durationSec < 0 || it.durationSec >= 20 * 60 } else r
                }.let { r -> if (isMoviesQuery(state.shownQuery, r)) byLength(r) else r } else (state.trending ?: emptyList())
                val phone = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 340.dp),
                    state = grid,
                    contentPadding = PaddingValues(horizontal = if (phone) 0.dp else 8.dp, vertical = 4.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (showingSearch) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SectionTitle(t("نتائج: ${state.shownQuery}", "Results: ${state.shownQuery}"), Modifier.weight(1f))
                                androidx.compose.material3.FilterChip(
                                    selected = state.fullOnly,
                                    onClick = { state.fullOnly = !state.fullOnly },
                                    label = { Text(t("حلقات كاملة", "Full episodes")) },
                                    leadingIcon = if (state.fullOnly) { { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Check, null, Modifier.size(18.dp)) } } else null,
                                )
                                TextButton(onClick = { state.shownQuery = ""; state.query = ""; state.results = emptyList() }) { Text(t("الرئيسية", "Home")) }
                            }
                        }
                        val series = com.wetube.app.data.Episodes.groups(list)
                        if (series.size in 1..2) items(series.size, key = { "series" + series[it].seed.url }, span = { GridItemSpan(maxLineSpan) }) { i ->
                            SeriesCard(series[i]) { onOpenSeries(series[i].seed) }
                        } else if (series.size > 2) item(span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                SectionTitle(t("مسلسلات في النتائج (${series.size})", "Series in results (${series.size})"))
                                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 8.dp),
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                                    items(series.size, key = { "series" + series[it].seed.url }) { i ->
                                        SeriesCard(series[i], Modifier.width(330.dp)) { onOpenSeries(series[i].seed) }
                                    }
                                }
                            }
                        }
                    } else {
                        // The video that is playing now is already in the mini player, so it isn't listed again.
                        val playingKey = nowPlaying.current?.key
                        val cont = history.filter { it.key != playingKey && (progress[it.key] ?: 0f) in 0.01f..0.97f }.take(15)
                        if (cont.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { RowSection(t("تابع المشاهدة", "Continue watching"), cont, actions, onOpen) }
                        if (subs.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                            val f = state.feed
                            if (f == null) Column { SectionTitle(t("جديد من اشتراكاتك", "New from your subscriptions")); Row { repeat(3) { VideoCardSkeleton(Modifier.width(260.dp)) } } }
                            else if (f.isNotEmpty()) RowSection(t("جديد من اشتراكاتك", "New from your subscriptions"), f.take(30), actions, onOpen)
                        }
                        if (playlists.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                SectionTitle(t("قوائمي", "Playlists"))
                                androidx.compose.foundation.lazy.LazyRow(
                                    contentPadding = PaddingValues(horizontal = 6.dp),
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                                ) {
                                    items(playlists.size, key = { playlists[it].id }) { i ->
                                        val p = playlists[i]
                                        Column(Modifier.width(200.dp).clickable { onOpenPlaylist(p.id) }) {
                                            Thumb(p.items.firstOrNull()?.thumbnail, -1, Modifier.fillMaxWidth())
                                            Text(p.name, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
                                            Text(t("${p.items.size} عنصر", "${p.items.size} items"), fontSize = androidx.compose.ui.unit.TextUnit(12f, androidx.compose.ui.unit.TextUnitType.Sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                        val recent = history.filter { it !in cont }.take(15)
                        if (recent.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.weight(1f)) { RowSectionTitleOnly() }
                                    TextButton(onClick = { LibraryStore.clearHistory() }) { Text(t("مسح السجل", "Clear history")) }
                                }
                                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 6.dp)) {
                                    items(recent.size, key = { "h" + recent[it].url }) { i ->
                                        VideoCard(recent[i], { onOpen(recent[i]) }, actions, Modifier.width(240.dp))
                                    }
                                }
                            }
                        }
                    }
                    if (!showingSearch) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            if (state.trending == null) SectionTitle(t("رائج الآن", "Trending"))
                            else if (list.isEmpty()) EmptyHint(if (history.isEmpty()) t("دوّر على أي فيديو أو أغنية وتبدأ", "Look up any video or song to start") else "")
                            else SectionTitle(t("رائج الآن", "Trending"))
                        }
                    }
                    if (!showingSearch && state.trending == null) items(8) { VideoCardSkeleton() }
                    items(list, key = { it.url }) { v -> FeedCard(v, { onOpen(v) }, actions, edgeToEdge = phone) }
                    if (showingSearch && state.loadingMore) items(4) { VideoCardSkeleton() }
                    if (showingSearch && list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyHint(t("ما لقيت شي بهذا الاسم. جرّب كلمة ثانية.", "Nothing by that name. Try another word."), icon = androidx.compose.material.icons.Icons.Default.SearchOff) }
                }
            }
        }
    }
}


@Composable
private fun RowSectionTitleOnly() = SectionTitle(t("شاهدتَ مؤخرًا", "Recently watched"))
