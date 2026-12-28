package com.example.vpn

import android.util.LruCache

/**
 * Thread-safe in-memory DNS response cache keyed by DNS question section (QNAME + QTYPE + QCLASS).
 * Returns cached answers in <0.1ms by patching only the 2-byte DNS transaction ID.
 */
class DnsResponseCache(maxEntries: Int = 256) {

    private data class CacheKey(val bytes: ByteArray) {
        override fun equals(other: Any?): Boolean = other is CacheKey && bytes.contentEquals(other.bytes)
        override fun hashCode(): Int = bytes.contentHashCode()
    }

    private data class Entry(
        val responsePacket: ByteArray,
        val expiresAtMs: Long,
    )

    private val cache = object : LruCache<CacheKey, Entry>(maxEntries) {}

    fun get(query: ByteArray): ByteArray? {
        if (query.size < 17) return null
        val key = extractQuestionKey(query) ?: return null
        val entry = synchronized(cache) { cache.get(key) } ?: return null
        if (System.currentTimeMillis() >= entry.expiresAtMs) {
            synchronized(cache) { cache.remove(key) }
            return null
        }
        val copy = entry.responsePacket.copyOf()
        // Patch 2-byte transaction ID to match the incoming query
        copy[0] = query[0]
        copy[1] = query[1]
        return copy
    }

    fun put(query: ByteArray, response: ByteArray) {
        if (query.size < 17 || response.size < 17) return
        // Only cache positive NOERROR responses (RCODE == 0) with at least 1 answer
        val rcode = response[3].toInt() and 0x0F
        val anCount = ((response[6].toInt() and 0xFF) shl 8) or (response[7].toInt() and 0xFF)
        if (rcode != 0 || anCount <= 0) return

        val key = extractQuestionKey(query) ?: return
        val ttlSec = parseMinTtlSeconds(response).coerceIn(30L, 600L)
        val entry = Entry(
            responsePacket = response.copyOf(),
            expiresAtMs = System.currentTimeMillis() + ttlSec * 1000L,
        )
        synchronized(cache) {
            cache.put(key, entry)
        }
    }

    fun clear() {
        synchronized(cache) { cache.evictAll() }
    }

    private fun extractQuestionKey(packet: ByteArray): CacheKey? {
        val qdCount = ((packet[4].toInt() and 0xFF) shl 8) or (packet[5].toInt() and 0xFF)
        if (qdCount != 1) return null
        var idx = 12
        while (idx < packet.size) {
            val len = packet[idx].toInt() and 0xFF
            if (len == 0) {
                idx++
                break
            }
            if ((len and 0xC0) == 0xC0) {
                return null // unexpected compression in question
            }
            idx += 1 + len
        }
        val end = idx + 4 // QTYPE (2) + QCLASS (2)
        if (end > packet.size) return null
        val keyBytes = packet.copyOfRange(12, end)
        // Lowercase ASCII domain letters for case-insensitive cache hits
        for (i in 0 until keyBytes.size - 4) {
            val b = keyBytes[i].toInt()
            if (b in 'A'.code..'Z'.code) {
                keyBytes[i] = (b + 32).toByte()
            }
        }
        return CacheKey(keyBytes)
    }

    private fun parseMinTtlSeconds(resp: ByteArray): Long {
        val qdCount = ((resp[4].toInt() and 0xFF) shl 8) or (resp[5].toInt() and 0xFF)
        val anCount = ((resp[6].toInt() and 0xFF) shl 8) or (resp[7].toInt() and 0xFF)
        var idx = 12
        repeat(qdCount) {
            idx = skipName(resp, idx) ?: return 120L
            idx += 4
            if (idx > resp.size) return 120L
        }
        var minTtl = 300L
        repeat(anCount) {
            idx = skipName(resp, idx) ?: return minTtl
            if (idx + 10 > resp.size) return minTtl
            val ttl = ((resp[idx + 4].toLong() and 0xFF) shl 24) or
                ((resp[idx + 5].toLong() and 0xFF) shl 16) or
                ((resp[idx + 6].toLong() and 0xFF) shl 8) or
                (resp[idx + 7].toLong() and 0xFF)
            val rdLen = ((resp[idx + 8].toInt() and 0xFF) shl 8) or (resp[idx + 9].toInt() and 0xFF)
            if (ttl in 1..minTtl) minTtl = ttl
            idx += 10 + rdLen
            if (idx > resp.size) return minTtl
        }
        return minTtl
    }

    private fun skipName(pkt: ByteArray, start: Int): Int? {
        var idx = start
        while (idx < pkt.size) {
            val len = pkt[idx].toInt() and 0xFF
            if (len == 0) return idx + 1
            if ((len and 0xC0) == 0xC0) return if (idx + 2 <= pkt.size) idx + 2 else null
            idx += 1 + len
        }
        return null
    }
}
