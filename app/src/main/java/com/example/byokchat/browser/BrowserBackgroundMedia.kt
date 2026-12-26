package com.example.byokchat.browser

import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class PageMedia(
    val tabId: String,
    val playing: Boolean,
    val title: String,
    val artist: String,
    val positionSec: Double,
    val durationSec: Double?,
    val hasMetadata: Boolean,
    val incognito: Boolean,
    val host: String,
    val playError: String? = null,
)

data class BackgroundMediaState(
    val tabId: String,
    val playing: Boolean,
    val title: String,
    val artist: String,
    val positionSec: Double,
    val durationSec: Double?,
    val showSkipButtons: Boolean,
    val incognito: Boolean,
    val playError: String? = null,
)

enum class MediaControl { PLAY, PAUSE, NEXT, PREVIOUS, STOP }

internal data class BackgroundMediaDecision(
    val target: PageMedia?,
    val runService: Boolean,
    val holdWakeLock: Boolean,
)

internal fun decideBackgroundMedia(
    enabled: Boolean,
    probed: List<PageMedia>,
    currentTabId: String?,
    dismissedTabId: String?,
): BackgroundMediaDecision {
    if (!enabled) return BackgroundMediaDecision(null, runService = false, holdWakeLock = false)
    val playing = probed.filter { it.playing }
    val target = playing.firstOrNull { it.tabId == currentTabId }
        ?: playing.firstOrNull()
        ?: probed.firstOrNull { it.tabId == currentTabId && it.tabId != dismissedTabId }
    return BackgroundMediaDecision(
        target = target,
        runService = target != null,
        holdWakeLock = target?.playing == true,
    )
}

internal fun notificationText(state: BackgroundMediaState, appName: String): Pair<String, String> =
    if (state.incognito) {
        appName to "Playing in a private tab"
    } else if (!state.playing && state.playError != null) {
        state.title.ifBlank { appName } to "Could not resume playback (${state.playError})"
    } else {
        state.title.ifBlank { appName } to state.artist
    }

