package com.cncverse.clowniptv

import android.content.SharedPreferences
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LiveSearchResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newLiveSearchResponse
import com.lagradost.cloudstream3.newLiveStreamLoadResponse
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

class ClownIPTVProvider(private val prefs: SharedPreferences? = null) : MainAPI() {
    override var mainUrl = "https://sxcce.dpdns.org"
    override var name = "Clown IPTV"
    override var lang = "en"
    override val hasMainPage = true
    override val hasChromecastSupport = true
    override val supportedTypes = setOf(TvType.Live)

    data class Channel(
        val name: String,
        val url: String,
        val logo: String = "",
        val section: String = "",
        val adult: Boolean = false,
    )

    private val lock = Mutex()
    @Volatile private var channels: List<Channel> = emptyList()
    @Volatile private var rows: Map<String, List<Channel>> = emptyMap()
    @Volatile private var loadedAt = 0L

    private fun showAdult() = prefs?.getBoolean(PREF_SHOW_ADULT, false) == true

    private suspend fun catalog(): Map<String, List<Channel>> = lock.withLock {
        if (rows.isNotEmpty() && System.currentTimeMillis() - loadedAt < PLAYLIST_TTL_MS) return rows
        val parsed = runCatching { parse(app.get("$mainUrl/playlist.m3u", timeout = 60L).text) }
            .getOrDefault(emptyList())
        if (parsed.isNotEmpty()) {
            channels = parsed
            rows = parsed.groupBy { rowOf(it) }
            loadedAt = System.currentTimeMillis()
        }
        rows
    }

    override val mainPage = mainPageOf(*ROW_ORDER.map { it to it }.toTypedArray())

