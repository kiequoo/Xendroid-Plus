package xendroid.compose.ui.x360

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate

private val RingLight = Color(0xFFEDEDED)
private val RingSoft = Color(0xFFCFCFCF)

/**
 * The console's loading ring, drawn here in its greys: a pale arc that fades away behind its head goes round a faint
 * track, and a smaller, thinner one goes round inside it the other way, more slowly. Sized by [modifier] (it is square).
 */
@Composable
internal fun X360LoadingRing(modifier: Modifier = Modifier) {
    val turning = rememberInfiniteTransition(label = "x360-ring")
    val outer by turning.animateFloat(0f, 360f, infiniteRepeatable(tween(1150, easing = LinearEasing), RepeatMode.Restart), label = "x360-ring-outer")
    val inner by turning.animateFloat(360f, 0f, infiniteRepeatable(tween(1700, easing = LinearEasing), RepeatMode.Restart), label = "x360-ring-inner")
    Canvas(modifier) {
        val s = size.minDimension
        val c = Offset(size.width / 2f, size.height / 2f)
        val line = s * 0.075f
        val r = s / 2f - line * 1.4f
        // The faint track the arcs run on.
        drawCircle(Color.White.copy(alpha = 0.14f), radius = r, center = c, style = Stroke(line * 0.5f))
        rotate(outer, c) { tail(c, r, line, 270f, RingLight) }
        rotate(inner, c) { tail(c, r * 0.6f, line * 0.7f, 200f, RingSoft) }
    }
}

/**
 * An arc [sweep] degrees long from the right, clear at its start and full at its head, with a soft glow round it. The
 * gradient goes clear again past the head, not on at full colour: the rounded start of the arc reaches a little behind
 * zero, where a gradient that wrapped round to full colour drew a dot.
 */
private fun DrawScope.tail(c: Offset, r: Float, line: Float, sweep: Float, color: Color) {
    val share = sweep / 360f
    fun brush(alpha: Float) = Brush.sweepGradient(
        0f to Color.Transparent,
        share to color.copy(alpha = alpha),
        1f to Color.Transparent,
        center = c,
    )
    val at = Offset(c.x - r, c.y - r)
    val box = Size(2f * r, 2f * r)
    drawArc(brush(0.16f), 0f, sweep, false, at, box, style = Stroke(line * 2.2f, cap = StrokeCap.Round))
    drawArc(brush(1f), 0f, sweep, false, at, box, style = Stroke(line, cap = StrokeCap.Round))
}
