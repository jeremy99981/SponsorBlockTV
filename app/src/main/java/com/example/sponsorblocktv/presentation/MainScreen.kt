package com.example.sponsorblocktv.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.sponsorblocktv.domain.model.PlaybackState
import com.example.sponsorblocktv.domain.model.SponsorSegment
import com.example.sponsorblocktv.service.SkipEvent
import com.example.sponsorblocktv.service.SkipStatsState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val connectedDevice by viewModel.connectedDevice.collectAsState()
    val playbackState by viewModel.playbackState.collectAsState()
    val segmentsUiState by viewModel.segmentsUiState.collectAsState()
    val skipStatsState by viewModel.skipStatsState.collectAsState()

    var showSettingsSheet by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("SponsorBlock TV") },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                actions = {
                    IconButton(onClick = { showSettingsSheet = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Parametres")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ConnectionCard(
                isConnected = connectedDevice != null,
                deviceName = connectedDevice?.name,
                onDisconnect = { viewModel.disconnect() }
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (connectedDevice != null) {
                Text("Lecture", style = MaterialTheme.typography.titleLarge)
                Spacer(modifier = Modifier.height(12.dp))

                if (playbackState.isAdPlaying) {
                    AdBreakScreen(playbackState = playbackState)
                } else if (playbackState.videoId != null) {
                    PlaybackCard(playbackState = playbackState)

                    Spacer(modifier = Modifier.height(14.dp))
                    SegmentsSection(playbackState = playbackState, segmentsUiState = segmentsUiState)
                } else {
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Aucune session YouTube active detectee.",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(16.dp)
                        )
                        if (playbackState.rawDebugData.isNotEmpty()) {
                            HorizontalDivider()
                            Text(
                                text = "Donnees de debug",
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp)
                            )
                            Text(
                                text = playbackState.rawDebugData,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                SessionStatsSection(skipStatsState = skipStatsState)
            } else {
                PairingScreen(onConnect = { code -> viewModel.connectToDevice(code) })
            }
        }
    }

    if (showSettingsSheet) {
        SettingsSheet(onDismiss = { showSettingsSheet = false })
    }
}

@Composable
private fun ConnectionCard(
    isConnected: Boolean,
    deviceName: String?,
    onDisconnect: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (isConnected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHighest
        )
    ) {
        ListItem(
            headlineContent = {
                Text(if (isConnected) "TV connectee" else "Aucune TV connectee")
            },
            supportingContent = {
                Text(
                    if (isConnected) "Connecte a : ${deviceName ?: "Appareil inconnu"}"
                    else "Liez votre TV YouTube pour activer le skip automatique."
                )
            },
            leadingContent = {
                Icon(
                    imageVector = if (isConnected) Icons.Default.CheckCircle else Icons.Default.Info,
                    contentDescription = null
                )
            }
        )

        if (isConnected) {
            FilledTonalButton(
                onClick = onDisconnect,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
            ) {
                Text("Deconnecter")
            }
        }
    }
}

@Composable
private fun PlaybackCard(playbackState: PlaybackState) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        AsyncImage(
            model = "https://img.youtube.com/vi/${playbackState.videoId}/hqdefault.jpg",
            contentDescription = "Miniature video",
            modifier = Modifier
                .fillMaxWidth()
                .height(184.dp),
            contentScale = ContentScale.Crop
        )

        HorizontalDivider()

        ListItem(
            headlineContent = { Text("ID video") },
            supportingContent = { Text(playbackState.videoId ?: "Inconnu") }
        )

        ListItem(
            headlineContent = { Text("Position") },
            supportingContent = { Text(formatTime(playbackState.positionSeconds)) }
        )

        ListItem(
            headlineContent = { Text("Statut") },
            supportingContent = { Text(if (playbackState.isPlaying) "Lecture" else "Pause/arrete") }
        )
    }
}

