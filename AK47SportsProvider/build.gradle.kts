// use an integer for version numbers
version = 4

dependencies {
    implementation("androidx.core:core:1.16.0")
    implementation("com.google.android.material:material:1.12.0")
}

android {
    defaultConfig {
        // AES key/IV pairs (native, main and playback payload formats) and the
        // category XOR suffix used by AK47SportsCryptoUtils. Declared here
        // instead of being hardcoded in Kotlin. No environment variables.
        buildConfigField("String", "AK47SPORTS_NATIVE_KEY", "\"az1sUE8zNnNUVXpN\"")
        buildConfigField("String", "AK47SPORTS_NATIVE_IV", "\"dz00QVhsNmZZU0Fw\"")
        buildConfigField("String", "AK47SPORTS_MAIN_KEY", "\"l9K5bT5xC1wP7pK1\"")
        buildConfigField("String", "AK47SPORTS_MAIN_IV", "\"k5K4nN7oU8hL6l19\"")
        buildConfigField("String", "AK47SPORTS_PLAYBACK_KEY", "\"l2K5wB8xC1wP7rK1\"")
        buildConfigField("String", "AK47SPORTS_PLAYBACK_IV", "\"n0K4nP8uB8hH1l18\"")
        buildConfigField("String", "AK47SPORTS_CATEGORY_XOR_SUFFIX", "\"K7mP2xQ9vL\"")
        // Firebase Remote Config identifiers used by AK47SportsFirebaseFetcher to
        // resolve the API base URL.
        buildConfigField("String", "AK47SPORTS_FIREBASE_API_KEY", "\"AIzaSyCOhPo6X5o8517oC_tFtH_L8ka3ElacTu0\"")
        buildConfigField("String", "AK47SPORTS_FIREBASE_APP_ID", "\"1:987682933046:android:b0d2f52255416b34cb0b97\"")
        buildConfigField("String", "AK47SPORTS_FIREBASE_PROJECT_NUMBER", "\"987682933046\"")
    }
}

cloudstream {
    language = "ta"
    description = "Watch Live TV channels & sports via AK47Sports"
    authors = listOf("rickjoeantony")

    /**
     * Status int as the following:
     * 0: Down
     * 1: Ok
     * 2: Slow
     * 3: Beta only
     * */
    status = 1
    tvTypes = listOf(
        "Live",
    )
    requiresResources = true

    iconUrl = "https://raw.githubusercontent.com/rickjoeantony/CNCVerse-Cloud-Stream-Extension/master/AK47SportsProvider/icon.png"
}
