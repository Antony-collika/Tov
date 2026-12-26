package com.example.byokchat.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Point
import android.os.Build
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.byokchat.R
import com.example.byokchat.container
import com.example.byokchat.data.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// One movable top illustration per theme — the part of the Welcome scene
// that slides up with the keyboard (Duy 03/12/2026, Claude-style). The
// push-up logic never names a theme: it only asks whether the current
// theme has top art (via [welcomeTopArtFor]) and where that art's bottom
// edge is. A theme with no top art (Dark) has no entry here, so
// its block is just the greeting text, pushed up by the same rule
// against the reference level below.
// Pattern for a future theme: split its welcome drawable the same way
// (top art into welcome_<theme>_top.xml, 400x800 viewport, background
// stays in welcome_<theme>.xml) and add one line here.
internal data class WelcomeTopArt(
    /** Drawable resource of the movable top art (welcome_<theme>_top.xml). */
    val drawableRes: Int,
    /** Drawable-space bottom edge of the art (y in the 400x800 viewport). */
    val artBottom: Float,
)

/** The movable top art for a theme, or null when the theme has none. */
internal fun welcomeTopArtFor(theme: ThemeMode): WelcomeTopArt? = when (theme) {
    ThemeMode.LIGHT -> WelcomeTopArt(R.drawable.welcome_light_top, artBottom = 369f)
    ThemeMode.OCEAN -> WelcomeTopArt(R.drawable.welcome_ocean_top, artBottom = 369f)
    ThemeMode.FOREST -> WelcomeTopArt(R.drawable.welcome_forest_top, artBottom = 361f)
    ThemeMode.EMBER -> WelcomeTopArt(R.drawable.welcome_ember_top, artBottom = 369f)
    ThemeMode.DARK -> WelcomeTopArt(R.drawable.welcome_dark_top, artBottom = 369f)
    else -> null
}

/**
 * Drawable-space bottom edge of the top art in the approved welcome
 * design (the Forest art bottom, 361/800 of the viewport — the level the
 * greeting text is pushed up to). The theme with no top art yet (Dark)
 * measures its push distance against this reference level,
 * so its text ends at the same height a themed block would.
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
 * Actual size of the window this composition is laid out in, in px.
 * This is the measured window, not an estimate from
 * `Configuration.screenHeightDp`: that value's system-bar behaviour
 * varies by Android version and device, which left the background
 * short of the bottom edge on some phones. Edge-to-edge layout keeps
 * this size stable when the keyboard opens; the IME arrives as an
 * inset instead of resizing the window.
 */
@Composable
internal fun actualWindowSizePx(): IntSize {
    val config = LocalConfiguration.current
    var context: Context? = LocalContext.current
    while (context is ContextWrapper && context !is Activity) {
        context = context.baseContext
    }
    val activity = context as? Activity
    if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = activity.windowManager.currentWindowMetrics.bounds
        return IntSize(bounds.width(), bounds.height())
    }
    val decorView = activity?.window?.decorView
    if (decorView != null && decorView.width > 0 && decorView.height > 0) {
        return IntSize(decorView.width, decorView.height)
    }
    if (activity != null) {
        @Suppress("DEPRECATION")
        val realSize = Point().also { activity.windowManager.defaultDisplay.getRealSize(it) }
        return IntSize(realSize.x, realSize.y)
    }
    val density = LocalDensity.current
    return with(density) {
        IntSize(config.screenWidthDp.dp.roundToPx(), config.screenHeightDp.dp.roundToPx())
    }
}

@Composable
internal fun fullWindowHeightDp(): Dp {
    val density = LocalDensity.current
    return with(density) { actualWindowSizePx().height.toDp() }
}

