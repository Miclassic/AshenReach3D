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
    val boundsMax: List<Double>?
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

/** Evidence-based diagnostic summary of the persisted Studio scene for Ashi. */
internal object SceneContextDiagnostics {
    fun build(root: JSONObject): String {
        val objects = root.optJSONArray("objects") ?: JSONArray()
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
                    SceneMeshSnapshot(
                        id = it.optString("id", "не сохранён"),
                        name = it.optString("name", "Без имени"),
                        vertexCount = (positions?.length() ?: 0) / 3,
                        triangleCount = (indices?.length() ?: 0) / 3,
                        normalValueCount = it.optJSONArray("normals")?.length() ?: 0,
                        uvValueCount = it.optJSONArray("uvs")?.length() ?: 0,
                        boundsMin = bounds(positions)?.first,
                        boundsMax = bounds(positions)?.second
                    )
                },
                textureWidth = item.optInt("textureWidth", 0),
                textureHeight = item.optInt("textureHeight", 0),
                textureRgbaBase64 = item.optString("textureRgba", "")
            )
        }
        return format(snapshots, objects.length())
    }

    /** Pure formatter kept separate from Android JSON APIs so it can be unit-tested on the JVM. */
    fun format(objects: List<SceneObjectSnapshot>, totalObjectCount: Int = objects.size): String {
        val out = StringBuilder(
            "\n\nСОХРАНЁННАЯ ДИАГНОСТИКА СЦЕНЫ ASHEN ENGINE " +
                "(это данные сцены, НЕ скриншот и НЕ визуальная проверка рендера):"
        )
        out.append("\nОбъектов: ").append(totalObjectCount)
        out.append("\nТрансформации: position=(x,y,z), rotation=(rotationX,rotationY,rotationZ) в радианах; scale — единый множитель.")
        out.append("\nГраницы меша ниже указаны в локальных координатах до scale и rotation.")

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
            } else {
                out.append("; customMeshId=").append(mesh.id)
                    .append("; meshName=\"").append(mesh.name).append("\"")
                    .append("; vertices=").append(mesh.vertexCount)
                    .append("; triangles=").append(mesh.triangleCount)
                    .append("; normalValues=").append(mesh.normalValueCount)
                    .append("; uvValues=").append(mesh.uvValueCount)
                appendBounds(out, mesh.boundsMin, mesh.boundsMax)
            }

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
            val textureSummary = textureColorSummary(encodedTexture, expectedBytes)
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
            "\n\nИспользуй ID, имя меша, его локальные границы, размеры, число треугольников, UV и наличие текстуры " +
                "для поиска конкретного объекта. Если textureColors доступен, используй его как фактические данные RGBA, " +
                "а не как визуальную оценку рендера. Не называй встроенный цвет отдельным материалом. " +
                "Если materialAssignment или creationSource помечены как отсутствующие, этих данных действительно нет в текущей модели. " +
                "Эти сведения не доказывают визуальное положение, отсутствие пересечений или внешний вид рендера. " +
                "Для визуального вывода требуется реальный снимок viewport."
        )
        return out.toString()
    }

    private fun textureColorSummary(encoded: String, expectedBytes: Long): String {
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
            "уникальных цветов=${colors.size}; самые частые: $top"
        } catch (_: Throwable) {
            "не удалось декодировать RGBA для диагностики"
        }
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
