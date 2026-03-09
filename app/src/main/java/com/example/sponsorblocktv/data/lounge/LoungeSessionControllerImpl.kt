package com.example.sponsorblocktv.data.lounge

import com.example.sponsorblocktv.data.network.YouTubeLoungeApiClient
import com.example.sponsorblocktv.domain.model.LoungeDevice
import com.example.sponsorblocktv.domain.model.PlaybackState
import com.example.sponsorblocktv.domain.repository.LoungeSessionController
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
    private val apiClient: YouTubeLoungeApiClient
) : LoungeSessionController {

    private val _playbackState = MutableStateFlow(PlaybackState(null, 0f, false))
    override val playbackState: StateFlow<PlaybackState> = _playbackState

    private val _connectedDevice = MutableStateFlow<LoungeDevice?>(null)
    override val connectedDevice: StateFlow<LoungeDevice?> = _connectedDevice

    private val scope = CoroutineScope(Dispatchers.IO)
    private var pollingJob: Job? = null
    private var nowPlayingRefreshJob: Job? = null
    private var rebindJob: Job? = null

    private var currentSid: String? = null
    private var currentGsessionId: String? = null
    private var currentClientId: String? = null
    private var disconnectRequested: Boolean = false
    private var isRebinding: Boolean = false

    override fun connect(tvCode: String) {
        scope.launch {
            disconnectRequested = false
            Timber.i("Attempting to connect with TV Code: $tvCode")
            val result = apiClient.getScreen(tvCode)
            if (result.isSuccess) {
                val device = result.getOrThrow()
                _connectedDevice.value = device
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
        rebindJob?.cancel()
        rebindJob = null
        currentSid = null
        currentGsessionId = null
        currentClientId = null
        _connectedDevice.value = null
        _playbackState.value = PlaybackState(null, 0f, false, "Deconnecte")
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
            val session = currentSession() ?: return@launch
            val ok = apiClient.sendMuteCommand(
                device = device,
                sid = session.sid,
                gsessionid = session.gsessionId,
                clientId = session.clientId,
                muted = muted
            )
            if (!ok) {
                Timber.w("Unable to set mute=$muted via Lounge API")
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
                delay(2000)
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

    private companion object {
        const val SEEK_COMMAND_MAX_ATTEMPTS = 3
        const val NOW_PLAYING_MAX_FAILURES = 3
    }
}
