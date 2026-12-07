# Phase 5: release prep

Date: 2026-12-07. Status: approved by the owner in chat ("duyệt", 2026-12-07).

## Intent

ProViewer is ready for daily use on the owner's phone (Phase 4c). Phase 5 puts it on Google Play. The owner wants the full release list from the overall design (§8): Material You, predictive back, tablet/foldable, release signing, privacy policy, monetization decision, store listing. Done means the release AAB passes Play's pre-launch checks and the app can go to production.

The owner has a **personal** Play developer account. New personal accounts must run a closed test with at least 12 opted-in testers for 14 continuous days before they can apply for production. That 14-day wait is the slowest step and nothing can shorten it, so Phase 5 releases first and builds the in-app changes while the closed test runs (approach 3 below).

## Owner decisions (2026-12-07)

| # | Decision |
|---|---|
| G1 | Monetization **C: free first, decide later.** No Play Billing in Phase 5. On Play a free app can never become paid, so later monetization can only be IAP/subscription (a "Pro" unlock). |
| G2 | Personal developer account; do the **full** release list. |
| G3 | applicationId **`com.laffy.proviewer`** (permanent after the first upload). |
| G4 | Tablet/foldable level **A: Play large-screen quality**: wide layouts, keyboard and mouse, emulator-checked. No hinge awareness. |
| G5 | **Approach 3: release first.** 5a ships the current app to closed testing; 5b builds the in-app changes during the 14 days and ships each as a closed-test update. |
| G6 | Brand: the "Panel P" identity already made in `docs/brand/` (Panel Vermilion `#E0402A`, Ink `#16171B`), with the adaptive and monochrome launcher icon already wired in `app/src/main/res/` (uncommitted when this was written). |
| G7 | The builder creates the upload keystore itself and stores it and its passwords in `bws`. |
| G8 | Privacy contact on the policy page: huuhoang.dev@gmail.com (the owner agreed to publish it). |

## Goals

1. A signed release AAB under `com.laffy.proviewer` is uploaded to a Play closed testing track, with a complete store listing, privacy policy, Data safety and content rating, so the 14-day clock can start.
2. The app follows the system's wallpaper colours on Android 12+ (Material You), and uses a brand colour scheme everywhere else.
3. Back gestures preview the destination (predictive back), inside the app and back to the home screen.
4. On tablets, foldables and Chromebooks the app uses the extra width, and the reader can be driven by keyboard and mouse.
5. After the closed test, the latest build can be promoted to production with no further code change.

## Non-goals

- Play Billing, IAP, ads, a "Pro" tier (G1).
- Hinge/fold-posture awareness, `androidx.window` (G4).
- Analytics, crash reporting, or any network access. The app keeps no INTERNET permission.
- Migrating the owner's existing library from the `com.proviewer.app` install (a different app to Android after G3; the owner re-adds folders).
- Renaming the Kotlin `namespace`/packages (`com.proviewer.app` stays; only applicationId changes).
- New formats or reader features (those are "Later" in the roadmap).
- Full keyboard navigation of every screen (Tab/arrow focus, focus indicators, hover and right-click everywhere), i.e. Play's higher "large screen optimized" tier. G4 covers exactly the items listed under "Large screens"; the rest is a later round if wanted.

## Anti-goals

- Nothing in the repo may hold a signing secret: no keystore, no password, no `keystore.properties` committed.
- The privacy policy must be true: if a change ever adds network access or data collection, the policy and Data safety answers must change in the same round.
- Dynamic colour must not reach the reader page area: the page background stays the current dark neutral, so colour never tints how comic pages look.
- Predictive back must not let the reader lose its position or the user's overlay state (Back still closes an open overlay first, per f31fd90).
- Store screenshots must not show copyrighted comics.

## Approaches (G5)

1. **Two rounds, in-app first, then release.** Each round is easy to review; the 14-day clock starts only after the in-app work.
2. **One round, one big plan.** Long plan, late merge, and the clock still starts at the end.
3. **Release first, in-app changes during the closed test (picked).** 5a = release plumbing and listing with today's features; 5b = Material You, predictive back, large screens, shipped as closed-test updates. Production comes about two weeks sooner. Cost: testers see the app before 5b, and store screenshots may need retaking after 5b.

