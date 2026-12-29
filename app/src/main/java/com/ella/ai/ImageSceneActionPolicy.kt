package com.ella.ai

/**
 * Image analysis is read-only by default. Only an explicit image-to-3D request
 * may pass model-generated scene actions to the editor.
 */
object ImageSceneActionPolicy {
    private val modelingIntent = Regex(
        "(?iu)(создай|создать|сделай|сделать|составь|составить|построй|построить|смоделируй|сгенерируй|воссоздай|воссоздать|преобразуй|преобразовать|create|make|build|model).*?(3d|3\\s*d|модел|объект|mesh)"
    )

    fun isModelingPrompt(prompt: String): Boolean = modelingIntent.containsMatchIn(prompt)

    fun shouldApplySceneActions(hasUserImage: Boolean, imageModelingRequest: Boolean): Boolean =
        !hasUserImage || imageModelingRequest
}
