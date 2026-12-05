# Reader controls: tap zones, auto-hide, menu button (Phase 4c, part 1)

Short design. Owner approval pending. Date 2026-12-04.

## Intent and why

The owner reads on the phone and the reader overlay (title bar, slider, the Auto / Single / Two-page / Webtoon button
group) "keeps showing up while swiping". In the code (master `8055aa1`), three things cause it:

1. The menu zone is large. In paged mode `tapAction` sends the whole middle third column to `ToggleOverlay`. In Webtoon
   mode `verticalTapAction` sends the whole middle third band. A resting thumb lands there.
2. The overlay never hides by itself. `ReaderViewModel.toggleOverlay` is the only writer of `overlayVisible`, so page
   turns and scrolls leave it on screen.
3. (Hypothesis, to confirm in a test) In Webtoon mode, the touch that stops a running fling also reaches
   `detectTapGestures` as a tap, and it toggles the overlay.

Goal: the overlay appears only when the reader asks for it, and reading gestures never show it. The owner may also have a
visible menu button.

## Goals

- Page turns, scrolls, flings and volume keys hide the overlay. Overlay controls (the slider, the buttons) do not.
- A touch that stops a moving page (a Webtoon fling or scroll animation, or a pager settle) is not a tap. It turns no page
  and does not toggle the overlay.
- Tap zones become a setting with presets. The default preset shrinks the menu zone to a centre box.
- An optional floating menu button opens the overlay.
- If tap zones are off, the menu button is on, so the overlay can always be reached.

## Non-goals

- Custom tap-zone editors (drawing your own zones) and per-series tap zones. Tap zones are a hand habit, so they are a
  global setting.
- Redesigning the overlay content. The whole-app UI/UX audit is a later 4c part.
- A draggable or repositionable menu button.

## Anti-goals

- A tap that turns a page also opens the menu.
- The menu button covers the page in the reading area or sits in the system back-gesture edge.
- No way to open the overlay at all.

## Approaches (owner chose C, 2026-12-04)

- A: menu button only. Taps on the page only turn pages. Never opens by mistake, but the button always covers a corner of
  the art and sits near the system gesture edge.
- B: fix the taps (Mihon/Kindle style). Auto-hide, no tap on a stopping touch, a small centre menu zone, tap-zone
  presets. This fixes the cause and covers nothing, but the menu has no visible affordance.
- **C (chosen): B as the default, plus an optional menu button.** If tap zones are off, the menu button is forced on.

## Design

### Tap-zone presets (global setting `tapZones`)

The presets are given for paged mode. Webtoon uses the same shape turned 90° (prev = top, next = bottom). RTL swaps
prev and next horizontally, as `tapAction` does today.

- **Default**:
  ```
  ┌─────┬─────┬─────┐
  │     │prev │     │
  │prev ├─────┤next │
  │     │MENU │     │
  │     ├─────┤     │
  │     │next │     │
  └─────┴─────┴─────┘
  ```
  The left and right thirds turn pages. The middle column is split into thirds: top = prev, centre = menu,
  bottom = next. Webtoon: the top third is prev, the bottom third is next, and the middle band's centre third is menu
  while its sides are next.
- **Kindle**: the left third is prev, the rest is next, and the menu is the centre box (the same box as Default).
- **Off**: taps on the page do nothing. Double tap still zooms, and swipes still turn pages.

`tapAction` and `verticalTapAction` become one pure function `(x, y, w, h, preset, direction, webtoon) -> TapAction?`
with JVM tests for every preset × direction × mode.

### Auto-hide

`ReaderViewModel` hides the overlay (`overlayVisible = false`) on:
- `next()` and `previous()` from taps and keys;
- a pager drag start (the existing `interactionSource` collector);
- a Webtoon drag or fling start.

Slider seeks, mode changes and the display panel keep the overlay visible. A unit test covers each source.

### A stopping touch is not a tap

- Webtoon: if a scroll, zoom or fling animation is running at pointer down, the gesture is marked "stopper". Its up event
  does nothing. The fling-stop itself already happens.
- Paged: if `pagerState.isScrollInProgress` is true at pointer down, the touch is a stopper. This also covers the tap
  handed to telephoto's `onClick`, through a flag that the handler checks.

### Menu button (global setting `menuButton`, default off)

- A small round button at the bottom end corner of the reader, inside `safeDrawing` insets plus 16 dp, so it stays clear
  of the gesture edges.
- 40 dp visual size, 48 dp touch target, about 40 % opacity until pressed. The icon is the app's menu glyph and it has a
  content description.
- It is hidden while the overlay is shown, because the overlay has its own close behaviour (the same zone or button).
- If `tapZones = Off`, the button is shown whatever `menuButton` says. The Settings switch shows it as on and disabled,
  with a one-line reason.

### Discoverability (designer call)

The first time the reader opens after install, the zones of the current preset are drawn over the page for about 2 s
as translucent coloured boxes with labels (prev / next / menu). The same preview appears when the preset is changed in
Settings. A flag in `global_settings` records that the first-open hint was shown.

### Settings and storage

- `global_settings` gets `tapZones` (enum, default `Default`), `menuButton` (Boolean, default false) and
  `tapHintShown` (Boolean, default false). Room v2 → v3 auto-migration with column defaults, plus a `MigrationTest` case.
- Settings screen: a new "Reader controls" section under "Reading defaults" with a tap-zones choice (same
  `DefaultChoice` row style) and a menu-button switch. Strings in English and Vietnamese.

## Constraints

- `ReaderState` and the VM stay renderer-agnostic. The menu button is plain Compose over the reader, like the overlay.
- The opening-frame and immersive behaviour from 4b is unchanged. When the overlay hides, the system bars hide
  (`ReaderWindowEffects` already follows `overlayVisible`).
- Tests: JVM for the zone mapping and auto-hide, instrumented for the stopper touch (Webtoon fling then tap; pager settle
  then tap), the menu button, and Off forcing the button. Run only the affected classes during tasks.

## Left to the builder

The exact opacity and animation of the button, the hint's colours, and the internal shape of the tap function and the
stopper flag.
