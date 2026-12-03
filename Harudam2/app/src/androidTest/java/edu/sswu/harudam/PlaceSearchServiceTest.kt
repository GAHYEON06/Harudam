package edu.sswu.harudam

import androidx.test.ext.junit.runners.AndroidJUnit4
import edu.sswu.harudam.util.PlaceSearchService
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class PlaceSearchServiceTest {
    private val valid = """{"type":"Feature","geometry":{"type":"Point","coordinates":[126.977,37.5796]},"properties":{"osm_type":"W","osm_id":123,"name":"경복궁","country":"대한민국","city":"서울"}}"""

    @Test fun resultsUseProviderCoordinatesAndStableIdsAndDiscardBadFeatures() = runBlocking {
        val count = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            count.incrementAndGet()
            assertEquals("경복궁", chain.request().url.queryParameter("q"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"features":[$valid,$valid,{"geometry":{"type":"Point","coordinates":[999,999]},"properties":{"name":"가짜 좌표"}}]}""".toResponseBody()).build()
        }.build()
        val service = PlaceSearchService(client)
        val result = service.search(" 경복궁 ")
        assertEquals(1, result.size)
        assertEquals("osm:way:123", result.single().id)
        assertEquals(37.5796, result.single().latitude!!, 0.00001)
        assertEquals("https://www.openstreetmap.org/way/123", result.single().sourceUrl)
        assertEquals(result, service.search("경복궁"))
        assertEquals(1, count.get())
    }

    @Test fun throttlingAndMalformedPayloadsAreErrorsNotSyntheticPlaces() = runBlocking {
        for ((code, body) in listOf(429 to "{}", 200 to "invalid json")) {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                    .body(body.toResponseBody()).build()
            }.build()
            try { PlaceSearchService(client).search("경복궁"); fail("Expected provider error") }
            catch (expected: Exception) { assertNotNull(expected.message) }
        }
    }
}
