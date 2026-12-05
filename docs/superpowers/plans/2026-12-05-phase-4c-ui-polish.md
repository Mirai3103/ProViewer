# Phase 4c UI Polish (batches 1 + 2) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fix the 13 UI/UX audit findings the owner picked (A1, A4, A5, A7, A8, B3, B4, B10 = batch 1; A3, B5, B6, B7, B12 = batch 2) without changing behaviour elsewhere.

**Architecture:** Small, local edits to existing Compose screens. Each task owns one cluster of findings and ends with a testable result. UI copy always lands in both `values/strings.xml` and `values-vi/strings.xml`.

**Tech Stack:** Kotlin, Jetpack Compose, Material 3 Expressive, Android resources, Compose UI tests (instrumented), JUnit (JVM).

**Spec:** The audit findings of 2026-12-05 (this conversation; no separate spec file). Each task names its findings and the behaviour wanted. Related: `docs/superpowers/specs/2026-12-04-reader-tap-zones-design.md`.

## Global Constraints

- Branch `phase-4c-polish` from master `f31fd90`. Do not touch master.
- Docs and code comments in English; UI copy in English and Vietnamese (same keys in both files).
- Touch targets stay >= 48 dp; existing `testTag`s stay unless a task says otherwise (UiAutomator/benchmark use them).
- `adb` must be on PATH for Gradle: `PATH="/e/AppDataLinks/Android/Sdk/platform-tools:$PATH"`.
- Instrumented tests run only on the AVD, always `ANDROID_SERIAL=emulator-5554`, never on the owner's phone. Launch headless: `E:/AppDataLinks/Android/Sdk/emulator/emulator -avd ProViewer_API37 -no-snapshot -no-boot-anim -no-window -gpu swiftshader_indirect` (background), wait for `sys.boot_completed`. Run only the affected classes per task; `adb uninstall com.proviewer.app` before a full run.
- Implementer subagents run on sonnet; every reviewer on opus.
- Commits end with `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`.

## Review Focus

1. Overlay toolbar at 360 dp wide and font scale 1.3 (and Vietnamese labels): no button clipped or off-screen. Pinned in Task 5.
2. Reader direction RTL: the page slider's thumb sits at the right end on page 1 and dragging left moves forward. Pinned in Task 4.
3. A one-page book: slider range valid and the state reads "Page 1 of 1". Pinned in Task 4.
4. A Fit/Split menu is open when the overlay hides or Back is pressed: the menu closes, nothing crashes. Pinned in Task 5.
5. Display panel in landscape (about 360 dp tall): the last row (Grayscale) is reachable by scrolling and the page stays visible above the panel. Pinned in Task 6.

## File Structure

- Modify `app/src/main/AndroidManifest.xml`; create `app/src/main/res/values/themes.xml`, `app/src/main/res/values-night/themes.xml`.
- Modify `library/LibraryScreen.kt`, `library/SeriesScreen.kt` (Task 2).
- Modify `reader/display/DisplayPanel.kt`, `reader/TapZoneDiagram.kt`, `reader/ReaderMenuButton.kt` (Task 3, 6).
- Modify `reader/ReaderOverlay.kt` (Tasks 4, 5), `reader/ReaderScreen.kt`, `reader/ZoomableUnit.kt`, `reader/webtoon/WebtoonViewport.kt` (Task 7).
- Tests under `app/src/androidTest/kotlin/com/proviewer/app/` (`ReaderScreenTest`, `OverlayTest`, `DisplayFilterTest`, `ReaderControlsTest`, `library/LibraryFlowTest`, new `LaunchThemeTest`).

---

### Task 1: Launch theme follows the system (A1)

**Files:**
- Create: `app/src/main/res/values/themes.xml`, `app/src/main/res/values-night/themes.xml`
- Modify: `app/src/main/AndroidManifest.xml:9`
- Test: `app/src/androidTest/kotlin/com/proviewer/app/LaunchThemeTest.kt`

**Interfaces:**
- Produces: style `Theme.ProViewer` (R.style.Theme_ProViewer), used by `<application android:theme>`.

