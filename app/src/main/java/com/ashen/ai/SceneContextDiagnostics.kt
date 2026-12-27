package com.ashen.ai

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

internal data class SceneMeshSnapshot(
    val id: String,
    val name: String,
    val vertexCount: Int,
    val triangleCount: Int,
    val normalValueCount: Int,
    val uvValueCount: Int,
    val boundsMin: List<Double>?,
    val boundsMax: List<Double>?,
    val validationIssues: List<String> = emptyList(),
    val qualitySummary: String = "",
    val indexValueCount: Int = triangleCount * 3
)

internal data class ScenePlanningObjectSnapshot(
    val id: Int,
    val name: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val assemblyId: String = ""
)

internal data class SceneObjectSnapshot(
    val id: Int,
    val name: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val rotationX: Double,
    val rotationY: Double,
    val rotationZ: Double,
    val scale: Double,
    val meshType: Int,
    val mesh: SceneMeshSnapshot?,
    val textureWidth: Int,
    val textureHeight: Int,
    val textureRgbaBase64: String
)

/** Evidence-based diagnostic summary of the persisted Studio scene for Ella. */
internal object SceneContextDiagnostics {
    fun build(root: JSONObject): String {
        val objects = root.optJSONArray("objects") ?: JSONArray()
        val savedAtEpochMs = root.optLong("savedAtEpochMs", 0L)
        val snapshots = (0 until min(objects.length(), MAX_OBJECTS)).mapNotNull { index ->
            val item = objects.optJSONObject(index) ?: return@mapNotNull null
            val meshJson = item.optJSONObject("meshData")
            val positions = meshJson?.optJSONArray("positions")
            val indices = meshJson?.optJSONArray("indices")
            SceneObjectSnapshot(
                id = item.optInt("id", -1),
                name = item.optString("name", "Без имени"),
                x = item.optDouble("x", Double.NaN),
                y = item.optDouble("y", Double.NaN),
                z = item.optDouble("z", Double.NaN),
                rotationX = item.optDouble("rotationX", Double.NaN),
                rotationY = item.optDouble("rotationY", Double.NaN),
                rotationZ = item.optDouble("rotationZ", Double.NaN),
                scale = item.optDouble("scale", Double.NaN),
                meshType = item.optInt("meshType", 0),
                mesh = meshJson?.let {
                    val normals = it.optJSONArray("normals")
                    val uvs = it.optJSONArray("uvs")
                    val positionValues = (0 until (positions?.length() ?: 0))
                        .map { n -> positions!!.optDouble(n, Double.NaN).toFloat() }
                    val indexValues = (0 until (indices?.length() ?: 0))
                        .map { n -> indices!!.optInt(n, -1) }
                    val normalValues = (0 until (normals?.length() ?: 0))
                        .map { n -> normals!!.optDouble(n, Double.NaN).toFloat() }
                    val uvValues = (0 until (uvs?.length() ?: 0))
                        .map { n -> uvs!!.optDouble(n, Double.NaN).toFloat() }
                    val meshId = it.optString("id", "не сохранён")
                    val meshName = it.optString("name", "Без имени")
                    val meshData = MeshData(
                        id = meshId, name = meshName, positions = positionValues,
                        indices = indexValues, normals = normalValues, uvs = uvValues
                    )
                    val validation = meshData.validate()
                    val quality = if (validation.isEmpty()) {
                        try {
                            val report = MeshQualityAnalyzer.inspect(meshData)
                            "degenerateTriangles=${report.degenerateTriangles}; boundaryEdges=${report.boundaryEdges}; " +
                                "nonManifoldEdges=${report.nonManifoldEdges}; surfaceArea=${number(report.surfaceArea.toDouble())}; " +
                                "usable=${report.isUsable}"
                        } catch (_: Throwable) { "quality analysis unavailable" }
                    } else "not run (structural validation failed)"
                    SceneMeshSnapshot(
                        id = meshId,
                        name = meshName,
                        vertexCount = (positions?.length() ?: 0) / 3,
                        triangleCount = (indices?.length() ?: 0) / 3,
                        normalValueCount = normals?.length() ?: 0,
                        uvValueCount = uvs?.length() ?: 0,
                        boundsMin = bounds(positions)?.first,
                        boundsMax = bounds(positions)?.second,
                        validationIssues = validation,
                        qualitySummary = quality,
                        indexValueCount = indices?.length() ?: 0
                    )
                },
                textureWidth = item.optInt("textureWidth", 0),
                textureHeight = item.optInt("textureHeight", 0),
                textureRgbaBase64 = item.optString("textureRgba", "")
            )
        }
        return formatCompact(snapshots, objects.length(), savedAtEpochMs)
    }

