package xendroid.compose.ui.x360

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import xendroid.compose.ui.design.drawMetroWash
import xendroid.compose.ui.design.ButtonGlyph
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.rememberCoverColors
import xendroid.compose.ui.library.CoverArt

// ---------------------------------------------------------------- background

/**
 * The backdrop: charcoal at the top lightening through grey to near white at the foot (the 2012
 * dashboard's own light floor), a faint light from the upper left; or the player's own picture.
 */
@Composable
internal fun X360Background(modifier: Modifier = Modifier) {
    // The player's own picture (Settings → Interface), darkened under the tiles.
    val context = LocalContext.current
    val revision = X360Custom.revision
    val picture = remember(revision) { X360Custom.background(context) }
    if (picture != null) {
        val dim = remember(revision) { X360Custom.backgroundDim(context) } / 100f
        Box(modifier.fillMaxSize().background(X360Colors.bgBottom)) {
            AsyncImage(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
        }
        return
    }
    Box(
        modifier
            .fillMaxSize()
            .background(xendroid.compose.ui.design.MetroBackdrop)
            .drawBehind { drawMetroWash() },
    )
}

// ---------------------------------------------------------------- selection

/**
 * What every selectable thing on the dashboard does when the selection reaches it: it grows (1.08×,
 * less on a tile too big to grow that much without climbing over its neighbours) and lifts on a shadow, a white frame closes around it, a quick flash and a sheen in the upper
 * corner catch the light. A press sinks it a little. Taps and long presses come through here too.
 */
@Composable
internal fun X360FocusBox(
    focused: Boolean,
    m: X360Metrics,
    spoken: String,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)?,
    modifier: Modifier = Modifier,
    // The top row grows downward and sideways, so the selected tile never reaches the tab labels.
    pivotTop: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        when {
            pressed -> 0.96f
            focused -> X360_FOCUS_SCALE
            else -> 1f
        },
        tween(if (pressed) 90 else 200, easing = X360Ease), label = "x360-scale",
    )
    val lift by animateFloatAsState(if (focused) 1f else 0f, tween(180), label = "x360-lift")
    val flash = remember { Animatable(0f) }
    LaunchedEffect(focused) {
        if (focused) {
            flash.snapTo(0.42f)
            flash.animateTo(0f, tween(380, easing = X360Ease))
        } else flash.snapTo(0f)
    }
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLongPress)
    val longPress: ((Offset) -> Unit)? = onLongPress?.let { { _: Offset -> long?.invoke() } }
    val shadow = with(LocalDensity.current) { m.px(22f).toPx() }
    // How far a tile may grow past its own edge: just under the gap between tiles.
    val room = with(LocalDensity.current) { (m.gap * 0.95f).toPx() }
    Box(
        modifier
            .zIndex(if (focused) 2f else 0f)
            .graphicsLayer {
                // Growing (not the press sinking) is held to the room round the tile.
                val grown = scale - 1f
                val s = if (grown > 0f) 1f + grown * (x360FocusGrow(size.width, size.height, room) / (X360_FOCUS_SCALE - 1f)) else scale
                scaleX = s
                scaleY = s
                transformOrigin = if (pivotTop) TransformOrigin(0.5f, 0f) else TransformOrigin.Center
                shadowElevation = shadow * lift
            }
            .pointerInput(onLongPress != null) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onLongPress = longPress,
                    onTap = { tap() },
                )
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = spoken
                selected = focused
                onClick { tap(); true }
            },
    ) {
        Box(Modifier.matchParentSize().clipToBounds(), content = content)
        Box(
            Modifier.matchParentSize().drawBehind {
                if (lift > 0f) {
                    drawRect(
                        Brush.linearGradient(
                            0f to Color.White.copy(alpha = 0.3f * lift),
                            0.3f to Color.Transparent,
                            start = Offset.Zero,
                            end = Offset(size.width, size.height),
                        ),
                    )
                }
                if (flash.value > 0f) drawRect(Color.White.copy(alpha = flash.value))
            },
        )
        if (lift > 0.01f) Box(Modifier.matchParentSize().border(m.frame, X360Colors.frame.copy(alpha = lift)))
    }
}

