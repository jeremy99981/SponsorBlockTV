package com.example.sponsorblocktv.domain.model

data class PlaybackState(
    val videoId: String?,
    val positionSeconds: Float,
    val isPlaying: Boolean,
    val rawDebugData: String = "",
    val isAdPlaying: Boolean = false,
    val adRemainingSeconds: Float? = null,
    val videoTitle: String? = null,
    val recommendations: List<VideoRecommendation> = emptyList(),
    val chapters: List<VideoChapter> = emptyList(),
    val commentSnippets: List<String> = emptyList(),
    val videoDurationSeconds: Float? = null
)

data class VideoRecommendation(
    val videoId: String,
    val title: String? = null,
    val thumbnailUrl: String? = null
)

data class VideoChapter(
    val title: String,
    val startSeconds: Float
)
