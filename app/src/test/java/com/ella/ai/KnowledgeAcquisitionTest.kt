package com.ella.ai

import org.junit.Assert.*
import org.junit.Test

class KnowledgeAcquisitionTest {
    @Test fun eyeModelingSelectsAnatomyResearchWithoutHardcodingAnEyeCommand() {
        val query = requireNotNull(KnowledgeAcquisition.queryFor("сделай 3D модель человеческого глаза"))
        assertTrue(query.contains("human eye anatomy"))
        assertTrue(query.contains("eyelids"))
    }

    @Test fun characterModelingSelectsTopologyAndRiggingResearch() {
        val query = requireNotNull(KnowledgeAcquisition.queryFor("создай 3D персонажа"))
        assertTrue(query.contains("retopology"))
        assertTrue(query.contains("rigging"))
    }

    @Test fun unrelatedChatDoesNotTriggerWebKnowledgeAcquisition() {
        assertNull(KnowledgeAcquisition.queryFor("Привет, как дела?"))
    }
}
