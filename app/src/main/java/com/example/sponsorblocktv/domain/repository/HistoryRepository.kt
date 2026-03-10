package com.example.sponsorblocktv.domain.repository

import com.example.sponsorblocktv.domain.model.WatchHistoryEntry

interface HistoryRepository {
    suspend fun upsertHistoryEntry(entry: WatchHistoryEntry): Result<Unit>
    suspend fun fetchHistory(): Result<List<WatchHistoryEntry>>
}
