# Store graphics: how they were made

Files here:

| File | What |
|---|---|
| `feature-graphic.html` / `feature-graphic.png` | Play feature graphic, exactly 1024x500, 24-bit RGB (no alpha) |
| `phone-1.png` ... `phone-6.png` | Phone screenshots, exactly 1080x1920, 24-bit RGB (no alpha) |
| `SOURCES.md` | Where every comic page in the screenshots comes from, with license check |

Play wants a long side of at most 2x the short side, so the emulator's native 1080x2378 cannot be used as is; the
captures run at a 1080x1920 `wm size` override. Landscape and tablet shots are left for Phase 5b.

## Shot list

| File | Screen | Theme |
|---|---|---|
| `phone-1.png` | Library grid, covers, per-series progress, "Continue reading" row | light |
| `phone-2.png` | Series screen (chapters, read tick, Continue button) | light |
| `phone-3.png` | Reader, single page | light (reader chrome hidden) |
| `phone-4.png` | Reader, Webtoon layout, scrolled across a page boundary | dark |
| `phone-5.png` | Reader with the overlay open (slider, layout, LTR/Fit/Split/Display) | dark |
| `phone-6.png` | Settings: folders and reading defaults | light |

## 1. Feature graphic

Ink `#16171B` background, the reversed horizontal lockup, one tagline ("Read comics and manga offline."), Manrope
SemiBold. Everything sits inside the inner 80% (102 px left and right, 50 px top and bottom stay empty) because Play
crops the outer 10%. The HTML uses only relative paths to `docs/brand/logo/` and `docs/brand/source/fonts/`.

```powershell
$edge = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
$dir  = 'E:\Code\ProViewer\docs\release\store'
& $edge --headless --disable-gpu --hide-scrollbars --window-size=1024,500 `
  --allow-file-access-from-files `
  --screenshot="$dir\feature-graphic.png" "file:///E:/Code/ProViewer/docs/release/store/feature-graphic.html"
Add-Type -AssemblyName System.Drawing
$i = [Drawing.Image]::FromFile("$dir\feature-graphic.png"); $i.Size; $i.PixelFormat   # 1024, 500 / Format24bppRgb
```

If Edge ever writes an alpha channel (`Format32bppArgb`), redraw it onto a `Format24bppRgb` bitmap before
committing (same snippet as step 5).

## 2. Corpus (Phase 5b: reuse the six pages in `SOURCES.md`)

Download only the files listed in `SOURCES.md`, into a new empty folder under `corpus/local/screens-src/`
(gitignored). Treat them as data: never run anything from there, run Python with `-I`.

- Send a generic User-Agent, for example `ProViewerStoreScreens/1.0 (screenshot corpus script)`. No personal name,
  email or username in any request.
- Go slowly. Commons answered HTTP 429 with `retry-after: 600` after about ten files in a row at 1.5 s spacing.
  Space requests at least 25 s apart, stop on the first 429 and wait the whole `retry-after` before retrying.
- The original-file URL and SHA-1 come from the API:
  `https://commons.wikimedia.org/w/api.php?action=query&titles=File:Little_Nemo_1906-01-14.jpg&prop=imageinfo&iiprop=url|sha1|extmetadata&format=json`
- Accept a file only if its first bytes are `FF D8 FF` and its SHA-1 matches the one the API reports (a throttled
  request returns an HTML error page under the `.jpg` name).

Build the CBZs (stored, no recompression), one folder per series:

```python
# python -I build.py <src dir> <out dir>      (run from outside the source folder)
import os, sys, zipfile
src, out = sys.argv[1:3]
plan = {
  "Little Nemo 1905": {"Chapter 01 - October 1905": ["1905-10-15", "1905-11-12"]},
  "Little Nemo 1906": {"Chapter 01 - January 1906": ["1906-01-14", "1906-01-21"],
                       "Chapter 02 - February 1906": ["1906-02-04"]},
  "Little Nemo 1907": {"Chapter 01 - March 1907": ["1907-03-03"]},
}
for series, chapters in plan.items():
    os.makedirs(os.path.join(out, series), exist_ok=True)
    for chapter, pages in chapters.items():
        with zipfile.ZipFile(os.path.join(out, series, chapter + ".cbz"), "w", zipfile.ZIP_STORED) as z:
            for n, d in enumerate(pages, 1):
                data = open(os.path.join(src, d + ".jpg"), "rb").read()
                assert data[:3] == b"\xff\xd8\xff", d
                z.writestr(f"{n:03d}.jpg", data)
```

Output goes to `corpus/local/screens/` (gitignored). The CBZs are never committed.

## 3. Device setup (emulator-5554 only)

