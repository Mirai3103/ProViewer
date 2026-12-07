# Store graphics: sources

Every comic page visible in `phone-1.png` to `phone-6.png` comes from *Little Nemo in Slumberland* by Winsor McCay
(New York Herald Sunday pages, 1905 to 1907), as scanned files on Wikimedia Commons. The strip is in the US public
domain (published before 1931). Nothing else copyrighted appears in the screenshots. The scans themselves are not in
this repository.

## Verification

On 2026-12-07 each file page was checked through the Commons API
(`action=query&prop=imageinfo&iiprop=url|size|mime|extmetadata|sha1`). For all six files:
`LicenseShortName` = `Public domain`, `UsageTerms` = `Public domain`, `Copyrighted` = `False`,
`Artist` = Winsor McCay, `Credit` (source) = archive.org, and `DateTimeOriginal` matches the date in the file name.
The downloaded bytes were checked as real JPEGs (magic bytes `FF D8 FF`) and their SHA-1 matched the SHA-1 Commons
reports for the file.

## Files used

| Commons file page | License tag | Original publication date | Author | Source | Size | SHA-1 |
|---|---|---|---|---|---|---|
| [Little Nemo 1905-10-15.jpg](https://commons.wikimedia.org/wiki/File:Little_Nemo_1905-10-15.jpg) | Public domain | 1905-10-15 | Winsor McCay | archive.org | 1740x2376 | `e0f51fa5dc8726386ae9608a8664aaa4abe16e27` |
| [Little Nemo 1905-11-12.jpg](https://commons.wikimedia.org/wiki/File:Little_Nemo_1905-11-12.jpg) | Public domain | 1905-11-12 | Winsor McCay | archive.org | 1775x2427 | `eff09b25cf386ec1aa2ba952029d1fd789cb7100` |
| [Little Nemo 1906-01-14.jpg](https://commons.wikimedia.org/wiki/File:Little_Nemo_1906-01-14.jpg) | Public domain | 1906-01-14 | Winsor McCay | archive.org | 1736x2320 | `e036ea4f7ab0450503ade192933fb5c3689339f6` |
| [Little Nemo 1906-01-21.jpg](https://commons.wikimedia.org/wiki/File:Little_Nemo_1906-01-21.jpg) | Public domain | 1906-01-21 | Winsor McCay | archive.org | 1752x2320 | `6cdf31429a5908ba830b57743bf6200e7338014a` |
| [Little Nemo 1906-02-04.jpg](https://commons.wikimedia.org/wiki/File:Little_Nemo_1906-02-04.jpg) | Public domain | 1906-02-04 | Winsor McCay | archive.org | 1760x2304 | `5cce53418013bedea32526bc2a3ae8b083d25b13` |
| [Little Nemo 1907-03-03.jpg](https://commons.wikimedia.org/wiki/File:Little_Nemo_1907-03-03.jpg) | Public domain | 1907-03-03 | Winsor McCay | archive.org | 1777x2318 | `0b288f48a6c191cae9ab3a625b45855f8187aabb` |

How the pages are grouped into the three CBZ "series" folders the app scans (names are arbitrary):

| Series folder | Chapter file | Pages |
|---|---|---|
| `Little Nemo 1905` | `Chapter 01 - October 1905.cbz` | 1905-10-15, 1905-11-12 |
| `Little Nemo 1906` | `Chapter 01 - January 1906.cbz` | 1906-01-14, 1906-01-21 |
| `Little Nemo 1906` | `Chapter 02 - February 1906.cbz` | 1906-02-04 |
| `Little Nemo 1907` | `Chapter 01 - March 1907.cbz` | 1907-03-03 |

## Pages looked at and left out

Thirteen further 1906 to 1908 pages were downloaded and also carry the public-domain tag, but many of them
show McCay's "Imp" and similar characters, which are period racial caricatures. Those pages were not used in any
screenshot or cover.
The six pages above were checked panel by panel for such figures. Two more 1905 files (1905-11-05, 1905-12-24) were
cut off during download (SHA-1 mismatch) and were not used. Whoever retakes the screenshots should keep to the six
pages above, or review any new page the same way before it appears in a store image.

## Other assets

- `feature-graphic.png` is rendered from `feature-graphic.html` and uses only the ProViewer lockup
  (`docs/brand/logo/proviewer-horizontal-reversed.svg`) and the Manrope font (`docs/brand/source/fonts/Manrope.ttf`,
  SIL OFL).
- App UI in the phone shots is ProViewer itself (debug build, applicationId `com.laffy.proviewer`).