@Composable
private fun AdBreakScreen(playbackState: PlaybackState) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color.Black)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Pub detectee",
                style = MaterialTheme.typography.titleLarge,
                color = Color.White
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Mode ad-shield actif: tentative de mute TV via Lounge.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.9f)
            )
            playbackState.adRemainingSeconds?.let { remaining ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Temps pub estime: ${formatDuration(remaining)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.9f)
                )
            }
            playbackState.videoTitle?.let { title ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Video: $title",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.85f)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "ECRAN NOIR (APP)",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White
                )
            }
        }
    }

    if (playbackState.commentSnippets.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Commentaires",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp)
            )
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                playbackState.commentSnippets.take(3).forEach { comment ->
                    Text(
                        text = "- $comment",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }

    if (playbackState.recommendations.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Recommandations",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                playbackState.recommendations.take(4).forEach { recommendation ->
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        ListItem(
                            leadingContent = {
                                AsyncImage(
                                    model = "https://img.youtube.com/vi/${recommendation.videoId}/mqdefault.jpg",
                                    contentDescription = "Miniature recommandation",
                                    modifier = Modifier
                                        .size(84.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentScale = ContentScale.Crop
                                )
                            },
                            headlineContent = {
                                Text(
                                    text = recommendation.title ?: "Video suggeree",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = recommendation.videoId,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    if (playbackState.chapters.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Chapitres",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                playbackState.chapters.take(8).forEach { chapter ->
                    AssistChip(
                        onClick = {},
                        label = { Text("${formatTime(chapter.startSeconds)} ${chapter.title}") }
                    )
                }
            }
        }
    }
}

@Composable
private fun SegmentsSection(playbackState: PlaybackState, segmentsUiState: SegmentsUiState) {
    val isStaleForCurrentVideo = segmentsUiState.videoId != playbackState.videoId

    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Timeline SponsorBlock", style = MaterialTheme.typography.titleMedium)
                AssistChip(
                    onClick = {},
                    label = { Text("${segmentsUiState.segments.size} segments") }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            when {
                isStaleForCurrentVideo -> {
                    LoadingState(text = "Preparation de la timeline...")
                }

                segmentsUiState.isLoading -> {
                    LoadingState(text = "Chargement des segments SponsorBlock...")
                }

                segmentsUiState.errorMessage != null -> {
                    Text(
                        text = "Segments indisponibles : ${segmentsUiState.errorMessage}",
                        color = MaterialTheme.colorScheme.error
                    )
                }

                segmentsUiState.segments.isEmpty() -> {
                    Text(
                        text = "Aucun segment SponsorBlock pour cette video.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                else -> {
                    val sortedSegments = segmentsUiState.segments.sortedBy { it.startTime }
                    SegmentTimeline(
                        segments = sortedSegments,
                        currentPosition = playbackState.positionSeconds
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    SegmentLegend(segments = sortedSegments)
                    Spacer(modifier = Modifier.height(14.dp))
                    NextSkipCard(
                        segments = sortedSegments,
                        currentPosition = playbackState.positionSeconds
                    )
                }
            }
        }
    }
}

@Composable
private fun LoadingState(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
        Spacer(modifier = Modifier.width(10.dp))
        Text(text)
    }
}

@Composable
private fun SegmentTimeline(segments: List<SponsorSegment>, currentPosition: Float) {
    val maxSegmentEnd = segments.maxOfOrNull { it.endTime } ?: 0f
    val timelineMax = max(1f, max(maxSegmentEnd, currentPosition + 30f))
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val markerColor = MaterialTheme.colorScheme.onSurface

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
    ) {
        val trackTop = size.height * 0.3f
        val trackHeight = size.height * 0.4f
        val radius = CornerRadius(trackHeight / 2f, trackHeight / 2f)

        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, trackTop),
            size = Size(size.width, trackHeight),
            cornerRadius = radius
        )

        segments.forEach { segment ->
            val startRatio = (segment.startTime / timelineMax).coerceIn(0f, 1f)
            val endRatio = (segment.endTime / timelineMax).coerceIn(0f, 1f)
            val left = startRatio * size.width
            val right = endRatio * size.width
            val width = (right - left).coerceAtLeast(2f)

            drawRoundRect(
                color = segmentColor(segment.category),
                topLeft = Offset(left, trackTop),
                size = Size(width, trackHeight),
                cornerRadius = radius
            )
        }

        val markerRatio = (currentPosition / timelineMax).coerceIn(0f, 1f)
        val markerX = markerRatio * size.width
        drawLine(
            color = markerColor,
            start = Offset(markerX, trackTop - 6f),
            end = Offset(markerX, trackTop + trackHeight + 6f),
            strokeWidth = 3f
        )
    }

    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = "Position actuelle : ${formatTime(currentPosition)}",
        style = MaterialTheme.typography.labelMedium
    )
}

@Composable
private fun SegmentLegend(segments: List<SponsorSegment>) {
    val categories = segments.map { it.category }.distinct()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        categories.forEach { category ->
            AssistChip(
                onClick = {},
                label = { Text(categoryLabel(category)) },
                leadingIcon = { CategoryDot(category = category) }
            )
        }
    }
}

