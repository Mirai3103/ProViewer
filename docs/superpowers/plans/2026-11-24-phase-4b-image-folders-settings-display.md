# ProViewer Phase 4b — Image Folders, Reading Settings, Display and Next Chapter Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Image-folder chapters open through SAF via a new engine page source fed by a Kotlin fd callback; reading settings are remembered per series over global defaults; the reader gets brightness (incl. extra dim), warm, invert and grayscale controls; the end and start of a chapter lead to the next and previous chapter; the 4a carry-overs are closed.

**Architecture:** Rust gains `ExternalSource` (a page list plus an entry reader) and a uniffi foreign trait `DocumentOpener` that Kotlin implements to hand the engine one read-only fd per page read. The Kotlin `BookOpener` recognises a directory document and opens it through that path. Room goes to schema v2 (auto-migration): progress gains `pageCount`, and new tables hold per-series overrides and one global-settings row (reading defaults and display). The reader VM receives an `OpenPlan` (start position, effective settings, settings binding, chapter neighbours) instead of a bare position. Display filters are one colour-matrix `GraphicsLayer` over the page container plus a dim scrim and the window's `screenBrightness`. Chapter-edge behaviour is a pure state step, driven by page turns, pager overscroll and Webtoon edge pulls.

**Tech Stack:** Rust (uniffi 0.32.2 foreign traits), Kotlin 2.4.21, AGP 9.5.1, Compose BOM 2026.11.01 (`material3` Expressive), Room 2.8.5 + KSP 2.3.14, JUnit 4, kotlinx-coroutines-test, cargo-fuzz in the WSL distro `proviewer`.

**Spec:** `docs/superpowers/specs/2026-11-23-phase-4-library-persistence-design.md`. The owner approved it on 2026-11-23. This plan is round **4b** of §9 and covers §4 (F5), §5.5, §5.6, §5.9, §6.1, §6.2 v2 and §7 4b. The 4a record `docs/perf/phase4-library.md` adds the carry-over items: its "4b items" list and the `StartupBenchmark` locale open item.

## Global Constraints

- **No real-device runs.** Every `adb`, `gradlew connected*` and install command sets `$env:ANDROID_SERIAL = 'emulator-5554'` (AVD `ProViewer_API37`). Never target serial `3B65BT02H6G00000`. `scripts/phase1-device-session.ps1`, `scripts/device-run.ps1` and `scripts/perf-capture.ps1` are never run. Emulator numbers are never performance results.
- Gradle needs adb on PATH for the `buildCore` preflight. In PowerShell, prepend `E:\AppDataLinks\Android\Sdk\platform-tools` to `$env:Path`; in bash, prefix the command with `PATH="/e/AppDataLinks/Android/Sdk/platform-tools:$PATH"`. The Gradle `preBuild` already regenerates the uniffi Kotlin bindings (`scripts/gen-bindings.ps1`) and cross-builds the core (`scripts/build-core.ps1`), so no manual step is needed after a Rust API change.
- **SAF only.** No `MANAGE_EXTERNAL_STORAGE`, no storage permission and no path resolution of content URIs. Image folders are read only through document URIs and fds.
- Nothing runs on the main thread: no SAF query, fd open, database I/O, decode or file I/O. The `DocumentOpener` callback runs on engine worker threads, must be thread-safe, and never touches the main thread.
- No UI animation runs while pages turn or the Webtoon column scrolls. The edge panels and the display panel appear and disappear without animation. The overlay is not composed while it is hidden.
- Display filters are **one layer-level effect** on the page container (paged and Webtoon), never a per-tile operation. The Rust pixel path is unchanged. The overlay and the edge panels are drawn above the filter and stay unfiltered.
- Input limits are checked before allocation. The new source applies the same entry-count, per-entry, total-size, page-name and depth (4 levels) rules as `FolderSource`. Release keeps `panic = "unwind"`. Every `.so` is 16 KB-aligned (`scripts/check-16kb.ps1`). The release APK has no benchmark code (`scripts/check-release-clean.ps1`).
- Any change under `core/src/archive/**` or `core/src/engine.rs` requires the fuzz rerun: `scripts/fuzz.ps1` for 900 s per changed target (Task 3).
- Keep the existing test tags and labels: `reader-root`, `reader-overlay`, `reader-slider`, `reader-layout`, `reader-layout-<Choice>`, `reader-split`, `reader-shift`, `reader-dir`, `reader-fit`, `reader-back`, `reader-page-<n>`, `reader-error-<n>`, `webtoon-viewport`, `engine-version`, `library-continue`, `series-<title>`, `chapter-<title>`, `series-continue`, and the page labels `"n / total"` / `"n–m / total"`.
- Progress identity stays the SAF document URI string. The **settings key** is the chapter's `seriesUri` for a library chapter, including standalone books. A loose file uses the URI it was opened with.
- Strings: every new user-visible text gets an English source string in `res/values/strings.xml` and a Vietnamese one in `res/values-vi/strings.xml`.
- Expressive APIs marked `@ExperimentalMaterial3ExpressiveApi` may be used with `@OptIn` at the use site.
- Pin exact versions in `gradle/libs.versions.toml`. 4b adds no new dependency. Docs and plans are in **English**. Run scripts as `powershell -NoProfile -ExecutionPolicy Bypass -File <script>`.
- **Commit only when the owner asks.** Task 1 asks once whether commits are authorized; every commit step runs only if they are. Work happens on branch `phase-4b`, created from local `master` (`38ca999`).
- **Preflight, not setup:** `scripts/check-env.ps1` must pass, `emulator -list-avds` must list `ProViewer_API37`, and `wsl -l -q` must list `proviewer`. If a preflight fails, stop and report; install nothing.
- Instrumented tests that touch the library clear `LibraryDb` and call `TestTree.reset()` in `@Before`.

## Review Focus

1. **A page document is deleted, or the grant is revoked, while an image-folder chapter is open.** Only that page fails: it shows the "Page n" error placeholder with an `Io` reason. Other pages keep rendering and nothing panics. Pinned by Task 2 `reader_error_is_per_page_and_book_stays_open` and Task 4 `deleted_page_fails_only_that_page`.
2. **The fd callback runs concurrently on prefetch and render threads, and Kotlin may throw something other than an `EngineException`.** The engine owns and closes each fd exactly once. A foreign exception becomes a per-page `Io` error, never a book failure or a crash. Pinned by Task 3 `unexpected_callback_error_maps_to_io` and Task 4 `opener_exception_becomes_page_error`.
3. **The user holds a volume key or flings at the last page.** The chapter is never left in one go: a key-repeat event never performs the "open" step, and a single long drag only shows the panel. Pinned by Task 8 `key_repeat_does_not_leave_chapter` and `edge_step` table tests.
4. **A brightness or warm slider is dragged.** Each move gives one update, the writes are coalesced with the latest winning, and none happen on the main thread. The window brightness returns to the system value when the reader leaves. Pinned by Task 7 `display_store_coalesces_to_latest` and `dim_sets_window_brightness_and_scrim_and_restores_on_exit`.
5. **Overrides stay with their own key.** A loose file's or standalone book's overrides never reach a series, and removing a folder or a series removes its overrides. Pinned by Task 5 `delete_series_and_remove_root_drop_reading_settings` and Task 6 `standalone_book_has_its_own_entry`.

