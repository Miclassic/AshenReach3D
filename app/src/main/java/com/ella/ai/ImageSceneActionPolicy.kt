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

    /** Internal viewport reviews are always read-only, even when their quoted scene
     * description contains creation words and the review image is attached. */
    fun isModelingRequest(prompt: String, isVisualReview: Boolean = false): Boolean =
        !isVisualReview && isModelingPrompt(prompt)

    fun shouldApplySceneActions(hasUserImage: Boolean, imageModelingRequest: Boolean): Boolean =
        !hasUserImage || imageModelingRequest
}