    /**
     * Small planning-only scene context for object creation. It deliberately omits mesh arrays,
     * topology diagnostics and texture payloads; the agent only needs to know what already exists
     * so it can preserve the scene and choose a non-conflicting placement.
     */
    fun buildPlanningContext(root: JSONObject, maxChars: Int = 1_600): String {
        val objects = root.optJSONArray("objects") ?: JSONArray()
        val snapshots = (0 until min(objects.length(), MAX_OBJECTS)).mapNotNull { index ->
            val item = objects.optJSONObject(index) ?: return@mapNotNull null
            ScenePlanningObjectSnapshot(
                id = item.optInt("id", -1),
                name = item.optString("name", "Без имени"),
                x = item.optDouble("x", 0.0),
                y = item.optDouble("y", 0.0),
                z = item.optDouble("z", 0.0),
                assemblyId = item.optString("assemblyId").take(36)
            )
        }
        return formatPlanningContext(snapshots, objects.length(), maxChars)
    }

    /** Pure formatter so creation-context size and preservation rules can be unit-tested. */
    fun formatPlanningContext(
        objects: List<ScenePlanningObjectSnapshot>,
        totalObjectCount: Int = objects.size,
        maxChars: Int = 1_600
    ): String {
        val out = StringBuilder("EXISTING SCENE (preserve every listed object; new objects must be added, not substituted)\n")
        out.append("object_count=").append(totalObjectCount).append('\n')
        var listed = 0
        for (item in objects) {
            val line = buildString {
                append('#').append(item.id).append(' ').append(item.name.take(42))
                if (item.assemblyId.isNotBlank()) append(" group=").append(item.assemblyId)
                append(" pos=(").append(number(item.x)).append(',')
                    .append(number(item.y)).append(',').append(number(item.z)).append(')')
            }
            if (out.length + line.length + 2 > maxChars) break
            out.append(line).append('\n')
            listed++
        }
        if (listed < totalObjectCount) out.append("omitted=").append(totalObjectCount - listed).append(" objects")
        return out.toString().take(maxChars)
    }

    /**
     * Compact prompt representation: keeps one machine-checked result per saved object.
     * The full human-readable formatter remains available for local diagnostics/tests.
     */
    fun formatCompact(
        objects: List<SceneObjectSnapshot>,
        totalObjectCount: Int = objects.size,
        savedAtEpochMs: Long = 0L,
        maxChars: Int = 5_500
    ): String {
        val out = StringBuilder("ELLA SCENE QA (saved snapshot; not a render screenshot)\n")
        out.append("objects=").append(totalObjectCount)
            .append("; listed=").append(objects.size)
            .append("; savedAt=").append(if (savedAtEpochMs > 0L) savedAtEpochMs else "unknown")
            .append('\n')
        var listed = 0
        for (item in objects) {
            val mesh = item.mesh
            val line = buildString {
                append("#").append(item.id).append(" ").append(item.name.take(48))
                append(" pos=(").append(number(item.x)).append(",").append(number(item.y)).append(",").append(number(item.z)).append(")")
                if (mesh == null) {
                    append(" builtin=").append(primitiveName(item.meshType))
                } else {
                    val indexErrors = mesh.validationIssues.filter {
                        it.contains("index", ignoreCase = true) || it.contains("Indices")
                    }
                    append(" mesh=").append(mesh.name.take(32))
                    append(" V=").append(mesh.vertexCount)
                    append(" I=").append(mesh.indexValueCount)
                    append(" T=").append(mesh.triangleCount)
                    append(" N=").append(mesh.normalValueCount)
                    append(" UV=").append(mesh.uvValueCount)
                    append(" index=").append(if (mesh.indexValueCount > 0 && indexErrors.isEmpty()) "PASS" else "FAIL")
                    append(" topology=").append(if (mesh.validationIssues.isEmpty() && mesh.indexValueCount > 0) "PASS" else "FAIL")
                    if (mesh.validationIssues.isNotEmpty()) append(" issues=").append(mesh.validationIssues.take(3).joinToString("|").take(180))
                    if (mesh.qualitySummary.isNotBlank()) append(" quality={").append(mesh.qualitySummary.take(170)).append("}")
                    if (mesh.boundsMin != null && mesh.boundsMax != null) {
                        append(" size=(")
                        append(number(mesh.boundsMax[0] - mesh.boundsMin[0])).append(",")
                        append(number(mesh.boundsMax[1] - mesh.boundsMin[1])).append(",")
                        append(number(mesh.boundsMax[2] - mesh.boundsMin[2])).append(")")
                    }
                }
            }
            val separator = if (listed == 0) "" else "\n"
            if (out.length + separator.length + line.length + 260 > maxChars) break
            out.append(separator).append(line)
            listed++
        }
        if (listed < totalObjectCount) {
            out.append("\nOMITTED=").append(totalObjectCount - listed)
                .append(" (prompt budget; these objects were NOT checked by the model)")
        }
        out.append("\nPASS means MeshData.validate accepted saved arrays; it does not prove visual quality or correct shape.")
        out.append("\nBoundary edges may be valid for open surfaces. No visual/render validation is available from this snapshot.")
        return out.toString()
    }

