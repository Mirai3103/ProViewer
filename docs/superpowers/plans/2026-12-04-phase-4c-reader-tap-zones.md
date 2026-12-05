# ProViewer Phase 4c Part 1 — Reader Tap Zones, Auto-hide and Menu Button Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Reading gestures never show the reader overlay. Tap zones become a global preset (Default / Kindle / Off), the overlay hides on page turns and drags, a touch that stops a user fling is not a tap, and an optional floating menu button opens the overlay.

**Architecture:**
- One pure table, `tapZoneLayout`, describes the zones in unit fractions. The hit test (`tapZoneAction`), the first-open hint and the Settings diagram all read it.
- A tiny `TapGate` remembers whether the last pointer down stopped a user-started motion.
- The new settings live in the existing `global_settings` row (Room v3, auto-migration). A `ReaderControlsStore` patterned on `DisplayStore` serves them through a `LocalReaderControls` composition local.

**Tech Stack:** Kotlin 2.4.21, AGP 9.5.1, Compose BOM 2026.11.01 (`material3` Expressive), Room 2.8.5 + KSP 2.3.14, telephoto 0.19.0, JUnit 4, kotlinx-coroutines-test.

**Spec:** `docs/superpowers/specs/2026-12-04-reader-tap-zones-design.md` (owner approved 2026-12-04). One refinement is recorded under Global Constraints ("stopper"): the spec's "scroll animation / pager settle" is narrowed to motions the user started, so fast tapping still turns pages.

## Global Constraints

- **No real-device runs.** Every `adb` and `gradlew connected*` command sets `ANDROID_SERIAL=emulator-5554` (AVD `ProViewer_API37`). Never target serial `3B65BT02H6G00000`. Emulator numbers are never performance results.
- Gradle needs adb on PATH for the `buildCore` preflight: in bash, prefix commands with `PATH="/e/AppDataLinks/Android/Sdk/platform-tools:$PATH"`. In PowerShell, prepend `E:\AppDataLinks\Android\Sdk\platform-tools` to `$env:Path`.
- **Preflight, not setup:** `scripts/check-env.ps1` passes and `emulator -list-avds` lists `ProViewer_API37`. If either fails, stop and report; install nothing.
- **Commit only when the owner asks.** Task 1 asks once whether commits are authorized; every commit step runs only if they are. Work happens on branch `phase-4c`, created from local `master` (`8055aa1`).
- **Stopper (refinement of spec "A stopping touch is not a tap"):** a pointer down is a stopper only while a motion **the user started** is running:
  - Webtoon: a fling started by `startFling` from a drag release.
  - Paged: the pager is scrolling after a user drag (`userScroll` true and `pagerState.isScrollInProgress`).
  - A programmatic turn animation (from a tap, a volume key, the slider or automation) is never a stopper, so tapping twice quickly still turns two pages.
  - A stopper's tap does nothing. The motion itself still stops, as today.
- **Auto-hide sources (exactly these):** `next()`, `previous()`, a pager `DragInteraction.Start`, and a Webtoon one-finger gesture crossing the touch slop (`dragging` becomes true). The slider (`goTo`), the layout / direction / fit / split / shift controls, the display panel and pinch zoom do **not** hide the overlay.
- Tap zones are global only. They are never part of `ReadingSettings` or the per-series overrides.
- No UI animation runs while pages turn or the Webtoon column scrolls. The hint and the menu button appear and disappear without animation. The overlay's existing enter/exit animation is unchanged.
- The menu button and the hint are drawn outside the display colour filter. The button sits above the dim scrim and the edge panel and under the overlay, like the edge panel.
- Keep every existing test tag. New tags: `reader-menu-button`, `tap-zone-hint`, `tap-zone-diagram`, `settings-menu-button`, and the DefaultChoice tags `default-tapzones-Default|Kindle|Off`.
- Strings: every new user-visible text gets an English string in `res/values/strings.xml` and the Vietnamese one in `res/values-vi/strings.xml`. The exact copy is in Task 5.
- Docs and plans are in **English**. Run scripts as `powershell -NoProfile -ExecutionPolicy Bypass -File <script>`.
- During tasks run only the affected test classes. The full instrumented suite runs once, in Task 6, after `adb uninstall com.proviewer.app`.

## Review Focus

