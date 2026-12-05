# Phase 4a — Library persistence record

Commits authorized: yes

Test device: emulator `ProViewer_API37` (`emulator-5554`) only. No real-device runs.

## Task 1 — Baseline, versions

### Latest stable versions (looked up 2026-11-23)

| Artifact | Version | Source |
| --- | --- | --- |
| `androidx.compose:compose-bom` | 2026.11.01 | Google Maven `androidx/compose/compose-bom/maven-metadata.xml` (`<release>`) |
| `androidx.room:room-runtime` (also ktx / compiler / testing) | 2.8.5 | Google Maven `androidx/room/room-*/maven-metadata.xml` (`<release>`) |
| KSP Gradle plugin `com.google.devtools.ksp` | 2.3.14 | Maven Central `maven-metadata.xml` and GitHub `google/ksp` releases (latest, 2026-11-13) |

Previous BOM: 2026.09.00.

KSP 2.3.14 works with AGP 9.5.1 built-in Kotlin 2.4.21 (`kspDebugKotlin` runs; no kapt fallback needed).

### Build change forced by the BOM bump

Compose 1.13 (BOM 2026.11.01) requires `compileSdk` 37.1; the `:app` module now sets
`compileSdk { version = release(37) { minorApiLevel = 1 } }` (platform `android-37.1` was already installed).
`targetSdk` and `minSdk` are unchanged.

### Test results (emulator-5554 only)

Every connected run, in order (log timestamps are local, `.superpowers/sdd/.../*.log`). Code states: "unchanged" = pre-task
code (stashed); "bumped" = BOM 2026.11.01 + Room + KSP + compileSdk 37.1; "BOM 2026.09.00" = Room + KSP + compileSdk 37.1 with
the BOM reverted (isolation run). Failing test names come from the per-run XML reports as read right after each run; only the
last run's XML still exists on disk.

| # | Log | Time | Code state | Suites run | Result | Failing test(s) |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | baseline | 23:30 | unchanged | Webtoon + ReaderScreen + TwoPage | 44/44 pass | none |
| - | build | 23:31 | bumped | `:app:assembleDebug :app:testDebugUnitTest` | 110 JVM tests pass (first attempt failed `checkDebugAarMetadata`: needs compileSdk 37.1, fixed) | none |
| 2 | post | 23:36 | bumped (BOM 2026.11.01) | all three | 43/44, FAILED | `TwoPageTest.rotations_and_layout_cycles_never_draw_recycled_bitmaps` (TwoPageTest.kt:749, rotation viewport wait 60 s) |
| 3 | post2 | 23:38 | bumped (BOM 2026.11.01) | TwoPage only | 11/12, FAILED | same test, same line 749 |
| 4 | post3 | 23:41 | BOM 2026.09.00 + Room/KSP | TwoPage only | 11/12, FAILED | same test, line 744 (landscape wait) |
| 5 | post4 | 23:43 | unchanged (stashed) | TwoPage only | 11/12, FAILED | same test, line 744 |
| 6 | (emulator killed and cold-restarted after run 5) | | | | | |
| 7 | post5 | 23:47 | bumped (BOM 2026.11.01) | all three | 43/44, FAILED | same TwoPage test, line 749 (Webtoon 17/17, ReaderScreen 15/15) |
| 8 | base2 | 23:52 | unchanged (stashed) | all three | 42/44, FAILED | `WebtoonTest.rotation_keeps_anchor_page` (WebtoonTest.kt:807, rotation wait timeout) and `WebtoonTest.double_tap_zooms_and_rerenders_visible_tiles_only` (WebtoonTest.kt:1074, "every started tile must land done"); ReaderScreen 15/15, TwoPage 12/12 |
| 9 | post6 | 23:56 | bumped (BOM 2026.11.01) | all three | 44/44 pass | none |

Summary: on the bumped code, 1 of 3 all-three runs was green (runs 2, 7 red; 9 green) and the single-suite TwoPage runs on
bumped/BOM-09 code (runs 3, 4) were red. On unchanged code, 1 of 2 all-three runs was green (runs 1 green, 8 red) and the TwoPage-only run
was red. The red results are not specific to the bump, but the green gate for the bumped code is one clean run (run 9) out of
three all-three attempts, and should be read with that in mind.

## Phase 4a exit (2026-11-24, branch `phase-4`, HEAD a224572 before this commit)

All runs on the emulator `ProViewer_API37` (`emulator-5554`) only; the AVD was killed and cold-restarted with
`-no-snapshot-load` before the instrumented suite. Nothing was installed or run on the phone.

### Versions

| Item | Version |
| --- | --- |
| Compose BOM | 2026.11.01 (was 2026.09.00; needs compileSdk 37.1 for `:app`) |
| Room (runtime / ktx / compiler / testing) | 2.8.5 |
| KSP | 2.3.14 (AGP 9.5.1, built-in Kotlin 2.4.21; no kapt) |
| App | versionName 0.1.0 (versionCode 1) |

### Verification

