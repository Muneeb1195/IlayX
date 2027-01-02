package com.bennybar.luli_for_reddit.core

import java.util.Locale

/** Compact formatting helpers for scores, counts and relative time. */
fun compactNumber(n: Int): String = compactNumber(n.toLong())

fun compactNumber(n: Long): String = when {
    n >= 1_000_000_000L -> String.format(Locale.US, "%.1fB", n / 1_000_000_000.0)
    n >= 1_000_000L -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
    n >= 1_000L -> String.format(Locale.US, "%.1fk", n / 1_000.0)
    else -> n.toString()
}

fun formatCount(n: Long): String = compactNumber(n)
fun formatCount(n: Int): String = compactNumber(n.toLong())

/** "5m ago", "3h ago"… or "just now", for running text. */
fun timeAgoPhrase(epochMillis: Long): String = timeAgo(epochMillis).let { if (it == "now") "just now" else "$it ago" }

/** Relative timestamp accepting either epoch seconds (Double) or epoch millis (Long). */
fun relativeTime(epochSeconds: Double): String = timeAgo((epochSeconds * 1000.0).toLong())
fun relativeTime(epochMillis: Long): String = timeAgo(epochMillis)

/** "5m", "3h", "2d", "4mo", "1y" or "now" since [epochMillis] (UTC). */
fun timeAgo(epochMillis: Long): String {
    if (epochMillis <= 0L) return ""
    val diff = (System.currentTimeMillis() - epochMillis).coerceAtLeast(0L)
    val minutes = diff / 60_000
    val hours = minutes / 60
    val days = hours / 24
    return when {
        days >= 365 -> "${days / 365}y"
        days >= 30 -> "${days / 30}mo"
        days >= 1 -> "${days}d"
        hours >= 1 -> "${hours}h"
        minutes >= 1 -> "${minutes}m"
        else -> "now"
    }
}
