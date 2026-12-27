package com.ella.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL

/** Wikimedia Commons reference lookup. Metadata only; no visual-analysis claim. */
object ReferenceResearch {
    data class Reference(val title: String, val pageUrl: String, val imageUrl: String, val license: String, val artist: String)

    /**
     * Ordinary object/scene creation requests should also receive visual references.
     * The vocabulary is intentionally bounded to concrete 3D subjects to avoid searching
     * for unrelated requests such as creating accounts, documents or reminders.
     */
    internal fun shouldSearchForCreation(prompt: String): Boolean {
        val text = prompt.lowercase().replace('ё', 'е')
        val creation = listOf("создай", "создать", "сделай", "сделать", "построй", "построить",
            "смоделируй", "сгенерируй", "изготовь", "create", "make", "build", "model")
        val subjects = listOf("комнат", "интерьер", "стол", "стул", "кресл", "ламп", "абажур",
            "печатн", "машинк", "клавиатур", "мыш", "монитор", "компьютер", "мебел",
            "предмет", "модель", "двер", "окн", "шкаф", "полк", "диван", "room", "desk",
            "chair", "lamp", "typewriter", "keyboard", "mouse", "furniture", "interior")
        return creation.any(text::contains) && subjects.any(text::contains)
    }

    /**
     * Creation requests must study real references; no subject (including keyboards) is exempt,
     * because there is no hardcoded per-object geometry to fall back on.
     */
    internal fun shouldGatherReferences(prompt: String, isViewportReview: Boolean): Boolean =
        !isViewportReview && (
            shouldSearchForCreation(prompt) ||
            listOf("референс", "референсы", "найди фото", "найди изображение", "поиск изображений", "создай модель", "смоделируй", "3d модель")
                .any { prompt.contains(it, ignoreCase = true) }
        )

    /** Searches each recognizable prop separately so one generic room image does not hide the requested objects. */
    fun searchForCreation(prompt: String, limit: Int = 6): List<Reference> {
        val text = prompt.lowercase().replace('ё', 'е')
        val terms = listOf(
            Triple("тёмный деревянный стол", "dark wooden desk", listOf("стол")),
            Triple("игровой стул", "gaming chair", listOf("игров", "кресл", "стул")),
            Triple("печатная машинка", "vintage typewriter", listOf("печатн", "машинк")),
            Triple("зелёная настольная лампа", "green desk lamp", listOf("ламп", "абажур")),
            Triple("комната интерьер", "room interior", listOf("комнат", "интерьер")),
            Triple("компьютерная клавиатура", "computer keyboard", listOf("клавиатур")),
            Triple("компьютерная мышь", "computer mouse", listOf("мыш")),
            Triple("компьютерный монитор", "computer monitor", listOf("монитор"))
        ).filter { (_, _, keys) -> keys.any(text::contains) }
        if (terms.isEmpty()) return search(prompt, limit)
        val results = LinkedHashMap<String, Reference>()
        for ((localized, english, _) in terms.take(5)) {
            val found = search(localized, 1).ifEmpty { search(english, 1) }
            for (reference in found) {
                results.putIfAbsent(reference.imageUrl, reference)
                if (results.size >= limit.coerceIn(1, 8)) return results.values.toList()
            }
        }
        return results.values.toList()
    }

    /** Downloads up to four references into a labeled contact sheet for one vision request. */
    fun downloadThumbnailSheet(references: List<Reference>): Bitmap? {
        val selected = references.take(4)
        if (selected.isEmpty()) return null
        val sheet = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(sheet)
        canvas.drawColor(android.graphics.Color.rgb(28, 31, 36))
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        var downloadedCount = 0
        selected.forEachIndexed { index, reference ->
            val source = try { downloadThumbnail(reference) } catch (_: Exception) { null } ?: return@forEachIndexed
            downloadedCount++
            val cellX = (index % 2) * 256
            val cellY = (index / 2) * 256
            val scale = minOf(232f / source.width, 206f / source.height, 1f)
            val resized = if (scale < 1f) Bitmap.createScaledBitmap(
                source, (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1), true
            ) else source
            val left = cellX + (256 - resized.width) / 2f
            val top = cellY + (218 - resized.height) / 2f
            canvas.drawBitmap(resized, left, top, paint)
            paint.color = android.graphics.Color.argb(220, 12, 14, 18)
            canvas.drawRect(cellX.toFloat(), (cellY + 218).toFloat(), (cellX + 256).toFloat(), (cellY + 256).toFloat(), paint)
            paint.color = android.graphics.Color.WHITE
            paint.textSize = 13f
            canvas.drawText(reference.title.take(30), cellX + 8f, cellY + 243f, paint)
            if (resized !== source) resized.recycle()
            source.recycle()
        }
        if (downloadedCount == 0) { sheet.recycle(); return null }
        return sheet
    }

