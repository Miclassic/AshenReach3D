package com.ella.ai

/**
 * Attaching external images is opt-in. Ordinary object creation must stay text-only;
 * otherwise an unrelated search result can silently become the model's visual input.
 */
object ReferenceAttachmentPolicy {
    private val explicitReferenceIntent = listOf(
        "референс", "референсы", "найди фото", "найди изображение",
        "поиск изображений", "подбери фото", "подбери изображения",
        "find reference", "find an image", "search images"
    )

    fun shouldSearch(prompt: String, isViewportReview: Boolean, imageModelingRequest: Boolean): Boolean {
        if (isViewportReview || imageModelingRequest) return false
        return explicitReferenceIntent.any { prompt.contains(it, ignoreCase = true) } ||
            ReferenceResearch.shouldSearchForCreation(prompt)
    }
}
