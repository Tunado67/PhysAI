package com.github.aiedu

import com.github.aiedu.data.ByokConfig
import com.github.aiedu.data.engine.KgNode
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.remote.ByokLlmClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ByokRetryTest {
    private val config = ByokConfig(
        provider = "Gemini",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/",
        model = "gemini-2.0-flash",
        apiKey = "test-key"
    )

    @Test
    fun transientGemini503RetriesAndReturnsSuccessfulReply() = runBlocking {
        val requests = AtomicInteger()
        val delays = mutableListOf<Long>()
        val client = testClient { chain ->
            if (requests.incrementAndGet() == 1) {
                response(chain, 503, """{"error":{"message":"overloaded"}}""")
            } else {
                response(chain, 200, """{"candidates":[{"content":{"parts":[{"text":"Em hãy xác định ΔΦ trước nhé?"}]}}]}""")
            }
        }
        val notices = mutableListOf<String>()

        val result = ByokLlmClient(
            client = client,
            retryDelay = { delays += it }
        ).generateSocraticReply(
            config = config,
            targetNode = KgNode("MAG12_N4", title = "Từ thông"),
            ruleCard = null,
            tier = "T1_ORIENTATION",
            hintCount = 0,
            diagnosedCategory = null,
            diagnosedSymptom = null,
            studentMessage = "Hướng dẫn giải bài này",
            interruptedContext = null,
            problemContext = "Cuộn dây 100 vòng, từ thông tăng trong 0,02 s.",
            onStatus = { notices.add(it) }
        )

        assertEquals(2, requests.get())
        assertEquals(listOf(600L), delays)
        assertEquals(1, notices.size)
        assertNotNull(result.reply)
        assertNull(result.httpStatusCode)
    }

    @Test
    fun persistentGemini503FallsBackToMagneticFluxContext() = runBlocking {
        val requests = AtomicInteger()
        val delays = mutableListOf<Long>()
        val problem = "Một cuộn dây gồm 100 vòng. Trong 0,02 s, từ thông qua mỗi vòng tăng từ 0 đến giá trị 4.10^-3 Wb."
        val client = testClient { chain ->
            requests.incrementAndGet()
            response(chain, 503, """{"error":{"message":"overloaded"}}""")
        }

        val result = ByokLlmClient(
            client = client,
            retryDelay = { delays += it }
        ).generateSocraticReply(
            config = config,
            targetNode = KgNode("MAG12_N4", title = "Từ thông"),
            ruleCard = null,
            tier = "T1_ORIENTATION",
            hintCount = 0,
            diagnosedCategory = null,
            diagnosedSymptom = null,
            studentMessage = "Hướng dẫn giải bài này",
            interruptedContext = null,
            problemContext = problem
        )

        val fallback = SocraticReplyFormatter.serviceUnavailableFallback(
            nodeId = "MAG12_N4",
            problemContext = problem,
            fallback = "Đại lượng nào được giữ không đổi?"
        )
        assertEquals(3, requests.get())
        assertEquals(listOf(600L, 1500L), delays)
        assertNull(result.reply)
        assertEquals(503, result.httpStatusCode)
        assertTrue(result.failureReason.orEmpty().contains("HTTP 503"))
        assertTrue(fallback.contains("N = 100 vòng"))
        assertTrue(fallback.contains("Δt = 0,02 s"))
        assertTrue(fallback.contains("từ thông mỗi vòng tăng từ 0 đến 4.10^-3 Wb"))
        assertTrue(fallback.contains("|ε| = N·|ΔΦ|/Δt"))
        assertFalse(fallback.contains("đại lượng nào được giữ không đổi"))
    }

    private fun testClient(
        respond: (okhttp3.Interceptor.Chain) -> Response
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain -> respond(chain) }
        .build()

    private fun response(
        chain: okhttp3.Interceptor.Chain,
        code: Int,
        body: String
    ): Response = Response.Builder()
        .request(chain.request())
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code == 200) "OK" else "Service Unavailable")
        .body(body.toResponseBody("application/json".toMediaType()))
        .build()
}
