package com.example.byokchat.ui

import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateBottomPadding
import androidx.compose.foundation.layout.calculateTopPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.byokchat.R
import com.example.byokchat.container
import com.example.byokchat.data.ThemeMode
import kotlin.math.max
import kotlin.math.roundToInt

// One movable top illustration per theme — the part of the Welcome scene
// that slides up with the keyboard (Duy 03/12/2026, Claude-style). The
// push-up logic never names a theme: it only asks whether the current
// theme has top art (via [welcomeTopArtFor]) and where that art's bottom
// edge is. A theme with no top art (Light, Dark, Ember — Ember has no
// welcome art yet) has no entry here, so its block is just the greeting
// text, pushed up by the same rule against the reference level below.
// Pattern for a future theme (Ember): split its welcome drawable the
// same way (top art into welcome_<theme>_top.xml, 400x800 viewport,
// background stays in welcome_<theme>.xml) and add one line here.
internal data class WelcomeTopArt(
    /** Drawable resource of the movable top art (welcome_<theme>_top.xml). */
    val drawableRes: Int,
    /** Drawable-space bottom edge of the art (y in the 400x800 viewport). */
    val artBottom: Float,
)

/** The movable top art for a theme, or null when the theme has none. */
internal fun welcomeTopArtFor(theme: ThemeMode): WelcomeTopArt? = when (theme) {
    ThemeMode.OCEAN -> WelcomeTopArt(R.drawable.welcome_ocean_top, artBottom = 369f)
    ThemeMode.FOREST -> WelcomeTopArt(R.drawable.welcome_forest_top, artBottom = 361f)
    else -> null
}

/**
 * Drawable-space bottom edge of the top art in the approved welcome
 * design (the Forest art bottom, 361/800 of the viewport — the level the
 * greeting text is pushed up to). Themes with no top art yet (Light,
 * Dark, Ember) measure their push distance against this reference level,
 * so their text ends at the same height a themed block would.
 *
 * (Was 383 until 04/12/2026: the top-art content was shifted up 22 in
 * the XML so the baked greeting rests at its old screen height now that
 * the background covers the full window height — see [fullWindowHeightDp].)
 */
internal const val WELCOME_TOP_ART_BOTTOM_REFERENCE = 361f

/**
 * Drawable-space bottom edge of the baked "Hi, Welcome" greeting
 * (Duy 03/12/2026: the greeting is drawn INTO the top art, one block
 * with the scene — no separate Text to sync). The greeting is Roboto
 * Regular 28sp outlines (headlineMedium), centred at x=200, baseline
 * at drawable y=421, so its visible glyphs end at y=423/800 — verified
 * against the device frames (rendered greeting centroid within 1px of
 * the old Text, exact theme colour). The same value serves both art
 * themes: the text is placed identically in welcome_ocean_top.xml and
 * welcome_forest_top.xml. D is this minus the art bottom, both mapped
 * through the same Crop geometry (see [topArtBottomPxFor]).
 *
 * (Was 445 until 04/12/2026: the top-art content was shifted up 22 in
 * the XML so the greeting rests at its old screen height now that the
 * background covers the full window height — see [fullWindowHeightDp].)
 */
internal const val WELCOME_GREETING_BOTTOM_DRAWABLE = 423f

/**
 * Bottom edge (window px) of top art with the given drawable-space
 * bottom, inside a full-screen Crop image on a screen of the given size.
 * Pure geometry — no layout measurement. This is the predetermined art
 * bottom per theme (see [welcomeTopArtFor] / [WELCOME_TOP_ART_BOTTOM_REFERENCE]);
 * the push distance D is derived from it, never measured.
 */
internal fun topArtBottomPxFor(artBottomDrawable: Float, screenWidthPx: Float, screenHeightPx: Float): Int {
    val scale = max(screenWidthPx / 400f, screenHeightPx / 800f)
    val offsetY = (screenHeightPx - 800f * scale) / 2f
    return (offsetY + artBottomDrawable * scale).roundToInt()
}

/**
 * Full (keyboard-closed) window height, including the area under the
 * system bars. `Configuration.screenHeightDp` excludes the system bars
 * on Android < 15, so a background sized from it alone ends short of
 * the window bottom and leaves a pale gap (Duy 04/12/2026: the chat's
 * white area at the bottom — the Box went from fillMaxSize to
 * height(screenHeightDp) in 60191c7). On Android 15+ (apps targeting
 * API 35) the Configuration already includes the bars, so nothing is
 * added there. The value never changes with the keyboard (the IME
 * insets are not system bars), so the background never rescales when
 * the keyboard opens or closes.
 */
@Composable
internal fun fullWindowHeightDp(): Dp {
    val config = LocalConfiguration.current
    return if (Build.VERSION.SDK_INT >= 35) {
        config.screenHeightDp.dp
    } else {
        val bars = WindowInsets.systemBars.asPaddingValues()
        config.screenHeightDp.dp +
            bars.calculateTopPadding() +
            bars.calculateBottomPadding()
    }
}

