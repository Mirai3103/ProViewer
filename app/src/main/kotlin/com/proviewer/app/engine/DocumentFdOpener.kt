package com.proviewer.app.engine

import android.content.ContentResolver
import android.net.Uri
import uniffi.proviewer_core.DocumentOpener
import uniffi.proviewer_core.EngineException

/**
 * Hands the engine a read-only fd for entry `index` of an image folder. The engine calls this on its
 * worker threads (render and prefetch), possibly concurrently and never from the main thread; the
 * class is stateless over an immutable [uris] list, so it is thread-safe. The engine owns the
 * returned fd and closes it, hence `detachFd`.
 *
 * Any failure (a deleted document, a revoked grant, a null descriptor) is thrown as
 * [EngineException.Io], which the engine reports for that one page only.
 */
class DocumentFdOpener(
    private val resolver: ContentResolver,
    private val uris: List<Uri>,
) : DocumentOpener {

    override fun openDocument(index: UInt): Int {
        val uri = uris.getOrNull(index.toInt()) // a huge index wraps negative and misses too
            ?: throw EngineException.Io("no document $index")
        try {
            val pfd = resolver.openFileDescriptor(uri, "r")
                ?: throw EngineException.Io("no descriptor for document $index")
            return pfd.detachFd()
        } catch (e: EngineException) {
            throw e
        } catch (e: Exception) {
            throw EngineException.Io("${e::class.java.simpleName} opening document $index")
        }
    }
}
