package com.cncverse

import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object AK47SportsCryptoUtils {

    private const val TAG = "AK47SportsCrypto"

    private val NATIVE_KEY: ByteArray = BuildConfig.AK47SPORTS_NATIVE_KEY.toByteArray(Charsets.US_ASCII)
    private val NATIVE_IV: ByteArray = BuildConfig.AK47SPORTS_NATIVE_IV.toByteArray(Charsets.US_ASCII)
    private val MAIN_KEY: ByteArray = BuildConfig.AK47SPORTS_MAIN_KEY.toByteArray(Charsets.US_ASCII)
    private val MAIN_IV: ByteArray = BuildConfig.AK47SPORTS_MAIN_IV.toByteArray(Charsets.US_ASCII)
    private val PLAYBACK_KEY: ByteArray = BuildConfig.AK47SPORTS_PLAYBACK_KEY.toByteArray(Charsets.US_ASCII)
    private val PLAYBACK_IV: ByteArray = BuildConfig.AK47SPORTS_PLAYBACK_IV.toByteArray(Charsets.US_ASCII)
    private val CATEGORY_XOR_SUFFIX = BuildConfig.AK47SPORTS_CATEGORY_XOR_SUFFIX

    fun decryptWithCategoryKey(body: String, categoryKey: String): String? {
        if (categoryKey.isBlank()) return null
        return decryptXor(body.trim(), (categoryKey + CATEGORY_XOR_SUFFIX).toByteArray(Charsets.UTF_8))
    }

    fun decryptAK47Sports(body: String?): String? {
        val raw = body?.trim() ?: ""
        if (raw.isEmpty()) return null
        if (raw.startsWith("{") || raw.startsWith("[") || raw.startsWith("<")) return raw
        val stripped = raw.replace("\\s".toRegex(), "")
        decryptNative(stripped)?.let { return it }
        decryptAes(stripped, MAIN_KEY, MAIN_IV)?.let { return it }
        decryptAes(stripped, PLAYBACK_KEY, PLAYBACK_IV)?.let { return it }
        Log.e(TAG, "All AK47Sports decryption strategies failed (len=${stripped.length})")
        return null
    }

    fun decryptPlayback(body: String?): String? {
        val raw = body?.trim() ?: ""
        if (raw.isEmpty()) return null
        return decryptAes(raw.replace("\\s".toRegex(), ""), PLAYBACK_KEY, PLAYBACK_IV)
    }

    /** base64 -> swap adjacent pairs -> reverse -> base64 -> AES */
    private fun decryptNative(raw: String): String? {
        return try {
            val stage1 = nativeB64Decode(raw.toByteArray(Charsets.US_ASCII))
            val stage3 = nativeB64Decode(pairSwap(stage1).reversedArray())
            if (stage3.isEmpty() || stage3.size % 16 != 0) return null
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(NATIVE_KEY, "AES"), IvParameterSpec(NATIVE_IV))
            val text = String(cipher.doFinal(stage3), Charsets.UTF_8).trim()
            if (text.startsWith("{") || text.startsWith("[")) text else null
        } catch (e: Exception) {
            null
        }
    }

    private fun pairSwap(data: ByteArray): ByteArray {
        val out = data.copyOf()
        var i = 0
        while (i + 1 < out.size) {
            val tmp = out[i]
            out[i] = out[i + 1]
            out[i + 1] = tmp
            i += 2
        }
        return out
    }

    /** Lenient base64 decoder matching the app's native lib: skips junk, stops at '=' or NUL. */
    private fun nativeB64Decode(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var acc = 0
        var st = 0
        for (b in data) {
            val c = b.toInt() and 0xFF
            if (c == 0 || c == '='.code) break
            val v = when (c) {
                in 'A'.code..'Z'.code -> c - 'A'.code
                in 'a'.code..'z'.code -> c - 'a'.code + 26
                in '0'.code..'9'.code -> c - '0'.code + 52
                '+'.code -> 62
                '/'.code -> 63
                else -> continue
            }
            acc = (acc shl 6) or v
            if (st < 2) {
                st += 6
            } else {
                st -= 2
                out.write((acc ushr st) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    private fun decryptAes(raw: String, key: ByteArray, iv: ByteArray): String? {
        return try {
            val ct = Base64.decode(normalizeBase64(raw), Base64.DEFAULT)
            if (ct.isEmpty() || ct.size % 16 != 0) return null
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            val text = String(cipher.doFinal(ct), Charsets.UTF_8).trim()
            if (text.startsWith("{") || text.startsWith("[") || text.startsWith("http")) text else null
        } catch (e: Exception) {
            null
        }
    }

    private fun decryptXor(raw: String, key: ByteArray): String? {
        return try {
            val decoded = Base64.decode(normalizeBase64(raw.replace("\\s".toRegex(), "")), Base64.DEFAULT)
            val out = ByteArray(decoded.size) { i -> (decoded[i].toInt() xor key[i % key.size].toInt()).toByte() }
            val text = String(out, Charsets.UTF_8).trim()
            if (text.startsWith(AK47Sports.EXT_M3U) || text.startsWith(AK47Sports.EXT_INF) ||
                text.startsWith("{") || text.startsWith("[")
            ) text else null
        } catch (e: Exception) {
            null
        }
    }

    private fun normalizeBase64(value: String): String {
        var s = value
            .replace("-", "+")
            .replace("_", "/")
            .replace("\n", "")
            .replace("\r", "")
            .replace(" ", "")
            .replace("\t", "")
        while (s.length % 4 != 0) s += "="
        return s
    }
}
