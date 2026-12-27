package com.ella.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small persistent, on-device diagnostic journal.
 * Entries are intentionally bounded so logging cannot grow without limit.
 */
object StudioDiagnostics {
    private const val PREFS = EllaStorageIds.diagnosticsPreferences
    private const val EVENT_LOG = "studio_event_log"
    private const val MAX_ENTRIES = 120
    private const val MAX_MESSAGE_LENGTH = 1400

    @Synchronized
    fun record(context: Context, category: String, message: String, commit: Boolean = false) {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val entries = try {
                JSONArray(prefs.getString(EVENT_LOG, "[]") ?: "[]")
            } catch (_: Throwable) {
                JSONArray()
            }
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            entries.put(
                JSONObject()
                    .put("time", timestamp)
                    .put("category", category.take(48))
                    .put("message", message.take(MAX_MESSAGE_LENGTH))
            )
            while (entries.length() > MAX_ENTRIES) entries.remove(0)
            val editor = prefs.edit().putString(EVENT_LOG, entries.toString())
            if (commit) editor.commit() else editor.apply()
        } catch (_: Throwable) {
            // Diagnostics must never interrupt the operation being observed.
        }
    }

    @Synchronized
    fun read(context: Context): String {
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val entries = JSONArray(prefs.getString(EVENT_LOG, "[]") ?: "[]")
            if (entries.length() == 0) return "Журнал пока пуст."
            val output = StringBuilder()
            for (index in 0 until entries.length()) {
                val entry = entries.optJSONObject(index) ?: continue
                if (output.isNotEmpty()) output.append("\n\n")
                output.append(entry.optString("time", "—"))
                    .append("  [")
                    .append(entry.optString("category", "EVENT"))
                    .append("]\n")
                    .append(entry.optString("message", ""))
            }
            output.toString().ifBlank { "Журнал пока пуст." }
        } catch (error: Throwable) {
            "Не удалось прочитать журнал: " + error.javaClass.simpleName + ": " + (error.message ?: "ошибка")
        }
    }

    @Synchronized
    fun clear(context: Context) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(EVENT_LOG)
                .remove("last_uncaught_crash")
                .apply()
        } catch (_: Throwable) {
            // Clearing diagnostics must not affect Studio.
        }
    }
}
