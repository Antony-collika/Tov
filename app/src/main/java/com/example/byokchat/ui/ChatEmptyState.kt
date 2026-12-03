package com.example.byokchat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/**
 * Padding around the greeting content inside ChatEmptyState's column.
 * Shared with ChatScreen's predetermined push distance D, so the D
 * formula and the layout can never drift apart.
 */
internal val GreetingContentPadding = 24.dp

/**
 * Empty chat.
 * - no provider yet: a card "No AI connected";
 * - provider but no model chosen: a card "Choose a model";
 * - otherwise just the greeting "Hi, Welcome" (no suggestions).
 *
 * [welcomeOffset] / [onGreetingPlaced]: Duy 03/12/2026 (Claude-style
 * push-up block) — the greeting text and the Welcome top art (see
 * ChatBackground) form ONE block: the text slides up by [welcomeOffset]
 * together with the art when the keyboard opens, and the whole block
 * fades out when the first message is sent (see ChatScreen's
 * AnimatedVisibility). The text NEVER hides while typing or while the
 * keyboard is open. [onGreetingPlaced] reports the text's layout
 * coordinates so ChatScreen can measure the push distance D (greeting
 * bottom minus art bottom) at runtime. Only the greeting text moves;
 * the setup cards stay put.
 */
@Composable
fun ChatEmptyState(
    noProvider: Boolean,
    noModel: Boolean,
    onConnect: () -> Unit,
    onPickModel: () -> Unit,
    modifier: Modifier = Modifier,
    welcomeOffset: IntOffset = IntOffset.Zero,
    onGreetingPlaced: ((LayoutCoordinates) -> Unit)? = null,
) {
    Column(
        modifier.padding(GreetingContentPadding),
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
                Text(
                    "Hi, Welcome",
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .offset { welcomeOffset }
                        .onGloballyPositioned { onGreetingPlaced?.invoke(it) },
                )
            }
        }
    }
}
