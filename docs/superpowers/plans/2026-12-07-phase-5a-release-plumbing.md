# Phase 5a (release plumbing) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A signed release AAB under `com.laffy.proviewer`, a live privacy policy, and the complete Play listing material, so the owner can upload to a closed testing track and start the 14-day clock.

**Architecture:** Gradle gets an env-driven release signing config; two PowerShell scripts create the upload key into `bws` once and build/check the AAB on every release. The privacy policy is one static page under `site/`, published by a GitHub Pages workflow and linked from Settings → About. Everything the owner types into Play Console lives as source text under `docs/release/`.

**Tech Stack:** Kotlin, Jetpack Compose, Gradle (AGP), PowerShell, `bws` 2.1 (Bitwarden Secrets Manager CLI), JDK 17 `keytool`/`apksigner`, GitHub Actions Pages, headless Edge for the feature graphic.

**Spec:** `docs/superpowers/specs/2026-12-07-phase-5-release-prep-design.md` (approved 2026-12-07). Read the "Owner decisions" table and "5a: release plumbing" with this plan. 5b gets its own plan later.

## Global Constraints

- Branch `phase-5a` from master `28d07d0`. First commit: the spec, this plan, and the uncommitted brand work (`docs/brand/`, `app/src/main/res/drawable/ic_launcher_*.xml`, `app/src/main/res/mipmap-anydpi-v26/`, `app/src/main/res/values/ic_launcher_colors.xml`, the manifest `icon`/`roundIcon` change). Do not touch master.
- applicationId `com.laffy.proviewer`; Kotlin `namespace` stays `com.proviewer.app`.
- **No signing secret in the repo, in logs or in tool output**: no keystore, no password, no `keystore.properties`. Never echo a `bws` secret value; read values only into variables or env vars of a child process.
- `bws` project "Share vault" `876ff2b2-dfa0-4330-a0c4-b4fd00949b01`. Secret keys: `PROVIEWER_UPLOAD_KEYSTORE_B64`, `PROVIEWER_UPLOAD_STORE_PASSWORD`, `PROVIEWER_UPLOAD_KEY_ALIAS`, `PROVIEWER_UPLOAD_KEY_PASSWORD`. `BWS_ACCESS_TOKEN` is already set in the shell.
- Gradle env vars for signing: `PV_UPLOAD_STORE_FILE`, `PV_UPLOAD_STORE_PASSWORD`, `PV_UPLOAD_KEY_ALIAS`, `PV_UPLOAD_KEY_PASSWORD`.
- Privacy policy URL: `https://mirai3103.github.io/ProViewer/privacy.html`. Privacy contact: `huuhoang.dev@gmail.com`.
- Docs and code comments in English; UI strings in English and Vietnamese (same keys in `values/strings.xml` and `values-vi/strings.xml`); listing and policy text in both languages.
- `adb` on PATH for Gradle: `PATH="/e/AppDataLinks/Android/Sdk/platform-tools:$PATH"`.
- Instrumented tests only on the AVD (`ANDROID_SERIAL=emulator-5554`), never on the owner's phone. Launch headless: `E:/AppDataLinks/Android/Sdk/emulator/emulator -avd ProViewer_API37 -no-snapshot -no-boot-anim -no-window -gpu swiftshader_indirect` (background), wait for `sys.boot_completed`. Per task run only affected classes; `adb uninstall com.laffy.proviewer` before a full run. No benchmark runs on any device; the benchmark module is compile-checked only.
- Implementer subagents run on sonnet; every reviewer on opus. Commits end with `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>` (implementers) or `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>` (the controller).
- Nothing is pushed and no GitHub setting is changed without the owner's OK (Task 6 checkpoints).

## Review Focus

