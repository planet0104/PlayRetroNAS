package com.swordfish.lemuroid.app.mobile.shared.compose.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swordfish.lemuroid.app.shared.covers.CoverAspectRatio
import com.swordfish.lemuroid.app.utils.games.GameCardSubtitle
import com.swordfish.lemuroid.lib.library.db.entity.Game

/**
 * Game card of a grid: only the cover, with the game name drawn over the bottom of the cover.
 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
fun LemuroidGameGridCard(
    modifier: Modifier = Modifier,
    game: Game,
    cellRatio: Float,
    subtitle: GameCardSubtitle = GameCardSubtitle.SYSTEM,
    titleSize: TextUnit = 14.sp,
    title: String = game.displayName(),
    onClick: () -> Unit = { },
    onLongClick: () -> Unit = { },
) {
    ElevatedCard(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Box(modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
            LemuroidGameImage(game = game, fixedRatio = CoverAspectRatio.GRID_CARD, crop = true)
            CoverTitle(
                title = title,
                fontSize = titleSize,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun CoverTitle(
    title: String,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    val stroke = Stroke(width = 5f, join = StrokeJoin.Round)
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(
            text = title,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = fontSize,
            lineHeight = fontSize * 1.15f,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall.copy(drawStyle = stroke),
        )
        Text(
            text = title,
            color = Color.Black,
            fontWeight = FontWeight.Bold,
            fontSize = fontSize,
            lineHeight = fontSize * 1.15f,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
