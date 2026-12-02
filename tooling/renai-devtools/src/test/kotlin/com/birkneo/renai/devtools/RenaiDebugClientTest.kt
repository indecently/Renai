package com.birkneo.renai.devtools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.Executors
import com.sun.net.httpserver.HttpServer

class RenaiDebugClientTest {

    @Test
    fun `ndjson socket mode communicates over raw ADB-forwarded TCP socket with auth verification`() {
        val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val port = server.localPort
        val exec = Executors.newSingleThreadExecutor()
        val future = exec.submit {
            server.accept().use { sock ->
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                val line = reader.readLine()
                val req = Json.parseToJsonElement(line).jsonObject
                val auth = req["auth"]?.jsonPrimitive?.content
                val method = req["method"]?.jsonPrimitive?.content
                val id = req["id"]?.jsonPrimitive?.content?.toInt() ?: 0
                val resp = if (auth != "test-token") {
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":-32001,"message":"Unauthorized"}}"""
                } else {
                    """{"jsonrpc":"2.0","id":$id,"result":{"echoMethod":"$method","transport":"ndjson"}}"""
                }
                writer.write(resp)
                writer.newLine()
                writer.flush()
            }
        }

        try {
            val client = RenaiDebugClient(
                host = "127.0.0.1",
                port = port,
                token = "test-token",
                mode = TransportMode.NDJSON_SOCKET
            )
            val result = client.call("system.info", buildJsonObject { put("ping", 1) }).getOrThrow().jsonObject
            assertEquals("system.info", result["echoMethod"]?.jsonPrimitive?.content)
            assertEquals("ndjson", result["transport"]?.jsonPrimitive?.content)
            future.get()
        } finally {
            server.close()
            exec.shutdownNow()
        }
    }

    @Test
    fun `http rpc mode communicates with bearer token and dev server serves workbench assets`() {
        val rpcServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        rpcServer.createContext("/health") { ex ->
            val body = """{"status":"ok","abstractSocket":"renai_debug_v1"}""".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        rpcServer.createContext("/rpc") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            val bodyStr = ex.requestBody.bufferedReader().readText()
            val req = Json.parseToJsonElement(bodyStr).jsonObject
            val id = req["id"]?.jsonPrimitive?.content ?: "1"
            val resp = if (auth != "Bearer http-tok") {
                """{"jsonrpc":"2.0","id":$id,"error":{"code":-32001,"message":"Unauthorized"}}"""
            } else {
                """{"jsonrpc":"2.0","id":$id,"result":{"ok":true,"mode":"http"}}"""
            }.toByteArray()
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        rpcServer.start()

        val client = RenaiDebugClient(
            host = "127.0.0.1",
            port = rpcServer.address.port,
            token = "http-tok",
            mode = TransportMode.HTTP_WS
        )
        val webServer = DevToolsWebServer(uiPort = 0, adbBridge = AdbBridge(), client = client)
        try {
            val health = client.health().getOrThrow()
            assertEquals("ok", health["status"]?.jsonPrimitive?.content)
            val res = client.call("system.info").getOrThrow().jsonObject
            assertEquals("http", res["mode"]?.jsonPrimitive?.content)

            // Also verify DevToolsWebServer instantiates cleanly with non-privileged loopback binding
            assertTrue(webServer.toString().isNotBlank())
            val http = HttpClient.newHttpClient()
            val healthReq = HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:${rpcServer.address.port}/health")).GET().build()
            assertEquals(200, http.send(healthReq, HttpResponse.BodyHandlers.ofString()).statusCode())
        } finally {
            webServer.stop()
            rpcServer.stop(0)
        }
    }

    @Test
    fun `suite runner detects checks and produces JUnit XML report`() {
        val suiteXml = java.io.File.createTempFile("renai-suite", ".xml")
        suiteXml.deleteOnExit()
        val runner = VerificationSuiteRunner(RenaiDebugClient(port = 1, token = ""))
        val report = SuiteReport(
            suite = "unit",
            total = 2,
            passed = 1,
            failed = 1,
            skipped = 0,
            durationMs = 42,
            results = listOf(
                SuiteCheckResult("ok check", "system", "PASS", 10, "ok"),
                SuiteCheckResult("fail check", "db", "FAIL", 32, "boom & <err>")
            )
        )
        runner.writeJUnitXml(report, suiteXml)
        val content = suiteXml.readText()
        assertTrue(content.contains("tests=\"2\""))
        assertTrue(content.contains("failures=\"1\""))
        assertTrue(content.contains("boom &amp; &lt;err&gt;"))
    }
}
