package edu.sswu.harudam.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceLinkInputTest {
    @Test fun naverSharedTextExtractsUrlInsteadOfNameOrAddress() {
        assertEquals("https://naver.me/5X9Dpg4R", PlaceLinkInput.extract(
            "[네이버 지도]\n일등가\n부산 해운대구 달맞이길 30\nhttps://naver.me/5X9Dpg4R"))
    }
    @Test fun plainNameAndAddressAreNotUrls() {
        assertNull(PlaceLinkInput.extract("일등가"))
        assertNull(PlaceLinkInput.extract("부산광역시 해운대구 달맞이길 30"))
    }
    @Test fun actualNaverShareRedirectIsAnIndividualPlaceUrl() {
        val url = "https://m.place.naver.com/share?id=1028859312&tabsPath=%2Fhome&appMode=detail"
        assertEquals(url, PlaceLinkInput.extract(url))
        assertNull(PlaceLinkInput.extract("https://m.place.naver.com/share?id=not-a-number"))
    }
    @Test fun normalizesSchemeHostAndDropsFragmentOnly() {
        assertEquals("https://naver.me/5X9Dpg4R", PlaceLinkInput.extract("HTTP://NAVER.ME/5X9Dpg4R#tracking"))
        val camera = "https://www.google.com/maps/place/Test/@35.1,129.1,13z/data=!3m1"
        assertEquals(camera, PlaceLinkInput.extract(camera)) // No coordinate/name inference.
    }
    @Test fun acceptsExactGoogleMapSharePaths() {
        listOf(
            "https://maps.app.goo.gl/AbC_12-xy",
            "https://goo.gl/maps/Abc123",
            "https://www.google.com/maps/place/Test",
            "https://maps.google.com/?q=place_id:ChIJ123",
            "https://google.com/maps/search/?api=1&query=Test&query_place_id=ChIJ123"
        ).forEach { assertEquals(it, PlaceLinkInput.extract(it)) }
    }
    @Test fun htmlHrefAndTrailingSharePunctuationWork() {
        assertEquals("https://www.google.com/maps/search/?api=1&query=Test", PlaceLinkInput.extract(
            "<a href=\"https://www.google.com/maps/search/?api=1&amp;query=Test\">지도 보기</a>"))
        assertEquals("https://naver.me/5X9Dpg4R", PlaceLinkInput.extract("공유 (https://naver.me/5X9Dpg4R)."))
    }
    @Test fun encodedAndroidBrowserFallbackIsExtractedWithoutExecutingIntent() {
        assertEquals("https://naver.me/5X9Dpg4R", PlaceLinkInput.extract(
            "intent://place#Intent;scheme=naver;S.browser_fallback_url=https%3A%2F%2Fnaver.me%2F5X9Dpg4R;end"))
    }
    @Test fun rejectsMaliciousHostsCredentialsPortsAndUnrelatedPaths() {
        listOf(
            "https://naver.me.evil.test/5X9Dpg4R", "https://evilnaver.com/place/123",
            "https://www.google.com.evil.test/maps/place/Test", "https://google.com/url?q=Test",
            "https://goo.gl/anything", "https://naver.me@evil.test/5X9Dpg4R",
            "https://evil.test@naver.me/5X9Dpg4R", "https://naver.me:8443/5X9Dpg4R",
            "javascript:https://naver.me/5X9Dpg4R", "https://maps.app.goo.gl/",
            "https://www.google.co.kr/maps/place/Test", "https://map.naver.com/p/search/Test"
        ).forEach { assertNull(it, PlaceLinkInput.normalize(it)) }
    }
    @Test fun neverAcceptsRelativeLinksOrOversizedInput() {
        assertNull(PlaceLinkInput.extract("naver.me/5X9Dpg4R"))
        assertNull(PlaceLinkInput.extract("/maps/place/Test"))
        assertNull(PlaceLinkInput.extract("x".repeat(LinkLimits.MAX_SHARED_TEXT_LENGTH + 1)))
    }
}