    /** Turns a Russian creation prompt into a compact Commons query for recognizable props. */
    internal fun creationSearchQuery(prompt: String): String {
        val text = prompt.lowercase().replace('ё', 'е')
        val terms = listOf(
            "room interior" to listOf("комнат", "интерьер"),
            "dark wooden desk" to listOf("стол"),
            "gaming chair" to listOf("игров", "кресл", "стул"),
            "vintage typewriter" to listOf("печатн", "машинк"),
            "green desk lamp" to listOf("ламп", "абажур"),
            "computer keyboard" to listOf("клавиатур"),
            "computer mouse" to listOf("мыш"),
            "computer monitor" to listOf("монитор")
        )
        val selected = terms.filter { (_, keys) -> keys.any(text::contains) }.map { it.first }
        return (selected.ifEmpty { listOf(prompt.trim()) }).distinct().joinToString(" ")
            .take(180)
    }

    fun search(query: String, limit: Int = 5): List<Reference> {
        val clean = query.trim().take(180)
        if (clean.length < 3) return emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val endpoint = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch=$encoded&gsrnamespace=6&gsrlimit=${limit.coerceIn(1, 6)}&prop=imageinfo&iiprop=url%7Cextmetadata&iiurlwidth=640&format=json"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = 8000; readTimeout = 12000
            setRequestProperty("User-Agent", "EllaEngine/1.0 (reference research)")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            if (connection.responseCode !in 200..299) return emptyList()
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val pages = json.optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
            val results = mutableListOf<Reference>()
            val keys = pages.keys()
            while (keys.hasNext() && results.size < limit.coerceIn(1, 6)) {
                val page = pages.optJSONObject(keys.next()) ?: continue
                val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                val meta = info.optJSONObject("extmetadata") ?: JSONObject()
                val image = info.optString("thumburl").ifBlank { info.optString("url") }
                val pageUrl = page.optString("canonicalurl").ifBlank { "https://commons.wikimedia.org/wiki/" + page.optString("title").replace(" ", "_") }
                if (!image.startsWith("https://")) continue
                results += Reference(page.optString("title"), pageUrl, image, meta.optJSONObject("LicenseShortName")?.optString("value").orEmpty().stripHtml().take(100), meta.optJSONObject("Artist")?.optString("value").orEmpty().stripHtml().take(140))
            }
            results
        } finally { connection.disconnect() }
    }

    fun asPromptContext(query: String): String = formatReferences(try { search(query) } catch (_: Exception) { emptyList() })

    fun formatReferences(refs: List<Reference>): String {
        if (refs.isEmpty()) return "Поиск Wikimedia Commons не вернул проверяемых референсов. Не выдумывай источники."
        return buildString {
            appendLine("РЕФЕРЕНСЫ WIKIMEDIA COMMONS: получены метаданные и ссылки; миниатюры отправляются vision-модели только если их загрузка завершилась успешно.")
            refs.forEachIndexed { index, ref ->
                appendLine("${index + 1}. ${ref.title}"); appendLine("Страница: ${ref.pageUrl}"); appendLine("Изображение: ${ref.imageUrl}")
                if (ref.license.isNotBlank()) appendLine("Лицензия: ${ref.license}")
                if (ref.artist.isNotBlank()) appendLine("Автор: ${ref.artist}")
            }
            appendLine("Если контактный лист изображений был передан вместе с запросом, анализируй только видимые на нём детали. Если изображения не были приложены, не утверждай, что визуально изучил референсы. Указывай ссылки и лицензионные метаданные.")
        }
    }

    fun downloadThumbnail(reference: Reference): Bitmap? {
        val connection = (URL(reference.imageUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000; readTimeout = 15000
            setRequestProperty("User-Agent", "EllaEngine/1.0 (reference research)")
        }
        return try {
            if (connection.responseCode !in 200..299) null
            else connection.inputStream.use { BitmapFactory.decodeStream(it) }
        } finally { connection.disconnect() }
    }

    private fun String.stripHtml(): String = replace(Regex("<[^>]*>"), " ").replace("&nbsp;", " ").replace("&amp;", "&").replace(Regex("\\s+"), " ").trim()
}