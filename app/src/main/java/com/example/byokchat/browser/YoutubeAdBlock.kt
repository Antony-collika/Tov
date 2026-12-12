package com.example.byokchat.browser

/**
 * YouTube ad blocking (Duy, 12/12/2026), grouped with background
 * playback: ads are what interrupt a video the user left playing.
 *
 * Mechanism, learned from how other WebView browsers do it and
 * written here from scratch: a script injected at document start,
 * only on YouTube origins, removes the ad fields from the player
 * data before the player reads them. An ad that still reaches the
 * stream is skipped or fast-forwarded, and the "ad blockers are
 * not allowed" box is hidden so playback can continue.
 *
 * Honest limits: this depends on YouTube's internal data shape
 * (field names below). If YouTube renames them, blocking silently
 * stops working until the names are updated; nothing here can
 * promise otherwise.
 */
object YoutubeAdBlock {

    /** Player-data fields that schedule ads. Removed before use. */
    val AD_FIELD_NAMES: List<String> = listOf("adPlacements", "playerAds", "adSlots")

    /** Hosts the script may run on. Nothing else is touched. */
    val YOUTUBE_HOSTS: Set<String> = setOf(
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "music.youtube.com",
    )

    /** Origin rules for addDocumentStartJavaScript (https only). */
    val ORIGIN_RULES: Set<String> = YOUTUBE_HOSTS.map { "https://$it" }.toSet()

    fun isYouTubeHost(host: String): Boolean =
        host.lowercase().trimEnd('.') in YOUTUBE_HOSTS

    fun isYouTubeUrl(url: String): Boolean = isYouTubeHost(AddressInput.hostOf(url))

    /**
     * Pure mirror of the script's pruning, over plain Map/List
     * structures so unit tests can cover it on the JVM: returns a
     * copy with every ad field removed at any depth (bounded, so a
     * pathological payload cannot recurse forever). Non-container
     * values pass through unchanged.
     */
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

    /**
     * The document-start script. Field names are injected from
     * [AD_FIELD_NAMES] so the Kotlin logic and the script cannot
     * drift apart.
     *
     * Cost control: JSON.parse is only pruned when the raw text
     * actually contains an ad field name; fetch/XHR are only
     * touched for YouTube's own /youtubei/ calls. The ad watcher
     * is a MutationObserver debounced to one check per 200 ms,
     * not a polling interval.
     */
    val SCRIPT: String by lazy {
        val keys = AD_FIELD_NAMES.joinToString(",") { "'$it':1" }
        val markers = AD_FIELD_NAMES.joinToString("||") { "s.indexOf('$it')>=0" }
        """
        (function(){
          if (window.__tovYtAdBlock) return;
          window.__tovYtAdBlock = true;
          var AD_KEYS = {$keys};
          function hasMarker(s){
            return typeof s === 'string' && ($markers);
          }
          function prune(v, depth){
            if (!v || typeof v !== 'object' || depth > $MAX_DEPTH) return v;
            if (Array.isArray(v)) {
              for (var i = 0; i < v.length; i++) prune(v[i], depth + 1);
              return v;
            }
            for (var k in v) {
              if (AD_KEYS[k]) delete v[k];
              else prune(v[k], depth + 1);
            }
            return v;
          }
          var origParse = JSON.parse;
          JSON.parse = function(text, reviver){
            var out = origParse.call(JSON, text, reviver);
            try { if (hasMarker(text)) prune(out, 0); } catch (e) {}
            return out;
          };
          try {
            var stored;
            Object.defineProperty(window, 'ytInitialPlayerResponse', {
              configurable: true, enumerable: true,
              get: function(){ return stored; },
              set: function(v){ try { prune(v, 0); } catch (e) {} stored = v; }
            });
          } catch (e) {}
          if (window.fetch) {
            var origFetch = window.fetch;
            window.fetch = function(input, init){
              var url = '';
              try { url = (typeof input === 'string') ? input : ((input && input.url) || ''); } catch (e) {}
              var p = origFetch.apply(this, arguments);
              if (url.indexOf('/youtubei/') < 0) return p;
              return p.then(function(resp){
                try {
                  return resp.clone().text().then(function(text){
                    if (!hasMarker(text)) return resp;
                    var data = origParse.call(JSON, text);
                    prune(data, 0);
                    return new Response(JSON.stringify(data), {
                      status: resp.status, statusText: resp.statusText, headers: resp.headers
                    });
                  }).catch(function(){ return resp; });
                } catch (e) { return resp; }
              });
            };
          }
          try {
            var XHR = XMLHttpRequest.prototype;
            var origOpen = XHR.open;
            var origSend = XHR.send;
            XHR.open = function(method, url){
              this.__tovUrl = url;
              return origOpen.apply(this, arguments);
            };
            XHR.send = function(){
              var xhr = this;
              if (xhr.__tovUrl && String(xhr.__tovUrl).indexOf('/youtubei/') >= 0) {
                xhr.addEventListener('readystatechange', function(){
                  if (xhr.readyState !== 4) return;
                  try {
                    var text = xhr.responseText;
                    if (!hasMarker(text)) return;
                    var data = origParse.call(JSON, text);
                    prune(data, 0);
                    var cleaned = JSON.stringify(data);
                    Object.defineProperty(xhr, 'responseText', {
                      configurable: true, get: function(){ return cleaned; }
                    });
                    Object.defineProperty(xhr, 'response', {
                      configurable: true, get: function(){ return cleaned; }
                    });
                  } catch (e) {}
                });
              }
              return origSend.apply(this, arguments);
            };
          } catch (e) {}
          var adState = { active: false, rate: 1, muted: false };
          function checkAd(){
            try {
              var player = document.getElementById('movie_player') ||
                document.querySelector('.html5-video-player');
              var video = document.querySelector('video');
              if (player && video) {
                var showing = player.classList && player.classList.contains('ad-showing');
                if (showing) {
                  var skip = document.querySelector(
                    '.ytp-skip-ad-button, .ytp-ad-skip-button');
                  if (skip) { skip.click(); return; }
                  if (!adState.active) {
                    adState.active = true;
                    adState.rate = video.playbackRate || 1;
                    adState.muted = video.muted;
                  }
                  video.muted = true;
                  if (isFinite(video.duration) && video.duration > 0) {
                    try { video.currentTime = video.duration; } catch (e) {}
                  }
                  video.playbackRate = 16;
                } else if (adState.active) {
                  adState.active = false;
                  video.playbackRate = adState.rate;
                  video.muted = adState.muted;
                }
              }
              var enf = document.querySelector('ytd-enforcement-message-view-model');
              if (enf) {
                enf.style.display = 'none';
                if (video && video.paused) {
                  var pr = video.play();
                  if (pr && pr.catch) pr.catch(function(){});
                }
              }
            } catch (e) {}
          }
          var debounce = null;
          function schedule(){
            if (debounce) return;
            debounce = setTimeout(function(){ debounce = null; checkAd(); }, 200);
          }
          function start(){
            try {
              var st = document.createElement('style');
              st.textContent =
                'ytd-enforcement-message-view-model{display:none!important}';
              (document.head || document.documentElement).appendChild(st);
            } catch (e) {}
            try {
              var mo = new MutationObserver(schedule);
              mo.observe(document.documentElement, {
                subtree: true, childList: true,
                attributes: true, attributeFilter: ['class']
              });
            } catch (e) {}
            document.addEventListener('playing', schedule, true);
            schedule();
          }
          if (document.documentElement) start();
          else document.addEventListener('DOMContentLoaded', start);
        })();
        """.trimIndent()
    }
}