---

## File map

New main files (package `com.proviewer.app` unless noted):
- `engine/DocumentFdOpener.kt`: the `DocumentOpener` implementation.
- `open/ImageFolderOpen.kt`: opens a directory document as a book.
- `library/scan/FolderFiles.kt`: the recursive file listing of an image folder (pure).
- `library/LooseGrants.kt`: the cap on persisted loose-file grants.
- `library/db/SettingsDao.kt`.
- `reader/ReadingSettings.kt`: the model, effective settings and the store.
- `reader/OpenPlan.kt`.
- `reader/display/Display.kt`: the model, brightness plan and colour matrix (pure).
- `reader/display/DisplayStore.kt`.
- `reader/display/DisplayLayer.kt`: the filter modifier, `LocalReaderDisplay` and the window brightness effect.
- `reader/display/DisplayPanel.kt`.
- `reader/ChapterEdges.kt`: the edge logic (pure).
- `reader/ChapterEdgePanel.kt`.
- `reader/EdgePullOverscroll.kt`.
- `reader/ReaderOverlay.kt`: the overlay moves out of `ReaderScreen.kt`, a 4a open item, because it grows here.

New Rust files: `core/src/archive/external.rs`, `core/fuzz/fuzz_targets/external.rs`.

Modified files:
- Rust: `core/src/archive/mod.rs`, `core/src/archive/folder.rs` (shares `MAX_DEPTH`), `core/src/engine.rs`, `core/src/error.rs`, `core/fuzz/harness.rs`, `core/fuzz/Cargo.toml`, `core/tests/engine_api.rs`, `core/tests/fuzz_regressions.rs`, `tools/gen-corpus/src/lib.rs`, `scripts/fuzz.ps1`.
- Kotlin, reader and app shell: `open/BookOpener.kt`, `library/cover/CoverStore.kt`, `library/ChapterOpener.kt`, `MainActivity.kt`, `ProViewerApp.kt`, `nav/NavStack.kt`, `reader/ReaderViewModel.kt`, `reader/ReaderScreen.kt`, `reader/webtoon/WebtoonViewport.kt`.
- Kotlin, library and database: `library/ContinueReading.kt`, `library/LibraryViewModel.kt`, `library/LibraryScreen.kt`, `library/FirstRunScreen.kt`, `library/SettingsScreen.kt`, `library/db/Entities.kt`, `library/db/LibraryDb.kt`, `library/db/LibraryDao.kt`, `library/db/ProgressDao.kt`, `reader/ProgressRecorder.kt`.
- Resources and debug code: `res/values*/strings.xml`, debug `TestTreeProvider.kt`.
- Other modules: `benchmark/.../StartupBenchmark.kt`, `bench/BenchmarkScreen.kt` (provider passthrough only, if needed).

---

### Task 1: Branch, preflight, baseline

**Files:**
- Modify: `docs/perf/phase4-library.md` (append a `## Phase 4b` section)

**Interfaces:**
- Produces: branch `phase-4b` and the Phase 4b section of the record.

- [ ] **Step 1: Ask the owner whether commits are authorized during execution.** Write the answer under `## Phase 4b` in `docs/perf/phase4-library.md` as "Commits authorized: yes/no".
- [ ] **Step 2: Create the branch.** Run `git switch -c phase-4b master`. Expected: HEAD is at `38ca999` plus this plan file, which is untracked.
- [ ] **Step 3: Preflight.** Run `scripts/check-env.ps1`, `emulator -list-avds` and `wsl -l -q`. Expected: the check passes, `ProViewer_API37` is listed and `proviewer` is listed. Start the emulator with `-no-snapshot-load` if it is not running; `adb devices` must then show `emulator-5554`.
- [ ] **Step 4: Baseline.** Run `cargo test --workspace` and `./gradlew :app:testDebugUnitTest`. Expected: both green; the JVM suite has 176 tests. Write both counts into the record.
- [ ] **Step 5: Commit** (if authorized). Add this plan and the record. `git commit -m "docs: Phase 4b plan"`

---

### Task 2: `ExternalSource` page source (Rust, host-tested)

**Files:**
- Create: `core/src/archive/external.rs`
- Modify: `core/src/archive/mod.rs` (`pub mod external; pub use external::{ExternalEntry, ExternalSource, EntryReader};`), `core/src/archive/folder.rs` (make `MAX_DEPTH` `pub(crate)`)

**Interfaces:**
- Produces:
  ```rust
  #[derive(uniffi::Record, Clone, Debug, PartialEq, Eq)]
  pub struct ExternalEntry { pub name: String, pub size: u64 }     // name: '/'-separated path relative to the folder
  pub trait EntryReader: Send + Sync {
      /// A fresh reader positioned at the start of entry `index` (an index into the list given to `new`).
      fn open_entry(&self, index: usize) -> Result<Box<dyn std::io::Read + Send>>;
  }
  pub struct ExternalSource { /* entries: Vec<PageEntry>, reader: Box<dyn EntryReader>, limits: Limits */ }
  impl ExternalSource { pub fn new(list: Vec<ExternalEntry>, reader: Box<dyn EntryReader>, limits: Limits) -> Result<ExternalSource> }
  impl PageSource for ExternalSource { /* pages / read / read_prefix */ }
  ```
  `new` walks `list` in its given order. Each entry increments a `seen` counter; when `seen > max_entries` it returns `LimitExceeded{limit:"entries"}`. Each entry adds its `size` to a saturating total; when the total exceeds `max_total_bytes` it returns `LimitExceeded{limit:"total_bytes"}`. A page is an entry with `size > 0`, `is_page_name(&name)` true, a non-empty name and at most `MAX_DEPTH` `'/'` separators. A list with no pages returns `NoPages`. Pages are sorted with `natural_path_cmp`. `source_index` is the entry's index in `list`. `read` calls `check_entry_size`, then `read_bounded(reader.open_entry(source_index)?, declared, max_entry_bytes)`. `read_prefix` calls `read_prefix_bounded`. Every error from `open_entry` returns as is.

- [ ] **Step 1: Write the failing tests** in `external.rs` `mod tests`. The test reader is `MemReader(Vec<Option<Vec<u8>>>)`: it returns `Cursor` for `Some` and `Err(Io{message:"gone"})` for `None`.
  - `orders_filters_and_keeps_source_index`. Input: `["10.jpg","2.jpg","notes.txt",".h.jpg","sub/1.png","__MACOSX/a.jpg","a/b/c/d/ok.jpg","a/b/c/d/e/no.jpg","z.jpg"(size 0)]`. Expected page names: `["2.jpg","10.jpg","a/b/c/d/ok.jpg","sub/1.png"]`. Expected `source_index` values: `[1,0,6,4]`.
  - `limits_count_every_entry_and_total`: four entries of size 10 → `max_entries: 3` yields `entries` and `max_total_bytes: 30` yields `total_bytes`. An empty list, or one with only `notes.txt`, returns `NoPages`.
  - `read_checks_declared_size`: declared 5 with 5 bytes returns the bytes. Declared 5 with 6 bytes returns `Corrupt`. Declared 5 with 4 bytes returns `Corrupt`. A declared size above `max_entry_bytes` returns `LimitExceeded{entry_bytes}` without calling `open_entry`; count the calls with an `AtomicUsize`. `read_prefix(0, 3)` returns 3 bytes.
  - `reader_error_is_per_page_and_book_stays_open`: page 1's reader is `None`. `read(1)` returns `Io`, while `read(0)` and `read(2)` succeed afterwards.