    private fun Channel.toSearchResponse(): LiveSearchResponse =
        newLiveSearchResponse(name, toJson(), TvType.Live) {
            posterUrl = logo.ifBlank { null }
        }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        if (request.data == ROW_ADULT && !showAdult()) {
            return newHomePageResponse(HomePageList(request.name, emptyList(), true), false)
        }
        val list = catalog()[request.data].orEmpty()
        val start = (page - 1) * ROW_PAGE_SIZE
        val slice = if (start < list.size) list.subList(start, minOf(start + ROW_PAGE_SIZE, list.size)) else emptyList()
        return newHomePageResponse(
            HomePageList(request.name, slice.map { it.toSearchResponse() }, true),
            start + ROW_PAGE_SIZE < list.size
        )
    }

    override suspend fun search(query: String): List<SearchResponse> {
        catalog()
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val adultOk = showAdult()
        return channels.asSequence()
            .filter { adultOk || !it.adult }
            .filter { it.name.contains(q, true) || it.section.contains(q, true) }
            .take(200)
            .map { it.toSearchResponse() }
            .toList()
    }

    override suspend fun load(url: String): LoadResponse {
        val ch = parseJson<Channel>(url)
        return newLiveStreamLoadResponse(ch.name, url, url) {
            posterUrl = ch.logo.ifBlank { null }
            plot = ch.section.ifBlank { null }
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val ch = parseJson<Channel>(data)
        callback(
            newExtractorLink(name, ch.name, ch.url, ExtractorLinkType.M3U8) {
                quality = Qualities.Unknown.value
            }
        )
        return true
    }

    companion object {
        const val PREFS_NAME = "ClownIPTV"
        const val PREF_SHOW_ADULT = "show_adult"
        private const val PLAYLIST_TTL_MS = 30 * 60 * 1000L
        private const val ROW_PAGE_SIZE = 60

        private const val ROW_INDIA = "India"
        private const val ROW_PPV = "PPV & Events"
        private const val ROW_ARABIC = "Arabic"
        private const val ROW_NORDIC = "Nordic"
        private const val ROW_LATIN = "Latin America"
        private const val ROW_247 = "24/7"
        private const val ROW_OTHER = "Other"
        private const val ROW_ADULT = "Adult (18+)"

        private val PREFIX_ROWS: Map<String, String> = HashMap<String, String>().apply {
            fun row(name: String, vararg codes: String) = codes.forEach { put(it, name) }
            row(ROW_INDIA, "IN", "ASIA-IN", "UK-IN", "IND", "INDIA")
            row(ROW_PPV, "PPV", "VIP")
            row("United States", "US", "USA")
            row("United Kingdom", "UK")
            row("Canada", "CA")
            row("Pakistan", "PK", "VIP - PK", "VIP-PK")
            row("Bangladesh", "BD")
            row("Sri Lanka", "SRI LANKA", "LK", "SL")
            row(
                ROW_ARABIC, "AR", "AR-SP", "AR-KIDS", "AR-VIP", "AR_NS", "SH", "ISLAM", "BEIN", "OSN", "MBC",
                "MYHD", "ROT", "ART", "EGY", "IRAQ", "KSA", "UAE", "KUW", "KU", "QATAR", "BAHR", "OMAN",
                "YEMEN", "JOR", "LEB", "SYR", "PALES", "LBY", "TUN", "DZ", "MA", "SUDAN"
            )
            row("France", "FR", "FR-CAR", "FR-REU")
            row("Germany", "DE")
            row("Spain", "ES")
            row("Italy", "IT")
            row("Portugal", "PT")
            row("Turkey", "TR")
            row("Netherlands & Belgium", "NL", "BE")
            row(ROW_NORDIC, "SW", "SE", "DK", "NO", "FI", "IC")
            row("Albania", "AL")
            row("Ex-Yugoslavia", "EXYU", "SRB")
            row("Greece", "GR")
            row("Poland", "PL")
            row("Romania", "RO")
            row("Russia", "RU")
            row("Iran & Afghanistan", "IR", "AF")
            row("Africa", "DSTV")
            row("Australia", "AU")
            row(ROW_LATIN, "MX", "ARG", "CO", "LATINO", "BR", "LATIN-BR", "UY", "DO", "CR", "CAR")
        }

        val ROW_ORDER: List<String> = run {
            val pinned = listOf(ROW_INDIA, ROW_PPV, "United States", "United Kingdom", "Canada")
            val tail = listOf(ROW_247, ROW_OTHER, ROW_ADULT)
            pinned + PREFIX_ROWS.values.distinct().filter { it !in pinned }.sorted() + tail
        }

        private val ADULT = Regex("""\b(XXX|ADULT|18\+)|\+18\b""", RegexOption.IGNORE_CASE)
        private val ADULT_NAME = Regex("""\bXXX\b|\b18\+|\+18\b""", RegexOption.IGNORE_CASE)
        private val LOGO = Regex("tvg-logo=\"([^\"]*)\"")

        fun isSeparator(name: String) = "✦●✦" in name || "◆◆◆" in name

        fun rowOf(ch: Channel): String {
            if (ch.adult) return ROW_ADULT
            if ('|' !in ch.name) return ROW_OTHER
            val prefix = ch.name.substringBefore('|').trim().uppercase(Locale.ROOT)
            if (prefix.startsWith(ROW_247)) return ROW_247
            return PREFIX_ROWS[prefix]
                ?: PREFIX_ROWS[prefix.substringBefore('-').trim()]
                ?: ROW_OTHER
        }

        fun parse(text: String): List<Channel> {
            val out = ArrayList<Channel>(30000)
            var info: String? = null
            var section = ""
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("#EXTINF")) {
                    info = line
                    continue
                }
                if (line.isEmpty() || line.startsWith("#")) continue
                val meta = info ?: continue
                info = null
                val name = meta.substringAfterLast(',', "").trim()
                val logo = LOGO.find(meta)?.groupValues?.get(1) ?: ""
                if (isSeparator(name)) {
                    section = name.replace("✦●✦", "").replace("◆◆◆", "").trim(' ', '|')
                } else if (name.isNotEmpty()) {
                    val prefix = name.substringBefore('|', "").trim()
                    val adult = ADULT.containsMatchIn(prefix) || ADULT.containsMatchIn(section) ||
                        ADULT_NAME.containsMatchIn(name)
                    out.add(Channel(name, line, logo, section, adult))
                }
            }
            return out
        }
    }
}
