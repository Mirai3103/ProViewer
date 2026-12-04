package com.proviewer.app.reader

/** A chapter the reader can move to: its document [uri] (also its progress key) and display [title]. */
data class ChapterRef(val uri: String, val title: String)

/**
 * The chapters around the open one in its series. Null (instead of an instance) for standalone
 * books and loose files, which have no chapter navigation at all.
 */
data class ChapterNeighbors(val currentTitle: String, val previous: ChapterRef?, val next: ChapterRef?)

/** The edge panel shown at the top ([Start], before the first unit) or the bottom ([End], after the last). */
enum class EdgePanel { Start, End }

/** What a page-turn step at a chapter edge does; see [edgeStep]. */
sealed interface EdgeOutcome {
    /** Not an edge step: the page turn does what it always did. */
    data object None : EdgeOutcome

    /** Show [panel] (null hides the shown panel); the step is consumed. */
    data class Show(val panel: EdgePanel?) : EdgeOutcome

    /** Leave the chapter for [target]. */
    data class Open(val target: ChapterRef) : EdgeOutcome
}

/**
 * One page-turn step ([forward] or backward) with respect to the chapter edges. [atFirst] and
 * [atLast] say the first / last unit (the top / bottom of the column in Webtoon) is shown, [panel]
 * is the edge panel currently shown. The first step at an edge shows its panel and the second
 * leaves for the neighbouring chapter; a step that is a key [repeat] never leaves (a held volume
 * key must not skip a chapter). Without neighbours ([n] null) there are no edges at all.
 */
fun edgeStep(
    panel: EdgePanel?,
    forward: Boolean,
    atFirst: Boolean,
    atLast: Boolean,
    n: ChapterNeighbors?,
    repeat: Boolean = false,
): EdgeOutcome {
    if (n == null) return EdgeOutcome.None
    return if (forward) {
        when {
            panel == EdgePanel.Start -> EdgeOutcome.Show(null)
            !atLast -> EdgeOutcome.None
            panel == EdgePanel.End ->
                if (n.next != null && !repeat) EdgeOutcome.Open(n.next) else EdgeOutcome.None
            else -> EdgeOutcome.Show(EdgePanel.End)
        }
    } else {
        when {
            panel == EdgePanel.End -> EdgeOutcome.Show(null)
            !atFirst -> EdgeOutcome.None
            panel == EdgePanel.Start ->
                if (n.previous != null && !repeat) EdgeOutcome.Open(n.previous) else EdgeOutcome.None
            else -> EdgeOutcome.Show(EdgePanel.Start)
        }
    }
}

/** The pull past a chapter edge that counts as one edge step, in dp (pager and Webtoon alike). */
internal const val EDGE_PULL_DP = 48