- [ ] **Step 1: Create the branch** `git switch -c phase-4c-polish` from master.
- [ ] **Step 2: Write the failing test** `LaunchThemeTest.night_launch_background_is_dark`: build `ContextThemeWrapper(createConfigurationContext(config with uiMode = UI_MODE_NIGHT_YES), R.style.Theme_ProViewer)`, resolve `android.R.attr.windowBackground` to a colour (`TypedValue`, resolve the colour drawable), assert luminance < 0.2; and `day_launch_background_is_light` with `UI_MODE_NIGHT_NO` asserting luminance > 0.8.
- [ ] **Step 3: Run it to see it fail** (`R.style.Theme_ProViewer` unresolved): `ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.proviewer.app.LaunchThemeTest`.
- [ ] **Step 4: Implement.** `values/themes.xml`: `Theme.ProViewer` with parent `android:Theme.Material.Light.NoActionBar`, `android:windowBackground` = `#FFFBFE`. `values-night/themes.xml`: same name, parent `android:Theme.Material.NoActionBar`, `android:windowBackground` = `#1C1B1F` (the M3 baseline surface colours that `lightColorScheme()`/`darkColorScheme()` use). Point the manifest's `<application>` theme at `@style/Theme.ProViewer`.
- [ ] **Step 5: Run the test, expect PASS; run `./gradlew :app:assembleDebug` OK.**
- [ ] **Step 6: Commit** `fix(ui): launch theme follows the system dark mode`.

### Task 2: Library and Series small fixes (A7, B3, B4, B10)

**Files:**
- Modify: `library/LibraryScreen.kt:245-294`, `library/SeriesScreen.kt:98,116`
- Modify: `res/values/strings.xml`, `res/values-vi/strings.xml`
- Test: `app/src/androidTest/kotlin/com/proviewer/app/library/LibraryFlowTest.kt`

**Interfaces:**
- Produces: string `series_read_marker` (`%1$d of %2$d chapters read` / `Đã đọc %1$d/%2$d chương`).

- [ ] **Step 1: Write the failing test** in `LibraryFlowTest`: for the seeded series "Alpha" with 0 of 3 read, the node tagged `series-marker-Alpha` (unmerged tree) has `ContentDescription` "0 of 3 chapters read" (`SemanticsProperties.ContentDescription` via `assertContentDescriptionEquals`). Keep the existing `assertTextEquals("0/3")` passing.
- [ ] **Step 2: Run it, expect FAIL.**
- [ ] **Step 3: Implement.**
  - **A7:** in `SeriesTile`, apply `Modifier.alpha(0.5f)` only to the cover `Box` and the title `Text` when `!rootAvailable`; the "Unavailable" label stays at full alpha (the Column no longer carries the alpha).
  - **B3:** `ReadMarker` text uses `MaterialTheme.typography.labelMedium` (12 sp); the not-all-read branch sets `Modifier.semantics { contentDescription = <series_read_marker> }` on the text (the all-read check keeps its existing description).
  - **B4:** `SeriesScreen` header `CoverImage(..., contentDescription = null)`.
  - **B10:** the Continue/Start `Text` inside the primary `Button` gets `maxLines = 1, overflow = TextOverflow.Ellipsis`.
- [ ] **Step 4: Run `LibraryFlowTest`, expect PASS; `./gradlew :app:testDebugUnitTest` still green.**
- [ ] **Step 5: Commit** `fix(ui): library tile and series polish (unavailable contrast, marker label, cover alt, button ellipsis)`.

### Task 3: Display panel, tap hint and menu button visibility (A4, A8, B12)

**Files:**
- Modify: `reader/display/DisplayPanel.kt:85-90`, `reader/TapZoneDiagram.kt:57-67`, `reader/ReaderMenuButton.kt:53-81`
- Test: `app/src/androidTest/kotlin/com/proviewer/app/DisplayFilterTest.kt`, `ReaderControlsTest.kt`

- [ ] **Step 1: Write the failing test** `DisplayFilterTest.warm_strength_disabled_while_warm_off`: open the Display panel with warm off; `display-warm-strength` `assertIsNotEnabled()`; turn `display-warm` on; it `assertIsEnabled()`.
- [ ] **Step 2: Run it, expect FAIL.**
- [ ] **Step 3: Implement.**
  - **A4:** `SliderRow` for warm strength passes `enabled = s.warm`.
  - **A8:** `ZoneCell` keeps the 55% translucent fill but draws its label inside a rounded chip (`Color.Black.copy(alpha = 0.7f)` background, `RoundedCornerShape(8.dp)`, horizontal padding 8 dp, vertical 2 dp) so the white text reads on any page; the chip text style becomes `titleSmall`. No pointer input is added.
  - **B12:** menu button: circle background `Color.Black.copy(alpha = 0.6f)` (constant `BUTTON_ALPHA` becomes the fill alpha, not applied to the icon); icon tint `Color.White` at full alpha; add a 1 dp `Color.White.copy(alpha = 0.35f)` border ring so it shows on black pages; pressed state raises the fill alpha to 0.9. Keep the 48 dp target and the placement logic untouched.
