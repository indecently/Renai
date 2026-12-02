package com.birkneo.renai.devtools

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Serves the dark-mode Renai DevTools SPA on `http://127.0.0.1:<uiPort>` and bridges UI
 * actions + SSE event streams onto the ADB transport socket (`RenaiDebugClient`).
 */
class DevToolsWebServer(
    private val uiPort: Int = 19877,
    private val adbBridge: AdbBridge,
    private val client: RenaiDebugClient
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private var server: HttpServer? = null
    private val sseClients = CopyOnWriteArrayList<java.io.OutputStream>()

    private val eventListener: (JsonObject) -> Unit = { evt ->
        val payload = "event: debug_event\ndata: $evt\n\n".toByteArray(Charsets.UTF_8)
        sseClients.forEach { os ->
            try {
                synchronized(os) {
                    os.write(payload)
                    os.flush()
                }
            } catch (_: Throwable) {
                sseClients.remove(os)
                runCatching { os.close() }
            }
        }
    }

    fun start() {
        client.addEventListener(eventListener)
        val http = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), uiPort), 0)
        http.executor = Executors.newCachedThreadPool()

        http.createContext("/") { ex ->
            val path = ex.requestURI.path
            when (path) {
                "/", "/index.html" -> sendResource(ex, "ui/index.html", "text/html; charset=utf-8")
                "/styles.css" -> sendResource(ex, "ui/styles.css", "text/css; charset=utf-8")
                "/app.js" -> sendResource(ex, "ui/app.js", "application/javascript; charset=utf-8")
                else -> sendJson(ex, 404, """{"error":"Not found"}""")
            }
        }

        http.createContext("/api/connection") { ex ->
            when (ex.requestMethod.uppercase()) {
                "GET" -> {
                    val devices = adbBridge.listDevices()
                    val body = buildJsonObject {
                        put("adbExecutable", adbBridge.resolveAdbExecutable())
                        put("host", client.host)
                        put("port", client.port)
                        put("hasToken", client.token.isNotBlank())
                        put("transportMode", client.mode.name)
                        put("devices", json.encodeToJsonElement(devices))
                        val health = client.health().getOrNull()
                        put("connected", health != null)
                        if (health != null) put("health", health)
                    }
                    sendJson(ex, 200, body.toString())
                }
                "POST" -> {
                    val req = parseBody(ex)
                    req["host"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { client.host = it }
                    req["port"]?.jsonPrimitive?.content?.toIntOrNull()?.let { client.port = it }
                    req["token"]?.jsonPrimitive?.content?.let { client.token = it }
                    req["transportMode"]?.jsonPrimitive?.content?.let { modeStr ->
                        runCatching { TransportMode.valueOf(modeStr) }.getOrNull()?.let { client.mode = it }
                    }
                    sendJson(ex, 200, """{"ok":true}""")
                }
                else -> sendJson(ex, 405, """{"error":"Method not allowed"}""")
            }
        }

        http.createContext("/api/adb/forward") { ex ->
            if (ex.requestMethod != "POST") {
                sendJson(ex, 405, """{"error":"POST required"}""")
                return@createContext
            }
            val req = parseBody(ex)
            val serial = req["serial"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            val localPort = req["port"]?.jsonPrimitive?.content?.toIntOrNull() ?: client.port
            val useTcpFallback = req["useTcpFallback"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false

            val fwdResult = adbBridge.forwardTransportSocket(
                serial = serial,
                localPort = localPort,
                useTcpFallback = useTcpFallback
            )
            if (fwdResult.isFailure) {
                sendJson(
                    ex, 500,
                    buildJsonObject {
                        put("ok", false)
                        put("error", fwdResult.exceptionOrNull()?.message ?: "ADB forward failed")
                    }.toString()
                )
                return@createContext
            }
            client.port = localPort
            val metaRes = adbBridge.readBridgeMetadata(serial)
            metaRes.onSuccess { meta ->
                if (meta.token.isNotBlank()) client.token = meta.token
            }
            val streamingStarted = client.startEventStream()
            sendJson(
                ex, 200,
                buildJsonObject {
                    put("ok", true)
                    put("forward", fwdResult.getOrNull().orEmpty())
                    put("tokenLoaded", client.token.isNotBlank())
                    put("streamConnected", streamingStarted)
                    metaRes.getOrNull()?.let { put("meta", json.encodeToJsonElement(it)) }
                }.toString()
            )
        }

        http.createContext("/api/rpc") { ex ->
            if (ex.requestMethod != "POST") {
                sendJson(ex, 405, """{"error":"POST required"}""")
                return@createContext
            }
            val req = parseBody(ex)
            val method = req["method"]?.jsonPrimitive?.content.orEmpty()
            val params = req["params"]?.jsonObject ?: buildJsonObject {}
            if (method.isBlank()) {
                sendJson(ex, 400, """{"error":"Missing RPC method"}""")
                return@createContext
            }
            val res = client.call(method, params)
            res.fold(
                onSuccess = { element ->
                    sendJson(
                        ex, 200,
                        buildJsonObject {
                            put("ok", true)
                            put("result", element)
                        }.toString()
                    )
                },
                onFailure = { err ->
                    sendJson(
                        ex, 200,
                        buildJsonObject {
                            put("ok", false)
                            put("error", err.message ?: err::class.java.simpleName)
                        }.toString()
                    )
                }
            )
        }

        http.createContext("/api/suite/run") { ex ->
            if (ex.requestMethod != "POST") {
                sendJson(ex, 405, """{"error":"POST required"}""")
                return@createContext
            }
            val req = parseBody(ex)
            val suite = req["suite"]?.jsonPrimitive?.content ?: "all"
            val report = VerificationSuiteRunner(client).runSuite(suite)
            sendJson(ex, 200, json.encodeToString(report))
        }

        http.createContext("/api/adb/push-wav") { ex ->
            if (ex.requestMethod != "POST") {
                sendJson(ex, 405, """{"error":"POST required"}""")
                return@createContext
            }
            val req = parseBody(ex)
            val localPath = req["localPath"]?.jsonPrimitive?.content.orEmpty()
            val serial = req["serial"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            if (localPath.isBlank()) {
                sendJson(ex, 400, """{"error":"Missing localPath"}""")
                return@createContext
            }
            val pushRes = adbBridge.pushWavToAppSandbox(serial, File(localPath))
            pushRes.fold(
                onSuccess = { sandboxPath ->
                    sendJson(
                        ex, 200,
                        buildJsonObject {
                            put("ok", true)
                            put("sandboxPath", sandboxPath)
                        }.toString()
                    )
                },
                onFailure = { err ->
                    sendJson(
                        ex, 500,
                        buildJsonObject {
                            put("ok", false)
                            put("error", err.message ?: "push failed")
                        }.toString()
                    )
                }
            )
        }

        http.createContext("/api/events/stream") { ex ->
            ex.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            ex.responseHeaders.add("Cache-Control", "no-cache")
            ex.responseHeaders.add("Connection", "keep-alive")
            ex.sendResponseHeaders(200, 0)
            val os = ex.responseBody
            sseClients.add(os)
            runCatching {
                os.write("event: connected\ndata: {\"ok\":true}\n\n".toByteArray(Charsets.UTF_8))
                os.flush()
            }
        }

        http.start()
        server = http
    }

    fun stop() {
        client.removeEventListener(eventListener)
        sseClients.forEach { runCatching { it.close() } }
        sseClients.clear()
        server?.stop(0)
        server = null
    }

    private fun parseBody(ex: HttpExchange): JsonObject {
        val raw = ex.requestBody.bufferedReader(Charsets.UTF_8).readText()
        if (raw.isBlank()) return buildJsonObject {}
        return runCatching { json.parseToJsonElement(raw).jsonObject }.getOrDefault(buildJsonObject {})
    }

    private fun sendResource(ex: HttpExchange, resourcePath: String, contentType: String) {
        val stream = javaClass.classLoader.getResourceAsStream(resourcePath)
        if (stream == null) {
            sendJson(ex, 404, """{"error":"Resource not found: $resourcePath"}""")
            return
        }
        val bytes = stream.use { it.readBytes() }
        ex.responseHeaders.add("Content-Type", contentType)
        ex.sendResponseHeaders(200, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun sendJson(ex: HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