1. **Fast tapping through pages.** Two taps on the next zone 150 ms apart turn two units: the second tap lands while the first turn animates and must not be swallowed as a stopper. Pinned by Task 2 `quick_double_turn_by_taps_moves_two_units`.
2. **The hint must not break pixel tests.** Many instrumented classes clear the database, so `tapHintShown` is false on every reader open and a hint would cover the pages that PixelCopy and render tests read. The test runner disables the hint by default (Task 4). Pinned by Task 4 `hint_shows_once_then_never_again`, and by the full-suite run in Task 6.
3. **Off with no menu button stored.** `tapZones = Off` and `menuButton = false` in the row still shows the button, and the Settings switch shows on and disabled. Pinned by Task 4 `off_forces_menu_button` and Task 5 `off_shows_menu_switch_on_and_disabled`.
4. **A centre tap while the overlay is shown hides it, even mid-fling.** The overlay can always be closed: a stopper never toggles, and the next plain tap does. Pinned by Task 2 `tap_that_stops_a_fling_does_nothing_then_next_tap_toggles`.
5. **The end-of-chapter edge panel and the menu button.** The End panel sits at the bottom centre, so the button moves to the top end corner while it is shown, and both stay tappable. Pinned by Task 4 `menu_button_moves_above_end_panel`.

---

## File map

New (package `com.proviewer.app` unless noted):
- `reader/TapZones.kt`: `TapZones`, `TapZone`, `tapZoneLayout`, `tapZoneAction`, `TapGate` (all pure).
- `reader/ReaderControls.kt`: `ReaderControls`, `ReaderControlsStore`, `LocalReaderControls`, `ReaderControlsHandle`.
- `reader/TapZoneDiagram.kt`: `TapZoneDiagram` (shared drawing), `TapZoneHint`, `ReaderMenuButton`.
- `test/.../reader/TapZonesTest.kt`.
- `androidTest/.../ReaderControlsTest.kt`.
- `androidTest/.../ProViewerTestRunner.kt`.

Modified:
- `reader/ReaderLogic.kt`: `tapAction` and `verticalTapAction` are removed; `TapAction`, `keyAction` and `WEBTOON_PAGE_SCROLL` stay.
- `reader/ReaderViewModel.kt`, `reader/ReaderScreen.kt`, `reader/webtoon/WebtoonViewport.kt`.
- `library/db/Entities.kt`, `library/db/LibraryDb.kt`, `app/schemas/.../3.json` (generated).
- `ProViewerApp.kt`, `MainActivity.kt`, `library/SettingsScreen.kt`.
- `res/values/strings.xml`, `res/values-vi/strings.xml`.
- `app/build.gradle.kts`: the test runner.
- `test/.../reader/ReaderLogicTest.kt`, `androidTest/.../library/MigrationTest.kt`.
- `docs/perf/phase4-library.md`.

---

### Task 1: Branch, preflight and the tap-zone table

**Files:**
- Create: `app/src/main/kotlin/com/proviewer/app/reader/TapZones.kt`
- Modify: `app/src/main/kotlin/com/proviewer/app/reader/ReaderLogic.kt` (remove `tapAction` and `verticalTapAction`, lines 95–122)
- Modify: `app/src/main/kotlin/com/proviewer/app/reader/ReaderScreen.kt:236-248`, `app/src/main/kotlin/com/proviewer/app/reader/webtoon/WebtoonViewport.kt:707-716`
- Test: `app/src/test/kotlin/com/proviewer/app/reader/TapZonesTest.kt`; `ReaderLogicTest.kt` loses its `tapAction` / `verticalTapAction` sections

**Interfaces:**
- Produces:
  - `enum class TapZones { Default, Kindle, Off }`
  - `data class TapZone(val left: Float, val top: Float, val right: Float, val bottom: Float, val action: TapAction)`. Fractions are in [0, 1], and the rectangle is half-open: `left <= fx < right`, `top <= fy < bottom` (a fraction of exactly 1 counts as inside the last zone).
  - `fun tapZoneLayout(zones: TapZones, direction: Direction, webtoon: Boolean): List<TapZone>`. The zones do not overlap. Default and Kindle cover the whole unit square; Off returns an empty list.
  - `fun tapZoneAction(x: Float, y: Float, width: Float, height: Float, zones: TapZones, direction: Direction, webtoon: Boolean): TapAction?`. It returns the action of the zone that contains `(x / width, y / height)`. It returns null for Off and for a non-positive size.

