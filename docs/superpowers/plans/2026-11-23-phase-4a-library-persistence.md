# ProViewer Phase 4a — Library, Scanner and Reading Position Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The app asks once for the comics folder, scans it into a Room-backed library of series and chapters with covers and a Continue-reading entry, remembers the reading position of every chapter and loose file (including the Webtoon offset), restores it on reopen and after process death, and uses Material 3 Expressive for the new screens and the reader overlay.

**Architecture:** A pure Kotlin classifier turns SAF directory listings into series/chapters; a scanner walks each granted tree with `DocumentsContract` queries on IO and writes batches into Room. Screens observe Room `Flow`s. The reader gains a start position and a progress sink; a recorder coalesces position writes off the main thread. Navigation stays a plain in-Activity back stack (no navigation library), saved in the instance state so process death can reopen the reader from the database. No Rust change in 4a.

**Tech Stack:** Kotlin 2.4.21, AGP 9.5.1, Compose BOM → **latest stable** (Task 1; ≥ `2026.11.01`, `material3` ≥ 1.5.0), Room (latest stable, KSP), JUnit 4, kotlinx-coroutines-test. Rust core unchanged.

**Spec:** `docs/superpowers/specs/2026-11-23-phase-4-library-persistence-design.md` (owner-approved 2026-11-23; decisions F1–F6 in §2; this plan is round **4a** of §9). Previous: `docs/superpowers/specs/2026-11-22-phase-3-webtoon-two-page-design.md`, `docs/perf/phase3-reader.md`.

## Global Constraints

