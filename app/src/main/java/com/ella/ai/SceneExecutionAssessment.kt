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
        structuralCheckPassed: Boolean
    ): String {
        if (requestedOperations <= 0 || appliedOperations <= 0) return "APPLY_FAILED"
        if (appliedOperations < requestedOperations) return "PARTIALLY_APPLIED"
        if (createdObjects > 0 && !structuralCheckPassed) return "NEEDS_FIX"
        return "APPLIED"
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