- [ ] **Step 1: Preflight and branch.** Run `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/check-env.ps1` (with adb on PATH) and `emulator -list-avds`. Expected: `OK` and `ProViewer_API37`. Then run `git switch -c phase-4c master`. Ask the owner once whether commits are authorized for this round and record the answer.

- [ ] **Step 2: Write the failing tests** in `TapZonesTest`. The zone table, with "L" = the left third, "C" = the centre column, "R" = the right third, and rows top / middle / bottom; `Prev`/`Next` are for LTR and swap for RTL in the left and right columns only:

| Preset, mode | Left third | Centre column (top / middle / bottom) | Right third |
| --- | --- | --- | --- |
| Default, paged | Prev | Prev / **Menu** / Next | Next |
| Kindle, paged | Prev | Next / **Menu** / Next | Next |
| Default and Kindle, Webtoon (direction ignored) | top band Prev; middle band Next | middle band centre **Menu** | bottom band Next |

  Tests:
  - `default_paged_ltr_matches_table`: probe the centre of each of the 9 cells (`x = (c + 0.5) * w / 3`, likewise `y`). Expected, row by row: `Previous, Previous, Next` / `Previous, ToggleOverlay, Next` / `Previous, Next, Next`.
  - `default_paged_rtl_swaps_side_columns_only`: the same probes give `Next, Previous, Previous` / `Next, ToggleOverlay, Previous` / `Next, Next, Previous`.
  - `kindle_paged_ltr_and_rtl`: LTR rows are `Previous, Next, Next` / `Previous, ToggleOverlay, Next` / `Previous, Next, Next`. RTL mirrors the side columns: `Next, Next, Previous` / `Next, ToggleOverlay, Previous` / `Next, Next, Previous`.
  - `webtoon_default_and_kindle_match`: for both presets and both directions, the rows are `Previous ×3` / `Next, ToggleOverlay, Next` / `Next ×3`.
  - `off_is_null_everywhere`: 9 probes × paged/webtoon × directions give null, and `tapZoneLayout(Off, …)` is empty.
  - `boundaries_are_half_open`: for width = height = 300, Default paged LTR: `x = 99.9, y = 150` → Previous; `x = 100, y = 150` → ToggleOverlay; `x = 200, y = 150` → Next; `x = 300, y = 300` → Next; `x = 150, y = 100` → ToggleOverlay; `x = 150, y = 99.9` → Previous.
  - `non_positive_size_is_null`: width 0 → null.
  - `layouts_tile_the_unit_square`: for every preset other than Off and every mode and direction, the zone areas sum to 1 ± 1e-5 and no two rectangles overlap.

- [ ] **Step 3: Run.** `./gradlew :app:testDebugUnitTest --tests '*TapZonesTest*'`. Expected: FAIL (unresolved `tapZoneLayout`).

- [ ] **Step 4: Implement** `TapZones.kt` (layout and hit test only; `TapGate` comes in Task 2). Remove `tapAction` and `verticalTapAction` and their `ReaderLogicTest` sections. Switch the two call sites to `tapZoneAction(..., TapZones.Default, ...)`:
  - Paged: use the slot's full `IntSize` and `webtoon = false`.
  - Webtoon: use `size.width`/`size.height`, `webtoon = true`, `Direction.Ltr`.
  - A `null` result does nothing.

- [ ] **Step 5: Run.** The JVM suite `./gradlew :app:testDebugUnitTest` passes. The instrumented classes `OverlayTest` and `ReaderScreenTest` pass, because a centre tap still toggles and side taps still turn pages.

- [ ] **Step 6: Commit** (if authorized), including the spec and this plan: `git add docs/superpowers app/src && git commit -m "feat(reader): tap-zone presets table"`.

### Task 2: Auto-hide and the stopper gate

**Files:**
- Modify: `reader/TapZones.kt` (add `TapGate`), `reader/ReaderViewModel.kt` (`hideOverlay`, `next`, `previous`), `reader/ReaderScreen.kt` (pager drag collector, down observer, `onUnitTap`), `reader/webtoon/WebtoonViewport.kt` (gesture loop, `startFling`, tap handler)
- Test: `TapZonesTest.kt` (gate); create `androidTest/.../ReaderControlsTest.kt`

**Interfaces:**
- Consumes: `tapZoneAction` (Task 1).
- Produces:
  - `class TapGate { fun onDown(userMotion: Boolean); fun admit(): Boolean }`. `admit()` is false exactly when the latest `onDown` had `userMotion = true`. It is main-thread only.
  - `ReaderViewModel.hideOverlay()`: sets `overlayVisible = false`, and is a no-op when the overlay is already hidden or there is no state.

