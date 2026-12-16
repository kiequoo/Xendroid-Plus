package xendroid.compose.ui.x360

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import xendroid.compose.R

/**
 * The dashboard on a dark theme: a charcoal gradient that falls to near black, a faint light from
 * the upper left, flat green tiles with white lowercase labels, the current channel's name in
 * white and the others in grey.
 */
internal object X360Colors {
    val bgTop = Color(0xFF3A3E3C)
    val bgMid = Color(0xFF1E2120)
    val bgBottom = Color(0xFF0B0C0C)
    val green = Color(0xFF4C9A2A)
    val greenDeep = Color(0xFF3A7D1F)
    val channel = Color(0xFFFFFFFF)
    val channelIdle = Color(0xFF7D8280)
    val text = Color(0xFFF1F3F2)
    val textSoft = Color(0xFFA3A8A6)
    /** Type on the white search box. */
    val ink = Color(0xFF2C2E2D)
    val inkSoft = Color(0xFF6C706E)
    val frame = Color(0xFFFFFFFF)
    /** Placeholders and empty states: a sheet of frosted glass over the background. */
    val panel = Color(0x24FFFFFF)
    val gameBase = Color(0xFF262A28)
    /** The light tiles of the games page, and the dark strip with the name along the foot of one. */
    val tileLight = Color(0xFFEEF0EF)
    val tileLightCap = Color(0xFF5C6160)
    /** The dashboard's floor: charcoal at the top, grey through the middle, near white at the foot. */
    val floorTop = xendroid.compose.ui.design.MetroFloorTop
    val floorMid = xendroid.compose.ui.design.MetroFloorMid
    val floorBottom = xendroid.compose.ui.design.MetroFloorBottom
}

/**
 * The console set everything in Segoe. Open Sans (SIL Open Font License, bundled with its
 * licence in assets/font-licenses) comes from the same designer and stands in for it.
 */
internal object X360Fonts {
    val family = FontFamily(
        Font(R.font.x360_open_sans_light, FontWeight.Light),
        Font(R.font.x360_open_sans_regular, FontWeight.Normal),
        Font(R.font.x360_open_sans_semibold, FontWeight.SemiBold),
    )
}

/** Metro motion: a quick start and a long, soft settle. */
internal val X360Ease = CubicBezierEasing(0.1f, 0.9f, 0.2f, 1f)

/** How long a channel takes to slide in, and the tiles to fly in when the dashboard appears. */
internal const val X360_CHANNEL_MS = 460
internal const val X360_ENTRY_MS = 900
internal const val X360_ENTRY_STAGGER_MS = 70f
internal const val X360_ENTRY_TILE_MS = 460f

/** A selected tile grows by this much, as on the console. */
internal const val X360_FOCUS_SCALE = 1.08f

/** Type in the dashboard's face, sized in dp so it keeps the tiles' proportions. */
@Composable
internal fun x360Style(size: Dp, weight: FontWeight = FontWeight.Normal): TextStyle {
    val density = LocalDensity.current
    return remember(size, weight, density) {
        with(density) {
            TextStyle(
                fontFamily = X360Fonts.family,
                fontWeight = weight,
                fontSize = size.toSp(),
                lineHeight = (size * 1.22f).toSp(),
            )
        }
    }
}

/**
 * The dashboard laid out as the console drew it at 1280×720 (a 16:9 picture centred on wider
 * screens), or on its side for portrait at 720×1280, scaled to the screen. Every position and size
 * comes from here, in reference pixels turned into dp.
 */
@Immutable
internal class X360Metrics private constructor(
    val portrait: Boolean,
    private val unit: Float,
    val canvasX: Dp,
    val canvasY: Dp,
    val canvasW: Dp,
    val canvasH: Dp,
    /** Home's grid: four bigger columns by three rows, as the 2012 home laid its nine tiles. */
    val wide: Boolean = false,
) {
    /** [v] reference pixels in dp. */
    fun px(v: Float): Dp = (v * unit).dp

    val margin: Dp get() = px(if (portrait) 48f else if (wide) 128f else 130f)
    val gridTop: Dp get() = px(if (portrait) 236f else if (wide) 128f else 152f)
    val cellW: Dp get() = px(if (portrait) 201f else if (wide) 234f else 194f)
    val cellH: Dp get() = px(if (portrait) (if (wide) 196f else 151f) else if (wide) 166f else 146f)

    /**
     * How far apart the channels' pages sit. Less than a screen, so the first column of the next one shows at the
     * right edge (and the last of the one before at the left), as on the console, where the page was a little narrower
     * than the screen.
     */
    fun pagePitch(): Dp = canvasW - margin - px(if (portrait) 36f else 72f)

    /** The same picture with home's bigger grid. */
    fun wide(): X360Metrics = X360Metrics(portrait, unit, canvasX, canvasY, canvasW, canvasH, wide = true)
    val gap: Dp get() = px(10f)
    val tabTop: Dp get() = px(if (portrait) 150f else 84f)
    val tabSize: Dp get() = px(if (portrait) 36f else 29f).coerceAtLeast(17.dp)
    val tabSpacing: Dp get() = px(if (portrait) 26f else 30f)
    val profileTop: Dp get() = px(if (portrait) 54f else 30f)
    val picSize: Dp get() = px(if (portrait) 66f else 54f).coerceAtLeast(34.dp)
    val tagSize: Dp get() = px(if (portrait) 27f else 22f).coerceAtLeast(14.dp)
    val subSize: Dp get() = px(if (portrait) 19f else 15f).coerceAtLeast(11.dp)
    val labelSize: Dp get() = px(if (portrait) 21f else 17f).coerceAtLeast(11.dp)
    val captionSize: Dp get() = px(if (portrait) 17f else 14f).coerceAtLeast(10.dp)
    val titleSize: Dp get() = px(if (portrait) 46f else 40f).coerceAtLeast(22.dp)
    val frame: Dp get() = px(4f).coerceAtLeast(2.dp)
    val pad: Dp get() = px(12f).coerceAtLeast(6.dp)

    /** A tile's cell as this orientation lays it out. */
    fun cell(c: X360Cell): X360Cell = if (portrait) c.transposed() else c

    /** A cell's left, top, width and height, whatever steps it is counted in (see [X360Cell]). */
    fun left(c: X360Cell): Dp = canvasX + margin + (cellW + gap) * (c.col.toFloat() / c.sx)
    fun top(c: X360Cell): Dp = canvasY + gridTop + (cellH + gap) * (c.row.toFloat() / c.sy)
    fun width(c: X360Cell): Dp = (cellW + gap) * (c.w.toFloat() / c.sx) - gap
    fun height(c: X360Cell): Dp = (cellH + gap) * (c.h.toFloat() / c.sy) - gap

    fun x(col: Int): Dp = canvasX + margin + (cellW + gap) * col
    fun y(row: Int): Dp = canvasY + gridTop + (cellH + gap) * row
    fun w(span: Int): Dp = cellW * span + gap * (span - 1)
    fun h(span: Int): Dp = cellH * span + gap * (span - 1)

    companion object {
        fun of(width: Dp, height: Dp): X360Metrics {
            val portrait = height > width
            val refW = if (portrait) 720f else 1280f
            val refH = if (portrait) 1280f else 720f
            val unit = minOf(width.value / refW, height.value / refH)
            val cw = (refW * unit).dp
            val ch = (refH * unit).dp
            // Landscape sits centred like the console's 16:9 picture; portrait starts at the top.
            return X360Metrics(portrait, unit, (width - cw) / 2, if (portrait) 0.dp else (height - ch) / 2, cw, ch)
        }
    }
}
