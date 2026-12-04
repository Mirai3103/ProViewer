package com.proviewer.app

import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import com.proviewer.app.bench.CorpusGenerator
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileNotFoundException
import java.util.zip.ZipFile

/**
 * Debug-only read-only [DocumentsProvider] (authority [TestTree.AUTHORITY]) serving the in-memory
 * fixture tree held by [TestTree]. Files are corpus CBZs (generated into `cacheDir/tree-corpus`),
 * small solid-colour JPEGs and tiny text files. It runs in the app process (see the debug
 * manifest), so tests mutate [TestTree] directly and the provider sees the change immediately.
 */
class TestTreeProvider : DocumentsProvider() {

    override fun onCreate(): Boolean {
        TestTree.cacheDir = requireNotNull(context).cacheDir
        return true
    }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION)
        cursor.newRow()
            .add(Root.COLUMN_ROOT_ID, TestTree.ROOT_ID)
            .add(Root.COLUMN_DOCUMENT_ID, TestTree.ROOT_ID)
            .add(Root.COLUMN_TITLE, "ProViewer fixture")
            .add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY)
            .add(Root.COLUMN_MIME_TYPES, "*/*")
        return cursor
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        addRow(cursor, documentId, TestTree.node(documentId) ?: throw FileNotFoundException("no such document $documentId"))
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val parent = TestTree.node(parentDocumentId) ?: throw FileNotFoundException("no such document $parentDocumentId")
        if (!parent.isDir) throw FileNotFoundException("not a directory: $parentDocumentId")
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        for ((id, node) in TestTree.children(parentDocumentId)) addRow(cursor, id, node)
        return cursor
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("read-only provider, mode=$mode")
        val node = TestTree.node(documentId) ?: throw FileNotFoundException("no such document $documentId")
        if (node.isDir) throw FileNotFoundException("is a directory: $documentId")
        return ParcelFileDescriptor.open(fileFor(node), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean =
        documentId == parentDocumentId || documentId.startsWith("$parentDocumentId/")

    private fun addRow(cursor: MatrixCursor, id: String, node: TestTree.Node) {
        val row = cursor.newRow()
            .add(Document.COLUMN_DOCUMENT_ID, id)
            .add(Document.COLUMN_DISPLAY_NAME, id.substringAfterLast('/'))
            .add(Document.COLUMN_MIME_TYPE, if (node.isDir) Document.MIME_TYPE_DIR else mimeOf(id))
            .add(Document.COLUMN_LAST_MODIFIED, node.lastModified)
            .add(Document.COLUMN_FLAGS, 0)
        if (!node.isDir) row.add(Document.COLUMN_SIZE, fileFor(node).length())
    }

    private fun mimeOf(id: String): String = when (id.substringAfterLast('.', "").lowercase()) {
        "cbz", "zip" -> "application/zip"
        "jpg", "jpeg" -> "image/jpeg"
        "txt" -> "text/plain"
        else -> "application/octet-stream"
    }

    private fun fileFor(node: TestTree.Node): File {
        val cache = requireNotNull(context).cacheDir
        return when (val src = requireNotNull(node.source)) {
            is TestTree.Source.Corpus -> TestTree.corpusFile(src.name)
            is TestTree.Source.Jpeg -> synchronized(fileLock) {
                File(cache, "$JPEG_DIR/%08x.jpg".format(src.color)).also { if (!it.isFile) writeJpeg(it, src.color) }
            }
            is TestTree.Source.Bytes -> synchronized(fileLock) {
                File(cache, "$BYTES_DIR/${src.data.contentHashCode()}.bin").also {
                    if (!it.isFile) {
                        it.parentFile?.mkdirs()
                        it.writeBytes(src.data)
                    }
                }
            }
        }
    }

    private fun writeJpeg(file: File, color: Int) {
        file.parentFile?.mkdirs()
        val bitmap = Bitmap.createBitmap(JPEG_WIDTH, JPEG_HEIGHT, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
    }

    private companion object {
        const val JPEG_DIR = "tree-jpeg"
        const val BYTES_DIR = "tree-bytes"
        const val JPEG_WIDTH = 64
        const val JPEG_HEIGHT = 96
        val fileLock = Any()

        val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_TITLE,
            Root.COLUMN_FLAGS,
            Root.COLUMN_MIME_TYPES,
        )
        val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
        )
    }
}

/**
 * The fixture tree behind [TestTreeProvider]: an in-memory model keyed by relative path, living in
 * the app process so instrumented tests can [mutate] and [reset] it. Document ids are stable
 * relative paths under [ROOT_ID], e.g. `fixture/Alpha/Chapter 1.cbz`.
 */
object TestTree {
    const val AUTHORITY = "com.proviewer.app.test.tree"
    const val ROOT_ID = "fixture"

    /** Solid colours of the generated 64x96 JPEGs, so tests can assert on rendered pixels. */
    val COVER_COLOR: Int = 0xFF3366CC.toInt()
    val PAGE_COLORS: List<Int> = listOf(0xFFCC3333.toInt(), 0xFF33AA55.toInt(), 0xFFEEBB22.toInt())

    internal val CORPUS_NAMES = listOf("mixed-small.cbz", "two-page.cbz", "webtoon-long.cbz", "double-spread.cbz")

    /** The app's cache dir, set by [TestTreeProvider.onCreate] (the provider runs in the app process). */
    @Volatile
    internal var cacheDir: File? = null

