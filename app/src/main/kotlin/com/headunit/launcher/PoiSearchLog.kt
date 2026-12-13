package com.headunit.launcher

import android.content.Context

/**
 * Dedicated diagnostics for structured POI searches. Kept separately from GuideLog because
 * raw provider responses can span many lines and would otherwise evict the query trace.
 */
object PoiSearchLog {
    private const val KEY = "poi_search_log"
    private const val MAX_CHARS = 18000

    fun note(ctx: Context, what: String) {
        try {
            val stamp = java.text.SimpleDateFormat("dd MMM HH:mm:ss", java.util.Locale.UK)
                .format(java.util.Date())
            val prefs = ctx.getSharedPreferences("diag", Context.MODE_PRIVATE)
            val old = prefs.getString(KEY, "").orEmpty()
            val entry = "$stamp · $what"
            prefs.edit().putString(KEY, (old + if (old.isBlank()) entry else "\n" + entry).takeLast(MAX_CHARS)).apply()
        } catch (_: Throwable) { }
    }

    fun text(ctx: Context): String =
        ctx.getSharedPreferences("diag", Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
}
