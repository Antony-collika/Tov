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
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
 * - otherwise the greeting "Hi, Welcome" — baked into the Welcome top
 *   art for art themes ([hasTopArt], nothing drawn here: text + scene
 *   are ONE block that slides up with the keyboard and fades out
 *   together when the first message is sent), or a real Text for
 *   themes with no top art yet (Light, Dark, Ember), sliding up by
 *   [welcomeOffset] like the art themes. The greeting NEVER hides while
 *   typing or while the keyboard is open. Only the greeting moves; the
 *   setup cards stay put.
 */
@Composable
fun ChatEmptyState(
    noProvider: Boolean,
    noModel: Boolean,
    onConnect: () -> Unit,
    onPickModel: () -> Unit,
    modifier: Modifier = Modifier,
    /** True when the theme's top art carries the baked greeting. */
    hasTopArt: Boolean,
    /**
     * Upward push of the greeting, following the keyboard — as a State
     * (see [rememberWelcomeOffset]). Read inside Modifier.offset { }
     * (layout phase), so the text slides with no recomposition.
     */
    welcomeOffsetState: State<IntOffset>? = null,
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
            hasTopArt -> {
                // Ready state, art themes: the greeting is baked into the
                // top art — nothing to draw here.
            }
            else -> {
                // Ready state, text-only themes (Light, Dark, Ember):
                // the greeting is still a real Text (no art to bake it
                // into), sliding up by the same block offset.
                Text(
                    "Hi, Welcome",
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.offset { welcomeOffsetState?.value ?: IntOffset.Zero },
                )
            }
        }
    }
}
