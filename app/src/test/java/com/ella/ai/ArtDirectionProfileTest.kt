package com.ella.ai

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ArtDirectionProfileTest {
    private fun profile() = JSONObject()
        .put("profile_id", "ella.painterly")
        .put("version", "0.2.0")
        .put("units", JSONObject().put("length", "m").put("up", "+Y").put("color_space", "linear_srgb"))
        .put("core", JSONObject().put("thickness_bias", 1.15))
        .put("categories", JSONObject()
            .put("character", JSONObject().put("head_to_body", 6.7).put("hand_scale", 1.12)
                .put("face_planes", "planar_sculpt").put("silhouette_first", true)))
        .put("seed", 730142)

    @Test fun resolvesDefaultsCoreCategoryAndAssetOverridesInOrder() {
        val diagnostics = mutableListOf<String>()
        val resolved = ArtDirectionProfile.resolve(
            profile().toString(),
            "character",
            JSONObject().put("hand_scale", 1.2).put("wear_intensity", 0.4)
        ) { diagnostics += it }

        assertEquals(1.15f, resolved.number("thickness_bias"), 0.0001f)
        assertEquals(6.7f, resolved.number("head_to_body"), 0.0001f)
        assertEquals(1.2f, resolved.number("hand_scale"), 0.0001f)
        assertEquals(0.4f, resolved.number("wear_intensity"), 0.0001f)
        assertEquals(730142, resolved.seed)
        assertTrue(diagnostics.any { it.contains("edge_policy") })
        assertEquals(resolved.toJson().toString(), resolved.toJson().toString())
    }

    @Test fun categoryValuesDoNotLeakIntoOtherCategories() {
        val resolved = ArtDirectionProfile.resolve(profile().toString(), "environment")
        assertFalse(resolved.values.containsKey("head_to_body"))
        assertEquals(0.5f, resolved.number("weathering"), 0.0001f)
    }

    @Test fun rejectsUnknownKeysAndOutOfRangeValues() {
        val unknown = profile().put("surprise", true)
        assertRejected { ArtDirectionProfile.resolve(unknown.toString(), "character") }

        val invalid = profile()
        invalid.getJSONObject("core").put("thickness_bias", 9.0)
        assertRejected { ArtDirectionProfile.resolve(invalid.toString(), "character") }

        assertRejected {
            ArtDirectionProfile.resolve(profile().toString(), "character", JSONObject().put("unknown", 1))
        }
    }

    @Test fun rejectsNullOrNonObjectCategoryBlocks() {
        val nullBlock = profile()
        nullBlock.getJSONObject("categories").put("prop", JSONObject.NULL)
        assertRejected { ArtDirectionProfile.resolve(nullBlock.toString(), "character") }

        val scalarBlock = profile()
        scalarBlock.getJSONObject("categories").put("environment", "weathered")
        assertRejected { ArtDirectionProfile.resolve(scalarBlock.toString(), "character") }
    }

    private fun assertRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected invalid art direction profile to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected validation failure.
        } catch (_: IllegalStateException) {
            // Expected missing/invalid required value.
        }
    }
    @Test fun propCategoryCanOverrideSharedEdgePolicy() {
        val value = profile()
        value.getJSONObject("categories").put("prop",
            JSONObject().put("edge_policy", "chamfer_broad").put("thickness_bias", 1.08))
        val resolved = ArtDirectionProfile.resolve(value.toString(), "prop")
        assertEquals("chamfer_broad", resolved.string("edge_policy"))
        assertEquals(1.08f, resolved.number("thickness_bias"), 0.0001f)
    }

}
