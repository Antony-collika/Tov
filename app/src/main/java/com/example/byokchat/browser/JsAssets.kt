package com.example.byokchat.browser

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object JsAssets {

    @Volatile
    private var appContext: Context? = null

    private val cache = ConcurrentHashMap<String, String>()

    private val placeholder = Regex("""\$\{([A-Za-z][A-Za-z0-9]*)\}""")

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun load(path: String): String = cache.getOrPut(path) { read(path) }

    fun fill(path: String, vararg values: Pair<String, String>): String {
        val byName = values.toMap()
        return placeholder.replace(load(path)) { match ->
            byName[match.groupValues[1]]
                ?: throw IllegalStateException(
                    "Missing value ${match.groupValues[1]} for $path",
                )
        }
    }

    private fun read(path: String): String {
        appContext?.let { context ->
            return context.assets.open(path)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        }
        val candidates = listOf(
            File("src/main/assets/$path"),
            File("app/src/main/assets/$path"),
        )
        for (candidate in candidates) {
            if (candidate.isFile) {
                return candidate.readText(Charsets.UTF_8)
            }
        }
        throw IllegalStateException(
            "JavaScript asset not available: $path",
        )
    }
}
