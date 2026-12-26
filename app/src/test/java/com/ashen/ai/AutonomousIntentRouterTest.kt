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
    fun explicitAutonomousDevelopmentRequestsAreRouted() {
        assertTrue(AutonomousIntentRouter.shouldDispatch("Запусти автономную разработку ASHEN ENGINE"))
        assertTrue(AutonomousIntentRouter.shouldDispatch("Оставь Ашу работать несколько часов над проектом"))
    }

    @Test
    fun explicitActionsProhibitionAlwaysKeepsRequestInChat() {
        val prompt = "Проведи самодиагностику системы ИИ. Проверь доступность Groq и OpenRouter. Не запускай GitHub Actions, не изменяй файлы проекта и не создавай PR."
        assertFalse(AutonomousIntentRouter.shouldDispatch(prompt))
        assertFalse(AutonomousIntentRouter.shouldDispatch("Проведи диагностику кода ASHEN ENGINE, но не запускай GitHub Actions."))
        assertFalse(AutonomousIntentRouter.shouldDispatch("Запусти автономную разработку, но без запуска workflow и автономного агента."))
        assertFalse(AutonomousIntentRouter.shouldDispatch("Do not run GitHub Actions; just check the providers in chat."))
        assertFalse(AutonomousIntentRouter.shouldDispatch("Проведи диагностику кода ASHEN ENGINE.\nНе запускай GitHub Actions."))
        assertFalse(AutonomousIntentRouter.shouldDispatch("Проведи диагностику кода ASHEN ENGINE. " + "Подробный контекст ".repeat(12) + "\nНе запускай GitHub Actions."))
    }

    @Test
    fun noMergeRestrictionDoesNotCancelAnOtherwiseExplicitRun() {
        assertTrue(AutonomousIntentRouter.shouldDispatch("Проведи диагностику кода ASHEN ENGINE и исправь найденную ошибку. Не сливай PR и не публикуй релизы."))
    }

    @Test
    fun doesNotRouteQuestionsOrSingleIssueFixes() {
        assertFalse(AutonomousIntentRouter.shouldDispatch("Что умеет автономный режим ASHEN ENGINE?"))
        assertFalse(AutonomousIntentRouter.shouldDispatch("Исправь ошибку в MeshData.kt"))
        assertFalse(AutonomousIntentRouter.shouldDispatch("Расскажи, как проводится диагностика кода"))
        assertFalse(AutonomousIntentRouter.shouldDispatch("Проведи самодиагностику системы ИИ и проверь провайдеров"))
        assertFalse(AutonomousIntentRouter.shouldDispatch(""))
    }
}
