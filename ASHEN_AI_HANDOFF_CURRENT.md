# ASHEN AI — актуальный единый пакет для независимого аудита

Дата снимка: 2026-12-27 (UTC).
Репозиторий: https://github.com/Miclassic/AshenReach3D
Ветка: `fix/integrated-live-ui-provider`
PR #64: https://github.com/Miclassic/AshenReach3D/pull/64
Текущий HEAD на момент снимка: `3e2d9d79861602a270cd7b61604bcbcbf8630ade`
Состояние PR: OPEN, DRAFT, NOT MERGED.
Последний обнаруженный CI: run #916 / ID `52022162454`, на момент снимка IN_PROGRESS. Не считать текущую сборку успешной, пока run не завершится.

## Задача для независимой нейросети

Проведи независимый технический аудит именно приложенного актуального кода. Главный предмет проверки:
1. Android runtime: Groq + OpenRouter dispatch, фактический HTTP status, retry/failover, provider attempt telemetry, JSON validation, independent review.
2. Проверить, почему в предыдущем тесте Groq вернул HTTP 200 и пригодный ответ, а OpenRouter вернул HTTP 200 с `finish_reason=length` и пустым/обрезанным содержимым; независимая проверка не завершилась.
3. Проверить последнюю правку: повтор independent review один раз с `max_tokens=1200` после `finish_reason=length`. Убедиться, что повтор действительно может вернуть полноценный ответ, что второй провайдер не подменяется тем же провайдером, и что итоговый отчёт берёт данные из ProviderAttemptRecord.
4. Найти возможные логические ошибки: повтор по неверному условию, неправильный выбор модели для выбранного провайдера, несовместимость response_format JSON, некорректное извлечение content из строк/массивов, ложный статус «проверка выполнена», потеря HTTP-кода/исключения, cooldown/Retry-After.
5. Проверить AutonomousIntentRouter: явный запрет на запуск GitHub Actions должен иметь приоритет; обычная диагностика провайдеров остаётся в чате. Не должно быть запуска workflow из-за одного слова «проверь».
6. Отдельно проверить серверный GitHub Actions агент: его код и маршрутизация — не то же самое, что Android runtime.
7. Для каждого замечания указать файл, функцию, точное условие, воспроизводимый сценарий и минимальную правку. Не придумывать несуществующие API/функции. Не переписывать проект целиком, не удалять существующие функции и не предлагать неподдерживаемые возможности.
8. Не включать реальные ключи, токены, пароли. Не сливать PR и не выпускать релиз.

## Фактические границы и наблюдения

- Android runtime Groq: `openai/gpt-oss-120b` (текст), `qwen/qwen3.8-27b` (изображения).
- Android runtime OpenRouter: `openrouter/free`.
- Android независимая проверка запускается только при наличии обоих ключей и для длинных/контекстных запросов; она последовательная, после основного ответа.
- Серверный GitHub Actions агент использует отдельный Python-клиент `.github/ashen_agent/openrouter_client.py`; его модели/провайдеры не следует смешивать с Android runtime.
- Последний наблюдавшийся пользователем runtime-тест: Groq HTTP 200, пригодный ответ; OpenRouter HTTP 200, `finish_reason=length`, содержимое обрезано/пусто; independent review не завершилась.
- CI зелёный доказывает компиляцию/тесты/APK build, но не реальную работоспособность внешних API на телефоне.
- Ashi пока не имеет подтверждённой реализации полноценного интернет-поиска и скачивания изображений. Не предлагать считать эти функции доступными.
- Не отправлять API keys в чат. Секреты остаются в Android encrypted preferences / GitHub Actions secrets.

## Что изменено в текущем PR #64

- Исправлена маршрутизация явных запретов на запуск GitHub Actions.
- В Android runtime добавлены ProviderAttemptRecord для primary и independent_review, включая исход, HTTP-код и диагностику.
- Форматтер отчёта различает успешный ответ, HTTP error, transport/parse error, incomplete completion и failed/validated independent review.
- После обрезанного independent review добавлен один повтор с увеличением лимита до 1200 токенов.
- Есть защита от перекрывающихся запросов, cooldown, учёт сообщённых token limits, обработка Retry-After, failover и обработка HTTP 413.
- Серверный агент включает token-aware routing, failover, bounded retry, redaction секретов, ограничение diff review и offline tests.
- Все перечисленные ниже файлы загружены из указанного HEAD. SHA каждого файла указан перед соответствующим блоком.

---


## FILE: `app/src/main/java/com/ashen/ai/MainActivity.kt`

Source blob SHA: `f9e0051067d01b52dae60569edf370004ab62c7b`

