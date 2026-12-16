package xendroid.compose.ui.keymap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import xendroid.compose.ui.design.LocalSideFits
import xendroid.compose.ui.design.Xd
import xendroid.compose.ui.design.focusRing

/**
 * An Xbox 360 controller drawn on the mapping screen and in the controller test, each of the 16
 * game buttons where it sits on the real one. The drawing is laid out on a 900 × 880 grid (the
 * spots are fractions of its width and height); the sticks' presses are the sticks.
 */
object DrawnController {
    const val GRID_W = 900f
    const val GRID_H = 880f
    const val ASPECT = GRID_W / GRID_H

    /** A button's center ([x], [y]) and size ([w] of the width, [h] of the height). */
    data class Spot(val index: Int, val x: Float, val y: Float, val w: Float, val h: Float, val round: Boolean) {
        fun contains(px: Float, py: Float): Boolean {
            val dx = (px - x) / (w / 2f)
            val dy = (py - y) / (h / 2f)
            return if (round) dx * dx + dy * dy <= 1f else kotlin.math.abs(dx) <= 1f && kotlin.math.abs(dy) <= 1f
        }
    }

    private fun spot(index: Int, cx: Float, cy: Float, w: Float, h: Float, round: Boolean = false) =
        Spot(index, cx / GRID_W, cy / GRID_H, w / GRID_W, h / GRID_H, round)

    val SPOTS: List<Spot> = listOf(
        spot(14, 209f, 58f, 218f, 100f),         // LT
        spot(15, 663f, 58f, 218f, 100f),         // RT
        spot(10, 210f, 147f, 250f, 54f),         // LB
        spot(11, 664f, 147f, 250f, 54f),         // RB
        spot(12, 197f, 348f, 130f, 130f, true),  // left stick (press)
        spot(13, 560f, 497f, 130f, 130f, true),  // right stick (press)
        spot(8, 350f, 365f, 58f, 36f),           // Back
        spot(9, 520f, 365f, 58f, 36f),           // Start
        spot(7, 680f, 300f, 70f, 70f, true),     // Y
        spot(6, 618f, 360f, 70f, 70f, true),     // X
        spot(5, 742f, 360f, 70f, 70f, true),     // B
        spot(4, 680f, 424f, 70f, 70f, true),     // A
        spot(1, 310f, 453.5f, 42f, 41f),         // d-pad up
        spot(3, 310f, 536.5f, 42f, 41f),         // d-pad down
        spot(0, 268.5f, 495f, 41f, 42f),         // d-pad left
        spot(2, 351.5f, 495f, 41f, 42f),         // d-pad right
    )

    /** The button drawn at ([x], [y]) (fractions), or null. */
    fun at(x: Float, y: Float): Int? = SPOTS.firstOrNull { it.contains(x, y) }?.index

    /**
     * The body's outline: raised shoulders, the dip between them, and two grips with the notch under. The left half is the
     * mirror of the right about x = 440, and it is all curves from the left shoulder round and back to it, with no closing line.
     */
    internal const val BODY = "M75 320C94 244 150 198 230 196C300 196 332 280 440 282C548 280 580 196 650 196C730 198 786 244 805 320" +
        "C850 420 880 560 872 690C868 780 850 832 790 832C730 834 690 770 600 716C540 686 490 672 440 672" +
        "C390 672 340 686 280 716C190 770 150 834 90 832C30 832 12 780 8 690C0 560 30 420 75 320Z"

    /** The grips' inner edge, which the body's shadow follows. */
    internal const val NOTCH = "M790 832C730 834 690 770 600 716C540 686 490 672 440 672C390 672 340 686 280 716C190 770 150 834 90 832"
}

/** How a drawn button stands: against the usual mapping, or (in the test) pressed now / once. */
internal enum class ButtonState { USUAL, CHANGED, UNBOUND, SHARED, PRESSED, SEEN }

private val Lit = Color(0xFF55D24A)
private val LitInk = Color(0xFF0C1709)
private val Amber = Color(0xFFE9A23B)
private val Void = Color(0xFF1B1E23)
private val Plate = Color(0xFF23262B)
private val Ring = Color(0xFF454A52)
private val Edge = Color(0xFF6F757F)
private val Cross = Color(0xFF666B73)
private val BodyTop = Color(0xFF474C54)
private val BodyBottom = Color(0xFF30343A)
private val Mark = Color(0xFFE8ECEF)
private val MarkDim = Color(0xFF8B929C)

