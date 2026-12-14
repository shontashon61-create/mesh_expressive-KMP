package ru.mesh.expressive.ui.theme

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val ice = Color(0xFFE0F4FF)
private val amber = Color(0xFFFFCF81)
private val mint = Color(0xFF98F1D3)
private val berry = Color(0xFFFF927F)
private val spruce = Color(0xFF0A514C)
private val twilight = Brush.verticalGradient(listOf(Color(0xFF0D2142), Color(0xFF285A76)))

// A dedicated strip, never a layer over a control. Only the welcome instance has a clock.
@Composable
internal fun WinterScene(modifier: Modifier, moving: Boolean = false) {
    val progress = if (moving) {
        rememberInfiniteTransition(label = "Welcome snow").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(16000, easing = LinearEasing)),
            label = "Snowfall"
        )
    } else null
    Canvas(modifier.clip(RoundedCornerShape(18.dp))) {
        val w = size.width
        val h = size.height
        val unit = minOf(h, w / 3f)
        if (unit <= 0f) return@Canvas
        drawRect(twilight)
        // Snowbanks and the far ridge.
        drawOval(Color(0xFF5C8EAB), Offset(-w * .25f, h * .61f), Size(w * 1.1f, h * .98f))
        drawOval(Color(0xFFC1DDEC), Offset(w * .24f, h * .67f), Size(w, h * .73f))
        drawOval(ice, Offset(-w * .22f, h * .83f), Size(w * 1.25f, h * .5f))
        for (i in 0..8) {
            val x = i * w / 8f
            if (i != 4) fir(x, h * .81f, unit * (.29f + (i * 3 % 5) * .029f), false)
        }
        cottage(w * .5f, h * .88f, unit * .39f)
        fir(w * .14f, h * .95f, unit * .66f, true)
        fir(w * .265f, h * .91f, unit * .42f, true)
        fir(w * .78f, h * .93f, unit * .61f, true)
        fir(w * .9f, h * .97f, unit * .46f, false)
        garland(w, unit)
        snow(progress?.value ?: 0f, unit)
    }
}

private fun DrawScope.light(x: Float, y: Float, r: Float, color: Color) {
    val center = Offset(x, y)
    drawCircle(color.copy(alpha = .14f), r * 2.8f, center)
    drawCircle(color, r, center)
    drawCircle(Color.White.copy(alpha = .72f), r * .38f, center)
}

private fun DrawScope.garland(width: Float, u: Float) {
    fun point(f: Float) = Offset(width * f, (.035f + .135f * sin(f * 2f * PI.toFloat()).let { it * it }) * u)
    val bulbs = (width / (u * .28f)).toInt().coerceIn(12, 42)
    for (i in 1..bulbs) {
        val p = point(i.toFloat() / bulbs)
        drawLine(Color(0xFF8DAFB6), point((i - 1f) / bulbs), p, u * .012f)
        val color = when (i % 4) { 0 -> mint; 1 -> amber; 2 -> berry; else -> ice }
        light(p.x, p.y + u * .018f, u * .023f, color)
    }
}

private fun DrawScope.fir(x: Float, y: Float, h: Float, festive: Boolean) {
    for (i in 2 downTo 0) {
        val top = y - h + h * i * .224f
        val half = h * (.19f + i * .073f)
        val low = top + h * .48f
        val bough = Path().apply {
            moveTo(x, top)
            lineTo(x + half, low)
            quadraticTo(x, low + .07f * h, x - half, low)
            close()
        }
        drawPath(bough, if (!festive) Color(0xFF1E5965) else if (i == 0) Color(0xFF297D6B) else spruce)
        drawLine(ice, Offset(x - half, low), Offset(x + half, low), .036f * h, StrokeCap.Round)
        if (festive) {
            val sign = if (i == 1) -1 else 1
            light(x + sign * half * .46f, low - h * .09f, h * .033f, amber)
            light(x - sign * half * .35f, low - h * .153f, h * .032f, if (i == 2) berry else mint)
        }
    }
    if (festive) {
        val star = Path()
        for (i in 0..9) {
            val a = i * PI / 5.0 - PI / 2
            val radius = if (i % 2 == 0) h * .102f else h * .048f
            val px = x + radius * cos(a).toFloat()
            val py = y - h + radius * sin(a).toFloat()
            if (i == 0) star.moveTo(px, py) else star.lineTo(px, py)
        }
        star.close()
        drawPath(star, amber)
    }
}

private fun DrawScope.cottage(x: Float, y: Float, h: Float) {
    drawRect(Color(0xFF884641), Offset(x - h * .52f, y - h * .6f), Size(h * 1.04f, h * .6f))
    val roof = Path().apply {
        moveTo(x - h * .7f, y - h * .53f)
        lineTo(x, y - h * 1.1f)
        lineTo(x + h * .7f, y - h * .53f)
        close()
    }
    drawPath(roof, ice)
    for (i in -1..1) {
        val px = x + i * h * .34f
        drawRect(amber, Offset(px - h * .083f, y - h * .385f), Size(h * .166f, h * .22f))
        light(px, y - h * .275f, h * .078f, amber)
    }
}

private fun DrawScope.snow(phase: Float, u: Float) {
    // Deterministic paths; integer vertical cycles avoid a jump when the clock wraps.
    for (i in 0 until 29) {
        val v = ((i * 37 % 31) / 31f + phase * (1 + i % 2)) % 1f
        val x = size.width * ((i * 71 % 101) / 101f) + .04f * u * sin(2 * PI * phase + i).toFloat()
        val y = size.height * v
        val alpha = (minOf(v, 1f - v) * 9f).coerceIn(0f, .86f)
        val color = ice.copy(alpha = alpha)
        if (i % 7 == 0) {
            for (j in 0..2) {
                val angle = j * PI / 3.0
                val delta = Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (u * .043f)
                drawLine(color, Offset(x, y) - delta, Offset(x, y) + delta, u * .012f, StrokeCap.Round)
            }
        } else drawCircle(color, u * (.009f + (i % 3) * .003f), Offset(x, y))
    }
}
