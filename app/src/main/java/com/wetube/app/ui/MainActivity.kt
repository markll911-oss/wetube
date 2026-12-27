@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.wetube.app.ui

import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.draggable
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.fillMaxHeight
import kotlinx.coroutines.launch
import com.wetube.app.data.t
import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.animation.togetherWith
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.wetube.app.data.VideoItem
import com.wetube.app.data.YouTubeRepo
import com.wetube.app.player.PlayerConnection
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data object Downloads : Screen
    data object Playlists : Screen
    data object Subscriptions : Screen
    data class PlaylistDetail(val id: String) : Screen
    data object Watch : Screen
    data object Settings : Screen
    data class Channel(val url: String) : Screen
    data class Series(val seed: com.wetube.app.data.VideoItem) : Screen
    data object Live : Screen
}

class MainActivity : ComponentActivity() {
    private val stack = mutableStateListOf<Screen>(Screen.Home)

    /** Goes back from [s] only if it is still the screen on top (a screen can ask twice while it animates out). */
    private fun popIf(s: Screen) { if (stack.size > 1 && stack.last() == s) stack.removeAt(stack.lastIndex) }
    private var fullscreen by mutableStateOf(false)
    /** The video playing is upright, so on a phone it goes full screen upright too. */
    private var verticalVideo by mutableStateOf(false)
    private var inPip by mutableStateOf(false)

