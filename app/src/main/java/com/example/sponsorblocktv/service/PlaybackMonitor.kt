package com.example.sponsorblocktv.service

import android.os.SystemClock
import com.example.sponsorblocktv.domain.model.SponsorSegment
import com.example.sponsorblocktv.domain.model.PlaybackState
import com.example.sponsorblocktv.domain.repository.LoungeSessionController
import com.example.sponsorblocktv.domain.usecase.GetSegmentsUseCase
import com.example.sponsorblocktv.domain.usecase.SkipSponsorUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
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
    private var fetchSegmentsJob: Job? = null
    private var positionTickerJob: Job? = null
    
    private var currentVideoId: String? = null
    private var currentSegments: List<SponsorSegment> = emptyList()
    private var lastSkipAtMs: Long = 0L
    private var lastSkippedSegmentKey: String? = null
    private var lastObservedPosition: Float = 0f
    private var lastSegmentsFetchAtMs: Long = 0L
    private var lastSegmentsFetchFailed: Boolean = false
    private var adShieldMuted: Boolean = false
    private var lastAdShieldToggleAtMs: Long = 0L
    private var adShieldRecoveryActive: Boolean = false
    private var adShieldUnmuteAttempts: Int = 0
    private var lastAdShieldUnmuteAttemptAtMs: Long = 0L
    private var lastAdSkipAttemptAtMs: Long = 0L
    private var lastAdSeenAtMs: Long = 0L
    private var pendingSponsorSkip: PendingSponsorSkip? = null
    private var lastStateSnapshot: PlaybackState? = null
    private var lastStateAtMs: Long = 0L
    private var lastPreSyncRequestAtMs: Long = 0L

    fun start() {
        if (monitorJob != null) return
        Timber.i("Starting Playback Monitor")
        
        monitorJob = scope.launch {
            loungeSessionController.playbackState.collect { state ->
                val nowElapsed = SystemClock.elapsedRealtime()
                lastStateSnapshot = state
                lastStateAtMs = nowElapsed
                val videoId = state.videoId
                
                // Fetch segments when a new video plays
                if (videoId != null && videoId != currentVideoId) {
                    currentVideoId = videoId
                    lastSkipAtMs = 0L
                    lastSkippedSegmentKey = null
                    lastObservedPosition = state.positionSeconds
                    adShieldMuted = false
                    adShieldRecoveryActive = false
                    adShieldUnmuteAttempts = 0
                    lastAdShieldToggleAtMs = 0L
                    lastAdShieldUnmuteAttemptAtMs = 0L
                    lastAdSkipAttemptAtMs = 0L
                    lastAdSeenAtMs = 0L
                    pendingSponsorSkip = null
                    lastPreSyncRequestAtMs = 0L
                    fetchSegmentsJob?.cancel()
                    fetchSegmentsJob = scope.launch { fetchSegmentsForVideo(videoId) }
                }

                // If the same video jumps back to an earlier position (replay/rewind),
                // clear anti-duplicate skip guards so segments are skippable again.
                if (videoId != null && videoId == currentVideoId) {
                    val jumpedBack = (lastObservedPosition - state.positionSeconds) > 6f
                    if (jumpedBack) {
                        lastSkipAtMs = 0L
                        lastSkippedSegmentKey = null
                        pendingSponsorSkip = null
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
                        if (fetchSegmentsJob?.isActive != true) {
                            fetchSegmentsJob = scope.launch { fetchSegmentsForVideo(videoId) }
                        }
                    }
                }

                val now = System.currentTimeMillis()
                if (state.isAdPlaying) {
                    lastAdSeenAtMs = now
                }

                maybeRequestPreSync(state, nowElapsed, state.positionSeconds)

                processPendingSponsorSkip(state, now)

                if (state.isAdPlaying && (now - lastAdSkipAttemptAtMs) > AD_SKIP_RETRY_MS) {
                    lastAdSkipAttemptAtMs = now
                    loungeSessionController.skipAdIfPossible()
                    Timber.d("Ad detected: trying automatic skip command via Lounge")
                } else if (!state.isAdPlaying) {
                    lastAdSkipAttemptAtMs = 0L
                }

                if (state.isAdPlaying && !adShieldMuted && (now - lastAdShieldToggleAtMs) > 1200L) {
                    loungeSessionController.setMuted(true)
                    adShieldMuted = true
                    lastAdShieldToggleAtMs = now
                    adShieldRecoveryActive = true
                    adShieldUnmuteAttempts = 0
                    Timber.i("Ad detected: mute ON (ad shield)")
                } else if (!state.isAdPlaying && adShieldMuted && (now - lastAdShieldToggleAtMs) > 1200L) {
                    loungeSessionController.setMuted(false)
                    adShieldMuted = false
                    lastAdShieldToggleAtMs = now
                    lastAdShieldUnmuteAttemptAtMs = now
                    adShieldUnmuteAttempts = 1
                    Timber.i("Ad ended: mute OFF (ad shield)")
                }

                if (!state.isAdPlaying && adShieldRecoveryActive) {
                    val canRetryUnmute = (now - lastAdShieldUnmuteAttemptAtMs) > 1500L
                    if (canRetryUnmute && adShieldUnmuteAttempts < MAX_AD_UNMUTE_ATTEMPTS) {
                        loungeSessionController.setMuted(false)
                        adShieldUnmuteAttempts++
                        lastAdShieldUnmuteAttemptAtMs = now
                        Timber.i(
                            "Ad shield unmute recovery attempt %d/%d",
                            adShieldUnmuteAttempts,
                            MAX_AD_UNMUTE_ATTEMPTS
                        )
                    }
                    if (adShieldUnmuteAttempts >= MAX_AD_UNMUTE_ATTEMPTS) {
                        adShieldRecoveryActive = false
                    }
                }
                
                // Skip logic: do not rely only on isPlaying, as some lounge clients report paused intermittently.
                val adExitGraceElapsed = (now - lastAdSeenAtMs) > AD_EXIT_GRACE_MS
                val adCountdownActive = (state.adRemainingSeconds ?: 0f) > 0.05f
                if (!state.isAdPlaying && !adCountdownActive && adExitGraceElapsed && videoId != null && currentSegments.isNotEmpty()) {
                    val activeSegment = currentSegments.find { segment ->
                        state.positionSeconds >= (segment.startTime - SKIP_LOOKAHEAD_SECONDS) &&
                            state.positionSeconds < segment.endTime
                    }

                    if (activeSegment != null) {
                        val skipNow = System.currentTimeMillis()
                        val activeSegmentKey = segmentKey(activeSegment)
                        val alreadySkippedThisSegment = activeSegmentKey == lastSkippedSegmentKey
                        val alreadyPendingThisSegment = pendingSponsorSkip?.let {
                            it.videoId == videoId && segmentKey(it.segment) == activeSegmentKey
                        } == true
                        val inCooldown = (skipNow - lastSkipAtMs) < 1200L
                        val tooCloseToEnd = state.positionSeconds >= (activeSegment.endTime - 0.2f)

                        if (!tooCloseToEnd && !alreadySkippedThisSegment && !alreadyPendingThisSegment && !inCooldown) {
                            val skipped = skipSponsorUseCase(state.positionSeconds, currentSegments)
                            if (skipped != null) {
                                lastSkipAtMs = skipNow
                                pendingSponsorSkip = PendingSponsorSkip(
                                    videoId = videoId,
                                    segment = skipped,
                                    requestedAtMs = skipNow
                                )
                                Timber.i(
                                    "Sponsor skip requested for %s: %.2f-%.2f (awaiting confirmation)",
                                    skipped.category,
                                    skipped.startTime,
                                    skipped.endTime
                                )
                            }
                        }
                    }
                }

                lastObservedPosition = state.positionSeconds
            }
        }

        startPositionTickerIfNeeded()
    }

    fun stop() {
        Timber.i("Stopping Playback Monitor")
        monitorJob?.cancel()
        monitorJob = null
        fetchSegmentsJob?.cancel()
        fetchSegmentsJob = null
        positionTickerJob?.cancel()
        positionTickerJob = null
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
        adShieldRecoveryActive = false
        adShieldUnmuteAttempts = 0
        lastAdShieldUnmuteAttemptAtMs = 0L
        lastAdShieldToggleAtMs = 0L
        lastAdSkipAttemptAtMs = 0L
        lastAdSeenAtMs = 0L
        pendingSponsorSkip = null
        lastStateSnapshot = null
        lastStateAtMs = 0L
        lastPreSyncRequestAtMs = 0L
    }

    private fun startPositionTickerIfNeeded() {
        if (positionTickerJob != null) return
        positionTickerJob = scope.launch {
            while (true) {
                delay(POSITION_TICK_MS)
                val snapshot = lastStateSnapshot ?: continue
                if (!snapshot.isPlaying || snapshot.isAdPlaying) continue
                if (snapshot.videoId.isNullOrBlank()) continue

                val nowElapsed = SystemClock.elapsedRealtime()
                val deltaSeconds = (nowElapsed - lastStateAtMs).coerceAtLeast(0L) / 1000f
                val estimatedPosition = snapshot.positionSeconds + deltaSeconds
                maybeRequestPreSync(snapshot, nowElapsed, estimatedPosition)
            }
        }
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
        const val MAX_AD_UNMUTE_ATTEMPTS = 4
        const val AD_SKIP_RETRY_MS = 1200L
        const val AD_EXIT_GRACE_MS = 1800L
        const val SKIP_LOOKAHEAD_SECONDS = 0.9f
        const val SKIP_CONFIRM_TIMEOUT_MS = 2400L
        const val SKIP_CONFIRM_END_TOLERANCE_SECONDS = 0.25f
        const val POSITION_TICK_MS = 1000L
        const val PRE_SYNC_SECONDS = 10f
        const val PRE_SYNC_COOLDOWN_MS = 3000L
        const val PRE_SYNC_WINDOW_MS = 12000L
    }

    private fun segmentKey(segment: SponsorSegment): String {
        return "${segment.category}|${String.format(Locale.US, "%.2f", segment.startTime)}|${String.format(Locale.US, "%.2f", segment.endTime)}"
    }

    private fun processPendingSponsorSkip(
        state: PlaybackState,
        nowMs: Long
    ) {
        val pending = pendingSponsorSkip ?: return

        if (state.videoId != pending.videoId) {
            Timber.w(
                "Pending sponsor skip dropped (video changed): expected=%s actual=%s",
                pending.videoId,
                state.videoId
            )
            pendingSponsorSkip = null
            return
        }

        val skipConfirmed =
            !state.isAdPlaying &&
                state.positionSeconds >= (pending.segment.endTime - SKIP_CONFIRM_END_TOLERANCE_SECONDS)

        if (skipConfirmed) {
            val confirmedKey = segmentKey(pending.segment)
            if (confirmedKey != lastSkippedSegmentKey) {
                lastSkippedSegmentKey = confirmedKey
                sponsorSkipNotifier.notifySponsorSkipped(pending.videoId, pending.segment)
                skipStatsTracker.recordSkip(pending.videoId, pending.segment)
                Timber.i(
                    "Sponsor skip confirmed for %s: %.2f-%.2f",
                    pending.segment.category,
                    pending.segment.startTime,
                    pending.segment.endTime
                )
            }
            pendingSponsorSkip = null
            return
        }

        if ((nowMs - pending.requestedAtMs) > SKIP_CONFIRM_TIMEOUT_MS) {
            Timber.w(
                "Sponsor skip not confirmed in %dms. Will retry if still in segment.",
                SKIP_CONFIRM_TIMEOUT_MS
            )
            pendingSponsorSkip = null
        }
    }

    private fun maybeRequestPreSync(
        state: PlaybackState,
        nowElapsedMs: Long,
        positionSeconds: Float
    ) {
        val videoId = state.videoId ?: return
        if (videoId != currentVideoId) return
        if (currentSegments.isEmpty()) return

        val nextSegment = currentSegments
            .filter { it.startTime > positionSeconds }
            .minByOrNull { it.startTime }
            ?: return

        val secondsToNext = nextSegment.startTime - positionSeconds
        if (secondsToNext < 0f || secondsToNext > PRE_SYNC_SECONDS) return

        if ((nowElapsedMs - lastPreSyncRequestAtMs) < PRE_SYNC_COOLDOWN_MS) return
        lastPreSyncRequestAtMs = nowElapsedMs
        loungeSessionController.requestFastNowPlayingSync(PRE_SYNC_WINDOW_MS)
        Timber.i("Pre-sync requested %.2fs before next SponsorBlock segment", secondsToNext)
    }

    private data class PendingSponsorSkip(
        val videoId: String,
        val segment: SponsorSegment,
        val requestedAtMs: Long
    )
}
