# ASHEN AI — единый файл для независимого аудита

> Снимок исходников подготовлен из ветки `fix/integrated-live-ui-provider` репозитория `Miclassic/AshenReach3D`.
> Это диагностический пакет для передачи другой нейросети. Он не заменяет исходные файлы и сам по себе не является исполняемым модулем.

## 1. Что попросить проверить

Проведи независимый технический аудит Android-ассистента Ashen и автономного GitHub Actions агента. Найди конкретные ошибки в маршрутизации Groq/OpenRouter, повторных попытках, обработке 429/503/504/413, оценке лимитов, выборе модели, обработке пустых/обрезанных ответов, сохранении ключей и отображении LIVE-журнала. Проверь, действительно ли Android runtime переключается на независимого провайдера, а не повторяет тот же OpenRouter free route. Проверь, не смешаны ли Android runtime и серверный GitHub Actions агент. Для каждого замечания укажи точный файл, функцию, условие, сценарий воспроизведения и минимальное исправление. Не выдумывай функции, которых нет в приложении. Не предлагай считать интернет-поиск/скачивание изображений реализованными: эти возможности пока не подтверждены. Не переписывай весь проект без необходимости. Не удаляй функции. Не сливай PR и не публикуй релиз.

## 2. Репозиторий и состояние

- Репозиторий: https://github.com/Miclassic/AshenReach3D
- Ветка снимка: `fix/integrated-live-ui-provider`
- PR: https://github.com/Miclassic/AshenReach3D/pull/64 (Draft, не слит)
- Снимок кода сделан с HEAD, указанного в PR на момент подготовки файла.
- GitHub Actions последнего коммита: run `52014201393`, conclusion `success`.
- Успешная CI-сборка подтверждает компиляцию и тесты, но не доказывает реальное переключение провайдеров на телефоне. Нужен отдельный runtime-тест на устройстве с обоими ключами.
- Не помещать в этот файл реальные API-ключи, GitHub token, секреты или значения из настроек пользователя.

## 3. Архитектура: две разные системы

### Android runtime Ashen

`MainActivity.kt` управляет экраном чата, отправкой запроса, локальными ключами, диспетчером Groq/OpenRouter и LIVE-журналом. Это основной участок при ошибках обычного общения с Ашей.

### Автономный программист Ashi в GitHub Actions

` .github/ashen_agent/openrouter_client.py` и `autonomous.py` выполняются на runner GitHub Actions. Workflow — `.github/workflows/ashen-autonomous.yml`. Это отдельный серверный процесс, не тот же самый код, что Android runtime.

Важно: workflow содержит шаг, который получает `autonomous.py`, `openrouter_client.py` и связанные файлы из `origin/main` через `git show FETCH_HEAD:...`. Поэтому при запуске workflow фактическая версия серверного агента может загружаться из `main`, даже если пользователь выбрал другую рабочую ветку для изменений. Это поведение нужно учитывать при проверке версий.

## 4. Ошибка, которую пользователь наблюдал на телефоне

Запрос: «найди в интернете референсы и создай стол деревянный».

На экране было:

- OpenRouter HTTP 503; провайдер Nvidia; текст ошибки: safety screening temporarily unavailable.
- Затем OpenRouter HTTP 504; внутри `previous_errors` находилась ошибка 429 от Google AI Studio.
- Указанная upstream-модель: `google/gemma-4-31b-it:free`, временно достигшая rate limit.
- Итог: приложение показало ошибку и не выдало ответ.

Это говорит о сбое выбранного OpenRouter-маршрута и upstream-провайдера. Само по себе это ещё не доказывает, что приложение попробовало отдельный ключ Groq. Проверять нужно реальную последовательность `eligible` провайдеров в Android-функции ниже и фактические настройки ключей на устройстве.

Также в старом журнале отображался этап «ИЗОБРАЖЕНИЕ», хотя пользователь не прикреплял изображение. В текущем снимке добавлен флаг `visualScanActive`: событие завершения анализа изображения должно появляться только после фактического `beginScan()`.

## 5. Android runtime — LIVE UI, отправка и провайдеры

Файл: `app/src/main/java/com/ashen/ai/MainActivity.kt`

### 5.1 LIVE activity card (строки 719–860)

```kotlin
    private fun startLiveActivity(title: String, detail: String) {
        liveActivityAnimator?.cancel()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(12), dp(13), dp(12))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xff17263a.toInt(), 0xff20223b.toInt())
            ).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), 0xff536caa.toInt())
            }
            elevation = dp(2).toFloat()
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val icon = TextView(this).apply {
            text = "◈"; textSize = 23f; gravity = Gravity.CENTER
            setTextColor(0xff78d8ef.toInt()); background = rounded(0xff263c58.toInt(), 13)
        }
        header.addView(icon, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(10) })
        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleView = TextView(this).apply {
            text = title; textSize = 13f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            setTextColor(0xffedf5ff.toInt())
        }
        val detailView = TextView(this).apply {
            text = detail; textSize = 11f; setTextColor(0xffa9c5df.toInt())
            setPadding(0, dp(3), 0, 0)
        }
        labels.addView(titleView); labels.addView(detailView)
        header.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        val badge = TextView(this).apply {
            text = "LIVE"; textSize = 9f; letterSpacing = 0.12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(0xff78e3cf.toInt()); background = rounded(0xff1d4549.toInt(), 8)
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        header.addView(badge)
        card.addView(header)
        card.addView(View(this).apply { setBackgroundColor(0x665b83b4) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(8) })
        val entries = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        card.addView(entries)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.START
            setPadding(0, dp(4), 0, dp(10))
        }
        row.addView(card, LinearLayout.LayoutParams(0, -2, 1f))
        log.addView(row, LinearLayout.LayoutParams(-1, -2))
        liveActivityCard = card; liveActivityTitle = titleView; liveActivityDetail = detailView
        liveActivityLog = entries; liveActivityIcon = icon; liveActivityBadge = badge
        liveActivityAnimator = android.animation.ObjectAnimator.ofFloat(icon, "rotation", 0f, 360f).apply {
            duration = 4200L; repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator(); start()
        }
        row.alpha = 0f; row.translationY = dp(12).toFloat()
        row.animate().alpha(1f).translationY(0f).setDuration(320L).start()
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun updateLiveActivity(title: String? = null, detail: String? = null) {
        title?.let { liveActivityTitle?.text = it }
        detail?.let { liveActivityDetail?.text = it }
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** Factual console/progress output stays inside the activity card instead of flooding chat. */
    private fun appendLiveActivityLog(label: String, message: String, isError: Boolean = false) {
        val container = liveActivityLog ?: return
        val line = TextView(this).apply {
            text = "› $label  $message"; textSize = 10.5f
            typeface = android.graphics.Typeface.create("monospace", android.graphics.Typeface.NORMAL)
            setTextColor(if (isError) 0xffff9a9a.toInt() else 0xffc4d5e8.toInt())
            setPadding(0, dp(3), 0, dp(3)); setTextIsSelectable(true)
        }
        container.addView(line)
        while (container.childCount > 7) container.removeViewAt(0)
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun finishLiveActivity(success: Boolean, detail: String, terminalState: String = if (success) "DONE" else "FAILED") {
        liveActivityAnimator?.cancel(); liveActivityAnimator = null
        liveActivityIcon?.apply {
            text = when (terminalState) { "CANCELLED" -> "Ⅱ"; "DONE" -> "✓"; else -> "!" }
            rotation = 0f
            setTextColor(if (success) 0xff83e6bd.toInt() else if (terminalState == "CANCELLED") 0xffffcf86.toInt() else 0xffff9292.toInt())
        }
        liveActivityBadge?.apply {
            text = terminalState
            setTextColor(when (terminalState) { "DONE" -> 0xff83e6bd.toInt(); "CANCELLED" -> 0xffffcf86.toInt(); else -> 0xffff9292.toInt() })
            background = rounded(when (terminalState) { "DONE" -> 0xff1d4540.toInt(); "CANCELLED" -> 0xff493b24.toInt(); else -> 0xff492b34.toInt() }, 8)
        }
        liveActivityCard?.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            if (success) intArrayOf(0xff17372f.toInt(), 0xff1d3040.toInt())
            else if (terminalState == "CANCELLED") intArrayOf(0xff403522.toInt(), 0xff302b3b.toInt())
            else intArrayOf(0xff40232b.toInt(), 0xff30243b.toInt())
        ).apply {
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), if (success) 0xff4b9e83.toInt() else if (terminalState == "CANCELLED") 0xffb18a4d.toInt() else 0xffad5968.toInt())
        }
        updateLiveActivity(
            when (terminalState) { "DONE" -> "Задача завершена"; "CANCELLED" -> "Задача отменена"; else -> "Задача завершилась с ошибкой" },
            detail
        )
    }

    /**
     * Bounds optional context before sending it to OpenRouter. Prompt and saved-scene evidence
     * are prioritized; oversized optional context is truncated with an explicit marker.
     */
    private fun boundedUserContent(
        prompt: String,
        scene: String,
        memory: String,
        web: String,
        references: String,
        suffix: String
    ): String {
        val limit = 7000
        val out = StringBuilder()
        fun appendSection(value: String, sectionLimit: Int) {
            if (value.isBlank() || out.length >= limit) return
            if (out.isNotEmpty()) out.append("\n\n")
            val available = (limit - out.length).coerceAtLeast(0)
            val take = minOf(sectionLimit, available)
            if (take <= 0) return
            val normalized = value.trim()
            if (normalized.length <= take) out.append(normalized)
            else out.append(normalized.take((take - 32).coerceAtLeast(0)))
                .append("\n[контекст сокращён для лимита запроса]")
        }
        // Scene QA is compact and prioritized so every saved object is represented
        // before optional memory/web/reference context can consume the request context budget.
        appendSection(prompt, 1000)
        appendSection(scene, 5500)
        appendSection(memory, 150)
        appendSection(web, 150)
        appendSection(references, 100)
        appendSection(suffix, 100)
        return out.toString()
    }

    private fun requestedLampShadeColor(prompt: String): String? {
        val text = prompt.lowercase().replace('ё', 'е')
        return when {
            Regex("green|зел[её]н\\w*").containsMatchIn(text) -> "green"
            Regex("red|красн\\w*").containsMatchIn(text) -> "red"
            Regex("blue|син\\w*|голуб\\w*").containsMatchIn(text) -> "blue"
            Regex("white|бел\\w*").containsMatchIn(text) -> "white"
            Regex("black|черн\\w*").containsMatchIn(text) -> "black"
            Regex("yellow|желт\\w*").containsMatchIn(text) -> "yellow"
            Regex("purple|фиолетов\\w*").containsMatchIn(text) -> "purple"
            Regex("orange|оранжев\\w*").containsMatchIn(text) -> "orange"
            Regex("cream|кремов\\w*").containsMatchIn(text) -> "cream"
            Regex("pink|розов\\w*").containsMatchIn(text) -> "pink"
            Regex("brown|коричнев\\w*").containsMatchIn(text) -> "brown"
            Regex("silver|серебр\\w*").containsMatchIn(text) -> "silver"
            Regex("gray|grey|сер\\w*").containsMatchIn(text) -> "gray"
            Regex("gold|золот\\w*").containsMatchIn(text) -> "gold"
            Regex("teal|бирюз\\w*").containsMatchIn(text) -> "teal"
            else -> null
        }
    }

    private fun currentSceneContext(prompt: String): String {
        // Include diagnostic scene data for visual symptoms and asset questions, not only
        // prompts that literally contain the word "scene".
        val sceneRelated = Regex(
            "(?iu)(сцен|объект|трансформац|кресл|клавиатур|клавиш|компьютер|ноутбук|мыш|монитор|стол|ламп|абажур|комнат|интерьер|печатн|машинк|стул|устройств|предмет|модел|геометр|проверк|овал|шахмат|материал|текстур|подуш|спинк|меш|mesh|\\bid\\s*[=:])"
        ).containsMatchIn(prompt)
        if (!sceneRelated) return ""
        val raw = getSharedPreferences("ashen_engine_scene", MODE_PRIVATE).getString("scene", null)
            ?: return "\n\nСОСТОЯНИЕ СЦЕНЫ: сохранённый снимок отсутствует. Не выдумывай объекты, ID или координаты."
        return try {
            SceneContextDiagnostics.build(JSONObject(raw))
        } catch (_: Exception) {
            "\n\nСОСТОЯНИЕ СЦЕНЫ: сохранённые данные прочитать не удалось. Не выдумывай список объектов или их свойства."
        }
    }
```

### 5.2 Отправка запроса и диспетчер провайдеров (строки 900–1410)

