package com.example.sponsorblocktv.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import kotlinx.coroutines.flow.collectLatest
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import com.example.sponsorblocktv.domain.model.PlaybackState
import com.example.sponsorblocktv.domain.model.SponsorSegment
import com.example.sponsorblocktv.domain.model.VideoRecommendation
import com.example.sponsorblocktv.service.SkipEvent
import com.example.sponsorblocktv.service.SkipStatsState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val connectedDevice by viewModel.connectedDevice.collectAsState()
    val playbackState by viewModel.playbackState.collectAsState()
    val segmentsUiState by viewModel.segmentsUiState.collectAsState()
    val skipStatsState by viewModel.skipStatsState.collectAsState()
    val isUserLoggedIn by viewModel.isUserLoggedIn.collectAsState()
    val currentUserEmail by viewModel.currentUserEmail.collectAsState()
    val supabaseHistory by viewModel.supabaseHistory.collectAsState()

    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.authMessage.collectLatest { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    var showSettingsSheet by remember { mutableStateOf(false) }
    var showHistoryPage by remember { mutableStateOf(false) }
    var showAuthPage by remember { mutableStateOf(false) }

    LaunchedEffect(showHistoryPage, isUserLoggedIn) {
        if (showHistoryPage && isUserLoggedIn) {
            viewModel.fetchSupabaseHistory()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        when {
                            showHistoryPage -> "Historique videos"
                            showAuthPage -> if (isUserLoggedIn) "Mon compte" else "Connexion"
                            else -> "SponsorBlock TV"
                        }
                    )
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                navigationIcon = {
                    IconButton(
                        onClick = {
                            when {
                                showAuthPage -> showAuthPage = false
                                showHistoryPage -> showHistoryPage = false
                                else -> showHistoryPage = true
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (showHistoryPage || showAuthPage) Icons.Default.ArrowBack else Icons.Default.History,
                            contentDescription = if (showHistoryPage || showAuthPage) "Retour" else "Historique"
                        )
                    }
                },
                actions = {
                    if (!showHistoryPage && !showAuthPage) {
                        IconButton(onClick = { showSettingsSheet = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "Parametres")
                        }
                        ProfileAvatarAction(
                            isLoggedIn = isUserLoggedIn,
                            onClick = { showAuthPage = true }
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        if (showHistoryPage) {
            HistoryPage(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                skipStatsState = skipStatsState,
                playbackState = playbackState,
                supabaseHistory = supabaseHistory,
                isUserLoggedIn = isUserLoggedIn
            )
        } else if (showAuthPage) {
            AuthPage(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                isUserLoggedIn = isUserLoggedIn,
                email = currentUserEmail,
                onSignIn = { email, pass -> viewModel.signIn(email, pass) },
                onSignUp = { email, pass -> viewModel.signUp(email, pass) },
                onSignOut = { viewModel.signOut() }
            )
        } else {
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
                    val showWaitingContent =
                        playbackState.isAdPlaying ||
                            (playbackState.videoId != null && !playbackState.isPlaying)

                    if (showWaitingContent) {
                        AdBreakScreen(
                            playbackState = playbackState,
                            segmentsUiState = segmentsUiState,
                            isPausedMode = !playbackState.isAdPlaying,
                            onRecommendationClick = { videoId ->
                                viewModel.playRecommendedVideo(videoId)
                            }
                        )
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
    }

    if (showSettingsSheet) {
        SettingsSheet(onDismiss = { showSettingsSheet = false })
    }
}

@Composable
private fun ProfileAvatarAction(
    isLoggedIn: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .padding(end = 4.dp)
            .size(32.dp)
            .clickable { onClick() },
        shape = CircleShape,
        color = if (isLoggedIn) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    ) {
        Icon(
            imageVector = if (isLoggedIn) Icons.Default.AccountCircle else Icons.Default.Person,
            contentDescription = "Profil",
            tint = if (isLoggedIn) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(4.dp)
        )
    }
}

@Composable
private fun AuthPage(
    modifier: Modifier = Modifier,
    isUserLoggedIn: Boolean,
    email: String?,
    onSignIn: (String, String) -> Unit,
    onSignUp: (String, String) -> Unit,
    onSignOut: () -> Unit
) {
    var isSignInMode by remember { mutableStateOf(true) }
    var emailInput by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    LaunchedEffect(isUserLoggedIn, email) {
        if (isUserLoggedIn) {
            emailInput = email.orEmpty()
            password = ""
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (isUserLoggedIn) "Compte connecte" else "Connexion / Inscription",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = if (isUserLoggedIn) {
                        "Tu peux gerer ta session Supabase ici."
                    } else {
                        "Connecte-toi pour synchroniser l'historique et les stats."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (isUserLoggedIn) {
            OutlinedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.outlinedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(42.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccountCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(6.dp)
                            )
                        }
                        Column {
                            Text("Session active", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = email?.ifBlank { "Email indisponible" } ?: "Email indisponible",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Button(
                        onClick = onSignOut,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Se deconnecter")
                    }
                }
            }
        } else {
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = isSignInMode,
                            onClick = { isSignInMode = true },
                            label = { Text("Connexion") }
                        )
                        FilterChip(
                            selected = !isSignInMode,
                            onClick = { isSignInMode = false },
                            label = { Text("Inscription") }
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = emailInput,
                            onValueChange = { emailInput = it.trim() },
                            label = { Text("Email") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Mot de passe") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Button(
                        onClick = {
                            if (isSignInMode) onSignIn(emailInput, password) else onSignUp(emailInput, password)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isSignInMode) "Se connecter" else "S'inscrire")
                    }

                    TextButton(
                        onClick = { isSignInMode = !isSignInMode },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(
                            if (isSignInMode) "Pas de compte ? S'inscrire"
                            else "Deja un compte ? Se connecter"
                        )
                    }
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
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (isConnected) MaterialTheme.colorScheme.surfaceContainerHigh
            else MaterialTheme.colorScheme.surfaceContainer
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (isConnected) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (isConnected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isConnected) Icons.Default.CheckCircle else Icons.Default.Info,
                        contentDescription = null,
                        tint = if (isConnected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Text(
                    text = if (isConnected) "TV connectee" else "Aucune TV connectee",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = if (isConnected) {
                    "Connecte a : ${deviceName ?: "Appareil inconnu"}"
                } else {
                    "Liez votre TV YouTube pour activer le skip automatique."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (isConnected) {
                Spacer(modifier = Modifier.height(14.dp))
                FilledTonalButton(
                    onClick = onDisconnect,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                ) {
                    Text("Deconnecter")
                }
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
            headlineContent = { Text("Titre video") },
            supportingContent = {
                Text(
                    playbackState.videoTitle
                        ?.takeIf { it.isNotBlank() }
                        ?: "Chargement du titre..."
                )
            }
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
private fun AdBreakScreen(
    playbackState: PlaybackState,
    segmentsUiState: SegmentsUiState,
    isPausedMode: Boolean,
    onRecommendationClick: (String) -> Unit
) {
    val upcomingChaptersFromVideo = playbackState.chapters
        .sortedBy { it.startSeconds }
        .filter { it.startSeconds > playbackState.positionSeconds + 1f }
        .take(6)
    val fallbackUpcomingFromSponsorBlock = segmentsUiState.segments
        .sortedBy { it.startTime }
        .filter { it.startTime > playbackState.positionSeconds + 1f }
        .take(6)
        .map { segment ->
            "${formatTime(segment.startTime)} ${categoryLabel(segment.category)}"
        }
    val upcomingChapters = if (upcomingChaptersFromVideo.isNotEmpty()) {
        upcomingChaptersFromVideo.map { chapter ->
            "${formatTime(chapter.startSeconds)} ${chapter.title}"
        }
    } else {
        fallbackUpcomingFromSponsorBlock
    }
    val showRecommendationSkeleton = playbackState.recommendations.isEmpty()

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = if (isPausedMode) "Lecture en pause" else "Pub detectee",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (isPausedMode) {
                    "Lecture en pause: on affiche du contenu d'attente."
                } else {
                    "Mode ad-shield actif: on retire l'ecran noir et on affiche du contenu d'attente."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
            if (!isPausedMode) playbackState.adRemainingSeconds?.let { remaining ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Temps pub estime: ${formatDuration(remaining)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
            playbackState.videoTitle?.let { title ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Video: $title",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Recommandations",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp)
        )
        if (showRecommendationSkeleton) {
            RecommendationSkeletonList()
        } else {
            val transition = rememberInfiniteTransition(label = "recommendation_item_skeleton")
            val skeletonAlpha = transition.animateFloat(
                initialValue = 0.35f,
                targetValue = 0.75f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 900),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "recommendation_item_skeleton_alpha"
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val items = playbackState.recommendations.take(4)
                items.forEachIndexed { index, recommendation ->
                    RecommendationItemCard(
                        recommendation = recommendation,
                        skeletonAlpha = skeletonAlpha.value,
                        showDivider = index < items.lastIndex,
                        onClick = { onRecommendationClick(recommendation.videoId) }
                    )
                }
            }
        }
    }

    if (playbackState.commentSnippets.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Top commentaires",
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

    if (upcomingChapters.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (upcomingChaptersFromVideo.isNotEmpty()) "Chapitres a venir" else "Prochains passages SponsorBlock",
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
                upcomingChapters.forEach { chapterLabel ->
                    AssistChip(
                        onClick = {},
                        label = { Text(chapterLabel) }
                    )
                }
            }
        }
    }

}

@Composable
private fun RecommendationSkeletonList(itemCount: Int = 4) {
    val transition = rememberInfiniteTransition(label = "recommendation_skeleton")
    val alpha = transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "recommendation_skeleton_alpha"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        repeat(itemCount) { index ->
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 84.dp, height = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha.value))
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(0.72f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.88f)
                                .height(14.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha.value))
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .height(12.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = alpha.value))
                        )
                    }
                }
                if (index < itemCount - 1) {
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
}

@Composable
private fun RecommendationItemCard(
    recommendation: VideoRecommendation,
    skeletonAlpha: Float,
    showDivider: Boolean,
    onClick: () -> Unit
) {
    val thumbnailModel =
        recommendation.thumbnailUrl ?: "https://img.youtube.com/vi/${recommendation.videoId}/mqdefault.jpg"
    val thumbnailPainter = rememberAsyncImagePainter(model = thumbnailModel)
    val thumbnailReady = when (thumbnailPainter.state) {
        is AsyncImagePainter.State.Success,
        is AsyncImagePainter.State.Error -> true
        else -> false
    }
    val resolvedTitle = recommendation.title?.takeIf { it.isNotBlank() }

    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            modifier = Modifier.clickable { onClick() },
            leadingContent = {
                Box(
                    modifier = Modifier
                        .size(width = 84.dp, height = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant.copy(
                                alpha = if (thumbnailReady) 1f else skeletonAlpha
                            )
                        )
                ) {
                    Image(
                        painter = thumbnailPainter,
                        contentDescription = "Miniature recommandation",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(if (thumbnailReady) 1f else 0f)
                    )
                }
            },
            headlineContent = {
                if (resolvedTitle != null) {
                    Text(
                        text = resolvedTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    RecommendationTitleSkeleton(skeletonAlpha = skeletonAlpha)
                }
            }
        )

        if (showDivider) {
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
private fun RecommendationTitleSkeleton(skeletonAlpha: Float) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .height(14.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = skeletonAlpha))
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.58f)
                .height(12.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = skeletonAlpha))
        )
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
                        currentPosition = playbackState.positionSeconds,
                        totalDurationSeconds = playbackState.videoDurationSeconds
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
private fun SegmentTimeline(
    segments: List<SponsorSegment>,
    currentPosition: Float,
    totalDurationSeconds: Float?
) {
    val sortedSegments = segments.sortedBy { it.startTime }
    val maxSegmentEnd = sortedSegments.maxOfOrNull { it.endTime } ?: 1f
    val durationFromVideo = totalDurationSeconds?.takeIf { it > 1f }
    val timelineMax = listOf(
        (maxSegmentEnd + 1f),
        (currentPosition + 1f),
        (durationFromVideo ?: 0f)
    ).maxOrNull()?.coerceAtLeast(1f) ?: 1f
    val progress = (currentPosition / timelineMax).coerceIn(0f, 1f)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(12.dp)
    ) {
        val barHeight = 6.dp
        val stopDotSize = 6.dp

        LinearProgressIndicator(
            progress = progress,
            modifier = Modifier
                .fillMaxWidth()
                .height(barHeight)
                .clip(RoundedCornerShape(50))
                .align(Alignment.CenterStart),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )

        sortedSegments.take(24).forEach { segment ->
            val startRatio = (segment.startTime / timelineMax).coerceIn(0f, 1f)
            val endRatio = (segment.endTime / timelineMax).coerceIn(startRatio, 1f)
            val startOffset = (maxWidth * startRatio).coerceIn(0.dp, maxWidth)
            val endOffset = (maxWidth * endRatio).coerceIn(startOffset, maxWidth)
            val segmentWidth = (endOffset - startOffset).coerceAtLeast(3.dp)

            Box(
                modifier = Modifier
                    .offset(x = startOffset)
                    .align(Alignment.CenterStart)
                    .width(segmentWidth)
                    .height(barHeight)
                    .clip(RoundedCornerShape(50))
                    .background(segmentColor(segment.category))
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(stopDotSize)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
        )
    }

    Spacer(modifier = Modifier.height(6.dp))
    val durationLabel = durationFromVideo?.let { " / ${formatTime(it)}" }.orEmpty()
    Text(
        text = "Position actuelle : ${formatTime(currentPosition)}$durationLabel (${(progress * 100).toInt()}%)",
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

private enum class HistoryViewMode {
    List,
    Grid,
    Compact
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryPage(
    modifier: Modifier = Modifier,
    skipStatsState: SkipStatsState,
    playbackState: PlaybackState,
    supabaseHistory: List<com.example.sponsorblocktv.domain.model.WatchHistoryEntry>,
    isUserLoggedIn: Boolean
) {
    var viewMode by rememberSaveable { mutableStateOf(HistoryViewMode.List) }
    val localHistoryEntries = remember(skipStatsState, playbackState) {
        buildVideoHistoryEntries(skipStatsState, playbackState)
    }

    val historyEntries = if (isUserLoggedIn) {
        val currentVideoId = playbackState.videoId
        supabaseHistory.map { entry ->
            val updateStr = entry.updatedAt ?: entry.createdAt ?: "1970-01-01T00:00:00Z"
            val timeMs = runCatching { java.time.Instant.parse(updateStr).toEpochMilli() }.getOrDefault(0L)
            VideoHistoryEntry(
                videoId = entry.videoId,
                title = entry.videoTitle ?: "Video Inconnue",
                thumbnailUrl = entry.videoThumbnail ?: "https://img.youtube.com/vi/${entry.videoId}/mqdefault.jpg",
                skippedCount = entry.skipsCount,
                savedSeconds = entry.timeSavedSeconds,
                lastTimestampMs = timeMs,
                categories = emptyList(),
                isCurrentVideo = currentVideoId == entry.videoId
            )
        }.sortedWith(
            compareByDescending<VideoHistoryEntry> { it.isCurrentVideo }
                .thenByDescending { it.lastTimestampMs }
        )
    } else {
        localHistoryEntries
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isUserLoggedIn) "Synchro active" else "Mode local",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "${historyEntries.size} videos",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = viewMode == HistoryViewMode.List,
                        onClick = { viewMode = HistoryViewMode.List },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3)
                    ) {
                        Text("Liste")
                    }
                    SegmentedButton(
                        selected = viewMode == HistoryViewMode.Grid,
                        onClick = { viewMode = HistoryViewMode.Grid },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3)
                    ) {
                        Text("Grille")
                    }
                    SegmentedButton(
                        selected = viewMode == HistoryViewMode.Compact,
                        onClick = { viewMode = HistoryViewMode.Compact },
                        shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3)
                    ) {
                        Text("Compact")
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val totalSaved = historyEntries.sumOf { it.savedSeconds.toDouble() }.toFloat()
                    val totalSkips = historyEntries.sumOf { it.skippedCount }
                    AssistChip(onClick = {}, label = { Text("$totalSkips segments") })
                    AssistChip(onClick = {}, label = { Text("Gain ${formatDuration(totalSaved)}") })
                }
            }
        }

        if (historyEntries.isEmpty()) {
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Aucun historique pour l'instant",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Quand tu regarderas des videos et que des segments seront skippes, elles apparaitront ici.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            Box(modifier = Modifier.weight(1f, fill = true)) {
                when (viewMode) {
                    HistoryViewMode.List -> {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            items(historyEntries) { entry ->
                                HistoryVideoItemCard(entry = entry)
                            }
                        }
                    }
                    HistoryViewMode.Grid -> {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 180.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            items(historyEntries) { entry ->
                                HistoryVideoGridCard(entry = entry)
                            }
                        }
                    }
                    HistoryViewMode.Compact -> {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            items(historyEntries) { entry ->
                                HistoryVideoCompactRow(entry = entry)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryVideoItemCard(entry: VideoHistoryEntry) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (entry.isCurrentVideo) MaterialTheme.colorScheme.surfaceContainerHigh
            else MaterialTheme.colorScheme.surfaceContainer
        ),
        border = BorderStroke(
            width = if (entry.isCurrentVideo) 1.2.dp else 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(
                    model = entry.thumbnailUrl,
                    contentDescription = "Miniature historique",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 112.dp, height = 64.dp)
                        .clip(RoundedCornerShape(14.dp))
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "ID: ${entry.videoId}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Skips: ${entry.skippedCount}",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = "Gain: ${formatDuration(entry.savedSeconds)}",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = formatClock(entry.lastTimestampMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (entry.categories.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    entry.categories.take(5).forEach { category ->
                        AssistChip(
                            onClick = {},
                            label = { Text(categoryLabel(category)) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryVideoGridCard(entry: VideoHistoryEntry) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (entry.isCurrentVideo) MaterialTheme.colorScheme.surfaceContainerHigh
            else MaterialTheme.colorScheme.surfaceContainer
        ),
        border = BorderStroke(
            width = if (entry.isCurrentVideo) 1.2.dp else 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .clip(RoundedCornerShape(14.dp))
            ) {
                AsyncImage(
                    model = entry.thumbnailUrl,
                    contentDescription = "Miniature historique",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
            }
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Skips: ${entry.skippedCount}  •  Gain: ${formatDuration(entry.savedSeconds)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = formatClock(entry.lastTimestampMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HistoryVideoCompactRow(entry: VideoHistoryEntry) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (entry.isCurrentVideo) MaterialTheme.colorScheme.surfaceContainerHigh
            else MaterialTheme.colorScheme.surfaceContainer
        ),
        border = BorderStroke(
            width = if (entry.isCurrentVideo) 1.2.dp else 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        ListItem(
            leadingContent = {
                AsyncImage(
                    model = entry.thumbnailUrl,
                    contentDescription = "Miniature historique",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 72.dp, height = 42.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            },
            headlineContent = {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            supportingContent = {
                Text(
                    text = "Skips: ${entry.skippedCount}  •  Gain: ${formatDuration(entry.savedSeconds)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            trailingContent = {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatClock(entry.lastTimestampMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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

private data class VideoHistoryEntry(
    val videoId: String,
    val title: String,
    val thumbnailUrl: String,
    val skippedCount: Int,
    val savedSeconds: Float,
    val lastTimestampMs: Long,
    val categories: List<String>,
    val isCurrentVideo: Boolean
)

private fun buildVideoHistoryEntries(
    skipStatsState: SkipStatsState,
    playbackState: PlaybackState
): List<VideoHistoryEntry> {
    val groupedByVideo = skipStatsState.history
        .filter { !it.videoId.isNullOrBlank() }
        .groupBy { it.videoId!!.trim() }

    val entries = groupedByVideo.map { (videoId, events) ->
        val lastActivity = events.maxOfOrNull { it.timestampMs } ?: 0L
        val saved = events.sumOf { it.savedSeconds.toDouble() }.toFloat()
        val categories = events.map { it.category }.distinct()
        val isCurrent = playbackState.videoId == videoId
        val resolvedTitle = if (isCurrent) {
            playbackState.videoTitle?.takeIf { it.isNotBlank() } ?: "Video actuelle"
        } else {
            "Video $videoId"
        }

        VideoHistoryEntry(
            videoId = videoId,
            title = resolvedTitle,
            thumbnailUrl = "https://img.youtube.com/vi/$videoId/mqdefault.jpg",
            skippedCount = events.size,
            savedSeconds = saved,
            lastTimestampMs = lastActivity,
            categories = categories,
            isCurrentVideo = isCurrent
        )
    }.toMutableList()

    val currentVideoId = playbackState.videoId
    if (!currentVideoId.isNullOrBlank() && entries.none { it.videoId == currentVideoId }) {
        entries += VideoHistoryEntry(
            videoId = currentVideoId,
            title = playbackState.videoTitle?.takeIf { it.isNotBlank() } ?: "Video actuelle",
            thumbnailUrl = "https://img.youtube.com/vi/$currentVideoId/mqdefault.jpg",
            skippedCount = 0,
            savedSeconds = 0f,
            lastTimestampMs = System.currentTimeMillis(),
            categories = emptyList(),
            isCurrentVideo = true
        )
    }

    return entries.sortedWith(
        compareByDescending<VideoHistoryEntry> { it.isCurrentVideo }
            .thenByDescending { it.lastTimestampMs }
    )
}

private fun segmentColor(category: String): Color = when (category.lowercase()) {
    "sponsor" -> Color(0xFFE53935)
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
