package com.swordfish.lemuroid.app.mobile.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.navigation.NavHostController
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.mobile.feature.main.MainNavMenu
import com.swordfish.lemuroid.app.shared.about.PlayRetroLogo
import com.swordfish.lemuroid.app.shared.icons.PlayRetroIcons
import com.swordfish.lemuroid.lib.library.GameSystem
import com.swordfish.lemuroid.lib.library.db.dao.SystemCount

private val TabFont = FontFamily(Font(R.font.audiowide))
// Pegasus Grid rotates the tab cut and the label by the same 70 degrees.
private const val TAB_ANGLE = 70f
private val TAB_SLANT = tan(Math.toRadians((90f - TAB_ANGLE).toDouble())).toFloat()
private val BAR_HEIGHT = 64.dp
private val SELECTED_LIFT = 12.dp
private val TAB_WIDTH = 82.dp
private val TAB_OVERLAP = BAR_HEIGHT * TAB_SLANT
private val TAB_FONT_SIZE = 11.sp
private val TAB_RED = Color(0xFFFF4135)
private val TAB_DIVIDER = Color(0xFFE6E6E6)
private val TAB_DIVIDER_WIDTH = 1.5.dp
private val CLASSIC_CHINESE_NAMES =
    mapOf(
        "nes" to "红白机",
        "snes" to "超任",
        "fbneo" to "街机",
    )

@Composable
fun HomeTopBar(
    viewModel: HomeViewModel,
    navController: NavHostController,
    onOpenSearch: () -> Unit,
) {
    val state by viewModel.getViewStates().collectAsState()
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
                .height(BAR_HEIGHT + SELECTED_LIFT)
                .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayRetroLogo(height = 22.dp)
        Spacer(modifier = Modifier.width(16.dp))
        SystemTabs(
            modifier = Modifier.weight(1f).fillMaxHeight().padding(end = 10.dp),
            systems = state.systems,
            selectedSystemId = state.selectedSystemId,
            onSelectSystem = viewModel::selectSystem,
        )
        IconButton(onClick = onOpenSearch) {
            Icon(PlayRetroIcons.Search, stringResource(R.string.title_search))
        }
        MainNavMenu(navController)
    }
}

@Composable
private fun SystemTabs(
    modifier: Modifier,
    systems: List<SystemCount>,
    selectedSystemId: String?,
    onSelectSystem: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val selectedIndex = systems.indexOfFirst { it.systemId == selectedSystemId }.coerceAtLeast(0)
    LaunchedEffect(selectedIndex, systems.size) {
        if (systems.isNotEmpty()) {
            listState.animateScrollToItem(selectedIndex)
        }
    }
    val lastSelected = systems.lastOrNull()?.systemId == selectedSystemId
    val endPad = (if (lastSelected) BAR_HEIGHT + SELECTED_LIFT else BAR_HEIGHT) * TAB_SLANT
    val edgeMask = MaterialTheme.colorScheme.background
    Box(modifier = modifier) {
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxHeight(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.Start,
            contentPadding = PaddingValues(start = TAB_DIVIDER_WIDTH, end = endPad),
        ) {
            itemsIndexed(systems, key = { _, system -> system.systemId }) { _, system ->
                val title =
                    runCatching { stringResource(GameSystem.findById(system.systemId).shortTitleResId) }
                        .getOrDefault(system.systemId)
                        .uppercase()
                val selected = system.systemId == selectedSystemId
                val tabHeight = if (selected) BAR_HEIGHT + SELECTED_LIFT else BAR_HEIGHT
                val overlap = tabHeight * TAB_SLANT
                SlantedSystemTab(
                    modifier =
                        Modifier
                            .zIndex(if (selected) 1f else 0f)
                            .tabSlot(TAB_WIDTH - overlap, TAB_WIDTH, tabHeight),
                    title = title,
                    chineseName = CLASSIC_CHINESE_NAMES[system.systemId],
                    selected = selected,
                    onClick = { onSelectSystem(system.systemId) },
                )
            }
        }
        SlantedEdgeMask(
            modifier = Modifier.align(Alignment.CenterStart),
            left = true,
            color = edgeMask,
        )
        SlantedEdgeMask(
            modifier = Modifier.align(Alignment.CenterEnd),
            left = false,
            color = edgeMask,
        )
    }
}

