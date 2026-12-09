package edu.sswu.harudam.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.StatFs
import edu.sswu.harudam.model.PlaceDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.BufferedInputStream
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

data class PlaceCatalogInfo(val count: Long, val date: String) {
    val summary: String get() = "전국 상가 ${String.format(Locale.KOREA, "%,d", count)}곳 · ${date.replace('-', '.')} 기준 · 오프라인 검색"
}

/** Separate read-only public-data catalog. Never opens the user's Room travel database. */
class OfflinePlaceCatalog(context: Context, private val fileName: String = "harudam-place-catalog.db",
    private val useBundledCatalog: Boolean = fileName == "harudam-place-catalog.db") {
    private val context = context.applicationContext
    private val destination get() = File(context.filesDir, fileName)
    private val mutex = Mutex()

    companion object {
        private val bundledInstallMutex = Mutex()
        private const val BUNDLED_DATABASE_BYTES = 1_039_372_288L
        private const val BUNDLED_DATABASE_SHA256 = "aa9ead164096112f01a1b6951e2fdc7ff414f4263b0063f7e63f2f87bdc5b293"
        private const val MAX_FILE_BYTES = 1_600_000_000L
        internal fun normalize(value: String): String =
            Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
                .filter { it.isLetterOrDigit() }

        internal fun terms(query: String): List<String> = query.trim().split(Regex("\\s+"))
            .map(::normalize).filter { it.isNotBlank() }.distinct()

        internal fun matchExpression(terms: List<String>): String = terms.flatMap { term ->
            if (term.length == 1) listOf(term) else term.windowed(2)
        }.distinct().take(12).joinToString(" ") { "\"$it\"" }
    }

    suspend fun info(): PlaceCatalogInfo? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!destination.isFile) null else open(destination).use { readInfo(it) }
        }
    }

    private suspend fun ensureBundledCatalog(onProgress: suspend (Int) -> Unit) {
        if (!useBundledCatalog || destination.isFile) return
        bundledInstallMutex.withLock {
            if (destination.isFile) return@withLock
            onProgress(0)
            check(StatFs(context.filesDir.path).availableBytes > BUNDLED_DATABASE_BYTES + 64L * 1024 * 1024) {
                "첫 장소 검색에 약 1.1GB의 여유 공간이 필요해요. 기기 공간을 확보한 뒤 다시 검색해 주세요."
            }
            context.assets.open("places/catalog.zip").use { asset ->
                ZipInputStream(BufferedInputStream(asset, 256 * 1024)).use { zip ->
                    val entry = zip.nextEntry
                    check(entry != null && entry.name == "Harudam-places-KR-20260930.db") {
                        "앱에 포함된 장소 데이터를 읽지 못했어요. 최신 앱을 다시 설치해 주세요."
                    }
                    install(zip, BUNDLED_DATABASE_SHA256) { copied ->
                        onProgress((copied * 100 / BUNDLED_DATABASE_BYTES).toInt().coerceIn(0, 99))
                    }
                }
            }
            onProgress(100)
        }
    }

    suspend fun search(query: String, onProgress: suspend (Int) -> Unit = {}): List<PlaceDraft> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        require(trimmed.length in 2..100) { "검색어를 2~100자로 입력해 주세요." }
        val terms = terms(trimmed)
        require(terms.isNotEmpty() && terms.size <= 8) { "지역과 장소 이름을 간단히 입력해 주세요." }
        ensureBundledCatalog(onProgress)
        mutex.withLock {
            check(destination.isFile) { "장소 데이터를 준비하지 못했어요. 다시 검색해 주세요." }
            currentCoroutineContext().ensureActive()
            open(destination).use { db ->
                readInfo(db)
                val filters = terms.joinToString(" AND ") { "(p.name_key LIKE ? OR p.address_key LIKE ?)" }
                val sql = """
                    SELECT p.id, p.name, p.address, p.latitude, p.longitude
                    FROM catalog_fts f JOIN catalog_places p ON p.rowid = f.docid
                    WHERE catalog_fts MATCH ? AND $filters
                    ORDER BY CASE WHEN p.name_key = ? THEN 0 WHEN p.name_key = ? THEN 1
                        WHEN p.name_key LIKE ? THEN 2 ELSE 3 END, length(p.name), p.id
                    LIMIT 20
                """.trimIndent()
                val args = mutableListOf(matchExpression(terms))
                terms.forEach { term -> args.add("%$term%"); args.add("%$term%") }
                args.add(normalize(trimmed)); args.add(terms.last()); args.add(terms.last() + "%")
                db.rawQuery(sql, args.toTypedArray()).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            currentCoroutineContext().ensureActive()
                            val lat = cursor.getDouble(3)
                            val lng = cursor.getDouble(4)
                            if (lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0) {
                                add(PlaceDraft(id = cursor.getString(0), name = cursor.getString(1),
                                    address = cursor.getString(2), latitude = lat, longitude = lng))
                            }
                        }
                    }
                }
            }
        }
    }

    suspend fun importFile(uri: Uri): PlaceCatalogInfo = withContext(Dispatchers.IO) {
        val input = checkNotNull(context.contentResolver.openInputStream(uri)) { "데이터 파일을 열 수 없어요." }
        BufferedInputStream(input).use { buffered ->
            buffered.mark(4)
            val signature = ByteArray(4)
            val count = buffered.read(signature)
            buffered.reset()
            if (count == 4 && signature.contentEquals(byteArrayOf(0x50, 0x4b, 0x03, 0x04))) {
                ZipInputStream(buffered).use { zip ->
                    repeat(5) {
                        val entry = zip.nextEntry ?: error("ZIP 안에 하루담 장소 .db 파일이 없어요.")
                        if (!entry.isDirectory && !entry.name.contains('/') && !entry.name.contains('\\') &&
                            entry.name.matches(Regex("Harudam-places-KR-\\d{8}\\.db"))) {
                            return@withContext install(zip)
                        }
                        var skipped = 0
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            skipped += read
                            require(skipped <= 1024 * 1024) { "하루담 장소 데이터 ZIP을 선택해 주세요." }
                        }
                        zip.closeEntry()
                    }
                    error("하루담 장소 데이터 ZIP을 선택해 주세요.")
                }
            } else install(buffered)
        }
    }

    internal suspend fun install(input: InputStream, expectedSha256: String? = null,
        onProgress: suspend (Long) -> Unit = {}): PlaceCatalogInfo = withContext(Dispatchers.IO) {
        mutex.withLock {
            val temporary = File(context.filesDir, ".catalog-${UUID.randomUUID()}.tmp")
            try {
                val available = StatFs(context.filesDir.path).availableBytes
                var copied = 0L
                var reported = 0L
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied += count
                        require(copied <= MAX_FILE_BYTES) { "장소 데이터 파일은 최대 1.6GB까지 지원해요." }
                        check(copied + 32 * 1024 * 1024 < available) { "장소 데이터를 저장할 기기 공간이 부족해요." }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        if (copied - reported >= 16L * 1024 * 1024) {
                            onProgress(copied)
                            reported = copied
                        }
                    }
                }
                if (expectedSha256 != null) {
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    check(actual == expectedSha256) { "앱의 장소 데이터가 손상됐어요. 최신 앱을 다시 설치해 주세요." }
                }
                require(copied >= 4096) { "올바른 SQLite 장소 데이터 파일을 선택해 주세요." }
                val info = open(temporary).use { db ->
                    verifyIntegrity(db, deepCheck = expectedSha256 == null)
                    val info = readInfo(db)
                    if (expectedSha256 == null) {
                        val count = db.rawQuery("SELECT COUNT(*) FROM catalog_places", null).use { it.moveToFirst(); it.getLong(0) }
                        check(count == info.count) { "장소 데이터의 개수 정보가 일치하지 않아요." }
                        val indexed = db.rawQuery("SELECT COUNT(*) FROM catalog_fts_docsize", null).use { it.moveToFirst(); it.getLong(0) }
                        check(indexed == count) { "장소 검색 색인의 개수가 일치하지 않아요." }
                        val regions = db.rawQuery("SELECT COUNT(DISTINCT region) FROM catalog_places", null).use { it.moveToFirst(); it.getInt(0) }
                        check(regions >= 16) { "전국 데이터가 들어 있는 하루담 파일을 선택해 주세요." }
                    } else {
                        // Exact SHA-256 of the shipped, prevalidated DB replaces redundant
                        // full-table scans. Still verify Android FTS compatibility below.
                        check(info.count == 2_753_772L) { "앱의 장소 데이터 개수가 일치하지 않아요." }
                    }
                    // A real MATCH checks FTS compatibility before replacing a working catalog.
                    db.rawQuery("SELECT docid FROM catalog_fts WHERE catalog_fts MATCH ? LIMIT 1", arrayOf("\"서울\"")).use { it.moveToFirst() }
                    db.rawQuery("SELECT rowid, name_key FROM catalog_places ORDER BY rowid LIMIT 3", null).use { sample ->
                        while (sample.moveToNext()) {
                            val token = sample.getString(1).take(2)
                            val found = db.rawQuery("SELECT docid FROM catalog_fts WHERE catalog_fts MATCH ? AND docid = ? LIMIT 1",
                                arrayOf("\"$token\"", sample.getLong(0).toString())).use { it.moveToFirst() }
                            check(found) { "장소 데이터와 검색 색인이 일치하지 않아요." }
                        }
                    }
                    info
                }
                currentCoroutineContext().ensureActive()
                check(temporary.renameTo(destination)) { "장소 데이터 파일을 교체하지 못했어요." }
                info
            } finally {
                temporary.delete()
            }
        }
    }

    private fun open(file: File): SQLiteDatabase {
        return try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
        } catch (exception: Exception) {
            throw IllegalStateException("장소 데이터 파일을 읽지 못했어요. 하루담용 .db 파일을 선택해 주세요.", exception)
        }
    }

    private fun verifyIntegrity(db: SQLiteDatabase, deepCheck: Boolean = true) {
        val schema = db.rawQuery("SELECT sql FROM sqlite_master WHERE name = 'catalog_fts' AND type = 'table'", null)
            .use { if (it.moveToFirst()) it.getString(0).lowercase(Locale.ROOT) else "" }
        check(schema.contains("using fts4") && Regex("content\\s*=\\s*['\"]{2}").containsMatchIn(schema)) {
            "지원하지 않는 장소 검색 색인이에요."
        }
        if (!deepCheck) return
        // SQLite 3.44+ before ca8de9a304 reports this exact false positive for every
        // valid contentless FTS4 table. Scan ALL results, rejecting every other error;
        // also verify doc counts and actual MATCH samples before installing the file.
        // https://sqlite.org/bugs/info/442c6e4a5af8adc63c91e5eebb980e7405d8f859538f4897231e7b5617e13be8
        val warningPrefix = "unable to validate the inverted index for FTS4 table main.catalog_fts: "
        val knownWarnings = setOf(warningPrefix + "SQL logic error", warningPrefix + "attempt to write a readonly database")
        db.rawQuery("PRAGMA quick_check", null).use { cursor ->
            check(cursor.moveToFirst()) { "데이터 무결성을 확인하지 못했어요." }
            do {
                val result = cursor.getString(0)
                check(result == "ok" || result in knownWarnings) { "장소 데이터 파일이 손상됐어요. 다시 내려받아 주세요." }
            } while (cursor.moveToNext())
        }
    }

    private fun readInfo(db: SQLiteDatabase): PlaceCatalogInfo {
        check(db.version == 1) { "지원하지 않는 장소 데이터 버전이에요." }
        val values = db.rawQuery("SELECT key, value FROM catalog_meta", null).use { cursor ->
            buildMap { while (cursor.moveToNext()) { check(size < 20); put(cursor.getString(0), cursor.getString(1)) } }
        }
        check(values["format"] == "harudam-place-catalog-v1") { "하루담용 장소 데이터 파일이 아니에요." }
        val count = values["record_count"]?.toLongOrNull()
        check(count != null && count in 16L..5_000_000L) { "장소 데이터 개수를 확인할 수 없어요." }
        val date = values["dataset_date"].orEmpty()
        check(Regex("\\d{4}-\\d{2}-\\d{2}").matches(date)) { "데이터 기준일을 확인할 수 없어요." }
        check(JSONObject(values["regions"].orEmpty()).length() >= 16) { "전국 데이터 파일을 선택해 주세요." }
        return PlaceCatalogInfo(count, date)
    }
}
