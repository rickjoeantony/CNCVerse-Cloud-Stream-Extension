// use an integer for version numbers
version = 3

dependencies {
    implementation("androidx.core:core:1.16.0")
    implementation("com.google.android.material:material:1.12.0")
}

android {
    defaultConfig {
        // AES key and the two IVs (two payload layouts) plus the category XOR
        // suffix used by GeeSportsCryptoUtils. Declared here instead of being
        // hardcoded in Kotlin. No environment variables.
        buildConfigField("String", "GEESPORTS_DERIVED_KEY", "\"RT1zdnBRcVZvSU1t\"")
        buildConfigField("String", "GEESPORTS_IV1", "\"9Kkmbnli5hKsNm9k\"")
        buildConfigField("String", "GEESPORTS_IV2", "\"bkmlmKnk9i5Khs9n\"")
        buildConfigField("String", "GEESPORTS_CATEGORY_XOR_SUFFIX", "\"K7mP2xQ9vL\"")
        // Firebase Remote Config identifiers used by GeeSportsFirebaseFetcher to
        // resolve the API base URL.
        buildConfigField("String", "GEESPORTS_FIREBASE_API_KEY", "\"AIzaSyDzfPo4ElrL-uZViIScGwfBnpJ-pADNJ5U\"")
        buildConfigField("String", "GEESPORTS_FIREBASE_APP_ID", "\"1:723237950983:android:84dfd1ce9f6664417bfca2\"")
        buildConfigField("String", "GEESPORTS_FIREBASE_PROJECT_NUMBER", "\"723237950983\"")
    }
}

cloudstream {
    language = "ta"
    description = "Watch Live TV channels & sports via GeeSports"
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

    iconUrl = "https://raw.githubusercontent.com/rickjoeantony/CNCVerse-Cloud-Stream-Extension/master/GeeSportsProvider/icon.png"
}
