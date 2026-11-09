package com.birkneo.Renai.data.web

import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebBrowsingManagerCacheTest {
    @Test
    fun searchCacheSeparatesRequestsWithDifferentResultLimits() {
        val requestCount = AtomicInteger()
        val html = """
            <div class="results">
              <div class="result"><a class="result__title" href="https://one.example">One</a><a class="result__snippet">First</a></div>
              <div class="result"><a class="result__title" href="https://two.example">Two</a><a class="result__snippet">Second</a></div>
            </div>
        """.trimIndent()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val manager = WebBrowsingManager(client)

        val oneResult = manager.search("same query", maxResults = 1).getOrThrow()
        val twoResults = manager.search("same query", maxResults = 4).getOrThrow()
        val cachedOneResult = manager.search("same query", maxResults = 1).getOrThrow()

        assertEquals(1, oneResult.size)
        assertEquals(2, twoResults.size)
        assertEquals(1, cachedOneResult.size)
        assertEquals(2, requestCount.get())
        assertTrue(twoResults.last().title == "Two")
    }
}
