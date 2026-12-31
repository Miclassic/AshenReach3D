package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Official Tencent Hunyuan3D-Part P3-SAM adapter. API names are discovered at runtime. */
internal object Hunyuan3dPartClient {
    private const val BASE_URL = "https://tencent-hunyuan3d-part.hf.space"
    private const val MAX_NPY_BYTES = 16 * 1024 * 1024

    data class Result(val faceIds: IntArray, val segmentedFaceCount: Int)

    fun segment(glb: ByteArray, token: String, onProgress: (Hunyuan3dClient.Progress) -> Unit = {}): Result {
        Hunyuan3dClient.validateGlb(glb)
        require(token.startsWith("hf_")) { "Для P3-SAM нужен Hugging Face token с ролью Read." }
        onProgress(Hunyuan3dClient.Progress("PART_DISCOVERY", "Проверяю API официального Hunyuan3D-Part."))
        val apiName = discoverSegmentApi(token)
        onProgress(Hunyuan3dClient.Progress("PART_UPLOAD", "Загружаю GLB в P3-SAM для смысловой сегментации."))
        val path = upload(glb, token)
        val file = JSONObject().put("path", path).put("url", JSONObject.NULL).put("size", glb.size)
            .put("orig_name", "ella_hunyuan3d.glb").put("mime_type", "model/gltf-binary")
            .put("meta", JSONObject().put("_type", "gradio.FileData"))
        val payload = JSONObject().put("data", JSONArray().put(file).put(true).put(0.95).put(42))
        onProgress(Hunyuan3dClient.Progress("P3SAM_QUEUE", "P3-SAM принял модель; ожидаю разметку треугольников."))
        val eventId = submit(apiName, payload, token)
        val outputs = awaitResult(apiName, eventId, token) { onProgress(it) }
        val faceFile = outputs.optJSONObject(1)
            ?: throw IllegalStateException("P3-SAM не вернул face_id.npy во втором выходном параметре.")
        onProgress(Hunyuan3dClient.Progress("P3SAM_DOWNLOAD", "Получаю массив меток сегментов face_id.npy."))
        val ids = parseNpyFaceIds(download(faceFile, token))
        val labeledCount = ids.count { it >= 0 }
        require(labeledCount > 0) { "P3-SAM не выделил ни одного треугольника." }
        onProgress(Hunyuan3dClient.Progress("P3SAM_READY", "P3-SAM разметил " + labeledCount + " из " + ids.size +
            " треугольников; меток частей: " + ids.filter { it >= 0 }.toSet().size +
            ". Неразмеченные грани будут присоединены к ближайшей части по геометрии."))
        return Result(ids, ids.size)
    }

