package com.example.sponsorblocktv.data.lounge

import android.content.Context
import com.example.sponsorblocktv.data.network.YouTubeLoungeApiClient
import com.example.sponsorblocktv.domain.model.LoungeDevice
import com.example.sponsorblocktv.domain.model.PlaybackState
import com.example.sponsorblocktv.domain.model.VideoRecommendation
import com.example.sponsorblocktv.domain.repository.LoungeSessionController
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LoungeSessionControllerImpl @Inject constructor(
    private val apiClient: YouTubeLoungeApiClient,
    @ApplicationContext appContext: Context
) : LoungeSessionController {

    private val _playbackState = MutableStateFlow(PlaybackState(null, 0f, false))
    override val playbackState: StateFlow<PlaybackState> = _playbackState

    private val _connectedDevice = MutableStateFlow<LoungeDevice?>(null)
    override val connectedDevice: StateFlow<LoungeDevice?> = _connectedDevice

    private val scope = CoroutineScope(Dispatchers.IO)
    private var pollingJob: Job? = null
    private var nowPlayingRefreshJob: Job? = null
    private var rebindJob: Job? = null
    private var waitingContentEnrichmentJob: Job? = null
    private var titleEnrichmentJob: Job? = null
    private var nowPlayingRefreshOverrideJob: Job? = null

    private var currentSid: String? = null
    private var currentGsessionId: String? = null
    private var currentClientId: String? = null
    private var disconnectRequested: Boolean = false
    private var isRebinding: Boolean = false
    private var waitingContentEnrichmentVideoId: String? = null
    private var lastWaitingContentEnrichmentAtMs: Long = 0L
    private var titleEnrichmentVideoId: String? = null
    private var lastTitleEnrichmentAtMs: Long = 0L
    private var nowPlayingRefreshOverrideMs: Long? = null
    private var lastFastSyncRequestAtMs: Long = 0L
    private val pairingPrefs = appContext.getSharedPreferences(PAIRING_PREFS_NAME, Context.MODE_PRIVATE)

    init {
        restoreSavedDeviceIfAny()
    }

    override fun connect(tvCode: String) {
        scope.launch {
            disconnectRequested = false
            Timber.i("Attempting to connect with TV Code: $tvCode")
            val result = apiClient.getScreen(tvCode)
            if (result.isSuccess) {
                val device = result.getOrThrow()
                _connectedDevice.value = device
                persistPairedDevice(device)
                Timber.i("Successfully grabbed lounge token for ${device.name}. Starting long-polling...")
                startPolling(device)
            } else {
                Timber.e(result.exceptionOrNull(), "Failed to get screen from TV Code")
            }
        }
    }

    override fun disconnect() {
        Timber.i("Disconnecting from Lounge")
        val device = _connectedDevice.value
        val session = currentSession()
        if (device != null && session != null) {
            scope.launch {
                apiClient.sendMuteCommand(
                    device = device,
                    sid = session.sid,
                    gsessionid = session.gsessionId,
                    clientId = session.clientId,
                    muted = false
                )
            }
        }
        disconnectRequested = true
        isRebinding = false
        pollingJob?.cancel()
        pollingJob = null
        nowPlayingRefreshJob?.cancel()
        nowPlayingRefreshJob = null
        nowPlayingRefreshOverrideJob?.cancel()
        nowPlayingRefreshOverrideJob = null
        nowPlayingRefreshOverrideMs = null
        rebindJob?.cancel()
        rebindJob = null
        waitingContentEnrichmentJob?.cancel()
        waitingContentEnrichmentJob = null
        waitingContentEnrichmentVideoId = null
        titleEnrichmentJob?.cancel()
        titleEnrichmentJob = null
        titleEnrichmentVideoId = null
        currentSid = null
        currentGsessionId = null
        currentClientId = null
        _connectedDevice.value = null
        _playbackState.value = PlaybackState(null, 0f, false, "Deconnecte")
        clearPersistedPairing()
    }

    override fun seekTo(positionSeconds: Float) {
        val device = _connectedDevice.value ?: return
        val wasPlayingBeforeSeek = _playbackState.value.isPlaying

        scope.launch {
            val session = sendSeekWithRetries(device, positionSeconds)
            if (session != null) {
                Timber.i("Sent seekTo $positionSeconds command to Lounge")
                resumePlaybackAfterSeek(device, session, positionSeconds, wasPlayingBeforeSeek)
            } else {
                Timber.w("seekTo command failed for $positionSeconds")
                requestRebind(device, "seekTo failed")
            }
        }
    }

    override fun setMuted(muted: Boolean) {
        val device = _connectedDevice.value ?: return
        scope.launch {
            var ok = false
            repeat(3) { attempt ->
                val session = currentSession() ?: return@repeat
                ok = apiClient.sendMuteCommand(
                    device = device,
                    sid = session.sid,
                    gsessionid = session.gsessionId,
                    clientId = session.clientId,
                    muted = muted
                )
                if (ok) return@launch
                delay(220L * (attempt + 1))
            }

            Timber.w("Unable to set mute=$muted via Lounge API (retry exhausted)")
            requestRebind(device, "setMuted($muted) failed")

            delay(900)
            val reboundSession = currentSession() ?: return@launch
            apiClient.sendMuteCommand(
                device = device,
                sid = reboundSession.sid,
                gsessionid = reboundSession.gsessionId,
                clientId = reboundSession.clientId,
                muted = muted
            ).also { retryOk ->
                if (!retryOk) {
                    Timber.w("Post-rebind mute retry still failed (mute=$muted)")
                }
            }
        }
    }

    override fun skipAdIfPossible() {
        val device = _connectedDevice.value ?: return
        scope.launch {
            val session = currentSession() ?: return@launch
            var ok = apiClient.sendSkipAdCommand(
                device = device,
                sid = session.sid,
                gsessionid = session.gsessionId,
                clientId = session.clientId
            )

            if (!ok) {
                // Refresh now-playing once, then retry: skip can become available mid-ad.
                apiClient.sendCommand(
                    device = device,
                    sid = session.sid,
                    gsessionid = session.gsessionId,
                    clientId = session.clientId,
                    command = "getNowPlaying",
                    params = emptyMap()
                )
                delay(180L)
                val refreshedSession = currentSession() ?: return@launch
                ok = apiClient.sendSkipAdCommand(
                    device = device,
                    sid = refreshedSession.sid,
                    gsessionid = refreshedSession.gsessionId,
                    clientId = refreshedSession.clientId
                )
            }

            if (ok) {
                Timber.i("Skip ad command accepted by Lounge")
                apiClient.sendCommand(
                    device = device,
                    sid = session.sid,
                    gsessionid = session.gsessionId,
                    clientId = session.clientId,
                    command = "getNowPlaying",
                    params = emptyMap()
                )
            }
        }
    }

    override fun requestFastNowPlayingSync(durationMs: Long) {
        val device = _connectedDevice.value ?: return
        val session = currentSession() ?: return
        val now = System.currentTimeMillis()
        if ((now - lastFastSyncRequestAtMs) < FAST_SYNC_COOLDOWN_MS) return
        lastFastSyncRequestAtMs = now

        nowPlayingRefreshOverrideMs = FAST_NOW_PLAYING_REFRESH_INTERVAL_MS
        nowPlayingRefreshOverrideJob?.cancel()
        nowPlayingRefreshOverrideJob = scope.launch {
            delay(durationMs.coerceAtLeast(FAST_SYNC_MIN_DURATION_MS))
            nowPlayingRefreshOverrideMs = null
        }

        scope.launch {
            apiClient.sendCommand(device, session.sid, session.gsessionId, session.clientId, "getNowPlaying", emptyMap())
        }
    }

    override fun playVideo(videoId: String) {
        if (videoId.isBlank()) return
        val device = _connectedDevice.value ?: return

        scope.launch {
            val switched = sendPlayVideoWithRetries(device, videoId)
            if (switched) {
                Timber.i("Recommendation opened on TV: %s", videoId)
            } else {
                Timber.w("Unable to switch to recommended video on TV: %s", videoId)
                _playbackState.value = _playbackState.value.copy(
                    rawDebugData = "Impossible d'ouvrir la recommandation sur la TV."
                )
                requestRebind(device, "playVideo failed")
            }
        }
    }

    private suspend fun sendSeekWithRetries(
        device: LoungeDevice,
        positionSeconds: Float
    ): SessionInfo? {
        repeat(SEEK_COMMAND_MAX_ATTEMPTS) { attempt ->
            val session = currentSession() ?: return null
            val ok = apiClient.sendCommand(
                device,
                session.sid,
                session.gsessionId,
                session.clientId,
                "seekTo",
                mapOf("newTime" to positionSeconds.toString())
            )
            if (ok) return session
            delay(250L * (attempt + 1))
        }
        return null
    }

    private suspend fun sendPlayVideoWithRetries(
        device: LoungeDevice,
        videoId: String
    ): Boolean {
        repeat(PLAY_VIDEO_COMMAND_MAX_ATTEMPTS) { attempt ->
            val session = currentSession() ?: return false
            val ok = apiClient.sendPlayVideoCommand(
                device = device,
                sid = session.sid,
                gsessionid = session.gsessionId,
                clientId = session.clientId,
                videoId = videoId
            )
            if (ok) {
                repeat(PLAY_VIDEO_VERIFY_POLLS) {
                    apiClient.sendCommand(
                        device = device,
                        sid = session.sid,
                        gsessionid = session.gsessionId,
                        clientId = session.clientId,
                        command = "getNowPlaying",
                        params = emptyMap()
                    )
                    val observed = _playbackState.value
                    if (observed.videoId == videoId) {
                        if (!observed.isPlaying) {
                            apiClient.sendCommand(
                                device = device,
                                sid = session.sid,
                                gsessionid = session.gsessionId,
                                clientId = session.clientId,
                                command = "play",
                                params = emptyMap()
                            )
                        }
                        return true
                    }
                    delay(PLAY_VIDEO_VERIFY_POLL_INTERVAL_MS)
                }
            }
            delay(300L * (attempt + 1))
        }
        return false
    }

    private suspend fun resumePlaybackAfterSeek(
        device: LoungeDevice,
        session: SessionInfo,
        positionSeconds: Float,
        wasPlayingBeforeSeek: Boolean
    ) {
        // Give the TV app time to apply seek and resume naturally.
        delay(650)
        val seekApplied = _playbackState.value.positionSeconds >= (positionSeconds - 0.45f)
        val shouldForcePlay = wasPlayingBeforeSeek && (!seekApplied || !_playbackState.value.isPlaying)
        if (shouldForcePlay) {
            val playOk = apiClient.sendCommand(
                device,
                session.sid,
                session.gsessionId,
                session.clientId,
                "play",
                emptyMap()
            )
            if (!playOk) {
                delay(300)
                val retryOk = apiClient.sendCommand(
                    device,
                    session.sid,
                    session.gsessionId,
                    session.clientId,
                    "play",
                    emptyMap()
                )
                if (!retryOk) {
                    Timber.w("play command failed after seekTo $positionSeconds (retry failed)")
                    requestRebind(device, "play after seekTo failed")
                }
            }
        }

        // Refresh state right after skip so monitor/UI quickly reflect final state.
        delay(220)
        apiClient.sendCommand(device, session.sid, session.gsessionId, session.clientId, "getNowPlaying", emptyMap())
    }

    private fun startPolling(device: LoungeDevice) {
        pollingJob?.cancel()
        nowPlayingRefreshJob?.cancel()
        nowPlayingRefreshJob = null
        pollingJob = scope.launch {
            var retryDelayMs = 1000L
            while (isActive && !disconnectRequested && _connectedDevice.value == device) {
                try {
                    apiClient.startBindSession(
                        device,
                        onSessionInfo = { sid, gsessionId, clientId ->
                            currentSid = sid
                            currentGsessionId = gsessionId
                            currentClientId = clientId
                            retryDelayMs = 1000L
                            startNowPlayingRefresh(device, sid, gsessionId, clientId)
                        },
                        onStatusUpdate = { playback ->
                            _playbackState.value = playback
                            scheduleVideoTitleEnrichment(playback)
                            scheduleWaitingContentEnrichment(playback)
                        }
                    )
                    if (!disconnectRequested && _connectedDevice.value == device) {
                        Timber.w("Bind session ended. Rebinding...")
                    }
                } catch (e: Exception) {
                    if (disconnectRequested || _connectedDevice.value != device) break
                    Timber.e(e, "Long-polling session failed. Rebinding...")
                }

                if (disconnectRequested || _connectedDevice.value != device) break
                delay(retryDelayMs)
                retryDelayMs = (retryDelayMs * 2).coerceAtMost(8000L)
            }
        }
    }

    private fun startNowPlayingRefresh(
        device: LoungeDevice,
        sid: String,
        gsessionId: String,
        clientId: String
    ) {
        nowPlayingRefreshJob?.cancel()
        nowPlayingRefreshJob = scope.launch {
            var consecutiveFailures = 0
            while (isActive && currentSid == sid && currentGsessionId == gsessionId) {
                val ok = apiClient.sendCommand(device, sid, gsessionId, clientId, "getNowPlaying", emptyMap())
                if (ok) {
                    consecutiveFailures = 0
                } else {
                    consecutiveFailures++
                    if (consecutiveFailures >= NOW_PLAYING_MAX_FAILURES) {
                        requestRebind(device, "getNowPlaying failures")
                        break
                    }
                }
                val overrideInterval = nowPlayingRefreshOverrideMs
                val fastMode = overrideInterval != null || !_playbackState.value.isPlaying || _playbackState.value.isAdPlaying
                val interval = overrideInterval ?: if (fastMode) FAST_NOW_PLAYING_REFRESH_INTERVAL_MS else NOW_PLAYING_REFRESH_INTERVAL_MS
                delay(interval)
            }
        }
    }

    private fun requestRebind(device: LoungeDevice, reason: String) {
        if (disconnectRequested || isRebinding || _connectedDevice.value != device) return
        isRebinding = true
        rebindJob?.cancel()
        rebindJob = scope.launch {
            Timber.w("Rebinding lounge session ($reason)")
            pollingJob?.cancel()
            nowPlayingRefreshJob?.cancel()
            nowPlayingRefreshJob = null
            nowPlayingRefreshOverrideJob?.cancel()
            nowPlayingRefreshOverrideJob = null
            nowPlayingRefreshOverrideMs = null
            waitingContentEnrichmentJob?.cancel()
            waitingContentEnrichmentJob = null
            waitingContentEnrichmentVideoId = null
            titleEnrichmentJob?.cancel()
            titleEnrichmentJob = null
            titleEnrichmentVideoId = null
            currentSid = null
            currentGsessionId = null
            currentClientId = null
            delay(600)
            isRebinding = false
            if (!disconnectRequested && _connectedDevice.value == device) {
                startPolling(device)
            }
        }
    }

    private fun currentSession(): SessionInfo? {
        val sid = currentSid ?: return null
        val gsessionId = currentGsessionId ?: return null
        val clientId = currentClientId ?: return null
        return SessionInfo(sid, gsessionId, clientId)
    }

    private data class SessionInfo(
        val sid: String,
        val gsessionId: String,
        val clientId: String
    )

    private fun scheduleWaitingContentEnrichment(playback: PlaybackState) {
        val videoId = playback.videoId
        if (videoId.isNullOrBlank()) {
            waitingContentEnrichmentJob?.cancel()
            waitingContentEnrichmentJob = null
            waitingContentEnrichmentVideoId = null
            return
        }

        val isWaitingMode = playback.isAdPlaying || !playback.isPlaying
        if (!isWaitingMode) {
            waitingContentEnrichmentJob?.cancel()
            waitingContentEnrichmentJob = null
            waitingContentEnrichmentVideoId = null
            return
        }

        if (!needsWaitingContentEnrichment(playback)) {
            return
        }

        val now = System.currentTimeMillis()
        val sameVideo = waitingContentEnrichmentVideoId == videoId
        if (waitingContentEnrichmentJob?.isActive == true && sameVideo) {
            return
        }

        if (sameVideo && (now - lastWaitingContentEnrichmentAtMs) < WAITING_CONTENT_ENRICH_MIN_INTERVAL_MS) {
            return
        }

        waitingContentEnrichmentJob?.cancel()
        waitingContentEnrichmentVideoId = videoId
        lastWaitingContentEnrichmentAtMs = now
        val snapshot = playback

        waitingContentEnrichmentJob = scope.launch {
            val enriched = apiClient.enrichWaitingContent(snapshot)
            val current = _playbackState.value
            if (current.videoId != videoId) return@launch
            if (!(current.isAdPlaying || !current.isPlaying)) return@launch

            val merged = mergeWaitingContent(current = current, enriched = enriched)
            if (merged != current) {
                _playbackState.value = merged
            }
        }
    }

    private fun scheduleVideoTitleEnrichment(playback: PlaybackState) {
        val videoId = playback.videoId
        if (videoId.isNullOrBlank()) {
            titleEnrichmentJob?.cancel()
            titleEnrichmentJob = null
            titleEnrichmentVideoId = null
            return
        }
        if (!playback.videoTitle.isNullOrBlank()) {
            return
        }

        val now = System.currentTimeMillis()
        val sameVideo = titleEnrichmentVideoId == videoId
        if (titleEnrichmentJob?.isActive == true && sameVideo) {
            return
        }
        if (sameVideo && (now - lastTitleEnrichmentAtMs) < TITLE_ENRICH_MIN_INTERVAL_MS) {
            return
        }

        titleEnrichmentJob?.cancel()
        titleEnrichmentVideoId = videoId
        lastTitleEnrichmentAtMs = now
        val snapshot = playback

        titleEnrichmentJob = scope.launch {
            val enriched = apiClient.enrichVideoTitleIfMissing(snapshot)
            val resolvedTitle = enriched.videoTitle?.takeIf { it.isNotBlank() } ?: return@launch
            val current = _playbackState.value
            if (current.videoId != videoId) return@launch
            if (!current.videoTitle.isNullOrBlank()) return@launch

            _playbackState.value = current.copy(videoTitle = resolvedTitle)
        }
    }

    private fun needsWaitingContentEnrichment(playback: PlaybackState): Boolean {
        val hasMissingRecommendationMetadata = playback.recommendations.any { recommendation ->
            recommendation.title.isNullOrBlank() || recommendation.thumbnailUrl.isNullOrBlank()
        }
        return playback.videoTitle.isNullOrBlank() ||
            playback.recommendations.isEmpty() ||
            hasMissingRecommendationMetadata ||
            playback.commentSnippets.isEmpty()
    }

    private fun mergeWaitingContent(current: PlaybackState, enriched: PlaybackState): PlaybackState {
        val mergedTitle = enriched.videoTitle?.takeIf { it.isNotBlank() } ?: current.videoTitle
        val mergedRecommendations = mergeRecommendations(
            primary = current.recommendations,
            fallback = enriched.recommendations
        )
        val mergedComments = mergeComments(
            primary = current.commentSnippets,
            fallback = enriched.commentSnippets
        )
        val mergedChapters = if (current.chapters.isNotEmpty()) current.chapters else enriched.chapters

        return current.copy(
            videoTitle = mergedTitle,
            recommendations = mergedRecommendations,
            commentSnippets = mergedComments,
            chapters = mergedChapters
        )
    }

    private fun mergeRecommendations(
        primary: List<VideoRecommendation>,
        fallback: List<VideoRecommendation>
    ): List<VideoRecommendation> {
        if (primary.isEmpty()) return fallback.take(8)
        if (fallback.isEmpty()) return primary.take(8)

        val merged = LinkedHashMap<String, VideoRecommendation>()
        (primary + fallback).forEach { recommendation ->
            val existing = merged[recommendation.videoId]
            if (existing == null) {
                merged[recommendation.videoId] = recommendation
            } else {
                merged[recommendation.videoId] = existing.copy(
                    title = existing.title ?: recommendation.title,
                    thumbnailUrl = existing.thumbnailUrl ?: recommendation.thumbnailUrl
                )
            }
        }
        return merged.values.take(8)
    }

    private fun mergeComments(primary: List<String>, fallback: List<String>): List<String> {
        val merged = LinkedHashSet<String>()
        primary.forEach { value ->
            val normalized = value.trim()
            if (normalized.isNotBlank()) merged += normalized
        }
        fallback.forEach { value ->
            val normalized = value.trim()
            if (normalized.isNotBlank()) merged += normalized
        }
        return merged.take(6)
    }

    private companion object {
        const val SEEK_COMMAND_MAX_ATTEMPTS = 3
        const val PLAY_VIDEO_COMMAND_MAX_ATTEMPTS = 3
        const val PLAY_VIDEO_VERIFY_POLLS = 6
        const val PLAY_VIDEO_VERIFY_POLL_INTERVAL_MS = 500L
        const val NOW_PLAYING_REFRESH_INTERVAL_MS = 2000L
        const val FAST_NOW_PLAYING_REFRESH_INTERVAL_MS = 250L
        const val NOW_PLAYING_MAX_FAILURES = 3
        const val FAST_SYNC_COOLDOWN_MS = 1500L
        const val FAST_SYNC_MIN_DURATION_MS = 2500L
        const val WAITING_CONTENT_ENRICH_MIN_INTERVAL_MS = 1000L
        const val TITLE_ENRICH_MIN_INTERVAL_MS = 800L
        const val PAIRING_PREFS_NAME = "paired_tv_prefs"
        const val KEY_SCREEN_ID = "screen_id"
        const val KEY_DEVICE_NAME = "device_name"
        const val KEY_LOUNGE_TOKEN = "lounge_token"
    }

    private fun persistPairedDevice(device: LoungeDevice) {
        pairingPrefs.edit()
            .putString(KEY_SCREEN_ID, device.screenId)
            .putString(KEY_DEVICE_NAME, device.name)
            .putString(KEY_LOUNGE_TOKEN, device.loungeToken)
            .apply()
    }

    private fun clearPersistedPairing() {
        pairingPrefs.edit()
            .remove(KEY_SCREEN_ID)
            .remove(KEY_DEVICE_NAME)
            .remove(KEY_LOUNGE_TOKEN)
            .apply()
    }

    private fun restoreSavedDeviceIfAny() {
        val screenId = pairingPrefs.getString(KEY_SCREEN_ID, null)
        val loungeToken = pairingPrefs.getString(KEY_LOUNGE_TOKEN, null)
        if (screenId.isNullOrBlank() || loungeToken.isNullOrBlank()) return

        val restoredDevice = LoungeDevice(
            screenId = screenId,
            name = pairingPrefs.getString(KEY_DEVICE_NAME, null).orEmpty().ifBlank { "YouTube TV" },
            loungeToken = loungeToken
        )

        scope.launch {
            if (_connectedDevice.value != null || pollingJob?.isActive == true) return@launch
            disconnectRequested = false
            _connectedDevice.value = restoredDevice
            Timber.i("Restored paired TV: ${restoredDevice.name}. Reconnecting...")
            startPolling(restoredDevice)
        }
    }
}
