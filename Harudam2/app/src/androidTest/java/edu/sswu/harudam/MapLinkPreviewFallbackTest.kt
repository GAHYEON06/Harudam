package edu.sswu.harudam

import androidx.test.ext.junit.runners.AndroidJUnit4
import edu.sswu.harudam.repository.PlaceImportException
import edu.sswu.harudam.util.LinkLimits
import edu.sswu.harudam.util.LocalPlaceImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.URLEncoder

/** Provider limits and redirects are fixtures: never retries/rate-limits or contacts a provider. */
@RunWith(AndroidJUnit4::class)
class MapLinkPreviewFallbackTest {
    @Test
    fun longGoogleRedirectIsParsedButOnlyOriginalShortLinkIsStored() {
        val source = "https://maps.app.goo.gl/mCi62krRTnpfK8ss7?g_st=ac"
        val name = "긴 Google 공유 링크 테스트 장소"
        val label = URLEncoder.encode(name, "UTF-8")
        val resolved = "https://www.google.com/maps/place/$label/@37.5,127.0,16z" +
            "/data=!4m2!3m1!1sfixture?tracking=" + "a".repeat(2_500)
        assertTrue(resolved.length > 2_000)
        assertTrue(resolved.length < LinkLimits.MAX_REDIRECT_URL_LENGTH)

        val place = LocalPlaceImporter.extractGooglePlace(resolved, source)

        assertEquals(name, place.name)
        assertEquals(source, place.sourceUrl)
        assertEquals("", place.address)
        assertNull(place.latitude)
        assertNull(place.longitude)
    }

    @Test
    fun observed546CharacterGoogleRedirectKeepsAddressSeparateAndOriginalSource() {
        val source = "https://maps.app.goo.gl/mCi62krRTnpfK8ss7?g_st=ac"
        val resolved = "https://www.google.com/maps/place/%EC%84%9C%EC%9A%B8%ED%8A%B9%EB%B3%84%EC%8B%9C+%EC%84%B1%EB%B6%81%EA%B5%AC+%EB%8F%99%EC%86%8C%EB%AC%B8%EB%A1%9C20%EB%8B%A4%EA%B8%B8+30+%EB%B3%B8%ED%81%AC%EB%A0%88%ED%8E%98/data=!4m2!3m1!1s0x357cbd1959eabe65:0xb1b0870b2213c9f8!18m1!1e1?tracking=" + "x".repeat(269)
        assertEquals(546, resolved.length)

        val candidate = importFailure {
            LocalPlaceImporter.extractGooglePlace(resolved, source)
        }.candidate

        assertNotNull(candidate)
        assertEquals("", candidate!!.name)
        assertEquals("서울특별시 성북구 동소문로20다길 30 본크레페", candidate.address)
        assertEquals(source, candidate.sourceUrl)
        assertTrue('\uFFFD' !in candidate.address)
        assertNull(candidate.latitude)
        assertNull(candidate.longitude)
    }

    @Test
    fun malformedUtf8LabelNeverBecomesReplacementCharacterPlaceNameOrAddress() {
        val source = "https://maps.app.goo.gl/mCi62krRTnpfK8ss7?g_st=ac"
        val failure = importFailure {
            LocalPlaceImporter.extractGooglePlace("https://www.google.com/maps/place/%EC%84", source)
        }
        assertNull(failure.candidate)
        assertNull(LocalPlaceImporter.withOriginalLinkFallback(source, failure).candidate)
    }

    @Test
    fun naver429ProducesOnlyGenericOriginalLinkCandidate() {
        val source = "https://naver.me/fixtureLink"
        val result = LocalPlaceImporter.withOriginalLinkFallback(
            source, LocalPlaceImporter.previewFailureForHttpStatus(429)
        )

        val candidate = result.candidate
        assertNotNull(candidate)
        assertEquals("네이버 지도 링크", candidate!!.name)
        assertEquals(source, candidate.sourceUrl)
        assertEquals("", candidate.address)
        assertEquals("OTHER", candidate.category)
        assertNull(candidate.latitude)
        assertNull(candidate.longitude)
        assertTrue(result.message.orEmpty().contains("접근을 제한"))
    }

    @Test
    fun googleProviderFailureKeepsShortSourceWithoutInventingPlaceDetails() {
        val source = "https://maps.app.goo.gl/mCi62krRTnpfK8ss7?g_st=ac"
        val result = LocalPlaceImporter.withOriginalLinkFallback(
            source, LocalPlaceImporter.previewFailureForHttpStatus(503, isGoogle = true)
        )
        val candidate = result.candidate

        assertNotNull(candidate)
        assertEquals("Google 지도 링크", candidate!!.name)
        assertEquals(source, candidate.sourceUrl)
        assertEquals("", candidate.address)
        assertNull(candidate.latitude)
        assertNull(candidate.longitude)
    }

    @Test
    fun naverMissingMetadataIsClassifiedAsPreviewFailureAndRetainsOriginalSource() {
        val source = "https://naver.me/fixtureLink"
        val failure = importFailure {
            LocalPlaceImporter.extractNaverPlace(
                "<html><head><title>네이버 지도</title></head><body>JS shell</body></html>",
                "https://m.place.naver.com/place/12345/home", source
            )
        }
        assertNull(failure.candidate)

        val candidate = LocalPlaceImporter.withOriginalLinkFallback(source, failure).candidate

        assertNotNull(candidate)
        assertEquals("네이버 지도 링크", candidate!!.name)
        assertEquals(source, candidate.sourceUrl)
        assertEquals("", candidate.address)
        assertNull(candidate.latitude)
        assertNull(candidate.longitude)
    }

    @Test
    fun unsafeGoogleDestinationDoesNotBecomeFallbackCandidateEvenWithValidSource() {
        val source = "https://maps.app.goo.gl/mCi62krRTnpfK8ss7?g_st=ac"
        listOf(
            "https://www.google.com.evil.test/maps/place/Fake",
            "https://user@www.google.com/maps/place/Fake",
            "https://www.google.com:8443/maps/place/Fake",
            "https://map.naver.com/p/entry/place/12345"
        ).forEach { resolved ->
            val failure = importFailure { LocalPlaceImporter.extractGooglePlace(resolved, source) }
            assertNull(LocalPlaceImporter.withOriginalLinkFallback(source, failure).candidate)
        }
    }

    @Test
    fun redirectLimitCannotBeBypassedByGenericFallback() {
        val source = "https://maps.app.goo.gl/mCi62krRTnpfK8ss7?g_st=ac"
        val oversized = "https://www.google.com/maps/place/Fake?tracking=" +
            "a".repeat(LinkLimits.MAX_REDIRECT_URL_LENGTH)
        val failure = importFailure { LocalPlaceImporter.extractGooglePlace(oversized, source) }

        assertNull(LocalPlaceImporter.withOriginalLinkFallback(source, failure).candidate)
        assertNull(LocalPlaceImporter.withOriginalLinkFallback(
            "https://evil.test/", LocalPlaceImporter.previewFailureForHttpStatus(429)
        ).candidate)
    }

    private fun importFailure(block: () -> Unit): PlaceImportException {
        val exception = runCatching(block).exceptionOrNull()
        assertTrue("Expected import failure but got $exception", exception is PlaceImportException)
        return exception as PlaceImportException
    }
}
