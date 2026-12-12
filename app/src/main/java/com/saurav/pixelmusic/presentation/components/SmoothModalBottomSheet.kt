package com.saurav.pixelmusic.presentation.components

import android.content.res.Configuration
import android.os.Build
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ModalBottomSheetProperties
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.saurav.pixelmusic.ui.liquidglass.LocalGlassEffectConfig
import com.saurav.pixelmusic.ui.liquidglass.frostedSheetGlass
import com.saurav.pixelmusic.ui.liquidglass.isGlassAllowed
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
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
 * PixelMusic bottom sheet motion constants.
 * Uses a single normalized offset (1f = off-screen below, 0f = fully open) so every sheet
 * shares the same physical feel regardless of its content height.
 */
private const val MaxSheetHeightFraction = 0.86f
private const val FlingCloseThresholdPxPerSec = 1200f
private const val DragCloseThresholdFraction = 0.35f
private const val MaxScrimAlpha = 0.50f

private val PixelSheetOpenSpring = spring<Float>(
    dampingRatio = 0.92f,
    stiffness = 340f,
    visibilityThreshold = 0.0005f
)

private val PixelSheetSlowOpenSpring = spring<Float>(
    dampingRatio = 0.94f,
    stiffness = 240f,
    visibilityThreshold = 0.0005f
)

private val PixelSheetCloseSpring = spring<Float>(
    dampingRatio = 0.92f,
    stiffness = 260f,
    visibilityThreshold = 0.0005f
)

private val PixelSheetSlowCloseSpring = spring<Float>(
    dampingRatio = 0.94f,
    stiffness = 200f,
    visibilityThreshold = 0.0005f
)

val SmoothBottomSheetOpenSpec: FiniteAnimationSpec<Float> = tween(
    durationMillis = 320,
    easing = SheetOpenEasing
)

val SmoothBottomSheetCloseSpec: FiniteAnimationSpec<Float> = tween(
    durationMillis = 560,
    easing = SheetCloseEasing
)

/**
 * Pre-allocated rounded shapes (0.dp .. 28.dp in 0.5.dp steps) so the receding background
 * in MainActivity never allocates per-frame Shape objects during sheet motion.
 */
const val BottomSheetBackdropMaxStep: Int = 56

val BottomSheetBackdropShapes: Array<RoundedCornerShape> =
    Array(BottomSheetBackdropMaxStep + 1) { step ->
        RoundedCornerShape((step * 0.5f).dp)
    }

/**
 * Coordinates the live background recede / rounded-corner animation in
 * [com.saurav.pixelmusic.MainActivity] whenever any [SmoothModalBottomSheet]
 * opens, is dragged, or closes.
 *
 * [livePresence] is updated continuously (0f = closed, 1f = fully open) and read
 * strictly inside `graphicsLayer` in MainActivity so zero root recompositions occur.
 */
object BottomSheetSceneController {
    private val nextId = AtomicInteger(1)
    private val activeSheetPresence = HashMap<Int, Float>()

    var livePresence by mutableFloatStateOf(0f)
        private set

    fun allocateSheetId(): Int = nextId.getAndIncrement()

    fun updateSheetPresence(id: Int, presence: Float) {
        val clamped = presence.coerceIn(0f, 1f)
        activeSheetPresence[id] = clamped
        recomputePresence()
    }

    fun updateSheetTarget(id: Int, fraction: Float) {
        updateSheetPresence(id, fraction)
    }

    fun removeSheet(id: Int) {
        if (activeSheetPresence.remove(id) != null) {
            recomputePresence()
        }
    }

    private fun recomputePresence() {
        var maxVal = 0f
        for (v in activeSheetPresence.values) {
            if (v > maxVal) maxVal = v
        }
        livePresence = maxVal
    }
}

/**
 * Compatibility state holder exposing [BottomSheetSceneController.livePresence].
 */
@Composable
fun rememberBottomSheetZoomProgress(): State<Float> {
    return remember { derivedStateOf { BottomSheetSceneController.livePresence } }
}

