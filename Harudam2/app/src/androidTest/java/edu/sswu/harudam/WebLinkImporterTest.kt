package edu.sswu.harudam

import androidx.test.ext.junit.runners.AndroidJUnit4
import edu.sswu.harudam.util.WebLinkImporter
import edu.sswu.harudam.util.WebLinkInput
import edu.sswu.harudam.util.LinkLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress

/** All input, HTML and DNS fixtures are in-memory. No remote HTTP or DNS queries are made. */
@RunWith(AndroidJUnit4::class)
class WebLinkImporterTest {
    @Test
    fun extractsOrdinarySharedWebUrlWithoutTreatingItAsMap() {
        val extracted = WebLinkInput.extract("이 사이트 참고해 https://example.com/article?a=1&amp;b=2")
        assertEquals("https://example.com/article?a=1&b=2", extracted)
        assertFalse(WebLinkInput.isMapLink(extracted!!))
        assertTrue(WebLinkInput.isMapLink("https://map.naver.com/p/entry/place/12345"))
    }

    @Test
    fun onlyPublicHttpOrHttpsUrlsWithinStorageLimitAreAccepted() {
        assertEquals("http://example.com/", WebLinkInput.normalize("http://example.com"))
        listOf(
            "javascript:alert(1)", "file:///data/data/app/config",
            "https://user:password@example.com/", "https://@example.com/",
            "https://localhost/", "http://127.0.0.1/", "http://127.1/",
            "http://2130706433/", "http://10.1.2.3/", "http://172.16.1.2/",
            "http://192.168.1.1/", "http://169.254.169.254/",
            "http://100.64.0.1/", "http://[::1]/", "http://[fd00::1]/",
            "http://[::ffff:127.0.0.1]/", "http://router.local/",
            "https://example.com:8443/", "https://example.com/" + "a".repeat(LinkLimits.MAX_SOURCE_URL_LENGTH)
        ).forEach { assertNull("Must reject $it", WebLinkInput.normalize(it)) }
    }

    @Test
    fun ogTitleIsPlainPreviewNameAndNeverAddressOrCoordinates() {
        val html = """
            <html><head>
            <title>fallback page title</title>
            <meta property="og:title" content="서울 여행 &amp; 맛집 &lt;b&gt;추천&lt;/b&gt;">
            <meta name="geo.position" content="37.1;127.2">
            <script>window.location = "http://127.0.0.1";</script>
            </head><body>서울특별시 중구 테스트로 10</body></html>
        """.trimIndent()
        val place = WebLinkImporter.previewFromHtml("https://example.com/article", html)

        assertEquals("서울 여행 & 맛집 추천", place.name)
        assertEquals("OTHER", place.category)
        assertEquals("", place.address)
        assertNull(place.latitude)
        assertNull(place.longitude)
        assertEquals("https://example.com/article", place.sourceUrl)
    }

    @Test
    fun titleFallbackAndUnicodeLengthLimitAreUsableWithoutOgMetadata() {
        val place = WebLinkImporter.previewFromHtml(
            "https://example.com/article", "<title>${"가".repeat(120)}</title>"
        )
        assertEquals("가".repeat(100), place.name)
    }

    @Test
    fun missingPreviewReturnsHostNamedOpenableLinkWithNoInventedPlaceDetails() {
        val place = WebLinkImporter.previewFromHtml("https://example.com/article#section", "")
        assertEquals("example.com", place.name)
        assertEquals("https://example.com/article#section", place.sourceUrl)
        assertEquals("", place.address)
        assertNull(place.latitude)
        assertNull(place.longitude)
    }

    @Test
    fun relativePublicRedirectResolvesButPrivateAndNonWebRedirectsAreBlocked() {
        assertEquals(
            "https://example.com/next",
            WebLinkImporter.redirectTarget("https://example.com/article", "/next")
        )
        listOf("http://127.0.0.1/admin", "http://10.0.0.1/", "file:///etc/passwd", "//router.local/")
            .forEach { location ->
                assertTrue(runCatching {
                    WebLinkImporter.redirectTarget("https://example.com/article", location)
                }.isFailure)
            }
    }

    @Test
    fun dnsValidationBlocksPrivateResolutionAndMixedPublicPrivateAnswers() {
        val public = ip(8, 8, 8, 8)
        val private = ip(10, 0, 0, 1)
        val resolved = WebLinkImporter.validateResolvedAddresses("example.com", listOf(public))
        assertEquals(listOf(public), resolved)
        listOf(emptyList(), listOf(private), listOf(public, private)).forEach { addresses ->
            assertTrue(runCatching {
                WebLinkImporter.validateResolvedAddresses("example.com", addresses)
            }.isFailure)
        }
    }

    @Test
    fun reservedAndCarrierGradeAddressesAreNotPublicPreviewTargets() {
        listOf(
            ip(0, 1, 2, 3), ip(100, 64, 0, 1), ip(169, 254, 10, 1),
            ip(192, 0, 2, 1), ip(198, 18, 0, 1), ip(198, 51, 100, 1),
            ip(203, 0, 113, 1), ip(224, 0, 0, 1), ip(255, 255, 255, 255)
        ).forEach { assertFalse(WebLinkInput.isPublicAddress(it)) }
        assertTrue(WebLinkInput.isPublicAddress(ip(1, 1, 1, 1)))
    }

    private fun ip(a: Int, b: Int, c: Int, d: Int): InetAddress =
        InetAddress.getByAddress(byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte()))
}
