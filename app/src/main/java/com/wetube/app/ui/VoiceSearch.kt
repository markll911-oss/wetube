package com.wetube.app.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.wetube.app.data.t

/**
 * Microphone button for search: pick Arabic or English, speak, and the words are searched.
 * Uses the phone's own speech recognition (Google), so nothing extra is installed.
 */
@Composable
fun VoiceSearchButton(onResult: (String) -> Unit) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
                ?.takeIf { it.isNotEmpty() }?.let(onResult)
        }
    }
    fun listen(lang: String, prompt: String) {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
            .putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, lang)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        try { launcher.launch(intent) } catch (e: ActivityNotFoundException) {
            Toast.makeText(ctx, t("البحث بالصوت غير متوفر على هذا الجهاز", "Voice search isn't available on this device"), Toast.LENGTH_LONG).show()
        }
    }
    Box {
        IconButton(onClick = { menu = true }) { Icon(Icons.Default.Mic, t("بحث بالصوت", "Voice search")) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("عربي") }, onClick = { menu = false; listen("ar", "تكلّم الحين…") })
            DropdownMenuItem(text = { Text("English") }, onClick = { menu = false; listen("en-US", "Speak now…") })
        }
    }
}