    // A separate dir from TestCbzProvider's `corpus`, which is stamped with a different name list.
    private const val CORPUS_DIR = "tree-corpus"
    private const val CORPUS_SCALE = 0.05f
    private val corpusLock = Any()

    @Volatile
    private var corpusReady = false

    /** The generated corpus CBZ [name]; the corpus is generated on first use. */
    internal fun corpusFile(name: String): File {
        val dir = File(requireNotNull(cacheDir) { "TestTreeProvider is not created yet" }, CORPUS_DIR)
        if (!corpusReady) {
            synchronized(corpusLock) {
                if (!corpusReady) {
                    runBlocking { CorpusGenerator.ensure(dir, CORPUS_SCALE, CORPUS_NAMES) }
                    corpusReady = true
                }
            }
        }
        return File(dir, name)
    }

    fun treeUri(root: String): Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, root)

    sealed interface Source {
        data class Corpus(val name: String) : Source
        data class Jpeg(val color: Int) : Source
        class Bytes(val data: ByteArray) : Source
    }

    class Node(val isDir: Boolean, val source: Source?, val lastModified: Long)

    /** Edits applied by [mutate]. Paths are relative to the root, e.g. `"Alpha/Chapter 3.cbz"`. */
    class Editor internal constructor(private val nodes: MutableMap<String, Node>) {
        /** Adds a file whose bytes are the corpus CBZ [sourceName] (one of the four fixture corpus names). */
        fun add(path: String, sourceName: String) {
            require(sourceName in CORPUS_NAMES) { "unknown corpus file $sourceName" }
            put(path, Source.Corpus(sourceName))
        }

        fun add(path: String, bytes: ByteArray) = put(path, Source.Bytes(bytes))

        /**
         * Adds every file entry of the corpus CBZ [corpusName] as a file under [dirPath], keeping the
         * entry's relative name: the extracted twin of `add("<dirPath>.cbz", corpusName)`.
         */
        fun addExtracted(dirPath: String, corpusName: String) {
            require(corpusName in CORPUS_NAMES) { "unknown corpus file $corpusName" }
            ZipFile(corpusFile(corpusName)).use { zip ->
                for (entry in zip.entries()) {
                    if (entry.isDirectory) continue
                    add("$dirPath/${entry.name}", zip.getInputStream(entry).use { it.readBytes() })
                }
            }
        }

        fun addJpeg(path: String, color: Int) = put(path, Source.Jpeg(color))

        fun addDir(path: String) = putDirs(path)

        /** Removes [path] and everything below it. */
        fun remove(path: String) {
            nodes.keys.removeAll { it == path || it.startsWith("$path/") }
        }

        private fun put(path: String, source: Source) {
            putDirs(path.substringBeforeLast('/', ""))
            nodes[path] = Node(false, source, System.currentTimeMillis())
        }

        private fun putDirs(dirPath: String) {
            var acc = ""
            for (part in dirPath.split('/').filter { it.isNotEmpty() }) {
                acc = if (acc.isEmpty()) part else "$acc/$part"
                if (nodes[acc]?.isDir != true) nodes[acc] = Node(true, null, System.currentTimeMillis())
            }
        }
    }

    private val lock = Any()
    private val nodes = LinkedHashMap<String, Node>()
    private val rootNode = Node(true, null, System.currentTimeMillis())

    init {
        reset()
    }

    /** Applies [edit] to the in-memory tree; the provider serves the new state on the next query. */
    fun mutate(edit: Editor.() -> Unit) {
        synchronized(lock) { Editor(nodes).edit() }
    }

    /** Restores the default fixture tree. */
    fun reset() {
        synchronized(lock) {
            nodes.clear()
            Editor(nodes).apply {
                addJpeg("Alpha/cover.jpg", COVER_COLOR)
                add("Alpha/Chapter 1.cbz", "mixed-small.cbz")
                add("Alpha/Chapter 2.cbz", "two-page.cbz")
                add("Alpha/Chapter 10.cbz", "mixed-small.cbz")
                add("Strip/Ep 1.cbz", "webtoon-long.cbz")
                PAGE_COLORS.forEachIndexed { i, color -> addJpeg("Loose Pics/%02d.jpg".format(i + 1), color) }
                add("Oneshot.cbz", "double-spread.cbz")
                add(".hidden/x.cbz", "mixed-small.cbz")
                add("Empty/notes.txt", "just a note".toByteArray())
            }
        }
    }

    internal fun node(documentId: String): Node? = synchronized(lock) {
        val path = relativePath(documentId) ?: return null
        if (path.isEmpty()) rootNode else nodes[path]
    }

    /** Direct children of the directory [documentId] as (document id, node) pairs. */
    internal fun children(documentId: String): List<Pair<String, Node>> = synchronized(lock) {
        val path = relativePath(documentId) ?: return emptyList()
        val prefix = if (path.isEmpty()) "" else "$path/"
        nodes.entries
            .filter { it.key.startsWith(prefix) && !it.key.substring(prefix.length).contains('/') }
            .map { "$ROOT_ID/${it.key}" to it.value }
    }

    private fun relativePath(documentId: String): String? = when {
        documentId == ROOT_ID -> ""
        documentId.startsWith("$ROOT_ID/") -> documentId.removePrefix("$ROOT_ID/")
        else -> null
    }
}