/**
 * PixelMusic's custom full-screen [Dialog]-backed modal bottom sheet.
 *
 * Built for PixelMusic with:
 * - Single fractional offset (1f -> 0f) so short and tall sheets animate with identical timing
 * - Entrance held until measured and drawn once off-screen (eliminating first-frame pop)
 * - Continuous drag + nested-scroll handoff with release velocity carried directly into the settle spring
 * - Interruptible entrance (grabbing mid-open takes over seamlessly) and uninterruptible exit
 * - Live background recede (`livePresence`) driving MainActivity's `graphicsLayer` with zero recomposition
 * - Existing frosted glass appearance (`frostedSheetGlass`) preserved untouched when Liquid Glass is active
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SmoothModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER")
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
    @Suppress("UNUSED_PARAMETER")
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

    val openSpring = if (slowAndSmooth) PixelSheetSlowOpenSpring else PixelSheetOpenSpring
    val closeSpring = if (slowAndSmooth) PixelSheetSlowCloseSpring else PixelSheetCloseSpring

    // In landscape mode, present bottom sheets as a GPU-driven right-side modal panel.
    if (isLandscape) {
        val density = LocalDensity.current
        val panelWidthDp = (configuration.screenWidthDp.dp * 0.50f).coerceIn(320.dp, 460.dp)
        val panelWidthPx = with(density) { panelWidthDp.toPx() }
        val offset = remember { Animatable(1f) }
        var isDismissing by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            withFrameNanos { }
            if (!isDismissing) {
                offset.animateTo(targetValue = 0f, animationSpec = openSpring)
            }
        }

        fun dismissRightSheetSmoothly(
            initialVelocity: Float = 0f,
            afterDismiss: (() -> Unit)? = null
        ) {
            if (isDismissing) return
            isDismissing = true
            scope.launch {
                try {
                    offset.animateTo(
                        targetValue = 1f,
                        animationSpec = closeSpring,
                        initialVelocity = initialVelocity
                    )
                } finally {
                    latestOnDismissRequest()
                    afterDismiss?.invoke()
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
            DisposableEffect(dialogView) {
                (dialogView.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
                onDispose { }
            }

            DisposableEffect(dialogView, properties.shouldDismissOnBackPress) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && properties.shouldDismissOnBackPress) {
                    val dispatcher = dialogView.findOnBackInvokedDispatcher()
                    val callback = OnBackInvokedCallback { dismissRightSheetSmoothly() }
                    dispatcher?.registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                        callback
                    )
                    onDispose { dispatcher?.unregisterOnBackInvokedCallback(callback) }
                } else {
                    onDispose { }
                }
            }

            BackHandler(enabled = !isDismissing && properties.shouldDismissOnBackPress) {
                dismissRightSheetSmoothly()
            }

            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val presence = (1f - offset.value).coerceIn(0f, 1f)
                            alpha = MaxScrimAlpha * presence
                        }
                        .background(Color.Black)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (!isDismissing) dismissRightSheetSmoothly()
                        }
                )

                val landscapeSheetShape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
                Surface(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(panelWidthDp)
                        .fillMaxHeight()
                        .graphicsLayer {
                            translationX = offset.value * panelWidthPx
                        }
                        .pointerInput(panelWidthPx) {
                            val tracker = VelocityTracker()
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    if (!isDismissing) {
                                        tracker.resetTracking()
                                        scope.launch { offset.stop() }
                                    }
                                },
                                onDragEnd = {
                                    if (!isDismissing) {
                                        val vx = tracker.calculateVelocity().x
                                        val travel = panelWidthPx.coerceAtLeast(1f)
                                        val normalizedVel = (vx / travel).coerceIn(-12f, 12f)
                                        val shouldClose = vx > FlingCloseThresholdPxPerSec ||
                                            (offset.value > DragCloseThresholdFraction && vx > -FlingCloseThresholdPxPerSec * 0.5f)
                                        if (shouldClose) {
                                            dismissRightSheetSmoothly(initialVelocity = normalizedVel.coerceAtLeast(0f))
                                        } else {
                                            scope.launch {
                                                offset.animateTo(
                                                    targetValue = 0f,
                                                    animationSpec = openSpring,
                                                    initialVelocity = normalizedVel
                                                )
                                            }
                                        }
                                    }
                                },
                                onDragCancel = {
                                    if (!isDismissing) {
                                        scope.launch { offset.animateTo(0f, animationSpec = openSpring) }
                                    }
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    if (!isDismissing) {
                                        tracker.addPosition(change.uptimeMillis, change.position)
                                        val travel = panelWidthPx.coerceAtLeast(1f)
                                        val next = (offset.value + dragAmount / travel).coerceIn(0f, 1f)
                                        scope.launch { offset.snapTo(next) }
                                    }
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
                        LocalSmoothDismiss provides { afterDismiss ->
                            dismissRightSheetSmoothly(afterDismiss = afterDismiss)
                        }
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

    // Portrait mode: custom full-screen Dialog sheet engine with live background recede.
    val sheetId = remember { BottomSheetSceneController.allocateSheetId() }
    val offset = remember { Animatable(1f) }
    var sheetHeightPx by remember { mutableFloatStateOf(0f) }
    var isDismissing by remember { mutableStateOf(false) }

    // Stream live sheet presence directly into BottomSheetSceneController for MainActivity's
    // zero-recomposition graphicsLayer backdrop recede.
    LaunchedEffect(sheetId) {
        snapshotFlow { offset.value }
            .collectLatest { currentOffset ->
                val presence = if (sheetHeightPx > 0f) {
                    (1f - currentOffset).coerceIn(0f, 1f)
                } else {
                    0f
                }
                BottomSheetSceneController.updateSheetPresence(sheetId, presence)
            }
    }

    DisposableEffect(sheetId) {
        onDispose {
            BottomSheetSceneController.removeSheet(sheetId)
        }
    }

    // Hold entrance until the sheet is measured and drawn once off-screen so it rises cleanly
    // from below the viewport without a first-frame pop.
    LaunchedEffect(Unit) {
        snapshotFlow { sheetHeightPx }.first { it > 0f }
        withFrameNanos { }
        if (!isDismissing) {
            offset.animateTo(
                targetValue = 0f,
                animationSpec = openSpring
            )
        }
    }

    fun dismissSmoothly(
        initialVelocity: Float = 0f,
        afterDismiss: (() -> Unit)? = null
    ) {
        if (isDismissing) return
        isDismissing = true
        scope.launch {
            try {
                offset.animateTo(
                    targetValue = 1f,
                    animationSpec = closeSpring,
                    initialVelocity = initialVelocity
                )
            } catch (_: Throwable) {
            } finally {
                BottomSheetSceneController.removeSheet(sheetId)
                latestOnDismissRequest()
                afterDismiss?.invoke()
            }
        }
    }

    fun settleFromDrag(velocityYPxPerSec: Float) {
        if (isDismissing) return
        val travel = sheetHeightPx.coerceAtLeast(1f)
        val normalizedVelocity = (velocityYPxPerSec / travel).coerceIn(-12f, 12f)
        val shouldClose = velocityYPxPerSec > FlingCloseThresholdPxPerSec ||
            (offset.value > DragCloseThresholdFraction && velocityYPxPerSec > -FlingCloseThresholdPxPerSec * 0.5f)
        if (shouldClose) {
            dismissSmoothly(initialVelocity = normalizedVelocity.coerceAtLeast(0f))
        } else {
            scope.launch {
                offset.animateTo(
                    targetValue = 0f,
                    animationSpec = openSpring,
                    initialVelocity = normalizedVelocity
                )
            }
        }
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (isDismissing || source != NestedScrollSource.UserInput) return Offset.Zero
                // While the sheet is partially pulled down, upward drags restore the sheet first
                // before the inner scrollable list resumes scrolling.
                if (available.y < 0f && offset.value > 0f && sheetHeightPx > 0f) {
                    val currentPx = offset.value * sheetHeightPx
                    val consumedY = available.y.coerceAtLeast(-currentPx)
                    val nextOffset = ((currentPx + consumedY) / sheetHeightPx).coerceIn(0f, 1f)
                    scope.launch { offset.snapTo(nextOffset) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (isDismissing || source != NestedScrollSource.UserInput) return Offset.Zero
                // Downward overscroll when inner list is at top pulls the sheet down seamlessly.
                if (available.y > 0f && sheetHeightPx > 0f) {
                    val nextOffset = (offset.value + available.y / sheetHeightPx).coerceIn(0f, 1f)
                    scope.launch {
                        if (offset.isRunning) offset.stop()
                        offset.snapTo(nextOffset)
                    }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!isDismissing && offset.value > 0f) {
                    settleFromDrag(available.y)
                    return Velocity(0f, available.y)
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!isDismissing && offset.value > 0f) {
                    settleFromDrag(available.y)
                    return Velocity(0f, available.y)
                }
                return Velocity.Zero
            }
        }
    }

    val maxSheetHeightDp = (configuration.screenHeightDp * MaxSheetHeightFraction).dp

    Dialog(
        onDismissRequest = {
            if (!isDismissing) dismissSmoothly()
        },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogView = LocalView.current
        DisposableEffect(dialogView) {
            (dialogView.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
            onDispose { }
        }

        DisposableEffect(dialogView, properties.shouldDismissOnBackPress) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && properties.shouldDismissOnBackPress) {
                val dispatcher = dialogView.findOnBackInvokedDispatcher()
                val callback = OnBackInvokedCallback { dismissSmoothly() }
                dispatcher?.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    callback
                )
                onDispose { dispatcher?.unregisterOnBackInvokedCallback(callback) }
            } else {
                onDispose { }
            }
        }

        BackHandler(enabled = !isDismissing && properties.shouldDismissOnBackPress) {
            dismissSmoothly()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
        ) {
            // Live-synced dim scrim inside the Dialog (alpha tracks presence 0f..0.50f in graphicsLayer).
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val presence = if (sheetHeightPx > 0f) {
                            (1f - offset.value).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        alpha = MaxScrimAlpha * presence
                    }
                    .background(Color.Black)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (!isDismissing) dismissSmoothly()
                    }
            )

            // Sheet surface aligned to bottom edge; translated purely on the GPU via graphicsLayer.
            Box(
                modifier = modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = sheetMaxWidth)
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeightDp)
                    .onSizeChanged { size ->
                        if (size.height > 0) {
                            sheetHeightPx = size.height.toFloat()
                        }
                    }
                    .graphicsLayer {
                        val h = sheetHeightPx
                        if (h <= 0f) {
                            // Keep invisible until measured so first frame never flashes in place.
                            alpha = 0f
                        } else {
                            alpha = 1f
                            translationY = offset.value * h
                        }
                    }
                    .nestedScroll(nestedScrollConnection)
                    .pointerInput(Unit) {
                        val tracker = VelocityTracker()
                        detectVerticalDragGestures(
                            onDragStart = {
                                if (!isDismissing) {
                                    tracker.resetTracking()
                                    scope.launch { offset.stop() }
                                }
                            },
                            onDragEnd = {
                                if (!isDismissing) {
                                    settleFromDrag(tracker.calculateVelocity().y)
                                }
                            },
                            onDragCancel = {
                                if (!isDismissing) {
                                    settleFromDrag(0f)
                                }
                            },
                            onVerticalDrag = { change, dragAmount ->
                                if (!isDismissing && sheetHeightPx > 0f) {
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    val next = (offset.value + dragAmount / sheetHeightPx).coerceIn(0f, 1f)
                                    scope.launch { offset.snapTo(next) }
                                }
                            }
                        )
                    }
            ) {
                CompositionLocalProvider(
                    LocalSmoothDismiss provides { afterDismiss ->
                        dismissSmoothly(afterDismiss = afterDismiss)
                    }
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
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = shape,
                            color = containerColor,
                            contentColor = contentColor,
                            tonalElevation = tonalElevation,
                            shadowElevation = 0.dp
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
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
                        }
                    }
                }
                SourceSyncBeaconHost(usePopup = true)
                PixelToastHost(usePopup = true)
            }
        }
    }
}