- **No real-device runs.** Every `adb`, `gradlew connected*` and install command sets `$env:ANDROID_SERIAL = 'emulator-5554'` (AVD `ProViewer_API37`). Never target serial `3B65BT02H6G00000`. `scripts/phase1-device-session.ps1`, `scripts/device-run.ps1`, `scripts/perf-capture.ps1` are not run. Emulator numbers are never performance results.
- Gradle needs adb on PATH for the `buildCore` preflight: in bash prefix `PATH="/e/AppDataLinks/Android/Sdk/platform-tools:$PATH"`; in PowerShell prepend `E:\AppDataLinks\Android\Sdk\platform-tools` to `$env:Path`.
- **SAF only.** No `MANAGE_EXTERNAL_STORAGE`, no storage permissions, no path resolution of content URIs.
- No SAF query, database I/O, cover decode/render or file I/O on the main thread.
- No UI animation runs while pages turn or the Webtoon column scrolls; the reader overlay is not composed while hidden.
- Existing reader behaviour (Phase 2–3) is unchanged except where a task says so. The test tags `reader-root`, `reader-overlay`, `reader-slider`, `reader-layout`, `reader-split`, `reader-shift`, `reader-dir`, `reader-fit`, `reader-page-<n>`, `reader-error-<n>`, `webtoon-viewport`, `engine-version`, and the page label texts (`"n / total"`, `"n–m / total"`) are kept.
- Progress identity = the SAF document URI string (`Uri.toString()`); loose files use the URI they were opened with.
- Strings: English source strings in `res/values/strings.xml` plus Vietnamese in `res/values-vi/strings.xml` for every new user-visible text (spec §5.1 designer's call).
- Expressive APIs marked `@ExperimentalMaterial3ExpressiveApi` are allowed with `@OptIn` at the use site.
- Release profile keeps `panic = "unwind"`; every `.so` 16 KB-aligned (`scripts/check-16kb.ps1`); release APK has no benchmark code (`scripts/check-release-clean.ps1`).
- Pin exact versions in `gradle/libs.versions.toml`. Docs/plans in **English**. Scripts: `powershell -NoProfile -ExecutionPolicy Bypass -File <script>`.
- **Commit only when the owner asks.** Ask once at the start whether commits are authorized during execution; every commit step runs only if so. Branch `phase-4` (already created from `origin/master` `5eed827`). The first commit (if authorized) adds the spec and this plan.
- **Preflight (not setup):** `scripts/check-env.ps1` passes; `emulator -list-avds` lists `ProViewer_API37`. No new tool is needed (Room/KSP are Gradle dependencies). If a preflight fails, stop and report; install nothing.
- Instrumented tests that touch the library clear it first (`LibraryDb` cleared in `@Before`, Task 3 seam) so test order never matters.

## Review Focus

1. **Chapter deleted or folder revoked while it is open or while a scan runs** — the open reader keeps reading (its fd is open), the next scan removes the chapter without crashing, progress writes for a URI with no chapter row still succeed. Pinned in Task 5 (`rescan_after_delete_removes_chapter_and_progress`) and Task 9 (`progress_write_for_unknown_uri_is_stored`).
2. **Rapid page turns and fling-stops** produce many position updates — writes are coalesced per key (latest wins), never on main, and the last one before `onStop` is flushed. Pinned in Task 8 (`recorder_coalesces_to_latest`, `recorder_flush_writes_pending`).
3. **Large trees** (hundreds of series, thousands of chapters) — series appear while the scan is still running, the grid scrolls without jank from DB work, a second ⟳ during a scan is coalesced. Pinned in Task 5 (`scan_emits_batches_before_finishing`, `second_request_during_scan_is_coalesced`).
4. **Odd names** — same titles differing only in case, Unicode/emoji names, `Chapter 2` vs `Chapter 10`, hidden `.nomedia`/`__MACOSX` — order is natural and stable, keys never collide (URI keys). Pinned in Task 2 (`natural_order_matches_engine_cases`, `hidden_and_macosx_are_skipped`).
5. **A chapter that changed on disk** (page count shrank since the saved position) — the reader opens at a clamped page, never out of range. Pinned in Task 8 (`start_position_clamps_to_page_count`).

---

## File map

Create (main, package `com.proviewer.app` unless noted):
- `library/scan/DocEntry.kt` — `DocEntry`, `ChildLister`, `ChapterKind`.
- `library/scan/NaturalOrder.kt` — Kotlin port of `core/src/natsort.rs`.
- `library/scan/PageNames.kt` — `isPageName`, `isArchiveName`, `isJunkName`.
- `library/scan/FolderClassifier.kt` — spec §5.2 rules.
- `library/scan/SyncPlan.kt` — pure diff of scanned vs stored.
- `library/scan/SafTree.kt` — `ChildLister` over `DocumentsContract`.
- `library/scan/LibraryScanner.kt` — walks roots, applies batches, coalesces requests.
- `library/db/Entities.kt`, `library/db/LibraryDao.kt`, `library/db/ProgressDao.kt`, `library/db/LibraryDb.kt`.
- `library/FolderAccess.kt` — persistable tree grants.
- `library/ContinueReading.kt` — pure Continue-reading choice.
- `library/cover/CoverStore.kt` — cover cache and rendering.
- `library/LibraryViewModel.kt`, `library/LibraryScreen.kt`, `library/SeriesScreen.kt`, `library/FirstRunScreen.kt`, `library/SettingsScreen.kt`.
- `nav/NavStack.kt` — `Route`, `NavStack` (saveable).
- `ui/Theme.kt` — `ProViewerTheme` (`MaterialExpressiveTheme`).
- `reader/Progress.kt` — `StartPosition`, `startPositionFor`, `ProgressSink`.
- `reader/ProgressRecorder.kt` — coalescing writer.
- `res/values/strings.xml`, `res/values-vi/strings.xml`.

Create (debug): `app/src/debug/kotlin/com/proviewer/app/TestTreeProvider.kt` + manifest entry.

Modify: `gradle/libs.versions.toml`, `build.gradle.kts` (root, KSP plugin), `app/build.gradle.kts`, `MainActivity.kt`, `ProViewerApp.kt`, `open/BookOpener.kt`, `reader/ReaderViewModel.kt`, `reader/ReaderScreen.kt` (overlay), `reader/webtoon/WebtoonViewport.kt` (settle callback, restore), `reader/webtoon/WebtoonLayout.kt` (`yOf(page, fraction)`, `fractionAt`). Delete `home/HomeScreen.kt` (replaced by First run + Library; its `engine-version` footer moves, Task 7).

Tests: JVM under `app/src/test/kotlin/com/proviewer/app/library/...` and `.../reader/`; instrumented under `app/src/androidTest/kotlin/com/proviewer/app/`.

---

### Task 1: Phase 3 suites green, BOM to latest, Room + KSP wired

**Files:**
- Modify: `gradle/libs.versions.toml`, `build.gradle.kts` (root), `app/build.gradle.kts`
- Create: `docs/perf/phase4-library.md` (start the record)

**Interfaces:**
- Produces: Room runtime/ktx/compiler and KSP available to `:app`; Compose BOM at the latest stable version; record file for later tasks.

- [ ] **Step 1: Ask the owner whether commits are authorized during execution.** Record the answer at the top of `docs/perf/phase4-library.md` ("Commits authorized: yes/no").
- [ ] **Step 2: Preflight.** Run `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/check-env.ps1` and `emulator -list-avds`. Expected: check passes; `ProViewer_API37` listed. Start the emulator if it is not running; `adb devices` must show `emulator-5554`.
- [ ] **Step 3: Baseline — run the Phase 3 instrumented suites on the unchanged code.**
  Run (PowerShell): `$env:ANDROID_SERIAL='emulator-5554'; ./gradlew :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.proviewer.app.WebtoonTest,com.proviewer.app.ReaderScreenTest,com.proviewer.app.TwoPageTest"`
  Expected: all pass. If any fails, stop: report the failure to the owner (these are the unverified Phase 3 review fixes) before changing anything.
- [ ] **Step 4: Find the latest stable versions** of `androidx.compose:compose-bom`, `androidx.room:room-runtime`, and the KSP Gradle plugin compatible with Kotlin 2.4.21 / AGP 9.5.1 (Google Maven `maven-metadata.xml` for androidx; Gradle plugin portal / GitHub releases for KSP). Write the three versions into `docs/perf/phase4-library.md`. If no KSP release supports AGP 9's built-in Kotlin, stop and report (do not fall back to kapt).
- [ ] **Step 5: Wire versions.** `libs.versions.toml`: set `composeBom`; add `room`, `ksp` versions; libraries `androidx-room-runtime`, `androidx-room-ktx`, `androidx-room-compiler`, `androidx-room-testing`; plugin `ksp = { id = "com.google.devtools.ksp", version.ref = "ksp" }`. Root `build.gradle.kts`: `alias(libs.plugins.ksp) apply false`. `app/build.gradle.kts`: apply `ksp`; `implementation(room-runtime, room-ktx)`, `ksp(room-compiler)`, `androidTestImplementation(room-testing)`, `androidTestImplementation(libs.kotlinx.coroutines.test)`; `ksp { arg("room.schemaLocation", "$projectDir/schemas") }`; add `$projectDir/schemas` as an androidTest assets dir (for `MigrationTestHelper`).
- [ ] **Step 6: Build and run all JVM tests.** `./gradlew :app:assembleDebug :app:testDebugUnitTest` → BUILD SUCCESSFUL, all tests pass (Phase 3 had 110).
- [ ] **Step 7: Re-run the three suites from Step 3** after the BOM bump. Expected: all pass. A failure caused by the BOM bump is fixed in this task (behaviour unchanged).
- [ ] **Step 8: Commit** (if authorized): spec, this plan, version changes, record. `git commit -m "build: Compose BOM latest, Room + KSP for Phase 4a"`

---

### Task 2: Natural order, page names and the folder classifier (pure)

**Files:**
- Create: `library/scan/DocEntry.kt`, `library/scan/NaturalOrder.kt`, `library/scan/PageNames.kt`, `library/scan/FolderClassifier.kt`
- Test: `app/src/test/kotlin/com/proviewer/app/library/scan/NaturalOrderTest.kt`, `PageNamesTest.kt`, `FolderClassifierTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  data class DocEntry(val uri: String, val name: String, val isDir: Boolean, val size: Long, val lastModified: Long)
  fun interface ChildLister { fun children(dir: DocEntry): List<DocEntry> }   // blocking; called on IO
  enum class ChapterKind { Archive, ImageFolder }
  object NaturalOrder : Comparator<String>
  fun isPageName(name: String): Boolean        // jpg jpeg jfif png webp, case-insensitive
  fun isArchiveName(name: String): Boolean     // cbz zip, case-insensitive
  fun isJunkName(name: String): Boolean        // starts with '.' or == "__MACOSX"
  data class ScannedChapter(val uri: String, val title: String, val kind: ChapterKind, val size: Long, val lastModified: Long)
  data class ScannedSeries(val uri: String, val title: String, val standalone: Boolean, val coverImageUri: String?, val chapters: List<ScannedChapter>)
  class FolderClassifier(lister: ChildLister, maxDepth: Int = 4) {
      fun classifyTopLevel(entry: DocEntry): List<ScannedSeries>   // entry = a direct child of a granted root
  }
  ```

- [ ] **Step 1: Write failing tests.**
  - `NaturalOrderTest.natural_order_matches_engine_cases`: port the assertions of `core/src/natsort.rs`'s tests verbatim (digit runs by value, case-insensitive text, ties by fewer leading zeros then raw), plus `listOf("Chapter 10","chapter 2","Chapter 1").sortedWith(NaturalOrder) == listOf("Chapter 1","chapter 2","Chapter 10")` and a Unicode case `"Tập 2" < "Tập 10"`.
  - `PageNamesTest`: `isPageName("a.JPG")`, `isPageName("x.jfif")`, `!isPageName("a.gif")`, `!isPageName(".hidden.jpg")`, `isArchiveName("v.CBZ")`, `isJunkName("__MACOSX")`, `isJunkName(".nomedia")`.
  - `FolderClassifierTest` with a map-backed fake `ChildLister` (helper `tree { dir("One Piece") { file("Chapter 001.cbz"); dir("Chapter 002") { file("01.jpg"); file("02.jpg") } } }`):
    - `series_of_archives_and_image_folders`: `One Piece/` → one series, standalone=false, chapters `[Chapter 001 (Archive), Chapter 002 (ImageFolder)]` in natural order; chapter title = file name without extension for archives, folder name for image folders.
    - `archive_at_root_is_standalone`: top-level `Oneshot.cbz` → series with `standalone=true`, `uri == chapter uri`, one chapter.
    - `image_folder_at_root_is_standalone`: top-level `Pics/{1.jpg,2.jpg}` → standalone, one `ImageFolder` chapter.
    - `single_direct_image_is_series_cover`: `S/{cover.jpg, Ch1.cbz}` → series, `coverImageUri == cover.jpg's uri`; `S/{folder.png, Ch1.cbz}` → `coverImageUri == folder.png's uri` (the single image).
    - `two_direct_images_make_a_chapter`: `Chapter 5/{01.jpg, 02.jpg, extra/{a.jpg}}` at top level → standalone `ImageFolder` chapter (sub-folders belong to it).
    - `nested_series_found_up_to_depth_4`: `A/B/C/S/{c1.cbz}` (S at depth 4) → series `S`; at depth 5 → nothing.
    - `empty_and_unreadable_folders_skipped`: folder with only `.txt` → nothing.
    - `hidden_and_macosx_are_skipped`: `.hidden/` and `__MACOSX/` never walked; `._x.cbz` not a chapter.
    - `size_and_mtime_of_image_folder`: chapter `size` = sum of direct image sizes, `lastModified` = max of direct image mtimes and the folder's own.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests "com.proviewer.app.library.scan.*"` → FAIL (unresolved references).
- [ ] **Step 3: Implement.** `NaturalOrder` mirrors `natural_cmp` chunk by chunk (ASCII digit runs, `lowercase()` per char for text). Classifier per spec §5.2: for a directory, list children once; count direct page images; collect chapter candidates (archives, and sub-dirs whose own listing has ≥ 1 direct page image); series iff candidates non-empty **and** direct images ≤ 1; else chapter iff direct images ≥ 2 (or ≥ 1 with no candidates); else walk sub-dirs (depth+1 ≤ maxDepth). A chapter found directly as the top-level entry (archive or image folder) is standalone. Sorting with `NaturalOrder` on names; junk filtered everywhere.
- [ ] **Step 4: Run** the same command → PASS.
- [ ] **Step 5: Commit** (if authorized) `feat(library): folder classifier and natural order`

---

### Task 3: Room database

**Files:**
- Create: `library/db/Entities.kt`, `library/db/LibraryDao.kt`, `library/db/ProgressDao.kt`, `library/db/LibraryDb.kt`
- Modify: `ProViewerApp.kt` (`val libraryDb: LibraryDb` lazily built, `"library.db"`)
- Test: `app/src/androidTest/kotlin/com/proviewer/app/library/LibraryDaoTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  @Entity("root") data class RootEntity(@PrimaryKey val treeUri: String, val name: String, val available: Boolean, val addedAt: Long)
  @Entity("series", FK rootUri -> root.treeUri CASCADE, index rootUri)
  data class SeriesEntity(@PrimaryKey val uri: String, val rootUri: String, val title: String, val standalone: Boolean, val coverImageUri: String?)
  @Entity("chapter", FK seriesUri -> series.uri CASCADE, index seriesUri)
  data class ChapterEntity(@PrimaryKey val uri: String, val seriesUri: String, val title: String, val ordinal: Int,
                           val kind: ChapterKind, val size: Long, val lastModified: Long, val pageCount: Int?)
  @Entity("progress") data class ProgressEntity(@PrimaryKey val uri: String, val title: String, val page: Int,
                           val webtoonFraction: Float?, val read: Boolean, val updatedAt: Long)
  data class SeriesSummary(val uri: String, val title: String, val standalone: Boolean, val coverImageUri: String?,
                           val rootAvailable: Boolean, val chapterCount: Int, val readCount: Int, val firstChapterUri: String?)
  data class ChapterRow(@Embedded val chapter: ChapterEntity, val page: Int?, val read: Boolean?, val updatedAt: Long?)  // progress columns, null when no row
  interface LibraryDao {
      fun roots(): Flow<List<RootEntity>>
      suspend fun rootList(): List<RootEntity>
      @Upsert suspend fun upsertRoot(root: RootEntity)
      suspend fun setRootAvailable(treeUri: String, available: Boolean)
      @Transaction suspend fun removeRoot(treeUri: String)          // deletes progress of its chapters, then the root (cascade)
      fun seriesSummaries(): Flow<List<SeriesSummary>>               // unsorted; UI sorts with NaturalOrder
      fun series(uri: String): Flow<SeriesSummary?>
      fun chapterRows(seriesUri: String): Flow<List<ChapterRow>>     // ORDER BY ordinal, LEFT JOIN progress
      suspend fun chapter(uri: String): ChapterEntity?
      suspend fun nextChapter(seriesUri: String, ordinal: Int): ChapterEntity?
      suspend fun chaptersOfRoot(rootUri: String): List<ChapterEntity>
      suspend fun seriesOfRoot(rootUri: String): List<SeriesEntity>
      @Transaction suspend fun applyBatch(series: List<SeriesEntity>, chapters: List<ChapterEntity>)   // upsert both
      @Transaction suspend fun deleteChapters(uris: List<String>)    // chapter rows + their progress
      @Transaction suspend fun deleteSeries(uris: List<String>)      // series (cascade) + progress of their chapters
      suspend fun setPageCount(uri: String, count: Int)
  }
  interface ProgressDao {
      @Upsert suspend fun upsert(p: ProgressEntity)
      suspend fun get(uri: String): ProgressEntity?
      fun latest(): Flow<ProgressEntity?>                             // ORDER BY updatedAt DESC LIMIT 1
      fun latestInSeries(seriesUri: String): Flow<ProgressEntity?>    // joined through chapter
      suspend fun setRead(uri: String, read: Boolean)                 // inserts a row (page 0) when none exists
      suspend fun markUnread(uri: String)                             // read=false, page=0, webtoonFraction=null
  }
  @Database(entities = [...], version = 1, exportSchema = true) abstract class LibraryDb : RoomDatabase()
  ```
  `ChapterKind` stored via a `@TypeConverter` (name string).
- Test seam: `LibraryDb.clearAllTables()` (Room built-in) used by instrumented tests' `@Before`.

- [ ] **Step 1: Write failing instrumented tests** (in-memory `Room.inMemoryDatabaseBuilder`), `LibraryDaoTest`:
  - `apply_batch_then_summaries_count_chapters_and_reads`: 1 root, 2 series (3 + 1 chapters), progress read on 2 chapters → summaries have `chapterCount` 3/1, `readCount` 2/0, `firstChapterUri` = ordinal 0.
  - `chapter_rows_join_progress_in_ordinal_order`.
  - `remove_root_cascades_and_deletes_progress`: after `removeRoot`, no series/chapters and no progress for its chapter URIs; a loose-file progress row survives.
  - `delete_chapters_removes_their_progress`.
  - `latest_returns_most_recent_and_latest_in_series_filters`.
  - `mark_unread_resets_page_and_flag`; `set_read_on_missing_row_inserts`.
  - `next_chapter_by_ordinal`.
  - `schema_v1_exported`: `MigrationTestHelper.createDatabase(TEST_DB, 1)` succeeds (scaffold for 4b's v2).
- [ ] **Step 2: Run** `$env:ANDROID_SERIAL='emulator-5554'; ./gradlew :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.proviewer.app.library.LibraryDaoTest"` → FAIL (compile).
- [ ] **Step 3: Implement** entities, DAOs, `LibraryDb`, the converter, `ProViewerApp.libraryDb`. Commit the generated `app/schemas/.../1.json`.
- [ ] **Step 4: Run** Step 2's command → PASS.
- [ ] **Step 5: Commit** (if authorized) `feat(library): Room schema v1`

---

### Task 4: SAF tree access, grants and the fixture provider

**Files:**
- Create: `library/scan/SafTree.kt`, `library/FolderAccess.kt`, `app/src/debug/kotlin/com/proviewer/app/TestTreeProvider.kt`
- Modify: `app/src/debug/AndroidManifest.xml`
- Test: `app/src/androidTest/kotlin/com/proviewer/app/library/SafTreeTest.kt`

**Interfaces:**
- Consumes: `DocEntry`, `ChildLister` (Task 2).
- Produces:
  ```kotlin
  class SafTree(private val resolver: ContentResolver) : ChildLister {
      fun rootEntry(treeUri: Uri): DocEntry          // the tree's root document (name = display name)
      override fun children(dir: DocEntry): List<DocEntry>   // buildChildDocumentsUriUsingTree, columns: id, name, mime, size, last_modified
  }
  class FolderAccess(private val context: Context) {
      fun take(treeUri: Uri)                          // takePersistableUriPermission(READ)
      fun release(treeUri: Uri)                       // releasePersistableUriPermission, ignores SecurityException
      fun isGranted(treeUri: Uri): Boolean            // in persistedUriPermissions with read, OR authority owned by this package
  }
  // debug only
  class TestTreeProvider : DocumentsProvider()       // authority "com.proviewer.app.test.tree"
  object TestTree { const val AUTHORITY = "com.proviewer.app.test.tree"; fun treeUri(root: String): Uri }
  ```
  `TestTreeProvider` serves a fixture tree whose files are corpus CBZs (generated via `CorpusGenerator.ensure` at scale 0.05 into `cacheDir/corpus`, as `TestCbzProvider` does) and small generated JPEGs. Roots: `"fixture"` with exactly:
  ```
  fixture/
    Alpha/{cover.jpg, Chapter 1.cbz (= mixed-small.cbz), Chapter 2.cbz (= two-page.cbz), Chapter 10.cbz (= mixed-small.cbz)}
    Strip/{Ep 1.cbz (= webtoon-long.cbz)}
    Loose Pics/{01.jpg, 02.jpg, 03.jpg}
    Oneshot.cbz (= double-spread.cbz)
    .hidden/{x.cbz}
    Empty/{notes.txt}
  ```
  Also a test hook: `TestTree.mutate { ... }` to add/remove entries (for rescan tests), reset by `TestTree.reset()`. Document ids are stable relative paths. Declared in the debug manifest with `android:exported="true"`, `android:grantUriPermissions="true"`, `android:permission="android.permission.MANAGE_DOCUMENTS"`, intent-filter `android.content.action.DOCUMENTS_PROVIDER`, in the app process (same reason as `TestCbzProvider`).

- [ ] **Step 1: Write failing tests** `SafTreeTest`:
  - `lists_fixture_children_with_metadata`: `children(rootEntry(treeUri("fixture")))` names (natural-sorted by the test) = `[".hidden","Alpha","Empty","Loose Pics","Oneshot.cbz","Strip"]`; `Oneshot.cbz` has `isDir=false`, `size == corpus file length`, `lastModified > 0`.
  - `classifier_over_saf_tree`: `FolderClassifier(SafTree(...))` over the root's children yields series titles `["Alpha","Loose Pics","Oneshot","Strip"]` (natural order), `Alpha` has `coverImageUri` set and chapters `["Chapter 1","Chapter 2","Chapter 10"]`, `Loose Pics` and `Oneshot` standalone.
  - `own_authority_counts_as_granted`: `FolderAccess.isGranted(treeUri("fixture"))` is true without a persisted grant; a random foreign tree URI is false.
- [ ] **Step 2: Run** (class filter `com.proviewer.app.library.SafTreeTest`) → FAIL.
- [ ] **Step 3: Implement** `SafTree`, `FolderAccess`, `TestTreeProvider` (+ `CorpusGenerator.ensure` names `mixed-small.cbz`, `two-page.cbz`, `webtoon-long.cbz`, `double-spread.cbz`; JPEGs written with `Bitmap.compress` 64×96).
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** (if authorized) `feat(library): SAF tree lister, folder grants, fixture provider`

---

### Task 5: Sync plan and the scanner

**Files:**
- Create: `library/scan/SyncPlan.kt`, `library/scan/LibraryScanner.kt`
- Test: `app/src/test/kotlin/com/proviewer/app/library/scan/SyncPlanTest.kt`, `app/src/androidTest/kotlin/com/proviewer/app/library/ScannerTest.kt`

**Interfaces:**
- Consumes: Task 2 classifier, Task 3 DAO, Task 4 `SafTree`/`FolderAccess`.
- Produces:
  ```kotlin
  data class SyncPlan(val upsertSeries: List<SeriesEntity>, val upsertChapters: List<ChapterEntity>,
                      val deleteSeries: List<String>, val deleteChapters: List<String>, val changedChapters: List<String>)
  fun planSync(rootUri: String, scanned: List<ScannedSeries>, storedSeries: List<SeriesEntity>, storedChapters: List<ChapterEntity>): SyncPlan
  class LibraryScanner(scope: CoroutineScope, dao: LibraryDao, access: FolderAccess, lister: ChildLister,
                       rootEntry: (Uri) -> DocEntry, io: CoroutineDispatcher = Dispatchers.IO) {
      val scanning: StateFlow<Boolean>
      fun requestScan()                 // coalesced: ignored while a scan runs, except that one follow-up is queued if requested mid-scan
      suspend fun awaitIdle()           // test seam
  }
  ```
  `planSync`: chapter `ordinal` = index in `ScannedSeries.chapters`; `pageCount` carried over from the stored row unless size or lastModified changed (then null, and the URI goes to `changedChapters` so its cover is re-rendered, Task 6); stored chapters/series of this root absent from `scanned` go to the delete lists. Progress is never touched for changed chapters.
  Scanner: for each root (by `addedAt`): if `!access.isGranted` → `setRootAvailable(false)` and skip; else `true`. Lists the root's children, classifies **one top-level entry at a time**, and writes each entry's series with `dao.applyBatch` immediately (progressive); deletions are applied once the root's walk completes (from `planSync` over the whole root). All on `io`.

- [ ] **Step 1: Write failing JVM tests** `SyncPlanTest`:
  - `new_root_upserts_everything_with_ordinals`.
  - `unchanged_chapter_keeps_page_count`; `changed_size_resets_page_count_and_is_listed_changed`.
  - `missing_series_and_chapters_are_deleted` (only for this root's rows).
- [ ] **Step 2: Write failing instrumented tests** `ScannerTest` (real `LibraryDb` from `ProViewerApp`, cleared in `@Before`; root = `TestTree.treeUri("fixture")` upserted with `available=true`):
  - `scan_fixture_builds_library`: after `requestScan(); awaitIdle()`, `seriesSummaries().first()` has 4 series with chapter counts Alpha 3, Strip 1, Loose Pics 1, Oneshot 1.
  - `scan_emits_batches_before_finishing`: with a `ChildLister` wrapper that suspends (latch) before listing `Strip`, `seriesSummaries()` already contains `Alpha` while `scanning.value == true`.
  - `second_request_during_scan_is_coalesced`: three `requestScan()` calls during a held scan → the lister's root listing count is exactly 2 (the running scan + one follow-up).
  - `rescan_after_delete_removes_chapter_and_progress`: progress stored for `Alpha/Chapter 2.cbz`; `TestTree.mutate { remove("Alpha/Chapter 2.cbz") }`; rescan → chapter gone, its progress gone, `Chapter 10` ordinal now 1.
  - `revoked_root_is_marked_unavailable`: root URI of a foreign authority (not granted) → after scan `available == false`, its existing series rows kept.
- [ ] **Step 3: Run** both (`--tests "*SyncPlanTest"`; class filter `ScannerTest`) → FAIL.
- [ ] **Step 4: Implement** `planSync`, `LibraryScanner`. `ProViewerApp` exposes `val scanner: LibraryScanner` (application scope `CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)`).
- [ ] **Step 5: Run** → PASS.
- [ ] **Step 6: Commit** (if authorized) `feat(library): scanner with progressive batches and sync plan`

---

### Task 6: Covers

**Files:**
- Create: `library/cover/CoverStore.kt`
- Modify: `ProViewerApp.kt` (`val covers: CoverStore`)
- Test: `app/src/androidTest/kotlin/com/proviewer/app/library/CoverStoreTest.kt`

**Interfaces:**
- Consumes: `Engine` (`openFd`), `NativeBook`, `PageRenderer.render(page, PageRegion)` with `UploadStrategy.Software`, `LibraryDao.setPageCount`.
- Produces:
  ```kotlin
  class CoverStore(context: Context, engine: Engine, dao: LibraryDao, io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)) {
      val paused: MutableStateFlow<Boolean>                                // true while a reader session is open
      suspend fun cover(request: CoverRequest): File?                      // null on failure; cached
      fun invalidate(chapterUris: Collection<String>)                     // drop files of changed chapters
  }
  data class CoverRequest(val seriesUri: String, val coverImageUri: String?, val chapterUri: String?, val chapterSize: Long,
                          val chapterModified: Long, val kind: ChapterKind?, val widthPx: Int)
  ```
  Cache file: `cacheDir/covers/<sha1(source uri)>-<size>-<mtime>-<bucket>.webp`, `bucket = ceil(widthPx / 64) * 64`, height = bucket × 3 / 2 (2:3). Source: `coverImageUri` if set (decoded with `ImageDecoder` + `setTargetSize` fitted into the bucket, software allocator), else page 0 of `chapterUri` when `kind == Archive` (fd path only; a non-seekable source yields null — no copy), rendered with `PageRegion(0,0,w,h,outW,outH)` fitted into the bucket (`fitSize` from the existing reader logic, `FitMode.Screen`), compressed WEBP_LOSSY 85. Opening the book for the cover also records `setPageCount(chapterUri, pageCount)`. `ImageFolder` chapters without a cover image → null in 4a (placeholder). While `paused` is true, `cover()` suspends until it is false (requests made during reading wait).
  `LibraryScanner` calls `covers.invalidate(plan.changedChapters)`.

- [ ] **Step 1: Write failing tests** `CoverStoreTest` (fixture provider URIs):
  - `renders_first_page_of_archive_and_caches`: `cover(Oneshot…)` returns a file whose decoded size is `≤ bucket × 1.5·bucket` and > 0; a second call returns the same path without re-rendering (file mtime unchanged); `chapter(uri).pageCount` now set.
  - `uses_cover_image_when_present`: Alpha with `coverImageUri` → decoded cover's pixel (centre) equals the generated `cover.jpg` colour ± 8.
  - `paused_store_waits`: with `paused = true`, `cover()` does not complete within 300 ms; completes after `paused = false`.
  - `invalidate_forces_rerender`.
- [ ] **Step 2: Run** (class filter `CoverStoreTest`) → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** (if authorized) `feat(library): cover cache`

---

### Task 7: Theme, navigation shell, first run and folders

**Files:**
- Create: `ui/Theme.kt`, `nav/NavStack.kt`, `library/FirstRunScreen.kt`, `library/SettingsScreen.kt`, `res/values/strings.xml`, `res/values-vi/strings.xml`
- Modify: `MainActivity.kt` (replace `Screen` enum with `NavStack`), `ProViewerApp.kt`
- Delete: `home/HomeScreen.kt`
- Test: `app/src/test/kotlin/com/proviewer/app/nav/NavStackTest.kt`, `app/src/androidTest/kotlin/com/proviewer/app/library/FirstRunTest.kt`

**Interfaces:**
- Produces:
  ```kotlin
  @Composable fun ProViewerTheme(content: @Composable () -> Unit)   // MaterialExpressiveTheme(colorScheme = light/dark static by isSystemInDarkTheme(), motionScheme = MotionScheme.expressive())
  sealed interface Route {
      data object FirstRun : Route; data object Library : Route; data class Series(val uri: String) : Route
      data class Reader(val uri: String, val progressKey: String) : Route
      data object Settings : Route; data object Benchmark : Route
  }
  class NavStack(initial: List<Route>) {
      val top: Route                                 // snapshot state
      fun push(r: Route); fun pop(): Boolean         // pop returns false when only one entry is left
      fun replaceAll(r: Route)
      fun save(): ArrayList<String>; companion object { fun restore(saved: List<String>): NavStack }   // string encoding, URIs escaped
  }
  @Composable fun FirstRunScreen(onPickFolder: () -> Unit, onOpenFile: () -> Unit)    // primary/secondary buttons, engine-version footer
  @Composable fun SettingsScreen(roots: List<RootEntity>, onAddFolder: () -> Unit, onRemoveFolder: (RootEntity) -> Unit, onBack: () -> Unit)
  ```
  `MainActivity`: initial route = `FirstRun` when `libraryDb.rootList()` is empty (read on IO before first frame is not allowed → start with a neutral loading frame and resolve; keep `ACTION_VIEW` behaviour: an incoming view URI pushes `Reader(uri, uri)` over `Library`/`FirstRun`). Folder pick: `ActivityResultContracts.OpenDocumentTree()` → `FolderAccess.take`, `upsertRoot(RootEntity(uri, displayName, true, now))`, `scanner.requestScan()`, `replaceAll(Library)`. Remove folder: confirmation `AlertDialog`, then `dao.removeRoot` + `access.release`; if no root remains → `replaceAll(FirstRun)`. System back: `BackHandler` pops; when `pop()` is false the Activity finishes. `NavStack.save()` goes into `onSaveInstanceState` under `"nav"`. The `engine-version` footer (text `"ProViewer core <version>"`, tag `engine-version`) appears on FirstRun and at the end of the Library grid (Task 9).
  Library screen is a stub `Text("Library")` in this task (Task 9 replaces it).

- [ ] **Step 1: Write failing tests.**
  - JVM `NavStackTest`: push/pop order; `pop()` false at root; `restore(save())` round-trips every route incl. a URI with `%`, `/`, spaces and Unicode.
  - Instrumented `FirstRunTest` (DB cleared): app launches to the first-run screen (text from `R.string.first_run_pick_folder` exists, `engine-version` exists); with one fixture root inserted before launch → the Library stub is shown instead; Settings lists the fixture root; removing it (confirm) returns to first run and `rootList()` is empty.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.** Update `EngineHelloTest` only if it needs the DB cleared first (it must still find `engine-version` on launch).
- [ ] **Step 4: Run** the new tests plus `EngineHelloTest`, `BookOpenerTest` → PASS.
- [ ] **Step 5: Commit** (if authorized) `feat(app): expressive theme, nav stack, first run and folders`

---

### Task 8: Reading position — model, recorder and reader integration

**Files:**
- Create: `reader/Progress.kt`, `reader/ProgressRecorder.kt`
- Modify: `reader/ReaderViewModel.kt` (`attach` signature, settle hooks), `reader/webtoon/WebtoonLayout.kt`, `reader/webtoon/WebtoonViewport.kt`
- Test: `app/src/test/kotlin/com/proviewer/app/reader/ProgressTest.kt`, `app/src/test/kotlin/com/proviewer/app/reader/ProgressRecorderTest.kt`, `app/src/test/kotlin/com/proviewer/app/reader/webtoon/WebtoonLayoutTest.kt` (extend), `app/src/androidTest/kotlin/com/proviewer/app/ProgressRestoreTest.kt`

**Interfaces:**
- Consumes: `ProgressDao` (Task 3).
- Produces:
  ```kotlin
  data class StartPosition(val page: Int, val webtoonFraction: Float?) { companion object { val Start = StartPosition(0, null) } }
  fun startPositionFor(p: ProgressEntity?, pageCount: Int): StartPosition
      // null -> Start; read && page >= pageCount - 1 -> Start; else page clamped to [0, pageCount-1], fraction kept only if page unchanged by the clamp
  fun interface ProgressSink { fun record(update: ProgressUpdate) }
  data class ProgressUpdate(val key: String, val title: String, val page: Int, val pageCount: Int, val webtoonFraction: Float?, val reachedEnd: Boolean)
  class ProgressRecorder(scope: CoroutineScope, private val dao: ProgressDao, io: CoroutineDispatcher, clock: () -> Long) : ProgressSink {
      override fun record(update: ProgressUpdate)   // main-safe, non-blocking; latest per key wins
      suspend fun flush()                           // writes everything pending
  }
      // write = upsert(uri=key, title, page, webtoonFraction, read = previousRead || reachedEnd, updatedAt = clock())
  // WebtoonLayout
  fun yOf(page: Int, fraction: Float): Double        // top(page) + fraction * height(page)
  fun fractionAt(y: Double): Pair<Int, Float>        // page at y and offset/height in [0,1)
  // ReaderViewModel
  fun attach(opened: OpenResult.Opened, strategy: UploadStrategy = UploadStrategy.Hardware,
             start: StartPosition = StartPosition.Start, progressKey: String? = null, sink: ProgressSink? = null)
  fun onWebtoonSettled(page: Int, fraction: Float, atEnd: Boolean)     // called by the viewport's settle collector
  ```
  VM behaviour: `attach` starts at `start.page` (state.page and the unit containing it once units exist; detection unchanged). Records on every settled change of `state.page` in paged layouts (a `snapshotFlow { state?.page }` collector started after detection, `reachedEnd = state.unit == units.lastIndex`) and on `onWebtoonSettled` (`reachedEnd = atEnd`); nothing is recorded when `progressKey` or `sink` is null (benchmark and existing tests keep working). Webtoon restore: when the session is created and `start.webtoonFraction != null` for the current page, `scrollY = layout.yOf(page, fraction)`; while that page's height is still estimated and no gesture/command has happened, every `rebuild` re-applies it (then the pending restore is dropped). `atEnd` = scrollY ≥ `maxScroll(zoom)` − 1 px. The viewport calls `onWebtoonSettled` from the existing `WEBTOON_SETTLE_MS` debounce.
  `MainActivity.onStop` launches `recorder.flush()` (application scope).

- [ ] **Step 1: Write failing JVM tests.**
  - `ProgressTest`: `start_position_null_is_start`; `start_position_clamps_to_page_count` (page 30, count 20 → 19, fraction dropped); `read_at_last_page_restarts`; `read_mid_chapter_resumes` (read=true, page 5 of 20 → 5).
  - `ProgressRecorderTest` (fake `ProgressDao`, `StandardTestDispatcher`): `recorder_coalesces_to_latest` (10 records for one key before the dispatcher runs → exactly 1 upsert with the last page); `reached_end_sets_read_and_it_sticks` (end then page 3 → read stays true); `recorder_flush_writes_pending`; `keys_are_independent`.
  - `WebtoonLayoutTest`: `yOf_and_fractionAt_round_trip` on known heights.
- [ ] **Step 2: Write failing instrumented test** `ProgressRestoreTest` (attach via `OpenResult.Opened(openNativeBook(file), name)` like `WebtoonTest`, with a real `ProgressRecorder` on the app DB):
  - paged: `mixed-small.cbz` pinned `LayoutChoice.Single`; turn to page 4; `flush()`; `release()`; attach again with `startPositionFor(dao.get(key), count)` → `state.page == 4` and `reader-page-4` is the first page drawn (no frame of page 0: the test's `ReaderProbe` records the first drawn page).
  - webtoon: `webtoon-long.cbz`; scroll to ~40 % of page 3; settle; flush; re-attach → `WebtoonTopPageKey == 3` and `|scrollY − expected| ≤ 2 % of page 3 height`.
  - `reached_end_marks_read`: go to last unit → after flush `dao.get(key).read == true`.
- [ ] **Step 3: Run** JVM (`--tests "*ProgressTest" --tests "*ProgressRecorderTest" --tests "*WebtoonLayoutTest"`) and instrumented (class `ProgressRestoreTest`) → FAIL.
- [ ] **Step 4: Implement.**
- [ ] **Step 5: Run** them, plus the three Phase 3 suites → PASS.
- [ ] **Step 6: Commit** (if authorized) `feat(reader): save and restore reading position`

---

### Task 9: Library and series screens, opening chapters, process-death restore

**Files:**
- Create: `library/ContinueReading.kt`, `library/LibraryViewModel.kt`, `library/LibraryScreen.kt`, `library/SeriesScreen.kt`
- Modify: `MainActivity.kt`, `open/BookOpener.kt` (`persistGrant` parameter), `reader/ReaderViewModel.kt` (`open` overload)
- Test: `app/src/test/kotlin/com/proviewer/app/library/ContinueReadingTest.kt`, `app/src/androidTest/kotlin/com/proviewer/app/library/LibraryFlowTest.kt`

**Interfaces:**
- Consumes: Tasks 3–8.
- Produces:
  ```kotlin
  data class ContinueTarget(val uri: String, val title: String, val seriesTitle: String?, val page: Int, val pageCount: Int?)
  fun continueTarget(latest: ProgressEntity?, chapter: ChapterEntity?, seriesTitle: String?, next: ChapterEntity?): ContinueTarget?
      // latest null -> null; chapter known && pageCount != null && latest.page >= pageCount-1 -> next?.let { target at page 0 } ;
      // else target at latest.page (loose file: chapter == null, seriesTitle == null, title from progress)
  fun seriesStartTarget(rows: List<ChapterRow>, latestInSeries: ProgressEntity?, seriesTitle: String): ContinueTarget?
      // same rule inside the series; no progress -> first chapter at page 0 ("Start")
  class LibraryViewModel(app: ProViewerApp) : ViewModel() {
      val series: StateFlow<List<SeriesSummary>>      // sorted with NaturalOrder by title
      val continueTarget: StateFlow<ContinueTarget?>
      val scanning: StateFlow<Boolean>
      fun chapters(seriesUri: String): Flow<List<ChapterRow>>
      fun seriesTarget(seriesUri: String): Flow<ContinueTarget?>
      fun rescan(); fun markRead(uri: String, read: Boolean)
  }
  // BookOpener
  suspend fun open(uri: Uri, persistGrant: Boolean = true, onCopyProgress: (Long, Long?) -> Unit): OpenResult
  // ReaderViewModel
  fun open(opener: BookOpener, uri: Uri, progressKey: String, persistGrant: Boolean, positionFor: suspend (pageCount: Int) -> StartPosition, sink: ProgressSink)
  ```
  Screens (spec §5.3, Expressive):
  - `LibraryScreen`: `LargeFlexibleTopAppBar` (title `R.string.library`, actions ⟳ with `LoadingIndicator` replacing the icon while `scanning`, overflow: Open file, Settings); Continue card (tag `library-continue`); `LazyVerticalGrid(GridCells.Adaptive(112.dp))`, key = series uri, tile tag `series-<title>`; cover `AsyncImage`-free: load `File` via `CoverStore` in a `produceState` keyed by uri + bucket, decoded with `BitmapFactory` on IO; placeholder = first letter; unavailable root → tile dimmed + "unavailable" label and tap shows a snackbar with "Pick again" (re-runs the tree picker). Read marker: `"$readCount/$chapterCount"` text or "✓" icon with content description when all read (not colour only). Empty state when no series and not scanning: `R.string.library_empty` (explains §5.2) + "Pick another folder". `engine-version` footer as the last grid item (full span).
  - `SeriesScreen`: header (cover, title, `"$chapterCount chapters · $readCount read"`), primary button "Continue: <title>"/"Start" (tag `series-continue`), chapter list rows (tag `chapter-<title>`) with state text `page+1 / pageCount`, "✓" (with content description), or nothing; long-press → menu Mark read / Mark unread. `ImageFolder` rows open nothing and show a snackbar `R.string.image_folders_next_update`.
  - Standalone series tile opens its single chapter directly.
  Opening a chapter: `push(Route.Reader(chapterUri, chapterUri))`; the VM opens with `persistGrant = false` (tree child), `positionFor = { count -> startPositionFor(progressDao.get(uri), count) }`, records `setPageCount`. Loose "Open file" and `ACTION_VIEW`: `persistGrant = true`, key = the URI string. While a Reader route is on top, `covers.paused = true`.
  Process death: when restored with top = `Route.Reader` and `readerViewModel.state == null`, re-open the route's uri with its key (position from the DB). Fresh launch never restores the reader.
  Back from reader: `pop()`; library grid and series list keep scroll (`rememberSaveable` grid/list states owned at the route level, kept while the route is on the stack).

- [ ] **Step 1: Write failing JVM tests** `ContinueReadingTest`: `no_progress_no_target`; `unfinished_chapter_continues_at_page`; `finished_chapter_points_to_next_at_page_0`; `finished_last_chapter_hides`; `loose_file_continues`; `unknown_page_count_continues_at_page`; `series_without_progress_starts_first_chapter`.
- [ ] **Step 2: Write failing instrumented tests** `LibraryFlowTest` (fixture root inserted, DB cleared, `scanner.awaitIdle()`):
  - `library_lists_series_in_natural_order`: tiles `series-Alpha`, `series-Loose Pics`, `series-Oneshot`, `series-Strip` exist; Alpha's marker reads `0/3`.
  - `open_chapter_turn_back_and_continue`: tap Alpha → `chapter-Chapter 2` → reader; `vm.next()` ×3; back → series list shows `4 / <count>` for Chapter 2; back → Continue card (`library-continue`) mentions "Chapter 2"; tap it → reader `state.page == 3`.
  - `process_death_restores_reader`: open `Chapter 1`, go to page 2, flush the recorder; call the test seam `MainActivity.simulateFreshReaderForTest()` (runs `readerViewModel.release()`, so the retained VM looks like a fresh one after process death — the instrumentation process itself cannot be killed); `scenario.recreate()` → the restored `Route.Reader` reopens the chapter from the DB and `state.page == 2`. A second test `fresh_launch_shows_library` launches a new scenario without saved state → Library, not the reader.
  - `image_folder_chapter_shows_message`: tap `Loose Pics` → snackbar text `R.string.image_folders_next_update`.
  - `mark_unread_resets`: long-press a read chapter → Mark unread → marker updates, `dao.get(uri).page == 0`.
  - `back_preserves_grid_scroll`: with 40 synthetic series rows inserted directly into the DB, scroll grid to the bottom, open a series, back → the last tile is still displayed.
- [ ] **Step 3: Run** → FAIL.
- [ ] **Step 4: Implement.** (`MainActivity.simulateFreshReaderForTest()` is `internal`, `@VisibleForTesting`.) `LibraryViewModel`'s `init` calls `app.scanner.requestScan()` once per process (an application-level flag), after the first `series` emission from the DB, so the grid renders from the database before the scan starts (spec §6.3).
- [ ] **Step 5: Run** these plus `BookOpenerTest`, `ReaderScreenTest` → PASS.
- [ ] **Step 6: Commit** (if authorized) `feat(library): library and series screens, open chapters, restore after process death`

---

### Task 10: Reader overlay in Material 3 Expressive

**Files:**
- Modify: `reader/ReaderScreen.kt` (`ReaderOverlay` only)
- Test: existing `ReaderScreenTest`, `TwoPageTest`, `WebtoonTest`; new `app/src/androidTest/kotlin/com/proviewer/app/OverlayTest.kt`

**Interfaces:**
- Consumes: `ProViewerTheme` (Task 7). VM API unchanged.
- Produces: same tags as before. Layout:
  ```
  ┌ ← Title ……………………………………………┐   top: back IconButton (content description "Back"), title (1 line, ellipsis); scrim 0xCC000000
  │                                │   middle: no pointer input (centre tap still toggles)
  │  n / total                     │
  │  ━━━━━━━━━●━━━━━━━━━━━━━━━━━━  │   Slider (tag reader-slider), expressive style
  │ [Auto|Single|Two|Webtoon]      │   ButtonGroup of the layout choices; each button tag reader-layout-<Choice>; the group tag reader-layout cycles on click as before
  │ ( LTR/RTL ) ( Fit ) ( Split ) ( Shift ) │  HorizontalFloatingToolbar; tags reader-dir, reader-fit, reader-split, reader-shift; visibility rules as today
  └────────────────────────────────┘
  ```
  Keep `reader-layout` click semantics (cycle Auto→Single→TwoPage→Webtoon) so existing tests pass; the per-choice buttons are additive. Overlay enter/exit uses the theme's motion scheme (fade + slide, ≤ 1 animation per element); nothing in the overlay animates while hidden (not composed). Touch targets ≥ 48 dp; icon-only buttons have content descriptions.

- [ ] **Step 1: Write failing test** `OverlayTest`: overlay shown → `reader-layout-Webtoon` click sets `state.layoutChoice == Webtoon`; back button has content description "Back" and pops to the previous route; hidden overlay → `onNodeWithTag("reader-overlay").assertDoesNotExist()`.
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `OverlayTest`, `ReaderScreenTest`, `TwoPageTest`, `WebtoonTest`, `ZoomTest` → PASS.
- [ ] **Step 5: Commit** (if authorized) `feat(reader): expressive overlay`

---

### Task 11: Phase 4a exit

**Files:**
- Modify: `docs/perf/phase4-library.md`, `docs/superpowers/specs/2026-11-18-proviewer-design.md` (§8 Phase 4 row → "4a: library, scanner, position (done); 4b: image folders, per-series settings, display, next chapter")

- [ ] **Step 1: Full JVM suite** `./gradlew :app:testDebugUnitTest` → all pass; note the count in the record.
- [ ] **Step 2: Full instrumented suite** `$env:ANDROID_SERIAL='emulator-5554'; ./gradlew :app:connectedDebugAndroidTest` → all pass; note the count.
- [ ] **Step 3: Benchmark screen still runs** on the emulator: `BenchmarkRunTest` passes (numbers ignored).
- [ ] **Step 4: Release checks.** `./gradlew :app:assembleRelease :app:assembleBenchmark`; `scripts/check-16kb.ps1` and `scripts/check-release-clean.ps1` pass.
- [ ] **Step 5: Scan timing (information only).** On the emulator, log the fixture scan duration (`LibraryScanner` logs `scan took N ms (S series, C chapters)` at INFO); copy the line into the record.
- [ ] **Step 6: Write the record** `docs/perf/phase4-library.md`: versions (BOM, Room, KSP), test counts, scan timing, what 4a delivers, open items for 4b (image-folder source, per-series settings, display controls, next chapter), and the owner hand-off: debug/benchmark APK paths; the owner installs and points the app at their comics folder. No plan step installs onto or runs anything on the phone.
- [ ] **Step 7: Commit** (if authorized) `docs: phase 4a record`
