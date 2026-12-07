# Release signing

ProViewer ships to Google Play as an AAB signed with an **upload key**. With Play App Signing,
Google holds the actual app-signing key; the upload key only proves that an upload comes from us.

## How the key was made

- Created on 2026-12-07 by `scripts/new-upload-key.ps1` (decision G7), run exactly once.
- Keystore: PKCS12, RSA 4096, validity 10000 days, alias `proviewer-upload`,
  subject `CN=ProViewer Upload`.
- Certificate SHA-256 fingerprint (register this in Play Console if it asks):
  `9E:13:09:BA:61:CF:E1:18:2C:D2:EA:C5:61:85:D1:CD:44:24:9F:E6:BD:0F:D7:16:13:F3:B1:18:81:13:56:E1`
- Stored in Bitwarden Secrets Manager, project `876ff2b2-dfa0-4330-a0c4-b4fd00949b01`, as four secrets:
  - `PROVIEWER_UPLOAD_KEYSTORE_B64` (the keystore file, base64)
  - `PROVIEWER_UPLOAD_STORE_PASSWORD`
  - `PROVIEWER_UPLOAD_KEY_ALIAS`
  - `PROVIEWER_UPLOAD_KEY_PASSWORD`

  The store and key passwords are the same value: a PKCS12 keystore ignores a separate key
  password, so the script generates one password and stores it under both names.
- Nothing is kept on disk. `scripts/build-release.ps1` decodes the keystore to a temp file under
  `$env:TEMP`, passes it to Gradle through the `PV_UPLOAD_*` environment variables of that one
  process, and deletes the file and the variables afterwards. With no `PV_UPLOAD_*` set, the
  `release` build type stays unsigned.

## Building a release

1. Bump `versionCode` (and `versionName` if needed) in `app/build.gradle.kts`.
2. `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/build-release.ps1`
   (needs `bws`, `BWS_ACCESS_TOKEN` and `ANDROID_HOME` or `ANDROID_SDK_ROOT`).
3. Upload `app/build/outputs/bundle/release/app-release.aab` to Play Console.
4. After the upload is confirmed, add a row to `docs/release/versions.md`; the script refuses a
   `versionCode` that is not higher than the largest one listed there.

## Offline backup (owner)

Keep a copy of the four secrets outside Bitwarden Secrets Manager (password manager or offline
media), so that losing the `bws` project does not lose the key:

1. List the secret ids and names only (no values):
   `(bws secret list 876ff2b2-dfa0-4330-a0c4-b4fd00949b01 -o json | ConvertFrom-Json) | Where-Object key -like 'PROVIEWER_UPLOAD_*' | Select-Object id,key`
   (The parentheses matter: on Windows PowerShell 5.1 `ConvertFrom-Json` hands the whole array down
   as one object, and without them the filter prints nothing.)
   Never run `bws secret list ... -o json` without that filter: the raw output prints the values
   of every secret in the shared project.
2. For each id: `bws secret get <id>`, and store the `value` under the secret's key name. Run this
   only in a plain terminal that is not recorded (not inside an AI/agent session, no transcript),
   or redirect each value straight to a file on the offline backup media.
3. To restore the keystore file from the backup: base64-decode `PROVIEWER_UPLOAD_KEYSTORE_B64`
   into a `.jks` file. Never commit it.

## If the upload key is lost

Play App Signing keeps the app signing key, so the app is not lost. In Play Console open
the app-signing settings (App integrity) and request an upload key reset: generate a
new keystore (`scripts/new-upload-key.ps1` refuses while the old secrets exist, so remove or
rename them in `bws` first), export its certificate as PEM, and upload that to the request.
Google enables the new upload key after review (typically a couple of days). Uploads with the
old key stop working once the reset takes effect.

## Native debug symbols

Not shipped in 5a. Play Console warns that the bundle contains native code without debug
symbols; that warning is accepted. Revisit when native crash stacks are needed (then upload
symbols from the Rust core build, or enable the AGP native symbol table).
