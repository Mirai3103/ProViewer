package com.proviewer.app.reader

/**
 * Pure tap-zone presets and hit test. No Android types: exercised by JVM unit tests.
 *
 * Every layout is a 3x3 grid of thirds; a preset only decides which action each cell triggers.
 */

/** The reader's tap-zone preset. */
enum class TapZones { Default, Kindle, Off }

/**
 * One tap zone: a rectangle in unit-square fractions ([0, 1]) and the action it triggers. The
 * rectangle is half-open (`left <= fx < right`, `top <= fy < bottom`), except that a fraction of
 * exactly 1 counts as inside the last zone.
 */
data class TapZone(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val action: TapAction,
)

private const val THIRD = 1f / 3f
private const val TWO_THIRDS = 2f / 3f
private val EDGES = floatArrayOf(0f, THIRD, TWO_THIRDS, 1f)

/**
 * The zones of [zones] for paged ([webtoon] false) or Webtoon reading. The zones never overlap;
 * Default and Kindle tile the whole unit square and Off returns an empty list.
 *
 * Paged: the side columns turn pages and mirror for [Direction.Rtl]; the centre column is
 * Previous / Menu / Next for Default and Next / Menu / Next for Kindle. Webtoon ignores
 * [direction]: top band Previous, middle band Next with the Menu in its centre, bottom band Next.
 */
fun tapZoneLayout(zones: TapZones, direction: Direction, webtoon: Boolean): List<TapZone> {
    if (zones == TapZones.Off) return emptyList()
    val menu = TapAction.ToggleOverlay
    val prev = TapAction.Previous
    val next = TapAction.Next
    val grid: List<List<TapAction>> = if (webtoon) {
        listOf(
            listOf(prev, prev, prev),
            listOf(next, menu, next),
            listOf(next, next, next),
        )
    } else {
        val (leftSide, rightSide) =
            if (direction == Direction.Ltr) prev to next else next to prev
        val centreTop = if (zones == TapZones.Kindle) next else prev
        listOf(
            listOf(leftSide, centreTop, rightSide),
            listOf(leftSide, menu, rightSide),
            listOf(leftSide, next, rightSide),
        )
    }
    return buildList {
        for (row in 0..2) {
            for (col in 0..2) {
                add(TapZone(EDGES[col], EDGES[row], EDGES[col + 1], EDGES[row + 1], grid[row][col]))
            }
        }
    }
}

/**
 * The action of the zone containing the tap at ([x], [y]) in a [width] x [height] area, or null
 * for [TapZones.Off], a non-positive size, or a point outside the area.
 */
fun tapZoneAction(
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    zones: TapZones,
    direction: Direction,
    webtoon: Boolean,
): TapAction? {
    if (width <= 0f || height <= 0f) return null
    val fx = x / width
    val fy = y / height
    return tapZoneLayout(zones, direction, webtoon).firstOrNull { zone ->
        inside(fx, zone.left, zone.right) && inside(fy, zone.top, zone.bottom)
    }?.action
}

private fun inside(f: Float, start: Float, end: Float): Boolean =
    f >= start && (f < end || (end >= 1f && f <= 1f))

/**
 * Tells a tap from the touch that stopped a motion the user started (a Webtoon fling after a drag
 * release, a pager settle after a drag). Feed it every pointer down with [onDown]; a tap handler
 * asks [admit] and ignores the tap when it is false. The motion itself stops as usual: only the
 * tap is dropped. Main-thread only.
 */
class TapGate {
    private var stopper = false

    /** A pointer went down; [userMotion] is whether a user-started motion was running. */
    fun onDown(userMotion: Boolean) {
        stopper = userMotion
    }

    /** False exactly when the latest [onDown] had `userMotion = true`. */
    fun admit(): Boolean = !stopper
}
