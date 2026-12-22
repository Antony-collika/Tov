package com.example.byokchat.browser

/**
 * Download in the page context (22/12/2026). A download the
 * user starts themselves goes the standard browser route
 * first (system DownloadManager for device Downloads, direct
 * HTTP with the page cookies for a chosen folder / incognito)
 * and only falls back to the page fetch when that route fails
 * before any byte arrives; an agent download keeps the page
 * fetch first, because the page context is its session. In
 * the page fetch, the request is made by the page itself, so it
 * carries the browser's own connection, cookies and headers;
 * re-requesting the file outside the WebView with a separate
 * HTTP client is recognisable to sites and gets blocked or
 * stalled. The body streams back over Android's recommended
 * WebView bridge (WebViewCompat.addWebMessageListener): the
 * page pushes each block and waits for the app's ack before
 * reading more, so there is no polling round-trip per block
 * and no unbounded queue. Polling remains only as a fallback
 * for WebViews without the message-listener bridge. The
 * separate HTTP client remains only as a fallback when the
 * page cannot fetch the file at all (cross-origin without
 * CORS, page gone); cross-origin device-Downloads files go
 * through the system DownloadManager instead (see session).
 */
object PageDownload {

    /** Overall cap for one download, both transports combined. */
    const val DEADLINE_MS = 30L * 60L * 1000L

    /** No response at all from the page fetch within this: fall back. */
    const val FIRST_RESPONSE_MS = 3_000L

    /** No new chunk for this long mid-download: fail with cause. */
    const val INACTIVITY_MS = 60_000L

    /**
     * Page fetch only wins same-origin: a cross-origin fetch is
     * blocked by CORS after the server has done the work, so
     * waiting for it to fail (then re-requesting) turned a 1-2s
     * download into a minute. Cross-origin goes straight to the
     * HTTP client with the page cookies.
     */
    /** One way a file can travel; see [routeOrder]. */
    enum class Route { SYSTEM_MANAGER, HTTP, PAGE }

    /**
     * Transport order for one http(s) download. The user's own
     * download takes the standard route first — the route
     * Chrome uses, which starts at once — with the page fetch
     * only as a before-any-byte fallback. The agent's download
     * keeps the page fetch first (its page context), then HTTP.
     */
    fun routeOrder(
        userInitiated: Boolean,
        pageAvailable: Boolean,
        systemManagerAvailable: Boolean,
    ): List<Route> {
        val standard =
            if (systemManagerAvailable) Route.SYSTEM_MANAGER else Route.HTTP
        return when {
            userInitiated ->
                listOf(standard) +
                    if (pageAvailable) listOf(Route.PAGE) else emptyList()
            pageAvailable -> listOf(Route.PAGE, Route.HTTP)
            else -> listOf(standard)
        }
    }

