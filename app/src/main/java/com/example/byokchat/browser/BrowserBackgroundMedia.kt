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
import kotlinx.coroutines.Job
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

/**
 * Background playback for web media (Duy 12/12/2026): music/video in a
 * tab keeps playing with the screen off or while multitasking, with
 * notification + lock-screen controls, like Brave/Firefox.
 *
 * How it works (event-based, audit 16/12/2026 — no polling):
 *  - The page-side [MEDIA_SIGNAL_JS] reports play/pause/ended the
 *    moment they happen; only that tab is probed (metadata /
 *    position) and the decision reconciled. Control actions probe
 *    the target tab only; tab close / navigation clears its state.
 *    Lock-screen position needs no updates: PlaybackState carries
 *    position + speed and the system extrapolates.
 *  - While the target plays, a mediaPlayback foreground service holds
 *    the process, a partial wake lock keeps audio decoding with the
 *    screen off, and a fake-visibility script tells the page it is
 *    still on screen so sites like YouTube do not pause themselves.
 *  - A framework [MediaSession] mirrors the page media so the
 *    notification and lock screen show real state; their buttons call
 *    back into the page (play/pause/seek by JS, next/previous as media
 *    key events Chromium routes to the page's own media session).
 *  - Pause releases the wake lock; stop/ended/tab-closed/setting-off
 *    stops the service. Nothing is kept awake without playback.
 *  - Limit: a WebView without the web-message bridge cannot send
 *    the signal, so background playback does not arm there (the
 *    old 2-second poll of every tab was the only fallback, and
 *    removing it is the point of this change).
 *  - Incognito tabs never leak their title/host into the
 *    notification: it shows only the app name.
 *
 * Ownership is untouched: background playback never takes or hands
 * back the driving seat.
 */

/** One tab's media as the probe found it. */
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
    /** Why the last play() was rejected (e.g. NotAllowedError); null when fine. */
    val playError: String? = null,
)

/** What the notification / lock screen should show right now. */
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

/** Pure decision: given the probe results, what should run? */
internal data class BackgroundMediaDecision(
    val target: PageMedia?,
    val runService: Boolean,
    val holdWakeLock: Boolean,
)

/**
 * Pick the tab to control: a playing tab wins (the current target
 * first, so control does not hop between two playing tabs); otherwise
 * the current target stays while its media is paused-but-started, so
 * the notification Play button can resume it. A dismissed (stopped by
 * the user) paused target is dropped.
 */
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

/** Notification title/text: incognito shows only the app name. */
internal fun notificationText(state: BackgroundMediaState, appName: String): Pair<String, String> =
    if (state.incognito) {
        appName to "Playing in a private tab"
    } else if (!state.playing && state.playError != null) {
        // A rejected play() must surface, not fail silently.
        state.title.ifBlank { appName } to "Could not resume playback (${state.playError})"
    } else {
        state.title.ifBlank { appName } to state.artist
    }

/** Parse the probe JS result (already unquoted). Null = no started media. */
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

/** Probe: find the started media element worth controlling, remember it for control calls. */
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

/**
 * Fake visibility: while on, the page is told it is still visible and
 * focused, so it does not pause itself when the screen goes off.
 * Flag-controlled so turning it off restores the real answers without
 * reloading the page.
 */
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

