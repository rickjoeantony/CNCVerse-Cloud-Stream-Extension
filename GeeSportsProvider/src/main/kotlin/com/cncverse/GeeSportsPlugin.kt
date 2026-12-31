package com.cncverse

import android.content.Context
import androidx.appcompat.app.AppCompatActivity
import com.lagradost.cloudstream3.CommonActivity.activity
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import kotlinx.coroutines.runBlocking

/**
 * CloudStream plugin entry-point for GeeSports.
 *
 * On load it:
 *  1. Always registers [GeeSportsLiveEventsProvider] (live sports, non-removable).
 *  2. Fetches the provider/category list from the GeeSports API.
 *  3. Registers whichever providers the user enabled in settings.
 */
@CloudstreamPlugin
class GeeSportsPlugin : Plugin() {

    private val sharedPref = activity?.getSharedPreferences("GeeSports", Context.MODE_PRIVATE)

    private var iptvProviders: List<Map<String, Any>> = emptyList()

    override fun load(context: Context) {
        GeeSports.context = context
        GeeSportsLiveEventsProvider.context = context

        // Always available — Live Events (not user-configurable)
        registerMainAPI(GeeSportsLiveEventsProvider())

        // Fetch provider list from API
        iptvProviders = runBlocking { GeeSportsProviderManager.fetchProviders() }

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
                    registerMainAPI(GeeSportsLiveEventsProvider(displayTitle, catLink))
                } else {
                    registerMainAPI(GeeSports(displayTitle, catLink, p["xorKey"] as? String ?: ""))
                }
            }

        // Hook up the settings screen
        val act = context as AppCompatActivity
        openSettings = {
            GeeSportsSettings(
                this,
                sharedPref,
                iptvProviders.mapNotNull { it["title"] as? String }
            ).show(act.supportFragmentManager, "GeeSportsSettings")
        }
    }
}
