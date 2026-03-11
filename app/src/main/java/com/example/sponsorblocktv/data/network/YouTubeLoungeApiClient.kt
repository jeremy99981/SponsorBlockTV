package com.example.sponsorblocktv.data.network

import com.example.sponsorblocktv.domain.model.LoungeDevice
import com.example.sponsorblocktv.domain.model.PlaybackState
import com.example.sponsorblocktv.domain.model.VideoChapter
import com.example.sponsorblocktv.domain.model.VideoRecommendation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@Singleton
class YouTubeLoungeApiClient @Inject constructor(
    private val httpClient: OkHttpClient,
    private val json: Json
) {
    companion object {
        private const val BASE_URL = "https://www.youtube.com/api/lounge"
        private const val WATCH_FALLBACK_MIN_INTERVAL_MS = 2500L
        private const val WATCH_FALLBACK_CACHE_TTL_MS = 5 * 60 * 1000L
        private const val RECOMMENDATION_META_REFRESH_MIN_INTERVAL_MS = 7000L
        private const val RECOMMENDATION_META_CACHE_TTL_MS = 24 * 60 * 60 * 1000L
        private const val VIDEO_TITLE_REFRESH_MIN_INTERVAL_MS = 7000L
        private const val VIDEO_TITLE_CACHE_TTL_MS = 24 * 60 * 60 * 1000L
        private const val ASYNC_VIDEO_TITLE_MIN_INTERVAL_MS = 1400L
        private const val WATCH_FALLBACK_TIMEOUT_MS = 4500L
        private const val VIDEO_TITLE_TIMEOUT_MS = 1200L
        private const val RECOMMENDATION_ENRICH_TIMEOUT_MS = 1200L
        private const val CORE_STATE_STABILIZATION_MS = 2500L
        private const val METADATA_CALL_TIMEOUT_MS = 1200L
        private const val METADATA_CONNECT_TIMEOUT_MS = 700L
        private const val METADATA_READ_TIMEOUT_MS = 900L
        private const val WATCH_FALLBACK_CALL_TIMEOUT_MS = 4500L
        private const val WATCH_FALLBACK_CONNECT_TIMEOUT_MS = 1200L
        private const val WATCH_FALLBACK_READ_TIMEOUT_MS = 3500L
        private const val MAX_RECOMMENDATION_METADATA_FETCH_PER_PASS = 2
        private const val COMMAND_CALL_TIMEOUT_MS = 1400L
        private const val COMMAND_CONNECT_TIMEOUT_MS = 600L
        private const val COMMAND_READ_TIMEOUT_MS = 900L
        private const val MAX_VIDEO_DURATION_SECONDS = 6f * 60f * 60f
        // Temporary safety switch: keep core playback sync ultra-responsive.
        // Waiting-content network enrichment will be moved to a separate async pipeline later.
        private const val ENABLE_WAITING_CONTENT_NETWORK_ENRICHMENT = false
    }

    // Command offset counter for sending commands. Increments per command.
    private val commandOffset = AtomicInteger(0)

    @Volatile
    private var lastCommandDebug: String = ""

    // Last received event ID
    private var currentAid = "0"
    private val watchFallbackCache = mutableMapOf<String, WatchFallbackData>()
    private val recommendationMetaCache = mutableMapOf<String, RecommendationMeta>()
    private val videoTitleMetaCache = mutableMapOf<String, VideoTitleMeta>()
    @Volatile
    private var lastAsyncWatchFallbackFetchAtMs = 0L
    @Volatile
    private var lastAsyncVideoTitleFetchAtMs = 0L
    @Volatile
    private var lastAsyncRecommendationEnrichAtMs = 0L
    private val metadataHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .callTimeout(METADATA_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .connectTimeout(METADATA_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(METADATA_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(METADATA_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }
    private val commandHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .callTimeout(COMMAND_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .connectTimeout(COMMAND_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(COMMAND_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(COMMAND_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }
    private val watchFallbackHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .callTimeout(WATCH_FALLBACK_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .connectTimeout(WATCH_FALLBACK_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(WATCH_FALLBACK_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(WATCH_FALLBACK_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    private data class WatchFallbackData(
        val recommendations: List<VideoRecommendation>,
        val commentSnippets: List<String>,
        val fetchedAtMs: Long
    )

    private data class RecommendationMeta(
        val title: String?,
        val thumbnailUrl: String?,
        val fetchedAtMs: Long
    )

    private data class VideoTitleMeta(
        val title: String,
        val fetchedAtMs: Long
    )

    suspend fun getScreen(pairingCode: String): Result<LoungeDevice> = withContext(Dispatchers.IO) {
        try {
            val requestBody = FormBody.Builder()
                .add("pairing_code", pairingCode)
                .build()

            val request = Request.Builder()
                .url("$BASE_URL/pairing/get_screen")
                .post(requestBody)
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                return@withContext Result.failure(Exception("HTTP Error ${response.code}"))
            }

            val responseBody = response.body?.string() ?: return@withContext Result.failure(Exception("Empty body"))

            val jsonObject = json.parseToJsonElement(responseBody).jsonObject
            val screenObj = jsonObject["screen"]?.jsonObject
                ?: return@withContext Result.failure(Exception("No screen array/object found"))

            val screenId = screenObj["screenId"]?.jsonPrimitive?.content ?: ""
            val name = screenObj["name"]?.jsonPrimitive?.content ?: "Unknown TV"
            val loungeToken = screenObj["loungeToken"]?.jsonPrimitive?.content ?: ""

            if (screenId.isEmpty() || loungeToken.isEmpty()) {
                return@withContext Result.failure(Exception("Missing required lounge items"))
            }

            Result.success(LoungeDevice(screenId, name, loungeToken))
        } catch (e: Exception) {
            Timber.e(e, "Error exchanging pairing code")
            Result.failure(e)
        }
    }

    suspend fun startBindSession(
        device: LoungeDevice,
        onSessionInfo: (sid: String, gsessionId: String, clientId: String) -> Unit,
        onStatusUpdate: (PlaybackState) -> Unit
    ) = withContext(Dispatchers.IO) {
        val clientId = java.util.UUID.randomUUID().toString()
        var sid = ""
        var gsessionid = ""

        var currentPlayback = PlaybackState(videoId = null, positionSeconds = 0f, isPlaying = false)
        var accumulatedDebug = ""

        val initialUrl = "$BASE_URL/bc/bind?RID=1&VER=8&CVER=1&auth_failure_option=send_error"

        val initialBody = FormBody.Builder()
            .add("app", "web")
            .add("mdx-version", "3")
            .add("name", "SponsorBlockTV")
            .add("id", clientId)
            .add("device", "REMOTE_CONTROL")
            .add("capabilities", "que,dsdtr,atp,vsp")
            .add("magnaKey", "cloudPairedDevice")
            .add("ui", "false")
            .add("deviceContext", "user_agent=dunno&window_width_points=&window_height_points=&os_name=android&ms=")
            .add("theme", "cl")
            .add("loungeIdToken", device.loungeToken)
            .build()

        val initialRequest = Request.Builder().url(initialUrl).post(initialBody).build()
        val initialResBody = try {
            val initialRes = httpClient.newCall(initialRequest).execute()
            if (!initialRes.isSuccessful) {
                onStatusUpdate(
                    currentPlayback.copy(
                        rawDebugData = "Bind HTTP ${initialRes.code}: ${initialRes.body?.string()}"
                    )
                )
                return@withContext
            }
            initialRes.body?.string() ?: ""
        } catch (e: Exception) {
            onStatusUpdate(currentPlayback.copy(rawDebugData = "Bind Exception: ${e.message}"))
            return@withContext
        }

        val sidRegex1 = """"c"\s*,\s*"([^"]+)"""".toRegex()
        val sidRegex2 = """"SID"\s*,\s*"([^"]+)"""".toRegex()
        val gsessionidRegex = """"S"\s*,\s*"([^"]+)"""".toRegex()

        sidRegex1.find(initialResBody)?.groups?.get(1)?.value?.let { sid = it }
        if (sid.isEmpty()) sidRegex2.find(initialResBody)?.groups?.get(1)?.value?.let { sid = it }
        gsessionidRegex.find(initialResBody)?.groups?.get(1)?.value?.let { gsessionid = it }

        if (sid.isEmpty()) {
            Timber.e("Failed to parse SID from Lounge bind")
            onStatusUpdate(currentPlayback.copy(rawDebugData = "SID Parse Failed. Body:\n${initialResBody.take(200)}"))
            return@withContext
        }

        commandOffset.set(1)

        sidRegex1.find(initialResBody)?.groups?.get(1)?.value?.let { sid = it }
        if (sid.isEmpty()) sidRegex2.find(initialResBody)?.groups?.get(1)?.value?.let { sid = it }
        gsessionidRegex.find(initialResBody)?.groups?.get(1)?.value?.let { gsessionid = it }

        if (sid.isEmpty()) {
            Timber.e("Failed to parse SID from Lounge bind")
            onStatusUpdate(currentPlayback.copy(rawDebugData = "SID Parse Failed. Body:\n${initialResBody.take(200)}"))
            return@withContext
        }

        currentPlayback = parsePlaybackFromPayload(
            payload = initialResBody,
            currentPlayback = currentPlayback
        ).toPlaybackState(
            rawDebug = "Liaison initiale en cours..."
        )

        currentAid = "0"
        val aidRegex = """\[(\d+)\s*,\s*\[""".toRegex()
        aidRegex.findAll(initialResBody).lastOrNull()?.groups?.get(1)?.value?.let {
            currentAid = it
        }

        onSessionInfo(sid, gsessionid, clientId)

        onStatusUpdate(
            currentPlayback.copy(
                rawDebugData = "Liaison reussie ! SID=$sid AID=$currentAid\nInitial: ${initialResBody.take(150)}"
            )
        )

        val longPollClient = httpClient.newBuilder()
            .apply {
                interceptors().clear()
                networkInterceptors().clear()
            }
            .readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        var lastKnownListId: String? = null
        var lastPlaylistRequestAtMs = 0L
        var lastWatchFallbackFetchAtMs = 0L
        var lastRecommendationEnrichAtMs = 0L
        var lastVideoTitleFetchAtMs = 0L
        var lastCoreStateChangeAtMs = System.currentTimeMillis()

        while (true) {
            val pollUrl = "$BASE_URL/bc/bind?device=REMOTE_CONTROL&app=youtube-desktop&name=SponsorBlockTV&RID=rpc&CI=0&TYPE=xmlhttp&VER=8&SID=$sid&gsessionid=$gsessionid&loungeIdToken=${device.loungeToken}&AID=$currentAid&v=2"
            val pollReq = Request.Builder().url(pollUrl).get().build()

            try {
                val pollRes = longPollClient.newCall(pollReq).execute()
                if (!pollRes.isSuccessful) {
                    onStatusUpdate(
                        currentPlayback.copy(
                            rawDebugData = "Poll HTTP ${pollRes.code}: ${pollRes.body?.string()}"
                        )
                    )
                    kotlinx.coroutines.delay(2000)
                    continue
                }

                val source = pollRes.body?.source() ?: break

                sendCommand(device, sid, gsessionid, clientId, "getNowPlaying", emptyMap())
                onStatusUpdate(
                    currentPlayback.copy(
                        rawDebugData = "Flux en cours...\n$lastCommandDebug\n${accumulatedDebug.ifEmpty { "En attente d'evenements..." }}"
                    )
                )

                var chunkRemaining = 0
                val currentChunk = StringBuilder()
                while (!source.exhausted()) {
                    val line = source.readUtf8Line() ?: break

                    if (chunkRemaining <= 0) {
                        val trimmed = line.trim()
                        if (trimmed.isEmpty()) continue
                        chunkRemaining = trimmed.toIntOrNull() ?: 0
                        currentChunk.clear()
                        continue
                    }

                    val sanitizedLine = line.replace("\n", "")
                    currentChunk.append(sanitizedLine)
                    chunkRemaining -= (sanitizedLine.length + 1)

                    if (chunkRemaining != 0) {
                        continue
                    }

                    val pollData = currentChunk.toString()
                    val previousPlayback = currentPlayback
                    val parsed = parsePlaybackFromPayload(
                        payload = pollData,
                        currentPlayback = currentPlayback
                    )
                    currentPlayback = parsed.toPlaybackState(rawDebug = currentPlayback.rawDebugData)

                    val coreStateChanged =
                        currentPlayback.videoId != previousPlayback.videoId ||
                            currentPlayback.isPlaying != previousPlayback.isPlaying ||
                            kotlin.math.abs(currentPlayback.positionSeconds - previousPlayback.positionSeconds) > 0.95f
                    if (coreStateChanged) {
                        lastCoreStateChangeAtMs = System.currentTimeMillis()
                    }

                    parsed.listId?.let { lastKnownListId = it }

                    if (parsed.sawPlaylistModified) {
                        sendCommand(device, sid, gsessionid, clientId, "getNowPlaying", emptyMap())
                        lastKnownListId?.let { listId ->
                            sendCommand(device, sid, gsessionid, clientId, "getPlaylist", mapOf("listId" to listId))
                            lastPlaylistRequestAtMs = System.currentTimeMillis()
                        }
                    }

                    if (currentPlayback.recommendations.isEmpty() || currentPlayback.chapters.isEmpty()) {
                        val nowMs = System.currentTimeMillis()
                        val canRequestPlaylist = (nowMs - lastPlaylistRequestAtMs) > 6500L
                        if (canRequestPlaylist) {
                            lastKnownListId?.let { listId ->
                                sendCommand(device, sid, gsessionid, clientId, "getPlaylist", mapOf("listId" to listId))
                                lastPlaylistRequestAtMs = nowMs
                            }
                        }
                    }

                    aidRegex.findAll(pollData).lastOrNull()?.groups?.get(1)?.value?.let {
                        currentAid = it
                    }

                    if (!pollData.contains(Regex("""\[\d+,\s*-1,\s*0\]""")) && pollData.trim().isNotEmpty()) {
                        val shortData = if (pollData.length > 220) pollData.take(220) + "...\n" else "$pollData\n"
                        accumulatedDebug = "$accumulatedDebug$shortData".takeLast(650)
                    } else {
                        accumulatedDebug = accumulatedDebug.takeLast(650)
                    }

                    val lastEventInfo = parsed.lastEventType?.let { "Dernier evenement: $it\n" } ?: ""
                    val debugPayload = "$lastEventInfo$lastCommandDebug\n${accumulatedDebug.ifEmpty { "Flux d'evenements...\n" }}"

                    // Push core playback state immediately for a snappy UI update.
                    onStatusUpdate(
                        currentPlayback.copy(
                            rawDebugData = debugPayload
                        )
                    )

                    val initialPlayback = currentPlayback
                    var enrichedPlayback = currentPlayback
                    val activeVideoId = enrichedPlayback.videoId
                    val canRunSecondaryFetches =
                        (System.currentTimeMillis() - lastCoreStateChangeAtMs) >= CORE_STATE_STABILIZATION_MS

                    if (ENABLE_WAITING_CONTENT_NETWORK_ENRICHMENT &&
                        canRunSecondaryFetches &&
                        activeVideoId != null &&
                        (enrichedPlayback.recommendations.isEmpty() || enrichedPlayback.commentSnippets.isEmpty())
                    ) {
                        val nowMs = System.currentTimeMillis()
                        val cached = watchFallbackCache[activeVideoId]
                        val isCacheFresh = cached != null && (nowMs - cached.fetchedAtMs) < WATCH_FALLBACK_CACHE_TTL_MS
                        val fallback = when {
                            isCacheFresh -> cached
                            (nowMs - lastWatchFallbackFetchAtMs) >= WATCH_FALLBACK_MIN_INTERVAL_MS -> {
                                withTimeoutOrNull(WATCH_FALLBACK_TIMEOUT_MS) {
                                    fetchWatchFallbackForVideo(activeVideoId)
                                }?.also { fetched ->
                                    watchFallbackCache[activeVideoId] = fetched
                                    lastWatchFallbackFetchAtMs = nowMs
                                }
                            }
                            else -> null
                        }

                        if (fallback != null) {
                            val mergedRecommendations = mergeRecommendations(
                                primary = enrichedPlayback.recommendations,
                                fallback = fallback.recommendations
                            )
                            val mergedComments = mergeCommentSnippets(
                                primary = enrichedPlayback.commentSnippets,
                                fallback = fallback.commentSnippets
                            )
                            enrichedPlayback = enrichedPlayback.copy(
                                recommendations = mergedRecommendations,
                                commentSnippets = mergedComments
                            )
                        }
                    }

                    if (ENABLE_WAITING_CONTENT_NETWORK_ENRICHMENT &&
                        canRunSecondaryFetches &&
                        activeVideoId != null &&
                        enrichedPlayback.videoTitle.isNullOrBlank()
                    ) {
                        val nowMs = System.currentTimeMillis()
                        val cachedTitle = videoTitleMetaCache[activeVideoId]
                        val hasFreshTitleCache =
                            cachedTitle != null && (nowMs - cachedTitle.fetchedAtMs) < VIDEO_TITLE_CACHE_TTL_MS

                        val resolvedTitle = when {
                            hasFreshTitleCache -> cachedTitle?.title
                            (nowMs - lastVideoTitleFetchAtMs) >= VIDEO_TITLE_REFRESH_MIN_INTERVAL_MS -> {
                                lastVideoTitleFetchAtMs = nowMs
                                withTimeoutOrNull(VIDEO_TITLE_TIMEOUT_MS) {
                                    fetchVideoTitleMetadata(activeVideoId)
                                }?.also { fetched ->
                                    videoTitleMetaCache[activeVideoId] = fetched
                                }?.title
                            }
                            else -> null
                        }

                        if (!resolvedTitle.isNullOrBlank()) {
                            enrichedPlayback = enrichedPlayback.copy(videoTitle = resolvedTitle)
                        }
                    }

                    if (ENABLE_WAITING_CONTENT_NETWORK_ENRICHMENT &&
                        canRunSecondaryFetches &&
                        enrichedPlayback.recommendations.isNotEmpty()
                    ) {
                        val nowMs = System.currentTimeMillis()
                        val needsEnrichment = enrichedPlayback.recommendations.any { recommendation ->
                            recommendation.title.isNullOrBlank() || recommendation.thumbnailUrl.isNullOrBlank()
                        }
                        if (needsEnrichment && (nowMs - lastRecommendationEnrichAtMs) >= RECOMMENDATION_META_REFRESH_MIN_INTERVAL_MS) {
                            val enriched = withTimeoutOrNull(RECOMMENDATION_ENRICH_TIMEOUT_MS) {
                                enrichRecommendations(enrichedPlayback.recommendations)
                            } ?: enrichedPlayback.recommendations
                            if (enriched != enrichedPlayback.recommendations) {
                                enrichedPlayback = enrichedPlayback.copy(recommendations = enriched)
                            }
                            lastRecommendationEnrichAtMs = nowMs
                        }
                    }

                    if (enrichedPlayback != initialPlayback) {
                        currentPlayback = enrichedPlayback
                        onStatusUpdate(
                            currentPlayback.copy(rawDebugData = debugPayload)
                        )
                    }
                }

                onStatusUpdate(currentPlayback.copy(rawDebugData = "Flux termine, reconnexion..."))
                kotlinx.coroutines.delay(1000)
            } catch (e: Exception) {
                val isTimeout = e is java.net.SocketTimeoutException || (e.message?.contains("timeout", ignoreCase = true) == true)
                if (!isTimeout) {
                    onStatusUpdate(
                        currentPlayback.copy(rawDebugData = "Exception flux: ${e.message}, reconnexion...")
                    )
                }
                kotlinx.coroutines.delay(2000)
            }
        }
    }

    suspend fun sendCommand(
        device: LoungeDevice,
        sid: String,
        gsessionid: String,
        clientId: String,
        command: String,
        params: Map<String, String>
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val rid = commandOffset.incrementAndGet()
            val ofs = rid - 1

            val url = "$BASE_URL/bc/bind?device=REMOTE_CONTROL&app=youtube-desktop&name=SponsorBlockTV&RID=$rid&VER=8&SID=$sid&gsessionid=$gsessionid&loungeIdToken=${device.loungeToken}&AID=$currentAid&v=2"

            val bodyBuilder = FormBody.Builder()
                .add("count", "1")
                .add("ofs", ofs.toString())
                .add("req0__sc", command)

            params.forEach { (key, value) ->
                bodyBuilder.add("req0_$key", value)
            }

            val request = Request.Builder().url(url).post(bodyBuilder.build()).build()
            val response = commandHttpClient.newCall(request).execute()
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                lastCommandDebug = "Commande $command en echec: HTTP ${response.code} body=${body.take(120)}"
                Timber.e("Failed to send command $command: HTTP ${response.code}, body=${body.take(200)}")
                return@withContext false
            }

            lastCommandDebug = "Commande $command OK: ${body.take(120)}"
            Timber.i("Successfully sent Lounge API command: $command")
            true
        } catch (e: Exception) {
            lastCommandDebug = "Commande $command exception: ${e.message}"
            Timber.e(e, "Error sending Lounge command")
            false
        }
    }

    suspend fun enrichVideoTitleIfMissing(playback: PlaybackState): PlaybackState = withContext(Dispatchers.IO) {
        val activeVideoId = playback.videoId ?: return@withContext playback
        if (!playback.videoTitle.isNullOrBlank()) return@withContext playback

        val nowMs = System.currentTimeMillis()
        val cachedTitle = videoTitleMetaCache[activeVideoId]
        val hasFreshTitleCache =
            cachedTitle != null && (nowMs - cachedTitle.fetchedAtMs) < VIDEO_TITLE_CACHE_TTL_MS

        val resolvedTitle = when {
            hasFreshTitleCache -> cachedTitle?.title
            (nowMs - lastAsyncVideoTitleFetchAtMs) >= ASYNC_VIDEO_TITLE_MIN_INTERVAL_MS -> {
                lastAsyncVideoTitleFetchAtMs = nowMs
                withTimeoutOrNull(VIDEO_TITLE_TIMEOUT_MS) {
                    fetchVideoTitleMetadata(activeVideoId)
                }?.also { fetched ->
                    videoTitleMetaCache[activeVideoId] = fetched
                }?.title
            }
            else -> null
        }

        if (!resolvedTitle.isNullOrBlank()) {
            playback.copy(videoTitle = resolvedTitle)
        } else {
            playback
        }
    }

    suspend fun enrichWaitingContent(playback: PlaybackState): PlaybackState = withContext(Dispatchers.IO) {
        val activeVideoId = playback.videoId ?: return@withContext playback
        val isWaitingMode = playback.isAdPlaying || !playback.isPlaying
        if (!isWaitingMode) return@withContext playback

        var enrichedPlayback = playback
        val nowMs = System.currentTimeMillis()

        if (enrichedPlayback.recommendations.isEmpty() || enrichedPlayback.commentSnippets.isEmpty()) {
            val cached = watchFallbackCache[activeVideoId]
            val isCacheFresh = cached != null && (nowMs - cached.fetchedAtMs) < WATCH_FALLBACK_CACHE_TTL_MS
            val fallback = when {
                isCacheFresh -> cached
                (nowMs - lastAsyncWatchFallbackFetchAtMs) >= WATCH_FALLBACK_MIN_INTERVAL_MS -> {
                    lastAsyncWatchFallbackFetchAtMs = nowMs
                    withTimeoutOrNull(WATCH_FALLBACK_TIMEOUT_MS) {
                        fetchWatchFallbackForVideo(activeVideoId)
                    }?.also { fetched ->
                        watchFallbackCache[activeVideoId] = fetched
                    }
                }
                else -> null
            }

            if (fallback != null) {
                enrichedPlayback = enrichedPlayback.copy(
                    recommendations = mergeRecommendations(
                        primary = enrichedPlayback.recommendations,
                        fallback = fallback.recommendations
                    ),
                    commentSnippets = mergeCommentSnippets(
                        primary = enrichedPlayback.commentSnippets,
                        fallback = fallback.commentSnippets
                    )
                )
            }
        }

        if (enrichedPlayback.videoTitle.isNullOrBlank()) {
            val cachedTitle = videoTitleMetaCache[activeVideoId]
            val hasFreshTitleCache =
                cachedTitle != null && (nowMs - cachedTitle.fetchedAtMs) < VIDEO_TITLE_CACHE_TTL_MS

            val resolvedTitle = when {
                hasFreshTitleCache -> cachedTitle?.title
                (nowMs - lastAsyncVideoTitleFetchAtMs) >= ASYNC_VIDEO_TITLE_MIN_INTERVAL_MS -> {
                    lastAsyncVideoTitleFetchAtMs = nowMs
                    withTimeoutOrNull(VIDEO_TITLE_TIMEOUT_MS) {
                        fetchVideoTitleMetadata(activeVideoId)
                    }?.also { fetched ->
                        videoTitleMetaCache[activeVideoId] = fetched
                    }?.title
                }
                else -> null
            }

            if (!resolvedTitle.isNullOrBlank()) {
                enrichedPlayback = enrichedPlayback.copy(videoTitle = resolvedTitle)
            }
        }

        if (enrichedPlayback.recommendations.isNotEmpty()) {
            val needsEnrichment = enrichedPlayback.recommendations.any { recommendation ->
                recommendation.title.isNullOrBlank() || recommendation.thumbnailUrl.isNullOrBlank()
            }
            if (needsEnrichment &&
                (nowMs - lastAsyncRecommendationEnrichAtMs) >= RECOMMENDATION_META_REFRESH_MIN_INTERVAL_MS
            ) {
                val enrichedRecommendations = withTimeoutOrNull(RECOMMENDATION_ENRICH_TIMEOUT_MS) {
                    enrichRecommendations(enrichedPlayback.recommendations)
                } ?: enrichedPlayback.recommendations

                if (enrichedRecommendations != enrichedPlayback.recommendations) {
                    enrichedPlayback = enrichedPlayback.copy(recommendations = enrichedRecommendations)
                }
                lastAsyncRecommendationEnrichAtMs = nowMs
            }
        }

        enrichedPlayback
    }

    suspend fun sendPlayVideoCommand(
        device: LoungeDevice,
        sid: String,
        gsessionid: String,
        clientId: String,
        videoId: String
    ): Boolean = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext false

        val strategies = listOf(
            "setPlaylist" to mapOf(
                "prioritizeMobileSenderPlaybackStateOnConnection" to "true",
                "currentIndex" to "-1",
                "videoId" to videoId,
                "listId" to "",
                "currentTime" to "0",
                "audioOnly" to "false",
                "params" to "",
                "playerParams" to ""
            ),
            "setPlaylist" to mapOf("videoId" to videoId, "currentIndex" to "-1", "listId" to ""),
            "setVideo" to mapOf("videoId" to videoId, "currentTime" to "0"),
            "playVideo" to mapOf("videoId" to videoId, "currentTime" to "0"),
            "setPlaylist" to mapOf("videoIds" to "[\"$videoId\"]", "currentIndex" to "0"),
            "setPlaylist" to mapOf("videoIds" to videoId, "currentIndex" to "0")
        )

        var atLeastOneCommandAccepted = false
        for ((command, params) in strategies) {
            val ok = sendCommand(
                device = device,
                sid = sid,
                gsessionid = gsessionid,
                clientId = clientId,
                command = command,
                params = params
            )
            if (ok) {
                atLeastOneCommandAccepted = true
                sendCommand(
                    device = device,
                    sid = sid,
                    gsessionid = gsessionid,
                    clientId = clientId,
                    command = "play",
                    params = emptyMap()
                )
            }
        }

        atLeastOneCommandAccepted
    }

    suspend fun sendSkipAdCommand(
        device: LoungeDevice,
        sid: String,
        gsessionid: String,
        clientId: String
    ): Boolean = withContext(Dispatchers.IO) {
        val strategies = listOf(
            "skipAd" to emptyMap(),
            "adSkip" to emptyMap(),
            "skip_ad" to emptyMap(),
            "skipAds" to emptyMap(),
            "skipAdvertisement" to emptyMap(),
            "skipAdBreak" to emptyMap(),
            "skipAd" to mapOf("skip" to "true"),
            "skipAd" to mapOf("adAction" to "skip"),
            "adSkip" to mapOf("skip" to "true")
        )

        for ((command, params) in strategies) {
            val ok = sendCommand(
                device = device,
                sid = sid,
                gsessionid = gsessionid,
                clientId = clientId,
                command = command,
                params = params
            )
            if (ok) {
                return@withContext true
            }
        }
        false
    }

    suspend fun sendMuteCommand(
        device: LoungeDevice,
        sid: String,
        gsessionid: String,
        clientId: String,
        muted: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val commands = if (muted) {
            listOf(
                "setVolume" to mapOf("volume" to "0", "muted" to "true"),
                "setVolume" to mapOf("level" to "0", "muted" to "true"),
                "mute" to emptyMap()
            )
        } else {
            listOf(
                "setVolume" to mapOf("muted" to "false", "volume" to "35"),
                "setVolume" to mapOf("muted" to "false", "level" to "35"),
                "setVolume" to mapOf("muted" to "false"),
                "unMute" to emptyMap(),
                "unmute" to emptyMap(),
                "mute" to mapOf("muted" to "false")
            )
        }

        for ((command, params) in commands) {
            val ok = sendCommand(device, sid, gsessionid, clientId, command, params)
            if (ok) return@withContext true
        }
        false
    }

    private data class ParsedPlaybackState(
        val videoId: String?,
        val positionSeconds: Float,
        val isPlaying: Boolean,
        val isAdPlaying: Boolean,
        val adRemainingSeconds: Float?,
        val videoTitle: String?,
        val videoDurationSeconds: Float?,
        val recommendations: List<VideoRecommendation>,
        val chapters: List<VideoChapter>,
        val commentSnippets: List<String>,
        val sawPlaylistModified: Boolean = false,
        val lastEventType: String? = null,
        val listId: String? = null
    ) {
        fun toPlaybackState(rawDebug: String): PlaybackState {
            return PlaybackState(
                videoId = videoId,
                positionSeconds = positionSeconds,
                isPlaying = isPlaying,
                rawDebugData = rawDebug,
                isAdPlaying = isAdPlaying,
                adRemainingSeconds = adRemainingSeconds,
                videoTitle = videoTitle,
                recommendations = recommendations,
                chapters = chapters,
                commentSnippets = commentSnippets,
                videoDurationSeconds = videoDurationSeconds
            )
        }
    }

    private fun parsePlaybackFromPayload(
        payload: String,
        currentPlayback: PlaybackState
    ): ParsedPlaybackState {
        val previousVideoId = currentPlayback.videoId
        var parsedVideoId = currentPlayback.videoId
        var parsedPosition = currentPlayback.positionSeconds
        var parsedIsPlaying = currentPlayback.isPlaying
        var parsedIsAdPlaying = currentPlayback.isAdPlaying
        var parsedAdRemaining = currentPlayback.adRemainingSeconds
        var parsedVideoTitle = currentPlayback.videoTitle
        var parsedVideoDuration = currentPlayback.videoDurationSeconds
        var sawTitleInPayload = false
        var sawEventVideoId = false
        var sawEventState = false
        var sawEventTime = false
        var sawPlaylistModified = false
        var lastEventType: String? = null
        var listId: String? = null

        val normalized = payload.replace("\\\"", "\"")
        val events = parseStructuredEvents(normalized)

        events.forEach { event ->
            lastEventType = event.type
            when (event.type) {
                "nowPlaying", "onStateChange" -> {
                    event.data?.let { data ->
                        data["videoId"]?.jsonPrimitive?.contentOrNull?.let { vid ->
                            if (vid.length >= 6) {
                                parsedVideoId = vid
                                parsedIsPlaying = true
                                sawEventVideoId = true
                            }
                        }
                        data["currentTime"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()?.let { t ->
                            parsedPosition = t
                            sawEventTime = true
                        }
                        data["state"]?.jsonPrimitive?.contentOrNull?.let { state ->
                            parsedIsPlaying = (state == "1" || state == "3")
                            sawEventState = true
                        }

                        extractTitleFromData(data)
                            ?.let { rawTitle -> sanitizeVideoTitle(rawTitle, parsedVideoId ?: previousVideoId) }
                            ?.let { title ->
                                parsedVideoTitle = title
                                sawTitleInPayload = true
                            }
                    }
                }
                "playlistModified" -> {
                    sawPlaylistModified = true
                    event.data?.get("listId")?.jsonPrimitive?.contentOrNull?.let { listIdValue ->
                        listId = listIdValue
                    }
                }
            }
        }

        val listIdRegex = """"listId"\s*:\s*"([^"]+)"""".toRegex()
        listIdRegex.find(normalized)?.groups?.get(1)?.value?.let {
            listId = it
        }

        if (!sawEventVideoId) {
            val contextualVideoIdPatterns = listOf(
                Regex(
                    """"videoId"\s*:\s*"([A-Za-z0-9_-]{11})"[^\{\}\n]{0,140}"currentTime"\s*:\s*"?[\d.]+"?""",
                    setOf(RegexOption.IGNORE_CASE)
                ),
                Regex(
                    """"currentTime"\s*:\s*"?[\d.]+"?[^\{\}\n]{0,140}"videoId"\s*:\s*"([A-Za-z0-9_-]{11})"""",
                    setOf(RegexOption.IGNORE_CASE)
                ),
                Regex(
                    """"(?:nowPlaying|onStateChange)"\s*,\s*\{.{0,380}?"videoId"\s*:\s*"([A-Za-z0-9_-]{11})"""",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
                ),
                Regex(
                    """"videoDetails"\s*:\s*\{.{0,280}?"videoId"\s*:\s*"([A-Za-z0-9_-]{11})"""",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
                )
            )

            val fallbackVideoId = contextualVideoIdPatterns
                .asSequence()
                .mapNotNull { pattern -> pattern.findAll(normalized).lastOrNull()?.groups?.get(1)?.value }
                .firstOrNull()

            if (!fallbackVideoId.isNullOrBlank()) {
                parsedVideoId = fallbackVideoId
            }
        }

        if (!sawEventTime) {
            val timeRegex = """"currentTime"\s*:\s*"?([\d.]+)"?""".toRegex()
            timeRegex.findAll(normalized).lastOrNull()?.groups?.get(1)?.value?.toFloatOrNull()?.let { time ->
                parsedPosition = time
            }
        }

        if (!sawEventState) {
            val stateRegex = """"(?:state|playerState|playbackState)"\s*:\s*"?([A-Za-z0-9_-]+)"?""".toRegex()
            stateRegex.findAll(normalized).lastOrNull()?.groups?.get(1)?.value?.lowercase()?.let { rawState ->
                val numericState = rawState.toIntOrNull()
                parsedIsPlaying = when {
                    numericState != null -> numericState == 1 || numericState == 3
                    rawState in setOf("playing", "buffering", "play") -> true
                    rawState in setOf("paused", "pause", "ended", "stop", "stopped", "idle", "unstarted") -> false
                    else -> parsedIsPlaying
                }
            }
        }

        val lowerPayload = normalized.lowercase()

        val inlineAdStartSignal =
            lowerPayload.contains("adbreakstart") ||
                lowerPayload.contains("ad_break_start") ||
                lowerPayload.contains("adstart") ||
                lowerPayload.contains("ad_start") ||
                lowerPayload.contains("adplaying") ||
                lowerPayload.contains("ad_state\":\"playing") ||
                lowerPayload.contains("\"adstate\":\"playing\"") ||
                lowerPayload.contains("\"isad\":true") ||
                lowerPayload.contains("\"isadplaying\":true") ||
                lowerPayload.contains("\"inad\":true") ||
                lowerPayload.contains("adbreakactive\":true")

        val inlineAdEndSignal =
            lowerPayload.contains("adbreakend") ||
                lowerPayload.contains("ad_break_end") ||
                lowerPayload.contains("adend") ||
                lowerPayload.contains("ad_end") ||
                lowerPayload.contains("contentresume") ||
                lowerPayload.contains("resumecontent") ||
                lowerPayload.contains("\"isad\":false") ||
                lowerPayload.contains("\"isadplaying\":false") ||
                lowerPayload.contains("\"inad\":false") ||
                lowerPayload.contains("adbreakactive\":false") ||
                lowerPayload.contains("ad_state\":\"ended") ||
                lowerPayload.contains("\"adstate\":\"ended\"")

        val explicitAdStart = events.any {
            isAdStartEventType(it.type)
        }
        val explicitAdEnd = events.any {
            isAdEndEventType(it.type)
        }

        val adPositiveRegex = Regex(
            """"(?:adState|adPlaying|isAd|isAdPlaying|adBreakActive|inAd)"\s*:\s*(?:"?(?:1|true|playing|active)"?|true)""",
            setOf(RegexOption.IGNORE_CASE)
        )
        val adNegativeRegex = Regex(
            """"(?:adState|adPlaying|isAd|isAdPlaying|adBreakActive|inAd)"\s*:\s*(?:"?(?:0|false|idle|inactive)"?|false)""",
            setOf(RegexOption.IGNORE_CASE)
        )

        val hasAdSignal = explicitAdStart || inlineAdStartSignal || adPositiveRegex.containsMatchIn(normalized)
        val hasAdEndSignal = explicitAdEnd || inlineAdEndSignal || adNegativeRegex.containsMatchIn(normalized)

        parsedIsAdPlaying = when {
            hasAdEndSignal -> false
            hasAdSignal -> true
            else -> parsedIsAdPlaying
        }

        parsedAdRemaining = extractAdRemainingSeconds(normalized)

        val hasActiveAdCountdown = (parsedAdRemaining ?: 0f) > 0.05f
        val contentStateSignalPresent =
            sawEventVideoId || sawEventState || sawEventTime || (parsedVideoId != null && parsedVideoId != previousVideoId)

        if (parsedIsAdPlaying && !hasAdSignal && !hasAdEndSignal && !hasActiveAdCountdown && contentStateSignalPresent) {
            // Prevent stale "ad playing" latching when payload no longer carries ad evidence.
            parsedIsAdPlaying = false
        }

        if (parsedIsAdPlaying && currentPlayback.isAdPlaying) {
            val positionAdvanced = (parsedPosition - currentPlayback.positionSeconds) > 1.25f
            val noAdCountdown = parsedAdRemaining == null || parsedAdRemaining <= 0f
            if (positionAdvanced && noAdCountdown && !hasAdSignal) {
                parsedIsAdPlaying = false
            }
        }

        extractVideoDurationSeconds(normalized, parsedPosition)?.let { duration ->
            parsedVideoDuration = duration
        }

        // If position is clearly moving forward, prioritize that signal for play state.
        val positionDelta = parsedPosition - currentPlayback.positionSeconds
        if (!parsedIsAdPlaying && positionDelta > 0.35f) {
            parsedIsPlaying = true
        }

        extractTitleFromPayload(normalized)
            ?.let { rawTitle -> sanitizeVideoTitle(rawTitle, parsedVideoId ?: previousVideoId) }
            ?.let { title ->
                parsedVideoTitle = title
                sawTitleInPayload = true
            }

        if (parsedVideoId != previousVideoId && !sawTitleInPayload) {
            parsedVideoTitle = null
        }
        if (parsedVideoId != previousVideoId && parsedVideoDuration == currentPlayback.videoDurationSeconds) {
            parsedVideoDuration = null
        }

        val shouldExtractWaitingContent =
            parsedIsAdPlaying || !parsedIsPlaying || currentPlayback.isAdPlaying || !currentPlayback.isPlaying

        val recommendations = if (shouldExtractWaitingContent) {
            extractRecommendations(normalized, parsedVideoId)
        } else {
            emptyList()
        }
        val chapters = if (shouldExtractWaitingContent) {
            extractChapters(normalized)
        } else {
            emptyList()
        }
        val commentSnippets = if (shouldExtractWaitingContent) {
            extractCommentSnippets(normalized)
        } else {
            emptyList()
        }

        val sameVideoAsBefore = parsedVideoId != null && parsedVideoId == currentPlayback.videoId

        return ParsedPlaybackState(
            videoId = parsedVideoId,
            positionSeconds = parsedPosition,
            isPlaying = parsedIsPlaying,
            isAdPlaying = parsedIsAdPlaying,
            adRemainingSeconds = parsedAdRemaining,
            videoTitle = parsedVideoTitle,
            videoDurationSeconds = parsedVideoDuration,
            recommendations = when {
                recommendations.isNotEmpty() -> recommendations
                sameVideoAsBefore -> currentPlayback.recommendations
                else -> emptyList()
            },
            chapters = when {
                chapters.isNotEmpty() -> chapters
                sameVideoAsBefore -> currentPlayback.chapters
                else -> emptyList()
            },
            commentSnippets = when {
                commentSnippets.isNotEmpty() -> commentSnippets
                sameVideoAsBefore -> currentPlayback.commentSnippets
                else -> emptyList()
            },
            sawPlaylistModified = sawPlaylistModified,
            lastEventType = lastEventType,
            listId = listId
        )
    }

    private data class LoungeEvent(
        val type: String,
        val data: JsonObject?
    )

    private fun parseStructuredEvents(payload: String): List<LoungeEvent> {
        return try {
            val root = json.parseToJsonElement(payload)
            val events = if (root is JsonArray) root else return emptyList()
            events.mapNotNull { event ->
                val eventArray = event.jsonArrayOrNull() ?: return@mapNotNull null
                if (eventArray.size < 2) return@mapNotNull null
                val inner = eventArray[1].jsonArrayOrNull() ?: return@mapNotNull null
                if (inner.isEmpty()) return@mapNotNull null
                val type = inner.first().jsonPrimitive.contentOrNull ?: return@mapNotNull null
                val data = if (inner.size > 1) inner[1].asJsonObjectMaybe() else null
                LoungeEvent(type = type, data = data)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun extractTitleFromData(data: JsonObject): String? {
        data["title"]?.let { titleElement ->
            textFromJsonElement(titleElement)?.let { return it }
        }
        data["videoTitle"]?.let { titleElement ->
            textFromJsonElement(titleElement)?.let { return it }
        }
        data["headline"]?.let { headlineElement ->
            textFromJsonElement(headlineElement)?.let { return it }
        }
        return null
    }

    private fun textFromJsonElement(element: JsonElement): String? {
        return when (element) {
            is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }
            is JsonObject -> {
                element["simpleText"]?.jsonPrimitive?.contentOrNull
                    ?: element["text"]?.jsonPrimitive?.contentOrNull
                    ?: run {
                        val runs = element["runs"] as? JsonArray
                        (runs?.firstOrNull() as? JsonObject)
                            ?.get("text")
                            ?.jsonPrimitive
                            ?.contentOrNull
                    }
            }
            else -> null
        }
    }

    private fun extractTitleFromPayload(normalized: String): String? {
        val runsPattern = Regex(
            """"title"\s*:\s*\{[^\{\}]{0,200}"runs"\s*:\s*\[\{\s*"text"\s*:\s*"([^"]{2,120})""",
            setOf(RegexOption.IGNORE_CASE)
        )
        runsPattern.find(normalized)?.groups?.get(1)?.value?.let { return decodeEscapedText(it) }

        val simplePattern = Regex(
            """"title"\s*:\s*\{[^\{\}]{0,120}"simpleText"\s*:\s*"([^"]{2,120})""",
            setOf(RegexOption.IGNORE_CASE)
        )
        simplePattern.find(normalized)?.groups?.get(1)?.value?.let { return decodeEscapedText(it) }

        val videoDetailsPattern = Regex(
            """"videoDetails"\s*:\s*\{.{0,600}?"title"\s*:\s*"([^"]{2,180})"""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        videoDetailsPattern.find(normalized)?.groups?.get(1)?.value?.let { return decodeEscapedText(it) }

        val shortTitlePattern = Regex(
            """"(?:title|headline|videoTitle)"\s*:\s*"([^"]{2,140})"""",
            RegexOption.IGNORE_CASE
        )
        shortTitlePattern.find(normalized)?.groups?.get(1)?.value?.let { return decodeEscapedText(it) }

        return null
    }

    private fun extractRecommendations(normalized: String, currentVideoId: String?): List<VideoRecommendation> {
        val videoIdRegex = Regex(""""videoId"\s*:\s*"([A-Za-z0-9_-]{11})"""")
        val seen = LinkedHashSet<String>()
        val recommendations = mutableListOf<VideoRecommendation>()

        videoIdRegex.findAll(normalized).forEach { match ->
            val candidateId = match.groups[1]?.value ?: return@forEach
            if (candidateId == currentVideoId || !seen.add(candidateId)) return@forEach

            val contextStart = max(0, match.range.first - 200)
            val contextEnd = (match.range.last + 260).coerceAtMost(normalized.length)
            val context = normalized.substring(contextStart, contextEnd)
            val title = sanitizeRecommendationTitle(
                raw = extractRecommendationTitleFromContext(context),
                videoId = candidateId
            )
            recommendations += VideoRecommendation(
                videoId = candidateId,
                title = title,
                thumbnailUrl = buildDefaultThumbnailUrl(candidateId)
            )
        }

        return recommendations.take(8)
    }

    private fun extractRecommendationTitleFromContext(context: String): String? {
        extractTitleFromPayload(context)?.let { title ->
            return decodeEscapedText(title)
        }

        val headlinePattern = Regex(
            """"(?:headline|title)"\s*:\s*\{.{0,220}?"(?:simpleText|text)"\s*:\s*"([^"]{2,140})"""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        headlinePattern.find(context)?.groups?.get(1)?.value?.let { raw ->
            return decodeEscapedText(raw)
        }

        val runTitlePattern = Regex(
            """"(?:headline|title)"\s*:\s*\{.{0,280}?"runs"\s*:\s*\[\{\s*"text"\s*:\s*"([^"]{2,140})"""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        runTitlePattern.find(context)?.groups?.get(1)?.value?.let { raw ->
            return decodeEscapedText(raw)
        }

        return null
    }

    private fun decodeEscapedText(raw: String): String {
        return raw
            .replace("\\\\u0026", "&")
            .replace("\\\\u003d", "=")
            .replace("\\\\u0027", "'")
            .replace("\\\\/", "/")
            .replace("\\\\n", " ")
            .replace("\\\\\"", "\"")
            .replace("\\u0026", "&")
            .replace("\\u003d", "=")
            .replace("\\u0027", "'")
            .replace("\\/", "/")
            .replace("\\n", " ")
            .replace("\\\"", "\"")
            .trim()
    }

    private fun sanitizeVideoTitle(raw: String?, videoId: String?): String? {
        val normalized = raw
            ?.let(::decodeEscapedText)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return null

        if (!videoId.isNullOrBlank() && normalized.equals(videoId, ignoreCase = true)) return null
        if (normalized.equals("title", ignoreCase = true)) return null
        if (normalized.equals("video", ignoreCase = true)) return null
        return normalized
    }

    private fun sanitizeRecommendationTitle(raw: String?, videoId: String): String? {
        val normalized = raw
            ?.let(::decodeEscapedText)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return null

        if (normalized.equals(videoId, ignoreCase = true)) return null
        if (normalized.matches(Regex("^[A-Za-z0-9_-]{11}$"))) return null
        if (normalized.startsWith("UC") && normalized.length in 20..40 && normalized.all { it.isLetterOrDigit() || it == '_' || it == '-' }) {
            return null
        }

        return normalized
    }

    private suspend fun enrichRecommendations(
        recommendations: List<VideoRecommendation>
    ): List<VideoRecommendation> = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        val idsNeedingFetch = recommendations
            .filter { recommendation ->
                recommendation.title.isNullOrBlank() || recommendation.thumbnailUrl.isNullOrBlank()
            }
            .map { it.videoId }
            .distinct()
            .filter { videoId ->
                val cached = recommendationMetaCache[videoId]
                cached == null || (nowMs - cached.fetchedAtMs) >= RECOMMENDATION_META_CACHE_TTL_MS
            }
            .take(MAX_RECOMMENDATION_METADATA_FETCH_PER_PASS)

        idsNeedingFetch.forEach { videoId ->
            fetchRecommendationMetadata(videoId)?.let { fetched ->
                recommendationMetaCache[videoId] = fetched
            }
        }

        recommendations.map { recommendation ->
            val videoId = recommendation.videoId
            val defaultThumbnail = recommendation.thumbnailUrl ?: buildDefaultThumbnailUrl(videoId)
            val cached = recommendationMetaCache[videoId]
            val hasFreshCache = cached != null && (nowMs - cached.fetchedAtMs) < RECOMMENDATION_META_CACHE_TTL_MS

            val metadata = if (hasFreshCache) cached else null

            recommendation.copy(
                title = sanitizeRecommendationTitle(recommendation.title, videoId)
                    ?: sanitizeRecommendationTitle(metadata?.title, videoId),
                thumbnailUrl = recommendation.thumbnailUrl
                    ?: metadata?.thumbnailUrl
                    ?: defaultThumbnail
            )
        }
    }

    private suspend fun fetchRecommendationMetadata(videoId: String): RecommendationMeta? = withContext(Dispatchers.IO) {
        try {
            val oembedUrl = "https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$videoId&format=json"
            val request = Request.Builder()
                .url(oembedUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/123.0.0.0 Safari/537.36"
                )
                .get()
                .build()

            val response = metadataHttpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                return@withContext null
            }

            val responseBody = response.body?.string().orEmpty()
            if (responseBody.isBlank()) return@withContext null

            val obj = json.parseToJsonElement(responseBody).jsonObject
            val title = sanitizeRecommendationTitle(
                raw = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                videoId = videoId
            )
            val thumbnail = obj["thumbnail_url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

            RecommendationMeta(
                title = title?.let(::decodeEscapedText),
                thumbnailUrl = thumbnail ?: buildDefaultThumbnailUrl(videoId),
                fetchedAtMs = System.currentTimeMillis()
            )
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun fetchVideoTitleMetadata(videoId: String): VideoTitleMeta? = withContext(Dispatchers.IO) {
        try {
            val oembedUrl = "https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$videoId&format=json"
            val request = Request.Builder()
                .url(oembedUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/123.0.0.0 Safari/537.36"
                )
                .get()
                .build()

            val response = metadataHttpClient.newCall(request).execute()
            if (!response.isSuccessful) return@withContext null
            val responseBody = response.body?.string().orEmpty()
            if (responseBody.isBlank()) return@withContext null

            val obj = json.parseToJsonElement(responseBody).jsonObject
            val title = sanitizeVideoTitle(
                raw = obj["title"]?.jsonPrimitive?.contentOrNull,
                videoId = videoId
            ) ?: return@withContext null

            VideoTitleMeta(
                title = title,
                fetchedAtMs = System.currentTimeMillis()
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun buildDefaultThumbnailUrl(videoId: String): String {
        return "https://img.youtube.com/vi/$videoId/mqdefault.jpg"
    }

    private fun mergeRecommendations(
        primary: List<VideoRecommendation>,
        fallback: List<VideoRecommendation>
    ): List<VideoRecommendation> {
        if (primary.isEmpty()) return fallback.take(8)
        if (fallback.isEmpty()) return primary.take(8)

        val merged = LinkedHashMap<String, VideoRecommendation>()

        (primary + fallback).forEach { candidate ->
            val current = merged[candidate.videoId]
            if (current == null) {
                merged[candidate.videoId] = candidate.copy(
                    title = sanitizeRecommendationTitle(candidate.title, candidate.videoId),
                    thumbnailUrl = candidate.thumbnailUrl?.takeIf { it.isNotBlank() } ?: buildDefaultThumbnailUrl(candidate.videoId)
                )
            } else {
                merged[candidate.videoId] = current.copy(
                    title = sanitizeRecommendationTitle(current.title, current.videoId)
                        ?: sanitizeRecommendationTitle(candidate.title, candidate.videoId),
                    thumbnailUrl = current.thumbnailUrl?.takeIf { it.isNotBlank() }
                        ?: candidate.thumbnailUrl?.takeIf { it.isNotBlank() }
                        ?: buildDefaultThumbnailUrl(candidate.videoId)
                )
            }
        }

        return merged.values.take(8)
    }

    private fun mergeCommentSnippets(primary: List<String>, fallback: List<String>): List<String> {
        val merged = LinkedHashSet<String>()
        (primary + fallback).forEach { raw ->
            sanitizeCommentSnippet(raw)?.let { merged += it }
        }
        return merged.take(6)
    }

    private fun sanitizeCommentSnippet(raw: String?): String? {
        val normalized = raw
            ?.let(::decodeEscapedText)
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.trim('"')
            ?.takeIf { it.isNotBlank() && it.length >= 4 }
            ?: return null

        return normalized
    }

    private fun extractChapters(normalized: String): List<VideoChapter> {
        val chapters = linkedMapOf<Int, String>()

        val patternTitleBeforeTime = Regex(
            """"(?:title|chapterTitle|name)"\s*:\s*"([^"]{1,80})"[^\{\}\n]{0,220}"(?:timeRangeStartMillis|startTimeMs|startMs|start_time_ms)"\s*:\s*"?(\d+)"?""",
            setOf(RegexOption.IGNORE_CASE)
        )
        val patternTimeBeforeTitle = Regex(
            """"(?:timeRangeStartMillis|startTimeMs|startMs|start_time_ms)"\s*:\s*"?(\d+)"?[^\{\}\n]{0,220}"(?:title|chapterTitle|name)"\s*:\s*"([^"]{1,80})""",
            setOf(RegexOption.IGNORE_CASE)
        )

        patternTitleBeforeTime.findAll(normalized).forEach { match ->
            val title = match.groups[1]?.value?.trim().orEmpty()
            val ms = match.groups[2]?.value?.toIntOrNull() ?: return@forEach
            if (title.isNotBlank()) chapters[ms] = title
        }

        patternTimeBeforeTitle.findAll(normalized).forEach { match ->
            val ms = match.groups[1]?.value?.toIntOrNull() ?: return@forEach
            val title = match.groups[2]?.value?.trim().orEmpty()
            if (title.isNotBlank()) chapters[ms] = title
        }

        val startPattern = Regex(
            """"(timeRangeStartMillis|startTimeMs|startMs|start_time_ms|chapterStartTimeMs|chapterStartMs|startTimeSeconds)"\s*:\s*"?(\d+)"?""",
            RegexOption.IGNORE_CASE
        )
        val chapterTitlePattern = Regex(
            """"(?:chapterTitle|title|name|label|shortLabel)"\s*:\s*(?:\{.{0,180}?"(?:simpleText|text)"\s*:\s*"([^"]{1,80})"|"([^"]{1,80})")""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )

        startPattern.findAll(normalized).forEach { match ->
            val key = match.groups[1]?.value.orEmpty()
            val rawValue = match.groups[2]?.value?.toIntOrNull() ?: return@forEach
            val startMs = if (key.contains("seconds", ignoreCase = true)) rawValue * 1000 else rawValue
            val contextStart = max(0, match.range.first - 260)
            val contextEnd = (match.range.last + 260).coerceAtMost(normalized.length)
            val context = normalized.substring(contextStart, contextEnd)
            val title = chapterTitlePattern.find(context)?.let { titleMatch ->
                titleMatch.groups[1]?.value ?: titleMatch.groups[2]?.value
            }?.trim().orEmpty()
            if (title.isNotBlank() && title.length in 2..90) {
                chapters[startMs] = title
            }
        }

        return chapters.entries
            .sortedBy { it.key }
            .map { (startMs, title) -> VideoChapter(title = title, startSeconds = startMs / 1000f) }
            .take(10)
    }

    private fun extractCommentSnippets(normalized: String): List<String> {
        val comments = LinkedHashSet<String>()

        val commentPattern1 = Regex(
            """"commentRenderer".{0,550}?"contentText"\s*:\s*\{[^\{\}]{0,250}"text"\s*:\s*"([^"]{4,180})""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val commentPattern2 = Regex(
            """"commentRenderer".{0,550}?"contentText"\s*:\s*\{[^\{\}]{0,250}"simpleText"\s*:\s*"([^"]{4,180})""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val commentPattern3 = Regex(
            """"commentRenderer".{0,800}?"contentText"\s*:\s*\{.{0,360}?"runs"\s*:\s*\[\{\s*"text"\s*:\s*"([^"]{4,180})""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val commentPattern4 = Regex(
            """"(?:topComment|commentSnippet|commentText|previewComment)"\s*:\s*"([^"]{4,180})"""",
            RegexOption.IGNORE_CASE
        )

        commentPattern1.findAll(normalized).forEach { match ->
            sanitizeCommentSnippet(match.groups[1]?.value)?.let { comments += it }
        }
        commentPattern2.findAll(normalized).forEach { match ->
            sanitizeCommentSnippet(match.groups[1]?.value)?.let { comments += it }
        }
        commentPattern3.findAll(normalized).forEach { match ->
            sanitizeCommentSnippet(match.groups[1]?.value)?.let { comments += it }
        }
        commentPattern4.findAll(normalized).forEach { match ->
            sanitizeCommentSnippet(match.groups[1]?.value)?.let { comments += it }
        }

        return comments.take(6)
    }

    private fun extractCommentSnippetsFromJsonTree(jsonPayload: String): List<String> {
        val comments = LinkedHashSet<String>()
        try {
            fun visit(element: JsonElement) {
                when (element) {
                    is JsonArray -> element.forEach(::visit)
                    is JsonObject -> {
                        val commentRenderer = element["commentRenderer"] as? JsonObject
                        if (commentRenderer != null) {
                            commentRenderer["contentText"]
                                ?.let(::textFromJsonElement)
                                ?.let(::sanitizeCommentSnippet)
                                ?.let { comments += it }

                            commentRenderer["snippetText"]
                                ?.let(::textFromJsonElement)
                                ?.let(::sanitizeCommentSnippet)
                                ?.let { comments += it }
                        }

                        element["contentText"]
                            ?.let(::textFromJsonElement)
                            ?.let(::sanitizeCommentSnippet)
                            ?.let { comments += it }

                        element.values.forEach(::visit)
                    }
                    else -> Unit
                }
            }

            visit(json.parseToJsonElement(jsonPayload))
        } catch (_: Exception) {
            return emptyList()
        }

        return comments.take(6)
    }

    private fun extractAdRemainingSeconds(normalized: String): Float? {
        val secondsKeys = listOf(
            "adRemainingTimeSeconds",
            "adRemainingTime",
            "remainingTime",
            "adTimeRemaining"
        )
        val millisKeys = listOf(
            "adRemainingTimeMs",
            "adRemainingMillis"
        )

        for (key in secondsKeys) {
            val regex = Regex(""""$key"\s*:\s*"?([\d.]+)"?""", RegexOption.IGNORE_CASE)
            val value = regex.find(normalized)?.groups?.get(1)?.value?.toFloatOrNull()
            if (value != null && value >= 0f) return value
        }

        for (key in millisKeys) {
            val regex = Regex(""""$key"\s*:\s*"?(\d+)"?""", RegexOption.IGNORE_CASE)
            val value = regex.find(normalized)?.groups?.get(1)?.value?.toFloatOrNull()
            if (value != null && value >= 0f) return value / 1000f
        }

        val duration = Regex(""""adDuration(?:Seconds|Ms)?"\s*:\s*"?([\d.]+)"?""", RegexOption.IGNORE_CASE)
            .find(normalized)?.groups?.get(1)?.value?.toFloatOrNull()
        val current = Regex(""""(?:adCurrentTime|adElapsedTime|currentAdTime)"\s*:\s*"?([\d.]+)"?""", RegexOption.IGNORE_CASE)
            .find(normalized)?.groups?.get(1)?.value?.toFloatOrNull()

        if (duration != null && current != null && duration >= current) {
            return duration - current
        }

        return null
    }

    private fun extractVideoDurationSeconds(normalized: String, currentSeconds: Float): Float? {
        val regex = Regex(
            """"(lengthSeconds|durationSeconds|duration)"\s*:\s*"?([\d.]+)"?""",
            RegexOption.IGNORE_CASE
        )
        val candidates = regex.findAll(normalized).mapNotNull { match ->
            match.groups[2]?.value?.toFloatOrNull()
        }.filter { value ->
            value.isFinite() && value > 1f && value <= MAX_VIDEO_DURATION_SECONDS
        }.toList()

        if (candidates.isEmpty()) return null

        val filtered = candidates.filter { it >= (currentSeconds - 1f) }
        return (filtered.maxOrNull() ?: candidates.maxOrNull())
    }

    private fun JsonElement.jsonArrayOrNull(): JsonArray? = this as? JsonArray

    private fun isAdStartEventType(rawType: String): Boolean {
        val tokens = eventTypeTokens(rawType)
        if (tokens.isEmpty()) return false

        val hasAdMarker = tokens.any { it == "ad" || it == "ads" || it == "commercial" || it == "advert" }
        if (!hasAdMarker) return false

        // Ignore command-like events (ex: skipAd) that are not ad start signals.
        val hasCommandLikeMarker = tokens.any {
            it == "skip" || it == "skippable" || it == "button" || it == "click" || it == "clicked" ||
                it == "command" || it == "request"
        }
        if (hasCommandLikeMarker) return false

        val hasEndMarker = tokens.any {
            it == "end" || it == "ended" || it == "stop" || it == "stopped" || it == "resume" || it == "resumed" ||
                it == "finish" || it == "finished" || it == "complete" || it == "completed" ||
                it == "dismiss" || it == "dismissed" || it == "close" || it == "closed"
        }
        if (hasEndMarker) return false

        val hasStartMarker = tokens.any {
            it == "start" || it == "started" || it == "begin" || it == "began" ||
                it == "open" || it == "opened" || it == "show" || it == "shown" ||
                it == "play" || it == "playing" || it == "break" || it == "preroll" ||
                it == "midroll" || it == "roll" || it == "progress" || it == "countdown"
        }
        return hasStartMarker
    }

    private fun isAdEndEventType(rawType: String): Boolean {
        val tokens = eventTypeTokens(rawType)
        if (tokens.isEmpty()) return false
        val hasAdMarker = tokens.any { it == "ad" || it == "ads" || it == "commercial" || it == "advert" }
        if (!hasAdMarker) return false

        val hasEndMarker = tokens.any {
            it == "end" || it == "ended" || it == "stop" || it == "stopped" || it == "resume" || it == "resumed" ||
                it == "finish" || it == "finished" || it == "complete" || it == "completed" ||
                it == "dismiss" || it == "dismissed" || it == "close" || it == "closed"
        }
        val isContentResume = tokens.contains("content") && (tokens.contains("resume") || tokens.contains("resumed"))
        if (hasEndMarker || isContentResume) return true

        // Skip-related events can either mean "button shown" (still ad) or "skip action executed" (ad ending).
        // Treat as ad-end only when it's clearly an action, not an availability/UI event.
        val hasSkipToken = tokens.any { it == "skip" || it == "skipped" }
        if (!hasSkipToken) return false

        val hasUiAvailabilityMarker = tokens.any {
            it == "button" || it == "show" || it == "shown" || it == "display" || it == "displayed" ||
                it == "available" || it == "availability" || it == "skippable" || it == "prompt" ||
                it == "overlay" || it == "hint" || it == "can" || it == "enabled"
        }
        if (hasUiAvailabilityMarker) return false

        return true
    }

    private fun eventTypeTokens(rawType: String): List<String> {
        val snakeCase = rawType.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase()
        return snakeCase.split(Regex("[^a-z]+")).filter { it.isNotBlank() }
    }

    private suspend fun fetchWatchFallbackForVideo(videoId: String): WatchFallbackData? = withContext(Dispatchers.IO) {
        try {
            val watchUrl = "https://www.youtube.com/watch?v=$videoId&hl=fr&bpctr=9999999999&has_verified=1"
            val watchRequest = Request.Builder()
                .url(watchUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/123.0.0.0 Safari/537.36"
                )
                .header("Accept-Language", "fr-FR,fr;q=0.9,en-US;q=0.8")
                .get()
                .build()

            val watchResponse = watchFallbackHttpClient.newCall(watchRequest).execute()
            if (!watchResponse.isSuccessful) {
                return@withContext null
            }
            val html = watchResponse.body?.string().orEmpty()
            if (html.isBlank()) return@withContext null

            val initialData = extractInitialDataJsonFromHtml(html) ?: return@withContext null
            var recommendations = extractRecommendations(initialData, videoId)
            var comments = extractCommentSnippets(initialData)
            if (comments.isEmpty()) {
                comments = extractCommentSnippetsFromJsonTree(initialData)
            }
            if (comments.isEmpty()) {
                comments = extractCommentSnippets(html)
            }

            val apiKey = Regex(""""INNERTUBE_API_KEY"\s*:\s*"([^"]+)"""")
                .find(html)
                ?.groups
                ?.get(1)
                ?.value
            val clientVersion = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""")
                .find(html)
                ?.groups
                ?.get(1)
                ?.value
            val visitorData = Regex(""""VISITOR_DATA"\s*:\s*"([^"]+)"""")
                .find(html)
                ?.groups
                ?.get(1)
                ?.value
                ?: Regex(""""visitorData"\s*:\s*"([^"]+)"""")
                    .find(html)
                    ?.groups
                    ?.get(1)
                    ?.value

            if (comments.isEmpty()) {
                val continuationToken = extractCommentsContinuationToken(initialData)
                if (!apiKey.isNullOrBlank() && !continuationToken.isNullOrBlank()) {
                    comments = fetchTopCommentsViaInnertube(
                        apiKey = apiKey,
                        clientVersion = clientVersion,
                        continuation = continuationToken,
                        visitorData = visitorData
                    )
                }
            }

            if (comments.isEmpty() && !apiKey.isNullOrBlank()) {
                comments = fetchTopCommentsByVideoViaInnertube(
                    apiKey = apiKey,
                    clientVersion = clientVersion,
                    videoId = videoId,
                    visitorData = visitorData
                )
            }

            val hasData = recommendations.isNotEmpty() || comments.isNotEmpty()
            if (!hasData) return@withContext null

            Timber.i(
                "Watch fallback loaded for %s: recs=%d comments=%d",
                videoId,
                recommendations.size,
                comments.size
            )

            WatchFallbackData(
                recommendations = recommendations.take(8),
                commentSnippets = comments.take(6),
                fetchedAtMs = System.currentTimeMillis()
            )
        } catch (e: Exception) {
            Timber.w(e, "Watch fallback fetch failed for videoId=%s", videoId)
            null
        }
    }

    private fun extractInitialDataJsonFromHtml(html: String): String? {
        val markers = listOf("var ytInitialData = ", "window[\"ytInitialData\"] = ")
        for (marker in markers) {
            val markerIndex = html.indexOf(marker)
            if (markerIndex < 0) continue
            val jsonStart = html.indexOf('{', markerIndex + marker.length)
            if (jsonStart < 0) continue
            val extracted = extractBalancedJsonObject(html, jsonStart)
            if (!extracted.isNullOrBlank()) return extracted
        }
        return null
    }

    private fun extractBalancedJsonObject(text: String, startIndex: Int): String? {
        if (startIndex !in text.indices || text[startIndex] != '{') return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in startIndex until text.length) {
            val ch = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return text.substring(startIndex, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun extractCommentsContinuationToken(initialData: String): String? {
        val candidates = mutableListOf<Pair<String, String>>()
        val patterns = listOf(
            Regex(""""continuationCommand"\s*:\s*\{\s*"token"\s*:\s*"([^"]+)"""", RegexOption.IGNORE_CASE),
            Regex(""""continuationEndpoint"\s*:\s*\{.{0,220}?"continuationCommand"\s*:\s*\{\s*"token"\s*:\s*"([^"]+)"""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
            Regex(""""continuation"\s*:\s*"([^"]{20,})"""", RegexOption.IGNORE_CASE)
        )

        patterns.forEach { pattern ->
            pattern.findAll(initialData).forEach { match ->
                val token = match.groups[1]?.value?.let(::decodeEscapedText) ?: return@forEach
                val contextStart = max(0, match.range.first - 260)
                val contextEnd = (match.range.last + 260).coerceAtMost(initialData.length)
                val context = initialData.substring(contextStart, contextEnd)
                candidates += token to context
            }
        }

        candidates.firstOrNull { (_, context) ->
            context.contains("comment", ignoreCase = true) ||
                context.contains("comments", ignoreCase = true) ||
                context.contains("commentSection", ignoreCase = true)
        }?.let { return it.first }

        return candidates.firstOrNull()?.first
    }

    private suspend fun fetchTopCommentsViaInnertube(
        apiKey: String,
        clientVersion: String?,
        continuation: String,
        visitorData: String?
    ): List<String> = withContext(Dispatchers.IO) {
        try {
            val requestUrl = "https://www.youtube.com/youtubei/v1/next?key=$apiKey"
            val safeClientVersion = clientVersion ?: "2.20250101.00.00"
            val visitorDataField = visitorData
                ?.takeIf { it.isNotBlank() }
                ?.let { ",\n                      \"visitorData\": \"$it\"" }
                .orEmpty()
            val body = """
                {
                  "context": {
                    "client": {
                      "clientName": "WEB",
                      "clientVersion": "$safeClientVersion",
                      "hl": "fr",
                      "gl": "FR"$visitorDataField
                    }
                  },
                  "continuation": "$continuation"
                }
            """.trimIndent()

            val request = Request.Builder()
                .url(requestUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/123.0.0.0 Safari/537.36"
                )
                .header("X-Youtube-Client-Name", "1")
                .header("X-Youtube-Client-Version", safeClientVersion)
                .header("Origin", "https://www.youtube.com")
                .header("Accept-Language", "fr-FR,fr;q=0.9,en-US;q=0.8")
                .apply {
                    if (!visitorData.isNullOrBlank()) {
                        header("X-Goog-Visitor-Id", visitorData)
                    }
                }
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val response = watchFallbackHttpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                return@withContext emptyList()
            }
            val responseBody = response.body?.string().orEmpty()
            if (responseBody.isBlank()) return@withContext emptyList()
            extractCommentSnippets(responseBody)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun fetchTopCommentsByVideoViaInnertube(
        apiKey: String,
        clientVersion: String?,
        videoId: String,
        visitorData: String?
    ): List<String> = withContext(Dispatchers.IO) {
        try {
            val requestUrl = "https://www.youtube.com/youtubei/v1/next?key=$apiKey"
            val safeClientVersion = clientVersion ?: "2.20250101.00.00"
            val visitorDataField = visitorData
                ?.takeIf { it.isNotBlank() }
                ?.let { ",\n                      \"visitorData\": \"$it\"" }
                .orEmpty()
            val body = """
                {
                  "context": {
                    "client": {
                      "clientName": "WEB",
                      "clientVersion": "$safeClientVersion",
                      "hl": "fr",
                      "gl": "FR"$visitorDataField
                    }
                  },
                  "videoId": "$videoId",
                  "racyCheckOk": true,
                  "contentCheckOk": true
                }
            """.trimIndent()

            val request = Request.Builder()
                .url(requestUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/123.0.0.0 Safari/537.36"
                )
                .header("X-Youtube-Client-Name", "1")
                .header("X-Youtube-Client-Version", safeClientVersion)
                .header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/watch?v=$videoId")
                .header("Accept-Language", "fr-FR,fr;q=0.9,en-US;q=0.8")
                .apply {
                    if (!visitorData.isNullOrBlank()) {
                        header("X-Goog-Visitor-Id", visitorData)
                    }
                }
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val response = watchFallbackHttpClient.newCall(request).execute()
            if (!response.isSuccessful) return@withContext emptyList()
            val responseBody = response.body?.string().orEmpty()
            if (responseBody.isBlank()) return@withContext emptyList()

            val directComments = extractCommentSnippets(responseBody)
            if (directComments.isNotEmpty()) return@withContext directComments

            val continuationToken = extractCommentsContinuationToken(responseBody)
            if (!continuationToken.isNullOrBlank()) {
                return@withContext fetchTopCommentsViaInnertube(
                    apiKey = apiKey,
                    clientVersion = safeClientVersion,
                    continuation = continuationToken,
                    visitorData = visitorData
                )
            }

            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun JsonElement.asJsonObjectMaybe(): JsonObject? {
        return when (this) {
            is JsonObject -> this
            else -> {
                val raw = ((this as? JsonPrimitive)?.contentOrNull ?: return null).trim()
                if (!raw.startsWith("{")) return null
                try {
                    json.parseToJsonElement(raw).jsonObject
                } catch (_: Exception) {
                    null
                }
            }
        }
    }
}
