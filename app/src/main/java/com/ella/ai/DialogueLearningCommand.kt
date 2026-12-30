package com.ella.ai

/** Parses deliberate user commands to store durable preferences without calling an LLM. */
object DialogueLearningCommand {
    data class Request(val content: String)

    private val command = Regex(
        """(?iu)^\\s*(?:элла[, ]+)?(?:запомни|сохрани в память|запиши в память)\\s*[:—-]?\\s*(.{8,500})\\s*$"""
    )

    fun parse(prompt: String): Request? {
        val match = command.matchEntire(prompt.trim()) ?: return null
        val content = match.groupValues[1].trim()
            .removeSurrounding("«", "»")
            .removeSurrounding("\\\"")
            .replace(Regex("\\s+"), " ")
        if (content.length !in 8..500) return null
        if (Regex("(?iu)(api[_ -]?key|bearer\\s+[a-z0-9._-]{12,}|парол[ья]|password|секретн(ый|ого) ключ)").containsMatchIn(content)) {
            return null
        }
        return Request(content)
    }
}
