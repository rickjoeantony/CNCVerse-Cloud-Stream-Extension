package com.cncverse

import android.content.Context
import androidx.appcompat.app.AppCompatActivity
import com.lagradost.cloudstream3.CommonActivity.activity
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import kotlinx.coroutines.runBlocking

/**
 * CloudStream plugin entry-point for CrexiFy.
 *
 * On load it:
 *  1. Always registers [CrexiFyLiveEventsProvider] for live sports and highlights (non-removable).
 *  2. Fetches the provider/category list from the CrexiFy API.
 *  3. Registers whichever providers the user enabled in settings.
 */
@CloudstreamPlugin
class CrexiFyPlugin : Plugin() {

    private val sharedPref = activity?.getSharedPreferences("CrexiFy", Context.MODE_PRIVATE)

    private var iptvProviders: List<Map<String, Any>> = emptyList()

    override fun load(context: Context) {
        CrexiFy.context = context
        CrexiFyLiveEventsProvider.context = context

        // Always available — Live Events (not user-configurable)
        registerMainAPI(CrexiFyLiveEventsProvider())
        registerMainAPI(CrexiFyLiveEventsProvider("🎬CrexiFy Highlights", "highlights.txt"))

        // Fetch provider list from API
        iptvProviders = runBlocking { CrexiFyProviderManager.fetchProviders() }

        // Determine which are enabled in settings
        val providerSettings = iptvProviders.mapNotNull { p ->
            val title = p["title"] as? String ?: return@mapNotNull null
            title to (sharedPref?.getBoolean(title, false) ?: false)
        }.toMap()

        iptvProviders
            .filter { p ->
                val title = p["title"] as? String
                title != null && providerSettings[title] == true
            }
            .forEach { p ->
                val title = p["title"] as String
                val catLink = p["catLink"] as String
                val type = p["type"] as? String ?: "m3u"
                val displayTitle = "📺 $title"
                if (type == "custom") {
                    registerMainAPI(CrexiFyLiveEventsProvider(displayTitle, catLink))
                } else {
                    registerMainAPI(CrexiFy(displayTitle, catLink, p["xorKey"] as? String ?: ""))
                }
            }

        // Hook up the settings screen
        val act = context as AppCompatActivity
        openSettings = {
            CrexiFySettings(
                this,
                sharedPref,
                iptvProviders.mapNotNull { it["title"] as? String }
            ).show(act.supportFragmentManager, "CrexiFySettings")
        }
    }
}
