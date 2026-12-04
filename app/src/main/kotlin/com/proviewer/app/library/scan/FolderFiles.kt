package com.proviewer.app.library.scan

/** One file of an image-folder chapter: [name] is the `/`-joined path relative to the chapter folder. */
data class FolderFile(val name: String, val uri: String, val size: Long)

/**
 * Every non-junk regular file under [dir], nested ones included, for `Engine.openEntries`. Mirrors the
 * engine's `FolderSource` rules: sub-directories are walked while their depth is below [maxDepth]
 * (the chapter folder itself is depth 0), and junk directories and files are never listed or
 * returned. The engine counts every entry it is handed toward its limits, so nothing pruned here may
 * reach it. No sorting and no page filtering: the engine does both.
 */
fun listFolderFiles(lister: ChildLister, dir: DocEntry, maxDepth: Int = 4): List<FolderFile> {
    val out = ArrayList<FolderFile>()
    fun walk(current: DocEntry, prefix: String, depth: Int) {
        for (child in lister.children(current)) {
            if (isJunkName(child.name)) continue
            if (child.isDir) {
                if (depth < maxDepth) walk(child, "$prefix${child.name}/", depth + 1)
            } else {
                out += FolderFile("$prefix${child.name}", child.uri, child.size)
            }
        }
    }
    walk(dir, "", 0)
    return out
}