## Design

### 5a: release plumbing (ships first)

**App id.** `applicationId = "com.laffy.proviewer"`. Update every place that names the installed package: `benchmark/.../StartupBenchmark.kt` (`packageName`) and `scripts/phase1-device-session.ps1`. `namespace` stays `com.proviewer.app`.

**Versioning** (my call). `versionCode` is a plain integer bumped by hand for every upload; closed-test builds are `0.9.x`, the production build is `1.0.0`. Play rejects a reused versionCode, so the release script refuses to build if the versionCode equals the last uploaded one recorded in `docs/release/` (see below).

**Signing.** Play App Signing (my call): Google holds the app signing key; we hold only an **upload key**. Per G7 the builder creates it once with `keytool` (RSA 4096, long validity) and stores it in `bws`, in the same project as the `GARAGE_*` secrets: `PROVIEWER_UPLOAD_KEYSTORE_B64` (the keystore, base64), `PROVIEWER_UPLOAD_STORE_PASSWORD`, `PROVIEWER_UPLOAD_KEY_ALIAS`, `PROVIEWER_UPLOAD_KEY_PASSWORD`. Passwords are generated randomly and go straight into `bws`; they are never printed, logged, or written to a file in the repo, and the local keystore file is deleted once it is in `bws`. At build time the keystore is decoded to a temp file outside the repo, its path and passwords reach Gradle as environment variables, and the temp file is removed afterwards. The `release` build type gets a signing config only when those variables are set, so local `assembleRelease` without secrets still works (unsigned). A new script `scripts/build-release.ps1` fetches the secrets, runs `bundleRelease`, runs the existing 16 KB and release-clean checks on the output, and prints the AAB path. `bws` is the primary copy; the builder tells the owner how to export an offline backup. Losing the upload key means a Play support reset, not a lost app.

**Native symbols.** Play warns when an AAB with native code has no debug symbols. The builder decides whether to ship symbols for `libproviewer_core.so` (for readable native crash stacks in Play Console) or accept the warning; the choice goes in `docs/release/`.

**Privacy policy** (my call). A short page, English and Vietnamese: the app reads files the user picks, stores its library and settings only on the device, has no internet access, collects and shares nothing. It names the developer and gives huuhoang.dev@gmail.com as the privacy contact (G8). Hosted on GitHub Pages from the public repo, publishing **only** the policy page (a `gh-pages` branch or a `site/` folder), not the whole `docs/` tree. The app links to it from Settings → About.

**Play Console content** (my calls; the owner enters them in Play Console, the repo keeps the source text):

- Store listing in English (default) and Vietnamese: title "ProViewer", short description, full description, category Comics.
- Graphics: the 512 px icon from `docs/brand/export/play-store-icon-512.png`; a 1024×500 feature graphic built from the brand assets; phone screenshots (2–8). Tablet screenshots wait for 5b.
- Screenshot content: only pages we can legally show. Builder picks between verified public-domain comics (source and public-domain status recorded next to the files) and original sample pages drawn for the purpose.
- Data safety: no data collected, no data shared.
- Content rating questionnaire answered for a file reader with no user-generated content or online features.
- Target audience 13+, not designed for children (keeps the app out of the Families program).
- Contact email: huuhoang.dev@gmail.com (G8), the same address as on the policy page.

All of this text lives in `docs/release/` (listing text per language, Data safety and rating answers, version log, testers how-to), so the next update copies from there.

**Closed test.** The owner creates the closed track and invites at least 12 testers (an email list or Google Group). The repo's `docs/release/closed-test.md` holds the opt-in steps for testers and the start date of the 14 days.

### 5b: in-app changes (closed-test updates)

**Theme.** `ProViewerTheme` picks, in order:

1. Dynamic colour (`dynamicLight/DarkColorScheme`) on Android 12+ when the "Dynamic colour" setting is on (default on).
2. Otherwise a brand scheme generated from Panel Vermilion `#E0402A` (light and dark), replacing today's baseline purple.

