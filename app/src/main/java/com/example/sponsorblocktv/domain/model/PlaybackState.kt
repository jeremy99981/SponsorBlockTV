package com.example.sponsorblocktv.domain.model

data class PlaybackState(
    val videoId: String?,
    val positionSeconds: Float,
    val isPlaying: Boolean,
    val rawDebugData: String = ""
)
