package com.example.byokchat.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Empty chat.
 * - no provider yet: a card "No AI connected";
 * - provider but no model chosen: a card "Choose a model";
 * - otherwise just the greeting "Hi, Welcome" (no suggestions).
 *
 * [greetingVisible]: Duy 03/12/2026 — in a new chat the greeting
 * disappears the moment the user types or the keyboard opens (no
 * animation at all — it must never be seen sliding up/down with the
 * keyboard), and fades back in, in place, only when the input is
 * completely empty, there is no conversation yet, and the keyboard is
 * hidden. Only the greeting text animates (the setup cards stay put);
 * it keeps its layout space while hidden so nothing jumps.
 */
@Composable
fun ChatEmptyState(
    noProvider: Boolean,
    noModel: Boolean,
    onConnect: () -> Unit,
    onPickModel: () -> Unit,
    modifier: Modifier = Modifier,
    greetingVisible: Boolean = true,
) {
    Column(
        modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            noProvider -> Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No AI connected yet", style = MaterialTheme.typography.titleMedium)
                    Text("Connect an AI (OpenAI, Gemini, or a compatible server...) to start chatting.")
                    Button(onClick = onConnect) { Text("Connect AI") }
                }
            }
            noModel -> Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Choose a model", style = MaterialTheme.typography.titleMedium)
                    Text("Pick a model so the AI can answer you.")
                    Button(onClick = onPickModel) { Text("Choose model") }
                }
            }
            else -> {
                // Hide instantly (snap), fade back in (tween): the greeting
                // must never be caught mid-slide while the keyboard moves.
                val greetingAlpha by animateFloatAsState(
                    targetValue = if (greetingVisible) 1f else 0f,
                    animationSpec = if (greetingVisible) tween(durationMillis = 300) else snap(),
                    label = "greetingAlpha",
                )
                Text(
                    "Hi, Welcome",
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.alpha(greetingAlpha),
                )
            }
        }
    }
}