| Step | Command | Result |
| --- | --- | --- |
| JVM suite | `./gradlew :app:testDebugUnitTest --rerun-tasks` | 171 tests, 0 failures, 0 errors, 0 skipped |
| Instrumented suite, run A | `ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest` (fresh AVD) | 148 tests, 147 pass, 1 FAILED: `TwoPageTest.auto_rotation_switches_and_keeps_page` (TwoPageTest.kt:699, `waitUntil(60_000)` for the landscape viewport after `rotate`: ComposeTimeoutException) |
| Instrumented re-run of the failing class | `-Pandroid.testInstrumentationRunnerArguments.class=com.proviewer.app.TwoPageTest` | `TwoPageTest` 12/12 pass |
| Benchmark screen | `BenchmarkRunTest` (in `:app` androidTest; part of run A) | 2/2 pass (numbers ignored) |
| Release build | `./gradlew :app:assembleRelease :app:assembleBenchmark` | BUILD SUCCESSFUL |
| 16 KB alignment | `scripts/check-16kb.ps1 -Apk` on release, benchmark and debug APKs | OK for all three (every `.so` align 0x4000) |
| Release is benchmark-free | `scripts/check-release-clean.ps1 -Apk app-release-unsigned.apk` | OK, no benchmark code |

Run A per class (tests / failures): BenchmarkRunTest 2/0, BookOpenerTest 8/0, CorpusGeneratorTest 1/0, EngineHelloTest 2/0,
NativePixelsTest 7/0, OverlayTest 4/0, PageRendererTest 4/0, ProgressRestoreTest 8/0, ReaderScreenTest 15/0, TwoPageTest 12/1,
WebtoonTest 17/0, ZoomTest 8/0, FrameRecorderTest 2/0, CoverStoreTest 8/0, FirstRunTest 5/0, LibraryDaoTest 16/0,
LibraryFlowTest 13/0, SafTreeTest 4/0, ScannerTest 12/0. Total 148, 1 failure. The class re-run is green (12/12), so every
test has passed at least once on this code. The single failure is judged to be another instance of the emulator
rotation-wait flake family (same `rotate` plus 60 s viewport wait); the test was not previously on the unstable list and
passed on the class re-run (12/12). It is not shown to be a product defect. No single full instrumented run was fully
green: run A had this one failure, and the green result for it is the class re-run only.

Finishing run (2026-11-24, HEAD after the final-review fix wave, cold-restarted AVD): JVM 176 tests, 0 failures.
Instrumented full suite 150 tests, 149 pass, 1 FAILED: `WebtoonTest.double_tap_zooms_and_rerenders_visible_tiles_only`
(WebtoonTest.kt:1076, "every started tile must land done", 9 of 12), a test on the unstable list since Task 1 (it also
failed on unchanged Phase 3 code). `WebtoonTest` class re-run: 17/17 pass. Still no single fully green full run.

### Scan timing (information only; emulator numbers are not performance results)

Logged by `LibraryScanner` at INFO (tag `LibraryScanner`), collected with `adb -s emulator-5554 logcat -d` after run A and
the re-run. The standard fixture tree (4 series, 6 chapters) scans in 8-39 ms (typical 9-17 ms), for example:

```
11-24 07:51:05.059  3387  4458 I LibraryScanner: scan took 9 ms (4 series, 6 chapters)
11-24 07:50:57.852  3387  4458 I LibraryScanner: scan took 39 ms (4 series, 6 chapters)
11-24 07:50:58.204  3387  4247 I LibraryScanner: scan took 237 ms (6 series, 8 chapters)
```

The two `3334/3337 ms (12 series, 14 chapters)` lines come from
`ScannerTest.slow_lister_loses_no_series_around_the_flush_timeout`, which injects a 220 ms sleep per directory listing on
purpose; they are not scan speed.

### What 4a delivers

- Room database (library roots, series, chapters, reading progress) with a migration test harness; DAOs for library and
  progress (atomic read-keeping upsert, set/mark read).
- First run and folder management: SAF tree picker, persisted grants, add/remove roots, unavailable-root handling, Settings.
- Folder classifier (spec 5.2: series / chapter / walk rules, natural order, depth limit) and a progressive, coalescing
  background scanner with change detection; scan time is logged.
- Cover store (disk cache, tile-sized requests, serialized rendering, paused while the reader is on top).
- Library and series screens (covers, Continue reading, read marks, loose-file open flow kept, Benchmark entry in the
  overflow when the benchmark variant is installed); engine-version footer.
- Reading position: saved on page change, Webtoon settle and `onStop`; restored on reopen; finished chapters restart at
  page 1; the last-opened state is restored after process death.
- Expressive theme on the new screens and a restyled reader overlay.
- Image-folder chapters are listed but not openable (snackbar); opening them is a 4b item.

### Owner hand-off

APKs (built 2026-11-24 from the 4a code):

- Debug: `E:\Code\ProViewer\app\build\outputs\apk\debug\app-debug.apk` (45.4 MB)
- Benchmark: `E:\Code\ProViewer\app\build\outputs\apk\benchmark\app-benchmark.apk` (12.0 MB)
- Release (unsigned, only used for the checks above): `E:\Code\ProViewer\app\build\outputs\apk\release\app-release-unsigned.apk`