/**
 * The welcome block's upward offset, following the keyboard — as a
 * State, so the caller passes the object down WITHOUT reading .value.
 * The IME inset is read only inside this small scope, so when the
 * keyboard moves, only this scope recomposes; the ChatScreen body
 * (message list, input bar) does not redraw per frame (Duy 04/12/2026:
 * the push felt jerky). Consumers read .value inside Modifier.offset
 * { } (layout phase), so the art slides with no recomposition at all.
 *
 * The progress is the live IME height over the keyboard's REAL full
 * height — measured on this device and remembered (see
 * SettingsRepository.keyboardHeightPx), never a percentage guess
 * (Duy 04/12/2026: every phone differs, custom keyboards vary a lot).
 * While the height is still unknown (0, first open ever), the block
 * moves 1:1 with the keyboard, capped at the full push — smooth, no
 * jump; once the keyboard settles, the real height is known and the
 * ratio takes over at exactly the same offset, so the switch is
 * seamless. If the user switches to a shorter keyboard, the first open
 * with it stops a little short and corrects on the next open (the
 * height is re-measured on every settle).
 */
@Composable
internal fun rememberWelcomeOffset(
    pushDistancePx: Int,
    keyboardHeightPx: StateFlow<Int>,
    onKeyboardHeightMeasured: (Int) -> Unit,
): State<IntOffset> {
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val cachedHeight by keyboardHeightPx.collectAsState()
    // Measure the real keyboard height once it settles open; persist it.
    // The 150ms settle rule is unchanged: any change restarts the effect
    // and cancels the pending write, so a mid-animation value is never kept.
    LaunchedEffect(imeBottomPx) {
        if (imeBottomPx <= 0) return@LaunchedEffect
        val seen = imeBottomPx
        delay(150)
        onKeyboardHeightMeasured(seen)
    }
    // Stable State object: the caller passes it down without reading
    // .value, so the caller never recomposes for keyboard frames.
    // Consumers read .value inside Modifier.offset { } (layout phase).
    val offsetState = remember { mutableStateOf(IntOffset.Zero) }
    // Recomputed after every recomposition of this small scope (which
    // happens on every inset change). Writing the value here only
    // schedules a relayout of the consumers, never a recomposition.
    SideEffect {
        val height = cachedHeight
        val offsetPx = if (height > 0) {
            val progress = (imeBottomPx.toFloat() / height).coerceIn(0f, 1f)
            (pushDistancePx * progress).roundToInt()
        } else {
            // Height unknown yet (first open ever): move 1:1 with the
            // keyboard, capped at the full push. At settle the ratio
            // branch gives the same offset, so the switch is seamless.
            min(imeBottomPx, pushDistancePx)
        }
        offsetState.value = IntOffset(0, -offsetPx)
    }
    return offsetState
}

/**
 * Draws a vector background through a cached software bitmap (Duy
 * 05/12/2026: Ember's band_ember, 41 gradients, and welcome_ember_top,
 * 52 gradients, re-rasterise all their gradient shaders on every screen
 * switch, so switching screens lags; Ocean/Forest have 0-2 gradients
 * and are fine — but the same caching helps them too, so every
 * background site uses this helper).
 *
 * Android's guidance for drawing that hardware acceleration does not
 * handle well (developer.android.com/topic/performance/hardware-accel):
 * render the affected drawing once into an off-screen software Bitmap
 * and draw the result; the rest of the UI keeps the hardware path. The
 * vector files stay small and unchanged; only the heavy rasterising
 * happens once, here, at the exact displayed size.
 *
 * TWO-LEVEL cache (Duy 05/12/2026: the RAM-only version still rendered
 * once per screen entry, and that first-entry render is the stutter he
 * feels — disk space is not the concern, the per-entry render is):
 *  1. RAM — a process-wide LRU of decoded bitmaps, checked first, so
 *     re-entering a screen in the same session costs nothing.
 *  2. Disk — PNG files in the app cache dir, keyed by drawable +
 *     pixel size + app version + install time, so the art is rendered
 *     once ever and later sessions just decode the file. A cache miss
 *     (first run, new art, new size, new install) renders exactly as
 *     before and saves the result; a corrupt or wrong-size file is
 *     treated as a miss and re-rendered. The cache dir is the right
 *     home for a regenerable render cache: the system may clear it
 *     when low on storage, and a miss just re-renders.
 * Nothing here ever runs on the main thread except the final state
 * write: file I/O and PNG decode run on Dispatchers.IO, the vector
 * render on Dispatchers.Default. While the first load is pending the
 * plain scheme background colour shows — never the raw vector, which
 * would reintroduce the render cost.
 *
 * The bitmap is rendered at the exact displayed pixel size (measured
 * via BoxWithConstraints), with the same ContentScale.Crop geometry the
 * plain Image used, so the result lands exactly where the vector did.
 */
