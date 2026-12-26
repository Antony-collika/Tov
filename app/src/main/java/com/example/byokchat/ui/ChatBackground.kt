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

internal data class WelcomeTopArt(
    val drawableRes: Int,
    val artBottom: Float,
)

internal fun welcomeTopArtFor(theme: ThemeMode): WelcomeTopArt? = when (theme) {
    ThemeMode.LIGHT -> WelcomeTopArt(R.drawable.welcome_light_top, artBottom = 369f)
    ThemeMode.OCEAN -> WelcomeTopArt(R.drawable.welcome_ocean_top, artBottom = 369f)
    ThemeMode.FOREST -> WelcomeTopArt(R.drawable.welcome_forest_top, artBottom = 361f)
    ThemeMode.EMBER -> WelcomeTopArt(R.drawable.welcome_ember_top, artBottom = 369f)
    ThemeMode.DARK -> WelcomeTopArt(R.drawable.welcome_dark_top, artBottom = 369f)
    else -> null
}

internal const val WELCOME_TOP_ART_BOTTOM_REFERENCE = 361f

internal const val WELCOME_GREETING_BOTTOM_DRAWABLE = 423f

internal fun topArtBottomPxFor(artBottomDrawable: Float, screenWidthPx: Float, screenHeightPx: Float): Int {
    val scale = max(screenWidthPx / 400f, screenHeightPx / 800f)
    val offsetY = (screenHeightPx - 800f * scale) / 2f
    return (offsetY + artBottomDrawable * scale).roundToInt()
}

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

@Composable
internal fun rememberWelcomeOffset(
    pushDistancePx: Int,
    keyboardHeightPx: StateFlow<Int>,
    onKeyboardHeightMeasured: (Int) -> Unit,
): State<IntOffset> {
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val cachedHeight by keyboardHeightPx.collectAsState()
    LaunchedEffect(imeBottomPx) {
        if (imeBottomPx <= 0) return@LaunchedEffect
        val seen = imeBottomPx
        delay(150)
        onKeyboardHeightMeasured(seen)
    }
    val offsetState = remember { mutableStateOf(IntOffset.Zero) }
    SideEffect {
        val height = cachedHeight
        val offsetPx = if (height > 0) {
            val progress = (imeBottomPx.toFloat() / height).coerceIn(0f, 1f)
            (pushDistancePx * progress).roundToInt()
        } else {
            min(imeBottomPx, pushDistancePx)
        }
        offsetState.value = IntOffset(0, -offsetPx)
    }
    return offsetState
}

@Composable
internal fun CachedVectorImage(
    @DrawableRes drawableRes: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    opaque: Boolean = true,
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

private object VectorBitmapDiskCache {
    private const val DIR = "vector_bitmaps"

    fun fileFor(context: Context, key: String): File =
        File(File(context.cacheDir, DIR), "$key.png")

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

@Composable
fun ChatBackground(
    theme: ThemeMode,
    isEmpty: Boolean,
    modifier: Modifier = Modifier,
    welcomeOffsetState: State<IntOffset>? = null,
) {
    val screenHeight = fullWindowHeightDp()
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
                            contentDescription = "Hi, Welcome",
                            modifier = Modifier.fillMaxSize()
                                .offset { welcomeOffsetState?.value ?: IntOffset.Zero },
                            opaque = false,
                            showPendingBackground = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsBackground(content: @Composable (hasArtBackground: Boolean) -> Unit) {
    val theme by LocalContext.current.container.settings.themeMode.collectAsState()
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