The owner installs the APK on the phone and points the app at their comics folder (First run, pick folder). No step of
this plan installed anything on, or ran anything on, the phone. Phase 4a exit on the phone is therefore the owner's check.

## Open items

Carried from Task 1 (still open):

- Phase 3 rotation/zoom instrumented tests are flaky on the emulator, including on unchanged code (list below). A red run needs
  a re-run before it is trusted. Deflake later (owner decision: not a blocker for Phase 4a).
- Compose 1.13 deprecates the v1 `createAndroidComposeRule` / `createEmptyComposeRule` (warnings in the Phase 2/3 tests).
  Existing tests are unchanged; new Phase 4a tests use the v2 rules (`androidx.compose.ui.test.junit4.v2.*`).
- `:app` now requires SDK platform `android-37.1` (compileSdk 37 minor 1). `:benchmark` and `:codecbench` remain on compileSdk 37.
  `scripts/check-env.ps1` does not check installed platforms. KSP `schemaLocation` is passed as a raw argument (not the Room
  Gradle plugin); `kotlinx-coroutines-test` 1.9.0 is not aligned with the resolved coroutines-core.

Flaky or unstable emulator tests seen during 4a (most passed on a re-run; the exceptions are noted per entry):

- `TwoPageTest.rotations_and_layout_cycles_never_draw_recycled_bitmaps` (Task 1 runs; rotation viewport wait timeout).
- `TwoPageTest.auto_rotation_switches_and_keeps_page` (this exit, run A; same `rotate` plus 60 s viewport wait; re-run 12/12).
- `WebtoonTest.rotation_keeps_anchor_page` and `WebtoonTest.double_tap_zooms_and_rerenders_visible_tiles_only` (Task 1, also on
  unchanged code).
- `WebtoonTest.fling_keeps_the_anchor_correction_of_a_mid_animation_rebuild` (Task 8, one-off timeout on a slow emulator).
- `WebtoonTest.probe_failed_page_is_labelled_with_page_number_and_reason` ("Failed waiting for PixelCopy!"): failed both
  Task 10 runs and on the base code; passed in run A. `WebtoonTest.corrupt_page_shows_placeholder_and_scroll_continues`
  (same error once in Task 10, passed on re-run; passed in run A).
- `ReaderScreenTest.rotation_keeps_page_and_rerenders` (never-idle main looper hang in some batches, Tasks 8-9; passed on
  re-run; passed in run A).
- The emulator had a `system_server` crash and reboot during Task 9 runs; a cold AVD restart before the full suite helps.

Owner checkpoints (not machine-verified):

- Real process death: the instrumented test uses a seam (`simulateFreshReaderForTest`, R7) because the instrumentation
  process cannot kill itself. The owner should background the app, kill it (swipe away or force stop), reopen it, and confirm
  that the library and the reader return to the right place and page.
- Dark mode and a visual check of the new overlay and of the library, series and settings screens (Expressive styling,
  covers, read marks, motion).
- Vietnamese strings were written by the implementers and need the owner's review; some overlay labels are long and may not
  fit narrow screens (the toolbar does not scroll, `softWrap = false` clipping, overflow-menu items).
- R25: the reader overlay shows a separate layout-cycle button next to the per-choice ButtonGroup (two layout controls
  visible); the owner confirms or drops one.
- A finished series hides the series primary button; is a re-read affordance wanted?

Minor items deferred during 4a review, by task (from the controller ledger; candidates for a cleanup round):

- Task 1: Compose v1 test-rule deprecations in existing tests; `android-37.1` not checked by `check-env` and `:benchmark` /
  `:codecbench` stay on 37; KSP `schemaLocation` as a raw argument; `kotlinx-coroutines-test` 1.9.0 alignment; in the Task 1
  table above, row 6 is an emulator restart numbered as a run, and the v2-rule note lists only `BenchmarkRunTest` (TwoPage and
  Webtoon tests also use v2).
- Task 2 (classifier): `cover.*` lookup is redundant under the <=1-image rule; NaturalOrder allocates a String per code point
  (ASCII fast path possible); no case-only or emoji classifier tests; ImageFolder size/mtime covers direct images only (cover
  cache key).
- Task 3 (Room): redundant `clearAllTables` on the in-memory DB; a `(seriesUri, ordinal)` index for a later schema version;
  the rescan regression test's progress assertion alone would not catch a REPLACE (its chapter assertions do).
- Task 4 (SAF test tree): `SafTree.children` exception contract is undocumented (SecurityException / IOException /
  IllegalArgumentException); the fixture root lacks `FLAG_SUPPORTS_IS_CHILD` (not pickable in the system picker); directory
  mtimes are static on mutate; the byte-file cache is keyed by `contentHashCode`; weak URI / `openDocument` test coverage;
  Editor `put` over a directory leaves orphans.
