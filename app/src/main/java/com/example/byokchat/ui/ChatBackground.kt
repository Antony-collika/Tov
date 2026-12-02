package com.example.byokchat.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.byokchat.R
import com.example.byokchat.data.ThemeMode

/**
 * Ocean theme background art for the chat screen (spec §4, D15, D16).
 * ONE background for both states: the full-height waves, drawn once,
 * static, covering the whole screen (the caller puts this behind the
 * Scaffold, so it shows behind the top bar and the input bar too).
 * There is NO switch between a Welcome image and a waves image when
 * messages appear — that hard switch is what caused the ghost /
 * afterimage when opening an existing chat. The Welcome illustration
 * is a separate top image (see [WelcomeIllustration]), not a background.
 * Other themes: nothing — the plain scheme background stays.
 */
@Composable
fun ChatBackground(theme: ThemeMode, hasMessages: Boolean, modifier: Modifier = Modifier) {
    // hasMessages is kept for callers, but the background no longer
    // depends on it — the waves are the same in both states.
    if (theme != ThemeMode.OCEAN) return
    Image(
        painter = painterResource(R.drawable.chat_ocean),
        contentDescription = null,
        modifier = modifier.fillMaxSize(),
        contentScale = ContentScale.Crop,
    )
}

/**
 * Ocean Welcome illustration (spec §3, D16): the sailboat / mountains /
 * sea art as a TOP illustration, 280dp tall. The greeting text sits
 * BELOW it — never centred on top of it.
 */
@Composable
fun WelcomeIllustration(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.welcome_ocean),
        contentDescription = null,
        modifier = modifier.fillMaxWidth().height(280.dp),
        contentScale = ContentScale.FillWidth,
    )
}
