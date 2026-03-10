package com.example.sponsorblocktv.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class WatchHistoryEntry(
    val id: String? = null,
    @SerialName("user_id") val userId: String? = null,
    @SerialName("video_id") val videoId: String,
    @SerialName("video_title") val videoTitle: String? = null,
    @SerialName("video_thumbnail") val videoThumbnail: String? = null,
    @SerialName("skips_count") val skipsCount: Int = 0,
    @SerialName("time_saved_seconds") val timeSavedSeconds: Float = 0f,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null
)
