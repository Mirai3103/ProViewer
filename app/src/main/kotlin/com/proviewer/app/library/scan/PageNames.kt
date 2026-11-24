package com.proviewer.app.library.scan

private val PAGE_EXTENSIONS = setOf("jpg", "jpeg", "jfif", "png", "webp")
private val ARCHIVE_EXTENSIONS = setOf("cbz", "zip")

private fun extensionOf(name: String): String? {
    val dot = name.lastIndexOf('.')
    return if (dot < 0) null else name.substring(dot + 1).lowercase()
}

/** Hidden entries (`.`-prefixed, e.g. `._001.jpg`, `.nomedia`) and macOS archive debris. */
fun isJunkName(name: String): Boolean = name.startsWith(".") || name == "__MACOSX"

/** Mirrors the engine's `is_page_name`: a supported image extension on a non-junk name. */
fun isPageName(name: String): Boolean = !isJunkName(name) && extensionOf(name) in PAGE_EXTENSIONS

fun isArchiveName(name: String): Boolean = !isJunkName(name) && extensionOf(name) in ARCHIVE_EXTENSIONS
