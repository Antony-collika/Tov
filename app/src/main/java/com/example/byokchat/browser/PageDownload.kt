package com.example.byokchat.browser

/**
 * Download in the page context, the way a real browser does it
 * (22/12/2026). The request is made by the page itself, so it
 * carries the browser's own connection, cookies and headers;
 * re-requesting the file outside the WebView with a separate
 * HTTP client is recognisable to sites and gets blocked or
 * stalled. The body is streamed through a bounded queue of
 * base64 chunks that the app polls and writes as they arrive,
 * so a large file never sits whole in memory. The separate
 * HTTP client remains only as a fallback when the page cannot
 * fetch the file at all (cross-origin without CORS, page gone).
 */
object PageDownload {

    /** Overall cap for one download, both transports combined. */
    const val DEADLINE_MS = 30L * 60L * 1000L

    /** No response at all from the page fetch within this: fall back. */
    const val FIRST_RESPONSE_MS = 45_000L

    /** No new chunk for this long mid-download: fail with cause. */
    const val INACTIVITY_MS = 60_000L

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
            "while(true){" +
            "if(state.cancelled){try{await reader.cancel();}catch(e){}break;}" +
            "var part=await reader.read();" +
            "if(part.done)break;" +
            "var value=part.value;" +
            "for(var off=0;off<value.length;off+=196608){" +
            "state.queue.push(b64(value.subarray(off," +
            "Math.min(off+196608,value.length))));}" +
            "while(state.queue.length>6&&!state.cancelled){" +
            "await new Promise(function(res){setTimeout(res,50);});}" +
            "}" +
            "state.done=true;" +
            "}).catch(function(e){" +
            "state.state='error';" +
            "state.error=String(e&&e.message||e||'fetch failed');" +
            "state.done=true;});" +
            "return 'started'})()"

    /** Poll: metadata plus at most one queued chunk (shifted out). */
    fun pollJs(key: String): String =
        "(function(){var s=window[${jsString(key)}];" +
            "if(!s)return JSON.stringify({state:'missing'});" +
            "return JSON.stringify({state:s.state,status:s.status," +
            "total:s.total,type:s.type,disposition:s.disposition," +
            "error:s.error,done:s.done," +
            "chunk:s.queue.length?s.queue.shift():''});})()"

    fun cancelJs(key: String): String =
        "(function(){var s=window[${jsString(key)}];" +
            "if(s){s.cancelled=true;" +
            "if(s.reader){try{s.reader.cancel();}catch(e){}}}" +
            "return ''})()"

    fun cleanupJs(key: String): String =
        "(function(){delete window[${jsString(key)}];return ''})()"
}