```kotlin
package com.ashen.ai

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import android.net.Uri
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.Locale

class MainActivity : Activity() {
    private val prefs by lazy { val mk = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(); EncryptedSharedPreferences.create(this, "ashen_ai_secure", mk, EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV, EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM) }

    // Migrate the former single-key setting by provider prefix.
    private fun resolvedGroqApiKey(): String {
        val explicit = prefs.getString("groq_api_key", "").orEmpty().trim()
        if (explicit.isNotBlank()) return explicit
        val legacy = prefs.getString("api_key", "").orEmpty().trim()
        return if (legacy.startsWith("gsk_")) legacy else ""
    }

    private fun resolvedOpenRouterApiKey(): String {
        val explicit = prefs.getString("openrouter_api_key", "").orEmpty().trim()
        if (explicit.isNotBlank()) return explicit
        val legacy = prefs.getString("api_key", "").orEmpty().trim()
        return if (legacy.startsWith("sk-or-")) legacy else ""
    }

    private fun parseTokenResetAtMillis(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        val now = System.currentTimeMillis()
        val raw = value.trim()
        raw.toLongOrNull()?.let { number ->
            return when {
                number > 1000000000000L -> number
                number > 1000000000L -> number * 1000L
                number >= 0L -> now + number * 1000L
                else -> null
            }
        }
        val duration = Regex("^([0-9]+(?:\\.[0-9]+)?)(ms|s|m|h)$", RegexOption.IGNORE_CASE).matchEntire(raw)
        if (duration != null) {
            val amount = duration.groupValues[1].toDoubleOrNull() ?: return null
            val multiplier = when (duration.groupValues[2].lowercase()) {
                "ms" -> 1.0; "s" -> 1000.0; "m" -> 60000.0; else -> 3600000.0
            }
            return now + (amount * multiplier).toLong().coerceIn(0L, 86400000L)
        }
        return try { java.time.Instant.parse(raw).toEpochMilli() } catch (_: Exception) { null }
    }

    private fun parseRetryAfterMillis(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        value.trim().toLongOrNull()?.let { return it.coerceIn(1L, 3600L) * 1000L }
        return try {
            val parser = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).apply {
                isLenient = false
                timeZone = java.util.TimeZone.getTimeZone("GMT")
            }
            val target = parser.parse(value.trim())?.time ?: return null
            (target - System.currentTimeMillis()).coerceIn(1000L, 3600000L)
        } catch (_: Exception) { null }
    }

    private fun extractFirstJsonObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until text.length) {
            val ch = text[index]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(start, index + 1)
                }
            }
        }
        return null
    }
    private val worker = Executors.newSingleThreadExecutor()
    private val requestInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private lateinit var log: LinearLayout
    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var chatScroll: ScrollView
    private var pending = JSONArray()
    private var visualCapture: Bitmap? = null
    private val progressHandler by lazy { android.os.Handler(mainLooper) }
    private var activityResumed = false
    private var lastAutonomousProgress = ""
    private var lastAutonomousLogPoll = 0L
    private val autonomousPollInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private val seenAutonomousEvents = mutableSetOf<String>()
    private val autonomousPoll = object : Runnable {
        override fun run() {
            if (activityResumed) pollAutonomousProgress()
        }
    }
    private var eventTone: android.media.ToneGenerator? = null
    private val providerRemainingTokens = mutableMapOf<String, Long>()
    private val providerRemainingObservedAt = mutableMapOf<String, Long>()
    private val providerRemainingResetAt = mutableMapOf<String, Long>()
    private val providerCooldownUntil = mutableMapOf<String, Long>()
    // Persistent live activity card in the chat stream.
    private var liveActivityCard: LinearLayout? = null
    private var liveActivityTitle: TextView? = null
    private var liveActivityDetail: TextView? = null
    private var liveActivityLog: LinearLayout? = null
    private var liveActivityIcon: TextView? = null
    private var liveActivityBadge: TextView? = null
    private var liveActivityAnimator: android.animation.ObjectAnimator? = null
    private var lastAutonomousPollError = ""


    // Keep a short, text-only dialogue so Ashi can understand follow-up answers.
    private fun recentConversationMessages(): JSONArray {
        val stored = try { JSONArray(getSharedPreferences("ashen_chat", MODE_PRIVATE).getString("history", "[]")) } catch (_: Exception) { JSONArray() }
        val result = JSONArray()
        val start = maxOf(0, stored.length() - 6)
        for (i in start until stored.length()) {
            val item = stored.optJSONObject(i) ?: continue
            val role = item.optString("role")
            val content = item.optString("content").take(520)
            if ((role == "user" || role == "assistant") && content.isNotBlank()) {
                result.put(JSONObject().put("role", role).put("content", content))
            }
        }
        return result
    }

    private fun saveConversationTurn(user: String, assistant: String) {
        val prefs = getSharedPreferences("ashen_chat", MODE_PRIVATE)
        val stored = try { JSONArray(prefs.getString("history", "[]")) } catch (_: Exception) { JSONArray() }
        stored.put(JSONObject().put("role", "user").put("content", user.take(520)))
        stored.put(JSONObject().put("role", "assistant").put("content", assistant.take(520)))
        while (stored.length() > 8) stored.remove(0)
        prefs.edit().putString("history", stored.toString()).apply()
    }

    private fun clearConversationHistory() {
        getSharedPreferences("ashen_chat", MODE_PRIVATE).edit().remove("history").apply()
    }

    private var scanLabel: TextView? = null
    private var scanPulse: android.animation.ObjectAnimator? = null
    private var visualScanActive = false
    private fun beginScan() {
        visualScanActive = true
        updateLiveActivity("Аша изучает изображение", "Подготавливаю кадр и анализирую видимые детали.")
        appendLiveActivityLog("ИЗОБРАЖЕНИЕ", "Начат визуальный анализ.")
    }
    private fun endScan() {
        if (!visualScanActive) return
        visualScanActive = false
        appendLiveActivityLog("ИЗОБРАЖЕНИЕ", "Этап визуального анализа завершён.")
    }
    private val gold = Color.rgb(221, 185, 112)
    private val bg = Color.rgb(17, 22, 32)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        // Keep the chat composer visible above the software keyboard instead of panning it off-screen.
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        installCrashRecorder()
        buildUi()
        initializeNativeEngine()
        val previousCrash = getSharedPreferences("ashen_diagnostics", MODE_PRIVATE)
            .getString("last_uncaught_crash", null)
        if (!previousCrash.isNullOrBlank()) {
            getSharedPreferences("ashen_diagnostics", MODE_PRIVATE).edit()
                .remove("last_uncaught_crash").apply()
            addMessage("Диагностика аварийного завершения", previousCrash)
        }
        if (!handleVisualCapture()) {
            addMessage("Ashen AI", "Привет! Я Ashen. Помогаю с повседневными задачами и созданием проектов в ASHEN ENGINE.")
        }
    }

    /**
     * Persist the uncaught exception before Android terminates the process.
     * The next launch surfaces the stack trace in the selectable chat log.
     */
    private fun installCrashRecorder() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val trace = java.io.StringWriter().also { writer ->
                    error.printStackTrace(java.io.PrintWriter(writer))
                }.toString()
                val report = "Поток: ${thread.name}\\nТип: ${error.javaClass.name}\\n\\n" +
                    trace.take(6800)
                getSharedPreferences("ashen_diagnostics", MODE_PRIVATE).edit()
                    .putString("last_uncaught_crash", report)
                    .commit()
            } catch (_: Throwable) {
                // Crash reporting must never replace the original exception.
            }
            if (previousHandler != null) {
                previousHandler.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    private fun initializeNativeEngine() {
        try {
            val runtime = JSONObject(NativeEngineBridge.runtimeInfo())
            val vulkanAvailable = runtime.optBoolean("vulkan", false)
            val deviceCount = runtime.optInt("deviceCount", 0)
            status.text = if (vulkanAvailable) {
                "ASHEN ENGINE · Vulkan · ${deviceCount} GPU"
            } else {
                "ASHEN ENGINE · Vulkan unavailable"
            }
        } catch (error: UnsatisfiedLinkError) {
            status.text = "ASHEN ENGINE · native library unavailable"
        } catch (error: Exception) {
            status.text = "ASHEN ENGINE · runtime check failed"
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleVisualCapture()
    }

    private fun handleVisualCapture(): Boolean {
        if (intent?.getBooleanExtra("visual_analysis", false) != true) return false
        val bitmap = AgentAccessibilityService.pendingScreenCapture ?: run {
            addMessage("Ashen AI", "Не удалось получить снимок экрана. Проверь разрешение специальных возможностей и попробуй ещё раз.")
            return true
        }
        AgentAccessibilityService.pendingScreenCapture = null
        visualCapture = bitmap
        input.setText("Изучи содержимое текущего экрана. Опиши видимые элементы, текст, структуру и важные детали. Отделяй то, что действительно видно, от предположений. Не выдумывай сведения, которые нельзя прочитать.")
        addMessage("Ты", "✦ Передал тебе экран. Посмотри на график и разметку.")
        sendRequest()
        return true
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(33, 33, 33))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnApplyWindowInsetsListener { view, insets ->
                val top: Int
                val bottom: Int
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                    val ime = insets.getInsets(android.view.WindowInsets.Type.ime())
                    top = bars.top
                    bottom = maxOf(bars.bottom, ime.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    top = insets.systemWindowInsetTop
                    @Suppress("DEPRECATION")
                    bottom = insets.systemWindowInsetBottom
                }
                view.setPadding(dp(14), dp(8) + top, dp(14), dp(8) + bottom)
                insets
            }
        }

        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(5), dp(2), dp(12))
        }
        val menu = TextView(this).apply {
            text = "☰"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(0xffe6e6e6.toInt())
            background = rounded(0xff303030.toInt(), 14)
            setOnClickListener { showAppMenu(this) }
        }
        header.addView(menu, LinearLayout.LayoutParams(dp(44), dp(44)))
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        brand.addView(TextView(this).apply {
            text = "Ashen"
            textSize = 19f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setTextColor(0xfff2f2f2.toInt())
        })
        brand.addView(TextView(this).apply {
            text = "AI assistant"
            textSize = 11f
            setTextColor(0xff999999.toInt())
        })
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        val newChat = TextView(this).apply {
            text = "＋"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(0xffe6e6e6.toInt())
            background = rounded(0xff303030.toInt(), 14)
            contentDescription = "Новый диалог"
            setOnClickListener {
                clearConversationHistory()
                log.removeAllViews()
                addMessage("Ashen AI", "Новый диалог. Чем могу помочь?")
                status.text = "Готов к работе"
            }
        }
        header.addView(newChat, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(header)

        status = TextView(this).apply {
            text = "Готов к работе"
            textSize = 11f
            setTextColor(0xffaaaaaa.toInt())
            setPadding(dp(3), 0, dp(3), dp(8))
        }
        root.addView(status)

        chatScroll = ScrollView(this).apply {
            clipToPadding = false
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        log = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(12), dp(2), dp(18))
        }
        chatScroll.addView(log, android.widget.FrameLayout.LayoutParams(-1, -2))
        root.addView(chatScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            background = rounded(0xff303030.toInt(), 25)
            setPadding(dp(10), dp(7), dp(7), dp(7))
            elevation = dp(2).toFloat()
        }
        input = EditText(this).apply {
            hint = "Спроси что-нибудь"
            textSize = 15f
            setTextColor(0xfff0f0f0.toInt())
            setHintTextColor(0xff929292.toInt())
            background = null
            minLines = 1
            maxLines = 5
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                    sendRequest()
                    true
                } else false
            }
        }
        composer.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        val send = TextView(this).apply {
            text = "↑"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(0xfff2f2f2.toInt(), 22).also { it.setColor(0xfff2f2f2.toInt()) }
            setTextColor(0xff202020.toInt())
            contentDescription = "Отправить запрос"
            setOnClickListener { sendRequest() }
        }
        composer.addView(send, LinearLayout.LayoutParams(dp(42), dp(42)))
        root.addView(composer, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(6)
        })

        val footer = TextView(this).apply {
            text = "Ashen может ошибаться. Проверяй важные действия."
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(0xff858585.toInt())
            setPadding(0, dp(8), 0, dp(2))
        }
        root.addView(footer)
        setContentView(root)
    }

    private fun showAppMenu(anchor: View) {
        android.widget.PopupMenu(this, anchor).apply {
            menu.add("ASHEN ENGINE Studio").setOnMenuItemClickListener {
                startActivity(Intent(this@MainActivity, EngineStudioActivity::class.java)); true
            }
            menu.add("Память и обучение").setOnMenuItemClickListener { showAgentMemory(); true }
            menu.add("Настройки").setOnMenuItemClickListener { showSettings(); true }
            menu.add("Управление экраном").setOnMenuItemClickListener { showAccessibilityHelp(); true }
            menu.add("Статус подключения").setOnMenuItemClickListener {
                val groqSaved = (resolvedGroqApiKey()).isNotBlank()
                val openRouterSaved = (resolvedOpenRouterApiKey()).isNotBlank()
                android.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle("Состояние Ashen")
                    .setMessage(status.text.toString() + "\n\nGroq: " +
                        (if (groqSaved) "ключ сохранён" else "ключ не добавлен") + "\nOpenRouter: " +
                        (if (openRouterSaved) "ключ сохранён" else "ключ не добавлен") +
                        "\nУправление экраном: " + (if (AgentAccessibilityService.instance != null) "включено" else "не подключено"))
                    .setPositiveButton("ОК", null).show()
                true
            }
            show()
        }
    }

    private fun showAccessibilityHelp() {
        android.app.AlertDialog.Builder(this)
            .setTitle("Разрешение на управление экраном")
            .setMessage(
                "1. Нажми «Открыть настройки специальных возможностей».\n\n" +
                "2. Найди в списке «Ashen AI» (иногда раздел называется «Установленные приложения»).\n\n" +
                "3. Открой Ashen AI и включи переключатель «Использовать службу». Подтверди системное предупреждение Android.\n\n" +
                "4. Вернись в Ashen AI. После твоего подтверждения приложение сможет выполнять поддерживаемые действия: нажимать элементы по тексту, прокручивать экран, открывать приложения и использовать Назад/Домой.\n\n" +
                "Включай разрешение только если доверяешь приложению. Отключить его можно в том же меню."
            )
            .setPositiveButton("Открыть настройки") { _, _ ->
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNegativeButton("Позже", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        resumeAutonomousTracking()
        if (AgentAccessibilityService.instance != null) {
            status.text = "Управление экраном подключено"
        }
        val scenePrefs = getSharedPreferences("ashen_engine_scene", MODE_PRIVATE)
        val applyReport = scenePrefs.getString("last_apply_report", null)
        if (applyReport != null) {
            scenePrefs.edit().remove("last_apply_report").remove("last_apply_at").apply()
            addMessage("Ashen AI", applyReport)
        }
        val pendingReview = scenePrefs.getBoolean("pending_visual_review", false)
        val viewportEncoded = scenePrefs.getString("last_viewport_review_image", null)
        if (pendingReview && !viewportEncoded.isNullOrBlank()) {
            val referenceEncoded = scenePrefs.getString("visual_review_reference", null)
            val reviewDescription = scenePrefs.getString("scene_original_description", null)
                ?.takeIf { it.isNotBlank() } ?: scenePrefs.getString("visual_review_prompt", "Созданная сцена")
            scenePrefs.edit()
                .remove("pending_visual_review")
                .remove("last_viewport_review_image")
                .remove("visual_review_reference")
                .remove("visual_review_prompt")
                .apply()
            try {
                val viewportBytes = Base64.decode(viewportEncoded, Base64.DEFAULT)
                val viewport = BitmapFactory.decodeByteArray(viewportBytes, 0, viewportBytes.size)
                    ?: throw IllegalStateException("Не удалось прочитать кадр viewport")
                val reference = referenceEncoded?.let { encoded ->
                    val bytes = Base64.decode(encoded, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
                val composite = buildVisualReviewImage(reference, viewport)
                if (reference != null) reference.recycle()
                if (composite !== viewport) viewport.recycle()
                visualCapture = composite
                val referenceNote = if (reference != null) {
                    "Фото-референс приложен слева, реальный кадр viewport — справа. Сравни их."
                } else {
                    "Фото-референс получить не удалось. Оцени только кадр viewport относительно описания и явно укажи, что сравнение с фото не выполнялось."
                }
                input.setText(
                    "Проведи визуальную проверку сцены ASHEN ENGINE по реальному кадру. $referenceNote " +
                    "Исходное описание: $reviewDescription. " +
                    "В отчёте перечисли, что совпадает, что не совпадает и что нельзя достоверно оценить. " +
                    "Не утверждай, что исправил сцену: предложи конкретную правку, если она нужна."
                )
                sendRequest()
            } catch (error: Throwable) {
                addMessage("Ashen AI", "Не удалось выполнить автоматическую визуальную проверку: ${error.message ?: "ошибка чтения кадра"}.")
            }
        } else if (pendingReview) {
            val reviewError = scenePrefs.getString("last_viewport_review_error", null)
            if (reviewError != null) {
                scenePrefs.edit().remove("pending_visual_review").remove("last_viewport_review_error")
                    .remove("visual_review_reference").remove("visual_review_prompt").apply()
                addMessage("Ashen AI", "Сборка применена, но визуальная проверка не выполнена: $reviewError")
            }
        }
    }

    /** Places the reference and the real viewport side by side for one vision request. */
    override fun onPause() {
        activityResumed = false
        progressHandler.removeCallbacks(autonomousPoll)
        super.onPause()
    }

    override fun onDestroy() {
        progressHandler.removeCallbacks(autonomousPoll)
        eventTone?.release()
        eventTone = null
        worker.shutdown()
        super.onDestroy()
    }

    private fun buildVisualReviewImage(reference: Bitmap?, viewport: Bitmap): Bitmap {
        if (reference == null) return viewport
        fun fit(source: Bitmap, maxWidth: Int, maxHeight: Int): Bitmap {
            val scale = minOf(maxWidth.toFloat() / source.width, maxHeight.toFloat() / source.height, 1f)
            return if (scale < 1f) Bitmap.createScaledBitmap(
                source, (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1), true
            ) else source
        }
        val left = fit(reference, 560, 760)
        val right = fit(viewport, 560, 760)
        val header = 42
        val result = Bitmap.createBitmap(left.width + right.width, maxOf(left.height, right.height) + header, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(result)
        canvas.drawColor(Color.rgb(24, 28, 34))
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 22f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        canvas.drawText("REFERENCE", 12f, 29f, paint)
        canvas.drawText("ASHEN VIEWPORT", left.width + 12f, 29f, paint)
        canvas.drawBitmap(left, 0f, header.toFloat(), null)
        canvas.drawBitmap(right, left.width.toFloat(), header.toFloat(), null)
        if (left !== reference) left.recycle()
        if (right !== viewport) right.recycle()
        return result
    }

    private fun cleanAssistantField(value: String): String {
        val cleaned = value.trim()
        return if (cleaned.isEmpty() || cleaned == "[]" || cleaned == "{}" || cleaned.equals("null", ignoreCase = true)) "" else cleaned
    }

    private fun styledAshenText(source: String): CharSequence {
        val text = android.text.SpannableStringBuilder(source)
        val patterns = listOf(
            Regex("""\*\*(.+?)\*\*""") to android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
            Regex("""(?<!\*)\*([^*]+?)\*(?!\*)""") to android.text.style.StyleSpan(android.graphics.Typeface.ITALIC)
        )
        for ((pattern, span) in patterns) {
            for (m in pattern.findAll(text.toString()).toList().asReversed()) {
                val start = m.range.first
                val end = m.range.last + 1
                val inner = m.groupValues[1]
                text.replace(start, end, inner)
                text.setSpan(span, start, start + inner.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val code = Regex("`([^`]+)`")
        for (m in code.findAll(text.toString()).toList().asReversed()) {
            val start = m.range.first
            val end = m.range.last + 1
            val inner = m.groupValues[1]
            text.replace(start, end, inner)
            text.setSpan(android.text.style.TypefaceSpan("monospace"), start, start + inner.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(android.text.style.BackgroundColorSpan(0xff303b4b.toInt()), start, start + inner.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(android.text.style.ForegroundColorSpan(0xff9eddf0.toInt()), start, start + inner.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val headings = Regex("(?m)^#{1,3}\\s+(.+)$")
        for (m in headings.findAll(text.toString()).toList().asReversed()) {
            val start = m.range.first
            val end = m.range.last + 1
            val inner = m.groupValues[1]
            text.replace(start, end, inner)
            text.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, start + inner.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(android.text.style.RelativeSizeSpan(1.08f), start, start + inner.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(android.text.style.ForegroundColorSpan(0xff8bdcf0.toInt()), start, start + inner.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val hi = Regex("""==(.+?)==""")
        for (m in hi.findAll(text.toString()).toList().asReversed()) {
            val start = m.range.first
            val end = m.range.last + 1
            val inner = m.groupValues[1]
            text.replace(start, end, inner)
            text.setSpan(android.text.style.BackgroundColorSpan(Color.WHITE), start, start + inner.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(android.text.style.ForegroundColorSpan(Color.BLACK), start, start + inner.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, start + inner.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return text
    }

    private fun addAshenMessage(summary: String, details: String, important: String = "", watch: String = "", screenshot: Bitmap? = null) {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
            setPadding(0, dp(5), 0, dp(9))
        }
        val avatar = TextView(this).apply {
            text = "✦"
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(0xff444444.toInt(), 18)
        }
        line.addView(avatar, LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(10); topMargin = dp(2) })
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(0xff202630.toInt(), 18)
        }
        bubble.addView(TextView(this).apply {
            text = if (screenshot != null) "ASHEN  /  VISUAL ANALYSIS" else "ASHEN  /  ОТЧЁТ"
            textSize = 10f
            letterSpacing = 0.12f
            typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
            setTextColor(gold)
            setPadding(0, 0, 0, dp(9))
        })
        if (screenshot != null) {
            bubble.addView(TextView(this).apply {
                text = "ИЗОБРАЖЕНИЕ, КОТОРОЕ Я ИЗУЧИЛ"
                textSize = 9f
                letterSpacing = 0.1f
                setTextColor(0xffaeb7c5.toInt())
                setPadding(0, 0, 0, dp(5))
            })
            val preview = android.widget.ImageView(this).apply {
                setImageBitmap(screenshot)
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(0xff11151c.toInt())
                adjustViewBounds = true
                maxHeight = dp(190)
            }
            bubble.addView(preview, LinearLayout.LayoutParams(-1, dp(160)).apply { bottomMargin = dp(10) })
        }
        bubble.addView(TextView(this).apply {
            text = styledAshenText(summary)
            textSize = 15f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
            setTextColor(0xfff0f0f0.toInt())
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextIsSelectable(true)
        })
        if (important.isNotBlank() || watch.isNotBlank()) {
            val cards = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, 0)
            }
            fun infoCard(label: String, value: String, fill: Int, accent: Int): LinearLayout {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(9), dp(10), dp(10))
                    background = rounded(fill, 12)
                }
                card.addView(TextView(this).apply {
                    text = label
                    textSize = 9f
                    letterSpacing = 0.08f
                    typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
                    setTextColor(accent)
                })
                card.addView(TextView(this).apply {
                    text = styledAshenText(value)
                    textSize = 12f
                    setTextColor(0xfff1f2f4.toInt())
                    setPadding(0, dp(5), 0, 0)
                    setLineSpacing(dp(2).toFloat(), 1f)
                })
                return card
            }
            if (important.isNotBlank()) cards.addView(infoCard("ВАЖНО", important, 0xff382d22.toInt(), 0xffe6bd77.toInt()), LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dp(5) })
            if (watch.isNotBlank()) cards.addView(infoCard("НА ЧТО СМОТРЕТЬ", watch, 0xff263541.toInt(), 0xff8bc4d8.toInt()), LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(5) })
            bubble.addView(cards)
        }
        if (details.isNotBlank()) {
            val expanded = TextView(this).apply {
                text = styledAshenText(details)
                textSize = 13f
                setTextColor(0xffc7cbd3.toInt())
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(0, dp(10), 0, dp(4))
                visibility = View.GONE
                setTextIsSelectable(true)
            }
            val toggle = TextView(this).apply {
                text = "ПОСМОТРЕТЬ РАСШИРЕННО  +"
                textSize = 11f
                letterSpacing = 0.06f
                typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
                setTextColor(gold)
                setPadding(0, dp(12), 0, dp(2))
                setOnClickListener {
                    val open = expanded.visibility != View.VISIBLE
                    expanded.visibility = if (open) View.VISIBLE else View.GONE
                    text = if (open) "СВЕРНУТЬ  −" else "ПОСМОТРЕТЬ РАСШИРЕННО  +"
                }
            }
            bubble.addView(toggle)
            bubble.addView(expanded)
        }
        val maxWidth = (resources.displayMetrics.widthPixels * 0.88f).toInt()
        line.addView(bubble, LinearLayout.LayoutParams(maxWidth, -2))
        log.addView(line, LinearLayout.LayoutParams(-1, -2))
        line.alpha = 0f
        line.translationY = dp(12).toFloat()
        line.scaleX = 0.985f
        line.scaleY = 0.985f
        line.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).setDuration(280).start()
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun addMessage(who: String, message: String) {
        val isUser = who == "Ты"
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (isUser) Gravity.END else Gravity.START
            setPadding(0, dp(5), 0, dp(9))
        }
        if (!isUser) {
            val avatar = TextView(this).apply {
                text = "✦"
                textSize = 17f
                gravity = Gravity.CENTER
                setTextColor(0xff8bdcf0.toInt())
                background = rounded(0xff263c58.toInt(), 18)
            }
            line.addView(avatar, LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                rightMargin = dp(10)
                topMargin = dp(2)
            })
        }
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(11))
            background = rounded(if (isUser) 0xff34313f.toInt() else 0xff1d2837.toInt(), 20)
        }
        if (!isUser) {
            bubble.addView(TextView(this).apply {
                text = "Ashen"
                textSize = 12f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(0xffd4d4d4.toInt())
                setPadding(0, 0, 0, dp(4))
            })
        }
        val body = TextView(this).apply {
            text = styledAshenText(message)
            textSize = 15f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
            setTextColor(0xffeeeeee.toInt())
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextIsSelectable(true)
        }
        bubble.addView(body)
        val maxWidth = (resources.displayMetrics.widthPixels * if (isUser) 0.82f else 0.88f).toInt()
        line.addView(bubble, LinearLayout.LayoutParams(maxWidth, -2))
        log.addView(line, LinearLayout.LayoutParams(-1, -2))
        line.alpha = 0f
        line.translationY = dp(12).toFloat()
        line.scaleX = 0.985f
        line.scaleY = 0.985f
        line.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).setDuration(280).start()
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    /**
     * Inserts a distinctive indigo/cyan activity card into the same chat stream.
     * It remains visible when the final answer is appended and receives live log lines.
     */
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
        while (container.childCount > 24) container.removeViewAt(0)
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
        // Preserve scene detail for ordinary scene work, but reserve real space for
        // web research and image references when the request explicitly needs them.
        val hasExternalResearch = web.isNotBlank() || references.isNotBlank()
        appendSection(prompt, 1000)
        appendSection(scene, if (hasExternalResearch) 2500 else 5500)
        appendSection(memory, 150)
        appendSection(web, if (hasExternalResearch) 2000 else 0)
        appendSection(references, if (hasExternalResearch) 1200 else 0)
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

    private fun sendRequest() {
        val prompt = input.text.toString().trim()
        if (prompt.isEmpty()) return
        if (requestInFlight.get()) {
            appendLiveActivityLog("СИСТЕМА", "Предыдущий запрос ещё выполняется. Дождись его завершения.")
            return
        }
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
            if (!requestInFlight.compareAndSet(false, true)) return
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
                    } finally {
                        requestInFlight.set(false)
                    }
                }
            } catch (error: Exception) {
                requestInFlight.set(false)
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

        val groqKey = resolvedGroqApiKey()
        val openRouterKey = resolvedOpenRouterApiKey()
        if (groqKey.isBlank() && openRouterKey.isBlank()) {
            AgentAccessibilityService.instance?.onCaptureConsumed()
            addMessage("Ashen AI", "Добавь хотя бы один API-ключ — Groq или OpenRouter — в «Настройки».")
            return
        }
        if (!requestInFlight.compareAndSet(false, true)) return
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
                val providerAttempts = mutableListOf<ProviderAttemptRecord>()
                fun executeProviderRequest(requestBody: JSONObject, allowReducedPayloadRetry: Boolean = false, excludedProvider: String? = null, allowTransientRetry: Boolean = true, purpose: String = "primary"): Triple<Int, String, String> {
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
                        val resetAt = providerRemainingResetAt[provider.first]
                        val remaining = if (now - observedAt <= 60000L && (resetAt == null || now < resetAt))
                            providerRemainingTokens[provider.first] else null
                        cooldown <= now && (remaining == null || remaining >= requestedTokens)
                    }.sortedWith(compareByDescending<Triple<String, String, String>> {
                        val observedAt = providerRemainingObservedAt[it.first] ?: 0L
                        val resetAt = providerRemainingResetAt[it.first]
                        if (now - observedAt <= 60000L && (resetAt == null || now < resetAt))
                            providerRemainingTokens[it.first] ?: -1L else -1L
                    })
                    val failures = mutableListOf<String>()
                    if (eligible.isEmpty()) {
                        val unavailable = if (providers.size == 1) "Настроенный провайдер ${providers.first().first}" else "Оба настроенных провайдера"
                        throw Exception("$unavailable временно недоступны по полученным лимитам или cooldown. Оценка запроса: около $requestedTokens токенов. Запрос не отправлялся.")
                    }
                    for ((providerIndex, provider) in eligible.withIndex()) {
                        val (providerName, endpoint, credentialAndModel) = provider
                        if (providerIndex > 0) {
                            runOnUiThread { appendLiveActivityLog("ПЕРЕКЛЮЧЕНИЕ", "Предыдущая попытка не удалась. Перехожу на независимого провайдера $providerName.") }
                        }
                        val separator = credentialAndModel.indexOf('|')
                        val apiKey = credentialAndModel.substring(0, separator)
                        val modelId = credentialAndModel.substring(separator + 1)
                        providerAttempts.add(ProviderAttemptRecord(providerName, modelId, purpose, "started"))
                        runOnUiThread { appendLiveActivityLog("ПРОВАЙДЕР", "Запрос отправляется: $providerName · $modelId") }
                        var requestConnection: HttpURLConnection? = null
                        try {
                            val providerBody = JSONObject(requestBody.toString()).put("model", modelId)
                            if (providerName == "Groq") {
                                val tokenBudget = providerBody.optInt("max_tokens", 0)
                                providerBody.remove("max_tokens")
                                if (tokenBudget > 0) providerBody.put("max_completion_tokens", tokenBudget)
                            } else if (providerBody.has("response_format")) {
                                val routing = providerBody.optJSONObject("provider") ?: JSONObject()
                                routing.put("require_parameters", true)
                                providerBody.put("provider", routing)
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
                                val resetHeader = requestConnection.getHeaderField("x-ratelimit-reset-tokens")
                                    ?: requestConnection.getHeaderField("X-RateLimit-Reset-Tokens")
                                providerRemainingResetAt[providerName] = parseTokenResetAtMillis(resetHeader) ?: (System.currentTimeMillis() + 60000L)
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
                                        val part = content.optJSONObject(index) ?: return@mapNotNull null
                                        if (part.optString("type") !in setOf("text", "output_text")) return@mapNotNull null
                                        part.optString("text").takeIf { it.isNotBlank() }
                                    }.joinToString("\n")
                                    else -> ""
                                }.trim()
                                val contentIsPresent = contentText.isNotBlank()
                                val finishReason = choice?.optString("finish_reason").orEmpty()
                                val jsonContent = extractFirstJsonObject(contentText).orEmpty()
                                val contentIsValidJson = try { jsonContent.isNotBlank() && JSONObject(jsonContent).length() >= 0 } catch (_: Exception) { false }
                                if (completion == null || choice == null || !contentIsPresent ||
                                    !contentIsValidJson || finishReason == "length") {
                                    val diagnostic = "Непригодный ответ: finish_reason=${finishReason.ifBlank { "missing" }}, content_present=$contentIsPresent, valid_json=$contentIsValidJson"
                                    failures.add("$providerName returned unusable completion ($diagnostic)")
                                    val outcome = if (finishReason == "length" || !contentIsPresent) "incomplete_completion" else "invalid_completion"
                                    providerAttempts.add(ProviderAttemptRecord(providerName, modelId, purpose, outcome, responseCode, diagnostic))
                                    runOnUiThread { appendLiveActivityLog("ОТВЕТ ПРОВАЙДЕРА", "$providerName · HTTP $responseCode · $diagnostic", true) }
                                    continue
                                }
                                providerAttempts.add(ProviderAttemptRecord(providerName, modelId, purpose, "success", responseCode))
                                runOnUiThread { appendLiveActivityLog("ПРОВАЙДЕР", "$providerName вернул корректный ответ · HTTP $responseCode") }
                                return Triple(responseCode, responseBody, providerName)
                            }
                            val retryAfter = parseRetryAfterMillis(requestConnection.getHeaderField("Retry-After"))
                            if (responseCode == 429) {
                                providerCooldownUntil[providerName] = System.currentTimeMillis() + (retryAfter ?: 30000L)
                            } else if (responseCode in listOf(502, 503, 504)) {
                                providerCooldownUntil[providerName] = System.currentTimeMillis() + maxOf(2000L, retryAfter ?: 0L)
                            } else if (responseCode in listOf(401, 403, 404)) {
                                providerCooldownUntil[providerName] = System.currentTimeMillis() + 600000L
                            }
                            val shouldRetry = requestConnection.getHeaderField("X-Should-Retry")
                            failures.add("$providerName HTTP $responseCode: ${responseBody.take(220)}")
                            providerAttempts.add(ProviderAttemptRecord(providerName, modelId, purpose, "http_error", responseCode, responseBody.take(180)))
                            runOnUiThread {
                                val hint = when (responseCode) {
                                    401, 403 -> "Проверь API-ключ и права доступа."
                                    404 -> "Проверь идентификатор модели: $modelId."
                                    else -> responseBody.take(150)
                                }
                                appendLiveActivityLog("ПРОВАЙДЕР", "$providerName · HTTP $responseCode · $hint", true)
                            }
                            if (responseCode == 413 && allowReducedPayloadRetry) {
                                return Triple(responseCode, responseBody, providerName)
                            }
                            if (responseCode == 413 || (responseCode == 400 && shouldRetry.equals("false", true))) {
                                throw Exception("$providerName отклонил запрос как слишком большой или неповторяемый (X-Should-Retry=$shouldRetry). Не отправляю тот же payload второму провайдеру; требуется уменьшить запрос.")
                            }
                        } catch (e: Exception) {
                            if (e.message?.contains("Не отправляю тот же payload") == true) throw e
                            val diagnostic = "${e.javaClass.simpleName}: ${e.message ?: "без подробностей"}".take(180)
                            failures.add("$providerName: $diagnostic")
                            providerAttempts.add(ProviderAttemptRecord(providerName, modelId, purpose, "transport_or_parse_error", null, diagnostic))
                            runOnUiThread { appendLiveActivityLog("ОШИБКА ПРОВАЙДЕРА", "$providerName · $diagnostic", true) }
                        } finally {
                            requestConnection?.disconnect()
                        }
                    }
                    if (eligible.size == 1 && allowTransientRetry &&
                        failures.any { it.contains("HTTP 502") || it.contains("HTTP 503") || it.contains("HTTP 504") }) {
                        val retryDelay = ((providerCooldownUntil[eligible.first().first] ?: 0L) - System.currentTimeMillis()).coerceAtLeast(0L)
                        if (retryDelay <= 30000L) {
                            runOnUiThread { appendLiveActivityLog("ПОВТОР", "Единственный провайдер вернул временную ошибку. Повторяю один раз после паузы.", true) }
                            Thread.sleep(maxOf(2100L, retryDelay + 100L))
                            return executeProviderRequest(requestBody, allowReducedPayloadRetry, excludedProvider, false)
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
                    appendLiveActivityLog("КОНТЕКСТ", if (webContext.isNotBlank()) "Источники вернули ${webContext.length} символов; объём передачи модели будет показан после сборки запроса." else if (wantsWebResearch) "Источники не вернули дополнительный контекст." else "Сбор контекста завершён.")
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
                if (!isViewportReview && (webContext.isNotBlank() || referenceContext.isNotBlank())) {
                    runOnUiThread { appendLiveActivityLog("КОНТЕКСТ", "В модель подготовлено ${userContent.length} символов общего текста запроса и контекста.") }
                }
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
                if (code == 413 && imageForModel != null) {
                    // imageForModel may already have been recycled after payload encoding.
                    // Reconstruct from the retained encoded source before reducing it.
                    val originalImage = reviewImageBase64?.let { encoded ->
                        val bytes = Base64.decode(encoded, Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    } ?: throw Exception("IMAGE_RETRY_SOURCE_UNAVAILABLE")
                    val factor = 512f / maxOf(originalImage.width, originalImage.height).toFloat()
                    val retryBitmap = Bitmap.createScaledBitmap(originalImage,
                        (originalImage.width * factor).toInt().coerceAtLeast(1),
                        (originalImage.height * factor).toInt().coerceAtLeast(1), true)
                    originalImage.recycle()
                    val retryBytes = ByteArrayOutputStream()
                    retryBitmap.compress(Bitmap.CompressFormat.JPEG, 38, retryBytes)
                    val retryEncoded = Base64.encodeToString(retryBytes.toByteArray(), Base64.NO_WRAP)
                    retryBitmap.recycle()
                    val retryMessage = JSONObject().put("role", "user").put("content", JSONArray()
                        .put(JSONObject().put("type", "text").put("text", userContent.take(1800) +
                            "\\n\\nПовторная облегчённая проверка изображения. Если лимит снова превышен, не делай выводов."))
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
                    if (code == 413 && imageForModel != null) throw Exception("IMAGE_REQUEST_LIMIT")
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
                        val part = contentValue.optJSONObject(i) ?: return@mapNotNull null
                        if (part.optString("type") !in setOf("text", "output_text")) return@mapNotNull null
                        part.optString("text").takeIf { it.isNotBlank() }
                    }.joinToString("\n")
                    else -> ""
                }.trim()
                if (responseText.isBlank()) {
                    val finishReason = firstChoice.optString("finish_reason", "не указан")
                    throw Exception(if (finishReason == "length") "Провайдер исчерпал лимит генерации до завершения ответа (finish_reason=length). Запрос автоматически проверен на втором провайдере, если он доступен." else "Провайдер вернул пустой текст ответа (finish_reason=$finishReason). Повтори запрос или попробуй позже.")
                }
                val jsonText = extractFirstJsonObject(responseText).orEmpty()
                val parsed = try {
                    if (jsonText.isBlank()) throw org.json.JSONException("No complete JSON object found")
                    JSONObject(jsonText)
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
                        var reviewResult: Triple<Int, String, String>
                        try {
                            reviewResult = executeProviderRequest(
                                reviewBody, excludedProvider = activeProvider, purpose = "independent_review"
                            )
                        } catch (firstReviewError: Exception) {
                            if (!firstReviewError.message.orEmpty().contains("finish_reason=length")) throw firstReviewError
                            runOnUiThread { appendLiveActivityLog("НЕЗАВИСИМАЯ ПРОВЕРКА", "Ответ обрезан лимитом генерации. Повторяю один раз с увеличенным лимитом 1200 токенов.", true) }
                            val expandedReviewBody = JSONObject(reviewBody.toString()).put("max_tokens", 1200)
                            reviewResult = executeProviderRequest(
                                expandedReviewBody, excludedProvider = activeProvider,
                                allowTransientRetry = false, purpose = "independent_review"
                            )
                        }
                        if (reviewResult.first in 200..299) {
                            val reviewRoot = JSONObject(reviewResult.second)
                            val reviewMessage = reviewRoot.optJSONArray("choices")
                                ?.optJSONObject(0)?.optJSONObject("message")
                            val reviewValue = reviewMessage?.opt("content")
                            val reviewContent = when (reviewValue) {
                                is String -> reviewValue
                                is JSONArray -> (0 until reviewValue.length()).mapNotNull { i ->
                                    val part = reviewValue.optJSONObject(i) ?: return@mapNotNull null
                                    if (part.optString("type") !in setOf("text", "output_text")) return@mapNotNull null
                                    part.optString("text").takeIf { it.isNotBlank() }
                                }.joinToString("\n")
                                else -> ""
                            }
                            val reviewJsonText = extractFirstJsonObject(reviewContent)
                                ?: throw org.json.JSONException("No complete review JSON object")
                            val reviewJson = JSONObject(reviewJsonText)
                            val issues = reviewJson.optJSONArray("issues") ?: JSONArray()
                            val findings = (0 until issues.length()).mapNotNull { i ->
                                issues.optString(i).takeIf { it.isNotBlank() }
                            }
                            providerAttempts.add(ProviderAttemptRecord(reviewResult.third, "openrouter/free", "independent_review", "review_validated", reviewResult.first))
                            independentReviewDetails = if (findings.isNotEmpty()) {
                                "Независимая проверка вторым провайдером обнаружила замечания: " +
                                    findings.take(3).joinToString("; ")
                            } else {
                                "Независимая проверка вторым провайдером выполнена: существенных замечаний не найдено."
                            }
                        }
                    } catch (reviewError: Exception) {
                        // A failed optional review must not discard the primary valid answer.
                        val reason = "${reviewError.javaClass.simpleName}: ${reviewError.message ?: "без подробностей"}".take(220)
                        providerAttempts.add(ProviderAttemptRecord(if (activeProvider == "Groq") "OpenRouter" else "Groq", "independent-review", "independent_review", "review_failed", null, reason))
                        runOnUiThread { appendLiveActivityLog("НЕЗАВИСИМАЯ ПРОВЕРКА", "Не выполнена: $reason", true) }
                        independentReviewDetails = "Независимая проверка вторым провайдером НЕ выполнена: $reason. Основной ответ сохранён."
                    }
                }
                try { agentMemory.ingestCandidates(parsed.optJSONArray("memory_candidates"), webContext) } catch (_: Exception) { /* Memory failures must not block the assistant response. */ }
                val isProviderDiagnostics = Regex("(?iu)(самодиагностик|провайдер|доступност.{0,30}(groq|openrouter)|(groq|openrouter).{0,30}доступност)").containsMatchIn(prompt)
                var reply = cleanAssistantField(parsed.optString("reply", "Готово.")).ifBlank { "Готово." }
                val baseDetails = cleanAssistantField(parsed.optString("details", ""))
                var details = listOf(baseDetails, independentReviewDetails).filter { it.isNotBlank() }.joinToString("\n")
                if (isProviderDiagnostics) {
                    reply = "Проверка провайдеров завершена по фактическим сетевым результатам."
                    details = ProviderDiagnosticsFormatter.format(providerAttempts)
                    runOnUiThread { appendLiveActivityLog("ИТОГ ДИАГНОСТИКИ", "Отчёт сформирован по журналу реальных попыток, без выводов модели.") }
                }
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
                val reason = if (e.message == "IMAGE_REQUEST_LIMIT") "изображение слишком велико даже после уменьшения размера; попробуй отправить кадр меньшего размера"
                    else (e.message ?: e.cause?.message ?: "Нет подробностей от Android").replace(Regex("[\\r\\n]+"), " ").take(700)
                runOnUiThread {
                    AgentAccessibilityService.instance?.onCaptureConsumed()
                    endScan()
                    finishLiveActivity(false, "Ответ не получен. Подробность ошибки приведена ниже.")
                    appendLiveActivityLog("ОШИБКА", "${e.javaClass.simpleName}: $reason", true)
                    status.text = "Ошибка запроса к ИИ"
                    addMessage("Ashen AI", "Не удалось получить ответ (${e.javaClass.simpleName}). Причина: $reason")
                }
            } finally {
                requestInFlight.set(false)
            }
        }
    }

    private fun dispatchCodeAgent(task: String) {
        val token = prefs.getString("github_token", "") ?: ""
        if (token.isBlank()) {
            runOnUiThread {
                addMessage("Ashen AI", "Для запуска агента кода добавь GitHub fine-grained token в Настройки. Нужен доступ только к этому репозиторию с разрешением Actions: Read and write.")
                status.text = "GitHub не подключён"
            }
            return
        }
        var connection: HttpURLConnection? = null
        try {
            connection = (URL("https://api.github.com/repos/Miclassic/AshenReach3D/actions/workflows/ashen-autofix.yml/dispatches").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("Authorization", "Bearer " + token)
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("Content-Type", "application/json")
            }
            val payload = JSONObject()
                .put("ref", "ashen-engine-foundation")
                .put("inputs", JSONObject().put("task", task.take(4000)).put("max_rounds", "3"))
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val detail = try {
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                stream?.bufferedReader()?.use { it.readText().take(1200) } ?: ""
            } catch (_: Exception) { "" }
            runOnUiThread {
                if (code == 204) {
                    addMessage("Ashen AI", "Задача принята GitHub Actions. Агент проанализирует код, выполнит проверки и при успешном результате создаст Draft PR. Он ничего не объединяет и не публикует автоматически.")
                    status.text = "Агент кода запущен"
                } else {
                    addMessage("Ashen AI", "GitHub не принял задачу (HTTP $code). Проверь токен и разрешение Actions: Read and write. " + detail.take(500))
                    status.text = "Ошибка запуска GitHub-агента"
                }
            }
        } catch (e: Exception) {
            runOnUiThread {
                addMessage("Ashen AI", "Не удалось связаться с GitHub: " + e.javaClass.simpleName)
                status.text = "Ошибка подключения к GitHub"
            }
        } finally {
            connection?.disconnect()
        }
    }

    private fun dispatchAutonomousAgent(goal: String, maxTasks: Int) {
        val dispatchStartedAt = System.currentTimeMillis()
        var connection: HttpURLConnection? = null
        try {
            // Access encrypted preferences inside the guarded block: keystore or
            // preference failures must be reported, never escape the worker thread.
            val token = prefs.getString("github_token", "") ?: ""
            if (token.isBlank()) {
                runOnUiThread {
                    finishLiveActivity(false, "GitHub не подключён. Добавь токен с разрешениями Actions и Contents.")
                    appendLiveActivityLog("НАСТРОЙКИ", "Отсутствует GitHub fine-grained token.", true)
                    addMessage("Ashen AI", "Для автономного режима добавь GitHub fine-grained token в Настройки. Нужны Actions: Read and write и Contents: Read and write только для Miclassic/AshenReach3D.")
                    status.text = "GitHub не подключён"
                }
                return
            }
            connection = (URL("https://api.github.com/repos/Miclassic/AshenReach3D/actions/workflows/ashen-agent-dispatch.yml/dispatches").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("Authorization", "Bearer " + token)
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("Content-Type", "application/json")
            }
            val payload = JSONObject()
                .put("ref", "main")
                .put("inputs", JSONObject()
                    .put("goal", goal.take(2500))
                    .put("target_branch", "ashen/reference-ingestion-and-model-quality")
                    .put("max_tasks", maxTasks.toString()))
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            var code = connection.responseCode
            var detail = try {
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                stream?.bufferedReader()?.use { it.readText().take(1000) } ?: ""
            } catch (_: Exception) { "" }
            var usedRepositoryDispatch = false
            if (code == 422) {
                // GitHub may keep the workflow_dispatch registration out of sync
                // with the default-branch YAML. Fall back to the repository event
                // handled by the same bridge workflow.
                connection.disconnect()
                connection = (URL("https://api.github.com/repos/Miclassic/AshenReach3D/dispatches").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 20000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer " + token)
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                    setRequestProperty("Content-Type", "application/json")
                }
                val fallbackPayload = JSONObject()
                    .put("event_type", "ashen-autonomous")
                    .put("client_payload", JSONObject()
                        .put("goal", goal.take(2500))
                        .put("target_branch", "ashen/reference-ingestion-and-model-quality")
                        .put("max_tasks", maxTasks.toString()))
                connection.outputStream.use { it.write(fallbackPayload.toString().toByteArray(Charsets.UTF_8)) }
                code = connection.responseCode
                detail = try {
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    stream?.bufferedReader()?.use { it.readText().take(1000) } ?: ""
                } catch (_: Exception) { "" }
                usedRepositoryDispatch = code in 200..299
            }
            runOnUiThread {
                when (code) {
                    200, 204 -> {
                        prefs.edit().putLong("autonomous_dispatch_since", dispatchStartedAt)
                            .putLong("autonomous_run_id", -1L).apply()
                        addMessage("Ashen AI", if (usedRepositoryDispatch) "Основной запуск workflow_dispatch получил HTTP 422, поэтому автономная сессия принята через резервный repository_dispatch. Координатор выберет до $maxTasks задач; результат появится только в Draft PR, без автоматического слияния и релиза." else "Автономная сессия принята GitHub Actions. Координатор выберет до $maxTasks задач; после реализации запустятся сборка, unit-тесты и независимая проверка. Принятые изменения попадут только в Draft PR — автоматического слияния и релиза нет. Здесь появятся этапы GitHub Actions по мере их выполнения.")
                        playEventSound("start")
                        updateLiveActivity("Агент запущен", "GitHub Actions выполняет задачи. События и ошибки появятся ниже без перезапуска чата.")
                        appendLiveActivityLog("GITHUB ACTIONS", "Автономный запуск принят.")
                        status.text = "Автономная сессия запущена · отслеживаю ход"
                        startAutonomousTracking(dispatchStartedAt)
                    }
                    404 -> {
                        prefs.edit().remove("autonomous_dispatch_since").remove("autonomous_run_id").apply()
                        finishLiveActivity(false, "GitHub не нашёл dispatch bridge в основной ветке.")
                        appendLiveActivityLog("GITHUB HTTP 404", "Проверь workflow и доступ к репозиторию.", true)
                        addMessage("Ashen AI", "GitHub не нашёл dispatch bridge в основной ветке main. Проверь, что .github/workflows/ashen-agent-dispatch.yml присутствует в Miclassic/AshenReach3D и токен имеет доступ к репозиторию.")
                        status.text = "Автономный режим ещё не активирован"
                    }
                    403 -> {
                        finishLiveActivity(false, "GitHub отклонил запуск из-за недостаточных прав.")
                        appendLiveActivityLog("GITHUB HTTP 403", detail.take(420), true)
                        addMessage("Ashen AI", "GitHub отклонил запуск (HTTP 403). Проверь, что fine-grained token имеет Actions: Read and write и Contents: Read and write для этого репозитория. " + detail.take(400))
                        status.text = "Недостаточно прав GitHub"
                    }
                    422 -> {
                        prefs.edit().remove("autonomous_dispatch_since").remove("autonomous_run_id").apply()
                        finishLiveActivity(false, "GitHub отклонил запуск workflow (HTTP 422).")
                        appendLiveActivityLog("GITHUB HTTP 422", detail.take(420), true)
                        playEventSound("error")
                        addMessage("Ashen AI", "GitHub отклонил основной workflow_dispatch и резервный repository_dispatch (HTTP 422). Ответ резервного запроса: " + detail.take(500) + " Проверь регистрацию bridge в main и разрешение Contents: Read and write у fine-grained token.")
                        status.text = "GitHub отклонил запуск workflow"
                    }
                    else -> {
                        prefs.edit().remove("autonomous_dispatch_since").remove("autonomous_run_id").apply()
                        playEventSound("error")
                        finishLiveActivity(false, "GitHub не принял запуск (HTTP $code).")
                        appendLiveActivityLog("GITHUB HTTP $code", detail.take(420), true)
                        addMessage("Ashen AI", "GitHub не принял автономную сессию (HTTP $code). " + detail.take(500))
                        status.text = "Ошибка запуска автономного режима"
                    }
                }
            }
        } catch (e: Exception) {
            prefs.edit().remove("autonomous_dispatch_since").remove("autonomous_run_id").apply()
            runOnUiThread {
                finishLiveActivity(false, "Не удалось связаться с GitHub.")
                appendLiveActivityLog("ОШИБКА GITHUB", "${e.javaClass.simpleName}: ${e.message ?: "без подробностей"}", true)
                playEventSound("error")
                addMessage("Ashen AI", "Не удалось связаться с GitHub: " + e.javaClass.simpleName)
                status.text = "Ошибка подключения к GitHub"
            }
        } finally {
            connection?.disconnect()
        }
    }

    private fun startAutonomousTracking(startedAt: Long) {
        if (startedAt > 0L && prefs.getLong("autonomous_dispatch_since", 0L) != startedAt) {
            seenAutonomousEvents.clear()
            lastAutonomousProgress = ""
            lastAutonomousLogPoll = 0L
        }
        if (startedAt > 0L) prefs.edit().putLong("autonomous_dispatch_since", startedAt).apply()
        if (liveActivityCard == null) {
            startLiveActivity("Аша продолжает автономную задачу", "Восстанавливаю мониторинг GitHub Actions в текущем чате.")
            appendLiveActivityLog("МОНИТОРИНГ", "Подключено обновление статуса каждые 5 секунд.")
        }
        if (!activityResumed) return
        progressHandler.removeCallbacks(autonomousPoll)
        progressHandler.post(autonomousPoll)
    }

    private fun resumeAutonomousTracking() {
        val startedAt = prefs.getLong("autonomous_dispatch_since", 0L)
        if (startedAt > 0L) startAutonomousTracking(startedAt)
    }

    private fun playEventSound(kind: String) {
        if (!activityResumed || !prefs.getBoolean("event_sounds", true)) return
        try {
            if (eventTone == null) eventTone = android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 32)
            val tone = when (kind) {
                "error" -> android.media.ToneGenerator.TONE_PROP_NACK
                "success" -> android.media.ToneGenerator.TONE_PROP_ACK
                "start" -> android.media.ToneGenerator.TONE_PROP_BEEP
                else -> android.media.ToneGenerator.TONE_PROP_PROMPT
            }
            eventTone?.startTone(tone, if (kind == "error") 220 else 110)
        } catch (_: Exception) { /* Sound is optional; it must never interrupt the task. */ }
    }

    private fun githubGetJson(path: String, token: String): JSONObject {
        val connection = (URL("https://api.github.com/repos/Miclassic/AshenReach3D/$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 15000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IllegalStateException("GitHub API HTTP $code")
            return JSONObject(body)
        } finally { connection.disconnect() }
    }

    private fun githubIsoMillis(value: String): Long {
        return try {
            val format = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            format.timeZone = java.util.TimeZone.getTimeZone("UTC")
            format.parse(value)?.time ?: 0L
        } catch (_: Exception) { 0L }
    }

    private fun githubGetProgressEvents(runId: Long): List<String> {
        val connection = (URL("https://raw.githubusercontent.com/Miclassic/AshenReach3D/ashen-progress/.github/ashen_agent/progress.json?ts=" + System.currentTimeMillis()).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 12000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ASHEN-AI-Progress/1.0")
        }
        try {
            if (connection.responseCode != 200) return emptyList()
            val payload = connection.inputStream.bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
            if (payload.optLong("run_id", -1L) != runId) return emptyList()
            val events = payload.optJSONArray("events") ?: JSONArray()
            val result = mutableListOf<String>()
            for (i in 0 until events.length()) {
                val item = events.optJSONObject(i) ?: continue
                val role = item.optString("role")
                val message = item.optString("message")
                if (role.isNotBlank() && message.isNotBlank()) result.add("$role|$message")
            }
            return result
        } catch (_: Exception) {
            return emptyList()
        } finally { connection.disconnect() }
    }

    private fun pollAutonomousProgress() {
        if (!activityResumed || !autonomousPollInFlight.compareAndSet(false, true)) return
        worker.execute {
            try {
                val token = prefs.getString("github_token", "") ?: ""
                if (token.isBlank()) throw IllegalStateException("GitHub token is missing")
                var runId = prefs.getLong("autonomous_run_id", -1L)
                val since = prefs.getLong("autonomous_dispatch_since", 0L)
                if (runId <= 0L) {
                    val listing = githubGetJson("actions/workflows/ashen-agent-dispatch.yml/runs?branch=main&per_page=10", token)
                    val runs = listing.optJSONArray("workflow_runs") ?: JSONArray()
                    for (i in 0 until runs.length()) {
                        val candidate = runs.optJSONObject(i) ?: continue
                        val created = githubIsoMillis(candidate.optString("created_at"))
                        if (created >= since - 30000L && candidate.optString("head_branch") == "main" && candidate.optString("event") in setOf("workflow_dispatch", "repository_dispatch")) {
                            runId = candidate.optLong("id", -1L)
                            if (runId > 0L) {
                                prefs.edit().putLong("autonomous_run_id", runId).apply()
                                break
                            }
                        }
                    }
                }
                if (runId > 0L) {
                    val runResponse = githubGetJson("actions/runs/$runId", token)
                    val workflowStatus = runResponse.optString("status")
                    val workflowConclusion = runResponse.optString("conclusion")
                    val terminalState = AutonomousWorkflowStatus.terminalState(workflowStatus, workflowConclusion)
                    val jobsResponse = githubGetJson("actions/runs/$runId/jobs?per_page=20", token)
                    val jobs = jobsResponse.optJSONArray("jobs") ?: JSONArray()
                    val now = System.currentTimeMillis()
                    if (now - lastAutonomousLogPoll >= 5000L) {
                        lastAutonomousLogPoll = now
                        val events = githubGetProgressEvents(runId)
                        val freshEvents = events.filter { seenAutonomousEvents.add(it) }
                        if (freshEvents.isNotEmpty()) {
                            runOnUiThread {
                                for (entry in freshEvents) {
                                    val role = entry.substringBefore("|")
                                    val message = entry.substringAfter("|", "")
                                    val label = when (role) {
                                        "COMMAND" -> "КОНСОЛЬ · КОМАНДА"
                                        "OUTPUT" -> "КОНСОЛЬ · ВЫВОД"
                                        "COMMAND_RESULT" -> "КОНСОЛЬ · КОД ВЫХОДА"
                                        "ARCHITECT" -> "Архитектор"
                                        "DEVELOPER" -> "Разработчик"
                                        "TESTER" -> "Тестировщик"
                                        "REVIEWER" -> "Ревьюер"
                                        "ERROR" -> "Ошибка"
                                        "DONE" -> "Завершение"
                                        else -> "Система"
                                    }
                                    val consoleLine = when (role) {
                                        "COMMAND" -> "› $message"
                                        "OUTPUT" -> message
                                        "COMMAND_RESULT" -> "↳ $message"
                                        else -> message
                                    }
                                    appendLiveActivityLog(label, consoleLine, role == "ERROR")
                                    if (role == "ERROR") {
                                        updateLiveActivity("В автономной задаче обнаружена ошибка", "Аша фиксирует причину отказа и результат выполнения.")
                                        playEventSound("error")
                                    }
                                    else if (role == "DONE") playEventSound("success")
                                    else playEventSound("progress")
                                }
                            }
                        }
                    }
                    var completedSteps = 0
                    var currentStep = ""
                    var failedStep = ""
                    var allJobsComplete = terminalState != null
                    var failedJob = ""
                    val recentSteps = mutableListOf<String>()
                    for (i in 0 until jobs.length()) {
                        val job = jobs.optJSONObject(i) ?: continue
                        val jobStatus = job.optString("status")
                        if (jobStatus != "completed" && terminalState == null) allJobsComplete = false
                        if (jobStatus == "completed" && job.optString("conclusion") != "success") {
                            failedJob = job.optString("name") + " (" + job.optString("conclusion", "unknown") + ")"
                        }
                        val steps = job.optJSONArray("steps") ?: JSONArray()
                        for (j in 0 until steps.length()) {
                            val step = steps.optJSONObject(j) ?: continue
                            val name = step.optString("name")
                            val state = step.optString("status")
                            val conclusion = step.optString("conclusion")
                            if (state == "completed") {
                                completedSteps++
                                recentSteps.add(name + (if (conclusion == "success") " ✓" else if (conclusion == "failure") " ✕" else ""))
                            } else if (state == "in_progress") currentStep = name
                            if (conclusion == "failure") failedStep = name
                        }
                    }
                    val fingerprint = "$runId|$completedSteps|$currentStep|$failedStep|$allJobsComplete|$failedJob|$workflowConclusion"
                    if (fingerprint != lastAutonomousProgress) {
                        lastAutonomousProgress = fingerprint
                        val progressMessage = buildString {
                            append("Этапов завершено: $completedSteps")
                            if (currentStep.isNotBlank()) append(" · Сейчас: ").append(currentStep)
                            if (failedStep.isNotBlank()) append(" · Ошибка: ").append(failedStep)
                            if (failedJob.isNotBlank()) append(" · Задача: ").append(failedJob)
                        }
                        runOnUiThread {
                            updateLiveActivity(
                                if (failedStep.isNotBlank() || failedJob.isNotBlank()) "Ошибка на этапе выполнения"
                                else if (allJobsComplete) "Проверки GitHub Actions завершены"
                                else "Аша выполняет автономную задачу",
                                buildString {
                                    append("Сессия #$runId · завершено этапов: $completedSteps")
                                    if (currentStep.isNotBlank()) append(" · Сейчас: ").append(currentStep)
                                    if (failedStep.isNotBlank()) append(" · Ошибка: ").append(failedStep)
                                    if (failedJob.isNotBlank()) append(" · Job: ").append(failedJob)
                                }
                            )
                            if (completedSteps > 0 || currentStep.isNotBlank() || failedStep.isNotBlank() || failedJob.isNotBlank()) {
                                appendLiveActivityLog("ПРОГРЕСС", progressMessage, failedStep.isNotBlank() || failedJob.isNotBlank())
                            }
                            if (failedStep.isNotBlank() || failedJob.isNotBlank()) {
                                playEventSound("error")
                                status.text = "Автономная разработка · ошибка"
                            } else {
                                if (currentStep.isNotBlank()) playEventSound("progress")
                                status.text = if (allJobsComplete) "Автономная сессия завершена" else "Автономная разработка · выполняется"
                            }
                        }
                    }
                    if (terminalState != null) {
                        val success = terminalState == "DONE"
                        val cancelled = terminalState == "CANCELLED"
                        prefs.edit().remove("autonomous_dispatch_since").remove("autonomous_run_id").apply()
                        runOnUiThread {
                            val terminalDetail = when (terminalState) {
                                "DONE" -> "Сессия #$runId завершена успешно. Проверь итоговый Draft PR и CI."
                                "CANCELLED" -> "Сессия #$runId отменена GitHub Actions."
                                else -> "Сессия #$runId завершилась: ${workflowConclusion.ifBlank { "неизвестный результат" }}. Изменения не приняты."
                            }
                            finishLiveActivity(success, terminalDetail, terminalState)
                            appendLiveActivityLog(
                                "ЗАВЕРШЕНИЕ",
                                when (terminalState) { "DONE" -> "Workflow завершился успешно."; "CANCELLED" -> "Workflow отменён."; else -> "Workflow завершился с результатом: $workflowConclusion." },
                                !success && !cancelled
                            )
                            addMessage(
                                "Ход разработки",
                                when (terminalState) {
                                    "DONE" -> "Сессия #$runId завершена успешно. Проверь Draft PR и CI."
                                    "CANCELLED" -> "Сессия #$runId отменена. Незавершённые изменения не считаются принятыми."
                                    else -> "Сессия #$runId завершилась с ошибкой ($workflowConclusion). Изменения не считаются принятыми."
                                }
                            )
                            playEventSound(if (success) "success" else "error")
                            status.text = when (terminalState) {
                                "DONE" -> "Автономная сессия завершена успешно"
                                "CANCELLED" -> "Автономная сессия отменена"
                                else -> "Автономная сессия завершилась с ошибкой"
                            }
                        }
                        return@execute
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    val diagnostic = "${error.javaClass.simpleName}: ${error.message ?: "без подробностей"}"
                    if (diagnostic != lastAutonomousPollError) {
                        lastAutonomousPollError = diagnostic
                        appendLiveActivityLog("ОШИБКА МОНИТОРИНГА", diagnostic, true)
                    }
                    status.text = "Автономная сессия · обновление статуса временно недоступно"
                }
            } finally {
                autonomousPollInFlight.set(false)
                if (activityResumed && prefs.getLong("autonomous_dispatch_since", 0L) > 0L) {
                    progressHandler.postDelayed(autonomousPoll, 5000L)
                }
            }
        }
    }

    private fun showPlanActions() {
        val names = mutableListOf<String>()
        for (i in 0 until pending.length()) names.add("• " + pending.getJSONObject(i).optString("label", pending.getJSONObject(i).optString("type")))
        addMessage("План к подтверждению", names.joinToString("\n"))
        val row = LinearLayout(this)
        val yes = Button(this).apply { text = "Подтвердить и выполнить"; setOnClickListener { executePending(); log.removeView(row) } }
        val no = Button(this).apply { text = "Отмена"; setOnClickListener { pending = JSONArray(); status.text = "Действия отменены"; log.removeView(row) } }
        row.addView(yes, LinearLayout.LayoutParams(0, -2, 1f)); row.addView(no)
        log.addView(row)
        status.text = "Есть действия, ожидающие твоего подтверждения"
    }

    private fun executePending() {
        val service = AgentAccessibilityService.instance
        if (service == null && (0 until pending.length()).any { pending.optJSONObject(it)?.optString("type") !in setOf("run_code_agent", "run_autonomous_agent") }) {
            addMessage("Ashen AI", "Сначала включи «Ashen AI» в настройках специальных возможностей Android, затем вернись сюда.")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return
        }
        val actions = pending
        pending = JSONArray()
        for (i in 0 until actions.length()) {
            val a = actions.getJSONObject(i)
            val type = a.optString("type")
            val ok = when (type) {
                "run_code_agent" -> {
                    val task = a.optString("task").trim()
                    if (task.isBlank()) false else {
                        worker.execute { dispatchCodeAgent(task) }
                        true
                    }
                }
                "run_autonomous_agent" -> {
                    val goal = a.optString("goal").trim()
                    val maxTasks = a.optString("max_tasks", "2").toIntOrNull()?.coerceIn(1, 4) ?: 2
                    if (goal.isBlank()) false else {
                        worker.execute { dispatchAutonomousAgent(goal, maxTasks) }
                        true
                    }
                }
                "open_app" -> service?.openApp(a.optString("package"), a.optString("app_name")) ?: false
                "back" -> service?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK) ?: false
                "home" -> service?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME) ?: false
                "input_text" -> {
                    val textToEnter = a.optString("text")
                    android.os.Handler(mainLooper).postDelayed({
                        val entered = AgentAccessibilityService.instance?.inputText(textToEnter) ?: false
                        addMessage("Ashen AI", (if (entered) "Текст вставлен в поле ввода: " else "Не удалось найти активное поле ввода для текста: ") + a.optString("label", "ввод текста"))
                    }, 1800)
                    true
                }
                "click_text" -> service?.clickText(a.optString("text")) ?: false
                "scroll" -> service?.scroll(a.optString("direction", "down")) ?: false
                else -> false
            }
            addMessage("Ashen AI", (if (ok) "Выполнено: " else "Не удалось выполнить: ") + a.optString("label", type))
        }
        status.text = "Команды обработаны"
    }


    private fun showAgentMemory() {
        val memory = AgentMemory(this)
        val candidates = memory.candidates()
        val summary = "Проверенные знания: ${memory.verifiedCount()}\nОжидают проверки: ${memory.candidateCount()}\n\nАша сохраняет не переписки, а короткие повторно используемые знания. Веб-факты автоматически становятся проверенными только при наличии двух независимых источников; остальные остаются кандидатами."
        if (candidates.isEmpty()) {
            android.app.AlertDialog.Builder(this).setTitle("Память и обучение")
                .setMessage(summary + "\n\nСейчас нет новых кандидатов на проверку.")
                .setPositiveButton("ОК", null).show()
            return
        }
        val labels = candidates.map { "[${it.category}] ${it.content.take(110)}" }.toTypedArray()
        android.app.AlertDialog.Builder(this).setTitle("Память Аши")
            .setMessage(summary + "\n\nВыбери кандидат, чтобы подтвердить или отклонить его.")
            .setItems(labels) { _, which ->
                val item = candidates[which]
                android.app.AlertDialog.Builder(this)
                    .setTitle("Проверка знания")
                    .setMessage(item.content + "\n\nИсточники: " + item.sources + "\nУверенность модели: " + String.format(Locale.US, "%.0f%%", item.confidence * 100))
                    .setPositiveButton("Подтвердить") { _, _ ->
                        memory.approve(item.id)
                        addMessage("Ashen AI", "Знание добавлено в проверенную долговременную память.")
                    }
                    .setNegativeButton("Отклонить") { _, _ -> memory.reject(item.id) }
                    .setNeutralButton("Назад", null).show()
            }.setPositiveButton("Закрыть", null).show()
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0) }
        val groqKey = EditText(this).apply { hint = "Groq API Key (gsk_...)"; inputType = 129; setText(resolvedGroqApiKey()) }
        val openRouterKey = EditText(this).apply { hint = "OpenRouter API Key (sk-or-...)"; inputType = 129; setText(resolvedOpenRouterApiKey()) }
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

