
            (function() {
              var media = document.querySelectorAll('video,audio');
              var playing = null;
              var mediaState = null;
              var muted = null;
              var volume = null;
              if (media.length) {
                playing = false;
                var primary = media[0], primaryArea = -1;
                for (var i = 0; i < media.length; i++) {
                  var r = media[i].getBoundingClientRect();
                  var area = Math.max(0, r.width) * Math.max(0, r.height);
                  if (!media[i].paused && !media[i].ended) { primary = media[i]; playing = true; break; }
                  if (area > primaryArea) { primaryArea = area; primary = media[i]; }
                }
                mediaState = primary.error ? 'error'
                  : (primary.networkState === 3 ||
                     (!primary.currentSrc && !primary.src && primary.readyState === 0)
                    ? 'not initialized'
                    : (primary.ended ? 'ended'
                      : (!primary.paused && primary.readyState >= 2 ? 'playing'
                        : (!primary.paused || primary.readyState < 2 ? 'loading' : 'paused'))));
                playing = mediaState === 'playing';
                muted = !!primary.muted;
                volume = (typeof primary.volume === 'number' && isFinite(primary.volume))
                  ? Math.round(primary.volume * 100) : null;
              }
              var a = document.activeElement;
              var focus = '';
              if (a && a !== document.body) {
                focus = (a.getAttribute('aria-label') || a.getAttribute('placeholder') ||
                  a.tagName || '').toString().slice(0, 60);
              }
              var files = 0;
              var inputs = document.querySelectorAll('input[type=file]');
              for (var j = 0; j < inputs.length; j++) {
                if (inputs[j].files) files += inputs[j].files.length;
              }
              return JSON.stringify({ playing: playing, mediaState: mediaState,
                muted: muted, volume: volume, fullscreen: !!document.fullscreenElement,
                focus: focus, files: files,
                scrollX: Math.round(window.scrollX || 0), scrollY: Math.round(window.scrollY || 0) });
            })()
        