- [ ] **Step 1: Write the failing JVM test** `tap_gate_blocks_only_the_stopping_touch`: `onDown(true)` → `admit()` false; then `onDown(false)` → true; a fresh gate → true.

- [ ] **Step 2: Write the failing instrumented tests** in `ReaderControlsTest`. Set up like `OverlayTest`: loose `mixed-small.cbz` via `TestCbzProvider`, `clearAllTables()`, `grabVm`, `awaitAttached`. Taps use `performTouchInput { click(...) }` at cell centres on `reader-page-<unit>` or `webtoon-viewport`.
  - `next_tap_and_volume_key_hide_overlay`:
    1. Show the overlay (centre tap). Tap the right-third middle. Expect `overlayVisible == false` and `unit == 1`.
    2. Show it again. Call `scenario.onActivity { it.onKeyDown(KEYCODE_VOLUME_DOWN, KeyEvent(ACTION_DOWN, KEYCODE_VOLUME_DOWN)) }`. Expect `overlayVisible == false`.
  - `pager_drag_hides_overlay`: show the overlay, then `swipeLeft()` on the page. Expect `overlayVisible == false`.
  - `slider_and_layout_controls_keep_overlay`:
    1. Show the overlay and move `reader-slider` with `performSemanticsAction(SetProgress) { it(5f) }`. Expect page 5 and the overlay still shown.
    2. Click `reader-layout-Single`. Expect the overlay still shown.
  - `quick_double_turn_by_taps_moves_two_units`: two right-third taps with `advanceEventTime(150)` between them. Expect `vm.state.unit == 2` after idle.
  - `tap_that_stops_a_fling_does_nothing_then_next_tap_toggles`:
    1. Switch to Webtoon (`vm.setLayoutChoice(LayoutChoice.Webtoon)` on main). Fling with `swipeUp(durationMillis = 80)`.
    2. Within 100 ms, centre-tap: expect `overlayVisible == false` and the page unchanged by the tap. This checks that `topPage` stays where the stopped fling left it, read after idle.
    3. Centre-tap again: expect `overlayVisible == true`.
  - `webtoon_drag_hides_overlay`: in Webtoon, show the overlay, then a slow `swipeUp(durationMillis = 600)`. Expect `overlayVisible == false`.

- [ ] **Step 3: Run.** The JVM test fails. `ReaderControlsTest` (class run) fails on the hide and stopper tests.

- [ ] **Step 4: Implement.**
  - VM: `next()` and `previous()` call `hideOverlay()` first. `goTo` does not.
  - Paged: the existing `DragInteraction.Start` collector also calls `vm.hideOverlay()`.
    - A `TapGate` is remembered in `ReaderScreen`, with a `pointerInput` on the pager's container. That handler is `awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial) }`, which observes without consuming, and calls `gate.onDown(userScroll.get() && pagerState.isScrollInProgress)`.
    - `onUnitTap` (zoomable `onClick` and the fallback `detectTapGestures`) returns early when `!gate.admit()`.
  - Webtoon: a remembered `flingRunning` flag is set by `startFling` and cleared when its job completes or is cancelled. A `TapGate` is remembered in the viewport.
    - At `awaitFirstDown`, call `gate.onDown(flingRunning)` **before** `cancelAnim()`.
    - When `dragging` first becomes true, call `vm.hideOverlay()`.
    - The tap handler returns early when `!gate.admit()`.
    - `animateScrollTo`, page commands and `toggleZoom` never set `flingRunning`.

- [ ] **Step 5: Run.** The JVM suite passes. The instrumented classes `ReaderControlsTest`, `OverlayTest`, `ReaderScreenTest`, `WebtoonTest`, `TwoPageTest` and `ChapterNavTest` pass. If an existing test expected the overlay to stay through a page turn or drag, update the expectation to match the spec. Note each such change in the commit message.

- [ ] **Step 6: Commit** (if authorized): `feat(reader): auto-hide overlay and ignore fling-stopping taps`.

### Task 3: Storage — Room v3 and the controls store

