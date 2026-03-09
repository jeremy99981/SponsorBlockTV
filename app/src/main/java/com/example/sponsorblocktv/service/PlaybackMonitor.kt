package com.example.sponsorblocktv.service

import com.example.sponsorblocktv.domain.model.SponsorSegment
import com.example.sponsorblocktv.domain.repository.LoungeSessionController
import com.example.sponsorblocktv.domain.usecase.GetSegmentsUseCase
import com.example.sponsorblocktv.domain.usecase.SkipSponsorUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import java.util.Locale

@Singleton
class PlaybackMonitor @Inject constructor(
    private val loungeSessionController: LoungeSessionController,
    private val getSegmentsUseCase: GetSegmentsUseCase,
    private val skipSponsorUseCase: SkipSponsorUseCase,
    private val sponsorSkipNotifier: SponsorSkipNotifier,
    private val skipStatsTracker: SkipStatsTracker
) {
    private val scope = CoroutineScope(Dispatchers.Main)
    private var monitorJob: Job? = null
    
    private var currentVideoId: String? = null
    private var currentSegments: List<SponsorSegment> = emptyList()
    private var lastSkipAtMs: Long = 0L
    private var lastSkippedSegmentKey: String? = null
    private var lastObservedPosition: Float = 0f
    private var lastSegmentsFetchAtMs: Long = 0L
    private var lastSegmentsFetchFailed: Boolean = false
    private var adShieldMuted: Boolean = false
    private var lastAdShieldToggleAtMs: Long = 0L

    fun start() {
        if (monitorJob != null) return
        Timber.i("Starting Playback Monitor")
        
        monitorJob = scope.launch {
            loungeSessionController.playbackState.collectLatest { state ->
                val videoId = state.videoId
                
                // Fetch segments when a new video plays
                if (videoId != null && videoId != currentVideoId) {
                    currentVideoId = videoId
                    lastSkipAtMs = 0L
                    lastSkippedSegmentKey = null
                    lastObservedPosition = state.positionSeconds
                    fetchSegmentsForVideo(videoId)
                }

                // If the same video jumps back to an earlier position (replay/rewind),
                // clear anti-duplicate skip guards so segments are skippable again.
                if (videoId != null && videoId == currentVideoId) {
                    val jumpedBack = (lastObservedPosition - state.positionSeconds) > 6f
                    if (jumpedBack) {
                        lastSkipAtMs = 0L
                        lastSkippedSegmentKey = null
                        Timber.i(
                            "Detected seek/replay on same video ($videoId): %.2f -> %.2f. Reset skip guards.",
                            lastObservedPosition,
                            state.positionSeconds
                        )
                    }
                }

                // If initial SponsorBlock fetch failed (network/transient), retry while monitoring.
                if (
                    videoId != null &&
                    videoId == currentVideoId &&
                    currentSegments.isEmpty() &&
                    lastSegmentsFetchFailed
                ) {
                    val now = System.currentTimeMillis()
                    if (now - lastSegmentsFetchAtMs >= SEGMENTS_RETRY_MS) {
                        fetchSegmentsForVideo(videoId)
                    }
                }

                val now = System.currentTimeMillis()
                if (state.isAdPlaying && !adShieldMuted && (now - lastAdShieldToggleAtMs) > 1200L) {
                    loungeSessionController.setMuted(true)
                    adShieldMuted = true
                    lastAdShieldToggleAtMs = now
                    Timber.i("Ad detected: mute ON (ad shield)")
                } else if (!state.isAdPlaying && adShieldMuted && (now - lastAdShieldToggleAtMs) > 1200L) {
                    loungeSessionController.setMuted(false)
                    adShieldMuted = false
                    lastAdShieldToggleAtMs = now
                    Timber.i("Ad ended: mute OFF (ad shield)")
                }
                
                // Skip logic: do not rely only on isPlaying, as some lounge clients report paused intermittently.
                if (!state.isAdPlaying && videoId != null && currentSegments.isNotEmpty()) {
                    val activeSegment = currentSegments.find { segment ->
                        state.positionSeconds >= segment.startTime && state.positionSeconds < segment.endTime
                    }

                    if (activeSegment != null) {
                        val skipNow = System.currentTimeMillis()
                        val activeSegmentKey = segmentKey(activeSegment)
                        val alreadySkippedThisSegment = activeSegmentKey == lastSkippedSegmentKey
                        val inCooldown = (skipNow - lastSkipAtMs) < 1200L
                        val tooCloseToEnd = state.positionSeconds >= (activeSegment.endTime - 0.2f)

                        if (!tooCloseToEnd && !alreadySkippedThisSegment && !inCooldown) {
                            val skipped = skipSponsorUseCase(state.positionSeconds, currentSegments)
                            if (skipped != null) {
                                lastSkipAtMs = skipNow
                                lastSkippedSegmentKey = segmentKey(skipped)
                                Timber.i("Auto-skip applied for ${skipped.category}: ${skipped.startTime}-${skipped.endTime}")
                                sponsorSkipNotifier.notifySponsorSkipped(videoId, skipped)
                                skipStatsTracker.recordSkip(videoId, skipped)
                            }
                        }
                    }
                }

                lastObservedPosition = state.positionSeconds
            }
        }
    }

    fun stop() {
        Timber.i("Stopping Playback Monitor")
        monitorJob?.cancel()
        monitorJob = null
        currentVideoId = null
        currentSegments = emptyList()
        lastSkipAtMs = 0L
        lastSkippedSegmentKey = null
        lastObservedPosition = 0f
        lastSegmentsFetchAtMs = 0L
        lastSegmentsFetchFailed = false
        if (adShieldMuted) {
            loungeSessionController.setMuted(false)
        }
        adShieldMuted = false
        lastAdShieldToggleAtMs = 0L
    }

    private suspend fun fetchSegmentsForVideo(videoId: String) {
        lastSegmentsFetchAtMs = System.currentTimeMillis()
        Timber.i("Fetching SponsorBlock segments for video: $videoId")
        val result = getSegmentsUseCase(videoId)
        if (result.isSuccess) {
            currentSegments = result.getOrNull() ?: emptyList()
            lastSegmentsFetchFailed = false
            Timber.i("Fetched ${currentSegments.size} segments.")
        } else {
            currentSegments = emptyList()
            lastSegmentsFetchFailed = true
            Timber.e(result.exceptionOrNull(), "Failed to fetch segments")
        }
    }

    private companion object {
        const val SEGMENTS_RETRY_MS = 12000L
    }

    private fun segmentKey(segment: SponsorSegment): String {
        return "${segment.category}|${String.format(Locale.US, "%.2f", segment.startTime)}|${String.format(Locale.US, "%.2f", segment.endTime)}"
    }
}
