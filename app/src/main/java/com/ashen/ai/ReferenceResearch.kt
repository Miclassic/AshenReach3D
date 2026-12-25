package com.ashen.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL

/** Wikimedia Commons reference lookup. Metadata only; no visual-analysis claim. */
object ReferenceResearch {
    data class Reference(val title: String, val pageUrl: String, val imageUrl: String, val license: String, val artist: String)

    fun search(query: String, limit: Int = 5): List<Reference> {
        val clean = query.trim().take(180)
        if (clean.length < 3) return emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val endpoint = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch=$encoded&gsrnamespace=6&gsrlimit=${limit.coerceIn(1, 6)}&prop=imageinfo&iiprop=url%7Cextmetadata&iiurlwidth=640&format=json"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = 8000; readTimeout = 12000
            setRequestProperty("User-Agent", "AshenReach3D/1.0 (reference research)")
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
            appendLine("РЕФЕРЕНСЫ WIKIMEDIA COMMONS (получены метаданные, изображения визуально не анализировались):")
            refs.forEachIndexed { index, ref ->
                appendLine("${index + 1}. ${ref.title}"); appendLine("Страница: ${ref.pageUrl}"); appendLine("Изображение: ${ref.imageUrl}")
                if (ref.license.isNotBlank()) appendLine("Лицензия: ${ref.license}")
                if (ref.artist.isNotBlank()) appendLine("Автор: ${ref.artist}")
            }
            appendLine("Не утверждай, что визуально изучил изображения. Указывай ссылки и лицензионные метаданные.")
        }
    }

    fun downloadThumbnail(reference: Reference): Bitmap? {
        val connection = (URL(reference.imageUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000; readTimeout = 15000
            setRequestProperty("User-Agent", "AshenReach3D/1.0 (reference research)")
        }
        return try {
            if (connection.responseCode !in 200..299) null
            else connection.inputStream.use { BitmapFactory.decodeStream(it) }
        } finally { connection.disconnect() }
    }

    private fun String.stripHtml(): String = replace(Regex("<[^>]*>"), " ").replace("&nbsp;", " ").replace("&amp;", "&").replace(Regex("\\s+"), " ").trim()
}