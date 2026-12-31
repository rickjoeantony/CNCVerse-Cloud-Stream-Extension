package com.cncverse.clowniptv

import android.content.Context
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.lagradost.cloudstream3.CommonActivity.showToast
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class ClownIPTVPlugin : Plugin() {
    override fun load(context: Context) {
        val prefs = context.getSharedPreferences(ClownIPTVProvider.PREFS_NAME, Context.MODE_PRIVATE)
        registerMainAPI(ClownIPTVProvider(prefs))

        val activity = context as? AppCompatActivity ?: return
        openSettings = {
            val checked = booleanArrayOf(prefs.getBoolean(ClownIPTVProvider.PREF_SHOW_ADULT, false))
            AlertDialog.Builder(activity)
                .setTitle("Clown IPTV")
                .setMultiChoiceItems(arrayOf("Show NSFW / adult (18+) channels"), checked) { _, _, on ->
                    checked[0] = on
                }
                .setPositiveButton("Save") { _, _ ->
                    prefs.edit().putBoolean(ClownIPTVProvider.PREF_SHOW_ADULT, checked[0]).apply()
                    showToast(
                        if (checked[0]) "Adult channels on. Reload the home page."
                        else "Adult channels hidden. Reload the home page."
                    )
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }
}
