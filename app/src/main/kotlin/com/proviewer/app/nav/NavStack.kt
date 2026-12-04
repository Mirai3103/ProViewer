package com.proviewer.app.nav

import androidx.compose.runtime.mutableStateListOf
import java.net.URLDecoder
import java.net.URLEncoder

/** A destination of the single-Activity navigation stack. */
sealed interface Route {
    data object FirstRun : Route
    data object Library : Route
    data class Series(val uri: String) : Route
    data class Reader(val uri: String, val progressKey: String) : Route
    data object Settings : Route
    data object Benchmark : Route
}

/**
 * A back stack of [Route]s. Backed by Compose snapshot state, so reading [top] in a composition
 * recomposes on push/pop. Pure Kotlin (no Android classes) so it can be unit-tested on the JVM.
 * The stack is never empty.
 */
class NavStack(initial: List<Route>) {
    private val entries = mutableStateListOf<Route>().apply {
        addAll(initial)
        require(isNotEmpty()) { "NavStack needs at least one route" }
    }

    val top: Route get() = entries.last()

    /**
     * Pushes [r]; a route equal to the one already on top is ignored (a double tap), and so is a
     * reader pushed over a reader (two quick taps on different chapters must not stack two).
     */
    fun push(r: Route) {
        val top = entries.last()
        if (top == r || (r is Route.Reader && top is Route.Reader)) return
        entries.add(r)
    }

    /** Removes the top route; returns false (and keeps it) when it is the only one left. */
    fun pop(): Boolean {
        if (entries.size <= 1) return false
        entries.removeAt(entries.lastIndex)
        return true
    }

    /** Replaces the top route with [r], keeping the routes below it (a reader moving to the next chapter). */
    fun replaceTop(r: Route) {
        check(entries.isNotEmpty()) { "NavStack is never empty" }
        entries[entries.lastIndex] = r
    }

    fun replaceAll(r: Route) {
        entries.clear()
        entries.add(r)
    }

    fun toList(): List<Route> = entries.toList()

    /** One string per route (`name|escaped-arg|...`), for `onSaveInstanceState`. */
    fun save(): ArrayList<String> = ArrayList(entries.map(::encode))

    companion object {
        /** Rebuilds a stack from [save]'s output; malformed entries are skipped (empty falls back to FirstRun). */
        fun restore(saved: List<String>): NavStack =
            NavStack(saved.mapNotNull(::decode).ifEmpty { listOf(Route.FirstRun) })

        private fun esc(s: String): String = URLEncoder.encode(s, "UTF-8")
        private fun unesc(s: String): String = URLDecoder.decode(s, "UTF-8")

        private fun encode(r: Route): String = when (r) {
            Route.FirstRun -> "firstrun"
            Route.Library -> "library"
            is Route.Series -> "series|${esc(r.uri)}"
            is Route.Reader -> "reader|${esc(r.uri)}|${esc(r.progressKey)}"
            Route.Settings -> "settings"
            Route.Benchmark -> "benchmark"
        }

        private fun decode(s: String): Route? {
            val parts = s.split('|')
            return try {
                when (parts[0]) {
                    "firstrun" -> Route.FirstRun
                    "library" -> Route.Library
                    "series" -> parts.getOrNull(1)?.let { Route.Series(unesc(it)) }
                    "reader" -> if (parts.size == 3) Route.Reader(unesc(parts[1]), unesc(parts[2])) else null
                    "settings" -> Route.Settings
                    "benchmark" -> Route.Benchmark
                    else -> null
                }
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
