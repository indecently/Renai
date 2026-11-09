package com.birkneo.Renai.data.web

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/** URL and DNS checks for pages fetched by model-generated web actions. */
internal object WebAddressPolicy {
    fun parseHttpUrl(value: String): HttpUrl? {
        val url = value.trim().toHttpUrlOrNull() ?: return null
        if (url.scheme != "http" && url.scheme != "https") return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        if (url.host.isBlank()) return null
        return url
    }

    fun resolvePublicHost(host: String): List<InetAddress> {
        val addresses = InetAddress.getAllByName(host).toList()
        require(addresses.isNotEmpty() && addresses.all(::isPublicAddress)) {
            "This page resolves to a private or reserved network address."
        }
        return addresses
    }

    fun requirePublicLiteralAddress(host: String) {
        if (!host.contains(':') && !host.all { it.isDigit() || it == '.' }) return
        val address = InetAddress.getByName(host)
        require(isPublicAddress(address)) { "This page resolves to a private or reserved network address." }
    }

    fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) return false

        val bytes = address.address
        if (address is Inet4Address) return isPublicIpv4(bytes)
        if (address !is Inet6Address) return false

        // Do not let IPv6 transition mechanisms tunnel a blocked IPv4 destination.
        if (hasPrefix(
                bytes,
                byteArrayOf(0x00, 0x64, 0xff.toByte(), 0x9b.toByte(), 0, 0, 0, 0, 0, 0, 0, 0),
                96
            )
        ) {
            return isPublicIpv4(bytes.copyOfRange(12, 16))
        }
        if (hasPrefix(bytes, byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x00, 0x00, 0xff.toByte(), 0xff.toByte()), 96)) {
            return isPublicIpv4(bytes.copyOfRange(12, 16))
        }
        if (hasPrefix(bytes, ByteArray(12), 96)) {
            return isPublicIpv4(bytes.copyOfRange(12, 16))
        }

        return !hasPrefix(bytes, byteArrayOf(0xfc.toByte()), 7) && // Unique-local fc00::/7
            !hasPrefix(bytes, byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte()), 32) && // Documentation
            !hasPrefix(bytes, byteArrayOf(0x20, 0x01, 0x00), 23) && // IETF special-purpose 2001::/23
            !hasPrefix(bytes, byteArrayOf(0x20, 0x02), 16) // 6to4 embeds an IPv4 destination
    }

    private fun isPublicIpv4(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return false
        return !hasPrefix(bytes, byteArrayOf(0), 8) &&
            !hasPrefix(bytes, byteArrayOf(10), 8) &&
            !hasPrefix(bytes, byteArrayOf(100, 64), 10) &&
            !hasPrefix(bytes, byteArrayOf(127), 8) &&
            !hasPrefix(bytes, byteArrayOf(169.toByte(), 254.toByte()), 16) &&
            !hasPrefix(bytes, byteArrayOf(172.toByte(), 16), 12) &&
            !hasPrefix(bytes, byteArrayOf(192.toByte(), 0, 0), 24) &&
            !hasPrefix(bytes, byteArrayOf(192.toByte(), 0, 2), 24) &&
            !hasPrefix(bytes, byteArrayOf(192.toByte(), 88, 99), 24) &&
            !hasPrefix(bytes, byteArrayOf(192.toByte(), 168.toByte()), 16) &&
            !hasPrefix(bytes, byteArrayOf(198.toByte(), 18), 15) &&
            !hasPrefix(bytes, byteArrayOf(198.toByte(), 51, 100), 24) &&
            !hasPrefix(bytes, byteArrayOf(203.toByte(), 0, 113), 24) &&
            !hasPrefix(bytes, byteArrayOf(224.toByte()), 4) &&
            !hasPrefix(bytes, byteArrayOf(240.toByte()), 4)
    }

    private fun hasPrefix(address: ByteArray, prefix: ByteArray, prefixBits: Int): Boolean {
        val fullBytes = prefixBits / 8
        val remainingBits = prefixBits % 8
        val requiredBytes = fullBytes + if (remainingBits == 0) 0 else 1
        if (address.size < requiredBytes || prefix.size < requiredBytes) return false
        for (index in 0 until fullBytes) {
            if (address[index] != prefix[index]) return false
        }
        if (remainingBits == 0) return true
        val mask = (0xff shl (8 - remainingBits)) and 0xff
        return (address[fullBytes].toInt() and mask) == (prefix[fullBytes].toInt() and mask)
    }
}
