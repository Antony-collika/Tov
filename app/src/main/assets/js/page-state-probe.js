
        (function() {
          if (!window.__tovSettle) {
            window.__tovSettle = { last: Date.now() };
            try {
              new MutationObserver(function() { window.__tovSettle.last = Date.now(); })
                .observe(document.documentElement, { childList: true, subtree: true, attributes: true, characterData: true });
            } catch (e) {}
          }
          return JSON.stringify({
            ready: document.readyState,
            quietMs: Date.now() - window.__tovSettle.last,
            w: window.innerWidth, h: window.innerHeight
          });
        })()
    