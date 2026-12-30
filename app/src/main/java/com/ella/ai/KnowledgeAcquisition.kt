package com.ella.ai

/**
 * Downloads a small, topic-relevant set of public technical pages and stores them
 * in the local learning library. Imported pages remain explicitly unverified:
 * retrieval can inform planning, but cannot promote claims into trusted rules.
 */
object KnowledgeAcquisition {
    data class Report(
        val query: String,
        val fetched: Int,
        val stored: Int,
        val characters: Int,
        val sources: List<String>
    )

    internal fun queryFor(prompt: String): String? {
        if (!ImageSceneActionPolicy.isModelingPrompt(prompt)) return null
        val text = prompt.lowercase().replace('ё', 'е')
        return when {
            listOf("глаз", "анатом", "eye", "cornea", "iris").any(text::contains) ->
                "human eye anatomy sclera cornea iris pupil eyelids lacrimal caruncle"
            listOf("персонаж", "человек", "character", "human", "rig", "скелет").any(text::contains) ->
                "character anatomy 3D modeling topology retopology edge loops rigging"
            listOf("органич", "лицо", "organic", "face").any(text::contains) ->
                "organic 3D modeling anatomy topology sculpting retopology"
            else ->
                "Blender manual mesh modeling topology normals UV unwrapping procedural geometry"
        }
    }

    fun acquire(prompt: String, library: LearningLibrary): Report? {
        val query = queryFor(prompt) ?: return null
        val results = try { WebResearch.search(query, 3) } catch (_: Exception) { emptyList() }
        var stored = 0
        var characters = 0
        val sources = mutableListOf<String>()
        for (result in results.take(3)) {
            val page = try { WebResearch.fetchPageForLearning(result.url) } catch (_: Exception) { null }
                ?: continue
            if (page.length < 100) continue
            val imported = try { library.importText(result.title, result.url, page.take(9000)) }
                catch (_: Exception) { continue }
            sources += result.url
            if (imported.added) stored++
            characters += if (imported.added) imported.characters else 0
        }
        return Report(query, sources.size, stored, characters, sources)
    }
}
