package com.wetube.app.ui

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Colors taken from a video's thumbnail: a deep tone for backgrounds and a bright accent. */
data class ArtColors(val deep: Color, val accent: Color)

@Composable
fun rememberArtColors(url: String?, fallbackDeep: Color, fallbackAccent: Color): ArtColors {
    val ctx = LocalContext.current
    var target by remember { mutableStateOf(ArtColors(fallbackDeep, fallbackAccent)) }
    LaunchedEffect(url) {
        if (url == null) { target = ArtColors(fallbackDeep, fallbackAccent); return@LaunchedEffect }
        val req = ImageRequest.Builder(ctx).data(url).allowHardware(false).size(160).build()
        val bmp = (ctx.imageLoader.execute(req).drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        val p = withContext(Dispatchers.Default) { Palette.from(bmp).generate() }
        val deep = p.getDarkVibrantColor(p.getDarkMutedColor(p.getDominantColor(0xFF101418.toInt())))
        val accent = p.getLightVibrantColor(p.getVibrantColor(p.getLightMutedColor(0xFF14A3A1.toInt())))
        target = ArtColors(Color(deep), Color(accent))
    }
    val deep by animateColorAsState(target.deep, tween(900), label = "deep")
    val accent by animateColorAsState(target.accent, tween(900), label = "accent")
    return ArtColors(deep, accent)
}