/**
 * How much a selected tile grows, as a fraction of its size: the usual 8%, or less where that would push its edge more than
 * [room] past where it was (a tile several columns wide: 8% of that would climb over the tiles beside it).
 * Sizes and [room] in the same unit.
 */
internal fun x360FocusGrow(width: Float, height: Float, room: Float): Float {
    val usual = X360_FOCUS_SCALE - 1f
    val longest = maxOf(width, height)
    return if (longest <= 0f) usual else minOf(usual, 2f * room / longest)
}

// ---------------------------------------------------------------- tiles

/** A channel tile at its cell's size, with the selection's look and its touch actions. */
@Composable
internal fun X360TileView(
    spec: X360TileSpec,
    m: X360Metrics,
    focused: Boolean,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val cell = m.cell(spec.cell)
    val width = m.width(cell)
    val height = m.height(cell)
    if (spec.look is X360Look.Search) {
        // The search bar: a flat white bar in the middle of its row, narrower than the row. The selection makes it grow, and
        // a tile that is fading (a page sliding in) is drawn in a layer cut to the tile's own size, so a bar as wide as
        // the row had its ends cut off while the page slid and came whole when it settled.
        val bar = height * 0.40f
        val barWidth = if (m.portrait) width else width * 0.84f
        // On the middle row (nothing typed yet) it stands a little above the row's middle, where the console's did.
        val lift = if (!m.portrait && spec.cell.row == 1) m.px(16f) else 0.dp
        Box(modifier.size(width, height), contentAlignment = Alignment.Center) {
            X360FocusBox(focused, m, spec.look.spoken, onTap, onLongPress, Modifier.offset(y = -lift).size(barWidth, bar)) {
                SearchBody(spec.look, m, barWidth, bar)
            }
        }
        return
    }
    if (spec.look is X360Look.Avatar) {
        // The player has no tile: it stands on the page and the selection lifts it (X360SocialStage).
        // Taller than the page's cell by the room its feet stand in below it: while the page slides in the tile is
        // faded, which draws it in a layer cut to its own size, and the feet (below the cell) were cut off with it.
        X360AvatarStage(spec.look, m, focused, onTap, onLongPress, modifier.size(width, height * X360_STAGE_FOOT_ROOM), leftEdge = m.left(cell))
        return
    }
    X360FocusBox(focused, m, spec.look.spoken, onTap, onLongPress, modifier.size(width, height), pivotTop = cell.row == 0) {
        when (val look = spec.look) {
            is X360Look.Action -> ActionBody(spec.key, look, m, width, height)
            is X360Look.GameArt -> if (look.list) GameRowBody(look, m) else GameBody(look, m)
            is X360Look.Avatar -> Unit // drawn above, without a tile
            is X360Look.Search -> SearchBody(look, m, width, height)
            is X360Look.Note -> NoteBody(look, m)
        }
    }
}

