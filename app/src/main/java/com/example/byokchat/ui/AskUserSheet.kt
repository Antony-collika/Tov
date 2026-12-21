package com.example.byokchat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.byokchat.container
import com.example.byokchat.tools.AskUserAnswer
import com.example.byokchat.tools.AskUserRequest
import androidx.compose.material3.MaterialTheme

/**
 * Shown app-wide when Main asks the user a question (ask_user tool,
 * 08/12/2026, Duy) — same host pattern as [ConfirmationHost]: the
 * broker holds the pending request, the sheet answers it. Back,
 * scrim tap and swipe never dismiss it (Duy, 21/12/2026): the user
 * must tap Send answers or Skip all, so an accidental touch is
 * never read as skipping.
 */
@Composable
fun AskUserHost() {
    val container = LocalContext.current.container
    val broker = container.askUser
    val pending by broker.pending.collectAsState()
    val req = pending.firstOrNull() ?: return
    AskUserSheet(
        req = req,
        onSubmit = { answers -> broker.resolve(req, answers) },
        onSkipAll = { broker.skipAll(req) },
    )
}

/**
 * The questions Main asked: 1-3 questions, each with 2-4 tappable
 * options and an optional note field. Anything left unanswered is a
 * skip — the model decides that question itself. "Send answers"
 * submits even with unanswered questions; "Skip all" skips them all.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AskUserSheet(
    req: AskUserRequest,
    onSubmit: (List<AskUserAnswer>) -> Unit,
    onSkipAll: () -> Unit,
) {
    // Keyed by the request id so a second question round starts fresh.
    val selected = remember(req.id) { mutableStateMapOf<Int, Int>() }
    val notes = remember(req.id) { mutableStateMapOf<Int, String>() }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden },
    )
    fun answers(): List<AskUserAnswer> = req.questions.indices.map { i ->
        AskUserAnswer(selected[i], notes[i].orEmpty().trim())
    }
    ModalBottomSheet(onDismissRequest = { /* must choose a button */ }, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.75f)
                .padding(horizontal = 16.dp).navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Main has a question for you", style = MaterialTheme.typography.titleMedium)
            Text(
                "Tap an option for each question, or leave it blank to skip it — skipped questions are decided by Main.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            req.questions.forEachIndexed { qi, q ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Q${qi + 1}: ${q.question}", style = MaterialTheme.typography.titleSmall)
                    q.options.forEachIndexed { oi, opt ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { selected[qi] = oi },
                        ) {
                            RadioButton(
                                selected = selected[qi] == oi,
                                onClick = { selected[qi] = oi },
                            )
                            Column(Modifier.padding(start = 4.dp)) {
                                Text(opt.label, fontWeight = FontWeight.Bold)
                                if (opt.description.isNotBlank()) {
                                    Text(
                                        opt.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = notes[qi].orEmpty(),
                        onValueChange = { notes[qi] = it },
                        label = { Text("Add a note (optional)") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onSkipAll) { Text("Skip all") }
                Button(onClick = { onSubmit(answers()) }) { Text("Send answers", fontWeight = FontWeight.Bold) }
            }
        }
    }
}
