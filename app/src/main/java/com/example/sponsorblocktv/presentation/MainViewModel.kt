package com.example.sponsorblocktv.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.sponsorblocktv.domain.model.LoungeDevice
import com.example.sponsorblocktv.domain.model.PlaybackState
import com.example.sponsorblocktv.domain.model.SponsorSegment
import com.example.sponsorblocktv.domain.repository.LoungeSessionController
import com.example.sponsorblocktv.domain.usecase.GetSegmentsUseCase
import com.example.sponsorblocktv.service.SkipStatsState
import com.example.sponsorblocktv.service.SkipStatsTracker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    private val loungeSessionController: LoungeSessionController,
    private val getSegmentsUseCase: GetSegmentsUseCase,
    private val skipStatsTracker: SkipStatsTracker
) : ViewModel() {

    val connectedDevice: StateFlow<LoungeDevice?> = loungeSessionController.connectedDevice
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val playbackState: StateFlow<PlaybackState> = loungeSessionController.playbackState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlaybackState(null, 0f, false))

    val skipStatsState: StateFlow<SkipStatsState> = skipStatsTracker.stats

    private val _segmentsUiState = MutableStateFlow(SegmentsUiState())
    val segmentsUiState: StateFlow<SegmentsUiState> = _segmentsUiState

    private var currentSegmentsVideoId: String? = null
    private var fetchSegmentsJob: Job? = null

    init {
        observePlaybackForSegments()
    }

    fun connectToDevice(tvCode: String) {
        val sanitizedCode = tvCode.replace("-", "").replace(" ", "")
        if (sanitizedCode.length == 12) {
            loungeSessionController.connect(sanitizedCode)
        }
    }
    
    fun disconnect() = loungeSessionController.disconnect()

    private fun observePlaybackForSegments() {
        viewModelScope.launch {
            loungeSessionController.playbackState.collectLatest { state ->
                val videoId = state.videoId
                if (videoId == currentSegmentsVideoId) return@collectLatest

                currentSegmentsVideoId = videoId
                if (videoId == null) {
                    fetchSegmentsJob?.cancel()
                    _segmentsUiState.value = SegmentsUiState()
                    return@collectLatest
                }

                fetchSegments(videoId)
            }
        }
    }

    private fun fetchSegments(videoId: String) {
        fetchSegmentsJob?.cancel()
        fetchSegmentsJob = viewModelScope.launch {
            _segmentsUiState.value = SegmentsUiState(videoId = videoId, isLoading = true)
            val result = getSegmentsUseCase(videoId)
            _segmentsUiState.value = result.fold(
                onSuccess = { segments ->
                    SegmentsUiState(
                        videoId = videoId,
                        segments = segments.sortedBy { it.startTime },
                        isLoading = false,
                        errorMessage = null
                    )
                },
                onFailure = { error ->
                    SegmentsUiState(
                        videoId = videoId,
                        segments = emptyList(),
                        isLoading = false,
                        errorMessage = error.message ?: "Impossible de charger les segments"
                    )
                }
            )
        }
    }
}

data class SegmentsUiState(
    val videoId: String? = null,
    val segments: List<SponsorSegment> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)