```kotlin

    private fun sendRequest() {
        val prompt = input.text.toString().trim()
        if (prompt.isEmpty()) return
        val imageForRequest = visualCapture

        // Route explicit engineering diagnostics locally; do not rely on free-form model actions.
        val shouldDispatchAutonomously = try {
            AutonomousIntentRouter.shouldDispatch(prompt)
        } catch (error: Exception) {
            addMessage("Ashen AI", "Не удалось определить тип запроса: ${error.javaClass.simpleName}: ${error.message ?: "без подробностей"}")
            status.text = "Ошибка маршрутизации запроса"
            return
        }
        if (imageForRequest == null && shouldDispatchAutonomously) {
            input.setText("")
            addMessage("Ты", prompt)
            startLiveActivity("Аша выполняет задачу", "Подключаю автономного агента и отслеживаю этапы в реальном времени.")
            appendLiveActivityLog("СИСТЕМА", "Запрос принят, готовлю запуск GitHub Actions.")
            status.text = "Передаю задачу автономному агенту…"
            try {
                worker.execute {
                    try {
                        dispatchAutonomousAgent(prompt, 2)
                    } catch (error: Exception) {
                        runOnUiThread {
                            finishLiveActivity(false, "Не удалось запустить автономную задачу.")
                            appendLiveActivityLog("ОШИБКА", "${error.javaClass.simpleName}: ${error.message ?: "без подробностей"}", true)
                            addMessage("Ashen AI", "Не удалось запустить автономную задачу: ${error.javaClass.simpleName}. Проверь настройки GitHub и повтори попытку.")
                            status.text = "Ошибка запуска автономного режима"
                        }
                    }
                }
            } catch (error: Exception) {
                addMessage("Ashen AI", "Не удалось запустить фоновую задачу: ${error.javaClass.simpleName}")
                status.text = "Ошибка запуска автономного режима"
            }
            return
        }

        // Handle app + text-entry requests locally, without relying on the model.
        val composeMatch = Regex("""(?iu)^\s*(?:пожалуйста[,]?\s*)?(?:открой|открыть|запусти|запустить)\s+(?:мне\s+)?(?:приложение\s+)?(.+?)\s+и\s+(?:напиши|введи|набери)\s+(?:там\s+)?[«"']?(.+?)[»"']?\s*[.!?]*$""").find(prompt)
        if (composeMatch != null) {
            val appName = composeMatch.groupValues[1].trim()
            val messageText = composeMatch.groupValues[2].trim().removeSurrounding("«", "»").removeSurrounding("\"").removeSurrounding("'")
            if (appName.isNotBlank() && messageText.isNotBlank()) {
                input.setText("")
                addMessage("Ты", prompt)
                addMessage("Ashen AI", "Открою «$appName» и вставлю текст «$messageText» в поле ввода. Отправлять сообщение не буду.")
                pending = JSONArray()
                    .put(JSONObject().put("type", "open_app").put("app_name", appName).put("label", "Открыть приложение $appName"))
                    .put(JSONObject().put("type", "input_text").put("text", messageText).put("label", "Вставить текст: $messageText"))
                showPlanActions()
                return
            }
        }

        // Handle simple app-launch commands locally; do not rely on the language model
        // to know Android package IDs.
        val launchMatch = Regex("""(?iu)^\s*(?:пожалуйста[,]?\s*)?(?:открой|открыть|запусти|запустить)\s+(?:мне\s+)?(?:приложение\s+)?(.+?)\s*[.!?]*$""").find(prompt)
        if (launchMatch != null) {
            val appName = launchMatch.groupValues[1].trim()
                .removeSuffix(" на телефоне").removeSuffix(" на смартфоне").trim()
            if (appName.isNotBlank()) {
                input.setText("")
                addMessage("Ты", prompt)
                addMessage("Ashen AI", "Найду установленное приложение «$appName». Проверь план и подтверди открытие.")
                pending = JSONArray().put(JSONObject()
                    .put("type", "open_app")
                    .put("app_name", appName)
                    .put("label", "Открыть приложение $appName"))
                showPlanActions()
                return
            }
        }

        val groqKey = prefs.getString("groq_api_key", prefs.getString("api_key", "")) ?: ""
        val openRouterKey = prefs.getString("openrouter_api_key", "") ?: ""
        if (groqKey.isBlank() && openRouterKey.isBlank()) {
            AgentAccessibilityService.instance?.onCaptureConsumed()
            addMessage("Ashen AI", "Добавь хотя бы один API-ключ — Groq или OpenRouter — в «Настройки».")
            return
        }
        input.setText("")
        if (imageForRequest != null) visualCapture = null
        addMessage("Ты", prompt)
        startLiveActivity(
            if (imageForRequest != null) "Аша изучает изображение" else "Аша обрабатывает запрос",
            if (imageForRequest != null) "Подготавливаю изображение и проверяю содержимое."
            else "Анализирую запрос и подбираю нужный контекст."
        )
        appendLiveActivityLog("СТАРТ", if (imageForRequest != null) "Получено изображение для анализа." else "Сообщение принято.")
        val visualAnalysis = imageForRequest != null
        status.text = if (visualAnalysis) "Изучаю изображение…" else "Анализирую запрос…"
        if (visualAnalysis) beginScan()
        worker.execute {
            try {
                fun executeProviderRequest(requestBody: JSONObject, allowReducedPayloadRetry: Boolean = false, excludedProvider: String? = null): Triple<Int, String, String> {
                    val serializedMessages = requestBody.optJSONArray("messages")?.toString().orEmpty()
                    val imageRequest = serializedMessages.contains("\"image_url\"")
                    // Base64 image bytes are not text tokens. Estimate their vision budget
                    // separately so a large encoded bitmap does not falsely exhaust TPM headroom.
                    val tokenEstimateText = if (imageRequest) {
                        serializedMessages.replace(Regex("data:image/[^;]+;base64,[A-Za-z0-9+/=]+"), "<image_payload>")
                    } else serializedMessages
                    val imageCount = if (imageRequest) Regex("\"image_url\"").findAll(serializedMessages).count() else 0
                    val requestedTokens = (requestBody.optInt("max_tokens", 0) +
                        (tokenEstimateText.length + 1) / 2 + imageCount * 4096).coerceAtLeast(1)
                    val providers = mutableListOf<Triple<String, String, String>>()
                    if (groqKey.isNotBlank()) {
                        val groqModel = if (imageRequest) "qwen/qwen3.8-27b" else "openai/gpt-oss-120b"
                        providers.add(Triple("Groq", "https://api.groq.com/openai/v1/chat/completions", groqKey + "|" + groqModel))
                    }
                    if (openRouterKey.isNotBlank()) {
                        providers.add(Triple("OpenRouter", "https://openrouter.ai/api/v1/chat/completions", openRouterKey + "|openrouter/free"))
                    }
                    val now = System.currentTimeMillis()
                    val eligible = providers.filter { provider ->
                        if (provider.first == excludedProvider) return@filter false
                        val cooldown = providerCooldownUntil[provider.first] ?: 0L
                        val observedAt = providerRemainingObservedAt[provider.first] ?: 0L
                        val remaining = if (now - observedAt <= 60000L) providerRemainingTokens[provider.first] else null
                        cooldown <= now && (remaining == null || remaining >= requestedTokens)
                    }.sortedWith(compareByDescending<Triple<String, String, String>> {
                        val observedAt = providerRemainingObservedAt[it.first] ?: 0L
                        if (now - observedAt <= 60000L) providerRemainingTokens[it.first] ?: -1L else -1L
                    })
                    val failures = mutableListOf<String>()
                    if (eligible.isEmpty()) {
                        throw Exception("Оба провайдера временно недоступны по полученным лимитам или cooldown. Оценка запроса: около $requestedTokens токенов. Запрос не отправлялся.")
                    }
                    for ((providerName, endpoint, credentialAndModel) in eligible) {
                        val separator = credentialAndModel.indexOf('|')
                        val apiKey = credentialAndModel.substring(0, separator)
                        val modelId = credentialAndModel.substring(separator + 1)
                        runOnUiThread { appendLiveActivityLog("ПРОВАЙДЕР", "Запрос: $providerName · $modelId") }
                        var requestConnection: HttpURLConnection? = null
                        try {
                            val providerBody = JSONObject(requestBody.toString()).put("model", modelId)
                            if (providerName == "Groq") {
                                val tokenBudget = providerBody.optInt("max_tokens", 0)
                                providerBody.remove("max_tokens")
                                if (tokenBudget > 0) providerBody.put("max_completion_tokens", tokenBudget)
                            }
                            requestConnection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 60000; doOutput = true
                                setRequestProperty("Content-Type", "application/json")
                                setRequestProperty("Authorization", "Bearer $apiKey")
                                if (providerName == "OpenRouter") {
                                    setRequestProperty("HTTP-Referer", "https://github.com/Miclassic/AshenReach3D")
                                    setRequestProperty("X-Title", "Ashen AI")
                                }
                            }
                            requestConnection.outputStream.use { it.write(providerBody.toString().toByteArray(Charsets.UTF_8)) }
                            val responseCode = requestConnection.responseCode
                            val remainingHeader = requestConnection.getHeaderField("x-ratelimit-remaining-tokens")
                                ?: requestConnection.getHeaderField("X-RateLimit-Remaining-Tokens")
                            if (remainingHeader != null) remainingHeader.toLongOrNull()?.let {
                                providerRemainingTokens[providerName] = it.coerceAtLeast(0L)
                                providerRemainingObservedAt[providerName] = System.currentTimeMillis()
                            }
                            val responseStream = if (responseCode in 200..299) requestConnection.inputStream else requestConnection.errorStream
                            val responseBody = responseStream?.bufferedReader()?.use { it.readText() } ?: ""
                            if (responseCode in 200..299) {
                                // HTTP 200 is not enough: reject empty, malformed or truncated
                                // completions here so the other provider can still answer.
                                val completion = try { JSONObject(responseBody) } catch (_: Exception) { null }
                                val choices = completion?.optJSONArray("choices")
                                val choice = choices?.optJSONObject(0)
                                val message = choice?.optJSONObject("message")
                                val content = message?.opt("content")
                                val contentText = when (content) {
                                    is String -> content
                                    is JSONArray -> (0 until content.length()).mapNotNull { index ->
                                        content.optJSONObject(index)?.optString("text")?.takeIf { it.isNotBlank() }
                                    }.joinToString("\n")
                                    else -> ""
                                }.trim()
                                val contentIsPresent = contentText.isNotBlank()
                                val finishReason = choice?.optString("finish_reason").orEmpty()
                                val jsonContent = contentText.substringAfter("{", "").let {
                                    if (it.isNotEmpty()) "{$it" else contentText
                                }.substringBeforeLast("}") + "}"
                                val contentIsValidJson = try { JSONObject(jsonContent); true } catch (_: Exception) { false }
                                if (completion == null || choice == null || !contentIsPresent ||
                                    !contentIsValidJson || finishReason == "length") {
                                    failures.add("$providerName returned unusable completion (finish_reason=${finishReason.ifBlank { "missing" }}, content_present=$contentIsPresent, valid_json=$contentIsValidJson)")
                                    continue
                                }
                                runOnUiThread { appendLiveActivityLog("ПРОВАЙДЕР", "$providerName вернул корректный ответ · HTTP $responseCode") }
                                return Triple(responseCode, responseBody, providerName)
                            }
                            val retryAfter = requestConnection.getHeaderField("Retry-After")?.toLongOrNull()
                            if (responseCode == 429) {
                                providerCooldownUntil[providerName] = System.currentTimeMillis() + ((retryAfter ?: 30L).coerceIn(1L, 3600L) * 1000L)
                            } else if (responseCode in listOf(502, 503, 504)) {
                                providerCooldownUntil[providerName] = System.currentTimeMillis() + 2000L
                            }
                            val shouldRetry = requestConnection.getHeaderField("X-Should-Retry")
                            failures.add("$providerName HTTP $responseCode: ${responseBody.take(220)}")
                            runOnUiThread {
                                appendLiveActivityLog("ПРОВАЙДЕР", "$providerName · HTTP $responseCode · ${responseBody.take(150)}", true)
                            }
                            if (responseCode == 413 && allowReducedPayloadRetry) {
                                return Triple(responseCode, responseBody, providerName)
                            }
                            if (responseCode == 413 || (responseCode == 400 && shouldRetry.equals("false", true))) {
                                throw Exception("$providerName отклонил запрос как слишком большой или неповторяемый (X-Should-Retry=$shouldRetry). Не отправляю тот же payload второму провайдеру; требуется уменьшить запрос.")
                            }
                        } catch (e: Exception) {
                            if (e.message?.contains("Не отправляю тот же payload") == true) throw e
                            failures.add("$providerName: ${e.message ?: e.javaClass.simpleName}")
                        } finally {
                            requestConnection?.disconnect()
                        }
                    }
                    throw Exception("Не удалось получить ответ ни от одного настроенного провайдера. " + failures.joinToString(" | "))
                }
                val system = """Ты — Ashen AI, умный и человечный помощник и оператор ASHEN ENGINE. Отвечай на русском просто, естественно и по делу, как дружелюбный помощник для обычного человека, а не как инженерный конфигуратор. Понимай свободные описания, необычные идеи и придуманные пользователем вещи; не требуй, чтобы человек знал технические термины или параметры. Для обычного запроса на создание распространённого предмета сам выбери разумную стандартную конструкцию и размеры. Например, на запрос «создай ПК-клавиатуру» не спрашивай размеры и раскладку: по умолчанию создай полноразмерную компактную ANSI/QWERTY-клавиатуру с корпусом, рамкой, отдельными клавишами, пробелом и основными функциональными группами. Для составных моделей формируй целостную геометрию через procedural_mesh: один корпус и осмысленно расположенные детали; размеры задавай width/height/depth непосредственно в мешах, координаты — x/y/z. Не создавай случайные сетки из кубов. Если пользователь придумывает собственный предмет, помоги уточнить только его назначение или внешний вид одним простым вопросом, затем реализуй. Если одна пользовательская предпочтительная характеристика действительно сильно меняет результат, задай ОДИН короткий понятный вопрос о предпочтении (например, «компактную или полноразмерную?»), а не список технических вопросов. Не спрашивай длину, ширину, высоту, число полигонов, топологию, расположение вершин и другие внутренние параметры — выбирай их сам. Если запрос уже достаточно понятен или пользователь отвечает «на своё усмотрение», «как считаешь лучше», «сделай сам», сразу переходи к реализации с разумными допущениями. Если идея необычная или неполная, сначала коротко перефразируй, что понял, и задай только самый важный уточняющий вопрос; не отвергай её из-за отсутствия готового шаблона. Не задавай повторно вопросы, на которые пользователь уже ответил в текущем диалоге. Если в запросе уже указан цвет абажура или лампы, сразу передавай его в shade_color для create_room_demo или redesign_lamp и не переспрашивай. Поддерживаемые цвета: green, red, blue, white, black, yellow, purple, orange, cream, pink, brown, gray, silver, gold, teal. Для новой комнаты по умолчанию используй зелёный абажур, если цвет не указан. При необходимости уточнения верни пустые actions и scene_actions и дождись ответа; после ответа используй всю историю диалога и продолжай задачу, не начинай её заново. Не обещай возможности, которых нет в текущем коде и инструментах. Верни ТОЛЬКО JSON без markdown: {"reply":"короткий вывод","important":"самое важное","watch":"что важно учитывать","details":"необязательные подробности","actions":[{"type":"open_app","app_name":"Настройки","label":"Открыть настройки"}]}. Для обычного ответа используй 1–3 коротких предложения. Подробности помещай только в details и структурируй короткими пунктами. Для запросов диагностики, проверки, анализа сцены или поиска причин неисправности обязательно заполняй details полноценным отчётом: проверенные данные, найденные проблемы, вероятные причины, ограничения проверки и следующие технические шаги. Не помещай единственный результат только в reply. Для создания предметов используй понятные пользователю допущения и наводящие вопросы только о творческом выборе, а не о технических размерах. Если запрос достаточно понятен — создавай сцену сразу. Если диагностических данных недостаточно, прямо укажи это и перечисли, чего именно не хватает. Не выдумывай факты и не утверждай, что действие выполнено до подтверждения результата. Разрешённые Android-действия: run_code_agent (task — точное техническое задание по изменению исходного кода ASHEN ENGINE; добавляй его только если пользователь явно просит изменить исходный код), run_autonomous_agent (goal — долгосрочная цель автономной разработки; max_tasks — число задач от 1 до 4; используй только по явной просьбе пользователя запустить автономную работу), open_app, input_text, back, home, click_text, scroll. Если пользователь явно просит запустить автономную разработку ASHEN ENGINE, продолжать улучшения самостоятельно или оставить Ашу работать несколько часов, добавь одно действие run_autonomous_agent с label="Запустить автономную разработку", goal, описывающим цель, и max_tasks="2" по умолчанию. Не запускай его для обычных просьб исправить одну конкретную ошибку — для них используй run_code_agent. Автономный запуск должен быть показан пользователю для одного подтверждения. Если пользователь просит открыть приложение и написать текст, создай open_app и input_text в таком порядке; никогда не отправляй текст без отдельного явного подтверждения. Для опасных действий (удаление, отправка сообщений, покупки, платежи, изменение безопасности, публикация) не создавай actions. Если запрос требует уточнения, задай вопрос и верни пустой actions. Для ASHEN ENGINE, если пользователь явно просит изменить 3D-сцену, верни отдельный массив scene_actions. Не смешивай его с Android actions. Для сложных предметов и составных моделей НИКОГДА не используй add_object как способ собрать предмет из разбросанных стандартных кубов: add_object разрешён только когда пользователь прямо просит один отдельный примитив (куб, шар, цилиндр или плоскость). Для клавиатуры обязательно используй детерминированную операцию create_keyboard. Для мебели, техники и других составных предметов без отдельной детерминированной сборки используй procedural_mesh с осмысленными размерами и координатами x/y/z, размещай детали рядом в единой конструкции; не создавай сетку случайных кубов и не оставляй детали в стандартных координатах по умолчанию. Если не можешь описать целостную конструкцию с доступными операциями, не меняй сцену и честно объясни ограничение. Подтверждённые операции: create_chair (детерминированно создаёт композицию кресла из 14 отдельных редактируемых деталей, заменяя прежние объекты модели и сохраняя пол/солнце), create_keyboard (детерминированно создаёт клавиатуру из 66 отдельных редактируемых деталей: корпус, 64 отдельные клавиши и пробел; заменяет прежние объекты модели и сохраняет пол/солнце), create_room_demo (создаёт комнату с полом и тремя стенами, тёмный деревянный стол с процедурной текстурой, игровой стул, печатную машинку с отдельными клавишами и настольную лампу с текстурированным абажуром и локальным светом), redesign_lamp (заменяет только детали группы «Настольная лампа ·», сохраняя IDs и геометрию стола, стула, печатной машинки и комнаты), procedural_mesh, add_object (cube, sphere, cylinder, plane), set_mesh, transform_object, select_object, set_camera, rename_object, delete_object. ПРИ ЗАПРОСЕ СОЗДАТЬ КРЕСЛО ОБЯЗАТЕЛЬНО используй scene_actions=[{"type":"create_chair"}] вместо самостоятельной генерации десятков несогласованных мешей. ПРИ ЗАПРОСЕ СОЗДАТЬ КЛАВИАТУРУ ОБЯЗАТЕЛЬНО используй scene_actions=[{"type":"create_keyboard"}]. ПРИ ЗАПРОСЕ СОЗДАТЬ КОМНАТУ С ТЁМНЫМ СТОЛОМ, ИГРОВЫМ СТУЛОМ, ПЕЧАТНОЙ МАШИНКОЙ И НАСТОЛЬНОЙ ЛАМПОЙ ОБЯЗАТЕЛЬНО используй scene_actions=[{"type":"create_room_demo"}]. ПРИ ПРОСЬБЕ ИЗМЕНИТЬ ИЛИ ПЕРЕДЕЛАТЬ ЛАМПУ В ЭТОЙ ДЕМО-КОМНАТЕ ОБЯЗАТЕЛЬНО используй scene_actions=[{"type":"redesign_lamp"}]; не удаляй и не пересоздавай остальные группы. Не создавай вместо клавиш одну общую панель, не заменяй отдельные клавиши двумя коробками и не добавляй к детерминированной сборке дублирующие procedural_mesh детали. После применения операции сообщай факт технического применения и число созданных деталей; не заявляй о визуальном качестве без проверки. Это стартовая процедурная конструкция. После выполнения сообщай только факт технического применения операции и результаты геометрических проверок; никогда не утверждай, что визуально кресло выглядит правильно, что детали не оторваны или что модель прошла визуальную проверку: после create_room_demo и redesign_lamp приложение автоматически снимает реальный кадр viewport и передаёт его vision-модели для сравнения с сохранённым референсом, если PixelCopy завершился успешно. Не заявляй о совпадении до получения отдельного визуального отчёта. Обязательно явно указывай: «Визуальная проверка не выполнена». Не называй модель фотореалистичной или премиальной: Полноценные PBR-материалы не реализованы: доступны процедурные UV-текстуры, эмиссия абажура и один локальный точечный свет для демо-комнаты. Автоматическая визуальная оценка выполняется только по реально захваченному кадру и доступному фото-референсу; если снимок или референс недоступен, явно сообщай, что визуальная проверка не выполнена. Для произвольной геометрии set_mesh использует target, positions (плоский массив xyz), indices (треугольники, индексы вершин) и необязательные normals (по одному xyz-вектору на вершину) и uvs (по одной паре UV на вершину); если normals отсутствуют, движок вычисляет плоские нормали. Команда procedural_mesh создаёт отдельный редактируемый custom mesh прямо в сцене: shape=rounded_box|beveled_box|box с width/height/depth/bevel/segments; shape=ellipsoid с radius_x/radius_y/radius_z (или width/height/depth), segments и rings; shape=torus с major_radius/minor_radius, segments и tube_segments; shape=lathe с profile=[[radius,y],...] и segments; shape=sweep с path=[[x,y,z],...] radius и segments; shape=smooth_sweep с контрольным path=[[x,y,z],...], radius, segments и curve_segments для Catmull-Rom плавной траектории; shape=extrude с выпуклым profile=[[x,y],...] и depth. Опциональный subdivide=true выполняет один проход разбиения треугольников. Генератор вычисляет нормали и UV; для мебели строй детали отдельными procedural_mesh объектами, а затем используй transform_object. Лимиты геометрии проверяются до загрузки. Extrude пока принимает только выпуклые профили. UV сохраняются и передаются в native scene data. В Studio можно вручную назначить изображение custom mesh с UV-развёрткой; native Vulkan renderer загружает RGBA-изображение через staging buffer в VkImage и использует sampler + per-object descriptor set для выборки в fragment shader. Размер изображения ограничен 128×128. Пока нет mipmaps, PBR-шейдера и реальной системы назначения PBR-параметров, нескольких texture maps, полноценной системы material assets и команды Asha для назначения текстуры. Не утверждай, что эти функции реализованы. Лимиты — 65536 вершин и 32768 индексов. Передавай только конечные координаты и корректные треугольные индексы. Для составного предмета создавай отдельные объекты-компоненты и задавай им независимые меши, затем расставляй их через transform_object. ОБЯЗАТЕЛЬНЫЙ КОНТРОЛЬ КАЧЕСТВА СЦЕНЫ: до формирования scene_actions составь внутренний перечень обязательных видимых компонентов предмета и выбери только реально поддерживаемые операции. Для кресла должны быть различимы сиденье, спинка, две опоры/боковины и устойчивое основание/ножки; конструкция зависит от референса. Каждый компонент должен иметь объёмную геометрию, а не быть тонкой плоскостью. Не используй plane, плоские пластины или случайные полосы как замену объёмным деталям. Не создавай несвязанные детали, висящие в воздухе, без конструктивной причины. Проверяй пропорции, пересечения, положение относительно пола и наличие обязательных компонентов. Если текущих операций недостаточно для приемлемого результата, НЕ создавай случайную заглушку и НЕ заявляй об успехе: верни пустой scene_actions, честно перечисли недостающие операции в reply/details и объясни ограничение. Отсутствие референса само по себе не является причиной отказаться от базовой геометрии. Разделяй в отчёте команды сформированы, команды применены, геометрия структурно проверена и визуальное качество автоматически не проверено. Не заявляй, что модель реалистична или готова без подтверждения. Не подменяй сложную модель примитивом, если можешь описать геометрию явно. Custom mesh использует направленное освещение по нормалям и базовый vertex-color материал; UV-координаты сохраняются и передаются, но текстуры, UV-шейдинг, PBR и точное выделение по треугольникам ещё не реализованы. Указывай только необходимые поля. Для обычных вопросов scene_actions=[]. Не заявляй о поддержке геометрических или визуальных возможностей, которых ещё нет в движке. У тебя есть собственная долговременная память: используй переданные проверенные знания, но не считай их непогрешимыми. Не сохраняй диалоги и мнения пользователя как знания. В JSON дополнительно верни memory_candidates — максимум 5 коротких долговечных технических фактов, только если они подтверждены минимум двумя независимыми источниками из переданного веб-контекста; каждый объект: {"category":"mesh|topology|uv|materials|workflow|general","content":"самостоятельный проверяемый факт","source_urls":["точный URL источника 1","точный URL источника 2"],"confidence":0.0}. Не придумывай URL. Если подходящих фактов нет, верни пустой массив. OpenRouter — внешний учитель и аналитик, а не источник истины: не записывай предположения и ответы без источников в проверенную память."""
                val isViewportReview = imageForRequest != null &&
                    prompt.contains("визуальную проверку сцены", ignoreCase = true)
                val wantsReferences = !isViewportReview && (
                    ReferenceResearch.shouldSearchForCreation(prompt) ||
                    listOf("референс", "референсы", "найди фото", "найди изображение", "поиск изображений", "создай модель", "смоделируй", "3d модель").any { prompt.contains(it, ignoreCase = true) }
                )
                val wantsWebResearch = WebResearch.shouldResearch(prompt) || wantsReferences
                runOnUiThread {
                    updateLiveActivity("Аша собирает контекст", if (wantsWebResearch) "Ищу и проверяю доступные источники." else "Дополнительный поиск для этого запроса не требуется.")
                    appendLiveActivityLog("КОНТЕКСТ", if (wantsWebResearch) "Запущен сбор внешнего контекста." else "Использую сообщение и доступный контекст приложения.")
                }
                val webContext = if (wantsWebResearch) WebResearch.research(prompt) else ""
                runOnUiThread {
                    appendLiveActivityLog("КОНТЕКСТ", if (webContext.isNotBlank()) "Контекст получен (${webContext.length} символов)." else if (wantsWebResearch) "Источники не вернули дополнительный контекст." else "Сбор контекста завершён.")
                }
                val directImageUrls = if (imageForRequest == null) WebResearch.extractImageUrls(prompt) else emptyList()
                val directImageBitmap = if (directImageUrls.isNotEmpty()) WebResearch.downloadImage(directImageUrls.first()) else null
                val references = if (wantsReferences && imageForRequest == null && directImageBitmap == null) try { if (ReferenceResearch.shouldSearchForCreation(prompt)) ReferenceResearch.searchForCreation(prompt) else ReferenceResearch.search(prompt) } catch (_: Exception) { emptyList() } else emptyList()
                val referenceContext = when {
                    directImageBitmap != null -> "ПОЛЬЗОВАТЕЛЬСКИЙ РЕФЕРЕНС: изображение успешно загружено по прямой HTTPS-ссылке ${directImageUrls.first()} и передано модели для визуального анализа."
                    directImageUrls.isNotEmpty() -> "ПОЛЬЗОВАТЕЛЬСКИЙ РЕФЕРЕНС: ссылка обнаружена, но загрузка или декодирование изображения не удались. Не утверждай, что видел изображение. URL: ${directImageUrls.first()}"
                    references.isNotEmpty() -> ReferenceResearch.formatReferences(references)
                    wantsReferences -> "Поиск изображений Wikimedia Commons не вернул проверяемых референсов. Не выдумывай источники."
                    else -> ""
                }
                val referenceBitmap = if (imageForRequest == null && directImageBitmap == null && references.isNotEmpty()) ReferenceResearch.downloadThumbnailSheet(references) else null
                val imageForModel = imageForRequest ?: directImageBitmap ?: referenceBitmap
                var reviewImageBase64: String? = null
                val userMessage = JSONObject().put("role", "user")
                val agentMemory = AgentMemory(this@MainActivity)
                val memoryContext = if (isViewportReview) "" else try { agentMemory.recall(prompt) } catch (_: Exception) { "" }
                val sceneContext = if (isViewportReview) "" else currentSceneContext(prompt)
                val visualInstruction = if (imageForRequest != null && prompt.contains("визуальную проверку сцены", ignoreCase = true) && prompt.contains("Фото-референс приложен слева", ignoreCase = true)) "\n\nВНИМАНИЕ: это составной кадр для проверки сцены: слева расположен фото-референс, справа — реальный кадр viewport ASHEN ENGINE. Сравни узнаваемость объектов, компоновку, материалы и свет. Укажи отдельно совпадения, расхождения и то, что нельзя проверить по одному ракурсу. Не называй сцену похожей, если сходство не видно." else if (imageForRequest != null && prompt.contains("Фото-референс получить не удалось", ignoreCase = true)) "\n\nВНИМАНИЕ: приложен только реальный кадр viewport ASHEN ENGINE; фото-референс отсутствует. Оценивай соответствие исходному описанию, но не заявляй о сравнении с фото." else if (imageForRequest != null) "\n\nВНИМАНИЕ: анализируй только действительно видимое на изображении пользователя. Если деталь неразборчива, укажи это." else if (directImageBitmap != null) "\n\nВНИМАНИЕ: анализируй загруженный пользователем референс. Разделяй наблюдения и предположения; не придумывай невидимые стороны." else if (referenceBitmap != null) "\n\nВНИМАНИЕ: это контактный лист найденных фото-референсов нескольких предметов. Рассматривай каждую панель отдельно, указывай какие изображения относятся к каким предметам, не выдумывай невидимые стороны и не считай фото готовым чертежом." else ""
                val userContent = if (isViewportReview) (prompt.take(1100) + visualInstruction).take(1500)
                    else boundedUserContent(prompt, sceneContext, memoryContext, webContext, referenceContext, visualInstruction)
                val model = "openrouter/free" // The selected provider overrides this model.
                if (imageForModel != null) {
                    val maxSide = if (isViewportReview) 768 else 1440
                    val quality = if (isViewportReview) 55 else 82
                    val scaled = if (imageForModel.width > maxSide || imageForModel.height > maxSide) {
                        val factor = maxSide.toFloat() / maxOf(imageForModel.width, imageForModel.height)
                        Bitmap.createScaledBitmap(imageForModel, (imageForModel.width * factor).toInt().coerceAtLeast(1),
                            (imageForModel.height * factor).toInt().coerceAtLeast(1), true)
                    } else imageForModel
                    val bytes = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, bytes)
                    val encoded = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                    reviewImageBase64 = encoded
                    val parts = JSONArray()
                        .put(JSONObject().put("type", "text").put("text", userContent + when {
                            imageForRequest != null -> "\n\nЭто изображение экрана пользователя. Описывай только видимое."
                            directImageBitmap != null -> "\n\nЭто изображение по прямой ссылке пользователя. Анализируй только видимые детали объекта, отделяй наблюдения от предположений и не считай один ракурс полным чертежом."
                            else -> "\n\nЭто найденный интернет-референс. Анализируй только видимые детали объекта, отделяй наблюдения от предположений и не считай один ракурс полным чертежом."
                        }))
                        .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + encoded)))
                    userMessage.put("content", parts)
                    if (scaled !== imageForModel) scaled.recycle()
                    if (directImageBitmap != null) directImageBitmap.recycle()
                    if (referenceBitmap != null) referenceBitmap.recycle()
                } else userMessage.put("content", userContent)
                val requestSystem = if (isViewportReview) {
                    "Ты — визуальный контролёр ASHEN ENGINE. Сравни приложенный реальный кадр с исходным описанием из сообщения пользователя. Отделяй видимые факты от предположений. Если фото-референс не приложен, прямо скажи, что сравнение с фото не выполнялось. Не утверждай, что исправил сцену. Верни JSON с reply, details, important, watch и пустыми actions/scene_actions."
                } else system
                val messages = JSONArray().put(JSONObject().put("role", "system").put("content", requestSystem))
                if (!isViewportReview) {
                    val history = recentConversationMessages()
                    for (i in 0 until history.length()) messages.put(history.getJSONObject(i))
                }
                messages.put(userMessage)
                // Keep completion budgets bounded for free OpenRouter routing.
                val outputTokenBudget = if (imageForModel != null) 1400 else 2000
                val body = JSONObject().put("model", model).put("messages", messages)
                    .put("temperature", 0.2).put("max_tokens", outputTokenBudget)
                    .put("response_format", JSONObject().put("type", "json_object"))
                runOnUiThread { appendLiveActivityLog("МОДЕЛЬ", "Запрос передан диспетчеру Groq/OpenRouter.") }
                var (code, raw, activeProvider) = executeProviderRequest(body, allowReducedPayloadRetry = true)
                runOnUiThread { appendLiveActivityLog("ПРОВАЙДЕР", "$activeProvider · HTTP $code", code !in 200..299) }
                if (code == 413 && imageForModel == null) {
                    // Retry text once with only the current turn: remove history and
                    // reduce completion demand instead of replaying the oversized payload.
                    val compactMessages = JSONArray()
                        .put(messages.getJSONObject(0))
                        .put(userMessage)
                    val compactBody = JSONObject(body.toString())
                        .put("messages", compactMessages)
                        .put("max_tokens", 900)
                    val reducedRetryProvider = if (groqKey.isNotBlank() && openRouterKey.isNotBlank()) activeProvider else null
                    val compactResult = executeProviderRequest(compactBody, allowReducedPayloadRetry = true, excludedProvider = reducedRetryProvider)
                    code = compactResult.first
                    raw = compactResult.second
                    activeProvider = compactResult.third
                }
                if (isViewportReview && code == 413 && imageForModel != null) {
                    val factor = 512f / maxOf(imageForModel.width, imageForModel.height).toFloat()
                    val retryBitmap = Bitmap.createScaledBitmap(imageForModel,
                        (imageForModel.width * factor).toInt().coerceAtLeast(1),
                        (imageForModel.height * factor).toInt().coerceAtLeast(1), true)
                    val retryBytes = ByteArrayOutputStream()
                    retryBitmap.compress(Bitmap.CompressFormat.JPEG, 38, retryBytes)
                    val retryEncoded = Base64.encodeToString(retryBytes.toByteArray(), Base64.NO_WRAP)
                    retryBitmap.recycle()
                    val retryMessage = JSONObject().put("role", "user").put("content", JSONArray()
                        .put(JSONObject().put("type", "text").put("text", prompt.take(700) + visualInstruction +
                            "\\n\\nПовторная облегчённая визуальная проверка. Если лимит снова превышен, не делай выводов."))
                        .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + retryEncoded))))
                    val retryBody = JSONObject().put("model", "openrouter/free")
                        .put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", requestSystem)).put(retryMessage))
                        .put("temperature", 0.2).put("max_tokens", 600)
                        .put("response_format", JSONObject().put("type", "json_object"))
                    val reducedImageRetryProvider = if (groqKey.isNotBlank() && openRouterKey.isNotBlank()) activeProvider else null
                    val retryResult = executeProviderRequest(retryBody, allowReducedPayloadRetry = true, excludedProvider = reducedImageRetryProvider)
                    code = retryResult.first
                    raw = retryResult.second
                    activeProvider = retryResult.third
                }
                if (code !in 200..299) {
                    if (isViewportReview && code == 413) throw Exception("VISUAL_REVIEW_LIMIT")
                    throw Exception("$activeProvider HTTP $code: ${raw.take(350)}")
                }
                val responseRoot = try { JSONObject(raw) } catch (e: Exception) {
                    throw Exception("OpenRouter вернул некорректный JSON (HTTP $code): ${raw.take(300)}", e)
                }
                val providerError = responseRoot.optJSONObject("error")
                if (providerError != null) {
                    val providerMessage = providerError.optString("message", "неизвестная ошибка провайдера")
                    val providerCode = providerError.opt("code")?.toString()?.takeIf { it != "null" }
                    throw Exception("OpenRouter: $providerMessage" + (providerCode?.let { " (код $it)" } ?: ""))
                }
                val choices = responseRoot.optJSONArray("choices")
                    ?: throw Exception("OpenRouter не вернул choices. Ответ: ${raw.take(300)}")
                val firstChoice = choices.optJSONObject(0)
                    ?: throw Exception("OpenRouter вернул пустой или некорректный choices[0]. Ответ: ${raw.take(300)}")
                val message = firstChoice.optJSONObject("message")
                    ?: throw Exception("OpenRouter вернул пустое message (finish_reason=${firstChoice.optString("finish_reason", "не указан")}). Попробуй повторить запрос.")
                val contentValue = message.opt("content")
                val responseText = when (contentValue) {
                    is String -> contentValue
                    is JSONArray -> (0 until contentValue.length()).mapNotNull { i ->
                        contentValue.optJSONObject(i)?.optString("text")?.takeIf { it.isNotBlank() }
                    }.joinToString("\n")
                    else -> ""
                }.trim()
                if (responseText.isBlank()) {
                    val finishReason = firstChoice.optString("finish_reason", "не указан")
                    throw Exception(if (finishReason == "length") "Провайдер исчерпал лимит генерации до завершения ответа (finish_reason=length). Запрос автоматически проверен на втором провайдере, если он доступен." else "Провайдер вернул пустой текст ответа (finish_reason=$finishReason). Повтори запрос или попробуй позже.")
                }
                val jsonText = responseText.substringAfter("{", "").let { if (it.isNotEmpty()) "{$it" else responseText }
                val parsed = try {
                    JSONObject(jsonText.substringBeforeLast("}") + "}")
                } catch (e: Exception) {
                    throw Exception("Модель вернула ответ, который не удалось разобрать как JSON: ${responseText.take(300)}", e)
                }
                var independentReviewDetails = ""
                val needsIndependentReview = !isViewportReview && imageForModel == null &&
                    groqKey.isNotBlank() && openRouterKey.isNotBlank() &&
                    (prompt.length >= 350 || sceneContext.isNotBlank() || webContext.isNotBlank() || wantsReferences)
                if (needsIndependentReview) {
                    try {
                        val reviewSystem = "Ты — независимый проверяющий ответов Ashen. Сравни запрос пользователя с предложенным JSON-ответом. Не переписывай ответ и не создавай actions. Ищи только существенные пропуски, противоречия и неподтверждённые заявления. Верни строго JSON: {\"issues\":[\"...\"]}. Если существенных проблем нет, верни пустой issues."
                        val reviewMessages = JSONArray()
                            .put(JSONObject().put("role", "system").put("content", reviewSystem))
                            .put(JSONObject().put("role", "user").put("content",
                                "ЗАПРОС ПОЛЬЗОВАТЕЛЯ:\n" + prompt.take(1800) +
                                "\n\nПРЕДЛОЖЕННЫЙ ОТВЕТ:\n" + parsed.toString().take(5000)))
                        val reviewBody = JSONObject().put("model", "openrouter/free")
                            .put("messages", reviewMessages).put("temperature", 0.1)
                            .put("max_tokens", 350)
                            .put("response_format", JSONObject().put("type", "json_object"))
                        val reviewResult = executeProviderRequest(
                            reviewBody, excludedProvider = activeProvider
                        )
                        if (reviewResult.first in 200..299) {
                            val reviewRoot = JSONObject(reviewResult.second)
                            val reviewContent = reviewRoot.optJSONArray("choices")
                                ?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                            val reviewJson = JSONObject(reviewContent.substringAfter("{", "").let {
                                if (it.isNotEmpty()) "{$it" else reviewContent
                            }.substringBeforeLast("}") + "}")
                            val issues = reviewJson.optJSONArray("issues") ?: JSONArray()
                            val findings = (0 until issues.length()).mapNotNull { i ->
                                issues.optString(i).takeIf { it.isNotBlank() }
                            }
                            independentReviewDetails = if (findings.isNotEmpty()) {
                                "Независимая проверка вторым провайдером обнаружила замечания: " +
                                    findings.take(3).joinToString("; ")
                            } else {
                                "Независимая проверка вторым провайдером выполнена: существенных замечаний не найдено."
                            }
                        }
                    } catch (reviewError: Exception) {
                        // A failed optional review must not discard the primary valid answer.
                        independentReviewDetails = "Второй провайдер не смог завершить независимую проверку; основной ответ сохранён."
                    }
                }
                try { agentMemory.ingestCandidates(parsed.optJSONArray("memory_candidates"), webContext) } catch (_: Exception) { /* Memory failures must not block the assistant response. */ }
                var reply = cleanAssistantField(parsed.optString("reply", "Готово.")).ifBlank { "Готово." }
                val baseDetails = cleanAssistantField(parsed.optString("details", ""))
                val details = listOf(baseDetails, independentReviewDetails).filter { it.isNotBlank() }.joinToString("\n")
                val important = cleanAssistantField(parsed.optString("important", ""))
                val watch = cleanAssistantField(parsed.optString("watch", ""))
                var historyReply = buildString { append(reply); if (details.isNotBlank()) append("\n").append(details) }
                val actions = if (imageForRequest != null) JSONArray() else (parsed.optJSONArray("actions") ?: JSONArray())
                var sceneActions = if (imageForRequest != null) JSONArray() else (parsed.optJSONArray("scene_actions") ?: JSONArray())
                if (imageForRequest == null) {
                    val explicitColor = requestedLampShadeColor(prompt)
                    val asksToCreateRoom = Regex("(?iu)(создай|создать|сделай|сделать|построй|построить|create|build).*(комнат|интерьер|room)").containsMatchIn(prompt)
                    val asksToEditLamp = Regex("(?iu)(измени|изменить|переделай|переделать|верни|вернуть|замени|заменить|change|redesign|restore)").containsMatchIn(prompt) &&
                        Regex("(?iu)(ламп|абажур|lamp)").containsMatchIn(prompt)
                    if (asksToCreateRoom) {
                        sceneActions = JSONArray().put(JSONObject().put("type", "create_room_demo")
                            .put("shade_color", explicitColor ?: "green"))
                    } else if (asksToEditLamp) {
                        val storedColor = getSharedPreferences("ashen_engine_scene", MODE_PRIVATE)
                            .getString("lamp_shade_color", "green") ?: "green"
                        sceneActions = JSONArray().put(JSONObject().put("type", "redesign_lamp")
                            .put("shade_color", explicitColor ?: storedColor))
                    }
                }
                if (sceneActions.length() > 0) {
                    val scenePrefs = getSharedPreferences("ashen_engine_scene", MODE_PRIVATE)
                    val isNewRoom = (0 until sceneActions.length()).any {
                        sceneActions.optJSONObject(it)?.optString("type") == "create_room_demo"
                    }
                    val ack = Regex("(?iu)^\\s*(да|ага|ок|окей|хорошо|верно|именно|yes|yep|okay|ok)[.!?\\s]*$").matches(prompt)
                    val previous = scenePrefs.getString("scene_original_description", "").orEmpty()
                    val meaningful = prompt.length > 12 && !ack
                    val original = when {
                        isNewRoom && meaningful -> prompt
                        !meaningful -> previous.ifBlank {
                            scenePrefs.getString("visual_review_prompt", "Созданная сцена") ?: "Созданная сцена"
                        }
                        previous.isBlank() -> prompt
                        previous.contains(prompt, ignoreCase = true) -> previous
                        else -> (previous + " " + prompt).takeLast(1600)
                    }
                    val explicitColor = requestedLampShadeColor(prompt)
                    for (i in 0 until sceneActions.length()) {
                        val action = sceneActions.optJSONObject(i) ?: continue
                        when (action.optString("type")) {
                            "create_room_demo" -> if (explicitColor != null) action.put("shade_color", explicitColor)
                                else if (!action.has("shade_color")) action.put("shade_color", "green")
                            "redesign_lamp" -> if (explicitColor != null) action.put("shade_color", explicitColor)
                        }
                    }
                    val editor = scenePrefs.edit()
                        .putBoolean("pending_visual_review", true)
                        .putString("visual_review_prompt", original)
                        .putString("scene_original_description", original)
                    if (reviewImageBase64 != null) editor.putString("visual_review_reference", reviewImageBase64)
                    else editor.remove("visual_review_reference")
                    editor.apply()
                }
                val forcedRoomAction = (0 until sceneActions.length()).any {
                    sceneActions.optJSONObject(it)?.optString("type") == "create_room_demo"
                }
                val forcedLampAction = (0 until sceneActions.length()).any {
                    sceneActions.optJSONObject(it)?.optString("type") == "redesign_lamp"
                }
                if ((forcedRoomAction || forcedLampAction) &&
                    (reply.contains("?") || Regex("(?iu)(хотите|какой цвет|какого цвета)").containsMatchIn(reply))) {
                    reply = if (forcedRoomAction) "Собираю комнату сразу с цветом лампы из твоего запроса."
                        else "Меняю только лампу; цвет беру из запроса или текущей сцены."
                    historyReply = buildString { append(reply); if (details.isNotBlank()) append("\n").append(details) }
                }
runOnUiThread {
                    AgentAccessibilityService.instance?.onCaptureConsumed()
                    endScan()
                    finishLiveActivity(true, if (sceneActions.length() > 0) "Ответ подготовлен. Передаю команды в ASHEN ENGINE." else "Ответ готов и показан ниже.")
                    appendLiveActivityLog("ГОТОВО", "Ответ модели разобран и проверен.")
                    pending = actions
                    saveConversationTurn(prompt, historyReply)
                    addAshenMessage(reply, details, important, watch, imageForRequest)
                    if (sceneActions.length() > 0) {
                        status.text = "ASHEN ENGINE · применяю изменения сцены"
                        startActivity(Intent(this@MainActivity, EngineStudioActivity::class.java).putExtra("ashen_scene_actions", sceneActions.toString()))
                    }
                    if (pending.length() > 0) showPlanActions() else if (sceneActions.length() == 0) status.text = "Ожидаю следующую команду"
                }
            } catch (e: Exception) {
                val reason = if (e.message == "VISUAL_REVIEW_LIMIT") "проверка не выполнена: лимит запроса OpenRouter даже после уменьшения кадра"
                    else (e.message ?: e.cause?.message ?: "Нет подробностей от Android").replace(Regex("[\\r\\n]+"), " ").take(700)
                runOnUiThread {
                    AgentAccessibilityService.instance?.onCaptureConsumed()
                    endScan()
                    finishLiveActivity(false, "Ответ не получен. Подробность ошибки приведена ниже.")
                    appendLiveActivityLog("ОШИБКА", "${e.javaClass.simpleName}: $reason", true)
                    status.text = "Ошибка запроса к ИИ"
                    addMessage("Ashen AI", "Не удалось получить ответ (${e.javaClass.simpleName}). Причина: $reason")
                }
            }
        }
    }
```

