@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.wetube.app.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

/** Set by the screen switcher so a video's thumbnail can grow into the player when it opens. */
val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalScreenScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

@Composable
fun Modifier.sharedVideo(url: String?): Modifier {
    val shared = LocalSharedScope.current
    val screen = LocalScreenScope.current
    if (shared == null || screen == null || url.isNullOrBlank()) return this
    return with(shared) {
        this@sharedVideo.sharedElement(
            rememberSharedContentState("video-$url"), screen,
            renderInOverlayDuringTransition = false,
        )
    }
}
