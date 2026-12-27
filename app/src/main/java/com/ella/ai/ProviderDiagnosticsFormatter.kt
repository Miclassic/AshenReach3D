package com.ella.ai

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
    // Pin the reviewer to a deterministic free instruct model; openrouter/free randomly routes across models.
    const val INDEPENDENT_REVIEW_MODEL = "google/gemma-4-26b-a4b-it:free"
    const val INDEPENDENT_REVIEW_FALLBACK_MODEL = "google/gemma-4-31b-it:free"

    /** Cooldowns are isolated per provider/model; token accounting remains provider-scoped. */
    fun cooldownKey(providerName: String, modelId: String): String = "$providerName|$modelId"

    fun isModelCoolingDown(providerName: String, modelId: String, cooldowns: Map<String, Long>, nowMillis: Long): Boolean =
        (cooldowns[cooldownKey(providerName, modelId)] ?: 0L) > nowMillis

    /** Only OpenRouter review gets the ordered Gemma fallback; Groq keeps its configured model. */
    fun independentReviewModels(providerName: String, requestedModel: String?): List<String> =
        if (providerName == "OpenRouter") {
            listOf(requestedModel?.takeIf { it.isNotBlank() } ?: INDEPENDENT_REVIEW_MODEL,
                INDEPENDENT_REVIEW_FALLBACK_MODEL).distinct()
        } else listOf(requestedModel.orEmpty())

    fun shouldTryReviewFallback(attempts: List<ProviderAttemptRecord>): Boolean = attempts.any {
        it.purpose == "independent_review" && (
            it.outcome in setOf("incomplete_completion", "invalid_completion", "transport_or_parse_error", "cooldown_skipped") ||
            (it.outcome == "http_error" && it.httpCode in setOf(404, 429, 502, 503, 504))
        )
    }

    /** Uses the request-selected model for independent review instead of overwriting it with the provider default. */
    fun resolveModel(providerName: String, purpose: String, requestedModel: String?, configuredModel: String): String =
        if (providerName == "OpenRouter" && purpose == "independent_review" && !requestedModel.isNullOrBlank()) requestedModel else configuredModel

    /** Groq does not use OpenRouter-specific reasoning request options. */
    fun shouldStripReasoning(providerName: String): Boolean = providerName == "Groq"

    fun shouldRetryIncompleteReview(attempts: List<ProviderAttemptRecord>): Boolean =
        attempts.any { it.purpose == "independent_review" && it.outcome == "incomplete_completion" }

    /**
     * Recovers complete procedural_mesh objects from a creation response truncated by the
     * output-token limit (finish_reason=length). Scans the scene_actions array prefix with
     * string-aware brace matching and keeps only fully closed, parseable geometry objects,
     * so a truncated plan still builds something instead of nothing. Returns a minimal valid
     * JSON payload, or null when nothing complete can be recovered.
     */
    fun salvageTruncatedSceneActions(content: String): String? {
        val key = content.indexOf("\"scene_actions\"")
        if (key < 0) return null
        val start = content.indexOf('[', key)
        if (start < 0) return null
        val items = mutableListOf<org.json.JSONObject>()
        var i = start + 1
        while (i < content.length) {
            while (i < content.length && (content[i].isWhitespace() || content[i] == ',')) i++
            if (i >= content.length || content[i] == ']') break
            if (content[i] != '{') break
            var depth = 0; var inStr = false; var esc = false; var j = i
            while (j < content.length) {
                val c = content[j]
                if (inStr) {
                    if (esc) esc = false
                    else if (c == '\\') esc = true
                    else if (c == '"') inStr = false
                } else {
                    when (c) {
                        '"' -> inStr = true
                        '{' -> depth++
                        '}' -> { depth--; if (depth == 0) { j++; break } }
                    }
                }
                j++
            }
            if (depth != 0) break
            val obj = try { org.json.JSONObject(content.substring(i, j)) } catch (_: Exception) { null }
            if (obj != null && obj.optString("type") == "procedural_mesh") items.add(obj)
            i = j
        }
        if (items.isEmpty()) return null
        return org.json.JSONObject()
            .put("reply", "Создание продолжено: часть деталей восстановлена из обрезанного ответа.")
            .put("scene_actions", org.json.JSONArray(items))
            .toString()
    }

    const val SYSTEM_ANDROID_MARKER = "Разрешённые Android-действия:"
    const val SYSTEM_SCENE_MARKER = "Для ELLA ENGINE, если пользователь явно просит создать"
    const val SYSTEM_MEMORY_MARKER = "У тебя есть собственная долговременная память"

    /**
     * Drops rarely-needed instruction blocks from the base system prompt so a short greeting or
     * simple question does not carry the full Android/3D/memory manual. Blocks are re-attached
     * only when the turn actually needs them. Falls back to the full prompt if markers are absent
     * or out of order, so a prompt edit can never silently delete instructions.
     */
    fun trimSystemPrompt(full: String, sceneIntent: Boolean, androidIntent: Boolean, includeMemory: Boolean): String {
        val a = full.indexOf(SYSTEM_ANDROID_MARKER)
        val s = full.indexOf(SYSTEM_SCENE_MARKER)
        val m = full.indexOf(SYSTEM_MEMORY_MARKER)
        if (a < 0 || s < 0 || m < 0 || a > s || s > m) return full
        return buildString {
            append(full.substring(0, a))
            if (androidIntent) append(full.substring(a, s))
            if (sceneIntent) append(full.substring(s, m))
            if (includeMemory) append(full.substring(m))
        }
    }

    /**
     * Compact, token-cheap digest of a proposed answer for independent review. Re-sending the
     * full plan JSON (mesh arrays included) wastes free-tier quota; the reviewer only needs the
     * reply, the operation mix and the assembly grouping to spot gaps and contradictions.
     */
    fun compactPlanSummary(
        reply: String,
        actionTypes: List<String>,
        sceneActionTypes: List<String>,
        assemblyIds: List<String>
    ): String {
        fun counts(types: List<String>): String =
            types.groupingBy { it }.eachCount().entries.sortedBy { it.key }
                .joinToString(", ") { "${it.key}×${it.value}" }.ifBlank { "нет" }
        return buildString {
            append("reply: ").append(reply.take(200)).append('\n')
            append("android_actions: ").append(counts(actionTypes)).append('\n')
            append("scene_actions: ").append(counts(sceneActionTypes))
            val groups = assemblyIds.filter { it.isNotBlank() }.distinct()
            if (groups.isNotEmpty()) append("\nassemblies: ").append(groups.take(6).joinToString(", "))
        }
    }

    /**
     * Bounded backoff for HTTP 429. Honors Retry-After when the server sends it, otherwise uses
     * an exponential base; the wait is capped so a rate-limited free model cannot stall the turn.
     */
    fun rateLimitBackoffMillis(attempt: Int, retryAfterMillis: Long?): Long {
        val base = 2000L * attempt.coerceAtLeast(1)
        val desired = retryAfterMillis?.coerceAtLeast(0L) ?: base
        return desired.coerceIn(1000L, 15000L)
    }

    fun shouldRunIndependentReview(
        isViewportReview: Boolean, hasImage: Boolean, hasBothProviders: Boolean,
        isProviderDiagnostics: Boolean, promptLength: Int, hasSceneContext: Boolean,
        hasWebContext: Boolean, wantsReferences: Boolean
    ): Boolean = !isViewportReview && !hasImage && hasBothProviders &&
        (isProviderDiagnostics || promptLength >= 350 || hasSceneContext || hasWebContext || wantsReferences)

    /** Recognizes provider diagnostics even when the prompt says "diagnose Groq and OpenRouter" without the word provider. */
    fun isProviderDiagnosticsPrompt(prompt: String): Boolean {
        val hasBothProviders = Regex("(?iu)groq").containsMatchIn(prompt) && Regex("(?iu)openrouter").containsMatchIn(prompt)
        val hasDiagnosticIntent = Regex("(?iu)(диагностик|провер|тест|ревью|diagnos|check|test|review)").containsMatchIn(prompt)
        return hasBothProviders && hasDiagnosticIntent ||
            Regex("(?iu)(самодиагностик|провайдер|доступност.{0,40}(groq|openrouter)|(groq|openrouter).{0,40}доступност)").containsMatchIn(prompt)
    }

    /** Diagnostic cards must be derived from observed attempts, never model-authored claims. */
    fun important(attempts: List<ProviderAttemptRecord>): String =
        if (attempts.isEmpty()) {
            "Сетевые попытки не зарегистрированы; доступность провайдеров не подтверждена."
        } else {
            "Статусы сформированы по фактическим попыткам. HTTP 200 сам по себе не означает, что генерация вернула пригодный ответ."
        }

    fun watch(attempts: List<ProviderAttemptRecord>): String =
        if (attempts.any { it.purpose == "independent_review" && it.outcome in setOf("review_failed", "incomplete_completion", "invalid_completion") }) {
            "Проверь итог независимой проверки: она считается выполненной только после получения и разбора ответа."
        } else {
            "Смотри на результат каждого провайдера и итог независимой проверки; незавершённые попытки не считаются успешными."
        }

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
            val latest = events.lastOrNull { it.outcome != "started" } ?: events.last()
            val status = when (latest.outcome) {
                "success" -> "успешный ответ, HTTP ${latest.httpCode ?: "не указан"}." + if (latest.detail.isNotBlank()) " ${latest.detail}." else ""
                "http_error" -> "HTTP-ошибка ${latest.httpCode ?: "не указан"}."
                "incomplete_completion" -> "HTTP ${latest.httpCode ?: "не указан"}, генерация оборвалась по лимиту (finish_reason=length): ${latest.detail.ifBlank { "содержимое ответа отсутствует" }}."
                "invalid_completion" -> "HTTP ${latest.httpCode ?: "не указан"}, провайдер вернул непригодное содержимое: ${latest.detail.ifBlank { "причина не указана" }}."
                "transport_or_parse_error" -> "ошибка транспорта/разбора: ${latest.detail.ifBlank { "подробности отсутствуют" }}."
                "started" -> "запрос начат, но результат не зарегистрирован."
                "cooldown_skipped" -> "запрос не отправлялся: для этой модели действует cooldown."
                "review_validated" -> "ответ независимой проверки получен и JSON разобран, HTTP ${latest.httpCode ?: "не указан"}."
                "review_failed" -> "независимая проверка не завершена: ${latest.detail.ifBlank { "причина не указана" }}."
                else -> "неизвестный результат попытки (${latest.outcome})."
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
