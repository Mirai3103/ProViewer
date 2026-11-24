package com.proviewer.app.nav

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.proviewer.app.ProViewerApp
import com.proviewer.app.library.FolderAccess
import com.proviewer.app.library.db.RootEntity
import com.proviewer.app.library.scan.SafTree
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A folder add or remove that failed; the host shows the matching message. */
enum class FolderError { Add, Remove }

/**
 * Owns the [NavStack] so it survives rotation (the saved copy in `onSaveInstanceState` only
 * matters after process death), and runs the folder add/remove work on [viewModelScope] so it
 * mutates the live stack whichever Activity instance is current. No Activity is captured.
 */
class NavViewModel(application: Application) : AndroidViewModel(application) {
    private val app get() = getApplication<ProViewerApp>()
    private val folderAccess = FolderAccess(application)

    /** Null until the initial route is resolved (the host shows a loading frame). */
    var nav: NavStack? by mutableStateOf(null)
        private set

    /** What went wrong with the last folder add/remove, or null; cleared by [clearFolderError]. */
    var folderError: FolderError? by mutableStateOf(null)
        private set

    private var started = false

    /**
     * Called by every Activity instance; only the first call per ViewModel does anything. Restores
     * the stack from [saved] (process death) or resolves the initial route from the DB on IO.
     * A restored Reader route is kept: the host reopens it from the database (the reader's
     * ViewModel is fresh after process death). Without saved state the app always starts at
     * the Library (or First run), never in a reader.
     */
    fun start(saved: List<String>?) {
        if (started) return
        started = true
        if (saved != null) {
            nav = NavStack.restore(saved)
            return
        }
        viewModelScope.launch {
            val hasRoots = withContext(Dispatchers.IO) { app.libraryDb.libraryDao().rootList().isNotEmpty() }
            nav = NavStack(listOf(if (hasRoots) Route.Library else Route.FirstRun))
        }
    }

    /** Forgets the last folder failure (the picker was cancelled, or another action started). */
    fun clearFolderError() {
        folderError = null
    }

    /** Grants, stores and scans a newly picked folder, then shows the Library. */
    fun addRoot(treeUri: Uri) {
        folderError = null
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                try {
                    folderAccess.take(treeUri)
                    try {
                        val name = runCatching { SafTree(app.contentResolver).rootEntry(treeUri).name }.getOrNull()
                            ?.takeIf { it.isNotBlank() }
                            ?: treeUri.lastPathSegment
                            ?: treeUri.toString()
                        app.libraryDb.libraryDao().upsertRoot(
                            RootEntity(treeUri.toString(), name, true, System.currentTimeMillis()),
                        )
                    } catch (e: CancellationException) {
                        throw e // the root may already be stored: keep its grant
                    } catch (e: Exception) {
                        folderAccess.release(treeUri) // do not keep a grant for a root that was not stored
                        throw e
                    }
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "adding folder $treeUri failed", e)
                    false
                }
            }
            if (!added) {
                folderError = FolderError.Add
                return@launch
            }
            app.requestScan()
            nav?.replaceAll(Route.Library)
        }
    }

    /** Removes the root and its library data, releases the grant; back to FirstRun when none is left. */
    fun removeRoot(root: RootEntity) {
        folderError = null
        viewModelScope.launch {
            val noneLeft = withContext(Dispatchers.IO) {
                try {
                    val dao = app.libraryDb.libraryDao()
                    dao.removeRoot(root.treeUri)
                    folderAccess.release(Uri.parse(root.treeUri))
                    dao.rootList().isEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "removing folder ${root.treeUri} failed", e)
                    null
                }
            }
            when (noneLeft) {
                null -> folderError = FolderError.Remove
                true -> nav?.replaceAll(Route.FirstRun)
                false -> Unit
            }
        }
    }

    private companion object {
        const val TAG = "NavViewModel"
    }
}
