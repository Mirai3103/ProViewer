# Phase 4c part 3: structure polish and "recently read" library

Date: 2026-12-06. Status: approved by the owner in chat (batch 3 design: "uk đồng ý"; batch 4 approach: "A").

## Intent

The owner tried the Phase 4c polish build on the phone and it works well. Two things are left from the UI/UX audit:

- **Batch 3 (structure):** A2 screen transitions, B1 one header style, A6 a visible way to mark chapters, B2 the core version out of user-facing screens.
- **Batch 4 (library):** the owner has about 20 series and the hard part is finding the series they were reading recently, because the grid is always sorted by name. The fix is a "Recently read" order as the default, plus progress on the tiles and on the Continue card (C1 sort part + C2).

## Goals

1. Screen changes have motion that shows where you are going (A2).
2. Settings uses the same top app bar as Series; its title is a heading for TalkBack (B1).
3. Mark read / Mark unread is reachable without long-press (A6).
4. "ProViewer core x.y" is no longer shown on Library or First-run; it lives in a Settings "About" section with the app version (B2).
5. The Library can be sorted by "Recently read" (default) or "Name"; the choice is remembered.
6. Tiles show progress; the Continue card shows the series cover and a progress bar.

## Non-goals

- Search, filters, grid/list switch, grid size (rest of C1): not needed at about 20 series.
- Series reverse order, mark all, jump to chapter (C3).
- Never-picked audit items (B8, B9, B11, C4–C8).
- Any change to the reader's own motion, or to how progress is written.

## Anti-goals

- The Library order must not jump while the user is looking at it because of something they did not do (marking a chapter read from a list must not move a series; see "Sort rules").
- Transitions must not delay opening the reader or add a white/colour flash before the black reader.

## Approaches (batch 4)

- **A. Sort choice, default "Recently read" (picked).** Series with reading progress first, newest first; others after, by name. A "Name" option; remembered. Tiles get a thin progress bar; the Continue card gets a cover and a bar. Matches the owner's pain directly with little new on screen; cost: the grid order changes after reading.
- **B. Name-sorted grid plus a horizontal "Recently read" row.** The grid never moves, but a series shows twice and the screen gets busier for a 20-series library.
- **C. "In progress" filter only.** Simplest, but it does not say which series was read last, which is the actual problem.

Batch 3 had one sensible way each; the design below was approved as proposed.

## Design

### A2 Transitions

- All routes are switched in one `when` in `MainActivity.RouteContent`. Wrap the route switch in an `AnimatedContent` keyed on the top route.
- Library ↔ Series ↔ Settings (and Library → Settings): shared-axis X, i.e. slide plus fade. Forward (push) slides in from the end edge, back (pop) slides in from the start edge, mirrored in RTL. Use the theme's `MotionScheme` (expressive) specs where they fit; duration in the M3 medium range.
- Into and out of Reader and Benchmark: fade only (no slide), so the black reader never shows a sliding light surface. `replaceTop` from Reader to Reader (next chapter) has **no** transition.
- Direction comes from the stack: the builder records whether the last stack change was a push, pop or replace (e.g. by stack depth).
- The existing `SaveableStateProvider` keying and the "forget popped routes" effect must keep working while two routes are composed during a transition.
- Reduced motion: Compose already scales animations by the system animator duration scale (0 = instant). No extra setting.

### B1 Settings header

- Settings becomes a `Scaffold` with a `TopAppBar` (same type and back-arrow button as Series, tag `settings-back` kept). The title gets `semantics { heading() }`. Insets come from the Scaffold instead of the manual `windowInsetsPadding`.

### A6 Mark read without long-press

- Each chapter row gets a trailing ⋮ `IconButton` (48 dp target, content description "More options for <title>", localised). It opens the same Mark read / Mark unread menu. Long-press still opens it. The state (check mark or `page / count`) stays left of the button.

### B2 About section

- Remove the engine-version footer from Library (grid footer item) and First-run.
- Add an "About" section at the end of Settings: "ProViewer <versionName>" and "Core <engineVersion()>", tag `about-core-version` on the core line.
- Tests that used `engine-version` on Library / First-run move to Settings. `StartupBenchmark` drops the `textStartsWith("ProViewer core ")` match (it already matches tags); see "Release smoke" below.

### Sort rules (batch 4)

- `SeriesSummary` gains `lastReadAt: Long?` = `MAX(p.updatedAt)` over the series' chapters' progress rows with `updatedAt > 0`; null when none. No schema change for this (computed in the summary query).
- "Recently read": series with `lastReadAt` first, descending; then the rest in natural title order. Ties by natural title order.
- "Name": the current natural title order.
- Marking read/unread from a list never bumps `updatedAt` (already true: `setRead` writes `updatedAt = 0` for new rows and leaves existing ones), so it never reorders the grid.
- Loose files are not series and are not in the grid (unchanged); they still appear in the Continue card.

### Sort control

- A compact control between the Continue card and the grid: a text button "Sort: Recently read ▾" opening a menu with the two choices (current one checked). Tag `library-sort`; items `library-sort-recent`, `library-sort-name`.
- Stored in `global_settings` as a new column `librarySort` (enum, `@ColumnInfo(defaultValue = "Recent")`). Database version 3 → 4 with an `AutoMigration`; schema JSON exported as usual.

### Tile progress

- A thin `LinearProgressIndicator` (determinate) under the cover of each tile that has progress:
  - a series: `readCount / chapterCount`;
  - a standalone book: `(page + 1) / pageCount` of its one chapter when known, else hidden. This needs the chapter's page and count in the summary (builder adds the columns).
- Hidden when nothing has been read; full when all read (the existing check marker stays). The bar is decorative for TalkBack: the marker's spoken description already carries the state.

### Continue card

- Leading cover (same `CoverImage` path as tiles, from the target's series; a loose file shows no cover), then the existing texts, then a determinate progress bar `(page + 1) / pageCount` when the count is known. The card stays one tap to the exact chapter and page.

## Release smoke

`StartupBenchmark`'s text match was also the only release-build proof that uniffi/JNA survived R8 on the first screen. After B2 the builder must keep an equivalent proof in the release/benchmark build (my call: after startup, the benchmark opens Settings from the overflow and waits for `about-core-version`; this runs after the startup metric is taken). Tags need `testTagsAsResourceId`, which the benchmark build already relies on for `library-title`.

## Constraints

- Docs and code comments in English; strings localised in English and Vietnamese.
- No device benchmarks on the owner's phone; gates run on the headless AVD as before.
- Existing gates: JVM unit tests, instrumented tests on a clean install, release build, 16 KB check.

## Left to the builder

- Exact animation specs and durations within the rules above.
- Query shape for `lastReadAt` and the standalone page columns (subquery vs join), as long as the grid stays one query.
- Test split between JVM (sort order, migration) and instrumented (transitions present, ⋮ menu, About, sort control persists across restart).
