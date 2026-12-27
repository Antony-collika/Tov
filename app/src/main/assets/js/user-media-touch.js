
        (function(){
          var vv = window.visualViewport;
          var px = (vv ? vv.offsetLeft : 0) + ${fx} * (vv ? vv.width : window.innerWidth);
          var py = (vv ? vv.offsetTop : 0) + ${fy} * (vv ? vv.height : window.innerHeight);
          var hit = document.elementFromPoint(px, py);
          if (!hit) return 'none';
          var media = document.querySelectorAll('video,audio');
          for (var i = 0; i < media.length; i++) {
            var el = media[i];
            var scope = el.parentElement || el;
            if (hit === el || el.contains(hit) || scope.contains(hit)) {
              var r = el.getBoundingClientRect();
              if (px < r.x - 8 || px > r.x + r.width + 8 ||
                  py < r.y - 8 || py > r.y + r.height + 8) continue;
              return (!el.paused && !el.muted) ? 'user-playing' : 'user-paused';
            }
          }
          return 'none';
        })()
    