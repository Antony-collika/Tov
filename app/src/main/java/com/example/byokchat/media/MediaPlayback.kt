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

/** Lỗi mở/phát file nhạc — câu báo đã viết sẵn cho AI (xem kế hoạch Đợt 1). */
class MediaPlayException(message: String) : Exception(message)

/**
 * Lý do cụ thể khiến một bài không mở/phát được. startTrack trả về lý do
 * này thay vì false trơn, để câu trả về cho AI nói rõ lý do (AI đọc rồi
 * quyết định nên gọi lại hay báo lại, và giải thích lại cho user) thay vì
 * câu chung chung "Không phát được file" khiến AI chỉ biết gọi lại mù.
 */
sealed interface StartFailure {
    /** Mở file quá 20 giây vẫn chưa xong. */
    data object PrepareTimeout : StartFailure

    /** Bị dừng giữa chừng khi đang mở file (phiên phát cũ dừng muộn / user dừng). */
    data object StoppedDuringPrepare : StartFailure

    /** Trình phát báo lỗi khi đang mở file. */
    data class PlayerError(val what: Int, val extra: Int) : StartFailure

    /** setDataSource / prepare ném exception. */
    data class OpenFailed(val exception: Exception) : StartFailure

    /**
     * Không rõ lý do. Chỉ dùng làm dự phòng khi MediaPlayException không
     * mang message (play() luôn ném kèm lý do nên thực tế không tới đây).
     */
    data object Unknown : StartFailure
}

/** Trạng thái phát nhạc — một nguồn duy nhất cho tool, service và UI. */
data class MediaState(
    val queue: List<QueueTrack> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    /** Waiting on the network (opening a stream, seeking in a stream, rebuffering). */
    val buffering: Boolean = false,
) {
    val current: QueueTrack? get() = queue.getOrNull(index)

    /** Thanh mini-player chỉ hiện khi đang có nhạc (đang phát hoặc dừng tạm). */
    val visible: Boolean get() = queue.isNotEmpty()

    /** "Bài 1/3" trong batch. */
    val label: String get() = if (queue.isEmpty()) "" else "${index + 1}/${queue.size}"
}

/**
 * Điều khiển phát nhạc của app (một instance duy nhất, giữ trong AppContainer).
 * Giữ MediaPlayer + hàng đợi + vị trí phát; tool gọi play(), thanh mini-player
 * và thông báo đọc [state]; service (Đợt 2) giữ cho nhạc chạy nền.
 *
 * Mọi thao tác với MediaPlayer chạy trên luồng chính (scope Main.immediate):
 * callback của player (hết bài, lỗi) về đúng luồng đó. Tool gọi play() từ
 * luồng IO vẫn được — hàm tự chuyển luồng.
 */
