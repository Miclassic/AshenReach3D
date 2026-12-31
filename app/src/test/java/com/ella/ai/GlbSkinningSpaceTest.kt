package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class GlbSkinningSpaceTest {
    private fun identity() = listOf(
        1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 0f,0f,0f,1f
    )

    @Test fun appliesEllaNormalizationAfterJointWorldAndInverseBind() {
        val normalization = identity().toMutableList().apply {
            this[0] = 2f
            this[5] = 3f
            this[10] = 4f
            this[12] = -5f
            this[13] = 6f
            this[14] = -7f
        }
        val jointWorld = identity().toFloatArray().apply {
            this[12] = 1f
            this[13] = 2f
            this[14] = 3f
        }
        val inverseBind = identity().toMutableList().apply {
            this[12] = -1f
            this[13] = -2f
            this[14] = -3f
        }

        val result = GlbSkinningSpace.normalizedJointMatrices(
            listOf(jointWorld), listOf(inverseBind), normalization
        ).single()

        // Joint world and inverse bind cancel; the common Ella normalization remains.
        assertEquals(2f, result[0], 0.0001f)
        assertEquals(3f, result[5], 0.0001f)
        assertEquals(4f, result[10], 0.0001f)
        assertEquals(-5f, result[12], 0.0001f)
        assertEquals(6f, result[13], 0.0001f)
        assertEquals(-7f, result[14], 0.0001f)
    }

    @Test fun rejectsMismatchedOrMalformedMatrices() {
        try {
            GlbSkinningSpace.normalizedJointMatrices(emptyList(), listOf(identity()), identity())
            throw AssertionError("Expected mismatched matrix counts to be rejected")
        } catch (_: IllegalArgumentException) {
        }
        try {
            GlbSkinningSpace.normalizedJointMatrices(
                listOf(FloatArray(15)), listOf(identity()), identity()
            )
            throw AssertionError("Expected malformed joint matrix to be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }
}