**Files:**
- Create: `reader/ReaderControls.kt`
- Modify: `library/db/Entities.kt` (`GlobalSettingsEntity`), `library/db/LibraryDb.kt` (version 3, `AutoMigration(2, 3)`, `TapZones` converters), `ProViewerApp.kt`, `MainActivity.kt` (provide the local)
- Generated: `app/schemas/com.proviewer.app.library.db.LibraryDb/3.json`
- Test: `androidTest/.../library/MigrationTest.kt`; create `androidTest/.../library/ReaderControlsStoreTest.kt`

**Interfaces:**
- Consumes: `TapZones` (Task 1).
- Produces:
  - Three new `GlobalSettingsEntity` fields, appended last with Kotlin defaults so the existing `newRow` / `newGlobalRow` builders still compile:
    - `@ColumnInfo(defaultValue = "Default") val tapZones: TapZones = TapZones.Default`
    - `@ColumnInfo(defaultValue = "0") val menuButton: Boolean = false`
    - `@ColumnInfo(defaultValue = "0") val tapHintShown: Boolean = false`
  - `data class ReaderControls(val tapZones: TapZones = TapZones.Default, val menuButton: Boolean = false, val tapHintShown: Boolean = false) { val menuButtonShown: Boolean get() = menuButton || tapZones == TapZones.Off }`
  - `class ReaderControlsStore(scope: CoroutineScope, dao: SettingsDao, io: CoroutineDispatcher, writeLock: Mutex) { val controls: StateFlow<ReaderControls>; fun update(c: ReaderControls) }`. It follows the same semantics as `DisplayStore`: the initial load never overwrites an earlier `update`, writes are conflated, and it does a read-modify-write of the row under `writeLock`, replacing only these three fields. The first row comes from the defaults plus these fields.
  - `ProViewerApp.readerControls: ReaderControlsStore` (lazy, sharing `settingsIo` and `globalSettingsLock`).
  - `data class ReaderControlsHandle(val controls: ReaderControls, val update: (ReaderControls) -> Unit)` and `val LocalReaderControls = staticCompositionLocalOf { ReaderControlsHandle(ReaderControls()) {} }`. `MainActivity` provides it next to `LocalReaderDisplay`.

- [ ] **Step 1: Write the failing tests.**
  - `MigrationTest.migrate_2_to_3_adds_controls_with_defaults`: create v2 with one `global_settings` row (id 0, any valid values) and run `runMigrationsAndValidate(TEST_DB, 3, true)`. Expect the row to read `tapZones = 'Default'`, `menuButton = 0`, `tapHintShown = 0`, with the old columns unchanged.
  - `ReaderControlsStoreTest.update_persists_and_keeps_other_fields`: on an in-memory `LibraryDb` with a display row written first (brightness 0.3), call `update(ReaderControls(TapZones.Off, true, true))`. Await the row: tap fields stored, brightness still 0.3.
  - `ReaderControlsStoreTest.update_before_load_wins`: on a row with `tapZones = Kindle`, construct the store and immediately call `update(ReaderControls(TapZones.Off))`. After the writes drain, `controls.value.tapZones == Off` and the row says Off.

- [ ] **Step 2: Run** both classes. Expected: FAIL (no v3 schema, no store).

- [ ] **Step 3: Implement.** Build once so KSP exports `3.json`, and check that the file is created.

- [ ] **Step 4: Run** `MigrationTest`, `ReaderControlsStoreTest`, `LibraryDaoTest`, `ReadingSettingsFlowTest` and `DisplayFilterTest`. All pass; the last two show that the shared row did not regress.

- [ ] **Step 5: Commit** (if authorized): `feat(settings): reader controls in global settings (Room v3)`.

### Task 4: Reader integration — live presets, the menu button and the hint

**Files:**
- Create: `reader/TapZoneDiagram.kt`, `androidTest/.../ProViewerTestRunner.kt`
- Modify: `reader/ReaderScreen.kt`, `reader/webtoon/WebtoonViewport.kt`, `app/build.gradle.kts` (`testInstrumentationRunner = "com.proviewer.app.ProViewerTestRunner"`)
- Test: `androidTest/.../ReaderControlsTest.kt`

