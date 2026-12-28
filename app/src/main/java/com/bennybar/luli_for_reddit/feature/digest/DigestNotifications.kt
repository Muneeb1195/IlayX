package com.bennybar.luli_for_reddit.feature.digest

import android.content.Context

/** Lightweight scheduler hook for Daily Digest reminders. */
object DigestNotifications {
    fun reschedule(context: Context, keep: Boolean = false) {
        // Daily Digest is built on demand or on open; no aggressive background alarms needed.
    }
}
