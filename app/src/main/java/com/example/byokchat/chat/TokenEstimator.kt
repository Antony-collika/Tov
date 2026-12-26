package com.example.byokchat.chat

import com.example.byokchat.ai.AiMessage

object TokenEstimator {
    fun text(s: String): Int {
        var t = 0.0
        for (c in s) {
            val code = c.code
            t += when {
                code < 128 -> 0.28
                code in 0x2E80..0xD7AF || code in 0xF900..0xFAFF -> 1.0
                else -> 0.5
            }
        }
        return Math.ceil(t).toInt()
    }

    fun message(m: AiMessage): Int {
        val sent = m.forRequest() ?: return 0
        return 6 + text(sent.text) + sent.imagePaths.size * 1100 +
            sent.toolCalls.sumOf { text(it.name) + text(it.argsJson) + 8 }
    }
}