## FILE: `app/src/main/java/com/ashen/ai/AutonomousIntentRouter.kt`

Source blob SHA: `1b3a776462eb042ce8c8e8c93f57a8a8b6dee75c`

```kotlin
package com.ashen.ai

/**
 * Deterministic intent routing for explicit autonomous engineering requests.
 *
 * A negative instruction about launching Actions/agents always wins over
 * diagnostic keywords. Ordinary AI/provider diagnostics stay in chat.
 */
object AutonomousIntentRouter {
    private val engineeringTarget = Regex(
        """(?iu)\b(?:ashen|engine|код|репозитор[\p{L}\p{N}_]*|исходник[\p{L}\p{N}_]*|проект[\p{L}\p{N}_]*)\b"""
    )
    private val actionVerb = Regex(
        """(?iu)\b(?:проведи|запусти|начни|выполни|сделай|выполнить|запустить|run|start|perform)\b"""
    )
    private val diagnostic = Regex(
        """(?iu)\b(?:полную\s+)?(?:автономную\s+)?(?:диагностик[\p{L}\p{N}_]*|провер[\p{L}\p{N}_]*|аудит[\p{L}\p{N}_]*|audit|diagnos(?:is|tics)|check(?:up)?)\b"""
    )
    private val autonomousAction = Regex(
        """(?iu)\b(?:запусти|начни|оставь|поручи|продолжай|выполняй|run|start|keep)\b"""
    )
    private val autonomousWork = Regex(
        """(?iu)\b(?:автономн[\p{L}\p{N}_]*|самостоятельн[\p{L}\p{N}_]*|работать\s+несколько\s+часов|autonomous\s+(?:development|work)|work\s+for\s+hours)\b"""
    )
    private val explicitExecutionProhibition = Regex(
        """(?iu)\b(?:не\s+(?:запускай|запускать|запускайте|используй|использовать|вызывай|вызывать)|без\s+(?:запуска|использования|вызова)|do\s+not\s+(?:run|launch|dispatch|start|invoke)|don't\s+(?:run|launch|dispatch|start|invoke)|never\s+(?:run|launch|dispatch|start|invoke))\b.{0,100}\b(?:github\s+actions?|workflow|автономн[\p{L}\p{N}_]*\s+агент|автономн[\p{L}\p{N}_]*\s+режим)\b|\b(?:github\s+actions?|workflow|автономн[\p{L}\p{N}_]*\s+агент|автономн[\p{L}\p{N}_]*\s+режим)\b.{0,100}\b(?:не\s+запускай|не\s+запускать|без\s+запуска|do\s+not\s+run|don't\s+run)\b"""
    )

    fun shouldDispatch(prompt: String): Boolean {
        val text = prompt.trim()
        if (text.isEmpty()) return false
        if (explicitExecutionProhibition.containsMatchIn(text)) return false

        val explicitDiagnostic = actionVerb.containsMatchIn(text) &&
            diagnostic.containsMatchIn(text) && engineeringTarget.containsMatchIn(text)
        val explicitAutonomousWork = autonomousAction.containsMatchIn(text) &&
            autonomousWork.containsMatchIn(text)
        return explicitDiagnostic || explicitAutonomousWork
    }
}

```

