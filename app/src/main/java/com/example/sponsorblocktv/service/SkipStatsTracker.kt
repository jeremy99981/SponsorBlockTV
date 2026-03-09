package com.example.sponsorblocktv.service

import com.example.sponsorblocktv.domain.model.SponsorSegment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SkipStatsTracker @Inject constructor() {
    private val _stats = MutableStateFlow(SkipStatsState())
    val stats: StateFlow<SkipStatsState> = _stats

    fun recordSkip(videoId: String?, segment: SponsorSegment) {
        if (isDuplicateEvent(videoId, segment)) return
        val savedSeconds = (segment.endTime - segment.startTime).coerceAtLeast(0f)
        val event = SkipEvent(
            videoId = videoId,
            category = segment.category,
            startTime = segment.startTime,
            endTime = segment.endTime,
            savedSeconds = savedSeconds,
            timestampMs = System.currentTimeMillis()
        )

        _stats.update { current ->
            val updatedHistory = (listOf(event) + current.history).take(MAX_HISTORY)
            current.copy(
                skippedCount = current.skippedCount + 1,
                totalSavedSeconds = current.totalSavedSeconds + savedSeconds,
                history = updatedHistory
            )
        }
    }

    private fun isDuplicateEvent(videoId: String?, segment: SponsorSegment): Boolean {
        val now = System.currentTimeMillis()
        val key = buildEventKey(videoId, segment)
        val duplicate = key == lastEventKey && (now - lastEventAtMs) < DUPLICATE_WINDOW_MS
        if (!duplicate) {
            lastEventKey = key
            lastEventAtMs = now
        }
        return duplicate
    }

    private fun buildEventKey(videoId: String?, segment: SponsorSegment): String {
        val start = String.format("%.2f", segment.startTime)
        val end = String.format("%.2f", segment.endTime)
        return "${videoId ?: "unknown"}|${segment.category}|$start|$end"
    }

    private companion object {
        const val MAX_HISTORY = 20
        const val DUPLICATE_WINDOW_MS = 15_000L
        var lastEventKey: String? = null
        var lastEventAtMs: Long = 0L
    }
}

data class SkipStatsState(
    val skippedCount: Int = 0,
    val totalSavedSeconds: Float = 0f,
    val history: List<SkipEvent> = emptyList()
)

data class SkipEvent(
    val videoId: String?,
    val category: String,
    val startTime: Float,
    val endTime: Float,
    val savedSeconds: Float,
    val timestampMs: Long
)
