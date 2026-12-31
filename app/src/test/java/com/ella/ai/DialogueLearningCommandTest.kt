package com.ella.ai

import org.junit.Assert.*
import org.junit.Test

class DialogueLearningCommandTest {
    @Test fun parsesExplicitRememberCommand() {
        val result = DialogueLearningCommand.parse("Элла, запомни: для моделей всегда используй отдельные редактируемые детали")
        assertEquals("для моделей всегда используй отдельные редактируемые детали", result?.content)
    }

    @Test fun acceptsAlternativeExplicitPhrasing() {
        assertNotNull(DialogueLearningCommand.parse("Сохрани в память, что сцена не должна очищаться при добавлении объекта"))
    }

    @Test fun doesNotTreatOrdinaryConversationAsMemoryCommand() {
        assertNull(DialogueLearningCommand.parse("Мне нравится, когда модели детализированы"))
        assertNull(DialogueLearningCommand.parse("Привет, запомнишь ли ты это?"))
    }

    @Test fun rejectsSecretsAndOversizedContent() {
        assertNull(DialogueLearningCommand.parse("Запомни: мой API key is abcdefghijklmnop"))
        assertNull(DialogueLearningCommand.parse("Запомни: " + "x".repeat(600)))
    }
}
