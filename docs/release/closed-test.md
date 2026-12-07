# Closed test and production access

A new personal developer account must run a closed test with at least 12 testers opted in for
14 continuous days before it can apply for production access. This file is the checklist.

## What the owner does in Play Console

1. Testing, Closed testing, **Create track** (or use the default "Closed testing - Alpha").
2. Testers tab: create an email list (for example "ProViewer testers") with **at least 12
   Google account emails**; aim for 15 to 20 so a few drop-outs do not break the count. Add the
   list to the track.
3. Countries/regions: pick where testers live.
4. Releases tab: **Create new release**, upload `app/build/outputs/bundle/release/app-release.aab`
   (see `README.md` for how it is built), fill the release notes, review and roll out.
5. Wait for the review (testing tracks are usually quick). Then on the Testers tab copy the
   **opt-in link** ("Join on the web" or "Join on Android") and send it to the testers.
6. After the upload is confirmed, add a row to `versions.md`.

Play Console menu names change from time to time; follow the same intent if a label differs.

## What a tester does

1. Open the opt-in link while signed in to the Google account that is on the list.
2. Tap **Become a tester** (opt in).
3. Tap the Play Store link on that page and **install ProViewer from Google Play**.
4. **Keep it installed for the whole 14 days**; opening it now and then is welcome but not
   required. Play counts testers who stay opted in, and an uninstalled app may not count as
   active testing.
5. Optional: send feedback to `huuhoang.dev@gmail.com`.

Tester note (Vietnamese, to paste into a message):

> Mình đang thử nghiệm ProViewer (ứng dụng đọc truyện tranh/manga) trên Google Play. Nhờ bạn
> mở link này bằng đúng tài khoản Google đã gửi cho mình, bấm "Trở thành người thử nghiệm",
> rồi cài ứng dụng từ Google Play và **giữ nguyên trên máy 14 ngày liên tục** (đừng gỡ). Mở ra
> dùng thử vài lần và góp ý cho mình thì càng tốt. Cảm ơn bạn nhiều!
> Link: `<opt-in link>`

## 14-day clock

Play requires 12 testers opted in for 14 continuous days. The clock runs while the required
number of testers stay opted in; dropping below 12 can reset it, so watch the tester count.

| Item | Value |
|------|-------|
| Closed test start date (12th tester opted in) | _(fill in)_ |
| Earliest production-access date (start + 14 days) | _(fill in)_ |
| Testers opted in | _(fill in)_ |
| Notes | |

## Production access

After 14 days with 12 or more opted-in testers:

1. Dashboard, **Apply for production** (or "Production access").
2. Answer the questions about the closed test: how recruiting testers went, what feedback was
   received and what changed because of it. Be specific and honest.
3. Wait for Google to review the application (typically a few days). When approved, Production,
   **Create new release**. The production build is versionName 1.0.0. Play rejects a re-upload of
   an AAB with a `versionCode` it has already seen, so do not upload the same file again: if the
   latest closed-test build already has versionName 1.0.0, promote it (or add it from the app
   bundle library) to production; otherwise bump `versionCode`, set `versionName` to 1.0.0, rebuild
   with `scripts/build-release.ps1` and upload that AAB. Then roll out.
4. Add the production row to `versions.md`.
