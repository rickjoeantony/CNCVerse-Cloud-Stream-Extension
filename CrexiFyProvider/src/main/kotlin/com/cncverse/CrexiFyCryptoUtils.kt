package com.cncverse

import android.util.Base64
import android.util.Log
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object CrexiFyCryptoUtils {

    private const val TAG = "CrexiFyCrypto"

    private val KEY_PRIMARY: ByteArray = BuildConfig.CREXIFY_KEY_PRIMARY.toByteArray(Charsets.US_ASCII)
    private val IV_HELLO: ByteArray = BuildConfig.CREXIFY_IV_HELLO.toByteArray(Charsets.US_ASCII)
    private val IV_ALT: ByteArray = BuildConfig.CREXIFY_IV_ALT.toByteArray(Charsets.US_ASCII)
    private val KEY_V4: ByteArray = BuildConfig.CREXIFY_KEY_V4.toByteArray(Charsets.US_ASCII)
    private val IV_V4: ByteArray = BuildConfig.CREXIFY_IV_V4.toByteArray(Charsets.US_ASCII)
    private val CATEGORY_XOR_SUFFIX = BuildConfig.CREXIFY_CATEGORY_XOR_SUFFIX

    fun decryptWithCategoryKey(body: String, categoryKey: String): String? {
        if (categoryKey.isBlank()) return null
        return decryptXor(body.trim(), (categoryKey + CATEGORY_XOR_SUFFIX).toByteArray(Charsets.UTF_8))
    }

    fun decryptCrexiFy(body: String?): String? {
        val raw = body?.trim() ?: ""
        if (raw.isEmpty()) return null
        if (raw.startsWith("{") || raw.startsWith("[") || raw.startsWith("<")) return raw
        val stripped = raw.replace("\\s".toRegex(), "")
        decryptHello(stripped)?.let { return it }
        decryptV2(stripped)?.let { return it }
        decryptV3(stripped)?.let { return it }
        decryptV4(stripped)?.let { return it }
        Log.e(TAG, "All CrexiFy decryption strategies failed (len=${stripped.length})")
        return null
    }

    /** base64 -> swap adjacent pairs -> reverse -> base64 -> AES */
    private fun decryptHello(raw: String): String? {
        return try {
            val stage1 = Base64.decode(normalizeBase64(raw), Base64.DEFAULT)
            val stage2 = String(pairSwapReverse(stage1), Charsets.US_ASCII).replace("\\s".toRegex(), "")
            val ct = Base64.decode(normalizeBase64(stage2), Base64.DEFAULT)
            aesCbcToJson(ct, KEY_PRIMARY, IV_HELLO)
        } catch (e: Exception) {
            null
        }
    }

    private fun decryptV2(raw: String): String? {
        return try {
            val stage1 = String(Base64.decode(normalizeBase64(raw), Base64.DEFAULT), Charsets.UTF_8)
            val ct = ikF(stage1).toByteArray(Charsets.US_ASCII)
            aesCbcToJson(ct, KEY_PRIMARY, IV_ALT)
        } catch (e: Exception) {
            null
        }
    }

    private fun decryptV3(raw: String): String? {
        return try {
            val ct = Base64.decode(normalizeBase64(ikF(raw)), Base64.DEFAULT)
            aesCbcToJson(ct, KEY_PRIMARY, IV_ALT)
        } catch (e: Exception) {
            null
        }
    }

    private fun decryptV4(raw: String): String? {
        return try {
            val ct = Base64.decode(normalizeBase64(raw), Base64.DEFAULT)
            aesCbcToJson(ct, KEY_V4, IV_V4)
        } catch (e: Exception) {
            null
        }
    }

    private fun decryptXor(raw: String, key: ByteArray): String? {
        return try {
            val decoded = Base64.decode(normalizeBase64(raw.replace("\\s".toRegex(), "")), Base64.DEFAULT)
            val out = ByteArray(decoded.size) { i -> (decoded[i].toInt() xor key[i % key.size].toInt()).toByte() }
            val text = String(out, Charsets.UTF_8).trim()
            if (text.startsWith(CrexiFy.EXT_M3U) || text.startsWith(CrexiFy.EXT_INF) ||
                text.startsWith("{") || text.startsWith("[")
            ) text else null
        } catch (e: Exception) {
            null
        }
    }

    /** base64 -> latin-1 chars -> swap adjacent pairs -> reverse */
    private fun ikF(s: String): String {
        val raw = Base64.decode(normalizeBase64(s.replace("\\s".toRegex(), "")), Base64.DEFAULT)
        val chars = String(raw, Charsets.ISO_8859_1).toCharArray()
        var i = 0
        while (i + 1 < chars.size) {
            val tmp = chars[i]
            chars[i] = chars[i + 1]
            chars[i + 1] = tmp
            i += 2
        }
        return String(chars).reversed()
    }

    private fun pairSwapReverse(data: ByteArray): ByteArray {
        val out = data.copyOf()
        var i = 0
        while (i + 1 < out.size) {
            val tmp = out[i]
            out[i] = out[i + 1]
            out[i + 1] = tmp
            i += 2
        }
        return out.reversedArray()
    }

    private fun aesCbcToJson(ct: ByteArray, key: ByteArray, iv: ByteArray): String? {
        if (ct.isEmpty() || ct.size % 16 != 0) return null
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val text = String(cipher.doFinal(ct), Charsets.UTF_8).trim()
        return if (text.startsWith("{") || text.startsWith("[")) text else null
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
