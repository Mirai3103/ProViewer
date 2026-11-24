package com.proviewer.app.library.scan

/** One child of a directory, as listed by the storage layer (SAF in production, a fake in tests). */
data class DocEntry(
    val uri: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val lastModified: Long,
)

/** Lists the direct children of a directory. Blocking: callers run it on an IO dispatcher. */
fun interface ChildLister {
    fun children(dir: DocEntry): List<DocEntry>
}

enum class ChapterKind { Archive, ImageFolder }

data class ScannedChapter(
    val uri: String,
    val title: String,
    val kind: ChapterKind,
    val size: Long,
    val lastModified: Long,
)

data class ScannedSeries(
    val uri: String,
    val title: String,
    val standalone: Boolean,
    val coverImageUri: String?,
    val chapters: List<ScannedChapter>,
)
