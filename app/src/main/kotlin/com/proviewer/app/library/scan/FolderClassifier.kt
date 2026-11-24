package com.proviewer.app.library.scan

/**
 * Pure classification of a folder tree into series and chapters (spec 5.2). Does no threading:
 * [ChildLister.children] is blocking and each directory is listed at most once per
 * [classifyTopLevel] call (or [classifyTopLevelSequence] iteration).
 *
 * - Series: a folder with at least one chapter candidate and at most one direct page image. Its
 *   non-candidate sub-folders are still walked for further series.
 * - Chapter: an archive, a folder with >= 2 direct page images, or a folder with exactly 1 whose
 *   sub-folders yield nothing. A folder that is a chapter is not classified further.
 * - Any other folder is walked, down to [maxDepth] levels below the granted root.
 * - A sub-folder is a chapter candidate with >= 2 direct images, or 1 image and no sub-folders.
 */
class FolderClassifier(private val lister: ChildLister, private val maxDepth: Int = 4) {

    /** [entry] is a direct child of the granted root (depth 1). */
    fun classifyTopLevel(entry: DocEntry): List<ScannedSeries> = classifyTopLevelSequence(entry).toList()

    /**
     * Lazy form of [classifyTopLevel]: yields each series as soon as it is found, so a caller can
     * persist a huge folder progressively. Lister exceptions propagate during iteration.
     */
    fun classifyTopLevelSequence(entry: DocEntry): Sequence<ScannedSeries> = sequence {
        if (isJunkName(entry.name)) return@sequence
        if (!entry.isDir) {
            if (isArchiveName(entry.name)) yield(standalone(archiveChapter(entry)))
            return@sequence
        }
        classifyDir(entry, 1, HashMap())
    }

    private class Listing(
        val images: List<DocEntry>,
        val archives: List<DocEntry>,
        val subDirs: List<DocEntry>,
    )

    /** Exceptions from the lister propagate: a failed listing is the caller's to handle. */
    private fun listing(dir: DocEntry, cache: MutableMap<String, Listing>): Listing =
        cache.getOrPut(dir.uri) {
            val kids = lister.children(dir)
                .filter { !isJunkName(it.name) }
                .sortedWith(compareBy(NaturalOrder) { it.name })
            Listing(
                images = kids.filter { !it.isDir && isPageName(it.name) },
                archives = kids.filter { !it.isDir && isArchiveName(it.name) },
                subDirs = kids.filter { it.isDir },
            )
        }

    /** A sub-folder is a chapter candidate with >= 2 direct page images, or 1 and no sub-folders. */
    private fun isCandidate(sub: DocEntry, cache: MutableMap<String, Listing>): Boolean {
        val l = listing(sub, cache)
        return l.images.size >= 2 || (l.images.size == 1 && l.subDirs.isEmpty())
    }

    /** Yields the series found in [dir] and below; returns how many it yielded. */
    private suspend fun SequenceScope<ScannedSeries>.classifyDir(
        dir: DocEntry,
        depth: Int,
        cache: MutableMap<String, Listing>,
    ): Int {
        val l = listing(dir, cache)
        // >= 2 direct images: a chapter; its sub-folders belong to it and are not inspected.
        if (l.images.size >= 2) {
            yield(standalone(imageFolderChapter(dir, cache)))
            return 1
        }
        val candidateDirs = l.subDirs.filter { isCandidate(it, cache) }
        val canWalk = depth + 1 <= maxDepth

        if (l.archives.isNotEmpty() || candidateDirs.isNotEmpty()) {
            val chapters = (l.archives.map { archiveChapter(it) } + candidateDirs.map { imageFolderChapter(it, cache) })
                .sortedWith(compareBy(NaturalOrder) { it.title })
            val cover = l.images.firstOrNull { it.name.substringBeforeLast('.').equals("cover", ignoreCase = true) }
                ?: l.images.singleOrNull()
            yield(ScannedSeries(dir.uri, dir.name, false, cover?.uri, chapters))
            var count = 1
            // Non-candidate sub-folders may hold further series.
            if (canWalk) for (sub in l.subDirs) if (sub !in candidateDirs) count += classifyDir(sub, depth + 1, cache)
            return count
        }

        var count = 0
        if (canWalk) for (sub in l.subDirs) count += classifyDir(sub, depth + 1, cache)
        // A lone image with nothing found below it is a one-page chapter.
        if (count == 0 && l.images.size == 1) {
            yield(standalone(imageFolderChapter(dir, cache)))
            count = 1
        }
        return count
    }

    private fun archiveChapter(e: DocEntry) =
        ScannedChapter(e.uri, e.name.substringBeforeLast('.'), ChapterKind.Archive, e.size, e.lastModified)

    private fun imageFolderChapter(dir: DocEntry, cache: MutableMap<String, Listing>): ScannedChapter {
        val images = listing(dir, cache).images
        return ScannedChapter(
            uri = dir.uri,
            title = dir.name,
            kind = ChapterKind.ImageFolder,
            size = images.sumOf { it.size },
            lastModified = maxOf(dir.lastModified, images.maxOfOrNull { it.lastModified } ?: 0L),
        )
    }

    /** A chapter that is its own series: same uri and title as the chapter. */
    private fun standalone(chapter: ScannedChapter) =
        ScannedSeries(chapter.uri, chapter.title, true, null, listOf(chapter))
}