@Composable
internal fun CachedVectorImage(
    @DrawableRes drawableRes: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    /**
     * True when the drawable is fully opaque — all four backgrounds
     * (the band, the chat waves, the welcome bottom, the members
     * scene). Verified by rendering every one: all pixels alpha 255,
     * except band_ember's 1px rasteriser edge columns at 249+, which
     * are invisible once composited. Opaque bitmaps use RGB_565: half
     * the memory (~5MB at 1080x2400 instead of ~10MB). The top art is
     * transparent outside the scene, so it uses ARGB_8888 — pass
     * false there.
     */
    opaque: Boolean = true,
    /**
     * Draw the plain scheme background colour while the first load is
     * pending. True for the base layers (chat, welcome bottom, band,
     * members). False for the top art: it is an overlay, and a solid
     * backdrop would cover the welcome background behind it — while
     * the top art is pending the welcome scene shows through instead.
     */
    showPendingBackground: Boolean = true,
) {
    val context = LocalContext.current
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.roundToInt()
        val heightPx = with(density) { maxHeight.toPx() }.roundToInt()
        val key = remember(drawableRes, widthPx, heightPx) {
            if (widthPx > 0 && heightPx > 0) {
                vectorBitmapCacheKey(context, drawableRes, widthPx, heightPx)
            } else {
                null
            }
        }
        var bitmap by remember(key) {
            mutableStateOf(key?.let { VectorBitmapMemoryCache.get(it) })
        }
        LaunchedEffect(key) {
            if (key == null || bitmap != null) return@LaunchedEffect
            bitmap = loadOrRenderVectorBitmap(
                context, drawableRes, widthPx, heightPx, opaque, key,
            )
        }
        if (showPendingBackground && bitmap == null) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        }
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

/**
 * Process-wide RAM layer of the background bitmap cache (first check,
 * in-memory for the session). Bitmaps are shared between compositions,
 * so they are never recycled on dispose — a composition may still be
 * drawing one while another entry evicts it. Evicted entries are
 * simply dropped; the garbage collector reclaims the pixels. Capped
 * at 32 MB (worst case alive is the empty Welcome screen at ~21 MB).
 */
private object VectorBitmapMemoryCache {
    private const val MAX_KB = 32 * 1024
    private val cache = object : LruCache<String, Bitmap>(MAX_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

/**
 * Cache key for one rendered background. Every part that can change
 * what the pixels should be is in the key, so a stale key can never
 * serve old art:
 *  - drawable resource entry name (which art),
 *  - pixel width x height (which size it was rendered at),
 *  - app versionCode AND install time (which build is installed).
 * The install time matters because this app is installed over CI APKs
 * that share a versionCode: a new APK with the same versionCode still
 * changes lastUpdateTime, so its art is never confused with the old
 * one. BuildConfig is not generated for this module (no buildFeatures
 * buildConfig), so the version comes from PackageManager instead.
 */
private fun vectorBitmapCacheKey(
    context: Context,
    @DrawableRes drawableRes: Int,
    widthPx: Int,
    heightPx: Int,
): String {
    val entryName = context.resources.getResourceEntryName(drawableRes)
    val (versionCode, lastUpdateTime) = try {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                android.content.pm.PackageManager.PackageInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        code to info.lastUpdateTime
    } catch (_: Exception) {
        0L to 0L
    }
    return "${entryName}_${widthPx}x${heightPx}_v${versionCode}_${lastUpdateTime}"
}

/** Disk layer of the background bitmap cache: PNG files in cacheDir. */
private object VectorBitmapDiskCache {
    private const val DIR = "vector_bitmaps"

    fun fileFor(context: Context, key: String): File =
        File(File(context.cacheDir, DIR), "$key.png")

    /** Decode a cached PNG, or null when the file is missing/corrupt. */
    fun decode(file: File, opaque: Boolean): Bitmap? {
        if (!file.exists()) return null
        return try {
            val options = BitmapFactory.Options().apply {
                inPreferredConfig =
                    if (opaque) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(file.absolutePath, options)
        } catch (_: Exception) {
            null
        }
    }

    /** Save best-effort, atomically: write to a temp file, then rename. */
    fun save(file: File, bitmap: Bitmap) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return
            }
            if (!tmp.renameTo(file)) tmp.delete()
        } catch (_: Exception) {
            tmp.delete()
        }
    }
}

