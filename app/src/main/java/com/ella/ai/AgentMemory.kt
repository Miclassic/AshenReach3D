package com.ella.ai

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.util.Locale

/**
 * Durable agent knowledge, deliberately separate from chat history.
 * Only verified entries are injected into future prompts. Model suggestions remain candidates.
 */
class AgentMemory(context: Context) : SQLiteOpenHelper(context.applicationContext, EllaStorageIds.memoryDatabase, null, 1) {
    data class Entry(
        val id: Long,
        val category: String,
        val content: String,
        val sources: String,
        val confidence: Double,
        val status: String
    )

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE knowledge (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                category TEXT NOT NULL,
                content TEXT NOT NULL,
                normalized TEXT NOT NULL UNIQUE,
                sources TEXT NOT NULL DEFAULT '',
                confidence REAL NOT NULL DEFAULT 0,
                status TEXT NOT NULL CHECK(status IN ('candidate','verified','rejected')),
                created_at INTEGER NOT NULL,
                last_used_at INTEGER NOT NULL DEFAULT 0,
                use_count INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX knowledge_status_idx ON knowledge(status)")
        seedCoreKnowledge(db)
    }


    private fun seedCoreKnowledge(db: SQLiteDatabase) {
        val facts = listOf(
            "mesh" to "Треугольная грань задаётся тремя индексами вершин; индексы должны быть целыми, находиться в диапазоне массива вершин и не образовывать треугольники нулевой площади.",
            "mesh" to "Для замкнутой ориентируемой поверхности согласованный порядок обхода вершин определяет направление нормалей; перепутанный winding приводит к перевёрнутым граням и проблемам back-face culling.",
            "mesh" to "Нормали описывают направление поверхности и должны быть нормализованы; при неравномерном масштабировании нормали преобразуют обратной транспонированной матрицей модели.",
            "topology" to "У замкнутой двухмногообразной сетки каждое ребро принадлежит ровно двум граням; открытые границы допустимы только если они задуманы.",
            "uv" to "UV-развёртка сопоставляет вершинам координаты текстуры; на швах одну геометрическую позицию часто приходится дублировать с разными UV.",
            "materials" to "В metallic-roughness PBR metallic задаёт металлический характер материала, roughness управляет шириной и размытием бликов; это разные параметры и их нельзя подменять цветом.",
            "modeling" to "Сложный предмет следует разбивать на логические компоненты с независимой геометрией и трансформациями, если детали должны редактироваться отдельно.",
            "modeling" to "Один референс показывает только один ракурс; скрытые стороны и внутреннее устройство нельзя объявлять установленными фактами без дополнительных источников.",
            "validation" to "Перед загрузкой меша проверяют конечность координат, диапазоны индексов, вырожденные треугольники, согласованность размеров нормалей и UV.",
            "workflow" to "Надёжный цикл процедурного моделирования: определить размеры и компоненты, построить геометрию, проверить топологию и нормали, назначить UV и материалы, затем оценить результат."
        )
        facts.forEach { (category, content) ->
            val normalized = content.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            val values = ContentValues().apply {
                put("category", category); put("content", content); put("normalized", normalized)
                put("sources", "Встроенная проверенная база инженерных принципов")
                put("confidence", 1.0); put("status", "verified"); put("created_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("knowledge", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** Ingests only compact reusable facts; raw dialogue and unverified claims are never stored. */
    fun ingestCandidates(items: JSONArray?, researchedContext: String): Int {
        if (items == null || researchedContext.isBlank()) return 0
        val db = writableDatabase
        var saved = 0
        for (i in 0 until minOf(items.length(), 8)) {
            val item = items.optJSONObject(i) ?: continue
            val content = item.optString("content").trim().replace(Regex("\\s+"), " ")
            if (content.length !in 30..600) continue
            val category = item.optString("category", "general").lowercase(Locale.ROOT)
                .filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(32).ifBlank { "general" }
            val confidence = item.optDouble("confidence", 0.0).coerceIn(0.0, 1.0)
            val urls = item.optJSONArray("source_urls") ?: JSONArray()
            val validSources = LinkedHashSet<String>()
            for (j in 0 until minOf(urls.length(), 5)) {
                val url = urls.optString(j)
                if (url.startsWith("https://") && researchedContext.contains(url, ignoreCase = true)) {
                    try { validSources.add(URL(url).host.lowercase(Locale.ROOT)) } catch (_: Exception) { }
                }
            }
            if (validSources.isEmpty()) continue
            val verified = validSources.size >= 2 && confidence >= 0.85
            val normalized = content.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            if (normalized.length < 24) continue
            val values = ContentValues().apply {
                put("category", category)
                put("content", content)
                put("normalized", normalized)
                put("sources", validSources.joinToString(", "))
                put("confidence", confidence)
                put("status", if (verified) "verified" else "candidate")
                put("created_at", System.currentTimeMillis())
            }
            val inserted = db.insertWithOnConflict("knowledge", null, values, SQLiteDatabase.CONFLICT_IGNORE)
            if (inserted != -1L) saved++
        }
        return saved
    }

    /**
     * Stores a fact only after an explicit user command such as "Запомни: ...".
     * The user's own stated preference is authoritative for their workflow, but is
     * kept separately from externally researched engineering facts.
     */
    fun rememberUserFact(content: String, category: String = "user_preference"): Boolean {
        val normalizedContent = content.trim().replace(Regex("\\s+"), " ")
        if (normalizedContent.length !in 8..500) return false
        if (Regex("(?iu)(api[_ -]?key|bearer\\s+[a-z0-9._-]{12,}|парол[ья]|password|секретн(ый|ого) ключ)").containsMatchIn(normalizedContent)) {
            return false
        }
        val normalized = normalizedContent.lowercase(Locale.ROOT)
            .replace(Regex("[^\\\\p{L}\\\\p{N}]+"), " ").trim()
        if (normalized.length < 8) return false
        val safeCategory = category.lowercase(Locale.ROOT)
            .filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(32).ifBlank { "user_preference" }
        val values = ContentValues().apply {
            put("category", safeCategory)
            put("content", normalizedContent)
            put("normalized", normalized)
            put("sources", "Явная команда пользователя в чате Ella")
            put("confidence", 1.0)
            put("status", "verified")
            put("created_at", System.currentTimeMillis())
        }
        val result = writableDatabase.insertWithOnConflict(
            "knowledge", null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
        return result != -1L
    }

    /** Retrieves only multi-source verified facts and explicitly user-confirmed preferences. */
    fun recall(query: String, limit: Int = 8): String {
        val tokens = query.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .split(" ").filter { it.length >= 2 }.distinct().take(12)
        if (tokens.isEmpty()) return ""
        val rows = readableDatabase.rawQuery(
            "SELECT id, category, content, sources, confidence FROM knowledge WHERE status='verified' ORDER BY confidence DESC, use_count DESC LIMIT 300",
            null
        )
        val ranked = mutableListOf<Pair<Int, Entry>>()
        rows.use {
            while (it.moveToNext()) {
                val entry = Entry(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getDouble(4), "verified")
                val haystack = (entry.category + " " + entry.content).lowercase(Locale.ROOT)
                val score = tokens.count { token -> haystack.contains(token) }
                if (score > 0) ranked.add(score to entry)
            }
        }
        val selected = ranked.sortedByDescending { it.first }.take(limit.coerceIn(1, 10)).map { it.second }
        if (selected.isEmpty()) return ""
        val now = System.currentTimeMillis()
        val update = writableDatabase
        selected.forEach { entry ->
            update.execSQL("UPDATE knowledge SET last_used_at=?, use_count=use_count+1 WHERE id=?", arrayOf(now, entry.id))
        }
        return buildString {
            appendLine("ПРОВЕРЕННАЯ ДОЛГОВРЕМЕННАЯ ПАМЯТЬ ЭЛЛЫ (используй только если относится к задаче):")
            selected.forEachIndexed { index, entry ->
                appendLine("${index + 1}. [${entry.category}] ${entry.content}")
                appendLine("Источники: ${entry.sources}")
            }
            append("Это накопленные знания, а не история чата. Если новые данные им противоречат, укажи конфликт и не перезаписывай память молча.")
        }
    }


    /** Records only tool operations that Studio actually applied in full, not subjective model quality. */
    fun recordSuccessfulSceneActions(actions: JSONArray, appliedCount: Int) {
        if (actions.length() == 0 || appliedCount != actions.length()) return
        val supported = setOf("add_object", "procedural_mesh", "set_mesh", "set_material", "transform_object", "select_object", "rename_object", "delete_object", "set_camera")
        val facts = LinkedHashSet<String>()
        for (i in 0 until actions.length()) {
            val action = actions.optJSONObject(i) ?: return
            val type = action.optString("type")
            if (type !in supported) return
            val shape = action.optString("shape").takeIf { type == "procedural_mesh" && it.isNotBlank() }
            facts.add(if (shape != null) "$type/$shape" else type)
        }
        val db = writableDatabase
        facts.forEach { operation ->
            val content = "В текущей версии ELLA ENGINE Studio полностью и без ошибки применил операцию $operation. Это подтверждает рабочий формат вызова, но не подтверждает художественное качество или точность результата."
            val normalized = content.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            val values = ContentValues().apply {
                put("category", "execution")
                put("content", content)
                put("normalized", normalized)
                put("sources", "Фактический результат EngineStudioActivity: все действия плана применены")
                put("confidence", 1.0)
                put("status", "verified")
                put("created_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("knowledge", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    fun candidates(): List<Entry> {
        val result = mutableListOf<Entry>()
        readableDatabase.rawQuery(
            "SELECT id, category, content, sources, confidence, status FROM knowledge WHERE status='candidate' ORDER BY created_at DESC LIMIT 50",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(
                Entry(cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getDouble(4), cursor.getString(5))
            )
        }
        return result
    }

    fun verifiedCount(): Int = count("verified")
    fun candidateCount(): Int = count("candidate")

    fun approve(id: Long) {
        writableDatabase.execSQL("UPDATE knowledge SET status='verified' WHERE id=? AND status='candidate'", arrayOf(id))
    }

    fun reject(id: Long) {
        writableDatabase.execSQL("UPDATE knowledge SET status='rejected' WHERE id=? AND status='candidate'", arrayOf(id))
    }

    private fun count(status: String): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM knowledge WHERE status=?", arrayOf(status)).use {
            return if (it.moveToFirst()) it.getInt(0) else 0
        }
    }
}
