package com.ella.ai

import org.junit.Assert.*
import org.junit.Test

class ModelingKnowledgeCoreTest {
    @Test fun retrievesRelevantGeometryAndTopologyRulesOffline() {
        val context = ModelingKnowledgeCore.contextFor("Создай 3D mesh с корректной topology, normals и UV")
        assertTrue(context.contains("АВТОНОМНОЕ ЯДРО ЗНАНИЙ"))
        assertTrue(context.contains("Топология"))
        assertTrue(context.contains("нормал"))
    }

    @Test fun characterRequestFindsRiggingAndAnimationKnowledge() {
        val ids = ModelingKnowledgeCore.factIdsForTests("персонаж skeleton rig skinning animation IK")
        assertTrue(ids.contains("rig-hierarchy"))
        assertTrue(ids.contains("animation-pose"))
        assertTrue(ids.contains("ik-fk"))
    }

    @Test fun offlineKnowledgeCoreHasBroadDomainCoverage() {
        assertTrue(ModelingKnowledgeCore.ruleCount() >= 21)
        val ids = ModelingKnowledgeCore.factIdsForTests("построй геометрию стула с деревянными деталями и фасками")
        assertTrue(ids.contains("geometry-degenerate"))
        assertTrue(ids.contains("composition-parts"))
        assertTrue(ids.contains("bevel-hard-surface"))
    }

    @Test fun retrievesReusableOrganicAnatomyRulesForEyeAndFaceRequests() {
        val ids = ModelingKnowledgeCore.factIdsForTests("Создай человеческий глаз с веками, радужкой и роговицей")
        assertTrue(ids.contains("organic-anatomy"))
        val context = ModelingKnowledgeCore.contextFor("модель анатомии лица и глаза")
        assertTrue(context.contains("Органические и анатомические формы"))
        assertTrue(context.contains("редактируемой"))
        assertTrue(context.contains("верхнее и нижнее веки"))
        assertTrue(ModelingKnowledgeCore.factIdsForTests("фронтальная радужка глаза").contains("lathe-axis"))
    }

    @Test fun unrelatedChatDoesNotReceiveModelingContext() {
        assertEquals("", ModelingKnowledgeCore.contextFor("Привет, как дела?"))
    }

    @Test fun retrievalIsDeterministicAndBounded() {
        val query = "Создай деревянный стул с деталями, фасками, PBR материалами и проверь геометрию"
        val first = ModelingKnowledgeCore.contextFor(query, 5)
        val second = ModelingKnowledgeCore.contextFor(query, 5)
        assertEquals(first, second)
        assertTrue(first.length < 5000)
        assertTrue(first.contains("Фаска"))
    }
}
