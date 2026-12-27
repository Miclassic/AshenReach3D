package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceResearchTest {
    @Test fun ordinaryConcreteCreationRequestsTriggerReferences() {
        assertTrue(ReferenceResearch.shouldSearchForCreation("создай комнату с лампой и столом"))
        assertTrue(ReferenceResearch.shouldSearchForCreation("сделай зелёную настольную лампу"))
        assertTrue(ReferenceResearch.shouldSearchForCreation("Create a gaming chair"))
    }

    @Test fun unrelatedCreationRequestsDoNotTrigger3dReferences() {
        assertFalse(ReferenceResearch.shouldSearchForCreation("создай напоминание на завтра"))
        assertFalse(ReferenceResearch.shouldSearchForCreation("сделай мне список покупок"))
    }

    @Test fun keyboardCreationIsNotExemptFromReferenceResearch() {
        assertTrue(ReferenceResearch.shouldGatherReferences("создай мне механическую клавиатуру с клавишами в золотом цвете", false))
        assertTrue(ReferenceResearch.shouldGatherReferences("create a mechanical keyboard", false))
        assertFalse(ReferenceResearch.shouldGatherReferences("создай клавиатуру", true))
        assertFalse(ReferenceResearch.shouldGatherReferences("привет", false))
    }

    @Test fun roomPromptSearchIncludesConcretePropTerms() {
        val query = ReferenceResearch.creationSearchQuery(
            "создай комнату: тёмный деревянный стол, игровой стул, печатная машинка и зелёная лампа"
        )
        assertTrue(query.contains("room interior"))
        assertTrue(query.contains("dark wooden desk"))
        assertTrue(query.contains("gaming chair"))
        assertTrue(query.contains("vintage typewriter"))
        assertTrue(query.contains("green desk lamp"))
    }

    @Test fun queryRemainsBounded() {
        assertTrue(ReferenceResearch.creationSearchQuery("создай " + "x".repeat(500)).length <= 180)
    }
}
