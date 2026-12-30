package com.ella.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneCompletionPolicyTest {
    @Test fun recoversCompleteTruncatedTextScenePlan() {
        assertTrue(SceneCompletionPolicy.canRecoverCompleteSceneActions(
            finishReason = "length", hasValidJson = true, meshActionCount = 8,
            allMeshActionsBuild = true, imageModelingRequest = false
        ))
    }

    @Test fun photoScenePlanRequiresAtLeastThreeMeshes() {
        assertTrue(SceneCompletionPolicy.canRecoverCompleteSceneActions("length", true, 3, true, true))
        assertFalse(SceneCompletionPolicy.canRecoverCompleteSceneActions("length", true, 2, true, true))
    }

    @Test fun rejectsIncompleteJsonInvalidMeshesAndNonLengthStops() {
        assertFalse(SceneCompletionPolicy.canRecoverCompleteSceneActions("length", false, 8, true, false))
        assertFalse(SceneCompletionPolicy.canRecoverCompleteSceneActions("length", true, 8, false, false))
        assertFalse(SceneCompletionPolicy.canRecoverCompleteSceneActions("stop", true, 8, true, false))
        assertFalse(SceneCompletionPolicy.canRecoverCompleteSceneActions("length", true, 0, true, false))
    }
}