## FILE: `app/src/main/java/com/ashen/ai/ProviderDiagnosticsFormatter.kt`

Source blob SHA: `1b5be7d904535edbd6ae05f39209c25038dda60f`

```kotlin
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

```

## FILE: `app/src/test/java/com/ashen/ai/AutonomousIntentRouterTest.kt`

Source blob SHA: `8f93284a6065685d5ec6510efffe71c6a38a4285`

```kotlin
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

```

## FILE: `app/src/test/java/com/ashen/ai/ProviderDiagnosticsFormatterTest.kt`

Source blob SHA: `08aa36f837357a8c5bdef9f610d2ac904d8be716`

```kotlin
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

```

## FILE: `.github/ashen_agent/openrouter_client.py`

Source blob SHA: `99d9f93d406b9009c7c60db61f2117e1a6f13cd5`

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


def chat_completion(messages, max_tokens, temperature, purpose="developer", _allow_transient_retry=True):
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
    transient_5xx = False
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
            if exc.code in (502, 503, 504):
                transient_5xx = True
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

    if len(ordered) == 1 and transient_5xx and _allow_transient_retry:
        state = _PROVIDER_STATE.get(ordered[0], {})
        retry_wait = max(0.0, state.get("cooldown_until", time.time() + 2.0) - time.time())
        if retry_wait <= 30.0:
            delay = max(2.1, retry_wait + 0.1)
            print("LLM_TRANSIENT_RETRY: retrying the sole configured provider once after " +
                  str(round(delay, 1)) + "s", flush=True)
            time.sleep(delay)
            return chat_completion(messages, max_tokens, temperature, purpose,
                                   _allow_transient_retry=False)

    raise RuntimeError("All configured LLM providers failed: " + "; ".join(failures))