    internal fun parseNpyFaceIds(bytes: ByteArray): IntArray {
        require(bytes.size in 12..MAX_NPY_BYTES) { "Некорректный размер face_id.npy." }
        require(bytes.copyOfRange(0, 6).contentEquals(byteArrayOf(0x93.toByte(), 0x4e, 0x55, 0x4d, 0x50, 0x59))) {
            "P3-SAM вернул файл, который не является NumPy NPY."
        }
        val major = bytes[6].toInt() and 255
        val headerLengthBytes = when (major) { 1 -> 2; 2, 3 -> 4; else -> error("Неподдерживаемая версия NPY: " + major) }
        val headerLength = if (headerLengthBytes == 2) {
            (bytes[8].toInt() and 255) or ((bytes[9].toInt() and 255) shl 8)
        } else ByteBuffer.wrap(bytes, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
        require(headerLength in 1..65536 && 8 + headerLengthBytes + headerLength <= bytes.size) {
            "Некорректная длина заголовка NPY."
        }
        val dataOffset = 8 + headerLengthBytes + headerLength
        val header = String(bytes, 8 + headerLengthBytes, headerLength, Charsets.US_ASCII)
        val descr = Regex("""['"]descr['"]\s*:\s*['"]([<>=|])([iu])([1248])['"]""").find(header)
            ?: error("Неизвестный тип элементов face_id.npy.")
        val endian = descr.groupValues[1]
        val kind = descr.groupValues[2]
        val width = descr.groupValues[3].toInt()
        require((kind == "i" && width in setOf(4, 8)) || (kind == "u" && width == 4)) {
            "Ожидается целочисленный массив face_id.npy (int32/int64/uint32)."
        }
        val shape = Regex("""['"]shape['"]\s*:\s*\(\s*(\d+)\s*,?\s*\)""").find(header)
            ?: error("face_id.npy должен содержать одномерный массив меток.")
        val count = shape.groupValues[1].toInt()
        require(count in 1..3_000_000 && dataOffset.toLong() + count.toLong() * width == bytes.size.toLong()) {
            "Размер массива face_id.npy не совпадает с заголовком."
        }
        val buffer = ByteBuffer.wrap(bytes, dataOffset, bytes.size - dataOffset)
            .order(if (endian == ">") ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN)
        return IntArray(count) {
            when (width) {
                4 -> if (kind == "i") buffer.int else buffer.int.toLong().and(0xffffffffL).toInt()
                8 -> {
                    val value = buffer.long
                    require(value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "ID сегмента выходит за диапазон Int32." }
                    value.toInt()
                }
                else -> error("Unsupported NPY integer width")
            }
        }
    }

    private fun discoverSegmentApi(token: String): String {
        val info = JSONObject(request("$BASE_URL/gradio_api/info", token))
        val endpoints = info.optJSONObject("named_endpoints")
        val key = endpoints?.keys()?.asSequence()?.firstOrNull {
            it.trim('/').substringAfterLast('/').equals("segment", true)
        }
        if (!key.isNullOrBlank()) return key.trim('/')
        val config = JSONObject(request("$BASE_URL/config", token))
        val dependencies = config.optJSONArray("dependencies") ?: JSONArray()
        for (i in 0 until dependencies.length()) {
            val api = dependencies.optJSONObject(i)?.optString("api_name").orEmpty()
            if (api.isNotBlank() && api.trim('/').substringAfterLast('/').equals("segment", true)) return api.trim('/')
        }
        throw IllegalStateException("В официальном Hunyuan3D-Part не найден API endpoint segment. Space мог изменить интерфейс; запрос остановлен без угадывания fn_index.")
    }

    private fun upload(bytes: ByteArray, token: String): String {
        val boundary = "EllaPart-" + UUID.randomUUID()
        val body = ByteArrayOutputStream()
        body.write(("--" + boundary + "\r\n").toByteArray())
        body.write("Content-Disposition: form-data; name=\"files\"; filename=\"ella_hunyuan3d.glb\"\r\n".toByteArray())
        body.write("Content-Type: model/gltf-binary\r\n\r\n".toByteArray())
        body.write(bytes)
        body.write(("\r\n--" + boundary + "--\r\n").toByteArray())
        val response = JSONArray(request("$BASE_URL/gradio_api/upload", token, "POST",
            "multipart/form-data; boundary=" + boundary, body.toByteArray(), 90000))
        val first = response.opt(0)
        val path = when (first) {
            is JSONObject -> first.optString("path", first.optString("name"))
            is String -> first
            else -> ""
        }
        require(path.isNotBlank()) { "Hugging Face не вернул путь загруженного GLB для P3-SAM." }
        return path
    }

    private fun submit(api: String, payload: JSONObject, token: String): String {
        val response = JSONObject(request("$BASE_URL/gradio_api/call/" + api, token, "POST",
            "application/json", payload.toString().toByteArray(Charsets.UTF_8), 45000))
        return response.optString("event_id").also { require(it.isNotBlank()) { "P3-SAM не вернул event_id." } }
    }

    private fun awaitResult(api: String, eventId: String, token: String,
                            onProgress: (Hunyuan3dClient.Progress) -> Unit): JSONArray {
        val connection = URL("$BASE_URL/gradio_api/call/" + api + "/" + eventId).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 30000
            // P3-SAM may need several minutes on a cold/shared GPU.
            // Four minutes was too short for valid queued segmentation jobs.
            connection.readTimeout = 900000
            connection.setRequestProperty("Authorization", "Bearer " + token)
            connection.setRequestProperty("X-HF-Authorization", "Bearer " + token)
            connection.setRequestProperty("Accept", "text/event-stream")
            val code = connection.responseCode
            if (code !in 200..299) error("Hunyuan3D-Part HTTP " + code + ": " +
                (connection.errorStream?.bufferedReader()?.use { it.readText().take(500) } ?: ""))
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
                                val parsed = org.json.JSONTokener(raw).nextValue()
                                if (parsed is JSONArray) return parsed
                                if (parsed is JSONObject) parsed.optJSONObject("output")?.optJSONArray("data")?.let { return it }
                                error("P3-SAM вернул неизвестный формат результата.")
                            }
                            if (event == "error") error("P3-SAM завершился с ошибкой: " + raw.take(500))
                            val msg = runCatching { JSONObject(raw).optString("msg") }.getOrDefault("")
                            if (msg == "process_starts") onProgress(Hunyuan3dClient.Progress("P3SAM_RUNNING", "GPU выполняет сегментацию P3-SAM."))
                            else if (msg == "estimation") onProgress(Hunyuan3dClient.Progress("P3SAM_QUEUE", "P3-SAM ожидает свободный GPU."))
                            event = ""
                        }
                    }
                }
            }
            error("Поток P3-SAM завершился до complete.")
        } catch (error: java.net.SocketTimeoutException) {
            throw IllegalStateException(
                "P3-SAM не прислал результат за 15 минут. Задача могла остаться в очереди или GPU занят; исходный GLB уже сохранён локально.",
                error
            )
        } finally { connection.disconnect() }
    }

    private fun download(file: JSONObject, token: String): ByteArray {
        val supplied = file.optString("url")
        val path = file.optString("path")
        val target = when {
            supplied.startsWith("https://") -> supplied
            path.isNotBlank() -> "$BASE_URL/gradio_api/file=" + path.split('/').joinToString("/") {
                URLEncoder.encode(it, "UTF-8").replace("+", "%20")
            }
            else -> error("P3-SAM не вернул путь к face_id.npy.")
        }
        val url = URL(target)
        require(url.protocol == "https" && url.host == URL(BASE_URL).host) { "P3-SAM вернул недоверенный адрес файла." }
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 30000
            connection.readTimeout = 90000
            connection.setRequestProperty("Authorization", "Bearer " + token)
            connection.setRequestProperty("X-HF-Authorization", "Bearer " + token)
            val code = connection.responseCode
            if (code !in 200..299) error("Не удалось скачать face_id.npy: HTTP " + code + ".")
            val out = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16384)
                var total = 0
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= MAX_NPY_BYTES) { "face_id.npy превышает допустимый размер." }
                    out.write(buffer, 0, n)
                }
            }
            return out.toByteArray()
        } finally { connection.disconnect() }
    }

    private fun request(url: String, token: String, method: String = "GET",
                        contentType: String? = null, body: ByteArray? = null, timeout: Int = 60000): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 30000
            connection.readTimeout = timeout
            connection.setRequestProperty("Authorization", "Bearer " + token)
            connection.setRequestProperty("X-HF-Authorization", "Bearer " + token)
            if (contentType != null) connection.setRequestProperty("Content-Type", contentType)
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(2 * 1024 * 1024) }.orEmpty()
            if (code !in 200..299) error("Hugging Face Part HTTP " + code + ": " + text.take(500))
            return text
        } finally { connection.disconnect() }
    }
}