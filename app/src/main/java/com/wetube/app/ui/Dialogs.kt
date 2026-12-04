package com.wetube.app.ui

import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.ClosedCaption
import com.wetube.app.data.t
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wetube.app.data.DownloadKind
import com.wetube.app.data.LibraryStore
import com.wetube.app.data.Streams
import com.wetube.app.data.VideoItem
import com.wetube.app.data.YouTubeRepo
import com.wetube.app.download.DownloadQueue
import androidx.compose.foundation.horizontalScroll

@Composable
fun AddToPlaylistDialog(item: VideoItem, onDismiss: () -> Unit) = AddToPlaylistDialog(listOf(item), onDismiss)

/** Adds one or many videos/songs (online or downloaded) to a playlist. */
@Composable
fun AddToPlaylistDialog(list: List<VideoItem>, onDismiss: () -> Unit) {
    val item = list.firstOrNull() ?: return
    val ctx = LocalContext.current
    val playlists by LibraryStore.playlists.collectAsState()
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("إضافة إلى قائمة تشغيل", "Add to playlist")) },
        text = {
            Column {
                Text(if (list.size == 1) item.title else t("${list.size} ملف", "${list.size} files"), maxLines = 2, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 280.dp).padding(top = 8.dp)) {
                    items(playlists, key = { it.id }) { p ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                list.forEach { v -> if (v.isLocal) LibraryStore.addLocalToPlaylist(p.id, v) else LibraryStore.addToPlaylist(p.id, v) }
                                Toast.makeText(ctx, t("أضيف إلى «${p.name}»", "Added to \"${p.name}\""), Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }.padding(vertical = 12.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.AutoMirrored.Filled.QueueMusic, null)
                            Text("  ${p.name}  (${p.items.size})")
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                val create = {
                    if (newName.isNotBlank()) {
                        val p = LibraryStore.createPlaylist(newName, list)
                        Toast.makeText(ctx, t("أُنشئت «${p.name}»", "Created \"${p.name}\""), Toast.LENGTH_SHORT).show()
                        onDismiss()
                    }
                }
                OutlinedTextField(
                    value = newName, onValueChange = { newName = it }, singleLine = true,
                    label = { Text(t("قائمة جديدة", "New playlist")) },
                    trailingIcon = { Icon(Icons.Default.Add, t("إنشاء", "Create"), Modifier.clickable { create() }) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { create() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t("إغلاق", "Close")) } },
    )
}

private class DlOption(val label: String, val sub: String, val kind: DownloadKind, val height: Int, val subUrl: String? = null, val lang: String = "")

@Composable
fun DownloadDialog(item: VideoItem, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var options by remember { mutableStateOf<List<DlOption>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val playlists by LibraryStore.playlists.collectAsState()
    var target by remember { mutableStateOf(DownloadQueue.lastPlaylistId?.takeIf { id -> LibraryStore.playlists.value.any { it.id == id } }) }
    LaunchedEffect(item.url) {
        if (com.wetube.app.data.Dailymotion.isDm(item.url)) {
            runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val vs = com.wetube.app.data.Dailymotion.variants(com.wetube.app.data.Dailymotion.hlsUrl(item.url))
                    buildList {
                        add(DlOption("MP3", t("تحويل الصوت إلى MP3 بجودة ${com.wetube.app.data.Settings.mp3Kbps.value}kbps", "Convert audio to MP3 at ${com.wetube.app.data.Settings.mp3Kbps.value}kbps"), DownloadKind.MP3, 0))
                        vs.filter { it.height > 0 }.forEach { v -> add(DlOption(t("فيديو ${v.height}p", "Video ${v.height}p"), "MP4", DownloadKind.VIDEO, v.height)) }
                    }
                }
            }.onSuccess { options = it }.onFailure { error = it.message ?: t("تعذّر جلب المعلومات", "Could not load details") }
            return@LaunchedEffect
        }
        runCatching {
            val info = YouTubeRepo.streamInfo(item.url)
            val heights = (Streams.avcVideoOnly(info, 2160).map { it.height } + Streams.muxed(info).map { it.height })
                .filter { it > 0 }.distinct().sortedDescending()
            buildList {
                add(DlOption("MP3", t("تحويل الصوت إلى MP3 بجودة ${com.wetube.app.data.Settings.mp3Kbps.value}kbps", "Convert audio to MP3 at ${com.wetube.app.data.Settings.mp3Kbps.value}kbps"), DownloadKind.MP3, 0))
                add(DlOption(t("صوت أصلي (M4A)", "Original audio (M4A)"), t("أسرع، بدون تحويل", "Faster, no conversion"), DownloadKind.AUDIO, 0))
                heights.forEach { h -> add(DlOption(t("فيديو ${h}p", "Video ${h}p"), "MP4", DownloadKind.VIDEO, h)) }
                // Subtitles (manual ones first), saved as .srt next to your videos.
                (info.subtitles ?: emptyList())
                    .filter { it.format == org.schabi.newpipe.extractor.MediaFormat.VTT && !it.content.isNullOrEmpty() }
                    .sortedBy { it.isAutoGenerated }
                    .distinctBy { it.languageTag + it.isAutoGenerated }
                    .take(8)
                    .forEach { s ->
                        add(DlOption(t("ترجمة: ", "Subtitles: ") + s.displayLanguageName + if (s.isAutoGenerated) t(" (تلقائية)", " (auto)") else "",
                            t("ملف SRT", "SRT file"), DownloadKind.VIDEO, -1, s.content, s.languageTag))
                    }
            }
        }.onSuccess { options = it }.onFailure { error = it.message ?: t("تعذّر جلب المعلومات", "Could not load details") }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("تحميل", "Download")) },
        text = {
            Column {
                Text(item.title, maxLines = 2, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (playlists.isNotEmpty()) {
                    Text(t("بعد التحميل أضفه إلى:", "After download, add to:"), fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 10.dp))
                    Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(top = 4.dp),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                        androidx.compose.material3.FilterChip(selected = target == null, onClick = { target = null },
                            label = { Text(t("بدون قائمة", "No playlist")) })
                        playlists.forEach { p ->
                            androidx.compose.material3.FilterChip(selected = target == p.id, onClick = { target = p.id },
                                label = { Text(p.name) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null, Modifier.size(18.dp)) })
                        }
                    }
                }
                when {
                    error != null -> Text(error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp))
                    options == null -> Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp)); Text(t("   جارٍ تجهيز الخيارات…", "   Preparing options…"))
                    }
                    else -> LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                        items(options!!) { o ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (o.subUrl != null) {
                                        val app = ctx.applicationContext
                                        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                                            val msg = runCatching { DownloadQueue.saveSubtitle(app, item.title, o.lang, o.subUrl) }
                                                .fold({ t("تم حفظ الترجمة في ", "Subtitles saved to ") + it }, { t("تعذّر حفظ الترجمة: ", "Could not save subtitles: ") + it.message })
                                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { Toast.makeText(app, msg, Toast.LENGTH_LONG).show() }
                                        }
                                    } else {
                                        DownloadQueue.lastPlaylistId = target
                                        DownloadQueue.enqueue(ctx, item, o.kind, o.height, target)
                                        val pn = playlists.find { it.id == target }?.name
                                        Toast.makeText(ctx, t("بدأ التحميل: ${o.label}", "Download started: ${o.label}") +
                                            (pn?.let { t(" ← «$it»", " → \"$it\"") } ?: ""), Toast.LENGTH_SHORT).show()
                                    }
                                    onDismiss()
                                }.padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(if (o.subUrl != null) Icons.Default.ClosedCaption else when (o.kind) {
                                    DownloadKind.MP3 -> Icons.Default.MusicNote
                                    DownloadKind.AUDIO -> Icons.Default.AudioFile
                                    DownloadKind.VIDEO -> Icons.Default.Movie
                                }, null, tint = MaterialTheme.colorScheme.primary)
                                androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(o.label, fontSize = 16.sp)
                                    Text(o.sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t("إغلاق", "Close")) } },
    )
}