@Composable
private fun CategoryDot(category: String) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .background(color = segmentColor(category), shape = CircleShape)
    )
}

@Composable
private fun NextSkipCard(segments: List<SponsorSegment>, currentPosition: Float) {
    val nextSegment = segments
        .sortedBy { it.startTime }
        .firstOrNull { it.endTime > currentPosition }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("Prochain skip", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(8.dp))

            if (nextSegment == null) {
                Text("Aucun autre segment a ignorer.")
            } else {
                val delta = nextSegment.startTime - currentPosition
                val stateText = if (delta > 0.5f) {
                    "Dans ${formatDuration(delta)}"
                } else {
                    "En cours"
                }
                Text("$stateText - ${categoryLabel(nextSegment.category)}")
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "Fenetre : ${formatTime(nextSegment.startTime)} -> ${formatTime(nextSegment.endTime)}",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun SessionStatsSection(skipStatsState: SkipStatsState) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Statistiques de session",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp)
        )

        ListItem(
            headlineContent = { Text("Sponsors bloques") },
            supportingContent = { Text(skipStatsState.skippedCount.toString()) }
        )

        ListItem(
            headlineContent = { Text("Temps economise") },
            supportingContent = { Text(formatDuration(skipStatsState.totalSavedSeconds)) }
        )

        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

        Text(
            text = "Historique recent",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp)
        )

        Spacer(modifier = Modifier.height(8.dp))

        if (skipStatsState.history.isEmpty()) {
            Text(
                text = "Aucun sponsor bloque pour le moment.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                skipStatsState.history.take(6).forEach { event ->
                    SkipHistoryItem(event = event)
                }
            }
        }
    }
}

@Composable
private fun SkipHistoryItem(event: SkipEvent) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            headlineContent = {
                Text(
                    text = "${formatClock(event.timestampMs)} - ${categoryLabel(event.category)}",
                    fontWeight = FontWeight.SemiBold
                )
            },
            supportingContent = {
                Column {
                    Text("Segment : ${formatTime(event.startTime)} -> ${formatTime(event.endTime)}")
                    Text("Temps gagne : +${formatDuration(event.savedSeconds)}")
                    if (!event.videoId.isNullOrBlank()) {
                        Text("Video : ${event.videoId}")
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(onDismiss: () -> Unit) {
    val categories = listOf("sponsor", "selfpromo", "intro", "outro", "interaction", "music_offtopic")
    val enabledCategories = remember { mutableStateListOf("sponsor", "intro", "outro") }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text("Parametres", style = MaterialTheme.typography.titleLarge)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Categories en skip automatique",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                categories.forEach { category ->
                    val isEnabled = category in enabledCategories
                    FilterChip(
                        selected = isEnabled,
                        onClick = {
                            if (isEnabled) {
                                enabledCategories.remove(category)
                            } else {
                                enabledCategories.add(category)
                            }
                        },
                        label = { Text(categoryLabel(category)) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "Ces options sont pour l'interface uniquement dans cette version.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(20.dp))
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text("Fermer")
            }
        }
    }
}

private fun segmentColor(category: String): Color = when (category.lowercase()) {
    "sponsor" -> Color(0xFFE66A6A)
    "selfpromo" -> Color(0xFFE8A23D)
    "intro" -> Color(0xFF5EA6FF)
    "outro" -> Color(0xFF8B7CFF)
    "interaction" -> Color(0xFF3FBF8C)
    "music_offtopic" -> Color(0xFFB779FF)
    else -> Color(0xFF9E9E9E)
}

private fun categoryLabel(category: String): String = when (category.lowercase()) {
    "sponsor" -> "Sponsor"
    "selfpromo" -> "Autopromo"
    "intro" -> "Intro"
    "outro" -> "Outro"
    "interaction" -> "Interaction"
    "music_offtopic" -> "Musique HS"
    else -> category.replaceFirstChar { it.uppercase() }
}

private fun formatDuration(seconds: Float): String {
    val whole = seconds.roundToInt().coerceAtLeast(0)
    if (whole < 60) return "${whole}s"
    val mins = whole / 60
    val secs = whole % 60
    return "${mins} min ${secs}s"
}

private fun formatTime(seconds: Float): String {
    val mins = (seconds / 60).toInt()
    val secs = (seconds % 60).toInt()
    return String.format("%02d:%02d", mins, secs)
}

private fun formatClock(timestampMs: Long): String {
    val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    return formatter.format(Date(timestampMs))
}
