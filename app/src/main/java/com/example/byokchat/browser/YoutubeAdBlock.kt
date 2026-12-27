package com.example.byokchat.browser

object YoutubeAdBlock {

    val AD_FIELD_NAMES: List<String> = listOf("adPlacements", "playerAds", "adSlots")

    val YOUTUBE_HOSTS: Set<String> = setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "music.youtube.com",
    )

    val ORIGIN_RULES: Set<String> = YOUTUBE_HOSTS.map { "https://$it" }.toSet()

    fun isYouTubeHost(host: String): Boolean =
        host.lowercase().trimEnd('.') in YOUTUBE_HOSTS

    fun isYouTubeUrl(url: String): Boolean = isYouTubeHost(AddressInput.hostOf(url))

    fun pruneAdFields(value: Any?, depth: Int = 0): Any? {
        if (depth > MAX_DEPTH) return value
        return when (value) {
            is Map<*, *> -> value.entries
                .filter { (key, _) -> key !in AD_FIELD_NAMES }
                .associate { (key, v) -> key to pruneAdFields(v, depth + 1) }
            is List<*> -> value.map { pruneAdFields(it, depth + 1) }
            else -> value
        }
    }

    private const val MAX_DEPTH = 12

    val SCRIPT: String by lazy {
        val keys = AD_FIELD_NAMES.joinToString(",") { "'$it':1" }
        val markers = AD_FIELD_NAMES.joinToString("||") { "s.indexOf('$it')>=0" }
        JsAssets.fill(
            "js/youtube-adblock.js",
            "keys" to (keys).toString(),
            "markers" to (markers).toString(),
            "maxDepth" to (MAX_DEPTH).toString(),
        ).trimIndent()
    }
}