- [ ] **Step 2: Run** `cargo test -p proviewer_core archive::external`. Expected: FAIL, because the module does not exist yet.
- [ ] **Step 3: Implement** `external.rs`. Reuse `check_entry_size`, `read_bounded`, `read_prefix_bounded`, `page_at`, `is_page_name` and `natural_path_cmp`.
- [ ] **Step 4: Run** `cargo test -p proviewer_core archive`. Expected: PASS. The existing folder and zip tests stay green.
- [ ] **Step 5: Commit** (if authorized). `feat(core): external page source over an entry reader`

---

### Task 3: uniffi `DocumentOpener` and `Engine.openEntries`, plus the fuzz target and its run

**Files:**
- Modify: `core/src/engine.rs`, `core/src/error.rs`, `core/tests/engine_api.rs`, `core/fuzz/harness.rs`, `core/fuzz/Cargo.toml`, `core/tests/fuzz_regressions.rs`, `tools/gen-corpus/src/lib.rs`, `scripts/fuzz.ps1`, `docs/perf/phase4-library.md`
- Create: `core/fuzz/fuzz_targets/external.rs`

**Interfaces:**
- Consumes: the Task 2 `ExternalSource`, `ExternalEntry` and `EntryReader`.
- Produces (uniffi, Kotlin names in parentheses):
  ```rust
  #[uniffi::export(with_foreign)]
  pub trait DocumentOpener: Send + Sync {
      /// A read-only fd of entry `index`; the engine takes ownership and closes it.
      fn open_document(&self, index: u32) -> Result<i32, EngineError>;     // Kotlin: fun openDocument(index: UInt): Int
  }
  #[uniffi::export] impl Engine {
      pub fn open_entries(&self, entries: Vec<ExternalEntry>, opener: Arc<dyn DocumentOpener>) -> Result<Arc<Book>>;  // Kotlin: openEntries
  }
  impl Engine { #[doc(hidden)] pub fn open_external(&self, entries: Vec<ExternalEntry>, reader: Box<dyn EntryReader>) -> Result<Arc<Book>> }  // Rust-only, for tests
  impl From<uniffi::UnexpectedUniFFICallbackError> for EngineError   // -> Io { message: format!("document opener failed: {}", e.reason) }
  ```
  The adapter `FdEntryReader(Arc<dyn DocumentOpener>)` implements `EntryReader`. On unix, a negative fd returns `Io{"negative fd"}`; otherwise it returns `Box::new(unsafe { File::from_raw_fd(fd) })`, so dropping the reader closes the fd. Off unix it returns `UnsupportedFormat{"open_entries needs unix file descriptors"}`. Listing still works there, so the book opens and only reads fail.
- Fuzz input format (decoded in `harness.rs`, encoded by gen-corpus) is a sequence of records `[tag: u8][name: tag & 0x7F bytes][len: u32 LE][content: len bytes]`. Parsing stops at a truncated record or after 256 records. The declared size is `len + 1` when `tag & 0x80` is set and `len` otherwise. An entry with empty content makes `open_entry` return `Err(Io)`.

- [ ] **Step 1: Write the failing tests.**
  - `core/tests/engine_api.rs`:
    - `open_external_reads_like_folder`: for a temp dir with `1.jpg`, `2.png` and `sub/3.jpg` (gen-corpus images), `open_external` with a file-backed test reader and `open_path` give the same `page_count`, the same `page_name`s and identical `render_tile` RGBA for every page.
    - `external_page_error_is_per_page`: page 1's reader fails. `page_info(1)` returns `Io`, `render_tile` of page 1 returns `Io`, page 0 renders, and nothing panics.
    - `unexpected_callback_error_maps_to_io`: `EngineError::from(UnexpectedUniFFICallbackError::new("boom"))` matches `Io{message}` and the message contains `boom`.
  - `core/tests/fuzz_regressions.rs`: `replay` accepts the `external-` prefix and calls `harness::run_external`. `harness_runs_on_generated_seeds` also iterates `external/`, asserts 6 seeds, and checks that each seed opens through the harness parser with ≥ 1 page.
  - `tools/gen-corpus` `fuzz_seeds_layout_and_contents`: the `external/` dir holds one `<stem>.bin` per archive seed (6 files).
- [ ] **Step 2: Run** `cargo test --workspace`. Expected: FAIL (compile errors).
- [ ] **Step 3: Implement** the engine export, the `From` impl, `harness::run_external` (parse, `ExternalSource::new` with `LIMITS`, then for up to `MAX_PAGES` pages: `read_prefix(i, 4096)`, `read(i)`, `probe` and `decode` as `run_archive` does), the `[[bin]] external` target, gen-corpus `encode_external_seed(entries: &[(String, Vec<u8>)]) -> Vec<u8>` and the `external/` seeds (page entries of each archive seed, names truncated to 127 bytes), and the `fuzz.ps1` `ValidateSet('archive','decode','external')` plus its usage line.
- [ ] **Step 4: Run** `cargo test --workspace` and `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/fuzz.ps1 -SelfTest`. Expected: all pass.
- [ ] **Step 5: Run the fuzzers.** Run `scripts/fuzz.ps1 -Target external -Seconds 900 -LogFile <scratch>/fuzz-external.log`, then `-Target archive -Seconds 900`, because `archive/mod.rs` changed. Expected: "finished cleanly" for each and no files under `core/fuzz/artifacts/`. A crash is fixed in this task, its minimized input goes into `core/tests/fixtures/fuzz/` with an `external-` or `archive-` prefix, and the target is rerun. Write a fuzz table into the record: target, seconds, HEAD, executions and corpus size from `-print_final_stats`, result.
- [ ] **Step 6: Build Android** with `./gradlew :app:assembleDebug`. Expected: BUILD SUCCESSFUL, and the generated Kotlin contains `interface DocumentOpener` and `fun openEntries`.
- [ ] **Step 7: Commit** (if authorized). `feat(core): DocumentOpener callback and openEntries, external fuzz target`

---

### Task 4: Open image-folder chapters (Kotlin), covers and the fixture twin

**Files:**
- Create: `library/scan/FolderFiles.kt`, `engine/DocumentFdOpener.kt`, `open/ImageFolderOpen.kt`
- Modify: `open/BookOpener.kt`, `library/cover/CoverStore.kt`, `library/ChapterOpener.kt` (drop the snackbar branch), strings (remove `image_folders_next_update`), debug `TestTreeProvider.kt`
- Test: `app/src/test/kotlin/com/proviewer/app/library/scan/FolderFilesTest.kt`, `app/src/androidTest/kotlin/com/proviewer/app/library/ImageFolderTest.kt`, `CoverStoreTest.kt` (add a test), `LibraryFlowTest.kt` (replace `image_folder_chapter_shows_message`)

