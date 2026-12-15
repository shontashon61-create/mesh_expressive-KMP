package ru.mesh.expressive.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max

class ThemeRevealController(
    private val onTrigger: (Offset?, () -> Unit) -> Unit
) {
    fun reveal(origin: Offset? = null, onApply: () -> Unit) {
        onTrigger(origin, onApply)
    }
}

val LocalThemeReveal = staticCompositionLocalOf<ThemeRevealController?> { null }

@Composable
fun ThemeRevealHost(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    if (ru.mesh.expressive.ui.platform.isDesktopPlatform()) {
        Box(modifier = modifier.fillMaxSize()) {
            content()
        }
        return
    }
    val graphicsLayer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    var snapshotBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var revealOrigin by remember { mutableStateOf(Offset.Zero) }
    var hostSize by remember { mutableStateOf(IntSize.Zero) }
    val revealProgress = remember { Animatable(0f) }
    var isCapturing by remember { mutableStateOf(false) }

    val controller = remember(graphicsLayer, scope) {
        ThemeRevealController { origin, onApply ->
            if (isCapturing || hostSize.width <= 0 || hostSize.height <= 0) {
                onApply()
                return@ThemeRevealController
            }
            isCapturing = true
            scope.launch {
                try {
                    val bmp = try {
                        graphicsLayer.toImageBitmap()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        onApply()
                        return@launch
                    }
                    revealOrigin = origin ?: Offset(hostSize.width * 0.5f, hostSize.height * 0.5f)
                    snapshotBitmap = bmp
                    revealProgress.snapTo(0f)
                    onApply()
                    repeat(2) { withFrameNanos { } }
                    revealProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = 520,
                            easing = CubicBezierEasing(0.22f, 0.0f, 0.0f, 1.0f)
                        )
                    )
                } finally {
                    snapshotBitmap = null
                    isCapturing = false
                }
            }
        }
    }

    CompositionLocalProvider(LocalThemeReveal provides controller) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .onSizeChanged { hostSize = it }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        graphicsLayer.record {
                            this@drawWithContent.drawContent()
                        }
                        drawLayer(graphicsLayer)
                    }
            ) {
                content()
            }

            val snap = snapshotBitmap
            if (snap != null) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                ) {
                    val progress = revealProgress.value.coerceIn(0f, 1f)
                    drawImage(
                        image = snap,
                        dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))
                    )
                    if (progress > 0f) {
                        val maxRadius = hypot(
                            max(revealOrigin.x, size.width - revealOrigin.x),
                            max(revealOrigin.y, size.height - revealOrigin.y)
                        ) * 1.12f
                        val radius = (maxRadius * progress).coerceAtLeast(1f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                0.0f to Color.Black,
                                0.85f to Color.Black,
                                1.0f to Color.Transparent,
                                center = revealOrigin,
                                radius = radius
                            ),
                            radius = radius,
                            center = revealOrigin,
                            blendMode = BlendMode.DstOut
                        )
                    }
                }
            }
        }
    }
}
