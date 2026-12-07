# Uploaded versions

One row per build the owner has confirmed uploaded to Play Console. `scripts/build-release.ps1`
reads the largest `versionCode` here and refuses to build a `versionCode` that is not higher.
Add a row only after an upload is confirmed.

| versionCode | versionName | date | track | notes |
|-------------|-------------|------|-------|-------|
