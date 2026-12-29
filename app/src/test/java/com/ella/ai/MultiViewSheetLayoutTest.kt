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
        assertTrue(MultiViewSheetLayout.isFourViewRequest("Проанализируй лист с несколькими видами", 900, 900))
    }

    @Test
    fun wideModelSheetCanBeDetectedWithoutExplicitPrompt() {
        assertTrue(MultiViewSheetLayout.isFourViewRequest("Создай 3D модель", 1800, 900))
        assertFalse(MultiViewSheetLayout.isFourViewRequest("Создай 3D модель", 1200, 900))
        assertFalse(MultiViewSheetLayout.isFourViewRequest("Проанализируй обычную панораму", 1800, 900))
    }

    @Test
    fun explicitTwoViewPromptSplitsWideSheetIntoTwoViews() {
        assertEquals(2, MultiViewSheetLayout.panelCount("Создай 3D модель по двум ракурсам", 1200, 600))
        assertEquals(listOf(
            MultiViewPanel(0, 0, 600, 600),
            MultiViewPanel(600, 0, 600, 600)
        ), MultiViewSheetLayout.panels(1200, 600, 2))
    }

    @Test
    fun explicitTwoViewPortraitSheetSplitsIntoTwoRows() {
        assertEquals(listOf(
            MultiViewPanel(0, 0, 600, 700),
            MultiViewPanel(0, 700, 600, 700)
        ), MultiViewSheetLayout.panels(600, 1400, 2))
    }

    @Test
    fun wideSheetSplitsIntoFourOrderedColumns() {
        assertEquals(listOf(
            MultiViewPanel(0, 0, 250, 500),
            MultiViewPanel(250, 0, 250, 500),
            MultiViewPanel(500, 0, 250, 500),
            MultiViewPanel(750, 0, 251, 500)
        ), MultiViewSheetLayout.panels(1001, 500))
    }

    @Test
    fun squareSheetSplitsIntoTwoByTwo() {
        assertEquals(listOf(
            MultiViewPanel(0, 0, 400, 300),
            MultiViewPanel(400, 0, 401, 300),
            MultiViewPanel(0, 300, 400, 301),
            MultiViewPanel(400, 300, 401, 301)
        ), MultiViewSheetLayout.panels(801, 601))
    }
}