```

## FILE: `.github/ashen_agent/test_openrouter_client.py`

Source blob SHA: `685b1e7f2cf0836388290e8fa9722195a92902b1`

```python
#!/usr/bin/env python3
"""Offline tests for dual-provider routing and bounded failover."""
import io
import json
import os
import unittest
from unittest.mock import patch
import urllib.error

import openrouter_client as client


def response(content="ok", model="test-model"):
    stream = io.BytesIO(json.dumps({
        "model": model,
        "choices": [{"message": {"content": content}, "finish_reason": "stop"}],
    }).encode())
    stream.headers = {}
    return stream


def http_error(status, body='{"error":{"message":"provider unavailable"}}'):
    return urllib.error.HTTPError(
        "https://example.invalid", status, "provider error", {},
        io.BytesIO(body.encode())
    )


class DualProviderTests(unittest.TestCase):
    def setUp(self):
        client._PROVIDER_STATE.clear()
        self.env = patch.dict(os.environ, {
            "GROQ_API_KEY": "groq-test-key",
            "OPENROUTER_API_KEY": "openrouter-test-key",
            "ASHEN_DEVELOPER_PROVIDER_ORDER": "groq,openrouter",
            "ASHEN_REVIEWER_PROVIDER_ORDER": "openrouter,groq",
            "ASHEN_GROQ_DEVELOPER_MODEL": "openai/gpt-oss-20b",
            "ASHEN_OPENROUTER_DEVELOPER_MODEL": "google/gemma-4-26b-a4b-it:free",
        }, clear=False)
        self.env.start()

    def tearDown(self):
        self.env.stop()

    def test_developer_prefers_groq(self):
        with patch.object(client.urllib.request, "urlopen", return_value=response()) as call:
            result = client.chat_completion([], 64, 0.1, "code-repair")
        request = call.call_args.args[0]
        self.assertEqual(request.full_url, client.PROVIDERS["groq"]["url"])
        self.assertEqual(request.get_header("Authorization"), "Bearer groq-test-key")
        self.assertEqual(json.loads(request.data)["model"], "openai/gpt-oss-20b")
        self.assertEqual(json.loads(request.data)["max_completion_tokens"], 64)
        self.assertNotIn("max_tokens", json.loads(request.data))
        self.assertEqual(result["_ashen_provider"], "groq")

    def test_reviewer_prefers_openrouter(self):
        with patch.object(client.urllib.request, "urlopen", return_value=response()) as call:
            result = client.chat_completion([], 64, 0.1, "reviewer")
        request = call.call_args.args[0]
        self.assertEqual(request.full_url, client.PROVIDERS["openrouter"]["url"])
        self.assertEqual(request.get_header("Authorization"), "Bearer openrouter-test-key")
        self.assertEqual(result["_ashen_provider"], "openrouter")
        self.assertEqual(json.loads(request.data)["model"], "google/gemma-4-31b-it:free")

    def test_groq_rate_limit_fails_over_to_openrouter_once(self):
        with patch.object(client.urllib.request, "urlopen",
                          side_effect=[http_error(429), response("fallback")]) as call:
            result = client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(result["_ashen_provider"], "openrouter")
        self.assertEqual(call.call_count, 2)

    def test_openrouter_quota_error_fails_over_to_groq(self):
        body = '{"error":{"message":"daily free quota","metadata":{"limit_source":"free_model_daily_requests"}}}'
        with patch.object(client.urllib.request, "urlopen",
                          side_effect=[http_error(429, body), response("groq fallback")]) as call:
            result = client.chat_completion([], 64, 0.1, "reviewer")
        self.assertEqual(result["_ashen_provider"], "groq")
        self.assertEqual(call.call_count, 2)

    def test_provider_is_never_called_twice_in_one_completion(self):
        with patch.object(client.urllib.request, "urlopen",
                          side_effect=[http_error(429), http_error(429)]) as call:
            with self.assertRaisesRegex(RuntimeError, "All configured LLM providers failed"):
                client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(call.call_count, 2)

    def test_single_provider_retries_once_after_transient_5xx(self):
        with patch.dict(os.environ, {"GROQ_API_KEY": "", "OPENROUTER_API_KEY": "or-key",
                                     "ASHEN_DEVELOPER_PROVIDER_ORDER": "openrouter"}), \
             patch.object(client.urllib.request, "urlopen",
                          side_effect=[http_error(503), response("recovered")]) as call:
            result = client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(result["_ashen_provider"], "openrouter")
        self.assertEqual(call.call_count, 2)

    def test_only_configured_provider_is_used(self):
        with patch.dict(os.environ, {"GROQ_API_KEY": "", "OPENROUTER_API_KEY": "or-key"}), \
             patch.object(client.urllib.request, "urlopen", return_value=response()) as call:
            client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(call.call_args.args[0].full_url, client.PROVIDERS["openrouter"]["url"])

    def test_missing_both_keys_stops_before_network(self):
        with patch.dict(os.environ, {"GROQ_API_KEY": "", "OPENROUTER_API_KEY": ""}), \
             patch.object(client.urllib.request, "urlopen") as call:
            with self.assertRaisesRegex(RuntimeError, "No provider API key"):
                client.chat_completion([], 64, 0.1)
        call.assert_not_called()

    def test_empty_primary_response_uses_other_provider(self):
        with patch.object(client.urllib.request, "urlopen",
                          side_effect=[response(""), response("usable")]) as call:
            result = client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(result["_ashen_provider"], "openrouter")
        self.assertEqual(call.call_count, 2)

    def test_provider_orders_are_independently_configurable(self):
        with patch.dict(os.environ, {
            "ASHEN_DEVELOPER_PROVIDER_ORDER": "openrouter,groq",
            "ASHEN_REVIEWER_PROVIDER_ORDER": "groq,openrouter",
        }):
            self.assertEqual(client._provider_chain("developer"), ["openrouter", "groq"])
            self.assertEqual(client._provider_chain("reviewer"), ["groq", "openrouter"])

    def test_model_overrides_are_role_specific(self):
        with patch.dict(os.environ, {"ASHEN_GROQ_REVIEWER_MODEL": "openai/gpt-oss-120b"}):
            self.assertEqual(client._model("groq", "reviewer"), "openai/gpt-oss-120b")
            self.assertEqual(client._model("groq", "developer"), "openai/gpt-oss-20b")

    def test_response_text_handles_openai_compatible_content(self):
        self.assertEqual(client.response_text({"choices":[{"message":{"content":"  hi  "}}]}), "hi")
        self.assertEqual(client.response_text({"choices":[]}), "")



    def test_estimator_accounts_for_prompt_and_completion_budget(self):
        estimate = client.estimate_tokens([{"role": "user", "content": "x" * 300}])
        self.assertGreaterEqual(estimate, 150)
        self.assertLessEqual(estimate, 170)

    def test_reported_remaining_tokens_route_to_provider_with_more_headroom(self):
        client._PROVIDER_STATE.clear()
        client._record_headers("groq", {"x-ratelimit-remaining-tokens": "500"}, 200)
        client._record_headers("openrouter", {"x-ratelimit-remaining-tokens": "9000"}, 200)
        ordered, skipped = client._ordered_candidates(["groq", "openrouter"], 1000)
        self.assertEqual(ordered, ["openrouter"])
        self.assertEqual(skipped, ["groq(insufficient-reported-token-budget)"])

    def test_retry_after_sets_provider_cooldown(self):
        client._PROVIDER_STATE.clear()
        state = client._record_headers("groq", {"retry-after": "45"}, 429)
        self.assertGreater(state["cooldown_until"], __import__("time").time() + 40)

    def test_non_retryable_oversize_is_not_replayed_to_second_provider(self):
        client._PROVIDER_STATE.clear()
        error = http_error(413, '{"error":{"message":"payload too large"}}')
        error.headers = {"X-Should-Retry": "false"}
        with patch.object(client.urllib.request, "urlopen", side_effect=error) as call:
            with self.assertRaisesRegex(RuntimeError, "no unchanged replay"):
                client.chat_completion([{"role": "user", "content": "large"}], 64, 0.1)
        self.assertEqual(call.call_count, 1)

    def test_finish_reason_length_is_not_accepted_as_success(self):
        truncated = io.BytesIO(json.dumps({
            "choices": [{"message": {"content": "partial"}, "finish_reason": "length"}]
        }).encode())
        truncated.headers = {}
        with patch.object(client.urllib.request, "urlopen",
                          side_effect=[truncated, response("complete")]) as call:
            result = client.chat_completion([], 64, 0.1, "developer")
        self.assertEqual(result["_ashen_provider"], "openrouter")
        self.assertEqual(call.call_count, 2)

