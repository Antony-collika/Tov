package com.example.byokchat.browser

object ErrorPage {
    const val RETRY_URL = "tov-error://retry"
    const val SEARCH_URL = "tov-error://search"

    fun html(message: String, failedUrl: String): String {
        val host = AddressInput.hostOf(failedUrl)
        val title = if (host.isNotBlank()) "Could not open $host" else "Could not open the page"
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>${escape(title)}</title>
            <style>
              body { font-family: sans-serif; margin: 0; padding: 48px 24px;
                     color: #1c1b1f; background: #fff; }
              h1 { font-size: 22px; margin: 0 0 12px; }
              p { font-size: 16px; line-height: 1.5; margin: 0 0 8px; }
              .url { color: #5f6368; word-break: break-all; font-size: 14px; }
              .actions { margin-top: 28px; display: flex; gap: 12px; flex-wrap: wrap; }
              a.btn { display: inline-block; padding: 12px 20px; border-radius: 24px;
                      background: #1a56db; color: #fff; text-decoration: none;
                      font-size: 16px; }
              a.btn.secondary { background: #e8eaed; color: #1c1b1f; }
            </style>
            </head>
            <body>
            <h1>${escape(title)}</h1>
            <p>${escape(message)}</p>
            <p class="url">${escape(failedUrl)}</p>
            <div class="actions">
              <a class="btn" href="$RETRY_URL">Retry</a>
              <a class="btn secondary" href="$SEARCH_URL">Search for ${escape(host.ifBlank { "this site" })}</a>
            </div>
            </body>
            </html>
        """.trimIndent()
    }

    fun escape(text: String): String = buildString {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }
}