@Composable
private fun SlantedEdgeMask(
    modifier: Modifier,
    left: Boolean,
    color: Color,
) {
    val maskWidth = (BAR_HEIGHT + SELECTED_LIFT) * TAB_SLANT
    Canvas(modifier = modifier.width(maskWidth).fillMaxHeight()) {
        val path =
            Path().apply {
                if (left) {
                    moveTo(0f, 0f)
                    lineTo(size.width, 0f)
                    lineTo(0f, size.height)
                } else {
                    moveTo(size.width, 0f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                }
                close()
            }
        drawPath(path, color)
    }
}

@Composable
private fun SlantedSystemTab(
    modifier: Modifier,
    title: String,
    chineseName: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tabHeight = if (selected) BAR_HEIGHT + SELECTED_LIFT else BAR_HEIGHT
    val slant = tabHeight * TAB_SLANT
    val density = LocalDensity.current
    val slantPx = with(density) { slant.toPx() }
    Box(
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val cut = size.height * TAB_SLANT
            val path =
                Path().apply {
                    moveTo(cut, 0f)
                    lineTo(size.width, 0f)
                    lineTo(size.width - cut, size.height)
                    lineTo(0f, size.height)
                    close()
                }
            drawPath(path, TAB_RED)
            val stroke = TAB_DIVIDER_WIDTH.toPx()
            drawLine(TAB_DIVIDER, Offset(cut, 0f), Offset(0f, size.height), stroke)
            drawLine(TAB_DIVIDER, Offset(size.width, 0f), Offset(size.width - cut, size.height), stroke)
        }
        Box(
            modifier = Modifier.matchParentSize().clip(SlantedTabShape(slantPx)),
        ) {
            if (chineseName != null) {
                PairedTabLabels(
                    english = title,
                    chinese = chineseName,
                    tabHeight = tabHeight,
                    slant = slant,
                )
            } else {
                Text(
                    text = title,
                    modifier = Modifier.align(Alignment.Center).rotate(-TAB_ANGLE),
                    color = Color.White,
                    fontFamily = TabFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = TAB_FONT_SIZE,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun BoxScope.PairedTabLabels(
    english: String,
    chinese: String,
    tabHeight: Dp,
    slant: Dp,
) {
    val density = LocalDensity.current
    var chineseLayout by remember(chinese) { mutableStateOf<TextLayoutResult?>(null) }
    var englishLayout by remember(english) { mutableStateOf<TextLayoutResult?>(null) }
    val chineseOffset =
        remember(chineseLayout, tabHeight, slant, density) {
            cornerOffset(chineseLayout, density, tabHeight, slant)
        }
    val englishOffset =
        remember(chineseLayout, englishLayout, chineseOffset, tabHeight, density) {
            overlayOffset(chineseLayout, englishLayout, chineseOffset, density, tabHeight)
        }
    Text(
        text = english,
        modifier =
            Modifier
                .align(Alignment.BottomEnd)
                .offset { englishOffset }
                .rotate(-TAB_ANGLE),
        color = Color.White.copy(alpha = 0.42f),
        fontFamily = TabFont,
        fontWeight = FontWeight.Bold,
        fontSize = TAB_FONT_SIZE,
        maxLines = 1,
        onTextLayout = { englishLayout = it },
    )
    Text(
        text = chinese,
        modifier =
            Modifier
                .align(Alignment.BottomEnd)
                .offset { chineseOffset }
                .rotate(-TAB_ANGLE),
        color = Color.White,
        fontWeight = FontWeight.Bold,
        fontSize = TAB_FONT_SIZE,
        maxLines = 1,
        onTextLayout = { chineseLayout = it },
    )
}

private fun cornerOffset(
    layout: TextLayoutResult?,
    density: Density,
    tabHeight: Dp,
    slant: Dp,
): IntOffset {
    if (layout == null) return IntOffset.Zero
    val tw = layout.size.width.toFloat()
    val th = layout.size.height.toFloat()
    val visual = rotatedSize(tw, th)
    return with(density) {
        val margin = 3.dp.toPx()
        val visualRight = TAB_WIDTH.toPx() - slant.toPx() - margin
        val visualBottom = tabHeight.toPx() - margin
        val left = visualRight - visual.first / 2f - tw / 2f
        val top = visualBottom - visual.second / 2f - th / 2f
        bottomEndOffset(left, top, tw, th, tabHeight)
    }
}

private fun overlayOffset(
    chinese: TextLayoutResult?,
    english: TextLayoutResult?,
    chineseOffset: IntOffset,
    density: Density,
    tabHeight: Dp,
): IntOffset {
    if (chinese == null || english == null) return IntOffset.Zero
    val chineseWidth = chinese.size.width.toFloat()
    val chineseHeight = chinese.size.height.toFloat()
    val englishWidth = english.size.width.toFloat()
    val englishHeight = english.size.height.toFloat()
    return with(density) {
        val chineseLeft = TAB_WIDTH.toPx() - chineseWidth + chineseOffset.x
        val chineseTop = tabHeight.toPx() - chineseHeight + chineseOffset.y
        val shiftX = (-6).dp.toPx()
        val shiftY = (-8).dp.toPx()
        val left = chineseLeft + chineseWidth / 2f + shiftX - englishWidth / 2f
        val top = chineseTop + chineseHeight / 2f + shiftY - englishHeight / 2f
        bottomEndOffset(left, top, englishWidth, englishHeight, tabHeight)
    }
}

private fun Density.bottomEndOffset(
    left: Float,
    top: Float,
    textWidth: Float,
    textHeight: Float,
    tabHeight: Dp,
): IntOffset {
    val baseLeft = TAB_WIDTH.toPx() - textWidth
    val baseTop = tabHeight.toPx() - textHeight
    return IntOffset((left - baseLeft).roundToInt(), (top - baseTop).roundToInt())
}

private fun rotatedSize(
    width: Float,
    height: Float,
): Pair<Float, Float> {
    val radians = Math.toRadians(TAB_ANGLE.toDouble())
    val cosine = abs(cos(radians)).toFloat()
    val sine = abs(sin(radians)).toFloat()
    return (width * cosine + height * sine) to (width * sine + height * cosine)
}

private fun Modifier.tabSlot(
    slotWidth: Dp,
    tabWidth: Dp,
    tabHeight: Dp,
): Modifier =
    layout { measurable, _ ->
        val tabPx = tabWidth.roundToPx()
        val slotPx = slotWidth.roundToPx()
        val heightPx = tabHeight.roundToPx()
        val placeable = measurable.measure(Constraints.fixed(tabPx, heightPx))
        layout(slotPx, heightPx) {
            placeable.place(0, 0)
        }
    }

private class SlantedTabShape(private val slantPx: Float) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val path =
            Path().apply {
                moveTo(slantPx, 0f)
                lineTo(size.width, 0f)
                lineTo(size.width - slantPx, size.height)
                lineTo(0f, size.height)
                close()
            }
        return Outline.Generic(path)
    }
}
