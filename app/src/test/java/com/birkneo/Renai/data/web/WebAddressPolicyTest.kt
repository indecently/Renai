package com.birkneo.Renai.data.web

import java.net.InetAddress
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebAddressPolicyTest {

    @Test
    fun acceptsOnlyHttpUrlsWithoutEmbeddedCredentials() {
        assertNotNull(WebAddressPolicy.parseHttpUrl("https://example.com/article"))
        assertNotNull(WebAddressPolicy.parseHttpUrl("http://example.com:8080/page"))
        assertNull(WebAddressPolicy.parseHttpUrl("file:///etc/passwd"))
        assertNull(WebAddressPolicy.parseHttpUrl("javascript:alert(1)"))
        assertNull(WebAddressPolicy.parseHttpUrl("https://user:secret@example.com/"))
    }

    @Test
    fun rejectsPrivateLoopbackAndReservedIpv4Addresses() {
        listOf(
            "0.0.0.0",
            "10.1.2.3",
            "100.64.0.1",
            "127.0.0.1",
            "169.254.169.254",
            "172.20.0.1",
            "192.168.1.1",
            "198.18.0.1",
            "203.0.113.7",
            "224.0.0.1"
        ).forEach { address ->
            assertFalse("$address must be blocked", WebAddressPolicy.isPublicAddress(InetAddress.getByName(address)))
        }

        assertTrue(WebAddressPolicy.isPublicAddress(InetAddress.getByName("1.1.1.1")))
    }

    @Test
    fun rejectsLocalAndSpecialPurposeIpv6Addresses() {
        listOf(
            "::",
            "::1",
            "fe80::1",
            "fd00::1",
            "2001:db8::1",
            "::ffff:127.0.0.1",
            "64:ff9b::7f00:1",
            "2002:7f00:1::1"
        ).forEach { address ->
            assertFalse("$address must be blocked", WebAddressPolicy.isPublicAddress(InetAddress.getByName(address)))
        }

        assertTrue(WebAddressPolicy.isPublicAddress(InetAddress.getByName("2606:4700:4700::1111")))
    }

    @Test
    fun refusesHostsThatResolveToLoopback() {
        val result = runCatching { WebAddressPolicy.resolvePublicHost("127.0.0.1") }
        assertTrue(result.isFailure)
    }

    @Test
    fun webFetcherRejectsPrivateAddressesBeforeConnecting() {
        val result = WebBrowsingManager(OkHttpClient()).fetchRawHtml("http://127.0.0.1:8080/private")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("private or reserved") == true)
    }

    @Test
    fun readsOnlyTheConfiguredResponseLimit() {
        val body = "<article>é</article>".toResponseBody("text/html; charset=utf-8".toMediaType())
        assertTrue(readBoundedResponseBody(body, 64, "too large").contains("é"))

        val oversized = "0123456789".toResponseBody("text/plain".toMediaType())
        val result = runCatching { readBoundedResponseBody(oversized, 5, "page limit") }
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("page limit") == true)

        val chunked = object : ResponseBody() {
            private val content = Buffer().writeUtf8("0123456789")
            override fun contentType() = "text/plain".toMediaType()
            override fun contentLength() = -1L
            override fun source() = content
        }
        assertTrue(runCatching { readBoundedResponseBody(chunked, 5, "stream limit") }.isFailure)
    }
}
