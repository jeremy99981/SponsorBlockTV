package com.example.sponsorblocktv.presentation

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.sponsorblocktv.domain.model.LoungeDevice
import com.example.sponsorblocktv.domain.model.PlaybackState
import com.example.sponsorblocktv.domain.model.SponsorSegment
import com.example.sponsorblocktv.domain.model.VideoRecommendation
import com.example.sponsorblocktv.domain.model.WatchHistoryEntry
import com.example.sponsorblocktv.domain.repository.AuthRepository
import com.example.sponsorblocktv.domain.repository.HistoryRepository
import com.example.sponsorblocktv.domain.repository.LoungeSessionController
import com.example.sponsorblocktv.domain.usecase.GetSegmentsUseCase
import com.example.sponsorblocktv.service.SkipStatsState
import com.example.sponsorblocktv.service.SkipStatsTracker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    private val loungeSessionController: LoungeSessionController,
    private val getSegmentsUseCase: GetSegmentsUseCase,
    private val skipStatsTracker: SkipStatsTracker,
    private val authRepository: AuthRepository,
    private val historyRepository: HistoryRepository
) : ViewModel() {

    val connectedDevice: StateFlow<LoungeDevice?> = loungeSessionController.connectedDevice
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _playbackState = MutableStateFlow(PlaybackState(null, 0f, false))
    val playbackState: StateFlow<PlaybackState> = _playbackState

    val skipStatsState: StateFlow<SkipStatsState> = skipStatsTracker.stats

    private val _segmentsUiState = MutableStateFlow(SegmentsUiState())
    val segmentsUiState: StateFlow<SegmentsUiState> = _segmentsUiState

    val isUserLoggedIn: StateFlow<Boolean> = authRepository.isUserLoggedIn()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val currentUserEmail: StateFlow<String?> = authRepository.currentUserEmail()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _supabaseHistory = MutableStateFlow<List<WatchHistoryEntry>>(emptyList())
    val supabaseHistory: StateFlow<List<WatchHistoryEntry>> = _supabaseHistory

    private val _authMessage = MutableSharedFlow<String>()
    val authMessage: SharedFlow<String> = _authMessage

    private var currentSegmentsVideoId: String? = null
    private var fetchSegmentsJob: Job? = null
    private var lastRemotePlaybackUpdateAtMs: Long = 0L

    init {
        observePlaybackForUi()
        startPlaybackInterpolationTicker()
        observePlaybackForSegments()
        observeHistorySync()
        fetchSupabaseHistory()
    }

    fun signIn(email: String, pass: String) {
        viewModelScope.launch {
            authRepository.signIn(email, pass)
                .onSuccess { 
                    _authMessage.emit("Connexion réussie")
                    fetchSupabaseHistory() 
                }
                .onFailure {
                    _authMessage.emit("Erreur de connexion : ${it.message ?: "Mdp incorrect ou email invalide"}")
                }
        }
    }

    fun signUp(email: String, pass: String) {
        viewModelScope.launch {
            authRepository.signUp(email, pass)
                .onSuccess { 
                    _authMessage.emit("Inscription réussie")
                    fetchSupabaseHistory() 
                }
                .onFailure {
                    _authMessage.emit("Erreur d'inscription : ${it.message ?: "Format invalide"}")
                }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            authRepository.signOut()
            _supabaseHistory.value = emptyList()
            _authMessage.emit("Déconnexion réussie")
        }
    }

    fun fetchSupabaseHistory() {
        viewModelScope.launch {
            historyRepository.fetchHistory()
                .onSuccess { history ->
                    _supabaseHistory.value = history
                }
                .onFailure { error ->
                    android.util.Log.e("MainViewModel", "Fetch history error", error)
                    _authMessage.emit("Erreur chargement historique : ${error.message}")
                }
        }
    }

    private fun observeHistorySync() {
        viewModelScope.launch {
            combine(playbackState, skipStatsState) { playback, skips ->
                val videoId = playback.videoId ?: return@combine null
                val title = playback.videoTitle ?: "Video actuelle"
                
                val events = skips.history.filter { it.videoId == videoId }
                val saved = events.sumOf { it.savedSeconds.toDouble() }.toFloat()
                
                WatchHistoryEntry(
                    videoId = videoId,
                    videoTitle = title,
                    videoThumbnail = "https://img.youtube.com/vi/$videoId/mqdefault.jpg",
                    skipsCount = events.size,
                    timeSavedSeconds = saved
                )
            }.filterNotNull().collectLatest { entry ->
                historyRepository.upsertHistoryEntry(entry)
            }
        }
    }

    fun connectToDevice(tvCode: String) {
        val sanitizedCode = tvCode.replace("-", "").replace(" ", "")
        if (sanitizedCode.length == 12) {
            loungeSessionController.connect(sanitizedCode)
        }
    }
    
    fun disconnect() = loungeSessionController.disconnect()

    fun playRecommendedVideo(videoId: String) {
        if (videoId.isBlank()) return
        loungeSessionController.playVideo(videoId)
    }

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

    private fun observePlaybackForUi() {
        viewModelScope.launch {
            loungeSessionController.playbackState.collectLatest { remoteState ->
                lastRemotePlaybackUpdateAtMs = SystemClock.elapsedRealtime()
                val current = _playbackState.value
                val stabilized = stabilizePlaybackState(current = current, incoming = remoteState)
                _playbackState.value = stabilized
            }
        }
    }

    private fun stabilizePlaybackState(current: PlaybackState, incoming: PlaybackState): PlaybackState {
        val sameVideo = !incoming.videoId.isNullOrBlank() && incoming.videoId == current.videoId
        if (!sameVideo) return incoming

        val title = incoming.videoTitle?.takeIf { it.isNotBlank() } ?: current.videoTitle
        val recommendations = mergeRecommendationsStable(
            current = current.recommendations,
            incoming = incoming.recommendations
        )
        val comments = if (incoming.commentSnippets.isNotEmpty()) incoming.commentSnippets else current.commentSnippets
        val chapters = if (incoming.chapters.isNotEmpty()) incoming.chapters else current.chapters

        return incoming.copy(
            videoTitle = title,
            recommendations = recommendations,
            commentSnippets = comments,
            chapters = chapters
        )
    }

    private fun mergeRecommendationsStable(
        current: List<VideoRecommendation>,
        incoming: List<VideoRecommendation>
    ): List<VideoRecommendation> {
        if (incoming.isEmpty()) return current
        if (current.isEmpty()) return incoming

        val incomingHasAnyResolvedTitle = incoming.any { !it.title.isNullOrBlank() }
        val currentHasAnyResolvedTitle = current.any { !it.title.isNullOrBlank() }
        if (!incomingHasAnyResolvedTitle && currentHasAnyResolvedTitle) {
            return current
        }

        val currentById = current.associateBy { it.videoId }
        val mergedInIncomingOrder = incoming.map { recommendation ->
            val currentRecommendation = currentById[recommendation.videoId]
            recommendation.copy(
                title = recommendation.title?.takeIf { it.isNotBlank() }
                    ?: currentRecommendation?.title?.takeIf { it.isNotBlank() },
                thumbnailUrl = recommendation.thumbnailUrl?.takeIf { it.isNotBlank() }
                    ?: currentRecommendation?.thumbnailUrl?.takeIf { it.isNotBlank() }
            )
        }

        return mergedInIncomingOrder
    }

    private fun startPlaybackInterpolationTicker() {
        viewModelScope.launch {
            while (true) {
                delay(UI_INTERPOLATION_TICK_MS)
                val now = SystemClock.elapsedRealtime()
                val gapMs = now - lastRemotePlaybackUpdateAtMs
                val state = _playbackState.value

                val canInterpolate =
                    state.videoId != null &&
                        state.isPlaying &&
                        !state.isAdPlaying &&
                        gapMs in UI_INTERPOLATION_MIN_GAP_MS..UI_INTERPOLATION_MAX_GAP_MS

                if (canInterpolate) {
                    _playbackState.value = state.copy(
                        positionSeconds = state.positionSeconds + 1f
                    )
                }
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

private const val UI_INTERPOLATION_TICK_MS = 1000L
private const val UI_INTERPOLATION_MIN_GAP_MS = 850L
private const val UI_INTERPOLATION_MAX_GAP_MS = 4500L
