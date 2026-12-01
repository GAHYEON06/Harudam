package edu.sswu.harudam.util

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.net.URI

data class ExternalWebLink(val url: String, val domain: String)

/** Classify only sourceUrl. A place's address, title and coordinates are never URLs. */
fun externalWebLinkDetails(sourceUrl: String): ExternalWebLink? {
    val normalized = WebLinkInput.normalize(sourceUrl) ?: return null
    if (WebLinkInput.isMapLink(normalized)) return null
    val host = runCatching { URI(normalized).host }.getOrNull() ?: return null
    return ExternalWebLink(normalized, host.removePrefix("www."))
}

/** Open the validated http(s) link in the user's external browser, on explicit tap only. */
fun openExternalWebLink(context: Context, sourceUrl: String): Boolean {
    val link = externalWebLinkDetails(sourceUrl)
    if (link == null) {
        Toast.makeText(context, "열 수 없는 사이트 링크예요.", Toast.LENGTH_SHORT).show()
        return false
    }
    return try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link.url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "사이트를 열 수 있는 앱을 찾지 못했어요.", Toast.LENGTH_SHORT).show()
        false
    } catch (_: SecurityException) {
        Toast.makeText(context, "사이트 링크를 열지 못했어요.", Toast.LENGTH_SHORT).show()
        false
    }
}
