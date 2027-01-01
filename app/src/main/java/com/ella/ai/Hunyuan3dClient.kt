package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/**
 * Gradio API client for the deployed official Tencent Hunyuan3D-2 Space.
 * The API name and input order are taken from the Space's public gradio_app.py.
 * No token or image payload is written to logs.
 */
internal object Hunyuan3dClient {
    private const val BASE_URL = "https://tencent-hunyuan3d-2.hf.space"
    private const val MAX_IMAGE_BYTES = 12 * 1024 * 1024
    private const val MAX_GLB_BYTES = 64 * 1024 * 1024
    internal const val UPLOAD_READ_TIMEOUT_MS = 180_000
    internal const val HF_AUTH_HEADER = "X-HF-Authorization"
    internal const val SHAPE_GENERATION_API = "shape_generation"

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
        val uploadedPath = uploadImage(pngBytes, token, onProgress)
        val fileData = JSONObject()
            .put("path", uploadedPath)
            .put("url", JSONObject.NULL)
            .put("size", pngBytes.size)
            .put("orig_name", "ella_reference.png")
            .put("mime_type", "image/png")
            .put("meta", JSONObject().put("_type", "gradio.FileData"))

        // Discover the published Gradio API endpoint instead of relying on the
        // legacy /config route (the live Space currently returns HTTP 405 there).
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
        .put(30).put(5.0).put(1234).put(256).put(true).put(8000).put(false))

    internal fun formatQueueErrorMessage(raw: String, eventId: String): String {
        val detail = raw.trim()
        val diagnostic = if (detail.isBlank() || detail == "null") {
            "Space прислал событие error без текста (data=null); сервер не передал traceback. ID задачи: $eventId."
        } else {
            detail.take(700)
        }
        return "Генерация Tencent завершилась ошибкой: $diagnostic"
    }

    internal fun uploadEndpoint(): String = uploadEndpoints().first()
    // The deployed Space README pins Gradio 4.44.0 and gradio_app.py.
    // That version exposes /upload; /gradio_api/upload is a newer route and
    // returns 404 here. Do not probe it before sending the real multipart body.
    internal fun uploadEndpoints(): List<String> = listOf("$BASE_URL/upload")
    internal fun fileEndpoint(path: String): String = "$BASE_URL/file=" + path.split('/').joinToString("/") {
        URLEncoder.encode(it, "UTF-8").replace("+", "%20")
    }
    internal fun callEndpoint(apiName: String): String = "$BASE_URL/call/" + apiName.trim('/')
    internal fun callResultEndpoint(apiName: String, eventId: String): String =
        callEndpoint(apiName) + "/" + URLEncoder.encode(eventId, "UTF-8")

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

    private fun uploadImage(bytes: ByteArray, token: String, onProgress: (Progress) -> Unit): String {
        val boundary = "EllaBoundary-${UUID.randomUUID()}"
        val body = ByteArrayOutputStream()
        body.write("--$boundary\r\n".toByteArray())
        body.write("Content-Disposition: form-data; name=\"files\"; filename=\"ella_reference.png\"\r\n".toByteArray())
        body.write("Content-Type: image/png\r\n\r\n".toByteArray())
        body.write(bytes)
        body.write("\r\n--$boundary--\r\n".toByteArray())
        var lastNotFound: HttpStatusException? = null
        for (endpoint in uploadEndpoints()) {
            try {
                onProgress(Progress("UPLOAD", "Передаю PNG через ${URL(endpoint).path}; ожидаю ответ Space (лимит 180 секунд)."))
                val response = request(
                    endpoint, "POST", token,
                    "multipart/form-data; boundary=$boundary", body.toByteArray(),
                    UPLOAD_READ_TIMEOUT_MS, closeConnection = true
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
            } catch (error: java.net.SocketTimeoutException) {
                throw IllegalStateException(
                    "Таймаут загрузки PNG: endpoint ${URL(endpoint).path} не ответил за 180 секунд. " +
                        "Автоматически повторять POST не стал, чтобы не создать дубликат загрузки.",
                    error
                )
            } catch (error: HttpStatusException) {
                if (error.statusCode != 404) throw error
                lastNotFound = error
            } catch (error: IOException) {
                throw IllegalStateException(
                    "Сетевой обрыв при загрузке PNG через ${URL(endpoint).path}: " +
                        "${error.javaClass.simpleName}: ${error.message ?: "соединение закрыто сервером"}. " +
                        "Запрос не повторялся автоматически.",
                    error
                )
            }
        }
        throw IllegalStateException(
            "Tencent Space не принимает загрузку по /upload (HTTP 404). " +
                "Проверь доступность Space и опубликованный маршрут Gradio.",
            lastNotFound
        )
    }

    private fun submit(payload: JSONObject, token: String, onProgress: (Progress) -> Unit): JSONArray {
        // Tencent publishes shape_generation as the Generate button callback.
        // Gradio 4.44.0 derives the API name from the callback function. Skip
        // /info discovery: the live Space ingress answers HTTP 405 on that route.
        val apiName = SHAPE_GENERATION_API
        onProgress(Progress("QUEUE", "Ставлю генерацию в очередь GPU (API=$apiName)."))
        val joined = JSONObject(request(
            callEndpoint(apiName), "POST", token,
            "application/json", payload.toString().toByteArray(Charsets.UTF_8), 45_000
        ))
        val eventId = joined.optString("event_id")
        require(eventId.isNotBlank()) { "Gradio не вернул event_id после постановки задачи в очередь" }
        onProgress(Progress("GENERATING", "Задача принята очередью Tencent. Ожидаю GPU и экспорт GLB."))

        return awaitCallResult(apiName, eventId, token, onProgress)
    }

    private fun awaitCallResult(
        apiName: String,
        eventId: String,
        token: String,
        onProgress: (Progress) -> Unit
    ): JSONArray {
        val endpoint = callResultEndpoint(apiName, eventId)
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30_000
            readTimeout = 900_000
            setRequestProperty(HF_AUTH_HEADER, "Bearer $token")
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw httpError(code, URL(endpoint).path + ": " + readText(connection.errorStream))
            }
            var event = ""
            val data = StringBuilder()
            var completed: JSONArray? = null

            fun consumeEvent() {
                if (data.isEmpty()) return
                val raw = data.toString()
                data.setLength(0)
                when (event) {
                    "complete" -> {
                        val parsed = org.json.JSONTokener(raw).nextValue()
                        completed = when (parsed) {
                            is JSONArray -> parsed
                            is JSONObject -> parsed.optJSONObject("output")?.optJSONArray("data")
                            else -> null
                        } ?: throw IllegalStateException("Tencent вернул неизвестный формат результата shape_generation")
                    }
                    "error" -> throw IllegalStateException(formatQueueErrorMessage(raw, eventId))
                    "generating" -> onProgress(Progress("GENERATING", "Tencent выполняет генерацию 3D-геометрии."))
                    "heartbeat" -> Unit
                }
                event = ""
            }

            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("event:") -> event = line.substringAfter(':').trim()
                        line.startsWith("data:") -> {
                            if (data.isNotEmpty()) data.append('\n')
                            data.append(line.substringAfter(':').trim())
                        }
                        line.isBlank() -> {
                            consumeEvent()
                            if (completed != null) return completed!!
                        }
                    }
                }
            }
            return completed ?: throw IllegalStateException(
                "Поток Gradio Tencent завершился до результата GLB"
            )
        } catch (error: java.net.SocketTimeoutException) {
            throw IllegalStateException(
                "Tencent Hunyuan3D не прислал результат за 15 минут. Проверь доступность Space и очередь GPU.",
                error
            )
        } finally {
            connection.disconnect()
        }
    }

    internal fun extractOutputFile(result: JSONArray): JSONObject {
        val first = result.opt(0)
        var file = when (first) {
            is JSONObject -> first
            is String -> JSONObject().put("path", first)
            else -> throw IllegalStateException("Hunyuan3D не вернул путь GLB в первом выходном параметре")
        }

        // Gradio 4.44 serializes gr.update(value=...) as
        // {"__type__":"update","value":<postprocessed component value>}.
        // File outputs therefore keep FileData.path/url one level below "value".
        repeat(3) {
            if (file.optString("path").isNotBlank() || file.optString("url").isNotBlank()) {
                return@repeat
            }
            val wrapped = file.opt("value")
            file = when (wrapped) {
                is JSONObject -> wrapped
                is String -> JSONObject().put("path", wrapped)
                else -> return@repeat
            }
        }

        val path = file.optString("path")
        val url = file.optString("url")
        require(path.isNotBlank() || url.startsWith("https://")) {
            "Результат Gradio не содержит путь или HTTPS-ссылку на GLB (проверены FileData и gr.update.value)"
        }
        return file
    }

    internal fun downloadEndpoint(file: JSONObject): String {
        val path = file.optString("path")
        // FileData.path is the canonical server-side path. Prefer it over url:
        // some Space responses incorrectly prefix the relative URL with /call/shape/.
        val target = if (path.isNotBlank()) {
            fileEndpoint(path)
        } else {
            val suppliedUrl = file.optString("url")
            when {
                suppliedUrl.startsWith("https://") -> suppliedUrl
                suppliedUrl.startsWith("/") -> "$BASE_URL$suppliedUrl"
                else -> throw IllegalStateException("Неизвестный адрес GLB")
            }
        }
        val parsedTarget = URL(target)
        require(parsedTarget.protocol == "https" && parsedTarget.host == URL(BASE_URL).host &&
            parsedTarget.path.startsWith("/file=")) {
            "Hugging Face вернул недопустимый маршрут файла; ожидается /file=…"
        }
        return target
    }

    private fun downloadOutput(file: JSONObject, token: String): ByteArray =
        requestBytes(downloadEndpoint(file), token, MAX_GLB_BYTES)

    private fun request(
        url: String,
        method: String,
        token: String,
        contentType: String,
        body: ByteArray,
        timeout: Int,
        closeConnection: Boolean = false
    ): String = requestBytes(
        url, token, 4 * 1024 * 1024, method, contentType, body, timeout, closeConnection
    ).toString(Charsets.UTF_8)

    private fun requestBytes(
        url: String,
        token: String,
        maxBytes: Int,
        method: String = "GET",
        contentType: String? = null,
        body: ByteArray? = null,
        timeout: Int = 90_000,
        closeConnection: Boolean = false
    ): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        var requestStage = "CONNECT"
        var bytesWritten = 0
        try {
            connection.requestMethod = method
            connection.connectTimeout = 30_000
            connection.readTimeout = timeout
            connection.setRequestProperty(HF_AUTH_HEADER, "Bearer $token")
            connection.setRequestProperty("Accept", "*/*")
            if (closeConnection) connection.setRequestProperty("Connection", "close")
            if (contentType != null) connection.setRequestProperty("Content-Type", contentType)
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                requestStage = "WRITE_BODY"
                connection.outputStream.use { output ->
                    var offset = 0
                    while (offset < body.size) {
                        val count = minOf(64 * 1024, body.size - offset)
                        output.write(body, offset, count)
                        offset += count
                        bytesWritten = offset
                    }
                    output.flush()
                }
            }
            requestStage = "READ_RESPONSE"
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
        } catch (error: java.net.SocketTimeoutException) {
            throw error
        } catch (error: IOException) {
            if (URL(url).path == "/upload") {
                throw IOException(
                    "Этап $requestStage; передано $bytesWritten из ${body?.size ?: 0} байт; " +
                        "${error.javaClass.simpleName}: ${error.message ?: "соединение закрыто"}.",
                    error
                )
            }
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun readText(input: InputStream?): String =
        try { input?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(1200) }.orEmpty() }
        catch (_: Exception) { "" }

    internal fun formatHttpErrorMessage(code: Int, detail: String): String {
        val diagnostic = detail.trim().replace(Regex("\\s+"), " ").take(500)
        val suffix = if (diagnostic.isNotBlank()) " Подробности: $diagnostic" else ""
        return when (code) {
            401, 403 -> "Hugging Face отклонил токен или не разрешил доступ к Space (HTTP $code). Проверь токен с ролью Read и доступ к модели."
            413 -> "Изображение слишком большое для Hugging Face (HTTP 413)."
            429 -> "Достигнут лимит или очередь Hunyuan3D заполнена (HTTP 429). Подожди сброса квоты и повтори позже."
            in 500..599 -> "Сервер Hunyuan3D временно недоступен (HTTP $code). Неуспешный этап и ответ сервера:$suffix"
            else -> "Ошибка Hugging Face HTTP $code$suffix"
        }
    }

    private fun httpError(code: Int, detail: String): IllegalStateException =
        HttpStatusException(code, formatHttpErrorMessage(code, detail))

    private class HttpStatusException(val statusCode: Int, message: String) : IllegalStateException(message)
}
