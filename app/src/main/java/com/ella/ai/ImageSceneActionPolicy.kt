package com.ella.ai

/**
 * Image analysis is read-only by default. Only an explicit image-to-3D request
 * may pass model-generated scene actions to the editor.
 */
object ImageSceneActionPolicy {
    private val modelingIntent = Regex(
        "(?iu)(созда[а-яё]*|сдела[а-яё]*|состав[а-яё]*|постро[а-яё]*|смоделир[а-яё]*|сгенерир[а-яё]*|воссозда[а-яё]*|преобразу[а-яё]*|create|make|build|model).*?(3\\s*[dд]|модел|объект|mesh)"
    )

    fun isModelingPrompt(prompt: String): Boolean = modelingIntent.containsMatchIn(prompt)

    private val visualReviewIntent = Regex(
        "(?iu)(визуальн[а-яё]*\\s+провер[а-яё]*\\s+сцен|проверь[а-яё]*\\s+сцен[а-яё]*.*(?:кадр|viewport|изображен)|visual\\s+review|review\\s+(?:the\\s+)?scene)"
    )

    /** Internal reviews are authoritative. For user requests, an explicit creation
     * intent wins over review wording that may appear in the same prompt. */
    fun isVisualReviewRequest(prompt: String, isInternalVisualReview: Boolean = false): Boolean =
        isInternalVisualReview || (!isModelingPrompt(prompt) && visualReviewIntent.containsMatchIn(prompt))

    fun isModelingRequest(prompt: String, isVisualReview: Boolean = false): Boolean =
        !isVisualReview && isModelingPrompt(prompt)

    fun shouldApplySceneActions(hasUserImage: Boolean, imageModelingRequest: Boolean): Boolean =
        !hasUserImage || imageModelingRequest
}
