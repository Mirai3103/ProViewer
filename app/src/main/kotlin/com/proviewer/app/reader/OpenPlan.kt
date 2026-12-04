package com.proviewer.app.reader

/**
 * What the reader needs to start a book, resolved off the main thread by the host: where to start
 * reading, the effective reading [settings] and the [binding] changes are stored through (null
 * stores nothing). [neighbors] are the chapters around the book (null for a standalone book or a
 * loose file).
 */
data class OpenPlan(
    val start: StartPosition,
    val settings: ReadingSettings = ReadingSettings.Default,
    val binding: SettingsBinding? = null,
    val neighbors: ChapterNeighbors? = null,
)
