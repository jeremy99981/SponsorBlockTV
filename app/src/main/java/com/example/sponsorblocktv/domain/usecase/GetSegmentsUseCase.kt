package com.example.sponsorblocktv.domain.usecase

import com.example.sponsorblocktv.domain.model.SponsorSegment
import com.example.sponsorblocktv.domain.repository.SponsorBlockRepository
import javax.inject.Inject

class GetSegmentsUseCase @Inject constructor(
    private val repository: SponsorBlockRepository
) {
    suspend operator fun invoke(videoId: String): Result<List<SponsorSegment>> {
        return repository.getSegments(videoId)
    }
}
