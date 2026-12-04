package com.proviewer.app.open

import android.content.ContentResolver
import android.net.Uri
import com.proviewer.app.engine.DocumentFdOpener
import com.proviewer.app.library.scan.DocEntry
import com.proviewer.app.library.scan.SafTree
import com.proviewer.app.library.scan.listFolderFiles
import uniffi.proviewer_core.Book
import uniffi.proviewer_core.Engine
import uniffi.proviewer_core.EngineException
import uniffi.proviewer_core.ExternalEntry

/**
 * Opens the image-folder chapter [dirUri] (a tree document URI) through `Engine.openEntries`: lists
 * the files once, then lets the engine pull each page's bytes through [DocumentFdOpener] on demand.
 * Nothing is copied and no grant is taken. Blocking: call on an IO dispatcher.
 *
 * Failures reach the caller as [EngineException]; a listing failure (provider error, revoked grant)
 * becomes [EngineException.Io].
 */
fun openImageFolder(resolver: ContentResolver, engine: Engine, dirUri: Uri, title: String): Book {
    val files = try {
        listFolderFiles(SafTree(resolver), DocEntry(dirUri.toString(), title, true, 0L, 0L))
    } catch (e: Exception) {
        throw EngineException.Io("${e::class.java.simpleName} listing the folder")
    }
    val entries = files.map { ExternalEntry(it.name, it.size.coerceAtLeast(0L).toULong()) }
    return engine.openEntries(entries, DocumentFdOpener(resolver, files.map { Uri.parse(it.uri) }))
}