@Composable
private fun ActionBody(key: String, look: X360Look.Action, m: X360Metrics, width: Dp, height: Dp) {
    val pad = m.pad
    // The player's own picture and name for this tile, if they gave it some.
    val context = LocalContext.current
    val revision = X360Custom.revision
    val picture = remember(revision, key) { X360Custom.tileImage(context, key) }
    val label = remember(revision, key) { X360Custom.tileTitle(context, key) } ?: look.label
    Box(Modifier.fillMaxSize().background(if (look.light) X360Colors.tileLight else look.color)) {
        if (picture != null) {
            AsyncImage(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f))))
        } else if (look.thumbs.isNotEmpty()) {
            val thumb = minOf(height * 0.42f, (width - pad * 4) / 3)
            Row(Modifier.align(Alignment.TopStart).padding(pad), horizontalArrangement = Arrangement.spacedBy(pad / 2)) {
                for (model in look.thumbs.take(3)) {
                    AsyncImage(model, null, Modifier.size(thumb).background(Color.Black.copy(alpha = 0.15f)), contentScale = ContentScale.Crop)
                }
            }
        } else {
            Icon(
                look.icon, null,
                Modifier.align(Alignment.Center).offset(y = -(m.labelSize * 0.6f)).size(minOf(width, height) * 0.34f),
                tint = if (look.light) X360Colors.inkSoft else Color.White,
            )
        }
        // A light tile names itself on a dark strip along its foot.
        val strip = look.light && picture == null
        Column(
            Modifier.align(Alignment.BottomStart).then(
                if (strip) Modifier.fillMaxWidth().background(X360Colors.tileLightCap).padding(horizontal = pad, vertical = pad * 0.6f)
                else Modifier.padding(start = pad, end = pad, bottom = pad * 0.8f),
            ),
        ) {
            look.detail?.let {
                Text(it, style = x360Style(m.captionSize), color = Color.White.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(label, style = x360Style(m.labelSize), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A game as a line of a list, on a light tile: its cover small at the left, its title and a line beside it. */
@Composable
private fun GameRowBody(look: X360Look.GameArt, m: X360Metrics) {
    val pad = m.pad
    Row(
        Modifier.fillMaxSize().background(X360Colors.tileLight).padding(pad),
        horizontalArrangement = Arrangement.spacedBy(pad),
    ) {
        Box(Modifier.fillMaxHeight().aspectRatio(0.74f, matchHeightConstraintsFirst = true).background(Color(0xFFC9CECD))) {
            GameArtImage(look.art, Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f)) {
            Text(look.title, style = x360Style(m.labelSize), color = X360Colors.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
            look.line?.let {
                Text(it, style = x360Style(m.captionSize), color = X360Colors.inkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = pad * 0.4f))
            }
        }
    }
}

/** A game's art: the cover over its own blurred copy, or the 64 px icon on the cover's colour. */
@Composable
internal fun GameArtImage(art: CoverArt, modifier: Modifier) {
    AsyncImage(art.model, null, modifier, contentScale = if (art.smart) ContentScale.Fit else ContentScale.Crop)
}

@Composable
private fun GameBody(look: X360Look.GameArt, m: X360Metrics) {
    val pad = m.pad
    val colors = rememberCoverColors(look.art.model)
    val base = colors?.dyn ?: X360Colors.gameBase
    // On the dashboard a game shows its hero when it has one (my games & apps keeps the box art).
    val context = LocalContext.current
    val hero = remember(X360Custom.revision, look.game.titleId) { X360Custom.hero(context, look.game.titleId) }
    Box(Modifier.fillMaxSize().background(base)) {
        if (hero != null) {
            // Its full height always shows (nothing off its top): a blurred copy fills the sides of
            // a picture narrower than the tile, a wider one loses only its sides.
            AsyncImage(hero, null, Modifier.fillMaxSize().blur(m.px(22f)), contentScale = ContentScale.Crop, alpha = 0.85f)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.12f)))
            AsyncImage(hero, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillHeight)
        } else if (!look.art.smart) {
            // The art fills the tile: a blurred copy across all of it, and the picture itself whole
            // over it, so a tall box front fits without losing its top and foot, and a wide picture
            // covers the tile edge to edge.
            AsyncImage(look.art.model, null, Modifier.fillMaxSize().blur(m.px(22f)), contentScale = ContentScale.Crop, alpha = 0.85f)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.12f)))
            AsyncImage(look.art.model, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            // Only a small icon: blurred behind, sharp in the middle (stretched it would blur).
            AsyncImage(look.art.model, null, Modifier.fillMaxSize().blur(m.px(26f)), contentScale = ContentScale.Crop, alpha = 0.6f)
            Box(
                Modifier.align(Alignment.Center).fillMaxHeight(0.5f).aspectRatio(1f, matchHeightConstraintsFirst = true)
                    .offset(y = -(m.labelSize * 0.5f)),
            ) { GameArtImage(look.art, Modifier.fillMaxSize()) }
        }
        // The title on a dark strip along the foot.
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))
                .padding(start = pad * 0.8f, end = pad * 0.8f, top = pad * 0.35f, bottom = pad * 0.4f),
        ) {
            Text(look.title, style = x360Style(if (look.big) m.labelSize * 1.15f else m.labelSize), color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (look.big) look.line?.let {
                Text(it, style = x360Style(m.captionSize), color = Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Who plays, as a plain mannequin of rounded shapes standing on a soft shadow. The app has no
 * avatars of its own; this figure only holds the place the console gave to the player. [lift]: how far
 * it hovers, as a fraction of its height (see X360Avatar).
 */
@Composable
internal fun X360Figure(modifier: Modifier = Modifier, lift: () -> Float = { 0f }) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        // White at the head, shading to grey at the feet, so the legs show against the light floor.
        val body = Brush.verticalGradient(0f to Color(0xFFFFFFFF), 0.4f to Color(0xFFE8EBEA), 1f to Color(0xFF959C99), startY = 0f, endY = h * 0.94f)
        val fit = AvatarFit.FIGURE
        val span = (fit.feet - fit.head) * h
        val up = lift()
        drawFloorShadow(up, fit.feet, span)
        translate(top = -up.coerceAtLeast(0f) * span) {
            drawCircle(body, radius = h * 0.075f, center = Offset(cx, h * 0.12f))
            drawRoundRect(body, topLeft = Offset(cx - w * 0.2f, h * 0.22f), size = Size(w * 0.4f, h * 0.36f), cornerRadius = CornerRadius(w * 0.12f))
            drawRoundRect(body, topLeft = Offset(cx - w * 0.33f, h * 0.24f), size = Size(w * 0.1f, h * 0.32f), cornerRadius = CornerRadius(w * 0.05f))
            drawRoundRect(body, topLeft = Offset(cx + w * 0.23f, h * 0.24f), size = Size(w * 0.1f, h * 0.32f), cornerRadius = CornerRadius(w * 0.05f))
            drawRoundRect(body, topLeft = Offset(cx - w * 0.16f, h * 0.56f), size = Size(w * 0.14f, h * 0.38f), cornerRadius = CornerRadius(w * 0.07f))
            drawRoundRect(body, topLeft = Offset(cx + w * 0.02f, h * 0.56f), size = Size(w * 0.14f, h * 0.38f), cornerRadius = CornerRadius(w * 0.07f))
        }
    }
}

@Composable
private fun SearchBody(look: X360Look.Search, m: X360Metrics, width: Dp, height: Dp) {
    // After the console's search bar: a flat bar across the whole width, its words in lower case at the left in the
    // regular weight, and a magnifier at the far end, heavy, its ring up and to the right of its handle.
    val green = X360Colors.green
    Box(Modifier.fillMaxSize().background(Color.White)) {
        Text(
            look.query.ifBlank { look.hint },
            style = x360Style(height * 0.40f, FontWeight.Normal),
            color = if (look.query.isBlank()) X360Colors.inkSoft else X360Colors.ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = height * 0.28f, end = height * 1.2f),
        )
        Canvas(Modifier.align(Alignment.CenterEnd).padding(end = height * 0.36f).size(height * 0.46f)) {
            val s = size.minDimension
            val stroke = s * 0.12f
            val r = s * 0.30f
            val c = Offset(s * 0.64f, s * 0.36f)
            drawCircle(green, radius = r, center = c, style = Stroke(width = stroke))
            // The handle runs from the ring's lower left to the corner.
            val from = Offset(c.x - r * 0.707f, c.y + r * 0.707f)
            drawLine(green, from, Offset(s * 0.07f, s * 0.93f), strokeWidth = stroke * 1.25f, cap = StrokeCap.Butt)
        }
    }
}

@Composable
private fun NoteBody(look: X360Look.Note, m: X360Metrics) {
    // A dark pane, readable on the light floor and on a picture alike.
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)), contentAlignment = Alignment.Center) {
        Text(look.text, style = x360Style(m.labelSize * 1.15f, FontWeight.Light), color = X360Colors.textSoft,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(m.pad))
    }
}

