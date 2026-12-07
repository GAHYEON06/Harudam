package edu.sswu.harudam

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.sswu.harudam.local.OfflinePlaceCatalog
import edu.sswu.harudam.util.MapLocationResolver
import edu.sswu.harudam.util.asMapTravelPlace
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class OfflinePlaceCatalogTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val regions = listOf("서울특별시", "부산광역시", "대구광역시", "인천광역시", "광주광역시", "대전광역시", "울산광역시", "세종특별자치시", "경기도", "강원특별자치도", "충청북도", "충청남도", "전북특별자치도", "전라남도", "경상북도", "경상남도", "제주특별자치도")

    private fun fixture(): File {
        val file = File(context.cacheDir, "catalog-fixture-${UUID.randomUUID()}.db")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.version = 1
            db.execSQL("CREATE TABLE catalog_meta(key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE catalog_places(rowid INTEGER PRIMARY KEY,id TEXT UNIQUE NOT NULL,name TEXT NOT NULL,address TEXT NOT NULL,latitude REAL NOT NULL,longitude REAL NOT NULL,name_key TEXT NOT NULL,address_key TEXT NOT NULL,region TEXT NOT NULL)")
            db.execSQL("CREATE VIRTUAL TABLE catalog_fts USING fts4(name_grams,address_grams,content='',tokenize=unicode61)")
            val regionJson = JSONObject()
            regions.forEachIndexed { index, region ->
                val name = if (index == 0) "본크레페" else "테스트매장$index"
                val address = "$region 테스트로 1"
                val n = OfflinePlaceCatalog.normalize(name)
                val a = OfflinePlaceCatalog.normalize(address)
                db.execSQL("INSERT INTO catalog_places VALUES(?,?,?,?,?,?,?,?,?)", arrayOf<Any>(index + 1, "semas:fixture$index", name, address, 37.592, 127.0181, n, a, region))
                db.execSQL("INSERT INTO catalog_fts(docid,name_grams,address_grams) VALUES(?,?,?)",
                    arrayOf<Any>(index + 1, (n.windowed(2) + n.map { it.toString() }).distinct().joinToString(" "), a.windowed(2).distinct().joinToString(" ")))
                regionJson.put(region, 1)
            }
            mapOf("format" to "harudam-place-catalog-v1", "dataset_date" to "2026-09-30", "record_count" to "17", "regions" to regionJson.toString()).forEach { (key, value) ->
                db.execSQL("INSERT INTO catalog_meta VALUES(?,?)", arrayOf(key, value))
            }
        }
        return file
    }

    @Test fun importSearchRegionFilterWhitespaceAndReopenUseLocalSqlite() = runBlocking {
        val name = "catalog-${UUID.randomUUID()}.db"
        val source = fixture()
        try {
            val catalog = OfflinePlaceCatalog(context, name)
            assertNull(catalog.info())
            assertEquals(17L, catalog.importFile(Uri.fromFile(source)).count)
            for (query in listOf("본크레페", "본 크레페", "크레페", "서울 본크레페")) {
                val result = catalog.search(query)
                assertEquals(query, 1, result.size)
                assertEquals("본크레페", result.single().name)
                assertEquals(37.592, result.single().latitude!!, 0.00001)
                assertEquals("", result.single().sourceUrl)
            }
            assertTrue(catalog.search("부산 본크레페").isEmpty())
            assertEquals("본크레페", OfflinePlaceCatalog(context, name).search("본크레페").single().name)
            val place = catalog.search("본크레페").single().asMapTravelPlace()
            val url = Uri.parse(MapLocationResolver.googleMapsUrl(place))
            assertEquals("www.google.com", url.host)
            assertEquals("1", url.getQueryParameter("api"))
            assertEquals("37.592,127.0181", url.getQueryParameter("query"))
        } finally { source.delete(); File(context.filesDir, name).delete() }
    }

    @Test fun invalidReplacementKeepsWorkingCatalogAndZipCanBeImportedDirectly() = runBlocking {
        val name = "catalog-${UUID.randomUUID()}.db"
        val source = fixture()
        val zip = File(context.cacheDir, "catalog-${UUID.randomUUID()}.zip")
        try {
            ZipOutputStream(zip.outputStream()).use { output ->
                output.putNextEntry(ZipEntry("Harudam-places-KR-20260930.db"))
                source.inputStream().use { it.copyTo(output) }
                output.closeEntry()
            }
            val catalog = OfflinePlaceCatalog(context, name)
            assertEquals(17L, catalog.importFile(Uri.fromFile(zip)).count)
            try { catalog.install(ByteArrayInputStream(ByteArray(8192))); fail("Invalid DB must fail") }
            catch (_: Exception) { /* Existing catalog must still be usable. */ }
            assertEquals("본크레페", catalog.search("본크레페").single().name)
            SQLiteDatabase.openOrCreateDatabase(source, null).use {
                it.execSQL("DELETE FROM catalog_fts_docsize WHERE docid = 1")
            }
            try { catalog.importFile(Uri.fromFile(source)); fail("Mismatched FTS index must fail") }
            catch (_: Exception) { /* Narrow SQLite compatibility handling must not skip validation. */ }
            assertEquals("본크레페", catalog.search("본크레페").single().name)
            assertFalse(context.filesDir.listFiles().orEmpty().any { it.name.startsWith(".catalog-") })
        } finally { source.delete(); zip.delete(); File(context.filesDir, name).delete() }
    }

    @Test fun actualNationwidePackContainsBonCrepeAndGreekStores() = runBlocking {
        assumeTrue("Opt-in: copy the actual public catalog into app files first",
            InstrumentationRegistry.getArguments().getString("realCatalog") == "true")
        val catalog = OfflinePlaceCatalog(context)
        val info = checkNotNull(catalog.info())
        assertTrue(info.count > 2_000_000)
        val bon = catalog.search("본크레페")
        assertTrue(bon.any { it.name == "본크레페" && it.address.contains("성북구") })
        val greek = catalog.search("그릭")
        assertTrue(greek.isNotEmpty())
        assertTrue(greek.all { it.latitude != null && it.longitude != null })
        assertTrue(catalog.search("서울 본크레페").isNotEmpty())
        println("REAL_CATALOG count=${info.count}, bon=${bon.map { it.name }}, greek=${greek.take(3).map { it.name }}")
    }
}
