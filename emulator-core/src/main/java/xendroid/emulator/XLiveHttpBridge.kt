package xendroid.emulator

import androidx.annotation.Keep
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@Keep
class HttpResponse(
    @JvmField val statusCode: Int,
    @JvmField val body: ByteArray,
    @JvmField val error: String?
)

@Keep
object XLiveHttpBridge {

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val FORM_BINARY_MEDIA_TYPE = "application/x-www-form-urlencoded".toMediaType()
    private const val USER_AGENT = "xenia"

    private val client: OkHttpClient = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @JvmStatic
    fun cancelAll() {
        client.dispatcher.cancelAll()
    }

    private fun normalizeUrl(url: String): String {
        val trimmed = url.trim()
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    private fun clientWithTimeout(timeoutSec: Int): OkHttpClient {
        if (timeoutSec <= 0) return client
        val sec = timeoutSec.toLong()
        return client.newBuilder()
            .connectTimeout(minOf(sec, 10L), TimeUnit.SECONDS)
            .readTimeout(sec, TimeUnit.SECONDS)
            .writeTimeout(sec, TimeUnit.SECONDS)
            .callTimeout(sec, TimeUnit.SECONDS)
            .build()
    }

    private fun executeRequest(httpClient: OkHttpClient, request: Request): HttpResponse {
        return try {
            httpClient.newCall(request).execute().use { response ->
                val bytes = response.body?.bytes() ?: ByteArray(0)
                HttpResponse(response.code, bytes, null)
            }
        } catch (t: Throwable) {
            HttpResponse(0, ByteArray(0), t.message ?: t.javaClass.simpleName)
        }
    }

    @JvmStatic
    fun get(url: String, timeoutSec: Int): HttpResponse {
        val normalized = normalizeUrl(url)
        val request = Request.Builder()
            .url(normalized)
            .get()
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, application/octet-stream, */*")
            .build()
        return executeRequest(clientWithTimeout(timeoutSec), request)
    }

    @JvmStatic
    fun postJson(url: String, jsonBody: String): HttpResponse {
        val normalized = normalizeUrl(url)
        val body = jsonBody.toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(normalized)
            .post(body)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        return executeRequest(client, request)
    }

    @JvmStatic
    fun postBinary(url: String, data: ByteArray): HttpResponse {
        val normalized = normalizeUrl(url)
        val body = data.toRequestBody(FORM_BINARY_MEDIA_TYPE)
        val request = Request.Builder()
            .url(normalized)
            .post(body)
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .build()
        return executeRequest(client, request)
    }

    @JvmStatic
    fun delete(url: String): HttpResponse {
        val normalized = normalizeUrl(url)
        val request = Request.Builder()
            .url(normalized)
            .delete()
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .build()
        val delClient = client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
        return executeRequest(delClient, request)
    }

    @JvmStatic
    fun heartbeat(url: String): Boolean {
        val normalized = normalizeUrl(url)
        val request = Request.Builder()
            .url(normalized)
            .head()
            .header("User-Agent", USER_AGENT)
            .build()
        val hbClient = client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
        return try {
            hbClient.newCall(request).execute().use { response ->
                response.code in 200..399
            }
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun getMulti(urls: Array<String>, timeoutSec: Int): Array<HttpResponse> {
        if (urls.isEmpty()) return emptyArray()
        val results = Array(urls.size) { HttpResponse(0, ByteArray(0), "Not executed") }
        val latch = CountDownLatch(urls.size)
        val httpClient = clientWithTimeout(timeoutSec)

        for (i in urls.indices) {
            val normalized = try {
                normalizeUrl(urls[i])
            } catch (t: Throwable) {
                results[i] = HttpResponse(0, ByteArray(0), t.message ?: "Invalid URL")
                latch.countDown()
                continue
            }
            val request = try {
                Request.Builder()
                    .url(normalized)
                    .get()
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/octet-stream, */*")
                    .build()
            } catch (t: Throwable) {
                results[i] = HttpResponse(0, ByteArray(0), t.message ?: "Invalid URL")
                latch.countDown()
                continue
            }

            httpClient.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    results[i] = HttpResponse(0, ByteArray(0), e.message ?: e.javaClass.simpleName)
                    latch.countDown()
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        val bytes = try {
                            res.body?.bytes() ?: ByteArray(0)
                        } catch (t: Throwable) {
                            results[i] = HttpResponse(res.code, ByteArray(0), t.message)
                            latch.countDown()
                            return
                        }
                        results[i] = HttpResponse(res.code, bytes, null)
                    }
                    latch.countDown()
                }
            })
        }

        latch.await()
        return results
    }
}
