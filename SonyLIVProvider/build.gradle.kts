// use an integer for version numbers
version = 2

android {
    defaultConfig {
        // JioTV catalog "usergroup" header used by SonyLIV search. Declared here
        // instead of being hardcoded in Kotlin. No env vars.
        buildConfigField("String", "SONYLIV_JIO_USERGROUP", "\"tvYR7NSNn7rymo3F\"")
    }
}

cloudstream {
    description = "SonyLIV movies & shows via jio"
    authors = listOf("rickjoeantony")
    status = 1
    tvTypes = listOf("Movie", "TvSeries")
    language = "en"
    iconUrl = "https://raw.githubusercontent.com/rickjoeantony/CNCVerse-Cloud-Stream-Extension/master/SonyLIVProvider/icon.png"
}
