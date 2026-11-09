package com.birkneo.Renai.data.web

import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

internal fun readBoundedResponseBody(body: ResponseBody, maxBytes: Int, limitLabel: String): String {
    require(maxBytes > 0)
    require(body.contentLength() <= maxBytes) { limitLabel }
    val bytes = body.byteStream().use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var totalBytes = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            totalBytes += count
            require(totalBytes <= maxBytes) { limitLabel }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }
    val charset = body.contentType()?.charset(StandardCharsets.UTF_8) ?: StandardCharsets.UTF_8
    return String(bytes, charset)
}