    /** Pure formatter kept separate from Android JSON APIs so it can be unit-tested on the JVM. */
    fun format(
        objects: List<SceneObjectSnapshot>,
        totalObjectCount: Int = objects.size,
        savedAtEpochMs: Long = 0L
    ): String {
        val out = StringBuilder(
            "\n\nСОХРАНЁННАЯ ДИАГНОСТИКА СЦЕНЫ ELLA ENGINE " +
                "(это данные сцены, НЕ скриншот и НЕ визуальная проверка рендера):"
        )
        out.append("\nОбъектов: ").append(totalObjectCount)
        out.append("\nsavedAtEpochMs=").append(if (savedAtEpochMs > 0L) savedAtEpochMs.toString() + " (Unix ms)" else "unknown")
        out.append("\nТрансформации: position=(x,y,z), rotation=(rotationX,rotationY,rotationZ) в радианах; scale — единый множитель.")
        out.append("\nГраницы меша ниже указаны в локальных координатах до scale и rotation.")
        if (objects.none { it.meshType == 3 }) {
            out.append("\nПРЕДУПРЕЖДЕНИЕ: в сохранённой сцене нет встроенного ground-plane (meshType=3); пол отсутствует как объект сцены.")
        }

        objects.forEach { item ->
            val id = item.id
            val meshType = item.meshType
            out.append("\n\nОБЪЕКТ id=").append(id)
                .append("; name=\"").append(item.name).append("\"")
                .append("; position=(").append(number(item.x)).append(",")
                .append(number(item.y)).append(",").append(number(item.z)).append(")")
                .append("; rotationRad=(").append(number(item.rotationX)).append(",")
                .append(number(item.rotationY)).append(",").append(number(item.rotationZ)).append(")")
                .append("; scale=").append(number(item.scale))
                .append("; meshType=").append(meshType)

            val mesh = item.mesh
            if (mesh == null) {
                out.append("; customMesh=нет; builtinPrimitive=").append(primitiveName(meshType))
                appendPrimitiveBounds(out, meshType)
                val primitiveMinY = if (meshType == 3) 0.0 else -1.0
                val primitiveMaxY = if (meshType == 3) 0.0 else 1.0
                appendWorldYRange(out, item,
                    listOf(-1.0, primitiveMinY, -1.0),
                    listOf(1.0, primitiveMaxY, 1.0))
            } else {
                out.append("; customMeshId=").append(mesh.id)
                    .append("; meshName=\"").append(mesh.name).append("\"")
                    .append("; vertices=").append(mesh.vertexCount)
                    .append("; triangles=").append(mesh.triangleCount)
                    .append("; indexValues=").append(mesh.indexValueCount)
                    .append("; indexArrayState=").append(if (mesh.indexValueCount > 0) "PRESENT" else "MISSING_OR_EMPTY")
                    .append("; normalValues=").append(mesh.normalValueCount)
                    .append("; uvValues=").append(mesh.uvValueCount)
                appendBounds(out, mesh.boundsMin, mesh.boundsMax)
                out.append("; geometryClass=").append(geometryClass(mesh.boundsMin, mesh.boundsMax))
                out.append("; indexIntegrity=").append(
                    if (mesh.indexValueCount > 0 && mesh.validationIssues.none { it.contains("Indices") || it.contains("index", ignoreCase = true) }) "PASS" else "FAIL_OR_NOT_AVAILABLE"
                )
                out.append("; topologyValidation=").append(
                    if (mesh.validationIssues.isEmpty() && mesh.indexValueCount > 0) "PASS" else
                        "FAIL(${mesh.validationIssues.size}): " + mesh.validationIssues.take(6).joinToString(" | ").ifBlank { "index array is missing or empty" }
                )
                if (mesh.qualitySummary.isNotBlank()) out.append("; meshQuality={").append(mesh.qualitySummary).append("}")
                appendWorldYRange(out, item, mesh.boundsMin, mesh.boundsMax)
            }
            if (mesh == null) out.append("; geometryClass=").append(
                if (meshType == 1) "sphere/ellipsoid primitive" else primitiveName(meshType) + " primitive"
            )

            val expectedBytes = item.textureWidth.toLong() * item.textureHeight.toLong() * 4L
            val encodedTexture = item.textureRgbaBase64
            val padding = encodedTexture.takeLastWhile { it == '=' }.length.coerceAtMost(2)
            val estimatedBytes = (encodedTexture.length.toLong() * 3L) / 4L - padding
            val textureState = when {
                item.textureWidth <= 0 || item.textureHeight <= 0 || encodedTexture.isBlank() -> "нет сохранённой текстуры"
                expectedBytes == estimatedBytes -> "данные RGBA присутствуют; размер " + item.textureWidth + "x" + item.textureHeight
                else -> "текстурные данные есть, но длина не совпадает с ожидаемыми RGBA-байтами"
            }
            out.append("; texture=").append(textureState)
            val textureSummary = textureColorSummary(encodedTexture, expectedBytes, item.textureWidth)
            if (textureSummary.isNotBlank()) out.append("; textureColors=").append(textureSummary)

            // StudioObject has no material/materialId/materialSlots field. The native renderer
            // currently chooses built-in face colors by object state, meshType and object id.
            out.append("; materialAssignment=НЕ ХРАНИТСЯ В StudioObject")
            val texturedCustomMesh = textureState.startsWith("данные RGBA") &&
                mesh != null && mesh.uvValueCount > 0
            out.append("; renderMaterialRule=").append(
                when {
                    texturedCustomMesh -> "сохранённая RGBA-текстура через UV; отдельный PBR-материал не назначается"
                    meshType == 3 -> "встроенный цвет пола (meshType=3)"
                    id == 2 -> "встроенный цвет солнца (id=2)"
                    else -> "встроенные серые цвета граней; возможна подсветка выделения/контакта"
                }
            )
            out.append("; creationSource=не записывается; доступны только имя объекта и имя/ID меша")
        }

        if (totalObjectCount > MAX_OBJECTS) {
            out.append("\n... список ограничен первыми ").append(MAX_OBJECTS).append(" объектами.")
        }
        out.append(
            "\n\nВАЖНО ДЛЯ ИНТЕРПРЕТАЦИИ: indexValues и indexArrayState показывают наличие и размер массива индексов; сами тысячи чисел намеренно не печатаются в текстовый контекст. " +
                "indexIntegrity=PASS означает, что сохранённый массив индексов присутствовал и не содержал ошибок индексации/полноты треугольников по MeshData.validate. " +
                "Не утверждай, что индексы отсутствуют, только потому что их значения не перечислены в этом отчёте. Если indexArrayState=MISSING_OR_EMPTY или topologyValidation=FAIL, " +
                "укажи точную причину из validationIssues. Проверка topologyValidation оценивает сохранённые массивы positions/indices/normals/uvs; PASS означает структурную валидность по MeshData.validate, " +
                "но не доказывает правильную форму, нормальную ориентацию или визуальное качество. meshQuality дополнительно сообщает вырожденные треугольники, " +
                "граничные и неманифолдные рёбра и площадь поверхности; boundaryEdges сами по себе не всегда являются ошибкой (например, открытая поверхность). " +
                "Используй ID, имя меша, его локальные границы, размеры, число треугольников, UV и наличие текстуры " +
                "для анализа ВСЕХ объектов, а не только совпадений по имени. Для опор сравнивай worldYRange с диапазоном деталей, " +
                "к которым они должны примыкать; положение центра само по себе не доказывает, что опора висит. geometryClass " +
                "основан только на AABB и не определяет контур (круг, овал или прямоугольник). Отсутствие объекта с названием «овал» НЕ означает, " +
                "что видимого овала нет: он может быть частью меша другого объекта, встроенной сферой/эллипсоидом, " +
                "текстурой, пересечением геометрии или артефактом рендеринга. Ищи кандидатов по geometryClass, localSize, " +
                "положению и textureColors; отдельно отмечай текстуры с преобладанием чёрного/белого и частыми переходами. " +
                "Если отдельного кандидата нет, прямо укажи, что сохранённая геометрия не объясняет видимый артефакт и требуется " +
                "проверка viewport/native renderer. не отвечай просто «объект не найден». " +
                "Не называй встроенный цвет отдельным материалом. Эти сведения не доказывают внешний вид рендера; " +
                "для визуального вывода требуется реальный снимок viewport."
        )
        return out.toString()
    }

