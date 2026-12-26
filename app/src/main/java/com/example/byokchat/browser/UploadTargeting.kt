package com.example.byokchat.browser

data class UploadInputInfo(
    val ref: Int?,
    val selector: String,
    val label: String,
    val accept: String,
    val multiple: Boolean,
    val disabled: Boolean,
    val hidden: Boolean,
)

object UploadTargeting {

    fun describe(input: UploadInputInfo): String = buildString {
        if (input.ref != null) append("ref=${input.ref} ")
        append("\"${input.label.ifBlank { "File upload" }.replace("\"", "'")}\"")
        if (input.accept.isNotBlank()) append(" [accept=${input.accept}]")
        if (input.multiple) append(" [multiple]")
        if (input.hidden) append(" [hidden input]")
        if (input.disabled) append(" [disabled]")
    }

    fun listing(inputs: List<UploadInputInfo>): String =
        inputs.joinToString("\n") { "- ${describe(it)}" }

    fun acceptTokens(accept: String): List<String> =
        accept.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    fun mimeForFile(fileName: String, declaredMime: String?): String {
        val declared = declaredMime?.trim()?.lowercase().orEmpty()
            .substringBefore(';').trim()
        if (declared.isNotEmpty() && declared != "application/octet-stream") {
            return declared
        }
        val extension = fileName.substringAfterLast('.', "").lowercase()
        return MIME_BY_EXTENSION[extension] ?: "application/octet-stream"
    }

    fun acceptMatches(accept: String, fileName: String, mimeType: String): Boolean {
        val tokens = acceptTokens(accept).filter { token ->
            token.startsWith(".") || token.contains('/')
        }
        if (tokens.isEmpty()) return true
        val name = fileName.lowercase()
        val mime = mimeType.lowercase()
        return tokens.any { token ->
            when {
                token.startsWith(".") -> name.endsWith(token)
                token == "*/*" || token == "*" -> true
                token.endsWith("/*") -> mime.startsWith(token.dropLast(1))
                else -> mime == token
            }
        }
    }

    fun uniqueChooserMatch(
        inputs: List<UploadInputInfo>,
        acceptTypes: List<String>,
        allowMultiple: Boolean,
    ): UploadInputInfo? {
        val chooserTokens = acceptTypes
            .flatMap { acceptTokens(it) }
            .toSet()
        val candidates = inputs.filter { input ->
            input.multiple == allowMultiple &&
                acceptSetsMatch(acceptTokens(input.accept).toSet(), chooserTokens)
        }
        return candidates.singleOrNull()
    }

    private fun acceptSetsMatch(inputTokens: Set<String>, chooserTokens: Set<String>): Boolean {
        if (inputTokens == chooserTokens) return true
        val inputOpen = inputTokens.isEmpty() || inputTokens == setOf("*/*")
        val chooserOpen = chooserTokens.isEmpty() || chooserTokens == setOf("*/*")
        return inputOpen && chooserOpen
    }

    private val MIME_BY_EXTENSION = mapOf(
        "pdf" to "application/pdf",
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "gif" to "image/gif",
        "webp" to "image/webp",
        "svg" to "image/svg+xml",
        "bmp" to "image/bmp",
        "ico" to "image/x-icon",
        "txt" to "text/plain",
        "md" to "text/markdown",
        "csv" to "text/csv",
        "html" to "text/html",
        "htm" to "text/html",
        "json" to "application/json",
        "xml" to "application/xml",
        "zip" to "application/zip",
        "mp3" to "audio/mpeg",
        "wav" to "audio/wav",
        "ogg" to "audio/ogg",
        "mp4" to "video/mp4",
        "webm" to "video/webm",
        "mov" to "video/quicktime",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    )

    val PICK_HOOK_JS: String = """
        (function() {
          if (window.__tovFilePickHook) return 'already';
          window.__tovFilePickHook = true;
          function pathOf(el) {
            var parts = [];
            var n = el;
            while (n && n.nodeType === 1 && parts.length < 12) {
              var tag = n.tagName.toLowerCase();
              if (n.id) { parts.unshift(tag + '#' + n.id); break; }
              var i = 1, sib = n.previousElementSibling;
              while (sib) { if (sib.tagName === n.tagName) i++; sib = sib.previousElementSibling; }
              parts.unshift(tag + ':nth-of-type(' + i + ')');
              n = n.parentElement;
            }
            return parts.join(' > ');
          }
          document.addEventListener('click', function(e) {
            try {
              var t = (e.composedPath && e.composedPath()[0]) || e.target;
              var input = null;
              if (t && t.tagName === 'INPUT' &&
                  (t.getAttribute('type') || '').toLowerCase() === 'file') {
                input = t;
              } else if (t && t.closest) {
                var lab = t.closest('label');
                if (lab) {
                  input = lab.control ||
                    (lab.htmlFor ? document.getElementById(lab.htmlFor) : null);
                  if (input && (input.tagName !== 'INPUT' ||
                      (input.getAttribute('type') || '').toLowerCase() !== 'file')) {
                    input = null;
                  }
                }
              }
              if (input) window.__tovPendingFileInput = pathOf(input);
            } catch (err) {}
          }, true);
          return 'installed';
        })()
    """.trimIndent()

    val READ_PENDING_JS: String =
        "(function(){var s=window.__tovPendingFileInput||'';" +
            "window.__tovPendingFileInput='';return s;})()"

    val CLEAR_PENDING_JS: String =
        "(function(){window.__tovPendingFileInput='';return '';})()"

    fun probeJs(selector: String): String = """
        (function(){$RESOLVE_JS var el=__tovResolve(${jsString(selector)});
          if (!el) return JSON.stringify({exists:false});
          var isFile = el.tagName === 'INPUT' &&
            (el.getAttribute('type') || '').toLowerCase() === 'file';
          var r = el.getBoundingClientRect();
          var cs = window.getComputedStyle(el);
          var hidden = r.width <= 0 || r.height <= 0 ||
            cs.display === 'none' || cs.visibility === 'hidden';
          var label = el.getAttribute('aria-label') || '';
          if (!label && el.id) {
            var root = el.getRootNode ? el.getRootNode() : document;
            var lab = root.querySelector
              ? root.querySelector('label[for="' + el.id + '"]') : null;
            if (lab) label = lab.textContent || '';
          }
          if (!label && el.closest) {
            var wrap = el.closest('label');
            if (wrap) label = wrap.innerText || wrap.textContent || '';
          }
          if (!label) label = el.getAttribute('name') || el.id || '';
          label = label.replace(/\s+/g, ' ').trim().slice(0, 120);
          return JSON.stringify({
            exists: true, isFile: isFile,
            disabled: !!el.disabled || (el.matches && el.matches(':disabled')),
            accept: el.getAttribute('accept') || '',
            multiple: !!el.multiple, hidden: hidden, label: label
          });
        })()
    """.trimIndent()

    fun attachJs(
        selector: String,
        fileName: String,
        mimeType: String,
        base64: String,
    ): String =
        "(function(){$RESOLVE_JS var input=__tovResolve(${jsString(selector)});" +
            "if(!input) return 'not-found';" +
            "if(input.tagName!=='INPUT'||" +
            "(input.getAttribute('type')||'').toLowerCase()!=='file') return 'not-file';" +
            "if(input.disabled||(input.matches&&input.matches(':disabled'))) return 'disabled';" +
            "try{" +
            "var bin=atob(${jsString(base64)});var arr=new Uint8Array(bin.length);" +
            "for(var i=0;i<bin.length;i++) arr[i]=bin.charCodeAt(i);" +
            "var file=new File([arr],${jsString(fileName)},{type:${jsString(mimeType)}});" +
            "var dt=new DataTransfer();dt.items.add(file);input.files=dt.files;" +
            "input.dispatchEvent(new Event('input',{bubbles:true}));" +
            "input.dispatchEvent(new Event('change',{bubbles:true}));" +
            "var r=input.getBoundingClientRect();" +
            "var cs=window.getComputedStyle(input);" +
            "var hidden=(r.width<=0||r.height<=0||cs.display==='none'||" +
            "cs.visibility==='hidden')?1:0;" +
            "return 'ok:'+input.files.length+':'+hidden+':'+(input.multiple?1:0);" +
            "}catch(e){return 'error:'+(e&&e.message?e.message:e);}})()"
}