/**
 * Ocean theme background art for the chat screen (spec §4, D15, D16,
 * D29). ONE background, drawn once behind the whole Scaffold, so it
 * shows behind the top bar and the input bar too.
 *
 * The background keeps the FULL (keyboard-closed) window height even
 * when the IME shrinks the window (adjustResize): [fullWindowHeightDp]
 * never changes with the keyboard, so the hills / gradient never
 * rescale or move when the keyboard opens or closes. Only the top art
 * moves, by [welcomeOffset] (Duy 03/12/2026, Claude-style: the top art
 * + the "Hi, Welcome" text form one block that slides up with the
 * keyboard).
 *
 * Split (Duy 03/12/2026): the top illustration lives in its own
 * drawable now (welcome_*_top.xml, same 400x800 viewport), drawn as a
 * second full-screen Crop image exactly over the background — at offset
 * 0 it lands pixel-identically to the old single background. The bottom
 * part (Ocean pale gradient / Forest hills) stays in welcome_*.xml and
 * never moves. The "Hi, Welcome" greeting is baked INTO the top art
 * (Duy 03/12/2026: one block, one layer — the text can never desync
 * from the scene, hide behind the input, or jerk on its own). Both
 * layers fade out together in the same Crossfade when the chat stops
 * being empty, in sync with the greeting fading out (see ChatScreen's
 * AnimatedVisibility). The drawing is shared by all themes (see
 * [welcomeTopArtFor]): a theme with no top art simply has no movable
 * layer, and a future theme (Ember) only needs its two drawables + one
 * line in the lookup — no change to the push logic.
 *
 * `isEmpty` must already mean "truly empty" (messages loaded AND the
 * list empty) — the caller passes `visible.isEmpty() && messagesLoaded`,
 * so opening an existing chat never flashes the Welcome art while its
 * messages are still loading. Other themes: nothing — the plain scheme
 * background stays.
 *
 * Forest (Duy 03/12/2026): the Welcome scene (`welcome_forest`) plus
 * the static chat art (`chat_forest`, approved mockup v8) — when the
 * chat has messages the scene fades out through the same Crossfade
 * and the chat art stays behind the messages.
 */
@Composable
fun ChatBackground(
    theme: ThemeMode,
    isEmpty: Boolean,
    modifier: Modifier = Modifier,
    /** Upward push (px, negative = up) of the top art, following the keyboard. */
    welcomeOffset: IntOffset = IntOffset.Zero,
) {
    // Stable full-window height (see [fullWindowHeightDp]): never shrinks
    // with the IME, and covers the area under the system bars so no pale
    // gap shows at the bottom.
    val screenHeight = fullWindowHeightDp()
    // Theme -> asset mapping (the ONLY place theme names appear in this
    // composable; the drawing below is shared by all themes). A theme's
    // chat background (behind messages) and its welcome background + top
    // art (while empty) are independent. Forest has both now (Duy
    // 03/12/2026, approved mockups: chat v8 swoosh waves, members v5);
    // Light/Dark/Ember have neither yet.
    val chatBackgroundRes = when (theme) {
        ThemeMode.OCEAN -> R.drawable.chat_ocean
        ThemeMode.FOREST -> R.drawable.chat_forest
        else -> null
    }
    val welcomeBackgroundRes = when (theme) {
        ThemeMode.OCEAN -> R.drawable.welcome_ocean
        ThemeMode.FOREST -> R.drawable.welcome_forest
        else -> null
    }
    val topArt = welcomeTopArtFor(theme)
    if (chatBackgroundRes == null && welcomeBackgroundRes == null && topArt == null) return
    Box(modifier.fillMaxWidth().height(screenHeight)) {
        if (chatBackgroundRes != null) {
            Image(
                painter = painterResource(chatBackgroundRes),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        Crossfade(
            targetState = isEmpty,
            label = "welcomeArt",
            modifier = Modifier.fillMaxSize(),
        ) { empty ->
            if (empty) {
                Box(Modifier.fillMaxSize()) {
                    if (welcomeBackgroundRes != null) {
                        Image(
                            painter = painterResource(welcomeBackgroundRes),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                    if (topArt != null) {
                        Image(
                            painter = painterResource(topArt.drawableRes),
                            // The greeting is baked into this art (one
                            // block with the scene), so the art's
                            // description announces it to screen readers.
                            contentDescription = "Hi, Welcome",
                            modifier = Modifier.fillMaxSize()
                                .offset { welcomeOffset },
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Shared background for Settings and ALL its sub-screens (D26, Duy
 * 02/12/2026): the same full-height theme scene as Settings, behind
 * the whole screen — top bar included. The caller wraps its Scaffold
 * in this and sets the Scaffold container colour to Transparent when
 * `hasArtBackground` is true, so the scene shows through. Light/Dark
 * are identical to before (no image, plain scheme background).
 *
 * The scene is `band_ocean` / `band_forest` (the Settings background),
 * NOT `chat_ocean` (the Chat waves): sub-screens belong to Settings,
 * so they share its background, as Duy asked. Renamed 03/12/2026
 * (was `isOcean`): Ocean and Forest both draw art here, same as the
 * input bar's `hasArtBackground`.
 */
@Composable
fun SettingsBackground(content: @Composable (hasArtBackground: Boolean) -> Unit) {
    val theme by LocalContext.current.container.settings.themeMode.collectAsState()
    // Theme -> asset mapping (the ONLY place theme names appear here).
    val backgroundRes = when (theme) {
        ThemeMode.OCEAN -> R.drawable.band_ocean
        ThemeMode.FOREST -> R.drawable.band_forest
        else -> null
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (backgroundRes != null) {
            Image(
                painter = painterResource(backgroundRes),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        content(backgroundRes != null)
    }
}
