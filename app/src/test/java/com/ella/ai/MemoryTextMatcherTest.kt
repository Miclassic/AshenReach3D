package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryTextMatcherTest {
    @Test fun matchesRussianInflectionsFromSavedPreference() {
        val saved = "для деревянных игровых стульев я предпочитаю выразительную геометрию, обработанные края и отдельные редактируемые детали"
        assertTrue(MemoryTextMatcher.score("Создай деревянный игровой стул", saved) >= 3)
    }

    @Test fun doesNotMatchUnrelatedRequest() {
        val saved = "для деревянных игровых стульев я предпочитаю выразительную геометрию"
        assertEquals(0, MemoryTextMatcher.score("Создай автомобиль", saved))
    }

    @Test fun matchesCommonEnglishPluralAndVerbForms() {
        assertTrue(MemoryTextMatcher.score("Create wooden chairs", "I prefer a wooden chair") >= 2)
    }

    @Test fun ignoresGenericRequestWords() {
        assertEquals(0, MemoryTextMatcher.score("Создай для меня", "Для меня это важно"))
    }
}
