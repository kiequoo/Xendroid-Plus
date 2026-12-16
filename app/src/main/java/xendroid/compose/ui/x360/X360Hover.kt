package xendroid.compose.ui.x360

/*
 * How the player floats on the social page when selected: how high, how it swells, and what the shadow on
 * the floor does meanwhile. Pure numbers, so they are tested without a screen.
 */

/** How high a selected figure hovers, as a fraction of its own height. */
internal const val X360_FLOAT = 0.05f

/** How far it swells above that, at the top of the slow bob. */
internal const val X360_BOB = 0.012f

/**
 * How far above the floor a figure is, as a fraction of its height: [rise] is 0 on the floor and 1
 * hovering (a spring, so it may overshoot a little either way, and a figure never sinks below the
 * floor), [bob] the slow swell from 0 to 1 while it hovers.
 */
internal fun x360Hover(rise: Float, bob: Float): Float = rise.coerceAtLeast(0f) * (X360_FLOAT + bob.coerceIn(0f, 1f) * X360_BOB)

/** How wide the shadow on the floor stays while the figure is [lift] off it: 1 standing, tighter higher up. */
internal fun x360ShadowSpread(lift: Float): Float = 1f - 0.3f * (lift / X360_FLOAT).coerceIn(0f, 1.3f)

/** How dark that shadow is next to the standing figure's (1): fading as it hovers. */
internal fun x360ShadowStrength(lift: Float): Float = 1f - 0.5f * (lift / X360_FLOAT).coerceIn(0f, 1.3f)

/**
 * How far a page's columns have slid behind the page itself, as a share of the trail, when the page is [delta] pages
 * from the one in view (negative before it, positive after): zero in view, growing as it slides, and zero again a
 * whole page away, where the next page's first column peeks in at the edge (and the last of the one before it) and
 * must stand where the page put it.
 */
internal fun x360ColumnTrail(delta: Float): Float {
    val d = delta.coerceIn(-1f, 1f)
    return d * (1f - d * d)
}

/**
 * How far a page [delta] pages from the one in view is shifted across, in pixels: a [pitch] a page, so the next
 * one's first column peeks in at the edge. A page that must not peek in (the search page, left of home) goes
 * a whole [screen] a page instead once it is behind the one in view, so it is clear of the edge when that is at rest.
 */
internal fun x360PageShift(delta: Float, pitch: Float, screen: Float, noPeek: Boolean): Float =
    if (noPeek && delta < 0f) delta * screen else delta * pitch

/** How far back the page beside the one in view lies, as a size: the tiles that peek in are this much of their size. */
internal const val X360_FAR_SCALE = 0.7f

/** And as a brightness: they show through this much, so they are dim as if far off in the fog. */
internal const val X360_FAR_ALPHA = 0.5f

/** How far back a page [delta] pages from the one in view is: 0 in view, 1 (all the way back) a page off or more. */
internal fun x360Depth(delta: Float): Float = kotlin.math.abs(delta).coerceIn(0f, 1f)

/** The size a page [delta] pages from the one in view is drawn at: it grows to full size as it slides in. */
internal fun x360PageScale(delta: Float): Float = 1f - (1f - X360_FAR_SCALE) * x360Depth(delta)

/** How much of a page [delta] pages from the one in view shows through: it brightens as it slides in. */
internal fun x360PageBrightness(delta: Float): Float = 1f - (1f - X360_FAR_ALPHA) * x360Depth(delta)