    private fun textureColorSummary(encoded: String, expectedBytes: Long, width: Int): String {
        if (encoded.isBlank() || expectedBytes <= 0L) return ""
        return try {
            val rgba = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
            if (rgba.size.toLong() != expectedBytes) return "RGBA-размер не совпадает"
            val colors = HashMap<Long, Int>()
            var offset = 0
            while (offset + 3 < rgba.size) {
                val key = ((rgba[offset].toLong() and 0xffL) shl 24) or
                    ((rgba[offset + 1].toLong() and 0xffL) shl 16) or
                    ((rgba[offset + 2].toLong() and 0xffL) shl 8) or
                    (rgba[offset + 3].toLong() and 0xffL)
                colors[key] = (colors[key] ?: 0) + 1
                offset += 4
            }
            val top = colors.entries.sortedByDescending { it.value }.take(4).joinToString(",") { entry ->
                val key = entry.key
                String.format(java.util.Locale.US, "#%02X%02X%02X%02X×%d",
                    ((key ushr 24) and 0xff).toInt(), ((key ushr 16) and 0xff).toInt(),
                    ((key ushr 8) and 0xff).toInt(), (key and 0xff).toInt(), entry.value)
            }
            val total = rgba.size / 4
            var black = 0
            var white = 0
            var gray = 0
            var transitions = 0
            var previous = -1
            for (pixel in 0 until total) {
                val offset = pixel * 4
                val red = rgba[offset].toInt() and 0xff
                val green = rgba[offset + 1].toInt() and 0xff
                val blue = rgba[offset + 2].toInt() and 0xff
                if (maxOf(red, green, blue) <= 32) black++
                if (minOf(red, green, blue) >= 223) white++
                if (maxOf(red, green, blue) - minOf(red, green, blue) <= 12) gray++
                val luminance = (red * 299 + green * 587 + blue * 114) / 1000
                val cell = if (luminance < 96) 0 else if (luminance > 160) 1 else 2
                if (pixel % width != 0 && previous >= 0 && cell != 2 && previous != 2 && cell != previous) transitions++
                previous = if (cell == 2) -1 else cell
            }
            val blackPct = black * 100 / total
            val whitePct = white * 100 / total
            val transitionPct = transitions * 100 / maxOf(1, total - width)
            "уникальных цветов=${colors.size}; black=${blackPct}%; white=${whitePct}%; grayscale=${gray * 100 / total}%; horizontalContrastTransitions=${transitionPct}%; самые частые: $top"
        } catch (_: Throwable) {
            "не удалось декодировать RGBA для диагностики"
        }
    }

