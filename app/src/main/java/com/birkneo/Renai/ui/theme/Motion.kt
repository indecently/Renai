package com.birkneo.Renai.ui.theme

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Ambient holder for the root [SharedTransitionScope] enabling Capsule-to-Window
 * container transforms across screens without deep parameter drilling.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalRenaiSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

/**
 * Centralized shared element keys for Renai's Morphing Island Architecture.
 */
object RenaiSharedKeys {
    fun sessionContainer(sessionId: String): String = "renai_session_container_$sessionId"
    fun sessionHeaderIsland(sessionId: String): String = "renai_session_header_island_$sessionId"
    fun sessionTitle(sessionId: String): String = "renai_session_title_$sessionId"
    fun chatSettingsIsland(sessionId: String): String = "renai_chat_settings_island_$sessionId"
    fun voiceCallCapsule(sessionId: String): String = "renai_voice_call_capsule_$sessionId"
    const val GlobalSettingsPill: String = "renai_global_settings_pill"
    const val NewChatFabCapsule: String = "renai_new_chat_fab_capsule"
}

/**
 * Unified Material 3 Expressive Motion Tokens tailored for Renai's
 * SmoothPillyPilly capsule geometry and 120Hz mobile displays.
 */
object RenaiMotion {
    val ExpressiveSpatialEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
    val ExpressiveExitEasing = CubicBezierEasing(0.35f, 0.0f, 0.15f, 1.0f)

    /**
     * Authoritative container morph spring used when a 40.dp session pill
     * unrolls its geometry into the full Chat window (and folds back on pop).
     */
    val ContainerMorphBoundsSpring: FiniteAnimationSpec<Rect> = spring(
        dampingRatio = 0.82f,
        stiffness = 340f,
        visibilityThreshold = Rect.VisibilityThreshold
    )

    /**
     * Expressive spatial spring for floating islands, message sprouting, and sheet expansion.
     */
    fun <T> emphasizedSpring(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.80f,
        stiffness = 360f
    )

    /**
     * Playful tactile bounce for pill presses, Thinking chip activation, and FAB cascades.
     */
    fun <T> expressiveBounceSpring(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.64f,
        stiffness = 440f
    )

    /**
     * LazyList item placement & reordering spring.
     */
    val ItemPlacementSpring: FiniteAnimationSpec<IntOffset> = spring(
        dampingRatio = 0.82f,
        stiffness = 380f,
        visibilityThreshold = IntOffset.VisibilityThreshold
    )

    val ItemFadeInSpec: FiniteAnimationSpec<Float> = tween(
        durationMillis = 240,
        easing = ExpressiveSpatialEasing
    )

    val ItemFadeOutSpec: FiniteAnimationSpec<Float> = tween(
        durationMillis = 160,
        easing = FastOutSlowInEasing
    )

    val FluidSizeSpring: FiniteAnimationSpec<IntSize> = spring(
        dampingRatio = 0.84f,
        stiffness = 400f,
        visibilityThreshold = IntSize.VisibilityThreshold
    )

