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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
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
 * Draggable handle on the right edge, same look as the PDF reader's page scroller.
 * [fraction] is how far through the document you are (0..1); [onScrub] is called while dragging.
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

    val density = LocalDensity.current
    val thumbSizePx = with(density) { 44.dp.toPx() }
    val usableTrackPx = (trackHeightPx - thumbSizePx).coerceAtLeast(1f)
    val thumbOffsetY = (fraction.coerceIn(0f, 1f) * usableTrackPx).roundToInt()
    val bubbleOffsetX = with(density) { -52.dp.roundToPx() }

    Box(
        modifier = modifier
            .width(44.dp)
            .onSizeChanged { trackHeightPx = it.height }
            .pointerInput(trackHeightPx) {
                if (trackHeightPx <= 0) return@pointerInput
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        isDragging = true
                        onScrub(((offset.y - thumbSizePx / 2f) / usableTrackPx).coerceIn(0f, 1f))
                    },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        onScrub(((change.position.y - thumbSizePx / 2f) / usableTrackPx).coerceIn(0f, 1f))
                    },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                )
            },
    ) {
        AnimatedVisibility(
            visible = isDragging,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(x = bubbleOffsetX, y = thumbOffsetY) },
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shadowElevation = 4.dp,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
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
                .size(width = 32.dp, height = 44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.UnfoldMore,
                    contentDescription = "Scroll pages",
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
