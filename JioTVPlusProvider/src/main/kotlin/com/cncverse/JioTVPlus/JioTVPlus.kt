package com.cncverse.JioTVPlus

import android.util.Base64
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.CLEARKEY_UUID
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.INFER_TYPE
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newDrmExtractorLink
import com.lagradost.cloudstream3.utils.newExtractorLink
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.InputStream
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private val M3U_EXTINF_PREFIX_RX = Regex("(#EXTINF:.?[0-9]+)", RegexOption.IGNORE_CASE)
private val M3U_ATTRIBUTE_RX = Regex("""(\w[-\w]*)\s*=\s*(?:"([^"]*)"|([^\s,]+))""", RegexOption.IGNORE_CASE)

class HeaderReplacementInterceptor(private val customHeaders: Map<String, String>) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val requestBuilder = chain.request().newBuilder()
        customHeaders.keys.forEach { requestBuilder.removeHeader(it) }
        customHeaders.forEach { (name, value) -> requestBuilder.addHeader(name, value) }
        return chain.proceed(requestBuilder.build())
    }
}

class LoggingInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val buffer = okio.Buffer()
        req.body?.writeTo(buffer)
        return chain.proceed(req)
    }
}

class JioTVPlus(
    private val customName: String = "Jio Tv +",
    private val customMainUrl: String = "https://sxcce.dpdns.org/jtv.m3u",
) : MainAPI() {
    companion object {
        var context: android.content.Context? = null
        const val EXT_M3U = "#EXTM3U"
        const val EXT_INF = "#EXTINF"
        const val EXT_VLC_OPT = "#EXTVLCOPT"
        private const val UA = "OTT Navigator/1.7.1.4 (Linux;Android 13; en; 1fin92n)"
    }

    override var lang = "ta"
    override var mainUrl = customMainUrl
    override var name = customName
    override val hasMainPage = true
    override val hasChromecastSupport = true
    override val supportedTypes = setOf(TvType.Live)

    private val headers = mapOf("User-Agent" to UA)

    private val customHttpClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor(HeaderReplacementInterceptor(headers))
            .build()
    }

    // A "url|Key=Value&Key2=Value2" main URL overrides the default headers.
    private suspend fun getWithCustomHeaders(url: String): String {
        val dynamicHeaders = headers.toMutableMap()
        var finalUrl = url
        var hasCustomHeaders = false
        if (url.contains("|")) {
            val parts = url.split("|", limit = 2)
            finalUrl = parts[0]
            parts[1].split("&").forEach { pair ->
                val kv = pair.split("=", limit = 2)
                if (kv.size == 2) {
                    val key = kv[0].trim()
                    val value = kv[1].trim()
                    dynamicHeaders.keys.firstOrNull { it.equals(key, ignoreCase = true) }
                        ?.let { dynamicHeaders.remove(it) }
                    dynamicHeaders[key] = value
                    hasCustomHeaders = true
                }
            }
        }
        val request = Request.Builder().url(finalUrl).build()
        val client = if (hasCustomHeaders) {
            OkHttpClient.Builder().addInterceptor(HeaderReplacementInterceptor(dynamicHeaders)).build()
        } else {
            customHttpClient
        }
        return client.newCall(request).execute().use { it.body.string() }
    }

    private fun String.base64ToHexOrNull(): String? {
        val raw = trim()
        val normalizedHex = raw.replace("-", "")
        if (normalizedHex.isNotEmpty() && normalizedHex.length % 2 == 0 && normalizedHex.matches(Regex("^[0-9a-fA-F]+$"))) {
            return normalizedHex.lowercase()
        }
        return try {
            val value = raw.replace('-', '+').replace('_', '/')
            val padding = (4 - (value.length % 4)) % 4
            Base64.decode(value + "=".repeat(padding), Base64.DEFAULT)
                .joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun String.hexToBase64UrlOrNull(): String? {
        val normalizedHex = trim().replace("-", "")
        if (normalizedHex.isEmpty() || normalizedHex.length % 2 != 0 || !normalizedHex.matches(Regex("^[0-9a-fA-F]+$"))) {
            return null
        }
        return try {
            val bytes = normalizedHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    private fun decryptContent(content: String): String {
        return try {
            if (content.startsWith(EXT_M3U) || content.startsWith(EXT_INF) || content.startsWith("#KODIPROP")) {
                return content
            }
            val trimmedContent = content.trim()
            if (trimmedContent.length < 79) return trimmedContent

            val part1 = trimmedContent.substring(0, 10)
            val part2 = trimmedContent.substring(34, trimmedContent.length - 54)
            val part3 = trimmedContent.substring(trimmedContent.length - 10)
            val ivBase64 = trimmedContent.substring(10, 34)
            val keyBase64 = trimmedContent.substring(trimmedContent.length - 54, trimmedContent.length - 10)

            val iv = Base64.decode(ivBase64, Base64.DEFAULT)
            val key = Base64.decode(keyBase64, Base64.DEFAULT)
            val encrypted = Base64.decode(part1 + part2 + part3, Base64.DEFAULT)

            val cipher = Cipher.getInstance("AES/CBC/PKCS5PADDING")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            content
        }
    }

    private fun getMpdStream(url: String, customHeaders: Map<String, String>): String {
        val client = OkHttpClient.Builder()
            .addInterceptor(HeaderReplacementInterceptor(customHeaders))
            .build()
        val request = Request.Builder().url(url).build()
        return client.newCall(request).execute().use { it.body.string() }
    }

    private fun getAllDRMKeysFromLicenseServer(url: String, kids: List<String>): LinkedHashMap<String, String> {
        val result = LinkedHashMap<String, String>()
        if (kids.isEmpty()) return result
        val client = OkHttpClient.Builder()
            .addInterceptor(
                HeaderReplacementInterceptor(
                    mapOf("User-Agent" to UA, "Content-Type" to "application/json")
                )
            )
            .build()
        val json = "{\"kids\":[" + kids.joinToString(",") { "\"$it\"" } + "],\"type\":\"temporary\"}"
        val body = json.toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(url).post(body).build()
        return try {
            client.newCall(request).execute().use { response ->
                val jsonResponse = parseJson<Map<String, Any>>(response.body.string())
                @Suppress("UNCHECKED_CAST")
                val keys = jsonResponse["keys"] as? List<Map<String, String>> ?: return result
                for (k in keys) {
                    val kid = k["kid"]
                    val key = k["k"]
                    if (!kid.isNullOrEmpty() && !key.isNullOrEmpty()) result[kid] = key
                }
                result
            }
        } catch (_: Exception) {
            result
        }
    }

    private fun extractMpdKidsB64(mpd: String): List<String> {
        return Regex("""cenc:default_KID=["']([0-9a-fA-F\-]{36})["']""").findAll(mpd)
            .map { it.groupValues[1].replace("-", "").lowercase() }
            .distinct()
            .mapNotNull { it.hexToBase64UrlOrNull() }
            .toList()
    }

    // The player builds a single-key JWK from key/kid; splice the extra keys in between them.
    private fun packClearKeyPairs(pairs: List<Pair<String, String>>): Pair<String, String>? {
        if (pairs.isEmpty()) return null
        val sb = StringBuilder(pairs[0].second)
        for (i in 1 until pairs.size) {
            sb.append("\",\"kid\":\"").append(pairs[i - 1].first)
            sb.append("\"},{\"kty\":\"oct\",\"k\":\"").append(pairs[i].second)
        }
        return sb.toString() to pairs.last().first
    }

    private suspend fun fetchPlaylist(): Playlist =
        IptvPlaylistParser().parseM3U(decryptContent(getWithCustomHeaders(mainUrl)))

    private fun channelResponse(items: List<PlaylistItem>): SearchResponse {
        val primary = items.first()
        val posterurl = primary.attributes["tvg-logo"].toString()
        return newLiveSearchResponse(primary.title.toString(), items.map { itemToLoadData(it) }.toJson(), TvType.Live) {
            this.posterUrl = posterurl
            this.lang = primary.attributes["group-title"]
        }
    }

    private fun channelKey(item: PlaylistItem): String =
        item.attributes["tvg-id"]?.takeIf { it.isNotBlank() } ?: item.url.toString()

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val data = fetchPlaylist()
        return newHomePageResponse(data.items.groupBy { it.attributes["group-title"] }.map { group ->
            HomePageList(
                group.key ?: "Channels",
                group.value.groupBy { channelKey(it) }.map { channelResponse(it.value) },
                isHorizontalImages = true
            )
        }, false)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        return fetchPlaylist().items
            .filter { it.title?.contains(query, ignoreCase = true) ?: false }
            .groupBy { channelKey(it) }
            .map { channelResponse(it.value) }
    }

    private fun itemToLoadData(ch: PlaylistItem) = LoadData(
        ch.url.toString(),
        ch.title.toString(),
        ch.attributes["tvg-logo"].toString(),
        ch.attributes["group-title"].toString(),
        ch.key ?: "",
        ch.keyid ?: "",
        ch.userAgent ?: "",
        ch.cookie ?: "",
        ch.licenseUrl ?: "",
        ch.drmKeys,
        ch.headers,
    )

    override suspend fun load(url: String): LoadResponse {
        val data = parseSources(url).first()
        return newLiveStreamLoadResponse(data.title, url, url) {
            this.posterUrl = data.poster
            this.plot = data.nation
        }
    }

    data class LoadData(
        val url: String,
        val title: String,
        val poster: String,
        val nation: String,
        val key: String,
        val keyid: String,
        val userAgent: String,
        val cookie: String,
        val licenseUrl: String,
        val drmKeys: Map<String, String> = emptyMap(),
        val headers: Map<String, String>,
    )

    private fun parseSources(data: String): List<LoadData> {
        val t = data.trim()
        return if (t.startsWith("[")) parseJson<List<LoadData>>(t) else listOf(parseJson<LoadData>(t))
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        // MPD (1080p) sources first.
        val sources = parseSources(data).sortedByDescending { it.url.contains("mpd") }
        var any = false
        for (ld in sources) {
            if (emitSource(ld, callback)) any = true
        }
        return any
    }

    private suspend fun emitSource(loadData: LoadData, callback: (ExtractorLink) -> Unit): Boolean {
        val srcName = name + if (loadData.url.contains("mpd")) " • MPD 1080p" else " • HLS"
        val headers = mutableMapOf<String, String>()
        headers.putAll(loadData.headers)
        headers["User-Agent"] = loadData.userAgent.ifEmpty { UA }
        if (loadData.cookie.isNotEmpty()) headers["Cookie"] = loadData.cookie

        if (loadData.url.contains("mpd")) {
            val hasValidKeys = loadData.key.isNotEmpty() && loadData.keyid.isNotEmpty() &&
                loadData.key.trim() != "null" && loadData.keyid.trim() != "null"
            val hasLicenseUrl = loadData.licenseUrl.isNotEmpty() && loadData.licenseUrl.trim() != "null"

            if (hasValidKeys) {
                val pairs = mutableListOf<Pair<String, String>>()
                for ((kidHex, keyHex) in loadData.drmKeys) {
                    val kidB64 = kidHex.hexToBase64UrlOrNull() ?: continue
                    val keyB64 = keyHex.hexToBase64UrlOrNull() ?: continue
                    pairs.add(kidB64 to keyB64)
                }
                if (pairs.isEmpty()) {
                    val nk = loadData.key.base64ToHexOrNull() ?: loadData.key.trim()
                    val nkid = loadData.keyid.base64ToHexOrNull() ?: loadData.keyid.trim()
                    pairs.add((nkid.hexToBase64UrlOrNull() ?: nkid) to (nk.hexToBase64UrlOrNull() ?: nk))
                }
                val packed = packClearKeyPairs(pairs)!!
                callback.invoke(
                    newDrmExtractorLink(srcName, srcName, loadData.url, INFER_TYPE, CLEARKEY_UUID) {
                        this.quality = Qualities.Unknown.value
                        if (headers.isNotEmpty()) this.headers = headers
                        this.kty = "oct"
                        this.key = packed.first
                        this.kid = packed.second
                    }
                )
                return true
            }

            if (hasLicenseUrl) {
                val mpdStr = getMpdStream(loadData.url, headers)
                val fetched = getAllDRMKeysFromLicenseServer(loadData.licenseUrl.trim(), extractMpdKidsB64(mpdStr))
                val packed = packClearKeyPairs(fetched.entries.map { it.key to it.value })
                callback.invoke(
                    newDrmExtractorLink(srcName, srcName, loadData.url, INFER_TYPE, CLEARKEY_UUID) {
                        this.quality = Qualities.Unknown.value
                        if (headers.isNotEmpty()) this.headers = headers
                        if (packed != null) {
                            this.kty = "oct"
                            this.key = packed.first
                            this.kid = packed.second
                        } else {
                            this.licenseUrl = loadData.licenseUrl.trim()
                        }
                    }
                )
                return true
            }

            callback.invoke(
                newExtractorLink(srcName, srcName, loadData.url, ExtractorLinkType.DASH) {
                    this.referer = ""
                    this.quality = Qualities.Unknown.value
                    if (headers.isNotEmpty()) this.headers = headers
                }
            )
            return true
        }

        val type = when {
            loadData.url.contains("&e=.m3u") || loadData.url.contains("play.php?") -> ExtractorLinkType.M3U8
            else -> INFER_TYPE
        }
        callback.invoke(
            newExtractorLink(srcName, srcName, loadData.url, type) {
                this.referer = ""
                this.quality = Qualities.Unknown.value
                if (headers.isNotEmpty()) this.headers = headers
            }
        )
        return true
    }
}

data class Playlist(
    val items: List<PlaylistItem> = emptyList(),
)

data class PlaylistItem(
    val title: String? = null,
    val attributes: Map<String, String> = emptyMap(),
    val headers: Map<String, String> = emptyMap(),
    val url: String? = null,
    val userAgent: String? = null,
    val key: String? = null,
    val keyid: String? = null,
    val cookie: String? = null,
    val licenseUrl: String? = null,
    val drmKeys: Map<String, String> = emptyMap(),
)

class IptvPlaylistParser {

    private fun String.hexOrNull(): String? {
        val normalizedHex = replace("-", "").trim()
        if (normalizedHex.isBlank() || normalizedHex.length % 2 != 0) return null
        return if (normalizedHex.matches(Regex("^[0-9a-fA-F]+$"))) normalizedHex.lowercase() else null
    }

    private fun String.base64ToHexOrNull(): String? {
        val value = trim().replace('-', '+').replace('_', '/')
        val padding = (4 - (value.length % 4)) % 4
        return try {
            Base64.decode(value + "=".repeat(padding), Base64.DEFAULT).joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun String.normalizeDrmHexOrNull(): String? {
        val trimmed = trim()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return null
        return trimmed.hexOrNull() ?: trimmed.base64ToHexOrNull()
    }

    private fun parseLicenseKeysMap(licenseKey: String): Map<String, String> {
        val trimmedKey = licenseKey.trim()
        if (!trimmedKey.startsWith("{")) return emptyMap()
        return try {
            val keys = JSONObject(trimmedKey).optJSONArray("keys") ?: return emptyMap()
            val parsed = mutableMapOf<String, String>()
            for (index in 0 until keys.length()) {
                val item = keys.optJSONObject(index) ?: continue
                val kid = item.optString("kid").normalizeDrmHexOrNull()
                val key = item.optString("k").normalizeDrmHexOrNull()
                if (!kid.isNullOrEmpty() && !key.isNullOrEmpty()) parsed[kid] = key
            }
            parsed
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun parseLicenseKeyPair(licenseKey: String): Pair<String?, String?>? {
        val trimmedKey = licenseKey.trim()
        if (trimmedKey.isEmpty()) return null

        if (trimmedKey.startsWith("{")) {
            return try {
                val keys = JSONObject(trimmedKey).optJSONArray("keys") ?: return null
                for (index in 0 until keys.length()) {
                    val item = keys.optJSONObject(index) ?: continue
                    val kid = item.optString("kid").normalizeDrmHexOrNull()
                    val key = item.optString("k").normalizeDrmHexOrNull()
                    if (kid != null || key != null) return key to kid
                }
                null
            } catch (_: Exception) {
                null
            }
        }

        val parts = when {
            trimmedKey.contains(":") -> trimmedKey.split(":", limit = 2)
            trimmedKey.contains(",") -> trimmedKey.split(",", limit = 2)
            else -> emptyList()
        }
        if (parts.size != 2) return null
        return parts[1].trim().normalizeDrmHexOrNull() to parts[0].trim().normalizeDrmHexOrNull()
    }

    private fun String?.hexBytesToBase64UrlOrNull(): String? {
        val bytes = this?.replace("-", "")?.chunked(2)?.mapNotNull {
            try { it.toInt(16).toByte() } catch (_: NumberFormatException) { null }
        }?.toByteArray()
        if (bytes == null || bytes.isEmpty()) return null
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    fun parseM3U(content: String): Playlist = parseM3U(content.byteInputStream())

    @Throws(PlaylistParserException::class)
    fun parseM3U(input: InputStream): Playlist {
        val allLines = input.bufferedReader().readLines()
        val playlistItems: MutableList<PlaylistItem> = mutableListOf()
        var i = 0

        var bufferedCookie: String? = null
        var bufferedUserAgent: String? = null
        var bufferedHeaders: Map<String, String> = emptyMap()
        var bufferedKey: String? = null
        var bufferedKeyId: String? = null
        var bufferedLicenseUrl: String? = null
        var bufferedDrmKeys: Map<String, String> = emptyMap()
        var bufferedTitle: String? = null
        var bufferedAttributes: Map<String, String> = emptyMap()

        while (i < allLines.size) {
            val line = allLines[i].trim()
            if (line.isNotEmpty()) {
                when {
                    line.startsWith(JioTVPlus.EXT_INF) -> {
                        bufferedTitle = line.getTitle()
                        bufferedAttributes = line.getAttributes()
                        val keyFromAttr = bufferedAttributes["key"] ?: bufferedAttributes["drm-key"]
                        val keyidFromAttr = bufferedAttributes["keyid"] ?: bufferedAttributes["drm-keyid"] ?: bufferedAttributes["kid"]
                        if (bufferedKey == null) bufferedKey = keyFromAttr
                        if (bufferedKeyId == null) bufferedKeyId = keyidFromAttr
                    }
                    line.startsWith("#EXTHTTP:") -> {
                        try {
                            val map = parseJson<Map<String, String>>(line.removePrefix("#EXTHTTP:").trim())
                                .mapKeys { it.key.lowercase(java.util.Locale.ROOT) }
                            map["cookie"]?.let { bufferedCookie = it }
                            map["user-agent"]?.let { bufferedUserAgent = it }
                            (map["referer"] ?: map["referrer"])?.let { bufferedHeaders = bufferedHeaders + ("Referer" to it) }
                            map["origin"]?.let { bufferedHeaders = bufferedHeaders + ("Origin" to it) }
                        } catch (_: Exception) {
                        }
                    }
                    line.startsWith(JioTVPlus.EXT_VLC_OPT) -> {
                        val userAgent = line.getTagValue("http-user-agent")
                        val referrer = line.getTagValue("http-referrer") ?: line.getTagValue("http-referer")
                        val cookie = line.getTagValue("http-cookie")
                        if (userAgent != null) bufferedUserAgent = userAgent
                        if (cookie != null) bufferedCookie = cookie
                        if (referrer != null) bufferedHeaders = bufferedHeaders + ("Referer" to referrer)
                    }
                    line.startsWith("#KODIPROP:inputstream.adaptive.license_key=") -> {
                        val licenseKey = line.removePrefix("#KODIPROP:inputstream.adaptive.license_key=").trim()
                        if (licenseKey.startsWith("http://") || licenseKey.startsWith("https://")) {
                            bufferedLicenseUrl = licenseKey
                        } else if (licenseKey.startsWith("{")) {
                            val parsedKeys = parseLicenseKeysMap(licenseKey)
                            if (parsedKeys.isNotEmpty()) {
                                bufferedDrmKeys = parsedKeys
                                parsedKeys.entries.firstOrNull()?.let {
                                    if (bufferedKey == null) bufferedKey = it.value
                                    if (bufferedKeyId == null) bufferedKeyId = it.key
                                }
                            }
                            parseLicenseKeyPair(licenseKey)?.let { (key, keyId) ->
                                if (key != null) bufferedKey = key
                                if (keyId != null) bufferedKeyId = keyId
                            }
                        } else {
                            val parts = when {
                                licenseKey.contains(":") -> licenseKey.split(":")
                                licenseKey.contains(",") -> licenseKey.split(",")
                                else -> listOf(licenseKey)
                            }
                            parts.getOrNull(1).hexBytesToBase64UrlOrNull()?.let { bufferedKey = it }
                            parts.getOrNull(0).hexBytesToBase64UrlOrNull()?.let { bufferedKeyId = it }
                        }
                    }
                    !line.startsWith("#") -> {
                        var fullLine = line
                        var j = i + 1
                        while (j < allLines.size && !allLines[j].trim().startsWith("#") && allLines[j].trim().isNotEmpty()) {
                            fullLine += allLines[j].trim()
                            j++
                        }
                        i = j - 1

                        val urlReferrer = fullLine.getUrlParameter("referer") ?: fullLine.getUrlParameter("referrer")
                        val urlOrigin = fullLine.getUrlParameter("origin")
                        var finalHeaders = bufferedHeaders
                        if (urlReferrer != null) finalHeaders = finalHeaders + ("Referer" to urlReferrer)
                        if (urlOrigin != null) finalHeaders = finalHeaders + ("Origin" to urlOrigin)

                        playlistItems.add(
                            PlaylistItem(
                                title = bufferedTitle ?: "Unknown Channel",
                                attributes = bufferedAttributes,
                                headers = finalHeaders,
                                url = fullLine.getUrl(),
                                userAgent = fullLine.getUrlParameter("user-agent") ?: bufferedUserAgent,
                                key = fullLine.getUrlParameter("key") ?: bufferedKey,
                                keyid = fullLine.getUrlParameter("keyid") ?: bufferedKeyId,
                                cookie = fullLine.getUrlParameter("cookie") ?: bufferedCookie,
                                licenseUrl = fullLine.getUrlParameter("licenseUrl") ?: bufferedLicenseUrl,
                                drmKeys = bufferedDrmKeys,
                            )
                        )

                        bufferedCookie = null
                        bufferedUserAgent = null
                        bufferedHeaders = emptyMap()
                        bufferedKey = null
                        bufferedKeyId = null
                        bufferedLicenseUrl = null
                        bufferedDrmKeys = emptyMap()
                        bufferedTitle = null
                        bufferedAttributes = emptyMap()
                    }
                }
            }
            i++
        }
        return Playlist(playlistItems)
    }

    private fun String.replaceQuotesAndTrim(): String = replace("\"", "").trim()

    private fun String.lastUnquotedComma(): Int {
        var lastCommaIndex = -1
        var insideQuotes = false
        for (i in indices) {
            when (this[i]) {
                '"' -> insideQuotes = !insideQuotes
                ',' -> if (!insideQuotes) lastCommaIndex = i
            }
        }
        return lastCommaIndex
    }

    private fun String.getTitle(): String? {
        val afterExtInf = replace(M3U_EXTINF_PREFIX_RX, "").trim()
        val lastCommaIndex = afterExtInf.lastUnquotedComma()
        return if (lastCommaIndex != -1 && lastCommaIndex < afterExtInf.length - 1) {
            afterExtInf.substring(lastCommaIndex + 1).trim().replaceQuotesAndTrim()
        } else {
            afterExtInf.split(",").lastOrNull()?.replaceQuotesAndTrim()
        }
    }

    private fun String.getUrl(): String? = split("|").firstOrNull()?.replaceQuotesAndTrim()

    private fun String.getUrlParameter(key: String): String? {
        val paramsString = (if (contains('|')) substringAfterLast('|') else this).replaceQuotesAndTrim()
        for (param in paramsString.split("&")) {
            val keyValuePair = param.split("=", limit = 2)
            if (keyValuePair.size == 2 && keyValuePair[0].trim().equals(key, ignoreCase = true)) {
                return keyValuePair[1].trim().replaceQuotesAndTrim()
            }
        }
        return null
    }

    private fun String.getAttributes(): Map<String, String> {
        val afterExtInf = replace(M3U_EXTINF_PREFIX_RX, "").trim()
        val lastCommaIndex = afterExtInf.lastUnquotedComma()
        val attributesString = if (lastCommaIndex != -1) afterExtInf.substring(0, lastCommaIndex).trim() else afterExtInf.trim()
        val attributes = mutableMapOf<String, String>()
        M3U_ATTRIBUTE_RX.findAll(attributesString).forEach { matchResult ->
            val key = matchResult.groups[1]?.value ?: ""
            val value = matchResult.groups[2]?.value ?: matchResult.groups[3]?.value ?: ""
            if (key.isNotEmpty()) attributes[key] = value.trim()
        }
        return attributes
    }

    private fun String.getTagValue(key: String): String? =
        Regex("$key=(.*)", RegexOption.IGNORE_CASE).find(this)?.groups?.get(1)?.value?.replaceQuotesAndTrim()
}

sealed class PlaylistParserException(message: String) : Exception(message) {
    class InvalidHeader :
        PlaylistParserException("Invalid file header. Header doesn't start with #EXTM3U")
}