- [ ] **Step 4: Run `DisplayFilterTest` and `ReaderControlsTest`, expect PASS** (existing menu-button bounds tests must still pass).
- [ ] **Step 5: Commit** `fix(ui): warm strength disabled while off, readable tap hint chips, visible menu button`.

### Task 4: Remove the duplicate layout cycle button; slider semantics and RTL (A5, B6)

**Files:**
- Modify: `reader/ReaderOverlay.kt:146-178,304-310`, `res/values/strings.xml`, `res/values-vi/strings.xml`
- Modify tests: `OverlayTest.kt` (cycle test at ~158, touch-target list at ~159), `ReaderScreenTest.kt:270-330`
- Test: `ReaderControlsTest.kt` (slider tests near 195) and `ReaderScreenTest.kt:263`

**Interfaces:**
- Consumes: `vm.setLayoutChoice(LayoutChoice)`, `vm.setDirection`, `state.direction`.
- Produces: string `reader_slider_state` (`Page %1$d of %2$d` / `Trang %1$d / %2$d`). Removes `reader_layout_cycle` (both locales), `nextLayoutChoice`, and tag `reader-layout`. Tests select layouts with `reader-layout-<LayoutChoice name>`.

- [ ] **Step 1: Update existing tests, then write new ones.** Rewrite the cycle sequence in `ReaderScreenTest.overlay_controls_cycle` to click `reader-layout-Single`, `reader-layout-TwoPage`, `reader-layout-Webtoon`, `reader-layout-Auto` in turn (same assertions on `vm.state`); remove `reader-layout` from `OverlayTest.page_label_and_touch_targets`. New tests: `slider_announces_page_state` (node `reader-slider` has `StateDescription` "Page 1 of 20" on the 20-page mixed-small book); `slider_single_page_book_state` (a one-page book reads "Page 1 of 1" and does not crash — use an existing one-page fixture or the smallest corpus book); `slider_is_mirrored_in_rtl` (set direction RTL; on page 1 the slider thumb's left edge is in the right half of the slider bounds).
- [ ] **Step 2: Run those classes, expect FAIL** for the new tests.
- [ ] **Step 3: Implement.** Delete the Refresh `IconButton` (`reader-layout`) and `nextLayoutChoice`; delete the unused string in both locales. Slider: `Modifier.semantics { stateDescription = <reader_slider_state(page+1, count)> }`; wrap the `Slider` in `CompositionLocalProvider(LocalLayoutDirection provides if (state.direction == Direction.Rtl) LayoutDirection.Rtl else LayoutDirection.Ltr)`.
- [ ] **Step 4: Run `OverlayTest`, `ReaderScreenTest`, `ReaderControlsTest`; expect PASS.**
- [ ] **Step 5: Commit** `fix(ui): drop the duplicate layout-cycle button; page slider announces the page and mirrors in RTL`.

### Task 5: Fit and Split become menus; toolbar fits narrow screens (B5)

**Files:**
- Modify: `reader/ReaderOverlay.kt:182-223,273-282`
- Modify tests: `ReaderScreenTest.kt` (split/fit clicks near 312-349)
- Test: `ReaderScreenTest.kt`

**Interfaces:**
- Produces: `reader-fit` and `reader-split` stay the tags of the toolbar buttons; each now opens a `DropdownMenu` whose items are tagged `reader-fit-<FitMode name>` and `reader-split-<SplitChoice name>`; the current choice is shown with a check mark (`AppIcons.Check` as `leadingIcon`). `reader-dir` and `reader-shift` stay one-tap toggles. Labels unchanged.

- [ ] **Step 1: Update and add tests.** Replace the split cycle in `overlay_controls_cycle` with: click `reader-split`, click `reader-split-On`, await `vm.state.split == On`; again for `Off`. In `fit_mode_change_rerenders_base`: click `reader-fit`, click `reader-fit-Width`. New: `fit_menu_lists_all_modes_and_marks_current` (menu shows 3 items, the current one has the check); `menu_closes_when_overlay_hides` (open the Fit menu, call the existing `toggleOverlay(vm, false)` helper, assert `reader-fit-Width` does not exist and nothing crashed, then `toggleOverlay(vm, true)` and the menu is closed); `toolbar_buttons_fit_the_screen` (set `fontScale` 1.3 via a configuration override on the activity context or `adb shell settings put system font_scale 1.3` in the test's setup/teardown; assert each of `reader-dir`, `reader-fit`, `reader-split`, `reader-display` bounds lie inside the root bounds).
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement.** A private `ToolbarMenuButton(label, tag, expanded state, items)` composable: `Box { ToolbarButton(...); DropdownMenu(expanded, onDismissRequest) { items } }`; menu open state in `rememberSaveable`; selecting an item calls `vm.setFitMode` / `vm.setSplit` and closes the menu. Remove `nextFitMode` and `nextSplitChoice` if now unused. If the narrow-screen test fails, shorten the toolbar button labels (keep the full text in the menu items) rather than letting them clip.
- [ ] **Step 4: Run `ReaderScreenTest` and `OverlayTest`, expect PASS. Then, on the AVD only, set `wm size 360x640` and font scale 1.3 and take a screenshot of the Single-layout overlay to confirm; reset `wm size reset`.**
- [ ] **Step 5: Commit** `feat(ui): fit and split choices open a menu; toolbar stays inside narrow screens`.

### Task 6: Display panel leaves the page visible (A3)

**Files:**
- Modify: `reader/display/DisplayPanel.kt:41-49`
- Test: `app/src/androidTest/kotlin/com/proviewer/app/DisplayFilterTest.kt`

- [ ] **Step 1: Write the failing test** `display_panel_leaves_half_the_window_free`: open the panel and assert its bounds height <= 50% of the root height (works in portrait and, after `rotate()`, in landscape); in landscape also `performScrollTo` `display-grayscale` and assert it is displayed.
- [ ] **Step 2: Run it, expect FAIL in landscape.**
- [ ] **Step 3: Implement.** Cap the panel at half the available height: `Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp / 2).dp)` placed before `verticalScroll`; the existing scroll then carries the rest.
- [ ] **Step 4: Run `DisplayFilterTest`, expect PASS.**
- [ ] **Step 5: Commit** `fix(ui): display panel never covers more than half the screen`.

### Task 7: Localise page error text (B7)

**Files:**
- Modify: `reader/ReaderScreen.kt:386-409`, `reader/ZoomableUnit.kt:570-593`, `reader/webtoon/WebtoonViewport.kt:117-118,256-270,799-806,913`
- Modify: `res/values/strings.xml`, `res/values-vi/strings.xml`
- Test: `ReaderScreenTest.kt` (an error-slot test if one exists; otherwise `WebtoonTest.kt`)

**Interfaces:**
- Produces: strings `reader_page_error_title` (`Page %1$d` / `Trang %1$d`) and `reader_page_probe_failed` (`Couldn't read this page's size` / `Không đọc được kích thước trang này`). `drawWebtoon` gains parameters `pageTitle: (Int) -> String` and `probeFailedReason: String`, supplied from `stringResource` in the composable. Engine reasons (`failedPages[page]`) stay as the engine gives them.

- [ ] **Step 1: Write the failing test** that forces a size-probe failure (reuse the failing-page fixture the existing tests use; search `reader-error-` in `androidTest`) and asserts `onNodeWithText("Page 3")` is replaced by text from the resource and the probe reason shows "Couldn't read this page's size"; for the Webtoon canvas draw assert through the view's semantics only if it exposes any, otherwise cover Webtoon by a JVM unit test of the string-provider wiring and note it in the commit.
- [ ] **Step 2: Run it, expect FAIL.**
- [ ] **Step 3: Implement** the replacement of the three hard-coded `"Page n"` literals and both `"size probe failed"` literals with the string resources; delete `PROBE_FAILED_REASON`.
- [ ] **Step 4: Run `ReaderScreenTest`, `WebtoonTest`; `testDebugUnitTest`; expect PASS.**
- [ ] **Step 5: Commit** `fix(ui): page error placeholders are localised`.

### Task 8: Exit gates and record

**Files:**
- Modify: `docs/perf/phase4-library.md` (new section "Phase 4c UI polish exit")

- [ ] **Step 1:** `adb uninstall com.proviewer.app`, run the full JVM suite (`./gradlew :app:testDebugUnitTest`, expect green) and the full instrumented suite on `emulator-5554` (expect all green; record the counts).
- [ ] **Step 2:** `./gradlew :app:assembleRelease` plus `scripts/check-16kb.ps1 -Apk <release apk>` exits 0.
- [ ] **Step 3:** Write the record: findings fixed (A1 A3 A4 A5 A7 A8 B3 B4 B5 B6 B7 B10 B12), gate counts, and the owner checkpoints still open (fling/menu checkpoints from part 1; the menu button's new look; Fit/Split menus; Vietnamese toolbar labels on a real phone).
- [ ] **Step 4: Commit** `docs: Phase 4c UI polish record`.
