package com.proviewer.app.library.scan

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException

/**
 * Storage Access Framework implementation of [ChildLister]. Every [DocEntry.uri] it returns is the
 * tree-based document URI (`buildDocumentUriUsingTree`), which the tree grant covers for reading
 * and which doubles as the stable progress key. Blocking: callers run it on an IO dispatcher.
 */
class SafTree(private val resolver: ContentResolver) : ChildLister {

    /** The granted tree's root document; its name is the provider's display name for it. */
    fun rootEntry(treeUri: Uri): DocEntry {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        resolver.query(docUri, COLUMNS, null, null, null)?.use { c ->
            if (c.moveToFirst()) return entryFrom(c, treeUri)
        }
        throw IOException("cannot read root document of $treeUri")
    }

    override fun children(dir: DocEntry): List<DocEntry> {
        val dirUri = Uri.parse(dir.uri)
        val treeUri = DocumentsContract.buildTreeDocumentUri(
            requireNotNull(dirUri.authority) { "no authority in ${dir.uri}" },
            DocumentsContract.getTreeDocumentId(dirUri),
        )
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getDocumentId(dirUri))
        val cursor = resolver.query(childrenUri, COLUMNS, null, null, null)
            ?: throw IOException("provider returned no cursor for ${dir.uri}")
        return cursor.use { c ->
            buildList { while (c.moveToNext()) add(entryFrom(c, treeUri)) }
        }
    }

    private fun entryFrom(c: android.database.Cursor, treeUri: Uri): DocEntry {
        val id = c.getString(0)
        return DocEntry(
            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString(),
            name = c.getString(1) ?: id.substringAfterLast('/'),
            isDir = c.getString(2) == Document.MIME_TYPE_DIR,
            size = if (c.isNull(3)) 0L else c.getLong(3),
            lastModified = if (c.isNull(4)) 0L else c.getLong(4),
        )
    }

    private companion object {
        val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
        )
    }
}
