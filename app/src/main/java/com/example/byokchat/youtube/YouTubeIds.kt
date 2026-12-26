package com.example.byokchat.youtube

sealed interface YouTubeLink {
    data class Video(val videoId: String) : YouTubeLink
    data class Channel(val channelId: String) : YouTubeLink
    data class ChannelHandle(val handle: String) : YouTubeLink
    data class Playlist(val playlistId: String) : YouTubeLink
    data object Unknown : YouTubeLink
}

private val VIDEO_ID_RX = Regex("^[A-Za-z0-9_-]{11}$")
private val CHANNEL_ID_RX = Regex("^UC[A-Za-z0-9_-]{22}$")

private fun queryParam(url: String, name: String): String? {
    val q = url.substringAfter('?', "").substringBefore('#')
    if (q.isEmpty()) return null
    return q.split('&').firstOrNull { it.substringBefore('=') == name }
        ?.substringAfter('=', "")?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() ?: it }
}

fun parseVideoId(input: String): String? {
    val s = input.trim()
    if (VIDEO_ID_RX.matches(s)) return s
    if (!s.contains("youtu")) return null
    queryParam(s, "v")?.let { if (VIDEO_ID_RX.matches(it)) return it }
    val path = s.substringAfter("://", "").substringAfter('/', "").substringBefore('?').substringBefore('#')
    val segments = path.split('/').filter { it.isNotEmpty() }
    val host = s.substringAfter("://", "").substringBefore('/')
    if (host == "youtu.be" && segments.isNotEmpty() && VIDEO_ID_RX.matches(segments[0])) return segments[0]
    val idSeg = when {
        segments.size >= 2 && segments[0] in setOf("shorts", "live", "embed", "v") -> segments[1]
        else -> null
    }
    if (idSeg != null && VIDEO_ID_RX.matches(idSeg)) return idSeg
    return null
}

fun parseChannelId(input: String): String? {
    val s = input.trim()
    if (CHANNEL_ID_RX.matches(s)) return s
    if (!s.contains("youtu")) return null
    val path = s.substringAfter("://", "").substringAfter('/', "").substringBefore('?').substringBefore('#')
    val segments = path.split('/').filter { it.isNotEmpty() }
    if (segments.size >= 2 && segments[0] == "channel" && CHANNEL_ID_RX.matches(segments[1])) return segments[1]
    return null
}

fun parseChannelHandle(input: String): String? {
    val s = input.trim()
    if (!s.contains("youtu")) return null
    val path = s.substringAfter("://", "").substringAfter('/', "").substringBefore('?').substringBefore('#')
    val segments = path.split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return null
    return when (segments[0]) {
        "@" -> null
        else -> when {
            segments[0].startsWith("@") -> segments[0].removePrefix("@")
            segments[0] in setOf("c", "user") && segments.size >= 2 -> segments[1]
            else -> null
        }
    }
}

fun parsePlaylistId(input: String): String? {
    val s = input.trim()
    val list = queryParam(s, "list") ?: return null
    return list.takeIf { it.length >= 2 }
}

fun parseYouTubeLink(input: String): YouTubeLink {
    val s = input.trim()
    parseVideoId(s)?.let { return YouTubeLink.Video(it) }
    parsePlaylistId(s)?.let { return YouTubeLink.Playlist(it) }
    parseChannelId(s)?.let { return YouTubeLink.Channel(it) }
    parseChannelHandle(s)?.let { return YouTubeLink.ChannelHandle(it) }
    return YouTubeLink.Unknown
}

fun parseIso8601Duration(raw: String?): Long {
    if (raw.isNullOrBlank()) return 0
    val m = Regex("""P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?""").matchEntire(raw.trim()) ?: return 0
    val (d, h, min, sec) = m.destructured
    return (d.toLongOrNull() ?: 0) * 86400 + (h.toLongOrNull() ?: 0) * 3600 +
        (min.toLongOrNull() ?: 0) * 60 + (sec.toLongOrNull() ?: 0)
}

fun formatDuration(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${sec.toString().padStart(2, '0')}"
    else "$m:${sec.toString().padStart(2, '0')}"
}

fun sanitizeFileName(title: String, maxLength: Int = 80): String {
    val cleaned = title.trim()
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "-")
        .replace(Regex("\\s+"), " ")
        .trim(' ', '.')
    val cut = if (cleaned.length > maxLength) cleaned.take(maxLength).trimEnd(' ', '.') else cleaned
    return cut.ifBlank { "video" }
}