internal fun parsePageMediaProbe(
    json: String,
    tabId: String,
    incognito: Boolean,
    host: String,
): PageMedia? {
    val trimmed = json.trim()
    if (trimmed.isEmpty() || trimmed == "null") return null
    val obj: JsonObject = runCatching { Json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
        ?: return null
    return PageMedia(
        tabId = tabId,
        playing = obj["playing"]?.jsonPrimitive?.booleanOrNull ?: false,
        title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        artist = obj["artist"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        positionSec = obj["position"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
        durationSec = obj["duration"]?.jsonPrimitive?.doubleOrNull,
        hasMetadata = obj["hasMetadata"]?.jsonPrimitive?.booleanOrNull ?: false,
        incognito = incognito,
        host = host,
        playError = obj["playError"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
    )
}

internal const val MEDIA_PROBE_JS = """
(function(){
  var els=[].slice.call(document.querySelectorAll('video,audio'));
  var best=null,bestScore=-1;
  els.forEach(function(el){
    if(el.ended) return;
    var started = el.currentTime>0 || !el.paused;
    if(!started) return;
    var score=(el.paused?0:100000)+((el.videoWidth||0)*(el.videoHeight||0))/1000;
    if(score>bestScore){bestScore=score;best=el;}
  });
  if(!best) return JSON.stringify(null);
  window.__tovBgMediaEl=best;
  if(!best.paused) window.__tovBgPlayError=null;
  var md=(navigator.mediaSession&&navigator.mediaSession.metadata)||null;
  return JSON.stringify({
    playing:!best.paused&&!best.ended,
    title:(md&&md.title)||document.title||'',
    artist:(md&&md.artist)||'',
    position:best.currentTime||0,
    duration:(best.duration&&isFinite(best.duration))?best.duration:null,
    hasMetadata:!!md,
    playError:window.__tovBgPlayError||null
  });
})()
"""

internal fun fakeVisibilityJs(on: Boolean): String = """
(function(on){
  if(!window.__tovFakeVis){
    var state={on:false};
    window.__tovFakeVis=state;
    var proto=Object.getPrototypeOf(document);
    var hiddenDesc=Object.getOwnPropertyDescriptor(proto,'hidden');
    var visDesc=Object.getOwnPropertyDescriptor(proto,'visibilityState');
    var realHasFocus=document.hasFocus.bind(document);
    try{Object.defineProperty(document,'hidden',{configurable:true,get:function(){
      return state.on?false:(hiddenDesc&&hiddenDesc.get?hiddenDesc.get.call(document):false);
    }});}catch(e){}
    try{Object.defineProperty(document,'visibilityState',{configurable:true,get:function(){
      return state.on?'visible':(visDesc&&visDesc.get?visDesc.get.call(document):'visible');
    }});}catch(e){}
    try{document.hasFocus=function(){return state.on?true:realHasFocus();};}catch(e){}
    var swallow=function(e){if(state.on){e.stopImmediatePropagation();}};
    document.addEventListener('visibilitychange',swallow,true);
    window.addEventListener('visibilitychange',swallow,true);
  }
  window.__tovFakeVis.on=on;
  if(on){try{document.dispatchEvent(new Event('visibilitychange'));}catch(e){}}
  return 'ok';
})($on)
""".trimIndent()

internal fun mediaControlJs(control: MediaControl, seekSec: Double? = null): String {
    val action = when (control) {
        MediaControl.PLAY ->
            "if(window.__tovMutedAutoplay)window.__tovMutedAutoplay.gestured=true;" +
                "window.__tovBgPlayError=null;" +
                "var p=el.play();" +
                "if(p&&p.catch){p.catch(function(e){" +
                "window.__tovBgPlayError=String((e&&e.name)||e||'play rejected');" +
                "});}"
        MediaControl.PAUSE, MediaControl.STOP -> "el.pause();"
        MediaControl.NEXT, MediaControl.PREVIOUS -> ""
    }
    val seek = if (seekSec != null) "el.currentTime=${seekSec};" else ""
    return """
(function(){
  var el=window.__tovBgMediaEl;
  if(!el||!document.contains(el)){
    el=[].slice.call(document.querySelectorAll('video,audio'))
      .filter(function(e){return !e.ended&&(e.currentTime>0||!e.paused);})[0]||null;
    window.__tovBgMediaEl=el;
  }
  if(!el) return 'no-media';
  $seek$action
  return 'ok';
})()
""".trimIndent()
}

internal const val MEDIA_SIGNAL_JS = """
(function(){
  if(window.__tovMediaSignal) return;
  window.__tovMediaSignal=true;
  var send=function(v){try{if(window.tovMedia)window.tovMedia.postMessage(v);}catch(e){}};
  document.addEventListener('playing',function(){send('playing');},true);
  document.addEventListener('play',function(){send('playing');},true);
  document.addEventListener('pause',function(){send('stopped');},true);
  document.addEventListener('ended',function(){send('stopped');},true);
  document.addEventListener('emptied',function(){send('stopped');},true);
  document.addEventListener('loadedmetadata',function(e){
    if(e.target&&!e.target.paused)send('metadata');
  },true);
})()
"""

class BrowserBackgroundMedia(
    private val context: Context,
    private val isEnabled: () -> Boolean,
    private val probeTab: suspend (tabId: String) -> PageMedia?,
    private val probeAllTabs: suspend () -> List<PageMedia>,
    private val controlTab: suspend (tabId: String, control: MediaControl, seekSec: Double?) -> Unit,
    private val setFakeVisibility: suspend (tabId: String, on: Boolean) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<BackgroundMediaState?>(null)
    val state: StateFlow<BackgroundMediaState?> = _state.asStateFlow()

    private val knownMedia = mutableMapOf<String, PageMedia>()
    private var dismissedTabId: String? = null
    private var fakeVisibilityTabId: String? = null
    private val provisionalArmedTabIds = mutableSetOf<String>()
    private val reconcileMutex = Mutex()
    private var serviceRunning = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaSession: MediaSession? = null

    @Volatile
    var serviceError: String? = null
        private set

    fun onPlaybackSignal(tabId: String, playing: Boolean) {
        if (playing) provisionalArmedTabIds += tabId
        scope.launch {
            runCatching { reconcileTab(tabId) }
                .onFailure { Log.w("Tov", "Background media probe failed: ${it.message}") }
        }
    }

    fun refreshAll() {
        scope.launch {
            runCatching {
                reconcileMutex.withLock {
                    if (!isEnabled()) {
                        knownMedia.clear()
                        applyDecision(
                            BackgroundMediaDecision(null, runService = false, holdWakeLock = false),
                        )
                        return@withLock
                    }
                    val probed = probeAllTabs()
                    knownMedia.clear()
                    probed.forEach { knownMedia[it.tabId] = it }
                    reconcileLocked()
                }
            }.onFailure { Log.w("Tov", "Background media probe failed: ${it.message}") }
        }
    }

    fun playingTabIds(): Set<String> =
        knownMedia.values.filter { it.playing }.map { it.tabId }.toSet() +
            provisionalArmedTabIds +
            listOfNotNull(_state.value?.takeIf { it.playing }?.tabId)

    fun onTabClosed(tabId: String) {
        scope.launch {
            runCatching {
                reconcileMutex.withLock {
                    knownMedia.remove(tabId)
                    if (dismissedTabId == tabId) dismissedTabId = null
                    reconcileLocked()
                }
            }.onFailure { Log.w("Tov", "Background media update failed: ${it.message}") }
        }
    }

    fun onTabNavigated(tabId: String) {
        if (tabId !in knownMedia && tabId != _state.value?.tabId) return
        onTabClosed(tabId)
    }

    private suspend fun reconcileTab(tabId: String) {
        reconcileMutex.withLock {
            if (!isEnabled()) {
                knownMedia.clear()
                applyDecision(
                    BackgroundMediaDecision(null, runService = false, holdWakeLock = false),
                )
                return
            }
            val probed = runCatching { probeTab(tabId) }.getOrNull()
            if (probed == null) knownMedia.remove(tabId) else knownMedia[tabId] = probed
            reconcileLocked()
        }
    }

    private suspend fun reconcileLocked() {
        if (knownMedia[dismissedTabId]?.playing == true) dismissedTabId = null
        val decision = decideBackgroundMedia(
            enabled = isEnabled(),
            probed = knownMedia.values.toList(),
            currentTabId = _state.value?.tabId,
            dismissedTabId = dismissedTabId,
        )
        applyDecision(decision)
    }

    private fun scheduleTargetProbe(tabId: String, delayMs: Long) {
        scope.launch {
            delay(delayMs)
            runCatching { reconcileTab(tabId) }
                .onFailure { Log.w("Tov", "Background media probe failed: ${it.message}") }
        }
    }

    private suspend fun applyDecision(decision: BackgroundMediaDecision) {
        val target = decision.target
        val wantFakeTab = target?.takeIf { it.playing }?.tabId
        val staleProvisional = provisionalArmedTabIds.filter { it != wantFakeTab }
        provisionalArmedTabIds.clear()
        staleProvisional.forEach { tabId ->
            if (tabId != fakeVisibilityTabId) {
                runCatching { setFakeVisibility(tabId, false) }
            }
        }
        if (wantFakeTab != fakeVisibilityTabId) {
            fakeVisibilityTabId?.let { runCatching { setFakeVisibility(it, false) } }
            fakeVisibilityTabId = wantFakeTab
            wantFakeTab?.let { runCatching { setFakeVisibility(it, true) } }
        }
        if (target == null) {
            _state.value = null
            updateMediaSession(null)
            setWakeLock(false)
            stopService()
            return
        }
        val newState = BackgroundMediaState(
            tabId = target.tabId,
            playing = target.playing,
            title = target.title,
            artist = target.artist,
            positionSec = target.positionSec,
            durationSec = target.durationSec,
            showSkipButtons = target.hasMetadata,
            incognito = target.incognito,
            playError = target.playError,
        )
        _state.value = newState
        updateMediaSession(newState)
        setWakeLock(decision.holdWakeLock)
        if (decision.runService) startService() else stopService()
    }

    fun onControl(control: MediaControl, seekSec: Double? = null) {
        val tabId = _state.value?.tabId ?: return
        if (control == MediaControl.STOP) dismissedTabId = tabId
        scope.launch {
            if (control == MediaControl.PLAY) {
                runCatching { setFakeVisibility(tabId, true) }
                fakeVisibilityTabId = tabId
                provisionalArmedTabIds += tabId
            }
            runCatching { controlTab(tabId, control, seekSec) }
            runCatching { reconcileTab(tabId) }
            if (control == MediaControl.PLAY ||
                control == MediaControl.NEXT ||
                control == MediaControl.PREVIOUS
            ) {
                scheduleTargetProbe(tabId, CONTROL_PROBE_DELAY_MS)
            }
        }
    }

    fun stopAll() {
        scope.launch {
            reconcileMutex.withLock {
                dismissedTabId = _state.value?.tabId
                knownMedia.clear()
                applyDecision(
                    BackgroundMediaDecision(null, runService = false, holdWakeLock = false),
                )
            }
        }
    }

    private fun startService() {
        if (serviceRunning) return
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, BrowserMediaService::class.java),
            )
            serviceRunning = true
            serviceError = null
        } catch (e: IllegalStateException) {
            serviceError = e.javaClass.simpleName + ": " + (e.message ?: "unknown reason")
            Log.w("Tov", "Could not start background playback service: $serviceError")
        }
    }

    private fun stopService() {
        if (!serviceRunning) return
        serviceRunning = false
        context.stopService(Intent(context, BrowserMediaService::class.java))
    }

    fun onServiceDestroyed() {
        serviceRunning = false
    }

    private fun setWakeLock(hold: Boolean) {
        if (hold) {
            if (wakeLock?.isHeld == true) return
            val pm = context.getSystemService(PowerManager::class.java) ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Tov:browser-media")
                .apply { setReferenceCounted(false); acquire() }
        } else {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }
    }

    private fun ensureMediaSession(): MediaSession {
        mediaSession?.let { return it }
        val session = MediaSession(context, "TovBrowserMedia")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = onControl(MediaControl.PLAY)
            override fun onPause() = onControl(MediaControl.PAUSE)
            override fun onStop() = onControl(MediaControl.STOP)
            override fun onSkipToNext() = onControl(MediaControl.NEXT)
            override fun onSkipToPrevious() = onControl(MediaControl.PREVIOUS)
            override fun onSeekTo(pos: Long) = onControl(MediaControl.PLAY, seekSec = pos / 1000.0)
        })
        mediaSession = session
        return session
    }

    fun mediaSessionToken(): MediaSession.Token? = mediaSession?.sessionToken

    private fun updateMediaSession(state: BackgroundMediaState?) {
        if (state == null) {
            mediaSession?.isActive = false
            return
        }
        val session = ensureMediaSession()
        val appName = context.getString(com.example.byokchat.R.string.app_name)
        val (title, artist) = notificationText(state, appName)
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putLong(
                    MediaMetadata.METADATA_KEY_DURATION,
                    state.durationSec?.let { (it * 1000).toLong() } ?: -1L,
                )
                .build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setState(
                    if (state.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    (state.positionSec * 1000).toLong(),
                    if (state.playing) 1f else 0f,
                )
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_SEEK_TO or
                        if (state.showSkipButtons) {
                            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        } else 0L,
                )
                .build(),
        )
        session.isActive = true
    }

    private companion object {
        const val CONTROL_PROBE_DELAY_MS = 700L
    }
}