/** A button's look from its state: lit (green, pressed), an edge colour, or dimmed (unbound). */
private class Tone(val lit: Boolean, val edge: Color?, val dim: Boolean) {
    val ink: Color get() = if (lit) LitInk else if (dim) MarkDim.copy(alpha = 0.6f) else Mark
}

private fun toneOf(state: ButtonState, accent: Color) = when (state) {
    ButtonState.PRESSED -> Tone(true, null, false)
    ButtonState.SEEN -> Tone(false, Lit.copy(alpha = 0.6f), false)
    ButtonState.CHANGED -> Tone(false, accent, false)
    ButtonState.SHARED -> Tone(false, Amber, false)
    ButtonState.UNBOUND -> Tone(false, null, true)
    ButtonState.USUAL -> Tone(false, null, false)
}

/** Where a caption (the key a button is bound to) is written, for the buttons that have no room inside them: its point and which side of it the text lies on (-1 before, 0 around, 1 after). */
private class CaptionAt(val x: Float, val y: Float, val side: Int)

private val CAPTION_AT = mapOf(
    12 to CaptionAt(140f, 452f, 0), 13 to CaptionAt(560f, 606f, 0), 7 to CaptionAt(680f, 236f, 0),
    6 to CaptionAt(568f, 360f, -1), 5 to CaptionAt(792f, 360f, 1), 4 to CaptionAt(680f, 486f, 0),
)

/** The width a pad can have on a page's white side: as tall as the page allows, never wider than [available] or 380dp. */
@Composable
internal fun fittedPadWidth(available: Dp): Dp {
    // The page's height less its head, the hints and the side's own margins.
    val byHeight = (LocalConfiguration.current.screenHeightDp - 132).coerceAtLeast(160).dp * DrawnController.ASPECT
    return minOf(available, byHeight, 380.dp)
}

/**
 * A pad on a page's white side. Where the side does not scroll ([LocalSideFits]) it takes exactly
 * the room there is, as large as the height and the width both allow and centred, so it is always
 * whole; on a stacked page (portrait) it is the width [fittedPadWidth] gives, at the top.
 */
@Composable
internal fun ColumnScope.FittedPad(content: @Composable (Modifier) -> Unit) {
    if (LocalSideFits.current) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            content(Modifier.width(minOf(maxWidth, maxHeight * DrawnController.ASPECT)))
        }
    } else {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            content(Modifier.width(fittedPadWidth(maxWidth)))
        }
    }
}

/**
 * The drawn controller. [state] colours each button (green while pressed); [caption] writes a key
 * on or by it; [onPick] makes the buttons tappable (the mapping), null leaves them as a picture
 * (the test), where [stick] moves the sticks' caps (-1..1), [trigger] fills LT and RT (0..1, with
 * a reading of 0 to 255) and [guide] is the Guide button's state.
 */
