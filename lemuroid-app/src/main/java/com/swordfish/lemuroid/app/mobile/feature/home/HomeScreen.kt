package com.swordfish.lemuroid.app.mobile.feature.home

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import android.widget.VideoView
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
import androidx.compose.runtime.withFrameNanos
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
    onSetDirectoryClicked: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    var selectedGameId by rememberSaveable { mutableStateOf<Int?>(null) }
    var openedGroupKey by rememberSaveable(state.selectedSystemId) { mutableStateOf<String?>(null) }
    val groups = state.groups
    val openedGroup = groups.firstOrNull { it.key == openedGroupKey && it.versions.size > 1 }
    val visibleGames = remember(groups, openedGroup) {
        openedGroup?.versions ?: groups.map { it.defaultGame }
    }
    val groupByGame = remember(groups) {
        groups.associateBy { it.defaultGame.id }
    }
    val selectedGame = visibleGames.firstOrNull { it.id == selectedGameId } ?: visibleGames.firstOrNull()
    val configuration = LocalConfiguration.current
    val gridColumns = if (configuration.screenWidthDp > configuration.screenHeightDp) LANDSCAPE_COLUMNS else 3
    val mainGridState = rememberLazyGridState()
    val cardCenters = remember { mutableMapOf<Int, Offset>() }
    var expansionCenter by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(state.selectedSystemId) {
        mainGridState.scrollToItem(0)
    }

    fun activate(game: Game) {
        if (openedGroup == null) {
            val group = groupByGame[game.id]
            if (group != null && group.versions.size > 1) {
                expansionCenter = cardCenters[game.id]
                openedGroupKey = group.key
                selectedGameId = group.defaultGame.id
                focusRequester.requestFocus()
                return
            }
        }
        onGameClick(game)
    }

    fun closeGroup() {
        val group = openedGroup ?: return
        selectedGameId = group.defaultGame.id
        openedGroupKey = null
        focusRequester.requestFocus()
    }

    BackHandler(enabled = openedGroup != null) { closeGroup() }
    LaunchedEffect(openedGroup?.key) {
        if (openedGroup != null) focusRequester.requestFocus()
    }

    fun moveSelection(delta: Int): Boolean {
        if (visibleGames.isEmpty()) return false
        val index = visibleGames.indexOfFirst { it.id == selectedGame?.id }.coerceAtLeast(0)
        val next = (index + delta).coerceIn(0, visibleGames.lastIndex)
        selectedGameId = visibleGames[next].id
        return true
    }

    LaunchedEffect(state.selectedSystemId, visibleGames) {
        if (visibleGames.none { it.id == selectedGameId }) {
            val group = groups.firstOrNull { g -> g.versions.any { it.id == selectedGameId } }
            selectedGameId =
                if (openedGroup == null && group != null) group.defaultGame.id else visibleGames.firstOrNull()?.id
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
                        KeyEvent.KEYCODE_NUMPAD_ENTER,
                        -> {
                            if (event.nativeKeyEvent.repeatCount == 0) selectedGame?.let { activate(it) }
                            selectedGame != null
                        }
                        KeyEvent.KEYCODE_BUTTON_B -> {
                            if (openedGroup != null) {
                                closeGroup()
                                true
                            } else {
                                false
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> moveSelection(-1)
                        KeyEvent.KEYCODE_DPAD_RIGHT -> moveSelection(1)
                        KeyEvent.KEYCODE_DPAD_UP -> moveSelection(-gridColumns)
                        KeyEvent.KEYCODE_DPAD_DOWN -> moveSelection(gridColumns)
                        else -> false
                    }
                },
    ) {
        if (libraryLoadingProgress != null) {
            HomeLibraryLoading(libraryLoadingProgress)
            return@Column
        }
        if (state.showNoGamesCard) {
            EmptyLibraryCard(enabled = !state.indexInProgress, onSetDirectory = onSetDirectoryClicked)
            return@Column
        }

        val versionCounts = remember(groups) { groups.associate { it.defaultGame.id to it.versions.size } }
        val gridContent: @Composable (Modifier, Boolean) -> Unit = { gridModifier, landscape ->
            val container = remember { arrayOfNulls<LayoutCoordinates>(1) }
            Box(
                modifier = gridModifier.onGloballyPositioned { container[0] = it },
            ) {
                key(openedGroup?.key) {
                    val expandedGridState = rememberLazyGridState()
                    val animation = remember { Animatable(if (openedGroup != null) 0f else 1f) }
                    LaunchedEffect(Unit) {
                        if (openedGroup != null) animation.animateTo(1f, tween(220))
                    }
                    Column(
                        modifier =
                            Modifier.fillMaxSize().graphicsLayer {
                                val value = animation.value
                                alpha = 0.3f + 0.7f * value
                                scaleX = 0.85f + 0.15f * value
                                scaleY = 0.85f + 0.15f * value
                                val origin = container[0]?.takeIf { it.isAttached }?.positionInRoot()
                                val center = expansionCenter
                                if (origin != null && center != null && size.width > 0f && size.height > 0f) {
                                    transformOrigin =
                                        TransformOrigin(
                                            ((center.x - origin.x) / size.width).coerceIn(0f, 1f),
                                            ((center.y - origin.y) / size.height).coerceIn(0f, 1f),
                                        )
                                }
                            },
                    ) {
                        GameCoverGrid(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            games = visibleGames,
                            gridState = if (openedGroup != null) expandedGridState else mainGridState,
                            selectedGameId = selectedGame?.id,
                            columns = if (landscape) LANDSCAPE_COLUMNS else 3,
                            gap = if (landscape) GRID_GAP else 10.dp,
                            contentPad = if (landscape) GRID_PAD else 12.dp,
                            titleSize = if (landscape) 11.sp else 14.sp,
                            versionCounts = if (openedGroup == null) versionCounts else emptyMap(),
                            onCardPositioned = { id, center -> cardCenters[id] = center },
                            onSelect = { selectedGameId = it.id },
                            onPlay = { activate(it) },
                            onLongClick = onGameLongClick,
                        )
                    }
                }
            }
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
                        onPlay = { selectedGame?.let { activate(it) } },
                        fallbackGame = openedGroup?.defaultGame,
                        onBack = if (openedGroup != null) ({ closeGroup() }) else null,
                    )
                    gridContent(Modifier.width(gridWidth).fillMaxHeight(), true)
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
                        onPlay = { selectedGame?.let { activate(it) } },
                        fallbackGame = openedGroup?.defaultGame,
                        onBack = if (openedGroup != null) ({ closeGroup() }) else null,
                    )
                    gridContent(Modifier.weight(1f).fillMaxWidth(), false)
                }
            }
        }
    }
}

