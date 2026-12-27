package com.wetube.app.ui

import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Pause
import com.wetube.app.data.t
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wetube.app.data.DownloadKind
import kotlinx.coroutines.launch
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Build
import com.wetube.app.data.LibraryStore
import com.wetube.app.data.formatSize
import com.wetube.app.download.DownloadQueue
import com.wetube.app.download.JobState
import com.wetube.app.player.PlayerConnection
import com.wetube.app.data.VideoItem

@Composable
fun DownloadsScreen(actions: VideoActions, onPlayList: (List<VideoItem>, Int, Boolean) -> Unit, onSettings: () -> Unit = {}, onOpenPlaylist: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val jobs by DownloadQueue.jobs.collectAsState()
    val files by LibraryStore.downloads.collectAsState()
    androidx.compose.runtime.LaunchedEffect(files.size) { LibraryStore.relinkDownloads() }
    var filter by remember { mutableStateOf(0) } // 0 all, 1 audio, 2 video
    var addAll by remember { mutableStateOf(false) }
    var cleanAsk by remember { mutableStateOf(false) }
    val progressMap by LibraryStore.progress.collectAsState()
    androidx.compose.runtime.LaunchedEffect(Unit) { DownloadQueue.cleanWatched(ctx) }
    // A file put into a playlist lives there, not here; removing it from the playlist brings it back.
    val playlists by LibraryStore.playlists.collectAsState()
    val inLists = remember(playlists) { playlists.filterNot { it.keep }.flatMap { p -> p.items.mapNotNull { it.localUri } }.toSet() }
    val moved = files.count { it.uri in inLists }
    val shown = files.filter { it.uri !in inLists }.filter {
        when (filter) { 1 -> it.kind != DownloadKind.VIDEO; 2 -> it.kind == DownloadKind.VIDEO; else -> true }
    }
    val items = shown.map { it.toVideoItem() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t("التحميلات", "Downloads"), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
                GearButton(onSettings)
            }
        }
        if (jobs.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(t("التحميلات الجارية", "Active downloads"), Modifier.weight(1f))
                    TextButton(onClick = { DownloadQueue.clearFinished() }) { Text(t("مسح المنتهية", "Clear finished")) }
                }
            }
            items(jobs.reversed(), key = { "j" + it.id }) { j ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(j.item.title.ifBlank { t("جارٍ التحضير…", "Preparing…") }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            val kind = when (j.kind) { DownloadKind.MP3 -> "MP3"; DownloadKind.AUDIO -> "M4A"; DownloadKind.VIDEO -> if (j.height > 0) "${j.height}p" else t("فيديو", "Video") }
                            Text("$kind · ${j.stage}" + (j.error?.let { " — $it" } ?: ""), fontSize = 12.sp,
                                color = if (j.state == JobState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                            if (j.state == JobState.RUNNING || j.state == JobState.QUEUED || j.state == JobState.PAUSED) {
                                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    LinearProgressIndicator(progress = { j.progress }, modifier = Modifier.weight(1f))
                                    Text("${(j.progress * 100).toInt()}%", fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 10.dp))
                                }
                            }
                        }
                        when (j.state) {
                            JobState.RUNNING, JobState.QUEUED -> {
                                IconButton(onClick = { DownloadQueue.pause(j.id) }) { Icon(Icons.Default.Pause, t("إيقاف مؤقت", "Pause")) }
                                IconButton(onClick = { DownloadQueue.cancel(j.id) }) { Icon(Icons.Default.Close, t("إلغاء", "Cancel")) }
                            }
                            JobState.PAUSED -> {
                                IconButton(onClick = { DownloadQueue.resume(ctx, j.id) }) { Icon(Icons.Default.PlayArrow, t("متابعة", "Continue")) }
                                IconButton(onClick = { DownloadQueue.cancel(j.id) }) { Icon(Icons.Default.Close, t("إلغاء", "Cancel")) }
                            }
                            JobState.FAILED, JobState.CANCELLED -> IconButton(onClick = { DownloadQueue.retry(ctx, j.id) }) { Icon(Icons.Default.Refresh, t("إعادة", "Retry")) }
                            else -> {}
                        }
                    }
                }
            }
        }
        // Storage: how much the downloads take, free space, and clearing finished episodes.
        if (files.isNotEmpty()) item {
            val total = files.sumOf { it.sizeBytes }
            val free = remember(files.size) { runCatching { (ctx.getExternalFilesDir(null) ?: ctx.filesDir).usableSpace }.getOrDefault(0L) }
            val watched = remember(files, progressMap) { DownloadQueue.watchedFiles() }
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(14.dp)) {
                    Text(t("المساحة", "Storage"), fontWeight = FontWeight.Bold)
                    Text(t("التحميلات: ${formatSize(total)} (${files.size} ملف) · الباقي في الجهاز: ${formatSize(free)}",
                        "Downloads: ${formatSize(total)} (${files.size} files) · Free on device: ${formatSize(free)}"), fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (total + free > 0) LinearProgressIndicator(progress = { (total.toFloat() / (total + free)).coerceIn(0.02f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                    if (watched.isNotEmpty()) OutlinedButton(onClick = { cleanAsk = true }) {
                        Icon(Icons.Default.Delete, null); Text(t(" حذف اللي خلصت مشاهدته (${watched.size}، ${formatSize(watched.sumOf { it.sizeBytes })})",
                            " Delete watched (${watched.size}, ${formatSize(watched.sumOf { it.sizeBytes })})"))
                    }
                    if (cleanAsk) AlertDialog(
                        onDismissRequest = { cleanAsk = false },
                        title = { Text(t("حذف ${watched.size} ملف شفتها للآخر؟", "Delete ${watched.size} files you finished?")) },
                        text = { Text(t("تبقى في قوائمك وتقدر تشغلها من النت.", "They stay in your playlists and can play online.")) },
                        confirmButton = { TextButton(onClick = { cleanAsk = false; watched.forEach { DownloadQueue.deleteFile(ctx, it) } }) { Text(t("حذف", "Delete")) } },
                        dismissButton = { TextButton(onClick = { cleanAsk = false }) { Text(t("إلغاء", "Cancel")) } },
                    )
                }
            }
        }
        item {
            Column(Modifier.padding(bottom = 8.dp)) {
                SectionTitle(t("الملفات المحفوظة", "Saved files"))
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(t("الكل", "All"), t("صوت", "Audio"), t("فيديو", "Video")).forEachIndexed { i, s ->
                        TopicPill(s, filter == i) { filter = i }
                    }
                }
            }
        }
        val seriesLists = playlists.filter { it.keep }
        if (filter != 1 && seriesLists.isNotEmpty()) item {
            Column {
                Text(t("مسلسلاتي", "My series"), fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 6.dp)) {
                    items(seriesLists.size, key = { "sl" + seriesLists[it].id }) { i ->
                        Box(Modifier.width(240.dp)) { PlaylistCard(seriesLists[i], true) { onOpenPlaylist(seriesLists[i].id) } }
                    }
                }
            }
        }
        if (items.isNotEmpty()) item {
            Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onPlayList(items, 0, false) }) { Icon(Icons.Default.PlayArrow, null); Text(t(" تشغيل الكل", " Play all")) }
                OutlinedButton(onClick = { onPlayList(items.shuffled(), 0, false) }) { Icon(Icons.Default.Shuffle, null); Text(t(" عشوائي", " Shuffle")) }
                OutlinedButton(onClick = { addAll = true }) { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.PlaylistAdd, null); Text(t(" إلى قائمة", " To playlist")) }
            }
            if (addAll) AddToPlaylistDialog(items) { addAll = false }
            if (moved > 0) Text(t("$moved ملف نقلته إلى قوائمك، تلقاه في «قوائمي».", "$moved files moved to your playlists; find them in Playlists."),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
            Text(t("الملفات محفوظة في ", "Files are saved in ") + com.wetube.app.data.Settings.describe(com.wetube.app.data.Settings.saveTree.value) + t(" وتعمل بدون إنترنت. غيّر المكان من الإعدادات.", " and work offline. Change the location in Settings."), fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        }
        if (items.isEmpty()) item { EmptyHint(if (moved > 0) t("كل ملفاتك في قوائمك ($moved). افتح «قوائمي» عشان تشغلها.", "All your files are in your playlists ($moved). Open Playlists to play them.")
            else t("ما حمّلت شي للحين. اضغط «تحميل» تحت أي فيديو ويوصل هنا.", "Nothing downloaded yet. Tap \"Download\" under any video and it lands here."), icon = androidx.compose.material.icons.Icons.Default.DownloadForOffline) }
        itemsIndexed(shown, key = { _, f -> "f" + f.id }) { i, f ->
            var confirm by remember { mutableStateOf(false) }
            VideoRow(items[i], { onPlayList(items, i, false) }, actions.withDelete { confirm = true }, trailing = {
                Column(horizontalAlignment = Alignment.End) {
                    Text(when (f.kind) { DownloadKind.MP3 -> "MP3"; DownloadKind.AUDIO -> "M4A"; else -> "MP4" }, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                    Text(formatSize(f.sizeBytes), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (confirm) AlertDialog(
                    onDismissRequest = { confirm = false },
                    title = { Text(t("حذف الملف؟", "Delete file?")) }, text = { Text(f.title) },
                    confirmButton = { TextButton(onClick = { confirm = false; DownloadQueue.deleteFile(ctx, f) }) { Text(t("حذف", "Delete")) } },
                    dismissButton = { TextButton(onClick = { confirm = false }) { Text(t("إلغاء", "Cancel")) } },
                )
            })
        }
    }
}

@Composable
fun PlaylistsScreen(onSettings: () -> Unit = {}, onOpen: (String) -> Unit) {
    val playlists by LibraryStore.playlists.collectAsState()
    androidx.compose.runtime.LaunchedEffect(Unit) { LibraryStore.relinkDownloads() }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }

    LazyVerticalGrid(GridCells.Adaptive(240.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t("قوائمي", "Playlists"), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
                Button(onClick = { creating = true }) { Icon(Icons.Default.Add, null); Text(t(" قائمة جديدة", " New playlist")) }
                GearButton(onSettings)
            }
        }
        if (playlists.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyHint(t("أنشئ قائمة للأغاني أو الأفلام، ثم أضف إليها من زر ⋮ على أي فيديو.", "Create a playlist for songs or movies, then add to it from the ⋮ button on any video."), icon = androidx.compose.material.icons.Icons.AutoMirrored.Filled.PlaylistAdd)
        }
        val series = playlists.filter { it.keep }
        val normal = playlists.filterNot { it.keep }
        if (series.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle(t("مسلسلاتي (فيديو)", "My series (video)")) }
        items(series, key = { it.id }) { p -> PlaylistCard(p, true) { onOpen(p.id) } }
        if (series.isNotEmpty() && normal.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle(t("قوائمي", "My playlists")) }
        items(normal, key = { it.id }) { p -> PlaylistCard(p, false) { onOpen(p.id) } }
    }
    if (creating) AlertDialog(
        onDismissRequest = { creating = false },
        title = { Text(t("قائمة جديدة", "New playlist")) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(t("الاسم، مثل: أغاني، أفلام", "Name, e.g. Songs, Movies")) }) },
        confirmButton = { TextButton(onClick = { LibraryStore.createPlaylist(name); name = ""; creating = false }) { Text(t("إنشاء", "Create")) } },
        dismissButton = { TextButton(onClick = { creating = false }) { Text(t("إلغاء", "Cancel")) } },
    )
}