1. Running `new-upload-key.ps1` when the secrets already exist must stop without touching them (overwriting would orphan the key Play knows). Pinned in Task 2.
2. A local `assembleRelease`/`bundleRelease` with no `PV_UPLOAD_*` env vars must still build (unsigned), and a half-set env (e.g. store file but no password) must fail the build with a message naming the missing variable, not silently sign with nothing. Pinned in Task 2.
3. `build-release.ps1` must remove the decoded temp keystore even when Gradle or a check fails. Pinned in Task 2.
4. Settings → About "Privacy policy" on a device with no browser must not crash. Pinned in Task 3.
5. Reusing a versionCode already uploaded must be caught before building. Pinned in Task 2.

## File Structure

- Modify `app/build.gradle.kts` (Tasks 1, 2), `benchmark/src/main/kotlin/com/proviewer/benchmark/StartupBenchmark.kt`, `scripts/phase1-device-session.ps1` (Task 1).
- Create `scripts/new-upload-key.ps1`, `scripts/build-release.ps1`, `scripts/bws-secret.ps1` (shared lookup helper); modify `scripts/check-16kb.ps1`, `scripts/check-release-clean.ps1` (`-Aab` mode) (Task 2).
- Create `site/privacy.html`, `.github/workflows/pages.yml`, `app/src/main/kotlin/com/proviewer/app/ui/Links.kt`; modify `library/SettingsScreen.kt`, `MainActivity.kt`, both `strings.xml` (Task 3).
- Create `docs/release/README.md`, `versions.md`, `signing.md`, `listing-en.md`, `listing-vi.md`, `data-safety.md`, `content-rating.md`, `closed-test.md` (Tasks 2, 4).
- Create `docs/release/store/feature-graphic.html`, `feature-graphic.png`, `phone-*.png`, `SOURCES.md`, `README.md` (Task 5).

Kotlin paths below are relative to `app/src/main/kotlin/com/proviewer/app/` unless they start with `app/`, `benchmark/`, `scripts/`, `site/` or `docs/`.

---

### Task 1: App id and version

**Files:**
- Modify: `app/build.gradle.kts:53-58`, `benchmark/src/main/kotlin/com/proviewer/benchmark/StartupBenchmark.kt:30,43`, `scripts/phase1-device-session.ps1:41,68,289`
- Test: `app/src/test/kotlin/com/proviewer/app/AppIdTest.kt`, `app/src/androidTest/kotlin/com/proviewer/app/EngineHelloTest.kt`

