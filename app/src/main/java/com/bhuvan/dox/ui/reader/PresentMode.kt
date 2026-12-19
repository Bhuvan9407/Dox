package com.bhuvan.dox.ui.reader

import android.graphics.Bitmap
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Fullscreen slideshow presenter.
 *
 * Skips hidden slides (`show="0"`), honors auto-advance timings (`advTm`),
 * plays slide transitions (`fade`, `push`, `wipe`, `split`, `cover`, `uncover`, `zoom`, `none`),
 * and includes a toggleable speaker-notes overlay.
 */
@Composable
fun PresentModeScreen(
    pres: PptxPresentation,
    initialSlideIndex: Int,
    typefaceCache: OfficeTypefaceCache,
    mediaCache: PptxMediaCache,
    bitmapCache: LruCache<String, Bitmap>,
    onExit: () -> Unit,
    session: PptxEditorSession? = null,
    revision: Int = 0,
) {
    val visibleSlides = remember(pres, revision) {
        pres.slides.mapIndexedNotNull { idx, m -> if (!m.isHidden) idx else null }
            .ifEmpty { pres.slides.indices.toList() }
    }
    var pos by remember(initialSlideIndex, visibleSlides) {
        mutableIntStateOf(visibleSlides.indexOf(initialSlideIndex).takeIf { it >= 0 } ?: 0)
    }
    var controlsVisible by remember { mutableStateOf(true) }
    var showPresenterView by remember { mutableStateOf(false) }
    var currentNotes by remember { mutableStateOf("") }
    var currentAnimations by remember { mutableStateOf<List<PptxAnimationStep>>(emptyList()) }
    var animStep by remember(pos) { mutableIntStateOf(0) }
    var dragAccum by remember { mutableFloatStateOf(0f) }
    var elapsedSec by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            elapsedSec++
        }
    }

    val activeSlideIndex = visibleSlides.getOrElse(pos) { 0 }
    val activeMeta = pres.slides.getOrNull(activeSlideIndex)
    val transition = activeMeta?.transition ?: PptxTransition()

    // Shapes hidden before their entrance step (or after their exit step)
    val hiddenShapeIds = remember(currentAnimations, animStep) {
        if (currentAnimations.isEmpty()) {
            emptySet()
        } else {
            val hidden = HashSet<String>()
            // Entrance shapes start hidden until animStep reaches their step index + 1
            for (i in animStep until currentAnimations.size) {
                hidden.addAll(currentAnimations[i].entranceShapeIds)
            }
            // Exit shapes become hidden once animStep reaches their step index + 1
            for (i in 0 until animStep.coerceAtMost(currentAnimations.size)) {
                hidden.addAll(currentAnimations[i].exitShapeIds)
            }
            hidden
        }
    }

    fun stepForward() {
        if (animStep < currentAnimations.size) {
            animStep++
        } else if (pos < visibleSlides.lastIndex) {
            pos++
        }
    }

    fun stepBackward() {
        if (animStep > 0) {
            animStep--
        } else if (pos > 0) {
            pos--
        }
    }

    // Load speaker notes, animations, and honor auto-advance timings (advTm)
    LaunchedEffect(activeSlideIndex, revision) {
        val slide = withContext(Dispatchers.IO) { PptxDocumentEngine.loadSlideSync(pres, activeSlideIndex, session) }
        currentNotes = slide.notesText
        currentAnimations = slide.animations
        animStep = 0
        val adv = slide.transition.advanceAfterMs
        if (adv != null && adv > 0 && pos < visibleSlides.lastIndex) {
            delay(adv.toLong())
            pos++
        }
    }

    BackHandler(onBack = onExit)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(pos, visibleSlides.size, animStep, currentAnimations.size) {
                detectHorizontalDragGestures(
                    onDragStart = { dragAccum = 0f },
                    onHorizontalDrag = { _, dragAmount -> dragAccum += dragAmount },
                    onDragEnd = {
                        if (dragAccum < -120f) {
                            stepForward()
                        } else if (dragAccum > 120f) {
                            stepBackward()
                        }
                        dragAccum = 0f
                    },
                )
            }
            .clickable {
                if (animStep < currentAnimations.size && !controlsVisible) {
                    stepForward()
                } else {
                    controlsVisible = !controlsVisible
                }
            },
    ) {
        val density = LocalDensity.current
        val renderW = with(density) { maxWidth.toPx().toInt() }.coerceIn(640, 2048)

        if (showPresenterView) {
            // Presenter notes split view: current slide + next slide preview + scrollable speaker notes + timer
            val nextSlideIdx = visibleSlides.getOrNull(pos + 1)
            val mm = elapsedSec / 60
            val ss = elapsedSec % 60
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0F172A))
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = String.format("Presenter · %02d:%02d", mm, ss),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                    Text(
                        text = "${pos + 1} / ${visibleSlides.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(modifier = Modifier.weight(1.4f)) {
                        SlideCanvasView(
                            pres = pres,
                            slideIndex = activeSlideIndex,
                            targetWidthPx = (renderW * 0.6f).toInt().coerceAtLeast(320),
                            typefaceCache = typefaceCache,
                            mediaCache = mediaCache,
                            bitmapCache = bitmapCache,
                            session = session,
                            revision = revision,
                            hiddenShapeIds = hiddenShapeIds,
                        )
                    }
                    if (nextSlideIdx != null) {
                        Column(
                            modifier = Modifier.weight(0.8f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("Next", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
                            SlideCanvasView(
                                pres = pres,
                                slideIndex = nextSlideIdx,
                                targetWidthPx = 280,
                                typefaceCache = typefaceCache,
                                mediaCache = mediaCache,
                                bitmapCache = bitmapCache,
                                session = session,
                                revision = revision,
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier.weight(0.8f).aspectRatio(pres.aspectRatio)
                                .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(4.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("End", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.6f))
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color.White.copy(alpha = 0.08f),
                    contentColor = Color.White,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(14.dp),
                    ) {
                        Text(
                            text = "Speaker notes",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.65f),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = currentNotes.ifBlank { "No speaker notes for this slide." },
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (currentNotes.isBlank()) Color.White.copy(alpha = 0.55f) else Color.White,
                        )
                    }
                }
            }
        } else {
            AnimatedContent(
                targetState = activeSlideIndex,
                transitionSpec = {
                    val forward = targetState > initialState
                    val dur = transition.durationMs.coerceIn(180, 1200)
                    when (transition.type) {
                        PptxTransitionType.NONE -> fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        PptxTransitionType.PUSH -> {
                            val enterX = { full: Int -> if (forward) full else -full }
                            val exitX = { full: Int -> if (forward) -full else full }
                            slideInHorizontally(tween(dur), enterX) togetherWith slideOutHorizontally(tween(dur), exitX)
                        }
                        PptxTransitionType.COVER -> {
                            val enterX = { full: Int -> if (forward) full else -full }
                            slideInHorizontally(tween(dur), enterX) togetherWith fadeOut(tween(dur))
                        }
                        PptxTransitionType.UNCOVER -> {
                            val exitX = { full: Int -> if (forward) -full else full }
                            fadeIn(tween(dur)) togetherWith slideOutHorizontally(tween(dur), exitX)
                        }
                        PptxTransitionType.ZOOM -> {
                            (scaleIn(tween(dur), initialScale = 0.85f) + fadeIn(tween(dur))) togetherWith
                                (scaleOut(tween(dur), targetScale = 1.1f) + fadeOut(tween(dur)))
                        }
                        PptxTransitionType.WIPE, PptxTransitionType.SPLIT, PptxTransitionType.FADE ->
                            fadeIn(tween(dur)) togetherWith fadeOut(tween(dur))
                    }
                },
                label = "slideTransition",
                modifier = Modifier.fillMaxSize(),
            ) { slideIdx ->
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    SlideCanvasView(
                        pres = pres,
                        slideIndex = slideIdx,
                        targetWidthPx = renderW,
                        typefaceCache = typefaceCache,
                        mediaCache = mediaCache,
                        bitmapCache = bitmapCache,
                        session = session,
                        revision = revision,
                        hiddenShapeIds = if (slideIdx == activeSlideIndex) hiddenShapeIds else emptySet(),
                    )
                }
            }
        }

        // Floating HUD controls
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = onExit) {
                    Icon(Icons.Filled.Close, contentDescription = "Exit slideshow", tint = Color.White)
                }
                Text(
                    text = if (currentAnimations.isNotEmpty()) {
                        "${pos + 1} / ${visibleSlides.size}  ·  Step $animStep/${currentAnimations.size}"
                    } else {
                        "${pos + 1} / ${visibleSlides.size}"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
                IconButton(onClick = { showPresenterView = !showPresenterView }) {
                    Icon(
                        Icons.Filled.Description,
                        contentDescription = "Presenter notes view",
                        tint = if (showPresenterView) MaterialTheme.colorScheme.primary else Color.White,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { stepBackward() }, enabled = pos > 0 || animStep > 0) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Previous slide or step", tint = Color.White)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = activeMeta?.titleHint.orEmpty(),
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
                IconButton(
                    onClick = { stepForward() },
                    enabled = pos < visibleSlides.lastIndex || animStep < currentAnimations.size,
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Next slide or step", tint = Color.White)
                }
            }
        }
    }
}