    private fun geometryClass(min: List<Double>?, max: List<Double>?): String {
        if (min == null || max == null || min.size != 3 || max.size != 3) return "bounds unavailable"
        val dims = (0..2).map { max[it] - min[it] }.sorted()
        val smallest = dims[0]
        val middle = dims[1]
        val largest = dims[2]
        if (largest <= 1e-6) return "degenerate/point-like"
        val thicknessRatio = smallest / largest
        val inPlaneRatio = middle / largest
        return when {
            thicknessRatio <= 0.25 && inPlaneRatio >= 0.75 -> "thin-panel-or-flat-plate candidate (bounds only; not proof of oval)"
            thicknessRatio <= 0.25 -> "thin-plate candidate (bounds only; outline unknown)"
            thicknessRatio <= 0.30 && inPlaneRatio > 0.65 -> "flattened-volume candidate (bounds only)"
            largest / maxOf(smallest, 1e-6) >= 2.5 -> "elongated-bar candidate"
            else -> "balanced-volume candidate"
        }
    }

    private fun appendWorldYRange(
        out: StringBuilder,
        item: SceneObjectSnapshot,
        min: List<Double>?,
        max: List<Double>?
    ) {
        if (min == null || max == null || min.size != 3 || max.size != 3) return
        if (kotlin.math.abs(item.rotationX) > 1e-6 ||
            kotlin.math.abs(item.rotationY) > 1e-6 ||
            kotlin.math.abs(item.rotationZ) > 1e-6
        ) {
            out.append("; worldYRange=requires rotation-aware bounds")
            return
        }
        val a = item.y + min[1] * item.scale
        val b = item.y + max[1] * item.scale
        out.append("; worldYRange=(").append(number(minOf(a, b))).append(",")
            .append(number(maxOf(a, b))).append(")")
    }

