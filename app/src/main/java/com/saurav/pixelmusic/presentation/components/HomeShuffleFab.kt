package com.saurav.pixelmusic.presentation.components

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saurav.pixelmusic.BuildConfig
import com.saurav.pixelmusic.R
import com.saurav.pixelmusic.ui.theme.GoogleSansRounded
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape
import kotlin.math.roundToInt

enum class FabMode {
    HOME_SHUFFLE,
    EXPLORE_PIXELJAM,
    LIBRARY_NEW
}

@Immutable
data class LibraryFabAction(
    val id: String,
    val label: String,
    @DrawableRes val iconRes: Int? = null,
    val imageVector: ImageVector? = null,
    val tintColor: Color? = null,
    val onClick: () -> Unit
)

@Composable
fun HomeShuffleFab(
    isShuffleEnabled: Boolean,
    isPlayerActive: Boolean,
    baseBottomOffset: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fabMode: FabMode = FabMode.HOME_SHUFFLE,
    navBarCompactMode: Boolean = false,
    navBarHorizontalPadding: Dp = 0.dp,
    isSessionActive: Boolean = false,
    isVisible: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onSwipeUp: (() -> Unit)? = null,
    libraryActions: List<LibraryFabAction> = emptyList()
) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Dynamic clearance: responds immediately when MiniPlayer and DismissUndoBar clear
    val targetOffset = if (isLandscape && configuration.screenWidthDp >= 520) {
        baseBottomOffset + 16.dp
    } else {
        baseBottomOffset + (if (isPlayerActive) MiniPlayerHeight else 0.dp) + 16.dp
    }

    val animatedBottomOffset by animateDpAsState(
        targetValue = targetOffset,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "fabBottomOffset"
    )

    // Align circle center pixel-for-pixel with the detached Search button in PlayerInternalNavigationBar
    val circleSize = if (navBarCompactMode) 56.dp else 64.dp
    val pillWidth = if (navBarCompactMode) 104.dp else 112.dp
    val isOffline = BuildConfig.IS_OFFLINE_EDITION
    val navBarOuterPadding = if (isOffline) {
        if (navBarCompactMode) 20.dp else 32.dp
    } else {
        if (navBarCompactMode) 10.dp else 16.dp
    }
    val searchButtonSize = if (navBarCompactMode) 60.dp else 72.dp
    val dynamicEndPadding = if (isOffline) {
        16.dp + navBarHorizontalPadding
    } else {
        navBarHorizontalPadding + navBarOuterPadding + ((searchButtonSize - circleSize) / 2).coerceAtLeast(0.dp)
    }

    val hapticFeedback = LocalHapticFeedback.current
    val currentOnSwipeUp by rememberUpdatedState(onSwipeUp)

    var isLibraryMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(fabMode) {
        if (fabMode != FabMode.LIBRARY_NEW) {
            isLibraryMenuExpanded = false
        }
    }

    BackHandler(enabled = isLibraryMenuExpanded) {
        isLibraryMenuExpanded = false
    }

    // ── Gesture-reactive pull (Home / Explore) ─────────────────────────────────
    val density = LocalDensity.current
    val maxPullPx = with(density) { 140.dp.toPx() }
    val swipeThresholdPx = with(density) { 84.dp.toPx() }

    var isDragging by remember { mutableStateOf(false) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var isThresholdReached by remember { mutableStateOf(false) }

    val targetContainerColor = when {
        isThresholdReached -> MaterialTheme.colorScheme.primaryContainer
        fabMode == FabMode.LIBRARY_NEW && isLibraryMenuExpanded -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.primary
    }
    val animatedContainerColor by animateColorAsState(
        targetValue = targetContainerColor,
        animationSpec = tween(220),
        label = "fabContainerColor"
    )

    val targetContentColor = when {
        isThresholdReached -> MaterialTheme.colorScheme.onPrimaryContainer
        fabMode == FabMode.LIBRARY_NEW && isLibraryMenuExpanded -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onPrimary
    }
    val animatedContentColor by animateColorAsState(
        targetValue = targetContentColor,
        animationSpec = tween(220),
        label = "fabContentColor"
    )

    val animatedOffsetY by animateFloatAsState(
        targetValue = if (isDragging) dragOffsetY else 0f,
        animationSpec = if (isDragging) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium
            )
        },
        label = "fabDragOffset"
    )

    val effectiveSwipeUp = if (fabMode != FabMode.LIBRARY_NEW && isVisible) onSwipeUp else null
    val fabDragModifier = if (effectiveSwipeUp != null) {
        Modifier.pointerInput(maxPullPx, swipeThresholdPx) {
            detectVerticalDragGestures(
                onDragStart = {
                    isDragging = true
                    dragOffsetY = 0f
                    isThresholdReached = false
                },
                onDragEnd = {
                    if (isThresholdReached) {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        currentOnSwipeUp?.invoke()
                    }
                    isDragging = false
                    dragOffsetY = 0f
                    isThresholdReached = false
                },
                onDragCancel = {
                    isDragging = false
                    dragOffsetY = 0f
                    isThresholdReached = false
                },
                onVerticalDrag = { change, dragAmount ->
                    change.consume()
                    val newValue = (dragOffsetY + dragAmount).coerceIn(-maxPullPx, 0f)
                    dragOffsetY = newValue
                    val reached = newValue <= -swipeThresholdPx
                    if (reached != isThresholdReached) {
                        isThresholdReached = reached
                        if (reached) {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                }
            )
        }
    } else {
        Modifier
    }

    // Morphing width: single circle on Home/Explore <-> + New pill on Library & sub-pages
    val targetMorphWidth = if (fabMode == FabMode.LIBRARY_NEW && !isDragging) {
        if (isLibraryMenuExpanded) circleSize else pillWidth
    } else {
        circleSize
    }
    val animatedMorphWidth by animateDpAsState(
        targetValue = targetMorphWidth,
        animationSpec = spring(
            dampingRatio = 0.80f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "fabMorphWidth"
    )

    val plusRotation by animateFloatAsState(
        targetValue = if (isLibraryMenuExpanded) 45f else 0f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = 280f
        ),
        label = "plusRotation"
    )

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomEnd
    ) {
        // Subtle scrim when Library + New speed-dial menu is open
        AnimatedVisibility(
            visible = isLibraryMenuExpanded && fabMode == FabMode.LIBRARY_NEW,
            enter = fadeIn(tween(280, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(320, easing = FastOutSlowInEasing))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.34f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { isLibraryMenuExpanded = false }
            )
        }

        if (fabMode == FabMode.LIBRARY_NEW && libraryActions.isNotEmpty()) {
            // Keep menu items composed until the full staggered close animation completes (no sudden snap)
            var renderMenuItems by remember { mutableStateOf(false) }
            val staggerStepMs = 45
            val itemAnimDurationMs = 300
            val slideOffsetPx = with(density) { 26.dp.toPx() }

            LaunchedEffect(isLibraryMenuExpanded, libraryActions.size) {
                if (isLibraryMenuExpanded) {
                    renderMenuItems = true
                } else if (renderMenuItems) {
                    val totalCloseMs = itemAnimDurationMs + (libraryActions.size * staggerStepMs) + 40
                    delay(totalCloseMs.toLong())
                    renderMenuItems = false
                }
            }

            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        bottom = animatedBottomOffset.coerceAtLeast(0.dp),
                        end = dynamicEndPadding
                    )
            ) {
                if (renderMenuItems) {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 12.dp)
                    ) {
                        val lastIndex = libraryActions.lastIndex
                        libraryActions.forEachIndexed { index, action ->
                            // Open: bottom item first (stagger upward); Close: top item first (stagger downward)
                            val openDelayMs = (lastIndex - index) * staggerStepMs
                            val closeDelayMs = index * staggerStepMs
                            val progress = remember(action.id) { Animatable(0f) }

                            LaunchedEffect(isLibraryMenuExpanded) {
                                if (isLibraryMenuExpanded) {
                                    delay(openDelayMs.toLong())
                                    progress.animateTo(
                                        targetValue = 1f,
                                        animationSpec = tween(
                                            durationMillis = itemAnimDurationMs,
                                            easing = FastOutSlowInEasing
                                        )
                                    )
                                } else {
                                    delay(closeDelayMs.toLong())
                                    progress.animateTo(
                                        targetValue = 0f,
                                        animationSpec = tween(
                                            durationMillis = itemAnimDurationMs,
                                            easing = FastOutSlowInEasing
                                        )
                                    )
                                }
                            }

                            val p = progress.value
                            Surface(
                                onClick = {
                                    if (isLibraryMenuExpanded) {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        isLibraryMenuExpanded = false
                                        action.onClick()
                                    }
                                },
                                enabled = isLibraryMenuExpanded,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                shadowElevation = (4f * p).dp,
                                modifier = Modifier
                                    .heightIn(min = 56.dp)
                                    .graphicsLayer {
                                        alpha = p
                                        val s = 0.86f + (0.14f * p)
                                        scaleX = s
                                        scaleY = s
                                        translationY = (1f - p) * slideOffsetPx
                                        transformOrigin = TransformOrigin(1f, 1f)
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(start = 20.dp, end = 24.dp, top = 14.dp, bottom = 14.dp)
                                ) {
                                    when {
                                        action.iconRes != null -> {
                                            Icon(
                                                painter = painterResource(action.iconRes),
                                                contentDescription = null,
                                                tint = action.tintColor ?: LocalContentColor.current,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                        action.imageVector != null -> {
                                            Icon(
                                                imageVector = action.imageVector,
                                                contentDescription = null,
                                                tint = action.tintColor ?: LocalContentColor.current,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = action.label,
                                        fontFamily = GoogleSansRounded,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 16.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // Morphing "+ New" pill -> circle "X" button
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val pressScale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "libraryFabPressScale"
                )

                Surface(
                    onClick = {
                        if (isVisible) {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            isLibraryMenuExpanded = !isLibraryMenuExpanded
                        }
                    },
                    interactionSource = interactionSource,
                    shape = CircleShape,
                    color = animatedContainerColor,
                    contentColor = animatedContentColor,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .width(animatedMorphWidth)
                        .height(circleSize)
                        .graphicsLayer {
                            scaleX = pressScale
                            scaleY = pressScale
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = if (isLibraryMenuExpanded) "Close" else "New",
                            tint = animatedContentColor,
                            modifier = Modifier
                                .size(if (navBarCompactMode) 24.dp else 26.dp)
                                .graphicsLayer { rotationZ = plusRotation }
                        )
                        AnimatedVisibility(
                            visible = !isLibraryMenuExpanded,
                            enter = fadeIn(tween(220, easing = FastOutSlowInEasing)) + expandHorizontally(
                                animationSpec = tween(260, easing = FastOutSlowInEasing)
                            ),
                            exit = fadeOut(tween(160, easing = FastOutSlowInEasing)) + shrinkHorizontally(
                                animationSpec = tween(220, easing = FastOutSlowInEasing)
                            )
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "New",
                                    color = animatedContentColor,
                                    fontFamily = GoogleSansRounded,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier
                    .padding(bottom = animatedBottomOffset.coerceAtLeast(0.dp), end = dynamicEndPadding)
            ) {
                // ── Primary Morphing FAB (Circle on Home/Explore) ──
                val coroutineScope = rememberCoroutineScope()
                val pressAnim = remember { Animatable(0f) }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(0, animatedOffsetY.roundToInt()) }
                        .width(animatedMorphWidth)
                        .height(circleSize)
                        .graphicsLayer {
                            val s = 1f - (pressAnim.value * 0.05f)
                            scaleX = s
                            scaleY = s
                        }
                        .clip(CircleShape)
                        .background(animatedContainerColor)
                        .then(fabDragModifier)
                        .then(
                            if (!isVisible) Modifier else Modifier.pointerInput(fabMode, onClick, onLongClick, isLibraryMenuExpanded) {
                            val pressSpec = spring<Float>(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium
                            )
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                coroutineScope.launch { pressAnim.animateTo(1f, pressSpec) }
                                var isLongPress = false
                                val up = try {
                                    withTimeout(viewConfiguration.longPressTimeoutMillis) {
                                        waitForUpOrCancellation()
                                    }
                                } catch (e: TimeoutCancellationException) {
                                    isLongPress = true
                                    null
                                }
                                coroutineScope.launch { pressAnim.animateTo(0f, pressSpec) }
                                if (up != null && !isDragging) {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onClick()
                                } else if (isLongPress && !isDragging && onLongClick != null) {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onLongClick.invoke()
                                    waitForUpOrCancellation()
                                }
                            }
                        }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = Triple(isDragging, fabMode, isLibraryMenuExpanded),
                        transitionSpec = {
                            (fadeIn(tween(200)) + scaleIn(
                                initialScale = 0.85f,
                                animationSpec = tween(240, easing = FastOutSlowInEasing)
                            )) togetherWith (fadeOut(tween(140)) + scaleOut(
                                targetScale = 0.85f,
                                animationSpec = tween(160)
                            ))
                        },
                        label = "fabContentMorph"
                    ) { (dragging, mode, _) ->
                        when {
                            dragging -> {
                                FabRecognitionWave(
                                    color = animatedContentColor,
                                    isThresholdReached = isThresholdReached,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                            mode == FabMode.HOME_SHUFFLE -> {
                                Icon(
                                    painter = painterResource(R.drawable.rounded_shuffle_24),
                                    contentDescription = stringResource(R.string.cd_shuffle_play),
                                    tint = animatedContentColor,
                                    modifier = Modifier.size(if (navBarCompactMode) 26.dp else 30.dp)
                                )
                            }
                            mode == FabMode.EXPLORE_PIXELJAM -> {
                                if (isSessionActive) {
                                    FabEqualizerBars(
                                        color = animatedContentColor,
                                        isActive = isVisible,
                                        modifier = Modifier.size(28.dp)
                                    )
                                } else {
                                    Icon(
                                        painter = painterResource(R.drawable.rounded_group_24),
                                        contentDescription = stringResource(R.string.listen_together),
                                        tint = animatedContentColor,
                                        modifier = Modifier.size(if (navBarCompactMode) 26.dp else 30.dp)
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

/** 5-bar animated audio wave in the center of the FAB when pulling up */
@Composable
private fun FabRecognitionWave(
    color: Color,
    isThresholdReached: Boolean,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "waveTransition")
    val speed = if (isThresholdReached) 380 else 580

    val b1 by infiniteTransition.animateFloat(
        initialValue = if (isThresholdReached) 8f else 5f,
        targetValue = if (isThresholdReached) 20f else 13f,
        animationSpec = infiniteRepeatable(
            animation = tween(speed, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "w1"
    )
    val b2 by infiniteTransition.animateFloat(
        initialValue = if (isThresholdReached) 14f else 8f,
        targetValue = if (isThresholdReached) 28f else 20f,
        animationSpec = infiniteRepeatable(
            animation = tween(speed + 120, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "w2"
    )
    val b3 by infiniteTransition.animateFloat(
        initialValue = if (isThresholdReached) 18f else 12f,
        targetValue = if (isThresholdReached) 34f else 26f,
        animationSpec = infiniteRepeatable(
            animation = tween(speed + 60, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "w3"
    )
    val b4 by infiniteTransition.animateFloat(
        initialValue = if (isThresholdReached) 12f else 7f,
        targetValue = if (isThresholdReached) 26f else 18f,
        animationSpec = infiniteRepeatable(
            animation = tween(speed + 180, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "w4"
    )
    val b5 by infiniteTransition.animateFloat(
        initialValue = if (isThresholdReached) 6f else 4f,
        targetValue = if (isThresholdReached) 18f else 12f,
        animationSpec = infiniteRepeatable(
            animation = tween(speed + 90, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "w5"
    )

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(3.5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(b1, b2, b3, b4, b5).forEachIndexed { idx, h ->
            Box(
                modifier = Modifier
                    .width(if (idx == 2) 4.dp else 3.5.dp)
                    .height(h.dp)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

/** 3-bar animated equalizer replacing the static group icon when a PixelJam session is active */
@Composable
private fun FabEqualizerBars(
    color: Color,
    isActive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val heights = if (isActive) {
        val infiniteTransition = rememberInfiniteTransition(label = "fabEq")
        val h1 by infiniteTransition.animateFloat(
            initialValue = 6f,
            targetValue = 22f,
            animationSpec = infiniteRepeatable(
                animation = tween(1200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "fabH1"
        )
        val h2 by infiniteTransition.animateFloat(
            initialValue = 22f,
            targetValue = 8f,
            animationSpec = infiniteRepeatable(
                animation = tween(1500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "fabH2"
        )
        val h3 by infiniteTransition.animateFloat(
            initialValue = 10f,
            targetValue = 24f,
            animationSpec = infiniteRepeatable(
                animation = tween(1350, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "fabH3"
        )
        listOf(h1, h2, h3)
    } else {
        listOf(10f, 18f, 13f)
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(3.5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        heights.forEach { h ->
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(h.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color)
            )
        }
    }
}
