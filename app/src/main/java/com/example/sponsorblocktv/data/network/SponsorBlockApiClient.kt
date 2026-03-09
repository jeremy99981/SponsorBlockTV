package com.example.sponsorblocktv.data.network

import com.example.sponsorblocktv.domain.model.SponsorSegment
import com.example.sponsorblocktv.domain.repository.SponsorBlockRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SponsorBlockApiClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json
) : SponsorBlockRepository {

    private val cache = mutableMapOf<String, List<SponsorSegment>>()

    override suspend fun getSegments(videoId: String): Result<List<SponsorSegment>> = withContext(Dispatchers.IO) {
        if (cache.containsKey(videoId)) {
            Timber.d("Returning cached segments for video $videoId")
            return@withContext Result.success(cache[videoId]!!)
        }

        try {
            val url = "https://sponsor.ajay.app/api/skipSegments?videoID=$videoId&categories=[\"sponsor\",\"intro\",\"outro\",\"interaction\",\"selfpromo\",\"music_offtopic\"]"
            val request = Request.Builder().url(url).build()

            val response = okHttpClient.newCall(request).execute()

            if (!response.isSuccessful) {
                if (response.code == 404) {
                    Timber.d("No segments found for video $videoId (404)")
                    return@withContext Result.success(emptyList())
                }
                return@withContext Result.failure(Exception("SponsorBlock API error: ${response.code}"))
            }

            val bodyString = response.body?.string() ?: return@withContext Result.success(emptyList())
            val segments = parseSegmentsFromJson(bodyString)
            
            cache[videoId] = segments
            Result.success(segments)
        } catch (e: Exception) {
            Timber.e(e, "Error fetching segments for video $videoId")
            Result.failure(e)
        }
    }

    private fun parseSegmentsFromJson(jsonString: String): List<SponsorSegment> {
        return try {
            val elements = json.parseToJsonElement(jsonString).jsonArray
            elements.map { element ->
                val obj = element.jsonObject
                SponsorSegment(
                    category = obj["category"]?.toString()?.replace("\"", "") ?: "",
                    actionType = obj["actionType"]?.toString()?.replace("\"", "") ?: "",
                    segment = obj["segment"]?.jsonArray?.map { it.toString().toFloat() } ?: emptyList()
                )
            }
        } catch (e: Exception) {
            Timber.e(e, "Error parsing segments JSON")
            emptyList()
        }
    }
}