**Interfaces:**
- Consumes: Task 3 `Engine.openEntries`, `ExternalEntry` and `DocumentOpener`; the 4a `ChildLister`, `DocEntry`, `SafTree` and `isJunkName`.
- Produces:
  ```kotlin
  data class FolderFile(val name: String, val uri: String, val size: Long)
  fun listFolderFiles(lister: ChildLister, dir: DocEntry, maxDepth: Int = 4): List<FolderFile>
      // every non-junk regular file; sub-dirs walked while depth < maxDepth (FolderSource rule); junk dirs skipped;
      // name = '/'-joined relative path; no sorting or page filtering (the engine does both)
  class DocumentFdOpener(private val resolver: ContentResolver, private val uris: List<Uri>) : DocumentOpener {
      override fun openDocument(index: UInt): Int
      // resolver.openFileDescriptor(uris[index], "r")?.detachFd(); null or any exception -> throw EngineException.Io(detail)
      // with the exception's class name; index out of range -> EngineException.Io("no document $index"). Stateless.
  }
  fun openImageFolder(resolver: ContentResolver, engine: Engine, dirUri: Uri, title: String): Book   // throws EngineException; call on IO
  // debug TestTree.Editor
  fun addExtracted(dirPath: String, corpusName: String)   // every file entry of the corpus CBZ as a file under dirPath, same relative names
  ```
  `BookOpener.metaOf` also reads `Document.COLUMN_MIME_TYPE`. When the MIME type is `Document.MIME_TYPE_DIR`, `openOnIo` calls `openImageFolder` and wraps the result in `NativeBook(book, copiedFile = null)`. It never takes a grant and never copies. Engine errors go through `reasonOf`. `CoverStore` renders page 0 of an `ImageFolder` chapter through `openImageFolder` exactly like an archive, and records `setPageCount`.

- [ ] **Step 1: Write the failing JVM tests** `FolderFilesTest`, using the fake-lister `tree {}` helper from `FolderClassifierTest` (move it to a shared test file if needed):
  - `nested_names_are_relative_paths`: `Ch/{01.jpg, extra/a.jpg, notes.txt}` yields `{"01.jpg","extra/a.jpg","notes.txt"}`, compared as a set, with sizes kept.
  - `depth_matches_folder_source`: `Ch/a/b/c/d/ok.jpg` is listed and `Ch/a/b/c/d/e/no.jpg` is not.
  - `junk_is_skipped`: `.hidden/x.jpg`, `__MACOSX/y.jpg` and `.DS_Store` are absent.
- [ ] **Step 2: Write the failing instrumented tests.**
  - `ImageFolderTest`, with the DB cleared and `TestTree.reset()`, then `TestTree.mutate { addExtracted("Twin/Chapter A", "mixed-small.cbz"); add("Twin/Chapter B.cbz", "mixed-small.cbz") }`:
    - `image_folder_reads_like_its_cbz_twin`: `BookOpener.open(<Chapter A uri>, persistGrant = false)` and the same for `Chapter B.cbz` both return `Opened`. They have equal `pageCount` and equal `page_name` lists. A `PageRenderer` render (software) of page 0 at 128 px wide gives identical pixels for both.
    - `deleted_page_fails_only_that_page`: open Chapter A, then `TestTree.mutate { remove("Twin/Chapter A/<name of page 1>") }`. Page 1's `pageInfo` throws `EngineException.Io`, and page 0 and page 2 still render.
    - `opener_exception_becomes_page_error`: a `DocumentFdOpener` whose second URI names a missing document makes `openEntries` succeed, and page 1's `pageInfo` throws `EngineException.Io`.
  - `CoverStoreTest.cover_of_image_folder_chapter`: the cover of `Loose Pics` (a standalone `ImageFolder`) is non-null. Its centre pixel equals `PAGE_COLORS[0]` ± 8 per channel, and `chapter(uri).pageCount == 3`.
  - `LibraryFlowTest.image_folder_chapter_opens`: tapping `series-Loose Pics` opens the reader with `state.count == 3`.
- [ ] **Step 3: Run** `./gradlew :app:testDebugUnitTest --tests "*FolderFilesTest"` and the instrumented classes `ImageFolderTest,CoverStoreTest,LibraryFlowTest`. Expected: FAIL.
- [ ] **Step 4: Implement.**
- [ ] **Step 5: Run** Step 3's tests plus `BookOpenerTest` and `ScannerTest`. Expected: PASS.
- [ ] **Step 6: Commit** (if authorized). `feat(library): open image-folder chapters through the engine`

---

### Task 5: Room schema v2 and the 4a carry-overs

**Files:**
- Modify: `library/db/Entities.kt`, `library/db/LibraryDb.kt` (version 2, `autoMigrations = [AutoMigration(from = 1, to = 2)]`, converters for `LayoutChoice`, `Direction`, `FitMode` and `SplitChoice` by name), `library/db/ProgressDao.kt`, `library/db/LibraryDao.kt`, `reader/ProgressRecorder.kt`, `library/ContinueReading.kt`, `library/LibraryViewModel.kt`, `open/BookOpener.kt` (grant trim), `library/LibraryScreen.kt` and `library/FirstRunScreen.kt` (tags), `MainActivity.kt` (`testTagsAsResourceId`), `benchmark/.../StartupBenchmark.kt`
- Create: `library/db/SettingsDao.kt`, `library/LooseGrants.kt`, `app/schemas/.../2.json` (generated)
- Test: `LibraryDaoTest.kt` (extend), `app/src/androidTest/kotlin/com/proviewer/app/library/MigrationTest.kt`, `ContinueReadingTest.kt` (extend), `app/src/test/kotlin/com/proviewer/app/library/LooseGrantsTest.kt`, `ProgressRecorderTest.kt` (extend)

**Interfaces:**
- Produces:
  ```kotlin
  // ProgressEntity gains: val pageCount: Int? = null
  @Entity("reading_settings") data class ReadingSettingsEntity(@PrimaryKey val key: String, val layout: LayoutChoice?, val direction: Direction?,
                                                               val fit: FitMode?, val split: SplitChoice?, val shift: Boolean?)
  @Entity("global_settings") data class GlobalSettingsEntity(@PrimaryKey val id: Int = 0,
      val layout: LayoutChoice, val direction: Direction, val fit: FitMode, val split: SplitChoice,
      val followSystemBrightness: Boolean, val brightness: Float, val warm: Boolean, val warmStrength: Float,
      val invert: Boolean, val grayscale: Boolean)
  @Dao abstract class SettingsDao {
      fun global(): Flow<GlobalSettingsEntity?>;  suspend fun globalOnce(): GlobalSettingsEntity?;  @Upsert suspend fun upsertGlobal(g: GlobalSettingsEntity)
      fun overrides(key: String): Flow<ReadingSettingsEntity?>;  suspend fun overridesOnce(key: String): ReadingSettingsEntity?
      @Upsert suspend fun upsertOverrides(e: ReadingSettingsEntity);  suspend fun clearOverrides(key: String)
  }
  // LibraryDb: abstract fun settingsDao(): SettingsDao
  // LibraryDao: suspend fun previousChapter(seriesUri: String, ordinal: Int): ChapterEntity?   // ordinal < :ordinal ORDER BY ordinal DESC LIMIT 1
  //             deleteSeries / removeRoot also DELETE FROM reading_settings WHERE key IN (the series uris)
  // ProgressDao.upsertKeepingRead(uri, title, page, webtoonFraction, reachedEnd, updatedAt, pageCount: Int?)  // recorder passes update.pageCount
  fun continueTarget(latest: ProgressEntity?, chapter: ChapterEntity?, seriesTitle: String?, next: ChapterEntity?,
                     rootAvailable: Boolean = true): ContinueTarget?
      // !rootAvailable -> null; count = chapter?.pageCount ?: latest.pageCount; finished (page >= count-1) ->
      // next target if chapter != null else null (a finished loose file is hidden); otherwise unchanged
  data class Grant(val uri: String, val isTree: Boolean, val persistedTime: Long)
  fun grantsToRelease(grants: List<Grant>, max: Int = LOOSE_GRANT_CAP): List<String>   // LOOSE_GRANT_CAP = 64; non-tree, oldest beyond the newest `max`
  object LooseGrants { fun trim(resolver: ContentResolver) }   // persistedUriPermissions -> grantsToRelease -> releasePersistableUriPermission (ignore SecurityException)
  ```
  `LibraryViewModel.continueTarget` passes `rootAvailable` from the chapter's series summary. `BookOpener.takePersistablePermission` calls `LooseGrants.trim` after taking the grant. Tags: `library-title` goes on the Library app-bar title and `first-run-headline` on the First run headline, and the root content in `MainActivity` sets `Modifier.semantics { testTagsAsResourceId = true }`. `StartupBenchmark` matches `By.res("library-title")`, then `By.res("first-run-headline")`, then the existing engine-text branch, and drops the English-text matches.

