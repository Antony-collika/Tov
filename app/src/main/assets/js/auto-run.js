
(function () {
  try {
    if (window.top !== window.self) return "skipped:frame";
    var host = location.hostname.toLowerCase();
    if (!host) return "skipped:no-host";
    var bare = host.replace(/^www\./, "");
    var allSites = ${allSites};
    var includeSubdomains = ${includeSubdomains};
    var sites = [${sites}];
    var inScope = allSites || sites.some(function (s) {
      return bare === s ||
        (includeSubdomains && bare.endsWith("." + s));
    });
    if (!inScope) return "skipped:scope";
    if (allSites) {
      var allowed = [${allowed}];
      for (var i = 0; i < allowed.length; i++) {
        var a = allowed[i];
        if (a.charAt(0) === "!") {
          var blockedHost = a.slice(1);
          if (bare === blockedHost || bare.endsWith("." + blockedHost)) break;
        }
        if (bare === a || bare.endsWith("." + a)) {
          return "skipped:allowlisted";
        }
      }
      var neverBlock = [${neverBlock}];
      for (var j = 0; j < neverBlock.length; j++) {
        if (host === neverBlock[j] || host.endsWith("." + neverBlock[j])) {
          return "skipped:protected";
        }
      }
    }
    if (${cloudflareCheck}) return "skipped:cloudflare";
    var page = location.href.split("#")[0];
    var runKey = ${guardRunIdPrefix} + page;
    window.__tovAutoRunDone = window.__tovAutoRunDone || {};
    if (window.__tovAutoRunDone[runKey]) return "skipped:already-ran";
    var token = ${token};
    var scriptId = ${scriptId};
    var trigger = ${trigger};
    function report(outcome, error) {
      var payload = JSON.stringify({
        token: token, id: scriptId, outcome: outcome,
        error: String(error || "").slice(0, 200), trigger: trigger
      });
      var tries = 0;
      function attempt() {
        try {
          var bridge = window.tovAutoRun;
          if (bridge) { bridge.postMessage(payload); return; }
        } catch (e) {}
        if (++tries < 20) {
          (window.__tovOrigSetTimeout || setTimeout)(attempt, 100);
        }
      }
      attempt();
    }
    function messageOf(e) {
      return (e && e.message) ? String(e.message) : String(e);
    }
    if (${scopeLevel} === "CURRENT_PAGE" &&
        !window.__tovAutoRunObserverPatched &&
        typeof window.MutationObserver === "function") {
      window.__tovAutoRunObserverPatched = true;
      window.__tovAutoRunObservers = window.__tovAutoRunObservers || {};
      var OrigMutationObserver = window.MutationObserver;
      window.MutationObserver = function (callback) {
        var observer = new OrigMutationObserver(callback);
        var owner = window.__tovAutoRunOwner || window.__tovScopeOwner;
        if (owner) {
          var list = window.__tovAutoRunObservers[owner] ||
            (window.__tovAutoRunObservers[owner] = []);
          list.push(observer);
        }
        return observer;
      };
      window.MutationObserver.prototype = OrigMutationObserver.prototype;
    }
    window.__tovPendingGuardRunId = runKey;
    ${scopeGuard}
    ${sensitiveFunction}
    function lockedValue(el) {
      return el.isContentEditable ? (el.innerText || el.textContent || "") :
        (el.value == null ? "" : String(el.value));
    }
    function lockedHash(text) {
      var h = 2166136261;
      for (var i = 0; i < text.length; i++) {
        h ^= text.charCodeAt(i); h = Math.imul(h, 16777619);
      }
      return String(h >>> 0);
    }
    function lockedFields() {
      var out = [];
      var all = document.querySelectorAll(
        "input,textarea,select,[contenteditable]");
      for (var i = 0; i < all.length; i++) {
        try { if (__tovSensitive(all[i]) !== null) out.push(all[i]); }
        catch (e) {}
      }
      return out;
    }
    function lockedEntry(el) {
      var v = lockedValue(el);
      return {
        tag: (el.tagName || "").toLowerCase(),
        type: (el.getAttribute("type") || "").toLowerCase(),
        name: el.getAttribute("name") || "", id: el.id || "",
        ac: (el.getAttribute("autocomplete") || "").toLowerCase(),
        hash: lockedHash(v + "\u0000" + (!!el.checked)), len: v.length
      };
    }
    var lockedBefore = lockedFields().map(lockedEntry);
    function checkLocked() {
      var now = lockedFields();
      var changed = 0;
      for (var i = 0; i < now.length; i++) {
        var entry = lockedEntry(now[i]);
        var old = null;
        for (var j = 0; j < lockedBefore.length; j++) {
          var b = lockedBefore[j];
          if (b.tag === entry.tag && b.type === entry.type &&
              b.name === entry.name && b.id === entry.id &&
              b.ac === entry.ac) { old = b; break; }
        }
        if ((!old && entry.len > 0) || (old && old.hash !== entry.hash)) {
          try {
            if (now[i].isContentEditable) now[i].textContent = "";
            else {
              var win = now[i].ownerDocument.defaultView;
              var proto = now[i].tagName === "TEXTAREA" ?
                win.HTMLTextAreaElement.prototype :
                now[i].tagName === "SELECT" ?
                win.HTMLSelectElement.prototype :
                win.HTMLInputElement.prototype;
              Object.getOwnPropertyDescriptor(proto, "value")
                .set.call(now[i], "");
              if (now[i].type === "checkbox" ||
                  now[i].type === "radio") now[i].checked = false;
            }
            now[i].dispatchEvent(new Event("input", {bubbles: true}));
            now[i].dispatchEvent(new Event("change", {bubbles: true}));
          } catch (e) {}
          changed++;
        }
      }
      if (changed > 0) report("locked_changed", String(changed));
      return changed;
    }
    var result;
    window.__tovAutoRunOwner = runKey;
    window.__tovAutoRunDone[runKey] = true;
    report("entered", "");
    try {
      result = (${wrappedCode});
    } catch (e) {
      seal();
      checkLocked();
      report("error", messageOf(e));
      return "run:error";
    }
    seal();
    function seal() {
      window.__tovAutoRunOwner = null;
      if (window.__tovScopeOwner === runKey) {
        window.__tovScopeOwner = null;
      }
      var guard = (window.__tovScopeGuards || {})[runKey];
      if (guard) guard.sealed = true;
    }
    if (result && typeof result.then === "function") {
      result.then(function () { checkLocked(); report("finished", ""); },
        function (e) { checkLocked(); report("error", messageOf(e)); });
      return "run:entered";
    }
    checkLocked();
    report("finished", "");
    return "run:finished";
  } catch (e) {
    return "error:" + ((e && e.message) ? String(e.message) : String(e));
  }
})()
