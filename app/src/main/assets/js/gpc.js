
            (function(){
              try {
                var host = (location.hostname || '').toLowerCase()
                  .replace(/^www\./, '');
                var whitelist = [${hosts}];
                if (whitelist.indexOf(host) >= 0) return;
                Object.defineProperty(navigator, 'globalPrivacyControl', {
                  value: true, configurable: true
                });
              } catch (e) {}
            })();
        