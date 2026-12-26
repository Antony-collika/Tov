package com.example.byokchat.media

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.byokchat.chat.ModelFacingText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class MediaPlayException(message: String) : Exception(message)

sealed interface StartFailure {
    data object PrepareTimeout : StartFailure

    data object StoppedDuringPrepare : StartFailure

    data class PlayerError(val what: Int, val extra: Int) : StartFailure

    data class OpenFailed(val exception: Exception) : StartFailure

    data object Unknown : StartFailure
}

data class MediaState(
    val queue: List<QueueTrack> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val buffering: Boolean = false,
) {
    val current: QueueTrack? get() = queue.getOrNull(index)

    val visible: Boolean get() = queue.isNotEmpty()

    val label: String get() = if (queue.isEmpty()) "" else "${index + 1}/${queue.size}"
}

class MediaPlayback(private val appContext: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(MediaState())
    val state: StateFlow<MediaState> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private val playMutex = Mutex()

    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null

    private var resumeOnFocusGain = false

    private var ducked = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        scope.launch {
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (ducked) {
                        setVolume(1f)
                        ducked = false
                    }
                    if (resumeOnFocusGain) {
                        resumeOnFocusGain = false
                        resumeInternal()
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    resumeOnFocusGain = _state.value.playing
                    pauseInternal()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    setVolume(DUCK_VOLUME)
                    ducked = true
                }
            }
        }
    }

    private var generation = 0

    val currentGeneration: Int get() = generation

    fun stopIfGeneration(expectedGeneration: Int) = scope.launch {
        if (generation == expectedGeneration) stopInternal()
    }

    suspend fun play(tracks: List<QueueTrack>): Int {
        require(tracks.isNotEmpty())
        return playMutex.withLock {
            try {
                withContext(Dispatchers.Main.immediate) {
                    stopTrackInternal()
                    if (!requestFocus()) {
                        stopInternal()
                        throw MediaPlayException(ModelFacingText.mediaFocusBusy())
                    }
                    _state.value = MediaState(queue = tracks, index = 0)
                    val failure = startTrack(0)
                    if (failure != null) {
                        stopInternal()
                        throw MediaPlayException(ModelFacingText.mediaPlayFailed(tracks[0].name, failure))
                    }
                    startService()
                    _state.value.durationMs
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.Main.immediate) { stopInternal() }
                throw e
            }
        }
    }

    fun pause() = scope.launch { pauseInternal() }
    fun resume() = scope.launch { resumeInternal() }

    fun toggle() = scope.launch {
        if (_state.value.buffering) return@launch
        if (_state.value.playing) pauseInternal() else resumeInternal()
    }

    fun next() = scope.launch { advanceFrom(_state.value.index) }

    fun previous() = scope.launch {
        val s = _state.value
        if (s.queue.isEmpty()) return@launch
        if (s.index == 0) seekToInternal(0) else backFrom(s.index)
    }

    fun seekTo(ms: Int) = scope.launch { seekToInternal(ms) }

    fun stop() = scope.launch { stopInternal() }

    private suspend fun startTrack(index: Int): StartFailure? {
        releasePlayer()
        val track = _state.value.queue.getOrNull(index)
            ?: return StartFailure.OpenFailed(IllegalStateException("No track at index $index"))
        val gen = generation
        val player = MediaPlayer()
        var playerError: Pair<Int, Int>? = null
        val prepared = CompletableDeferred<Boolean>()
        return try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.setDataSource(appContext, Uri.parse(track.uri))
            player.setOnCompletionListener { scope.launch { onTrackCompleted() } }
            player.setOnErrorListener { _, what, extra ->
                Log.w("Tov", "MediaPlayer error what=$what extra=$extra track=${track.displayPath}")
                playerError = what to extra
                if (!prepared.isCompleted) prepared.complete(false)
                scope.launch { stopInternal() }
                true
            }
            player.setOnInfoListener { _, what, _ ->
                when (what) {
                    MediaPlayer.MEDIA_INFO_BUFFERING_START -> if (_state.value.playing) setBuffering(true)
                    MediaPlayer.MEDIA_INFO_BUFFERING_END -> setBuffering(false)
                }
                true
            }
            player.setOnSeekCompleteListener { setBuffering(false) }
            if (track.uri.startsWith("http")) setBuffering(true)
            player.setOnPreparedListener { if (!prepared.isCompleted) prepared.complete(true) }
            player.prepareAsync()
            val ok = withTimeoutOrNull(PREPARE_TIMEOUT_MS) { prepared.await() }
            if (playerError != null) {
                val (what, extra) = playerError!!
                setBuffering(false)
                runCatching { player.release() }
                return StartFailure.PlayerError(what, extra)
            }
            if (ok != true) {
                setBuffering(false)
                runCatching { player.release() }
                return StartFailure.PrepareTimeout
            }
            if (gen != generation) {
                setBuffering(false)
                runCatching { player.release() }
                return StartFailure.StoppedDuringPrepare
            }
            this.player = player
            player.setVolume(if (ducked) DUCK_VOLUME else 1f, if (ducked) DUCK_VOLUME else 1f)
            _state.update { it.copy(index = index, positionMs = 0, durationMs = player.duration, playing = true, buffering = false) }
            player.start()
            startTicker()
            null
        } catch (e: CancellationException) {
            if (this.player === player) this.player = null
            runCatching { player.release() }
            throw e
        } catch (e: Exception) {
            Log.w("Tov", "Could not play ${track.displayPath}: ${e.message}")
            if (this.player === player) this.player = null
            runCatching { player.release() }
            StartFailure.OpenFailed(e)
        }
    }

    private suspend fun onTrackCompleted() {
        advanceFrom(_state.value.index)
    }

    private suspend fun advanceFrom(fromIndex: Int) {
        var i = fromIndex + 1
        while (i < _state.value.queue.size) {
            if (startTrack(i) == null) return
            i++
        }
        stopInternal()
    }

    private suspend fun backFrom(fromIndex: Int) {
        var i = fromIndex - 1
        while (i >= 0) {
            if (startTrack(i) == null) return
            i--
        }
        stopInternal()
    }

    private fun pauseInternal() {
        val p = player ?: return
        if (_state.value.playing) {
            runCatching { p.pause() }
            ticker?.cancel()
            _state.update { it.copy(playing = false, buffering = false, positionMs = runCatching { p.currentPosition }.getOrDefault(it.positionMs)) }
        }
    }

    private fun resumeInternal() {
        val p = player ?: return
        if (ducked) {
            setVolume(1f)
            ducked = false
        }
        runCatching { p.start() }
        _state.update { it.copy(playing = true) }
        startTicker()
    }

    private fun seekToInternal(ms: Int) {
        val p = player ?: return
        val target = ms.coerceIn(0, _state.value.durationMs)
        if (_state.value.current?.uri?.startsWith("http") == true) setBuffering(true)
        runCatching { p.seekTo(target) }
        _state.update { it.copy(positionMs = target) }
    }

    private fun setBuffering(value: Boolean) {
        _state.update { if (it.buffering == value) it else it.copy(buffering = value) }
    }

    private fun stopTrackInternal() {
        generation++
        ticker?.cancel()
        ticker = null
        releasePlayer()
        abandonFocus()
        _state.value = MediaState()
    }

    private fun stopInternal() {
        stopTrackInternal()
        stopService()
    }

    private fun requestFocus(): Boolean {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        return if (audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            audioFocusRequest = request
            true
        } else {
            false
        }
    }

    private fun abandonFocus() {
        audioFocusRequest?.let { request -> runCatching { audioManager.abandonAudioFocusRequest(request) } }
        audioFocusRequest = null
        resumeOnFocusGain = false
        ducked = false
    }

    private fun setVolume(volume: Float) {
        runCatching { player?.setVolume(volume, volume) }
    }

    private fun startService() {
        val intent = Intent(appContext, MediaPlaybackService::class.java).setAction(MediaPlaybackService.ACTION_START)
        try {
            ContextCompat.startForegroundService(appContext, intent)
        } catch (e: IllegalStateException) {
            Log.w("Tov", "Could not start the music service: ${e.message}")
        }
    }

    private fun stopService() {
        runCatching { appContext.stopService(Intent(appContext, MediaPlaybackService::class.java)) }
    }

    private fun releasePlayer() {
        player?.let { p -> runCatching { p.release() } }
        player = null
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (true) {
                delay(TICKER_MS)
                val p = player ?: break
                if (!_state.value.playing) break
                _state.update { s -> s.copy(positionMs = runCatching { p.currentPosition }.getOrDefault(s.positionMs)) }
            }
        }
    }

    companion object {
        private const val PREPARE_TIMEOUT_MS = 20_000L
        private const val TICKER_MS = 500L
        private const val DUCK_VOLUME = 0.2f
    }
}
