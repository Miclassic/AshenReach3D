package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiViewSheetLayoutTest {
    @Test
    fun explicitFourViewPromptRecognizesRussianAndEnglish() {
        assertTrue(MultiViewSheetLayout.isFourViewRequest("Сделай 3D модель с 4х ракурсов", 900, 900))
        assertTrue(MultiViewSheetLayout.isFourViewRequest("Create a 3D model from a turnaround sheet", 900, 900))
        assertTrue(MultiViewSheetLayout.isFourViewRequest("Build a four-view character", 900, 900))
        assertTrue(MultiViewSheetLayout.isFourViewRequest("Проанализируй лист с несколькими видами и сопоставь ракурсы", 900, 900))
        assertTrue(MultiViewSheetLayout.isFourViewRequest("Сопоставь ракурсы с нескольких сторон", 900, 900))
        assertTrue(MultiViewSheetLayout.isFourViewRequest("Проанализируй изображение: если это лист с несколькими видами, сопоставь их и отметь скрытые области", 1440, 630))
    }

    @Test
    fun wideTurnaroundSheetCanBeDetectedWithoutExplicitPrompt() {
        assertTrue(MultiViewSheetLayout.isFourViewRequest("Создай 3D модель", 1800, 900))
        assertFalse(MultiViewSheetLayout.isFourViewRequest("Создай 3D модель", 1200, 900))
        assertFalse(MultiViewSheetLayout.isFourViewRequest("Проанализируй обычную панораму", 1800, 900))
    }

    @Test
    fun wideSheetSplitsIntoFourOrderedNonOverlappingColumns() {
        val panels = MultiViewSheetLayout.panels(1001, 500)
        assertEquals(4, panels.size)
        assertEquals(MultiViewPanel(0, 0, 250, 500), panels[0])
        assertEquals(MultiViewPanel(250, 0, 250, 500), panels[1])
        assertEquals(MultiViewPanel(500, 0, 250, 500), panels[2])
        assertEquals(MultiViewPanel(750, 0, 251, 500), panels[3])
    }

    @Test
    fun squareSheetSplitsIntoTwoByTwoInReadingOrder() {
        val panels = MultiViewSheetLayout.panels(801, 601)
        assertEquals(4, panels.size)
        assertEquals(MultiViewPanel(0, 0, 400, 300), panels[0])
        assertEquals(MultiViewPanel(400, 0, 401, 300), panels[1])
        assertEquals(MultiViewPanel(0, 300, 400, 301), panels[2])
        assertEquals(MultiViewPanel(400, 300, 401, 301), panels[3])
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsImagesTooSmallToSplit() {
        MultiViewSheetLayout.panels(3, 10)
    }
}
