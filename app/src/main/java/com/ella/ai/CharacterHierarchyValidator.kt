package com.ella.ai

import org.json.JSONArray

/** Validates the semantic parent graph used to prepare a character for later rigging. */
internal object CharacterHierarchyValidator {
    data class Report(val characterAssemblies: Int, val partCount: Int, val issues: List<String>) {
        val valid: Boolean get() = issues.isEmpty()
    }
    private data class Part(val id: String, val parentId: String?, val role: String)

    fun validate(actions: JSONArray): Report {
        val candidates = linkedMapOf<String, MutableList<org.json.JSONObject>>()
        val characterAssemblies = mutableSetOf<String>()
        for (index in 0 until actions.length()) {
            val action = actions.optJSONObject(index) ?: continue
            if (action.optString("type") != "procedural_mesh") continue
            val assemblyId = action.optString("assembly_id").trim()
            if (assemblyId.isBlank()) continue
            candidates.getOrPut(assemblyId) { mutableListOf() }.add(action)
            if (action.optJSONObject("art_direction")?.optString("category") == "character") {
                characterAssemblies += assemblyId
            }
        }
        val groups = characterAssemblies.associateWith { assemblyId ->
            candidates.getValue(assemblyId).map { action ->
                Part(
                    action.optString("semantic_part_id").trim(),
                    action.optString("parent_part_id").trim().ifBlank { null },
                    action.optString("semantic_role").trim().ifBlank { "part" }
                )
            }.toMutableList()
        }
        val issues = mutableListOf<String>()
        var partCount = 0
        for ((assemblyId, parts) in groups) {
            partCount += parts.size
            val missingIds = parts.count { it.id.isBlank() }
            if (missingIds > 0) issues += assemblyId + ": semantic_part_id отсутствует у " + missingIds + " деталей"
            val duplicates = parts.filter { it.id.isNotBlank() }.groupBy { it.id }
                .filterValues { it.size > 1 }.keys
            duplicates.sorted().forEach { id -> issues += assemblyId + ": повторяется semantic_part_id='" + id + "'" }
            val knownIds = parts.filter { it.id.isNotBlank() }.map { it.id }.toSet()
            val parentById = parts.filter { it.id.isNotBlank() && it.id !in duplicates }
                .associate { it.id to it.parentId }
            for (part in parts) {
                val parent = part.parentId ?: continue
                if (part.id.isBlank()) continue
                if (parent == part.id) {
                    issues += assemblyId + "/" + part.id + ": деталь не может быть родителем самой себе"
                } else if (parent !in knownIds) {
                    issues += assemblyId + "/" + part.id + ": родитель '" + parent + "' не найден в этой сборке"
                }
            }
            val reportedCycles = mutableSetOf<String>()
            for (start in parentById.keys) {
                val path = linkedSetOf<String>()
                var current: String? = start
                while (current != null && current in parentById) {
                    if (!path.add(current)) {
                        val cycle = path.dropWhile { it != current }.sorted().joinToString(" -> ")
                        if (reportedCycles.add(cycle)) issues += assemblyId + ": цикл родительских связей: " + cycle
                        break
                    }
                    current = parentById[current]
                }
            }
        }
        return Report(groups.size, partCount, issues.distinct())
    }
}
