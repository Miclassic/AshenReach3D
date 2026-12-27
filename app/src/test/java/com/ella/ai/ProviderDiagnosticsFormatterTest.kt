package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderDiagnosticsFormatterTest {
    @Test
    fun openRouterReviewHasFixedTwoModelFallbackAndGroqDoesNot() {
        assertTrue(ProviderDiagnosticsFormatter.independentReviewModels("OpenRouter", ProviderDiagnosticsFormatter.INDEPENDENT_REVIEW_MODEL) == listOf(
            "google/gemma-4-26b-a4b-it:free", "google/gemma-4-31b-it:free"
        ))
        assertTrue(ProviderDiagnosticsFormatter.independentReviewModels("Groq", "openai/gpt-oss-120b") == listOf("openai/gpt-oss-120b"))
    }

    @Test
    fun systemPromptDropsIrrelevantBlocksButKeepsNeededOnes() {
        val full = "CORE. " + ProviderDiagnosticsFormatter.SYSTEM_ANDROID_MARKER + " android. " +
            ProviderDiagnosticsFormatter.SYSTEM_SCENE_MARKER + " scene. " +
            ProviderDiagnosticsFormatter.SYSTEM_MEMORY_MARKER + " memory."
        assertEquals("CORE. ", ProviderDiagnosticsFormatter.trimSystemPrompt(full, false, false, false))
        val creation = ProviderDiagnosticsFormatter.trimSystemPrompt(full, true, false, false)
        assertTrue(creation.contains(ProviderDiagnosticsFormatter.SYSTEM_SCENE_MARKER))
        assertFalse(creation.contains(ProviderDiagnosticsFormatter.SYSTEM_ANDROID_MARKER))
        assertFalse(creation.contains(ProviderDiagnosticsFormatter.SYSTEM_MEMORY_MARKER))
        val android = ProviderDiagnosticsFormatter.trimSystemPrompt(full, false, true, true)
        assertTrue(android.contains(ProviderDiagnosticsFormatter.SYSTEM_ANDROID_MARKER))
        assertTrue(android.contains(ProviderDiagnosticsFormatter.SYSTEM_MEMORY_MARKER))
        assertFalse(android.contains(ProviderDiagnosticsFormatter.SYSTEM_SCENE_MARKER))
        assertEquals("no markers", ProviderDiagnosticsFormatter.trimSystemPrompt("no markers", true, true, true))
    }

    @Test
    fun compactPlanSummaryIsSmallAndStructural() {
        val summary = ProviderDiagnosticsFormatter.compactPlanSummary(
            "Создаю клавиатуру", listOf("open_app"),
            listOf("procedural_mesh", "procedural_mesh", "set_material"),
            listOf("kb", "kb", "")
        )
        assertTrue(summary.contains("procedural_mesh×2"))
        assertTrue(summary.contains("set_material×1"))
        assertTrue(summary.contains("assemblies: kb"))
        assertTrue(summary.length < 400)
    }

    @Test
    fun rateLimitBackoffIsBoundedAndHonorsRetryAfter() {
        assertEquals(2000L, ProviderDiagnosticsFormatter.rateLimitBackoffMillis(1, null))
        assertEquals(4000L, ProviderDiagnosticsFormatter.rateLimitBackoffMillis(2, null))
        assertEquals(5000L, ProviderDiagnosticsFormatter.rateLimitBackoffMillis(1, 5000L))
        assertEquals(15000L, ProviderDiagnosticsFormatter.rateLimitBackoffMillis(1, 60000L))
        assertEquals(1000L, ProviderDiagnosticsFormatter.rateLimitBackoffMillis(1, 10L))
    }

    @Test
    fun cooldownsAreScopedToProviderAndModel() {
        val cooldowns = mapOf(ProviderDiagnosticsFormatter.cooldownKey("OpenRouter", "google/gemma-4-26b-a4b-it:free") to 5000L)
        assertTrue(ProviderDiagnosticsFormatter.isModelCoolingDown("OpenRouter", "google/gemma-4-26b-a4b-it:free", cooldowns, 1000L))
        assertFalse(ProviderDiagnosticsFormatter.isModelCoolingDown("OpenRouter", "google/gemma-4-31b-it:free", cooldowns, 1000L))
        assertFalse(ProviderDiagnosticsFormatter.isModelCoolingDown("OpenRouter", "openrouter/free", cooldowns, 1000L))
        assertFalse(ProviderDiagnosticsFormatter.isModelCoolingDown("Groq", "openai/gpt-oss-120b", cooldowns, 1000L))
    }

    @Test
    fun reviewFallbackIsTriggeredForPreviouslyCooledModelWithoutSendingItAgain() {
        assertTrue(ProviderDiagnosticsFormatter.shouldTryReviewFallback(listOf(
            ProviderAttemptRecord("OpenRouter", "google/gemma-4-26b-a4b-it:free", "independent_review", "cooldown_skipped", null, "cooldown active")
        )))
    }

    @Test
    fun fallbackSuccessUsesSecondModelAndFailureRetainsBothModelReasons() {
        val passed = ProviderDiagnosticsFormatter.format(listOf(
            ProviderAttemptRecord("OpenRouter", "google/gemma-4-26b-a4b-it:free", "independent_review", "http_error", 429, "upstream rate limited"),
            ProviderAttemptRecord("OpenRouter", "google/gemma-4-31b-it:free", "independent_review", "success", 200, "finish_reason=stop, content_present=true, valid_json=true"),
            ProviderAttemptRecord("OpenRouter", "google/gemma-4-31b-it:free", "independent_review", "review_validated", 200)
        ))
        assertTrue(passed.contains("google/gemma-4-31b-it:free"))
        assertTrue(passed.contains("Независимая проверка: выполнена вторым провайдером"))

        val failed = ProviderDiagnosticsFormatter.format(listOf(
            ProviderAttemptRecord("OpenRouter", "google/gemma-4-26b-a4b-it:free", "independent_review", "http_error", 429, "A rate limited"),
            ProviderAttemptRecord("OpenRouter", "google/gemma-4-31b-it:free", "independent_review", "http_error", 429, "B rate limited"),
            ProviderAttemptRecord("OpenRouter", "google/gemma-4-31b-it:free", "independent_review", "review_failed", 429,
                "26b HTTP 429: A rate limited | 31b HTTP 429: B rate limited")
        ))
        assertTrue(failed.contains("26b HTTP 429: A rate limited"))
        assertTrue(failed.contains("31b HTTP 429: B rate limited"))
        assertFalse(failed.contains("review_failed"))
    }

    @Test
    fun reviewFallbackIsTriggeredOnlyByRetryableModelFailures() {
        assertTrue(ProviderDiagnosticsFormatter.shouldTryReviewFallback(listOf(
            ProviderAttemptRecord("OpenRouter", "gemma-a", "independent_review", "http_error", 429, "rate limited")
        )))
        assertTrue(ProviderDiagnosticsFormatter.shouldTryReviewFallback(listOf(
            ProviderAttemptRecord("OpenRouter", "gemma-a", "independent_review", "incomplete_completion", 200)
        )))
        assertFalse(ProviderDiagnosticsFormatter.shouldTryReviewFallback(listOf(
            ProviderAttemptRecord("OpenRouter", "gemma-a", "independent_review", "http_error", 401, "unauthorized")
        )))
    }

    @Test
    fun independentReviewUsesPinnedJsonCapableInstructModel() {
        assertTrue(ProviderDiagnosticsFormatter.INDEPENDENT_REVIEW_MODEL == "google/gemma-4-26b-a4b-it:free")
        assertFalse(ProviderDiagnosticsFormatter.INDEPENDENT_REVIEW_MODEL == "openrouter/free")
    }

    @Test
    fun stripsOpenRouterReasoningOptionsOnlyForGroqRequests() {
        assertTrue(ProviderDiagnosticsFormatter.shouldStripReasoning("Groq"))
        assertFalse(ProviderDiagnosticsFormatter.shouldStripReasoning("OpenRouter"))
    }

    @Test
    fun dispatcherPreservesPinnedModelOnlyForOpenRouterIndependentReview() {
        assertTrue(ProviderDiagnosticsFormatter.resolveModel(
            "OpenRouter", "independent_review", ProviderDiagnosticsFormatter.INDEPENDENT_REVIEW_MODEL, "openrouter/free"
        ) == "google/gemma-4-26b-a4b-it:free")
        assertTrue(ProviderDiagnosticsFormatter.resolveModel("OpenRouter", "primary", "", "openrouter/free") == "openrouter/free")
        assertTrue(ProviderDiagnosticsFormatter.resolveModel("OpenRouter", "independent_review", null, "openrouter/free") == "openrouter/free")
        assertTrue(ProviderDiagnosticsFormatter.resolveModel(
            "Groq", "independent_review", ProviderDiagnosticsFormatter.INDEPENDENT_REVIEW_MODEL, "openai/gpt-oss-120b"
        ) == "openai/gpt-oss-120b")
    }

    @Test
    fun independentReviewRetryUsesRecordedIncompleteOutcomeNotLocalizedErrorText() {
        assertTrue(ProviderDiagnosticsFormatter.shouldRetryIncompleteReview(listOf(
            ProviderAttemptRecord("OpenRouter", "openrouter/free", "independent_review", "incomplete_completion", 200,
                "finish_reason=stop, content_present=false")
        )))
        assertFalse(ProviderDiagnosticsFormatter.shouldRetryIncompleteReview(listOf(
            ProviderAttemptRecord("OpenRouter", "openrouter/free", "independent_review", "invalid_completion", 200)
        )))
    }

    @Test
    fun recognizesDiagnosticsNamingBothProvidersWithoutUsingProviderKeyword() {
        assertTrue(ProviderDiagnosticsFormatter.isProviderDiagnosticsPrompt(
            "Проведи диагностику взаимодействия Groq и OpenRouter после последнего обновления. Проверь основной запрос и независимое ревью."
        ))
        assertTrue(ProviderDiagnosticsFormatter.isProviderDiagnosticsPrompt(
            "Проверь доступность провайдеров Groq и OpenRouter."
        ))
        assertFalse(ProviderDiagnosticsFormatter.isProviderDiagnosticsPrompt(
            "Создай сцену с воротами и башней."
        ))
        assertFalse(ProviderDiagnosticsFormatter.isProviderDiagnosticsPrompt(
            "Расскажи, чем отличаются Groq и OpenRouter."
        ))
    }

    @Test
    fun providerDiagnosticsForcesIndependentReviewEvenForShortPrompts() {
        assertTrue(ProviderDiagnosticsFormatter.shouldRunIndependentReview(false, false, true, true, 48, false, false, false))
        assertFalse(ProviderDiagnosticsFormatter.shouldRunIndependentReview(false, false, false, true, 48, false, false, false))
        assertFalse(ProviderDiagnosticsFormatter.shouldRunIndependentReview(true, false, true, true, 48, false, false, false))
    }

    @Test
    fun providerDiagnosticCardsIgnoreModelGeneratedClaims() {
        val attempts = listOf(
            ProviderAttemptRecord("Groq", "openai/gpt-oss-120b", "primary", "success", 200),
            ProviderAttemptRecord("OpenRouter", "openrouter/free", "independent_review", "incomplete_completion", 200)
        )
        val important = ProviderDiagnosticsFormatter.important(attempts)
        val watch = ProviderDiagnosticsFormatter.watch(attempts)

        assertTrue(important.contains("фактическим попыткам"))
        assertTrue(important.contains("HTTP 200"))
        assertTrue(watch.contains("независимой проверки"))
        assertFalse(important.contains("не поддерживаются"))
        assertFalse(watch.contains("не пытайтесь запускать код"))
        assertTrue(ProviderDiagnosticsFormatter.important(emptyList()).contains("не подтверждена"))
    }

    @Test
    fun successfulAttemptIncludesObservedCompletionMetadata() {
        val report = ProviderDiagnosticsFormatter.format(listOf(
            ProviderAttemptRecord("OpenRouter", "google/gemma-4-26b-a4b-it:free", "independent_review", "success", 200,
                "finish_reason=stop, content_present=true, valid_json=true")
        ))
        assertTrue(report.contains("google/gemma-4-26b-a4b-it:free"))
        assertTrue(report.contains("finish_reason=stop, content_present=true, valid_json=true"))
    }

    @Test
    fun successfulPrimaryAndUnfinishedSecondProviderAreNotReportedAsBothUnavailable() {
        val report = ProviderDiagnosticsFormatter.format(listOf(
            ProviderAttemptRecord("Groq", "openai/gpt-oss-120b", "primary", "success", 200),
            ProviderAttemptRecord("OpenRouter", "openrouter/free", "independent_review", "incomplete_completion", 200, "finish_reason=length, content_present=false")
        ))
        assertTrue(report.contains("Groq (openai/gpt-oss-120b): успешный ответ, HTTP 200"))
        assertTrue(report.contains("OpenRouter (openrouter/free): HTTP 200, генерация оборвалась по лимиту (finish_reason=length)"))
        assertTrue(report.contains("Независимая проверка: не подтверждена"))
    }

    @Test
    fun httpErrorsAndTransportErrorsAreExplicit() {
        val report = ProviderDiagnosticsFormatter.format(listOf(
            ProviderAttemptRecord("Groq", "model-a", "primary", "http_error", 429, "rate limited"),
            ProviderAttemptRecord("OpenRouter", "model-b", "primary", "transport_or_parse_error", null, "SocketTimeoutException")
        ))
        assertTrue(report.contains("Groq (model-a): HTTP-ошибка 429"))
        assertTrue(report.contains("OpenRouter (model-b): ошибка транспорта/разбора: SocketTimeoutException"))
    }

    @Test
    fun independentReviewRequiresValidatedReviewOutcome() {
        val failed = ProviderDiagnosticsFormatter.format(listOf(
            ProviderAttemptRecord("Groq", "model-a", "primary", "success", 200),
            ProviderAttemptRecord("OpenRouter", "model-b", "independent_review", "review_failed", null, "HTTP 503")
        ))
        assertTrue(failed.contains("Независимая проверка: НЕ выполнена. HTTP 503"))
        assertTrue(failed.contains("OpenRouter (model-b): независимая проверка не завершена: HTTP 503."))
        assertFalse(failed.contains("review_failed"))

        val passed = ProviderDiagnosticsFormatter.format(listOf(
            ProviderAttemptRecord("Groq", "model-a", "primary", "success", 200),
            ProviderAttemptRecord("OpenRouter", "model-b", "independent_review", "review_validated", 200)
        ))
        assertTrue(passed.contains("Независимая проверка: выполнена вторым провайдером"))
        assertTrue(passed.contains("OpenRouter (model-b): ответ независимой проверки получен и JSON разобран, HTTP 200."))
        assertFalse(passed.contains("review_validated"))
    }
}