    /** Small floating video window on top of other apps. */
    fun enterPip() {
        if (Build.VERSION.SDK_INT < 26) return
        val s = PlayerConnection.state.value
        if (!s.hasItems || s.audioOnly) return
        runCatching {
            enterPictureInPictureMode(
                android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(16, 9)).build()
            )
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Going home while a video plays on the player screen: keep watching in a small window.
        val s = PlayerConnection.state.value
        if (stack.lastOrNull() == Screen.Watch && s.isPlaying && !s.audioOnly) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        PlayerConnection.connect(this)
        askPermissions()

        // Keep the screen on while anything plays (video or audio), as requested.
        lifecycleScope.launch {
            PlayerConnection.state.collect { s ->
                if (s.isPlaying || (s.playWhenReady && s.buffering)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        com.wetube.app.download.DownloadQueue.resumePending(this)
        handleIntent(intent)
        if (savedInstanceState?.getString("tab") == "settings") { navigateTab(Screen.Home); stack.add(Screen.Settings) }

        setContent {
            WeTubeTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot()
                    SplashOverlay(show = savedInstanceState == null)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (stack.lastOrNull() == Screen.Settings) outState.putString("tab", "settings")
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (!inPip && KeyShortcuts.handle(event,
                toggleFullscreen = { if (stack.lastOrNull() == Screen.Watch) applyFullscreen(!fullscreen) },
                openSearch = { if (stack.lastOrNull() != Screen.Home) navigateTab(Screen.Home); KeyShortcuts.focusSearch.value++ })) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        PlayerConnection.connect(this)
        PlayerConnection.setVideoEnabled(true)
    }

    override fun onStop() {
        // In the background only the sound is needed: stop fetching video to save data.
        if (!isChangingConfigurations) PlayerConnection.setVideoEnabled(false)
        super.onStop()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getStringExtra("tab") == "downloads") navigateTab(Screen.Downloads)
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
            val url = YouTubeRepo.normalizeVideoUrl(text) ?: return
            pendingOpen = VideoItem(url = url, title = "…")
        }
    }

    private var pendingOpen by mutableStateOf<VideoItem?>(null)

    private fun askPermissions() {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (perms.isNotEmpty()) {
            registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}.launch(perms.toTypedArray())
        }
    }

    private fun openSettings() {
        if (stack.lastOrNull() != Screen.Settings) stack.add(Screen.Settings)
    }

    private fun navigateTab(s: Screen) {
        stack.clear(); stack.add(s)
    }

    private val isPhone get() = resources.configuration.smallestScreenWidthDp < 600

    private fun applyFullscreen(on: Boolean) {
        fullscreen = on
        // On phones, turn the screen to the shape of the video for a real full-screen view.
        if (isPhone) {
            val landscapeNow = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            requestedOrientation = when {
                on && verticalVideo -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                on -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                landscapeNow && stack.lastOrNull() == Screen.Watch -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
        val c = WindowInsetsControllerCompat(window, window.decorView)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else c.show(WindowInsetsCompat.Type.systemBars())
        useCutout(on)
    }

    /** Full-screen video may use the strip beside the camera notch, so the picture reaches the screen edge. */
    private fun useCutout(on: Boolean) {
        if (Build.VERSION.SDK_INT < 28) return
        val mode = if (on) android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            else android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        if (window.attributes.layoutInDisplayCutoutMode != mode) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = mode }
    }

    @Composable
    private fun AppRoot() {
        var addTarget by remember { mutableStateOf<VideoItem?>(null) }
        var downloadTarget by remember { mutableStateOf<VideoItem?>(null) }
        val home = remember { HomeState() }
        val playerState by PlayerConnection.state.collectAsState()
        val controller by PlayerConnection.controller.collectAsState()

        fun openVideo(item: VideoItem) {
            PlayerConnection.play(listOf(item))
            if (stack.lastOrNull() != Screen.Watch) stack.add(Screen.Watch)
        }
        fun playList(items: List<VideoItem>, index: Int, audioOnly: Boolean) {
            PlayerConnection.play(items, index, audioOnly)
            if (stack.lastOrNull() != Screen.Watch) stack.add(Screen.Watch)
        }

        pendingOpen?.let { item ->
            if (controller != null) { pendingOpen = null; openVideo(item) }
        }

        val actions = remember {
            VideoActions(
                onPlayAudio = { PlayerConnection.play(listOf(it), 0, audioOnly = true); if (stack.lastOrNull() != Screen.Watch) stack.add(Screen.Watch) },
                onQueue = { PlayerConnection.enqueue(it) },
                onAddToPlaylist = { addTarget = it },
                onDownload = { downloadTarget = it },
                onOpenChannel = { url -> stack.add(Screen.Channel(url)) },
                onSaveToGallery = { item ->
                    val ctx = this@MainActivity
                    android.widget.Toast.makeText(ctx, com.wetube.app.data.t("جارٍ الحفظ في الاستوديو…", "Saving to gallery…"), android.widget.Toast.LENGTH_SHORT).show()
                    lifecycleScope.launch {
                        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { com.wetube.app.download.DownloadQueue.saveToGallery(ctx, item) }
                        }
                        android.widget.Toast.makeText(ctx,
                            if (r.isSuccess) com.wetube.app.data.t("انحفظ في الاستوديو", "Saved to gallery")
                            else com.wetube.app.data.t("تعذّر الحفظ: ", "Could not save: ") + r.exceptionOrNull()?.message,
                            android.widget.Toast.LENGTH_LONG).show()
                    }
                },
            )
        }

        BackHandler(enabled = fullscreen || stack.size > 1) {
            if (fullscreen) applyFullscreen(false) else stack.removeAt(stack.lastIndex)
        }
        // Follow the shape of the video. While the next one loads its size is unknown: keep the last shape.
        val player by PlayerConnection.controller.collectAsState()
        androidx.compose.runtime.DisposableEffect(player) {
            fun shape(s: androidx.media3.common.VideoSize) {
                val vertical = com.wetube.app.player.VideoShape.isVertical(com.wetube.app.player.VideoShape.ratio(s) ?: return)
                if (vertical == verticalVideo) return
                verticalVideo = vertical
                // The next video in the queue has another shape: turn the screen for it.
                if (fullscreen) applyFullscreen(true)
            }
            val listener = object : androidx.media3.common.Player.Listener {
                override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) = shape(videoSize)
            }
            player?.let { shape(it.videoSize); it.addListener(listener) }
            onDispose { player?.removeListener(listener) }
        }
        // Leaving the player always leaves full screen too.
        androidx.compose.runtime.LaunchedEffect(stack.lastOrNull()) {
            if (stack.lastOrNull() != Screen.Watch) {
                if (fullscreen) applyFullscreen(false)
                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
        val landscapeNow = isPhone && LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        androidx.compose.runtime.LaunchedEffect(landscapeNow, stack.lastOrNull(), fullscreen) {
            val c = WindowInsetsControllerCompat(window, window.decorView)
            if (fullscreen || (landscapeNow && stack.lastOrNull() == Screen.Watch)) {
                c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                c.hide(WindowInsetsCompat.Type.systemBars())
                useCutout(true)
            } else { c.show(WindowInsetsCompat.Type.systemBars()); useCutout(false) }
        }

        val screen = stack.last()
        val tab = stack.first()

        if (inPip) {
            PlayerSurface(true, {}, Modifier.fillMaxSize(), pip = true)
            return
        }
        val immersive = fullscreen || (landscapeNow && screen == Screen.Watch)
        BoxWithConstraints(Modifier.fillMaxSize().then(if (immersive) Modifier else Modifier.safeDrawingPadding())) {
            val wide = maxWidth >= 600.dp
            // A phone turned sideways while watching also goes full screen.
            val landscapePhone = isPhone && LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            if ((fullscreen || landscapePhone) && screen == Screen.Watch) {
                // Phone turned sideways with an upright video: the button turns it upright and fills the screen.
                WatchScreen(actions, ::openVideo, true) { applyFullscreen(!fullscreen && verticalVideo) }
                return@BoxWithConstraints
            }
            Row(Modifier.fillMaxSize()) {
                if (wide) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        Spacer(Modifier.height(8.dp))
                        androidx.compose.foundation.Image(
                            androidx.compose.ui.res.painterResource(com.wetube.app.R.drawable.logo_round), "WeTube",
                            Modifier.size(52.dp),
                        )
                        Text("WeTube", fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                        Spacer(Modifier.height(16.dp))
                        TabItems(tab, screen, playerState.hasItems, rail = true)
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        androidx.compose.animation.SharedTransitionLayout {
                        val sharedScope = this
                        androidx.compose.animation.AnimatedContent(
                            targetState = screen,
                            transitionSpec = {
                                (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(260)) +
                                    androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(260)) { it / 20 }) togetherWith
                                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160))
                            },
                            label = "screens",
                        ) { target ->
                        androidx.compose.runtime.CompositionLocalProvider(LocalSharedScope provides sharedScope, LocalScreenScope provides this) {
                        when (target) {
                            Screen.Home -> HomeScreen(home, actions, ::openVideo, { stack.add(Screen.PlaylistDetail(it)) }, ::playList, ::openSettings, { stack.add(Screen.Series(it)) }) { stack.add(Screen.Live) }
                            Screen.Downloads -> DownloadsScreen(actions, ::playList, ::openSettings) { stack.add(Screen.PlaylistDetail(it)) }
                            Screen.Subscriptions -> SubscriptionsScreen(actions, ::openVideo, ::openSettings, ::playList) { stack.add(Screen.Series(it)) }
                            Screen.Playlists -> PlaylistsScreen(::openSettings) { stack.add(Screen.PlaylistDetail(it)) }
                            is Screen.PlaylistDetail -> PlaylistDetailScreen(target.id, actions, { popIf(target) }, ::playList)
                            Screen.Watch -> WatchScreen(actions, ::openVideo, false) { applyFullscreen(true) }
                            Screen.Settings -> SettingsScreen { if (stack.size > 1) stack.removeAt(stack.lastIndex) else navigateTab(Screen.Home) }
                            Screen.Live -> LiveScreen(actions, { popIf(target) }, ::openVideo)
                            is Screen.Series -> SeriesScreen(target.seed, actions, { popIf(target) }, ::playList)
                            is Screen.Channel -> ChannelScreen(target.url, actions, { popIf(target) }, ::openVideo, ::playList, { stack.add(Screen.Series(it)) })
                        }
                        }
                        }
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = screen != Screen.Watch && playerState.hasItems,
                        enter = androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
                        exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut(),
                    ) { MiniPlayer { stack.add(Screen.Watch) } }
                    if (!wide) {
                        // A rounded bar set in from the screen edges.
                        val bar = RoundedCornerShape(26.dp)
                        Row(
                            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
                                .clip(bar).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, bar).padding(horizontal = 6.dp, vertical = 6.dp),
                        ) {
                            TabItems(tab, screen, playerState.hasItems, rail = false, itemModifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // The app closed by itself last time: show what went wrong, so it can be copied and sent for fixing.
        var crash by remember { mutableStateOf(com.wetube.app.CrashLog.takeLast(this@MainActivity)) }
        crash?.let { text ->
            val clip = androidx.compose.ui.platform.LocalClipboardManager.current
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { crash = null },
                title = { Text(if (text.contains(" · ANR · ")) t("التطبيق علّق آخر مرة", "The app froze last time") else t("التطبيق توقف آخر مرة", "The app closed unexpectedly last time")) },
                text = {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                        Text(t("انسخ التفاصيل وأرسلها عشان ينصلّح السبب:", "Copy the details and send them so the cause can be fixed:"))
                        Text(text, fontSize = androidx.compose.ui.unit.TextUnit(11f, androidx.compose.ui.unit.TextUnitType.Sp),
                            modifier = androidx.compose.ui.Modifier.padding(top = 8.dp))
                    }
                },
                confirmButton = { androidx.compose.material3.TextButton(onClick = {
                    clip.setText(androidx.compose.ui.text.AnnotatedString(text)); crash = null
                    android.widget.Toast.makeText(this@MainActivity, t("تم النسخ", "Copied"), android.widget.Toast.LENGTH_SHORT).show()
                }) { Text(t("نسخ", "Copy")) } },
                dismissButton = { androidx.compose.material3.TextButton(onClick = { crash = null }) { Text(t("إغلاق", "Close")) } },
            )
        }

        // The downloads folder's permission was lost (e.g. ChromeOS after the drive was unplugged): ask for it again.
        val folderNeeded by com.wetube.app.data.FolderAccess.needed.collectAsState()
        val folderScope = androidx.compose.runtime.rememberCoroutineScope()
        val folderPicker = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val app = applicationContext
            folderScope.launch {
                val left = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { com.wetube.app.data.FolderAccess.regrant(app, uri) }.getOrNull()
                }
                when {
                    left == null -> android.widget.Toast.makeText(app, t("تعذّر استخدام هذا المجلد، اختر مجلدًا آخر", "This folder cannot be used, choose another one"), android.widget.Toast.LENGTH_LONG).show()
                    left == 0 -> android.widget.Toast.makeText(app, t("تمام، الملفات المحفوظة تشتغل الحين", "Done, saved files play again"), android.widget.Toast.LENGTH_LONG).show()
                    else -> android.widget.Toast.makeText(app, t("ما لقيت $left ملف في هذا المجلد. اختر المجلد اللي فيه التحميلات.", "$left files were not found in this folder. Choose the folder that holds the downloads."), android.widget.Toast.LENGTH_LONG).show()
                }
                com.wetube.app.player.PlayerConnection.retryLocal()
            }
        }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { com.wetube.app.data.FolderAccess.check(applicationContext) }
            }
        }
        if (folderNeeded) {
            val where = remember { com.wetube.app.data.FolderAccess.hintFolder(this@MainActivity) }
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { com.wetube.app.data.FolderAccess.dismiss() },
                title = { Text(t("اسمح بالوصول لمجلد التحميلات", "Allow access to the downloads folder")) },
                text = {
                    Text(t("الجهاز سحب من البرنامج صلاحية فتح مجلد التحميلات" + (where?.let { " (" + com.wetube.app.data.Settings.describe(it) + ")" } ?: "") +
                        "، عشان كذا الحلقات المحفوظة ما تشتغل. اضغط «اختيار المجلد»، وادخل نفس المجلد، واضغط «استخدام هذا المجلد» ثم «سماح».",
                        "The device took away the app's permission to open the downloads folder" + (where?.let { " (" + com.wetube.app.data.Settings.describe(it) + ")" } ?: "") +
                        ", so saved videos cannot play. Tap \"Choose folder\", open the same folder, then tap \"Use this folder\" and \"Allow\"."))
                },
                confirmButton = { androidx.compose.material3.TextButton(onClick = {
                    com.wetube.app.data.FolderAccess.dismiss()
                    runCatching { folderPicker.launch(where) }
                }) { Text(t("اختيار المجلد", "Choose folder")) } },
                dismissButton = { androidx.compose.material3.TextButton(onClick = { com.wetube.app.data.FolderAccess.dismiss() }) { Text(t("لاحقًا", "Later")) } },
            )
        }

        // Automatic update check when the app opens.
        val update by com.wetube.app.data.Updater.available.collectAsState()
        var updateDismissed by remember { mutableStateOf(false) }
        val updScope = androidx.compose.runtime.rememberCoroutineScope()
        androidx.compose.runtime.LaunchedEffect(Unit) {
            // Every time the app opens: look for a new version and notify (Arabic + English).
            if (com.wetube.app.data.Settings.autoUpdate.value)
                com.wetube.app.data.Updater.check(this@MainActivity, manual = false, onOpen = true)
                    ?.let { com.wetube.app.data.Notices.update(this@MainActivity, it) }
            com.wetube.app.data.SourceStatus.refresh(this@MainActivity)
        }
        val u = update
        if (u != null && !updateDismissed && com.wetube.app.data.Settings.autoUpdate.value) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { updateDismissed = true },
                title = { Text(t("نسخة جديدة متاحة: ${u.version}", "New version available: ${u.version}")) },
                text = { Text(u.notes.ifBlank { t("تحسينات وإصلاحات.", "Improvements and fixes.") }.take(600)) },
                confirmButton = { androidx.compose.material3.TextButton(onClick = {
                    updateDismissed = true
                    updScope.launch { runCatching { com.wetube.app.data.Updater.downloadAndInstall(this@MainActivity, u) } }
                }) { Text(t("تحديث الآن", "Update now")) } },
                dismissButton = { androidx.compose.material3.TextButton(onClick = { updateDismissed = true }) { Text(t("لاحقًا", "Later")) } },
            )
        }

        addTarget?.let { AddToPlaylistDialog(it) { addTarget = null } }
        downloadTarget?.let { DownloadDialog(it) { downloadTarget = null } }
    }

    @Composable
    private fun TabItems(tab: Screen, screen: Screen, hasPlayer: Boolean, rail: Boolean, itemModifier: Modifier = Modifier) {
        val entries = listOf(
            Triple(Screen.Home, t("الرئيسية", "Home"), Icons.Default.Home),
            Triple(Screen.Subscriptions, t("الاشتراكات", "Subscriptions"), Icons.Default.Subscriptions),
            Triple(Screen.Playlists, t("قوائمي", "Playlists"), Icons.AutoMirrored.Filled.QueueMusic),
            Triple(Screen.Downloads, t("التحميلات", "Downloads"), Icons.Default.DownloadForOffline),
        )
        val items = if (hasPlayer) entries + Triple(Screen.Watch, t("المشغّل", "Player"), Icons.Default.PlayCircle) else entries
        items.forEach { (s, label, icon) ->
            val selected = if (s == Screen.Watch) screen == Screen.Watch else screen != Screen.Watch && tab == s
            val onClick = {
                if (s == Screen.Watch) { if (screen != Screen.Watch) stack.add(Screen.Watch) } else navigateTab(s)
            }
            if (rail) NavigationRailItem(selected, onClick, { Icon(icon, null) }, label = { Text(label) })
            else {
                BottomItem(selected, onClick, icon, label, itemModifier)
            }
        }
    }

    @Composable
    private fun BottomItem(selected: Boolean, onClick: () -> Unit, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier) {
        val c = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        Column(
            modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(vertical = 4.dp)
                .semantics { contentDescription = label },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The open tab sits in a filled pill of the accent color.
            val fill by androidx.compose.animation.animateColorAsState(
                MaterialTheme.colorScheme.primary.copy(alpha = if (selected) 1f else 0f), androidx.compose.animation.core.tween(160), label = "tab")
            Box(Modifier.size(width = 52.dp, height = 30.dp).background(fill, RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(22.dp), tint = if (selected) MaterialTheme.colorScheme.onPrimary else c)
            }
            Text(label, fontSize = 11.sp, maxLines = 1, softWrap = false, color = c, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
        }
    }

    /** Opening screen with the full logo; fades out after a moment. */
    @Composable
    private fun SplashOverlay(show: Boolean) {
        var visible by remember { mutableStateOf(show) }
        val logoScale = remember { androidx.compose.animation.core.Animatable(0.55f) }
        val logoAlpha = remember { androidx.compose.animation.core.Animatable(0f) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            launch { logoAlpha.animateTo(1f, androidx.compose.animation.core.tween(450)) }
            logoScale.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 260f))
            kotlinx.coroutines.delay(650); visible = false
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = visible,
            enter = androidx.compose.animation.EnterTransition.None,
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(500)) +
                androidx.compose.animation.scaleOut(targetScale = 1.08f),
        ) {
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF013A3E)).clickable { visible = false },
                contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(com.wetube.app.R.drawable.logo_full), "WeTube",
                    Modifier.size(320.dp).graphicsLayer {
                        scaleX = logoScale.value; scaleY = logoScale.value; alpha = logoAlpha.value
                    },
                )
            }
        }
    }

    @Composable
    private fun MiniPlayer(onOpen: () -> Unit) {
        val s by PlayerConnection.state.collectAsState()
        val c by PlayerConnection.controller.collectAsState()
        val cur = s.current ?: return
        var progress by remember { mutableStateOf(0f) }
        androidx.compose.runtime.LaunchedEffect(c, s.mediaId) {
            while (true) {
                val p = c
                if (p != null) {
                    val d = p.duration
                    progress = if (d > 0) (p.currentPosition.toFloat() / d).coerceIn(0f, 1f) else 0f
                }
                kotlinx.coroutines.delay(500)
            }
        }
        // Swipe down (or tap ✕) to close the mini player and stop playback.
        val close = { c?.let { it.stop(); it.clearMediaItems() }; Unit }
        var dragY by remember(s.mediaId) { mutableStateOf(0f) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        Column(
            Modifier.fillMaxWidth()
                .graphicsLayer { translationY = dragY; alpha = (1f - dragY / with(density) { 120.dp.toPx() }).coerceIn(0f, 1f) }
                .draggable(
                    orientation = androidx.compose.foundation.gestures.Orientation.Vertical,
                    state = androidx.compose.foundation.gestures.rememberDraggableState { d -> dragY = (dragY + d).coerceAtLeast(0f) },
                    onDragStopped = { if (dragY > with(density) { 60.dp.toPx() }) close() else dragY = 0f },
                )
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                .clickable(onClick = onOpen),
        ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Thumb(cur.thumbnail, -1, Modifier.width(80.dp), cur.localIsAudio, radius = 12.dp)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(cur.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (s.audioOnly) Icon(Icons.Default.Headphones, null, Modifier.padding(end = 4.dp).size(13.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(if (s.audioOnly) t("صوت فقط", "Audio only") else cur.uploader, maxLines = 1, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = { c?.let { if (it.isPlaying) it.pause() else it.play() } }) {
                Icon(if (s.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, t("تشغيل/إيقاف", "Play/Pause"), Modifier.size(30.dp))
            }
            IconButton(onClick = { c?.seekToNextMediaItem() }, enabled = s.index < s.count - 1) { Icon(Icons.Default.SkipNext, t("التالي", "Next")) }
            IconButton(onClick = close) { Icon(Icons.Default.Close, t("إغلاق", "Close")) }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.outlineVariant)) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
        }
        }
    }
}