@Composable
internal fun ControllerDrawing(
    label: @Composable (Int) -> String,
    binding: (Int) -> String,
    state: (Int) -> ButtonState,
    onPick: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
    caption: (Int) -> String? = { null },
    onFocus: ((Int) -> Unit)? = null,
    stick: ((Int) -> Offset)? = null,
    trigger: ((Int) -> Float)? = null,
    guide: ButtonState = ButtonState.USUAL,
) {
    val c = Xd.colors
    val accent = c.acc
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val body = remember { PathParser().parsePathString(DrawnController.BODY).toPath() }
    val notch = remember { PathParser().parsePathString(DrawnController.NOTCH).toPath() }
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(DrawnController.ASPECT)) {
        val width = maxWidth
        val height = maxHeight
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / DrawnController.GRID_W
            fun tone(i: Int) = toneOf(state(i), accent)

            scale(k, k, pivot = Offset.Zero) {
                drawPath(body, Brush.verticalGradient(listOf(BodyTop, BodyBottom), startY = 196f, endY = 835f))
                clipPath(body) { drawPath(notch, Color.Black.copy(alpha = 0.22f), style = Stroke(46f)) }
                drawPath(body, Edge, style = Stroke(4f))
            }

            fun reading(i: Int): String? = if (trigger != null) (trigger(i).coerceIn(0f, 1f) * 255f).roundToInt().toString() else caption(i)
            drawTrigger(measurer, k, 209f, 58f, "LT", trigger?.invoke(14) ?: 0f, reading(14), tone(14), trigger != null)
            drawTrigger(measurer, k, 663f, 58f, "RT", trigger?.invoke(15) ?: 0f, reading(15), tone(15), trigger != null)
            drawBumper(measurer, k, 210f, 147f, "LB", caption(10), tone(10))
            drawBumper(measurer, k, 664f, 147f, "RB", caption(11), tone(11))

            drawStick(k, 197f, 348f, stick?.invoke(12) ?: Offset.Zero, tone(12))
            drawStick(k, 560f, 497f, stick?.invoke(13) ?: Offset.Zero, tone(13))
            drawDpad(k, 310f, 495f, tone(0), tone(1), tone(2), tone(3))

            drawFace(measurer, k, 680f, 300f, "Y", Color(0xFFC9A227), tone(7))
            drawFace(measurer, k, 618f, 360f, "X", Color(0xFF2F63B8), tone(6))
            drawFace(measurer, k, 742f, 360f, "B", Color(0xFFB93A33), tone(5))
            drawFace(measurer, k, 680f, 424f, "A", Color(0xFF3C9A31), tone(4))

            drawSmall(measurer, k, 350f, 365f, caption(8) ?: "BACK", left = true, tone(8))
            drawSmall(measurer, k, 520f, 365f, caption(9) ?: "START", left = false, tone(9))
            drawGuide(k, 437f, 362f, toneOf(guide, accent))

            CAPTION_AT.forEach { (index, at) ->
                val key = caption(index) ?: return@forEach
                drawCaption(measurer, k, key.take(10), at, when (state(index)) {
                    ButtonState.SHARED -> Amber
                    ButtonState.UNBOUND -> MarkDim
                    else -> accent
                })
            }
        }
        DrawnController.SPOTS.forEach { spot ->
            val name = label(spot.index)
            val description = "$name: ${binding(spot.index)}"
            val shape = if (spot.round) CircleShape else RoundedCornerShape(25)
            Box(
                Modifier
                    .offset(width * (spot.x - spot.w / 2f), height * (spot.y - spot.h / 2f))
                    .size(width * spot.w, height * spot.h)
                    .then(if (onPick != null) Modifier.focusRing(shape) else Modifier)
                    .then(if (onPick != null) Modifier.clickable(role = Role.Button) { onPick(spot.index) }
                        .onFocusChanged { if (it.isFocused) onFocus?.invoke(spot.index) } else Modifier)
                    .semantics { contentDescription = description; role = Role.Button },
                contentAlignment = Alignment.Center,
            ) {}
        }
    }
}

private fun DrawScope.text(m: TextMeasurer, s: String, cx: Float, cy: Float, px: Float, color: Color, weight: FontWeight = FontWeight.Bold) {
    val layout = m.measure(s, TextStyle(color = color, fontSize = px.toSp(), fontWeight = weight), maxLines = 1)
    drawText(layout, topLeft = Offset(cx - layout.size.width / 2f, cy - layout.size.height / 2f))
}

/** A key written beside a button that has no room for it inside. */
private fun DrawScope.drawCaption(m: TextMeasurer, k: Float, s: String, at: CaptionAt, color: Color) {
    val layout = m.measure(s, TextStyle(color = color, fontSize = (30f * k).toSp(), fontWeight = FontWeight.Bold), maxLines = 1)
    val x = at.x * k - when (at.side) { 0 -> layout.size.width / 2f; -1 -> layout.size.width.toFloat(); else -> 0f }
    drawText(layout, topLeft = Offset(x, at.y * k - layout.size.height / 2f))
}

private fun DrawScope.roundRect(color: Color, tl: Offset, size: Size, r: Float, style: DrawStyle = Fill) =
    drawRoundRect(color, tl, size, CornerRadius(r), style)

