
        (function(){${resolveJs} var el=__tovResolve(${selector});
          if (!el) return JSON.stringify({state:'not-found'});
          var r = el.getBoundingClientRect();
          var isMedia = (el.tagName === 'VIDEO' || el.tagName === 'AUDIO');
          var vr = {x:r.x, y:r.y, w:r.width, h:r.height};
          if (el.tagName === 'VIDEO' || el.tagName === 'AUDIO') {
            var scope = el.parentElement || el;
            var btns = scope.querySelectorAll('button,[role="button"]');
            var playBtn = null;
            for (var i = 0; i < btns.length; i++) {
              var lab = ((btns[i].getAttribute('aria-label') || '') + ' ' +
                (btns[i].getAttribute('title') || '')).toLowerCase();
              if (/play|unmute|tap to/.test(lab)) {
                var br = btns[i].getBoundingClientRect();
                if (br.width > 0 && br.height > 0 &&
                    br.x >= r.x - 4 && br.y >= r.y - 4 &&
                    br.x + br.width <= r.x + r.width + 4 &&
                    br.y + br.height <= r.y + r.height + 4) { playBtn = br; break; }
              }
            }
            if (playBtn) { r = playBtn; }
            else {
              r = { x: r.x + r.width * 0.3, y: r.y + r.height * 0.35,
                    width: r.width * 0.4, height: r.height * 0.3 };
            }
          }
          var vv = window.visualViewport;
          var vw = vv ? vv.width : window.innerWidth;
          var vh = vv ? vv.height : window.innerHeight;
          var vox = vv ? vv.offsetLeft : 0;
          var voy = vv ? vv.offsetTop : 0;
          return JSON.stringify({state: 'ok',
            x:r.x, y:r.y, w:r.width, h:r.height, vox:vox, voy:voy, vw:vw, vh:vh,
            isMedia:isMedia, paused:isMedia ? !!el.paused : false,
            muted:isMedia ? !!el.muted : false,
            vx:vr.x, vy:vr.y, vwid:vr.w, vhei:vr.h});
        })()
    