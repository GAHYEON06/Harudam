package edu.sswu.harudam

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.sswu.harudam.util.SharedLinkIntent
import edu.sswu.harudam.util.LinkLimits
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedLinkIntentTest {
    @Test fun receivesBrowserTextWithoutTreatingItsTitleAsAnAddress() {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "기사 제목\nhttps://example.com/article?id=123#section")
        assertEquals("https://example.com/article?id=123#section", SharedLinkIntent.extract(intent))
    }
    @Test fun readsHtmlFallbackAsTextOnly() {
        val intent = Intent(Intent.ACTION_SEND).setType("text/html")
            .putExtra(Intent.EXTRA_HTML_TEXT, "<a href=\"https://example.com/page?a=1&amp;b=2\">링크</a>")
        assertEquals("https://example.com/page?a=1&b=2", SharedLinkIntent.extract(intent))
    }
    @Test fun ignoresFilesOtherActionsUnsafeSchemesAndOversizedText() {
        assertNull(SharedLinkIntent.extract(Intent(Intent.ACTION_VIEW).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"https://example.com/")))
        assertNull(SharedLinkIntent.extract(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_TEXT,"https://example.com/")))
        assertNull(SharedLinkIntent.extract(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"javascript:alert(1)")))
        assertNull(SharedLinkIntent.extract(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"x".repeat(LinkLimits.MAX_SHARED_TEXT_LENGTH + 1)+"https://example.com/")))
    }
    @Test fun appIsAvailableAsAnAndroidTextShareTarget() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(context.packageName)
        val targets = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        assertTrue(targets.any { it.activityInfo.name == "edu.sswu.harudam.MainActivity" })
    }
}
