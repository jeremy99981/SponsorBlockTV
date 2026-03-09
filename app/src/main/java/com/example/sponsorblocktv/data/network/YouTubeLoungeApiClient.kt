package com.example.sponsorblocktv.data.network

import com.example.sponsorblocktv.domain.model.LoungeDevice
import com.example.sponsorblocktv.domain.model.PlaybackState
import com.example.sponsorblocktv.domain.model.VideoChapter
import com.example.sponsorblocktv.domain.model.VideoRecommendation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

@Singleton
class YouTubeLoungeApiClient @Inject constructor(
    private val httpClient: OkHttpClient,
    private val json: Json
) {
    companion object {
        private const val BASE_URL = "https://www.youtube.com/api/lounge"
    }

    // Command offset counter for sending commands. Increments per command.
    private var commandOffset = 0
    private val commandMutex = Mutex()

    @Volatile
    private var lastCommandDebug: String = ""

    // Last received event ID
    private var currentAid = "0"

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

        commandOffset = 1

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
                    val parsed = parsePlaybackFromPayload(
                        payload = pollData,
                        currentPlayback = currentPlayback
                    )
                    currentPlayback = parsed.toPlaybackState(rawDebug = currentPlayback.rawDebugData)

                    if (parsed.sawPlaylistModified && currentPlayback.videoId == null) {
                        sendCommand(device, sid, gsessionid, clientId, "getNowPlaying", emptyMap())
                        parsed.listId?.let { listId ->
                            sendCommand(device, sid, gsessionid, clientId, "getPlaylist", mapOf("listId" to listId))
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
                    onStatusUpdate(
                        currentPlayback.copy(
                            rawDebugData = "$lastEventInfo$lastCommandDebug\n${accumulatedDebug.ifEmpty { "Flux d'evenements...\n" }}"
                        )
                    )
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
        commandMutex.withLock {
            try {
                val ofs = commandOffset
                commandOffset++
                val rid = commandOffset

                val url = "$BASE_URL/bc/bind?device=REMOTE_CONTROL&app=youtube-desktop&name=SponsorBlockTV&RID=$rid&VER=8&SID=$sid&gsessionid=$gsessionid&loungeIdToken=${device.loungeToken}&AID=$currentAid&v=2"

                val bodyBuilder = FormBody.Builder()
                    .add("count", "1")
                    .add("ofs", ofs.toString())
                    .add("req0__sc", command)

                params.forEach { (key, value) ->
                    bodyBuilder.add("req0_$key", value)
                }

                val request = Request.Builder().url(url).post(bodyBuilder.build()).build()
                val response = httpClient.newCall(request).execute()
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
                "unMute" to emptyMap()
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
                commentSnippets = commentSnippets
            )
        }
    }

    private fun parsePlaybackFromPayload(
        payload: String,
        currentPlayback: PlaybackState
    ): ParsedPlaybackState {
        var parsedVideoId = currentPlayback.videoId
        var parsedPosition = currentPlayback.positionSeconds
        var parsedIsPlaying = currentPlayback.isPlaying
        var parsedIsAdPlaying = currentPlayback.isAdPlaying
        var parsedAdRemaining = currentPlayback.adRemainingSeconds
        var parsedVideoTitle = currentPlayback.videoTitle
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
                            }
                        }
                        data["currentTime"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()?.let { t ->
                            parsedPosition = t
                        }
                        data["state"]?.jsonPrimitive?.contentOrNull?.let { state ->
                            parsedIsPlaying = (state == "1" || state == "3")
                        }

                        extractTitleFromData(data)?.let { title ->
                            parsedVideoTitle = title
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

        val videoIdRegex = """"videoId"\s*:\s*"([a-zA-Z0-9_-]{6,})"""".toRegex()
        videoIdRegex.find(normalized)?.groups?.get(1)?.value?.let {
            parsedVideoId = it
            parsedIsPlaying = true
        }

        val stateRegex = """"state"\s*:\s*"?(\d+)"?""".toRegex()
        stateRegex.find(normalized)?.groups?.get(1)?.value?.let { state ->
            parsedIsPlaying = (state == "1" || state == "3")
        }

        val timeRegex = """"currentTime"\s*:\s*"?([\d.]+)"?""".toRegex()
        timeRegex.find(normalized)?.groups?.get(1)?.value?.toFloatOrNull()?.let { time ->
            parsedPosition = time
        }

        val explicitAdStart = events.any {
            it.type.contains("ad", ignoreCase = true) || it.type.contains("commercial", ignoreCase = true)
        }
        val explicitAdEnd = events.any {
            it.type.contains("adEnd", ignoreCase = true) ||
                it.type.contains("adStop", ignoreCase = true) ||
                it.type.contains("contentResume", ignoreCase = true)
        }

        val adPositiveRegex = Regex(
            """"(?:adState|adPlaying|isAd|isAdPlaying|adBreakActive|inAd)"\s*:\s*(?:"?(?:1|true|playing|active)"?|true)""",
            setOf(RegexOption.IGNORE_CASE)
        )
        val adNegativeRegex = Regex(
            """"(?:adState|adPlaying|isAd|isAdPlaying|adBreakActive|inAd)"\s*:\s*(?:"?(?:0|false|idle|inactive)"?|false)""",
            setOf(RegexOption.IGNORE_CASE)
        )

        val hasAdSignal = explicitAdStart || adPositiveRegex.containsMatchIn(normalized)
        val hasAdEndSignal = explicitAdEnd || adNegativeRegex.containsMatchIn(normalized)

        parsedIsAdPlaying = when {
            hasAdEndSignal -> false
            hasAdSignal -> true
            else -> parsedIsAdPlaying
        }

        parsedAdRemaining = extractAdRemainingSeconds(normalized)

        if (parsedVideoTitle == null) {
            parsedVideoTitle = extractTitleFromPayload(normalized)
        }

        val recommendations = extractRecommendations(normalized, parsedVideoId)
        val chapters = extractChapters(normalized)
        val commentSnippets = extractCommentSnippets(normalized)

        return ParsedPlaybackState(
            videoId = parsedVideoId,
            positionSeconds = parsedPosition,
            isPlaying = parsedIsPlaying,
            isAdPlaying = parsedIsAdPlaying,
            adRemainingSeconds = parsedAdRemaining,
            videoTitle = parsedVideoTitle,
            recommendations = if (recommendations.isNotEmpty()) recommendations else currentPlayback.recommendations,
            chapters = if (chapters.isNotEmpty()) chapters else currentPlayback.chapters,
            commentSnippets = if (commentSnippets.isNotEmpty()) commentSnippets else currentPlayback.commentSnippets,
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
        runsPattern.find(normalized)?.groups?.get(1)?.value?.let { return it }

        val simplePattern = Regex(
            """"title"\s*:\s*\{[^\{\}]{0,120}"simpleText"\s*:\s*"([^"]{2,120})""",
            setOf(RegexOption.IGNORE_CASE)
        )
        simplePattern.find(normalized)?.groups?.get(1)?.value?.let { return it }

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
            val title = extractTitleFromPayload(context)
            recommendations += VideoRecommendation(videoId = candidateId, title = title)
        }

        return recommendations.take(8)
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

        commentPattern1.findAll(normalized).forEach { match ->
            match.groups[1]?.value?.trim()?.takeIf { it.length >= 4 }?.let { comments += it }
        }
        commentPattern2.findAll(normalized).forEach { match ->
            match.groups[1]?.value?.trim()?.takeIf { it.length >= 4 }?.let { comments += it }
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

    private fun JsonElement.jsonArrayOrNull(): JsonArray? = this as? JsonArray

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
