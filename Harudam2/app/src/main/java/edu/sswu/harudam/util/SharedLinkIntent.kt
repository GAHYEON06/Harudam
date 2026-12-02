package edu.sswu.harudam.util

import android.content.Intent

/** Reads shared web text only; never executes embedded intents, HTML, or scripts. */
object SharedLinkIntent {
    fun extract(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND || intent.type !in setOf("text/plain", "text/html")) return null
        val text = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() }.getOrNull()
        if (text != null && text.length <= LinkLimits.MAX_SHARED_TEXT_LENGTH) WebLinkInput.extract(text)?.let { return it }
        val html = runCatching { intent.getStringExtra(Intent.EXTRA_HTML_TEXT) }.getOrNull()
        return html?.takeIf { it.length <= LinkLimits.MAX_SHARED_TEXT_LENGTH }?.let(WebLinkInput::extract)
    }
}