@Composable
private fun GameCoverGrid(
    modifier: Modifier,
    games: List<Game>,
    gridState: LazyGridState,
    selectedGameId: Int?,
    columns: Int,
    gap: Dp = 10.dp,
    contentPad: Dp = 12.dp,
    titleSize: TextUnit = 14.sp,
    versionCounts: Map<Int, Int> = emptyMap(),
    onCardPositioned: (Int, Offset) -> Unit = { _, _ -> },
    onSelect: (Game) -> Unit,
    onPlay: (Game) -> Unit,
    onLongClick: (Game) -> Unit,
) {
    LaunchedEffect(selectedGameId, games) {
        val index = games.indexOfFirst { it.id == selectedGameId }
        if (index >= 0) {
            withFrameNanos { }
            val layout = gridState.layoutInfo
            val visible = layout.visibleItemsInfo.firstOrNull { it.index == index }
            val fullyVisible =
                visible != null &&
                    visible.offset.y >= layout.viewportStartOffset &&
                    visible.offset.y + visible.size.height <= layout.viewportEndOffset
            if (!fullyVisible) gridState.animateScrollToItem(index)
        }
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
            val count = versionCounts[game.id] ?: 1
            Box(
                modifier =
                    Modifier.fillMaxWidth().onGloballyPositioned {
                        onCardPositioned(
                            game.id,
                            it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f),
                        )
                    },
            ) {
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
                    title = game.homeName(),
                    onClick = {
                        if (selected) onPlay(game) else onSelect(game)
                    },
                    onLongClick = { onLongClick(game) },
                )
                if (count > 1) {
                    Text(
                        text = stringResource(R.string.home_versions_count, count),
                        modifier =
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun GamePreviewPane(
    modifier: Modifier,
    game: Game?,
    onPlay: () -> Unit,
    fallbackGame: Game? = null,
    onBack: (() -> Unit)? = null,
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
        val cachedVideo = GamePreviewVideo.cachedFile(context.applicationContext, game)
        if (cachedVideo != null) {
            videoFile = cachedVideo
            progress = 1f
            loading = false
        }
        details = GamePreviewDetailsLoader.load(context.applicationContext, game)
        if (fallbackGame != null && fallbackGame.id != game.id && details.description.isNullOrBlank()) {
            val fallbackDetails = GamePreviewDetailsLoader.load(context.applicationContext, fallbackGame)
            details = details.copy(description = fallbackDetails.description)
        }
        if (cachedVideo == null) {
            // Let the visible cards start their covers before the preview video takes the network.
            delay(1200)
            videoFile =
                GamePreviewVideo.localFile(context.applicationContext, game) { value ->
                    withContext(Dispatchers.Main.immediate) { progress = value }
                }
            if (videoFile == null && fallbackGame != null && fallbackGame.id != game.id) {
                videoFile =
                    GamePreviewVideo.localFile(context.applicationContext, fallbackGame) { value ->
                        withContext(Dispatchers.Main.immediate) { progress = value }
                    }
            }
            loading = false
        }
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
        if (onBack != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "‹  " + stringResource(R.string.home_versions_back),
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onBack() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = game.homeName(),
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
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
                text = game.homeName(),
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
                PreviewLoading(game.homeName(), progress)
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
                player.setVolume(1f, 1f)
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
