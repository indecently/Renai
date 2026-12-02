package com.birkneo.Renai.ui.personalization.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import com.birkneo.Renai.ui.personalization.engine.PolkaDotEngine
import com.birkneo.Renai.ui.personalization.model.*
import com.birkneo.Renai.ui.theme.LocalRenaiInferenceActive
import com.birkneo.Renai.ui.theme.RenaiMotion
import kotlinx.coroutines.isActive

@Composable
fun PersonalizationBackground(
    config: PersonalizationConfig,
    modifier: Modifier = Modifier,
    enableTouchRipples: Boolean = true,
    legibilityShield: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val engine = remember { PolkaDotEngine.shared }
    val isInferenceActive by rememberUpdatedState(LocalRenaiInferenceActive.current)
    var frameNanos by remember { mutableLongStateOf(System.nanoTime()) }
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    val systemDark = isSystemInDarkTheme()
    val particleBackground = if (config.polkaPalette == ColorPalettePreset.SYSTEM) scheme.background.toArgb()
    else if (systemDark) android.graphics.Color.rgb(22, 21, 25) else android.graphics.Color.rgb(250, 247, 252)

    val targetScrimAlpha = config.backgroundScrimAlpha.coerceAtLeast(if (legibilityShield) 0.40f else 0f)
    val animatedScrimAlpha by animateFloatAsState(
        targetValue = targetScrimAlpha,
        animationSpec = tween(durationMillis = 360, easing = RenaiMotion.ExpressiveSpatialEasing),
        label = "BreathingLegibilityScrim"
    )

    LaunchedEffect(config.polkaPalette, scheme.primary, scheme.secondary, scheme.tertiary, scheme.surface) {
        if (config.polkaPalette == ColorPalettePreset.SYSTEM) engine.setSystemColors(
            android.graphics.Color.argb((scheme.primary.alpha * 255).toInt(), (scheme.primary.red * 255).toInt(), (scheme.primary.green * 255).toInt(), (scheme.primary.blue * 255).toInt()),
            android.graphics.Color.argb((scheme.secondary.alpha * 255).toInt(), (scheme.secondary.red * 255).toInt(), (scheme.secondary.green * 255).toInt(), (scheme.secondary.blue * 255).toInt()),
            android.graphics.Color.argb((scheme.tertiary.alpha * 255).toInt(), (scheme.tertiary.red * 255).toInt(), (scheme.tertiary.green * 255).toInt(), (scheme.tertiary.blue * 255).toInt()),
            android.graphics.Color.argb((scheme.surface.alpha * 255).toInt(), (scheme.surface.red * 255).toInt(), (scheme.surface.green * 255).toInt(), (scheme.surface.blue * 255).toInt())
        ) else engine.setPalette(config.polkaPalette)
    }

    Box(modifier.background(androidx.compose.material3.MaterialTheme.colorScheme.background)) {
        when (config.engineType) {
            WallpaperEngineType.POLKA_DOT -> {
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(enableTouchRipples) {
                            detectTapGestures(onPress = { offset ->
                                engine.touch(offset.x, offset.y)
                                tryAwaitRelease()
                                engine.touch(null, null)
                            })
                        }
                        .pointerInput(enableTouchRipples) {
                            detectDragGestures(
                                onDragStart = { engine.touch(it.x, it.y) },
                                onDrag = { change, _ -> engine.touch(change.position.x, change.position.y) },
                                onDragEnd = { engine.touch(null, null) },
                                onDragCancel = { engine.touch(null, null) }
                            )
                        }
                ) {
                    engine.resize(size.width.toInt(), size.height.toInt())
                    engine.draw(
                        drawContext.canvas.nativeCanvas,
                        frameNanos / 1_000_000L,
                        enableTouchRipples && config.polkaRipplesEnabled,
                        particleBackground
                    )
                }
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = animatedScrimAlpha)))
            }
            WallpaperEngineType.STATIC_IMAGE -> {
                val path = config.homeWallpaperUri ?: context.filesDir.resolve("home_wallpaper.jpg").absolutePath
                AsyncImage(
                    model = path,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().blur(16.dp),
                    contentScale = ContentScale.Crop
                )
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = animatedScrimAlpha)))
            }
            WallpaperEngineType.DEFAULT -> Unit
        }
        content()
    }

    LaunchedEffect(lifecycleOwner, config.engineType) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (config.engineType == WallpaperEngineType.POLKA_DOT) {
                var lastEmitNanos = 0L
                while (isActive) {
                    withFrameNanos { now ->
                        // Throttle decorative wallpaper ticks to ~30 FPS during local inference
                        // so LiteRT / GGUF retains maximum CPU/GPU headroom.
                        if (!isInferenceActive || (now - lastEmitNanos) >= 33_000_000L) {
                            lastEmitNanos = now
                            frameNanos = now
                        }
                    }
                }
            }
        }
    }
}