if __name__ == "__main__":
    unittest.main()

```

## FILE: `.github/ashen_agent/autonomous.py`

Source blob SHA: `6ad3979ce1c71ddf9632ee6f0ca18fcb58364746`

```python
#!/usr/bin/env python3
"""Deterministic, budgeted ASHEN coordinator with Groq/OpenRouter failover."""
import base64, json, os, pathlib, re, subprocess, sys, time, urllib.error, urllib.request

sys.path.insert(0, str(pathlib.Path('.github/ashen_agent').resolve()))
from openrouter_client import chat_completion, response_text

MAX_PLANNER_TASK_CHARS = 4096
PROGRESS_SHA = None
PROGRESS_EVENTS = []
PROGRESS_LAST_WRITE = 0.0

def event(role, message):
    """Publish factual progress markers without exposing model reasoning or user prompts."""
    global PROGRESS_SHA, PROGRESS_LAST_WRITE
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
    # Keep console output immediate, but coalesce GitHub Contents API writes.
    now = time.monotonic()
    if now - PROGRESS_LAST_WRITE < 2.0 and clean_role not in {"ERROR", "DONE"}:
        return
    token = os.getenv("GITHUB_TOKEN", "")
    repository = os.getenv("GITHUB_REPOSITORY", "Miclassic/AshenReach3D")
    if not token:
        return
    PROGRESS_LAST_WRITE = now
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
        PROGRESS_LAST_WRITE = now
    except Exception as exc:
        PROGRESS_SHA = None
        print("ASHEN_PROGRESS_CHANNEL_WARNING: " + str(exc)[:240], flush=True)