/**
 * Two-level load: RAM first, then the disk PNG, then a fresh render
 * (which also populates both layers). Disk I/O and PNG decode run on
 * Dispatchers.IO, the vector render on Dispatchers.Default — nothing
 * heavy runs on the main thread. A corrupt or wrong-size disk file is
 * deleted and treated as a miss, so it can never serve wrong pixels.
 */
private suspend fun loadOrRenderVectorBitmap(
    context: Context,
    @DrawableRes drawableRes: Int,
    widthPx: Int,
    heightPx: Int,
    opaque: Boolean,
    key: String,
): Bitmap {
    VectorBitmapMemoryCache.get(key)?.let { return it }
    val file = VectorBitmapDiskCache.fileFor(context, key)
    val decoded = withContext(Dispatchers.IO) { VectorBitmapDiskCache.decode(file, opaque) }
    if (decoded != null) {
        if (decoded.width == widthPx && decoded.height == heightPx) {
            VectorBitmapMemoryCache.put(key, decoded)
            return decoded
        }
        // Wrong size for this key: stale file, drop it and re-render.
        withContext(Dispatchers.IO) { runCatching { file.delete() } }
    }
    val rendered = withContext(Dispatchers.Default) {
        renderVectorBitmap(context, drawableRes, widthPx, heightPx, opaque)
    }
    VectorBitmapMemoryCache.put(key, rendered)
    withContext(Dispatchers.IO) {
        runCatching { VectorBitmapDiskCache.save(file, rendered) }
    }
    return rendered
}

/**
 * Renders [drawableRes] once into a software bitmap of exactly
 * [widthPx] x [heightPx], reproducing ContentScale.Crop: the vector is
 * scaled by max(width / intrinsicWidth, height / intrinsicHeight) and
 * centred, so it covers the bitmap exactly as the plain Image did. A
 * plain Canvas on a Bitmap is software rendering — the gradient
 * shaders are evaluated once here, never per frame. Loaded with
 * ContextCompat so no appcompat dependency is needed (minSdk 26
 * already supports vectors through it).
 */
private fun renderVectorBitmap(
    context: Context,
    @DrawableRes drawableRes: Int,
    widthPx: Int,
    heightPx: Int,
    opaque: Boolean,
): Bitmap {
    val drawable = ContextCompat.getDrawable(context, drawableRes)
        ?: error("Drawable not found: $drawableRes")
    val config = if (opaque) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
    val bitmap = Bitmap.createBitmap(widthPx, heightPx, config)
    val canvas = Canvas(bitmap)
    val intrinsicWidth = drawable.intrinsicWidth
    val intrinsicHeight = drawable.intrinsicHeight
    if (intrinsicWidth > 0 && intrinsicHeight > 0) {
        val scale = max(widthPx / intrinsicWidth.toFloat(), heightPx / intrinsicHeight.toFloat())
        val drawWidth = (intrinsicWidth * scale).roundToInt()
        val drawHeight = (intrinsicHeight * scale).roundToInt()
        drawable.setBounds(
            (widthPx - drawWidth) / 2,
            (heightPx - drawHeight) / 2,
            (widthPx + drawWidth) / 2,
            (heightPx + drawHeight) / 2,
        )
    } else {
        drawable.setBounds(0, 0, widthPx, heightPx)
    }
    drawable.draw(canvas)
    return bitmap
}

