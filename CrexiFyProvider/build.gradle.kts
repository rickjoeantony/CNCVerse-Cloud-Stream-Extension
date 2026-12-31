// use an integer for version numbers
version = 3

dependencies {
    implementation("androidx.core:core:1.16.0")
    implementation("com.google.android.material:material:1.12.0")
}

android {
    defaultConfig {
        // AES keys/IVs for the hello/v2/v3/v4 payload formats and the category
        // XOR suffix used by CrexiFyCryptoUtils. Declared here instead of being
        // hardcoded in Kotlin. No environment variables.
        buildConfigField("String", "CREXIFY_KEY_PRIMARY", "\"ST1FR1lUTG1Lc2lt\"")
        buildConfigField("String", "CREXIFY_IV_HELLO", "\"mP7K9x2vfLQ8b1w3\"")
        buildConfigField("String", "CREXIFY_IV_ALT", "\"3fK9x2mP7vL1wQ8b\"")
        buildConfigField("String", "CREXIFY_KEY_V4", "\"k8Ml5bk4xK1kM9oP\"")
        buildConfigField("String", "CREXIFY_IV_V4", "\"G6K4nM8mVlBL8p51\"")
        buildConfigField("String", "CREXIFY_CATEGORY_XOR_SUFFIX", "\"K7mP2xQ9vL\"")
        // Firebase Remote Config identifiers used by CrexiFyFirebaseFetcher to
        // resolve the API base URL.
        buildConfigField("String", "CREXIFY_FIREBASE_API_KEY", "\"AIzaSyAuBkLF1QX7AQyjUWw2fBbKJwtRCYpzVX8\"")
        buildConfigField("String", "CREXIFY_FIREBASE_APP_ID", "\"1:17469331216:android:c1dfe2c41ee6b3d3857795\"")
        buildConfigField("String", "CREXIFY_FIREBASE_PROJECT_NUMBER", "\"17469331216\"")
    }
}

cloudstream {
    language = "ta"
    description = "Watch Live TV channels & sports via CrexiFy TV"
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

    iconUrl = "https://raw.githubusercontent.com/rickjoeantony/CNCVerse-Cloud-Stream-Extension/master/CrexiFyProvider/icon.png"
}
