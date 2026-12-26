package com.example.byokchat.media

data class QueueTrack(
    val displayPath: String,
    val uri: String,
    val name: String,
    val replaySource: PlayedSource? = null,
    val replayKey: String? = null,
)

class MediaQueue(val tracks: List<QueueTrack>, val index: Int = 0) {
    val current: QueueTrack? get() = tracks.getOrNull(index)
    val isEmpty: Boolean get() = tracks.isEmpty()

    val label: String get() = if (tracks.isEmpty()) "" else "${index + 1}/${tracks.size}"

    fun next(): MediaQueue? =
        if (index + 1 < tracks.size) MediaQueue(tracks, index + 1) else null

    fun previous(): MediaQueue =
        if (index <= 0) this else MediaQueue(tracks, index - 1)
}

fun formatMediaTime(ms: Int): String {
    val totalSeconds = ms.coerceAtLeast(0) / 1000
    return "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
}
