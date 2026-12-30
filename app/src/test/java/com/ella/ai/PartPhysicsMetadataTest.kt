package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PartPhysicsMetadataTest {
    @Test fun readsExplicitMassAndLocalCenterOfMass() {
        val metadata = PartPhysicsMetadata.fromAction(JSONObject()
            .put("mass_kg", 72.5)
            .put("center_of_mass", JSONArray().put(0.0).put(0.84).put(-0.03)))
        assertEquals(72.5f, metadata.massKg!!)
        assertEquals(listOf(0f, 0.84f, -0.03f), metadata.centerOfMass)
    }

    @Test fun absentValuesRemainUnknownRatherThanInvented() {
        val metadata = PartPhysicsMetadata.fromAction(JSONObject())
        assertNull(metadata.massKg)
        assertNull(metadata.centerOfMass)
    }

    @Test fun rejectsInvalidMassAndCenter() {
        val invalidMass = listOf(
            JSONObject().put("mass_kg", "heavy"),
            JSONObject().put("mass_kg", -1.0),
            JSONObject().put("mass_kg", 0.0),
            JSONObject().put("mass_kg", Double.NaN)
        )
        invalidMass.forEach { action ->
            try {
                PartPhysicsMetadata.fromAction(action)
                fail("Invalid mass must be rejected")
            } catch (_: IllegalArgumentException) {
            }
        }
        val invalidCenter = listOf(
            JSONObject().put("center_of_mass", JSONArray().put(0).put(1)),
            JSONObject().put("center_of_mass", JSONArray().put(0).put("middle").put(0)),
            JSONObject().put("center_of_mass", JSONArray().put(0).put(Double.POSITIVE_INFINITY).put(0)),
            JSONObject().put("center_of_mass", JSONArray().put(0).put(0).put(1001))
        )
        invalidCenter.forEach { action ->
            try {
                PartPhysicsMetadata.fromAction(action)
                fail("Invalid center of mass must be rejected")
            } catch (_: IllegalArgumentException) {
            }
        }
    }
}