    /**
     * Root scene-level forward transition for [androidx.navigation3.ui.NavDisplay].
     * Works alongside [SharedTransitionScope.sharedBounds] to create depth parallax
     * while the active capsule morphs into the foreground window.
     */
    fun <T : Any> forwardTransitionSpec(): AnimatedContentTransitionScope<Scene<T>>.() -> ContentTransform = {
        val enter = fadeIn(
            animationSpec = tween(durationMillis = 220, easing = ExpressiveSpatialEasing)
        ) + scaleIn(
            initialScale = 0.92f,
            transformOrigin = TransformOrigin(0.5f, 0.55f),
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 360f)
        ) + slideInVertically(
            initialOffsetY = { fullHeight -> fullHeight / 12 },
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 360f)
        )

        val exit = scaleOut(
            targetScale = 0.94f,
            transformOrigin = TransformOrigin(0.5f, 0.45f),
            animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f)
        ) + fadeOut(
            targetAlpha = 0.85f,
            animationSpec = tween(durationMillis = 320, easing = ExpressiveExitEasing)
        )

        ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            targetContentZIndex = 1f,
            sizeTransform = SizeTransform(clip = false)
        )
    }

    /**
     * Root scene-level pop/back transition: folds and contracts the active window
     * back down into the underlying archipelago of capsules.
     */
    fun <T : Any> popTransitionSpec(): AnimatedContentTransitionScope<Scene<T>>.() -> ContentTransform = {
        val enter = scaleIn(
            initialScale = 0.94f,
            transformOrigin = TransformOrigin(0.5f, 0.45f),
            animationSpec = spring(dampingRatio = 0.84f, stiffness = 360f)
        ) + fadeIn(
            initialAlpha = 0.85f,
            animationSpec = tween(durationMillis = 180, easing = ExpressiveSpatialEasing)
        )

        val exit = scaleOut(
            targetScale = 0.86f,
            transformOrigin = TransformOrigin(0.5f, 0.60f),
            animationSpec = spring(dampingRatio = 0.84f, stiffness = 380f)
        ) + slideOutVertically(
            targetOffsetY = { fullHeight -> fullHeight / 10 },
            animationSpec = spring(dampingRatio = 0.84f, stiffness = 380f)
        ) + fadeOut(
            animationSpec = tween(durationMillis = 220, easing = ExpressiveExitEasing)
        )

        ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            targetContentZIndex = -1f,
            sizeTransform = SizeTransform(clip = false)
        )
    }

    /**
     * Predictive Back gesture transition: tracks the user's swipe progress smoothly,
     * squashing the active window into a rounded capsule before snapping back into the list.
     */
    fun <T : Any> predictivePopTransitionSpec(): AnimatedContentTransitionScope<Scene<T>>.(Int) -> ContentTransform = { swipeEdge ->
        val horizontalPivot = if (swipeEdge == 0) 0.85f else 0.15f
        val enter = scaleIn(
            initialScale = 0.94f,
            transformOrigin = TransformOrigin(0.5f, 0.5f),
            animationSpec = tween(durationMillis = 280, easing = ExpressiveSpatialEasing)
        ) + fadeIn(
            initialAlpha = 0.85f,
            animationSpec = tween(durationMillis = 180, easing = ExpressiveSpatialEasing)
        )

        val exit = scaleOut(
            targetScale = 0.82f,
            transformOrigin = TransformOrigin(horizontalPivot, 0.55f),
            animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
        ) + slideOutVertically(
            targetOffsetY = { fullHeight -> fullHeight / 12 },
            animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
        ) + fadeOut(
            animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
        )

        ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            targetContentZIndex = -1f,
            sizeTransform = SizeTransform(clip = false)
        )
    }

    /**
     * Specialized transition for Settings / ChatSettings sheets blooming from header pills.
     * Keeps the underlying screen opaque (`targetAlpha = 0.92f`) while scaling it back in depth
     * so the window background is NEVER exposed and zero white flash can occur.
     */
    fun <T : Any> settingsSheetTransitionSpec(): Map<String, Any> =
        androidx.navigation3.ui.NavDisplay.transitionSpec {
            val enter = fadeIn(tween(180, easing = ExpressiveSpatialEasing)) +
                scaleIn(
                    initialScale = 0.92f,
                    transformOrigin = TransformOrigin(0.85f, 0.08f),
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f)
                ) +
                slideInVertically(
                    initialOffsetY = { it / 16 },
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f)
                )
            val exit = scaleOut(
                targetScale = 0.95f,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 380f)
            ) + fadeOut(
                targetAlpha = 0.92f,
                animationSpec = tween(260, easing = ExpressiveExitEasing)
            )
            ContentTransform(
                targetContentEnter = enter,
                initialContentExit = exit,
                targetContentZIndex = 2f,
                sizeTransform = SizeTransform(clip = false)
            )
        } + androidx.navigation3.ui.NavDisplay.popTransitionSpec {
            val enter = scaleIn(
                initialScale = 0.95f,
                animationSpec = spring(dampingRatio = 0.85f, stiffness = 380f)
            ) + fadeIn(
                initialAlpha = 0.92f,
                animationSpec = tween(160, easing = ExpressiveSpatialEasing)
            )
            val exit = scaleOut(
                targetScale = 0.90f,
                transformOrigin = TransformOrigin(0.85f, 0.08f),
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 400f)
            ) + slideOutVertically(
                targetOffsetY = { it / 14 },
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 400f)
            ) + fadeOut(tween(190, easing = ExpressiveExitEasing))
            ContentTransform(
                targetContentEnter = enter,
                initialContentExit = exit,
                targetContentZIndex = -1f,
                sizeTransform = SizeTransform(clip = false)
            )
        } + androidx.navigation3.ui.NavDisplay.predictivePopTransitionSpec { swipeEdge ->
            val horizontalPivot = if (swipeEdge == 0) 0.85f else 0.15f
            val enter = scaleIn(
                initialScale = 0.95f,
                animationSpec = tween(260, easing = ExpressiveSpatialEasing)
            ) + fadeIn(
                initialAlpha = 0.92f,
                animationSpec = tween(160, easing = ExpressiveSpatialEasing)
            )
            val exit = scaleOut(
                targetScale = 0.86f,
                transformOrigin = TransformOrigin(horizontalPivot, 0.25f),
                animationSpec = tween(260, easing = FastOutSlowInEasing)
            ) + slideOutVertically(
                targetOffsetY = { it / 14 },
                animationSpec = tween(260, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(220, easing = FastOutSlowInEasing))
            ContentTransform(
                targetContentEnter = enter,
                initialContentExit = exit,
                targetContentZIndex = -1f,
                sizeTransform = SizeTransform(clip = false)
            )
        }

    /**
     * Specialized atmospheric bloom transition for Voice Call screen expanding from the mic capsule.
     */
    fun <T : Any> voiceCallBloomTransitionSpec(): Map<String, Any> =
        androidx.navigation3.ui.NavDisplay.transitionSpec {
            val enter = fadeIn(tween(320, easing = ExpressiveSpatialEasing)) +
                scaleIn(
                    initialScale = 0.78f,
                    transformOrigin = TransformOrigin(0.88f, 0.92f),
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 320f)
                )
            val exit = scaleOut(
                targetScale = 0.95f,
                animationSpec = spring(dampingRatio = 0.85f, stiffness = 360f)
            ) + fadeOut(tween(240))
            (enter togetherWith exit).apply { targetContentZIndex = 3f }
        } + androidx.navigation3.ui.NavDisplay.popTransitionSpec {
            val enter = scaleIn(
                initialScale = 0.95f,
                animationSpec = spring(dampingRatio = 0.85f, stiffness = 360f)
            ) + fadeIn(tween(240))
            val exit = scaleOut(
                targetScale = 0.76f,
                transformOrigin = TransformOrigin(0.88f, 0.92f),
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 360f)
            ) + fadeOut(tween(220))
            (enter togetherWith exit).apply { targetContentZIndex = -1f }
        }
}

