# Release docs

Everything needed to get ProViewer onto Google Play. Current version: versionCode 1,
versionName 0.9.0, applicationId `com.laffy.proviewer`.

## Index

| File | What it is |
|------|------------|
| `versions.md` | Table of builds the owner confirmed uploaded; the build script reads it. |
| `signing.md` | The upload key: how it was made, where it lives, backup and reset. |
| `listing-en.md` | Play Console store listing, English: title, short and full description. |
| `listing-vi.md` | Play Console store listing, Vietnamese. |
| `data-safety.md` | Data safety form answers and the privacy policy URL. |
| `content-rating.md` | IARC questionnaire answers, target audience, ads. |
| `closed-test.md` | Closed-test checklist, tester steps, the 14-day clock, production access. |
| `store/` | Store graphics: `feature-graphic.png` (source `feature-graphic.html`), `phone-1.png` to `phone-6.png`, `SOURCES.md` (where each image comes from) and the capture `README.md`. |
| `../brand/export/play-store-icon-512.png` | The 512 px Play store icon (in `docs/brand`). |

Related: the privacy policy source is `site/privacy.html`, published at
`https://mirai3103.github.io/ProViewer/privacy.html` by `.github/workflows/pages.yml`. The
repository is public (required for free GitHub Pages). Owner steps, in this order:

1. The repo default branch is `phase-2` today. A Pages "GitHub Actions" deployment goes through
   the `github-pages` environment, which normally allows only the default branch. Either make
   `master` the default branch (works in either order), or add `master` to that environment's
   deployment-branch rules. The environment only exists once Pages is enabled (step 2), so with
   the rules route do it right after step 2 and before step 3.
2. Enable Pages with source "GitHub Actions":
   `gh api -X POST repos/Mirai3103/ProViewer/pages -f build_type=workflow`.
3. Then trigger a deploy: `gh workflow run pages.yml --ref master`. A push made before Pages was
   enabled does not re-run by itself.
4. Confirm `https://mirai3103.github.io/ProViewer/privacy.html` loads before entering it in
   Play Console.

## Release flow

1. Bump `versionCode` (and `versionName` if needed) in `app/build.gradle.kts`.
2. Run `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/build-release.ps1`. It fetches
   the upload key from Bitwarden Secrets Manager, refuses a `versionCode` not higher than the
   last one in `versions.md`, then builds and checks the bundle. `-CheckVersionOnly` runs only
   the version guard.
3. The bundle is `app/build/outputs/bundle/release/app-release.aab`.
4. The owner uploads it in Play Console (see `closed-test.md`).
5. Once the upload is confirmed, add a row to `versions.md`.

## Editing listing text

Edit `listing-en.md` / `listing-vi.md`, then run
`powershell -NoProfile -ExecutionPolicy Bypass -File scripts/check-listing.ps1`. It exits 1 if a
title is over 30, a short description over 80 or a full description over 4000 characters. Each
listing file keeps exactly three fenced blocks under `## Title`, `## Short description` and
`## Full description`, so the owner copies block by block.

The check counts characters, not bytes: the text between the fences is trimmed of leading and
trailing whitespace (the blank lines around it do not count), normalised to Unicode form C, and
a Vietnamese letter with diacritics counts as one. Newlines inside the text count as one each.

## Phase 5a exit record

Gates run on 2026-12-07 against branch `phase-5a`, HEAD `9609d03` (versionCode 1, versionName
0.9.0, targetSdk 36, minSdk 29). Documents only changed after that point.

| Gate | Result |
|------|--------|
| JVM unit tests, `:app:testDebugUnitTest` | 246 run, 0 failed (245 before this phase + `AppIdTest`) |
| Instrumented tests, `:app:connectedDebugAndroidTest` | 246 run, 0 failed, on the headless AVD `ProViewer_API37` (API 37), after `adb uninstall com.laffy.proviewer` (242 before + `EngineHelloTest.installed_package_is_final` + 3 `SettingsAboutTest`) |
| Benchmark module compile, `:benchmark:assemble` | passes (compile only, nothing run) |
| `scripts/build-release.ps1` | exit 0: signed AAB and APK built; 16 KB alignment and release-clean checks OK on both; APK signer `CN=ProViewer Upload`, cert SHA-256 `9E:13:09:...:56:E1` (matches `signing.md`); AAB signer (keytool) the same; temp keystore removed afterwards |
| Release APK permissions (`aapt2 dump permissions`) | only `com.laffy.proviewer.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`; no `android.permission.INTERNET`, no `com.google.android.gms.permission.AD_ID` |
| AAB | `app/build/outputs/bundle/release/app-release.aab`, 6,240,190 bytes, SHA-256 `C201E1AEB21F87885B604068E59B2FF7C09D57879F6F04282D39C760C3F3712A` |
| Play target API level | From 2026-08-31 new apps and app updates must target Android 16 (API 36) or higher; ProViewer targets 36, so it meets the requirement exactly. Source: https://developer.android.com/google/play/requirements/target-sdk (checked 2026-12-07). Revisit when Play raises the bar (normally each August). |

Owner steps still open: the Pages hand-off above, creating the app in Play Console and uploading
the AAB to a closed track (`closed-test.md`), and the upload-key backup (`signing.md`).
