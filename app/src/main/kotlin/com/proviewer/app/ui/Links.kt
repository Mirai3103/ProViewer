package com.proviewer.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/** The published privacy policy (served from `site/` through GitHub Pages). */
const val PRIVACY_POLICY_URL = "https://mirai3103.github.io/ProViewer/privacy.html"

/** An intent that opens the privacy policy in the user's browser. */
fun privacyPolicyIntent(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL))

/**
 * Opens the privacy policy in a browser. Returns false, without throwing, when no app can handle
 * the link (a device with no browser), so the caller can tell the user instead of crashing.
 *
 * Requires an Activity context: no FLAG_ACTIVITY_NEW_TASK is added to the intent, so calling it
 * on an application context throws instead of launching.
 */
fun Context.openPrivacyPolicy(): Boolean = try {
    startActivity(privacyPolicyIntent())
    true
} catch (_: ActivityNotFoundException) {
    false
}
