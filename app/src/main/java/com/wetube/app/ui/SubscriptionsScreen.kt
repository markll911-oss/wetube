package com.wetube.app.ui

import androidx.compose.foundation.border

import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.wetube.app.data.LibraryStore
import com.wetube.app.data.VideoItem
import com.wetube.app.data.YouTubeRepo
import com.wetube.app.data.t

/**
 * Subscriptions: a row of your channels on top; the chosen channel opens below in the channel layout
 * (Home with one section per series, Videos, Live, Shows). "All" shows the newest videos of every channel.
 */
@Composable
fun SubscriptionsScreen(actions: VideoActions, onOpen: (VideoItem) -> Unit, onSettings: () -> Unit,
                        onPlayList: (List<VideoItem>, Int, Boolean) -> Unit = { _, _, _ -> }, onOpenSeries: (VideoItem) -> Unit = {}) {
    val subs by LibraryStore.subscriptions.collectAsState()
    var selected by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val current = subs.firstOrNull { it.url == selected }?.url ?: if (selected == "") null else subs.firstOrNull()?.url
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t("الاشتراكات", "Subscriptions"), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            GearButton(onSettings)
        }
        if (subs.isEmpty()) {
            EmptyHint(t("ما عندك اشتراكات بعد. افتح أي قناة (من يوتيوب أو Dailymotion) واضغط «اشتراك»، وتطلع هنا بنفس شكل صفحة القناة.",
                "No subscriptions yet. Open any channel (YouTube or Dailymotion) and tap \"Subscribe\"; it shows up here as a channel page."),
                icon = androidx.compose.material.icons.Icons.Default.Subscriptions)
            return@Column
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(vertical = 8.dp)) {
            item(key = "all") {
                val on = current == null
                Column(Modifier.width(64.dp).clickable { selected = "" }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(56.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHighest),
                        contentAlignment = Alignment.Center) {
                        Text(t("الكل", "All"), fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface)
                    }
                    Text(t("الكل", "All"), fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp),
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                }
            }
            items(subs, key = { it.url }) { c ->
                val on = c.url == current
                Column(Modifier.width(64.dp).clickable { selected = c.url }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(56.dp).clip(CircleShape)
                        .then(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                        if (c.avatar != null) AsyncImage(c.avatar, null, Modifier.fillMaxSize().padding(if (on) 3.dp else 0.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                        else Text(c.name.take(1).uppercase(), fontWeight = FontWeight.Bold)
                    }
                    Text(c.name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        if (current != null) androidx.compose.runtime.key(current) {
            ChannelScreen(current, actions, {}, onOpen, onPlayList, onOpenSeries, embedded = true)
        } else AllFeed(subs, actions, onOpen)
    }
}

@Composable
private fun AllFeed(subs: List<com.wetube.app.data.Channel>, actions: VideoActions, onOpen: (VideoItem) -> Unit) {
    var feed by remember { mutableStateOf<List<VideoItem>?>(null) }
    LaunchedEffect(subs) { feed = null; feed = runCatching { YouTubeRepo.feed(subs) }.getOrDefault(emptyList()) }
    val f = feed
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
        if (f == null) items(4) { VideoCardSkeleton() }
        else if (f.isEmpty()) item { EmptyHint(t("ما قدرنا نجيب فيديوهات الحين.", "Couldn't load videos right now."), icon = androidx.compose.material.icons.Icons.Default.CloudOff) }
        else items(f, key = { "s" + it.url }) { v -> CompactVideoRow(v, { onOpen(v) }, actions) }
    }
}
