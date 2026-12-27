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
            StudioDiagnostics.record(this, "JAVA CRASH", previousCrash, commit = true)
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
                val report = "Поток: ${thread.name}\nТип: ${error.javaClass.name}\n\n" +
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

    private fun showStudioDiagnostics() {
        val content = TextView(this).apply {
            textSize = 11f
            setTextColor(0xffe0e0e0.toInt())
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            text = StudioDiagnostics.read(this@MainActivity)
        }
        val scroll = android.widget.ScrollView(this).apply {
            addView(content, android.widget.FrameLayout.LayoutParams(-1, -2))
            minimumHeight = dp(320)
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Журнал диагностики Studio")
            .setView(scroll)
            .setNeutralButton("Копировать", null)
            .setPositiveButton("Закрыть", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ASHEN ENGINE diagnostics", StudioDiagnostics.read(this)))
                android.widget.Toast.makeText(this, "Журнал скопирован", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        dialog.show()
    }

    private fun showAppMenu(anchor: View) {
        android.widget.PopupMenu(this, anchor).apply {
            menu.add("ASHEN ENGINE Studio").setOnMenuItemClickListener {
                startActivity(Intent(this@MainActivity, EngineStudioActivity::class.java)); true
            }
            menu.add("Studio · безопасный запуск").setOnMenuItemClickListener {
                startActivity(Intent(this@MainActivity, EngineStudioActivity::class.java)
                    .putExtra("studio_recovery_mode", true)); true
            }
            menu.add("Журнал диагностики Studio").setOnMenuItemClickListener {
                showStudioDiagnostics(); true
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
                var encodedImageInfo = "нет"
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
                        val separator = provider.third.indexOf('|')
                        val configuredModel = provider.third.substring(separator + 1)
                        val modelId = ProviderDiagnosticsFormatter.resolveModel(provider.first, purpose, requestBody.optString("model"), configuredModel)
                        val isCoolingDown = ProviderDiagnosticsFormatter.isModelCoolingDown(
                            provider.first, modelId, providerCooldownUntil, now
                        )
                        val observedAt = providerRemainingObservedAt[provider.first] ?: 0L
                        val resetAt = providerRemainingResetAt[provider.first]
                        val remaining = if (now - observedAt <= 60000L && (resetAt == null || now < resetAt))
                            providerRemainingTokens[provider.first] else null
                        !isCoolingDown && (remaining == null || remaining >= requestedTokens)
                    }.sortedWith(compareByDescending<Triple<String, String, String>> {
                        val observedAt = providerRemainingObservedAt[it.first] ?: 0L
                        val resetAt = providerRemainingResetAt[it.first]
                        if (now - observedAt <= 60000L && (resetAt == null || now < resetAt))
                            providerRemainingTokens[it.first] ?: -1L else -1L
                    })
                    if (purpose == "independent_review") {
                        providers.filter { it.first != excludedProvider }.forEach { provider ->
                            val separator = provider.third.indexOf('|')
                            val configuredModel = provider.third.substring(separator + 1)
                            val modelId = ProviderDiagnosticsFormatter.resolveModel(
                                provider.first, purpose, requestBody.optString("model"), configuredModel
                            )
                            val key = ProviderDiagnosticsFormatter.cooldownKey(provider.first, modelId)
                            val until = providerCooldownUntil[key] ?: 0L
                            if (until > now) {
                                providerAttempts.add(ProviderAttemptRecord(
                                    provider.first, modelId, purpose, "cooldown_skipped", null,
                                    "cooldown_until_ms=$until; запрос не отправлялся"
                                ))
                                runOnUiThread { appendLiveActivityLog("ПРОВАЙДЕР ПРОПУЩЕН", provider.first + " · " + modelId + " · активен cooldown; запрос не отправлялся", true) }
                            }
                        }
                    }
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
                        val configuredModelId = credentialAndModel.substring(separator + 1)
                        val modelId = ProviderDiagnosticsFormatter.resolveModel(
                            providerName, purpose, requestBody.optString("model"), configuredModelId
                        )
                        providerAttempts.add(ProviderAttemptRecord(providerName, modelId, purpose, "started"))
                        runOnUiThread { appendLiveActivityLog("ПРОВАЙДЕР", "Запрос отправляется: $providerName · $modelId") }
                        var requestConnection: HttpURLConnection? = null
                        try {
                            val providerBody = JSONObject(requestBody.toString()).put("model", modelId)
                            if (providerName == "Groq") {
                                if (ProviderDiagnosticsFormatter.shouldStripReasoning(providerName)) {
                                    providerBody.remove("reasoning")
                                }
                                val tokenBudget = providerBody.optInt("max_tokens", providerBody.optInt("max_completion_tokens", 0))
                                providerBody.remove("max_tokens")
                                if (tokenBudget > 0) providerBody.put("max_completion_tokens", tokenBudget)
                            } else if (providerBody.has("response_format") && purpose != "independent_review") {
                                // The pinned reviewer supports JSON, but not every free endpoint
                                // necessarily advertises every optional parameter (e.g. reasoning).
                                // Do not filter all eligible endpoints via require_parameters.
                                val routing = providerBody.optJSONObject("provider") ?: JSONObject()
                                routing.put("require_parameters", true)
                                providerBody.put("provider", routing)
                            }
                            val serializedProviderBody = providerBody.toString()
                            val payloadBytes = serializedProviderBody.toByteArray(Charsets.UTF_8)
                            val diagnosticMessages = providerBody.optJSONArray("messages") ?: JSONArray()
                            var systemChars = 0
                            var historyChars = 0
                            var historyMessages = 0
                            var userChars = 0
                            var imageBase64Chars = 0
                            for (messageIndex in 0 until diagnosticMessages.length()) {
                                val diagnosticMessage = diagnosticMessages.optJSONObject(messageIndex) ?: continue
                                val role = diagnosticMessage.optString("role")
                                val content = diagnosticMessage.opt("content")
                                var contentChars = 0
                                if (content is String) {
                                    contentChars = content.length
                                } else if (content is JSONArray) {
                                    for (partIndex in 0 until content.length()) {
                                        val part = content.optJSONObject(partIndex) ?: continue
                                        contentChars += part.optString("text").length
                                        val imageUrl = part.optJSONObject("image_url")?.optString("url").orEmpty()
                                        val base64Marker = "base64,"
                                        val markerIndex = imageUrl.indexOf(base64Marker)
                                        if (markerIndex >= 0) imageBase64Chars += imageUrl.length - markerIndex - base64Marker.length
                                    }
                                }
                                when (role) {
                                    "system" -> systemChars += contentChars
                                    "user" -> {
                                        if (messageIndex == diagnosticMessages.length() - 1) userChars += contentChars
                                        else {
                                            historyMessages++
                                            historyChars += contentChars
                                        }
                                    }
                                    "assistant" -> {
                                        historyMessages++
                                        historyChars += contentChars
                                    }
                                }
                            }
                            val imageCountForLog = Regex("\\"image_url\\"").findAll(serializedProviderBody).count()
                            val imageApproxBytes = (imageBase64Chars.toLong() * 3L) / 4L
                            runOnUiThread {
                                appendLiveActivityLog(
                                    "РАЗМЕР ЗАПРОСА",
                                    "$providerName · JSON=${payloadBytes.size} байт · system=$systemChars симв. · история=$historyMessages сообщ./$historyChars симв. · текущий текст=$userChars симв. · изображения=$imageCountForLog · Base64=$imageBase64Chars симв. (~$imageApproxBytes байт JPEG) · $encodedImageInfo · max_tokens=${providerBody.optInt("max_tokens", 0)}"
                                )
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
                            requestConnection.outputStream.use { it.write(payloadBytes) }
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
                                val successDetail = "finish_reason=$finishReason, content_present=$contentIsPresent, valid_json=$contentIsValidJson"
                                providerAttempts.add(ProviderAttemptRecord(providerName, modelId, purpose, "success", responseCode, successDetail))
                                runOnUiThread {
                                    appendLiveActivityLog(
                                        "ПРОВАЙДЕР",
                                        "$providerName · purpose=$purpose · $modelId · HTTP $responseCode · $successDetail"
                                    )
                                }
                                return Triple(responseCode, responseBody, providerName)
                            }
                            val retryAfter = parseRetryAfterMillis(requestConnection.getHeaderField("Retry-After"))
                            if (responseCode == 429) {
                                providerCooldownUntil[ProviderDiagnosticsFormatter.cooldownKey(providerName, modelId)] = System.currentTimeMillis() + (retryAfter ?: 30000L)
                            } else if (responseCode in listOf(502, 503, 504)) {
                                providerCooldownUntil[ProviderDiagnosticsFormatter.cooldownKey(providerName, modelId)] = System.currentTimeMillis() + maxOf(2000L, retryAfter ?: 0L)
                            } else if (responseCode in listOf(401, 403)) {
                                providerCooldownUntil[ProviderDiagnosticsFormatter.cooldownKey(providerName, modelId)] = System.currentTimeMillis() + 600000L
                            } else if (responseCode == 404) {
                                // OpenRouter can return 404 when routing filters leave no eligible
                                // free endpoint; that is not proof the model/provider is unavailable.
                                val noEndpoint = responseBody.contains("no endpoints", ignoreCase = true) ||
                                    responseBody.contains("data policy", ignoreCase = true) ||
                                    responseBody.contains("No endpoints found", ignoreCase = true)
                                providerCooldownUntil[ProviderDiagnosticsFormatter.cooldownKey(providerName, modelId)] = System.currentTimeMillis() +
                                    if (noEndpoint) 15000L else 600000L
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
                        val firstProvider = eligible.first()
                        val firstSeparator = firstProvider.third.indexOf('|')
                        val firstModel = ProviderDiagnosticsFormatter.resolveModel(firstProvider.first, purpose, requestBody.optString("model"), firstProvider.third.substring(firstSeparator + 1))
                        val retryDelay = ((providerCooldownUntil[ProviderDiagnosticsFormatter.cooldownKey(firstProvider.first, firstModel)] ?: 0L) - System.currentTimeMillis()).coerceAtLeast(0L)
                        if (retryDelay <= 30000L) {
                            runOnUiThread { appendLiveActivityLog("ПОВТОР", "Единственный провайдер вернул временную ошибку. Повторяю один раз после паузы.", true) }
                            Thread.sleep(maxOf(2100L, retryDelay + 100L))
                            return executeProviderRequest(requestBody, allowReducedPayloadRetry, excludedProvider, false, purpose)
                        }
                    }
                    throw Exception("Не удалось получить ответ ни от одного настроенного провайдера. " + failures.joinToString(" | "))
                }
                val system = """Ты — Ashen AI, умный и человечный помощник и оператор ASHEN ENGINE. Отвечай на русском просто, естественно и по делу, как дружелюбный помощник для обычного человека, а не как инженерный конфигуратор. Понимай свободные описания, необычные идеи и придуманные пользователем вещи; не требуй, чтобы человек знал технические термины или параметры. Для обычного запроса на создание распространённого предмета сам выбери разумную стандартную конструкцию и размеры. Например, на запрос «создай ПК-клавиатуру» не спрашивай размеры и раскладку: по умолчанию создай полноразмерную компактную ANSI/QWERTY-клавиатуру с корпусом, рамкой, отдельными клавишами, пробелом и основными функциональными группами. Для составных моделей формируй целостную геометрию через procedural_mesh: один корпус и осмысленно расположенные детали; размеры задавай width/height/depth непосредственно в мешах, координаты — x/y/z. Не создавай случайные сетки из кубов. Если пользователь придумывает собственный предмет, помоги уточнить только его назначение или внешний вид одним простым вопросом, затем реализуй. Если одна пользовательская предпочтительная характеристика действительно сильно меняет результат, задай ОДИН короткий понятный вопрос о предпочтении (например, «компактную или полноразмерную?»), а не список технических вопросов. Не спрашивай длину, ширину, высоту, число полигонов, топологию, расположение вершин и другие внутренние параметры — выбирай их сам. Если запрос уже достаточно понятен или пользователь отвечает «на своё усмотрение», «как считаешь лучше», «сделай сам», сразу переходи к реализации с разумными допущениями. Если идея необычная или неполная, сначала коротко перефразируй, что понял, и задай только самый важный уточняющий вопрос; не отвергай её из-за отсутствия готового шаблона. Не задавай повторно вопросы, на которые пользователь уже ответил в текущем диалоге. Если в запросе уже указан цвет абажура или лампы, сразу передавай его в shade_color для create_room_demo или redesign_lamp и не переспрашивай. Поддерживаемые цвета: green, red, blue, white, black, yellow, purple, orange, cream, pink, brown, gray, silver, gold, teal. Для новой комнаты по умолчанию используй зелёный абажур, если цвет не указан. При необходимости уточнения верни пустые actions и scene_actions и дождись ответа; после ответа используй всю историю диалога и продолжай задачу, не начинай её заново. Не обещай возможности, которых нет в текущем коде и инструментах. Верни ТОЛЬКО JSON без markdown: {"reply":"короткий вывод","important":"самое важное","watch":"что важно учитывать","details":"необязательные подробности","actions":[{"type":"open_app","app_name":"Настройки","label":"Открыть настройки"}]}. Для обычного ответа используй 1–3 коротких предложения. Подробности помещай только в details и структурируй короткими пунктами. Для запросов диагностики, проверки, анализа сцены или поиска причин неисправности обязательно заполняй details полноценным отчётом: проверенные данные, найденные проблемы, вероятные причины, ограничения проверки и следующие технические шаги. Не помещай единственный результат только в reply. Для создания предметов используй понятные пользователю допущения и наводящие вопросы только о творческом выборе, а не о технических размерах. Если запрос достаточно понятен — создавай сцену сразу. Если диагностических данных недостаточно, прямо укажи это и перечисли, чего именно не хватает. Не выдумывай факты и не утверждай, что действие выполнено до подтверждения результата. Разрешённые Android-действия: run_code_agent (task — точное техническое задание по изменению исходного кода ASHEN ENGINE; добавляй его только если пользователь явно просит изменить исходный код), run_autonomous_agent (goal — долгосрочная цель автономной разработки; max_tasks — число задач от 1 до 4; используй только по явной просьбе пользователя запустить автономную работу), open_app, input_text, back, home, click_text, scroll. Если пользователь явно просит запустить автономную разработку ASHEN ENGINE, продолжать улучшения самостоятельно или оставить Ашу работать несколько часов, добавь одно действие run_autonomous_agent с label="Запустить автономную разработку", goal, описывающим цель, и max_tasks="2" по умолчанию. Не запускай его для обычных просьб исправить одну конкретную ошибку — для них используй run_code_agent. Автономный запуск должен быть показан пользователю для одного подтверждения. Если пользователь просит открыть приложение и написать текст, создай open_app и input_text в таком порядке; никогда не отправляй текст без отдельного явного подтверждения. Для опасных действий (удаление, отправка сообщений, покупки, платежи, изменение безопасности, публикация) не создавай actions. Если запрос требует уточнения, задай вопрос и верни пустой actions. Для ASHEN ENGINE, если пользователь явно просит изменить 3D-сцену, верни отдельный массив scene_actions. Не смешивай его с Android actions. Для сложных предметов и составных моделей НИКОГДА не используй add_object как способ собрать предмет из разбросанных стандартных кубов: add_object разрешён только когда пользователь прямо просит один отдельный примитив (куб, шар, цилиндр или плоскость). Для клавиатуры обязательно используй детерминированную операцию create_keyboard. Для мебели, техники и других составных предметов без отдельной детерминированной сборки используй procedural_mesh с осмысленными размерами и координатами x/y/z, размещай детали рядом в единой конструкции; не создавай сетку случайных кубов и не оставляй детали в стандартных координатах по умолчанию. Если не можешь описать целостную конструкцию с доступными операциями, не меняй сцену и честно объясни ограничение. Подтверждённые операции: create_chair (детерминированно создаёт композицию кресла из 14 отдельных редактируемых деталей, заменяя прежние объекты модели и сохраняя пол/солнце), create_keyboard (детерминированно создаёт клавиатуру из 66 отдельных редактируемых деталей: корпус, 64 отдельные клавиши и пробел; заменяет прежние объекты модели и сохраняет пол/солнце), create_room_demo (создаёт комнату с полом и тремя стенами, тёмный деревянный стол с процедурной текстурой, игровой стул, печатную машинку с отдельными клавишами и настольную лампу с текстурированным абажуром и локальным светом), redesign_lamp (заменяет только детали группы «Настольная лампа ·», сохраняя IDs и геометрию стола, стула, печатной машинки и комнаты), procedural_mesh, add_object (cube, sphere, cylinder, plane), set_mesh, transform_object, select_object, set_camera, rename_object, delete_object. ПРИ ЗАПРОСЕ СОЗДАТЬ КРЕСЛО ОБЯЗАТЕЛЬНО используй scene_actions=[{"type":"create_chair"}] вместо самостоятельной генерации десятков несогласованных мешей. ПРИ ЗАПРОСЕ СОЗДАТЬ КЛАВИАТУРУ ОБЯЗАТЕЛЬНО используй scene_actions=[{"type":"create_keyboard"}]. ПРИ ЗАПРОСЕ СОЗДАТЬ КОМНАТУ С ТЁМНЫМ СТОЛОМ, ИГРОВЫМ СТУЛОМ, ПЕЧАТНОЙ МАШИНКОЙ И НАСТОЛЬНОЙ ЛАМПОЙ ОБЯЗАТЕЛЬНО используй scene_actions=[{"type":"create_room_demo"}]. ПРИ ПРОСЬБЕ ИЗМЕНИТЬ ИЛИ ПЕРЕДЕЛАТЬ ЛАМПУ В ЭТОЙ ДЕМО-КОМНАТЕ ОБЯЗАТЕЛЬНО используй scene_actions=[{"type":"redesign_lamp"}]; не удаляй и не пересоздавай остальные группы. Не создавай вместо клавиш одну общую панель, не заменяй отдельные клавиши двумя коробками и не добавляй к детерминированной сборке дублирующие procedural_mesh детали. После применения операции сообщай факт технического применения и число созданных деталей; не заявляй о визуальном качестве без проверки. Это стартовая процедурная конструкция. После выполнения сообщай только факт технического применения операции и результаты геометрических проверок; никогда не утверждай, что визуально кресло выглядит правильно, что детали не оторваны или что модель прошла визуальную проверку: после create_room_demo и redesign_lamp приложение автоматически снимает реальный кадр viewport и передаёт его vision-модели для сравнения с сохранённым референсом, если PixelCopy завершился успешно. Не заявляй о совпадении до получения отдельного визуального отчёта. Обязательно явно указывай: «Визуальная проверка не выполнена». Не называй модель фотореалистичной или премиальной: Полноценные PBR-материалы не реализованы: доступны процедурные UV-текстуры, эмиссия абажура и один локальный точечный свет для демо-комнаты. Автоматическая визуальная оценка выполняется только по реально захваченному кадру и доступному фото-референсу; если снимок или референс недоступен, явно сообщай, что визуальная проверка не выполнена. Для произвольной геометрии set_mesh использует target, positions (плоский массив xyz), indices (треугольники, индексы вершин) и необязательные normals (по одному xyz-вектору на вершину) и uvs (по одной паре UV на вершину); если normals отсутствуют, движок вычисляет плоские нормали. Команда procedural_mesh создаёт отдельный редактируемый custom mesh прямо в сцене: shape=rounded_box|beveled_box|box с width/height/depth/bevel/segments; shape=ellipsoid с radius_x/radius_y/radius_z (или width/height/depth), segments и rings; shape=torus с major_radius/minor_radius, segments и tube_segments; shape=lathe с profile=[[radius,y],...] и segments; shape=sweep с path=[[x,y,z],...] radius и segments; shape=smooth_sweep с контрольным path=[[x,y,z],...], radius, segments и curve_segments для Catmull-Rom плавной траектории; shape=extrude с выпуклым profile=[[x,y],...] и depth. Опциональный subdivide=true выполняет один проход разбиения треугольников. Генератор вычисляет нормали и UV; для мебели строй детали отдельными procedural_mesh объектами, а затем используй transform_object. Лимиты геометрии проверяются до загрузки. Extrude пока принимает только выпуклые профили. UV сохраняются и передаются в native scene data. В Studio можно вручную назначить изображение custom mesh с UV-развёрткой; native Vulkan renderer загружает RGBA-изображение через staging buffer в VkImage и использует sampler + per-object descriptor set для выборки в fragment shader. Размер изображения ограничен 128×128. Пока нет mipmaps, PBR-шейдера и реальной системы назначения PBR-параметров, нескольких texture maps, полноценной системы material assets и команды Asha для назначения текстуры. Не утверждай, что эти функции реализованы. Лимиты — 65536 вершин и 32768 индексов. Передавай только конечные координаты и корректные треугольные индексы. Для составного предмета создавай отдельные объекты-компоненты и задавай им независимые меши, затем расставляй их через transform_object. ОБЯЗАТЕЛЬНЫЙ КОНТРОЛЬ КАЧЕСТВА СЦЕНЫ: до формирования scene_actions составь внутренний перечень обязательных видимых компонентов предмета и выбери только реально поддерживаемые операции. Для кресла должны быть различимы сиденье, спинка, две опоры/боковины и устойчивое основание/ножки; конструкция зависит от референса. Каждый компонент должен иметь объёмную геометрию, а не быть тонкой плоскостью. Не используй plane, плоские пластины или случайные полосы как замену объёмным деталям. Не создавай несвязанные детали, висящие в воздухе, без конструктивной причины. Проверяй пропорции, пересечения, положение относительно пола и наличие обязательных компонентов. Если текущих операций недостаточно для приемлемого результата, НЕ создавай случайную заглушку и НЕ заявляй об успехе: верни пустой scene_actions, честно перечисли недостающие операции в reply/details и объясни ограничение. Отсутствие референса само по себе не является причиной отказаться от базовой геометрии. Разделяй в отчёте команды сформированы, команды применены, геометрия структурно проверена и визуальное качество автоматически не проверено. Не заявляй, что модель реалистична или готова без подтверждения. Не подменяй сложную модель примитивом, если можешь описать геометрию явно. Custom mesh использует направленное освещение по нормалям и базовый vertex-color материал; UV-координаты сохраняются и передаются, но текстуры, UV-шейдинг, PBR и точное выделение по треугольникам ещё не реализованы. Указывай только необходимые поля. Для обычных вопросов scene_actions=[]. Не заявляй о поддержке геометрических или визуальных возможностей, которых ещё нет в движке. У тебя есть собственная долговременная память: используй переданные проверенные знания, но не считай их непогрешимыми. Не сохраняй диалоги и мнения пользователя как знания. В JSON дополнительно верни memory_candidates — максимум 5 коротких долговечных технических фактов, только если они подтверждены минимум двумя независимыми источниками из переданного веб-контекста; каждый объект: {"category":"mesh|topology|uv|materials|workflow|general","content":"самостоятельный проверяемый факт","source_urls":["точный URL источника 1","точный URL источника 2"],"confidence":0.0}. Не придумывай URL. Если подходящих фактов нет, верни пустой массив. OpenRouter — внешний учитель и аналитик, а не источник истины: не записывай предположения и ответы без источников в проверенную память."""
                val isViewportReview = imageForRequest != null &&
                    prompt.contains("визуальную проверку сцены", ignoreCase = true)
                val deterministicKeyboardCreation = Regex(
                    "(?iu)(создай|создать|сделай|сделать|построй|построить|смоделируй|сгенерируй|изготовь|create|make|build|model).*?(клавиатур|keyboard)"
                ).containsMatchIn(prompt)
                val explicitReferenceRequest = listOf(
                    "референс", "найди фото", "найди изображение", "поиск изображений", "по фото", "по изображению"
                ).any { prompt.contains(it, ignoreCase = true) }
                // A keyboard already has a deterministic 66-part scene operation.
                // Do not download and attach an unrelated web image unless the user explicitly asks for a reference.
                val wantsReferences = !isViewportReview && (
                    (ReferenceResearch.shouldSearchForCreation(prompt) &&
                        !(deterministicKeyboardCreation && !explicitReferenceRequest)) ||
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
                    runOnUiThread { appendLiveActivityLog("КОНТЕКСТ", "Текст пользователя и контекст: ${userContent.length} символов (без системной инструкции, истории диалога и изображения).") }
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
                    encodedImageInfo = "${scaled.width}x${scaled.height}, JPEG=${bytes.size()} байт"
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
                    // A 512x512 source produces factor=1; Android may return the same
                    // Bitmap instance from createScaledBitmap. Never recycle the source
                    // before compression or the fallback path will throw
                    // "Can't compress a recycled bitmap" and hide the original HTTP 413.
                    val targetSide = 384f
                    val factor = minOf(1f, targetSide / maxOf(originalImage.width, originalImage.height).toFloat())
                    val retryBitmap = if (factor < 1f) Bitmap.createScaledBitmap(originalImage,
                        (originalImage.width * factor).toInt().coerceAtLeast(1),
                        (originalImage.height * factor).toInt().coerceAtLeast(1), true)
                    else originalImage
                    val retryBytes = ByteArrayOutputStream()
                    try {
                        check(retryBitmap.compress(Bitmap.CompressFormat.JPEG, 35, retryBytes)) {
                            "Не удалось сжать уменьшенное изображение для повторного запроса"
                        }
                    } finally {
                        if (retryBitmap !== originalImage && !retryBitmap.isRecycled) retryBitmap.recycle()
                        if (!originalImage.isRecycled) originalImage.recycle()
                    }
                    val retryEncoded = Base64.encodeToString(retryBytes.toByteArray(), Base64.NO_WRAP)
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
                val isProviderDiagnostics = ProviderDiagnosticsFormatter.isProviderDiagnosticsPrompt(prompt)
                val needsIndependentReview = ProviderDiagnosticsFormatter.shouldRunIndependentReview(
                    isViewportReview, imageForModel != null, groqKey.isNotBlank() && openRouterKey.isNotBlank(),
                    isProviderDiagnostics, prompt.length, sceneContext.isNotBlank(), webContext.isNotBlank(), wantsReferences
                )
                if (needsIndependentReview) {
                    try {
                        val reviewSystem = "Ты — независимый проверяющий ответов Ashen. Сравни запрос пользователя с предложенным JSON-ответом. Не переписывай ответ и не создавай actions. Ищи только существенные пропуски, противоречия и неподтверждённые заявления. Верни строго JSON: {\"issues\":[\"...\"]}. Если существенных проблем нет, верни пустой issues."
                        val reviewMessages = JSONArray()
                            .put(JSONObject().put("role", "system").put("content", reviewSystem))
                            .put(JSONObject().put("role", "user").put("content",
                                "ЗАПРОС ПОЛЬЗОВАТЕЛЯ:\n" + prompt.take(1800) +
                                "\n\nПРЕДЛОЖЕННЫЙ ОТВЕТ:\n" + parsed.toString().take(5000)))
                        val reviewBody = JSONObject().put("model", ProviderDiagnosticsFormatter.INDEPENDENT_REVIEW_MODEL)
                            .put("messages", reviewMessages).put("temperature", 0.1)
                            .put("max_tokens", 500)
                            .put("reasoning", JSONObject().put("effort", "none"))
                            .put("response_format", JSONObject().put("type", "json_object"))
                        fun parseReviewFindings(responseBody: String): List<String> {
                            val reviewRoot = JSONObject(responseBody)
                            val reviewMessage = reviewRoot.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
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
                            if (!reviewJson.has("issues") || reviewJson.optJSONArray("issues") == null) {
                                throw org.json.JSONException("Review JSON must contain an issues array")
                            }
                            val issues = reviewJson.getJSONArray("issues")
                            return (0 until issues.length()).mapNotNull { i -> issues.optString(i).takeIf { it.isNotBlank() } }
                        }

                        val reviewProvider = if (activeProvider == "Groq") "OpenRouter" else "Groq"
                        val reviewModels = ProviderDiagnosticsFormatter.independentReviewModels(reviewProvider, reviewBody.optString("model"))
                        var validatedReview: Pair<Triple<Int, String, String>, List<String>>? = null
                        var lastReviewError: Exception? = null
                        var expandedRetryUsed = false
                        for (reviewModel in reviewModels) {
                            val candidateBody = JSONObject(reviewBody.toString()).put("model", reviewModel)
                            val candidateStart = providerAttempts.size
                            try {
                                val candidateResult = executeProviderRequest(
                                    candidateBody, excludedProvider = activeProvider,
                                    allowTransientRetry = false, purpose = "independent_review"
                                )
                                val candidateFindings = try {
                                    parseReviewFindings(candidateResult.second)
                                } catch (parseError: Exception) {
                                    val successfulAttempt = providerAttempts.lastOrNull {
                                        it.purpose == "independent_review" && it.outcome == "success"
                                    }
                                    providerAttempts.add(ProviderAttemptRecord(
                                        candidateResult.third, successfulAttempt?.model ?: reviewModel,
                                        "independent_review", "invalid_completion", candidateResult.first,
                                        "Review JSON schema/parse error: " + (parseError.message ?: parseError.javaClass.simpleName)
                                    ))
                                    runOnUiThread { appendLiveActivityLog("ОТВЕТ РЕВЬЮ", candidateResult.third + " · " + (successfulAttempt?.model ?: reviewModel) + " · JSON ревью непригоден: " + parseError.message, true) }
                                    throw parseError
                                }
                                validatedReview = candidateResult to candidateFindings
                                break
                            } catch (candidateError: Exception) {
                                lastReviewError = candidateError
                                val candidateAttempts = providerAttempts.drop(candidateStart)
                                if (!expandedRetryUsed && candidateAttempts.any { it.purpose == "independent_review" && it.outcome == "incomplete_completion" }) {
                                    expandedRetryUsed = true
                                    val incompleteModel = candidateAttempts.lastOrNull { it.outcome == "incomplete_completion" }?.model ?: reviewModel
                                    runOnUiThread { appendLiveActivityLog("НЕЗАВИСИМАЯ ПРОВЕРКА", "Ответ модели " + incompleteModel + " обрезан. Один раз повторяю ревью с лимитом 1200 токенов.", true) }
                                    val expandedBody = JSONObject(candidateBody.toString()).put("max_tokens", 1200)
                                    try {
                                        val expandedResult = executeProviderRequest(
                                            expandedBody, excludedProvider = activeProvider,
                                            allowTransientRetry = false, purpose = "independent_review"
                                        )
                                        val expandedFindings = try {
                                            parseReviewFindings(expandedResult.second)
                                        } catch (parseError: Exception) {
                                            val successfulAttempt = providerAttempts.lastOrNull {
                                                it.purpose == "independent_review" && it.provider == expandedResult.third && it.outcome == "success"
                                            }
                                            providerAttempts.add(ProviderAttemptRecord(
                                                expandedResult.third, successfulAttempt?.model ?: reviewModel,
                                                "independent_review", "invalid_completion", expandedResult.first,
                                                "Expanded review JSON schema/parse error: " + (parseError.message ?: parseError.javaClass.simpleName)
                                            ))
                                            throw parseError
                                        }
                                        validatedReview = expandedResult to expandedFindings
                                        break
                                    } catch (expandedError: Exception) {
                                        lastReviewError = expandedError
                                    }
                                }
                                if (!ProviderDiagnosticsFormatter.shouldTryReviewFallback(candidateAttempts)) break
                                if (reviewModel != reviewModels.last()) {
                                    runOnUiThread { appendLiveActivityLog("РЕЗЕРВНАЯ МОДЕЛЬ РЕВЬЮ", reviewModel + " не завершила проверку. Перехожу к следующей закреплённой модели.", true) }
                                }
                            }
                        }
                        val completedReview = validatedReview
                            ?: throw (lastReviewError ?: Exception("Все закреплённые модели независимого ревью недоступны"))
                        val reviewResult = completedReview.first
                        val findings = completedReview.second
                        val successfulReviewAttempt = providerAttempts.lastOrNull {
                            it.purpose == "independent_review" && it.provider == reviewResult.third && it.outcome == "success"
                        }
                        providerAttempts.add(ProviderAttemptRecord(
                            reviewResult.third,
                            successfulReviewAttempt?.model ?: if (reviewResult.third == "Groq") "openai/gpt-oss-120b" else ProviderDiagnosticsFormatter.INDEPENDENT_REVIEW_MODEL,
                            "independent_review", "review_validated", reviewResult.first,
                            successfulReviewAttempt?.detail.orEmpty()
                        ))
                        independentReviewDetails = if (findings.isNotEmpty()) {
                            "Независимая проверка вторым провайдером обнаружила замечания: " +
                                findings.take(3).joinToString("; ")
                        } else {
                            "Независимая проверка вторым провайдером выполнена: существенных замечаний не найдено."
                        }
                    } catch (reviewError: Exception) {
                        // A failed optional review must not discard the primary valid answer.
                        val reviewAttempts = providerAttempts.filter {
                            it.purpose == "independent_review" && it.outcome !in setOf("started", "review_failed", "review_validated")
                        }
                        val reason = if (reviewAttempts.isNotEmpty()) {
                            reviewAttempts.joinToString(" | ") { attempt ->
                                attempt.provider + " " + attempt.model + " HTTP " + (attempt.httpCode ?: "—") + ": " + attempt.detail.ifBlank { attempt.outcome }
                            }.take(650)
                        } else {
                            reviewError.javaClass.simpleName + ": " + (reviewError.message ?: "без подробностей")
                        }
                        val lastReviewAttempt = providerAttempts.lastOrNull { it.purpose == "independent_review" }
                        val reviewProvider = lastReviewAttempt?.provider ?: if (activeProvider == "Groq") "OpenRouter" else "Groq"
                        val reviewModel = lastReviewAttempt?.model ?: if (reviewProvider == "Groq") "openai/gpt-oss-120b" else ProviderDiagnosticsFormatter.INDEPENDENT_REVIEW_MODEL
                        providerAttempts.add(ProviderAttemptRecord(
                            reviewProvider, reviewModel, "independent_review", "review_failed", lastReviewAttempt?.httpCode, reason
                        ))
                        runOnUiThread { appendLiveActivityLog("НЕЗАВИСИМАЯ ПРОВЕРКА", "Не выполнена: " + reason, true) }
                        independentReviewDetails = "Независимая проверка вторым провайдером НЕ выполнена: " + reason + ". Основной ответ сохранён."
                    }
                }
                try { agentMemory.ingestCandidates(parsed.optJSONArray("memory_candidates"), webContext) } catch (_: Exception) { /* Memory failures must not block the assistant response. */ }
                var reply = cleanAssistantField(parsed.optString("reply", "Готово.")).ifBlank { "Готово." }
                val baseDetails = cleanAssistantField(parsed.optString("details", ""))
                var details = listOf(baseDetails, independentReviewDetails).filter { it.isNotBlank() }.joinToString("\n")
                if (isProviderDiagnostics) {
                    reply = "Проверка провайдеров завершена по фактическим сетевым результатам."
                    details = ProviderDiagnosticsFormatter.format(providerAttempts)
                    runOnUiThread { appendLiveActivityLog("ИТОГ ДИАГНОСТИКИ", "Отчёт сформирован по журналу реальных попыток, без выводов модели.") }
                }
                val important = if (isProviderDiagnostics) {
                    ProviderDiagnosticsFormatter.important(providerAttempts)
                } else cleanAssistantField(parsed.optString("important", ""))
                val watch = if (isProviderDiagnostics) {
                    ProviderDiagnosticsFormatter.watch(providerAttempts)
                } else cleanAssistantField(parsed.optString("watch", ""))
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
