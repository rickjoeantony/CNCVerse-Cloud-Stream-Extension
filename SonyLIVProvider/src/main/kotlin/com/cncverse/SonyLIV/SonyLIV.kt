package com.cncverse.SonyLIV

import android.util.Base64
import com.cncverse.BuildConfig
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
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

class SonyLIV : MainAPI() {
    companion object {
        var context: android.content.Context? = null
        const val SERVER = "https://sxcce.dpdns.org"
        const val API = "https://apiv2.sonyliv.com/AGL"
        const val WEB = "$API/2.6/R/ENG/WEB/IN/MH"
        const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/114.0.0.0 Safari/537.36"
        const val IMG = "https://origin-staticv2.sonyliv.com/"

        @Volatile private var secToken: String? = null
        @Volatile private var secAt = 0L
        @Volatile private var seeded = false
    }

    override var lang = "en"
    override var mainUrl = SERVER
    override var name = "SonyLIV"
    override val hasMainPage = true
    override val hasChromecastSupport = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)

    private val categories = listOf("7745" to "Movies", "7738" to "TV Shows", "35223" to "Premium")

    // Anonymous web security token, cached for 5 minutes.
    private suspend fun secToken(): String {
        val now = System.currentTimeMillis()
        secToken?.let { if (now - secAt < 300_000) return it }
        if (!seeded) {
            try {
                app.get("https://www.sonyliv.com/", headers = mapOf("User-Agent" to UA))
            } catch (_: Exception) {
            }
            seeded = true
        }
        val r = app.get("$API/1.4/A/ENG/WEB/ALL/GETTOKEN", headers = mapOf("User-Agent" to UA)).text
        val t = JSONObject(r).optString("resultObj")
        secToken = t
        secAt = now
        return t
    }

    private suspend fun apiGet(url: String): JSONObject {
        val r = app.get(url, headers = mapOf("User-Agent" to UA, "security_token" to secToken())).text
        return JSONObject(r)
    }

    private fun img(s: String?): String? {
        if (s.isNullOrBlank()) return null
        return if (s.startsWith("http")) s else IMG + s.trimStart('/')
    }

    private fun jioImg(s: String?): String? {
        if (s.isNullOrBlank()) return null
        return if (s.startsWith("http")) s else "https://img.media.jio.com/" + s.trimStart('/')
    }

    private fun JSONObject.meta(): JSONObject = optJSONObject("metadata") ?: JSONObject()

    private fun mapType(s: String?): TvType = when (s?.uppercase()) {
        "SHOW", "TV_SHOW", "SEASON" -> TvType.TvSeries
        else -> TvType.Movie
    }

    // type: "movie" / "series" (SonyLIV catalog) or "jiomovie" / "jioseries" (Jio search hits).
    data class Item(
        val id: String,
        val title: String? = null,
        val poster: String? = null,
        val type: String = "movie",
    )

    private fun itemToSearch(it: Item): SearchResponse {
        val tv = if (it.type.contains("series")) TvType.TvSeries else TvType.Movie
        return newMovieSearchResponse(it.title ?: "Untitled", it.toJson(), tv) {
            this.posterUrl = it.poster
        }
    }

    private fun containerToItem(c: JSONObject?): Item? {
        if (c == null) return null
        val id = c.optString("id").takeIf { it.isNotBlank() } ?: return null
        val m = c.meta()
        val title = m.optString("title").ifBlank { m.optString("episodeTitle") }
        if (title.isBlank()) return null
        val emf = m.optJSONObject("emfAttributes")
        val posterRaw = emf?.optString("portrait_thumb")?.ifBlank { emf.optString("poster") }
        val type = if (mapType(m.optString("objectSubtype")) == TvType.TvSeries) "series" else "movie"
        return Item(id, title, img(posterRaw), type)
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        if (page > 1) return newHomePageResponse(emptyList(), false)
        val lists = ArrayList<HomePageList>()
        for ((catId, _) in categories) {
            val root = try {
                apiGet("$WEB/PAGE/$catId?kids_safe=true&from=02&to=30")
                    .optJSONObject("resultObj")?.optJSONArray("containers") ?: JSONArray()
            } catch (_: Exception) {
                JSONArray()
            }
            val trays = ArrayList<Pair<String, String>>()
            for (i in 0 until root.length()) {
                val t = root.optJSONObject(i) ?: continue
                val m = t.meta()
                val title = m.optString("label").ifBlank { m.optString("title") }
                val total = t.optJSONObject("assets")?.optInt("total") ?: 0
                val uri = t.optJSONArray("actions")?.optJSONObject(0)?.optString("uri")
                    ?: t.optJSONObject("retrieveItems")?.optString("uri")
                    ?: ""
                if (title.isNotBlank() && uri.isNotBlank() && total > 0) trays.add(title to uri.trimStart('/'))
                if (trays.size >= 6) break
            }
            trays.amap { (title, uri) ->
                val items = fetchTray(uri, 0, 19)
                if (items.isNotEmpty()) {
                    synchronized(lists) {
                        lists.add(HomePageList(title, items.map { itemToSearch(it) }, false))
                    }
                }
            }
        }
        return newHomePageResponse(lists, false)
    }

    private suspend fun fetchTray(uri: String, from: Int, to: Int): List<Item> {
        return try {
            val arr = apiGet("$WEB/${uri.trimStart('/')}?from=$from&to=$to&kids_safe=false")
                .optJSONObject("resultObj")?.optJSONArray("containers") ?: return emptyList()
            (0 until arr.length()).mapNotNull { containerToItem(arr.optJSONObject(it)) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // SonyLIV's own search is unavailable to anonymous clients, so search via the Jio catalog.
    override suspend fun search(query: String): List<SearchResponse> {
        val q = URLEncoder.encode(query, "UTF-8")
        val data = try {
            val body = app.get(
                "https://tv.media.jio.com/apis/v2.3/search/search?query=$q",
                headers = mapOf(
                    "Accept" to "*/*",
                    "devicetype" to "phone",
                    "m-rating" to "100",
                    "origin" to "https://www.jiotv.com",
                    "os" to "android",
                    "referer" to "https://www.jiotv.com/",
                    "usergroup" to BuildConfig.SONYLIV_JIO_USERGROUP,
                    "User-Agent" to UA,
                )
            ).text
            JSONObject(body).optJSONObject("data")
        } catch (_: Exception) {
            null
        } ?: return emptyList()

        val out = ArrayList<Item>()
        fun take(arr: JSONArray?, isShow: Boolean) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                if (!it.optString("provider").startsWith("SonyLIV")) continue
                val cid = it.optString("contentId").takeIf { c -> c.isNotBlank() } ?: continue
                val name = (if (isShow) it.optString("showname") else it.optString("clip_name"))
                    .ifBlank { it.optString("clip_name") }
                val poster = jioImg(it.optString("clip_thumbnail").ifBlank { it.optString("image") })
                out.add(Item(cid, name, poster, if (isShow) "jioseries" else "jiomovie"))
            }
        }
        take(data.optJSONArray("movies"), false)
        take(data.optJSONArray("shows"), true)
        return out.distinctBy { baseTitle(it.title) }.map { itemToSearch(it) }
    }

    private fun baseTitle(t: String?): String {
        if (t.isNullOrBlank()) return ""
        return t.replace(
            Regex(
                "\\s*\\((?:Tamil|Telugu|Hindi|Malayalam|Kannada|Bengali|Gujarati|Marathi|Punjabi|Oriya|Odia|English)\\)\\s*$",
                RegexOption.IGNORE_CASE
            ), ""
        ).trim().lowercase()
    }

    override suspend fun load(url: String): LoadResponse {
        val orig = parseJson<Item>(url)
        var item = orig
        if (orig.type == "jiomovie" || orig.type == "jioseries") {
            // Map the Jio content id to its SonyLIV asset id.
            val asset = try {
                JSONObject(app.get("$SERVER/sl/jiosony/${orig.id}").text).optString("asset")
            } catch (_: Exception) {
                ""
            }
            if (asset.isBlank()) {
                return if (orig.type == "jioseries") {
                    newTvSeriesLoadResponse(orig.title ?: "Untitled", url, TvType.TvSeries, emptyList()) {
                        this.posterUrl = orig.poster
                    }
                } else {
                    newMovieLoadResponse(orig.title ?: "Untitled", url, TvType.Movie, "jio:${orig.id}") {
                        this.posterUrl = orig.poster
                    }
                }
            }
            item = orig.copy(id = asset, type = if (orig.type == "jioseries") "series" else "movie")
        }

        val detail = try {
            apiGet("$WEB/DETAIL/${item.id}?kids_safe=false&from=0&to=9")
                .optJSONObject("resultObj")?.optJSONArray("containers")?.optJSONObject(0)
        } catch (_: Exception) {
            null
        }
        val m = detail?.meta() ?: JSONObject()
        val title = m.optString("title").ifBlank { item.title ?: "Untitled" }
        val plot = m.optString("longDescription").ifBlank { m.optString("shortDescription").ifBlank { null } }
        val emf = m.optJSONObject("emfAttributes")
        val poster = img(emf?.optString("portrait_thumb")?.ifBlank { null } ?: emf?.optString("poster")) ?: item.poster
        val sub = m.optString("objectSubtype").uppercase()
        val backdrop = img(
            emf?.optString("detail_cover_bg")?.ifBlank { null }
                ?: emf?.optString("tv_background_image")?.ifBlank { null }
                ?: emf?.optString("img_cover_3840_2160")
        )
        val yr = m.optInt("year").takeIf { it > 0 }
        val tagList = m.optJSONArray("genres")?.let { g -> (0 until g.length()).mapNotNull { g.optString(it).ifBlank { null } } }
        val cast = parseCast(emf?.optString("cast_and_crew"))
        val durMin = m.optInt("duration").takeIf { it > 0 }?.let { it / 60 }
        val star = m.optDouble("starRating", 0.0).takeIf { it > 0 }

        fun LoadResponse.applyMeta() {
            this.posterUrl = poster
            this.backgroundPosterUrl = backdrop
            this.plot = plot
            this.year = yr
            this.tags = tagList
            this.duration = durMin
            if (cast.isNotEmpty()) this.actors = cast.map { ActorData(Actor(it)) }
            if (star != null) this.score = Score.from10(star)
        }

        if (sub == "SHOW" || sub == "TV_SHOW" || item.type == "series") {
            val episodes = ArrayList<Episode>()
            val children = detail?.optJSONArray("containers") ?: JSONArray()
            for (i in 0 until children.length()) {
                val ch = children.optJSONObject(i) ?: continue
                if (ch.meta().optString("contentSubtype").uppercase() == "EPISODE") {
                    episodes.add(episodeFrom(ch, 1))
                    continue
                }
                val seasonNum = Regex("(?i)season\\s*(\\d+)").find(ch.meta().optString("title"))
                    ?.groupValues?.get(1)?.toIntOrNull() ?: (i + 1)
                episodes.addAll(fetchSeason(ch.optString("id"), seasonNum))
            }
            return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) { applyMeta() }
        }

        // Bundles wrap the playable movie asset as a child container.
        var playAsset = item.id
        val children = detail?.optJSONArray("containers")
        if (children != null) {
            for (i in 0 until children.length()) {
                val ch = children.optJSONObject(i) ?: continue
                val ct = ch.meta().optString("contentSubtype").uppercase()
                val cs = ch.meta().optString("objectSubtype").uppercase()
                if (ct == "MOVIE" || cs == "MOVIE") {
                    playAsset = ch.optString("id")
                    break
                }
            }
        }
        return newMovieLoadResponse(title, url, TvType.Movie, "$playAsset\u0001$title") { applyMeta() }
    }

    private fun parseCast(s: String?): List<String> {
        if (s.isNullOrBlank()) return emptyList()
        val seg = s.split("|").firstOrNull { it.trim().startsWith("Cast", ignoreCase = true) } ?: return emptyList()
        return seg.substringAfter(":").split(",").map { it.trim() }.filter { it.isNotBlank() }.take(20)
    }

    private fun episodeFrom(c: JSONObject, season: Int): Episode {
        val m = c.meta()
        val epNo = m.optInt("episodeNumber").takeIf { it > 0 }
        val nm = m.optString("episodeTitle").ifBlank { m.optString("title") }
        val emf = m.optJSONObject("emfAttributes")
        return newEpisode(c.optString("id")) {
            this.name = nm.ifBlank { epNo?.let { "Episode $it" } ?: "Episode" }
            this.season = season
            this.episode = epNo
            this.posterUrl = img(emf?.optString("landscape_thumb")?.ifBlank { emf.optString("thumbnail") })
            this.description = m.optString("longDescription").ifBlank { null }
        }
    }

    private suspend fun fetchSeason(seasonId: String, season: Int): List<Episode> {
        if (seasonId.isBlank()) return emptyList()
        val eps = ArrayList<Episode>()
        try {
            for (p in 0 until 10) {
                val from = p * 10
                val to = from + 9
                val kids = apiGet("$API/1.4/A/ENG/WEB/IN/CONTENT/DETAIL/BUNDLE/$seasonId?from=$from&to=$to")
                    .optJSONObject("resultObj")?.optJSONArray("containers")?.optJSONObject(0)?.optJSONArray("containers")
                if (kids == null || kids.length() == 0) break
                for (i in 0 until kids.length()) {
                    kids.optJSONObject(i)?.let { eps.add(episodeFrom(it, season)) }
                }
                if (kids.length() < 10) break
            }
        } catch (_: Exception) {
        }
        return eps
    }

    data class PlaySource(
        val mpd: String = "",
        val isEncrypted: Boolean = false,
        val clearkey: Map<String, String> = emptyMap(),
        val laURL: String? = null,
    )

    // data: "<asset>\u0001<title>" (movie), "<asset>" (episode) or "jio:<id>" (unmapped Jio hit).
    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val d = data.removePrefix("$SERVER/")
        val reqUrl = if (d.startsWith("jio:")) {
            "$SERVER/sl/jio/${d.removePrefix("jio:")}.json"
        } else {
            val parts = d.split("\u0001", limit = 2)
            val title = parts.getOrNull(1) ?: ""
            val q = if (title.isBlank()) "" else "?title=" + URLEncoder.encode(title, "UTF-8")
            "$SERVER/sl/${parts[0]}.json$q"
        }
        return try {
            val src = parseJson<PlaySource>(app.get(reqUrl).text)
            if (src.mpd.isEmpty()) return false
            if (src.isEncrypted && src.clearkey.isNotEmpty()) {
                val pairs = src.clearkey.mapNotNull { (kidHex, keyHex) ->
                    val kid = hexToB64UrlOrNull(kidHex) ?: return@mapNotNull null
                    val key = hexToB64UrlOrNull(keyHex) ?: return@mapNotNull null
                    kid to key
                }
                val packed = packClearKeyPairs(pairs) ?: return false
                callback.invoke(
                    newDrmExtractorLink(name, name, src.mpd, INFER_TYPE, CLEARKEY_UUID) {
                        this.quality = Qualities.Unknown.value
                        this.kty = "oct"
                        this.key = packed.first
                        this.kid = packed.second
                    }
                )
            } else {
                callback.invoke(
                    newExtractorLink(name, name, src.mpd, ExtractorLinkType.DASH) {
                        this.quality = Qualities.Unknown.value
                    }
                )
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun hexToB64UrlOrNull(s: String): String? {
        val hex = s.trim().replace("-", "")
        if (hex.isEmpty() || hex.length % 2 != 0 || !hex.matches(Regex("^[0-9a-fA-F]+$"))) return null
        return try {
            val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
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
}
