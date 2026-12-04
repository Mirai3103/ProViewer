package com.proviewer.app.library

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/** Persisted URI grants beyond this many loose files are released, oldest first (Android allows 512 in total). */
const val LOOSE_GRANT_CAP = 64

/** One persisted URI permission: [isTree] marks a library folder grant, which is never trimmed. */
data class Grant(val uri: String, val isTree: Boolean, val persistedTime: Long)

/** The loose-file grants to release: the oldest ones beyond the newest [max]. Tree grants are never listed. */
fun grantsToRelease(grants: List<Grant>, max: Int = LOOSE_GRANT_CAP): List<String> =
    grants.filter { !it.isTree }
        .sortedByDescending { it.persistedTime }
        .drop(max)
        .map { it.uri }

object LooseGrants {
    /** Keeps the newest [LOOSE_GRANT_CAP] loose-file grants and releases the rest. Call off the main thread. */
    fun trim(resolver: ContentResolver) {
        val grants = resolver.persistedUriPermissions.map {
            Grant(it.uri.toString(), DocumentsContract.isTreeUri(it.uri), it.persistedTime)
        }
        for (uri in grantsToRelease(grants)) {
            try {
                resolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // Already gone: nothing to release.
            }
        }
    }
}
