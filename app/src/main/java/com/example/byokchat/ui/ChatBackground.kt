package com.example.byokchat.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.byokchat.R
import com.example.byokchat.container
import com.example.byokchat.data.ThemeMode
import kotlin.math.max
import kotlin.math.roundToInt

// Drawable-space bottom edge of the movable top art (measured from the
// split *_top.xml files: the Forest fantasy spans y 238..383.2, the Ocean
// sea band ends at y 391). ChatScreen uses these to measure the push
// distance D at runtime (greeting bottom minus art bottom).
internal const val FOREST_TOP_ART_BOTTOM = 383f
internal const val OCEAN_TOP_ART_BOTTOM = 391f

/**
 * Bottom edge (window px) of the top art inside a full-screen Crop image.
 * The image is laid out with the same Crop geometry as the background, so
 * the art's edge is the image rect's top + the Crop vertical offset + the
 * art's drawable-space bottom scaled by the Crop scale.
 */
internal fun measureTopArtBottomPx(coords: LayoutCoordinates, artBottomDrawable: Float): Int {
    val rect = coords.boundsInWindow()
    val scale = max(rect.width / 400f, rect.height / 800f)
    val offsetY = (rect.height - 800f * scale) / 2f
    return (rect.top + offsetY + artBottomDrawable * scale).roundToInt()
}

/**
 * Ocean theme background art for the chat screen (spec §4, D15, D16,
 * D29). ONE background, drawn once behind the whole Scaffold, so it
 * shows behind the top bar and the input bar too.
 *
 * The background keeps the FULL (keyboard-closed) window height even
 * when the IME shrinks the window (adjustResize): screenHeightDp never
 * changes with the keyboard, so the hills / gradient never rescale or
 * move when the keyboard opens or closes. Only the top art moves, by
 * [welcomeOffset] (Duy 03/12/2026, Claude-style: the top art + the
 * "Hi, Welcome" text form one block that slides up with the keyboard).
 *
 * Split (Duy 03/12/2026): the top illustration lives in its own
 * drawable now (welcome_*_top.xml, same 400x800 viewport), drawn as a
 * second full-screen Crop image exactly over the background — at offset
 * 0 it lands pixel-identically to the old single background. The bottom
 * part (Ocean pale gradient / Forest hills) stays in welcome_*.xml and
 * never moves. Both layers fade out together in the same Crossfade when
 * the chat stops being empty, in sync with the greeting text fading out
 * (see ChatScreen's AnimatedVisibility).
 *
 * `isEmpty` must already mean "truly empty" (messages loaded AND the
 * list empty) — the caller passes `visible.isEmpty() && messagesLoaded`,
 * so opening an existing chat never flashes the Welcome art while its
 * messages are still loading. Other themes: nothing — the plain scheme
 * background stays.
 *
 * Forest (Duy 03/12/2026): only the Welcome scene exists so far
 * (`welcome_forest`) — there is no static base art yet, so when the chat
 * has messages the scene fades out through the same Crossfade and the
 * plain Forest scheme background stays.
 */
@Composable
fun ChatBackground(
    theme: ThemeMode,
    isEmpty: Boolean,
    modifier: Modifier = Modifier,
    /** Upward push (px, negative = up) of the top art, following the keyboard. */
    welcomeOffset: IntOffset = IntOffset.Zero,
    /** Reports the top art's layout coordinates (for measuring D). */
    onTopArtPlaced: ((LayoutCoordinates) -> Unit)? = null,
) {
    // Stable full-window height (see the doc above): never shrinks with the IME.
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    when (theme) {
        ThemeMode.OCEAN -> {
            Box(modifier.fillMaxWidth().height(screenHeight)) {
                Image(
                    painter = painterResource(R.drawable.chat_ocean),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                Crossfade(
                    targetState = isEmpty,
                    label = "welcomeArt",
                    modifier = Modifier.fillMaxSize(),
                ) { empty ->
                    if (empty) {
                        Box(Modifier.fillMaxSize()) {
                            Image(
                                painter = painterResource(R.drawable.welcome_ocean),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                            Image(
                                painter = painterResource(R.drawable.welcome_ocean_top),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize()
                                    .offset { welcomeOffset }
                                    .onGloballyPositioned { onTopArtPlaced?.invoke(it) },
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                }
            }
        }
        ThemeMode.FOREST -> {
            Box(modifier.fillMaxWidth().height(screenHeight)) {
                Crossfade(
                    targetState = isEmpty,
                    label = "welcomeArt",
                    modifier = Modifier.fillMaxSize(),
                ) { empty ->
                    if (empty) {
                        Box(Modifier.fillMaxSize()) {
                            Image(
                                painter = painterResource(R.drawable.welcome_forest),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                            Image(
                                painter = painterResource(R.drawable.welcome_forest_top),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize()
                                    .offset { welcomeOffset }
                                    .onGloballyPositioned { onTopArtPlaced?.invoke(it) },
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                }
            }
        }
        else -> return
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
