package com.proviewer.app.library.scan

/** Map-backed fake file system: a uri is the slash-joined path, "" is the granted root. */
internal class Tree {
    val kids = HashMap<String, MutableList<DocEntry>>()
    val listed = ArrayList<String>()

    fun lister() = ChildLister { dir ->
        listed += dir.uri
        kids[dir.uri].orEmpty()
    }

    fun entry(path: String): DocEntry {
        val parent = path.substringBeforeLast('/', "")
        return kids.getValue(parent).first { it.uri == path }
    }
}

internal class DirScope(val tree: Tree, val path: String) {
    private fun prefix() = if (path.isEmpty()) "" else "$path/"

    fun file(name: String, size: Long = 10, mtime: Long = 1) {
        tree.kids.getOrPut(path) { mutableListOf() } += DocEntry("${prefix()}$name", name, false, size, mtime)
    }

    fun dir(name: String, mtime: Long = 1, block: DirScope.() -> Unit = {}) {
        val uri = "${prefix()}$name"
        tree.kids.getOrPut(path) { mutableListOf() } += DocEntry(uri, name, true, 0, mtime)
        tree.kids.getOrPut(uri) { mutableListOf() }
        DirScope(tree, uri).block()
    }
}

internal fun tree(block: DirScope.() -> Unit): Tree = Tree().also { DirScope(it, "").block() }
