package com.example.byokchat.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Detent 1 of the two-level text sheet: the Tool picker's real opening
 * height, measured from its layout (ToolPickerSheet.kt) instead of
 * guessed — the old 600.dp did not match it on device. The Tool sheet
 * is a ModalBottomSheet whose content is: header 40.dp (the "Xong"
 * button) + search 56.dp + chips 32.dp + list 420.dp (fixed) + 3 gaps
 * of 8.dp = 572.dp, plus the ModalBottomSheet drag-handle zone
 * (~20.dp). The navigation-bar inset is read at runtime and added on
 * top, so detent 1 matches on gesture and 3-button navigation alike.
 * (The Model picker is 16.dp shorter — its header is a plain title —
 * so detent 1 also reads as the same height as the Model sheet.)
 * Level 2 is the full screen height.
 */
private val TextSheetDetent1ContentHeight = 572.dp
private val ModalBottomSheetHandleHeight = 20.dp

/**
 * Bottom sheet with two levels for editing a long text (Description for
 * Main, System prompt, Metadata stop phrases). Level 1 is the
 * picker-sheet height; level 2 is the full screen. Tap the handle to
 * switch levels, drag it up to expand, drag it down to shrink back to
 * level 1 and further down to close.
 * No autofocus: the keyboard only opens when the user taps the field
 * (the window resizes for the keyboard — adjustResize — so the sheet
 * rises with it on its own).
 *
 * @param subtitle one short line shown under the title (null = no line).
 * @param validate returns an error message for the current text, or null
 * when it is valid; while an error is shown the field is marked red and
 * Done is disabled. Defaults to always valid.
 */
@Composable
fun TwoLevelTextSheet(
    title: String,
    initialText: String,
    placeholder: String,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    validate: (String) -> String? = { null },
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    val errorText = validate(text)
    var expanded by remember { mutableStateOf(false) }
    var dragTotalPx by remember { mutableFloatStateOf(0f) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    // Slide-up on open, like a ModalBottomSheet: the sheet starts fully
    // below the screen and slides in. 1f = fully below, 0f = in place.
    // The scrim fades in with the same motion.
    val enterProgress = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        enterProgress.animateTo(0f, tween(durationMillis = 350, easing = FastOutSlowInEasing))
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenHeight = maxHeight
        val navBottom = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
        val level1Height = (TextSheetDetent1ContentHeight + ModalBottomSheetHandleHeight + navBottom)
            .coerceAtMost(screenHeight)
        val targetHeight = if (expanded) screenHeight else level1Height
        val height by animateDpAsState(
            targetValue = targetHeight,
            animationSpec = tween(300),
            label = "textSheetHeight",
        )
        // Scrim.
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f * (1f - enterProgress.value)))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(height)
                .offset {
                    val hPx = with(density) { height.toPx() }
                    IntOffset(0, (enterProgress.value * hPx).roundToInt() + dragOffsetPx.roundToInt())
                }
                // Swallow taps on the sheet itself so they don't reach the scrim behind it.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .background(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = if (expanded) RectangleShape
                    else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                )
        ) {
            // Drag handle: tap toggles the level, drag up expands, drag
            // down shrinks to level 1 and further down closes.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .pointerInput(expanded) {
                        detectTapGestures(onTap = { expanded = !expanded })
                    }
                    .pointerInput(expanded) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                dragTotalPx = 0f
                                dragOffsetPx = 0f
                            },
                            onVerticalDrag = { _, dragAmount ->
                                dragTotalPx += dragAmount
                                dragOffsetPx = dragTotalPx.coerceAtLeast(0f)
                            },
                            onDragEnd = {
                                val upThreshold = with(density) { 60.dp.toPx() }
                                val downThreshold = with(density) { 90.dp.toPx() }
                                when {
                                    dragTotalPx < -upThreshold && !expanded -> expanded = true
                                    dragTotalPx > downThreshold -> if (expanded) expanded = false else onDismiss()
                                }
                                dragTotalPx = 0f
                                dragOffsetPx = 0f
                            },
                            onDragCancel = {
                                dragTotalPx = 0f
                                dragOffsetPx = 0f
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(width = 32.dp, height = 4.dp)
                        .background(
                            MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(2.dp),
                        )
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(enabled = errorText == null, onClick = { onDone(text) }) {
                    Text("Done", fontWeight = FontWeight.Bold)
                }
            }
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            // Default OutlinedTextField colours (visible outline, like the
            // Name/Role fields): the old transparent border/container
            // made the field invisible when empty. The placeholder keeps
            // it recognisable as a text field even with no content.
            // The current value is the draft's (the same state the row
            // preview reads), so it shows on open.
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
                placeholder = { Text(placeholder) },
                isError = errorText != null,
                supportingText = { if (errorText != null) Text(errorText) },
            )
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}