// ---------------------------------------------------------------- header

/**
 * The channel names across the top, lowercase: the current one in white, the others in grey, and
 * any one white while it is hovered, whether the selection (the pad) is on it or a pointer is. The
 * row follows the current one when it does not fit (portrait). [idle] is the grey of the others, and [shadow] goes under the
 * words where they sit on a picture instead of the dark floor.
 */
@Composable
internal fun X360Tabs(
    m: X360Metrics,
    labels: List<String>,
    current: Int,
    onTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
    idle: Color = X360Colors.channelIdle,
    shadow: Shadow? = null,
) {
    val scroll = rememberScrollState()
    val starts = remember { mutableStateMapOf<Int, Int>() }
    LaunchedEffect(current) {
        starts[current]?.let { scroll.animateScrollTo(it, tween(X360_CHANNEL_MS, easing = X360Ease)) }
    }
    Row(modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(m.tabSpacing)) {
        labels.forEachIndexed { i, label ->
            val hover = remember { MutableInteractionSource() }
            val hovered by hover.collectIsHoveredAsState()
            val color by animateColorAsState(
                if (i == current || hovered) X360Colors.channel else idle,
                tween(220), label = "x360-tab",
            )
            Text(
                label,
                style = x360Style(m.tabSize).let { if (shadow != null) it.copy(shadow = shadow) else it },
                color = color,
                maxLines = 1,
                modifier = Modifier
                    .onGloballyPositioned { starts[i] = it.positionInParent().x.toInt() }
                    .hoverable(hover)
                    .pointerInput(i, onTab) { detectTapGestures { onTab(i) } }
                    .semantics {
                        role = Role.Tab
                        selected = i == current
                    },
            )
        }
    }
}

