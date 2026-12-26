package com.ashen.ai

import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderDiagnosticsFormatterTest {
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

        val passed = ProviderDiagnosticsFormatter.format(listOf(
            ProviderAttemptRecord("Groq", "model-a", "primary", "success", 200),
            ProviderAttemptRecord("OpenRouter", "model-b", "independent_review", "review_validated", 200)
        ))
        assertTrue(passed.contains("Независимая проверка: выполнена вторым провайдером"))
    }
}
