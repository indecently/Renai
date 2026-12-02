package com.birkneo.Renai.debug

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dual-transport debug RPC & event streaming server for ADB connectivity.
 *
 * Binds ONLY locally (never on public interfaces):
 * 1. Android abstract UNIX socket `localabstract:renai_debug_v1` (`adb forward tcp:19876 localabstract:renai_debug_v1`)
 * 2. Loopback TCP `127.0.0.1:19876` (`adb forward tcp:19876 tcp:19876`)
 *
 * Supports HTTP (`GET /health`, `POST /rpc`), WebSocket (`GET /ws`), and raw NDJSON-RPC over TCP/UNIX socket.
 */
class DebugRpcServer(
    private val context: Context,
    private val eventStore: DebugEventStore,
    private val dispatcher: DebugCommandDispatcher,
    private val onStatusChanged: (tcpPort: Int?, abstractSocket: String?, connectedClients: Int, running: Boolean) -> Unit
) {
    companion object {
        private const val TAG = "RenaiDebugRpc"
        const val DEFAULT_TCP_PORT = 19876
        const val ABSTRACT_SOCKET_NAME = "renai_debug_v1"
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clientExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "renai-debug-client").apply { isDaemon = true }
    }
    private val running = AtomicBoolean(false)
    private val clientCount = AtomicInteger(0)

    private var tcpServerSocket: ServerSocket? = null
    private var localServerSocket: LocalServerSocket? = null
    private var actualTcpPort: Int? = null
    private var actualAbstractSocket: String? = null

    val authToken: String = generateAuthToken()

    private fun generateAuthToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return

        // 1. Bind loopback TCP socket (127.0.0.1:19876 or fallback ephemeral)
        val tcpSocket = runCatching {
            ServerSocket(DEFAULT_TCP_PORT, 50, InetAddress.getByName("127.0.0.1"))
        }.getOrElse {
            runCatching {
                ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            }.getOrNull()
        }
        tcpServerSocket = tcpSocket
        actualTcpPort = tcpSocket?.localPort

        // 2. Bind Android abstract UNIX socket for direct ADB socket forwarding
        val unixSocket = runCatching {
            LocalServerSocket(ABSTRACT_SOCKET_NAME)
        }.getOrNull()
        localServerSocket = unixSocket
        actualAbstractSocket = if (unixSocket != null) ABSTRACT_SOCKET_NAME else null

        persistConnectionMetadata()
        publishStatus()

        if (tcpSocket != null) {
            Thread({
                while (running.get() && !tcpSocket.isClosed) {
                    val client = runCatching { tcpSocket.accept() }.getOrNull() ?: break
                    clientExecutor.execute {
                        handleConnection(
                            input = client.getInputStream(),
                            output = client.getOutputStream(),
                            closer = { runCatching { client.close() } },
                            peerLabel = "tcp:${client.remoteSocketAddress}"
                        )
                    }
                }
            }, "renai-debug-tcp-accept").apply { isDaemon = true }.start()
        }

        if (unixSocket != null) {
            Thread({
                while (running.get()) {
                    val client: LocalSocket = runCatching { unixSocket.accept() }.getOrNull() ?: break
                    clientExecutor.execute {
                        handleConnection(
                            input = client.inputStream,
                            output = client.outputStream,
                            closer = { runCatching { client.close() } },
                            peerLabel = "localabstract:$ABSTRACT_SOCKET_NAME"
                        )
                    }
                }
            }, "renai-debug-unix-accept").apply { isDaemon = true }.start()
        }

        Log.i(
            TAG,
            "Renai Debug Bridge listening (tcp=127.0.0.1:${actualTcpPort ?: "none"}, unix=${actualAbstractSocket ?: "none"}). " +
                "Forward with: adb forward tcp:$DEFAULT_TCP_PORT localabstract:$ABSTRACT_SOCKET_NAME"
        )
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { tcpServerSocket?.close() }
        runCatching { localServerSocket?.close() }
        tcpServerSocket = null
        localServerSocket = null
        scope.cancel()
        clientExecutor.shutdownNow()
        publishStatus()
    }

    private fun persistConnectionMetadata() {
        runCatching {
            File(context.filesDir, "debug_bridge_token").writeText(authToken)
            val meta = buildJsonObject {
                actualTcpPort?.let { put("tcpPort", it) }
                actualAbstractSocket?.let { put("abstractSocket", it) }
                put("token", authToken)
                put("packageName", context.packageName)
            }
            File(context.filesDir, "debug_bridge_meta.json").writeText(meta.toString())
        }.onFailure { err ->
            Log.w(TAG, "Unable to write debug bridge metadata", err)
        }
    }

    private fun publishStatus() {
        onStatusChanged(actualTcpPort, actualAbstractSocket, clientCount.get(), running.get())
    }

    private fun handleConnection(
        input: InputStream,
        output: OutputStream,
        closer: () -> Unit,
        peerLabel: String
    ) {
        clientCount.incrementAndGet()
        publishStatus()
        val buffered = BufferedInputStream(input, 8192)
        try {
            buffered.mark(16)
            val firstByte = buffered.read()
            if (firstByte == -1) return
            buffered.reset()

            val firstChar = firstByte.toChar()
            if (firstChar == '{' || firstChar == '[') {
                handleNdjsonSession(buffered, output, peerLabel)
            } else {
                handleHttpOrWebSocket(buffered, output, peerLabel)
            }
        } catch (e: Exception) {
            if (running.get()) {
                Log.d(TAG, "Debug connection closed ($peerLabel): ${e.message}")
            }
        } finally {
            closer()
            clientCount.decrementAndGet()
            publishStatus()
        }
    }

    private fun handleNdjsonSession(
        input: BufferedInputStream,
        output: OutputStream,
        peerLabel: String
    ) {
        val writeLock = Any()
        var authenticated = false
        var eventJob: Job? = null

        fun sendLine(obj: JsonObject) {
            val bytes = (obj.toString() + "\n").toByteArray(Charsets.UTF_8)
            synchronized(writeLock) {
                output.write(bytes)
                output.flush()
            }
        }

        try {
            while (running.get()) {
                val line = readLineUtf8(input) ?: break
                if (line.isBlank()) continue
                val req = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull()
                if (req == null) {
                    sendLine(errorResponse(JsonNull, -32700, "Invalid JSON"))
                    continue
                }
                val id = req["id"] ?: JsonNull
                val method = req["method"]?.jsonPrimitive?.content
                val params = req["params"] as? JsonObject
                val inlineAuth = req["auth"]?.jsonPrimitive?.content ?: params?.get("token")?.jsonPrimitive?.content

                if (!authenticated) {
                    if (inlineAuth != null && constantTimeEquals(inlineAuth, authToken)) {
                        authenticated = true
                    } else {
                        sendLine(errorResponse(id, -32001, "Unauthorized: provide valid debug bridge token"))
                        continue
                    }
                }

                when (method) {
                    "auth" -> sendLine(successResponse(id, buildJsonObject { put("authenticated", true) }))
                    "events.subscribe" -> {
                        if (eventJob == null) {
                            eventJob = scope.launch {
                                eventStore.liveEvents.collect { evt ->
                                    val notif = buildJsonObject {
                                        put("jsonrpc", "2.0")
                                        put("method", "event")
                                        put("params", json.encodeToJsonElement(evt))
                                    }
                                    runCatching { sendLine(notif) }
                                }
                            }
                        }
                        sendLine(successResponse(id, buildJsonObject { put("subscribed", true) }))
                    }
                    "events.unsubscribe" -> {
                        eventJob?.cancel()
                        eventJob = null
                        sendLine(successResponse(id, buildJsonObject { put("subscribed", false) }))
                    }
                    null -> sendLine(errorResponse(id, -32600, "Missing 'method'"))
                    else -> {
                        val response = executeRpcSafely(id, method, params)
                        sendLine(response)
                    }
                }
            }
        } finally {
            eventJob?.cancel()
            Log.d(TAG, "NDJSON session ended ($peerLabel)")
        }
    }

    private fun handleHttpOrWebSocket(
        input: BufferedInputStream,
        output: OutputStream,
        peerLabel: String
    ) {
        val requestLine = readLineUtf8(input) ?: return
        val parts = requestLine.split(" ")
        if (parts.size < 2) return
        val httpMethod = parts[0].uppercase()
        val rawTarget = parts[1]
        val path = rawTarget.substringBefore("?")
        val query = rawTarget.substringAfter("?", "")
        val queryToken = query.split("&")
            .firstOrNull { it.startsWith("token=") }
            ?.substringAfter("token=")

        val headers = LinkedHashMap<String, String>()
        while (true) {
            val headerLine = readLineUtf8(input) ?: break
            if (headerLine.isEmpty()) break
            val colonIdx = headerLine.indexOf(':')
            if (colonIdx > 0) {
                val key = headerLine.substring(0, colonIdx).trim().lowercase()
                val value = headerLine.substring(colonIdx + 1).trim()
                headers[key] = value
            }
        }

        if (httpMethod == "GET" && path == "/health") {
            val body = buildJsonObject {
                put("status", "ok")
                put("protocol", "renai-debug-jsonrpc-2.0")
                actualTcpPort?.let { put("tcpPort", it) }
                actualAbstractSocket?.let { put("abstractSocket", it) }
                put("authRequired", true)
            }.toString()
            writeHttpResponse(output, 200, "OK", "application/json", body)
            return
        }

        val wsUpgrade = headers["upgrade"]?.equals("websocket", ignoreCase = true) == true
        if (wsUpgrade && path == "/ws") {
            val headerToken = headers["x-renai-debug-token"] ?: queryToken
            if (headerToken == null || !constantTimeEquals(headerToken, authToken)) {
                writeHttpResponse(output, 401, "Unauthorized", "application/json", """{"error":"Unauthorized"}""")
                return
            }
            val wsKey = headers["sec-websocket-key"]
            if (wsKey.isNullOrBlank()) {
                writeHttpResponse(output, 400, "Bad Request", "text/plain", "Missing Sec-WebSocket-Key")
                return
            }
            val acceptKey = computeWebSocketAccept(wsKey)
            val handshake = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: ").append(acceptKey).append("\r\n\r\n")
            }
            output.write(handshake.toByteArray(Charsets.UTF_8))
            output.flush()
            handleWebSocketFrames(input, output, peerLabel)
            return
        }

        if (httpMethod == "POST" && path == "/rpc") {
            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 4 * 1024 * 1024) ?: 0
            val bodyBytes = readExactBytes(input, contentLength)
            val req = runCatching { json.parseToJsonElement(bodyBytes.toString(Charsets.UTF_8)).jsonObject }.getOrNull()
            if (req == null) {
                writeHttpResponse(output, 400, "Bad Request", "application/json", errorResponse(JsonNull, -32700, "Invalid JSON").toString())
                return
            }
            val token = headers["x-renai-debug-token"]
                ?: req["auth"]?.jsonPrimitive?.content
                ?: queryToken
            if (token == null || !constantTimeEquals(token, authToken)) {
                writeHttpResponse(output, 401, "Unauthorized", "application/json", errorResponse(req["id"] ?: JsonNull, -32001, "Unauthorized").toString())
                return
            }
            val id = req["id"] ?: JsonNull
            val rpcMethod = req["method"]?.jsonPrimitive?.content
            val params = req["params"] as? JsonObject
            val rpcResp = if (rpcMethod == null) {
                errorResponse(id, -32600, "Missing 'method'")
            } else {
                executeRpcSafely(id, rpcMethod, params)
            }
            writeHttpResponse(output, 200, "OK", "application/json", rpcResp.toString())
            return
        }

        writeHttpResponse(output, 404, "Not Found", "application/json", """{"error":"Not Found"}""")
    }

    private fun handleWebSocketFrames(
        input: BufferedInputStream,
        output: OutputStream,
        peerLabel: String
    ) {
        val writeLock = Any()
        var eventJob: Job? = null

        fun sendTextFrame(text: String) {
            val payload = text.toByteArray(Charsets.UTF_8)
            synchronized(writeLock) {
                writeWebSocketFrame(output, 0x1, payload)
            }
        }

        try {
            // Auto-stream events on WebSocket clients unless explicitly unsubscribed
            eventJob = scope.launch {
                eventStore.liveEvents.collect { evt ->
                    val notif = buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("method", "event")
                        put("params", json.encodeToJsonElement(evt))
                    }
                    runCatching { sendTextFrame(notif.toString()) }
                }
            }

            while (running.get()) {
                val frame = readWebSocketFrame(input) ?: break
                when (frame.opcode) {
                    0x8 -> { // Close
                        synchronized(writeLock) {
                            runCatching { writeWebSocketFrame(output, 0x8, ByteArray(0)) }
                        }
                        break
                    }
                    0x9 -> { // Ping -> Pong
                        synchronized(writeLock) {
                            writeWebSocketFrame(output, 0xA, frame.payload)
                        }
                    }
                    0x1 -> { // Text
                        val text = frame.payload.toString(Charsets.UTF_8)
                        val req = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                        if (req == null) {
                            sendTextFrame(errorResponse(JsonNull, -32700, "Invalid JSON").toString())
                            continue
                        }
                        val id = req["id"] ?: JsonNull
                        val method = req["method"]?.jsonPrimitive?.content
                        val params = req["params"] as? JsonObject
                        if (method == "events.unsubscribe") {
                            eventJob?.cancel()
                            eventJob = null
                            sendTextFrame(successResponse(id, buildJsonObject { put("subscribed", false) }).toString())
                        } else if (method == null) {
                            sendTextFrame(errorResponse(id, -32600, "Missing 'method'").toString())
                        } else {
                            sendTextFrame(executeRpcSafely(id, method, params).toString())
                        }
                    }
                }
            }
        } finally {
            eventJob?.cancel()
            Log.d(TAG, "WebSocket session closed ($peerLabel)")
        }
    }

    private fun executeRpcSafely(id: JsonElement, method: String, params: JsonObject?): JsonObject {
        return try {
            val result = dispatcher.dispatch(method, params)
            successResponse(id, result)
        } catch (e: IllegalArgumentException) {
            errorResponse(id, -32602, e.message ?: "Invalid parameters")
        } catch (e: Exception) {
            errorResponse(id, -32000, "${e.javaClass.simpleName}: ${e.message ?: "Internal error"}")
        }
    }

    private fun successResponse(id: JsonElement, result: JsonElement): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }

    private fun errorResponse(id: JsonElement, code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("error", buildJsonObject {
            put("code", code)
            put("message", message)
        })
    }

    private fun writeHttpResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: String
    ) {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("; charset=utf-8\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(Charsets.UTF_8))
        output.write(bodyBytes)
        output.flush()
    }

    private fun computeWebSocketAccept(key: String): String {
        val sha1 = MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(sha1, Base64.NO_WRAP)
    }

    private data class WsFrame(val opcode: Int, val payload: ByteArray)

    private fun readWebSocketFrame(input: InputStream): WsFrame? {
        val b0 = input.read()
        if (b0 == -1) return null
        val b1 = input.read()
        if (b1 == -1) throw EOFException("Unexpected EOF reading WS frame header")
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var length = (b1 and 0x7F).toLong()
        if (length == 126L) {
            val lenBytes = readExactBytes(input, 2)
            length = (((lenBytes[0].toInt() and 0xFF) shl 8) or (lenBytes[1].toInt() and 0xFF)).toLong()
        } else if (length == 127L) {
            val lenBytes = readExactBytes(input, 8)
            var v = 0L
            for (i in 0 until 8) {
                v = (v shl 8) or (lenBytes[i].toLong() and 0xFFL)
            }
            length = v
        }
        if (length > 16 * 1024 * 1024) {
            throw IllegalStateException("WebSocket frame too large: $length")
        }
        val mask = if (masked) readExactBytes(input, 4) else null
        val payload = readExactBytes(input, length.toInt())
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
        }
        return WsFrame(opcode, payload)
    }

    private fun writeWebSocketFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
        output.write(0x80 or (opcode and 0x0F))
        val len = payload.size
        when {
            len <= 125 -> output.write(len)
            len <= 65535 -> {
                output.write(126)
                output.write((len ushr 8) and 0xFF)
                output.write(len and 0xFF)
            }
            else -> {
                output.write(127)
                val lenLong = len.toLong()
                for (shift in 56 downTo 0 step 8) {
                    output.write(((lenLong ushr shift) and 0xFFL).toInt())
                }
            }
        }
        if (payload.isNotEmpty()) output.write(payload)
        output.flush()
    }

    private fun readLineUtf8(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            baos.write(b)
            prev = b
        }
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(out, offset, count - offset)
            if (read == -1) throw EOFException("Unexpected EOF")
            offset += read
        }
        return out
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        return MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
    }
}
