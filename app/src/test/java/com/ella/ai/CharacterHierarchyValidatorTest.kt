package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CharacterHierarchyValidatorTest {
    private fun part(id: String, parent: String? = null, role: String = "part") =
        JSONObject().put("type", "procedural_mesh").put("assembly_id", "hero")
            .put("semantic_part_id", id).put("semantic_role", role)
            .put("art_direction", JSONObject().put("category", "character"))
            .apply { if (parent != null) put("parent_part_id", parent) }

    @Test fun acceptsConnectedAcyclicCharacterHierarchy() {
        val report = CharacterHierarchyValidator.validate(JSONArray()
            .put(part("root", role = "torso"))
            .put(part("head", "root", "head"))
            .put(part("left-arm", "root", "upper_arm"))
            .put(part("left-hand", "left-arm", "left_hand")))
        assertTrue(report.valid)
        assertEquals(1, report.characterAssemblies)
        assertEquals(4, report.partCount)
    }

    @Test fun reportsMissingDuplicateAndSelfParentReferences() {
        val report = CharacterHierarchyValidator.validate(JSONArray()
            .put(part("root"))
            .put(part("root", "missing"))
            .put(part("hand", "hand", "hand")))
        assertFalse(report.valid)
        assertTrue(report.issues.any { it.contains("повторяется semantic_part_id") })
        assertTrue(report.issues.any { it.contains("родитель 'missing' не найден") })
        assertTrue(report.issues.any { it.contains("самой себе") })
    }

    @Test fun detectsParentCycles() {
        val report = CharacterHierarchyValidator.validate(JSONArray()
            .put(part("a", "b")).put(part("b", "c")).put(part("c", "a")))
        assertFalse(report.valid)
        assertTrue(report.issues.any { it.contains("цикл родительских связей") })
    }

    @Test fun includesPartsWithoutRepeatedProfileBlockWhenAssemblyIsCharacter() {
        val root = part("root", role = "torso")
        val child = JSONObject().put("type", "procedural_mesh").put("assembly_id", "hero")
            .put("semantic_part_id", "head").put("parent_part_id", "root").put("semantic_role", "head")
        val report = CharacterHierarchyValidator.validate(JSONArray().put(root).put(child))
        assertTrue(report.valid)
        assertEquals(2, report.partCount)
    }

    @Test fun ignoresNonCharacterAssemblies() {
        val action = part("a").put("art_direction", JSONObject().put("category", "prop"))
        val report = CharacterHierarchyValidator.validate(JSONArray().put(action))
        assertTrue(report.valid)
        assertEquals(0, report.characterAssemblies)
    }
}