/**
 * Ocean theme background art for the chat screen (spec §4, D15, D16,
 * D29). ONE background, drawn once behind the whole Scaffold, so it
 * shows behind the top bar and the input bar too.
 *
 * The background keeps the FULL (keyboard-closed) window height even
 * when the keyboard opens: [fullWindowHeightDp]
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
 * layer, and a future theme only needs its two drawables + one
 * line in the lookup — no change to the push logic.
 *
 * `isEmpty` must already mean "truly empty" (messages loaded AND the
 * list empty) — the caller passes `visible.isEmpty() && messagesLoaded`,
 * so opening an existing chat never flashes the Welcome art while its
 * messages are still loading. Other themes: nothing — the plain scheme
 * background stays.
 *
 * Forest (Duy 03/12/2026): the Welcome scene (`welcome_forest`) plus
 * the static chat art (`chat_forest`, new background_theme_forest art,
 * Duy 04/12/2026) — when the
 * chat has messages the scene fades out through the same Crossfade
 * and the chat art stays behind the messages.
 */
@Composable
fun ChatBackground(
    theme: ThemeMode,
    isEmpty: Boolean,
    modifier: Modifier = Modifier,
    /**
     * Upward push of the top art, following the keyboard — as a State
     * (see [rememberWelcomeOffset]). Read inside Modifier.offset { }
     * (layout phase), so the art slides with no recomposition. Null =
     * no push (Main/Sub conversation screens, which show the art at rest).
     */
    welcomeOffsetState: State<IntOffset>? = null,
) {
    // Stable full-window height (see [fullWindowHeightDp]): never shrinks
    // with the IME, and covers the area under the system bars so no pale
    // gap shows at the bottom.
    val screenHeight = fullWindowHeightDp()
    // Theme -> asset mapping (the ONLY place theme names appear in this
    // composable; the drawing below is shared by all themes). A theme's
    // chat background (behind messages) and its welcome background + top
    // art (while empty) are independent. All five themes have all
    // three now (Duy 05/12/2026, Dark wired).
    val chatBackgroundRes = when (theme) {
        ThemeMode.LIGHT -> R.drawable.chat_light
        ThemeMode.OCEAN -> R.drawable.chat_ocean
        ThemeMode.FOREST -> R.drawable.chat_forest
        ThemeMode.EMBER -> R.drawable.chat_ember
        ThemeMode.DARK -> R.drawable.chat_dark
        else -> null
    }
    val welcomeBackgroundRes = when (theme) {
        ThemeMode.LIGHT -> R.drawable.welcome_light
        ThemeMode.OCEAN -> R.drawable.welcome_ocean
        ThemeMode.FOREST -> R.drawable.welcome_forest
        ThemeMode.EMBER -> R.drawable.welcome_ember
        ThemeMode.DARK -> R.drawable.welcome_dark
        else -> null
    }
    val topArt = welcomeTopArtFor(theme)
    if (chatBackgroundRes == null && welcomeBackgroundRes == null && topArt == null) return
    Box(modifier.fillMaxWidth().height(screenHeight)) {
        if (chatBackgroundRes != null) {
            CachedVectorImage(
                drawableRes = chatBackgroundRes,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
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
                        CachedVectorImage(
                            drawableRes = welcomeBackgroundRes,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (topArt != null) {
                        CachedVectorImage(
                            drawableRes = topArt.drawableRes,
                            // The greeting is baked into this art (one
                            // block with the scene), so the art's
                            // description announces it to screen readers.
                            contentDescription = "Hi, Welcome",
                            modifier = Modifier.fillMaxSize()
                                .offset { welcomeOffsetState?.value ?: IntOffset.Zero },
                            // Transparent outside the scene: keep alpha.
                            opaque = false,
                            // Overlay on the welcome background: no solid
                            // backdrop while pending, or it would cover
                            // the scene behind it.
                            showPendingBackground = false,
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
 * `hasArtBackground` is true, so the scene shows through.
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
        ThemeMode.LIGHT -> R.drawable.band_light
        ThemeMode.OCEAN -> R.drawable.band_ocean
        ThemeMode.FOREST -> R.drawable.band_forest
        ThemeMode.EMBER -> R.drawable.band_ember
        ThemeMode.DARK -> R.drawable.band_dark
        else -> null
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (backgroundRes != null) {
            CachedVectorImage(
                drawableRes = backgroundRes,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
        content(backgroundRes != null)
    }
}
