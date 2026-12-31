package com.cncverse.JioTVPlus

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class JioTVPlusPlugin : Plugin() {
    override fun load(context: Context) {
        JioTVPlus.context = context
        registerMainAPI(JioTVPlus())
    }
}
