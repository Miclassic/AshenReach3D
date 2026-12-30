package com.ella.ai

/**
 * A provider may stop at its token limit after emitting a complete JSON document.
 * Such a response is safe to use only when every returned mesh action builds and
 * the minimum mesh count for photo reconstruction is satisfied.
 */
object SceneCompletionPolicy {
    fun canRecoverCompleteSceneActions(
        finishReason: String,
        hasValidJson: Boolean,
        meshActionCount: Int,
        allMeshActionsBuild: Boolean,
        imageModelingRequest: Boolean
    ): Boolean {
        val minimumMeshes = if (imageModelingRequest) 3 else 1
        return finishReason == "length" &&
            hasValidJson &&
            meshActionCount >= minimumMeshes &&
            allMeshActionsBuild
    }
}
