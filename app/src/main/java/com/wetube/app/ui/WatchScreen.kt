package com.wetube.app.ui

import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.filled.Share
import com.wetube.app.data.t
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.wetube.app.data.VideoItem
import com.wetube.app.data.YouTubeRepo
import com.wetube.app.player.PlayerConnection
import com.wetube.app.player.toVideoItem

@OptIn(UnstableApi::class)
@Composable
fun PlayerSurface(fullscreen: Boolean, onToggleFullscreen: () -> Unit, modifier: Modifier = Modifier, pip: Boolean = false) {
    val controller by PlayerConnection.controller.collectAsState()
    val state by PlayerConnection.state.collectAsState()
    Box(modifier.background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                GesturePlayerView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    resizeMode = if (GesturePlayerView.fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowNextButton(true)
                    setShowPreviousButton(true)
                    setShowShuffleButton(true)
                    setShowSubtitleButton(false)
                    setRepeatToggleModes(
                        androidx.media3.common.util.RepeatModeUtil.REPEAT_TOGGLE_MODE_ONE or
                            androidx.media3.common.util.RepeatModeUtil.REPEAT_TOGGLE_MODE_ALL
                    )
                    controllerShowTimeoutMs = 3000
                    com.wetube.app.player.SeekPreview(this)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    // Keyboard: space = play/pause, arrows = seek, handled by PlayerView when focused.
                    requestFocus()
                    // A "quality" button in the player's own control bar (also in full screen).
                    findViewById<android.view.ViewGroup>(androidx.media3.ui.R.id.exo_basic_controls)?.let { bar ->
                        val dp = ctx.resources.displayMetrics.density
                        val btn = android.widget.TextView(ctx).apply {
                            text = "HD"
                            setTextColor(android.graphics.Color.WHITE)
                            textSize = 13f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            gravity = android.view.Gravity.CENTER
                            minWidth = (48 * dp).toInt()
                            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
                            contentDescription = com.wetube.app.data.t("الجودة", "Quality")
                            val ripple = android.util.TypedValue()
                            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                            setBackgroundResource(ripple.resourceId)
                            setOnClickListener { v -> player?.let { com.wetube.app.player.Quality.showMenu(v, it) } }
                        }
                        bar.addView(btn, 0, android.view.ViewGroup.LayoutParams((48 * dp).toInt().coerceAtLeast(android.view.ViewGroup.LayoutParams.WRAP_CONTENT), android.view.ViewGroup.LayoutParams.MATCH_PARENT))
                        tag = btn
                    }
                }
            },
            update = { view ->
                if (view.player !== controller) view.player = controller
                // Paused, ended or failed: keep the play button on screen.
                if (!pip && !state.isPlaying && !state.buffering && state.current != null) view.showController()
                view.keepScreenOn = state.isPlaying
                view.useController = !pip
                view.setFullscreenButtonState(fullscreen)
                view.setFullscreenButtonClickListener { onToggleFullscreen() }
                (view.tag as? android.widget.TextView)?.let { b ->
                    val p = controller
                    val h = p?.let { com.wetube.app.player.Quality.current(it) ?: com.wetube.app.player.Quality.playingHeight(it) } ?: 0
                    b.text = if (h > 0) "${h}p" else "HD"
                    b.visibility = if (state.audioOnly) android.view.View.GONE else android.view.View.VISIBLE
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        // The thumbnail stays over the player until the first frames play, so opening a video feels instant.
        var cover by remember(state.current?.url) { mutableStateOf(true) }
        LaunchedEffect(state.current?.url, state.isPlaying, state.buffering) {
            when {
                state.isPlaying && !state.buffering -> { kotlinx.coroutines.delay(250); cover = false }
                // Paused / ready / idle (e.g. a downloaded file): show the real player and its play button.
                !state.buffering -> { kotlinx.coroutines.delay(600); cover = false }
                // Never hide the controls for long, even if loading stalls.
                else -> { kotlinx.coroutines.delay(5000); cover = false }
            }
        }
        LaunchedEffect(state.error) { if (state.error != null) cover = false }
        androidx.compose.animation.AnimatedVisibility(
            visible = cover && !pip && !state.audioOnly && state.current?.thumbnail != null,
            enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(400)),
            modifier = Modifier.fillMaxSize(),
        ) {
            coil.compose.AsyncImage(state.current?.thumbnail, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        if (state.error != null && state.folderError) {
            Column(
                Modifier.align(Alignment.TopCenter).background(Color(0xAA8B0000)).padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(state.error!!, color = Color.White)
                androidx.compose.material3.Button(onClick = { com.wetube.app.data.FolderAccess.request() },
                    modifier = Modifier.padding(top = 6.dp)) { Text(t("اختيار المجلد", "Choose folder")) }
            }
        } else if (state.error != null) {
            Text(
                t("تعذّر التشغيل: ${state.error}", "Playback failed: ${state.error}"), color = Color.White,
                modifier = Modifier.align(Alignment.TopCenter).background(Color(0xAA8B0000)).padding(8.dp)
            )
        }
    }
}

@Composable
fun WatchScreen(actions: VideoActions, onOpen: (VideoItem) -> Unit, fullscreen: Boolean, onToggleFullscreen: () -> Unit) {
    val state by PlayerConnection.state.collectAsState()
    val controller by PlayerConnection.controller.collectAsState()
    val cur = state.current
    var related by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var details by remember { mutableStateOf<VideoItem?>(null) }
    var loading by remember { mutableStateOf(false) }
    var episodes by remember { mutableStateOf<List<Pair<Int, VideoItem>>>(emptyList()) }
    // Series: find the other episodes and list them in order (kept while moving between episodes).
    LaunchedEffect(cur?.url) {
        val c = cur ?: return@LaunchedEffect
        if (c.isLocal || com.wetube.app.data.Episodes.number(c.title) == null) { episodes = emptyList(); return@LaunchedEffect }
        if (episodes.any { it.second.url == c.url }) return@LaunchedEffect
        episodes = emptyList()
        episodes = com.wetube.app.data.Episodes.find(c) { partial -> episodes = partial }.ifEmpty { episodes }
        // Opened on its own (e.g. from search): the next episodes follow automatically.
        val i = episodes.indexOfFirst { it.second.url == c.url }
        if (i >= 0) com.wetube.app.player.PlayerConnection.continueSeries(c.url, episodes.drop(i + 1).map { it.second })
    }

    LaunchedEffect(cur?.url) {
        related = emptyList(); details = null
        val url = cur?.url ?: return@LaunchedEffect
        if (cur.isLocal || url.isBlank()) return@LaunchedEffect
        loading = true
        if (com.wetube.app.data.Dailymotion.isDm(url)) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                details = com.wetube.app.data.Dailymotion.details(url)
                related = com.wetube.app.data.Dailymotion.related(url)
            }
            loading = false
            return@LaunchedEffect
        }
        if (com.wetube.app.data.MoreSources.isExtra(url)) {
            // Odysee / OK.ru: details from the source itself; related videos = a search by the title.
            val d = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.wetube.app.data.MoreSources.details(url) }
            details = d?.let { it.copy(thumbnail = it.thumbnail ?: cur.thumbnail, uploader = it.uploader.ifBlank { cur.uploader }, viewCount = if (it.viewCount >= 0) it.viewCount else cur.viewCount) }
            related = runCatching { YouTubeRepo.search((d?.title ?: cur.title).take(60)).items.filter { it.url != url }.take(20) }.getOrDefault(emptyList())
            loading = false
            return@LaunchedEffect
        }
        runCatching { YouTubeRepo.streamInfo(url) }.onSuccess { info ->
            related = YouTubeRepo.related(info)
            details = YouTubeRepo.toItem(info)
        }
        loading = false
    }

    val shown = details ?: cur
    val colors = rememberArtColors(shown?.thumbnail ?: cur?.thumbnail, MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.primary)

    if (fullscreen) {
        if (state.audioOnly) MusicPlayer(colors, Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        else PlayerSurface(true, onToggleFullscreen, Modifier.fillMaxSize())
        return
    }

    // Queue snapshot (refreshes whenever the player state changes).
    val queue = remember(state) { PlayerConnection.queue().mapNotNull { it.toVideoItem() } }
    val playerSlot: @Composable (Boolean) -> Unit = { wideLayout ->
        androidx.compose.animation.Crossfade(state.audioOnly, label = "mode") { audio ->
            if (audio) MusicPlayer(colors, Modifier.fillMaxWidth())
            else PlayerSurface(false, onToggleFullscreen, Modifier.fillMaxWidth().aspectRatio(16f / 9f).sharedVideo(cur?.url).clip(RoundedCornerShape(if (wideLayout) 16.dp else 0.dp)))
        }
    }

    val backdropUrl = shown?.thumbnail ?: cur?.thumbnail
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (backdropUrl != null) coil.compose.AsyncImage(
            model = backdropUrl, contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.7f).blur(70.dp).graphicsLayer { alpha = 0.55f },
        )
        Box(Modifier.fillMaxSize().background(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to colors.deep.copy(alpha = 0.45f), 0.35f to MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                0.7f to MaterialTheme.colorScheme.background
            )
        ))
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight().padding(12.dp)) {
                    item { playerSlot(true) }
                    item { InfoBlock(shown, state.audioOnly, state.repeatMode, state.shuffle, actions, controller, onToggleFullscreen, colors.accent) }
                }
                LazyColumn(Modifier.width(400.dp).fillMaxHeight().padding(top = 12.dp, end = 8.dp)) {
                    sidePanel(queue, state.index, related, loading, actions, onOpen, episodes, cur?.url)
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                item { playerSlot(false) }
                item { Box(Modifier.padding(horizontal = 12.dp)) { InfoBlock(shown, state.audioOnly, state.repeatMode, state.shuffle, actions, controller, onToggleFullscreen, colors.accent) } }
                sidePanel(queue, state.index, related, loading, actions, onOpen, episodes, cur?.url)
            }
        }
    }
    }
}

