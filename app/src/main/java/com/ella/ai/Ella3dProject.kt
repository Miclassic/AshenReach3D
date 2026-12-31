package com.ella.ai

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * Safe reader for the portable Ella 3D project container.
 *
 * The archive deliberately keeps render data in glTF 2.0 while storing
 * editable semantics and physical authoring metadata in small JSON documents.
 */
object Ella3dProject {
    private const val MAX_ARCHIVE_BYTES = 96 * 1024 * 1024
    private const val MAX_SCENE_BYTES = 64 * 1024 * 1024
    private const val MAX_MANIFEST_BYTES = 1024 * 1024
    private const val MAX_PARAMETERS_BYTES = 4 * 1024 * 1024
    private const val MAX_ENTRIES = 260

    data class PartMetadata(
        val id: String,
        val glbNodeName: String,
        val name: String,
        val role: String,
        val parentId: String?,
        val editability: String,
        val massKg: Float?,
        val centerOfMass: List<Float>?
    )

    data class Project(
        val name: String,
        val sceneGlb: ByteArray,
        val parts: List<PartMetadata>,
        val parameters: JSONObject,
        val manifest: JSONObject
    )

    fun read(bytes: ByteArray): Project {
        require(bytes.size in 22..MAX_ARCHIVE_BYTES) { "Размер .ella3d должен быть от 22 байт до 96 МБ" }
        val entries = linkedMapOf<String, ByteArray>()
        var totalUncompressed = 0L
        var entryCount = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                require(entryCount <= MAX_ENTRIES) { "В архиве слишком много файлов" }
                val path = entry.name
                val normalizedPath = if (entry.isDirectory) path.trimEnd('/') else path
                require(isSafePath(normalizedPath)) { "Недопустимый путь в .ella3d: $path" }
                if (entry.isDirectory) {
                    require(normalizedPath == "references") { "Неизвестная папка проекта: $path" }
                    zip.closeEntry()
                    continue
                }
                require(path in setOf("scene.glb", "manifest.json", "parameters.json") ||
                    path.startsWith("references/")) { "Неизвестный файл проекта: $path" }
                require(!entries.containsKey(path)) { "Повторяющийся файл в архиве: $path" }
                val limit = when (path) {
                    "scene.glb" -> MAX_SCENE_BYTES
                    "manifest.json" -> MAX_MANIFEST_BYTES
                    "parameters.json" -> MAX_PARAMETERS_BYTES
                    else -> 8 * 1024 * 1024
                }
                val output = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                var entryBytes = 0
                while (true) {
                    val count = zip.read(chunk)
                    if (count < 0) break
                    entryBytes += count
                    totalUncompressed += count
                    require(entryBytes <= limit && totalUncompressed <= MAX_ARCHIVE_BYTES) {
                        "Файл проекта превышает допустимый размер: $path"
                    }
                    output.write(chunk, 0, count)
                }
                entries[path] = output.toByteArray()
                zip.closeEntry()
            }
        }
        val scene = entries["scene.glb"] ?: error("В .ella3d отсутствует scene.glb")
        val manifestBytes = entries["manifest.json"] ?: error("В .ella3d отсутствует manifest.json")
        val manifest = JSONObject(manifestBytes.toString(Charsets.UTF_8))
        require(manifest.optString("format") == "ella3d") { "Неизвестный формат проекта" }
        require(manifest.optInt("schemaVersion", -1) == 1) { "Неподдерживаемая версия .ella3d" }
        val projectName = manifest.optString("name", "Ella project").trim().take(120)
        require(projectName.isNotEmpty()) { "У проекта должно быть имя" }

        val partArray = manifest.optJSONArray("parts") ?: error("В manifest.json отсутствует parts")
        require(partArray.length() in 1..256) { "Количество деталей должно быть от 1 до 256" }
        val parts = (0 until partArray.length()).map { index ->
            val item = partArray.getJSONObject(index)
            val id = item.optString("id").trim()
            val nodeName = item.optString("glbNodeName").trim()
            val name = item.optString("name").trim().take(80)
            val role = item.optString("role", "part").trim().take(80)
            val parent = item.optString("parentId").trim().takeIf { it.isNotEmpty() && it != "null" }
            val editability = item.optString("editability", "mesh")
            val mass = if (item.has("massKg") && !item.isNull("massKg")) item.optDouble("massKg", Double.NaN).toFloat() else null
            val centerArray = item.optJSONArray("centerOfMass")
            val center = centerArray?.let { array ->
                require(array.length() == 3) { "centerOfMass должен содержать три координаты" }
                (0..2).map { array.getDouble(it).toFloat() }
            }
            require(id.isNotBlank() && nodeName.isNotBlank() && name.isNotBlank()) {
                "У детали $index отсутствует id, glbNodeName или name"
            }
            require(editability in setOf("parametric", "mesh", "hybrid")) { "Неизвестный режим редактирования: $editability" }
            require(mass == null || mass.isFinite() && mass > 0f) { "Масса должна быть положительным конечным числом" }
            require(center == null || center.all { it.isFinite() }) { "centerOfMass содержит некорректные координаты" }
            PartMetadata(id, nodeName, name, role, parent, editability, mass, center)
        }
        require(parts.map { it.id }.toSet().size == parts.size) { "Идентификаторы деталей должны быть уникальными" }
        val ids = parts.map { it.id }.toSet()
        parts.forEach { part ->
            require(part.parentId == null || part.parentId in ids) { "Родитель детали ${part.name} не найден" }
            require(part.parentId != part.id) { "Деталь не может быть родителем самой себе" }
        }
        parts.forEach { start ->
            val visited = mutableSetOf<String>()
            var current: PartMetadata? = start
            while (current != null) {
                require(visited.add(current.id)) { "В иерархии деталей обнаружен цикл" }
                current = current.parentId?.let { parentId -> parts.firstOrNull { it.id == parentId } }
            }
        }
        val parameters = entries["parameters.json"]?.let { JSONObject(it.toString(Charsets.UTF_8)) } ?: JSONObject()
        return Project(projectName, scene, parts, parameters, manifest)
    }

    private fun isSafePath(path: String): Boolean {
        if (path.isBlank() || path.startsWith("/") || path.startsWith("\\") || path.contains('\\')) return false
        val segments = path.split('/')
        return segments.none { it.isBlank() || it == "." || it == ".." } &&
            path.length <= 240
    }
}
