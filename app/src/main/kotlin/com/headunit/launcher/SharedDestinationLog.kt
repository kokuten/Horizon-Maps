package com.headunit.launcher

import android.content.Context

/** A short, separate trace of destinations handed over by other apps and the route endpoints they produce. */
object SharedDestinationLog {
    private const val KEY = "shared_destination_log"
    private const val MAX_CHARS = 12000

    fun note(ctx: Context, what: String) {
        try {
            val stamp = java.text.SimpleDateFormat("dd MMM HH:mm:ss", java.util.Locale.UK).format(java.util.Date())
            val prefs = ctx.getSharedPreferences("diag", Context.MODE_PRIVATE)
            val old = prefs.getString(KEY, "").orEmpty()
            val entry = "$stamp · $what"
            prefs.edit().putString(KEY, (old + if (old.isBlank()) entry else "\n" + entry).takeLast(MAX_CHARS)).apply()
        } catch (_: Throwable) { }
    }

    fun text(ctx: Context): String =
        ctx.getSharedPreferences("diag", Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
}
