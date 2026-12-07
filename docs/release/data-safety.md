# Play Console: Data safety answers

Answers for App content, Data safety. They must stay consistent with the privacy policy
(`site/privacy.html`, published at the URL below). Re-check this file whenever a permission, SDK
or feature that touches the network or user data is added.

Privacy policy URL: `https://mirai3103.github.io/ProViewer/privacy.html`

## Why the answers are "No"

- The app declares no `INTERNET` permission, so it cannot transmit anything off the device.
- No analytics, advertising, crash-reporting or other third-party SDK that sends data.
- No accounts and no sign-in.
- It reads only the files and folders the user picks (system picker, or "Open with" from another
  app). The library index, reading progress, settings and cover thumbnails stay on the device and
  are removed on uninstall.

## Answers

| Question | Answer |
|----------|--------|
| Does your app collect or share any of the required user data types? | **No** |
| Is all of the user data collected by your app encrypted in transit? | Not applicable: no data is collected or transmitted. Play hides this question once the first answer is "No". |
| Do you provide a way for users to request that their data is deleted? | Not applicable: no data leaves the device. Play hides this question once the first answer is "No". Uninstalling the app removes everything it stored. |
| Data types (location, personal info, financial, health, messages, photos and videos, audio, files and docs, calendar, contacts, app activity, web browsing, app info and performance, device or other IDs) | None collected, none shared |
| Privacy policy URL | `https://mirai3103.github.io/ProViewer/privacy.html` |

The privacy policy must be reachable (GitHub Pages enabled) before this form is submitted; Play
checks the URL.

## Note on files opened by the user

Reading a file the user chose is on-device processing and is not "collection" under the Data
safety definitions: the content is never sent off the device.
