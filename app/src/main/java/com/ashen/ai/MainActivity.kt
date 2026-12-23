package com.ashen.ai

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.util.UUID
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val prefs by lazy { val mk = MasterKey.Builder(this).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(); EncryptedSharedPreferences.create(this, "ashen_ai_secure", mk, EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV, EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM) }
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var log: LinearLayout
    private lateinit var input: EditText
    private lateinit var status: TextView
    private var pending = JSONArray()
    private val gold = Color.rgb(221, 185, 112)
    private val bg = Color.rgb(17, 22, 32)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        buildUi()
        addMessage("Ashen AI", "Привет! Я пока умею составлять план и выполнять базовые команды Android после твоего подтверждения. Напиши, что нужно сделать.")
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(18, 18, 18, 12) }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(this).apply { text = "ASHEN AI"; textSize = 23f; setTextColor(gold); typeface = android.graphics.Typeface.DEFAULT_BOLD }
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val settings = Button(this).apply { text = "Настройки"; setOnClickListener { showSettings() } }
        header.addView(settings)
        root.addView(header)
        status = TextView(this).apply { text = "ИИ не подключён — добавь API-ключ в настройках"; textSize = 12f; setTextColor(0xffaab4c5.toInt()); setPadding(0, 8, 0, 12) }
        root.addView(status)
        val scroll = ScrollView(this)
        log = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 8, 0, 8) }
        scroll.addView(log)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        input = EditText(this).apply {
            hint = "Напиши, что нужно сделать…"; setTextColor(Color.WHITE); setHintTextColor(0xff8792a5.toInt())
            setBackgroundColor(0xff252e3d.toInt()); minLines = 1; maxLines = 4; setPadding(12, 8, 12, 8)
        }
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        val send = Button(this).apply { text = "План"; setOnClickListener { sendRequest() } }
        row.addView(send)
        root.addView(row)
        val access = Button(this).apply {
            text = "Подключить управление экраном"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        root.addView(access)
        setContentView(root)
    }

    private fun addMessage(who: String, message: String) {
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 10, 14, 10); setBackgroundColor(if (who == "Ты") 0xff29374a.toInt() else 0xff202a39.toInt()) }
        val label = TextView(this).apply { text = who; textSize = 12f; setTextColor(gold) }
        val body = TextView(this).apply { text = message; textSize = 15f; setTextColor(Color.WHITE); setPadding(0, 4, 0, 0) }
        card.addView(label); card.addView(body)
        log.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 })
    }

    private fun sendRequest() {
        val prompt = input.text.toString().trim()
        if (prompt.isEmpty()) return
        val key = prefs.getString("api_key", "") ?: ""
        if (key.isBlank()) { addMessage("Ashen AI", "Сначала добавь ключ GigaChat в «Настройки». Получить его можно на aistudio.google.com."); return }
        input.setText("")
        addMessage("Ты", prompt)
        status.text = "Анализирую запрос…"
        worker.execute {
            try {
                val token = getGigaChatToken(key)
                val model = prefs.getString("model", "GigaChat") ?: "GigaChat"
                val conn = (URL("https://api.giga.chat/v1/chat/completions").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; connectTimeout = 20000; readTimeout = 60000; doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Authorization", "Bearer $token")
                }
                val system = """Ты — Ashen AI, осторожный Android-помощник. Отвечай на русском. Верни ТОЛЬКО JSON без markdown: {"reply":"короткое объяснение и план для пользователя","actions":[{"type":"open_app","package":"com.android.settings","label":"Открыть настройки"}]}. Разрешённые типы действий: open_app (только package и label), back, home, click_text (text и label), scroll (direction up/down и label). Не выдумывай, что действие уже выполнено. Для опасных действий (удаление, отправка сообщений, покупки, платежи, изменение безопасности, публикация) не создавай actions — объясни, что это нельзя выполнять автоматически. Если запрос требует выбора или неясен, задай вопрос и верни пустой actions. Не открывай неизвестные пакеты. Для обычного поиска в интернете используй open_app с package com.android.chrome и поясни, что пользователь должен выполнить поиск сам. Сначала показывай план, ничего не исполняй."""
                val messages = JSONArray().put(JSONObject().put("role", "system").put("content", system)).put(JSONObject().put("role", "user").put("content", prompt))
                val body = JSONObject().put("model", model).put("messages", messages).put("temperature", 0.2)
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val raw = stream.bufferedReader().use { it.readText() }
                if (code !in 200..299) throw Exception("GigaChat HTTP $code: ${raw.take(350)}")
                val responseText = JSONObject(raw).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                val jsonText = responseText.substringAfter("{", "").let { if (it.isNotEmpty()) "{$it" else responseText }
                val parsed = JSONObject(jsonText.substringBeforeLast("}") + "}")
                val reply = parsed.optString("reply", "План готов.")
                val actions = parsed.optJSONArray("actions") ?: JSONArray()
                runOnUiThread { pending = actions; addMessage("Ashen AI", reply); if (pending.length() > 0) showPlanActions() else status.text = "Ожидаю следующую команду" }
            } catch (e: Exception) { runOnUiThread { status.text = "Ошибка подключения"; addMessage("Ashen AI", "Не удалось получить ответ GigaChat: ${e.message}") } }
        }
    }

    private fun getGigaChatToken(authKey: String): String {
        val conn = (URL("https://ngw.devices.sberbank.ru:9443/api/v2/oauth").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 20000; readTimeout = 30000; doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("RqUID", UUID.randomUUID().toString())
            setRequestProperty("Authorization", "Basic $authKey")
        }
        conn.outputStream.use { it.write("scope=GIGACHAT_API_PERS".toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val raw = stream.bufferedReader().use { it.readText() }
        if (code !in 200..299) throw Exception("Ошибка авторизации GigaChat HTTP $code: ${raw.take(300)}")
        return JSONObject(raw).getString("access_token")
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
        if (service == null && pending.length() > 0) {
            addMessage("Ashen AI", "Сначала включи «Ashen AI» в настройках специальных возможностей Android, затем вернись сюда.")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return
        }
        val actions = pending
        pending = JSONArray()
        for (i in 0 until actions.length()) {
            val a = actions.getJSONObject(i)
            val type = a.optString("type")
            val ok = when (type) {
                "open_app" -> service?.openApp(a.optString("package")) ?: false
                "back" -> service?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK) ?: false
                "home" -> service?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME) ?: false
                "click_text" -> service?.clickText(a.optString("text")) ?: false
                "scroll" -> service?.scroll(a.optString("direction", "down")) ?: false
                else -> false
            }
            addMessage("Ashen AI", (if (ok) "Выполнено: " else "Не удалось выполнить: ") + a.optString("label", type))
        }
        status.text = "Команды обработаны"
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0) }
        val key = EditText(this).apply { hint = "GigaChat Authorization Key"; inputType = 129; setText(prefs.getString("api_key", "")) }
        val model = EditText(this).apply { hint = "Модель"; setText(prefs.getString("model", "gemini-2.5-flash")) }
        box.addView(TextView(this).apply { text = "Ключ хранится в зашифрованном хранилище Android. Не отправляй его в чат или GitHub." })
        box.addView(key); box.addView(model)
        android.app.AlertDialog.Builder(this).setTitle("Настройки Ashen AI").setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit().putString("api_key", key.text.toString().trim()).putString("model", model.text.toString().trim().ifBlank { "gemini-2.5-flash" }).apply()
                status.text = if (key.text.isNotBlank()) "Ключ GigaChat сохранён на устройстве" else "Добавь ключ GigaChat для подключения ИИ"
            }.setNegativeButton("Отмена", null).show()
    }
}