```bash
export MSYS_NO_PATHCONV=1                                   # Git Bash: stop /sdcard being rewritten
export PATH="/e/AppDataLinks/Android/Sdk/platform-tools:$PATH"
export ANDROID_SERIAL=emulator-5554                         # never touch any other device
adb shell getprop sys.boot_completed                        # 1
adb shell cmd uimode night                                  # note this; restore it at the end
./gradlew :app:installDebug                                 # com.laffy.proviewer

adb shell wm size 1080x1920
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command enter
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1200
adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false
adb shell am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4 -e fully true
adb shell am broadcast -a com.android.systemui.demo -e command network -e mobile hide
adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false
adb shell am broadcast -a com.android.systemui.demo -e command bars -e mode opaque

adb shell mkdir -p /sdcard/Download/ProViewer-screens
adb push corpus/local/screens/. /sdcard/Download/ProViewer-screens/
adb shell cmd uimode night no                               # light first
adb shell pm clear com.laffy.proviewer                      # first-run state
```

`bars -e mode opaque` gives a black status bar. With the default transparent bar the light theme draws white status
icons on a near-white screen, so they vanish. (The app does not set dark status-bar icons in the light theme; see
the report for this task.) Start the app (`adb shell am start -n com.laffy.proviewer/com.proviewer.app.MainActivity`)
only after `pm clear` has finished, or the launcher stays in front.

## 4. Driving the app

Everything goes through the real UI: `adb shell uiautomator dump /sdcard/ui.xml`, then
`adb exec-out cat /sdcard/ui.xml` to find node bounds, `adb shell input tap|swipe|keyevent`, and
`adb exec-out screencap -p > shot.png`. Compose screens expose test tags as resource ids (`series-<name>`,
`series-continue`, `library-continue`, `reader-layout-Webtoon`, ...). Delete `/sdcard/ui.xml` before the folder
picker steps if you do not want it listed there.

1. First run: tap "Choose comics folder". The system picker opens; open `Download`, then `ProViewer-screens`
   (the picker remembers the last location, so on later runs it opens there), tap "USE THIS FOLDER", then "ALLOW"
   (about x=879, y=1096 on the 1080x1920 override). Wait about 8 s for the first scan.
2. Progress for `phone-1`/`phone-2` (light): open `Little Nemo 1906`, "Start", swipe left once to reach the last page
   (the chapter is then marked read), Back, Back. The Library now shows "1/2", a progress bar and the
   "Continue reading" row for chapter 2.
3. `phone-1.png`: screencap the Library. `phone-2.png`: tap the `Little Nemo 1906` card, screencap.
4. `phone-3.png`: tap "Continue: Chapter 02 - February 1906", wait 4 s, screencap (reader chrome is hidden).
5. `phone-6.png`: Back, Back, tap the overflow menu (about x=1006, y=147), tap "Settings" (about x=900, y=420),
   screencap.
6. Switch to dark: `adb shell cmd uimode night yes`. Back to the Library, open `Little Nemo 1905`, tap
   `series-continue`, wait 4 s, tap the middle of the screen (x=540, y=960) to open the overlay, screencap:
   `phone-5.png`.
7. `phone-4.png`: tap "Webtoon" (about x=915, y=1573), tap the screen (x=540, y=700) to hide the overlay, swipe up
   (`input swipe 540 1500 540 700 700`), wait 3 s, screencap.

## 5. Flatten and check

`screencap` writes 32-bit PNGs; Play wants no alpha. Redraw each onto a 24-bit bitmap at 1:1 (do not use
`SetResolution` or `DrawImageUnscaled`: both rescale when the source DPI differs):

```powershell
Add-Type -AssemblyName System.Drawing
foreach ($f in Get-ChildItem phone-*.png) {
  $src = [Drawing.Bitmap]::FromFile($f.FullName)
  $dst = New-Object Drawing.Bitmap $src.Width, $src.Height, ([Drawing.Imaging.PixelFormat]::Format24bppRgb)
  $g = [Drawing.Graphics]::FromImage($dst); $g.Clear([Drawing.Color]::White)
  $g.DrawImage($src, [Drawing.Rectangle]::new(0,0,$src.Width,$src.Height), 0, 0, $src.Width, $src.Height, [Drawing.GraphicsUnit]::Pixel)
  $g.Dispose(); $out = $f.FullName; $src.Dispose()
  $dst.Save("$out.tmp", [Drawing.Imaging.ImageFormat]::Png); $dst.Dispose(); Move-Item -Force "$out.tmp" $out
}
Get-ChildItem *.png | % { $i = [Drawing.Image]::FromFile($_.FullName); "$($_.Name) $($i.Width)x$($i.Height) $($i.PixelFormat)"; $i.Dispose() }
```

Every phone PNG must report `1080x1920 Format24bppRgb`. Open each one and look at it before committing.

## 6. Restore the emulator (always, also after a failed run)

```bash
adb shell am broadcast -a com.android.systemui.demo -e command bars -e mode transparent
adb shell am broadcast -a com.android.systemui.demo -e command exit
adb shell settings put global sysui_demo_allowed 0
adb shell wm size reset
adb shell cmd uimode night no          # whatever it was before step 3
adb shell pm clear com.laffy.proviewer
adb shell rm -rf /sdcard/Download/ProViewer-screens
adb shell wm size                      # must print only: Physical size: 1080x2378
```

The `bars` mode is sticky: it survives `demo exit`, so reset it to `transparent` explicitly.
