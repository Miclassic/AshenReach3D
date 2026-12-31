package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/**
 * Gradio 4 REST client for the deployed official Tencent Hunyuan3D-2 Space.
 * The API name and input order are taken from the Space's public gradio_app.py.
 * No token or image payload is written to logs.
 */
internal object Hunyuan3dClient {
    private const val BASE_URL = "https://tencent-hunyuan3d-2.hf.space"
    private const val MAX_IMAGE_BYTES = 12 * 1024 * 1024
    private const val MAX_GLB_BYTES = 64 * 1024 * 1024

    data class Progress(val stage: String, val detail: String)

    fun generate(
        pngBytes: ByteArray,
        token: String,
        onProgress: (Progress) -> Unit = {}
    ): ByteArray {
        require(token.startsWith("hf_") && token.length >= 10) {
            "Проверь Hugging Face token: ожидается ключ формата hf_…"
        }
        require(pngBytes.size in 32..MAX_IMAGE_BYTES) {
            "PNG должен быть непустым и не превышать 12 МБ (сейчас ${pngBytes.size / 1024} КБ)"
        }
        require(pngBytes.size >= 8 && pngBytes[0] == 0x89.toByte() &&
            pngBytes[1] == 0x50.toByte() && pngBytes[2] == 0x4e.toByte() && pngBytes[3] == 0x47.toByte()) {
            "Для Hunyuan3D ожидается PNG-изображение"
        }

        onProgress(Progress("UPLOAD", "Загружаю изображение в Hugging Face Space."))
        val uploadedPath = uploadImage(pngBytes, token)
        val fileData = JSONObject()
            .put("path", uploadedPath)
            .put("url", JSONObject.NULL)
            .put("size", pngBytes.size)
            .put("orig_name", "ella_reference.png")
            .put("mime_type", "image/png")
            .put("meta", JSONObject().put("_type", "gradio.FileData"))

        // Tencent's Gradio 4.44 Space requires queue submission for GPU endpoints.
        // Discover the actual fn_index from /config instead of hard-coding it.
        val payload = buildPayload(fileData)
        onProgress(Progress("QUEUE", "Подключаюсь к очереди GPU Tencent Hunyuan3D-2."))
        val result = submit(payload, token, onProgress)
        val file = extractOutputFile(result)
        onProgress(Progress("DOWNLOAD", "Геометрия готова. Получаю GLB-файл."))
        val bytes = downloadOutput(file, token)
        validateGlb(bytes)
        onProgress(Progress("VALIDATED", "GLB прошёл проверку контейнера и заголовка."))
        return bytes
    }

    internal fun buildPayload(fileData: JSONObject): JSONObject = JSONObject().put("data", JSONArray()
        .put(JSONObject.NULL)
        .put(fileData)
        .put(JSONObject.NULL).put(JSONObject.NULL).put(JSONObject.NULL).put(JSONObject.NULL)
        .put(30).put(5.0).put(1234).put(256).put(true).put(8000).put(true))

    internal fun uploadEndpoint(): String = "$BASE_URL/upload"
    internal fun configEndpoint(): String = "$BASE_URL/config"
    internal fun queueJoinEndpoint(): String = "$BASE_URL/queue/join"
    internal fun queueDataEndpoint(sessionHash: String): String =
        "$BASE_URL/queue/data?session_hash=" + URLEncoder.encode(sessionHash, "UTF-8")

    internal fun validateGlb(bytes: ByteArray) {
        require(bytes.size in 20..MAX_GLB_BYTES) { "Размер GLB должен быть от 20 байт до 64 МБ" }
        require(bytes[0] == 0x67.toByte() && bytes[1] == 0x6c.toByte() &&
            bytes[2] == 0x54.toByte() && bytes[3] == 0x46.toByte()) {
            "Hunyuan вернул файл, который не является GLB"
        }
        val version = littleEndianInt(bytes, 4)
        val declaredLength = littleEndianInt(bytes, 8)
        require(version == 2) { "Поддерживается только GLB 2.0" }
        require(declaredLength == bytes.size) { "Длина GLB в заголовке не совпадает с размером файла" }
    }

