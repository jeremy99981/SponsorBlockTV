package com.example.sponsorblocktv.domain.model

data class SponsorSegment(
    val category: String,
    val actionType: String,
    val segment: List<Float> // [startTime, endTime]
) {
    val startTime: Float get() = segment.getOrNull(0) ?: 0f
    val endTime: Float get() = segment.getOrNull(1) ?: 0f
}