**Interfaces:**
- Consumes: `LocalReaderControls`, `ReaderControls.menuButtonShown` (Task 3); `tapZoneLayout` and `tapZoneAction` (Task 1).
- Produces:
  - `@Composable fun TapZoneDiagram(zones: TapZones, direction: Direction, webtoon: Boolean, modifier: Modifier)`. It draws each `TapZone` as a translucent fill, a different colour per action, with its label (`tap_hint_previous` / `tap_hint_next` / `tap_hint_menu`). It takes no pointer input. Task 5 reuses it.
  - `internal object TapHint { @Volatile var enabled: Boolean = true }`, a test seam. `ProViewerTestRunner : AndroidJUnitRunner` sets it to false in `onCreate`. Tests that need the hint set it to true and restore it in `@After`.
  - `ReaderMenuButton`, the round button tagged `reader-menu-button`:
    - 40 dp visual size inside a 48 dp target, alpha 0.4f; the content description is `reader_menu_button`.
    - Its click calls `vm.toggleOverlay()`.
    - It sits at `Alignment.BottomEnd`, or at `Alignment.TopEnd` while `state.edgePanel == EdgePanel.End`, padded by `WindowInsets.safeDrawing` + 16 dp.

- [ ] **Step 1: Write the failing instrumented tests** in `ReaderControlsTest`. `@Before` sets `app.readerControls.update(ReaderControls(tapHintShown = true))` after `clearAllTables()` and awaits `controls.value`.
  - `kindle_preset_turns_from_centre_column`: `update(ReaderControls(TapZones.Kindle, tapHintShown = true))`. A centre-column top tap gives `unit == 1` (Next). The centre box still toggles.
  - `off_preset_ignores_taps_but_swipe_turns`: with Off, a tap on each third leaves unit 0 and the overlay hidden. `swipeLeft()` gives unit 1.
  - `off_forces_menu_button`: with Off and `menuButton = false`, `reader-menu-button` exists and is ≥ 48 dp in both dimensions. Clicking it shows the overlay, and the button is then gone.
  - `menu_button_hidden_by_default_and_shown_when_on`: by default the button does not exist. After `update(copy(menuButton = true))` it exists.
  - `menu_button_moves_above_end_panel`: loose files have no edge panel, so this test opens a library chapter that has a next chapter, using the setup and helpers of `ChapterNavTest`.
    1. Turn the button on, then `vm.goTo(count - 1)` and tap next. The End panel is shown (`edgePanel == EdgePanel.End`).
    2. The button's bounds top is in the upper half of `reader-root`. Clicking it shows the overlay.
  - `hint_shows_once_then_never_again`:
    1. Set `TapHint.enabled = true` and `update(ReaderControls())`, so `tapHintShown` is false.
    2. Launch. `tap-zone-hint` exists, and is gone within 3 s. `controls.value.tapHintShown == true` and the stored row agrees.
    3. Relaunch: no `tap-zone-hint` within 1 s.
  - `changed_preset_shows_hint_again` (Task 5 makes Settings reset the flag; here call the store directly): after the hint has been shown, `update(controls.copy(tapZones = Kindle, tapHintShown = false))` and relaunch. The hint appears.

- [ ] **Step 2: Run** `ReaderControlsTest`. Expected: the new tests FAIL.

- [ ] **Step 3: Implement.**
  - Both viewports read `LocalReaderControls.current.controls.tapZones` through `rememberUpdatedState`, because the zoomable's `onClick` is captured once (see the comment at `ReaderScreen.kt:236`).
  - The hint is composed in `ReaderScreen` above the pages and outside the filter when all of these hold: `TapHint.enabled`, `!controls.tapHintShown`, `controls.tapZones != Off`, `state.detecting == false`. `webtoon` is `state.layout == Layout.Webtoon`.
  - On the first composition the hint calls `update(controls.copy(tapHintShown = true))`, stays 2000 ms, then leaves composition. It has no animation and no pointer input.
  - The menu button is composed when `controls.menuButtonShown && !state.overlayVisible`, after the edge panel and before `ReaderOverlay`.

- [ ] **Step 4: Run** `ReaderControlsTest`, `OverlayTest`, `ReaderScreenTest`, `WebtoonTest`, `DisplayFilterTest` and `PageRendererTest`. All pass; the last two show that the hint seam keeps pixel tests clean.

- [ ] **Step 5: Commit** (if authorized): `feat(reader): live tap-zone presets, menu button and first-open hint`.

### Task 5: Settings — the Reader controls section

**Files:**
- Modify: `library/SettingsScreen.kt` (new params, section), `MainActivity.kt` (pass the store), `res/values/strings.xml`, `res/values-vi/strings.xml`
- Test: `androidTest/.../ReaderControlsTest.kt` (settings tests, reaching Settings like `ReadingSettingsFlowTest.global_default_reaches_unset_fields_only`)

