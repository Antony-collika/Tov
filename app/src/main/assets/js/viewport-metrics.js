
            (function() {
              var vv = window.visualViewport;
              return JSON.stringify({
                w: window.innerWidth, h: window.innerHeight,
                dpr: window.devicePixelRatio || 1,
                scale: vv ? vv.scale : 1
              });
            })()
        