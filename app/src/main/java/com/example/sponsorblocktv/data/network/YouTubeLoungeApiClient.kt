package com.example.sponsorblocktv.data.network

import com.example.sponsorblocktv.domain.model.LoungeDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
            val screenObj = jsonObject["screen"]?.jsonObject ?: return@withContext Result.failure(Exception("No screen array/object found"))
            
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
        onStatusUpdate: (videoId: String?, position: Float, isPlaying: Boolean, rawDebug: String) -> Unit
    ) = withContext(Dispatchers.IO) {
        // Step 1: Initial Bind to get SID
        val clientId = java.util.UUID.randomUUID().toString()
        var sid = ""
        var gsessionid = ""

        var currentVideoId: String? = null
        var currentPosition = 0f
        var isPlaying = false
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
                onStatusUpdate(null, 0f, false, "Bind HTTP ${initialRes.code}: ${initialRes.body?.string()}")
                return@withContext
            }
            initialRes.body?.string() ?: ""
        } catch (e: Exception) {
            onStatusUpdate(null, 0f, false, "Bind Exception: ${e.message}")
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
            onStatusUpdate(null, 0f, false, "SID Parse Failed. Body:\n${initialResBody.take(200)}")
            return@withContext
        }

        // Match pyytlounge command sequencing.
        commandOffset = 1
        
        sidRegex1.find(initialResBody)?.groups?.get(1)?.value?.let { sid = it }
        if (sid.isEmpty()) sidRegex2.find(initialResBody)?.groups?.get(1)?.value?.let { sid = it }
        gsessionidRegex.find(initialResBody)?.groups?.get(1)?.value?.let { gsessionid = it }

        if (sid.isEmpty()) {
            Timber.e("Failed to parse SID from Lounge bind")
            onStatusUpdate(null, 0f, false, "SID Parse Failed. Body:\n${initialResBody.take(200)}")
            return@withContext
        }

        // Parse initial state from the bind response.
        parsePlaybackFromPayload(
            payload = initialResBody,
            currentVideoId = currentVideoId,
            currentPosition = currentPosition,
            isPlaying = isPlaying
        ).also { parsed ->
            currentVideoId = parsed.videoId
            currentPosition = parsed.positionSeconds
            isPlaying = parsed.isPlaying
        }

        // Extract the last AID (Event ID) from the initial response to start subscribing from the correct offset
        currentAid = "0"
        val aidRegex = """\[(\d+)\s*,\s*\[""".toRegex()
        aidRegex.findAll(initialResBody).lastOrNull()?.groups?.get(1)?.value?.let { 
            currentAid = it 
        }

        // Trigger session command AFTER currentAid is set
        onSessionInfo(sid, gsessionid, clientId)

        onStatusUpdate(currentVideoId, currentPosition, isPlaying, "Liaison reussie ! SID=$sid AID=$currentAid\nInitial: ${initialResBody.take(150)}")

        // Step 2: Long Polling loop using Chunked Stream
        // Match pyytlounge: keep long-polling stream open.
        val longPollClient = httpClient.newBuilder()
            // Long-poll stream must not pass through BODY loggers/interceptors.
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
                onStatusUpdate(currentVideoId, currentPosition, isPlaying, "Poll HTTP ${pollRes.code}: ${pollRes.body?.string()}")
                kotlinx.coroutines.delay(2000)
                continue
            }
            
            val source = pollRes.body?.source() ?: break

            // The stream is open: request an explicit now-playing push.
            sendCommand(device, sid, gsessionid, clientId, "getNowPlaying", emptyMap())
            onStatusUpdate(
                currentVideoId,
                currentPosition,
                isPlaying,
                "Flux en cours...\n$lastCommandDebug\n${accumulatedDebug.ifEmpty { "En attente d'evenements..." }}"
            )
            
            // The API sends length-prefixed chunks; mimic pyytlounge parser.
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
                // pyytlounge-compatible chunk accounting.
                chunkRemaining -= (sanitizedLine.length + 1)

                if (chunkRemaining != 0) {
                    continue
                }

                val pollData = currentChunk.toString()

                val parsed = parsePlaybackFromPayload(
                    payload = pollData,
                    currentVideoId = currentVideoId,
                    currentPosition = currentPosition,
                    isPlaying = isPlaying
                )
                currentVideoId = parsed.videoId
                currentPosition = parsed.positionSeconds
                isPlaying = parsed.isPlaying

                // Some clients emit playlistModified first; force now playing refresh.
                if (parsed.sawPlaylistModified && currentVideoId == null) {
                    sendCommand(device, sid, gsessionid, clientId, "getNowPlaying", emptyMap())
                    parsed.listId?.let { listId ->
                        sendCommand(device, sid, gsessionid, clientId, "getPlaylist", mapOf("listId" to listId))
                    }
                }

                // Update the AID to the latest event ID to prevent replay
                aidRegex.findAll(pollData).lastOrNull()?.groups?.get(1)?.value?.let {
                    currentAid = it
                }

                if (!pollData.contains(Regex("""\[\d+,\s*-1,\s*0\]""")) && pollData.trim().isNotEmpty()) {
                    val shortData = if (pollData.length > 200) pollData.take(200) + "...\n" else "$pollData\n"
                    accumulatedDebug = "$accumulatedDebug$shortData".takeLast(500)
                } else {
                    accumulatedDebug = accumulatedDebug.takeLast(500)
                }

                val lastEventInfo = parsed.lastEventType?.let { "Dernier evenement: $it\n" } ?: ""
                onStatusUpdate(
                    currentVideoId,
                    currentPosition,
                    isPlaying,
                    "$lastEventInfo$lastCommandDebug\n${accumulatedDebug.ifEmpty { "Flux d'evenements...\n" }}"
                )
            }
            onStatusUpdate(currentVideoId, currentPosition, isPlaying, "Flux termine, reconnexion...")
            kotlinx.coroutines.delay(1000)
        } catch (e: Exception) {
            val isTimeout = e is java.net.SocketTimeoutException || (e.message?.contains("timeout", ignoreCase = true) == true)
            if (!isTimeout) {
                onStatusUpdate(currentVideoId, currentPosition, isPlaying, "Exception flux: ${e.message}, reconnexion...")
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
                } else {
                    lastCommandDebug = "Commande $command OK: ${body.take(120)}"
                    // 8 [0,-1,0] is an expected ack body for many commands.
                    Timber.i("Successfully sent Lounge API command: $command")
                    return@withContext true
                }
            } catch (e: Exception) {
                lastCommandDebug = "Commande $command exception: ${e.message}"
                Timber.e(e, "Error sending Lounge command")
                return@withContext false
            }
        }
    }

    private data class ParsedPlaybackState(
        val videoId: String?,
        val positionSeconds: Float,
        val isPlaying: Boolean,
        val sawPlaylistModified: Boolean = false,
        val lastEventType: String? = null,
        val listId: String? = null
    )

    private fun parsePlaybackFromPayload(
        payload: String,
        currentVideoId: String?,
        currentPosition: Float,
        isPlaying: Boolean
    ): ParsedPlaybackState {
        var parsedVideoId = currentVideoId
        var parsedPosition = currentPosition
        var parsedIsPlaying = isPlaying
        var sawPlaylistModified = false
        var lastEventType: String? = null
        var listId: String? = null

        // Lounge can wrap JSON as an escaped string; normalize to parse both formats.
        val normalized = payload.replace("\\\"", "\"")

        parseStructuredEvents(normalized).forEach { event ->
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
                    }
                }
                "playlistModified" -> {
                    sawPlaylistModified = true
                    event.data?.get("listId")?.jsonPrimitive?.contentOrNull?.let {
                        listId = it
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

        return ParsedPlaybackState(
            videoId = parsedVideoId,
            positionSeconds = parsedPosition,
            isPlaying = parsedIsPlaying,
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
