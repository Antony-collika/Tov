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

internal val GreetingContentPadding = 24.dp

@Composable
fun ChatEmptyState(
    noProvider: Boolean,
    noModel: Boolean,
    onConnect: () -> Unit,
    onPickModel: () -> Unit,
    modifier: Modifier = Modifier,
    hasTopArt: Boolean,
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
            }
            else -> {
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
