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
 * Minimal Gradio queue client for the official Tencent Hunyuan3D-2 Space.
 * The API name and input order are taken from the Space's public gradio_app.py.
 * No token or image payload is written to logs.
 */
internal object Hunyuan3dClient {
    private const val BASE_URL = "https://tencent-hunyuan3d-2.hf.space"
    private const val API_NAME = "shape_generation"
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

        // Inputs follow shape_generation() in Tencent's public gradio_app.py:
        // caption, image, 4 multiview images, steps, guidance, seed, octree,
        // remove-background, chunks, randomize-seed.
        val payload = JSONObject().put("data", JSONArray()
            .put(JSONObject.NULL)
            .put(fileData)
            .put(JSONObject.NULL).put(JSONObject.NULL).put(JSONObject.NULL).put(JSONObject.NULL)
            .put(30).put(5.0).put(1234).put(256).put(true).put(8000).put(true))

        onProgress(Progress("QUEUE", "Ставлю генерацию в очередь Hunyuan3D."))
        val eventId = submit(payload, token)
        onProgress(Progress("GENERATING", "Задача принята. Ожидаю построение геометрии и экспорт GLB."))
        val result = awaitResult(eventId, token, onProgress)
        val file = extractOutputFile(result)
        onProgress(Progress("DOWNLOAD", "Геометрия готова. Получаю GLB-файл."))
        val bytes = downloadOutput(file, token)
        validateGlb(bytes)
        onProgress(Progress("VALIDATED", "GLB прошёл проверку контейнера и заголовка."))
        return bytes
    }

    internal fun buildPayload(fileData: JSONObject): JSONObject = JSONObject().put("data", JSONArray()
        .put(JSONObject.NULL).put(fileData).put(JSONObject.NULL).put(JSONObject.NULL)
        .put(JSONObject.NULL).put(JSONObject.NULL).put(30).put(5.0).put(1234)
        .put(256).put(true).put(8000).put(true))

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
            "$BASE_URL/gradio_api/upload", "POST", token,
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

    private fun submit(payload: JSONObject, token: String): String {
        val response = request(
            "$BASE_URL/gradio_api/call/$API_NAME", "POST", token,
            "application/json", payload.toString().toByteArray(Charsets.UTF_8), 45_000
        )
        val eventId = JSONObject(response).optString("event_id")
        require(eventId.isNotBlank()) { "Gradio не вернул event_id для задачи генерации" }
        return eventId
    }

    private fun awaitResult(
        eventId: String,
        token: String,
        onProgress: (Progress) -> Unit
    ): JSONArray {
        val connection = (URL("$BASE_URL/gradio_api/call/$API_NAME/$eventId").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30_000
            readTimeout = 240_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("X-HF-Authorization", "Bearer $token")
            setRequestProperty("Accept", "text/event-stream")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw httpError(code, readText(connection.errorStream))
            var event = ""
            val data = StringBuilder()
            connection.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    when {
                        line.startsWith("event:") -> event = line.substringAfter(':').trim()
                        line.startsWith("data:") -> {
                            if (data.isNotEmpty()) data.append('\n')
                            data.append(line.substringAfter(':').trim())
                        }
                        line.isBlank() && data.isNotEmpty() -> {
                            val raw = data.toString()
                            data.setLength(0)
                            if (event == "complete") {
                                return parseResultArray(raw)
                            }
                            if (event == "error") throw IllegalStateException("Hunyuan3D завершил задачу с ошибкой: ${raw.take(500)}")
                            val progress = parseProgress(raw)
                            if (progress != null) onProgress(progress)
                            event = ""
                        }
                    }
                }
            }
            throw IllegalStateException("Поток Hugging Face завершился до события complete")
        } finally {
            connection.disconnect()
        }
    }

    private fun parseResultArray(raw: String): JSONArray {
        val parsed = org.json.JSONTokener(raw).nextValue()
        if (parsed is JSONArray) return parsed
        if (parsed is JSONObject) {
            val output = parsed.optJSONObject("output")
            val values = output?.optJSONArray("data")
            if (values != null) return values
        }
        throw IllegalStateException("Неожиданный формат результата Hunyuan3D")
    }

    private fun parseProgress(raw: String): Progress? = try {
        val value = JSONObject(raw)
        val message = value.optString("msg")
        val position = value.optInt("rank", -1)
        when (message) {
            "estimation" -> Progress("QUEUE", "Оценка позиции в очереди.")
            "process_starts" -> Progress("GENERATING", "GPU начал обработку изображения.")
            "progress" -> {
                val progress = value.optJSONObject("progress")
                Progress("GENERATING", progress?.optString("desc")?.takeIf { it.isNotBlank() }
                    ?: "Выполняется генерация 3D-геометрии.")
            }
            else -> if (position >= 0) Progress("QUEUE", "Позиция в очереди: ${position + 1}.") else null
        }
    } catch (_: Exception) { null }

    private fun extractOutputFile(result: JSONArray): JSONObject {
        val first = result.optJSONObject(0)
            ?: throw IllegalStateException("Hunyuan3D не вернул GLB-файл в первом выходном параметре")
        val path = first.optString("path")
        val url = first.optString("url")
        require(path.isNotBlank() || url.startsWith("https://")) {
            "Результат Gradio не содержит путь или HTTPS-ссылку на GLB"
        }
        return first
    }

    private fun downloadOutput(file: JSONObject, token: String): ByteArray {
        val suppliedUrl = file.optString("url")
        val path = file.optString("path")
        val target = when {
            suppliedUrl.startsWith("https://") -> suppliedUrl
            suppliedUrl.startsWith("/") -> "$BASE_URL$suppliedUrl"
            path.isNotBlank() -> "$BASE_URL/gradio_api/file=" + path.split('/').joinToString("/") {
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
            if (code !in 200..299) throw httpError(code, readText(connection.errorStream))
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