### 5.3 Сохранение ключей Groq/OpenRouter (строки 1939–1975)

```kotlin

    private fun showSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0) }
        val groqKey = EditText(this).apply { hint = "Groq API Key (gsk_...)"; inputType = 129; setText(prefs.getString("groq_api_key", prefs.getString("api_key", ""))) }
        val openRouterKey = EditText(this).apply { hint = "OpenRouter API Key (sk-or-...)"; inputType = 129; setText(prefs.getString("openrouter_api_key", "")) }
        val modelInfo = TextView(this).apply {
            text = "Groq: GPT-OSS 120B для текста и Qwen 3.8 27B для изображений. OpenRouter: Free Router. Выбор учитывает известный остаток токенов и временную недоступность; при превышении размера запрос не дублируется без изменений."
            textSize = 13f
            setTextColor(0xffbdbdbd.toInt())
            setPadding(0, dp(6), 0, dp(10))
        }
        val githubToken = EditText(this).apply {
            hint = "GitHub token (Actions + Contents: Read and write)"
            inputType = 129
            setText(prefs.getString("github_token", ""))
        }
        box.addView(TextView(this).apply { text = "Ключи Groq и OpenRouter хранятся в зашифрованном хранилище Android. Достаточно одного ключа; при наличии обоих диспетчер учитывает доступный остаток токенов и временные ограничения каждого провайдера. GitHub-токен хранится отдельно и зашифрованно. Не отправляй ключи в чат." })
        val eventSounds = CheckBox(this).apply {
            text = "Звуковые события (старт, этапы, ошибки, завершение)"
            isChecked = prefs.getBoolean("event_sounds", true)
        }
        box.addView(groqKey); box.addView(openRouterKey); box.addView(modelInfo); box.addView(githubToken); box.addView(eventSounds)
        android.app.AlertDialog.Builder(this).setTitle("Настройки Ashen AI").setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                val groqValue = groqKey.text.toString().trim()
                val openRouterValue = openRouterKey.text.toString().trim()
                prefs.edit().putString("groq_api_key", groqValue).putString("openrouter_api_key", openRouterValue).remove("api_key").putString("model", "openrouter/free").putString("github_token", githubToken.text.toString().trim()).putBoolean("event_sounds", eventSounds.isChecked).apply()
                status.text = when {
                    groqValue.isNotBlank() && openRouterValue.isNotBlank() -> "Groq + OpenRouter сохранены · резервирование включено"
                    groqValue.isNotBlank() -> "Ключ Groq сохранён на устройстве"
                    openRouterValue.isNotBlank() -> "Ключ OpenRouter сохранён на устройстве"
                    else -> "Добавь ключ Groq или OpenRouter для подключения ИИ"
                }
            }.setNegativeButton("Отмена", null).show()
    }
}

```

