package com.ella.ai

/**
 * Separates model output, engine application and visual inspection.
 * None of these states implies that the generated object semantically matches the prompt.
 */
internal object SceneExecutionAssessment {
    fun afterApply(
        requestedOperations: Int,
        appliedOperations: Int,
        createdObjects: Int,
        structuralCheckPassed: Boolean,
        creationRequested: Boolean = false
    ): String {
        if (requestedOperations <= 0 || appliedOperations <= 0) return "APPLY_FAILED"
        if (appliedOperations < requestedOperations) return "PARTIALLY_APPLIED"
        if (creationRequested && createdObjects == 0) return "NOT_CREATED"
        if (createdObjects > 0 && !structuralCheckPassed) return "NEEDS_FIX"
        return "APPLIED"
    }

    /**
     * Heuristic creation intent. Ambiguous verbs ("сделай"/"make") are excluded because they
     * often describe edits to existing objects; only verbs that imply a new object are matched.
     * Token-based on purpose: Android's regex engine rejects the UNICODE_CHARACTER_CLASS (?U)
     * flag that desktop JVM accepts, so \b word boundaries cannot be used portably here.
     */
    fun looksLikeCreationRequest(prompt: String): Boolean {
        val verbs = setOf(
            "создай", "создать", "построй", "построить", "смоделируй", "смоделировать",
            "собери", "собрать", "сгенерируй", "сгенерировать", "добавь", "добавить",
            "слепи", "вылепи", "create", "build", "add", "model", "generate", "construct"
        )
        return prompt.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).any { it in verbs }
    }

    fun afterVisualReview(
        imageCaptured: Boolean,
        analysisCompleted: Boolean,
        mismatchCount: Int = 0,
        reportComplete: Boolean = true
    ): String = when {
        !imageCaptured || !analysisCompleted || !reportComplete -> "REVIEW_UNAVAILABLE"
        mismatchCount > 0 -> "NEEDS_FIX"
        else -> "VISUAL_REVIEWED"
    }
}