- Task 5 (scanner): `pageCount` written by the reader during a scan can be overwritten by a stale snapshot (cache only); the
  slow-lister test does not deterministically reproduce the race; the hard-coded fixture count 12.
- Task 6 (covers): `invalidate` never removes cover-image entries, so a `cover.jpg` change without a chapter change stays stale
  (R18); no archive fallback when the cover image fails to decode; a cover source switch leaves old-hash files; `invalidate`
  KDoc wording.
- Task 7 (navigation): back at the root calls `finish()` (brief-mandated) instead of the system default; the Reader can land
  over Settings if an open completes there; NavStack decode leniency for extra fields; `StartupBenchmark` waits for the
  engine-version text (fixed in the final-review fix wave: it now accepts the Library or First run screen); dark-mode overlay visual check (owner checkpoint above). The Task 7
  `FirstRunTest` recreate race, grant release on cancellation, stale `folderError` and unguarded `removeRoot` were fixed in
  Task 9 (R24).
- Task 8 (position): `pendingRestore` on a failed page never self-clears (settle suppressed until input); a Webtoon settle within
  150 ms of `onStop` misses the flush (written later by the app-scope writer); spurious position record on a Webtoon to paged
  switch at the open page; the probe sees only sharp draws; `ReaderViewModel` growth (extract a position reporter);
  `ProgressUpdate.pageCount` is unused by the recorder; a Webtoon book that fits one viewport is marked read on the first
  settle; a paged start in the last unit records "reached end" at once.
- Task 9 (library UI): `savedPosition` DB logic lives in `MainActivity` (move to a library helper); `NavViewModel.start(saved)`
  with the Reader on top is never exercised (R7; fixed in the final-review fix wave: `NavStackTest` and `NavViewModelRestoreTest`); untested paths: unavailable-root snackbar and
  Pick again, Benchmark overflow entry, `removeRoot` failure, folder-error clearing on picker cancel, image-folder snackbar on
  series rows; a finished series hides the primary button (owner question above); the orphan `CoroutineScope(IO)` close in
  `ReaderViewModel`; the initial scan is deferred when restored with Series or Settings on top (only `LibraryScreen` collects
  series; `SeriesScreen` could call `requestInitialScan`); the `WhileSubscribed` 5 s grace re-runs the summary query for writes
  in the first 5 s; quick taps on two different chapters can push two Readers (fixed in the final-review fix wave: `NavStack`
  ignores a Reader pushed over a Reader).
- Task 10 (overlay): two `AnimatedVisibility` share one `MutableTransitionState` (use `updateTransition`); the expressive
  spatial spring overshoots on enter; insets change mid-slide; narrow screens: the toolbar does not scroll, ButtonGroup
  overflow-menu items lack `reader-layout-<Choice>` tags, `softWrap = false` clipping, long Vietnamese strings; a Refresh glyph
  is used for the layout cycle; `ReaderScreen` grew from 438 to about 608 lines (extract `ReaderOverlay.kt`).

Fixed in the final-review fix wave (commit `fix: final review — ...`):

- First run scanned the tree twice (`addRoot` scan plus the Library launch scan): `ProViewerApp.requestScan` now marks the launch
  scan as done (`ScanRequests`, `ScanRequestsTest`).
- A root that cannot be listed (SD card removed) stayed available: it is now marked unavailable with its rows kept, and flips
  back on the next good scan (`ScannerTest.unlistable_root_is_unavailable_with_rows_kept_until_a_good_scan`).
- Two quick taps on different chapters stacked two Readers (`NavStackTest.a_reader_is_not_pushed_over_a_reader`).
- `StartupBenchmark` guard waited for the engine-version text, which is not composed on a large library; it now accepts the
  Library title, the First run headline or the engine text (compiled only, not run on any device).
  Open item: the title/headline match is English text, so on a Vietnamese-locale phone with a large library only the
  engine-text branch can match (the original failure). Fix before the next device benchmark: test tags on the Library and
  First run screens with `testTagsAsResourceId`, matched with `By.res(...)`, or run the benchmark in the English locale.
- The restored-Reader bundle path had no test (`NavStackTest`, `NavViewModelRestoreTest`).

4b items (spec section 9):

- Continue reading for a finished loose file, orphaned progress or a chapter of an unavailable root needs
  `progress.pageCount` (a v2 Room migration) and the tile availability check.
- Loose-file persisted grants count against the platform cap (128 before Android 11, 512 after) and can evict the tree
  grant: release old non-tree grants beyond a cap.
- Engine SAF image-folder source (F5) so that image-folder chapters open, plus the fuzz record for it.
- Global defaults and per-series reading settings.
- Display controls (brightness / colour, spec 5.6).
- Next / previous chapter (spec 5.9).

## Phase 4b

Commits authorized: yes (owner, 2026-11-24). Branch `phase-4b` from local `master` (`38ca999`). Nothing is pushed or merged.

Test device: emulator `ProViewer_API37` (`emulator-5554`) only. No real-device runs.

### Task 1 — Preflight and baseline (2026-11-24, HEAD `38ca999`)