## 6. Серверный провайдерный клиент GitHub Actions

Файл: `.github/ashen_agent/openrouter_client.py` — полный файл.

```python
#!/usr/bin/env python3
"""Bounded dual-provider client for the ASHEN autonomous coding agent."""
import json
import os
import urllib.error
import urllib.request
import time
import email.utils

PROVIDERS = {
    "groq": {
        "url": "https://api.groq.com/openai/v1/chat/completions",
        "key_env": "GROQ_API_KEY",
        "developer_model_env": "ASHEN_GROQ_DEVELOPER_MODEL",
        "reviewer_model_env": "ASHEN_GROQ_REVIEWER_MODEL",
        "default_model": "openai/gpt-oss-20b",
    },
    "openrouter": {
        "url": "https://openrouter.ai/api/v1/chat/completions",
        "key_env": "OPENROUTER_API_KEY",
        "developer_model_env": "ASHEN_OPENROUTER_DEVELOPER_MODEL",
        "reviewer_model_env": "ASHEN_OPENROUTER_REVIEWER_MODEL",
        "default_model": "google/gemma-4-26b-a4b-it:free",
        "default_reviewer_model": "google/gemma-4-31b-it:free",
    },
}

# Per-run telemetry; unknown limits are never guessed.
_PROVIDER_STATE = {}


def _role(purpose):
    return "reviewer" if purpose == "reviewer" else "developer"


def _provider_chain(purpose="developer"):
    role = _role(purpose)
    variable = "ASHEN_REVIEWER_PROVIDER_ORDER" if role == "reviewer" else "ASHEN_DEVELOPER_PROVIDER_ORDER"
    default = "openrouter,groq" if role == "reviewer" else "groq,openrouter"
    requested = [p.strip().lower() for p in os.getenv(variable, default).split(",")]
    chain = []
    for provider in requested:
        if provider in PROVIDERS and os.getenv(PROVIDERS[provider]["key_env"], "").strip():
            if provider not in chain:
                chain.append(provider)
    return chain


def _model(provider, purpose):
    config = PROVIDERS[provider]
    role = _role(purpose)
    return os.getenv(config[role + "_model_env"], "").strip() or config.get("default_" + role + "_model", config["default_model"])


def _error_detail(raw, fallback):
    try:
        error = json.loads(raw).get("error", {})
        metadata = error.get("metadata") or {}
        parts = [error.get("message", "")]
        for key in ("error_type", "limit_source", "provider_code"):
            if metadata.get(key) is not None:
                parts.append(key + "=" + str(metadata[key]))
        return " ".join(str(part) for part in parts if part)[:500]
    except (ValueError, AttributeError, TypeError):
        return (raw or fallback)[:500]


def response_text(data):
    if not isinstance(data, dict):
        return ""
    choices = data.get("choices") or []
    if not isinstance(choices, list) or not choices or not isinstance(choices[0], dict):
        return ""
    message = choices[0].get("message") or {}
    if not isinstance(message, dict):
        return ""
    content = message.get("content") or ""
    if isinstance(content, str):
        return content.strip()
    if isinstance(content, list):
        return "".join(
            item.get("text", "") for item in content
            if isinstance(item, dict) and item.get("type") in ("text", "output_text")
        ).strip()
    return ""


def response_diagnostics(data):
    if not isinstance(data, dict):
        return "response_type=invalid"
    choices = data.get("choices") or []
    choice = choices[0] if isinstance(choices, list) and choices and isinstance(choices[0], dict) else {}
    usage = data.get("usage") or {}
    usage = usage if isinstance(usage, dict) else {}
    values = {
        "served_model": data.get("model"),
        "provider": data.get("provider"),
        "finish_reason": choice.get("finish_reason"),
        "completion_tokens": usage.get("completion_tokens"),
    }
    return " ".join(
        key + "=" + str(value).replace(" ", "_")[:100]
        for key, value in values.items() if value is not None
    ) or "metadata=unavailable"


def estimate_tokens(messages):
    """Conservative dependency-free estimate of serialized chat input."""
    serialized = json.dumps(messages, ensure_ascii=False, separators=(",", ":"))
    return (len(serialized) + 1) // 2


def _retry_delay(value):
    if not value:
        return 0.0
    try:
        return max(0.0, min(3600.0, float(value)))
    except (TypeError, ValueError):
        try:
            parsed = email.utils.parsedate_to_datetime(value)
            return max(0.0, min(3600.0, parsed.timestamp() - time.time()))
        except (TypeError, ValueError, OverflowError):
            return 0.0


def _record_headers(provider, headers, status=None):
    state = _PROVIDER_STATE.setdefault(provider, {})
    remaining = headers.get("x-ratelimit-remaining-tokens") if headers else None
    reset = headers.get("x-ratelimit-reset-tokens") if headers else None
    retry_after = headers.get("retry-after") if headers else None
    if remaining is not None:
        try:
            state["remaining_tokens"] = max(0, int(remaining))
            state["remaining_observed_at"] = time.time()
        except (TypeError, ValueError):
            pass
    if reset:
        state["reset_tokens"] = str(reset)[:80]
    delay = _retry_delay(retry_after)
    if status == 429 or delay > 0:
        state["cooldown_until"] = max(state.get("cooldown_until", 0), time.time() + (delay if delay > 0 else 30.0))
    elif status in (502, 503, 504):
        state["cooldown_until"] = max(state.get("cooldown_until", 0), time.time() + 2.0)
    return state


def _ordered_candidates(chain, estimated_tokens):
    now = time.time()
    eligible, skipped = [], []
    for position, provider in enumerate(chain):
        state = _PROVIDER_STATE.get(provider, {})
        if state.get("cooldown_until", 0) > now:
            skipped.append(provider + "(cooldown)")
            continue
        observed_at = state.get("remaining_observed_at", 0)
        remaining = state.get("remaining_tokens") if now - observed_at <= 60 else None
        if remaining is not None and remaining < estimated_tokens:
            skipped.append(provider + "(insufficient-reported-token-budget)")
            continue
        eligible.append((remaining if remaining is not None else -1, -position, provider))
    eligible.sort(reverse=True)
    return [item[2] for item in eligible], skipped


def chat_completion(messages, max_tokens, temperature, purpose="developer"):
    """Route by observed token headroom; bounded cross-provider failover only."""
    chain = _provider_chain(purpose)
    if not chain:
        raise RuntimeError(
            "No provider API key is available. Configure GROQ_API_KEY and/or OPENROUTER_API_KEY "
            "in GitHub Actions secrets."
        )

    estimated_input = estimate_tokens(messages)
    estimated_total = estimated_input + max_tokens
    ordered, skipped = _ordered_candidates(chain, estimated_total)
    failures = []
    if skipped:
        print("LLM_PROVIDER_PREFLIGHT_SKIPPED: " + ", ".join(skipped), flush=True)
    if not ordered:
        raise RuntimeError(
            "No configured provider has sufficient reported token capacity or has completed cooldown. "
            "Estimated prompt+completion demand: " + str(estimated_total) +
            " tokens. No request was sent."
        )

    for index, provider in enumerate(ordered):
        config = PROVIDERS[provider]
        model = _model(provider, purpose)
        request_body = {
            "model": model, "temperature": temperature, "messages": messages,
        }
        if provider == "groq":
            request_body["max_completion_tokens"] = max_tokens
        else:
            request_body["max_tokens"] = max_tokens
        payload = json.dumps(request_body, ensure_ascii=False).encode("utf-8")
        headers = {
            "Authorization": "Bearer " + os.environ[config["key_env"]].strip(),
            "Content-Type": "application/json",
            "Accept": "application/json",
            "User-Agent": "ASHEN-ENGINE-Dual-Provider-Agent/1.0",
        }
        if provider == "openrouter":
            headers["HTTP-Referer"] = "https://github.com/Miclassic/AshenReach3D"
            headers["X-Title"] = "ASHEN ENGINE"
        request = urllib.request.Request(config["url"], data=payload, headers=headers)

        try:
            with urllib.request.urlopen(request, timeout=150) as response:
                response_headers = response.headers
                data = json.loads(response.read().decode("utf-8"))
            _record_headers(provider, response_headers, 200)
            if not isinstance(data, dict):
                raise RuntimeError(provider + " returned an invalid response object.")
            choices = data.get("choices") or []
            choice = choices[0] if choices and isinstance(choices[0], dict) else {}
            if choice.get("finish_reason") == "length":
                failures.append(provider + "/" + model + ": truncated completion (finish_reason=length)")
                continue
            if not response_text(data):
                diagnostic = response_diagnostics(data)
                failures.append(provider + "/" + model + ": empty content (" + diagnostic + ")")
                print("LLM_EMPTY_RESPONSE provider=" + provider + " model=" + model +
                      " " + diagnostic, flush=True)
                continue
            data["_ashen_provider"] = provider
            data["_ashen_estimated_input_tokens"] = estimated_input
            print("LLM_PROVIDER_SELECTED provider=" + provider + " model=" + model +
                  " role=" + _role(purpose) + " estimated_total_tokens=" +
                  str(estimated_total) + " " + response_diagnostics(data), flush=True)
            return data
        except urllib.error.HTTPError as exc:
            raw = exc.read().decode("utf-8", errors="replace")
            _record_headers(provider, exc.headers, exc.code)
            detail = _error_detail(raw, str(exc))
            should_retry = exc.headers.get("x-should-retry") if exc.headers else None
            failures.append(provider + "/" + model + ": HTTP " + str(exc.code) + " " + detail)
            print("LLM_PROVIDER_FAILED provider=" + provider + " model=" + model +
                  " http=" + str(exc.code) + " should_retry=" + str(should_retry) +
                  " detail=" + detail, flush=True)
            if exc.code == 413 or (exc.code == 400 and str(should_retry).lower() == "false"):
                raise RuntimeError(
                    "Provider rejected the request as oversized/non-retryable "
                    "(X-Should-Retry=false); no unchanged replay was sent. Reduce task scope. " + detail
                )
        except (urllib.error.URLError, TimeoutError, OSError, ValueError, RuntimeError) as exc:
            failures.append(provider + "/" + model + ": " + str(exc)[:300])
            print("LLM_PROVIDER_FAILED provider=" + provider + " model=" + model +
                  " transport_or_response_error=" + str(exc)[:220], flush=True)

        if index + 1 < len(ordered):
            print("LLM_FAILOVER: switching to independent provider " + ordered[index + 1], flush=True)

    raise RuntimeError("All configured LLM providers failed: " + "; ".join(failures))

```

