package com.ashen.ai

data class ProviderAttemptRecord(
    val provider: String,
    val model: String,
    val purpose: String,
    val outcome: String,
    val httpCode: Int? = null,
    val detail: String = ""
)

/** Builds user-facing provider diagnostics only from observed runtime events. */
object ProviderDiagnosticsFormatter {
    fun format(attempts: List<ProviderAttemptRecord>): String {
        val providers = listOf("Groq", "OpenRouter")
        val report = mutableListOf<String>()
        report += "Фактические результаты сетевых запросов:"
        for (provider in providers) {
            val events = attempts.filter { it.provider == provider }
            if (events.isEmpty()) {
                report += "$provider: запрос не выполнялся."
                continue
            }
            val latest = events.lastOrNull {
                it.outcome in setOf("success", "http_error", "transport_or_parse_error", "started")
            } ?: events.last()
            val status = when (latest.outcome) {
                "success" -> "успешный ответ, HTTP ${latest.httpCode ?: "не указан"}."
                "http_error" -> "HTTP-ошибка ${latest.httpCode ?: "не указан"}."
                "incomplete_completion" -> "HTTP ${latest.httpCode ?: "не указан"}, генерация оборвалась по лимиту (finish_reason=length): ${latest.detail.ifBlank { "содержимое ответа отсутствует" }}."
                "invalid_completion" -> "HTTP ${latest.httpCode ?: "не указан"}, провайдер вернул непригодное содержимое: ${latest.detail.ifBlank { "причина не указана" }}."
                "transport_or_parse_error" -> "ошибка транспорта/разбора: ${latest.detail.ifBlank { "подробности отсутствуют" }}."
                "started" -> "запрос начат, но результат не зарегистрирован."
                else -> "${latest.outcome}."
            }
            report += "$provider (${latest.model}): $status"
        }
        val review = attempts.lastOrNull { it.purpose == "independent_review" && it.outcome in setOf("review_validated", "review_failed") }
        report += when (review?.outcome) {
            "review_validated" -> "Независимая проверка: выполнена вторым провайдером; ответ получен и JSON проверки разобран."
            "review_failed" -> "Независимая проверка: НЕ выполнена. ${review.detail}"
            else -> "Независимая проверка: не подтверждена фактическим результатом."
        }
        return report.joinToString("\n")
    }
}
