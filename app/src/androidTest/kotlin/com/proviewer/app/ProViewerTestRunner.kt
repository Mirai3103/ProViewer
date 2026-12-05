package com.proviewer.app

import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner
import com.proviewer.app.reader.TapHint

/**
 * The instrumentation runner of the app's tests. It switches the first-open tap-zone hint off: many
 * tests clear the database, so the hint would show on every reader open and cover the pages that
 * pixel tests read. A test about the hint turns it on and restores the flag afterwards.
 */
class ProViewerTestRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle?) {
        TapHint.enabled = false
        super.onCreate(arguments)
    }
}
