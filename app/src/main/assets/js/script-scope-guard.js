
(function () {
  var runId = ${runIdJs};
  var level = ${level};
  var startPage = ${startPageJs};
  window.__tovScopeGuards = window.__tovScopeGuards || {};
  if (!window.__tovScopeWrapped) {
    window.__tovScopeWrapped = true;
    window.__tovScopeOwner = null;
    var origTimeout = window.setTimeout;
    var origInterval = window.setInterval;
    window.__tovOrigClearTimeout = window.clearTimeout;
    window.__tovOrigClearInterval = window.clearInterval;
    function owner() {
      if (window.__tovScopeOwner) return window.__tovScopeOwner;
      var ids = Object.keys(window.__tovScopeGuards);
      for (var i = ids.length - 1; i >= 0; i--) {
        if (!window.__tovScopeGuards[ids[i]].sealed) return ids[i];
      }
      return null;
    }
    function wrap(orig) {
      return function (fn, ms) {
        var rest = Array.prototype.slice.call(arguments, 2);
        var id;
        if (typeof fn === "function") {
          var mine = owner();
          var wrapped = function () {
            var prev = window.__tovScopeOwner;
            window.__tovScopeOwner = mine;
            try { return fn.apply(this, arguments); }
            finally { window.__tovScopeOwner = prev; }
          };
          id = orig.apply(window, [wrapped, ms].concat(rest));
        } else {
          id = orig.apply(window, arguments);
        }
        var guard = window.__tovScopeGuards[owner()];
        if (guard) guard.timers.push(id);
        return id;
      };
    }
    window.setTimeout = wrap(origTimeout);
    window.setInterval = wrap(origInterval);
    window.__tovScopeStop = function (id) {
      var guard = window.__tovScopeGuards[id];
      var observers = (window.__tovAutoRunObservers || {})[id];
      if (observers) {
        delete window.__tovAutoRunObservers[id];
        observers.forEach(function (o) {
          try { o.disconnect(); } catch (e) {}
        });
      }
      if (!guard) return observers ? "stopped" : "none";
      delete window.__tovScopeGuards[id];
      if (guard.checker) window.__tovOrigClearInterval(guard.checker);
      guard.timers.forEach(function (t) {
        window.__tovOrigClearTimeout(t);
        window.__tovOrigClearInterval(t);
      });
      return "stopped";
    };
    window.__tovOrigSetInterval = origInterval;
  }
  var guard = { timers: [], checker: null, sealed: false };
  window.__tovScopeGuards[runId] = guard;
  window.__tovScopeOwner = runId;
  if (level === "CURRENT_PAGE") {
    guard.checker = window.__tovOrigSetInterval(function () {
      if (location.href.split("#")[0] !== startPage) {
        window.__tovScopeStop(runId);
      }
    }, 200);
  }
  return "guarded";
})()
