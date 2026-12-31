package com.ella.ai

import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Vision-based semantic naming and per-part Dishonored art direction. */
internal object HunyuanArtDirector {
    const val STYLE_SUFFIX = "В ХУДОЖЕСТВЕННОМ ДИЗАЙН СТИЛЕ DISHONORED"
    private val allowedMaterials = setOf("wood", "wall", "fabric", "metal", "brass", "ivory",
        "green", "red", "blue", "white", "black", "yellow", "purple", "orange", "pink",
        "brown", "gray", "silver", "gold", "teal", "cream", "glow")

    data class PartStyle(
        val segmentId: Int,
        val name: String,
        val role: String,
        val material: String,
        val color: String,
        val wear: Float,
        val description: String
    )

    data class Plan(val category: String, val parts: List<PartStyle>, val provider: String)

    fun analyze(prompt: String, reference: Bitmap, preview: Bitmap, segments: List<MeshSemanticSegmenter.Segment>,
                 groqKey: String, openRouterKey: String): Plan {
        require(groqKey.isNotBlank() || openRouterKey.isNotBlank()) {
            "Для смыслового распознавания частей и художественного плана добавь Groq или OpenRouter API key в настройки Ella."
        }
        fun encodeImage(source: Bitmap, maxSide: Int): String {
            val factor = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height).toFloat())
            val scaled = if (factor < 1f) Bitmap.createScaledBitmap(source,
                (source.width * factor).toInt().coerceAtLeast(1),
                (source.height * factor).toInt().coerceAtLeast(1), true) else source
            try {
                val bytes = ByteArrayOutputStream().use { out ->
                    require(scaled.compress(Bitmap.CompressFormat.JPEG, 84, out)) { "Не удалось подготовить изображение для vision-модели." }
                    out.toByteArray()
                }
                require(bytes.size <= 2 * 1024 * 1024) { "Изображение для vision-модели превышает 2 МБ." }
                return Base64.encodeToString(bytes, Base64.NO_WRAP)
            } finally { if (scaled !== source && !scaled.isRecycled) scaled.recycle() }
        }
        val referenceEncoded = encodeImage(reference, 1024)
        val segmentationEncoded = encodeImage(preview, 1280)
        val segmentList = segments.joinToString("\n") {
            "ID=" + it.id + "; triangles=" + it.triangleCount + "; centerXYZ=" +
                it.centroid.joinToString(",") { n -> "%.3f".format(java.util.Locale.US, n) }
        }
        val system = """
Ты — художественный директор и специалист по распознаванию 3D-деталей в ELLA ENGINE.
Рассмотри приложенную двухракурсную карту P3-SAM. Цвета и номера ID в легенде однозначно соответствуют сегментам. Назови каждый сегмент по его видимой функции, не угадывай невидимые элементы и не объединяй разные ID. Если часть не удаётся определить, назови её нейтрально по форме/положению.
Верни только JSON: {"category":"character|prop|environment","parts":[{"segment_id":0,"name":"короткое русское имя","role":"семантическая роль","material":"wood|wall|fabric|metal|brass|ivory|green|red|blue|white|black|yellow|purple|orange|pink|brown|gray|silver|gold|teal|cream|glow","color":"#RRGGBB","wear":0.0,"description":"короткая причина выбора"}]}.
Для каждой детали назначь отдельный материал/цвет, согласованный с её функцией. Визуальный язык: мрачный hand-painted арт, выразительные силуэты, приглушённые тёплые/холодные палитры, ручная окраска, патина, деликатный износ, живописные светлые кромки, контраст материалов. Не копируй конкретные игровые ассеты.
Не меняй геометрию, не выдумывай физические параметры, не утверждай что создал текстуры, которых ещё нет.
$STYLE_SUFFIX
""".trimIndent()
        val userText = "Исходный запрос пользователя: " + prompt.take(1200) +
            "\n\nСегменты, которые обязательно нужно обработать:\n" + segmentList +
            "\n\nВерни ровно одну запись на каждый ID, без пропусков и дубликатов. " + STYLE_SUFFIX
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", userText +
                "\n\nИзображение 1 — исходный PNG пользователя. Изображение 2 — многовидовая карта P3-SAM с ID сегментов."))
            .put(JSONObject().put("type", "image_url").put("image_url",
                JSONObject().put("url", "data:image/jpeg;base64," + referenceEncoded)))
            .put(JSONObject().put("type", "image_url").put("image_url",
                JSONObject().put("url", "data:image/jpeg;base64," + segmentationEncoded)))
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", content))
        val failures = mutableListOf<String>()
        val providers = mutableListOf<Triple<String, String, String>>()
        if (groqKey.isNotBlank()) providers.add(Triple("Groq", "https://api.groq.com/openai/v1/chat/completions", groqKey))
        if (openRouterKey.isNotBlank()) providers.add(Triple("OpenRouter", "https://openrouter.ai/api/v1/chat/completions", openRouterKey))
        for ((name, endpoint, key) in providers) {
            try {
                val model = if (name == "Groq") "qwen/qwen3.8-27b" else "openrouter/free"
                val body = JSONObject().put("model", model).put("messages", messages)
                    .put("temperature", 0.15).put("max_tokens", 2600)
                if (name == "Groq") {
                    body.put("max_completion_tokens", 2600)
                    body.remove("max_tokens")
                }
                val connection = URL(endpoint).openConnection() as HttpURLConnection
                val response = try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 20000
                    connection.readTimeout = 120000
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.setRequestProperty("Authorization", "Bearer " + key)
                    if (name == "OpenRouter") {
                        connection.setRequestProperty("HTTP-Referer", "https://github.com/Miclassic/EllaEngine")
                        connection.setRequestProperty("X-Title", "Ella Engine")
                    }
                    connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(180000) }.orEmpty()
                    if (code !in 200..299) error(name + " HTTP " + code + ": " + raw.take(450))
                    raw
                } finally { connection.disconnect() }
                val root = JSONObject(response)
                val message = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                    ?: error(name + " вернул ответ без choices[0].message.")
                val rawContent = message.opt("content")
                val text = when (rawContent) {
                    is String -> rawContent
                    is JSONArray -> (0 until rawContent.length()).mapNotNull { i ->
                        rawContent.optJSONObject(i)?.optString("text")?.takeIf { it.isNotBlank() }
                    }.joinToString("\n")
                    else -> ""
                }
                val json = extractJson(text)
                val parsed = JSONObject(json)
                val category = parsed.optString("category", "prop").lowercase()
                    .takeIf { it in setOf("character", "prop", "environment") } ?: "prop"
                val rawParts = parsed.optJSONArray("parts") ?: error(name + " не вернул массив parts.")
                val byId = segments.associateBy { it.id }
                val styles = linkedMapOf<Int, PartStyle>()
                for (i in 0 until rawParts.length()) {
                    val item = rawParts.optJSONObject(i) ?: continue
                    val id = item.optInt("segment_id", Int.MIN_VALUE)
                    if (id !in byId || id in styles) continue
                    val material = item.optString("material", "metal").lowercase().takeIf { it in allowedMaterials } ?: "metal"
                    val color = item.optString("color", "#777777").uppercase()
                        .takeIf { Regex("^#[0-9A-F]{6}$").matches(it) } ?: "#777777"
                    styles[id] = PartStyle(id,
                        item.optString("name", "Деталь " + id).trim().take(48).ifBlank { "Деталь " + id },
                        item.optString("role", "part").trim().take(32).ifBlank { "part" },
                        material, color,
                        item.optDouble("wear", 0.35).toFloat().coerceIn(0f, 1f),
                        item.optString("description", "").take(220))
                }
                require(styles.size >= (segments.size * 2 / 3).coerceAtLeast(1)) {
                    name + " распознал только " + styles.size + " из " + segments.size + " сегментов; недостаточно для безопасного художественного назначения."
                }
                segments.forEach { segment ->
                    if (segment.id !in styles) styles[segment.id] = PartStyle(
                        segment.id, "Деталь " + segment.id, "part", "metal", "#777777", 0.35f,
                        "Сегмент не удалось уверенно классифицировать; применён нейтральный материал."
                    )
                }
                return Plan(category, styles.values.toList(), name)
            } catch (error: Exception) {
                failures.add(name + ": " + (error.message ?: error.javaClass.simpleName).take(350))
            }
        }
        throw IllegalStateException("Не удалось получить художественный план от Groq/OpenRouter. " + failures.joinToString(" | "))
    }

    private fun extractJson(text: String): String {
        val start = text.indexOf('{')
        require(start >= 0) { "Модель не вернула JSON художественного плана." }
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') inString = false
            } else when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        error("JSON художественного плана оборван или повреждён.")
    }

    fun toManifest(plan: Plan): JSONObject = JSONObject()
        .put("category", plan.category)
        .put("provider", plan.provider)
        .put("style", STYLE_SUFFIX)
        .put("parts", JSONArray().apply {
            plan.parts.forEach { p ->
                put(JSONObject().put("segment_id", p.segmentId).put("name", p.name)
                    .put("role", p.role).put("material", p.material).put("color", p.color)
                    .put("wear", p.wear).put("description", p.description))
            }
        })
}