# ProViewer Phase 4: library, persistence and display settings design

Date: 2026-11-23 · Status: **approved by the owner on 2026-11-23**
Parent spec: `docs/superpowers/specs/2026-11-18-proviewer-design.md` (§6 v1 persistence, §8 Phase 4). Previous phases:
`docs/superpowers/specs/2026-11-19-phase-2-reader-mvp-design.md`,
`docs/superpowers/specs/2026-11-22-phase-3-webtoon-two-page-design.md`, record `docs/perf/phase3-reader.md`.
Budgets: `docs/perf/budgets.md`.

## 1. Intent and why

Until now ProViewer is a reader with no memory: every launch starts at a Home screen with one "Open CBZ/ZIP" button,
every book opens at page 1 in auto-detected mode, and process death drops the user back to Home. Phase 4 turns it into
an app someone can live in: the owner points it once at the folder where their comics live, the app shows them as a
library of series and chapters with covers, remembers where each chapter was left off, remembers how each series is
read, and offers night-reading display controls. Opening the app should mean one tap to keep reading.

The folder conventions follow what common reader/server apps (Mihon local source, Komga, Kavita) already use, so
comics the owner downloaded elsewhere usually need no reorganising. The owner accepted the proposed conventions as a
starting point ("tạm thế, sau này điều chỉnh sau"), so the scanner rules are isolated and easy to change later.

Phase 4 is delivered in **two rounds, 4a then 4b**, each with its own plan and owner approval (§9).

## 2. Decisions taken with the owner (2026-11-23)

| # | Decision | Owner's choice |
|---|---|---|
| F1 | What the library is | **Folder-based**: on first launch the user picks the folder holding their comics (SAF `OpenDocumentTree`, persistable read grant); the library is built by scanning it |
| F2 | Folder conventions | **As proposed** (§5.2): folder of chapters = series; CBZ or image folder at the root = standalone book. Adjustable later |
| F3 | Position, settings, display | **As proposed** (§5.4–§5.6): per-chapter position incl. Webtoon offset; global defaults + per-series reading settings; app brightness incl. extra dim, warm filter, invert, grayscale |
| F4 | Visual style | **Material 3 Expressive** (§5.7) |
| F5 | Image-folder chapters over SAF | **Approach A** (§4): a new engine page source fed per-image fds by Kotlin through a uniffi callback |
| F6 | Delivery | **Split into 4a and 4b** (§9) |

