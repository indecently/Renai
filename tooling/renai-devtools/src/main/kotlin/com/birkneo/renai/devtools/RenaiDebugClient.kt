package com.birkneo.renai.devtools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

enum class TransportMode {
    HTTP_WS,
    NDJSON_SOCKET
}

/**
 * Client for Renai's dual-mode ADB transport socket (`localabstract:renai_debug_v1` / `127.0.0.1:port`).
 *
 * Supports:
 * 1. HTTP `POST /rpc` + WebSocket `/ws` event stream (`HTTP_WS`)
 * 2. Direct line-delimited JSON-RPC 2.0 (`NDJSON_SOCKET`) over the raw forwarded socket.
 */
class RenaiDebugClient(
    var host: String = "127.0.0.1",
    var port: Int = 19876,
    var token: String = "",
    var mode: TransportMode = TransportMode.HTTP_WS
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(4))
        .build()

    private val nextId = AtomicInteger(1)
    private val eventListeners = CopyOnWriteArrayList<(JsonObject) -> Unit>()

    @Volatile
    private var activeWebSocket: WebSocket? = null

    @Volatile
    private var ndjsonWatchThread: Thread? = null

    fun addEventListener(listener: (JsonObject) -> Unit) {
        eventListeners.add(listener)
    }

    fun removeEventListener(listener: (JsonObject) -> Unit) {
        eventListeners.remove(listener)
    }

    fun health(): Result<JsonObject> = runCatching {
        val req = HttpRequest.newBuilder()
            .uri(URI.create("http://$host:$port/health"))
            .timeout(Duration.ofSeconds(4))
            .GET()
            .build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() !in 200..299) {
            error("HTTP ${resp.statusCode()}: ${resp.body()}")
        }
        json.parseToJsonElement(resp.body()).jsonObject
    }

    fun call(method: String, params: JsonObject = buildJsonObject {}): Result<JsonElement> {
        return when (mode) {
            TransportMode.HTTP_WS -> callHttp(method, params)
            TransportMode.NDJSON_SOCKET -> callNdjsonSocket(method, params)
        }
    }

    private fun callHttp(method: String, params: JsonObject): Result<JsonElement> = runCatching {
        val reqId = nextId.getAndIncrement()
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", reqId)
            put("method", method)
            put("params", params)
        }.toString()

        val builder = HttpRequest.newBuilder()
            .uri(URI.create("http://$host:$port/rpc"))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
        if (token.isNotBlank()) {
            builder.header("Authorization", "Bearer $token")
        }
        val req = builder.POST(HttpRequest.BodyPublishers.ofString(payload)).build()
        val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
        val parsed = json.parseToJsonElement(resp.body()).jsonObject
        val err = parsed["error"]
        if (err != null && err !is JsonNull) {
            val errObj = err.jsonObject
            error("RPC error ${errObj["code"]}: ${errObj["message"]?.jsonPrimitive?.content ?: errObj}")
        }
        parsed["result"] ?: JsonNull
    }

    fun callNdjsonSocket(method: String, params: JsonObject = buildJsonObject {}): Result<JsonElement> = runCatching {
        val reqId = nextId.getAndIncrement()
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", reqId)
            put("method", method)
            put("params", params)
            if (token.isNotBlank()) put("auth", token)
        }.toString()

        Socket(host, port).use { sock ->
            sock.soTimeout = 30_000
            val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
            writer.write(payload)
            writer.newLine()
            writer.flush()
            while (true) {
                val line = reader.readLine() ?: error("EOF on NDJSON socket")
                if (line.isBlank()) continue
                val obj = json.parseToJsonElement(line).jsonObject
                if (obj["id"]?.jsonPrimitive?.content == reqId.toString()) {
                    val err = obj["error"]
                    if (err != null && err !is JsonNull) {
                        val errObj = err.jsonObject
                        error("RPC error ${errObj["code"]}: ${errObj["message"]?.jsonPrimitive?.content ?: errObj}")
                    }
                    return@runCatching obj["result"] ?: JsonNull
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        JsonNull
    }

    fun startEventStream(): Boolean {
        stopEventStream()
        return if (mode == TransportMode.NDJSON_SOCKET) {
            startNdjsonWatch()
        } else {
            startWebSocketStream()
        }
    }

    private fun startWebSocketStream(): Boolean {
        return try {
            val encodedToken = if (token.isNotBlank()) "?token=$token" else ""
            val uri = URI.create("ws://$host:$port/ws$encodedToken")
            val msgBuf = StringBuilder()
            val listener = object : WebSocket.Listener {
                override fun onOpen(webSocket: WebSocket) {
                    webSocket.request(1)
                }

                override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                    msgBuf.append(data)
                    if (last) {
                        val full = msgBuf.toString()
                        msgBuf.setLength(0)
                        dispatchIncomingMessage(full)
                    }
                    webSocket.request(1)
                    return CompletableFuture.completedFuture(null)
                }

                override fun onError(webSocket: WebSocket, error: Throwable) {
                    activeWebSocket = null
                }

                override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String?): CompletionStage<*>? {
                    activeWebSocket = null
                    return CompletableFuture.completedFuture(null)
                }
            }
            activeWebSocket = http.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .buildAsync(uri, listener)
                .get()
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun startNdjsonWatch(): Boolean {
        return try {
            val t = Thread {
                try {
                    Socket(host, port).use { sock ->
                        sock.soTimeout = 0
                        val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                        val sub = buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", 0)
                            put("method", "events.recent")
                            put("params", buildJsonObject { put("limit", 10) })
                            if (token.isNotBlank()) put("auth", token)
                        }.toString()
                        writer.write(sub)
                        writer.newLine()
                        writer.flush()
                        while (!Thread.currentThread().isInterrupted) {
                            val line = reader.readLine() ?: break
                            if (line.isNotBlank()) dispatchIncomingMessage(line)
                        }
                    }
                } catch (_: Throwable) {
                }
            }.apply {
                isDaemon = true
                name = "renai-ndjson-watch"
                start()
            }
            ndjsonWatchThread = t
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun dispatchIncomingMessage(raw: String) {
        try {
            val obj = json.parseToJsonElement(raw).jsonObject
            if (obj["method"]?.jsonPrimitive?.content == "event") {
                val params = obj["params"]?.jsonObject ?: return
                eventListeners.forEach { it(params) }
            }
        } catch (_: Throwable) {
        }
    }

    fun stopEventStream() {
        try {
            activeWebSocket?.sendClose(WebSocket.NORMAL_CLOSURE, "bye")
        } catch (_: Throwable) {
        }
        activeWebSocket = null
        ndjsonWatchThread?.interrupt()
        ndjsonWatchThread = null
    }
}
