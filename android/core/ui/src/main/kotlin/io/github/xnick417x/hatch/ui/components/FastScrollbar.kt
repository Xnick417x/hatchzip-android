package io.github.xnick417x.hatch.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Slim, translucent draggable fast-scroll bar for LazyColumn lists.
@Composable
fun LazyListFastScrollbar(
    state: LazyListState,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val metrics by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            val total = info.totalItemsCount
            val avgSize = if (visible.isNotEmpty()) {
                visible.sumOf { it.size }.toFloat() / visible.size.toFloat()
            } else {
                1f
            }.coerceAtLeast(1f)
            val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
            val totalHeight = total * avgSize
            val maxScroll = max(totalHeight - viewport, 1f)
            val currentScroll = state.firstVisibleItemIndex * avgSize + state.firstVisibleItemScrollOffset
            ScrollMetrics(
                totalItems = total,
                visibleItems = visible.size,
                fraction = (currentScroll / maxScroll).coerceIn(0f, 1f),
                avgItemSizePx = avgSize,
                viewportPx = viewport.toFloat(),
                scrolling = state.isScrollInProgress,
            )
        }
    }
    FastScrollbarOverlay(
        metrics = metrics,
        onDragFraction = { frac ->
            val maxScroll = max(metrics.totalItems * metrics.avgItemSizePx - metrics.viewportPx, 0f)
            val targetPx = frac * maxScroll
            val targetIdx = (targetPx / metrics.avgItemSizePx).toInt().coerceIn(0, (metrics.totalItems - 1).coerceAtLeast(0))
            val targetOffset = (targetPx - targetIdx * metrics.avgItemSizePx).roundToInt().coerceAtLeast(0)
            scope.launch { state.scrollToItem(targetIdx, targetOffset) }
        },
        modifier = modifier,
    )
}

// Slim, translucent draggable fast-scroll bar for LazyVerticalGrid views.
@Composable
fun LazyGridFastScrollbar(
    state: LazyGridState,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val metrics by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            val total = info.totalItemsCount
            val columns = visible.maxOfOrNull { it.column + 1 }?.coerceAtLeast(1) ?: 1
            val totalRows = ((total + columns - 1) / columns).coerceAtLeast(1)
            val avgRowHeight = if (visible.isNotEmpty()) {
                visible.sumOf { it.size.height }.toFloat() / visible.size.toFloat()
            } else {
                1f
            }.coerceAtLeast(1f)
            val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
            val maxScroll = max(totalRows * avgRowHeight - viewport, 1f)
            val currentRow = state.firstVisibleItemIndex / columns
            val currentScroll = currentRow * avgRowHeight + state.firstVisibleItemScrollOffset
            ScrollMetrics(
                totalItems = total,
                visibleItems = visible.size,
                fraction = (currentScroll / maxScroll).coerceIn(0f, 1f),
                avgItemSizePx = avgRowHeight,
                viewportPx = viewport.toFloat(),
                scrolling = state.isScrollInProgress,
                columns = columns,
            )
        }
    }
    FastScrollbarOverlay(
        metrics = metrics,
        onDragFraction = { frac ->
            val columns = metrics.columns.coerceAtLeast(1)
            val totalRows = ((metrics.totalItems + columns - 1) / columns).coerceAtLeast(1)
            val maxScroll = max(totalRows * metrics.avgItemSizePx - metrics.viewportPx, 0f)
            val targetPx = frac * maxScroll
            val targetRow = (targetPx / metrics.avgItemSizePx).toInt().coerceIn(0, (totalRows - 1).coerceAtLeast(0))
            val targetIdx = (targetRow * columns).coerceIn(0, (metrics.totalItems - 1).coerceAtLeast(0))
            val targetOffset = (targetPx - targetRow * metrics.avgItemSizePx).roundToInt().coerceAtLeast(0)
            scope.launch { state.scrollToItem(targetIdx, targetOffset) }
        },
        modifier = modifier,
    )
}

private data class ScrollMetrics(
    val totalItems: Int,
    val visibleItems: Int,
    val fraction: Float,
    val avgItemSizePx: Float,
    val viewportPx: Float,
    val scrolling: Boolean,
    val columns: Int = 1,
)

@Composable
private fun FastScrollbarOverlay(
    metrics: ScrollMetrics,
    onDragFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollable = metrics.totalItems >= 8 && metrics.visibleItems > 0 && metrics.totalItems > metrics.visibleItems
    if (!scrollable) return

    val density = LocalDensity.current
    var trackHeightPx by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(metrics.scrolling, dragging) {
        if (metrics.scrolling || dragging) {
            visible = true
        } else {
            delay(1_100L)
            visible = false
        }
    }

    val smoothListFraction by animateFloatAsState(
        targetValue = metrics.fraction,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "scrollFraction",
    )
    val activeFraction = if (dragging) dragFraction else smoothListFraction

    val thumbHeightDp = remember(metrics.totalItems, metrics.visibleItems) {
        val ratio = (metrics.visibleItems.toFloat() / metrics.totalItems.toFloat()).coerceIn(0.06f, 0.25f)
        (ratio * 220f).coerceIn(34f, 62f).dp
    }
    val thumbWidthDp by animateDpAsState(
        targetValue = if (dragging) 6.dp else 4.dp,
        animationSpec = tween(durationMillis = 140),
        label = "thumbWidth",
    )
    val barAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = if (visible) 120 else 320),
        label = "barAlpha",
    )

    val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
    val usableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
    val thumbOffsetY = (activeFraction * usableTrackPx).roundToInt()

    Box(
        modifier = modifier
            .fillMaxHeight()
            .padding(vertical = 8.dp)
            .onSizeChanged { trackHeightPx = it.height },
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(28.dp)
                .pointerInput(metrics.totalItems, usableTrackPx, thumbHeightPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        dragging = true
                        visible = true
                        fun jumpTo(pointerY: Float) {
                            val frac = ((pointerY - thumbHeightPx / 2f) / usableTrackPx).coerceIn(0f, 1f)
                            dragFraction = frac
                            onDragFraction(frac)
                        }
                        jumpTo(down.position.y)
                        down.consume()
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.pressed }
                            if (change != null) {
                                jumpTo(change.position.y)
                                if (change.positionChanged()) change.consume()
                            }
                        } while (event.changes.any { it.pressed })
                        dragging = false
                    }
                },
        )

        Box(
            modifier = Modifier
                .offset { IntOffset(0, thumbOffsetY) }
                .padding(end = 3.dp)
                .alpha(barAlpha)
                .width(thumbWidthDp)
                .height(thumbHeightDp)
                .clip(CircleShape)
                .background(
                    if (dragging) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)
                    },
                ),
        )
    }
}
