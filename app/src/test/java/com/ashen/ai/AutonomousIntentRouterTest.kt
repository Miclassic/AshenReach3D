package com.ashen.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutonomousIntentRouterTest {
    @Test
    fun routesTheExactDiagnosticPromptThatPreviouslyReturnedDone() {
        val prompt = "Проведи полную диагностику кода ASHEN ENGINE. Найди одну реальную проблему в существующем коде, подтверди её исходным кодом, исправь и проверь результат. Не создавай повторно уже реализованные функции. Если подтверждённой проблемы нет — сообщи DONE. Не сливай PR и не публикуй релизы. Показывай ход каждого этапа."
        assertTrue(AutonomousIntentRouter.shouldDispatch(prompt))
    }

    @Test
    fun routesExplicitAutonomousDevelopmentRequests() {
        assertTrue(AutonomousIntentRouter.shouldDispatch("Запусти автономную разработку ASHEN ENGINE"))
        assertTrue(AutonomousIntentRouter.shouldDispatch("Оставь Ашу работать несколько часов над проектом"))
    }

    @Test
    fun doesNotRouteQuestionsOrSingleIssueFixes() {
        assertFalse(AutonomousIntentRouter.shouldDispatch("Что умеет автономный режим ASHEN ENGINE?"))
        assertFalse(AutonomousIntentRouter.shouldDispatch("Исправь ошибку в MeshData.kt"))
        assertFalse(AutonomousIntentRouter.shouldDispatch("Расскажи, как проводится диагностика кода"))
        assertFalse(AutonomousIntentRouter.shouldDispatch(""))
    }
}
