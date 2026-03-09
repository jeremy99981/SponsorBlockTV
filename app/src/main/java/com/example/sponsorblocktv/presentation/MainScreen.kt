package com.example.sponsorblocktv.presentation

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextAlign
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

    var showSettings by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("SponsorBlock TV") },
            actions = {
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Default.Settings, contentDescription = "Parametres")
                }
            }
        )

        if (showSettings) {
            SettingsScreen(onClose = { showSettings = false })
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ConnectionCard(
                    isConnected = connectedDevice != null,
                    deviceName = connectedDevice?.name,
                    onDisconnect = { viewModel.disconnect() }
                )

                Spacer(modifier = Modifier.height(24.dp))

                if (connectedDevice != null) {
                    Text("Etat de lecture", style = MaterialTheme.typography.titleLarge)
                    Spacer(modifier = Modifier.height(16.dp))

                    if (playbackState.videoId != null) {
                        PlaybackCard(playbackState = playbackState)

                        Spacer(modifier = Modifier.height(16.dp))
                        SegmentsSection(playbackState = playbackState, segmentsUiState = segmentsUiState)

                        Spacer(modifier = Modifier.height(16.dp))
                        SessionStatsSection(skipStatsState = skipStatsState)
                    } else {
                        Text("Aucune session YouTube active detectee.", style = MaterialTheme.typography.bodyLarge)
                        Spacer(modifier = Modifier.height(16.dp))
                        if (playbackState.rawDebugData.isNotEmpty()) {
                            Text("Donnees de debug :", style = MaterialTheme.typography.labelMedium)
                            Text(
                                playbackState.rawDebugData,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))
                        SessionStatsSection(skipStatsState = skipStatsState)
                    }
                } else {
                    Spacer(modifier = Modifier.height(32.dp))
                    PairingScreen(onConnect = { code -> viewModel.connectToDevice(code) })
                }
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    isConnected: Boolean,
    deviceName: String?,
    onDisconnect: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isConnected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = if (isConnected) Icons.Default.CheckCircle else Icons.Default.Info,
                contentDescription = "Etat de connexion",
                modifier = Modifier.size(48.dp),
                tint = if (isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (isConnected) "Connecte a : $deviceName" else "Aucune TV connectee",
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            if (isConnected) {
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = onDisconnect) {
                    Text("Deconnecter")
                }
            }
        }
    }
}

@Composable
private fun PlaybackCard(playbackState: PlaybackState) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            AsyncImage(
                model = "https://img.youtube.com/vi/${playbackState.videoId}/hqdefault.jpg",
                contentDescription = "Miniature video",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp),
                contentScale = ContentScale.Crop
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text("ID video : ${playbackState.videoId}", style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(8.dp))
            Text("Position : ${formatTime(playbackState.positionSeconds)}", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Text("Statut : ${if (playbackState.isPlaying) "Lecture" else "Pause/arrete"}")
        }
    }
}

@Composable
private fun SegmentsSection(playbackState: PlaybackState, segmentsUiState: SegmentsUiState) {
    val isStaleForCurrentVideo = segmentsUiState.videoId != playbackState.videoId

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Timeline SponsorBlock", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(12.dp))

            when {
                isStaleForCurrentVideo -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Preparation de la timeline...")
                    }
                }

                segmentsUiState.isLoading -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Chargement des segments SponsorBlock...")
                    }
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
                        style = MaterialTheme.typography.bodyMedium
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
private fun SegmentTimeline(segments: List<SponsorSegment>, currentPosition: Float) {
    val maxSegmentEnd = segments.maxOfOrNull { it.endTime } ?: 0f
    val timelineMax = max(1f, max(maxSegmentEnd, currentPosition + 30f))
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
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
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        categories.forEach { category ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .padding(top = 1.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCircle(color = segmentColor(category))
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = categoryLabel(category),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Composable
private fun NextSkipCard(segments: List<SponsorSegment>, currentPosition: Float) {
    val nextSegment = segments
        .sortedBy { it.startTime }
        .firstOrNull { it.endTime > currentPosition }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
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
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Statistiques de session", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(10.dp))

            Text("Sponsors bloques : ${skipStatsState.skippedCount}", style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Temps economise : ${formatDuration(skipStatsState.totalSavedSeconds)}",
                style = MaterialTheme.typography.bodyLarge
            )

            Spacer(modifier = Modifier.height(14.dp))
            Text("Historique recent", style = MaterialTheme.typography.titleSmall)
            Spacer(modifier = Modifier.height(8.dp))

            if (skipStatsState.history.isEmpty()) {
                Text("Aucun sponsor bloque pour le moment.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                skipStatsState.history.take(6).forEach { event ->
                    SkipHistoryItem(event = event)
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun SkipHistoryItem(event: SkipEvent) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                "${formatClock(event.timestampMs)} - ${categoryLabel(event.category)}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                "Segment : ${formatTime(event.startTime)} -> ${formatTime(event.endTime)} (+${formatDuration(event.savedSeconds)})",
                style = MaterialTheme.typography.bodySmall
            )
            if (!event.videoId.isNullOrBlank()) {
                Text("Video : ${event.videoId}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun SettingsScreen(onClose: () -> Unit) {
    Column(modifier = Modifier.padding(16.dp)) {
        Text("Parametres", style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(16.dp))

        Text("Categories en skip automatique :")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = true, onCheckedChange = {})
            Text("Sponsor")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = true, onCheckedChange = {})
            Text("Intro/Outro")
        }

        Spacer(modifier = Modifier.weight(1f))
        Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
            Text("Fermer")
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