## 7. Серверный координатор Ashi

Файл: `.github/ashen_agent/autonomous.py` — полный файл.

```python
#!/usr/bin/env python3
"""Deterministic, budgeted ASHEN coordinator with Groq/OpenRouter failover."""
import base64, json, os, pathlib, re, subprocess, sys, time, urllib.error, urllib.request

sys.path.insert(0, str(pathlib.Path('.github/ashen_agent').resolve()))
from openrouter_client import chat_completion, response_text

MAX_PLANNER_TASK_CHARS = 4096
PROGRESS_SHA = None
PROGRESS_EVENTS = []

def event(role, message):
    """Publish factual progress markers without exposing model reasoning or user prompts."""
    global PROGRESS_SHA
    clean_role = re.sub(r"[^A-Z0-9_]", "_", str(role).upper())[:24]
    clean_message = re.sub(r"[\r\n|]+", " ", str(message)).strip()[:650]
    item = {"role": clean_role, "message": clean_message, "at": int(time.time())}
    PROGRESS_EVENTS.append(item)
    payload = {
        "run_id": int(os.getenv("GITHUB_RUN_ID", "0") or "0"),
        "updated_at": int(time.time()),
        "events": PROGRESS_EVENTS[-100:]
    }
    print(f"ASHEN_EVENT|{clean_role}|{clean_message}", flush=True)
    token = os.getenv("GITHUB_TOKEN", "")
    repository = os.getenv("GITHUB_REPOSITORY", "Miclassic/AshenReach3D")
    if not token:
        return
    url = f"https://api.github.com/repos/{repository}/contents/.github/ashen_agent/progress.json"
    headers = {
        "Authorization": "Bearer " + token,
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "Content-Type": "application/json",
        "User-Agent": "ASHEN-Autonomous-Progress/1.0"
    }
    try:
        if PROGRESS_SHA is None:
            try:
                request = urllib.request.Request(url + "?ref=ashen-progress", headers=headers)
                with urllib.request.urlopen(request, timeout=15) as response:
                    PROGRESS_SHA = json.loads(response.read()).get("sha")
            except urllib.error.HTTPError as exc:
                if exc.code != 404:
                    raise
        body = {
            "message": "ASHEN live progress update",
            "content": base64.b64encode(json.dumps(payload, ensure_ascii=False).encode()).decode(),
            "branch": "ashen-progress"
        }
        if PROGRESS_SHA:
            body["sha"] = PROGRESS_SHA
        request = urllib.request.Request(url, data=json.dumps(body).encode(), headers=headers, method="PUT")
        with urllib.request.urlopen(request, timeout=20) as response:
            result = json.loads(response.read())
        PROGRESS_SHA = (result.get("content") or {}).get("sha")
    except Exception as exc:
        PROGRESS_SHA = None
        print("ASHEN_PROGRESS_CHANNEL_WARNING: " + str(exc)[:240], flush=True)

def run(cmd, check=True, timeout=900, env=None):
    # Publish actual shell activity; never include environment values.
    command = " ".join(str(part) for part in cmd)
    event("COMMAND", "$ " + command[:420])
    p = subprocess.run(cmd, text=True, stdout=subprocess.PIPE,
                       stderr=subprocess.STDOUT, timeout=timeout, env=env)
    output = re.sub(r"(?i)(Bearer\\s+)[A-Za-z0-9._-]+", r"\\1[REDACTED]", p.stdout)
    output = re.sub(r"(?i)(gsk_[A-Za-z0-9]{12})[A-Za-z0-9]+", r"\\1[REDACTED]", output)
    if output.strip():
        event("OUTPUT", output.strip()[-580:])
    event("COMMAND_RESULT", f"exit={p.returncode}")
    if check and p.returncode:
        raise RuntimeError(p.stdout[-9000:])
    return p.returncode, p.stdout

def ask(system, prompt, max_tokens, purpose="developer"):
    data = chat_completion(
        [{"role": "system", "content": system},
         {"role": "user", "content": prompt}],
        max_tokens=max_tokens, temperature=0.15, purpose=purpose,
    )
    answer = response_text(data)
    if not answer:
        raise RuntimeError("Configured LLM providers returned empty content.")
    return answer

def implementation_evidence(max_chars=8500):
    """Capture real TODO/stub locations with surrounding implementation lines."""
    command = (
        "grep -RInE 'TODO|FIXME|XXX|NotImplementedError|NotImplementedException' "
        "app/src/main/java app/src/main/cpp app/src/main/shaders "
        "--include='*.kt' --include='*.cpp' --include='*.h' "
        "--include='*.vert' --include='*.frag' || true"
    )
    _, matches = run(["bash", "-lc", command])
    evidence = []
    for item in matches.splitlines()[:36]:
        parts = item.split(":", 2)
        if len(parts) != 3:
            continue
        path, line_text, marker = parts
        try:
            number = int(line_text)
            lines = pathlib.Path(path).read_text(errors="replace").splitlines()
        except (OSError, ValueError):
            continue
        start, end = max(1, number - 5), min(len(lines), number + 7)
        excerpt = "\n".join(f"{index}: {lines[index - 1]}" for index in range(start, end + 1))
        evidence.append(f"--- {path}:{number} ({marker.strip()}) ---\n{excerpt}")
    return "\n\n".join(evidence)[:max_chars]


def implemented_index(max_chars=2500):
    """Index existing declarations to prevent the planner from re-adding them."""
    command = (
        "grep -RInE '^\\s*(class|object|fun|private fun|external fun)|TODO|FIXME|XXX' "
        "app/src/main/java app/src/main/cpp app/src/main/shaders "
        "--include='*.kt' --include='*.cpp' --include='*.h' "
        "--include='*.vert' --include='*.frag' | head -100 || true"
    )
    _, output = run(["bash", "-lc", command])
    return output[:max_chars]


def relevant_source_context(goal, max_chars=7000):
    """Provide real implementation excerpts so feature planning is grounded in code."""
    _, tracked = run(["git", "ls-files"])
    paths = [p for p in tracked.splitlines() if p.startswith((
        "app/src/main/java/", "app/src/main/cpp/", "app/src/main/shaders/"))]
    text_goal = str(goal or "").lower()
    anchors = set()
    if re.search(r"цвет|окрас|color|colour|tint|albedo", text_goal):
        anchors.update(("color", "colour", "material", "albedo", "diffuse", "tint",
                        "vertex", "mesh", "shader", "objectcolor", "setobject"))
    if re.search(r"компонент|часть модели|part|component", text_goal):
        anchors.update(("component", "part", "mesh", "material", "submesh", "object"))
    if re.search(r"модель|объект|mesh|model|object", text_goal):
        anchors.update(("mesh", "model", "object", "material", "vertex", "primitive"))
    anchors.update(t for t in re.findall(r"[a-z_][a-z0-9_]{2,}", text_goal)
                   if t not in {"add", "the", "and", "for", "with", "implement",
                                "support", "feature", "test", "tests"})
    ranked = []
    for path in paths:
        try:
            lines = pathlib.Path(path).read_text(errors="replace").splitlines()
        except OSError:
            continue
        low_path = path.lower()
        searchable = low_path + "\n" + "\n".join(lines).lower()
        hits = [i for i, line in enumerate(lines)
                if any(anchor in line.lower() for anchor in anchors)]
        score = sum(12 for anchor in anchors if anchor in low_path)
        score += min(60, len(hits) * 2)
        if path.endswith((".cpp", ".h")) and any(
                x in anchors for x in ("vertex", "shader", "material", "vulkan")):
            score += 5
        if hits:
            ranked.append((score, path, lines, hits))
    ranked.sort(key=lambda item: (-item[0], item[1]))
    excerpts, used = [], 0
    for score, path, lines, hits in ranked[:5]:
        spans = []
        for hit in hits[:10]:
            a, b = max(0, hit - 5), min(len(lines), hit + 9)
            if spans and a <= spans[-1][1] + 2:
                spans[-1] = (spans[-1][0], max(spans[-1][1], b))
            else:
                spans.append((a, b))
        chunks = [f"--- {path} (relevance={score}, lines {a+1}-{b}) ---\n" +
                  "\n".join(f"{n+1}: {lines[n]}" for n in range(a, b))
                  for a, b in spans[:3]]
        excerpt = "\n\n".join(chunks)
        if used + len(excerpt) > max_chars:
            remaining = max_chars - used
            if remaining < 500:
                break
            excerpt = excerpt[:remaining]
        excerpts.append(excerpt)
        used += len(excerpt)
        if used >= max_chars:
            break
    return "\n\n".join(excerpts) if excerpts else "(no matching implementation excerpts found)"


def snapshot(goal=""):
    """Build a bounded repository snapshot with both symbols and real source context."""
    _, files = run(["git", "ls-files"])
    paths = [p for p in files.splitlines() if p.startswith((
        "app/src/main/java/", "app/src/main/cpp/", "app/src/main/shaders/"))]
    _, commits = run(["git", "log", "-8", "--oneline", "--decorate"])
    evidence = implementation_evidence(max_chars=5000)
    symbols = implemented_index(max_chars=3500)
    source_context = relevant_source_context(goal, max_chars=7000)
    return (
        "USER-GOAL IMPLEMENTATION POLICY: implement the user's requested feature even "
        "when there are no TODO/FIXME markers. Existing functions may be extended; "
        "do not duplicate their declarations.\n\n"
        "CONFIRMED DEFECT EVIDENCE (helpful, not a prerequisite):\n" +
        (evidence if evidence else "(no explicit TODO/FIXME/stub evidence found)") +
        "\n\nIMPLEMENTED SYMBOLS (extend where appropriate; do not re-add):\n" +
        symbols +
        "\n\nTRACKED SOURCES:\n" + "\n".join(paths[:160]) +
        "\n\nFEATURE-RELEVANT SOURCE EXCERPTS:\n" + source_context +
        "\n\nRECENT COMMITS:\n" + commits
    )

def validate_planner_task(candidate):
    if not isinstance(candidate, str):
        raise ValueError("Planner task must be text.")
    task = re.sub(r"\s+", " ", candidate).strip().strip(chr(34) + chr(39) + chr(96))
    if not 20 <= len(task) <= MAX_PLANNER_TASK_CHARS:
        raise ValueError(
            f"Planner task is outside safe length bounds (20-{MAX_PLANNER_TASK_CHARS} characters)."
        )
    return task


def parse_planner_response(answer):
    """Parse a bounded task decision while tolerating common model formatting."""
    if not isinstance(answer, str) or not answer.strip():
        raise ValueError("Planner returned no usable text.")
    raw = answer.strip()
    if raw.startswith("{"):
        try:
            payload = json.loads(raw)
        except (TypeError, ValueError):
            payload = None
        if isinstance(payload, dict):
            action = str(payload.get("action", payload.get(
                "decision", payload.get("status", "")))).strip().upper()
            if action in ("DONE", "NO_TASK", "NO_SAFE_TASK"):
                return None
            if action in ("TASK", "IMPLEMENT"):
                candidate = payload.get("task", payload.get("description", ""))
                return validate_planner_task(candidate)
    fence = chr(96) * 3
    cleaned = re.sub(r"^" + re.escape(fence) + r"(?:json|text)?\s*|\s*" +
                     re.escape(fence) + r"$", "", raw, flags=re.IGNORECASE).strip()
    if re.fullmatch(r"(?:DONE|NO_TASK|NO_SAFE_TASK)[.!]?", cleaned, re.IGNORECASE):
        return None
    lines = cleaned.splitlines()
    for index, line in enumerate(lines):
        normalized = line.strip().strip("*_ " + chr(96))
        if re.fullmatch(r"TASK", normalized, re.IGNORECASE):
            return validate_planner_task("\n".join(lines[index + 1:]).strip())
        match = re.match(
            r"^\s*(?:[-*]\s*)?(?:#{1,6}\s*)?"
            r"(?:\*{0,2}TASK:\*{0,2}|\*{0,2}TASK\*{0,2}\s*:)"
            r"\s*(?::|[-—]\s+)?(.*)$",
            line, re.IGNORECASE)
        if match:
            candidate = match.group(1).strip()
            if not candidate:
                candidate = "\n".join(lines[index + 1:]).strip()
            return validate_planner_task(candidate)
    raise ValueError("Planner response contained neither a TASK decision nor DONE.")


def safe_planner_preview(answer, limit=360):
    """Return a short diagnostic excerpt with common credentials redacted."""
    preview = re.sub(r"[\x00-\x1f\x7f]+", " ", str(answer))
    preview = re.sub(
        r"(?i)\b(?:gsk_[A-Za-z0-9_-]{12,}|gh[pousr]_[A-Za-z0-9]{20,}|Bearer\s+[^\s,;]+)",
        "[REDACTED]", preview)
    preview = re.sub(
        r"(?i)\b(api[_-]?key|token|password|secret)\b(\s*[:=]\s*)[^\s,;]+",
        r"\1\2[REDACTED]", preview)
    return re.sub(r"\s+", " ", preview).strip()[:limit]


def planner_system_prompt():
    """Policy for selecting user-goal-driven implementation work safely."""
    return """You are ASHEN ENGINE's planning agent. Select ONE small, concrete implementation task that advances the user's explicit engineering goal. The user's requested feature is the primary source of scope; TODO/FIXME/stub markers and failing tests are useful evidence but are NOT prerequisites. Absence of TODO/FIXME markers is never a reason to return DONE.

Use only real tracked source files, APIs, data structures and dependencies shown in the repository snapshot. Never invent APIs, network access, image import, paid services or app capabilities. A task MUST name an exact existing source file and the exact existing function/type to extend, or a clearly named new function/type when one is genuinely needed. Existing functions are expected extension points: extend them when that is the smallest correct implementation; never duplicate an existing declaration or reimplement already working behavior.

For a feature request, choose the smallest meaningful vertical slice that directly advances that feature, including the relevant production code and tests where appropriate. Inspect the feature-relevant source excerpts and implemented-symbol index before choosing a file. Do not select unrelated cleanup merely because a TODO exists. Avoid broad rewrites and do not repeat completed or rejected/no-op tasks.

Return DONE only when the user's requested goal is already fully implemented with evidence in the source, or no safe implementation path exists using current APIs. If the goal is not fully implemented, return one concise TASK: with an exact source path and affected existing symbol. Keep the complete task under 700 characters; omit numbered plans and lengthy explanations because the developer will inspect the source. Do not include reasoning."""


def plan(goal, state, completed, skipped=None):
    """Select work deterministically; the LLM is never used to invent a task."""
    skipped = skipped or []
    text_goal = re.sub(r"\s+", " ", str(goal or "")).strip()
    normalized = text_goal.lower()
    generic_goal = (
        "inspect the existing ashen engine code" in normalized
        and ("find small" in normalized or "evidence-based improvements" in normalized)
    )
    if not generic_goal:
        task = validate_planner_task(text_goal)
        if task in completed or task in skipped:
            raise RuntimeError("The explicit task was already completed or rejected in this run.")
        print("DETERMINISTIC_PLAN: using the user's explicit goal; no planner LLM call.", flush=True)
        return task

    for marker, label in (
        ("BASELINE_UNIT_TEST_FAILURE:", "Android unit-test"),
        ("BASELINE_BUILD_FAILURE:", "Android build"),
    ):
        position = state.rfind(marker)
        if position >= 0:
            evidence = state[position + len(marker):].strip()[-2200:]
            task = (
                "Fix the confirmed baseline " + label + " failure. Use this actual CI output "
                "to identify the failing production code; do not weaken or remove tests. Evidence: " +
                evidence
            )
            print("DETERMINISTIC_PLAN: selected a confirmed baseline " + label + " failure.", flush=True)
            return validate_planner_task(task)

    matches = re.findall(
        r"--- (app/src/main/[A-Za-z0-9_./-]+\.(?:kt|cpp|h|vert|frag)):(\d+) "
        r"\((?:[^)]*?\b)?(TODO|FIXME|XXX|NotImplementedError|NotImplementedException)(?:\s*:[^)]*)?\) ---",
        state, flags=re.IGNORECASE
    )
    for path, line, marker in matches:
        task = (
            "Resolve the existing " + marker + " marker at " + path + ":" + line +
            ". Inspect the surrounding implementation, make the smallest correct production-code "
            "change, and add or update a focused regression test without weakening existing tests."
        )
        if task not in completed and task not in skipped:
            print("DETERMINISTIC_PLAN: selected confirmed source marker at " + path + ":" + line, flush=True)
            return validate_planner_task(task)
    print("DETERMINISTIC_PLAN_EMPTY: no explicit user task or actionable TODO/FIXME marker found.", flush=True)
    return None


def is_noop_response(output):
    """Identify explicit model no-op responses so the planner can choose another task."""
    text = re.sub(r"[_\\-]+", " ", str(output or "").lower())
    markers = (
        "groq returned no unified diff:",
        "no changes needed",
        "already implements the required behavior",
        "already implemented",
        "nothing to change",
        "no source diff",
    )
    return any(marker in text for marker in markers)

def review(task, patch, build_log, test_log):
    system = """You are an independent ASHEN ENGINE code reviewer. Review only the supplied diff and actual build/test output. Check for invented APIs, compile/runtime hazards, unsafe native resource handling, unrelated edits and regressions. Output exactly APPROVE only when the patch is plausibly safe and both build and tests passed. Otherwise output FIX: plus concise actionable findings. Do not request new dependencies, paid services, secrets, or edits outside app source."""
    prompt = ("TASK:\n"+task+"\n\nPATCH:\n"+patch[:13500]+
              "\n\nBUILD LOG:\n"+build_log[-3500:]+
              "\n\nUNIT TEST LOG:\n"+test_log[-4500:])
    return ask(system,prompt,384,purpose="reviewer").strip()


DIAGNOSTIC_SOURCE_FILES = (
    "app/src/main/java/com/ashen/ai/MainActivity.kt",
    "app/src/main/java/com/ashen/ai/EngineStudioActivity.kt",
    "app/src/main/java/com/ashen/ai/NativeEngineBridge.kt",
    "app/src/main/cpp/native_engine.cpp",
    "app/src/main/cpp/CMakeLists.txt",
    "app/src/main/cpp/shaders_spv.h",
    "app/src/test/java/com/ashen/ai/SceneContextDiagnosticsTest.kt",
    "app/src/test/java/com/ashen/ai/ProceduralModelingTest.kt",
    "app/src/test/java/com/ashen/ai/ProceduralKeyboardTest.kt",
    ".github/ashen_agent/repair.py",
)


def is_diagnostic_goal(goal):
    """Select diagnostics only for an affirmative diagnostics request.

    Explicitly negated diagnostics and requests to implement/fix code must stay
    on the autonomous engineering path. This prevents phrases such as
    "не в режим диагностики" from accidentally disabling the planner.
    """
    text = re.sub(r"\s+", " ", str(goal or "").lower()).strip()
    if not text:
        return False

    diagnostic_negation = re.search(
        r"(?:\bне\s+(?:в\s+)?режим\s+(?:диагностик\w*|провер\w*|аудит\w*)"
        r"|\bне\s+(?:запускай|включай|используй|нужна|нужно)\s+"
        r"(?:режим\s+)?(?:диагностик\w*|провер\w*|аудит\w*)"
        r"|\bне\s+диагностик\w*"
        r"|\bnot\s+(?:in\s+)?(?:the\s+)?diagnostic\s+mode"
        r"|\bdo\s+not\s+(?:run\s+)?diagnostics?\b"
        r"|\bdon't\s+(?:run\s+)?diagnostics?\b)",
        text,
    )
    if diagnostic_negation:
        return False

    engineering_intent = re.search(
        r"\b(?:исправь|исправить|почини|починить|реализуй|реализовать|"
        r"добавь|добавить|создай|создать|измени|изменить|перепиши|"
        r"implement|fix|repair|add|create|change|refactor)\b",
        text,
    )
    if engineering_intent:
        return False

    return bool(re.search(
        r"диагност\w*|провер\w*|аудит\w*|найди ошибки|найти ошибки|"
        r"inspect the code|run diagnostics|diagnose|diagnostic|audit the code|check the code",
        text,
    ))
def run_diagnostics():
    """Read real engine sources, check the JNI boundary, then run tests and APK build."""
    event("SYSTEM", "Режим диагностики: планировщик задач отключён; проверяются реальные исходники.")
    _, head = run(["git", "rev-parse", "HEAD"])
    event("ARCHITECT", "Исходная ревизия: " + head.strip()[:12])

    tracked_code, tracked_output = run(["git", "ls-files"])
    tracked = set(tracked_output.splitlines())
    loaded = {}
    missing_files = []
    active_coordinator = pathlib.Path(__file__)
    source_paths = [(".github/ashen_agent/autonomous.py", active_coordinator)]
    source_paths.extend((path, pathlib.Path(path)) for path in DIAGNOSTIC_SOURCE_FILES)
    for label, path in source_paths:
        if label != ".github/ashen_agent/autonomous.py" and label not in tracked:
            missing_files.append(label)
            event("ERROR", "Ожидаемый диагностический файл отсутствует в git: " + label)
            continue
        try:
            content = path.read_text(encoding="utf-8", errors="replace")
        except OSError as exc:
            missing_files.append(label)
            event("ERROR", "Не удалось прочитать " + label + ": " + str(exc)[:180])
            continue
        loaded[label] = content
        digest = __import__("hashlib").sha256(content.encode("utf-8")).hexdigest()
        event("OUTPUT", "FILE_READ " + label + " · строк: " +
              str(len(content.splitlines())) + " · байт: " +
              str(len(content.encode("utf-8"))) + " · sha256: " + digest[:16])

    checks_failed = bool(missing_files)
    bridge = loaded.get("app/src/main/java/com/ashen/ai/NativeEngineBridge.kt", "")
    native = loaded.get("app/src/main/cpp/native_engine.cpp", "")
    cmake = loaded.get("app/src/main/cpp/CMakeLists.txt", "")
    if bridge and native:
        kotlin_methods = set(re.findall(r"\bexternal\s+fun\s+(native\w+)\s*\(", bridge))
        jni_methods = set(re.findall(r"Java_com_ashen_ai_NativeEngineBridge_(native\w+)\s*\(", native))
        missing_jni = sorted(kotlin_methods - jni_methods)
        extra_jni = sorted(jni_methods - kotlin_methods)
        if missing_jni:
            checks_failed = True
        event("TESTER", "JNI boundary: Kotlin external=" + str(len(kotlin_methods)) +
              ", C++ exports=" + str(len(jni_methods)) +
              ", missing exports=" + (", ".join(missing_jni) if missing_jni else "none") +
              ", unmatched C++ exports=" + (", ".join(extra_jni) if extra_jni else "none"))
    else:
        checks_failed = True
        event("ERROR", "JNI boundary check skipped: bridge or native_engine.cpp was not read.")
    if cmake:
        included = "native_engine.cpp" in cmake
        event("TESTER", "CMake includes native_engine.cpp: " + ("YES" if included else "NO"))
        if not included:
            checks_failed = True

    event("TESTER", "Запускаю offline-тесты самого автономного агента.")
    agent_code, agent_log = run(
        ["python3", "-m", "unittest", "discover", "-s", ".github/ashen_agent", "-p", "test_*.py"],
        check=False, timeout=300)
    if agent_code != 0:
        checks_failed = True
        event("ERROR", "Offline-тесты агента завершились с ошибкой (exit=" + str(agent_code) + ").")

    event("TESTER", "Запускаю Android unit tests: gradle --no-daemon testDebugUnitTest")
    unit_code, unit_log = run(["gradle", "--no-daemon", "testDebugUnitTest"], check=False, timeout=2400)
    if unit_code != 0:
        checks_failed = True
        event("ERROR", "Android unit tests завершились с ошибкой (exit=" + str(unit_code) + ").")
    else:
        event("TESTER", "Android unit tests: BUILD SUCCESSFUL.")

    event("TESTER", "Запускаю сборку APK: gradle --no-daemon assembleDebug")
    build_code, build_log = run(["gradle", "--no-daemon", "assembleDebug"], check=False, timeout=2400)
    apk = pathlib.Path("app/build/outputs/apk/debug/app-debug.apk")
    apk_ok = build_code == 0 and apk.is_file() and apk.stat().st_size > 0
    if not apk_ok:
        checks_failed = True
        event("ERROR", "APK build/artifact validation failed (exit=" + str(build_code) + ").")
    else:
        digest = __import__("hashlib").sha256(apk.read_bytes()).hexdigest()
        event("TESTER", "APK VERIFIED · bytes=" + str(apk.stat().st_size) +
              " · sha256=" + digest)

    event("OUTPUT", "DIAGNOSTIC SUMMARY · source files read=" + str(len(loaded)) +
          " · missing files=" + str(len(missing_files)) +
          " · agent tests exit=" + str(agent_code) +
          " · Android tests exit=" + str(unit_code) +
          " · APK build exit=" + str(build_code) +
          " · APK verified=" + ("YES" if apk_ok else "NO"))
    if checks_failed:
        event("ERROR", "Диагностика завершилась с подтверждёнными ошибками; результат не объявляется успешным.")
        raise RuntimeError("ASHEN diagnostics found failures. See the command output and test logs above.")
    event("DONE", "Диагностика завершена: исходники прочитаны, проверки пройдены, APK собран и проверен.")

def main():
    goal = os.environ.get("ASHEN_GOAL","").strip()
    if not goal:
        raise RuntimeError("ASHEN_GOAL is empty.")
    if is_diagnostic_goal(goal):
        run_diagnostics()
        return
    if not (os.environ.get("GROQ_API_KEY") or os.environ.get("OPENROUTER_API_KEY")):
        raise RuntimeError("Both GROQ_API_KEY and OPENROUTER_API_KEY are missing; configure at least one Actions secret.")
    limit = 1
    completed, skipped, accepted = [], [], 0
    event("SYSTEM", f"Автономная сессия запущена; детерминированный планировщик; лимит задач: {limit}; LLM budget: developer + reviewer.")
    for index in range(limit):
        event("ARCHITECT", f"Анализирую репозиторий и выбираю задачу {index + 1} из {limit}.")
        try:
            state = snapshot(goal)
            normalized_goal = re.sub(r"\s+", " ", goal.lower())
            generic_goal = (
                "inspect the existing ashen engine code" in normalized_goal
                and ("find small" in normalized_goal or "evidence-based improvements" in normalized_goal)
            )
            if generic_goal:
                event("TESTER", "Проверяю базовое состояние Android unit-тестов до выбора задачи.")
                baseline_code, baseline_log = run(
                    ["gradle", "--no-daemon", "testDebugUnitTest"], check=False, timeout=1200
                )
                if baseline_code:
                    state += "\nBASELINE_UNIT_TEST_FAILURE:\n" + baseline_log[-3000:]
                else:
                    event("TESTER", "Базовые unit-тесты проходят; проверяю исходную Android-сборку.")
                    baseline_build_code, baseline_build_log = run(
                        ["gradle", "--no-daemon", "assembleDebug"], check=False, timeout=2400
                    )
                    if baseline_build_code:
                        state += "\nBASELINE_BUILD_FAILURE:\n" + baseline_build_log[-3000:]
            task = plan(goal,state,completed,skipped)
        except Exception as exc:
            print("PLANNER_STOPPED: "+str(exc))
            event("ERROR", "Планировщик остановился; подробности доступны в Actions.")
            break
        if not task:
            print("AUTONOMOUS_QUEUE_EMPTY: no further safe task identified.")
            break
        print(f"AUTONOMOUS_TASK_{index+1}: {task}",flush=True)
        event("ARCHITECT", "План готов; выбрана следующая задача по текущей цели.")
        target_match = re.search(
            r"(app/src/main/[A-Za-z0-9_./-]+\.(?:kt|cpp|h|vert|frag))", task)
        target_file = target_match.group(1) if target_match else ""
        if target_file and not pathlib.Path(target_file).is_file():
            skipped.append(task + " [target file missing]")
            print("TASK_SKIPPED_MISSING_TARGET: " + target_file, flush=True)
            continue
        # Existing symbols are valid extension points for feature work. The previous
        # blanket guard rejected any task touching an implemented function, even
        # when the requested feature necessarily required changing that function.
        # Duplicate/no-op work is rejected later by the source diff, tests and review.
        base = run(["git","rev-parse","HEAD"])[1].strip()
        env = os.environ.copy()
        env["ASHEN_TASK"] = task
        if target_file:
            env["ASHEN_TARGET_FILES"] = target_file
        else:
            env.pop("ASHEN_TARGET_FILES", None)
        env["ASHEN_MAX_ROUNDS"] = "1"
        try:
            event("DEVELOPER", "Начинаю ограниченное изменение исходного кода.")
            code, build = run([sys.executable,".github/ashen_agent/repair.py"],
                              check=False,timeout=1500,env=env)
            if code:
                print("ENGINEER_STOPPED:\n"+build[-5000:])
                run(["git","reset","--hard",base])
                if is_noop_response(build):
                    skipped.append(task)
                    print("NO_OP_TASK_REJECTED: planner will select a different evidence-based task.")
                    event("ARCHITECT", "Поведение уже реализовано или diff отсутствует; выбираю другую задачу.")
                    continue
                event("ERROR", "Разработчик не смог завершить изменение; откатываю задачу.")
                break
            event("TESTER", "Запускаю Android unit-тесты.")
            code, tests = run(["gradle","--no-daemon","testDebugUnitTest"],
                              check=False,timeout=1200)
            if code:
                print("UNIT_TESTS_FAILED: task rejected; no extra LLM repair call will be spent.", flush=True)
                event("ERROR", "Unit-тесты не прошли; изменения отменены без дополнительного LLM-запроса.")
                run(["git","reset","--hard",base])
                break
            event("TESTER", "Собираю APK до независимого ревью.")
            build_code, build_log = run(
                ["gradle", "--no-daemon", "assembleDebug"], check=False, timeout=2400
            )
            if build_code or not pathlib.Path("app/build/outputs/apk/debug/app-debug.apk").is_file():
                print("APK_BUILD_FAILED: task rejected.", flush=True)
                event("ERROR", "APK не собран; изменения отменены.")
                run(["git","reset","--hard",base])
                break
            build += "\nAPK build passed.\n" + build_log[-2500:]
            _, patch = run(["git","diff","--"])
            if not patch.strip():
                print("NO_SOURCE_DIFF: stopping without recording success.")
                run(["git","reset","--hard",base])
                break
            event("REVIEWER", "Независимый ревьюер проверяет diff, сборку и результаты тестов.")
            verdict = review(task,patch,build,tests)
            if not verdict.startswith("APPROVE"):
                print("REVIEW_REJECTED: " + verdict[:1800], flush=True)
                event("ERROR", "Независимое ревью отклонило изменения; откатываю задачу без дополнительных LLM-запросов.")
                run(["git","reset","--hard",base])
                break
            event("REVIEWER", "Независимая проверка одобрила изменения.")
            run(["git","add","app/src/main/java","app/src/test/java","app/src/main/cpp","app/src/main/shaders",
                 "app/build.gradle.kts","build.gradle.kts","settings.gradle.kts","gradle.properties"])
            code, _ = run(["git","diff","--cached","--quiet"],check=False)
            if code == 0:
                print("NO_STAGED_CHANGES: stopping safely.")
                run(["git","reset","--hard",base])
                break
            run(["git","-c","user.name=ashen-autonomous-agent","-c",
                 "user.email=ashen-agent@users.noreply.github.com","commit","-m",
                 "ASHEN autonomous: "+task[:60]])
            completed.append(task)
            accepted += 1
            print(f"TASK_ACCEPTED_{accepted}: build, unit tests and independent review passed.",flush=True)
            event("SYSTEM", f"Задача {accepted} принята: сборка, unit-тесты и ревью прошли.")
        except Exception as exc:
            print("TASK_ABORTED: "+str(exc))
            run(["git","reset","--hard",base])
            break
    print(f"AUTONOMOUS_SUMMARY: {accepted} task(s) accepted; no merge or release performed.")
    event("DONE", f"Сессия завершена. Принято задач: {accepted}. Автослияния и релиза не было.")

if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print("ASHEN_AUTONOMOUS_FAILED: "+str(exc),file=sys.stderr)
        sys.exit(1)

```

