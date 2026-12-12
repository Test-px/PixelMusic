package com.saurav.pixelmusic.presentation.components

import android.content.res.Configuration
import android.os.Build
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saurav.pixelmusic.ui.liquidglass.LocalGlassEffectConfig
import com.saurav.pixelmusic.ui.liquidglass.frostedSheetGlass
import com.saurav.pixelmusic.ui.liquidglass.isGlassAllowed
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * CompositionLocal providing a helper lambda to trigger a smooth animated dismiss
 * from any child composable inside [SmoothModalBottomSheet].
 */
val LocalSmoothDismiss = compositionLocalOf<((() -> Unit)?) -> Unit> {
    { it?.invoke() }
}

private val SheetOpenEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val SheetCloseEasing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

/**
 * Pure non-spring slide tweens (zero bounce) for bottom sheet open, noticeably slower close,
 * and the synchronized background page zoom transition.
 */
val SmoothBottomSheetOpenSpec: FiniteAnimationSpec<Float> = tween(
    durationMillis = 320,
    easing = SheetOpenEasing
)

val SmoothBottomSheetCloseSpec: FiniteAnimationSpec<Float> = tween(
    durationMillis = 560,
    easing = SheetCloseEasing
)

/**
 * Coordinates the background page zoom-out / zoom-in animation in [com.saurav.pixelmusic.MainActivity]
 * whenever any [SmoothModalBottomSheet] opens, is dragged, or closes.
 *
 * Uses a single quantized [mutableFloatStateOf] instead of a SnapshotStateMap so updates
 * never trigger redundant root recompositions.
 */
object BottomSheetSceneController {
    private val nextId = AtomicInteger(1)
    private val activeSheetTargets = HashMap<Int, Float>()

    var targetOpenFraction by mutableFloatStateOf(0f)
        private set

    fun allocateSheetId(): Int = nextId.getAndIncrement()

    fun updateSheetTarget(id: Int, fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val previous = activeSheetTargets[id]
        if (previous != null && abs(previous - clamped) < 0.015f && clamped != 0f && clamped != 1f) {
            return
        }
        activeSheetTargets[id] = clamped
        recomputeTargetFraction()
    }

    fun removeSheet(id: Int) {
        if (activeSheetTargets.remove(id) != null) {
            recomputeTargetFraction()
        }
    }

    private fun recomputeTargetFraction() {
        var maxVal = 0f
        for (v in activeSheetTargets.values) {
            if (v > maxVal) maxVal = v
        }
        if (abs(targetOpenFraction - maxVal) >= 0.005f || maxVal == 0f || maxVal == 1f) {
            targetOpenFraction = maxVal
        }
    }
}

/**
 * Isolated state holder composable so [BottomSheetSceneController.targetOpenFraction] is only
 * observed here and never invalidates the caller's composition scope.
 */
@Composable
fun rememberBottomSheetZoomProgress(): State<Float> {
    val target = BottomSheetSceneController.targetOpenFraction
    return animateFloatAsState(
        targetValue = target,
        animationSpec = if (target == 0f) SmoothBottomSheetCloseSpec else SmoothBottomSheetOpenSpec,
        label = "BottomSheetBackgroundZoom"
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val SmoothSheetMotionScheme = object : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 320, easing = SheetOpenEasing)

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 560, easing = SheetCloseEasing)

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 560, easing = SheetCloseEasing)

    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 320, easing = SheetOpenEasing)

    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 560, easing = SheetCloseEasing)

    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 560, easing = SheetCloseEasing)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val SmoothSheetClosingMotionScheme = object : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 560, easing = SheetCloseEasing)

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 560, easing = SheetCloseEasing)

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 600, easing = SheetCloseEasing)

    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 560, easing = SheetCloseEasing)

    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 560, easing = SheetCloseEasing)

    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 600, easing = SheetCloseEasing)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val SlowSmoothSheetMotionScheme = object : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 420, easing = SheetOpenEasing)

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 640, easing = SheetCloseEasing)

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 640, easing = SheetCloseEasing)

    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 420, easing = SheetOpenEasing)

    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 640, easing = SheetCloseEasing)

    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 640, easing = SheetCloseEasing)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val SlowSmoothSheetClosingMotionScheme = object : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 640, easing = SheetCloseEasing)

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 640, easing = SheetCloseEasing)

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 680, easing = SheetCloseEasing)

    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 640, easing = SheetCloseEasing)

    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 640, easing = SheetCloseEasing)

    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> =
        tween(durationMillis = 680, easing = SheetCloseEasing)
}

