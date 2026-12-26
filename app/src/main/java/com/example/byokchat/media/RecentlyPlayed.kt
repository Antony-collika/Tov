package com.example.byokchat.media

enum class PlayedSource {
    LOCAL, YOUTUBE,
}

data class PlayedTrack(
    val source: PlayedSource,
    val key: String,
    val name: String,
)

interface RecentlyPlayedStorage {
    suspend fun load(conversationId: String): List<PlayedTrack>
    suspend fun save(conversationId: String, tracks: List<PlayedTrack>)
}

class RecentlyPlayedStore(private val storage: RecentlyPlayedStorage? = null) {
    private val lock = Any()
    private val histories = mutableMapOf<String, ArrayDeque<PlayedTrack>>()
    private val loaded = mutableSetOf<String>()

    suspend fun load(conversationId: String) {
        val s = storage ?: return
        if (synchronized(lock) { conversationId in loaded }) return
        val tracks = s.load(conversationId)
        val deduped = tracks.distinctBy { it.source to it.key }.take(MAX_ENTRIES)
        synchronized(lock) {
            if (conversationId !in loaded) {
                histories[conversationId] = ArrayDeque(deduped)
                loaded.add(conversationId)
            }
        }
        if (deduped.size != tracks.size) {
            val stillCurrent = synchronized(lock) { histories[conversationId]?.toList() == deduped }
            if (stillCurrent) s.save(conversationId, deduped)
        }
    }

    suspend fun record(conversationId: String, track: PlayedTrack) {
        recordAll(conversationId, listOf(track))
    }

    suspend fun recordAll(conversationId: String, tracks: List<PlayedTrack>) {
        val snapshot = synchronized(lock) {
            val history = histories.getOrPut(conversationId) { ArrayDeque() }
            var changed = false
            for (track in tracks.asReversed()) {
                if (history.firstOrNull()?.let { it.source == track.source && it.key == track.key } == true) continue
                history.removeAll { it.source == track.source && it.key == track.key }
                history.addFirst(track)
                while (history.size > MAX_ENTRIES) history.removeLast()
                changed = true
            }
            if (!changed) return
            loaded.add(conversationId)
            history.toList()
        }
        storage?.save(conversationId, snapshot)
    }

    fun list(conversationId: String): List<PlayedTrack> =
        synchronized(lock) { histories[conversationId]?.toList().orEmpty() }

    companion object {
        const val MAX_ENTRIES = 50
    }
}