## 8. GitHub Actions workflow

Файл: `.github/workflows/ashen-autonomous.yml` — полный файл.

```yaml
name: ASHEN Autonomous Development (Groq + OpenRouter)

on:
  workflow_dispatch:
    inputs:
      goal:
        description: "Long-term engineering goal for Ashi"
        required: true
        default: "Inspect the existing ASHEN ENGINE code. Find small, evidence-based improvements to reliability, correctness, scene editing and rendering. Implement them one at a time, test each change and stop when no safe task remains."
        type: string
      target_branch:
        description: "Existing ASHEN development branch to work on"
        required: true
        default: "ashen/reference-ingestion-and-model-quality"
        type: string
      max_tasks:
        description: "Maximum independently reviewed tasks in this run"
        required: true
        default: "1"
        type: choice
        options: ["1"]

  repository_dispatch:
    types: [ashen-autonomous-legacy]

permissions:
  contents: write
  pull-requests: write
  actions: read

concurrency:
  group: ashen-autonomous-free
  cancel-in-progress: false

jobs:
  autonomous:
    runs-on: ubuntu-latest
    timeout-minutes: 180
    steps:
      - name: Resolve run parameters
        id: params
        env:
          INPUT_GOAL: ${{ inputs.goal }}
          INPUT_TARGET_BRANCH: ${{ inputs.target_branch }}
          INPUT_MAX_TASKS: ${{ inputs.max_tasks }}
          CLIENT_GOAL: ${{ github.event.client_payload.goal }}
          CLIENT_TARGET_BRANCH: ${{ github.event.client_payload.target_branch }}
          CLIENT_MAX_TASKS: ${{ github.event.client_payload.max_tasks }}
        run: |
          python3 - <<'PY'
          import os
          import re
          import uuid

          if os.environ.get("GITHUB_EVENT_NAME") == "repository_dispatch":
              goal = os.environ.get("CLIENT_GOAL", "")
              target = os.environ.get("CLIENT_TARGET_BRANCH", "")
              maximum = os.environ.get("CLIENT_MAX_TASKS", "")
          else:
              goal = os.environ.get("INPUT_GOAL", "")
              target = os.environ.get("INPUT_TARGET_BRANCH", "")
              maximum = os.environ.get("INPUT_MAX_TASKS", "")

          if not goal:
              goal = "Inspect the existing ASHEN ENGINE code. Find small, evidence-based improvements to reliability, correctness, scene editing and rendering. Implement them one at a time, test each change and stop when no safe task remains."
          if not target:
              target = "ashen/reference-ingestion-and-model-quality"
          if not re.fullmatch(r"ashen/[A-Za-z0-9._/-]+", target) or ".." in target:
              raise SystemExit("Refusing an invalid ASHEN target branch.")
          maximum = "1"

          delimiter = "ASHEN_" + uuid.uuid4().hex
          while delimiter in goal:
              delimiter = "ASHEN_" + uuid.uuid4().hex
          with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
              output.write(f"goal<<{delimiter}\n{goal}\n{delimiter}\n")
              output.write(f"target_branch={target}\n")
              output.write(f"max_tasks={maximum}\n")
          PY

      - name: Checkout the active ASHEN development branch
        uses: actions/checkout@11d5960a326750d5838078e36cf38b85af677262 # v4
        with:
          ref: ${{ steps.params.outputs.target_branch }}
          fetch-depth: 0

      - name: Load versioned dual-provider agent implementation
        run: |
          git fetch --no-tags origin main
          git show FETCH_HEAD:.github/ashen_agent/autonomous.py > "$RUNNER_TEMP/ashen-autonomous.py"
          git show FETCH_HEAD:.github/ashen_agent/autonomous.py > ".github/ashen_agent/autonomous.py"
          for file in repair.py openrouter_client.py test_autonomous.py test_repair_budget.py test_openrouter_client.py; do
            git show "FETCH_HEAD:.github/ashen_agent/$file" > ".github/ashen_agent/$file"
          done
          grep -q 'GROQ_API_KEY' "$RUNNER_TEMP/ashen-autonomous.py"
          grep -q 'OPENROUTER_API_KEY' "$RUNNER_TEMP/ashen-autonomous.py"

      - name: Initialize live progress channel
        run: git push --force origin HEAD:refs/heads/ashen-progress

      - name: Validate agent scripts and provider tests
        run: |
          python3 -m py_compile "$RUNNER_TEMP/ashen-autonomous.py" .github/ashen_agent/autonomous.py .github/ashen_agent/repair.py .github/ashen_agent/openrouter_client.py
          python3 -m unittest discover -s .github/ashen_agent -p 'test_*.py'

      - uses: actions/setup-java@cf277c60eb25467037889841efdb72551f06f6c3 # v4
        with:
          distribution: temurin
          java-version: "17"

      - uses: android-actions/setup-android@9fc6c4e9069bf8d3d10b2204b1fb8f6ef7065407 # v3
        with:
          packages: "platform-tools platforms;android-35 build-tools;35.0.0 ndk;27.2.12479018 cmake;3.22.1"

      - uses: gradle/actions/setup-gradle@ed408507eac070d1f99cc633dbcf757c94c7933a # v4.4.3

      - name: Restore signing key for APK validation
        env:
          KEYSTORE_BASE64: ${{ secrets.ASHEN_KEYSTORE_BASE64 }}
          KEYSTORE_PASSWORD: ${{ secrets.ASHEN_KEYSTORE_PASSWORD }}
          KEY_ALIAS: ${{ secrets.ASHEN_KEY_ALIAS }}
          KEY_PASSWORD: ${{ secrets.ASHEN_KEY_PASSWORD }}
        run: |
          test -n "$KEYSTORE_BASE64" || (echo "Missing ASHEN_KEYSTORE_BASE64" && exit 1)
          test -n "$KEYSTORE_PASSWORD" || (echo "Missing ASHEN_KEYSTORE_PASSWORD" && exit 1)
          test -n "$KEY_ALIAS" || (echo "Missing ASHEN_KEY_ALIAS" && exit 1)
          test -n "$KEY_PASSWORD" || (echo "Missing ASHEN_KEY_PASSWORD" && exit 1)
          echo "$KEYSTORE_BASE64" | base64 --decode > "$RUNNER_TEMP/ashen-release.jks"
          echo "ASHEN_KEYSTORE_PATH=$RUNNER_TEMP/ashen-release.jks" >> "$GITHUB_ENV"
          echo "ASHEN_KEYSTORE_PASSWORD=$KEYSTORE_PASSWORD" >> "$GITHUB_ENV"
          echo "ASHEN_KEY_ALIAS=$KEY_ALIAS" >> "$GITHUB_ENV"
          echo "ASHEN_KEY_PASSWORD=$KEY_PASSWORD" >> "$GITHUB_ENV"

      - name: Run autonomous plan, implementation, tests and independent review
        env:
          GROQ_API_KEY: ${{ secrets.GROQ_API_KEY }}
          OPENROUTER_API_KEY: ${{ secrets.OPENROUTER_API_KEY }}
          ASHEN_DEVELOPER_PROVIDER_ORDER: groq,openrouter
          ASHEN_REVIEWER_PROVIDER_ORDER: openrouter,groq
          GITHUB_TOKEN: ${{ github.token }}
          ASHEN_GOAL: ${{ steps.params.outputs.goal }}
          ASHEN_MAX_TASKS: ${{ steps.params.outputs.max_tasks }}
        run: |
          python3 - <<'PY'
          import os
          providers = ("GROQ_API_KEY", "OPENROUTER_API_KEY")
          for name in providers:
              print(name + ": " + ("configured" if os.environ.get(name, "").strip() else "missing"))
          if not any(os.environ.get(name, "").strip() for name in providers):
              raise SystemExit("No LLM provider key is available to this GitHub Actions run.")
          PY
          python3 "$RUNNER_TEMP/ashen-autonomous.py"

      - name: Publish accepted changes as a draft pull request
        id: publish
        env:
          GH_TOKEN: ${{ github.token }}
          ASHEN_GOAL_FOR_PR: ${{ steps.params.outputs.goal }}
          ASHEN_TARGET_BRANCH: ${{ steps.params.outputs.target_branch }}
        run: |
          BASE_BRANCH="$ASHEN_TARGET_BRANCH"
          case "$BASE_BRANCH" in
            ashen/*) ;;
            *) echo "Refusing to modify a non-ASHEN branch."; exit 1 ;;
          esac
          git fetch origin "$BASE_BRANCH:refs/remotes/origin/$BASE_BRANCH"
          COUNT="$(git rev-list --count "origin/$BASE_BRANCH"..HEAD)"
          if ! git merge-base --is-ancestor "origin/$BASE_BRANCH" HEAD; then
            echo "Target branch moved during the autonomous run; refusing to publish stale work."
            exit 1
          fi
          if [ "$COUNT" -eq 0 ]; then
            echo "No independently approved changes were produced."
            echo "created=false" >> "$GITHUB_OUTPUT"
            exit 0
          fi
          BRANCH="ashen/autonomous-${GITHUB_RUN_ID}"
          git checkout -b "$BRANCH"
          git push origin "$BRANCH"
          cat > "$RUNNER_TEMP/ashen-pr-body.md" <<'EOF'
          ## Autonomous development result

          The deterministic coordinator selected one task without an LLM planner call. The developer and independent reviewer used separate provider preferences (Groq/OpenRouter), followed by Android unit tests and APK build. Only accepted commits are included.

          This is a draft PR. No automatic merge or release was performed.
          EOF
          printf '\nGoal: %s\n' "$ASHEN_GOAL_FOR_PR" >> "$RUNNER_TEMP/ashen-pr-body.md"
          gh pr create --draft \
            --base "$BASE_BRANCH" \
            --head "$BRANCH" \
            --title "ASHEN autonomous improvements ${GITHUB_RUN_NUMBER}" \
            --body-file "$RUNNER_TEMP/ashen-pr-body.md"
          echo "created=true" >> "$GITHUB_OUTPUT"

      - name: Upload the verified debug APK
        if: success() && hashFiles('app/build/outputs/apk/debug/app-debug.apk') != ''
        uses: actions/upload-artifact@ea165f8d65b6e75b540449e92b4886f43607fa02 # v4
        with:
          name: ASHEN-autonomous-debug-${{ github.run_number }}
          path: app/build/outputs/apk/debug/app-debug.apk
          if-no-files-found: error
          retention-days: 7

```