    private fun littleEndianInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 255) or
            ((bytes[offset + 1].toInt() and 255) shl 8) or
            ((bytes[offset + 2].toInt() and 255) shl 16) or
            ((bytes[offset + 3].toInt() and 255) shl 24)

    private fun uploadImage(bytes: ByteArray, token: String): String {
        val boundary = "EllaBoundary-${UUID.randomUUID()}"
        val body = ByteArrayOutputStream()
        body.write("--$boundary\r\n".toByteArray())
        body.write("Content-Disposition: form-data; name=\"files\"; filename=\"ella_reference.png\"\r\n".toByteArray())
        body.write("Content-Type: image/png\r\n\r\n".toByteArray())
        body.write(bytes)
        body.write("\r\n--$boundary--\r\n".toByteArray())
        val response = request(
            uploadEndpoint(), "POST", token,
            "multipart/form-data; boundary=$boundary", body.toByteArray(), 45_000
        )
        val json = JSONArray(response)
        val first = json.opt(0)
        val path = when (first) {
            is JSONObject -> first.optString("path", first.optString("name"))
            is String -> first
            else -> ""
        }
        require(path.isNotBlank()) { "Hugging Face не вернул путь загруженного изображения" }
        return path
    }

    internal fun findShapeGenerationFnIndex(config: JSONObject): Int {
        val dependencies = config.optJSONArray("dependencies")
            ?: throw IllegalStateException("Hugging Face /config не содержит dependencies")
        for (i in 0 until dependencies.length()) {
            val dependency = dependencies.optJSONObject(i) ?: continue
            val apiName = dependency.optString("api_name").removePrefix("/")
            if (apiName == "shape_generation") {
                val index = dependency.optInt("id", -1)
                require(index >= 0) { "Gradio dependency shape_generation не содержит корректный id" }
                return index
            }
        }
        throw IllegalStateException("В конфигурации Tencent Space не найден API shape_generation")
    }

    internal fun buildQueuePayload(payload: JSONObject, fnIndex: Int, sessionHash: String): JSONObject =
        JSONObject()
            .put("fn_index", fnIndex)
            .put("data", payload.getJSONArray("data"))
            .put("session_hash", sessionHash)

    private fun submit(payload: JSONObject, token: String, onProgress: (Progress) -> Unit): JSONArray {
        val config = JSONObject(request(
            configEndpoint(), "GET", token,
            "application/json", ByteArray(0), 30_000
        ))
        val fnIndex = findShapeGenerationFnIndex(config)
        val sessionHash = UUID.randomUUID().toString().replace("-", "").take(20)
        val queuePayload = buildQueuePayload(payload, fnIndex, sessionHash)

        onProgress(Progress("QUEUE", "Ставлю генерацию в очередь GPU (fn_index=$fnIndex)."))
        val joined = JSONObject(request(
            queueJoinEndpoint(), "POST", token,
            "application/json", queuePayload.toString().toByteArray(Charsets.UTF_8), 45_000
        ))
        val eventId = joined.optString("event_id")
        require(eventId.isNotBlank()) { "Gradio не вернул event_id после постановки задачи в очередь" }
        onProgress(Progress("GENERATING", "Задача принята очередью Tencent. Ожидаю GPU и экспорт GLB."))

        return awaitQueueResult(sessionHash, eventId, token, onProgress)
    }

    private fun awaitQueueResult(
        sessionHash: String,
        eventId: String,
        token: String,
        onProgress: (Progress) -> Unit
    ): JSONArray {
        val endpoint = queueDataEndpoint(sessionHash)
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30_000
            readTimeout = 600_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("X-HF-Authorization", "Bearer $token")
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw httpError(code, URL(endpoint).path + ": " + readText(connection.errorStream))
            }
            var completed: JSONArray? = null
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val raw = line.substringAfter("data:").trim()
                    if (raw.isBlank() || raw == "[DONE]") continue
                    val message = try { JSONObject(raw) } catch (_: Exception) { continue }
                    val messageEventId = message.optString("event_id")
                    if (messageEventId.isNotBlank() && messageEventId != eventId) continue
                    when (message.optString("msg")) {
                        "estimation" -> {
                            val rank = message.optInt("rank", -1)
                            val size = message.optInt("queue_size", -1)
                            val detail = if (rank >= 0 && size >= 0)
                                "Очередь GPU: позиция ${rank + 1} из ${size}."
                            else "Ожидаю свободный GPU в очереди Tencent."
                            onProgress(Progress("QUEUE", detail))
                        }
                        "process_starts" -> onProgress(
                            Progress("GENERATING", "GPU начал генерацию 3D-геометрии.")
                        )
                        "process_generating" -> onProgress(
                            Progress("GENERATING", "Tencent выполняет генерацию и экспорт модели.")
                        )
                        "process_completed" -> {
                            if (!message.optBoolean("success", false)) {
                                val output = message.optJSONObject("output")
                                val error = output?.optString("error").orEmpty()
                                throw IllegalStateException(
                                    "Генерация Hunyuan3D завершилась ошибкой: " +
                                        error.ifBlank { output?.toString() ?: "неизвестная ошибка" }.take(700)
                                )
                            }
                            val output = message.optJSONObject("output")
                                ?: throw IllegalStateException("Очередь завершилась без output")
                            completed = output.optJSONArray("data")
                                ?: throw IllegalStateException("Очередь завершилась без массива output.data")
                            onProgress(Progress("GENERATING", "Tencent завершил генерацию и вернул результат."))
                            break
                        }
                        "unexpected_error" -> throw IllegalStateException(
                            "Ошибка очереди Tencent: ${message.optString("message", "неизвестная ошибка")}".take(700)
                        )
                        "heartbeat" -> Unit
                    }
                }
            }
            return completed ?: throw IllegalStateException(
                "Поток очереди Hugging Face завершился до результата GLB"
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun extractOutputFile(result: JSONArray): JSONObject {
        val first = result.opt(0)
        val file = when (first) {
            is JSONObject -> first
            is String -> JSONObject().put("path", first)
            else -> throw IllegalStateException("Hunyuan3D не вернул путь GLB в первом выходном параметре")
        }
        val path = file.optString("path")
        val url = file.optString("url")
        require(path.isNotBlank() || url.startsWith("https://")) {
            "Результат Gradio не содержит путь или HTTPS-ссылку на GLB"
        }
        return file
    }

    private fun downloadOutput(file: JSONObject, token: String): ByteArray {
        val suppliedUrl = file.optString("url")
        val path = file.optString("path")
        val target = when {
            suppliedUrl.startsWith("https://") -> suppliedUrl
            suppliedUrl.startsWith("/") -> "$BASE_URL$suppliedUrl"
            path.isNotBlank() -> "$BASE_URL/file=" + path.split('/').joinToString("/") {
                URLEncoder.encode(it, "UTF-8").replace("+", "%20")
            }
            else -> throw IllegalStateException("Неизвестный адрес GLB")
        }
        val parsedTarget = URL(target)
        require(parsedTarget.protocol == "https" && parsedTarget.host == URL(BASE_URL).host) {
            "Hugging Face вернул недоверенный адрес файла; загрузка остановлена"
        }
        return requestBytes(target, token, MAX_GLB_BYTES)
    }

    private fun request(
        url: String,
        method: String,
        token: String,
        contentType: String,
        body: ByteArray,
        timeout: Int
    ): String = requestBytes(url, token, 4 * 1024 * 1024, method, contentType, body, timeout)
        .toString(Charsets.UTF_8)

    private fun requestBytes(
        url: String,
        token: String,
        maxBytes: Int,
        method: String = "GET",
        contentType: String? = null,
        body: ByteArray? = null,
        timeout: Int = 90_000
    ): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 30_000
            connection.readTimeout = timeout
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("X-HF-Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "*/*")
            if (contentType != null) connection.setRequestProperty("Content-Type", contentType)
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                val endpointPath = try { URL(url).path } catch (_: Exception) { "unknown endpoint" }
                throw httpError(code, endpointPath + ": " + readText(connection.errorStream))
            }
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(32 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= maxBytes) { "Ответ Hugging Face превышает лимит ${maxBytes / 1024 / 1024} МБ" }
                    output.write(buffer, 0, count)
                }
            }
            return output.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    private fun readText(input: InputStream?): String =
        try { input?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(1200) }.orEmpty() }
        catch (_: Exception) { "" }

    private fun httpError(code: Int, detail: String): IllegalStateException {
        val message = when (code) {
            401, 403 -> "Hugging Face отклонил токен или не разрешил доступ к Space (HTTP $code). Проверь токен с ролью Read и доступ к модели."
            413 -> "Изображение слишком большое для Hugging Face (HTTP 413)."
            429 -> "Достигнут лимит или очередь Hunyuan3D заполнена (HTTP 429). Подожди сброса квоты и повтори позже."
            in 500..599 -> "Сервер Hunyuan3D временно недоступен (HTTP $code)."
            else -> "Ошибка Hugging Face HTTP $code" + if (detail.isNotBlank()) ": ${detail.take(300)}" else "."
        }
        return IllegalStateException(message)
    }
}
