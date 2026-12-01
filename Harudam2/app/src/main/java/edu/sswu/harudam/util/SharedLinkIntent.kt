package edu.sswu.harudam.util

import android.content.Intent

/** Reads shared web text only; never executes embedded intents, HTML, or scripts. */
object SharedLinkIntent {
    fun extract(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND || intent.type !in setOf("text/plain", "text/html")) return null
        val text = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() }.getOrNull()
        if (text != null && text.length <= 16_384) WebLinkInput.extract(text)?.let { return it }
        val html = runCatching { intent.getStringExtra(Intent.EXTRA_HTML_TEXT) }.getOrNull()
        return html?.takeIf { it.length <= 16_384 }?.let(WebLinkInput::extract)
    }
}
