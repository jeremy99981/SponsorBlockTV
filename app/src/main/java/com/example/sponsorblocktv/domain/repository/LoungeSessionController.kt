package com.example.sponsorblocktv.domain.repository

import com.example.sponsorblocktv.domain.model.LoungeDevice
import com.example.sponsorblocktv.domain.model.PlaybackState
import kotlinx.coroutines.flow.StateFlow

interface LoungeSessionController {
    val playbackState: StateFlow<PlaybackState>
    val connectedDevice: StateFlow<LoungeDevice?>

    fun connect(tvCode: String)
    fun disconnect()
    fun seekTo(positionSeconds: Float)
    fun playVideo(videoId: String)
    fun setMuted(muted: Boolean)
    fun skipAdIfPossible()
    fun requestFastNowPlayingSync(durationMs: Long)
}