/** Play/pause/seek the probed element; falls back to the first started media element. */
internal fun mediaControlJs(control: MediaControl, seekSec: Double? = null): String {
    val action = when (control) {
        MediaControl.PLAY ->
            // Notification/lock-screen Play is a real user gesture:
            // the muted-autoplay guard must let sound through.
            "if(window.__tovMutedAutoplay)window.__tovMutedAutoplay.gestured=true;" +
                "window.__tovBgPlayError=null;" +
                "var p=el.play();" +
                "if(p&&p.catch){p.catch(function(e){" +
                "window.__tovBgPlayError=String((e&&e.name)||e||'play rejected');" +
                "});}"
        MediaControl.PAUSE, MediaControl.STOP -> "el.pause();"
        MediaControl.NEXT, MediaControl.PREVIOUS -> "" // media keys, not JS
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

/**
 * Page-side media signal: capture-phase listeners report playback
 * starting/stopping (and metadata arriving) the moment it happens,
 * so keep-visible arms immediately and only that tab is probed.
 * The payload is only an enum word — no title, URL or page data
 * crosses the bridge.
 */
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

/**
 * Owns the event-driven reconciliation, wake lock, media session
 * and service lifecycle. [BrowserSession] supplies the tab access
 * callbacks so this class never reaches into tab internals.
 * [probeTab] probes ONE tab; [probeAllTabs] is used only for the
 * one-off reconciliation when the setting is switched on while
 * media may already be playing — never on a timer.
 */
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

    /** Last probed media per tab; updated only by that tab's events. */
    private val knownMedia = mutableMapOf<String, PageMedia>()
    private var dismissedTabId: String? = null
    private var fakeVisibilityTabId: String? = null
    /** Tabs armed immediately on a page playing signal, before the probe confirms them. */
    private val provisionalArmedTabIds = mutableSetOf<String>()
    /** Serializes probe+apply so a slow pause probe cannot overwrite a play. */
    private val reconcileMutex = Mutex()
    private var serviceRunning = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaSession: MediaSession? = null

    /** Why the foreground service could not start, when it could not. */
    @Volatile
    var serviceError: String? = null
        private set

    /**
     * A page reported playback starting/stopping (or metadata
     * arriving). The session arms keep-visible synchronously for
     * [playing]; here we remember the provisional arm (so a probe
     * that picks another/no target clears it) and probe only this
     * tab to reconcile.
     */
    fun onPlaybackSignal(tabId: String, playing: Boolean) {
        if (playing) provisionalArmedTabIds += tabId
        scope.launch {
            runCatching { reconcileTab(tabId) }
                .onFailure { Log.w("Tov", "Background media probe failed: ${it.message}") }
        }
    }

    /**
     * One-off reconciliation of every tab: the setting was just
     * switched on and media may already be playing (signals were
     * ignored while it was off). Event-triggered, never periodic.
     */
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

    /** Tabs with media playing (or provisionally armed): never discard. */
    fun playingTabIds(): Set<String> =
        knownMedia.values.filter { it.playing }.map { it.tabId }.toSet() +
            provisionalArmedTabIds +
            listOfNotNull(_state.value?.takeIf { it.playing }?.tabId)

    /** Tab closed / renderer gone / profile swapped: forget its media at once. */
    fun onTabClosed(tabId: String) {
        scope.launch {
            runCatching {
                reconcileMutex.withLock {
                    knownMedia.remove(tabId)
                    // Provisional arm stays until applyDecision
                    // clears it, so keep-visible never leaks on a
                    // tab that navigated before its probe ran.
                    if (dismissedTabId == tabId) dismissedTabId = null
                    reconcileLocked()
                }
            }.onFailure { Log.w("Tov", "Background media update failed: ${it.message}") }
        }
    }

    /**
     * Tab started a full navigation: the old document's media is
     * gone. A new page that autoplays signals again and re-arms.
     * (SPA history changes do not come through here, so in-page
     * track changes keep playing.)
     */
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

    /** Decide from the last probed state of every tab. Caller holds the mutex. */
    private suspend fun reconcileLocked() {
        // A dismissed tab that plays again is no longer dismissed.
        if (knownMedia[dismissedTabId]?.playing == true) dismissedTabId = null
        val decision = decideBackgroundMedia(
            enabled = isEnabled(),
            probed = knownMedia.values.toList(),
            currentTabId = _state.value?.tabId,
            dismissedTabId = dismissedTabId,
        )
        applyDecision(decision)
    }

    /** Delayed one-off probe of the target (play() rejection, track change). */
    private fun scheduleTargetProbe(tabId: String, delayMs: Long) {
        scope.launch {
            delay(delayMs)
            runCatching { reconcileTab(tabId) }
                .onFailure { Log.w("Tov", "Background media probe failed: ${it.message}") }
        }
    }

    private suspend fun applyDecision(decision: BackgroundMediaDecision) {
        val target = decision.target
        // Fake visibility follows the playing target only.
        val wantFakeTab = target?.takeIf { it.playing }?.tabId
        // Clear provisional arms the probe did not confirm (spoofed
        // signal, another tab won, setting off): keep-visible must
        // never leak onto a tab that is not the playing target.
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

    /** Notification / lock-screen button. */
    fun onControl(control: MediaControl, seekSec: Double? = null) {
        val tabId = _state.value?.tabId ?: return
        if (control == MediaControl.STOP) dismissedTabId = tabId
        scope.launch {
            // Resume from the background: engage fake visibility +
            // window keep-visible BEFORE play(), or Chromium pauses
            // the media again before the playing signal reconciles.
            if (control == MediaControl.PLAY) {
                runCatching { setFakeVisibility(tabId, true) }
                fakeVisibilityTabId = tabId
                provisionalArmedTabIds += tabId
            }
            runCatching { controlTab(tabId, control, seekSec) }
            // Reflect the change promptly: probe the target only.
            runCatching { reconcileTab(tabId) }
            // A rejected play() reports its error asynchronously,
            // and next/previous swaps the track after a beat; one
            // delayed target probe surfaces both. Not a poll.
            if (control == MediaControl.PLAY ||
                control == MediaControl.NEXT ||
                control == MediaControl.PREVIOUS
            ) {
                scheduleTargetProbe(tabId, CONTROL_PROBE_DELAY_MS)
            }
        }
    }

    /** Setting switched off: stop everything now. */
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
            // Android may refuse a foreground-service start from the
            // background. Playback continues; the next media event
            // or control retries, and it succeeds once the app is
            // foregrounded again.
            serviceError = e.javaClass.simpleName + ": " + (e.message ?: "unknown reason")
            Log.w("Tov", "Could not start background playback service: $serviceError")
        }
    }

    private fun stopService() {
        if (!serviceRunning) return
        serviceRunning = false
        context.stopService(Intent(context, BrowserMediaService::class.java))
    }

    /** Called by the service when the system destroys it. */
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

    /** Token for the notification's media style; null before first playback. */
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
        /** One delayed target probe after play/next/previous. */
        const val CONTROL_PROBE_DELAY_MS = 700L
    }
}
