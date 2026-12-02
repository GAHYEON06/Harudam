package edu.sswu.harudam

import androidx.test.ext.junit.runners.AndroidJUnit4
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.TravelPlace
import edu.sswu.harudam.util.MapLocation
import edu.sswu.harudam.util.MapLocationResolver
import edu.sswu.harudam.util.asMapTravelPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.URI
import java.net.URLDecoder

/** No native MapView, location permission, Geocoder request, account, or external app is used. */
@RunWith(AndroidJUnit4::class)
class MapLocationResolverTest {
    @Test
    fun savedCoordinatesTakePrecedenceOverUrlCameraAndAddress() {
        val place = place(
            latitude = 37.5, longitude = 127.0,
            address = "서울특별시 성북구 테스트로 10",
            source = "https://www.google.com/maps/search/?api=1&query=1,2"
        )
        assertEquals(MapLocation(37.5, 127.0), MapLocationResolver.directLocation(place))
    }

    @Test
    fun explicitApiOnePinIsUsedButCameraCenterAndBroadQueriesAreNotPins() {
        assertEquals(MapLocation(37.5, 127.0), MapLocationResolver.directLocation(place(
            source = "https://www.google.com/maps/search/?api=1&query=37.5%2C127.0"
        )))
        listOf(
            "https://www.google.com/maps/place/Seoul+Tower/@37.5,127.0,16z?ll=37.5,127.0&center=37.5,127.0",
            "https://www.google.com/maps/search/?query=37.5,127.0",
            "https://www.google.com/maps/search/?api=1&query=Seoul",
            "https://www.google.com/maps/search/?api=1&query=37.5,127.0&query_place_id=ChIJfixture",
            "https://www.google.com.evil.test/maps/search/?api=1&query=37.5,127.0"
        ).forEach { assertNull(MapLocationResolver.directLocation(place(source = it))) }
    }

    @Test
    fun invalidOrIncompleteCoordinatesNeverProduceAnInventedPin() {
        listOf(
            place(latitude = Double.NaN, longitude = 127.0),
            place(latitude = 37.5, longitude = null),
            place(latitude = 91.0, longitude = 127.0),
            place(latitude = 37.5, longitude = Double.POSITIVE_INFINITY)
        ).forEach { assertNull(MapLocationResolver.directLocation(it)) }
    }

    @Test
    fun geocoderEligibilityRequiresSpecificAddressRatherThanNameOrCity() {
        assertFalse(MapLocationResolver.isSpecificAddress("테스트박물관"))
        assertFalse(MapLocationResolver.isSpecificAddress("서울특별시"))
        assertFalse(MapLocationResolver.isSpecificAddress("서울특별시 성북구"))
        assertFalse(MapLocationResolver.isSpecificAddress(""))
        assertTrue(MapLocationResolver.isSpecificAddress("서울특별시 성북구 동소문로20다길 30"))
        assertTrue(MapLocationResolver.isSpecificAddress("10 Downing Street, London"))
    }

    @Test
    fun externalGoogleMapsSearchUsesAddressWithoutConvertingItIntoCoordinates() {
        val address = "서울특별시 성북구 동소문로20다길 30"
        val url = MapLocationResolver.googleMapsUrl(place(address = address))!!
        val uri = URI(url)
        val query = uri.rawQuery.split('&').associate {
            val pair = it.split('=', limit = 2)
            pair[0] to URLDecoder.decode(pair[1], "UTF-8")
        }
        assertEquals("www.google.com", uri.host)
        assertEquals("1", query["api"])
        assertEquals(address, query["query"])
        assertNull(MapLocationResolver.directLocation(place(address = address)))
    }

    @Test
    fun originalGoogleShareOpensOriginalAndGenericNaverLinkDoesNotInventSearchLocation() {
        val google = "https://maps.app.goo.gl/mCi62krRTnpfK8ss7?g_st=ac"
        assertEquals(google, MapLocationResolver.googleMapsUrl(place(source = google)))
        val generic = place(name = "네이버 지도 링크", source = "https://naver.me/Fkas8t2L")
        assertEquals("https://www.google.com/maps/", MapLocationResolver.googleMapsUrl(generic))
        assertEquals("https://naver.me/Fkas8t2L", MapLocationResolver.originalUrl(generic))
        assertNull(MapLocationResolver.originalUrl(place(source = "javascript:alert(1)")))
        assertNull(MapLocationResolver.originalUrl(place(source = "http://127.0.0.1/")))
    }

    @Test
    fun creationDraftConversionKeepsIdentityAndUnknownCoordinates() {
        val draft = PlaceDraft(
            id = "draft-1", name = "테스트장소", category = "OTHER",
            address = "서울특별시 테스트로 10", sourceUrl = "https://example.com/"
        )
        val converted = draft.asMapTravelPlace()
        assertEquals(draft.id, converted.id)
        assertEquals(draft.name, converted.name)
        assertEquals(draft.address, converted.address)
        assertEquals(draft.sourceUrl, converted.sourceUrl)
        assertNull(converted.latitude)
        assertNull(converted.longitude)
        assertNull(converted.visitDate)
    }

    private fun place(
        name: String = "테스트장소", address: String = "", source: String = "",
        latitude: Double? = null, longitude: Double? = null
    ) = TravelPlace(
        id = "place-1", name = name, address = address, category = "OTHER", sourceUrl = source,
        latitude = latitude, longitude = longitude, visitDate = null, visitOrder = null,
        note = "", visitTime = null
    )
}
