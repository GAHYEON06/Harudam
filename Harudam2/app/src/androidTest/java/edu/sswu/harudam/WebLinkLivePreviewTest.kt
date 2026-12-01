package edu.sswu.harudam

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.sswu.harudam.util.WebLinkImporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in network smoke test. Normal local suites do not contact a website. */
@RunWith(AndroidJUnit4::class)
class WebLinkLivePreviewTest {
    @Test fun fetchesTheRealPublicPageTitle() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("webPreviewNetwork") == "true")
        val place = WebLinkImporter.importLink("https://example.com/").single()
        assertEquals("Example Domain", place.name)
        assertEquals("https://example.com/", place.sourceUrl)
        assertEquals("", place.address)
    }
}
