package com.wetube.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wetube.app.data.LiveTv
import com.wetube.app.data.VideoItem
import com.wetube.app.data.t

/** Live now: Arabic TV channels and live movie channels on YouTube. */
@Composable
fun LiveScreen(actions: VideoActions, onBack: () -> Unit, onOpen: (VideoItem) -> Unit) {
    var tv by remember { mutableStateOf<List<VideoItem>?>(null) }
    var movies by remember { mutableStateOf<List<VideoItem>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val extra = remember(LiveTv.sections) { LiveTv.sections }
    val extraLists = remember(extra) { androidx.compose.runtime.mutableStateMapOf<Int, List<VideoItem>?>() }
    extra.forEachIndexed { i, s ->
        LaunchedEffect(refresh, s) { extraLists[i] = null; extraLists[i] = runCatching { LiveTv.load(s, force = refresh > 0) }.getOrDefault(emptyList()) }
    }
    // Refresh (↻) asks again; otherwise results from the last 10 minutes are reused.
    LaunchedEffect(refresh) { tv = null; tv = runCatching { LiveTv.tv(force = refresh > 0) }.getOrDefault(emptyList()) }
    LaunchedEffect(refresh) { movies = null; movies = runCatching { LiveTv.movies(force = refresh > 0) }.getOrDefault(emptyList()) }
    val phone = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
    LazyVerticalGrid(GridCells.Adaptive(340.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("رجوع", "Back")) }
                Text(t("مباشر الآن", "Live now"), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { refresh++ }) { Icon(Icons.Default.Refresh, t("تحديث", "Refresh")) }
            }
        }
        section(t("القنوات التلفزيونية", "TV channels"), tv, actions, onOpen, phone)
        section(t("قنوات الأفلام والمسلسلات", "Movie and series channels"), movies, actions, onOpen, phone)
        // Hindi, Urdu and Bengali: official channels (list kept online, so it updates by itself).
        extra.forEachIndexed { i, s -> section(t(s.ar, s.en), extraLists[i], actions, onOpen, phone, live = s.type == "live") }
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.section(
    title: String, list: List<VideoItem>?, actions: VideoActions, onOpen: (VideoItem) -> Unit, phone: Boolean,
    live: Boolean = true,
) {
    item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle(title + (list?.let { " (${it.size})" } ?: "")) }
    when {
        list == null -> items(4) { VideoCardSkeleton() }
        list.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyHint(if (live) t("ما فيه بث مباشر الحين، جرّب «تحديث».", "Nothing live right now, try Refresh.")
                else t("ما قدرنا نجيب الفيديوهات الحين، جرّب «تحديث».", "Couldn't load videos right now, try Refresh."), icon = Icons.Default.LiveTv)
        }
        else -> items(list, key = { title + it.url }) { v -> FeedCard(v, { onOpen(v) }, actions, edgeToEdge = phone) }
    }
}