@Composable
fun PlaylistCard(p: com.wetube.app.data.Playlist, series: Boolean, onClick: () -> Unit) {
            Card(
                Modifier.padding(6.dp).fillMaxWidth().clickable(onClick = onClick),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                Column {
                    Thumb(p.items.firstOrNull()?.thumbnail, -1, Modifier.padding(8.dp).fillMaxWidth())
                    Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (series) Icons.Default.Movie else Icons.AutoMirrored.Filled.QueueMusic, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(p.name, fontWeight = FontWeight.Bold, maxLines = 1)
                            val done = p.items.count { it.isLocal }
                            Text(if (series) t("${p.items.size} حلقة · $done محملة", "${p.items.size} episodes · $done downloaded") else t("${p.items.size} عنصر", "${p.items.size} items"),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
}

@Composable
fun PlaylistDetailScreen(id: String, actions: VideoActions, onBack: () -> Unit, onPlayList: (List<VideoItem>, Int, Boolean) -> Unit) {
    val playlists by LibraryStore.playlists.collectAsState()
    val p = playlists.find { it.id == id }
    if (p == null) { androidx.compose.runtime.LaunchedEffect(Unit) { onBack() }; return }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var name by remember(p.name) { mutableStateOf(p.name) }
    var downloadAll by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    // "Fix wrong episodes": null = closed, empty list while checking (checking = true), then the findings.
    var fixes by remember { mutableStateOf<List<com.wetube.app.data.SeriesFix.Fix>?>(null) }
    var checking by remember { mutableStateOf(false) }
    val fixScope = androidx.compose.runtime.rememberCoroutineScope()
    val looksLikeSeries = remember(p.items) { com.wetube.app.data.SeriesFix.profile(p.items) != null }
    fixes?.let { list ->
        val usable = list.filter { it.replacement != null }
        AlertDialog(
            onDismissRequest = { if (!checking) fixes = null },
            title = { Text(t("إصلاح الحلقات الغلط", "Fix wrong episodes")) },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    when {
                        checking -> {
                            Text(t("أفحص الحلقات وأدوّر البديل في Dailymotion و OK.ru و VK و Odysee…", "Checking episodes and looking on Dailymotion, OK.ru, VK and Odysee…"))
                            androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                        }
                        list.isEmpty() -> Text(t("كل الحلقات من نفس المسلسل، ما فيه شي غلط.", "Every episode belongs to this series, nothing to fix."))
                        else -> list.forEach { f ->
                            Text(t("الحلقة ${f.suspect.number}", "Episode ${f.suspect.number}"), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                            Text(t("الغلط: ", "Wrong: ") + f.suspect.wrong.title, fontSize = 12.sp, maxLines = 2, color = MaterialTheme.colorScheme.error)
                            val r = f.replacement
                            Text(if (r != null) t("البديل: ", "Replace with: ") + r.title + " · " + com.wetube.app.data.MoreSources.label(r.url)
                                else t("ما لقيت بديل لهذي الحلقة", "No replacement found for this episode"),
                                fontSize = 12.sp, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = {
                if (!checking && usable.isNotEmpty()) TextButton(onClick = {
                    usable.forEach { f ->
                        val r = f.replacement!!
                        val wrong = f.suspect.wrong
                        // Downloaded wrong episode: delete its file and download the right one in its place.
                        val file = if (wrong.isLocal) LibraryStore.downloads.value.find { it.uri == wrong.localUri } else null
                        LibraryStore.replaceInPlaylist(id, f.suspect.index, r)
                        if (file != null) {
                            DownloadQueue.deleteFile(ctx, file)
                            DownloadQueue.enqueue(ctx, r, file.kind, if (file.kind == DownloadKind.VIDEO) 720 else 0, id)
                        }
                    }
                    android.widget.Toast.makeText(ctx, t("تم استبدال ${usable.size} حلقة", "Replaced ${usable.size} episodes"), android.widget.Toast.LENGTH_LONG).show()
                    fixes = null
                }) { Text(t("استبدال (${usable.size})", "Replace (${usable.size})")) }
            },
            dismissButton = { if (!checking) TextButton(onClick = { fixes = null }) { Text(t("إغلاق", "Close")) } },
        )
    }
    if (downloadAll) {
        val online = p.items.filter { !it.isLocal }
        AlertDialog(
            onDismissRequest = { downloadAll = false },
            title = { Text(t("تحميل كل القائمة (${online.size})", "Download the whole playlist (${online.size})")) },
            text = {
                Column {
                    listOf(
                        Triple("MP3", DownloadKind.MP3, 0), Triple(t("صوت أصلي M4A", "Original audio M4A"), DownloadKind.AUDIO, 0),
                        Triple(t("فيديو 720p", "Video 720p"), DownloadKind.VIDEO, 720), Triple(t("فيديو 360p (أصغر)", "Video 360p (smaller)"), DownloadKind.VIDEO, 360),
                    ).forEach { (label, kind, h) ->
                        TextButton(onClick = {
                            online.forEach { DownloadQueue.enqueue(ctx, it, kind, h, folder = p.name) }
                            android.widget.Toast.makeText(ctx, t("أُضيف ${online.size} ملف إلى التحميلات", "Added ${online.size} files to downloads"), android.widget.Toast.LENGTH_SHORT).show()
                            downloadAll = false
                        }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { downloadAll = false }) { Text(t("إلغاء", "Cancel")) } },
        )
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("رجوع", "Back")) }
                SectionTitle(p.name, Modifier.weight(1f))
                IconButton(onClick = { renaming = true }) { Icon(Icons.Default.Edit, t("إعادة تسمية", "Rename")) }
                IconButton(onClick = { deleting = true }) { Icon(Icons.Default.Delete, t("حذف القائمة", "Delete playlist")) }
            }
        }
        if (p.items.isNotEmpty()) item {
            Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onPlayList(p.items, 0, false) }) { Icon(Icons.Default.PlayArrow, null); Text(t(" تشغيل", " Play")) }
                OutlinedButton(onClick = { onPlayList(p.items, 0, true) }) { Icon(Icons.Default.Headphones, null); Text(t(" صوت فقط", " Audio only")) }
                OutlinedButton(onClick = {
                    onPlayList(p.items.shuffled(), 0, false)
                }) { Icon(Icons.Default.Shuffle, null); Text(t(" عشوائي", " Shuffle")) }
                OutlinedButton(onClick = { downloadAll = true }) { Icon(Icons.Default.Download, null); Text(t(" تحميل الكل", " Download all")) }
                if (looksLikeSeries) OutlinedButton(onClick = {
                    checking = true; fixes = emptyList()
                    val items = p.items
                    fixScope.launch {
                        val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { com.wetube.app.data.SeriesFix.check(items) }.getOrDefault(emptyList()) }
                        checking = false; fixes = found
                    }
                }) { Icon(Icons.Default.Build, null); Text(t(" إصلاح الحلقات الغلط", " Fix wrong episodes")) }
            }
        } else item { EmptyHint(t("القائمة فاضية. ضيف لها من زر ⋮ على أي فيديو.", "Empty for now. Add to it from the ⋮ button on any video."), icon = androidx.compose.material.icons.Icons.AutoMirrored.Filled.QueueMusic) }
        itemsIndexed(p.items, key = { i, v -> "$i" + v.key }) { i, v ->
            VideoRow(v, { onPlayList(p.items, i, false) }, actions, trailing = {
                // One small button so the title keeps its room (up / down / remove are inside).
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.SwapVert, t("ترتيب", "Arrange")) }
                    androidx.compose.material3.DropdownMenu(menu, { menu = false }) {
                        if (i > 0) androidx.compose.material3.DropdownMenuItem({ Text(t("نقل لأعلى", "Move up")) }, { menu = false; LibraryStore.moveInPlaylist(id, i, i - 1) },
                            leadingIcon = { Icon(Icons.Default.KeyboardArrowUp, null) })
                        if (i < p.items.lastIndex) androidx.compose.material3.DropdownMenuItem({ Text(t("نقل لأسفل", "Move down")) }, { menu = false; LibraryStore.moveInPlaylist(id, i, i + 1) },
                            leadingIcon = { Icon(Icons.Default.KeyboardArrowDown, null) })
                        androidx.compose.material3.DropdownMenuItem({ Text(t("إزالة من القائمة", "Remove from playlist")) }, { menu = false; LibraryStore.removeFromPlaylist(id, i) },
                            leadingIcon = { Icon(Icons.Default.Close, null) })
                    }
                }
            })
        }
    }
    if (renaming) AlertDialog(
        onDismissRequest = { renaming = false }, title = { Text(t("إعادة تسمية", "Rename")) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { LibraryStore.renamePlaylist(id, name); renaming = false }) { Text(t("حفظ", "Save")) } },
    )
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false }, title = { Text(t("حذف «${p.name}»؟", "Delete \"${p.name}\"?")) },
        confirmButton = { TextButton(onClick = { deleting = false; onBack(); LibraryStore.deletePlaylist(id) }) { Text(t("حذف", "Delete")) } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(t("إلغاء", "Cancel")) } },
    )
}