| Check | Result |
| --- | --- |
| `scripts/check-env.ps1` (platform-tools on PATH) | all OK, exit 0 |
| `emulator -list-avds` | lists `ProViewer_API37` |
| `wsl -l -q` | lists `proviewer` |
| `adb devices` | `emulator-5554` (AVD `ProViewer_API37`) |
| `cargo test --workspace` | 211 passed, 0 failed, 1 ignored (17 test binaries) |
| `./gradlew :app:testDebugUnitTest --rerun-tasks` | 176 tests, 0 failures, 0 errors, 0 skipped |

### Task 3 — Fuzz (2026-11-24)

`scripts/fuzz.ps1 -Target <t> -Seconds 900` inside WSL distro `proviewer`, run one after the other. `external` is the new
target (`core/fuzz/harness.rs` `run_external`); `archive` is rerun because `archive/mod.rs` changed in Task 2. `HEAD` is the
commit holding the fuzzed code. `core/fuzz/artifacts/` holds no files after both runs. A Gradle `assembleDebug` ran
at the same time as the `external` run, so its exec/s is not a clean throughput figure.

| Target | Seconds | HEAD | Executions | Corpus size | Result |
| --- | --- | --- | --- | --- | --- |
| `external` | 900 | `6b3be95` | 1,627,284 | 1300 units (1704 Kb) | finished cleanly |
| `archive` | 900 | `6b3be95` | 1,086,102 | 951 units (4861 Kb) | finished cleanly |

## Phase 4b exit (2026-12-04, branch `phase-4b`, HEAD `af7dc5b` plus the `gen-corpus` fix in this commit)

All runs on the emulator `ProViewer_API37` (`emulator-5554`) only. Nothing was installed on or run on the phone.

### Versions

Unchanged from 4a (Compose BOM 2026.11.01, Room 2.8.5, KSP 2.3.14, AGP 9.5.1, Kotlin 2.4.21; app versionName 0.1.0,
versionCode 1). Room schema is v2 (auto-migration from v1, Task 5).

### Verification

| Step | Command | Result |
| --- | --- | --- |
| Rust | `cargo test --workspace` | 219 passed, 0 failed, 1 ignored (17 test binaries) |
| JVM suite | `./gradlew :app:testDebugUnitTest --rerun-tasks` | 223 tests, 0 failures, 0 errors, 0 skipped (28 classes) |
| Instrumented suite, run 1 | `ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest` (cold AVD) | 178 tests, 171 pass, 7 FAILED (stale corpus cache, see below) |
| Re-run of the two failing classes | `-Pandroid.testInstrumentationRunnerArguments.class=...DisplayFilterTest,...PageRendererTest` | 9/9 pass |
| Instrumented suite, run 2 | same command, after the `gen-corpus` fix | **178 tests, 178 pass, 0 failures** (the first fully green full run recorded in Phase 4) |
| Benchmark screen | `BenchmarkRunTest` (part of run 2) | 3/3 pass, filters on, numbers ignored (spec 6.5) |
| Release build | `./gradlew :app:assembleRelease :app:assembleBenchmark :benchmark:assemble` | BUILD SUCCESSFUL |
| 16 KB alignment | `scripts/check-16kb.ps1 -Apk` on release, benchmark and debug APKs | OK for all three (every `.so` align 0x4000) |
| Release is benchmark-free | `scripts/check-release-clean.ps1 -Apk app-release-unsigned.apk` | OK, no benchmark code |

Run 2 per class (tests, all 0 failures): BenchmarkRunTest 3, BookOpenerTest 8, ChapterNavTest 11, CorpusGeneratorTest 1,
DisplayFilterTest 5, EngineHelloTest 2, NativePixelsTest 7, OverlayTest 4, PageRendererTest 4, ProgressRestoreTest 8,
ReaderScreenTest 15, ReadingSettingsFlowTest 4, TwoPageTest 12, WebtoonTest 17, ZoomTest 8, FrameRecorderTest 2,
CoverStoreTest 8, FirstRunTest 5, ImageFolderTest 3, LibraryDaoTest 19, LibraryFlowTest 13, MigrationTest 1, SafTreeTest 4,
ScannerTest 13, NavViewModelRestoreTest 1.

Run 1 failures: `DisplayFilterTest` (4 of 5) and `PageRendererTest` (3 of 4), all `EngineException$UnsupportedFormat: ...
is neither a folder nor a ZIP` on `display-corpus/*.cbz` and `page-renderer-corpus/*.cbz`. Cause: an earlier full run was
killed by the host (low memory) while the corpus was being generated, so AGP never uninstalled the app and truncated archives
stayed in its cache (`-no-snapshot-load` keeps userdata). `CorpusGenerator.ensure` reuses any existing file once the
directory stamp matches, and `gen-corpus` wrote archives in place. Fix: `write_cbz` now writes `<name>.part` and renames it
into place (test `write_cbz_replaces_a_truncated_file_and_leaves_no_part_file`; it guards against a leftover part file, the
atomicity itself is not simulated). Before a full suite, `adb uninstall com.proviewer.app` also clears any stale cache.