    private fun primitiveName(meshType: Int): String = when (meshType) {
        1 -> "sphere"
        2 -> "cylinder"
        3 -> "ground-plane"
        else -> "cube"
    }

    private fun appendPrimitiveBounds(out: StringBuilder, meshType: Int) {
        when (meshType) {
            3 -> out.append("; localBoundsMin=(-10.0000,0.0000,-10.0000)")
                .append("; localBoundsMax=(10.0000,0.0000,10.0000)")
                .append("; localSize=(20.0000,0.0000,20.0000)")
            else -> out.append("; localBoundsMin=(-1.0000,-1.0000,-1.0000)")
                .append("; localBoundsMax=(1.0000,1.0000,1.0000)")
                .append("; localSize=(2.0000,2.0000,2.0000)")
        }
    }

    private fun bounds(positions: JSONArray?): Pair<List<Double>, List<Double>>? {
        if (positions == null || positions.length() < 3 || positions.length() % 3 != 0) return null
        var minX = Double.POSITIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var minZ = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        var maxZ = Double.NEGATIVE_INFINITY
        var i = 0
        while (i + 2 < positions.length()) {
            val x = positions.optDouble(i, Double.NaN)
            val y = positions.optDouble(i + 1, Double.NaN)
            val z = positions.optDouble(i + 2, Double.NaN)
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return null
            minX = min(minX, x); minY = min(minY, y); minZ = min(minZ, z)
            maxX = max(maxX, x); maxY = max(maxY, y); maxZ = max(maxZ, z)
            i += 3
        }
        return listOf(minX, minY, minZ) to listOf(maxX, maxY, maxZ)
    }

    private fun appendBounds(out: StringBuilder, min: List<Double>?, max: List<Double>?) {
        if (min == null || max == null || min.size != 3 || max.size != 3) {
            out.append("; localBounds=недоступны")
            return
        }
        out.append("; localBoundsMin=(").append(number(min[0])).append(",").append(number(min[1])).append(",").append(number(min[2])).append(")")
            .append("; localBoundsMax=(").append(number(max[0])).append(",").append(number(max[1])).append(",").append(number(max[2])).append(")")
            .append("; localSize=(").append(number(max[0] - min[0])).append(",").append(number(max[1] - min[1])).append(",").append(number(max[2] - min[2])).append(")")
    }

    private fun number(value: Double): String =
        if (value.isFinite()) String.format(java.util.Locale.US, "%.4f", value) else "unknown"

    private const val MAX_OBJECTS = 120
}
