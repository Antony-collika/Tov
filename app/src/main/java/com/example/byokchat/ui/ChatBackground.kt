package com.example.byokchat.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.byokchat.R
import com.example.byokchat.container
import com.example.byokchat.data.ThemeMode

/**
 * Ocean theme background art for the chat screen (spec §4, D15, D16,
 * D29). ONE background, drawn once behind the whole Scaffold, so it
 * shows behind the top bar and the input bar too.
 *
 * The waves are the static base: the same in the empty and the
 * conversation states, never swapped. The Welcome art (sailboat /
 * mountains / sea) is PART of this background — not a separate layer
 * in the content (D29, Duy 02/12/2026): it sits at the top of the
 * background, and it fades in/out smoothly (Crossfade) when the chat
 * goes from empty to having messages, so there is no abrupt swap, no
 * jerk and no ghost. The greeting text sits below it (the content
 * reserves the same 280dp — see ChatScreen).
 *
 * `isEmpty` must already mean "truly empty" (messages loaded AND the
 * list empty) — the caller passes `visible.isEmpty() && messagesLoaded`,
 * so opening an existing chat never flashes the Welcome art while its
 * messages are still loading. Other themes: nothing — the plain scheme
 * background stays.
 */
@Composable
fun ChatBackground(theme: ThemeMode, isEmpty: Boolean, modifier: Modifier = Modifier) {
    if (theme != ThemeMode.OCEAN) return
    Box(modifier.fillMaxSize()) {
        Image(
            painter = painterResource(R.drawable.chat_ocean),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        Crossfade(
            targetState = isEmpty,
            label = "welcomeArt",
            modifier = Modifier.fillMaxWidth().height(280.dp).align(Alignment.TopCenter),
        ) { empty ->
            if (empty) {
                Image(
                    painter = painterResource(R.drawable.welcome_ocean),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillWidth,
                )
            }
        }
    }
}

/**
 * Shared background for Settings and ALL its sub-screens (D26, Duy
 * 02/12/2026): the same full-height Ocean scene as Settings, behind
 * the whole screen — top bar included. The caller wraps its Scaffold
 * in this and sets the Scaffold container colour to Transparent when
 * `isOcean` is true, so the scene shows through. Light/Dark are
 * identical to before (no image, plain scheme background).
 *
 * The scene is `band_ocean` (the Settings background), NOT `chat_ocean`
 * (the Chat waves): sub-screens belong to Settings, so they share its
 * background, as Duy asked.
 */
@Composable
fun SettingsBackground(content: @Composable (isOcean: Boolean) -> Unit) {
    val theme by LocalContext.current.container.settings.themeMode.collectAsState()
    val isOcean = theme == ThemeMode.OCEAN
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (isOcean) {
            Image(
                painter = painterResource(R.drawable.band_ocean),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        content(isOcean)
    }
}