## 9. Состояния автономной сессии и тест

Файл: `app/src/main/java/com/ashen/ai/AutonomousWorkflowStatus.kt`

```kotlin
package com.ashen.ai

/** Maps GitHub's authoritative workflow status/conclusion to a terminal UI state. */
object AutonomousWorkflowStatus {
    fun terminalState(status: String, conclusion: String): String? {
        if (!status.equals("completed", ignoreCase = true)) return null
        return when (conclusion.lowercase()) {
            "success" -> "DONE"
            "cancelled" -> "CANCELLED"
            else -> "FAILED"
        }
    }

    fun isSuccessful(status: String, conclusion: String): Boolean =
        terminalState(status, conclusion) == "DONE"
}

```

Файл: `app/src/test/java/com/ashen/ai/AutonomousWorkflowStatusTest.kt`

```kotlin
package com.ashen.ai

import org.junit.Assert.*
import org.junit.Test

class AutonomousWorkflowStatusTest {
    @Test fun runningWorkflowIsNeverTerminal() {
        assertNull(AutonomousWorkflowStatus.terminalState("in_progress", ""))
        assertNull(AutonomousWorkflowStatus.terminalState("queued", ""))
    }
    @Test fun successRequiresCompletedRunAndSuccessConclusion() {
        assertEquals("DONE", AutonomousWorkflowStatus.terminalState("completed", "success"))
        assertTrue(AutonomousWorkflowStatus.isSuccessful("completed", "success"))
        assertFalse(AutonomousWorkflowStatus.isSuccessful("in_progress", "success"))
        assertFalse(AutonomousWorkflowStatus.isSuccessful("completed", "failure"))
    }
    @Test fun cancellationIsDistinctFromFailure() {
        assertEquals("CANCELLED", AutonomousWorkflowStatus.terminalState("completed", "cancelled"))
        assertEquals("FAILED", AutonomousWorkflowStatus.terminalState("completed", "timed_out"))
        assertEquals("FAILED", AutonomousWorkflowStatus.terminalState("completed", "action_required"))
    }
    @Test fun unknownCompletedConclusionFailsSafely() {
        assertEquals("FAILED", AutonomousWorkflowStatus.terminalState("completed", ""))
    }
}

```

