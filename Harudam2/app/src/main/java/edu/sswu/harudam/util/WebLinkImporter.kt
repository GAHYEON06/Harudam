package edu.sswu.harudam.util

import edu.sswu.harudam.model.PlaceDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** Optional, bounded public-page preview. Jsoup only parses bytes; no scripts/assets are executed. */
object WebLinkImporter {
    private const val MAX_BYTES = 1024 * 1024
    private const val DEADLINE_NANOS = 15_000_000_000L
    private class UnsafeWebLinkException : UnknownHostException("공개 웹사이트 링크만 사용할 수 있어요.")
    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                validateResolvedAddresses(hostname, Dns.SYSTEM.lookup(hostname))
        })
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun importLink(url: String): List<PlaceDraft> = withContext(Dispatchers.IO) {
        val source = WebLinkInput.extract(url)
            ?: throw IllegalArgumentException("공개 http 또는 https 웹사이트 링크를 입력해 주세요.")
        val fallback = previewFromHtml(source, "")
        try {
            listOf(fetchPreview(source))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: UnsafeWebLinkException) {
            throw IllegalArgumentException("기기 내부 또는 사설 네트워크로 이동하는 링크는 추가할 수 없어요.")
        } catch (_: IOException) {
            // A blocked/missing HTML preview does not remove an otherwise usable public link.
            currentCoroutineContext().ensureActive()
            listOf(fallback)
        }
    }

    private suspend fun fetchPreview(source: String): PlaceDraft {
        val context = currentCoroutineContext()
        val deadline = System.nanoTime() + DEADLINE_NANOS
        var target = source
        repeat(5) { hop ->
            context.ensureActive()
            target = WebLinkInput.normalize(target) ?: throw UnsafeWebLinkException()
            val left = (deadline - System.nanoTime()) / 1_000_000
            if (left <= 0) throw SocketTimeoutException("web preview timeout")
            val request = Request.Builder().url(target)
                .header("Accept", "text/html,application/xhtml+xml")
                .header("User-Agent", "Harudam-LinkPreview/1.0")
                .get().build()
            val call = client.newCall(request)
            call.timeout().timeout(left, TimeUnit.MILLISECONDS)
            call.awaitResponse().use { response ->
                if (response.code in setOf(301, 302, 303, 307, 308)) {
                    val location = response.header("Location")
                    if (location.isNullOrBlank() || hop == 4) throw IOException("web redirect limit")
                    target = redirectTarget(target, location)
                } else {
                    if (!response.isSuccessful) throw IOException("web preview response unavailable")
                    val body = response.body ?: throw IOException("empty web preview")
                    val type = body.contentType()
                    if (type?.type != "text" || type.subtype != "html") {
                        if (type?.type != "application" || type.subtype != "xhtml+xml") {
                            throw IOException("not an HTML preview")
                        }
                    }
                    if (body.contentLength() > MAX_BYTES) throw IOException("web preview size limit")
                    val bytes = ByteArrayOutputStream()
                    body.byteStream().use { input ->
                        val buffer = ByteArray(8_192)
                        while (true) {
                            context.ensureActive()
                            if (System.nanoTime() >= deadline) throw SocketTimeoutException("web preview timeout")
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (bytes.size() + count > MAX_BYTES) throw IOException("web preview size limit")
                            bytes.write(buffer, 0, count)
                        }
                    }
                    context.ensureActive()
                    val document = Jsoup.parse(
                        ByteArrayInputStream(bytes.toByteArray()),
                        type?.charset()?.name(), target
                    )
                    val title = document.selectFirst("meta[property=og:title]")?.attr("content")
                        ?.takeIf { it.isNotBlank() } ?: document.title()
                    return draft(source, title)
                }
            }
        }
        throw IOException("web redirect limit")
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, exception: IOException) {
                if (continuation.isActive) continuation.resumeWithException(exception)
            }
            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response, onCancellation = { _, value, _ -> value.close() })
            }
        })
    }

    internal fun redirectTarget(current: String, location: String): String {
        val target = current.toHttpUrl().resolve(location)?.toString()
            ?: throw UnsafeWebLinkException()
        return WebLinkInput.normalize(target) ?: throw UnsafeWebLinkException()
    }

    internal fun validateResolvedAddresses(host: String, addresses: List<InetAddress>): List<InetAddress> {
        if (!WebLinkInput.isPublicHost(host) || addresses.isEmpty() ||
            addresses.any { !WebLinkInput.isPublicAddress(it) }
        ) throw UnsafeWebLinkException()
        // OkHttp connects to these exact validated addresses; it does not perform a second DNS lookup.
        return addresses
    }

    internal fun previewFromHtml(source: String, html: String): PlaceDraft {
        val normalized = WebLinkInput.normalize(source) ?: throw UnsafeWebLinkException()
        val document = Jsoup.parse(html, normalized)
        val title = document.selectFirst("meta[property=og:title]")?.attr("content")
            ?.takeIf { it.isNotBlank() } ?: document.title()
        return draft(normalized, title)
    }

    private fun draft(source: String, title: String): PlaceDraft {
        val host = source.toHttpUrl().host
        val name = Jsoup.parseBodyFragment(title).text()
            .replace(Regex("[\\p{Cc}\\p{Cf}]+"), " ")
            .replace(Regex("\\s+"), " ").trim().take(100)
            .ifBlank { host.take(100) }
        return PlaceDraft(
            id = UUID.randomUUID().toString(), name = name,
            category = "OTHER", address = "", latitude = null, longitude = null,
            sourceUrl = source
        )
    }
}