Everything marked *(designer's call)* below was proposed by the designer and not contested; the owner may still change it.

## 3. Goals, non-goals, anti-goals

**Goals**
- First-run flow that asks for the comics folder; more folders can be added and removed later.
- Library built from a background scan of the granted folders, shown instantly from a local database on later launches.
- Series grid with covers, a "Continue reading" entry, a chapter list with read state and progress.
- Reading position remembered per chapter (and per loose file opened with "Open file"), restored on reopen and after
  process death.
- Reading settings remembered per series over global defaults.
- Display controls while reading: brightness (incl. below system minimum), warm filter, invert, grayscale.
- Next chapter from the end of a chapter.
- Image-folder chapters readable through SAF.
- Material 3 Expressive look for the library, chapter list, settings and the reader overlay.

**Non-goals**
- Metadata beyond file and folder names: no ComicInfo.xml, no online metadata, no tags, no search, no sorting other than
  natural name order (later, own brainstorm).
- Following files that were moved or renamed outside the app: progress is keyed by document URI (§6.2); a renamed file
  is a new chapter. Accepted for this phase.
- Editing the library from the app (rename, delete, move files). The app only reads.
- Material You dynamic colour, predictive back, tablet/foldable layouts (Phase 5). RAR/7z/PDF/AVIF (Later).
- Sync or backup of progress.

**Anti-goals (failure even if it works)**
- Asking for `MANAGE_EXTERNAL_STORAGE` or any non-SAF storage permission (Play policy; parent spec §9).
- A blank library screen while a scan runs, when the database already has content.
- Blocking the main thread on SAF queries, database I/O or cover rendering.
- Losing a reading position because the app was killed: the last turned page must survive process death.
- Any UI animation running during page turns or Webtoon scrolling, or any measurable regression of the a1–a3/b numbers
  from Phase 3 caused by Phase 4 (display filters included).
- Any benchmark or long job on a real device without the owner starting it from the Benchmark screen. Every device
  command pins `ANDROID_SERIAL=emulator-5554`; nothing targets the owner's phone (serial `3B65BT02H6G00000`).

## 4. Approaches considered

**Image-folder chapters over SAF (F5).** The engine's `FolderSource` (`core/src/archive/folder.rs`) needs real file
paths; a SAF tree grant gives document URIs only.

| | Approach | Trade-offs |
|---|---|---|
| **A (chosen)** | New engine page source: Kotlin enumerates the folder's image documents and passes the list (names, sizes) to the engine; when the engine needs a page it calls back into Kotlin (uniffi callback interface) for a read-only fd of that document | Decode, cache, prefetch, natural sort and input limits stay in the engine exactly as for CBZ; no copy. Cost: uniffi API change (fuzz rerun), a callback crossing JNI per page read |
| B | Copy the folder into a temporary CBZ in the cache on first open | Engine untouched, but slow first open, double storage, cache management |
| C | Resolve real paths and request "All files access" | Least code, but Play rejects it for this app category and it breaks the SAF-only rule. Rejected |

**Other choices with one sensible option** *(designer's call)*:
- **Database: Room** (with KSP). Standard on Android, Flow queries for Compose, migrations. DataStore alone cannot model
  series/chapters/progress.
- **Scanning: `DocumentsContract` child-document queries**, never `DocumentFile` (slow on large trees; parent spec §9).
- **Navigation**: the builder may keep the plain screen state or adopt Navigation Compose; requirements are in §5.8.

## 5. Behaviour

### 5.1 First run and folders

```
┌───────────────────────────────┐
│                               │
│        [app mark]             │
│   Đọc truyện từ thư mục       │   (strings: Vietnamese + English resources, designer's call)
│   của bạn                     │
│                               │
│   [ Chọn thư mục truyện ]     │   ← primary, launches OpenDocumentTree
│     Mở một file lẻ            │   ← secondary, the Phase 2 OpenDocument flow
└───────────────────────────────┘
```

- First launch (no folder in the database) shows this screen. Picking a folder takes a persistable read grant on the
  tree, stores it, starts a scan and shows the library (with the scan indicator).
- Settings → **Folders** lists the granted folders; the user can add another (same picker) or remove one (confirmation
  dialog; removes its series, chapters and progress from the database and releases the grant).
- On every launch the app checks each stored grant against `ContentResolver.persistedUriPermissions`; a folder whose
  grant is gone (user revoked it, SD card removed) is shown as unavailable with a "Pick again" action, and its series
  stay in the database but cannot be opened *(designer's call)*.
- "Open file" (single CBZ via `OpenDocument`, unchanged Phase 2 flow incl. the copy fallback) stays available from the
  library's overflow menu and the first-run screen.

### 5.2 Folder conventions (F2)

```
Comics/                      ← granted root
├── One Piece/               ← series (a folder whose children are chapters)
│   ├── Chapter 001.cbz      ← chapter = CBZ/ZIP file
│   └── Chapter 002/         ← chapter = folder that directly contains images
│       └── 01.jpg …
├── Berserk/
│   └── Vol 01.cbz
└── Oneshot.cbz              ← CBZ at the root = standalone book
```

Rules, applied to each granted root *(designer's call; isolated in one pure, unit-tested classifier so they can change)*:
- A **series** is a folder whose direct children include at least one chapter candidate (a `.cbz`/`.zip` file, or a
  sub-folder that contains page images) **and** that directly holds **at most one** page image itself (a Mihon-style
  `cover.jpg`). Its chapters are those direct children. Series title = folder name. A direct image named
  `cover.*` (else the single direct image) is used as the series cover instead of rendering page 1.
- A **chapter** is a `.cbz`/`.zip` file, or a folder that directly contains page images and is not a series by the rule
  above (i.e. it has two or more direct images). Example: `Chapter 5/{01.jpg … 20.jpg, extra/a.jpg}` is one chapter.
- An image-folder chapter's pages are **all page images in it and its sub-folders up to the engine's depth (4 levels),
  named by relative path and natural-sorted**, exactly as `FolderSource` would read the same folder by path. The
  scanner (Kotlin) collects them; the engine source (§6.1) receives relative names.
- Page image = the same extension list as the engine's `is_page_name`.
- A chapter whose parent is the granted root (CBZ at the root, or an image folder at the root) is a **standalone
  book**: shown in the grid like a series with exactly one chapter, opening straight into the reader.
- Folders that are neither are walked into, up to **4 levels below the root** (matching the engine's folder depth);
  a series found deeper still shows as one series (its folder name; the path above it is not shown). Hidden entries
  (name starting with `.`) and `__MACOSX` are skipped.
- A folder that is a chapter is not classified further (its sub-folders belong to that chapter, see above).
- Chapter order and series order: natural sort of names (same rules as the engine's `natsort`), case-insensitive.

### 5.3 Library and series screens

```
┌ Thư viện ─────────────── ⟳ ⋮ ┐     ┌ ← One Piece ───────────────┐
│ ▶ Đọc tiếp                   │     │ [cover]  One Piece          │
│   One Piece · Chapter 002    │     │          45 chương · 12 đọc │
│   trang 14 / 20              │     │ [ Đọc tiếp: Chapter 002 ]   │
│ ┌────┐ ┌────┐ ┌────┐         │     ├─────────────────────────────┤
│ │    │ │    │ │    │         │     │ Chapter 001           ✓     │
│ │    │ │    │ │    │         │     │ Chapter 002     14 / 20     │
│ └────┘ └────┘ └────┘         │     │ Chapter 003                 │
│ One Pi… Berserk Oneshot      │     └─────────────────────────────┘
└──────────────────────────────┘
```

- **Library**: large flexible top app bar (collapses on scroll), a **Continue reading** card, then a grid of series and
  standalone books (`LazyVerticalGrid`, adaptive column count, stable keys = series id). Each tile: cover at a fixed
  2:3 aspect ratio, title (max 2 lines, ellipsis), and a small read-state marker (unread count or "done").
  Overflow menu: Open file, Settings. ⟳ rescans.
- **Continue reading**: rule in §5.4. Hidden when there is nothing to continue. One tap opens the reader at the saved
  position.
- **Series screen**: header with cover, title, chapter count and read count, a primary "Continue / Start" button
  (same rule as above, restricted to the series), then the chapter list in natural order with per-row state:
  unread, in progress (`page / count`), read (✓). Long-press a chapter: mark read / mark unread *(designer's call)*.
- **Covers**: page 1 of the series' first chapter, rendered through the engine at the tile's pixel size (fit,
  linear-light, as for pages) and stored as a file in `cacheDir/covers/` keyed by chapter id + file size + modified
  time. Cover rendering runs at low priority behind reading (never competes with the reader's prefetch) and only for
  tiles that are on screen or near it. A missing cover shows a placeholder with the title's first letter.
- **Empty and error states**: no series found in a folder → message explaining the expected layout (§5.2) with a
  "Pick another folder" action; a chapter that fails to open → the Phase 2 error text plus "Back to library".
- Back from the reader returns to the screen it was opened from with its scroll position intact.

### 5.4 Reading position

- Saved per chapter (and per loose "Open file" book, keyed by its URI): **book page**, and in Webtoon mode also the
  **offset within that page as a fraction of the page's laid-out height** (rotation-independent), plus
  the read flag and `updatedAt`.
- **When**: on every settled page/unit change and, in Webtoon, when a scroll/fling settles (debounced, e.g. ≥ 500 ms
  of stillness *(builder's value)*), and on `onStop`. Writes are off the main thread and coalesced.
- **Read flag** *(designer's call)*: a chapter gets a sticky **read** flag when its last page has been shown (last unit
  settled, or the bottom of the last Webtoon page reached). The flag is stored separately from the position and is
  only cleared by "mark unread". Reopening a read chapter whose position is at its last page starts at page 1;
  re-reading then saves positions as usual while the flag (✓, read counts) stays. "Mark unread" clears the flag and
  resets the position to page 1; "mark read" sets the flag and leaves the position.
- **Continue reading** uses the position, not the flag: the chapter with the most recent position update is shown at
  its page unless that page is its last page, in which case the next chapter of its series is shown (or nothing).
- **Restore**: opening a chapter with saved progress goes straight to the saved page (no flash of page 1); Webtoon
  restores the page plus fraction once the layout of that page is known. If the chapter's page count shrank, the page is
  clamped.
- **Process death**: the reader restores itself. If the activity is recreated with the reader as its saved screen and
  the ViewModel is fresh, the app reopens the last chapter from the database at its saved position (replacing today's
  fall-back to Home in `MainActivity`). A fresh launch (no saved instance state) shows the library.

### 5.5 Reading settings

- **Global defaults** (Settings screen): layout choice (Auto as in Phase 3 / Single / Two-page / Webtoon), direction
  (LTR / RTL), fit mode, split (Auto / On / Off).
- **Per series, field-by-field overrides** *(designer's call)*: when the user changes layout, direction, fit or split in
  the reader overlay, only that field is stored for the chapter's series (other fields stay unset and keep following
  the global default, so a later global change still reaches them). Applies to all chapters of the series; standalone
  books and loose files get their own entry. The overlay shows a small "Reset to defaults" action that clears all of
  the series' overrides.
- Auto detection (Phase 3 §5.1) still runs when the effective layout choice is Auto. Two-page Shift is per series too.

### 5.6 Display controls

One global set *(designer's call: not per series)*, adjusted from a "Display" panel in the reader overlay, applied
while reading only (library and settings use the system brightness and normal colours):
- **Brightness**: an app-level slider. The upper part of the range drives the window's `screenBrightness`
  (system minimum to maximum); the lowest part goes below the system minimum by drawing a black scrim of increasing
  opacity over the page (cap ~80 % *(builder's value)*). A "Follow system" toggle restores the system brightness.
- **Warm filter**: off/on plus strength, reduces blue (colour matrix or multiply tint).
- **Invert** and **Grayscale**: on/off toggles (colour matrix).
- Filters must be applied in a way that does not add per-frame work proportional to the page count: a single colour
  filter / render effect on the page layer, not per tile re-rendering. The pixel path in Rust is not changed by filters.
- The overlay's scrim and controls stay legible on any page (white page, black page).

### 5.7 Material 3 Expressive (F4)

- `MaterialExpressiveTheme` with the expressive motion scheme; static colour scheme (light and dark, following the
  system theme); dynamic colour stays in Phase 5.
- Library/series: large flexible top app bar, expressive card shapes on tiles with press feedback,
  `LoadingIndicator` for the scan state (non-blocking, in the app bar area), expressive buttons.
- Reader overlay: floating toolbar for primary actions (back, layout, display, settings), `ButtonGroup` for layout and
  direction choices, the expressive slider for the page and brightness sliders.
- **Constraint**: expressive motion is used only in library, series, settings and when the overlay opens/closes. No
  UI animation runs while pages turn or the Webtoon column scrolls, and the overlay is not composed while hidden.
- **Compose BOM bump to the latest stable BOM** in 4a (owner, 2026-11-23: "nâng sang latest"; at least `2026.11.01` / `material3` 1.5.0, the builder checks for a newer one and records the version): the current `2026.09.00` (`material3` 1.4.0) has
  `MaterialExpressiveTheme` but not `ButtonGroup` or `FloatingToolbar`. Expressive APIs still marked
  `@ExperimentalMaterial3ExpressiveApi` are allowed with opt-in. The bump must leave the Phase 3 suites green.
- Accessibility basics: touch targets ≥ 48 dp, content descriptions on icon-only buttons, cover images described by
  title, read state not shown by colour alone, text respects the system font scale.

### 5.8 Navigation and back

Screens: First run, Library, Series, Reader, Settings (incl. Folders), Benchmark (benchmark build only). Requirements:
back from Reader → the screen it came from; back from Series → Library; back from Library exits; list/grid scroll
positions survive going into the reader and back and survive rotation; `ACTION_VIEW` intents still open the reader
directly (as a loose file).

### 5.9 Next chapter (4b)

- At the last unit of a chapter (paged modes), a "next" gesture (swipe, tap zone, volume key) shows an end-of-chapter
  panel: "Chapter X finished · Next: Chapter Y" with an explicit button; a second "next" gesture also opens it
  *(designer's call: two steps so a mis-swipe does not leave the chapter)*. In Webtoon, the panel sits below the last
  page; scrolling into it and continuing opens the next chapter. The symmetric panel at the start allows going to the
  previous chapter.
- The last chapter of a series shows "Last chapter" and no next action. Standalone books and loose files show no panel.
- Opening the next chapter keeps the series settings and starts at its saved position (or page 1).

## 6. Design

### 6.1 Engine (Rust) — 4b

- New page source alongside ZIP and `FolderSource`: built from a list of entries (`name`, `size` from SAF metadata)
  plus a uniffi **callback interface** that returns a read-only fd for entry *i*. Entries go through the same filters,
  natural sort and limits as `FolderSource` (entry count, per-entry and total size, page-name rules). Reads use the fd
  like `open_fd` does today; the engine owns and closes each fd it receives.
- A callback failure (document deleted, grant revoked) surfaces as a normal per-page error (`detail` reason), not a
  panic or a book-level failure.
- `prefetch` and decode run off the main thread already; the callback is invoked from engine worker threads, so the
  Kotlin implementation must be thread-safe and must not touch the main thread.
- Any change under `core/src/archive/**` or `engine.rs` triggers the 900 s fuzz rerun (as in Phase 3); a fuzz target
  that feeds the new source from an in-memory entry list is added *(designer's call)*.

### 6.2 Data model (Room)

Entities *(field names left to the builder)*:
- **Root**: tree URI, display name, availability.
- **Series**: root, document URI of the folder (or of the chapter for a standalone book), title, sort key, standalone
  flag, cover chapter.
- **Chapter**: series, document URI, title, sort key, kind (CBZ / image folder), size, last modified, page count once
  known.
- **Progress**: keyed by document URI (so loose files share the table) — page, Webtoon fraction, read flag (sticky, §5.4), updatedAt.
- **ReadingSettings**: keyed by series (or loose-file URI) — nullable overrides for layout choice, direction, fit, split, shift (null = follow the global default).
- Global defaults and display settings: Room or DataStore, builder's call.

Identity is the SAF document URI. A rescan matches chapters by URI; a chapter whose size or modified time changed keeps
its progress (clamped on open) and gets its cover re-rendered. A chapter that disappeared is deleted with its progress
*(designer's call)*.

### 6.3 Scanner

- Runs on `Dispatchers.IO`, one root at a time, using `DocumentsContract.buildChildDocumentsUriUsingTree` queries with
  only the needed columns (document id, display name, MIME type, size, last modified).
- Starts on launch (after the library has rendered from the database) and on ⟳; a running scan is not restarted, a
  second request is coalesced. Results are written to the database in batches so the grid fills in progressively; the
  first scan of a large folder must show series as they are found, not only at the end.
- The classifier (§5.2) is pure Kotlin over an in-memory tree model, unit-tested without Android.
- Directory modified times are not relied on to skip work (unreliable across providers); the listing is metadata only
  and cheap. The expensive parts — covers and page counts — are only redone for new or changed chapters.
- Opening a chapter from the library uses the existing `BookOpener` fd path with the child document URI (the tree grant
  covers it; the per-file persistable grant in `BookOpener` is skipped for tree children). Image-folder chapters go
  through §6.1 (4b); in 4a they are listed but open with a clear "Image folders arrive in the next update" message.

### 6.4 Reader integration

- `ReaderViewModel.attach` takes a start position and the effective reading settings instead of the hard-coded page 0,
  LTR, `FitMode.Screen`, Auto. Mode detection keeps working when the effective choice is Auto.
- Position writes hook into the existing settle points (`onUnitSettled`, Webtoon settle) rather than every frame.
- The Webtoon viewport gets a "scroll to page + fraction" entry used on restore (the existing anchor mechanism keeps
  it stable while estimated heights are corrected).
- Display filters apply to the reader's page container (paged and Webtoon) as one layer-level effect; the overlay is
  drawn above it, unfiltered.

### 6.5 Benchmark screen

No new scenario. The benchmark build's library must not interfere with the Benchmark screen's corpus (the Benchmark
screen keeps opening its own files). The a1–a3/b scenarios are run on the emulator once at the end of 4b with the
display filters **on** to show the scenarios still complete (numbers ignored); the owner may run them on the phone.

## 7. Verification

Same model as Phases 2–3: functional on host and emulator; the real-device run is an owner checkpoint; a budget miss
found there is fixed in a later round.

**4a**
- JVM: classifier rules (every case in §5.2 incl. depth limit, mixed folder, hidden entries, standalone at root);
  Continue-reading selection; progress save/restore mapping incl. Webtoon fraction and clamping; rescan diff (added,
  removed, changed chapters keep or drop progress as specified).
- Room: DAO tests (in-memory DB) incl. a migration test scaffold for future versions.
- Instrumented (emulator): a test `DocumentsProvider` in the androidTest APK (or another scanner input that does not
  depend on the system picker) serves a fixture tree built from the corpus; library shows the expected series and
  chapters; open a chapter, turn to page n, kill the process (`am kill` after backgrounding), relaunch → reader at page
  n; Webtoon restore lands on the same page and roughly the same offset; back stack and scroll positions as in §5.8.
- The Phase 3 instrumented suites (`WebtoonTest`, `ReaderScreenTest`, `TwoPageTest`) run green first, since the
  Phase 3 review fixes were only JVM-tested (start of 4a).

**4b**
- Rust: tests for the new source (ordering, limits, callback error per page); fuzz 900 s on changed targets.
- Instrumented: an image-folder chapter from the fixture provider reads like its CBZ twin (same pixels for page 1);
  per-series settings persist across chapters and relaunch; next/previous chapter panel flow in paged and Webtoon;
  display filters toggle without breaking page rendering; Benchmark scenarios complete with filters on.
- Release APK: no benchmark code; 16 KB alignment passes.
- Owner hand-off per round: APK path; the owner points it at their real comics folder on the phone. No plan step
  installs onto or runs anything on the phone.

## 8. Documents to update

- Parent spec §6 v1 formats: image folders delivered via SAF (4b); §8 Phase 4 row: completion criteria per round.
- New record `docs/perf/phase4-library.md`: exit status per round, fuzz record (4b), scan time of the fixture tree on
  the emulator (information only), the Compose BOM bump.

## 9. Rounds

| Round | Content | Exit |
|---|---|---|
| **4a** | Phase 3 instrumented suites first; Room; first run + folders; scanner + classifier; library and series screens with covers and Continue reading; position save/restore incl. process death; Expressive theme on new screens and the reader overlay restyle; loose files keep working; image-folder chapters listed but not openable | Quit/reopen and process death return to the right page; library usable on the fixture tree |
| **4b** | Engine SAF image-folder source (F5); global defaults + per-series settings; display controls; next/previous chapter | Image-folder chapter reads; settings and display persist; filters cause no scenario failure |

## 10. Constraints carried over

SAF only; minSdk 29, arm64-v8a (+ x86_64 for the emulator); 16 KB-aligned native libraries; `panic = "unwind"` in
release; input limits before allocation; specs and plans in English; environment setup stays out of the plan (Room and
KSP are Gradle dependencies, not tools); commit only when the owner asks; branch `phase-4` from `origin/master`
(`5eed827`).

## 11. Left to the builder

Room schema and field names; DataStore vs Room for global settings; navigation library or plain state; cover size and
cache eviction; scanner batch size; position-write debounce; brightness curve and scrim cap; warm filter formula;
how filters are applied (colour filter vs `RenderEffect`) as long as §5.6's constraint holds; the fixture provider's
shape; string resources; whether 4b's fuzz target reuses an existing harness.
