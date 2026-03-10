package com.example.sponsorblocktv.data.repository

import com.example.sponsorblocktv.domain.model.WatchHistoryEntry
import com.example.sponsorblocktv.domain.repository.HistoryRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HistoryRepositoryImpl @Inject constructor(
    private val supabaseClient: SupabaseClient
) : HistoryRepository {

    override suspend fun upsertHistoryEntry(entry: WatchHistoryEntry): Result<Unit> = runCatching {
        val user = supabaseClient.auth.currentUserOrNull() ?: return Result.failure(Exception("Not logged in"))
        val entryWithUserId = entry.copy(userId = user.id)

        supabaseClient.postgrest["watch_history"].upsert(
            value = entryWithUserId,
            onConflict = "user_id,video_id"
        )
    }

    override suspend fun fetchHistory(): Result<List<WatchHistoryEntry>> = runCatching {
        val user = supabaseClient.auth.currentUserOrNull() ?: return Result.success(emptyList())

        // Fetch user's own history
        supabaseClient.postgrest["watch_history"]
            .select(Columns.ALL) {
                order("updated_at", io.github.jan.supabase.postgrest.query.Order.DESCENDING)
            }
            .decodeList<WatchHistoryEntry>()
    }
}