/**
 * The player's picture as the profile screen set it, cropped square; the console's green tile with
 * a person on it when they have none (or while it loads).
 */
@Composable
internal fun X360Gamerpic(picture: Any?, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier.background(Brush.linearGradient(listOf(X360Colors.green, X360Colors.greenDeep))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(XdIcons.user, null, Modifier.size(minOf(maxWidth, maxHeight) * 0.62f), tint = Color.White)
        if (picture != null) AsyncImage(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** The player's corner, top right on every channel: their name and a line, then their picture. */
@Composable
internal fun X360Profile(m: X360Metrics, name: String, line: String, onClick: () -> Unit, modifier: Modifier = Modifier, picture: Any? = null) {
    Row(
        modifier
            .pointerInput(onClick) { detectTapGestures { onClick() } }
            .semantics(mergeDescendants = true) { role = Role.Button },
        horizontalArrangement = Arrangement.spacedBy(m.px(12f)),
    ) {
        Column(horizontalAlignment = Alignment.End) {
            Text(name, style = x360Style(m.tagSize), color = X360Colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = x360Style(m.subSize), color = X360Colors.textSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        X360Gamerpic(picture, Modifier.size(m.picSize))
    }
}

/** Button hints along the bottom of a drilled-in view: the pad's coloured buttons and a word each. */
@Composable
internal fun X360Legend(m: X360Metrics, hints: List<Triple<String, String, () -> Unit>>, modifier: Modifier = Modifier) {
    Row(
        modifier.widthIn(max = (m.canvasW - m.margin * 2).coerceAtLeastDp(0.dp)),
        horizontalArrangement = Arrangement.spacedBy(m.px(28f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((button, label, onClick) in hints) {
            Row(
                Modifier.weight(1f, fill = false).pointerInput(button, onClick) { detectTapGestures { onClick() } },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(m.px(8f)),
            ) {
                ButtonGlyph(button, size = m.px(26f).coerceAtLeastDp(18.dp))
                Text(label, style = x360Style(m.subSize), color = X360Colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun Dp.coerceAtLeastDp(min: Dp): Dp = if (this < min) min else this
