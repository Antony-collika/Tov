package com.example.byokchat.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.example.byokchat.R
import com.example.byokchat.data.ThemeMode

/**
 * Ocean theme background art for the chat screen (spec §4, D15).
 * Empty chat: the full Welcome illustration (sailboat). With messages:
 * the pale wave bands. Other themes: nothing — the plain scheme
 * background stays. Static art, drawn once behind the message list;
 * layout and components are untouched.
 */
@Composable
fun ChatBackground(theme: ThemeMode, hasMessages: Boolean, modifier: Modifier = Modifier) {
    if (theme != ThemeMode.OCEAN) return
    Image(
        painter = painterResource(if (hasMessages) R.drawable.chat_ocean else R.drawable.welcome_ocean),
        contentDescription = null,
        modifier = modifier.fillMaxSize(),
        contentScale = ContentScale.Crop,
    )
}
