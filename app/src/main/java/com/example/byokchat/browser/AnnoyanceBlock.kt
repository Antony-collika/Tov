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
                // Generic rules must never hide the site's own
                // navigation structure (12/12/2026, nguonc.com
                // flicker): a bare nav/menu/header/drawer/overlay
                // selector with no notice keyword is dropped.
                if (!isStructuralSelector(selector)) generic += selector
            } else {
                for (d in domains.split(',')) {
                    val host = d.trim().lowercase()
                    if (host.isNotEmpty()) hosts.getOrPut(host) { LinkedHashSet() } += selector
                }
            }
        }
        return Rules(generic.toList(), hosts.mapValues { it.value.toList() })
    }

    private val NOTICE_KEYWORDS = listOf(
        "cookie", "consent", "gdpr", "newsletter", "signup", "sign-up",
        "promo", "subscribe", "social", "share", "app-install", "lgpd",
        "privacy", "ccpa", "cnil", "rodo", "policy",
    )
    private val STRUCTURAL = Regex(
        "^([a-z]+)?[.#]([a-z0-9]+[-_])?(nav|navigation|navbar|menu|header|drawer|sidebar|" +
            "overlay|modal|popup|banner|backdrop|offcanvas)([-_].*)?$",
    )

    // Navigation words: a generic selector naming one of these
    // anywhere (compound selectors included, e.g. .drawer.active,
    // body .mobile-menu) can hide the site's own drawer/menu.
    // Overlay/modal/popup/banner stay out of this wider net: they
    // are the notice containers themselves, and the bare-selector
    // rule above already covers their structural forms.
    private val NAV_WORDS = setOf(
        "nav", "navigation", "navbar", "menu", "header", "drawer",
        "sidebar", "offcanvas", "sidenav",
    )
    private val CLASS_OR_ID = Regex("[.#]([a-zA-Z0-9_-]+)")

    /**
     * True for a generic selector naming page structure (nav, menu,
     * header, drawer, sidebar, overlay...) without any notice
     * keyword. Such rules can hide a site's own navigation and
     * fight its menu script; notice rules (cookie banner, GDPR
     * modal...) are kept. Host-scoped rules are not filtered: they
     * were written for that site.
     *
     * The nguonc.com drawer stayed broken after the bare-selector
     * filter (12/12/2026): compound selectors naming navigation
     * (.drawer.active and friends) slipped through, so any
     * class/id token carrying a navigation word now drops the
     * generic rule. The cost is ~134 generic rules, mostly
     * social widgets in sidebars; navigation safety wins.
     */
    fun isStructuralSelector(selector: String): Boolean {
        val low = selector.lowercase().trim()
        if (NOTICE_KEYWORDS.any { it in low }) return false
        if (low in setOf("nav", "header", "aside", "footer")) return true
        if (STRUCTURAL.matches(low)) return true
        return CLASS_OR_ID.findAll(selector).any { m ->
            m.groupValues[1].lowercase().split('-', '_').any { it in NAV_WORDS }
        }
    }

    /**
     * Selector for a navigation panel in its open state (drawer /
     * menu / sidebar carrying .active/.open/... or a direct panel
     * child of such an element, e.g. nguonc.com
     * nav.nc-mobile-drawer > ul.nc-mobile-drawer__panel). Notice
     * containers are excluded. Used by [NavSafeguard] — NOT as a
     * CSS display rule: the old `display:revert!important`
     * safeguard overrode the site's own `display:flex` on the open
     * panel and broke its layout (proven 13/12/2026).
     */
    val NAV_OPEN_SELECTOR: String = run {
        val bases = listOf(
            "nav", "aside", "[role=\"navigation\"]",
            "[class*=\"drawer\" i]", "[id*=\"drawer\" i]",
            "[class*=\"offcanvas\" i]", "[class*=\"sidenav\" i]",
            "[class*=\"side-nav\" i]", "[class*=\"mobile-menu\" i]",
            "[class*=\"nav-menu\" i]", "[class*=\"menu-panel\" i]",
            "[class*=\"sidebar\" i]", "[class*=\"menu\" i]",
            "[id*=\"menu\" i]", "[class*=\"nav\" i]", "[id*=\"nav\" i]",
        )
        val openStates = listOf(
            ".active", ".open", ".show", ".visible", ".is-open", ".menu-open",
            "[aria-hidden=\"false\"]",
        )
        val excluded = listOf("cookie", "consent", "newsletter", "social", "share")
            .joinToString("") { ":not([class*=\"$it\" i])" }
        val panelChildren = listOf(">ul", ">div", ">aside", ">nav")
        bases.flatMap { base ->
            openStates.flatMap { state ->
                listOf("$base$state$excluded") +
                    panelChildren.map { child -> "$base$state$child$excluded" }
            }
        }.joinToString(",")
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
        val full = h
        while (true) {
            rules.hostSelectors[h]?.let { out += it }
            if (!h.contains('.')) break
            h = h.substringAfter('.')
        }
        // EasyList wildcard hosts (filecrypt.*, www.google.*): the
        // star stands for any top-level domain. Accept the prefix
        // plus one or two trailing labels (co.uk style suffixes),
        // on the host itself or a subdomain of it.
        for ((ruleHost, selectors) in rules.hostSelectors) {
            if (!ruleHost.endsWith(".*")) continue
            val prefix = ruleHost.dropLast(2)
            val labels = full.split('.')
            val prefixLabels = prefix.split('.')
            val direct = labels.size in (prefixLabels.size + 1)..(prefixLabels.size + 2) &&
                labels.take(prefixLabels.size) == prefixLabels
            val subdomain = full.contains(".$prefix.")
            if (direct || subdomain) out += selectors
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
                if(${CloudflareChallenge.JS_CHECK})return;
                if(document.getElementById('tov-annoyance-host'))return;
                var s=document.createElement('style');
                s.id='tov-annoyance-host';
                s.textContent=${jsString(css)};
                (document.head||document.documentElement).appendChild(s);
                ${ScrollRestore.JS}
                ${NavSafeguard.JS}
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
          function hiddenNotice(){
            // Only unlock when a notice we hid plausibly caused the
            // lock. A site drawer/menu locks scroll itself; fighting
            // that lock makes its overlay flicker (nguonc.com).
            var els=document.querySelectorAll(
              '[id*="cookie" i],[class*="cookie" i],[id*="consent" i],' +
              '[class*="consent" i],[class*="gdpr" i],[class*="newsletter" i]');
            for(var i=0;i<els.length;i++){
              if(getComputedStyle(els[i]).display==='none')return true;
            }
            return false;
          }
          function restore(){
            try{
              if(window.__tovScrollRestoreDone)return;
              if(!locked(document.documentElement)&&!locked(document.body))return;
              if(!hiddenNotice())return;
              if(visibleOverlay())return;
              if(document.querySelector('dialog[open]'))return;
              if(document.getElementById('tov-scroll-restore'))return;
              var s=document.createElement('style');
              s.id='tov-scroll-restore';
              s.textContent='html,body{overflow:visible!important}';
              (document.head||document.documentElement).appendChild(s);
              window.__tovScrollRestoreDone=true;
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

/**
 * Open-navigation safeguard, JS instead of CSS (13/12/2026): if one
 * of OUR hide rules made an open drawer/menu panel display:none,
 * restore the exact display the site itself computes (flex, block,
 * grid...) by briefly disabling our own style elements and reading
 * the computed value. A CSS `display:revert` cannot do that — it
 * clobbered the nguonc panel's display:flex. Panels the site
 * itself keeps hidden stay hidden; when the open state goes away
 * our inline restore is removed again.
 */
object NavSafeguard {
    val JS: String = """
        (function(){
          if(window.__tovNavSafeguard)return;
          window.__tovNavSafeguard=true;
          var SEL=${AnnoyanceBlock.jsString(AnnoyanceBlock.NAV_OPEN_SELECTOR)};
          var ours=['tov-cosmetic','tov-annoyance-host'];
          function siteDisplay(el){
            var sheets=[];
            for(var i=0;i<ours.length;i++){
              var s=document.getElementById(ours[i]);
              if(s&&s.sheet&&!s.sheet.disabled){s.sheet.disabled=true;sheets.push(s);}
            }
            var d='';
            try{d=getComputedStyle(el).display;}catch(e){}
            for(var j=0;j<sheets.length;j++)sheets[j].sheet.disabled=false;
            return d;
          }
          function fix(){
            try{
              var els=document.querySelectorAll(SEL);
              var open=new Set();
              for(var i=0;i<els.length;i++){
                var el=els[i];open.add(el);
                if(getComputedStyle(el).display!=='none')continue;
                var d=siteDisplay(el);
                if(d&&d!=='none'){
                  el.style.setProperty('display',d,'important');
                  el.setAttribute('data-tov-nav-restore','1');
                }
              }
              var restored=document.querySelectorAll('[data-tov-nav-restore]');
              for(var k=0;k<restored.length;k++){
                if(!open.has(restored[k])){
                  restored[k].style.removeProperty('display');
                  restored[k].removeAttribute('data-tov-nav-restore');
                }
              }
            }catch(e){}
          }
          var queued=false;
          function queue(){
            if(queued)return;queued=true;
            requestAnimationFrame(function(){queued=false;fix();});
          }
          try{
            new MutationObserver(queue).observe(document.documentElement,{
              subtree:true,attributes:true,attributeFilter:['class','aria-hidden']
            });
          }catch(e){}
          if(document.readyState==='loading'){
            document.addEventListener('DOMContentLoaded',queue);
          }
          queue();setTimeout(queue,800);
        })();
    """.trimIndent()
}
