package com.wetube.app.ui

import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.FastForward
import com.wetube.app.data.t
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Language
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Refresh
import kotlinx.coroutines.launch
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wetube.app.data.Settings

@Composable
fun SettingsScreen(onBack: () -> Unit = {}) {
    val ctx = LocalContext.current
    val tree by Settings.saveTree.collectAsState()
    val kbps by Settings.mp3Kbps.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val moveStatus by com.wetube.app.download.DownloadQueue.moveStatus.collectAsState()
    val autoUpdate by Settings.autoUpdate.collectAsState()
    val themeMode by Settings.theme.collectAsState()
    val accentIdx by Settings.accent.collectAsState()
    val updateStatus by com.wetube.app.data.Updater.status.collectAsState()
    val update by com.wetube.app.data.Updater.available.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { Settings.setSaveTree(ctx, uri) }
                .onSuccess {
                    Toast.makeText(ctx, t("سيتم الحفظ في: ", "Will save to: ") + Settings.describe(uri), Toast.LENGTH_LONG).show()
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) { com.wetube.app.download.DownloadQueue.relocateAll(ctx, uri) }
                }
                .onFailure { Toast.makeText(ctx, t("تعذّر استخدام هذا المجلد، اختر مجلدًا آخر", "This folder cannot be used, choose another one"), Toast.LENGTH_LONG).show() }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, t("رجوع", "Back"))
                }
                Text(t("الإعدادات", "Settings"), fontWeight = FontWeight.Bold, fontSize = 20.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
                androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(com.wetube.app.R.drawable.logo_round), null,
                    Modifier.padding(end = 12.dp).size(64.dp),
                )
                Column {
                    Text(t("الإعدادات", "Settings"), fontWeight = FontWeight.Bold, fontSize = 22.sp)
                    Text("WeTube " + com.wetube.app.BuildConfig.VERSION_NAME, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
                        Text(t("  مكان حفظ التحميلات", "  Download location"), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    Text(Settings.describe(tree), modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.secondary)
                    Text(t("افتراضيًا تُحفظ الملفات داخل البرنامج. اضغط «اختيار مجلد»، ثم اختر بطاقة SD أو أي مكان من القائمة الجانبية، وادخل المجلد الذي تريده، واضغط «استخدام هذا المجلد» ثم «سماح». ستنتقل كل الملفات المحفوظة إليه تلقائيًا.", "By default files are saved inside the app. Tap \"Choose folder\", pick the SD card or any location from the side menu, open the folder you want, then tap \"Use this folder\" and \"Allow\". All saved files will be moved there automatically."),
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (moveStatus != null) Text(moveStatus!!, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp))
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { picker.launch(null) }) { Text(t("اختيار مجلد", "Choose folder")) }
                        if (tree != null) OutlinedButton(onClick = {
                            Settings.setSaveTree(ctx, null)
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) { com.wetube.app.download.DownloadQueue.relocateAll(ctx, null) }
                        }) { Text(t("الحفظ داخل البرنامج", "Save inside the app")) }
                    }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Language, null, tint = MaterialTheme.colorScheme.primary)
                        Text("  اللغة / Language", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val en = Settings.isEnglish
                        FilterChip(selected = !en, onClick = {
                            if (en) { Settings.setEnglish(ctx, false); (ctx as? android.app.Activity)?.recreate() }
                        }, label = { Text("العربية") })
                        FilterChip(selected = en, onClick = {
                            if (!en) { Settings.setEnglish(ctx, true); (ctx as? android.app.Activity)?.recreate() }
                        }, label = { Text("English") })
                    }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Palette, null, tint = MaterialTheme.colorScheme.primary)
                        Text(t("  المظهر", "  Appearance"), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    Row(Modifier.padding(top = 10.dp).horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(t("داكن", "Dark"), t("فاتح", "Light"), t("حسب الجهاز", "System"), t("أسود كامل", "Pure black")).forEachIndexed { i, label ->
                            FilterChip(selected = themeMode == i, onClick = { Settings.setTheme(ctx, i) }, label = { Text(label) })
                        }
                    }
                    Text(t("اللون الأساسي", "Accent color"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Accents.forEachIndexed { i, (name, darkC, lightC) ->
                            androidx.compose.foundation.layout.Box(
                                Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(if (themeMode == 1) lightC else darkC)
                                    .then(if (accentIdx == i) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, androidx.compose.foundation.shape.CircleShape) else Modifier)
                                    .clickable { Settings.setAccent(ctx, i) },
                                contentAlignment = Alignment.Center,
                            ) { if (accentIdx == i) Text("✓", color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
                        Text(t("  التحديث التلقائي", "  Auto update"), fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                        androidx.compose.material3.Switch(checked = autoUpdate, onCheckedChange = { Settings.setAutoUpdate(ctx, it) })
                    }
                    Text(t("يبحث البرنامج عن نسخة جديدة عند فتحه، ويعرض عليك تثبيتها. النسخة الحالية: ", "The app checks for a new version when it opens and offers to install it. Current version: ") + com.wetube.app.BuildConfig.VERSION_NAME,
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
                    if (updateStatus != null) Text(updateStatus!!, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp,
                        modifier = Modifier.padding(bottom = 4.dp))
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { scope.launch { com.wetube.app.data.Updater.check(ctx, manual = true) } },
                            modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                            Text(t("  فحص الآن", "  Check now"), maxLines = 1)
                        }
                        update?.let { u ->
                            Button(onClick = { scope.launch { runCatching { com.wetube.app.data.Updater.downloadAndInstall(ctx, u) } } },
                                modifier = Modifier.weight(1f)) { Text(t("تحديث إلى ${u.version}", "Update to ${u.version}"), maxLines = 1) }
                        }
                    }
                    androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text(t("تحديث المصادر", "Update sources"), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(t("إذا توقفت الفيديوهات عن العمل: يمسح بيانات يوتيوب المحفوظة ويبحث عن نسخة أحدث من البرنامج فيها مصادر محدّثة.",
                        "If videos stop working: clears saved YouTube data and looks for a newer app version with updated sources."),
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
                    Button(onClick = {
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            com.wetube.app.data.YouTubeRepo.resetSources()
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                Toast.makeText(ctx, t("تم تحديث المصادر، جرّب الفيديو مرة ثانية", "Sources refreshed, try the video again"), Toast.LENGTH_LONG).show()
                            }
                            com.wetube.app.data.Updater.check(ctx, manual = true)
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                        Text(t("  تحديث المصادر", "  Update sources"), maxLines = 1)
                    }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(t("الإنترنت الضعيف والتحميل", "Weak internet and downloads"), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    FlagRow(Settings.dataSaver, t("توفير البيانات", "Data saver"),
                        t("فيديو بجودة 240p وصور مصغرة صغيرة. الجودة التلقائية تنزل لحالها لما يضعف النت.", "240p video and small thumbnails. Auto quality already drops when the connection weakens.")) {
                        com.wetube.app.player.PlayerConnection.applyDataSaver()
                    }
                    FlagRow(Settings.wifiOnly, t("التحميل على الواي فاي بس", "Download on Wi-Fi only"),
                        t("التحميلات تنتظر لين تتصل بواي فاي.", "Downloads wait until you're on Wi-Fi."))
                    FlagRow(Settings.nightOnly, t("التحميل بالليل", "Download at night"),
                        t("التحميلات تبدأ من 12 بالليل لين 6 الصبح. خل التطبيق مفتوح أو بالخلفية.", "Downloads run from midnight to 6 AM. Keep the app open or in the background."))
                    FlagRow(Settings.subsWithDownloads, t("حمّل الترجمة مع الفيديو", "Save subtitles with videos"),
                        t("العربي أولاً، وتشتغل بدون إنترنت.", "Arabic first; works offline."))
                    FlagRow(Settings.autoDeleteWatched, t("احذف الحلقات اللي خلصت مشاهدتها", "Delete episodes after watching"),
                        t("يوفر المساحة. الحلقة تبقى في القائمة وتشتغل من النت.", "Saves space. The episode stays in its playlist and plays online."))
                }
            }
            val sponsor by Settings.sponsorBlock.collectAsState()
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FastForward, null, tint = MaterialTheme.colorScheme.primary)
                        Text(t("  تخطي الرعايات والمقدمات", "  Skip sponsors and intros"), fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                        androidx.compose.material3.Switch(checked = sponsor, onCheckedChange = { Settings.setSponsorBlock(ctx, it) })
                    }
                    Text(t("يتخطى تلقائياً إعلانات الرعاية والمقدمات والخواتم وطلبات الاشتراك داخل الفيديو، حسب تحديد مستخدمي SponsorBlock.",
                        "Automatically skips in-video sponsor reads, intros, outros and subscribe reminders, as marked by SponsorBlock users."),
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Keyboard, null, tint = MaterialTheme.colorScheme.primary)
                        Text(t("  اختصارات الكيبورد", "  Keyboard shortcuts"), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    KeyShortcuts.list.forEach { (k, d) ->
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(k, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                style = androidx.compose.ui.text.TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                                modifier = Modifier.width(120.dp)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp))
                            Text(d, fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.MusicNote, null, tint = MaterialTheme.colorScheme.primary)
                        Text(t("  جودة MP3", "  MP3 quality"), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    Text(t("الأعلى = صوت أنقى وملف أكبر", "Higher = cleaner sound and bigger file"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp))
                    val levels = listOf(128, 192, 256, 320)
                    androidx.compose.material3.SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        levels.forEachIndexed { i, k ->
                            SegmentedButton(
                                selected = kbps == k,
                                onClick = { Settings.setMp3Kbps(ctx, k) },
                                shape = androidx.compose.material3.SegmentedButtonDefaults.itemShape(i, levels.size),
                                icon = {},
                                label = {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("$k", fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                                        Text("kbps", fontSize = 10.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                },
                            )
                        }
                    }
                    Text(when (kbps) { 128 -> t("صغير الحجم", "Smallest file"); 192 -> t("متوازن", "Balanced"); 256 -> t("جودة عالية", "High quality"); else -> t("أعلى جودة", "Best quality") },
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }
}


@Composable
private fun FlagRow(flag: Settings.Flag, title: String, sub: String, after: () -> Unit = {}) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val on by flag.state.collectAsState()
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(checked = on, onCheckedChange = { flag.set(ctx, it); after() })
    }
}
