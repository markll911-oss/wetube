package com.wetube.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.wetube.app.data.VideoItem
import com.wetube.app.data.formatDuration
import com.wetube.app.data.t
import kotlin.math.absoluteValue

private val HeroShape = RoundedCornerShape(24.dp)
private const val HeroRatio = 16f / 10f

/** Phones: the card nearly fills the screen and the next one peeks in. Wide screens: a fixed, comfortable size. */
private fun heroWidth(screen: Dp): Dp = if (screen < 600.dp) screen - 56.dp else 480.dp

/** The big carousel that opens the home page. It moves only when the user swipes it. */
@Composable
fun Featured(items: List<VideoItem>, onOpen: (VideoItem) -> Unit) {
    val pager = rememberPagerState { items.size }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        val full = maxWidth
        val side = if (full < 600.dp) 28.dp else 8.dp
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalPager(pager, contentPadding = PaddingValues(horizontal = side), pageSpacing = 4.dp,
                pageSize = PageSize.Fixed(heroWidth(full)), key = { items[it].url }) { i ->
                HeroCard(items[i], Modifier.graphicsLayer {
                    // The neighbours sit slightly behind the card in the middle.
                    val off = ((pager.currentPage - i) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                    val k = 1f - 0.07f * off
                    scaleX = k; scaleY = k; alpha = 1f - 0.35f * off
                }) { onOpen(items[i]) }
            }
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(items.size) { i ->
                    val on = pager.currentPage == i
                    val w by animateDpAsState(if (on) 20.dp else 6.dp, tween(180), label = "dot")
                    Box(Modifier.height(6.dp).width(w).clip(CircleShape)
                        .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline))
                }
            }
        }
    }
}

@Composable
private fun HeroCard(item: VideoItem, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.fillMaxWidth().aspectRatio(HeroRatio).pressable(HeroShape, onClick).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        if (item.thumbnail != null) AsyncImage(item.thumbnail, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        // Dark enough under the words for white text on any picture.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 0.62f to Color(0xB30A1415), 1f to Color(0xF20A1415))))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(item.title, color = Color.White, fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                val meta = listOf(formatDuration(item.durationSec),
                    compactViews(item.viewCount).let { if (it.isEmpty()) "" else t("$it مشاهدة", "$it views") }, shortAge(item)).filter { it.isNotBlank() }
                if (meta.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    meta.forEach {
                        Text(it, color = Color.White, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, softWrap = false,
                            modifier = Modifier.background(Color(0x33FFFFFF), CircleShape).padding(horizontal = 9.dp, vertical = 2.dp))
                    }
                }
            }
            Box(Modifier.size(46.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

/** Holds the carousel's place while it loads, so the page doesn't jump. */
@Composable
fun FeaturedSkeleton() {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 18.dp), contentAlignment = if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600) Alignment.TopCenter else Alignment.TopStart) {
        Box(Modifier.width(heroWidth(maxWidth)).aspectRatio(HeroRatio).clip(HeroShape).background(shimmerBrush()))
    }
}

/** A topic on the home page: a pill that fills with the text color when chosen. */
@Composable
fun TopicPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (selected) scheme.onSurface else scheme.surfaceContainerHighest, tween(160), label = "pill")
    Box(Modifier.height(40.dp).clip(CircleShape).background(fill).clickable(onClick = onClick)
        .semantics { this.selected = selected }.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 14.sp, maxLines = 1, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) scheme.surface else scheme.onSurface)
    }
}