private fun LazyListScope.sidePanel(
    queue: List<VideoItem>, index: Int, related: List<VideoItem>, loading: Boolean,
    actions: VideoActions, onOpen: (VideoItem) -> Unit,
    episodes: List<Pair<Int, VideoItem>> = emptyList(), currentUrl: String? = null,
) {
    if (episodes.size >= 2) {
        val list = episodes.map { it.second }
        val curIdx = episodes.indexOfFirst { it.second.url == currentUrl }.coerceAtLeast(0)
        item {
            Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(t("حلقات المسلسل (${episodes.size})", "Episodes (${episodes.size})"), Modifier.weight(1f))
                androidx.compose.material3.TextButton(onClick = { PlayerConnection.play(list, 0, false) }) {
                    Text(t("من الحلقة الأولى", "From episode 1"))
                }
            }
        }
        item {
            val rowState = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = (curIdx - 1).coerceAtLeast(0))
            androidx.compose.foundation.lazy.LazyRow(
                state = rowState,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(episodes, key = { _, e -> "e" + e.first + e.second.url }) { i, (n, v) ->
                    val isCur = v.url == currentUrl
                    Column(
                        Modifier.width(168.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (isCur) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            // Plays from this episode on, so the next episode follows automatically.
                            .clickable(enabled = !isCur) { PlayerConnection.play(list, i, false) }
                            .padding(6.dp),
                    ) {
                        Box {
                            Thumb(v.thumbnail, v.durationSec, Modifier.fillMaxWidth(), progressKey = v.key)
                            Text(t("الحلقة $n", "Ep $n"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                                    .background(if (isCur) MaterialTheme.colorScheme.primary else Color(0xCC000000), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                        Text(if (isCur) t("▶ تشاهدها الآن", "▶ Now playing") else v.title, maxLines = 2, fontSize = 12.sp,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                            fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
    if (queue.size > 1) {
        item { SectionTitle(t("قائمة التشغيل الحالية (${index + 1}/${queue.size})", "Now playing (${index + 1}/${queue.size})")) }
        itemsIndexed(queue, key = { i, v -> "q$i" + v.key }) { i, v ->
            VideoRow(v, { PlayerConnection.controller.value?.seekTo(i, 0) }, null, highlighted = i == index)
        }
    }
    item { SectionTitle(t("فيديوهات مقترحة", "Suggested videos")) }
    if (loading) items(4) { VideoCardSkeleton(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) }
    items(related, key = { "r" + it.url }) { v -> VideoRow(v, { onOpen(v) }, actions) }
}

@Composable
private fun InfoBlock(item: VideoItem?, audioOnly: Boolean, repeatMode: Int, shuffle: Boolean, actions: VideoActions, controller: Player?, onToggleFullscreen: () -> Unit, accent: Color) {
    if (item == null) return
    val subsList by com.wetube.app.data.LibraryStore.subscriptions.collectAsState()
    Column(Modifier.padding(vertical = 10.dp)) {
        Text(item.title, fontSize = 18.sp, fontWeight = FontWeight.Bold, lineHeight = 24.sp)
        val meta = listOf(compactViews(item.viewCount).let { if (it.isEmpty()) "" else t("$it مشاهدة", "$it views") }, shortAge(item),
            com.wetube.app.data.MoreSources.label(item.url)).filter { it.isNotBlank() }.joinToString("  ·  ")
        if (meta.isNotBlank()) Text(meta, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        // Channel row: avatar, name, subscribe.
        if (item.uploader.isNotBlank()) Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).clickable(enabled = item.uploaderUrl != null) { item.uploaderUrl?.let(actions.onOpenChannel) },
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center) {
                    if (item.uploaderAvatar != null) coil.compose.AsyncImage(item.uploaderAvatar, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Text(item.uploader.take(1).uppercase(), fontWeight = FontWeight.Bold)
                }
                Text(item.uploader, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp))
            }
            val u = item.uploaderUrl
            if (u != null) {
                val ch = com.wetube.app.data.Channel(u, item.uploader, item.uploaderAvatar)
                val subscribed = subsList.any { it.url == u }
                if (subscribed) androidx.compose.material3.FilledTonalButton(onClick = { com.wetube.app.data.LibraryStore.toggleSubscription(ch) }) { Text(t("مشترك", "Subscribed")) }
                else androidx.compose.material3.Button(onClick = { com.wetube.app.data.LibraryStore.toggleSubscription(ch) },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface)) {
                    Text(t("اشتراك", "Subscribe"), fontWeight = FontWeight.Bold)
                }
            }
        }
        // Action pills, scrolling sideways like a video site.
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Row(Modifier.padding(top = 12.dp).fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!item.isLocal) Pill(Icons.Default.Download, t("تحميل", "Download"), highlight = accent) { actions.onDownload(item) }
            Pill(Icons.AutoMirrored.Filled.PlaylistAdd, t("حفظ", "Save")) { actions.onAddToPlaylist(item) }
            if (!item.isLocal && item.url.isNotBlank()) Pill(Icons.Default.Share, t("مشاركة", "Share")) {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_SUBJECT, item.title)
                    .putExtra(android.content.Intent.EXTRA_TEXT, item.url)
                ctx.startActivity(android.content.Intent.createChooser(send, t("مشاركة", "Share")))
            }
            if (!item.isLocal) Pill(Icons.Default.Headphones, if (audioOnly) t("عرض الفيديو", "Show video") else t("صوت فقط", "Audio only")) { PlayerConnection.setAudioOnly(!audioOnly) }
            Box(Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                WatchMoreMenu(item, audioOnly, actions, controller, onToggleFullscreen)
            }
        }
    }
}

/** A rounded action button with icon and text. */
@Composable
private fun Pill(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, highlight: Color? = null, onClick: () -> Unit) {
    Row(
        Modifier.height(36.dp).clip(RoundedCornerShape(50))
            .background(highlight ?: MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val c = if (highlight != null) Color(0xFF0F0F0F) else MaterialTheme.colorScheme.onSurface
        Icon(icon, null, Modifier.size(18.dp), tint = c)
        Text("  $label", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c, maxLines = 1)
    }
}

@Composable
private fun RoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.padding(start = 6.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(38.dp).clip(androidx.compose.foundation.shape.CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.8f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp))
        }
        Text(label, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun WatchMoreMenu(item: VideoItem, audioOnly: Boolean, actions: VideoActions, controller: Player?, onToggleFullscreen: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var speedOpen by remember { mutableStateOf(false) }
    val state by PlayerConnection.state.collectAsState()
    val speed = remember(state) { controller?.playbackParameters?.speed ?: 1f }
    val act = androidx.compose.ui.platform.LocalContext.current as? MainActivity
    Box {
        androidx.compose.material3.IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, t("المزيد", "More")) }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false; speedOpen = false }) {
            if (!speedOpen) {
                if (!item.isLocal) androidx.compose.material3.DropdownMenuItem(
                    text = { Text(if (audioOnly) t("عرض الفيديو", "Show video") else t("صوت فقط", "Audio only")) },
                    leadingIcon = { Icon(Icons.Default.Headphones, null) },
                    onClick = { PlayerConnection.setAudioOnly(!audioOnly); open = false },
                )
                if (!audioOnly && !item.isLocal && controller != null) {
                    val qLabel = remember(state) { com.wetube.app.player.Quality.label(controller) }
                    val anchorView = androidx.compose.ui.platform.LocalView.current
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(t("الجودة: ", "Quality: ") + qLabel) },
                        leadingIcon = { Icon(Icons.Default.HighQuality, null) },
                        onClick = { open = false; com.wetube.app.player.Quality.showMenu(anchorView, controller) },
                    )
                }
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(t("السرعة: ", "Speed: ") + fmtSpeed(speed)) },
                    leadingIcon = { Icon(Icons.Default.Speed, null) },
                    onClick = { speedOpen = true },
                )
                if (!audioOnly && android.os.Build.VERSION.SDK_INT >= 26) androidx.compose.material3.DropdownMenuItem(
                    text = { Text(t("نافذة صغيرة", "Mini window")) },
                    leadingIcon = { Icon(Icons.Default.PictureInPictureAlt, null) },
                    onClick = { open = false; act?.enterPip() },
                )
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(t("ملء الشاشة", "Full screen")) },
                    leadingIcon = { Icon(Icons.Default.Fullscreen, null) },
                    onClick = { open = false; onToggleFullscreen() },
                )
            } else {
                listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { v ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(fmtSpeed(v) + if (v == speed) "  ✓" else "") },
                        onClick = { controller?.setPlaybackSpeed(v); open = false; speedOpen = false },
                    )
                }
            }
        }
    }
}

private fun fmtSpeed(v: Float) = (if (v % 1f == 0f) v.toInt().toString() else v.toString()) + "x"
