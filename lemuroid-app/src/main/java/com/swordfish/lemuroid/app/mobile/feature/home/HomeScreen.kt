package com.swordfish.lemuroid.app.mobile.feature.home

import android.Manifest
import android.os.Build
import android.view.KeyEvent
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import androidx.lifecycle.Lifecycle
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidGameGridCard
import com.swordfish.lemuroid.app.mobile.shared.compose.ui.LemuroidGameImage
import com.swordfish.lemuroid.app.shared.covers.CoverAspectRatio
import com.swordfish.lemuroid.app.shared.covers.GamePreviewDetails
import com.swordfish.lemuroid.app.shared.covers.GamePreviewDetailsLoader
import com.swordfish.lemuroid.app.shared.covers.GamePreviewVideo
import com.swordfish.lemuroid.app.shared.library.EmptyLibraryLoading
import com.swordfish.lemuroid.app.shared.library.LibraryLoadingProgress
import com.swordfish.lemuroid.app.shared.library.PendingOperationsMonitor
import com.swordfish.lemuroid.app.utils.android.ComposableLifecycle
import com.swordfish.lemuroid.common.displayDetailsSettingsScreen
import com.swordfish.lemuroid.lib.library.db.entity.Game
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

private const val LANDSCAPE_COLUMNS = 5
private const val LANDSCAPE_ROWS = 3
private val GRID_GAP = 4.dp
private val GRID_PAD = 4.dp
private val MIN_PREVIEW_WIDTH = 280.dp

@Composable
fun HomeScreen(
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel,
    onGameClick: (Game) -> Unit,
    onGameLongClick: (Game) -> Unit,
) {
    val context = LocalContext.current
    val applicationContext = context.applicationContext

    ComposableLifecycle { _, event ->
        when (event) {
            Lifecycle.Event.ON_RESUME -> viewModel.updatePermissions(applicationContext)
            else -> { }
        }
    }

    val permissionsLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted: Boolean ->
            if (!isGranted) {
                context.displayDetailsSettingsScreen()
            }
        }

    val state = viewModel.getViewStates().collectAsState()
    val scanProgressFlow = remember { PendingOperationsMonitor(applicationContext).directoryScanProgress() }
    var scanProgress by remember { mutableStateOf<LibraryLoadingProgress?>(null) }
    var loadingEmptyLibrary by remember { mutableStateOf(EmptyLibraryLoading.isLoading()) }
    LaunchedEffect(Unit) {
        combine(scanProgressFlow, viewModel.getViewStates()) { progress, uiState ->
            progress to EmptyLibraryLoading.update(uiState.showNoGamesCard, progress)
        }.collect { (progress, loading) ->
            scanProgress = progress
            loadingEmptyLibrary = loading
        }
    }

    HomeLibrary(
        modifier = modifier,
        state = state.value,
        libraryLoadingProgress = scanProgress.takeIf { loadingEmptyLibrary },
        onAdjacentSystem = viewModel::selectAdjacentSystem,
        onGameClick = onGameClick,
        onGameLongClick = onGameLongClick,
        onEnableNotificationsClicked = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permissionsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        onEnableMicrophoneClicked = { permissionsLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        onSetDirectoryClicked = { viewModel.changeLocalStorageFolder(context) },
    )
}

