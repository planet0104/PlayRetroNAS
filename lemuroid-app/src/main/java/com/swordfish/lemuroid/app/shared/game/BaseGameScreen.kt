package com.swordfish.lemuroid.app.shared.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.game.viewmodel.GameViewModelRetroGameView
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
fun BaseGameScreen(
    viewModel: BaseGameScreenViewModel,
    gameScreen: @Composable (BaseGameScreenViewModel) -> Unit,
) {
    val gameState =
        viewModel.getGameState()
            .collectAsState(GameViewModelRetroGameView.GameState.Uninitialized)
            .value

    val isGameReady =
        gameState is GameViewModelRetroGameView.GameState.Loaded ||
            gameState is GameViewModelRetroGameView.GameState.Ready

    if (isGameReady) {
        gameScreen(viewModel)
    } else {
        val loading = gameState as? GameViewModelRetroGameView.GameState.Loading
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.wrapContentSize().padding(horizontal = 32.dp).widthIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (loading != null && loading.bytesTotal > 0L) {
                    GameDownloadProgress(loading)
                } else {
                    CircularProgressIndicator()
                }

                val message = loading?.message
                AnimatedVisibility(message != null) {
                    Text(text = message!!, color = MaterialTheme.colorScheme.onBackground)
                }
            }
        }
    }
}

@Composable
private fun GameDownloadProgress(loading: GameViewModelRetroGameView.GameState.Loading) {
    val fraction = (loading.bytesDone.toFloat() / loading.bytesTotal.toFloat()).coerceIn(0f, 1f)
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(loading.startedAtMs, loading.bytesTotal) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(500)
        }
    }

    LinearProgressIndicator(
        progress = { fraction },
        modifier = Modifier.fillMaxWidth().height(8.dp),
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        strokeCap = StrokeCap.Round,
    )
    Text(
        text = "${(fraction * 100).roundToInt()}%",
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.titleMedium,
    )
    Text(
        text = "${formatBytes(loading.bytesDone)} / ${formatBytes(loading.bytesTotal)}",
        color = MaterialTheme.colorScheme.onBackground,
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        text = remainingText(loading, nowMs),
        color = MaterialTheme.colorScheme.onBackground,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun remainingText(
    loading: GameViewModelRetroGameView.GameState.Loading,
    nowMs: Long,
): String {
    val elapsedMs = (nowMs - loading.startedAtMs).coerceAtLeast(0L)
    val remainingBytes = (loading.bytesTotal - loading.bytesDone).coerceAtLeast(0L)
    if (remainingBytes == 0L) {
        return stringResource(R.string.game_loading_eta_finishing)
    }
    if (elapsedMs < 1000L || loading.bytesDone <= 0L) {
        return stringResource(R.string.game_loading_eta_calculating)
    }
    val bytesPerMs = loading.bytesDone.toDouble() / elapsedMs.toDouble()
    if (bytesPerMs <= 0.0) {
        return stringResource(R.string.game_loading_eta_calculating)
    }
    val remainingSec = (remainingBytes / bytesPerMs / 1000.0).roundToInt().coerceAtLeast(1)
    return if (remainingSec < 60) {
        stringResource(R.string.game_loading_eta_seconds, remainingSec)
    } else {
        stringResource(R.string.game_loading_eta_minutes, remainingSec / 60, remainingSec % 60)
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return "%.1f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}