/**
 * A wrapper around Material 3 [ModalBottomSheet] that ensures smooth lift-up and
 * lift-down animations and synchronizes background page zoom when:
 * 1. Tapping the back button or performing system back swipe gestures
 * 2. Tapping the scrim / blank space outside the sheet
 * 3. Dragging the sheet down to dismiss
 * 4. Dismissing programmatically via [LocalSmoothDismiss]
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SmoothModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    ),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    shape: Shape = BottomSheetDefaults.ExpandedShape,
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    contentColor: Color = contentColorFor(containerColor),
    tonalElevation: Dp = 0.dp,
    scrimColor: Color = BottomSheetDefaults.ScrimColor,
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    contentWindowInsets: @Composable () -> WindowInsets = { WindowInsets(0, 0, 0, 0) },
    properties: ModalBottomSheetProperties = ModalBottomSheetProperties(shouldDismissOnBackPress = true),
    slowAndSmooth: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val latestOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val glassConfig = LocalGlassEffectConfig.current
    val useFrostedGlass = glassConfig.globalEnabled && isGlassAllowed()

    // In landscape mode, present all bottom sheets as a 100% GPU-driven right-side modal panel
    // sliding smoothly from the right edge (zero AnchoredDraggable re-anchor stutter, full height).
    if (isLandscape) {
        val density = LocalDensity.current
        val panelWidthDp = (configuration.screenWidthDp.dp * 0.50f).coerceIn(320.dp, 460.dp)
        val panelWidthPx = with(density) { panelWidthDp.toPx() }
        val slideProgress = remember { Animatable(0f) }
        var dragOffsetPx by remember { mutableFloatStateOf(0f) }
        var isDismissing by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            slideProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = if (slowAndSmooth) 400 else 300,
                    easing = SheetOpenEasing
                )
            )
        }

        fun dismissRightSheetSmoothly(afterDismiss: (() -> Unit)? = null) {
            if (isDismissing) return
            isDismissing = true
            scope.launch {
                try {
                    slideProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = if (slowAndSmooth) 640 else 560,
                            easing = SheetCloseEasing
                        )
                    )
                } finally {
                    latestOnDismissRequest()
                    afterDismiss?.invoke()
                    isDismissing = false
                }
            }
        }

        Dialog(
            onDismissRequest = { dismissRightSheetSmoothly() },
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            val dialogView = LocalView.current
            DisposableEffect(dialogView, properties.shouldDismissOnBackPress) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && properties.shouldDismissOnBackPress) {
                    val dispatcher = dialogView.findOnBackInvokedDispatcher()
                    val callback = OnBackInvokedCallback {
                        dismissRightSheetSmoothly()
                    }
                    dispatcher?.registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                        callback
                    )
                    onDispose {
                        dispatcher?.unregisterOnBackInvokedCallback(callback)
                    }
                } else {
                    onDispose { }
                }
            }

            BackHandler(enabled = !isDismissing && properties.shouldDismissOnBackPress) {
                dismissRightSheetSmoothly()
            }

            Box(modifier = Modifier.fillMaxSize()) {
                // Smoothly fading scrim over the left side; tapping dismisses smoothly
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val dragFraction = (dragOffsetPx / panelWidthPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                            alpha = (slideProgress.value * (1f - dragFraction * 0.75f)).coerceIn(0f, 1f)
                        }
                        .background(scrimColor)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            dismissRightSheetSmoothly()
                        }
                )

                // Right-side modal sheet sliding smoothly from the right edge via GPU graphicsLayer
                val landscapeSheetShape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
                Surface(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(panelWidthDp)
                        .fillMaxHeight()
                        .graphicsLayer {
                            translationX = ((1f - slideProgress.value) * panelWidthPx) + dragOffsetPx.coerceAtLeast(0f)
                        }
                        .pointerInput(panelWidthPx) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (dragOffsetPx > panelWidthPx * 0.28f) {
                                        dismissRightSheetSmoothly()
                                    } else {
                                        dragOffsetPx = 0f
                                    }
                                },
                                onDragCancel = {
                                    dragOffsetPx = 0f
                                },
                                onHorizontalDrag = { _, dragAmount ->
                                    dragOffsetPx = (dragOffsetPx + dragAmount).coerceAtLeast(0f)
                                }
                            )
                        },
                    shape = landscapeSheetShape,
                    color = if (useFrostedGlass) Color.Transparent else containerColor,
                    contentColor = contentColor,
                    tonalElevation = if (useFrostedGlass) 0.dp else tonalElevation,
                    shadowElevation = if (useFrostedGlass) 0.dp else 12.dp
                ) {
                    CompositionLocalProvider(
                        LocalSmoothDismiss provides { afterDismiss -> dismissRightSheetSmoothly(afterDismiss) }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (useFrostedGlass) {
                                        Modifier.frostedSheetGlass(
                                            shape = landscapeSheetShape,
                                            containerColor = containerColor,
                                            frozen = { false },
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .statusBarsPadding()
                                .navigationBarsPadding()
                                .imePadding()
                                .padding(top = 12.dp)
                        ) {
                            content()
                        }
                    }
                    SourceSyncBeaconHost(usePopup = true)
                    PixelToastHost(usePopup = true)
                }
            }
        }
        return
    }

    val sheetId = remember { BottomSheetSceneController.allocateSheetId() }
    var isDismissing by remember { mutableStateOf(false) }
    val hasExpandedRef = remember { BooleanArray(1) }
    val manualCloseProgress = remember { Animatable(0f) }
    var sheetHeightPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(sheetId) {
        BottomSheetSceneController.updateSheetTarget(sheetId, 1f)
    }

    DisposableEffect(sheetId) {
        onDispose {
            BottomSheetSceneController.removeSheet(sheetId)
        }
    }

    fun dismissSmoothly(afterDismiss: (() -> Unit)? = null) {
        if (isDismissing) return
        isDismissing = true
        BottomSheetSceneController.updateSheetTarget(sheetId, 0f)
        scope.launch {
            try {
                if (sheetHeightPx > 0f) {
                    manualCloseProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = if (slowAndSmooth) 640 else 560,
                            easing = SheetCloseEasing
                        )
                    )
                } else if (sheetState.isVisible) {
                    sheetState.hide()
                }
            } catch (_: Throwable) {
            } finally {
                BottomSheetSceneController.removeSheet(sheetId)
                latestOnDismissRequest()
                afterDismiss?.invoke()
                isDismissing = false
            }
        }
    }

    // Observe only discrete SheetValue transitions (not per-frame requireOffset()) so the background
    // zoom spring and ModalBottomSheet spring animate smoothly in parallel without chasing each other.
    LaunchedEffect(sheetState) {
        snapshotFlow { sheetState.currentValue to sheetState.targetValue }
            .distinctUntilChanged()
            .collectLatest { (currentVal, targetVal) ->
                if (currentVal == SheetValue.Expanded || targetVal == SheetValue.Expanded) {
                    hasExpandedRef[0] = true
                }
                if (!isDismissing) {
                    if (hasExpandedRef[0] && targetVal == SheetValue.Hidden) {
                        BottomSheetSceneController.updateSheetTarget(sheetId, 0f)
                    } else {
                        BottomSheetSceneController.updateSheetTarget(sheetId, 1f)
                    }
                }
            }
    }

    val outerMotionScheme = MaterialTheme.motionScheme
    val isClosing = isDismissing || (hasExpandedRef[0] && sheetState.targetValue == SheetValue.Hidden)
    val sheetMotionScheme = when {
        slowAndSmooth && isClosing -> SlowSmoothSheetClosingMotionScheme
        slowAndSmooth -> SlowSmoothSheetMotionScheme
        isClosing -> SmoothSheetClosingMotionScheme
        else -> SmoothSheetMotionScheme
    }

    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme,
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes,
        motionScheme = sheetMotionScheme
    ) {
        ModalBottomSheet(
            onDismissRequest = {
                if (!isDismissing && sheetState.isVisible) {
                    dismissSmoothly()
                } else if (!isDismissing) {
                    BottomSheetSceneController.removeSheet(sheetId)
                    latestOnDismissRequest()
                }
            },
            modifier = modifier
                .onSizeChanged { size ->
                    if (size.height > 0) sheetHeightPx = size.height.toFloat()
                }
                .graphicsLayer {
                    val p = manualCloseProgress.value
                    if (p > 0f && sheetHeightPx > 0f) {
                        translationY = p * sheetHeightPx
                    }
                },
            sheetState = sheetState,
            sheetMaxWidth = sheetMaxWidth,
            shape = shape,
            containerColor = if (useFrostedGlass) Color.Transparent else containerColor,
            contentColor = contentColor,
            tonalElevation = if (useFrostedGlass) 0.dp else tonalElevation,
            scrimColor = scrimColor.copy(alpha = scrimColor.alpha * (1f - manualCloseProgress.value)),
            dragHandle = if (useFrostedGlass) null else dragHandle,
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
            properties = properties,
            content = {
                val dialogView = LocalView.current
                DisposableEffect(dialogView, properties.shouldDismissOnBackPress) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && properties.shouldDismissOnBackPress) {
                        val dispatcher = dialogView.findOnBackInvokedDispatcher()
                        val callback = OnBackInvokedCallback {
                            dismissSmoothly()
                        }
                        dispatcher?.registerOnBackInvokedCallback(
                            OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                            callback
                        )
                        onDispose {
                            dispatcher?.unregisterOnBackInvokedCallback(callback)
                        }
                    } else {
                        onDispose { }
                    }
                }

                BackHandler(enabled = !isDismissing && properties.shouldDismissOnBackPress) {
                    dismissSmoothly()
                }

                MaterialTheme(
                    colorScheme = MaterialTheme.colorScheme,
                    typography = MaterialTheme.typography,
                    shapes = MaterialTheme.shapes,
                    motionScheme = outerMotionScheme
                ) {
                    CompositionLocalProvider(
                        LocalSmoothDismiss provides { afterDismiss -> dismissSmoothly(afterDismiss) }
                    ) {
                        if (useFrostedGlass) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .frostedSheetGlass(
                                        shape = shape,
                                        containerColor = containerColor,
                                        frozen = { false },
                                    )
                            ) {
                                if (dragHandle != null) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        dragHandle()
                                    }
                                }
                                content()
                            }
                        } else {
                            content()
                        }
                    }
                    SourceSyncBeaconHost(usePopup = true)
                    PixelToastHost(usePopup = true)
                }
            }
        )
    }
}
