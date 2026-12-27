
            (function(){
              var media = document.querySelectorAll('video,audio');
              var best = null, bestScore = -1, anyPlaying = false;
              for (var i = 0; i < media.length; i++) {
                var el = media[i];
                if (el.ended) continue;
                if (!el.paused && !el.muted) { anyPlaying = true; continue; }
                var r = el.getBoundingClientRect();
                var vw = window.innerWidth, vh = window.innerHeight;
                var visW = Math.max(0, Math.min(r.right, vw) - Math.max(r.left, 0));
                var visH = Math.max(0, Math.min(r.bottom, vh) - Math.max(r.top, 0));
                var visArea = visW * visH;
                if (visArea <= 0) continue;
                var gated = (!el.paused && el.muted) ||
                  (el.paused && el.currentTime < 2 &&
                   (el.currentSrc || el.src) &&
                   (el.tagName === 'AUDIO' || visArea >= vw * vh * 0.08));
                if (!gated) continue;
                var score = visArea + (!el.paused ? vw * vh : 0);
                if (score > bestScore) { bestScore = score; best = el; }
              }
              if (!best) return anyPlaying ? 'playing' : 'none';
              best.id = '__tov_auto_media';
              return 'gated';
            })()
        