- [ ] **Step 1: Write the failing tests.**
  - JVM `ContinueReadingTest`:
    - `finished_loose_file_hides`: chapter null, progress page 9 with `pageCount` 10, gives null.
    - `loose_file_uses_progress_page_count`: page 3 of 10 gives a target at 3.
    - `unavailable_root_hides`.
  - JVM `ProgressRecorderTest.page_count_is_written`.
  - JVM `LooseGrantsTest.oldest_loose_grants_beyond_cap_are_released_and_trees_kept`: 70 loose grants and 2 tree grants with `max = 64` give exactly the 6 oldest loose URIs.
  - Instrumented `LibraryDaoTest`:
    - `previous_chapter_by_ordinal`.
    - `delete_series_and_remove_root_drop_reading_settings`: overrides exist for series A of root R, series B of root R and a loose URI. `deleteSeries([A])` removes A's row. `removeRoot(R)` removes B's row. The loose row survives.
    - `settings_dao_round_trip`.
  - Instrumented `MigrationTest.migrate_1_to_2_keeps_progress`: `MigrationTestHelper` v1 with a progress row; `runMigrationsAndValidate(2)` leaves the row intact with `pageCount` NULL, and the `reading_settings` and `global_settings` tables exist.
- [ ] **Step 2: Run** the JVM classes and the instrumented `LibraryDaoTest` and `MigrationTest`. Expected: FAIL.
- [ ] **Step 3: Implement.** Commit the generated `2.json`.
- [ ] **Step 4: Run** Step 2's tests plus `ProgressRestoreTest`, `LibraryFlowTest`, `FirstRunTest` and `./gradlew :benchmark:assemble`. Expected: PASS / BUILD SUCCESSFUL. The benchmark is compiled only and never run on a device.
- [ ] **Step 5: Commit** (if authorized). `feat(library): schema v2, progress page count, loose-grant cap, locale-proof startup benchmark`

---

### Task 6: Global defaults and per-series reading settings

**Files:**
- Create: `reader/ReadingSettings.kt`, `reader/OpenPlan.kt`, `reader/ReaderOverlay.kt` (the overlay moves out of `ReaderScreen.kt`, behaviour unchanged)
- Modify: `reader/ReaderViewModel.kt`, `reader/ReaderScreen.kt`, `MainActivity.kt`, `ProViewerApp.kt` (`val readingSettings: ReadingSettingsStore`), `library/SettingsScreen.kt`, strings
- Test: `app/src/test/kotlin/com/proviewer/app/reader/ReadingSettingsTest.kt`, `app/src/androidTest/kotlin/com/proviewer/app/ReadingSettingsFlowTest.kt`; update existing callers of `ReaderViewModel.open` in tests

**Interfaces:**
- Consumes: the Task 5 `SettingsDao` and entities.
- Produces:
  ```kotlin
  data class ReadingSettings(val layout: LayoutChoice, val direction: Direction, val fit: FitMode, val split: SplitChoice, val shift: Boolean) {
      companion object { val Default = ReadingSettings(LayoutChoice.Auto, Direction.Ltr, FitMode.Screen, SplitChoice.Auto, false) }
  }
  fun effectiveSettings(global: ReadingSettings, o: ReadingSettingsEntity?): ReadingSettings   // each field: o?.field ?: global.field
  sealed interface SettingChange {
      data class Layout(val v: LayoutChoice) : SettingChange; data class Dir(val v: Direction) : SettingChange
      data class Fit(val v: FitMode) : SettingChange; data class Split(val v: SplitChoice) : SettingChange; data class Shift(val v: Boolean) : SettingChange
  }
  fun applyChange(o: ReadingSettingsEntity?, key: String, change: SettingChange): ReadingSettingsEntity   // sets only that field
  interface SettingsSink { fun override(key: String, change: SettingChange); fun reset(key: String) }   // main-safe, non-blocking
  class ReadingSettingsStore(scope: CoroutineScope, dao: SettingsDao, io: CoroutineDispatcher /* IO.limitedParallelism(1) */) : SettingsSink {
      val global: Flow<ReadingSettings>                 // the row's reading fields, Default when no row
      suspend fun effective(key: String): ReadingSettings
      fun setGlobal(s: ReadingSettings)                 // upserts the row, keeping its display fields
  }
  data class SettingsBinding(val key: String, val defaults: ReadingSettings, val sink: SettingsSink)
  data class OpenPlan(val start: StartPosition, val settings: ReadingSettings = ReadingSettings.Default,
                      val binding: SettingsBinding? = null, val neighbors: ChapterNeighbors? = null)   // ChapterNeighbors: Task 8 (add the field there)
  // ReaderViewModel
  fun open(opener: BookOpener, uri: Uri, progressKey: String, persistGrant: Boolean, prepare: suspend (pageCount: Int) -> OpenPlan, sink: ProgressSink)
  fun attach(opened: OpenResult.Opened, strategy: UploadStrategy = UploadStrategy.Hardware, start: StartPosition = StartPosition.Start,
             progressKey: String? = null, sink: ProgressSink? = null,
             settings: ReadingSettings = ReadingSettings.Default, binding: SettingsBinding? = null)
  val canResetSettings: Boolean                         // binding != null
  fun resetSettings()                                   // applies binding.defaults to state (units rebuilt), then binding.sink.reset(key)
  ```
  `attach` builds the initial `ReaderState` from `settings`: `layoutChoice`, `direction`, `fitMode`, `split` and `shift`, with `layout = resolvedLayout(settings.layout)`. Strip detection runs unchanged and only re-resolves `Auto`. Each existing setter (`setLayoutChoice`, `setDirection`, `setFitMode`, `setSplit`, `setShift`) calls `binding.sink.override(key, change)` after it actually changes the state. Without a binding nothing is stored, which keeps the benchmark and the existing tests as they are. `MainActivity.prepare` runs on IO and does four things: records the page count (4a), reads the position (4a), computes `key = libraryDao.chapter(uri)?.seriesUri ?: progressKey`, and returns `OpenPlan(start, store.effective(key), SettingsBinding(key, store.global.first(), store))`.
  - The overlay shows a `TextButton` "Reset to defaults" (tag `reader-reset-settings`) when `canResetSettings` is true.
  - Settings gets a "Reading defaults" section with four `SingleChoiceSegmentedButtonRow`s. Their tags are `default-layout-<LayoutChoice>`, `default-direction-<Direction>`, `default-fit-<FitMode>` and `default-split-<SplitChoice>`, and they write through `setGlobal`.

