package com.cncverse

import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object GeeSportsCryptoUtils {

    private const val TAG = "GeeSportsCrypto"

    private val DERIVED_KEY: ByteArray = BuildConfig.GEESPORTS_DERIVED_KEY.toByteArray(Charsets.US_ASCII)
    private val IV1: ByteArray = BuildConfig.GEESPORTS_IV1.toByteArray(Charsets.US_ASCII)
    private val IV2: ByteArray = BuildConfig.GEESPORTS_IV2.toByteArray(Charsets.US_ASCII)
    private val CATEGORY_XOR_SUFFIX = BuildConfig.GEESPORTS_CATEGORY_XOR_SUFFIX

    fun decryptWithCategoryKey(body: String, categoryKey: String): String? {
        if (categoryKey.isBlank()) return null
        return decryptXor(body.trim(), (categoryKey + CATEGORY_XOR_SUFFIX).toByteArray(Charsets.UTF_8))
    }

    fun decryptGeeSports(body: String?): String? {
        val raw = body?.trim() ?: ""
        if (raw.isEmpty()) return null
        if (raw.startsWith("{") || raw.startsWith("[") || raw.startsWith("<")) return raw
        val bytes = raw.toByteArray(Charsets.US_ASCII)
        decode1(bytes)?.let { return it }
        decode2(bytes)?.let { return it }
        Log.e(TAG, "All GeeSports decryption strategies failed (len=${raw.length})")
        return null
    }

    /** base64 -> AES(IV1) -> swap adjacent pairs -> reverse -> base64 */
    private fun decode1(token: ByteArray): String? {
        return try {
            val stage1 = nativeB64Decode(token)
            if (stage1.isEmpty() || stage1.size % 16 != 0) return null
            val mid = aesCbcDecrypt(stage1, DERIVED_KEY, IV1) ?: return null
            val out = nativeB64Decode(pairSwap(mid).reversedArray())
            val text = String(out, Charsets.UTF_8).trim()
            if (text.startsWith("{") || text.startsWith("[")) text else null
        } catch (e: Exception) {
            null
        }
    }

    /** base64 -> swap adjacent pairs -> reverse -> base64 -> AES(IV2) */
    private fun decode2(token: ByteArray): String? {
        return try {
            val stage1 = nativeB64Decode(token)
            val stage3 = nativeB64Decode(pairSwap(stage1).reversedArray())
            if (stage3.isEmpty() || stage3.size % 16 != 0) return null
            val out = aesCbcDecrypt(stage3, DERIVED_KEY, IV2) ?: return null
            val text = String(out, Charsets.UTF_8).trim()
            if (text.startsWith("{") || text.startsWith("[")) text else null
        } catch (e: Exception) {
            null
        }
    }

    private fun decryptXor(raw: String, key: ByteArray): String? {
        return try {
            var s = raw.replace("\\s".toRegex(), "").replace("-", "+").replace("_", "/")
            while (s.length % 4 != 0) s += "="
            val decoded = Base64.decode(s, Base64.DEFAULT)
            val out = ByteArray(decoded.size) { i -> (decoded[i].toInt() xor key[i % key.size].toInt()).toByte() }
            val text = String(out, Charsets.UTF_8).trim()
            if (text.startsWith(GeeSports.EXT_M3U) || text.startsWith(GeeSports.EXT_INF) ||
                text.startsWith("{") || text.startsWith("[")
            ) text else null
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

    private fun aesCbcDecrypt(ct: ByteArray, key: ByteArray, iv: ByteArray): ByteArray? {
        return try {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            cipher.doFinal(ct)
        } catch (e: Exception) {
            null
        }
    }
}
