
        (function() {
          var vv = window.visualViewport;
          var vw = vv ? vv.width : window.innerWidth;
          var vh = vv ? vv.height : window.innerHeight;
          var vox = vv ? vv.offsetLeft : 0, voy = vv ? vv.offsetTop : 0;
          var px = vox + ${x} / 1000 * vw, py = voy + ${y} / 1000 * vh;
          var hit = document.elementFromPoint(px, py);
          var hitInteractive = hit && hit.closest('a,button,input,select,textarea,[role="button"],[role="link"],label');
          if (hitInteractive) return JSON.stringify({caught:false});
          var els = document.querySelectorAll('a,button,input,select,textarea,[role="button"],[role="link"],label');
          var best = null, bestD = 1e9, secondD = 1e9, bestCx = 0, bestCy = 0;
          for (var i = 0; i < els.length; i++) {
            var el = els[i], r = el.getBoundingClientRect();
            if (r.width <= 0 || r.height <= 0 || el.disabled) continue;
            var cx = r.x + r.width / 2, cy = r.y + r.height / 2;
            if (cx < vox || cx >= vox + vw || cy < voy || cy >= voy + vh) continue;
            var d = Math.hypot(px - cx, py - cy);
            if (d < bestD) { secondD = bestD; bestD = d; best = el; bestCx = cx; bestCy = cy; }
            else if (d < secondD) { secondD = d; }
          }
          var caught = best && bestD <= ${radiusDp} &&
            (secondD > ${radiusDp} || secondD >= bestD + ${clearMarginDp});
          if (!caught) return JSON.stringify({caught:false});
          return JSON.stringify({caught:true,
            x: Math.round((bestCx - vox) / vw * 1000),
            y: Math.round((bestCy - voy) / vh * 1000)});
        })()
    