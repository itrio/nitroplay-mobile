package dev.jdtech.jellyfin.nitroplay

import dev.jdtech.jellyfin.NitroPlayConfig
import dev.jdtech.jellyfin.api.JellyfinApi
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import timber.log.Timber

@Singleton
class NitroPlaySocialClient @Inject constructor(private val jellyfinApi: JellyfinApi) {
    private val okHttpClient: OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    fun baseUrl(): String =
        (jellyfinApi.api.baseUrl ?: NitroPlayConfig.STATIC_SERVER_URL).trimEnd('/')

    fun currentUserId(): String? = jellyfinApi.userId?.toString()

    fun resolveImageUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        if (url.startsWith("http://") || url.startsWith("https://")) return url
        val path = if (url.startsWith("/")) url else "/$url"
        return "${baseUrl()}$path"
    }

    private fun buildAuthHeader(): String {
        val client = jellyfinApi.api.clientInfo
        val device = jellyfinApi.api.deviceInfo
        val token = jellyfinApi.api.accessToken
        return buildString {
            append("MediaBrowser ")
            append("Client=\"${client.name}\", ")
            append("Device=\"${device.name}\", ")
            append("DeviceId=\"${device.id}\", ")
            append("Version=\"${client.version}\"")
            if (!token.isNullOrBlank()) {
                append(", Token=\"$token\"")
            }
        }
    }

    private fun requestBuilder(path: String): Request.Builder =
        Request.Builder()
            .url("${baseUrl()}$path")
            .header("Accept", "application/json; profile=\"CamelCase\"")
            .header("Authorization", buildAuthHeader())

    private suspend inline fun <reified T> get(path: String): T =
        withContext(Dispatchers.IO) {
            val req = requestBuilder(path).get().build()
            okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("NitroPlay HTTP ${resp.code}: $body")
                }
                json.decodeFromString<T>(body)
            }
        }

    private suspend inline fun <reified Req, reified Res> postJson(path: String, payload: Req): Res =
        withContext(Dispatchers.IO) {
            val encoded = json.encodeToString(payload)
            val req = requestBuilder(path).post(encoded.toRequestBody(jsonMediaType)).build()
            okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("NitroPlay HTTP ${resp.code}: $body")
                }
                json.decodeFromString<Res>(body)
            }
        }

    private suspend inline fun <reified Req, reified Res> putJson(path: String, payload: Req): Res =
        withContext(Dispatchers.IO) {
            val encoded = json.encodeToString(payload)
            val req = requestBuilder(path).put(encoded.toRequestBody(jsonMediaType)).build()
            okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("NitroPlay HTTP ${resp.code}: $body")
                }
                json.decodeFromString<Res>(body)
            }
        }

    private suspend fun postEmpty(path: String) =
        withContext(Dispatchers.IO) {
            val req = requestBuilder(path).post("".toRequestBody(jsonMediaType)).build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Timber.w("NitroPlay POST %s failed: HTTP %d", path, resp.code)
                }
            }
        }

    suspend fun getDiscover(): NpDiscoverHome = get("/NitroPlay/Discover")

    suspend fun getCatalogDetail(mediaType: String, tmdbId: Int): NpCatalogDetail =
        get("/NitroPlay/Catalog/$mediaType/$tmdbId")

    suspend fun search(query: String): List<NpMediaSummary> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        return get("/NitroPlay/Search?query=$encoded")
    }

    suspend fun getLibraryItemSocial(itemId: UUID): NpCatalogDetail? =
        try {
            get<NpCatalogDetail>("/NitroPlay/LibraryItem/$itemId/Social")
        } catch (ex: Exception) {
            Timber.d(ex, "No social metadata for item %s", itemId)
            null
        }

    suspend fun listRequests(status: String = "all"): List<NpMediaRequest> =
        get("/NitroPlay/Requests?status=$status&limit=50")

    suspend fun createOrVoteRequest(
        tmdbId: Int,
        mediaType: String,
        note: String? = null,
    ): NpMediaRequest = postJson("/NitroPlay/Requests", NpCreateMediaRequest(tmdbId, mediaType, note))

    suspend fun toggleRequestVote(requestId: String): NpMediaRequest =
        withContext(Dispatchers.IO) {
            val req =
                requestBuilder("/NitroPlay/Requests/$requestId/Vote")
                    .post("".toRequestBody(jsonMediaType))
                    .build()
            okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                json.decodeFromString<NpMediaRequest>(body)
            }
        }

    suspend fun getFeed(limit: Int = 25): List<NpActivityFeedItem> = get("/NitroPlay/Feed?limit=$limit")

    suspend fun getDiary(limit: Int = 40): List<NpWatchSession> = get("/NitroPlay/Diary?limit=$limit")

    suspend fun getUsers(): List<NpUserSummary> = get("/NitroPlay/Users")

    suspend fun createSession(payload: NpCreateSessionRequest): NpWatchSession =
        postJson("/NitroPlay/Sessions", payload)

    suspend fun rateSession(sessionId: String, payload: NpRateSessionRequest): NpWatchSession =
        putJson("/NitroPlay/Sessions/$sessionId/Rating", payload)

    suspend fun getPendingPrompts(): List<NpPendingWatchPrompt> =
        try {
            get("/NitroPlay/Prompts")
        } catch (ex: Exception) {
            Timber.d(ex, "Could not fetch pending watch prompts")
            emptyList()
        }

    suspend fun dismissPrompt(promptId: String) = postEmpty("/NitroPlay/Prompts/$promptId/Dismiss")

    suspend fun getNotifications(): NpNotificationListResponse =
        try {
            get("/NitroPlay/Notifications?limit=30")
        } catch (ex: Exception) {
            Timber.d(ex, "Could not fetch NitroPlay notifications")
            NpNotificationListResponse()
        }

    suspend fun markAllNotificationsRead() = postEmpty("/NitroPlay/Notifications/ReadAll")

    suspend fun toggleWatchlist(mediaType: String, tmdbId: Int): Boolean =
        withContext(Dispatchers.IO) {
            val req =
                requestBuilder("/NitroPlay/Watchlist/$mediaType/$tmdbId/Toggle")
                    .post("".toRequestBody(jsonMediaType))
                    .build()
            okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                json.decodeFromString<NpWatchlistToggleResult>(body).inWatchlist
            }
        }

    suspend fun getWatchRoom(): NpActiveWatchRoom {
        val device = jellyfinApi.api.deviceInfo
        val client = jellyfinApi.api.clientInfo
        val dId = URLEncoder.encode(device.id, "UTF-8")
        val dName = URLEncoder.encode(device.name, "UTF-8")
        val cName = URLEncoder.encode(client.name, "UTF-8")
        return get("/NitroPlay/WatchRoom?deviceId=$dId&deviceName=$dName&clientName=$cName")
    }

    suspend fun setWatchRoom(
        companionUserIds: List<String>,
        customLocationName: String? = null,
    ): NpActiveWatchRoom {
        val device = jellyfinApi.api.deviceInfo
        val client = jellyfinApi.api.clientInfo
        return putJson(
            "/NitroPlay/WatchRoom",
            NpUpdateWatchRoomRequest(
                deviceId = device.id,
                deviceName = device.name,
                clientName = client.name,
                customLocationName = customLocationName,
                companionUserIds = companionUserIds,
            ),
        )
    }

    companion object {
        fun formatUuid(raw: String): String {
            val clean = raw.replace("-", "").trim()
            if (clean.length != 32) return raw
            return "${clean.substring(0, 8)}-${clean.substring(8, 12)}-${clean.substring(12, 16)}-${clean.substring(16, 20)}-${clean.substring(20)}"
        }
    }
}
