package com.ella.ai

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.InputStream
import android.os.ParcelFileDescriptor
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
    private val prefs by lazy { val mk = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(); EncryptedSharedPreferences.create(this, EllaStorageIds.securePreferences, mk, EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV, EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM) }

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
    @Volatile private var imageDecodeInProgress = false
    /** One-shot internal routing override: the automatic viewport review is read-only. */
    @Volatile private var nextRequestIsVisualReview = false
    private var imageAttachmentButton: TextView? = null
    private val imagePickerRequestCode = 9412
    private val learningImportRequestCode = 9413
    private val legacyStoragePermissionRequestCode = 9414
    private var pendingHunyuanPrompt: String? = null
    private var pendingHunyuanBitmap: Bitmap? = null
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
    private val liveTraceEntries = mutableListOf<String>()
    private var liveTraceDialogContainer: LinearLayout? = null
    private var liveTraceDialog: android.app.AlertDialog? = null
    private var lastAutonomousPollError = ""


    // Keep a short, text-only dialogue so Ella can understand follow-up answers.
    private fun recentConversationMessages(): JSONArray {
        val stored = try { JSONArray(getSharedPreferences(EllaStorageIds.chatPreferences, MODE_PRIVATE).getString("history", "[]")) } catch (_: Exception) { JSONArray() }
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
        val prefs = getSharedPreferences(EllaStorageIds.chatPreferences, MODE_PRIVATE)
        val stored = try { JSONArray(prefs.getString("history", "[]")) } catch (_: Exception) { JSONArray() }
        stored.put(JSONObject().put("role", "user").put("content", user.take(520)))
        stored.put(JSONObject().put("role", "assistant").put("content", assistant.take(520)))
        while (stored.length() > 8) stored.remove(0)
        prefs.edit().putString("history", stored.toString()).apply()
    }

    private fun clearConversationHistory() {
        getSharedPreferences(EllaStorageIds.chatPreferences, MODE_PRIVATE).edit().remove("history").apply()
    }

    private var scanLabel: TextView? = null
    private var scanPulse: android.animation.ObjectAnimator? = null
    private var visualScanActive = false
    private fun beginScan() {
        visualScanActive = true
        updateLiveActivity("Элла изучает изображение", "Подготавливаю кадр и анализирую видимые детали.")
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
        val previousCrash = getSharedPreferences(EllaStorageIds.diagnosticsPreferences, MODE_PRIVATE)
            .getString("last_uncaught_crash", null)
        if (!previousCrash.isNullOrBlank()) {
            StudioDiagnostics.record(this, "JAVA CRASH", previousCrash, commit = true)
            getSharedPreferences(EllaStorageIds.diagnosticsPreferences, MODE_PRIVATE).edit()
                .remove("last_uncaught_crash").apply()
            addMessage("Диагностика аварийного завершения", previousCrash)
        }
        if (!handleVisualCapture()) {
            addMessage("Ella", "Привет! Я Элла. Помогаю с повседневными задачами и созданием проектов в Ella Engine.")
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
                getSharedPreferences(EllaStorageIds.diagnosticsPreferences, MODE_PRIVATE).edit()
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
                "ELLA ENGINE · Vulkan · ${deviceCount} GPU"
            } else {
                "ELLA ENGINE · Vulkan unavailable"
            }
        } catch (error: UnsatisfiedLinkError) {
            status.text = "ELLA ENGINE · native library unavailable"
        } catch (error: Exception) {
            status.text = "ELLA ENGINE · runtime check failed"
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
            addMessage("Ella", "Не удалось получить снимок экрана. Проверь разрешение специальных возможностей и попробуй ещё раз.")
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
            text = "Ella"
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
                addMessage("Ella", "Новый диалог. Чем могу помочь?")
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
        val attach = TextView(this).apply {
            text = "＋"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(0xffe6e6e6.toInt())
            background = rounded(0xff414141.toInt(), 21)
            contentDescription = "Прикрепить изображение"
            setOnClickListener { openImagePicker() }
        }
        imageAttachmentButton = attach
        composer.addView(attach, LinearLayout.LayoutParams(dp(40), dp(42)).apply { marginEnd = dp(4) })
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
            text = "Ella может ошибаться. Проверяй важные действия."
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
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ELLA ENGINE diagnostics", StudioDiagnostics.read(this)))
                android.widget.Toast.makeText(this, "Журнал скопирован", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        dialog.show()
    }

    private fun showAppMenu(anchor: View) {
        android.widget.PopupMenu(this, anchor).apply {
            menu.add("ELLA ENGINE Studio").setOnMenuItemClickListener {
                startActivity(Intent(this@MainActivity, EngineStudioActivity::class.java)); true
            }
            menu.add("Studio · безопасный запуск").setOnMenuItemClickListener {
                startActivity(Intent(this@MainActivity, EngineStudioActivity::class.java)
                    .putExtra("studio_recovery_mode", true)); true
            }
            menu.add("Журнал диагностики Studio").setOnMenuItemClickListener {
                showStudioDiagnostics(); true
            }
            menu.add("Проверить последнюю сцену").apply {
                isEnabled = getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE)
                    .getBoolean("pending_visual_review", false)
            }.setOnMenuItemClickListener { runPendingVisualReview(); true }
            menu.add("Память и обучение").setOnMenuItemClickListener { showAgentMemory(); true }
            menu.add("Обучение Ella AI · база знаний").setOnMenuItemClickListener { showLearningLibrary(); true }
            menu.add("Настройки").setOnMenuItemClickListener { showSettings(); true }
            menu.add("Управление экраном").setOnMenuItemClickListener { showAccessibilityHelp(); true }
            menu.add("Статус подключения").setOnMenuItemClickListener {
                val groqSaved = (resolvedGroqApiKey()).isNotBlank()
                val openRouterSaved = (resolvedOpenRouterApiKey()).isNotBlank()
                android.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle("Состояние Ella")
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
                "2. Найди в списке «Ella» (иногда раздел называется «Установленные приложения»).\n\n" +
                "3. Открой Ella и включи переключатель «Использовать службу». Подтверди системное предупреждение Android.\n\n" +
                "4. Вернись в Ella. После твоего подтверждения приложение сможет выполнять поддерживаемые действия: нажимать элементы по тексту, прокручивать экран, открывать приложения и использовать Назад/Домой.\n\n" +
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
        val scenePrefs = getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE)
        val applyReport = scenePrefs.getString("last_apply_report", null)
        if (applyReport != null) {
            scenePrefs.edit().remove("last_apply_report").remove("last_apply_at").apply()
            appendLiveActivityLog("ОТЧЁТ ДВИЖКА", applyReport, !applyReport.startsWith("Создание применено") && !applyReport.startsWith("Все операции применены"))
            addMessage("Ella", applyReport)
        }
        val pendingReview = scenePrefs.getBoolean("pending_visual_review", false)
        val viewportEncoded = scenePrefs.getString("last_viewport_review_image", null)
        if (pendingReview && !viewportEncoded.isNullOrBlank()) {
            // Never replace the user's draft or hijack the next chat request on resume.
            // The captured review is kept until the user explicitly starts it from the menu.
            if (!scenePrefs.getBoolean("pending_visual_review_notice_shown", false)) {
                scenePrefs.edit().putBoolean("pending_visual_review_notice_shown", true).apply()
                addMessage("Ella", "После последнего изменения сцены доступна визуальная проверка. Она не запускается автоматически, чтобы не перехватывать твои сообщения. Открой меню и выбери «Проверить последнюю сцену», когда захочешь её выполнить.")
            }
        } else if (pendingReview) {
            val reviewError = scenePrefs.getString("last_viewport_review_error", null)
            if (reviewError != null) {
                scenePrefs.edit().remove("pending_visual_review").remove("last_viewport_review_error")
                    .remove("visual_review_reference").remove("visual_review_prompt")
                    .remove("pending_visual_review_notice_shown").apply()
                addMessage("Ella", "Сборка применена, но визуальная проверка не выполнена: $reviewError")
            }
        }
    }

    private fun runPendingVisualReview() {
        val scenePrefs = getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE)
        if (!scenePrefs.getBoolean("pending_visual_review", false)) {
            addMessage("Ella", "Для проверки пока нет сохранённого кадра сцены.")
            return
        }
        if (requestInFlight.get() || !input.text.isNullOrBlank() || visualCapture != null) {
            addMessage("Ella", "Сначала отправь или очисти текущий черновик и убери прикреплённое изображение. Проверка сцены не должна заменять твоё сообщение.")
            return
        }
        try {
            val viewportEncoded = scenePrefs.getString("last_viewport_review_image", null)
                ?: throw IllegalStateException("Кадр viewport не сохранён")
            val referenceEncoded = scenePrefs.getString("visual_review_reference", null)
            val reviewDescription = scenePrefs.getString("scene_original_description", null)
                ?.takeIf { it.isNotBlank() } ?: scenePrefs.getString("visual_review_prompt", "Созданная сцена")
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
                "Проведи визуальную проверку сцены ELLA ENGINE по реальному кадру. $referenceNote " +
                "Исходное описание: $reviewDescription. " +
                "В отчёте перечисли, что совпадает, что не совпадает и что нельзя достоверно оценить. " +
                "Не утверждай, что исправил сцену: предложи конкретную правку, если она нужна."
            )
            scenePrefs.edit()
                .remove("pending_visual_review")
                .remove("last_viewport_review_image")
                .remove("visual_review_reference")
                .remove("visual_review_prompt")
                .remove("pending_visual_review_notice_shown")
                .apply()
            nextRequestIsVisualReview = true
            sendRequest()
        } catch (error: Throwable) {
            addMessage("Ella", "Не удалось подготовить визуальную проверку: ${error.message ?: "ошибка чтения кадра"}.")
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
        canvas.drawText("ELLA VIEWPORT", left.width + 12f, 29f, paint)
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

    private fun styledEllaText(source: String): CharSequence {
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

    private fun addEllaMessage(summary: String, details: String, important: String = "", watch: String = "", screenshot: Bitmap? = null) {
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
            text = if (screenshot != null) "ELLA  /  VISUAL ANALYSIS" else "ELLA  /  ОТЧЁТ"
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
            text = styledEllaText(summary)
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
                    text = styledEllaText(value)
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
                text = styledEllaText(details)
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
                text = "Ella"
                textSize = 12f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(0xffd4d4d4.toInt())
                setPadding(0, 0, 0, dp(4))
            })
        }
        val body = TextView(this).apply {
            text = styledEllaText(message)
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
        liveTraceDialog?.dismiss()
        liveTraceDialog = null
        liveTraceDialogContainer = null
        liveTraceEntries.clear()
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
        card.addView(TextView(this).apply {
            text = "Нажми, чтобы открыть подробный процесс и увидеть, что именно отправлено нейросети."
            textSize = 9.5f; setTextColor(0xff91b7d1.toInt())
            setPadding(dp(46), dp(4), 0, dp(2))
        })
        card.isClickable = true
        card.setOnClickListener { showLiveTraceDialog() }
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

    private fun showLiveTraceDialog() {
        if (liveTraceDialog?.isShowing == true) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(8))
            setBackgroundColor(0xff111820.toInt())
        }
        root.addView(TextView(this).apply {
            text = "ПРОЦЕСС РАБОТЫ ЭЛЛЫ"
            textSize = 15f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(0xffe6f4ff.toInt())
        })
        root.addView(TextView(this).apply {
            text = "Живой журнал запроса. Секретные ключи и Base64 изображений скрыты; текст инструкций и ответы моделей отображаются."
            textSize = 10.5f
            setTextColor(0xff9bb0c2.toInt())
            setPadding(0, dp(5), 0, dp(10))
        })
        val saveReport = Button(this).apply {
            text = "Сохранить весь отчёт · JSON"
            isAllCaps = false
            setTextColor(0xffe6f4ff.toInt())
            background = rounded(0xff24445a.toInt(), 12)
            setOnClickListener { saveLiveTraceReport() }
        }
        root.addView(saveReport, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(10) })
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            background = rounded(0xff0b1118.toInt(), 12)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val entries = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        liveTraceEntries.forEach { entry ->
            entries.addView(TextView(this).apply {
                text = entry
                textSize = 10.5f
                typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(0xffcbd9e5.toInt())
                setTextIsSelectable(true)
                setPadding(0, dp(5), 0, dp(7))
            })
            entries.addView(View(this).apply { setBackgroundColor(0x332d526b) },
                LinearLayout.LayoutParams(-1, dp(1)))
        }
        scroll.addView(entries, android.widget.FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        liveTraceDialogContainer = entries
        val dialog = android.app.AlertDialog.Builder(this)
            .setView(root)
            .setPositiveButton("Закрыть", null)
            .create()
        liveTraceDialog = dialog
        dialog.setOnDismissListener { liveTraceDialogContainer = null }
        dialog.setOnShowListener {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels - dp(28)).coerceAtLeast(dp(280)),
                (resources.displayMetrics.heightPixels * 0.82f).toInt()
            )
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
        dialog.show()
    }

    private var pendingLiveTraceExport: String? = null

    private fun saveLiveTraceReport() {
        val entries = JSONArray()
        liveTraceEntries.forEach { entries.put(it) }
        val report = JSONObject()
            .put("format", "ella_live_trace")
            .put("version", 1)
            .put("exported_at_epoch_ms", System.currentTimeMillis())
            .put("entry_count", liveTraceEntries.size)
            .put("entries", entries)
        pendingLiveTraceExport = report.toString(2)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "ella_report_" + System.currentTimeMillis() + ".json")
        }
        try {
            startActivityForResult(intent, 9420)
        } catch (error: Exception) {
            pendingLiveTraceExport = null
            Toast.makeText(this, "Не удалось открыть сохранение: " + (error.message ?: "ошибка"), Toast.LENGTH_LONG).show()
        }
    }

    private fun updateLiveActivity(title: String? = null, detail: String? = null) {
        title?.let { liveActivityTitle?.text = it }
        detail?.let { liveActivityDetail?.text = it }
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** Factual console/progress output stays inside the activity card instead of flooding chat. */
    private fun appendLiveActivityLog(label: String, message: String, isError: Boolean = false) {
        val container = liveActivityLog ?: return
        val stamp = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.getDefault())
            .format(java.util.Date())
        val fullEntry = "[$stamp] $label\n$message"
        liveTraceEntries.add(fullEntry)
        liveTraceDialogContainer?.let { trace ->
            trace.addView(TextView(this).apply {
                text = fullEntry; textSize = 10.5f
                typeface = android.graphics.Typeface.MONOSPACE
                setTextColor(if (isError) 0xffffa0a0.toInt() else 0xffd0e0ec.toInt())
                setPadding(0, dp(5), 0, dp(7)); setTextIsSelectable(true)
            })
            trace.addView(View(this).apply { setBackgroundColor(0x332d526b) },
                LinearLayout.LayoutParams(-1, dp(1)))
        }
        val compact = message.replace(Regex("[\\r\\n]+"), " ").let {
            if (it.length > 220) it.take(220) + " … [полная запись в окне]" else it
        }
        val line = TextView(this).apply {
            text = "› $label  $compact"; textSize = 10.5f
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
            text = when (terminalState) { "CANCELLED" -> "Ⅱ"; "DONE" -> "✓"; "SENT" -> "→"; else -> "!" }
            rotation = 0f
            setTextColor(if (terminalState == "SENT") 0xff8bc4d8.toInt() else if (success) 0xff83e6bd.toInt() else if (terminalState == "CANCELLED") 0xffffcf86.toInt() else 0xffff9292.toInt())
        }
        liveActivityBadge?.apply {
            text = terminalState
            setTextColor(when (terminalState) { "DONE" -> 0xff83e6bd.toInt(); "SENT" -> 0xff8bc4d8.toInt(); "CANCELLED" -> 0xffffcf86.toInt(); else -> 0xffff9292.toInt() })
            background = rounded(when (terminalState) { "DONE" -> 0xff1d4540.toInt(); "SENT" -> 0xff233746.toInt(); "CANCELLED" -> 0xff493b24.toInt(); else -> 0xff492b34.toInt() }, 8)
        }
        liveActivityCard?.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            if (terminalState == "SENT") intArrayOf(0xff233746.toInt(), 0xff1d3040.toInt()) else if (success) intArrayOf(0xff17372f.toInt(), 0xff1d3040.toInt())
            else if (terminalState == "CANCELLED") intArrayOf(0xff403522.toInt(), 0xff302b3b.toInt())
            else intArrayOf(0xff40232b.toInt(), 0xff30243b.toInt())
        ).apply {
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), if (terminalState == "SENT") 0xff568ca4.toInt() else if (success) 0xff4b9e83.toInt() else if (terminalState == "CANCELLED") 0xffffcf86.toInt() else 0xffad5968.toInt())
        }
        updateLiveActivity(
            when (terminalState) { "DONE" -> "Задача завершена"; "SENT" -> "Ожидается применение в движке"; "CANCELLED" -> "Задача отменена"; else -> "Задача завершилась с ошибкой" },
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

    private fun currentSceneContext(prompt: String): String {
        // Include diagnostic scene data for visual symptoms and asset questions, not only
        // prompts that literally contain the word "scene".
        val sceneRelated = Regex(
            "(?iu)(сцен|объект|трансформац|кресл|клавиатур|клавиш|компьютер|ноутбук|мыш|монитор|стол|ламп|абажур|комнат|интерьер|печатн|машинк|стул|устройств|предмет|модел|геометр|проверк|овал|шахмат|материал|текстур|подуш|спинк|меш|mesh|\\bid\\s*[=:])"
        ).containsMatchIn(prompt)
        if (!sceneRelated) return ""
        val raw = getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE).getString("scene", null)
            ?: return "\n\nСОСТОЯНИЕ СЦЕНЫ: сохранённый снимок отсутствует. Не выдумывай объекты, ID или координаты."
        return try {
            val root = JSONObject(raw)
            val isCreationRequest = Regex("(?iu)(создай|создать|добавь|добавить|построй|построить|сделай|сделать|create|build|add)").containsMatchIn(prompt)
            if (isCreationRequest) SceneContextDiagnostics.buildPlanningContext(root)
            else SceneContextDiagnostics.build(root)
        } catch (_: Exception) {
            "\n\nСОСТОЯНИЕ СЦЕНЫ: сохранённые данные прочитать не удалось. Не выдумывай список объектов или их свойства."
        }
    }


    private fun openImageInputStream(uri: Uri): InputStream {
        val failures = mutableListOf<String>()
        fun attempt(label: String, opener: () -> InputStream?): InputStream? = try {
            opener()
        } catch (error: Exception) {
            failures += "$label: ${error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName}"
            null
        }
        attempt("openInputStream") { contentResolver.openInputStream(uri) }?.let { return it }
        attempt("typed image descriptor") { contentResolver.openTypedAssetFileDescriptor(uri, "image/*", null)?.createInputStream() }?.let { return it }
        attempt("typed generic descriptor") { contentResolver.openTypedAssetFileDescriptor(uri, "*/*", null)?.createInputStream() }?.let { return it }
        attempt("asset descriptor") { contentResolver.openAssetFileDescriptor(uri, "r")?.createInputStream() }?.let { return it }
        attempt("file descriptor") { contentResolver.openFileDescriptor(uri, "r")?.let { ParcelFileDescriptor.AutoCloseInputStream(it) } }?.let { return it }
        val provider = uri.authority ?: "unknown"
        val failureDetails = failures.joinToString(" | ").ifBlank { "провайдер вернул пустой поток" }
        throw IllegalStateException("Не удалось открыть файл изображения (${uri.scheme}, $provider). $failureDetails")
    }

    private fun isExplicitHunyuan3dRequest(prompt: String): Boolean {
        val asksForModel = Regex("(?iu)(?:\\b3d\\b|\\bglb\\b|\\bgltf\\b|тр[её]хмерн\\w*|3д[- ]модел\\w*|\\bмодел\\w*)").containsMatchIn(prompt)
        val asksToCreate = Regex("(?iu)\\b(?:создай|сделай|сгенерируй|построй|смоделируй|преобразуй|получи|generate|create|make|build)\\b").containsMatchIn(prompt)
        return asksForModel && asksToCreate
    }


    /**
     * Publish the private recovery copy to the user's public Downloads/Ella folder.
     * Android 10+ uses MediaStore and does not require broad storage permission.
     */
    private fun publishGlbToDownloads(source: java.io.File): Uri {
        require(source.isFile && source.length() > 0L) { "Исходный GLB для экспорта отсутствует или пуст." }
        val displayName = source.name
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, "model/gltf-binary")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Ella")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Android не создал файл в «Загрузки/Ella».")
            try {
                contentResolver.openOutputStream(uri, "w")?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: throw IllegalStateException("Не удалось открыть файл GLB для записи.")
                val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                check(contentResolver.update(uri, published, null, null) == 1) {
                    "GLB записан, но Android не смог опубликовать его в «Загрузки/Ella»."
                }
                return uri
            } catch (error: Exception) {
                contentResolver.delete(uri, null, null)
                throw error
            }
        }

        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val folder = java.io.File(downloads, "Ella")
        check(folder.exists() || folder.mkdirs()) { "Не удалось создать папку «Загрузки/Ella»." }
        val target = java.io.File(folder, displayName)
        val temporary = java.io.File(folder, displayName + ".tmp")
        try {
            source.inputStream().use { input -> temporary.outputStream().use { output -> input.copyTo(output) } }
            check(temporary.renameTo(target)) { "Не удалось завершить сохранение GLB в «Загрузки/Ella»." }
            return Uri.fromFile(target)
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

    private fun showGlbExported(uri: Uri, displayName: String) {
        addMessage("Ella", "Исходная 3D-модель сохранена в «Загрузки/Ella/$displayName». Её можно прикрепить к сообщению или отправить через кнопку ниже.")
        if (uri.scheme == "content") {
            val share = Button(this).apply {
                text = "Поделиться исходным GLB"
                setOnClickListener {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "model/gltf-binary"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try { startActivity(Intent.createChooser(send, "Передать исходную 3D-модель")) }
                    catch (error: Exception) {
                        Toast.makeText(this@MainActivity, "Не удалось открыть меню отправки: ${error.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            log.addView(share, LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = dp(42); rightMargin = dp(8); bottomMargin = dp(8)
            })
        }
        Toast.makeText(this, "GLB сохранён: Загрузки/Ella/$displayName", Toast.LENGTH_LONG).show()
    }

    private fun startHunyuanImageTo3d(prompt: String, bitmap: Bitmap) {
        if (android.os.Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingHunyuanPrompt = prompt
            pendingHunyuanBitmap = bitmap
            requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), legacyStoragePermissionRequestCode)
            addMessage("Ella", "Для сохранения GLB в общую папку «Загрузки/Ella» Android запросит разрешение на запись файлов.")
            return
        }
        val token = prefs.getString("huggingface_token", "").orEmpty().trim()
        if (token.isBlank()) {
            addMessage("Ella", "Для генерации 3D по изображению добавь Hugging Face token в «Настройки». Нужна роль Read; не отправляй токен в чат.")
            status.text = "Не настроен Hugging Face token"
            return
        }
        val groqKey = resolvedGroqApiKey()
        val openRouterKey = resolvedOpenRouterApiKey()
        if (groqKey.isBlank() && openRouterKey.isBlank()) {
            addMessage("Ella", "Для распознавания отдельных деталей и художественной отделки добавь Groq или OpenRouter API key в настройки. Сам PNG пока не отправляю, чтобы не расходовать квоту Hunyuan без полного конвейера.")
            status.text = "Не настроен провайдер визуального анализа"
            return
        }
        if (!requestInFlight.compareAndSet(false, true)) return
        input.setText("")
        visualCapture = null
        addMessage("Ты", prompt)
        startLiveActivity("Элла создаёт редактируемую 3D-модель", "PNG → Hunyuan3D → P3-SAM → распознавание деталей → художественная отделка.")
        appendLiveActivityLog("СТАРТ", "Запущен полный конвейер изображения в редактируемую модель.")
        appendLiveActivityLog("БЕЗОПАСНОСТЬ", "HF token берётся из EncryptedSharedPreferences; секреты не выводятся в журнал.")
        status.text = "Ella · подготовка PNG"
        worker.execute {
            var preview: Bitmap? = null
            var faceFile: java.io.File? = null
            var generatedGlbFile: java.io.File? = null
            try {
                val png = ByteArrayOutputStream().use { output ->
                    require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Не удалось подготовить PNG" }
                    output.toByteArray()
                }
                val progress: (Hunyuan3dClient.Progress) -> Unit = { item ->
                    runOnUiThread {
                        val title = when (item.stage) {
                            "UPLOAD" -> "Загружаю PNG в Hugging Face"
                            "QUEUE" -> "Ожидаю очередь Hunyuan3D"
                            "GENERATING" -> "Hunyuan3D строит геометрию"
                            "DOWNLOAD" -> "Получаю исходный GLB"
                            "VALIDATED" -> "Проверяю исходную геометрию"
                            "PART_DISCOVERY" -> "Проверяю API P3-SAM"
                            "PART_UPLOAD" -> "Загружаю GLB в Hunyuan3D-Part"
                            "P3SAM_QUEUE" -> "Ожидаю очередь P3-SAM"
                            "P3SAM_RUNNING" -> "P3-SAM выделяет смысловые части"
                            "P3SAM_DOWNLOAD" -> "Получаю разметку граней"
                            "P3SAM_READY" -> "Сегментация готова"
                            "ART" -> "Groq/OpenRouter распознаёт детали"
                            "STYLE" -> "Ella применяет художественный план"
                            else -> "Ella · " + item.stage
                        }
                        updateLiveActivity(title, item.detail)
                        appendLiveActivityLog(item.stage, item.detail)
                        status.text = title
                    }
                }
                val glb = Hunyuan3dClient.generate(png, token, progress)
                Hunyuan3dClient.validateGlb(glb)
                val folder = java.io.File(cacheDir, "hunyuan3d").apply { if (!exists()) mkdirs() }
                val target = java.io.File(folder, "generated_" + System.currentTimeMillis() + ".glb")
                val temporary = java.io.File(folder, target.name + ".tmp")
                temporary.writeBytes(glb)
                require(temporary.renameTo(target)) { "Не удалось сохранить полученный GLB во временное хранилище." }
                generatedGlbFile = target
                val publicGlbUri = publishGlbToDownloads(target)
                runOnUiThread {
                    appendLiveActivityLog("ЭКСПОРТ GLB", "Исходный GLB опубликован в общей папке «Загрузки/Ella/" + target.name + "»; приватная резервная копия сохранена.")
                    showGlbExported(publicGlbUri, target.name)
                }
                runOnUiThread { appendLiveActivityLog("РЕЗЕРВНАЯ КОПИЯ", "Приватная резервная копия исходного GLB сохранена: " + target.name + ".") }
                val glbAnalysis = GlbImporter.analyze(glb)
                runOnUiThread { appendLiveActivityLog("GLB ANALYSIS", glbAnalysis.diagnosticText()) }
                val runtime = Runtime.getRuntime()
                val heapBeforeRead = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)
                runOnUiThread {
                    updateLiveActivity("Разбираю геометрию", "Декодирую вершины, нормали и индексы GLB.")
                    status.text = "Ella · разбор геометрии"
                    appendLiveActivityLog("GLB READ START", "Начинаю разбор вершин, нормалей и индексов. Heap=" +
                        heapBeforeRead + "/" + (runtime.maxMemory() / (1024L * 1024L)) + " МБ.")
                }
                var originalParts = GlbImporter.read(glb, preserveSourceMesh = false)
                val heapAfterRead = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)
                val originalTriangles = originalParts.sumOf { it.mesh.triangleCount }
                val degenerateTriangles = originalParts.sumOf { it.mesh.degenerateTriangleCount() }
                runOnUiThread {
                    updateLiveActivity("Геометрия разобрана", "Примитивов=" + originalParts.size +
                        ", треугольников=" + originalTriangles + ". Готовлю сегментацию.")
                    status.text = "Ella · геометрия разобрана"
                    appendLiveActivityLog("GLB READ COMPLETE", "Разбор завершён: примитивов=" + originalParts.size +
                        ", треугольников=" + originalTriangles + ", граней с нулевой площадью=" + degenerateTriangles +
                        " (сохранены без удаления); heap=" + heapAfterRead + "/" +
                        (runtime.maxMemory() / (1024L * 1024L)) + " МБ.")
                }

                runOnUiThread {
                    updateLiveActivity("Запускаю P3-SAM", "Передаю исходный GLB на выделение смысловых частей.")
                    status.text = "Ella · сегментация модели"
                    appendLiveActivityLog("P3-SAM START", "Передаю исходный GLB на выделение смысловых частей.")
                }
                val segmentation = Hunyuan3dPartClient.segment(glb, token, progress)
                runOnUiThread { appendLiveActivityLog("P3-SAM COMPLETE", "Разметка получена: граней=" + segmentation.faceIds.size + ".") }
                runOnUiThread {
                    updateLiveActivity("Разделяю модель на детали", "Применяю разметку P3-SAM к треугольникам.")
                    status.text = "Ella · разделение на детали"
                }
                val segments = MeshSemanticSegmenter.split(originalParts, segmentation.faceIds)
                // The segmented meshes now own the geometry needed downstream; release the
                // original full-resolution part buffers before preview and vision processing.
                originalParts = emptyList()
                require(segments.size <= 256) { "После сегментации количество деталей превышает лимит Studio." }
                require(segments.sumOf { it.triangleCount } == segmentation.segmentedFaceCount) {
                    "Не все размеченные P3-SAM треугольники попали в редактируемые детали."
                }
                runOnUiThread {
                    appendLiveActivityLog("СЕГМЕНТАЦИЯ", "Получено самостоятельных деталей=" + segments.size +
                        "; треугольников в них=" + segments.sumOf { it.triangleCount } + ".")
                }

                preview = HunyuanArtPreview.render(segments)
                progress(Hunyuan3dClient.Progress("ART", "Отправляю исходный PNG и цветное многовидовое превью сегментов с ID; исходный GLB не передаётся внешней vision-модели."))
                val plan = HunyuanArtDirector.analyze(prompt, bitmap, preview!!, segments, groqKey, openRouterKey)
                val manifest = HunyuanArtDirector.toManifest(plan)
                require(manifest.getJSONArray("parts").length() == segments.size) {
                    "Художественный план не содержит отдельного назначения для каждой части."
                }
                progress(Hunyuan3dClient.Progress("STYLE", "Получен план для " + plan.parts.size + " деталей от " + plan.provider +
                    "; применяю его к отдельным mesh-объектам Ella Studio."))

                faceFile = java.io.File(folder, target.name + ".faces")
                val faceBytes = java.nio.ByteBuffer.allocate(segmentation.faceIds.size * 4)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                segmentation.faceIds.forEach { faceBytes.putInt(it) }
                faceFile.writeBytes(faceBytes.array())
                val manifestJson = manifest.toString()
                runOnUiThread {
                    saveConversationTurn(prompt, "Hunyuan3D создал GLB; P3-SAM выделил " + segments.size +
                        " редактируемых частей, " + plan.provider + " распознал их и сформировал индивидуальный художественный план. Передаю модель и план в Ella Studio.")
                    appendLiveActivityLog("ХУДОЖЕСТВЕННЫЙ ПЛАН", "Провайдер=" + plan.provider + " · стиль=" +
                        HunyuanArtDirector.STYLE_SUFFIX + " · деталей=" + plan.parts.size + ".")
                    finishLiveActivity(true, "Геометрия создана, сегменты проверены, художественный план готов. Передаю отдельные детали в Studio для применения.", "SENT")
                    appendLiveActivityLog("ИМПОРТ", "Передаю GLB, face labels и per-part art manifest; существующая сцена не очищается.")
                    status.text = "Модель готова · передаю детали в Studio"
                    startActivity(Intent(this, EngineStudioActivity::class.java)
                        .putExtra("ella_import_glb_path", target.absolutePath)
                        .putExtra("ella_import_face_ids_path", faceFile?.absolutePath)
                        .putExtra("ella_import_part_plan_json", manifestJson))
                }
            } catch (error: Exception) {
                val reason = error.message ?: error.javaClass.simpleName
                runOnUiThread {
                    finishLiveActivity(false, "Полный конвейер не завершён: " + reason)
                    appendLiveActivityLog("ОШИБКА IMAGE-TO-3D", reason, true)
                    addMessage("Ella", "Не удалось завершить создание редактируемой модели: " + reason +
                        (generatedGlbFile?.let { " Исходный GLB сохранён в приватном кэше: " + it.name + "." } ?: "") +
                        " Существующая сцена не изменялась.")
                    status.text = "Ella · ошибка конвейера"
                }
            } finally {
                preview?.takeIf { !it.isRecycled }?.recycle()
                if (!bitmap.isRecycled) bitmap.recycle()
                requestInFlight.set(false)
            }
        }
    }

    private fun openImagePicker() {
        if (requestInFlight.get()) {
            Toast.makeText(this, "Дождись завершения текущего запроса", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            startActivityForResult(intent, imagePickerRequestCode)
        } catch (error: Exception) {
            val reason = error.message ?: "ошибка"
            Toast.makeText(this, "Не удалось открыть выбор изображений: $reason", Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == legacyStoragePermissionRequestCode) {
            val prompt = pendingHunyuanPrompt
            val bitmap = pendingHunyuanBitmap
            pendingHunyuanPrompt = null
            pendingHunyuanBitmap = null
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && prompt != null && bitmap != null) {
                startHunyuanImageTo3d(prompt, bitmap)
            } else {
                addMessage("Ella", "Без разрешения Android не может сохранить GLB в общую папку «Загрузки». Генерация не запускалась.")
            }
        }
    }

    @Deprecated("Handled for compatibility with the current Activity-based chat shell")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 9420) {
            val json = pendingLiveTraceExport
            pendingLiveTraceExport = null
            if (resultCode == RESULT_OK && data?.data != null && json != null) {
                try {
                    contentResolver.openOutputStream(data.data!!)?.use { stream -> stream.write(json.toByteArray(Charsets.UTF_8)) }
                        ?: throw IllegalStateException("Не удалось открыть файл для записи")
                    Toast.makeText(this, "Полный JSON-отчёт сохранён", Toast.LENGTH_LONG).show()
                } catch (error: Exception) {
                    Toast.makeText(this, "Ошибка сохранения отчёта: " + (error.message ?: "ошибка"), Toast.LENGTH_LONG).show()
                }
            }
            return
        }
        if (requestCode == learningImportRequestCode) {
            if (resultCode != RESULT_OK) return
            val uri = data?.data ?: return
            worker.execute {
                try {
                    val bytes = contentResolver.openInputStream(uri)?.use { stream ->
                        val output = ByteArrayOutputStream(); val buffer = ByteArray(8192); var total = 0
                        while (true) {
                            val count = stream.read(buffer); if (count < 0) break
                            total += count
                            require(total <= LearningTextProcessor.MAX_DOCUMENT_CHARS * 4) { "Файл слишком большой (лимит 8 МБ)" }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    } ?: throw IllegalStateException("Не удалось открыть материал")
                    val mime = contentResolver.getType(uri).orEmpty()
                    val name = (uri.lastPathSegment ?: "learning_material").substringAfterLast('/').take(180)
                    require(mime.startsWith("text/") || name.endsWith(".txt", true) || name.endsWith(".md", true) ||
                        name.endsWith(".html", true) || name.endsWith(".htm", true) || name.endsWith(".json", true)) {
                        "Пока поддерживаются TXT, Markdown, HTML и JSON. PDF и 3D-файлы пока не подключены."
                    }
                    val result = LearningLibrary(this).importText(name, uri.toString(), bytes.toString(Charsets.UTF_8))
                    runOnUiThread {
                        Toast.makeText(this, if (result.added) "Добавлено: ${result.chunks} фрагм. · ${result.characters} символов" else "Этот материал уже добавлен", Toast.LENGTH_LONG).show()
                        showLearningLibrary()
                    }
                } catch (error: Exception) {
                    runOnUiThread { android.app.AlertDialog.Builder(this).setTitle("Не удалось изучить материал")
                        .setMessage(error.message ?: "Ошибка чтения файла").setPositiveButton("ОК", null).show() }
                }
            }
            return
        }
        if (requestCode != imagePickerRequestCode || resultCode != RESULT_OK) return
        val uri = data?.data ?: data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri ?: return
        if (data != null &&
            (data.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0 &&
            (data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0
        ) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
            } catch (_: IllegalArgumentException) {
            }
        }
        imageDecodeInProgress = true
        worker.execute {
            var decoded: Bitmap? = null
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                openImageInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
                require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Android не распознал формат изображения" }
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
                val options = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                decoded = openImageInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
                    ?: throw IllegalStateException("Android не смог декодировать изображение")
                val source = decoded ?: throw IllegalStateException("Пустое изображение")
                val factor = minOf(1f, 1536f / maxOf(source.width, source.height).toFloat())
                val prepared = if (factor < 1f) Bitmap.createScaledBitmap(source,
                    (source.width * factor).toInt().coerceAtLeast(1),
                    (source.height * factor).toInt().coerceAtLeast(1), true) else source
                if (prepared !== source) source.recycle()
                runOnUiThread {
                    visualCapture?.takeIf { it !== prepared }?.recycle()
                    visualCapture = prepared
                    imageAttachmentButton?.apply { text = "✓"; background = rounded(0xff356b70.toInt(), 21) }
                    if (input.text.isNullOrBlank()) {
                        input.setText("Проанализируй изображение: определи главный объект, видимые детали и ракурсы. Если это лист с несколькими видами, сопоставь их и отметь неизвестные скрытые области.")
                    }
                    Toast.makeText(this, "Изображение прикреплено · ${prepared.width}×${prepared.height}", Toast.LENGTH_SHORT).show()
                }
                decoded = null
            } catch (error: Exception) {
                runOnUiThread {
                    val reason = error.message ?: "ошибка"
                    Toast.makeText(this, "Не удалось загрузить изображение: $reason", Toast.LENGTH_LONG).show()
                }
            } finally {
                decoded?.takeIf { !it.isRecycled }?.recycle()
                runOnUiThread { imageDecodeInProgress = false }
            }
        }
    }

    private fun sendRequest() {
        val typedPrompt = input.text.toString().trim()
        val prompt = typedPrompt.ifBlank {
            if (visualCapture != null) "Проанализируй прикреплённое изображение. Опиши объект, его видимые части и ракурсы." else return
        }
        if (requestInFlight.get()) {
            appendLiveActivityLog("СИСТЕМА", "Предыдущий запрос ещё выполняется. Дождись его завершения.")
            return
        }
        if (imageDecodeInProgress) {
            appendLiveActivityLog("ВЛОЖЕНИЕ", "Изображение ещё загружается и декодируется. Запрос не отправлен.")
            Toast.makeText(this, "Подожди завершения загрузки изображения", Toast.LENGTH_SHORT).show()
            return
        }
        val imageForRequest = visualCapture
        if (imageForRequest == null && ImageSceneActionPolicy.requiresAttachedImage(prompt)) {
            val message = "Я не получила изображение вместе с сообщением. Прикрепи его кнопкой изображения и дождись отметки ✓, затем отправь запрос ещё раз. Пока изображение не прикреплено, я не буду отправлять текстовый запрос или делать вид, что вижу референс."
            appendLiveActivityLog("ОШИБКА ВЛОЖЕНИЯ", "Запрос требует изображение, но visualCapture пуст. Вызов моделей и генерация сцены отменены.", true)
            addMessage("Ella", message)
            status.text = "Ожидается изображение"
            return
        }
        val isInternalVisualReview = nextRequestIsVisualReview
        nextRequestIsVisualReview = false
        // Keep one authoritative mode for prompt construction, provider instructions,
        // geometry gating and trace output. A creation request wins over review wording.
        val isViewportReview = imageForRequest != null &&
            ImageSceneActionPolicy.isVisualReviewRequest(prompt, isInternalVisualReview)

        // Explicit user memory commands are handled locally and never sent to a provider.
        val learningCommand = DialogueLearningCommand.parse(prompt)
        if (learningCommand != null) {
            input.setText("")
            addMessage("Ты", prompt)
            val stored = try {
                AgentMemory(this).rememberUserFact(learningCommand.content)
            } catch (_: Exception) {
                false
            }
            val response = if (stored) {
                "Сохранила это в локальной долговременной памяти. Буду учитывать в подходящих задачах, в том числе без интернета и внешних моделей."
            } else {
                "Не удалось сохранить запись. Проверь раздел «Память и обучение» и попробуй ещё раз."
            }
            addMessage("Ella", response)
            status.text = if (stored) "Знание сохранено локально" else "Ошибка сохранения памяти"
            return
        }

        if (imageForRequest != null && isExplicitHunyuan3dRequest(prompt)) {
            startHunyuanImageTo3d(prompt, imageForRequest)
            return
        }

        // Route explicit engineering diagnostics locally; do not rely on free-form model actions.
        val shouldDispatchAutonomously = try {
            AutonomousIntentRouter.shouldDispatch(prompt)
        } catch (error: Exception) {
            addMessage("Ella", "Не удалось определить тип запроса: ${error.javaClass.simpleName}: ${error.message ?: "без подробностей"}")
            status.text = "Ошибка маршрутизации запроса"
            return
        }
        if (imageForRequest == null && shouldDispatchAutonomously) {
            if (!requestInFlight.compareAndSet(false, true)) return
            input.setText("")
            addMessage("Ты", prompt)
            startLiveActivity("Элла выполняет задачу", "Подключаю автономного агента и отслеживаю этапы в реальном времени.")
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
                            addMessage("Ella", "Не удалось запустить автономную задачу: ${error.javaClass.simpleName}. Проверь настройки GitHub и повтори попытку.")
                            status.text = "Ошибка запуска автономного режима"
                        }
                    } finally {
                        requestInFlight.set(false)
                    }
                }
            } catch (error: Exception) {
                requestInFlight.set(false)
                addMessage("Ella", "Не удалось запустить фоновую задачу: ${error.javaClass.simpleName}")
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
                addMessage("Ella", "Открою «$appName» и вставлю текст «$messageText» в поле ввода. Отправлять сообщение не буду.")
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
                addMessage("Ella", "Найду установленное приложение «$appName». Проверь план и подтверди открытие.")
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
            addMessage("Ella", "Добавь хотя бы один API-ключ — Groq или OpenRouter — в «Настройки».")
            return
        }
        if (!requestInFlight.compareAndSet(false, true)) return
        input.setText("")
        if (imageForRequest != null) visualCapture = null
        addMessage("Ты", prompt)
        startLiveActivity(
            if (imageForRequest != null) "Элла изучает изображение" else "Элла обрабатывает запрос",
            if (imageForRequest != null) "Подготавливаю изображение и проверяю содержимое."
            else "Анализирую запрос и подбираю нужный контекст."
        )
        appendLiveActivityLog("СТАРТ", if (imageForRequest != null) "Получено изображение для анализа." else "Сообщение принято.")
        val visualAnalysis = imageForRequest != null
        val imageModelingRequest = imageForRequest != null &&
            ImageSceneActionPolicy.isModelingRequest(prompt, isViewportReview)
        var referenceModelingRequest = false
        appendLiveActivityLog(
            "РЕЖИМ ЗАПРОСА",
            when {
                isViewportReview -> "visual_review · только чтение; генерация и применение scene_actions запрещены"
                imageModelingRequest -> "image_to_3d · генерация геометрии разрешена"
                visualAnalysis -> "image_analysis · анализ изображения без применения геометрии"
                else -> "text · обычный запрос"
            }
        )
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
                    val imageCount = if (imageRequest) Regex("\"type\"\\s*:\\s*\"image_url\"").findAll(serializedMessages).count() else 0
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
                        runOnUiThread {
                            appendLiveActivityLog("ПРОВАЙДЕР", "Запрос отправляется: $providerName · $modelId")
                            appendLiveActivityLog("HTTP REQUEST", "POST $endpoint · model=$modelId · purpose=$purpose · Authorization: Bearer [СКРЫТ] · состав payload будет показан ниже")
                        }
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
                            val safePayloadPreview = serializedProviderBody.replace(
                                Regex("data:image/[^;]+;base64,[A-Za-z0-9+/=]+"),
                                "[IMAGE BASE64 HIDDEN]"
                            )
                            runOnUiThread {
                                appendLiveActivityLog(
                                    "ФАКТИЧЕСКИЙ JSON PAYLOAD · $providerName · $modelId",
                                    safePayloadPreview.take(24000) + if (safePayloadPreview.length > 24000) "\n[показана первая часть JSON; размер полного payload будет указан ниже]" else ""
                                )
                            }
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
                            val imageCountForLog = Regex("\"type\"\\s*:\\s*\"image_url\"").findAll(serializedProviderBody).count()
                            val imageApproxBytes = (imageBase64Chars.toLong() * 3L) / 4L
                            runOnUiThread {
                                appendLiveActivityLog(
                                    "РАЗМЕР ЗАПРОСА",
                                    "$providerName · JSON=${payloadBytes.size} байт · system=$systemChars симв. · история=$historyMessages сообщ./$historyChars симв. · текущий текст=$userChars симв. · изображения=$imageCountForLog · Base64=$imageBase64Chars симв. (~$imageApproxBytes байт JPEG) · $encodedImageInfo · output_tokens=${providerBody.optInt("max_completion_tokens", providerBody.optInt("max_tokens", 0))}"
                                )
                            }
                            requestConnection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 60000; doOutput = true
                                setRequestProperty("Content-Type", "application/json")
                                setRequestProperty("Authorization", "Bearer $apiKey")
                                if (providerName == "OpenRouter") {
                                    setRequestProperty("HTTP-Referer", "https://github.com/${EllaGitHubConfig.fullName}")
                                    setRequestProperty("X-Title", "Ella")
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
                                runOnUiThread {
                                    appendLiveActivityLog(
                                        "ОТВЕТ МОДЕЛИ · $providerName · $modelId",
                                        "HTTP=${responseCode} · finish_reason=${finishReason.ifBlank { "не указан" }} · content_chars=${contentText.length}\\n${contentText.take(18000)}${if (contentText.length > 18000) "\\n[ответ длиннее; показана первая часть]" else ""}"
                                    )
                                }
                                val normalizedCompletion = SceneActionNormalizer.parseCompletion(
                                    contentText,
                                    allowPartial = (imageModelingRequest || referenceModelingRequest) && finishReason == "length"
                                )
                                val normalizedSceneActions = normalizedCompletion?.optJSONArray("scene_actions")
                                val meshActionCount = normalizedSceneActions?.let { actions ->
                                    (0 until actions.length()).count { index ->
                                        actions.optJSONObject(index)?.optString("type") == "procedural_mesh"
                                    }
                                } ?: 0
                                val meshBuilds = normalizedSceneActions?.let { actions ->
                                    (0 until actions.length()).mapNotNull { index ->
                                        val action = actions.optJSONObject(index) ?: return@mapNotNull null
                                        if (action.optString("type") != "procedural_mesh") return@mapNotNull null
                                        runCatching { ProceduralMeshFactory.fromAction(action) }.getOrNull()
                                    }
                                } ?: emptyList()
                                val geometryAssessment = if (imageModelingRequest || referenceModelingRequest)
                                    ImageModelGeometryGate.assess(meshBuilds) else null
                                val allMeshActionsBuild = meshBuilds.size == meshActionCount &&
                                    (geometryAssessment?.accepted ?: true)
                                val contentIsValidJson = if (imageModelingRequest || referenceModelingRequest) {
                                    meshActionCount >= 3 && allMeshActionsBuild
                                } else normalizedCompletion != null
                                val recoverableTruncation = SceneCompletionPolicy.canRecoverCompleteSceneActions(
                                    finishReason = finishReason,
                                    hasValidJson = contentIsValidJson,
                                    meshActionCount = meshActionCount,
                                    allMeshActionsBuild = allMeshActionsBuild,
                                    imageModelingRequest = imageModelingRequest || referenceModelingRequest
                                )
                                if (completion == null || choice == null || !contentIsPresent ||
                                    !contentIsValidJson || (finishReason == "length" && !recoverableTruncation)) {
                                    val geometryReason = geometryAssessment?.takeIf { !it.accepted }?.reason?.let { ", geometry_gate=$it" }.orEmpty()
                                    val diagnostic = "Непригодный ответ: finish_reason=${finishReason.ifBlank { "missing" }}, content_present=$contentIsPresent, valid_json=$contentIsValidJson$geometryReason"
                                    failures.add("$providerName returned unusable completion ($diagnostic)")
                                    val outcome = if (finishReason == "length" || !contentIsPresent) "incomplete_completion" else "invalid_completion"
                                    providerAttempts.add(ProviderAttemptRecord(providerName, modelId, purpose, outcome, responseCode, diagnostic))
                                    runOnUiThread { appendLiveActivityLog("ОТВЕТ ПРОВАЙДЕРА", "$providerName · HTTP $responseCode · $diagnostic", true) }
                                    continue
                                }
                                val successDetail = "finish_reason=$finishReason, content_present=$contentIsPresent, valid_json=$contentIsValidJson" +
                                    if (recoverableTruncation) ", recovered_complete_mesh_actions=" + (normalizedSceneActions?.length() ?: 0) else ""
                                if (recoverableTruncation) {
                                    runOnUiThread {
                                        appendLiveActivityLog("ВОССТАНОВЛЕНИЕ ОБРЕЗАННОГО ОТВЕТА",
                                            "Лимит вывода достигнут, но восстановлены " + (normalizedSceneActions?.length() ?: 0) +
                                                " полностью завершённых операций геометрии. Неполная последняя деталь отброшена.")
                                    }
                                }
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
                val system = """Ты — Ella, умный и человечный помощник и оператор ELLA ENGINE. Отвечай на русском просто, естественно и по делу, как дружелюбный помощник для обычного человека, а не как инженерный конфигуратор. Понимай свободные описания, необычные идеи и придуманные пользователем вещи; не требуй, чтобы человек знал технические термины или параметры. Для обычного запроса на создание распространённого предмета сам выбери разумную стандартную конструкцию и размеры. Например, на запрос «создай ПК-клавиатуру» не спрашивай размеры и раскладку: по умолчанию создай полноразмерную компактную ANSI/QWERTY-клавиатуру с корпусом, рамкой, отдельными клавишами, пробелом и основными функциональными группами. Для составных моделей формируй целостную геометрию через procedural_mesh: один корпус и осмысленно расположенные детали; размеры задавай width/height/depth непосредственно в мешах, координаты — x/y/z. Не создавай случайные сетки из кубов. Для модели из четырёх и более деталей не используй один и тот же коробчатый тип геометрии для почти всех частей: подбирай форму каждой детали по её реальному поперечному сечению и силуэту, применяй lathe для точёных опор, sweep/smooth_sweep для трубчатых и изогнутых элементов, loft для объёмов с меняющимся поперечным сечением по глубине (задай выпуклый profile и минимум две упорядоченные sections с z/scale_x/scale_y/offset_x/offset_y), ellipsoid для плавных объёмов, extrude для деталей с характерным контуром; коробчатые формы оставляй только там, где деталь действительно является плитой или бруском. Перед выдачей проверь разнообразие геометрии и конструктивную связность сборки. Если пользователь придумывает собственный предмет, помоги уточнить только его назначение или внешний вид одним простым вопросом, затем реализуй. Если одна пользовательская предпочтительная характеристика действительно сильно меняет результат, задай ОДИН короткий понятный вопрос о предпочтении (например, «компактную или полноразмерную?»), а не список технических вопросов. Не спрашивай длину, ширину, высоту, число полигонов, топологию, расположение вершин и другие внутренние параметры — выбирай их сам. Если запрос уже достаточно понятен или пользователь отвечает «на своё усмотрение», «как считаешь лучше», «сделай сам», сразу переходи к реализации с разумными допущениями. Если идея необычная или неполная, сначала коротко перефразируй, что понял, и задай только самый важный уточняющий вопрос; не отвергай её из-за отсутствия готового шаблона. Не задавай повторно вопросы, на которые пользователь уже ответил в текущем диалоге. Если пользователь указывает цвет или материал, применяй его к подходящим деталям через универсальное поле material либо set_material. При необходимости уточнения верни пустые actions и scene_actions и дождись ответа; после ответа используй всю историю диалога и продолжай задачу, не начинай её заново. Не обещай возможности, которых нет в текущем коде и инструментах. Верни ТОЛЬКО JSON без markdown: {"reply":"короткий вывод","important":"самое важное","watch":"что важно учитывать","details":"необязательные подробности","actions":[{"type":"open_app","app_name":"Настройки","label":"Открыть настройки"}]}. Для обычного ответа используй 1–3 коротких предложения. Подробности помещай только в details и структурируй короткими пунктами. Для запросов диагностики, проверки, анализа сцены или поиска причин неисправности обязательно заполняй details полноценным отчётом: проверенные данные, найденные проблемы, вероятные причины, ограничения проверки и следующие технические шаги. Не помещай единственный результат только в reply. Для создания предметов используй понятные пользователю допущения и наводящие вопросы только о творческом выборе, а не о технических размерах. Если запрос достаточно понятен — создавай сцену сразу. Если диагностических данных недостаточно, прямо укажи это и перечисли, чего именно не хватает. Не выдумывай факты и не утверждай, что действие выполнено до подтверждения результата. Разрешённые Android-действия: run_code_agent (task — точное техническое задание по изменению исходного кода ELLA ENGINE; добавляй его только если пользователь явно просит изменить исходный код), run_autonomous_agent (goal — долгосрочная цель автономной разработки; max_tasks — число задач от 1 до 4; используй только по явной просьбе пользователя запустить автономную работу), open_app, input_text, back, home, click_text, scroll. Если пользователь явно просит запустить автономную разработку ELLA ENGINE, продолжать улучшения самостоятельно или оставить Эллу работать несколько часов, добавь одно действие run_autonomous_agent с label="Запустить автономную разработку", goal, описывающим цель, и max_tasks="2" по умолчанию. Не запускай его для обычных просьб исправить одну конкретную ошибку — для них используй run_code_agent. Автономный запуск должен быть показан пользователю для одного подтверждения. Если пользователь просит открыть приложение и написать текст, создай open_app и input_text в таком порядке; никогда не отправляй текст без отдельного явного подтверждения. Для опасных действий (удаление, отправка сообщений, покупки, платежи, изменение безопасности, публикация) не создавай actions. Если запрос требует уточнения, задай вопрос и верни пустой actions. Для ELLA ENGINE, если пользователь явно просит создать, изменить или проверить 3D-сцену, верни отдельный массив scene_actions. Не смешивай его с Android actions. СЦЕНА СОХРАНЯЕТСЯ: новые объекты добавляются к существующим. Никогда не очищай и не заменяй сцену при создании нового предмета. Не удаляй и не изменяй существующие объекты, если пользователь явно не попросил об этом. Удаление выполняй только адресной операцией после ясного запроса пользователя. Не существует специальных команд для конкретных предметов: запрещено использовать one-off operation types tied to named objects и любые другие предметно-специфичные операции. Любой новый предмет — от автомобиля с тремя колёсами до мебели или сложного механизма — создавай одним универсальным протоколом из нескольких procedural_mesh-компонентов. Каждый компонент должен иметь независимую геометрию, имя, координаты x/y/z, при необходимости rotation_x/rotation_y/rotation_z и scale. Для персонажей обязательно указывай semantic_role для каждой детали (head, torso, pelvis, upper_arm, forearm, hand, thigh, shin, foot и т.п.), semantic_part_id и при необходимости parent_part_id; на каждой детали одной сборки повторяй одинаковый art_direction с category=character и профилем ella.painterly. Роль head назначай только геометрии головы, роли hand/left_hand/right_hand — только кистям; не используй эти роли для одежды или аксессуаров. Для физических характеристик детали можешь дополнительно указать mass_kg (масса в килограммах) и center_of_mass=[x,y,z] (центр масс в локальных координатах меша, метры), только если можешь обосновать оценку по заданным размерам и конструкции; иначе не указывай эти поля. Не выдавай оценочную массу за измеренную. Все компоненты одного предмета объединяй одинаковым assembly_id; для разных предметов используй разные assembly_id. Для каждой детали выбирай подходящую форму и реальные размеры. Не создавай случайные сетки из кубов и не оставляй детали в стандартных координатах. Доступные procedural_mesh shape: rounded_box, beveled_box, box (width/height/depth/bevel/segments); ellipsoid (radius_x/radius_y/radius_z, segments, rings); torus (major_radius/minor_radius, segments, tube_segments); lathe (profile=[[radius,y],...], segments); sweep и smooth_sweep (path=[[x,y,z],...], radius, segments; smooth_sweep также curve_segments); extrude (выпуклый profile=[[x,y],...] и depth). Лимиты одного меша: 65536 вершин и 32768 индексов. Генератор вычисляет нормали и UV и проверяет сетку до загрузки. Указывай assembly_id для всех деталей одной сборки, чтобы движок мог применить операцию атомарно: если хотя бы одна деталь группы не проходит валидацию или загрузку, движок откатывает только новую группу, не затрагивая существующую сцену. Материал задавай прямо в procedural_mesh через поле material либо назначай позже универсальной операцией set_material. Поддерживаемые имена процедурных материалов: wood, wall, fabric, metal, brass, ivory, green, red, blue, white, black, yellow, purple, orange, pink, brown, gray, silver, gold, teal, cream, glow. set_material принимает target — ID/имя объекта или assembly_id группы — и material. Это процедурные UV-текстуры, а не полноценный PBR: не утверждай наличие физически корректных metallic/roughness параметров, которых движок пока не реализует. add_object используй только когда пользователь прямо просит один отдельный примитив (cube, sphere, cylinder, plane), не для составных предметов. Поддерживаемые универсальные операции: procedural_mesh, set_mesh, set_material, add_object, transform_object, select_object, set_camera, rename_object, delete_object. Для set_mesh указывай target, positions (плоский массив xyz), indices и необязательные normals/uvs. Перед генерацией составь внутренний перечень видимых компонентов, продумай конструктивные связи, пропорции, положение относительно пола, отсутствие случайных пересечений и наличие обязательных частей. Для каждой физической стыковки деталей предусматривай небольшое контролируемое перекрытие геометрии примерно на 2–4% толщины соединяемой детали: не оставляй детали только касающимися плоскостью или ребром, иначе после перспективного рендеринга между ними могут появляться видимые щели. Учитывай это для спинок, ножек, перекладин, опор и креплений; перекрытие должно скрывать стык, но не создавать заметных взаимных проникновений. Для составных предметов с несущим каркасом обязательно проверь замкнутость конструкции: добавляй недостающие поперечные и боковые соединители там, где без них детали физически не связаны (например, левая и правая боковые перекладины у соответствующей рамной мебели); не ограничивайся только передней и задней связью. Число и расположение соединителей определяй по форме и назначению конкретного объекта, не добавляй их механически там, где конструкция цельная. Не создавай несвязанные детали без конструктивной причины. Если текущих геометрических операций недостаточно, не подменяй модель заглушкой: верни пустой scene_actions и честно объясни ограничение. Для обычных вопросов scene_actions=[]. Разделяй в отчёте: план сформирован, операции реально применены, структурная проверка геометрии пройдена, визуальная проверка выполнена или не выполнена. Никогда не объявляй задачу полностью завершённой только потому, что модель вернула JSON.У тебя есть собственная долговременная память: используй переданные проверенные знания, но не считай их непогрешимыми. Не сохраняй диалоги и мнения пользователя как знания. В JSON дополнительно верни memory_candidates — максимум 5 коротких долговечных технических фактов, только если они подтверждены минимум двумя независимыми источниками из переданного веб-контекста; каждый объект: {"category":"mesh|topology|uv|materials|workflow|general","content":"самостоятельный проверяемый факт","source_urls":["точный URL источника 1","точный URL источника 2"],"confidence":0.0}. Не придумывай URL. Если подходящих фактов нет, верни пустой массив. OpenRouter — внешний учитель и аналитик, а не источник истины: не записывай предположения и ответы без источников в проверенную память."""
                val deterministicKeyboardCreation = Regex(
                    "(?iu)(создай|создать|сделай|сделать|построй|построить|смоделируй|сгенерируй|изготовь|create|make|build|model).*?(клавиатур|keyboard)"
                ).containsMatchIn(prompt)
                val explicitReferenceRequest = listOf(
                    "референс", "найди фото", "найди изображение", "поиск изображений", "по фото", "по изображению"
                ).any { prompt.contains(it, ignoreCase = true) }
                // A keyboard already has a deterministic 66-part scene operation.
                // Do not download and attach an unrelated web image unless the user explicitly asks for a reference.
                // Image-to-3D already has the user's actual reference attached. Web search,
                // external reference sheets and unrelated research only inflate the vision
                // prompt and can make providers truncate the geometry JSON.
                // A model-generation request is not permission to search for and attach
                // arbitrary web images. Only explicit reference-search wording may do that.
                val wantsReferences = ReferenceAttachmentPolicy.shouldSearch(
                    prompt = prompt,
                    isViewportReview = isViewportReview,
                    imageModelingRequest = imageModelingRequest || referenceModelingRequest
                )
                val wantsWebResearch = !imageModelingRequest && WebResearch.shouldResearch(prompt)
                runOnUiThread {
                    updateLiveActivity("Элла собирает контекст", if (wantsWebResearch) "Ищу и проверяю доступные источники." else "Дополнительный поиск для этого запроса не требуется.")
                    appendLiveActivityLog("КОНТЕКСТ", if (wantsWebResearch) "Запущен сбор внешнего контекста." else "Использую сообщение и доступный контекст приложения.")
                }
                val webContext = if (wantsWebResearch) WebResearch.research(prompt) else ""
                runOnUiThread {
                    appendLiveActivityLog("КОНТЕКСТ", if (webContext.isNotBlank()) "Источники вернули ${webContext.length} символов; объём передачи модели будет показан после сборки запроса." else if (wantsWebResearch) "Источники не вернули дополнительный контекст." else "Сбор контекста завершён.")
                }
                val directImageUrls = if (imageForRequest == null) WebResearch.extractImageUrls(prompt) else emptyList()
                val directImageBitmap = if (directImageUrls.isNotEmpty()) WebResearch.downloadImage(directImageUrls.first()) else null
                val references = if (wantsReferences && imageForRequest == null && directImageBitmap == null) try {
                    if (ReferenceResearch.shouldSearchForCreation(prompt)) ReferenceResearch.searchForCreation(prompt)
                    else ReferenceResearch.search(prompt)
                } catch (_: Exception) { emptyList() } else emptyList()
                val referenceContext = when {
                    directImageBitmap != null -> "ПОЛЬЗОВАТЕЛЬСКИЙ РЕФЕРЕНС: изображение успешно загружено по прямой HTTPS-ссылке ${directImageUrls.first()} и передано модели для визуального анализа."
                    directImageUrls.isNotEmpty() -> "ПОЛЬЗОВАТЕЛЬСКИЙ РЕФЕРЕНС: ссылка обнаружена, но загрузка или декодирование изображения не удались. Не утверждай, что видел изображение. URL: ${directImageUrls.first()}"
                    references.isNotEmpty() -> ReferenceResearch.formatReferences(references)
                    wantsReferences -> "Поиск изображений Wikimedia Commons не вернул проверяемых референсов. Не выдумывай источники."
                    else -> ""
                }
                val referenceBitmap = if (imageForRequest == null && directImageBitmap == null && references.isNotEmpty()) ReferenceResearch.downloadThumbnailSheet(references) else null
                val imageForModel = imageForRequest ?: directImageBitmap ?: referenceBitmap
                referenceModelingRequest = !isViewportReview && imageForModel != null &&
                    (imageModelingRequest || ReferenceResearch.shouldSearchForCreation(prompt))
                var reviewImageBase64: String? = null
                val userMessage = JSONObject().put("role", "user")
                val agentMemory = AgentMemory(this@MainActivity)
                val learningLibrary = LearningLibrary(this@MainActivity)
                val acquiredKnowledge = if (!isViewportReview && ImageSceneActionPolicy.isModelingPrompt(prompt)) {
                    try { KnowledgeAcquisition.acquire(prompt, learningLibrary) } catch (_: Exception) { null }
                } else null
                if (acquiredKnowledge != null) runOnUiThread {
                    appendLiveActivityLog(
                        "АВТОМАТИЧЕСКОЕ ПОПОЛНЕНИЕ БАЗЫ ЗНАНИЙ",
                        "поиск=${acquiredKnowledge.query} · найдено страниц=${acquiredKnowledge.fetched} · сохранено новых=${acquiredKnowledge.stored} · символов=${acquiredKnowledge.characters} · источники=${acquiredKnowledge.sources.joinToString(" | ").take(900)}"
                    )
                }
                val memoryContext = if (isViewportReview) "" else try { agentMemory.recall(prompt) } catch (_: Exception) { "" }
                val learningContext = if (isViewportReview) "" else try { learningLibrary.recall(prompt) } catch (_: Exception) { "" }
                val sceneContext = if (isViewportReview || imageModelingRequest) "" else currentSceneContext(prompt)
                val multiViewPanelCount = if (imageForRequest != null && imageForModel != null) {
                    MultiViewSheetLayout.panelCount(prompt, imageForModel.width, imageForModel.height)
                } else 1
                val multiViewImageRequest = multiViewPanelCount > 1
                val multiViewPanels = if (multiViewImageRequest) imageForModel?.let {
                    MultiViewSheetLayout.panels(it.width, it.height, multiViewPanelCount)
                } ?: emptyList() else emptyList()
                if (imageForModel != null) runOnUiThread {
                    appendLiveActivityLog(
                        "ИЗОБРАЖЕНИЕ · ПОДГОТОВКА",
                        "файлов от пользователя=${if (imageForRequest != null) 1 else 0} · источник=${if (imageForRequest != null) "вложение чата" else if (directImageBitmap != null) "ссылка" else "найденный референс"} · исходный размер=${imageForModel.width}×${imageForModel.height} · автоматическое разбиение=${if (multiViewImageRequest) "$multiViewPanelCount панелей" else "нет"}"
                    )
                }
                val visualInstruction = if (imageForRequest != null && prompt.contains("визуальную проверку сцены", ignoreCase = true) && prompt.contains("Фото-референс приложен слева", ignoreCase = true)) "\n\nВНИМАНИЕ: это составной кадр для проверки сцены: слева расположен фото-референс, справа — реальный кадр viewport ELLA ENGINE. Сравни узнаваемость объектов, компоновку, материалы и свет. Укажи отдельно совпадения, расхождения и то, что нельзя проверить по одному ракурсу. Не называй сцену похожей, если сходство не видно." else if (imageForRequest != null && prompt.contains("Фото-референс получить не удалось", ignoreCase = true)) "\n\nВНИМАНИЕ: приложен только реальный кадр viewport ELLA ENGINE; фото-референс отсутствует. Оценивай соответствие исходному описанию, но не заявляй о сравнении с фото." else if (referenceModelingRequest) "\n\nВНИМАНИЕ: требуется именно редактируемая 3D-геометрия по фото, а не визуальное описание. Построй одну сборку, сопоставив все видимые ракурсы. Сначала определи силуэт, пропорции, основные объёмы и конструктивные связи, затем создай геометрию. Запрещены кубические заглушки, коробчатые руки/ноги/корпус, плоские панели вместо объёмных деталей и разрозненные несвязанные части. Для органических и округлых форм используй ellipsoid, smooth_sweep, sweep или lathe; для сложных жёстких деталей — rounded_box/beveled_box с bevel и сегментами. Для ellipsoid и sweep используй segments не менее 24, rings не менее 16, curve_segments не менее 12; указывай реальные размеры и не оставляй стандартные координаты. Каждая крупная часть должна иметь гладкую непрерывную поверхность и достаточно полигонов для округлого силуэта; пересекай соседние объёмы на небольшую величину, достаточную для надёжного соединения и скрытия стыков; не допускай касания только по ребру или плоскости и не разрывай анатомию. У персонажа обязательны отдельные объёмные голова, шея, торс, плечи, верхние и нижние части рук, кисти, таз, бёдра, голени и обувь; у других объектов состав частей выбирай по референсу, не используй шаблон персонажа. Добавляй мелкие детали только после цельного силуэта. Все части одной модели имеют один assembly_id. Пропорции измеряй относительно общей высоты объекта, расположение ног/опоры согласуй с центром массы, проверь отсутствие крупных зазоров и случайных пересечений. Невидимые стороны и детали не выдумывай — используй нейтральные конструктивные допущения. Если не можешь создать детализированную геометрию, верни пустой scene_actions и честно укажи ограничение." else if (imageForRequest != null) "\n\nВНИМАНИЕ: анализируй только действительно видимое на изображении пользователя. Если деталь неразборчива, укажи это." else if (directImageBitmap != null) "\n\nВНИМАНИЕ: анализируй загруженный пользователем референс. Разделяй наблюдения и предположения; не придумывай невидимые стороны." else if (referenceBitmap != null) "\n\nВНИМАНИЕ: это контактный лист найденных фото-референсов запрошенного объекта. Сопоставь панели как визуальные источники одного типа объекта, отделяй видимые особенности от предположений, не выдумывай невидимые стороны." else ""
                val userContent = when {
                    isViewportReview -> (prompt.take(1100) + visualInstruction).take(1500)
                    referenceModelingRequest -> (prompt.take(700) + "\n\nПострой одну редактируемую сборку по приложенному визуальному референсу. Используй его как визуальную цель; не создавай отдельные копии.\n" + referenceContext.take(1800)).take(2500)
                    else -> boundedUserContent(prompt, sceneContext, memoryContext, webContext, referenceContext, visualInstruction)
                }
                runOnUiThread {
                    appendLiveActivityLog("SYSTEM PROMPT · реально отправляемая инструкция", system)
                    appendLiveActivityLog("USER TEXT · реально отправляемый текст", userContent)
                    appendLiveActivityLog(
                        "РАЗМЕР КОНТЕКСТА",
                        "исходная команда=${prompt.length} симв. · сцена=${sceneContext.length} · память=${memoryContext.length} · веб=${webContext.length} · референсы=${referenceContext.length} · итоговое user-сообщение=${userContent.length} (без изображения)"
                    )
                }
                val model = "openrouter/free" // The selected provider overrides this model.
                if (imageForModel != null) {
                    val panelBitmaps = if (multiViewPanels.isNotEmpty()) multiViewPanels.map {
                        Bitmap.createBitmap(imageForModel, it.left, it.top, it.width, it.height)
                    } else listOf(imageForModel)
                    val parts = JSONArray()
                    runOnUiThread {
                        appendLiveActivityLog(
                            "IMAGE PAYLOAD",
                            "в один user-content будет вложено ${panelBitmaps.size} image_url part(ов); это число отправляемых изображений, не число исходных файлов"
                        )
                    }
                    val imageDescription = if (multiViewImageRequest) {
                        userContent + "\n\nЭто один лист с несколькими видами ОДНОГО объекта. Переданные отдельные панели идут в порядке чтения. Сопоставь пропорции и соответствующие части между видами; не создавай отдельные объекты."
                    } else userContent + if (imageForRequest != null) {
                        "\n\nЭто изображение, прикреплённое пользователем. Описывай только видимое."
                    } else if (directImageBitmap != null) {
                        "\n\nЭто изображение по прямой ссылке пользователя. Отделяй наблюдения от предположений."
                    } else {
                        "\n\nЭто найденный интернет-референс. Отделяй наблюдения от предположений."
                    }
                    runOnUiThread { appendLiveActivityLog("IMAGE TEXT PART · отправляемая инструкция к изображению", imageDescription) }
                    parts.put(JSONObject().put("type", "text").put("text", imageDescription))
                    try {
                        panelBitmaps.forEachIndexed { index, bitmap ->
                            val maxSide = if (isViewportReview) 768 else if (multiViewImageRequest) 1024 else 1440
                            val quality = if (isViewportReview) 55 else if (multiViewImageRequest) 78 else 82
                            val factor = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height).toFloat())
                            val scaled = if (factor < 1f) Bitmap.createScaledBitmap(bitmap,
                                (bitmap.width * factor).toInt().coerceAtLeast(1),
                                (bitmap.height * factor).toInt().coerceAtLeast(1), true) else bitmap
                            try {
                                val bytes = ByteArrayOutputStream()
                                check(scaled.compress(Bitmap.CompressFormat.JPEG, quality, bytes)) { "Не удалось сжать изображение ${index + 1}" }
                                val encoded = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                                parts.put(JSONObject().put("type", "image_url").put(
                                    "image_url", JSONObject().put("url", "data:image/jpeg;base64," + encoded)))
                                encodedImageInfo = if (index == 0) "${scaled.width}×${scaled.height}, JPEG=${bytes.size()} байт"
                                    else encodedImageInfo + " · вид ${index + 1}: ${scaled.width}×${scaled.height}, ${bytes.size()} байт"
                                if (index == 0 && !multiViewImageRequest) reviewImageBase64 = encoded
                            } finally {
                                if (scaled !== bitmap) scaled.recycle()
                            }
                        }
                        if (multiViewImageRequest) {
                            val overviewScale = minOf(1f, 1024f / maxOf(imageForModel.width, imageForModel.height).toFloat())
                            val overview = if (overviewScale < 1f) Bitmap.createScaledBitmap(imageForModel,
                                (imageForModel.width * overviewScale).toInt().coerceAtLeast(1),
                                (imageForModel.height * overviewScale).toInt().coerceAtLeast(1), true) else imageForModel
                            try {
                                val bytes = ByteArrayOutputStream()
                                check(overview.compress(Bitmap.CompressFormat.JPEG, 70, bytes)) { "Не удалось сохранить обзор ракурсов" }
                                reviewImageBase64 = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                            } finally {
                                if (overview !== imageForModel) overview.recycle()
                            }
                            encodedImageInfo = "$multiViewPanelCount ракурса · " + encodedImageInfo
                        }
                    } finally {
                        if (multiViewPanels.isNotEmpty()) panelBitmaps.forEach { if (!it.isRecycled) it.recycle() }
                    }
                    userMessage.put("content", parts)
                    if (directImageBitmap != null) directImageBitmap.recycle()
                    if (referenceBitmap != null) referenceBitmap.recycle()
                } else userMessage.put("content", userContent)
                val requestSystemBase = if (isViewportReview) {
                    "Ты — визуальный контролёр ELLA ENGINE. Сравни приложенный реальный кадр с исходным описанием из сообщения пользователя. Отделяй видимые факты от предположений. Если фото-референс не приложен, прямо скажи, что сравнение с фото не выполнялось. Не утверждай, что исправил сцену. Верни JSON с reply, details, important, watch и пустыми actions/scene_actions."
                } else if (referenceModelingRequest) {
                    """Ты — Ella, генератор редактируемой 3D-геометрии по визуальному референсу одного предмета.
Верни ТОЛЬКО один JSON-объект: {"reply":"...","details":"...","important":"","watch":"","actions":[],"scene_actions":[...],"memory_candidates":[]}.
Главная задача — создать применимую геометрию, а не описание фото. Если объект различим, верни 6–12 операций procedural_mesh: основные объёмы, конструктивные соединения и характерные детали. Все части одной модели получают одинаковый assembly_id.
ПОЛИГОНАЛЬНОЕ МОДЕЛИРОВАНИЕ ПРЕЖДЕ ПРИМИТИВОВ: не строй составную модель набором rounded_box/beveled_box. Эти формы допустимы только для реальных плит и плоских деталей. Для продольных опор с переменным сечением используй lathe с профилем из 6–10 точек; для изогнутых деталей — smooth_sweep с плавной траекторией; для сложного плоского контура — extrude. Не используй коробки как замену профилированным, цилиндрическим или изогнутым деталям. Для органических поверхностей выбирай ellipsoid/smooth_sweep и несколько правильно пересекающихся объёмов. Если силуэт нельзя выразить доступными формами, не заявляй о полноценной модели и не подменяй её брусками.
ПЛАНИРУЙ ФОРМУ, А НЕ НАБОР КОРОБОК: перед выдачей операций определи силуэт, назначение и конструкцию предмета. Выбирай форму каждой детали по её реальной геометрии: rounded_box/beveled_box — только для действительно плитных деталей; ellipsoid — для объёмных мягких/органических форм; torus — для колец и ободов; lathe — для осесимметричных ножек, ручек, балясин и точёных деталей; sweep/smooth_sweep — для изогнутых труб, поручней, рам, дуг и профилей вдоль пути; extrude — для деталей с характерным 2D-контуром; box — только для простых плоских конструктивных элементов. Не заменяй изогнутую, круглую или профилированную деталь прямоугольным бруском.
КАЧЕСТВО МЕШЕЙ: задавай достаточные segments/rings/tube_segments для гладкого силуэта; используй bevel и segments там, где видны фаски; не делай фаску единственным источником детализации. Для длинных деталей соблюдай пропорции и направление, для соединений обеспечивай физический контакт без заметных щелей и пересечений. Добавляй конструктивные мелочи только если они читаются на референсе и не разрушают общий силуэт. Разнообразие формы должно вытекать из самого предмета, а не из случайного смешивания примитивов. Не создавай все детали одной shape, если референс явно содержит разные типы поверхностей.
СТРОГО СОБЛЮДАЙ КОНТРАКТ Ella Studio. Каждая операция имеет вид {"type":"procedural_mesh","name":"part_name","shape":"ellipsoid","x":0.0,"y":0.5,"z":0.0,"radius_x":0.2,"radius_y":0.3,"radius_z":0.2,"assembly_id":"photo_model","material":"fabric"}. Координаты передавай отдельными числовыми полями x,y,z. Поворот задавай только rotation_x, rotation_y, rotation_z в РАДИАНАХ. Не используй поля action/op, position:[...], rotation:[...] или вложенные параметры.
Поддерживаемые shape: rounded_box, beveled_box, box (width,height,depth,bevel,segments); ellipsoid (radius_x,radius_y,radius_z,segments,rings); torus (major_radius,minor_radius,segments,tube_segments); lathe (profile=[[radius,y],...],segments); sweep/smooth_sweep (path=[[x,y,z],...],radius,segments); extrude (profile=[[x,y],...],depth). Материалы: wood, wall, fabric, metal, brass, ivory, green, red, blue, white, black, yellow, purple, orange, pink, brown, gray, silver, gold, teal, cream, glow.
Для персонажа обязательно размечай каждую деталь полями semantic_role, semantic_part_id и при необходимости parent_part_id: используй semantic_role=head только для головы, torso для торса, pelvis для таза, upper_arm/forearm для сегментов рук, hand/left_hand/right_hand только для кистей, thigh/shin/foot для ног. Повторяй одинаковый блок art_direction на деталях одной сборки: {"category":"character","profile":{...полный профиль ella.painterly v0.2.0...}}. Не называй голову или кисти этими ролями, если геометрия фактически не является соответствующей частью. Сопоставь ракурсы одного объекта и создай одну сборку, не отдельную модель для каждого вида. Не создавай плоскую картинку, случайные кубы или заглушку. Держи JSON компактным: не добавляй normals, UV и вершины — их генерирует движок. Невидимые детали можно восстановить как допущения. Пустой scene_actions допустим только если объект нельзя определить или представить доступными формами. Не заявляй о создании, если массив пустой."""
                } else system
                val modelingCoreContext = if (isViewportReview) "" else ModelingKnowledgeCore.contextFor(prompt)
                val requestSystem = buildString {
                    append(requestSystemBase)
                    if (modelingCoreContext.isNotBlank()) append("\n\n").append(modelingCoreContext)
                    if (!isViewportReview && memoryContext.isNotBlank()) append("\n\n").append(memoryContext)
                    if (!isViewportReview && learningContext.isNotBlank()) append("\n\n").append(learningContext)
                }
                val messages = JSONArray().put(JSONObject().put("role", "system").put("content", requestSystem))
                if (!isViewportReview && !imageModelingRequest && !referenceModelingRequest) {
                    val history = recentConversationMessages()
                    for (i in 0 until history.length()) messages.put(history.getJSONObject(i))
                }
                messages.put(userMessage)
                // Keep completion budgets bounded for free OpenRouter routing.
                val outputTokenBudget = if (referenceModelingRequest) 4600 else 3600
                val body = JSONObject().put("model", model).put("messages", messages)
                    .put("temperature", 0.2).put("max_tokens", outputTokenBudget)
                // Vision endpoints on free routing may reject constrained JSON mode.
                // The system prompt still requests JSON and the response parser validates it.
                if (imageForModel == null) body.put("response_format", JSONObject().put("type", "json_object"))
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
                var parsed = SceneActionNormalizer.parseCompletion(
                    responseText,
                    allowPartial = (imageModelingRequest || referenceModelingRequest) && firstChoice.optString("finish_reason") == "length"
                ) ?: throw Exception("Модель вернула JSON без восстанавливаемых операций геометрии: " + responseText.take(300))

                // Text-only scene plans receive one bounded geometry-repair pass before Studio.
                // This catches box-only placeholder assemblies without hardcoding any object type.
                val initialPlanActions = parsed.optJSONArray("scene_actions")
                val initialPlanQuality = if (imageForModel == null && !isViewportReview && !imageModelingRequest &&
                    initialPlanActions != null && initialPlanActions.length() > 0
                ) ScenePlanQualityGate.assess(initialPlanActions) else null
                if (initialPlanQuality != null && !initialPlanQuality.accepted) {
                    runOnUiThread {
                        appendLiveActivityLog("КОНТРОЛЬ ГЕОМЕТРИИ", "План отклонён до применения: ${initialPlanQuality.reason}. Запускаю один проход исправления.", true)
                        updateLiveActivity("Элла улучшает геометрию", "Повторно формирую детали без коробчатых заглушек.")
                    }
                    val originalMessages = body.optJSONArray("messages")
                        ?: throw Exception("Не удалось восстановить исходный запрос для исправления геометрии")
                    // Keep the repair context compact. Replaying the full chat history and the
                    // 13k-character main system prompt consumed most of the free model's context,
                    // leaving too little completion budget for a complete replacement plan.
                    val repairMessages = JSONArray()
                        .put(JSONObject()
                            .put("role", "system")
                            .put("content",
                                "Ты — модуль исправления геометрии Ella Engine. Верни ТОЛЬКО один полный JSON-объект без Markdown: " +
                                    "{\"reply\":string,\"important\":string,\"watch\":string,\"details\":string,\"actions\":[],\"scene_actions\":[...],\"memory_candidates\":[]}. " +
                                    "Используй только универсальные операции procedural_mesh, set_mesh, set_material, transform_object, rename_object, select_object, set_camera. " +
                                    "Для procedural_mesh указывай name, shape, реальные размеры/профиль/путь, position и общий assembly_id. " +
                                    "Доступные shape: box, rounded_box, beveled_box, ellipsoid, torus, lathe (profile=[[radius,y],...]), sweep и smooth_sweep (path=[[x,y,z],...], radius), extrude (выпуклый profile и depth). " +
                                    "Для ножек/стоек выбирай профиль lathe или подходящий sweep; для изогнутых деталей smooth_sweep; для панелей допустимы box-like формы. " +
                                    "Сохраняй исходный замысел и все существующие объекты. Не создавай случайные кубы, не используй предметно-специфичные операции, не очищай сцену. " +
                                    "Проверь, что детали физически соприкасаются/перекрываются в стыках. Не утверждай, что модель уже применена."
                            ))
                        .put(JSONObject()
                            .put("role", "user")
                            .put("content",
                                "ИСПРАВЬ ПЛАН ДО ПРИМЕНЕНИЯ. Исходный запрос пользователя:\n" +
                                    prompt.take(1800) +
                                    "\n\nПричина отклонения: " + initialPlanQuality.reason +
                                    "\n\nПредыдущий план, который нужно переработать полностью:\n" +
                                    parsed.toString().take(6500) +
                                    "\n\nВерни полноценный новый JSON с scene_actions. Сохрани назначение, пропорции, имена деталей и assembly_id. " +
                                    "Замени коробчатые ножки/стойки на lathe или sweep, если это улучшает реальную форму. " +
                                    "Оставь коробчатые формы только для сиденья, плоских панелей и конструктивно прямых перекладин. " +
                                    "Не сокращай модель до нескольких примитивов."
                            ))
                    val repairBody = JSONObject(body.toString())
                        .put("messages", repairMessages)
                        .put("max_tokens", 6000)
                    val excludedRepairProvider = if (groqKey.isNotBlank() && openRouterKey.isNotBlank()) activeProvider else null
                    val repairResult = executeProviderRequest(
                        repairBody,
                        allowReducedPayloadRetry = true,
                        excludedProvider = excludedRepairProvider,
                        purpose = "geometry_repair"
                    )
                    val repairEnvelope = JSONObject(repairResult.second)
                    val repairContentValue = repairEnvelope.optJSONArray("choices")
                        ?.optJSONObject(0)?.optJSONObject("message")?.opt("content")
                    val repairText = when (repairContentValue) {
                        is String -> repairContentValue
                        is JSONArray -> (0 until repairContentValue.length()).mapNotNull { index ->
                            val part = repairContentValue.optJSONObject(index) ?: return@mapNotNull null
                            if (part.optString("type") !in setOf("text", "output_text")) return@mapNotNull null
                            part.optString("text").takeIf { it.isNotBlank() }
                        }.joinToString("\n")
                        else -> ""
                    }.trim()
                    val repaired = SceneActionNormalizer.parseCompletion(repairText)
                        ?: throw Exception("Повторная генерация не вернула корректный JSON-план геометрии")
                    val repairedActions = repaired.optJSONArray("scene_actions") ?: JSONArray()
                    val repairedQuality = ScenePlanQualityGate.assess(repairedActions)
                    val repairedMeshBuilds = (0 until repairedActions.length()).count { index ->
                        val action = repairedActions.optJSONObject(index) ?: return@count false
                        action.optString("type") == "procedural_mesh" &&
                            runCatching { ProceduralMeshFactory.fromAction(action) }.isSuccess
                    }
                    if (!repairedQuality.accepted || repairedQuality.meshCount < 4 ||
                        repairedMeshBuilds != repairedQuality.meshCount
                    ) {
                        throw Exception(
                            "Не удалось получить пригодную геометрию после одного исправляющего проход: " +
                                repairedQuality.reason + "; корректно построено мешей=$repairedMeshBuilds из ${repairedQuality.meshCount}"
                        )
                    }
                    parsed = repaired
                    activeProvider = repairResult.third
                    runOnUiThread {
                        appendLiveActivityLog("ИСПРАВЛЕНИЕ ГЕОМЕТРИИ", "Повторный план принят: ${repairedQuality.meshCount} мешей; коробчатых деталей ${repairedQuality.boxLikeCount}; других форм ${repairedQuality.nonBoxCount}.")
                    }
                }
                var independentReviewDetails = ""
                val isProviderDiagnostics = ProviderDiagnosticsFormatter.isProviderDiagnosticsPrompt(prompt)
                val needsIndependentReview = ProviderDiagnosticsFormatter.shouldRunIndependentReview(
                    isViewportReview, imageForModel != null, groqKey.isNotBlank() && openRouterKey.isNotBlank(),
                    isProviderDiagnostics, prompt.length, sceneContext.isNotBlank(), webContext.isNotBlank(), wantsReferences
                )
                if (needsIndependentReview) {
                    try {
                        val reviewSystem = "Ты — независимый проверяющий ответов Ella. Сравни запрос пользователя с предложенным JSON-ответом. Не переписывай ответ и не создавай actions. Ищи только существенные пропуски, противоречия и неподтверждённые заявления. Верни строго JSON: {\"issues\":[\"...\"]}. Если существенных проблем нет, верни пустой issues."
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
                // A provider's claim is not proof that Studio has applied geometry.
                // Keep the user-facing wording truthful until the editor reports back.
                if (imageModelingRequest || referenceModelingRequest) {
                    reply = if ((parsed.optJSONArray("scene_actions")?.length() ?: 0) > 0) {
                        "План 3D-модели подготовлен и передан в Ella Studio. Фактическое создание будет подтверждено после применения геометрии."
                    } else {
                        "План 3D-модели не содержит применимых операций геометрии. Объект не создан."
                    }
                }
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
                val actions = if (imageForRequest != null || referenceModelingRequest) JSONArray() else (parsed.optJSONArray("actions") ?: JSONArray())
                val normalizedSceneActionsForDispatch = SceneActionNormalizer.normalizeSceneActions(parsed.optJSONArray("scene_actions") ?: JSONArray())
                var sceneActions = if (!ImageSceneActionPolicy.shouldApplySceneActions(imageForRequest != null, imageModelingRequest || referenceModelingRequest)) JSONArray() else if (imageModelingRequest || referenceModelingRequest) {
                    JSONArray().apply { for (index in 0 until normalizedSceneActionsForDispatch.length()) {
                        val action = normalizedSceneActionsForDispatch.optJSONObject(index) ?: continue
                        if (action.optString("type") == "procedural_mesh") put(action)
                    } }
                } else normalizedSceneActionsForDispatch
                val actionTypes = (0 until sceneActions.length()).mapNotNull { sceneActions.optJSONObject(it)?.optString("type") }
                runOnUiThread {
                    appendLiveActivityLog(
                        "РАЗБОР ОТВЕТА",
                        "scene_actions=${sceneActions.length()} · типы операций=${if (actionTypes.isEmpty()) "нет" else actionTypes.groupingBy { it }.eachCount().entries.joinToString { "${it.key}: ${it.value}" }} · режим=${when { isViewportReview -> "visual_review · только чтение"; imageModelingRequest || referenceModelingRequest -> "image_to_3d · визуальный референс"; imageForRequest != null -> "image_analysis"; else -> "text" }}"
                    )
                    if ((imageModelingRequest || referenceModelingRequest) && sceneActions.length() == 0) {
                        appendLiveActivityLog("ГЕОМЕТРИЯ НЕ СОЗДАНА", "Модель не вернула ни одной операции сцены; анализ фото не будет выдан за создание 3D.", true)
                    }
                }
                if (sceneActions.length() > 0) {
                    val scenePrefs = getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE)
                    val ack = Regex("(?iu)^\\s*(да|ага|ок|окей|хорошо|верно|именно|yes|yep|okay|ok)[.!?\\s]*$").matches(prompt)
                    val previous = scenePrefs.getString("scene_original_description", "").orEmpty()
                    val meaningful = prompt.length > 12 && !ack
                    val original = when {
                        !meaningful -> previous.ifBlank {
                            scenePrefs.getString("visual_review_prompt", "Созданная сцена") ?: "Созданная сцена"
                        }
                        previous.isBlank() -> prompt
                        previous.contains(prompt, ignoreCase = true) -> previous
                        else -> (previous + " " + prompt).takeLast(1600)
                    }
                    val editor = scenePrefs.edit()
                        .putBoolean("pending_visual_review", true)
                        .putString("visual_review_prompt", original)
                        .putString("scene_original_description", original)
                    if (reviewImageBase64 != null) editor.putString("visual_review_reference", reviewImageBase64)
                    else editor.remove("visual_review_reference")
                    editor.apply()
                }
                runOnUiThread {
                    finishLiveActivity(true, if (sceneActions.length() > 0) "План передан движку. Ожидаю фактический отчёт применения." else "Ответ готов и показан ниже.", if (sceneActions.length() > 0) "SENT" else "DONE")
                    appendLiveActivityLog("ПЛАН ГОТОВ", "Ответ модели разобран; применение в движке ещё не подтверждено.")
                    pending = actions
                    saveConversationTurn(prompt, historyReply)
                    addEllaMessage(reply, details, important, watch, imageForRequest)
                    if (sceneActions.length() > 0) {
                        appendLiveActivityLog("ПЕРЕДАЧА В ELLA STUDIO", "Отправляю ${sceneActions.length()} scene_actions. Фактическое применение подтвердит только отчёт движка после обработки.")
                        status.text = "ELLA ENGINE · применяю изменения сцены"
                        startActivity(Intent(this@MainActivity, EngineStudioActivity::class.java).putExtra("ella_scene_actions", sceneActions.toString()))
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
                    addMessage("Ella", "Не удалось получить ответ (${e.javaClass.simpleName}). Причина: $reason")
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
                addMessage("Ella", "Для запуска агента кода добавь GitHub fine-grained token в Настройки. Нужен доступ только к этому репозиторию с разрешением Actions: Read and write.")
                status.text = "GitHub не подключён"
            }
            return
        }
        var connection: HttpURLConnection? = null
        try {
            connection = (URL("https://api.github.com/repos/${EllaGitHubConfig.fullName}/actions/workflows/${EllaGitHubConfig.autofixWorkflow}/dispatches").openConnection() as HttpURLConnection).apply {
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
                .put("ref", EllaGitHubConfig.engineFoundationBranch)
                .put("inputs", JSONObject().put("task", task.take(4000)).put("max_rounds", "3"))
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val detail = try {
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                stream?.bufferedReader()?.use { it.readText().take(1200) } ?: ""
            } catch (_: Exception) { "" }
            runOnUiThread {
                if (code == 204) {
                    addMessage("Ella", "Задача принята GitHub Actions. Агент проанализирует код, выполнит проверки и при успешном результате создаст Draft PR. Он ничего не объединяет и не публикует автоматически.")
                    status.text = "Агент кода запущен"
                } else {
                    addMessage("Ella", "GitHub не принял задачу (HTTP $code). Проверь токен и разрешение Actions: Read and write. " + detail.take(500))
                    status.text = "Ошибка запуска GitHub-агента"
                }
            }
        } catch (e: Exception) {
            runOnUiThread {
                addMessage("Ella", "Не удалось связаться с GitHub: " + e.javaClass.simpleName)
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
                    addMessage("Ella", "Для автономного режима добавь GitHub fine-grained token в Настройки. Нужны Actions: Read and write и Contents: Read and write только для подключённого репозитория.")
                    status.text = "GitHub не подключён"
                }
                return
            }
            connection = (URL("https://api.github.com/repos/${EllaGitHubConfig.fullName}/actions/workflows/${EllaGitHubConfig.agentDispatchWorkflow}/dispatches").openConnection() as HttpURLConnection).apply {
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
                    .put("target_branch", EllaGitHubConfig.referenceBranch)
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
                connection = (URL("https://api.github.com/repos/подключённого репозитория/dispatches").openConnection() as HttpURLConnection).apply {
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
                    .put("event_type", EllaGitHubConfig.autonomousEvent)
                    .put("client_payload", JSONObject()
                        .put("goal", goal.take(2500))
                        .put("target_branch", EllaGitHubConfig.referenceBranch)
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
                        addMessage("Ella", if (usedRepositoryDispatch) "Основной запуск workflow_dispatch получил HTTP 422, поэтому автономная сессия принята через резервный repository_dispatch. Координатор выберет до $maxTasks задач; результат появится только в Draft PR, без автоматического слияния и релиза." else "Автономная сессия принята GitHub Actions. Координатор выберет до $maxTasks задач; после реализации запустятся сборка, unit-тесты и независимая проверка. Принятые изменения попадут только в Draft PR — автоматического слияния и релиза нет. Здесь появятся этапы GitHub Actions по мере их выполнения.")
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
                        addMessage("Ella", "GitHub не нашёл dispatch bridge в основной ветке main. Проверь, что Ella Agent Dispatch workflow присутствует в подключённого репозитория и токен имеет доступ к репозиторию.")
                        status.text = "Автономный режим ещё не активирован"
                    }
                    403 -> {
                        finishLiveActivity(false, "GitHub отклонил запуск из-за недостаточных прав.")
                        appendLiveActivityLog("GITHUB HTTP 403", detail.take(420), true)
                        addMessage("Ella", "GitHub отклонил запуск (HTTP 403). Проверь, что fine-grained token имеет Actions: Read and write и Contents: Read and write для этого репозитория. " + detail.take(400))
                        status.text = "Недостаточно прав GitHub"
                    }
                    422 -> {
                        prefs.edit().remove("autonomous_dispatch_since").remove("autonomous_run_id").apply()
                        finishLiveActivity(false, "GitHub отклонил запуск workflow (HTTP 422).")
                        appendLiveActivityLog("GITHUB HTTP 422", detail.take(420), true)
                        playEventSound("error")
                        addMessage("Ella", "GitHub отклонил основной workflow_dispatch и резервный repository_dispatch (HTTP 422). Ответ резервного запроса: " + detail.take(500) + " Проверь регистрацию bridge в main и разрешение Contents: Read and write у fine-grained token.")
                        status.text = "GitHub отклонил запуск workflow"
                    }
                    else -> {
                        prefs.edit().remove("autonomous_dispatch_since").remove("autonomous_run_id").apply()
                        playEventSound("error")
                        finishLiveActivity(false, "GitHub не принял запуск (HTTP $code).")
                        appendLiveActivityLog("GITHUB HTTP $code", detail.take(420), true)
                        addMessage("Ella", "GitHub не принял автономную сессию (HTTP $code). " + detail.take(500))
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
                addMessage("Ella", "Не удалось связаться с GitHub: " + e.javaClass.simpleName)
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
            startLiveActivity("Элла продолжает автономную задачу", "Восстанавливаю мониторинг GitHub Actions в текущем чате.")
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
        val connection = (URL("https://api.github.com/repos/${EllaGitHubConfig.fullName}/$path").openConnection() as HttpURLConnection).apply {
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
        val connection = (URL("https://raw.githubusercontent.com/${EllaGitHubConfig.fullName}/${EllaGitHubConfig.progressBranch}/${EllaGitHubConfig.agentDirectory}/progress.json?ts=" + System.currentTimeMillis()).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 12000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ELLA-AI-Progress/1.0")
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
                    val listing = githubGetJson("actions/workflows/${EllaGitHubConfig.agentDispatchWorkflow}/runs?branch=main&per_page=10", token)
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
                                        updateLiveActivity("В автономной задаче обнаружена ошибка", "Элла фиксирует причину отказа и результат выполнения.")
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
                                else "Элла выполняет автономную задачу",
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
            addMessage("Ella", "Сначала включи «Ella» в настройках специальных возможностей Android, затем вернись сюда.")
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
                        addMessage("Ella", (if (entered) "Текст вставлен в поле ввода: " else "Не удалось найти активное поле ввода для текста: ") + a.optString("label", "ввод текста"))
                    }, 1800)
                    true
                }
                "click_text" -> service?.clickText(a.optString("text")) ?: false
                "scroll" -> service?.scroll(a.optString("direction", "down")) ?: false
                else -> false
            }
            addMessage("Ella", (if (ok) "Выполнено: " else "Не удалось выполнить: ") + a.optString("label", type))
        }
        status.text = "Команды обработаны"
    }


    private fun showLearningLibrary() {
        val library = LearningLibrary(this)
        val titles = library.titles()
        val message = buildString {
            appendLine("Встроенные инженерные правила: ${ModelingKnowledgeCore.ruleCount()}")
            appendLine("Материалы: ${library.materialCount()}")
            appendLine("Фрагменты для поиска: ${library.chunkCount()}")
            appendLine("Объём текста: ${library.totalCharacters()} символов")
            appendLine()
            appendLine("Материалы хранятся локально на телефоне. Элла подбирает подходящие фрагменты к запросам и использует их как справочный контекст.")
            appendLine("Это локальная база знаний, а не обучение весов нейросети. Исходные документы не отправляются автоматически в облако.")
            appendLine("Встроенные правила доступны без сети; автономная генерация произвольных моделей без внешнего планировщика пока не реализована.")
            if (titles.isNotEmpty()) { appendLine(); appendLine("Последние материалы:"); titles.take(12).forEach { appendLine("• $it") } }
        }
        android.app.AlertDialog.Builder(this).setTitle("Обучение Ella AI").setMessage(message)
            .setPositiveButton("Добавить материал") { _, _ ->
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "text/markdown", "text/html", "application/json"))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try { startActivityForResult(intent, learningImportRequestCode) }
                catch (error: Exception) { Toast.makeText(this, "Не удалось открыть файлы: ${error.message}", Toast.LENGTH_LONG).show() }
            }.setNeutralButton("Память Эллы") { _, _ -> showAgentMemory() }
            .setNegativeButton("Закрыть", null).show()
    }

    private fun showAgentMemory() {
        val memory = AgentMemory(this)
        val candidates = memory.candidates()
        val summary = "Встроенные инженерные правила: ${ModelingKnowledgeCore.ruleCount()}\nПроверенные знания: ${memory.verifiedCount()}\nОжидают проверки: ${memory.candidateCount()}\n\nВстроенные инженерные правила доступны офлайн и используются как справочный контекст при моделировании. Элла отдельно сохраняет проверенные знания, а не переписки. Веб-факты автоматически становятся проверенными только при наличии двух независимых источников; остальные остаются кандидатами."
        if (candidates.isEmpty()) {
            android.app.AlertDialog.Builder(this).setTitle("Память и обучение")
                .setMessage(summary + "\n\nСейчас нет новых кандидатов на проверку.")
                .setPositiveButton("ОК", null).show()
            return
        }
        val labels = candidates.map { "[${it.category}] ${it.content.take(110)}" }.toTypedArray()
        android.app.AlertDialog.Builder(this).setTitle("Память Эллы")
            .setMessage(summary + "\n\nВыбери кандидат, чтобы подтвердить или отклонить его.")
            .setItems(labels) { _, which ->
                val item = candidates[which]
                android.app.AlertDialog.Builder(this)
                    .setTitle("Проверка знания")
                    .setMessage(item.content + "\n\nИсточники: " + item.sources + "\nУверенность модели: " + String.format(Locale.US, "%.0f%%", item.confidence * 100))
                    .setPositiveButton("Подтвердить") { _, _ ->
                        memory.approve(item.id)
                        addMessage("Ella", "Знание добавлено в проверенную долговременную память.")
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
        val huggingFaceToken = EditText(this).apply {
            hint = "Hugging Face token (hf_...) · роль Read"
            inputType = 129
            setText(prefs.getString("huggingface_token", ""))
        }
        box.addView(TextView(this).apply { text = "Ключи Groq, OpenRouter, GitHub и Hugging Face хранятся в зашифрованном хранилище Android. Hugging Face используется для генерации GLB через Tencent Hunyuan3D-2 Space; достаточно роли Read. Перед использованием соблюдай лицензию Hunyuan3D, включая её территориальные и некоммерческие ограничения. Не отправляй ключи в чат." })
        val eventSounds = CheckBox(this).apply {
            text = "Звуковые события (старт, этапы, ошибки, завершение)"
            isChecked = prefs.getBoolean("event_sounds", true)
        }
        box.addView(groqKey); box.addView(openRouterKey); box.addView(modelInfo); box.addView(githubToken); box.addView(huggingFaceToken); box.addView(eventSounds)
        android.app.AlertDialog.Builder(this).setTitle("Настройки Ella").setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                val groqValue = groqKey.text.toString().trim()
                val openRouterValue = openRouterKey.text.toString().trim()
                val huggingFaceValue = huggingFaceToken.text.toString().trim()
                prefs.edit().putString("groq_api_key", groqValue).putString("openrouter_api_key", openRouterValue).remove("api_key").putString("model", "openrouter/free").putString("github_token", githubToken.text.toString().trim()).putString("huggingface_token", huggingFaceValue).putBoolean("event_sounds", eventSounds.isChecked).apply()
                status.text = when {
                    groqValue.isNotBlank() && openRouterValue.isNotBlank() -> "Groq + OpenRouter сохранены · резервирование включено"
                    groqValue.isNotBlank() -> "Ключ Groq сохранён на устройстве"
                    openRouterValue.isNotBlank() -> "Ключ OpenRouter сохранён на устройстве"
                    huggingFaceValue.isNotBlank() -> "Hugging Face token сохранён · для распознавания деталей добавь Groq/OpenRouter"
                    else -> "Добавь ключ Groq/OpenRouter или Hugging Face для нужных функций"
                }
            }.setNegativeButton("Отмена", null).show()
    }
}
