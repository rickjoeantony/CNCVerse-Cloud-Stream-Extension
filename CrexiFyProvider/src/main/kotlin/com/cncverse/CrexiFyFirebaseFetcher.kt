package com.cncverse

import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Resolves the CrexiFy API base URL: the rc.sxcce.dpdns.org resolver first, then
 * Firebase Remote Config (`api_url`, `new_api`), then the backup app.json.
 */
object CrexiFyFirebaseFetcher {

    private const val PACKAGE_NAME = "com.crexify.tv"
    // Firebase identifiers are injected at build time from this module's build.gradle.kts.
    private val API_KEY get() = BuildConfig.CREXIFY_FIREBASE_API_KEY
    private val APP_ID get() = BuildConfig.CREXIFY_FIREBASE_APP_ID
    private val PROJECT_NUMBER get() = BuildConfig.CREXIFY_FIREBASE_PROJECT_NUMBER
    private const val APP_VERSION = "4.5"
    private const val APP_BUILD = "12"
    private const val SDK_VERSION = "22.1.0"
    private const val RESOLVER_URL = "https://rc.sxcce.dpdns.org/url/crexify"
    private const val BACKUP_CONFIG_URL = "https://holoshare-app.pages.dev/app.json"

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val probeClient = client.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    data class RemoteConfigResponse(
        val entries: Map<String, String>? = null,
        val state: String? = null
    )

    suspend fun fetchRemoteConfig(): Map<String, String>? = withContext(Dispatchers.IO) {
        try {
            val url = "https://firebaseremoteconfig.googleapis.com/v1/projects/$PROJECT_NUMBER/namespaces/firebase:fetch"
            val appInstanceId = UUID.randomUUID().toString().replace("-", "")

            val payload = """
                {
                    "appInstanceId": "$appInstanceId",
                    "appInstanceIdToken": "",
                    "appId": "$APP_ID",
                    "countryCode": "US",
                    "languageCode": "en-US",
                    "platformVersion": "33",
                    "timeZone": "UTC",
                    "appVersion": "$APP_VERSION",
                    "appBuild": "$APP_BUILD",
                    "packageName": "$PACKAGE_NAME",
                    "sdkVersion": "$SDK_VERSION",
                    "analyticsUserProperties": {}
                }
            """.trimIndent()

            val request = Request.Builder()
                .url(url)
                .post(payload.toRequestBody("application/json".toMediaType()))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("X-Android-Package", PACKAGE_NAME)
                .header("X-Goog-Api-Key", API_KEY)
                .header("X-Google-GFE-Can-Retry", "yes")
                .header("User-Agent", "okhttp/4.12.0")
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body.string()
                    if (body.isNotBlank()) {
                        return@withContext parseJson<RemoteConfigResponse>(body).entries
                    }
                }
            }
            null
        } catch (e: Exception) {
            println("CrexiFy: Firebase fetch failed – ${e.message}")
            null
        }
    }

    private suspend fun reachable(baseUrl: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("$baseUrl/categories.txt")
                .header("User-Agent", "okhttp/4.12.0")
                .head()
                .build()
            probeClient.newCall(req).execute().use { it.code in 200..399 }
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun fetchFromResolver(): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(RESOLVER_URL)
                .header("User-Agent", "okhttp/4.12.0")
                .build()
            probeClient.newCall(req).execute().use { response ->
                if (response.isSuccessful) {
                    response.body.string().trim().trimEnd('/').takeIf { it.startsWith("http") }
                } else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun fetchBackupConfigUrl(): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(BACKUP_CONFIG_URL)
                .header("User-Agent", "okhttp/4.12.0")
                .build()
            probeClient.newCall(req).execute().use { response ->
                if (response.isSuccessful) {
                    val config = parseJson<Map<String, Any?>>(response.body.string())
                    (config["api_url"] as? String)?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() }
                } else null
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun getBaseApiUrl(): String? {
        val resolved = fetchFromResolver()
        if (resolved != null && reachable(resolved)) return resolved
        val entries = fetchRemoteConfig()
        val candidates = buildList {
            resolved?.let { add(it) }
            entries?.get("api_url")?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() }?.let { add(it) }
            entries?.get("new_api")?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() }?.let { add(it) }
            fetchBackupConfigUrl()?.let { add(it) }
        }.distinct()
        return candidates.firstOrNull { reachable(it) } ?: candidates.firstOrNull()
    }
}
