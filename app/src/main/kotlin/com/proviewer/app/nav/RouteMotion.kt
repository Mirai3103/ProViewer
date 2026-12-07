package com.proviewer.app.nav

/** How the screen changes when the navigation stack changes. */
enum class RouteMotion { Forward, Back, Fade, None }

/**
 * Identity of the composition that shows [route]. Every reader route shares one key, so moving to
 * the next chapter (`replaceTop`) keeps the same reader composition instead of animating.
 */
fun motionKey(route: Route): String = when (route) {
    is Route.Reader -> "reader"
    Route.Benchmark -> "benchmark"
    else -> route.toString()
}

/** The motion for a stack change from [from] to [to] (both bottom to top, never empty). */
fun routeMotion(from: List<Route>, to: List<Route>): RouteMotion {
    val fromTop = from.last()
    val toTop = to.last()
    return when {
        motionKey(fromTop) == motionKey(toTop) -> RouteMotion.None
        fromTop is Route.Reader || toTop is Route.Reader ||
            fromTop is Route.Benchmark || toTop is Route.Benchmark -> RouteMotion.Fade
        to.size > from.size -> RouteMotion.Forward
        to.size < from.size -> RouteMotion.Back
        else -> RouteMotion.Fade
    }
}
