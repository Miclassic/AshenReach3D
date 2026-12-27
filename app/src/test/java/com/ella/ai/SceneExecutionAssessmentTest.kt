package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class SceneExecutionAssessmentTest {
    @Test
    fun modelPlanIsNotTreatedAsEngineApplication() {
        assertEquals(
            "APPLY_FAILED",
            SceneExecutionAssessment.afterApply(3, 0, 0, true)
        )
    }

    @Test
    fun completeApplicationIsNotCalledVerified() {
        assertEquals(
            "APPLIED",
            SceneExecutionAssessment.afterApply(4, 4, 4, true)
        )
    }

    @Test
    fun partialApplicationRemainsExplicit() {
        assertEquals(
            "PARTIALLY_APPLIED",
            SceneExecutionAssessment.afterApply(4, 3, 3, true)
        )
    }

    @Test
    fun failedStructuralMeshCheckRequiresCorrection() {
        assertEquals(
            "NEEDS_FIX",
            SceneExecutionAssessment.afterApply(4, 4, 4, false)
        )
    }

    @Test
    fun transformationsCanBeAppliedWithoutCreatingObjects() {
        assertEquals(
            "APPLIED",
            SceneExecutionAssessment.afterApply(2, 2, 0, true)
        )
    }

    @Test
    fun visualReviewIsNotTheSameAsVerification() {
        assertEquals("VISUAL_REVIEWED", SceneExecutionAssessment.afterVisualReview(true, true))
        assertEquals("NEEDS_FIX", SceneExecutionAssessment.afterVisualReview(true, true, 2))
        assertEquals("REVIEW_UNAVAILABLE", SceneExecutionAssessment.afterVisualReview(false, false))
        assertEquals("REVIEW_UNAVAILABLE", SceneExecutionAssessment.afterVisualReview(true, false, 1))
        assertEquals("REVIEW_UNAVAILABLE", SceneExecutionAssessment.afterVisualReview(true, true, 0, false))
    }
}
