package com.proviewer.app

import android.app.Application
import androidx.room.Room
import com.proviewer.app.library.FolderAccess
import com.proviewer.app.library.LibrarySortStore
import com.proviewer.app.library.cover.CoverStore
import com.proviewer.app.library.db.LibraryDb
import com.proviewer.app.library.scan.LibraryScanner
import com.proviewer.app.library.scan.SafTree
import com.proviewer.app.library.scan.ScanRequests
import com.proviewer.app.reader.ProgressRecorder
import com.proviewer.app.reader.ReaderControlsStore
import com.proviewer.app.reader.ReadingSettingsStore
import com.proviewer.app.reader.display.DisplayStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import uniffi.proviewer_core.Engine
import uniffi.proviewer_core.defaultEngineConfig
import java.io.File

/**
 * Process-wide application state. Owns the single [Engine] used by every screen and sweeps the
 * opened-copy cache directory at start (copies are also deleted when their book closes).
 */
class ProViewerApp : Application() {

    /** One engine per process, shared by the reader and the benchmark screen. */
    val engine: Engine = Engine(defaultEngineConfig())

    /** Library database; built lazily and only ever queried off the main thread (suspend / Flow DAOs). */
    val libraryDb: LibraryDb by lazy {
        Room.databaseBuilder(this, LibraryDb::class.java, "library.db").build()
    }

    /** Application-lifetime scope; the scanner dispatches its work onto IO itself. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Cover thumbnail cache for the library grid. */
    val covers: CoverStore by lazy { CoverStore(this, engine, libraryDb.libraryDao()) }

    /** Keeps the library tables in sync with the granted folders. Not started automatically. */
    val scanner: LibraryScanner by lazy {
        val safTree = SafTree(contentResolver)
        LibraryScanner(
            scope = appScope,
            dao = libraryDb.libraryDao(),
            access = FolderAccess(this),
            lister = safTree,
            rootEntry = safTree::rootEntry,
            onChaptersChanged = { covers.invalidate(it) },
        )
    }

    private val scanRequests = ScanRequests { scanner.requestScan() }

    /** The launch scan: starts the scanner the first time a scan is asked for in this process, then does nothing. */
    fun requestInitialScan() = scanRequests.initial()

    /** An explicit scan (new folder, rescan); it counts as the launch scan, so that one is not repeated. */
    fun requestScan() = scanRequests.now()

    /** Writes reading positions to the database, coalesced and off the main thread. */
    val progressRecorder: ProgressRecorder by lazy {
        ProgressRecorder(appScope, libraryDb.progressDao(), Dispatchers.IO, System::currentTimeMillis)
    }

    /**
     * Held by every read-modify-write of the global settings row, which four stores write (the
     * reading defaults, the display settings, the reader controls and the library sort).
     */
    private val globalSettingsLock = Mutex()

    /** One IO thread for all settings writes. */
    private val settingsIo = Dispatchers.IO.limitedParallelism(1)

    /** Global reading defaults and per-series overrides; writes are serialized on one IO thread. */
    val readingSettings: ReadingSettingsStore by lazy {
        ReadingSettingsStore(appScope, libraryDb.settingsDao(), settingsIo, globalSettingsLock)
    }

    /** Brightness, warm filter, invert and grayscale; shares the global row (and its lock) with [readingSettings]. */
    val display: DisplayStore by lazy {
        DisplayStore(appScope, libraryDb.settingsDao(), settingsIo, globalSettingsLock)
    }

    /** Tap-zone preset, menu button and first-open hint flag; shares the global row (and its lock) too. */
    val readerControls: ReaderControlsStore by lazy {
        ReaderControlsStore(appScope, libraryDb.settingsDao(), settingsIo, globalSettingsLock)
    }

    /** The library sort order; shares the global row (and its lock) too. */
    val librarySort: LibrarySortStore by lazy {
        LibrarySortStore(appScope, libraryDb.settingsDao(), settingsIo, globalSettingsLock)
    }

    /** Writes any pending reading position now; called when the app goes to the background. */
    fun flushProgress() {
        appScope.launch { progressRecorder.flush() }
    }

    override fun onCreate() {
        super.onCreate()
        // Delete any leftover copies from a previous process.
        File(cacheDir, "opened").deleteRecursively()
    }
}