- [ ] **Step 1: Write the failing JVM tests** `ReadingSettingsTest`:
  - `unset_fields_follow_global`.
  - `override_sets_only_that_field`: `applyChange(null, k, Layout(TwoPage))` has every other field null.
  - `global_change_reaches_unset_fields`.
  - `later_change_replaces_same_field`.
- [ ] **Step 2: Write the failing instrumented test** `ReadingSettingsFlowTest`. It launches `MainActivity` with a fixture root inserted, the DB cleared and the scan awaited.
  - `series_override_applies_to_other_chapters_and_survives_recreate`:
    1. Open Alpha › Chapter 1, open the overlay, click `reader-layout-TwoPage` and `reader-dir`, then go back.
    2. Open Chapter 2. Expect `state.layoutChoice == TwoPage`, `state.direction == Rtl` and `state.fitMode == Screen`.
    3. Call `simulateFreshReaderForTest()` and `recreate()`. The same values hold.
  - `standalone_book_has_its_own_entry`: after the Alpha override, Oneshot opens with `layoutChoice == Auto`, `direction == Ltr`, and `settingsDao.overridesOnce(<Oneshot series uri>) == null`.
  - `reset_restores_defaults_and_clears_overrides`: clicking `reader-reset-settings` gives `layoutChoice == Auto`, and `overridesOnce(<Alpha uri>)` becomes null (polled until it does, with a 5 s cap).
  - `global_default_reaches_unset_fields_only`: with the Alpha layout override set, click Settings › `default-fit-Width` and `default-layout-Single`. Chapter 1 then opens with `fitMode == Width` and `layoutChoice == TwoPage`.
- [ ] **Step 3: Run** both. Expected: FAIL.
- [ ] **Step 4: Implement.** Update the tests that call `open(..., positionFor = ...)` to pass `prepare = { OpenPlan(positionFor(it)) }`.
- [ ] **Step 5: Run** Step 3's tests plus `OverlayTest`, `ReaderScreenTest`, `TwoPageTest`, `WebtoonTest`, `ProgressRestoreTest` and `LibraryFlowTest`. Expected: PASS. Rerun a known-unstable rotation or zoom test once before treating a failure as real; the list is in the 4a record.
- [ ] **Step 6: Commit** (if authorized). `feat(reader): global defaults and per-series reading settings`

---

### Task 7: Display controls

**Files:**
- Create: `reader/display/Display.kt`, `reader/display/DisplayStore.kt`, `reader/display/DisplayLayer.kt`, `reader/display/DisplayPanel.kt`
- Modify: `reader/ReaderScreen.kt` (filter layer and scrim on the page container, window brightness effect), `reader/ReaderOverlay.kt` (Display button and panel), `MainActivity.kt` (provides `LocalReaderDisplay` from the store), `ProViewerApp.kt` (`val display: DisplayStore`), strings
- Test: `app/src/test/kotlin/com/proviewer/app/reader/display/DisplayTest.kt`, `app/src/test/kotlin/com/proviewer/app/reader/display/DisplayStoreTest.kt`, `app/src/androidTest/kotlin/com/proviewer/app/DisplayFilterTest.kt`, `BenchmarkRunTest.kt` (add a test)

**Interfaces:**
- Consumes: the Task 5 `GlobalSettingsEntity` display fields and `SettingsDao`.
- Produces:
  ```kotlin
  data class DisplaySettings(val followSystem: Boolean = true, val brightness: Float = 0.5f, val warm: Boolean = false,
                             val warmStrength: Float = 0.5f, val invert: Boolean = false, val grayscale: Boolean = false) {
      companion object { val Off = DisplaySettings() }
  }
  const val DIM_RANGE = 0.2f; const val MAX_SCRIM = 0.8f; const val MIN_WINDOW_BRIGHTNESS = 0.01f
  data class BrightnessPlan(val windowBrightness: Float, val scrimAlpha: Float)   // windowBrightness < 0 = BRIGHTNESS_OVERRIDE_NONE
  fun brightnessPlan(d: DisplaySettings): BrightnessPlan
      // followSystem -> (-1, 0); b >= DIM_RANGE -> (MIN + (1-MIN) * (b-DIM_RANGE)/(1-DIM_RANGE), 0); else (MIN, MAX_SCRIM * (DIM_RANGE-b)/DIM_RANGE)
  fun displayColorMatrix(d: DisplaySettings): FloatArray?   // 4x5 row-major (Android ColorMatrix layout); null when no filter is on
      // composition order: grayscale (luma 0.2126/0.7152/0.0722) -> invert (255 - c) -> warm (G *= 1 - 0.2s, B *= 1 - 0.6s, s = warmStrength)
  class ReaderDisplay(val settings: DisplaySettings, val onChange: (DisplaySettings) -> Unit)
  val LocalReaderDisplay: ProvidableCompositionLocal<ReaderDisplay>   // default ReaderDisplay(DisplaySettings.Off) {}
  @Composable fun Modifier.displayFilter(matrix: FloatArray?): Modifier
      // null -> this; else drawWithContent recording into rememberGraphicsLayer() with colorFilter = ColorFilter.colorMatrix(ColorMatrix(matrix)), then drawLayer
  class DisplayStore(scope: CoroutineScope, dao: SettingsDao, io: CoroutineDispatcher) {
      val settings: StateFlow<DisplaySettings>          // loaded from the row (Off when absent); updated in memory at once
      fun update(d: DisplaySettings)                    // in-memory now; the DB write is conflated (latest wins) on io, keeping the row's reading fields
  }
  ```
  `ReaderScreen` wraps the pager and Webtoon viewport in one `Box(Modifier.fillMaxSize().displayFilter(matrix))`. A full-size black `Box` with alpha `scrimAlpha` (tag `reader-dim-scrim`, no pointer input) is composed above it only when `scrimAlpha > 0`. Above that come the edge panel (Task 8) and the overlay. A `DisposableEffect(plan.windowBrightness)` sets `window.attributes.screenBrightness`; `onDispose` restores `BRIGHTNESS_OVERRIDE_NONE`. The overlay toolbar gets a "Display" button (tag `reader-display`). It toggles `reader-display-panel`, which replaces the bottom controls while it is open. The panel holds:
  - a follow-system switch (`display-follow-system`);
  - a brightness slider (`display-brightness`, 0..1, disabled while following the system);
  - a warm switch (`display-warm`) and a strength slider (`display-warm-strength`);
  - invert (`display-invert`) and grayscale (`display-grayscale`) switches.

  Every change calls `LocalReaderDisplay.current.onChange`. `MainActivity` provides `ReaderDisplay(store.settings.collectAsState().value, store::update)`, so the Benchmark screen inside `MainActivity` sees the same setting.

