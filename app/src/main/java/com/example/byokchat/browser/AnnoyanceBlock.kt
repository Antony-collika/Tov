package com.example.byokchat.browser

import android.content.Context

/**
 * Brave-style cookie / pop-up notice hiding (Duy, 12/12/2026):
 * hide consent banners, newsletter pop-ups, app-install banners
 * and known ad-network overlays by rule list — never click
 * accept or reject for the user, never change consent state.
 * Login, age-check, paywall and permission dialogs are not
 * touched; an overlay that matches no rule is only reported in
 * the snapshot state line for the agent to judge by screenshot.
 *
 * Rules ship as an asset (assets/annoyance_rules.txt, extracted
 * 2026-12-12 from Fanboy's Annoyance List incl. the EasyList
 * Cookie List; see the file header). Generic rules (##selector)
 * ride in the document-start cosmetic script; host rules
 * (host##selector) stay scoped to their hosts and are applied
 * from the parsed asset for the page's own host only, so the
 * per-page script never carries the whole list. The list does
 * not auto-update yet; replacing the file updates it.
 */
object AnnoyanceBlock {

    const val ASSET_NAME = "annoyance_rules.txt"

    data class Rules(
        val genericSelectors: List<String> = emptyList(),
        val hostSelectors: Map<String, List<String>> = emptyMap(),
    ) {
        val ruleCount: Int get() = genericSelectors.size + hostSelectors.values.sumOf { it.size }
    }

    @Volatile
    private var cached: Rules? = null

    /** The bundled rules, loaded once from assets. */
    fun rules(context: Context): Rules {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val loaded = runCatching {
                context.applicationContext.assets.open(ASSET_NAME)
                    .bufferedReader().useLines { lines -> parseRules(lines) }
            }.getOrDefault(Rules())
            cached = loaded
            return loaded
        }
    }

    /**
     * One rule per line: ##selector (generic) or
     * host[,host]##selector (those hosts only). Blank lines and
     * # comments are skipped. Pure for unit tests.
     */
    fun parseRules(lines: Sequence<String>): Rules {
        val generic = LinkedHashSet<String>()
        val hosts = HashMap<String, LinkedHashSet<String>>()
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty() || (line.startsWith("#") && !line.startsWith("##"))) continue
            val sep = line.indexOf("##")
            if (sep < 0) continue
            val selector = line.substring(sep + 2).trim()
            if (selector.isEmpty()) continue
            val domains = line.substring(0, sep)
            if (domains.isEmpty()) {
                generic += selector
            } else {
                for (d in domains.split(',')) {
                    val host = d.trim().lowercase()
                    if (host.isNotEmpty()) hosts.getOrPut(host) { LinkedHashSet() } += selector
                }
            }
        }
        return Rules(generic.toList(), hosts.mapValues { it.value.toList() })
    }

    /**
     * Selectors scoped to [host]: rules for the host itself and
     * for any parent domain of it (a rule for example.com also
     * covers www.example.com, as in the source lists).
     */
    fun selectorsForHost(rules: Rules, host: String): List<String> {
        var h = host.lowercase().trimEnd('.')
        if (h.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        while (true) {
            rules.hostSelectors[h]?.let { out += it }
            if (!h.contains('.')) break
            h = h.substringAfter('.')
        }
        return out.toList()
    }

    /**
     * Small script applying [selectors] (the current host's own
     * rules) plus scroll restore. Evaluated at page start/finish;
     * the style element id makes repeat runs harmless.
     */
    fun hostScript(selectors: List<String>): String {
        if (selectors.isEmpty()) return ""
        val css = cssRules(selectors)
        return """
            (function(){
              try{
                if(document.getElementById('tov-annoyance-host'))return;
                var s=document.createElement('style');
                s.id='tov-annoyance-host';
                s.textContent=${jsString(css)};
                (document.head||document.documentElement).appendChild(s);
                ${ScrollRestore.JS}
              }catch(e){}
            })();
        """.trimIndent()
    }

    /**
     * Hide rules in chunks: one selector a WebView cannot parse
     * invalidates only its own chunk, never the whole list.
     */
    fun cssRules(selectors: List<String>): String =
        selectors.chunked(250).joinToString("") {
            it.joinToString(",") + "{display:none!important}"
        }

    /** A JS double-quoted string literal for [value]. */
    fun jsString(value: String): String = buildString {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '<' -> append("\\u003c")
                else -> append(c)
            }
        }
        append('"')
    }
}

/**
 * Conservative scroll restore (Brave-style): a hidden consent or
 * pop-up overlay often leaves body/html scroll-locked
 * (overflow:hidden). Unlock only when the page is locked AND no
 * visible overlay/dialog that could legitimately lock scroll
 * remains — a real login/payment dialog keeps its lock. Never
 * clicks anything.
 */
object ScrollRestore {

    val JS: String = """
        (function(){
          function locked(el){
            if(!el)return false;
            var o=getComputedStyle(el).overflowY;
            return o==='hidden'||o==='clip';
          }
          function visibleOverlay(){
            var vw=window.innerWidth,vh=window.innerHeight;
            if(!vw||!vh)return true;
            // Sample the viewport: a scroll-locking overlay is the
            // topmost element across most of it. Cheaper and more
            // truthful than scanning every node.
            var hits=0,total=0;
            for(var gx=1;gx<=3;gx++)for(var gy=1;gy<=3;gy++){
              total++;
              var el=document.elementFromPoint(vw*gx/4,vh*gy/4);
              var n=el,hops=0;
              while(n&&n!==document.body&&n!==document.documentElement&&hops<8){
                var cs=getComputedStyle(n);
                if(cs.position==='fixed'||cs.position==='absolute'){
                  var r=n.getBoundingClientRect();
                  if(r.width>=vw*0.6&&r.height>=vh*0.5){hits++;break;}
                }
                n=n.parentElement;hops++;
              }
            }
            return hits>=5;
          }
          function restore(){
            try{
              if(!locked(document.documentElement)&&!locked(document.body))return;
              if(visibleOverlay())return;
              if(document.querySelector('dialog[open]'))return;
              if(document.getElementById('tov-scroll-restore'))return;
              var s=document.createElement('style');
              s.id='tov-scroll-restore';
              s.textContent='html,body{overflow:visible!important}';
              (document.head||document.documentElement).appendChild(s);
            }catch(e){}
          }
          if(document.readyState==='loading'){
            document.addEventListener('DOMContentLoaded',function(){setTimeout(restore,300);});
          }
          setTimeout(restore,800);
          setTimeout(restore,2500);
        })();
    """.trimIndent()
}
