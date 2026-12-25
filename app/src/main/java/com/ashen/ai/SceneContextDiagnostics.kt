package com.ashen.ai

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** Evidence-based diagnostic summary of the persisted Studio scene for Ashi. */
internal object SceneContextDiagnostics {
    fun build(root: JSONObject): String {
        val objects = root.optJSONArray("objects") ?: JSONArray()
        val out = StringBuilder(
            "\n\nСОХРАНЁННАЯ ДИАГНОСТИКА СЦЕНЫ ASHEN ENGINE " +
                "(это данные сцены, НЕ скриншот и НЕ визуальная проверка рендера):"
        )
        out.append("\nОбъектов: ").append(objects.length())
        out.append("\nТрансформации: position=(x,y,z), rotation=(rotationX,rotationY,rotationZ) в радианах; scale — единый множитель.")
        out.append("\nГраницы меша ниже указаны в локальных координатах до scale и rotation.")

        for (index in 0 until min(objects.length(), MAX_OBJECTS)) {
            val item = objects.optJSONObject(index) ?: continue
            val id = item.optInt("id", -1)
            val mesh = item.optJSONObject("meshData")
            val positions = mesh?.optJSONArray("positions")
            val indices = mesh?.optJSONArray("indices")
            val normals = mesh?.optJSONArray("normals")
            val uvs = mesh?.optJSONArray("uvs")
            val meshType = item.optInt("meshType", 0)

            out.append("\n\nОБЪЕКТ id=").append(id)
                .append("; name=\"").append(item.optString("name", "Без имени")).append("\"")
                .append("; position=(").append(number(item.optDouble("x", Double.NaN))).append(",")
                .append(number(item.optDouble("y", Double.NaN))).append(",")
                .append(number(item.optDouble("z", Double.NaN))).append(")")
                .append("; rotationRad=(").append(number(item.optDouble("rotationX", Double.NaN))).append(",")
                .append(number(item.optDouble("rotationY", Double.NaN))).append(",")
                .append(number(item.optDouble("rotationZ", Double.NaN))).append(")")
                .append("; scale=").append(number(item.optDouble("scale", Double.NaN)))
                .append("; meshType=").append(meshType)

            if (mesh == null) {
                out.append("; customMesh=нет; builtinPrimitive=").append(primitiveName(meshType))
                appendPrimitiveBounds(out, meshType)
            } else {
                out.append("; customMeshId=").append(mesh.optString("id", "не сохранён"))
                    .append("; meshName=\"").append(mesh.optString("name", "Без имени")).append("\"")
                val vertexCount = (positions?.length() ?: 0) / 3
                val indexCount = indices?.length() ?: 0
                out.append("; vertices=").append(vertexCount)
                    .append("; triangles=").append(indexCount / 3)
                    .append("; normalValues=").append(normals?.length() ?: 0)
                    .append("; uvValues=").append(uvs?.length() ?: 0)
                appendBounds(out, positions)
            }

            val textureWidth = item.optInt("textureWidth", 0)
            val textureHeight = item.optInt("textureHeight", 0)
            val encodedTexture = item.optString("textureRgba", "")
            val expectedBytes = textureWidth.toLong() * textureHeight.toLong() * 4L
            val padding = encodedTexture.takeLastWhile { it == '=' }.length.coerceAtMost(2)
            val estimatedBytes = (encodedTexture.length.toLong() * 3L) / 4L - padding
            val textureState = when {
                textureWidth <= 0 || textureHeight <= 0 || encodedTexture.isBlank() -> "нет сохранённой текстуры"
                expectedBytes == estimatedBytes || expectedBytes == estimatedBytes - 1L || expectedBytes == estimatedBytes - 2L ->
                    "данные RGBA присутствуют; размер " + textureWidth + "x" + textureHeight
                else -> "текстурные данные есть, но длина не совпадает с ожидаемыми RGBA-байтами"
            }
            out.append("; texture=").append(textureState)

            // StudioObject has no material/materialId/materialSlots field. The native renderer
            // currently chooses built-in face colors by object state, meshType and object id.
            out.append("; materialAssignment=НЕ ХРАНИТСЯ В StudioObject")
            out.append("; renderMaterialRule=").append(
                when {
                    meshType == 3 -> "встроенный цвет пола (meshType=3)"
                    id == 2 -> "встроенный цвет солнца (id=2)"
                    else -> "встроенные серые цвета граней; возможна подсветка выделения/контакта"
                }
            )
            out.append("; creationSource=не записывается; доступны только имя объекта и имя/ID меша")
        }

        if (objects.length() > MAX_OBJECTS) {
            out.append("\n... список ограничен первыми ").append(MAX_OBJECTS).append(" объектами.")
        }
        out.append(
            "\n\nИспользуй ID, имя меша, его локальные границы, размеры, число треугольников, UV и наличие текстуры " +
                "для поиска конкретного объекта. Не называй встроенный цвет отдельным материалом. " +
                "Если materialAssignment или creationSource помечены как отсутствующие, этих данных действительно нет в текущей модели. " +
                "Эти сведения не доказывают визуальное положение, отсутствие пересечений или внешний вид рендера. " +
                "Для визуального вывода требуется реальный снимок viewport."
        )
        return out.toString()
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

    private fun appendBounds(out: StringBuilder, positions: JSONArray?) {
        if (positions == null || positions.length() < 3 || positions.length() % 3 != 0) {
            out.append("; localBounds=недоступны")
            return
        }
        var minX = Double.POSITIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var minZ = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        var maxZ = Double.NEGATIVE_INFINITY
        var valid = true
        var i = 0
        while (i + 2 < positions.length()) {
            val x = positions.optDouble(i, Double.NaN)
            val y = positions.optDouble(i + 1, Double.NaN)
            val z = positions.optDouble(i + 2, Double.NaN)
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) {
                valid = false
                break
            }
            minX = min(minX, x); minY = min(minY, y); minZ = min(minZ, z)
            maxX = max(maxX, x); maxY = max(maxY, y); maxZ = max(maxZ, z)
            i += 3
        }
        if (!valid || !minX.isFinite()) {
            out.append("; localBounds=содержат некорректные координаты")
            return
        }
        out.append("; localBoundsMin=(").append(number(minX)).append(",").append(number(minY)).append(",").append(number(minZ)).append(")")
            .append("; localBoundsMax=(").append(number(maxX)).append(",").append(number(maxY)).append(",").append(number(maxZ)).append(")")
            .append("; localSize=(").append(number(maxX - minX)).append(",").append(number(maxY - minY)).append(",").append(number(maxZ - minZ)).append(")")
    }

    private fun number(value: Double): String =
        if (value.isFinite()) String.format(java.util.Locale.US, "%.4f", value) else "unknown"

    private const val MAX_OBJECTS = 120
}
