
            (function() {
              var de = document.documentElement;
              return JSON.stringify({
                x: Math.round(window.scrollX || 0),
                y: Math.round(window.scrollY || 0),
                vw: window.innerWidth || 0,
                vh: window.innerHeight || 0,
                dw: Math.max(de ? de.scrollWidth : 0, document.body ? document.body.scrollWidth : 0),
                dh: Math.max(de ? de.scrollHeight : 0, document.body ? document.body.scrollHeight : 0)
              });
            })()
        