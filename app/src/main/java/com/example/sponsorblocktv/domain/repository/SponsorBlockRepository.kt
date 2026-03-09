package com.example.sponsorblocktv.domain.repository

import com.example.sponsorblocktv.domain.model.SponsorSegment

interface SponsorBlockRepository {
    suspend fun getSegments(videoId: String): Result<List<SponsorSegment>>
}