    fun sameOrigin(pageUrl: String, downloadUrl: String): Boolean {
        fun origin(u: String): Triple<String, String, Int>? {
            val uri = runCatching { java.net.URI(u) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase() ?: return null
            val port = if (uri.port >= 0) uri.port
                else if (scheme == "https") 443 else 80
            return Triple(scheme, host, port)
        }
        val a = origin(pageUrl) ?: return false
        return a == origin(downloadUrl)
    }

    fun startJs(key: String, url: String): String =
        "(function(){" +
            "var state={state:'connecting',status:0,total:-1,type:''," +
            "disposition:'',queue:[],done:false,error:''," +
            "cancelled:false,reader:null};" +
            "window[${jsString(key)}]=state;" +
            "function b64(bytes){var bin='';var step=32768;" +
            "for(var i=0;i<bytes.length;i+=step){" +
            "bin+=String.fromCharCode.apply(null," +
            "bytes.subarray(i,Math.min(i+step,bytes.length)));}" +
            "return btoa(bin);}" +
            "fetch(${jsString(url)},{credentials:'include'," +
            "redirect:'follow'}).then(async function(r){" +
            "state.status=r.status;" +
            "state.total=parseInt(r.headers.get('content-length')||'-1',10);" +
            "state.type=r.headers.get('content-type')||'';" +
            "state.disposition=r.headers.get('content-disposition')||'';" +
            "if(!r.ok){state.state='error';" +
            "state.error='The site answered HTTP '+r.status+' for the download.';" +
            "state.done=true;return;}" +
            "state.state='downloading';" +
            "if(!r.body||!r.body.getReader){" +
            "var buf=new Uint8Array(await r.arrayBuffer());" +
            "for(var off=0;off<buf.length;off+=196608){" +
            "state.queue.push(b64(buf.subarray(off," +
            "Math.min(off+196608,buf.length))));}" +
            "state.done=true;return;}" +
            "var reader=r.body.getReader();state.reader=reader;" +
            // Coalesce the reader's many small pieces into full
            // 192KB blocks before queueing: queueing every tiny
            // piece and polling one per round-trip throttled a
            // few-tens-of-KB file to about a minute. Blocks are
            // a multiple of 3 bytes, so the app can join and
            // decode a whole poll at once.
            "var pending=new Uint8Array(0);" +
            "while(true){" +
            "if(state.cancelled){try{await reader.cancel();}catch(e){}break;}" +
            "var part=await reader.read();" +
            "if(part.done)break;" +
            "var merged=new Uint8Array(pending.length+part.value.length);" +
            "merged.set(pending);merged.set(part.value,pending.length);" +
            "pending=merged;" +
            "while(pending.length>=196608){" +
            "state.queue.push(b64(pending.subarray(0,196608)));" +
            "pending=pending.slice(196608);}" +
            "while(state.queue.length>6&&!state.cancelled){" +
            "await new Promise(function(res){setTimeout(res,20);});}" +
            "}" +
            "if(pending.length&&!state.cancelled)" +
            "state.queue.push(b64(pending));" +
            "state.done=true;" +
            "}).catch(function(e){" +
            "state.state='error';" +
            "state.error=String(e&&e.message||e||'fetch failed');" +
            "state.done=true;});" +
            "return 'started'})()"


    /**
     * Push transport over the tovDownload web-message bridge.
     * [token] is a per-download secret only this script knows;
     * the app ignores bridge messages without it. Each chunk
     * waits for an ack ("ack:<token>:<seq>") so the page never
     * runs ahead of the file writer.
     */
    fun pushStartJs(token: String, url: String): String =
        "(function(){" +
            "if(!window.tovDownload||!window.tovDownload.postMessage)" +
            "return 'no-bridge';" +
            "var token=${jsString(token)};" +
            "var state={cancelled:false,reader:null,seq:0};" +
            "window.__tovDownloads=window.__tovDownloads||{};" +
            "window.__tovDownloads[token]=state;" +
            "window.__tovDownloadAcks=window.__tovDownloadAcks||{};" +
            "window.tovDownload.onmessage=function(e){" +
            "var parts=String(e.data||'').split(':');" +
            "if(parts[0]==='ack'){" +
            "var resolve=window.__tovDownloadAcks[parts[1]+':'+parts[2]];" +
            "if(resolve){delete window.__tovDownloadAcks[parts[1]+':'+parts[2]];" +
            "resolve();}}};" +
            "function send(obj){obj.token=token;" +
            "window.tovDownload.postMessage(JSON.stringify(obj));}" +
            "function b64(bytes){var bin='';var step=32768;" +
            "for(var i=0;i<bytes.length;i+=step){" +
            "bin+=String.fromCharCode.apply(null," +
            "bytes.subarray(i,Math.min(i+step,bytes.length)));}" +
            "return btoa(bin);}" +
            "async function sendChunk(bytes){" +
            "var seq=state.seq++;" +
            "var ack=new Promise(function(res){" +
            "window.__tovDownloadAcks[token+':'+seq]=res;" +
            "setTimeout(res,30000);});" +
            "send({kind:'chunk',seq:seq,chunk:b64(bytes)});" +
            "await ack;}" +
            "fetch(${jsString(url)},{credentials:'include'," +
            "redirect:'follow'}).then(async function(r){" +
            "if(!r.ok){send({kind:'error',status:r.status," +
            "error:'The site answered HTTP '+r.status+' for the download.'});" +
            "return;}" +
            "send({kind:'headers',status:r.status," +
            "total:parseInt(r.headers.get('content-length')||'-1',10)," +
            "type:r.headers.get('content-type')||''," +
            "disposition:r.headers.get('content-disposition')||''});" +
            "if(!r.body||!r.body.getReader){" +
            "var buf=new Uint8Array(await r.arrayBuffer());" +
            "for(var off=0;off<buf.length&&!state.cancelled;off+=196608){" +
            "await sendChunk(buf.subarray(off," +
            "Math.min(off+196608,buf.length)));}" +
            "if(!state.cancelled)send({kind:'done'});return;}" +
            "var reader=r.body.getReader();state.reader=reader;" +
            "var pending=new Uint8Array(0);" +
            "while(true){" +
            "if(state.cancelled){try{await reader.cancel();}catch(e){}break;}" +
            "var part=await reader.read();" +
            "if(part.done)break;" +
            "var merged=new Uint8Array(pending.length+part.value.length);" +
            "merged.set(pending);merged.set(part.value,pending.length);" +
            "pending=merged;" +
            "while(pending.length>=196608&&!state.cancelled){" +
            "await sendChunk(pending.subarray(0,196608));" +
            "pending=pending.slice(196608);}}" +
            "if(pending.length&&!state.cancelled)" +
            "await sendChunk(pending);" +
            "if(!state.cancelled)send({kind:'done'});" +
            "}).catch(function(e){" +
            "send({kind:'error'," +
            "error:String(e&&e.message||e||'fetch failed')});});" +
            "return 'started'})()"

    fun pushCancelJs(token: String): String =
        "(function(){var all=window.__tovDownloads||{};" +
            "var s=all[${jsString(token)}];" +
            "if(s){s.cancelled=true;" +
            "if(s.reader){try{s.reader.cancel();}catch(e){}}" +
            "delete all[${jsString(token)}];}" +
            "return ''})()"

    /** Poll fallback: metadata plus every queued block, drained at once. */
    fun pollJs(key: String): String =
        "(function(){var s=window[${jsString(key)}];" +
            "if(!s)return JSON.stringify({state:'missing'});" +
            "return JSON.stringify({state:s.state,status:s.status," +
            "total:s.total,type:s.type,disposition:s.disposition," +
            "error:s.error,done:s.done," +
            "chunk:s.queue.splice(0,s.queue.length).join('')});})()"

    fun cancelJs(key: String): String =
        "(function(){var s=window[${jsString(key)}];" +
            "if(s){s.cancelled=true;" +
            "if(s.reader){try{s.reader.cancel();}catch(e){}}}" +
            "return ''})()"

    fun cleanupJs(key: String): String =
        "(function(){delete window[${jsString(key)}];return ''})()"
}
