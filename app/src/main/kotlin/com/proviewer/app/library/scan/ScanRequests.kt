package com.proviewer.app.library.scan

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Decides when a library scan is requested, so the launch scan and an explicit scan never both
 * walk the tree on the same start. [now] always scans and counts as the launch scan; [initial]
 * scans only if nothing has scanned (or asked to) yet in this process.
 */
class ScanRequests(private val scan: () -> Unit) {
    private val launched = AtomicBoolean(false)

    /** An explicit scan (a new folder, "rescan"); a later [initial] then does nothing. */
    fun now() {
        launched.set(true)
        scan()
    }

    /** The once-per-process launch scan. */
    fun initial() {
        if (launched.compareAndSet(false, true)) scan()
    }
}
