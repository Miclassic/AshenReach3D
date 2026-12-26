package com.ashen.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebResearchTest {
    @Test fun detectsDirectSearchRequests() {
        assertTrue(WebResearch.shouldResearch("Найди информацию о новых материалах"))
        assertTrue(WebResearch.shouldResearch("Поищи в интернете сравнение движков"))
        assertTrue(WebResearch.shouldResearch("Какие последние данные по Vulkan?"))
    }

    @Test fun detectsReadAndVisitRequests() {
        assertTrue(WebResearch.shouldResearch("Прочитай эту статью и кратко перескажи"))
        assertTrue(WebResearch.shouldResearch("Зайди на сайт документации и изучи API"))
        assertTrue(WebResearch.shouldResearch("Проверь сайт производителя"))
    }

    @Test fun detectsSourceAndNewsRequests() {
        assertTrue(WebResearch.shouldResearch("Подбери источники и ссылки по теме"))
        assertTrue(WebResearch.shouldResearch("Сравни последние новости"))
    }

    @Test fun doesNotSearchForOrdinaryConversation() {
        assertFalse(WebResearch.shouldResearch("Привет, как дела?"))
        assertFalse(WebResearch.shouldResearch("Помоги придумать название"))
    }
}