Light/dark still follows the system. A "Dynamic colour" switch goes in Settings (hidden below Android 12), stored like the other app settings (`SettingsDao`). The launch window background (`themes.xml`, `values-night/themes.xml`) matches the brand scheme's surface so there is no colour jump on start. The reader keeps its own dark surfaces (`ReaderScreen` background, overlays' `darkColorScheme()`), per the anti-goal; only accent colours inside reader overlays may follow the theme (builder's call).

**Predictive back.** targetSdk 36 already turns predictive back on, but the app does not use it well today:

- The root `BackHandler` in `MainActivity` is enabled on Library and First-run and calls `finish()`. That blocks the system back-to-home animation. It must be disabled when there is nothing to pop, so the system handles Back itself.
- In-app pops (Series → Library, Settings → Library, etc.) use a predictive back handler that drives the existing route transition from the gesture's progress, so the user sees the previous screen while swiping and can cancel. Releasing completes the pop; cancelling restores the screen with no state lost.
- The reader keeps its rules: Back closes an open overlay/panel first; leaving the reader may stay a plain (non-preview) transition if previewing the library behind the reader costs frames or memory. Builder's call, recorded.
- Dialogs, menus and the OpenStatus screen keep working with Back.

**Large screens (G4).**

- Series and Settings: on expanded width (≥ 840 dp) the content stops stretching. Settings uses a centred column with a max width; Series uses a two-pane or max-width layout (builder's call). The Library grid is already adaptive (`GridCells.Adaptive(112.dp)`).
- Window size comes from the Material 3 window size class (Compose `material3-adaptive`); no `androidx.window` hinge APIs.
- The app is resizable and has no orientation lock (true today; must stay true). Multi-window and free-form resizing keep the reader position.
- Reader keyboard: Left/Right arrows and Page Up/Page Down turn pages following reading direction (RTL swaps arrows, as tap zones do); Space = next; Escape = Back. Volume keys keep today's behaviour.
- Reader mouse: wheel turns pages in paged modes and scrolls in Webtoon; Ctrl+wheel zooms if the builder can do it cheaply, otherwise skipped and recorded.
- Checked on emulator profiles: Medium Tablet, a foldable (unfolded/folded), and a resizable emulator. Screenshots for the 7" and 10" listing slots are taken after this.

### Promotion to production

After 14 days with at least 12 opted-in testers, the owner applies for production access in Play Console. The production release is the latest closed-test build if it already carries `1.0.0`; otherwise one version bump and upload. Production rollout, staged or full, is the owner's choice at that time.

## Constraints

- Docs and code comments in English; app strings and store/policy text in English and Vietnamese.
- No device benchmarks or test runs on the owner's phone without asking; gates run on the headless AVD (see memory note on SwiftShader).
- Existing gates per round: JVM unit tests, instrumented tests on a clean install, release build, 16 KB check, release-clean check.
- minSdk 29, targetSdk 36 (meets Play's current target requirement; the builder confirms the requirement is still met on the upload date).
- Every Play Console step is done by the owner; the builder prepares text, files and checklists and never needs Console access.

## Rollout order

1. **5a** (one plan): app id, versioning, signing + `build-release.ps1`, privacy page + Settings link, `docs/release/` content, feature graphic and phone screenshots, brand icon commit. Exit: signed AAB built and checked; owner uploads to closed testing; 14-day clock starts.
2. **5b** (one plan, may ship in pieces): theme, predictive back, large screens + keyboard/mouse, tablet screenshots. Each piece that passes the gates can be uploaded to the closed track.
3. **Production**: after 14 days, promote.

## Left to the builder

- Native debug symbols: ship or accept the warning (5a).
- Exact `keytool` parameters and the `bws` CLI calls, within the rules under "Signing".
- GitHub Pages mechanics (branch vs folder + Action), as long as only the policy is published.
- Screenshot source (public domain vs drawn samples) and the tool used to produce frames.
- Series wide layout shape; whether reader-exit previews the library; whether Ctrl+wheel zoom is in.
- Test split (JVM vs instrumented) for key handling, theme selection and back handling.