## 10. Ограничения и критерии хорошего исправления

1. Не считать 503/504/429 одним и тем же типом ошибки: учитывать источник и `Retry-After`, не повторять неизменённый запрос бесконечно.
2. При наличии двух ключей проверять, что второй запрос действительно идёт на другой API endpoint с другим ключом, а не на другую модель того же бесплатного маршрута.
3. Не выводить «Groq выбран» только по конфигурации — логировать реальный provider/endpoint попытки, HTTP-код, модель и причину переключения. Никогда не логировать ключи.
4. Не считать HTTP 200 успехом, пока не проверены `choices`, текст ответа и `finish_reason`.
5. 413 требует уменьшения payload/контекста или другого корректного действия; повторять идентичный payload нельзя.
6. Учесть, что бесплатные маршруты OpenRouter могут выбирать upstream-провайдеров с собственными лимитами и safety-screening.
7. Не обещать распараллеливание произвольных задач: безопасное разделение задач требует плана, границ файлов, независимых изменений и интеграционной проверки.
8. CI success не равно успешному runtime-переключению на реальном Android-устройстве.
9. Сохранять Draft PR. Не выполнять merge без явного разрешения владельца проекта.

## 11. Основные точки входа для дальнейшей проверки

- Android отправка: `MainActivity.sendRequest()`.
- Android провайдерный цикл: `MainActivity.executeProviderRequest()`.
- Android журнал: `startLiveActivity()`, `appendLiveActivityLog()`, `finishLiveActivity()`.
- Android ключи: `showSettings()`.
- GitHub Actions провайдеры: `openrouter_client.py`.
- Планирование/реализация/ревью: `autonomous.py`.
- Настройка workflow и secrets: `ashen-autonomous.yml`.

Конец диагностического пакета.