- [ ] **Step 1: Write the failing JVM tests.**
  - `DisplayTest`:
    - `follow_system_overrides_nothing`.
    - `top_of_range_is_full_brightness`: b = 1 gives (1, 0).
    - `split_point_is_continuous`: b = 0.2 gives (0.01, 0).
    - `dim_range_adds_scrim_up_to_cap`: b = 0 gives (0.01, 0.8) and b = 0.1 gives (0.01, 0.4).
    - `all_off_is_null`.
    - `grayscale_makes_channels_equal`: applied to (200, 100, 50), r == g == b == 0.2126·200 + 0.7152·100 + 0.0722·50 ± 0.5.
    - `invert_maps_white_to_black`.
    - `warm_reduces_green_and_blue_only`: s = 1 on (100, 100, 100) gives (100, 80, 40).
    - `grayscale_then_invert_then_warm`: compare the matrix against step-by-step application.
    Use a small `apply(m, r, g, b)` test helper.
  - `DisplayStoreTest.display_store_coalesces_to_latest` uses a fake `SettingsDao` and a `StandardTestDispatcher`. 20 `update` calls before the dispatcher runs give exactly one `upsertGlobal` holding the last value, and `settings.value` is the last value immediately.
- [ ] **Step 2: Write the failing instrumented tests.**
  - `DisplayFilterTest` attaches `mixed-small.cbz` like `ReaderScreenTest`, inside `CompositionLocalProvider(LocalReaderDisplay provides ...)` driven by a test `mutableStateOf`:
    - `invert_changes_rendered_pixels_and_turning_still_works`: capture the centre pixel of `reader-page-0` with `captureToImage()` while Off. With invert on, every channel is within 12 of `255 - before`. `vm.next()` then draws `reader-page-1` (probe), and `reader-error-*` does not exist.
    - `webtoon_renders_with_all_filters_on`: `webtoon-long.cbz` with grayscale, invert and warm on. Scroll by 2 viewport heights; the visible tiles land and no `reader-error-*` appears.
    - `dim_sets_window_brightness_and_scrim_and_restores_on_exit`: with brightness 0.05 and `followSystem = false`, `activity.window.attributes.screenBrightness == 0.01f` ± 1e-3 and `reader-dim-scrim` exists. After removing the reader from composition, the value equals `BRIGHTNESS_OVERRIDE_NONE`.
    - `overlay_is_outside_the_filter`: with invert on and the overlay shown, the overlay's top-bar pixel stays dark (each channel < 0x40), because the scrim is 0xCC000000 and is not inverted.
  - `display_panel_changes_persist` runs in the MainActivity flow with a fixture root: open Alpha › Chapter 1, then overlay › `reader-display` › `display-grayscale`. `settingsDao.globalOnce()?.grayscale` becomes true (polled, 5 s cap). After `recreate()` the toggle is still on.
  - `BenchmarkRunTest.full_run_with_display_filters_completes` is the same `fullRun` with the host wrapped in a `LocalReaderDisplay` provider (all filters on, brightness 0.05, not following the system). It asserts exactly what `full_run_produces_valid_json` asserts.
- [ ] **Step 3: Run** them. Expected: FAIL.
- [ ] **Step 4: Implement.**
- [ ] **Step 5: Run** Step 3's tests plus `OverlayTest`, `ReaderScreenTest`, `WebtoonTest` and `TwoPageTest`. Expected: PASS, with a flake rerun as in Task 6.
- [ ] **Step 6: Commit** (if authorized). `feat(reader): brightness, extra dim, warm, invert and grayscale`

---

### Task 8: Next and previous chapter

**Files:**
- Create: `reader/ChapterEdges.kt`, `reader/ChapterEdgePanel.kt`, `reader/EdgePullOverscroll.kt`
- Modify: `reader/ReaderViewModel.kt`, `reader/ReaderScreen.kt` (pager `overscrollEffect`, panel), `reader/webtoon/WebtoonViewport.kt` (edge reports and edge pulls), `reader/OpenPlan.kt` (`neighbors`), `nav/NavStack.kt` (`replaceTop`), `MainActivity.kt` (neighbours in `prepare`, the chapter-request effect, key repeat), strings
- Test: `app/src/test/kotlin/com/proviewer/app/reader/ChapterEdgesTest.kt`, `NavStackTest.kt` (extend), `app/src/androidTest/kotlin/com/proviewer/app/ChapterNavTest.kt`

**Interfaces:**
- Consumes: the Task 5 `previousChapter`/`nextChapter`, the Task 6 `OpenPlan`, and the reading settings that are re-resolved on open.
- Produces:
  ```kotlin
  data class ChapterRef(val uri: String, val title: String)
  data class ChapterNeighbors(val currentTitle: String, val previous: ChapterRef?, val next: ChapterRef?)   // null for standalone books and loose files
  enum class EdgePanel { Start, End }
  sealed interface EdgeOutcome { data object None : EdgeOutcome; data class Show(val panel: EdgePanel?) : EdgeOutcome; data class Open(val target: ChapterRef) : EdgeOutcome }
  fun edgeStep(panel: EdgePanel?, forward: Boolean, atFirst: Boolean, atLast: Boolean, n: ChapterNeighbors?, repeat: Boolean = false): EdgeOutcome
  // ReaderState gains: val edgePanel: EdgePanel? = null
  // ReaderViewModel
  // attach(...) gains a last parameter `neighbors: ChapterNeighbors? = null`; open() passes OpenPlan.neighbors
  val neighbors: ChapterNeighbors?
  var chapterRequest: ChapterRef? (snapshot state, private set);  fun consumeChapterRequest(): ChapterRef?
  fun next(repeat: Boolean = false); fun previous(repeat: Boolean = false)   // edge step first, else the existing behaviour
  fun onEdgePull(forward: Boolean)                        // pager overscroll / Webtoon pull past an edge: edge step only
  fun onWebtoonEdges(atStart: Boolean, atEnd: Boolean)    // live, from the viewport; leaving the edge clears the panel
  fun openNeighbor(forward: Boolean)                      // panel button: sets chapterRequest when that neighbour exists
  // NavStack
  fun replaceTop(r: Route)
  class EdgePullOverscroll(delegate: OverscrollEffect, thresholdPx: Float, rtl: Boolean, onPull: (forward: Boolean) -> Unit) : OverscrollEffect
  ```
  `edgeStep` rules, with `n == null` always giving `None`:

  | Input | Outcome |
  |---|---|
  | `forward`, `panel == Start` | `Show(null)` |
  | `forward`, `atLast`, `panel == End` | `Open(next)` when `next != null && !repeat`, else `None` |
  | `forward`, `atLast`, `panel == null` | `Show(End)` |
  | `!forward`, `panel == End` | `Show(null)` |
  | `!forward`, `atFirst`, `panel == Start` | `Open(previous)` when `previous != null && !repeat`, else `None` |
  | `!forward`, `atFirst`, `panel == null` | `Show(Start)` |
  | anything else | `None` |

  `atFirst` and `atLast` mean the first and last pager unit in paged layouts. In Webtoon they are the last `onWebtoonEdges` values. Any unit change (`moveUnit`, `goTo`, `onUnitSettled`) and `onWebtoonEdges(atEnd = false)` clear `End`, while `atStart = false` clears `Start`.
  - **Pager.** `HorizontalPager(overscrollEffect = remember { EdgePullOverscroll(rememberOverscrollEffect(), 48.dp.toPx(), rtl) { vm.onEdgePull(it) } })`. It accumulates the delta that `UserInput` scrolling leaves unconsumed and fires once per drag when that delta reaches the threshold, resetting in `applyToFling`. The direction is `forward = if (rtl) leftover.x > 0 else leftover.x < 0`.
  - **Webtoon.** The view `snapshotFlow` reports `onWebtoonEdges(scrollY <= 0.5, scrollY >= maxScroll(zoom) - 1)` distinct. The drag handler accumulates the part of `-drag.y / zoom` that the clamp removed and calls `vm.onEdgePull(forward)` once per gesture at 48 dp.
  - **Panel.** `ChapterEdgePanel` is composed only when `edgePanel != null` and is not animated. The End panel is docked at the bottom with tag `chapter-panel-end`. It reads "<current> finished" and then shows either a button "Next: <title>" (tag `chapter-panel-next`) or the text "Last chapter" (tag `chapter-panel-last`). The Start panel is docked at the top with tag `chapter-panel-start` and shows either "Previous: <title>" (`chapter-panel-previous`) or "First chapter" (`chapter-panel-first`). Both sit on the overlay scrim colour, above the display filter and below the overlay.
  - **MainActivity.**
    - `prepare` computes neighbours. They are null when the chapter row is missing or its series is standalone. Otherwise `previousChapter` and `nextChapter` are looked up by ordinal.
    - A `LaunchedEffect(readerViewModel.chapterRequest)` runs, in order: `consumeChapterRequest()`, `app.flushProgress()`, `readerViewModel.dismiss()`, then `stack.replaceTop(Route.Reader(ref.uri, ref.uri))`. The reader route's existing `needsOpen` effect opens the chapter at its saved position (or page 1), with the series settings re-resolved under the same key.
    - `onKeyDown` passes `repeat = event.repeatCount > 0` to `next` and `previous`.