@Composable
private fun HomeLibrary(
    modifier: Modifier,
    state: HomeViewModel.UIState,
    libraryLoadingProgress: LibraryLoadingProgress?,
    onAdjacentSystem: (Int) -> Unit,
    onGameClick: (Game) -> Unit,
    onGameLongClick: (Game) -> Unit,
    onEnableNotificationsClicked: () -> Unit,
    onEnableMicrophoneClicked: () -> Unit,
    onSetDirectoryClicked: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    var selectedGameId by remember { mutableStateOf<Int?>(null) }
    val selectedGame = state.games.firstOrNull { it.id == selectedGameId } ?: state.games.firstOrNull()
    val configuration = LocalConfiguration.current
    val gridColumns = if (configuration.screenWidthDp > configuration.screenHeightDp) LANDSCAPE_COLUMNS else 3

    fun moveSelection(delta: Int): Boolean {
        if (state.games.isEmpty()) return false
        val index = state.games.indexOfFirst { it.id == (selectedGameId ?: selectedGame?.id) }.coerceAtLeast(0)
        val next = (index + delta).coerceIn(0, state.games.lastIndex)
        selectedGameId = state.games[next].id
        return true
    }

    LaunchedEffect(state.selectedSystemId, state.games) {
        if (state.games.none { it.id == selectedGameId }) {
            selectedGameId = state.games.firstOrNull()?.id
        }
    }
    LaunchedEffect(state.loaded) {
        if (state.loaded) focusRequester.requestFocus()
    }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_BUTTON_L1,
                        KeyEvent.KEYCODE_BUTTON_L2,
                        KeyEvent.KEYCODE_PAGE_UP,
                        -> {
                            onAdjacentSystem(-1)
                            true
                        }
                        KeyEvent.KEYCODE_BUTTON_R1,
                        KeyEvent.KEYCODE_BUTTON_R2,
                        KeyEvent.KEYCODE_PAGE_DOWN,
                        -> {
                            onAdjacentSystem(1)
                            true
                        }
                        KeyEvent.KEYCODE_BUTTON_A,
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        -> {
                            selectedGame?.let(onGameClick)
                            selectedGame != null
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> moveSelection(-1)
                        KeyEvent.KEYCODE_DPAD_RIGHT -> moveSelection(1)
                        KeyEvent.KEYCODE_DPAD_UP -> moveSelection(-gridColumns)
                        KeyEvent.KEYCODE_DPAD_DOWN -> moveSelection(gridColumns)
                        else -> false
                    }
                },
    ) {
        if (state.showNoNotificationPermissionCard) {
            HomeNotification(
                titleId = R.string.home_notification_title,
                messageId = R.string.home_notification_message,
                actionId = R.string.home_notification_action,
                onAction = onEnableNotificationsClicked,
            )
        }
        if (libraryLoadingProgress != null) {
            HomeLibraryLoading(libraryLoadingProgress)
            return@Column
        }
        if (state.showNoGamesCard) {
            EmptyLibraryCard(enabled = !state.indexInProgress, onSetDirectory = onSetDirectoryClicked)
            return@Column
        }
        if (state.showNoMicrophonePermissionCard) {
            HomeNotification(
                titleId = R.string.home_microphone_title,
                messageId = R.string.home_microphone_message,
                actionId = R.string.home_microphone_action,
                onAction = onEnableMicrophoneClicked,
            )
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val landscape = maxWidth > maxHeight
            val previewHeight = maxHeight * 0.48f
            if (landscape) {
                val cardHeight =
                    (maxHeight - GRID_PAD * 2 - GRID_GAP * (LANDSCAPE_ROWS - 1)) / LANDSCAPE_ROWS
                val cardWidth = cardHeight * CoverAspectRatio.GRID_CARD
                val wantedGrid =
                    GRID_PAD * 2 + cardWidth * LANDSCAPE_COLUMNS + GRID_GAP * (LANDSCAPE_COLUMNS - 1)
                val gridWidth = minOf(wantedGrid, maxWidth - MIN_PREVIEW_WIDTH)
                val previewWidth = maxWidth - gridWidth
                Row(modifier = Modifier.fillMaxSize()) {
                    GamePreviewPane(
                        modifier =
                            Modifier
                                .width(previewWidth)
                                .fillMaxHeight()
                                .padding(8.dp),
                        game = selectedGame,
                        onPlay = { selectedGame?.let(onGameClick) },
                    )
                    GameCoverGrid(
                        modifier = Modifier.width(gridWidth).fillMaxHeight(),
                        games = state.games,
                        selectedGameId = selectedGame?.id,
                        columns = LANDSCAPE_COLUMNS,
                        gap = GRID_GAP,
                        contentPad = GRID_PAD,
                        titleSize = 11.sp,
                        onSelect = { selectedGameId = it.id },
                        onPlay = onGameClick,
                        onLongClick = onGameLongClick,
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    GamePreviewPane(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(previewHeight)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        game = selectedGame,
                        onPlay = { selectedGame?.let(onGameClick) },
                    )
                    GameCoverGrid(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        games = state.games,
                        selectedGameId = selectedGame?.id,
                        columns = 3,
                        onSelect = { selectedGameId = it.id },
                        onPlay = onGameClick,
                        onLongClick = onGameLongClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun GameCoverGrid(
    modifier: Modifier,
    games: List<Game>,
    selectedGameId: Int?,
    columns: Int,
    gap: Dp = 10.dp,
    contentPad: Dp = 12.dp,
    titleSize: TextUnit = 14.sp,
    onSelect: (Game) -> Unit,
    onPlay: (Game) -> Unit,
    onLongClick: (Game) -> Unit,
) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(games.firstOrNull()?.systemId) {
        gridState.scrollToItem(0)
    }
    LaunchedEffect(selectedGameId, games) {
        val index = games.indexOfFirst { it.id == selectedGameId }
        if (index >= 0) gridState.animateScrollToItem(index)
    }
    val cellRatio =
        remember(games) {
            games.map { CoverAspectRatio.forGameSystem(it) }.distinct().singleOrNull() ?: 1f
        }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = gridState,
        modifier = modifier,
        contentPadding = PaddingValues(contentPad),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        items(games, key = { it.id }) { game ->
            val selected = game.id == selectedGameId
            LemuroidGameGridCard(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (selected) {
                                Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                            } else {
                                Modifier
                            },
                        ),
                game = game,
                cellRatio = cellRatio,
                titleSize = titleSize,
                onClick = {
                    if (selected) onPlay(game) else onSelect(game)
                },
                onLongClick = { onLongClick(game) },
            )
        }
    }
}

@Composable
private fun GamePreviewPane(
    modifier: Modifier,
    game: Game?,
    onPlay: () -> Unit,
) {
    val context = LocalContext.current
    var videoFile by remember(game?.id) { mutableStateOf<File?>(null) }
    var loading by remember(game?.id) { mutableStateOf(game != null) }
    var videoReady by remember(game?.id) { mutableStateOf(false) }
    var progress by remember(game?.id) { mutableStateOf(0f) }
    var details by remember(game?.id) { mutableStateOf(GamePreviewDetails()) }
    var logoFailed by remember(game?.id) { mutableStateOf(false) }

    LaunchedEffect(game?.id) {
        videoFile = null
        videoReady = false
        progress = 0f
        details = GamePreviewDetails()
        logoFailed = false
        loading = game != null
        if (game == null) return@LaunchedEffect
        details = GamePreviewDetailsLoader.load(context.applicationContext, game)
        delay(250)
        videoFile =
            GamePreviewVideo.localFile(context.applicationContext, game) { value ->
                withContext(Dispatchers.Main.immediate) { progress = value }
            }
        loading = false
    }

    val showLoading = game != null && (loading || (videoFile != null && !videoReady))
    val logoUri = details.logoUri

    Column(
        modifier =
            modifier.then(
                if (game != null) Modifier.clickable(onClick = onPlay) else Modifier,
            ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (game == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.home_preview_empty))
            }
            return@Column
        }
        if (logoUri != null && !logoFailed) {
            AsyncImage(
                model = logoUri,
                contentDescription = game.displayName(),
                modifier = Modifier.fillMaxWidth().heightIn(max = 72.dp),
                contentScale = ContentScale.Fit,
                onError = { logoFailed = true },
            )
        } else {
            Text(
                text = game.displayName(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        details.subtitle?.let { subtitle ->
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        details.description?.let { description ->
            Text(
                text = description,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val file = videoFile
            when {
                file != null ->
                    PreviewVideo(
                        file = file,
                        onReady = { videoReady = true },
                        onFailed = {
                            videoFile = null
                            videoReady = false
                        },
                    )
                !loading ->
                    LemuroidGameImage(
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        game = game,
                        fixedRatio = CoverAspectRatio.forGame(game),
                    )
            }
            if (showLoading) {
                PreviewLoading(game.displayName(), progress)
            }
            Box(modifier = Modifier.fillMaxSize().clickable(onClick = onPlay))
        }
    }
}

@Composable
private fun PreviewLoading(
    gameName: String,
    progress: Float,
) {
    val percent = (progress.coerceIn(0f, 1f) * 100f).roundToInt()
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = gameName,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(8.dp),
        )
        Text(
            text = stringResource(R.string.home_preview_loading_percent, percent),
            modifier = Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun PreviewVideo(
    file: File,
    onReady: () -> Unit,
    onFailed: () -> Unit,
) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context -> VideoView(context) },
        update = { view ->
            view.setOnPreparedListener { player ->
                player.isLooping = true
                player.setVolume(0f, 0f)
                view.start()
                onReady()
            }
            view.setOnErrorListener { _, _, _ ->
                onFailed()
                true
            }
            val path = file.absolutePath
            if (view.tag != path) {
                view.tag = path
                view.setVideoPath(path)
                view.start()
            }
        },
    )
}