Fuzz: see "Task 3 — Fuzz" above (`external` and `archive`, 900 s each, finished cleanly at `6b3be95`).

### Rotation flakes: root cause found (Task 8)

The `rotate()` helpers in `TwoPageTest` and `WebtoonTest` called `setContent` and checked the orientation in two separate
`onActivity` calls. When the activity recreation landed between them, the helper returned with the new activity holding no
content (diagnosed: empty content `FrameLayout`, no `ComposeView`), and the 60 s viewport wait timed out. With the Task 8
code this failed about 7 times in 10 (base code passed 4/4); after the fix (check and compose in one main-thread call)
`rotations_and_layout_cycles_never_draw_recycled_bitmaps` passed 5/5 alone and every later class and full run was green
for TwoPage. This is the likely cause of the 4a "rotation wait" flakes (`rotations_and_layout_cycles_...`,
`auto_rotation_switches_and_keeps_page`, `manual_layout_wins_over_rotation`, `WebtoonTest.rotation_keeps_anchor_page`).
Still seen during 4b class runs and passed on a re-run: `WebtoonTest.double_tap_zooms_and_rerenders_visible_tiles_only`
("every started tile must land done", twice), `WebtoonTest.probe_failed_page_is_labelled_with_page_number_and_reason`
(PixelCopy, once). One class run was aborted by an emulator `system_server` crash ("INSTRUMENTATION_ABORTED: System has
crashed"); a cold AVD restart fixed it.

### What 4b delivers

- Engine: an external page source over a uniffi `DocumentOpener` callback and `Engine.openEntries` (one fd per image), with
  its own fuzz target; image-folder chapters open through it, with covers.
- Room schema v2: `progress.pageCount` (Continue reading for finished loose files and unavailable roots), loose-file grant
  cap (64), locale-proof `StartupBenchmark` guard.
- Global reading defaults and per-series overrides (layout, direction, fit, split, shift), resolved on open.
- Display: brightness with extra dim below the system minimum, warm filter, invert, grayscale; persisted globally.
- Next / previous chapter: an edge panel at the first / last unit (paged) or the column ends (Webtoon), opened by a second
  page turn, a pull past the edge (48 dp) or the panel button; held keys never leave the chapter; standalone books and loose
  files show no panel. The chapter being left at its end is marked read. The reader route keeps keep-screen-on, immersive
  bars and the brightness across the switch, and its opening frame is dark.

### Open items

- Very large pages (owner question, 2026-12-04): the engine limit is a fixed 100 MP (`Limits::default`) and the decode cache
  256 MB, whatever the device. A 4096x40000 page (164 MP) opens only as a baseline JPEG (DCT 1/2, 2048x20000, about 160 MB);
  progressive JPEG, PNG and WebP pages of that size fail with a page error, and such pages evict each other from the cache.
  Options for a later phase: limits and cache sized from device RAM, or region (strip) decoding.
- Task 8 minor items accepted in review: the panel's polite live region may not announce its first appearance (`paneTitle`
  would); the panel-click tests do not assert stack depth (replacement is covered by `NavStackTest`); a paged drag that starts
  on the second-to-last unit cannot trigger the edge step in the same drag (the next drag does); the opening frame skips the
  dim scrim and uses the baseline dark scheme; the first open from the library is now immersive too.
- Minor items deferred in the Task 2-7 reviews were not kept in a ledger available at this exit; none is recorded here.
- Still open from 4a: Compose v1 test-rule deprecations, `android-37.1` not checked by `check-env`, the 4a minor items list
  above.

### Owner checkpoints (not machine-verified)

- Image folders on the real comics folder (open, covers, Continue reading).
- Brightness below the system minimum (extra dim) on the phone, and how the warm filter looks.
- The edge panels' wording in Vietnamese ("... finished", "Next: ...", "Last chapter" and their translations), and the panel
  over a display cutout.
- A chapter switch at night: no flash, brightness kept.
- Still open from 4a: real process death, dark mode and visuals, R25 layout-cycle button, finished-series primary button.

### Owner hand-off

APKs (built 2026-12-04 from the 4b code):

- Debug: `E:\Code\ProViewer\app\build\outputs\apk\debug\app-debug.apk` (47.9 MB)
- Benchmark: `E:\Code\ProViewer\app\build\outputs\apk\benchmark\app-benchmark.apk` (12.1 MB)
- Release (unsigned, only used for the checks above): `E:\Code\ProViewer\app\build\outputs\apk\release\app-release-unsigned.apk`

The owner installs the APK on the phone. No step of this plan installed anything on, or ran anything on, the phone.

## Phase 4c part 1 exit (2026-12-05, branch `phase-4c`)

Branch `phase-4c` from master `8055aa1`; code HEAD before this record `a0082d4`. All runs on the emulator `ProViewer_API37`
(`emulator-5554`) only. Nothing was installed on or run on the phone.

