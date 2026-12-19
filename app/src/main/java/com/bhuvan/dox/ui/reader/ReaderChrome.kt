package com.bhuvan.dox.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bhuvan.dox.ui.theme.surfaceRowColor
import kotlin.math.roundToInt

/**
 * Decides when the reader's top bar and edit button are on screen.
 *
 * Scroll down (swipe up) a little and they hide; scroll back up a little, or reach the top, and they return.
 * Feed it scroll movement with [onScroll]. It does not care where the scrolling comes from, so the PDF
 * list and the Word WebView both use it.
 */
@Stable
class ChromeVisibilityState(
    private val hideThresholdPx: Float,
    private val showThresholdPx: Float,
) {
    var visible by mutableStateOf(true)
        private set

    private var accumulated = 0f

    /** [dy] > 0 means the document moved forward (the user is reading down the page). */
    fun onScroll(dy: Float, atTop: Boolean) {
        if (atTop) {
            accumulated = 0f
            visible = true
            return
        }
        if (dy == 0f) return
        // changing direction starts counting again, so a tiny wobble never flips the bars
        if ((dy > 0f) != (accumulated > 0f)) accumulated = 0f
        accumulated += dy
        if (accumulated > hideThresholdPx) {
            visible = false
        } else if (accumulated < -showThresholdPx) {
            visible = true
        }
    }

    fun show() {
        accumulated = 0f
        visible = true
    }

    /** For Compose scrollables (the PDF list): watches scrolling without consuming any of it. */
    fun nestedScrollConnection(
        enabled: () -> Boolean,
        atTop: () -> Boolean,
    ): NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (enabled()) onScroll(dy = -available.y, atTop = atTop())
            return Offset.Zero
        }
    }
}

@Composable
fun rememberChromeVisibility(): ChromeVisibilityState {
    val density = LocalDensity.current
    return remember(density) {
        ChromeVisibilityState(
            hideThresholdPx = with(density) { 40.dp.toPx() },
            showThresholdPx = with(density) { 20.dp.toPx() },
        )
    }
}

/**
 * Wraps a top bar so it can slide away. The status bar area stays put (like Google Docs),
 * and the bar slides up and fades with the theme's own motion.
 *
 * @param resizeLayout true when the bar sits in a Scaffold slot: the content below grows smoothly as the bar leaves.
 *                     false when the bar floats over the content: nothing below needs to move.
 * @param content      the bar itself. Give it zero window insets, the status bar area is drawn here.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalAnimationApi::class)
@Composable
fun HideOnScrollTopBar(
    visible: Boolean,
    resizeLayout: Boolean,
    onHeightChanged: (heightPx: Int) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val spatial = motion.defaultSpatialSpec<androidx.compose.ui.unit.IntOffset>()
    val effects = motion.defaultEffectsSpec<Float>()
    val sizeSpec = motion.defaultSpatialSpec<androidx.compose.ui.unit.IntSize>()

    Column(modifier = Modifier.onSizeChanged { onHeightChanged(it.height) }) {
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .background(MaterialTheme.colorScheme.surface),
        )
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(spatial) { -it } + fadeIn(effects) +
                if (resizeLayout) expandVertically(sizeSpec) else androidx.compose.animation.EnterTransition.None,
            exit = slideOutVertically(spatial) { -it } + fadeOut(effects) +
                if (resizeLayout) shrinkVertically(sizeSpec) else androidx.compose.animation.ExitTransition.None,
        ) {
            content()
        }
    }
}

/**
 * Returns the range of item indices in a [LazyListLayoutInfo] where at least 50% of the item's
 * height is visible inside the viewport. If no item reaches 50% (e.g. heavily zoomed single page),
 * falls back to the single item with the largest visible height.
 */
fun visibleHalfOrMoreRange(layoutInfo: LazyListLayoutInfo, totalCount: Int): IntRange? {
    if (totalCount <= 0) return null
    val visible = layoutInfo.visibleItemsInfo.filter { it.index in 0 until totalCount }
    if (visible.isEmpty()) return 0..0

    val vpStart = layoutInfo.viewportStartOffset
    val vpEnd = layoutInfo.viewportEndOffset
    val halfOrMore = ArrayList<Int>(visible.size)
    var bestIdx = visible.first().index
    var bestPx = -1

    for (item in visible) {
        val top = maxOf(item.offset, vpStart)
        val bottom = minOf(item.offset + item.size, vpEnd)
        val visPx = (bottom - top).coerceAtLeast(0)
        if (visPx > bestPx) {
            bestPx = visPx
            bestIdx = item.index
        }
        val ratio = if (item.size > 0) visPx.toFloat() / item.size.toFloat() else 0f
        if (ratio >= 0.5f) {
            halfOrMore.add(item.index)
        }
    }
    return if (halfOrMore.isNotEmpty()) {
        halfOrMore.first()..halfOrMore.last()
    } else {
        bestIdx..bestIdx
    }
}

