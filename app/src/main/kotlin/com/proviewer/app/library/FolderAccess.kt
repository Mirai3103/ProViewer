package com.proviewer.app.library

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Persistable read grants on SAF trees. */
class FolderAccess(private val context: Context) {

    fun take(treeUri: Uri) {
        context.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun release(treeUri: Uri) {
        try {
            context.contentResolver.releasePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Nothing was persisted for this URI; releasing is already a no-op for the caller.
        }
    }

    /**
     * True when a read grant is persisted for [treeUri], or when its provider belongs to this app
     * (an app never needs a grant to read its own provider, e.g. the debug fixture tree).
     */
    fun isGranted(treeUri: Uri): Boolean {
        val persisted = context.contentResolver.persistedUriPermissions.any { it.uri == treeUri && it.isReadPermission }
        if (persisted) return true
        val authority = treeUri.authority ?: return false
        return context.packageManager.resolveContentProvider(authority, 0)?.packageName == context.packageName
    }
}