Commits: `813f0b0` tap-zone table; `773e995` auto-hide and stopper; `b64548b` taps during a programmatic turn; `35fd822` and
`5c8d78f` Room v3 reader controls; `2558710` live presets, menu button, hint (and the Webtoon edge-fling end); `8361b89`
Settings section; `a0082d4` final-review fixes.

### Versions

Unchanged from 4b (Compose BOM 2026.11.01, Room 2.8.5, KSP 2.3.14, AGP 9.5.1, Kotlin 2.4.21; app versionName 0.1.0,
versionCode 1). Room schema is v3 (reader controls: tap zones, menu button, `tapHintShown`; migration sets `tapHintShown = 0`).

### Verification

| Step | Command | Result |
| --- | --- | --- |
| JVM suite | `./gradlew :app:testDebugUnitTest --rerun-tasks` | 230 tests, 0 failures, 0 errors, 0 skipped (29 result files) |
| Instrumented suite | `adb uninstall com.proviewer.app` (package was not installed), then `ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest` | **206 tests, 206 pass, 0 failures, 0 errors, 0 skipped**; no flakes, no re-runs needed |
| Release build | `./gradlew :app:assembleRelease :app:assembleBenchmark` | BUILD SUCCESSFUL |
| 16 KB alignment | `scripts/check-16kb.ps1 -Apk` on release and benchmark APKs | OK for both (every `.so` align 0x4000) |
| Release is benchmark-free | `scripts/check-release-clean.ps1 -Apk app-release-unsigned.apk` | OK, no benchmark code |

The full instrumented suite ran under headless SwiftShader: after a host reboot on 2026-12-05 the AVD crashed in host GL, so
the emulator was started as `emulator -avd ProViewer_API37 -no-snapshot -no-boot-anim -no-window -gpu swiftshader_indirect`
(every run since Task 4). Emulator numbers are never performance results.

Instrumented run per class (tests, all 0 failures): BenchmarkRunTest 3, BookOpenerTest 8, ChapterNavTest 11,
CorpusGeneratorTest 1, DisplayFilterTest 5, EngineHelloTest 2, NativePixelsTest 7, OverlayTest 4, PageRendererTest 4,
ProgressRestoreTest 8, ReaderControlsTest 21 (new), ReaderScreenTest 15, ReadingSettingsFlowTest 4, TwoPageTest 12,
WebtoonTest 17, ZoomTest 8, FrameRecorderTest 2, CoverStoreTest 8, FirstRunTest 5, ImageFolderTest 3, LibraryDaoTest 19,
LibraryFlowTest 13, MigrationTest 2, ReaderControlsStoreTest 6 (new), SafTreeTest 4, ScannerTest 13,
NavViewModelRestoreTest 1.

### What 4c part 1 delivers

- Reader tap zones as a global setting (Default, Kindle, Off; never part of `ReadingSettings` or per-series overrides), live in
  the reader; a menu button (always shown with zones Off); a first-open hint; a Settings section with a zone diagram.
- Auto-hide of the overlay on page turns, a pager drag and a Webtoon one-finger gesture past the touch slop.
- Stopper refinement: a pointer down is a stopper only while a motion the user started is running (Webtoon fling from a drag
  release; paged scroll after a user drag). A stopper's tap does nothing.

### Deviations and rulings

1. Stopper limited to motions the user started (plan refinement of the spec).
2. Taps during a programmatic turn turn again: the pager's `userScrollEnabled` is off while a programmatic turn animates
   (counter). Cost: a swipe started during that ~300 ms is ignored.
3. `quick_double_turn_by_taps_moves_two_units` spaces taps past the double-tap timeout (400 ms; the plan's 150 ms was inside
   it, which is a double-tap zoom).
4. A Webtoon fling pinned at the column edge ends at once, so the next tap is not swallowed.
5. With tap zones Off, a page tap closes an open overlay (final review). Back closes an open overlay first and leaves the
   reader only once the overlay is hidden (owner decision 2026-12-05; one `BackHandler` in `ReaderScreen`, pinned by
   `OverlayTest.system_back_closes_the_overlay_first_then_leaves_the_reader`).
6. The menu button pads by safeDrawing union safeGestures + 16 dp (clear of the back-gesture edge while bars are hidden); full
   opacity while pressed.
7. The hint waits until the stored controls have loaded; it never shows in the in-app benchmark host (`showTapHint = false`).
   It does show once on the first reader open after install or upgrade (the v3 migration sets `tapHintShown = 0`). Note for
   perf captures and the `:benchmark` macrobenchmark module.

### Open items

- The Settings diagram is always paged LTR and repeats labels per cell (UI/UX audit).
- The Settings diagram labels are read by TalkBack (consider marking them decorative).
- A Webtoon double tap that starts with a stopper still zooms.
- The menu button ripple is a 48 dp circle over a 40 dp disc.

### Owner checkpoints (not machine-verified)

- The Default zones feel right on the phone.
- Fling-stop taps in Webtoon no longer open the menu.
- The button's position and opacity over real pages.
- The Vietnamese copy.
- With Off, closing the menu by tapping the page feels right.
- Back closes an open overlay first, then leaves the reader (owner decision 2026-12-05): check it feels right.