/** Compact single-line page number or range for the arrow scroller bubble (e.g. `"2"` or `"2–3"`). */
fun formatCompactRangeLabel(range: IntRange?, totalCount: Int, fallbackFraction: Float = 0f): String {
    if (totalCount <= 0) return ""
    val r = range ?: run {
        val idx = ((fallbackFraction.coerceIn(0f, 1f) * (totalCount - 1)).roundToInt()).coerceIn(0, totalCount - 1)
        idx..idx
    }
    return if (r.first == r.last) "${r.first + 1}" else "${r.first + 1}–${r.last + 1}"
}

/** Smooth continuous pixel-based scroll progress (0..1) for a [LazyListState]. */
fun lazyListScrollFraction(
    listState: LazyListState,
    itemCount: Int,
    spacingPx: Float,
): Float {
    val info = listState.layoutInfo
    if (itemCount <= 1 || info.visibleItemsInfo.isEmpty()) return 0f
    if (!listState.canScrollForward) return 1f
    if (!listState.canScrollBackward) return 0f

    val first = info.visibleItemsInfo.first()
    val avgItemSize = info.visibleItemsInfo.sumOf { it.size }.toFloat() / info.visibleItemsInfo.size
    val itemSpan = (avgItemSize + spacingPx).coerceAtLeast(1f)
    val totalContentHeight = info.beforeContentPadding +
        itemCount * avgItemSize +
        (itemCount - 1) * spacingPx +
        info.afterContentPadding
    val maxScrollPx = (totalContentHeight - info.viewportSize.height).coerceAtLeast(1f)
    val firstOffsetFromContentTop = first.offset - info.viewportStartOffset - info.beforeContentPadding
    val scrolledPx = (first.index * itemSpan - firstOffsetFromContentTop).coerceAtLeast(0f)
    return (scrolledPx / maxScrollPx).coerceIn(0f, 1f)
}

/** Jumps a [LazyListState] smoothly to a continuous pixel-based scroll progress (0..1). */
fun LazyListState.scrubToFraction(
    fraction: Float,
    itemCount: Int,
    spacingPx: Float,
) {
    val info = layoutInfo
    if (itemCount <= 1 || info.visibleItemsInfo.isEmpty()) return
    val avgItemSize = info.visibleItemsInfo.sumOf { it.size }.toFloat() / info.visibleItemsInfo.size
    val itemSpan = (avgItemSize + spacingPx).coerceAtLeast(1f)
    val totalContentHeight = info.beforeContentPadding +
        itemCount * avgItemSize +
        (itemCount - 1) * spacingPx +
        info.afterContentPadding
    val maxScrollPx = (totalContentHeight - info.viewportSize.height).coerceAtLeast(1f)
    val targetScrolledPx = fraction.coerceIn(0f, 1f) * maxScrollPx
    val idx = (targetScrolledPx / itemSpan).toInt().coerceIn(0, itemCount - 1)
    val offset = (targetScrolledPx - idx * itemSpan).roundToInt().coerceAtLeast(0)
    requestScrollToItem(idx, offset)
}

/**
 * Draggable handle on the right edge shared across all readers (PDF, PPTX, DOCX).
 * [fraction] is how far through the document you are (0..1); [onScrub] is called smoothly while dragging.
 */
@Composable
fun ReaderArrowScroller(
    fraction: Float,
    label: String,
    onScrub: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var trackHeightPx by remember { mutableIntStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }

    val density = LocalDensity.current
    val thumbHeightPx = with(density) { 42.dp.toPx() }
    val usableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
    val displayedFraction = (dragFraction ?: fraction).coerceIn(0f, 1f)
    val thumbOffsetY = (displayedFraction * usableTrackPx).roundToInt()
    val bubbleOffsetX = with(density) { -42.dp.roundToPx() }

    Box(
        modifier = modifier
            .width(44.dp)
            .onSizeChanged { trackHeightPx = it.height }
            .pointerInput(trackHeightPx) {
                if (trackHeightPx <= 0) return@pointerInput
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        val f = ((offset.y - thumbHeightPx / 2f) / usableTrackPx).coerceIn(0f, 1f)
                        dragFraction = f
                        onScrub(f)
                    },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        val f = ((change.position.y - thumbHeightPx / 2f) / usableTrackPx).coerceIn(0f, 1f)
                        dragFraction = f
                        onScrub(f)
                    },
                    onDragEnd = {
                        isDragging = false
                        dragFraction = null
                    },
                    onDragCancel = {
                        isDragging = false
                        dragFraction = null
                    },
                )
            },
    ) {
        AnimatedVisibility(
            visible = isDragging && label.isNotEmpty(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .wrapContentWidth(align = Alignment.End, unbounded = true)
                .offset { IntOffset(x = bubbleOffsetX, y = thumbOffsetY + with(density) { 5.dp.roundToPx() }) },
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shadowElevation = 3.dp,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 14.sp),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Visible,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        Surface(
            shape = CircleShape,
            color = if (isDragging) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceRowColor().copy(alpha = 0.94f)
            },
            contentColor = if (isDragging) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            tonalElevation = 4.dp,
            shadowElevation = 3.dp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(x = 0, y = thumbOffsetY) }
                .size(width = 30.dp, height = 42.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.UnfoldMore,
                    contentDescription = "Scroll pages",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