/**
 * Binds a composable's bounds into the active [SharedTransitionScope] & [LocalNavAnimatedContentScope]
 * so that a capsule pill physically unrolls and morphs into a target window or floating island.
 * Uses [SharedTransitionScope.ResizeMode.ScaleToBounds] so header text and child layouts are
 * measured once at their final lookahead size and never wrap or glitch at narrow pill widths.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.renaiSharedCapsuleBounds(
    key: String,
    clipCornerRadius: Dp = 28.dp,
    zIndexInOverlay: Float = 0f,
    enter: EnterTransition = fadeIn(tween(220, easing = RenaiMotion.ExpressiveSpatialEasing)),
    exit: ExitTransition = fadeOut(tween(160, easing = FastOutSlowInEasing))
): Modifier {
    val sharedScope = LocalRenaiSharedTransitionScope.current ?: return this
    val animatedScope = LocalNavAnimatedContentScope.current
    val clipShape: Shape = remember(clipCornerRadius) { RoundedCornerShape(clipCornerRadius) }

    return with(sharedScope) {
        this@renaiSharedCapsuleBounds.sharedBounds(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = animatedScope,
            enter = enter,
            exit = exit,
            boundsTransform = { _, _ -> RenaiMotion.ContainerMorphBoundsSpring },
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.CenterStart
            ),
            clipInOverlayDuringTransition = OverlayClip(clipShape),
            zIndexInOverlay = zIndexInOverlay
        )
    }
}

/**
 * Forces a child inside a shared bounds container to immediately lay out at its final
 * destination lookahead size, preventing text wrapping or layout reflow glitches during morphs.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.renaiSkipToLookaheadSize(): Modifier {
    val sharedScope = LocalRenaiSharedTransitionScope.current ?: return this
    return with(sharedScope) {
        this@renaiSkipToLookaheadSize.skipToLookaheadSize()
    }
}

/**
 * Choreographs a staggered Material 3 Expressive spring entrance for individual capsule pills
 * (such as Settings sections, Chat Settings cards, and Empty Chat starter pills) when a screen opens.
 */
@Composable
fun Modifier.renaiStaggeredCapsuleEntrance(
    index: Int,
    baseDelayMs: Int = 36,
    initialOffsetYDp: Dp = 36.dp,
    initialScale: Float = 0.91f
): Modifier {
    val offsetPx = with(LocalDensity.current) { initialOffsetYDp.toPx() }
    val progress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        val delayMs = (index.coerceIn(0, 10) * baseDelayMs).toLong()
        if (delayMs > 0L) {
            delay(delayMs)
        }
        progress.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = 0.76f,
                stiffness = 340f
            )
        )
    }

    return this.graphicsLayer {
        val p = progress.value
        alpha = p.coerceIn(0f, 1f)
        translationY = (1f - p) * offsetPx
        val s = initialScale + (1f - initialScale) * p
        scaleX = s
        scaleY = s
    }
}

/**
 * Binds a shared element (such as a session title or avatar badge) that glides
 * between its home capsule pill and the target window's floating header island.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.renaiSharedElement(
    key: String,
    zIndexInOverlay: Float = 1f
): Modifier {
    val sharedScope = LocalRenaiSharedTransitionScope.current ?: return this
    val animatedScope = LocalNavAnimatedContentScope.current

    return with(sharedScope) {
        this@renaiSharedElement.sharedElement(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = animatedScope,
            boundsTransform = { _, _ -> RenaiMotion.ContainerMorphBoundsSpring },
            zIndexInOverlay = zIndexInOverlay
        )
    }
}

/**
 * Adds living physical elasticity to interactive pills and buttons:
 * indents smoothly on touch-down and rebounds with an expressive spring on release,
 * without interfering with child click handlers.
 */
fun Modifier.renaiElasticPress(
    pressedScale: Float = 0.96f,
    enabled: Boolean = true
): Modifier = composed {
    if (!enabled) return@composed this
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = if (isPressed) Spring.DampingRatioNoBouncy else 0.58f,
            stiffness = if (isPressed) 650f else 420f
        ),
        label = "RenaiElasticPressScale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(enabled) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                isPressed = true
                waitForUpOrCancellation(pass = PointerEventPass.Initial)
                isPressed = false
            }
        }
}