def task_limit(value=None):
    """Parse the externally requested task count and clamp it to the supported range."""
    try:
        return max(1, min(4, int(os.getenv("ASHEN_MAX_TASKS", "1") if value is None else value)))
    except (TypeError, ValueError):
        return 1


def redact_secrets(value):
    """Remove provider and GitHub credentials before any output reaches progress logs."""
    output = re.sub(r"(?i)(Bearer\s+)[^\s\"']+", r"\1[REDACTED]", str(value))
    return re.sub(
        r"(?i)(?:gsk_|sk-or-|github_pat_|gh[pousr]_)[A-Za-z0-9_]{8,}",
        "[REDACTED_TOKEN]", output
    )


def run(cmd, check=True, timeout=900, env=None):
    # Publish actual shell activity; never include environment values.
    command = " ".join(str(part) for part in cmd)
    event("COMMAND", "$ " + command[:420])
    p = subprocess.run(cmd, text=True, stdout=subprocess.PIPE,
                       stderr=subprocess.STDOUT, timeout=timeout, env=env)
    output = redact_secrets(p.stdout)
    if output.strip():
        event("OUTPUT", output.strip()[-580:])
    event("COMMAND_RESULT", f"exit={p.returncode}")
    if check and p.returncode:
        raise RuntimeError(output[-9000:])
    return p.returncode, output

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
    # Never approve a diff the reviewer did not receive in full.
    if len(patch) > 13500:
        return "FIX: Diff exceeds the independent review context budget; split the change into smaller tasks."
    system = """You are an independent ASHEN ENGINE code reviewer. Review the complete supplied diff and actual build/test output. Check for invented APIs, compile/runtime hazards, unsafe native resource handling, unrelated edits and regressions. Output exactly APPROVE only when the patch is plausibly safe and both build and tests passed. Otherwise output FIX: plus concise actionable findings. Do not request new dependencies, paid services, secrets, or edits outside app source."""
    prompt = ("TASK:\n"+task+"\n\nCOMPLETE PATCH:\n"+patch+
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
    limit = task_limit()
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
            if verdict != "APPROVE":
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

## FILE: `.github/ashen_agent/test_autonomous.py`

Source blob SHA: `5e2ae1acf8e36baa55f896fb8fafbbccd9f98531`

```python
#!/usr/bin/env python3
"""Offline tests for deterministic task selection and diagnostic routing."""
import unittest
from unittest.mock import patch
import autonomous


class DeterministicPlannerTests(unittest.TestCase):
    def test_task_limit_reads_and_clamps_requested_range(self):
        self.assertEqual(autonomous.task_limit("2"), 2)
        self.assertEqual(autonomous.task_limit("9"), 4)
        self.assertEqual(autonomous.task_limit("0"), 1)
        self.assertEqual(autonomous.task_limit("invalid"), 1)

    def test_secret_redaction_covers_provider_and_github_tokens(self):
        sample = "Bearer abc.def gsk_123456789012345 sk-or-v1_abcdefghijk github_pat_abcdefghijk ghp_abcdefghijk"
        redacted = autonomous.redact_secrets(sample)
        for token in ("abc.def", "gsk_123456789012345", "sk-or-v1_abcdefghijk",
                      "github_pat_abcdefghijk", "ghp_abcdefghijk"):
            self.assertNotIn(token, redacted)

    def test_reviewer_refuses_patch_larger_than_full_review_budget(self):
        with patch.object(autonomous, "ask", side_effect=AssertionError("oversized diff must not be sent")):
            verdict = autonomous.review("task", "x" * 13501, "build passed", "tests passed")
        self.assertTrue(verdict.startswith("FIX:"))


    def test_explicit_user_goal_is_used_without_any_llm_call(self):
        goal = "Improve null handling in the scene object selection path with a regression test."
        with patch.object(autonomous, "ask", side_effect=AssertionError("planner must not call an LLM")):
            self.assertEqual(autonomous.plan(goal, "no markers", [], []), goal)

    def test_generic_goal_selects_a_real_todo_marker(self):
        state = ("--- app/src/main/java/com/ashen/ai/EngineStudioActivity.kt:42 (TODO) ---\n"
                 "42: // TODO: validate selection bounds")
        task = autonomous.plan(
            "Inspect the existing ASHEN ENGINE code. Find small, evidence-based improvements.",
            state, [], []
        )
        self.assertIn("EngineStudioActivity.kt:42", task)
        self.assertIn("TODO", task)

    def test_generic_goal_returns_none_when_no_actionable_marker_exists(self):
        self.assertIsNone(autonomous.plan(
            "Inspect the existing ASHEN ENGINE code. Find small, evidence-based improvements.",
            "No TODO/FIXME markers found.", [], []
        ))

    def test_generic_goal_prioritizes_confirmed_baseline_test_failure(self):
        state = "BASELINE_UNIT_TEST_FAILURE:\napp/src/test/java/com/ashen/ai/SceneTest.kt: assertion failed"
        task = autonomous.plan(
            "Inspect the existing ASHEN ENGINE code. Find small, evidence-based improvements.",
            state, [], []
        )
        self.assertIn("baseline Android unit-test failure", task)
        self.assertIn("SceneTest.kt", task)

    def test_generic_goal_prioritizes_confirmed_baseline_build_failure(self):
        state = "BASELINE_BUILD_FAILURE:\napp/src/main/cpp/native_engine.cpp: compiler error"
        task = autonomous.plan(
            "Inspect the existing ASHEN ENGINE code. Find small, evidence-based improvements.",
            state, [], []
        )
        self.assertIn("baseline Android build failure", task)
        self.assertIn("native_engine.cpp", task)

    def test_diagnostic_goal_recognizes_russian_diagnostic_request(self):
        self.assertTrue(autonomous.is_diagnostic_goal("Проведи диагностику ASHEN ENGINE"))

    def test_diagnostic_goal_recognizes_code_audit(self):
        self.assertTrue(autonomous.is_diagnostic_goal("Audit the code and check the engine"))

    def test_diagnostic_goal_respects_russian_negation(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Переключись в режим автономной разработки, не в режим диагностики"))

    def test_diagnostic_goal_respects_russian_negated_command(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Не запускай диагностику, найди и исправь причину падения sendRequest"))

    def test_diagnostic_goal_respects_english_negation(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Switch to autonomous development, not in diagnostic mode"))

    def test_diagnostic_goal_prefers_explicit_engineering_action(self):
        self.assertFalse(autonomous.is_diagnostic_goal(
            "Проверь код и исправь подтверждённую ошибку"))

    def test_diagnostic_goal_does_not_capture_regular_build_task(self):
        self.assertFalse(autonomous.is_diagnostic_goal("Add a keyboard model unit test"))

    def test_noop_response_detection_remains_safe(self):
        self.assertTrue(autonomous.is_noop_response("No changes needed; already implemented"))
        self.assertFalse(autonomous.is_noop_response("Groq API HTTP 429: rate limit exceeded"))

    def test_preview_redacts_credentials(self):
        preview = autonomous.safe_planner_preview(
            "token=ghp_abcdefghijklmnopqrstuvwxyz123456 password=hunter2")
        self.assertNotIn("ghp_abcdefghijklmnopqrstuvwxyz123456", preview)
        self.assertNotIn("hunter2", preview)
        self.assertIn("[REDACTED]", preview)


if __name__ == "__main__":
    unittest.main()

```

## FILE: `.github/workflows/ashen-autonomous.yml`

Source blob SHA: `c6ef97970a1df0fe6e1a9f829bdcf256dd0b3d03`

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

## FILE: `.github/workflows/ashen-agent-dispatch.yml`

Source blob SHA: `79c30427dbfb411e0c59f6c138693f1a9d38423a`

```yaml
name: ASHEN Autonomous Dispatch Bridge

on:
  # Manual / API workflow_dispatch (used by the Ashen Android app today).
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
        default: "2"
        type: choice
        options: ["1", "2", "3", "4"]

  # External API trigger that does not depend on workflow_dispatch registration.
  # POST /repos/{owner}/{repo}/dispatches with event_type: ashen-autonomous
  # and client_payload: { goal, target_branch, max_tasks }.
  repository_dispatch:
    types: [ashen-autonomous, ashen-diagnostics]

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
          if maximum not in {"1", "2", "3", "4"}:
              maximum = "2"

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

      # Load the coordinator from the exact commit that defined this workflow.
      # This keeps workflow and agent code in sync; target_branch remains the engine
      # checkout that the coordinator is allowed to modify.
      - name: Load versioned ASHEN agent implementation
        env:
          WORKFLOW_REF: ${{ github.ref }}
          WORKFLOW_SHA: ${{ github.sha }}
        run: |
          git fetch --no-tags origin "$WORKFLOW_REF"
          git cat-file -e "$WORKFLOW_SHA^{commit}"
          for file in autonomous.py repair.py openrouter_client.py test_autonomous.py test_repair_budget.py test_openrouter_client.py; do
            git show "$WORKFLOW_SHA:.github/ashen_agent/$file" > ".github/ashen_agent/$file"
          done
          cp ".github/ashen_agent/autonomous.py" "$RUNNER_TEMP/ashen-autonomous.py"
          grep -q 'OPENROUTER_API_KEY' "$RUNNER_TEMP/ashen-autonomous.py"
          grep -q 'GROQ_API_KEY' "$RUNNER_TEMP/ashen-autonomous.py"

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
          ASHEN_DEVELOPER_PROVIDER_ORDER: ${{ vars.ASHEN_DEVELOPER_PROVIDER_ORDER || 'groq,openrouter' }}
          ASHEN_REVIEWER_PROVIDER_ORDER: ${{ vars.ASHEN_REVIEWER_PROVIDER_ORDER || 'openrouter,groq' }}
          GITHUB_TOKEN: ${{ github.token }}
          ASHEN_GOAL: ${{ steps.params.outputs.goal }}
          ASHEN_MAX_TASKS: ${{ steps.params.outputs.max_tasks }}
        run: |
          # Explicit diagnostics are deterministic and do not call the OpenRouter planner.
          # Engineering-task mode still validates OPENROUTER_API_KEY inside the coordinator.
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

          The free-tier coordinator selected tasks, applied source changes, ran Android unit tests and APK builds, and requested an independent review. Only accepted commits are included.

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

## Просьба к аудитору — формат ответа

Верни:
- **Подтверждённые дефекты** — только те, что прямо следуют из кода.
- **Сомнительные места** — с объяснением, почему нужны дополнительные runtime-логи.
- **Минимальный план исправления** — по приоритету, без массового рефакторинга.
- **Тесты** — конкретные новые regression tests и сценарии на реальном Android устройстве.
- **Что НЕ доказано** — чётко отдели успешную CI-сборку от реальных вызовов Groq/OpenRouter.

Не изменяй репозиторий и не создавай PR без отдельного разрешения владельца.