class MediaPlayback(private val appContext: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(MediaState())
    val state: StateFlow<MediaState> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private val playMutex = Mutex()

    // ---------- Audio focus (Đợt 2) ----------
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null

    /** Có cuộc gọi / app khác phát thì dừng tạm; hết thì phát tiếp nếu trước đó đang phát. */
    private var resumeOnFocusGain = false

    /** Đang bị "duck" (app khác phát tiếng ngắn): giảm âm lượng, không dừng. */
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

    /** Tăng mỗi lần dừng/xóa hàng đợi — để lần prepare đang chờ không "hồi sinh" nhạc sau khi đã dừng. */
    private var generation = 0

    /**
     * Số phiên phát hiện tại. Chỉ đọc trên luồng chính (generation chỉ đổi
     * trên luồng chính). Service dùng số này làm token để biết cú dừng của
     * nó có còn thuộc về phiên nó đang phục vụ không (xem stopIfGeneration).
     */
    val currentGeneration: Int get() = generation

    /**
     * Dừng nhạc CHỈ khi phiên phát hiện tại vẫn là [expectedGeneration].
     * Dùng cho onDestroy của service: một service cũ (hoặc bị hệ thống
     * giết) gọi dừng muộn thì không được giết bài mới đã bắt đầu từ sau
     * đó — lúc đó generation đã đổi và lệnh dừng này bị bỏ qua. Lệnh dừng
     * tường minh của user (stop()) không đi qua đây nên không bị chặn.
     */
    fun stopIfGeneration(expectedGeneration: Int) = scope.launch {
        if (generation == expectedGeneration) stopInternal()
    }

    /**
     * Phát một batch mới, thay hàng đợi cũ. Trả về thời lượng (ms) của bài đầu.
     * Ném [MediaPlayException] khi không mở được bài đầu.
     */
    suspend fun play(tracks: List<QueueTrack>): Int {
        require(tracks.isNotEmpty())
        return playMutex.withLock {
            try {
                withContext(Dispatchers.Main.immediate) {
                    // Chỉ dừng bài cũ, KHÔNG tắt service: service sống xuyên
                    // suốt khi chuyển bài. Tắt service ở đây rồi bật lại sau
                    // là nguyên nhân của lỗi "chuyển bài thì lần đầu lỗi,
                    // gọi lại mới được" — onDestroy của service cũ chạy muộn
                    // và dừng luôn bài mới đang chuẩn bị (xem rào generation
                    // ở MediaPlaybackService.onDestroy). Service chỉ tắt khi
                    // nhạc thật sự hết (stopInternal).
                    stopTrackInternal()
                    if (!requestFocus()) {
                        // Không xin được focus thì không phát gì cả: tắt
                        // hẳn service (không để service chạy mồ côi trong
                        // khi hàng đợi đã rỗng).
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
                // Lượt chat bị hủy giữa lúc prepare: dọn trạng thái để thanh
                // không kẹt lại với hàng đợi không có player.
                withContext(NonCancellable + Dispatchers.Main.immediate) { stopInternal() }
                throw e
            }
        }
    }

    fun pause() = scope.launch { pauseInternal() }
    fun resume() = scope.launch { resumeInternal() }

    /** While buffering, tapping pause/play does nothing (the button shows a spinner instead). */
    fun toggle() = scope.launch {
        if (_state.value.buffering) return@launch
        if (_state.value.playing) pauseInternal() else resumeInternal()
    }

    /** Sang bài sau; đang ở bài cuối thì dừng (hết batch). */
    fun next() = scope.launch { advanceFrom(_state.value.index) }

    /** Về bài trước; đang ở bài đầu thì phát lại bài đó từ đầu. */
    fun previous() = scope.launch {
        val s = _state.value
        if (s.queue.isEmpty()) return@launch
        if (s.index == 0) seekToInternal(0) else backFrom(s.index)
    }

    fun seekTo(ms: Int) = scope.launch { seekToInternal(ms) }

    /** Dừng hẳn: thả player, xóa hàng đợi (thanh mini-player tự ẩn). */
    fun stop() = scope.launch { stopInternal() }

    /**
     * Mở và phát bài ở vị trí [index]. Trả về null khi mở được, hoặc lý do
     * lỗi cụ thể ([StartFailure]) khi không mở được — để bên gọi thử bài
     * khác (advanceFrom/backFrom) hoặc báo rõ lý do cho AI (play). Chỉ gọi
     * trên luồng chính.
     */
    private suspend fun startTrack(index: Int): StartFailure? {
        releasePlayer()
        val track = _state.value.queue.getOrNull(index)
            ?: return StartFailure.OpenFailed(IllegalStateException("No track at index $index"))
        val gen = generation
        val player = MediaPlayer()
        // Lỗi của player khi đang prepare: ghi lại mã lỗi và đánh thức
        // prepared ngay (fail fast) thay vì chờ hết 20 giây timeout rồi mới
        // báo timeout — nếu không, lỗi player thật sẽ luôn bị báo nhầm
        // thành timeout. Callback chạy trên luồng chính như startTrack nên
        // không đua với biến này.
        var playerError: Pair<Int, Int>? = null
        // Khai báo trước listener: OnErrorListener hoàn thành prepared
        // ngay khi lỗi (xem trên), nên prepared phải tồn tại trước đó.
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
            // Buffering callbacks: a stream rebuffering mid-play, or a seek
            // waiting on the network. A BUFFERING_START arriving after the
            // user paused must not bring the spinner back (toggle is blocked
            // while buffering), so it only applies while playing.
            player.setOnInfoListener { _, what, _ ->
                when (what) {
                    MediaPlayer.MEDIA_INFO_BUFFERING_START -> if (_state.value.playing) setBuffering(true)
                    MediaPlayer.MEDIA_INFO_BUFFERING_END -> setBuffering(false)
                }
                true
            }
            player.setOnSeekCompleteListener { setBuffering(false) }
            // Opening a stream can take seconds on a slow network; a local
            // file prepares instantly, so it never shows the spinner.
            if (track.uri.startsWith("http")) setBuffering(true)
            player.setOnPreparedListener { if (!prepared.isCompleted) prepared.complete(true) }
            player.prepareAsync()
            val ok = withTimeoutOrNull(PREPARE_TIMEOUT_MS) { prepared.await() }
            // Thứ tự kiểm tra quan trọng: lỗi player được ưu tiên trước
            // timeout và generation — vì OnErrorListener cũng kích hoạt
            // stopInternal (tăng generation), nên kiểm tra generation
            // trước sẽ báo nhầm lỗi player thành "bị dừng giữa chừng".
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

    /** Hết bài: sang bài sau trong batch; hết batch thì dừng. */
    private suspend fun onTrackCompleted() {
        advanceFrom(_state.value.index)
    }

    /** Phát thử lần lượt các bài sau [fromIndex]; không bài nào mở được thì dừng. */
    private suspend fun advanceFrom(fromIndex: Int) {
        var i = fromIndex + 1
        while (i < _state.value.queue.size) {
            if (startTrack(i) == null) return
            i++
        }
        stopInternal()
    }

    /** Phát thử lần lượt các bài trước [fromIndex]; không bài nào mở được thì dừng. */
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
        // Seeking in a stream waits on the network: show the spinner until
        // the seek completes (OnSeekCompleteListener clears it). A local
        // file seeks instantly, so it never shows the spinner.
        if (_state.value.current?.uri?.startsWith("http") == true) setBuffering(true)
        runCatching { p.seekTo(target) }
        _state.update { it.copy(positionMs = target) }
    }

    /** Set the buffering flag, without emitting a new state when it did not change. */
    private fun setBuffering(value: Boolean) {
        _state.update { if (it.buffering == value) it else it.copy(buffering = value) }
    }

    /**
     * Dừng bài đang phát và xóa hàng đợi, nhưng GIỮ service nền sống.
     * Dùng khi chuyển sang batch/bài mới (play) — service sẽ được bật lại
     * (hoặc đã đang chạy) sau khi bài mới mở được.
     */
    private fun stopTrackInternal() {
        generation++
        ticker?.cancel()
        ticker = null
        releasePlayer()
        abandonFocus()
        _state.value = MediaState()
    }

    /**
     * Dừng hẳn: dừng bài (stopTrackInternal) rồi tắt service nền.
     * Chỉ dùng khi nhạc thật sự hết: hết batch, user dừng hẳn, lỗi làm
     * dừng hẳn hàng đợi, hoặc lượt chat bị hủy giữa lúc prepare.
     */
    private fun stopInternal() {
        stopTrackInternal()
        stopService()
    }

    // ---------- Audio focus + vòng đời service (Đợt 2) ----------

    /** Xin quyền dùng âm thanh trước khi phát; không được thì báo lỗi cho AI. */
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

    /** Bật service nền để nhạc chạy khi tắt màn hình / chuyển app. */
    private fun startService() {
        val intent = Intent(appContext, MediaPlaybackService::class.java).setAction(MediaPlaybackService.ACTION_START)
        try {
            ContextCompat.startForegroundService(appContext, intent)
        } catch (e: IllegalStateException) {
            // Hệ thống không cho bật dịch vụ nền lúc này (vd app đang chạy
            // nền mà không có dịch vụ nào khác): nhạc vẫn phát trong tiến
            // trình, tắt màn hình có thể dừng.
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
