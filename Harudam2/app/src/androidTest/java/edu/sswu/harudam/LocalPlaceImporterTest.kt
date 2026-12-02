package edu.sswu.harudam

import androidx.test.ext.junit.runners.AndroidJUnit4
import edu.sswu.harudam.repository.PlaceImportException
import edu.sswu.harudam.util.LocalPlaceImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Deterministic URL/HTML fixtures only: no HTTP, Firebase, Auth, or provider page requests. */
@RunWith(AndroidJUnit4::class)
class LocalPlaceImporterTest {
    @Test
    fun googlePlaceLabelIsNameAndCameraCoordinatesAreIgnored() {
        val url = "https://www.google.com/maps/place/Seoul+Tower/@37.5512,126.9882,16z?ll=1,2&center=3,4"

        val place = LocalPlaceImporter.extractGooglePlace(url)

        assertEquals("Seoul Tower", place.name)
        assertEquals("", place.address)
        assertEquals("OTHER", place.category)
        assertEquals(url, place.sourceUrl)
        assertNull(place.latitude)
        assertNull(place.longitude)
    }

    @Test
    fun googleAddressLabelIsEditableAddressCandidateInsteadOfPlaceName() {
        val url = "https://www.google.com/maps/place/서울특별시+용산구+남산공원길+105/@37.5512,126.9882,16z"

        val exception = importFailure {
            LocalPlaceImporter.extractGooglePlace(url)
        }
        val candidate = exception.candidate

        assertNotNull(candidate)
        assertEquals("", candidate!!.name)
        assertEquals("서울특별시 용산구 남산공원길 105", candidate.address)
        assertNull(candidate.latitude)
        assertNull(candidate.longitude)
    }

    @Test
    fun googleOfficialApiPinPreservesCoordinatesButRequiresUserPlaceName() {
        val url = "https://www.google.com/maps/search/?api=1&query=37.5512%2C126.9882&center=1,2"

        val candidate = importFailure {
            LocalPlaceImporter.extractGooglePlace(url)
        }.candidate

        assertNotNull(candidate)
        assertEquals("", candidate!!.name)
        assertEquals("", candidate.address)
        assertEquals(37.5512, candidate.latitude!!, 0.0000001)
        assertEquals(126.9882, candidate.longitude!!, 0.0000001)
    }

    @Test
    fun duplicateGoogleQueryCannotReplaceFirstQueryWithInventedPin() {
        val url = "https://www.google.com/maps/search/?api=1&query=Seoul+Tower&query=37.5512,126.9882&query_place_id=ChIJtestPlace"

        val place = LocalPlaceImporter.extractGooglePlace(url)

        assertEquals("Seoul Tower", place.name)
        assertNull(place.latitude)
        assertNull(place.longitude)
    }

    @Test
    fun naverMatchingPlaceIdentityKeepsNameAddressAndMissingCoordinatesSeparate() {
        val html = """
            <html><head><script type="application/ld+json">
            {"@graph":[
              {"@type":"Restaurant","name":"다른 장소",
               "url":"https://m.place.naver.com/restaurant/999/home"},
              {"@type":"Museum","name":"테스트박물관",
               "url":"https://m.place.naver.com/place/12345/home",
               "address":{"addressRegion":"서울특별시","addressLocality":"용산구",
                          "streetAddress":"테스트로 10"}}
            ]}
            </script></head></html>
        """.trimIndent()

        val place = LocalPlaceImporter.extractNaverPlace(
            html, "https://m.place.naver.com/place/12345/home"
        )

        assertEquals("테스트박물관", place.name)
        assertEquals("서울특별시 용산구 테스트로 10", place.address)
        assertEquals("OTHER", place.category)
        assertNull(place.latitude)
        assertNull(place.longitude)
    }

    @Test
    fun naverSchemaForDifferentPlaceIdCannotSupplyNameOrCoordinates() {
        val html = """
            <script type="application/ld+json">
            {"@type":"Restaurant","name":"다른 장소",
             "url":"https://m.place.naver.com/restaurant/999/home",
             "geo":{"latitude":37.5,"longitude":127.0}}
            </script>
        """.trimIndent()

        val exception = importFailure {
            LocalPlaceImporter.extractNaverPlace(
                html, "https://m.place.naver.com/restaurant/12345/home"
            )
        }

        assertNull(exception.candidate)
        assertTrue(exception.message.orEmpty().contains("장소 정보를 확인하지 못했어요"))
    }

    @Test
    fun naverBooleanCoordinateNeverBecomesZeroOrAnIncompleteCoordinatePair() {
        val html = """
            <script type="application/ld+json">
            {"@type":"Restaurant","name":"테스트식당",
             "url":"https://m.place.naver.com/restaurant/12345/home",
             "address":"서울 테스트 주소",
             "geo":{"latitude":false,"longitude":127.0}}
            </script>
        """.trimIndent()

        val place = LocalPlaceImporter.extractNaverPlace(
            html, "https://m.place.naver.com/restaurant/12345/home"
        )

        assertEquals("테스트식당", place.name)
        assertEquals("서울 테스트 주소", place.address)
        assertNull(place.latitude)
        assertNull(place.longitude)
    }

    @Test
    fun lookalikeHostsCredentialsAndNonstandardPortsAreRejectedBeforeParsing() {
        val rejected = listOf(
            "https://www.google.com.evil.test/maps/place/Fake",
            "https://user@www.google.com/maps/place/Fake",
            "https://www.google.com:8443/maps/place/Fake"
        )
        rejected.forEach { url ->
            assertNull(importFailure { LocalPlaceImporter.extractGooglePlace(url) }.candidate)
        }
        assertNull(importFailure {
            LocalPlaceImporter.extractNaverPlace(
                "<meta property='og:title' content='가짜 장소'>",
                "https://map.naver.com.evil.test/p/entry/place/12345"
            )
        }.candidate)
    }

    private fun importFailure(block: () -> Unit): PlaceImportException {
        val exception = runCatching(block).exceptionOrNull()
        assertTrue("Expected an editable/manual import failure but got $exception", exception is PlaceImportException)
        return exception as PlaceImportException
    }
}