**Interfaces:**
- Consumes: `ReaderControlsStore` and `ReaderControls` (Task 3); `TapZoneDiagram` (Task 4).
- Produces: `SettingsScreen(..., controls: ReaderControls? = null, onControlsChange: (ReaderControls) -> Unit = {})`.

Copy (exact):

| Key | English | Vietnamese |
| --- | --- | --- |
| `settings_reader_controls` | Reader controls | Điều khiển khi đọc |
| `settings_tap_zones` | Tap zones | Vùng chạm |
| `tap_zones_default` | Default | Mặc định |
| `tap_zones_kindle` | Kindle | Kindle |
| `tap_zones_off` | Off | Tắt |
| `settings_menu_button` | Menu button | Nút menu nổi |
| `settings_menu_button_forced` | Always on while tap zones are off | Luôn bật khi vùng chạm tắt |
| `reader_menu_button` | Show reader menu | Hiện menu đọc |
| `tap_hint_previous` | Previous | Trang trước |
| `tap_hint_next` | Next | Trang sau |
| `tap_hint_menu` | Menu | Menu |

(`reader_menu_button` and the `tap_hint_*` strings are used by Task 4. Add them in Task 4 if Task 4 runs first; this table is their single source.)

- [ ] **Step 1: Write the failing instrumented tests** (library with one folder, as in `ReadingSettingsFlowTest`'s setup):
  - `tap_zone_choice_persists_and_resets_hint`: open Settings, scroll `settings-list` to `default-tapzones-Kindle` and click it. Expect `tapZones == Kindle` and `tapHintShown == false` in the store and in the row. `tap-zone-diagram` exists.
  - `menu_switch_toggles`: click `settings-menu-button`. Expect `menuButton == true`. Click again: false.
  - `off_shows_menu_switch_on_and_disabled`: click `default-tapzones-Off`. `settings-menu-button` `assertIsOn()` and `assertIsNotEnabled()`, and the text "Always on while tap zones are off" exists. The stored `menuButton` stays as it was.

- [ ] **Step 2: Run** these tests. Expected: FAIL.

- [ ] **Step 3: Implement.**
  - The section goes after Reading defaults: a `titleMedium` primary header, then the `DefaultChoice(R.string.settings_tap_zones, "tapzones", TapZones.entries, ...)` row.
  - Under it, a `TapZoneDiagram` for the selected preset (paged, LTR), 96 × 160 dp, tagged `tap-zone-diagram`, with no content description of its own. Hide it when the preset is Off.
  - Then a `Switch` row (≥ 48 dp, tagged `settings-menu-button`, label `settings_menu_button`): checked = `menuButtonShown`, enabled = `tapZones != Off`, and the forced reason is shown under it when Off.
  - Choosing a preset sends `copy(tapZones = it, tapHintShown = false)`.

- [ ] **Step 4: Run** `ReaderControlsTest` and `ReadingSettingsFlowTest`. Expected: PASS.

- [ ] **Step 5: Commit** (if authorized): `feat(settings): reader controls section`.

### Task 6: Exit — gates and record

**Files:**
- Modify: `docs/perf/phase4-library.md` (append "Phase 4c part 1 exit")

- [ ] **Step 1: JVM.** `./gradlew :app:testDebugUnitTest --rerun-tasks`. Expected: 0 failures; record the count.
- [ ] **Step 2: Full instrumented suite.** Run `adb -s emulator-5554 uninstall com.proviewer.app` first, then `ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest`. Expected: 0 failures. A failure that passes on a class re-run is recorded as a flake with its name; it is not hidden.
- [ ] **Step 3: Release checks.** `./gradlew :app:assembleRelease :app:assembleBenchmark`, then `scripts/check-16kb.ps1 -Apk` on the release and benchmark APKs, and `scripts/check-release-clean.ps1 -Apk app/build/outputs/apk/release/app-release-unsigned.apk`. Expected: OK.
- [ ] **Step 4: Record.** In `docs/perf/phase4-library.md`:
  - versions (Room schema v3);
  - the gate table with counts;
  - the stopper refinement;
  - the owner checkpoints:
    - the Default zones feel right on the phone;
    - fling-stop taps in Webtoon no longer open the menu;
    - the button's position and opacity over real pages;
    - the Vietnamese copy;
  - the APK paths.
- [ ] **Step 5: Commit** (if authorized): `docs: Phase 4c part 1 record`.