**Interfaces:**
- Produces: installed package `com.laffy.proviewer`; `versionCode = 1`, `versionName = "0.9.0"` (Task 2's version guard reads `versionCode` from `app/build.gradle.kts` with the regex `versionCode\s*=\s*(\d+)`, so keep it a literal integer on its own line).

- [ ] **Step 1: Commit the spec, this plan and the brand work** on the new branch (see Global Constraints), message `docs: Phase 5 spec, 5a plan, Panel P brand and launcher icon`.
- [ ] **Step 2: Write the failing tests.** JVM `AppIdTest.application_id_is_final`: `assertEquals("com.laffy.proviewer", BuildConfig.APPLICATION_ID)` and `assertEquals("0.9.0", BuildConfig.VERSION_NAME)`. In `EngineHelloTest` add `installed_package_is_final`: `assertEquals("com.laffy.proviewer", InstrumentationRegistry.getInstrumentation().targetContext.packageName)`.
- [ ] **Step 3: Run** `./gradlew :app:testDebugUnitTest --tests com.proviewer.app.AppIdTest` → FAIL (`com.proviewer.app`).
- [ ] **Step 4: Change** `applicationId = "com.laffy.proviewer"` (drop the PLACEHOLDER comment, note it is permanent since the first Play upload), `versionName = "0.9.0"`; `packageName = "com.laffy.proviewer"` in both `StartupBenchmark` macrobenchmark rules; `$AppPackage` and the two comment/message mentions in `phase1-device-session.ps1`.
- [ ] **Step 5: Verify.** JVM test PASS; `adb uninstall com.proviewer.app` (old id, may already be absent) then instrumented `EngineHelloTest` PASS; `./gradlew :benchmark:assemble` compiles.
- [ ] **Step 6: Commit** `feat(release): applicationId com.laffy.proviewer, version 0.9.0`.

### Task 2: Upload key, signing config and release script

**Files:**
- Modify: `app/build.gradle.kts` (`android { signingConfigs; buildTypes.release }`), `scripts/check-16kb.ps1`, `scripts/check-release-clean.ps1`
- Create: `scripts/bws-secret.ps1`, `scripts/new-upload-key.ps1`, `scripts/build-release.ps1`, `docs/release/versions.md`, `docs/release/signing.md`

**Interfaces:**
- Consumes: Task 1's `versionCode` line.
- Produces:
  - `scripts/bws-secret.ps1`: dot-sourced; `Get-BwsSecret -Key <string> -> string` (throws `"bws secret <Key> not found"` if absent; never writes the value to the host) and `Test-BwsSecret -Key <string> -> bool`. Both use `bws secret list 876ff2b2-dfa0-4330-a0c4-b4fd00949b01 -o json` and match on `key`.
  - `scripts/new-upload-key.ps1` (no params): creates the four `PROVIEWER_UPLOAD_*` secrets once.
  - `scripts/build-release.ps1 [-CheckVersionOnly] [-GradleTasks <string[]>]` (default `:app:bundleRelease`, `:app:assembleRelease`; the parameter exists so the cleanup path can be tested): prints the AAB path on success (`app/build/outputs/bundle/release/app-release.aab`).
  - `check-16kb.ps1 -Aab <path>` and `check-release-clean.ps1 -Aab <path>`, alongside the existing `-Apk`.
  - `docs/release/versions.md`: a Markdown table `| versionCode | versionName | date | track | notes |`; a row is added only after the owner confirms an upload. `build-release.ps1` reads the largest versionCode in this table.

Signing rules (from the spec):
- `signingConfigs.create("upload")` is configured and assigned to `release` only when `PV_UPLOAD_STORE_FILE` is set. If it is set, all four `PV_UPLOAD_*` must be set, else `throw GradleException("Release signing: missing <NAME>")`. If none is set, `release` stays unsigned. `benchmark` keeps the debug signing it has today.
- `new-upload-key.ps1`: if **any** `PROVIEWER_UPLOAD_*` secret exists → print which, exit 1, change nothing. Otherwise generate store and key passwords (32 random URL-safe chars each, `RandomNumberGenerator`), alias `proviewer-upload`, run `keytool -genkeypair -v -keystore <temp>.jks -storetype PKCS12 -keyalg RSA -keysize 4096 -validity 10000 -alias proviewer-upload -dname "CN=ProViewer Upload"` with passwords passed via `-storepass:env`/`-keypass:env`, base64 the file, `bws secret create <key> <value> 876ff2b2-...` for the four keys, then delete the temp file (in `finally`). Print only key names and the certificate SHA-256 fingerprint.
- `build-release.ps1`: (1) version guard: if `versionCode` in `app/build.gradle.kts` ≤ the largest in `versions.md` → `FAIL versionCode <n> already uploaded (last <m>); bump it in app/build.gradle.kts`, exit 1; `-CheckVersionOnly` stops here with exit 0 when it passes. (2) Fetch the four secrets, decode the keystore to `$env:TEMP\pv-upload-<guid>.jks`, run `gradlew.bat <GradleTasks>` with the `PV_UPLOAD_*` env vars set for that process only, (3) remove the temp keystore in `finally`, (4) run `check-16kb.ps1 -Apk` and `check-release-clean.ps1 -Apk` on `app-release.apk`, the same two with `-Aab` on the AAB, and `apksigner verify --print-certs` on the APK; any failure → exit 1.
- `-Aab` mode: entries are `base/lib/<abi>/*.so` and `base/dex/classes*.dex`; skip the zipalign step (Play aligns the APKs it generates); keep the ELF LOAD ≥ 0x4000 and both-ABIs checks.

- [ ] **Step 1: Unsigned and half-set builds.** Implement the Gradle signing block. Verify: with no `PV_UPLOAD_*` set, `./gradlew :app:assembleRelease` succeeds and `apksigner verify app/build/outputs/apk/release/app-release-unsigned.apk` reports it is not signed; with only `PV_UPLOAD_STORE_FILE=x` set, the build fails with `Release signing: missing PV_UPLOAD_STORE_PASSWORD`.
- [ ] **Step 2: `-Aab` mode.** Implement both scripts' `-Aab` parameter. Verify on an unsigned `./gradlew :app:bundleRelease` output: both print OK and exit 0; on the benchmark AAB (`:app:bundleBenchmark`, which packages bench code), `check-release-clean.ps1 -Aab` exits 1 naming `libproviewer_benchgen.so`.
- [ ] **Step 3: `bws-secret.ps1` and `new-upload-key.ps1`.** Implement. Before running it for real, verify the guard without side effects: `Test-BwsSecret -Key GARAGE_BUCKET` → `True`, `Test-BwsSecret -Key PROVIEWER_UPLOAD_KEY_ALIAS` → `False`.
- [ ] **Step 4: Create the key (once, owner-approved by G7).** Run `new-upload-key.ps1`. Expected: four key names and a SHA-256 fingerprint printed, exit 0. Run it again → exit 1 listing the four existing keys, nothing changed. `git status` shows no `.jks`.
- [ ] **Step 5: `build-release.ps1`.** Create `versions.md` with the header row only. Verify: `-CheckVersionOnly` exits 0; temporarily add a row with versionCode 1 → `-CheckVersionOnly` exits 1 with the FAIL message; remove the row. Full run → all checks OK, `apksigner` prints `CN=ProViewer Upload`, and `Get-ChildItem $env:TEMP -Filter 'pv-upload-*.jks'` is empty afterwards. Then `build-release.ps1 -GradleTasks :app:doesNotExist` → exit 1, and the `pv-upload-*.jks` listing is still empty.
- [ ] **Step 6: `docs/release/signing.md`.** How the key was made (date, alias, fingerprint, `bws` keys, no passwords); how the owner exports an offline backup (`bws secret get <id>` for the four keys into a password manager or offline media); what to do if it is lost (Play Console upload key reset); native debug symbols: **not shipped in 5a**, Play's warning accepted, revisit when native crash stacks are needed.
- [ ] **Step 7: Commit** `feat(release): upload key in bws, env-driven release signing, build-release script`.

### Task 3: Privacy policy page and Settings link

**Files:**
- Create: `site/privacy.html`, `.github/workflows/pages.yml`, `ui/Links.kt`
- Modify: `library/SettingsScreen.kt` (About item, ~line 208), `MainActivity.kt` (~line 286, where `about` is passed), `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`
- Test: `app/src/androidTest/kotlin/com/proviewer/app/library/SettingsAboutTest.kt` (new)

**Interfaces:**
- Produces: `const val PRIVACY_POLICY_URL = "https://mirai3103.github.io/ProViewer/privacy.html"`, `fun privacyPolicyIntent(): Intent` (ACTION_VIEW, that Uri) and `fun Context.openPrivacyPolicy(): Boolean` (starts the intent; returns false on `ActivityNotFoundException`) in `ui/Links.kt`; `SettingsScreen` gains `onOpenPrivacy: () -> Unit`; strings `about_privacy_policy` ("Privacy policy" / "Chính sách quyền riêng tư") and `no_browser` ("No browser app to open the link" / "Không có trình duyệt để mở liên kết"); testTag `about-privacy`.

Page content (both languages on one page, English first, `lang` attributes set). Refer to the developer as "the ProViewer developer" (no personal name). State: what the app accesses (files and folders the user picks through the system picker); what it stores (library index, reading progress, settings, cover thumbnails) only on the device, removed on uninstall; no internet permission, no analytics, no ads, no accounts; nothing collected or shared; no special handling for children because the app is not directed at them; contact `huuhoang.dev@gmail.com`; effective date 2026-12-07; changes are announced by updating this page. Plain HTML + inline CSS, no scripts, no external requests (fonts, analytics).

Workflow: on push to `master` touching `site/**` plus `workflow_dispatch`; `actions/configure-pages`, `actions/upload-pages-artifact` with `path: site`, `actions/deploy-pages`; permissions `pages: write`, `id-token: write`, `contents: read`. Only `site/` is published.

- [ ] **Step 1: Write the failing instrumented tests** in `SettingsAboutTest`: `privacy_intent_points_at_policy` (`privacyPolicyIntent().action == Intent.ACTION_VIEW`, `.data == Uri.parse(PRIVACY_POLICY_URL)`); `privacy_link_invokes_callback` (compose `SettingsScreen` with `about` set and a counting `onOpenPrivacy`, click `about-privacy`, count == 1); `open_privacy_without_browser_returns_false` (call `openPrivacyPolicy()` on a `ContextWrapper` whose `startActivity` throws `ActivityNotFoundException` → `false`, no exception).
- [ ] **Step 2: Run** them → FAIL (symbols missing).
- [ ] **Step 3: Implement** `Links.kt`, the About row (a `TextButton`, ≥ 48 dp, under the version lines), strings, and in `MainActivity` wire `onOpenPrivacy = { if (!openPrivacyPolicy()) Toast.makeText(this, R.string.no_browser, LENGTH_SHORT).show() }`. Add `site/privacy.html` and the workflow.
- [ ] **Step 4: Verify.** Tests PASS. `site/privacy.html` opens locally in a browser with no network requests (Edge DevTools or `Select-String -Pattern 'http' site/privacy.html` shows only the mailto/self links). Manifest still has no `INTERNET` permission (`aapt2 dump permissions` on the debug APK).
- [ ] **Step 5: Commit** `feat(release): privacy policy page, Pages workflow, Settings link`.

### Task 4: Play Console source text

**Files:**
- Create: `docs/release/README.md`, `listing-en.md`, `listing-vi.md`, `data-safety.md`, `content-rating.md`, `closed-test.md`
- Create: `scripts/check-listing.ps1`

**Interfaces:**
- Produces: each `listing-*.md` has exactly three fenced blocks under the headings `## Title`, `## Short description`, `## Full description`, so the owner copies block by block; `check-listing.ps1` (no params) exits 1 if a title > 30, short description > 80 or full description > 4000 characters, in either language.

Content rules:
- Title `ProViewer` in both languages. Category: Comics. Tags left to the owner.
- Describe only what exists today (Phase 0–4c): CBZ/ZIP and image folders; JPEG/PNG/WebP; single page, two-page with spread splitting, Webtoon vertical scroll, automatic mode; LTR/RTL; zoom/pan and fit modes; tap-zone presets and a floating menu button; library with "Recently read", progress and next-chapter; per-series settings; display settings; no ads, no account, no internet, works offline; native engine for sharp, smooth pages. No Material You / tablet claims (5b), no comparisons with other apps, no "best"/"#1".
- `data-safety.md`: the answer to each Play Data safety question: does the app collect or share user data → No; encryption in transit → not applicable (no transmission); deletion request → not applicable; privacy policy URL.
- `content-rating.md`: IARC answers for category "All Other App Types": no violence, sex, language, controlled substances, gambling, user interaction, location sharing or digital purchases created by the app; note that users open their own files. Target audience 13+; "not designed for children"; ads: none.
- `closed-test.md`: what the owner does in Play Console (create closed track, testers list ≥ 12, upload AAB, opt-in link), what a tester does (join, opt in, install from Play, keep it installed 14 days), a "14-day clock" section with start date blank, and the production-access step.
- `README.md`: index of the folder and the release flow: bump versionCode → `scripts/build-release.ps1` → owner uploads → add a row to `versions.md`.

- [ ] **Step 1: Write `check-listing.ps1`** and run it on placeholder files with a 31-char title → exit 1 naming the file and field.
- [ ] **Step 2: Write the six documents.** Run `check-listing.ps1` → exit 0.
- [ ] **Step 3: Commit** `docs(release): Play listing, Data safety, rating and closed-test text`.

### Task 5: Store graphics

**Files:**
- Create: `docs/release/store/feature-graphic.html`, `feature-graphic.png`, `phone-1.png` … `phone-N.png` (4 ≤ N ≤ 6), `SOURCES.md`, `README.md`

**Interfaces:**
- Consumes: `docs/brand/logo/*.svg` (horizontal lockup, reversed), brand colours from `docs/brand/README.md`; the installed debug build from Task 1.
- Produces: `feature-graphic.png` exactly 1024×500, no alpha; phone screenshots exactly 1080×1920 (Play rejects a long side > 2× the short side, so the AVD's 1080×2378 cannot be used as is).

Rules:
- Feature graphic: Ink `#16171B` or Panel Vermilion background, the horizontal lockup from `docs/brand/logo/` (reversed variant on dark), one short tagline in English, nothing in the outer 10% (Play crops). Render `feature-graphic.html` with `msedge --headless --disable-gpu --hide-scrollbars --window-size=1024,500 --screenshot=<out>`.
- Screenshot content: only **Little Nemo in Slumberland** (Winsor McCay, 1905–1911 New York Herald pages; US public domain) scans from Wikimedia Commons whose file page carries a public-domain license tag. Download into a new empty folder under `corpus/local/screens-src/` (gitignored), treat as untrusted data (images only, never run anything from there). Package as a few CBZ "series" by year in `corpus/local/screens/`. `SOURCES.md` lists every file used: Commons file-page URL, license tag, original publication date.
- Capture on the AVD only: `adb shell wm size 1080x1920` before, `adb shell wm size reset` after (also on failure); clean status bar via SystemUI demo mode (`sysui_demo_allowed 1`, clock 1200, full battery, no notifications). Push the CBZs to `/sdcard/Download/ProViewer-screens/`, add that folder through the app's folder picker. Shots (portrait only): Library grid with covers and progress; Series screen; reader single page; reader in Webtoon or RTL mode; reader with overlay open; Settings reading defaults. No landscape two-page shot (it cannot fill a 1080×1920 frame). Light theme for at least half.
- `README.md` records the exact capture steps so 5b can retake them (tablet sizes added then).

- [ ] **Step 1: Feature graphic.** Write the HTML, render, check size: `Add-Type -AssemblyName System.Drawing; [Drawing.Image]::FromFile(<png>).Size` → `1024, 500`.
- [ ] **Step 2: Corpus.** Download, verify each file page's license tag, write `SOURCES.md`, build the CBZs.
- [ ] **Step 3: Capture** the screenshots per the rules; check every PNG is 1080×1920 with the same System.Drawing call; `adb shell wm size` reports `Physical size: 1080x2378` and no override afterwards.
- [ ] **Step 4: Commit** `docs(release): feature graphic and phone screenshots` (PNGs, HTML, SOURCES.md, README.md; no source scans).

### Task 6: Release gates and owner hand-off

**Files:**
- Modify: `docs/release/README.md` (status section)

- [ ] **Step 1: Gates.** JVM `./gradlew :app:testDebugUnitTest` all PASS; AVD `adb uninstall com.laffy.proviewer` then full `:app:connectedDebugAndroidTest` all PASS; `./gradlew :benchmark:assemble` compiles; `scripts/build-release.ps1` exit 0 (signed AAB + APK, 16 KB and release-clean OK on both). Check Play's current target API level requirement for new apps is still ≤ 36 (targetSdk) and note the source. Record test counts and the AAB SHA-256 in the status section.
- [ ] **Step 2: Commit** `docs(release): 5a exit record`.
- [ ] **Step 3: Owner checkpoints** (the controller lists them, does none without an explicit OK):
  1. Merge `phase-5a` to master and push (Pages deploys from master).
  2. Enable GitHub Pages with source "GitHub Actions" (`gh api -X POST repos/Mirai3103/ProViewer/pages -f build_type=workflow`) and confirm the policy URL loads.
  3. In Play Console: create the app (default language English, free, app — not game), fill the listing from `docs/release/`, Data safety, content rating, target audience, privacy policy URL; upload the AAB to a closed track; invite ≥ 12 testers; write the start date in `closed-test.md`; add the `versions.md` row.
  4. Back up the upload key per `signing.md`.