/** LT / RT: the name over a bar that fills green as the trigger is pulled, a reading (or the key) in it; fully pulled, the whole box is green. */
private fun DrawScope.drawTrigger(m: TextMeasurer, k: Float, cx: Float, cy: Float, name: String, pulled: Float, reading: String?, tone: Tone, measured: Boolean) {
    // A measured pull (the test) is drawn as it is; otherwise a pressed key reads as fully pulled.
    val value = if (measured) pulled.coerceIn(0f, 1f) else maxOf(pulled.coerceIn(0f, 1f), if (tone.lit) 1f else 0f)
    val w = 218f * k
    val h = 100f * k
    val tl = Offset(cx * k - w / 2f, cy * k - h / 2f)
    val full = value >= 0.98f
    roundRect(if (full) Lit else Void, tl, Size(w, h), 14f * k)
    val barTl = Offset(tl.x + 8f * k, tl.y + h * 0.5f)
    val barSize = Size(w - 16f * k, h * 0.42f)
    if (!full) {
        roundRect(Plate, barTl, barSize, 8f * k)
        if (value > 0f) roundRect(Lit, barTl, Size(barSize.width * value, barSize.height), 8f * k)
    }
    roundRect(if (value > 0f) Lit else tone.edge ?: Ring, tl, Size(w, h), 14f * k, Stroke(3.5f * k))
    text(m, name, cx * k, tl.y + h * 0.25f, 32f * k, if (full) LitInk else tone.ink)
    if (reading != null) text(m, reading.take(10), cx * k, barTl.y + barSize.height / 2f, 30f * k,
        if (value > 0.55f) LitInk else if (tone.edge != null) tone.edge else Mark, FontWeight.Medium)
}

/** LB / RB: a bar that is green while the bumper is down, with its key after the name when it has one. */
private fun DrawScope.drawBumper(m: TextMeasurer, k: Float, cx: Float, cy: Float, name: String, caption: String?, tone: Tone) {
    val w = 250f * k
    val h = 54f * k
    val tl = Offset(cx * k - w / 2f, cy * k - h / 2f)
    roundRect(if (tone.lit) Lit else Void, tl, Size(w, h), 27f * k)
    roundRect(if (tone.lit) Lit else tone.edge ?: Ring, tl, Size(w, h), 27f * k, Stroke(3.5f * k))
    text(m, if (caption != null) "$name · ${caption.take(9)}" else name, cx * k, cy * k, if (caption != null) 25f * k else 31f * k,
        if (tone.lit) LitInk else if (tone.dim) tone.ink else if (tone.edge != null) tone.edge else MarkDim)
}

/** A stick: a ring, a well and a cap that follows the stick, green while the stick is pressed in. */
private fun DrawScope.drawStick(k: Float, cx: Float, cy: Float, at: Offset, tone: Tone) {
    val c = Offset(cx * k, cy * k)
    drawCircle(tone.edge ?: Ring.copy(alpha = 0.55f), 88f * k, c, style = if (tone.edge != null) Stroke(4f * k) else Fill)
    if (tone.edge != null) drawCircle(Ring.copy(alpha = 0.55f), 86f * k, c)
    drawCircle(Void, 64f * k, c)
    val cap = c + Offset(at.x.coerceIn(-1f, 1f) * 20f * k, at.y.coerceIn(-1f, 1f) * 20f * k)
    drawCircle(if (tone.lit) Lit else Color(0xFF787D85).copy(alpha = if (tone.dim) 0.5f else 1f), 42f * k, cap)
    drawCircle(if (tone.lit) Color.White else Color(0xFFA2A7AE).copy(alpha = if (tone.dim) 0.5f else 1f), 42f * k, cap, style = Stroke(4f * k))
    if (tone.lit) drawCircle(LitInk, 5f * k, cap)
}