### Owner hand-off

APKs (built 2026-12-05 from the 4c part 1 code):

- Debug: `E:\Code\ProViewer\app\build\outputs\apk\debug\app-debug.apk` (47.9 MB)
- Benchmark: `E:\Code\ProViewer\app\build\outputs\apk\benchmark\app-benchmark.apk` (12.2 MB)
- Release (unsigned, only used for the checks above): `E:\Code\ProViewer\app\build\outputs\apk\release\app-release-unsigned.apk`

The owner installs the APK on the phone. Nothing in this phase installed anything on, or ran anything on, the phone.

## Phase 4c UI polish exit

Branch `phase-4c-polish` (from master f31fd90), 2026-12-05. Plan: `docs/superpowers/plans/2026-12-05-phase-4c-ui-polish.md`.

### Findings fixed (UI/UX audit batches 1 and 2)

- A1 The launch theme follows the system dark mode (`Theme.ProViewer`, light and night), so a dark launch no longer flashes white.
- A3 The Display panel is at most half the window high and scrolls (landscape reaches `display-grayscale`).
- A4 The warm-strength slider is disabled while the warm filter is off.
- A5 The duplicate layout-cycle button (`reader-layout`, Refresh icon) is gone; the layout choices are the segmented control only.
- A7 The "Unavailable" label on a series tile keeps full contrast; only the cover and title dim.
- A8 Tap-hint labels sit in a dark chip, readable on any page.
- B3 The read marker is 12 sp and has a spoken description ("3 of 12 chapters read").
- B4 The Series header cover has no alt text (the title is beside it).
- B5 Fit and Split open a menu of every choice (current one checked) instead of cycling; Direction and Shift stay toggles. The toolbar labels are short ("LTR", "Screen", "Split", "Shift"; Vietnamese "Vừa", "Rộng", "Cao", "Tách", "Lệch") so the row fits 360 dp at font scale 1.3 in both languages; Shift shows a check mark when on, Split's current value is the checked item in its menu.
- B6 The page slider announces "Page n of m" and mirrors in RTL.
- B7 The page-error placeholders ("Page n", "Couldn't read this page's size") are localised (English, Vietnamese). Engine failure reasons stay as the engine gives them.
- B10 The Series Continue/Start button ellipsizes on one line.
- B12 The menu button is a 60% black disc with a full-white icon and a thin ring (90% while pressed).

### Gates

| Gate | Result |
|------|--------|
| JVM `:app:testDebugUnitTest --rerun-tasks` | 230/230 |
| Instrumented `:app:connectedDebugAndroidTest`, full run on a clean install (AVD `ProViewer_API37`, headless, SwiftShader) | 222/222 |
| `:app:assembleRelease` | OK (unsigned APK 8,879,800 bytes) |
| `scripts/check-16kb.ps1 -Apk` on the release APK | OK, all native libraries 16 KB aligned |

New tests: `LaunchThemeTest` (2), `OverlayNarrowTest` (4: the toolbar at 360 x 640 dp, font scale 1.3, English and Vietnamese, Single and Two-page), `LibraryFlowTest.series_marker_has_a_spoken_description`, `DisplayFilterTest.warm_strength_disabled_while_warm_off`, and in `ReaderScreenTest`: `slider_announces_page_state`, `slider_single_page_book_state`, `slider_is_mirrored_in_rtl`, `fit_menu_lists_all_modes_and_marks_current`, `menu_closes_when_overlay_hides`, `display_panel_leaves_half_the_window_free`, `page_error_strings_are_localised`.

### Limits

- The Webtoon canvas placeholder text has no semantics; it is covered by the string-resource test and the existing placeholder-draw tests.
- The toolbar fit is measured by button width against the label's intrinsic width under `DeviceConfigurationOverride`; it is not a screenshot.

### Review (whole branch, opus)

One Important finding, fixed: the first toolbar test could not fail (bounds are clipped to the window), and Vietnamese at 360 dp / font 1.3 squeezed the Display button out. Fixed with `OverlayNarrowTest` and the short toolbar labels above. Minor findings deferred: an open Fit/Split popup stays on screen during the overlay's exit animation; the Display panel cap (half of `screenHeightDp`) excludes the navigation-bar inset; a one-page book's slider can still be dragged; Vietnamese spoken strings use "/" ("Đã đọc 3/12 chương", "Trang 3 / 20"); the read marker's visible "3/12" may be read as well as its description (`clearAndSetSemantics`); the Fit/Split buttons do not announce that they open a menu; Back with a menu open is untested (the popup takes Back first and the overlay stays).

### Owner checkpoints (not machine-verified)

- Fling-stop taps in Webtoon no longer open the menu; the Default zones feel right; closing the menu with Off by tapping the page (all from part 1).
- The menu button's new look over real pages.
- The Fit and Split menus on a real phone.
- The short toolbar labels (Fit, Split, Shift) read naturally in Vietnamese on the phone.
- The tap-hint chips and the Display panel over real pages, in portrait and landscape.
