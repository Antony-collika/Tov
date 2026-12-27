
    function __tovResolve(sel) {
      var parts = sel.split(' >>> ');
      var root = document;
      var el = null;
      for (var i = 0; i < parts.length; i++) {
        var part = parts[i];
        var nth = 0;
        var m = part.match(/::tov-nth\((\d+)\)$/);
        if (m) { nth = parseInt(m[1], 10); part = part.slice(0, m.index); }
        var found = root.querySelectorAll(part);
        el = found[nth] || null;
        if (!el) return null;
        if (i < parts.length - 1) {
          root = el.shadowRoot || el.contentDocument || null;
          if (!root) return null;
        }
      }
      return el;
    }