/** The d-pad: a cross in a well whose arms turn green as they are pressed, each set apart from the rest by a dark line. */
private fun DrawScope.drawDpad(k: Float, cx: Float, cy: Float, left: Tone, up: Tone, right: Tone, down: Tone) {
    val c = Offset(cx * k, cy * k)
    drawCircle(Ring.copy(alpha = 0.55f), 102f * k, c)
    drawCircle(Void, 78f * k, c)
    val half = 21f * k
    val len = 62f * k
    fun arm(tone: Tone, tl: Offset, size: Size) {
        drawRect(if (tone.lit) Lit else if (tone.dim) Cross.copy(alpha = 0.5f) else Cross, tl, size)
        drawRect(if (tone.lit) Void else tone.edge ?: Void, tl, size, style = Stroke(3.5f * k))
    }
    arm(up, Offset(c.x - half, c.y - len), Size(half * 2, len - half))
    arm(down, Offset(c.x - half, c.y + half), Size(half * 2, len - half))
    arm(left, Offset(c.x - len, c.y - half), Size(len - half, half * 2))
    arm(right, Offset(c.x + half, c.y - half), Size(len - half, half * 2))
    drawRect(Cross, Offset(c.x - half, c.y - half), Size(half * 2, half * 2))
    drawRect(Void, Offset(c.x - half, c.y - half), Size(half * 2, half * 2), style = Stroke(3.5f * k))
}

/** A face button in its own colour, green (and ringed in white) while it is pressed. */
private fun DrawScope.drawFace(m: TextMeasurer, k: Float, cx: Float, cy: Float, name: String, color: Color, tone: Tone) {
    val c = Offset(cx * k, cy * k)
    drawCircle(Ring.copy(alpha = 0.55f), 42f * k, c)
    drawCircle(if (tone.lit) Lit else color.copy(alpha = if (tone.dim) 0.25f else 0.62f), 31f * k, c)
    when {
        tone.lit -> drawCircle(Color.White, 34f * k, c, style = Stroke(4f * k))
        tone.edge != null -> drawCircle(tone.edge, 36f * k, c, style = Stroke(4f * k))
    }
    text(m, name, c.x, c.y, 34f * k, if (tone.lit) LitInk else lerp(color, Color.White, if (tone.dim) 0.2f else 0.5f))
}

/** Back and Start: a pill with an arrow, the name (or the key) above it. */
private fun DrawScope.drawSmall(m: TextMeasurer, k: Float, cx: Float, cy: Float, name: String, left: Boolean, tone: Tone) {
    val c = Offset(cx * k, cy * k)
    val w = 58f * k
    val h = 36f * k
    val tl = Offset(c.x - w / 2f, c.y - h / 2f)
    roundRect(if (tone.lit) Lit else Void, tl, Size(w, h), h / 2f)
    roundRect(if (tone.lit) Lit else tone.edge ?: Ring, tl, Size(w, h), h / 2f, Stroke(3f * k))
    val d = if (left) 1f else -1f
    drawPath(Path().apply {
        moveTo(c.x + 8f * k * d, c.y - 10f * k); lineTo(c.x - 9f * k * d, c.y); lineTo(c.x + 8f * k * d, c.y + 10f * k); close()
    }, if (tone.lit) LitInk else Mark.copy(alpha = if (tone.dim) 0.4f else 0.8f))
    text(m, name.take(8), c.x, c.y - 36f * k, 22f * k, if (tone.lit) Lit else tone.edge ?: MarkDim, FontWeight.Medium)
}

/** The Guide button: a ring and a disc with a green X; pressed, the ring and the disc go green too. */
private fun DrawScope.drawGuide(k: Float, cx: Float, cy: Float, tone: Tone) {
    val c = Offset(cx * k, cy * k)
    drawCircle(Void, 54f * k, c)
    drawCircle(if (tone.lit) Lit else tone.edge ?: Ring, 54f * k, c, style = Stroke(5f * k))
    drawCircle(if (tone.lit) Lit else Color(0xFF8A9098), 38f * k, c)
    val ink = if (tone.lit) LitInk else Lit
    val a = 17f * k
    drawLine(ink, Offset(c.x - a, c.y - a), Offset(c.x + a, c.y + a), strokeWidth = 9f * k, cap = StrokeCap.Round)
    drawLine(ink, Offset(c.x + a, c.y - a), Offset(c.x - a, c.y + a), strokeWidth = 9f * k, cap = StrokeCap.Round)
}