- [ ] **Step 1: Write the failing JVM tests.**
  - `ChapterEdgesTest`: one test per table row. Also:
    - `no_neighbors_is_none`.
    - `last_chapter_second_step_is_none` (`next == null`).
    - `key_repeat_does_not_leave_chapter`: `repeat = true` on the second step gives `None`.
  - `NavStackTest.replace_top_keeps_the_rest`.
- [ ] **Step 2: Write the failing instrumented tests** `ChapterNavTest`. It launches `MainActivity` with a fixture root, the scan awaited and the global layout set to Single through `settingsDao`.
  - `paged_next_at_end_shows_panel_then_opens_next`: open Alpha › Chapter 1 and `vm.goTo(count - 1)`. A first `vm.next()` shows `chapter-panel-end` containing "Chapter 2". A second `vm.next()` puts `Route.Reader` for Chapter 2's URI on top of the stack. The VM then has `openUri == <Chapter 2 uri>` and `state.page == 0`, and `progressDao.get(<Chapter 1>).read == true`.
  - `previous_at_start_opens_previous_at_saved_position`: Chapter 1's progress is saved at page 3 (unread). Open Chapter 2 and call `vm.previous()` twice. Chapter 1 opens with `state.page == 3`.
  - `last_chapter_shows_last_and_stays`: at the end of Chapter 10, `next()` twice shows `chapter-panel-last` and the URI is unchanged.
  - `swipe_past_last_unit_ltr_and_rtl`: at the last unit of Chapter 1, `swipeLeft` on `reader-root` shows the End panel. Back, `goTo(last)` with RTL set, then `swipeRight` shows it as well.
  - `webtoon_pull_at_end_opens_next`: run `TestTree.mutate { add("Strip/Ep 2.cbz", "webtoon-long.cbz") }` and rescan, then open Ep 1, which goes to Webtoon. Scroll with `WebtoonAutomation.scrollBy` until `maxScroll` is reached. A first `swipeUp` on `webtoon-viewport` shows the End panel, and a second opens Ep 2.
  - `standalone_shows_no_panel`: Oneshot at its last unit with `next()` twice has no `chapter-panel-*` node and the same URI.
  - `next_chapter_keeps_series_settings`: with an Alpha `TwoPage` override, the Chapter 1 → Chapter 2 transition keeps `layoutChoice == TwoPage`.
  - `key_repeat_does_not_leave_chapter`: at the last unit, a `KEYCODE_VOLUME_DOWN` down event and then a repeat (`repeatCount = 1`) leave the panel shown and the URI unchanged.
- [ ] **Step 3: Run** both. Expected: FAIL.
- [ ] **Step 4: Implement.**
- [ ] **Step 5: Run** Step 3's tests plus `ReaderScreenTest`, `TwoPageTest`, `WebtoonTest`, `OverlayTest`, `ProgressRestoreTest` and `ZoomTest`. Expected: PASS, with a flake rerun as in Task 6.
- [ ] **Step 6: Commit** (if authorized). `feat(reader): next and previous chapter panels`

---

### Task 9: Phase 4b exit

**Files:**
- Modify: `docs/perf/phase4-library.md`, `docs/superpowers/specs/2026-11-18-proviewer-design.md` (§6 v1 formats: "image folders via SAF (Phase 4b)"; §8 Phase 4 row: "4a: library, scanner, position (done); 4b: image folders, per-series settings, display, next chapter (done)")

- [ ] **Step 1: Run the Rust tests** with `cargo test --workspace`. Expected: all pass. Write the count into the record.
- [ ] **Step 2: Run the full JVM suite** with `./gradlew :app:testDebugUnitTest --rerun-tasks`. Expected: all pass. Write the count into the record.
- [ ] **Step 3: Run the full instrumented suite** on a cold AVD (`-no-snapshot-load`): `$env:ANDROID_SERIAL='emulator-5554'; ./gradlew :app:connectedDebugAndroidTest`. Expected: all pass. A failure from the 4a unstable list gets one class rerun, and the record states exactly which tests failed and how they did on the rerun. The record never calls a run green when it was not.
- [ ] **Step 4: Check that the Benchmark scenarios run with filters on.** `BenchmarkRunTest` has both tests passing in Step 3, numbers ignored (spec §6.5).
- [ ] **Step 5: Run the release checks.** Run `./gradlew :app:assembleRelease :app:assembleBenchmark :benchmark:assemble`, then `scripts/check-16kb.ps1 -Apk` on the release, benchmark and debug APKs and `scripts/check-release-clean.ps1 -Apk <release apk>`. Expected: all OK.
- [ ] **Step 6: Write the record** `## Phase 4b exit`:
  - versions (unchanged unless a task changed one);
  - test counts per gate;
  - the fuzz table from Task 3;
  - what 4b delivers;
  - open items, including any minor items deferred in review per task;
  - owner checkpoints, not machine-verified:
    - image folders on the real comics folder;
    - brightness below the system minimum on the phone;
    - how the warm filter looks;
    - the edge panels' wording in Vietnamese;
    - the still-open 4a checkpoints (R25 layout-cycle button, finished-series primary button);
  - the owner hand-off with the APK paths. The owner installs the APK. No plan step installs onto or runs anything on the phone.
- [ ] **Step 7: Commit** (if authorized). `docs: Phase 4b record`
