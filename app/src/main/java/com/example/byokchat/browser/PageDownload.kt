package com.example.byokchat.browser

object PageDownload {

    const val DEADLINE_MS = 30L * 60L * 1000L

    const val FIRST_RESPONSE_MS = 3_000L

    const val STANDARD_FIRST_BYTE_MS = 8_000L

    const val PAGE_FIRST_MAX_BYTES = 10L * 1024L * 1024L

    const val INACTIVITY_MS = 60_000L

    enum class Route { SYSTEM_MANAGER, HTTP, PAGE }

    fun likelyPageGenerated(
        contentDisposition: String,
        contentLength: Long,
    ): Boolean {
        val attachment = contentDisposition.substringBefore(';')
            .trim().equals("attachment", ignoreCase = true)
        return attachment &&
            (contentLength < 0L || contentLength <= PAGE_FIRST_MAX_BYTES)
    }

    fun standardFirstByteTimedOut(
        startedMs: Long,
        nowMs: Long,
        downloadedBytes: Long,
    ): Boolean = downloadedBytes == 0L &&
        nowMs - startedMs >= STANDARD_FIRST_BYTE_MS

    fun routeOrder(
        userInitiated: Boolean,
        pageAvailable: Boolean,
        systemManagerAvailable: Boolean,
        pageFirst: Boolean = false,
    ): List<Route> {
        val standard =
            if (systemManagerAvailable) Route.SYSTEM_MANAGER else Route.HTTP
        val afterSystem =
            if (systemManagerAvailable) listOf(Route.HTTP) else emptyList()
        return when {
            userInitiated && pageAvailable && pageFirst ->
                listOf(Route.PAGE, standard) + afterSystem
            userInitiated && pageAvailable ->
                listOf(standard, Route.PAGE) + afterSystem
            userInitiated -> listOf(standard) + afterSystem
            pageAvailable -> listOf(Route.PAGE, Route.HTTP)
            else -> listOf(standard)
        }.distinct()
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
