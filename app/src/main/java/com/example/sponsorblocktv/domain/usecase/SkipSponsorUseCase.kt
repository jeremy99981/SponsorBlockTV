package com.example.sponsorblocktv.domain.usecase

import com.example.sponsorblocktv.domain.model.SponsorSegment
import com.example.sponsorblocktv.domain.repository.LoungeSessionController
import timber.log.Timber
import javax.inject.Inject

class SkipSponsorUseCase @Inject constructor(
    private val loungeSessionController: LoungeSessionController
) {
    operator fun invoke(currentPosition: Float, segments: List<SponsorSegment>): SponsorSegment? {
        val segmentToSkip = segments.find { segment ->
            currentPosition >= (segment.startTime - PRE_SKIP_LOOKAHEAD_SECONDS) &&
                currentPosition < segment.endTime
        }

        if (segmentToSkip != null) {
            val targetTime = segmentToSkip.endTime + SEEK_AFTER_SEGMENT_OFFSET_SECONDS
            Timber.i(
                "Skipping sponsor segment: ${segmentToSkip.startTime} to ${segmentToSkip.endTime} (seek=$targetTime)"
            )
            loungeSessionController.seekTo(targetTime)
        }

        return segmentToSkip
    }

    private companion object {
        const val SEEK_AFTER_SEGMENT_OFFSET_SECONDS = 0.35f
        const val PRE_SKIP_LOOKAHEAD_SECONDS = 0.9f
    }
}
