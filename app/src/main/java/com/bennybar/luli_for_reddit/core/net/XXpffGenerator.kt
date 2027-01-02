package com.bennybar.luli_for_reddit.core.net

import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/**
 * Pure-JVM AES-256-GCM generator for X's `x-xp-forwarded-for` (XPFF) client integrity header.
 *
 * Matches X's web WASM `XPForwardedForSDK`:
 * - Key = `SHA-256(BASE_KEY + urlEncodedGuestId)`
 * - Payload = `{"navigator_properties":{"hasBeenActive":"true","userAgent":"<ua>","webdriver":"false"},"created_at":<epochMs>}`
 * - Output = lowercase hex of `nonce(12) || ciphertext || gcmTag(16)`
 *
 * Tokens expire server-side after 300s; generated tokens are cached per `(guestId, userAgent)` for 4 minutes.
 */
internal object XXpffGenerator {
    private const val BASE_KEY = "0e6be1f1e21ffc33590b888fd4dc81b19713e570e805d4e5df80a493c9571a05"
    private const val CACHE_TTL_MS = 240_000L
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16
    private const val TAG_BITS = 128

    private data class CachedToken(val value: String, val generatedAtMs: Long)

    private val random = SecureRandom()
    private val cache = ConcurrentHashMap<String, CachedToken>()
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    /** Returns a fresh (or cached <4m) XPFF header token derived from `guest_id` in [cookieHeader], or `null` if absent. */
    fun generateForCookies(
        cookieHeader: String,
        userAgent: String,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        val rawGuestId = WebSessionCookies.cookieValue(cookieHeader, "guest_id")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val encodedGuestId = if (rawGuestId.contains('%')) {
            rawGuestId
        } else {
            URLEncoder.encode(rawGuestId, "UTF-8")
        }
        val cacheKey = "$encodedGuestId|$userAgent"
        cache[cacheKey]?.let { entry ->
            if (nowMs - entry.generatedAtMs in 0 until CACHE_TTL_MS) {
                return entry.value
            }
        }
        val payload = JSONObject()
            .put(
                "navigator_properties",
                JSONObject()
                    .put("hasBeenActive", "true")
                    .put("userAgent", userAgent)
                    .put("webdriver", "false"),
            )
            .put("created_at", nowMs)
            .toString()

        val token = runCatching { encryptPayload(payload, encodedGuestId) }.getOrNull() ?: return null
        if (cache.size > 32) {
            cache.entries.removeIf { nowMs - it.value.generatedAtMs >= CACHE_TTL_MS }
        }
        cache[cacheKey] = CachedToken(token, nowMs)
        return token
    }

    internal fun clearCache() {
        cache.clear()
    }

    internal fun deriveKey(encodedGuestId: String): ByteArray =
        MessageDigest.getInstance("SHA-256")
            .digest((BASE_KEY + encodedGuestId).toByteArray(Charsets.UTF_8))

    internal fun encryptPayload(plaintext: String, encodedGuestId: String): String {
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val keySpec = SecretKeySpec(deriveKey(encodedGuestId), "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(TAG_BITS, iv))
        val ciphertextAndTag = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertextAndTag.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertextAndTag, 0, combined, iv.size, ciphertextAndTag.size)
        return bytesToHex(combined)
    }

    internal fun decryptPayload(hex: String, encodedGuestId: String): String? = runCatching {
        val raw = hexToBytes(hex)
        if (raw.size < IV_BYTES + TAG_BYTES) return null
        val iv = raw.copyOfRange(0, IV_BYTES)
        val ciphertextAndTag = raw.copyOfRange(IV_BYTES, raw.size)
        val keySpec = SecretKeySpec(deriveKey(encodedGuestId), "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(TAG_BITS, iv))
        String(cipher.doFinal(ciphertextAndTag), Charsets.UTF_8)
    }.getOrNull()

    private fun bytesToHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Odd hex length" }
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = clean[i * 2].digitToInt(16)
            val lo = clean[i * 2 + 1].digitToInt(16)
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
