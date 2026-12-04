package com.wetube.app.ui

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
import androidx.compose.foundation.lazy.grid.items as gridItems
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

/** Channels you follow (YouTube and Dailymotion, no account) and their newest videos. */
@Composable
fun SubscriptionsScreen(actions: VideoActions, onOpen: (VideoItem) -> Unit, onSettings: () -> Unit) {
    val subs by LibraryStore.subscriptions.collectAsState()
    var feed by remember { mutableStateOf<List<VideoItem>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(subs, refresh) {
        feed = null
        feed = if (subs.isEmpty()) emptyList() else runCatching { YouTubeRepo.feed(subs) }.getOrDefault(emptyList())
    }
    val phone = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(340.dp), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = if (phone) 0.dp else 8.dp, end = if (phone) 0.dp else 8.dp, bottom = 12.dp)) {
        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t("الاشتراكات", "Subscriptions"), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { refresh++ }) { Icon(Icons.Default.Refresh, t("تحديث", "Refresh")) }
                GearButton(onSettings)
            }
        }
        if (subs.isEmpty()) {
            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { EmptyHint(t("ما عندك اشتراكات بعد. افتح أي قناة (من يوتيوب أو Dailymotion) واضغط «اشتراك»، وتطلع آخر فيديوهاتها هنا بدون حساب.",
                "No subscriptions yet. Open any channel (YouTube or Dailymotion) and tap \"Subscribe\"; its newest videos appear here, no account needed."), icon = androidx.compose.material.icons.Icons.Default.Subscriptions) }
            return@LazyVerticalGrid
        }
        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(vertical = 8.dp)) {
                items(subs, key = { it.url }) { c ->
                    Column(Modifier.width(72.dp).clickable { actions.onOpenChannel(c.url) }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(60.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                            if (c.avatar != null) AsyncImage(c.avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            else Text(c.name.take(1).uppercase(), fontWeight = FontWeight.Bold)
                        }
                        Text(c.name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
        val f = feed
        if (f == null) items(4) { VideoCardSkeleton() }
        else if (f.isEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { EmptyHint(t("ما قدرنا نجيب فيديوهات الحين، جرّب «تحديث».", "Couldn't load videos right now, try Refresh."), icon = androidx.compose.material.icons.Icons.Default.CloudOff) }
        else gridItems(f, key = { "s" + it.url }) { v -> FeedCard(v, { onOpen(v) }, actions, edgeToEdge = phone) }
    }
}
