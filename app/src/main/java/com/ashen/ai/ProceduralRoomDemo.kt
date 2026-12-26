package com.ashen.ai

import java.util.UUID

/**
 * Deterministic room-demo assemblies. Every component is a separate editable mesh object.
 * Coordinates are authored against the Studio floor at y=-0.58.
 */
object ProceduralRoomDemo {
    data class Part(
        val name: String,
        val x: Float,
        val y: Float,
        val z: Float,
        val mesh: MeshData,
        val material: String,
        val emissive: Boolean = false,
        val rotationX: Float = 0f
    )

    fun roomScene(shadeColor: String = "green"): List<Part> = buildList {
        // Three-sided room and wood floor.
        add(box("Комната · деревянный пол", 0f, -0.535f, -0.55f, 5.4f, 0.07f, 4.8f, "wood"))
        add(box("Комната · задняя стена", 0f, 0.98f, -2.92f, 5.4f, 3.0f, 0.10f, "wall"))
        add(box("Комната · левая стена", -2.65f, 0.98f, -0.55f, 0.10f, 3.0f, 4.8f, "wall"))
        add(box("Комната · правая стена", 2.65f, 0.98f, -0.55f, 0.10f, 3.0f, 4.8f, "wall"))

        // Dark wooden desk with a patterned top, apron and four legs.
        add(box("Стол · столешница", 0.20f, 0.19f, -0.35f, 2.05f, 0.13f, 1.12f, "wood"))
        add(box("Стол · передняя царга", 0.20f, -0.005f, 0.15f, 1.82f, 0.22f, 0.08f, "wood"))
        add(box("Стол · задняя царга", 0.20f, -0.005f, -0.85f, 1.82f, 0.22f, 0.08f, "wood"))
        for (x in listOf(-0.68f, 1.08f)) for (z in listOf(-0.78f, 0.08f)) {
            add(box("Стол · ножка", x, -0.15f, z, 0.12f, 0.70f, 0.12f, "wood"))
        }
        // Inlaid ornamental strips across the front and rear edges.
        for (x in -8..8) {
            add(box("Стол · инкрустация", 0.20f + x * 0.105f, 0.258f, 0.215f, 0.055f, 0.008f, 0.018f, "brass"))
        }

        // Gaming chair: tall back, head cushion, seat, side bolsters, arms and base.
        add(box("Игровой стул · высокая спинка", -1.62f, 0.70f, 0.78f, 0.88f, 1.22f, 0.20f, "fabric"))
        add(box("Игровой стул · подголовник", -1.62f, 1.30f, 0.88f, 0.52f, 0.28f, 0.22f, "fabric"))
        add(box("Игровой стул · сиденье", -1.62f, 0.02f, 0.25f, 0.94f, 0.20f, 0.86f, "fabric"))
        add(box("Игровой стул · левый боковой валик", -2.00f, 0.68f, 0.78f, 0.14f, 0.96f, 0.23f, "fabric"))
        add(box("Игровой стул · правый боковой валик", -1.24f, 0.68f, 0.78f, 0.14f, 0.96f, 0.23f, "fabric"))
        add(box("Игровой стул · левая подушка сиденья", -1.98f, 0.14f, 0.25f, 0.14f, 0.20f, 0.74f, "fabric"))
        add(box("Игровой стул · правая подушка сиденья", -1.26f, 0.14f, 0.25f, 0.14f, 0.20f, 0.74f, "fabric"))
        add(box("Игровой стул · левая опора", -2.15f, 0.32f, 0.25f, 0.10f, 0.42f, 0.10f, "metal"))
        add(box("Игровой стул · правая опора", -1.09f, 0.32f, 0.25f, 0.10f, 0.42f, 0.10f, "metal"))
        add(box("Игровой стул · центральная стойка", -1.62f, -0.20f, 0.25f, 0.13f, 0.42f, 0.13f, "metal"))
        add(box("Игровой стул · крестовина", -1.62f, -0.39f, 0.25f, 0.72f, 0.07f, 0.72f, "metal"))
        for (x in listOf(-1.91f, -1.33f)) for (z in listOf(-0.04f, 0.54f)) {
            add(box("Игровой стул · ролик", x, -0.45f, z, 0.14f, 0.10f, 0.14f, "metal"))
        }

        // Mechanical typewriter: low cast-metal body, visible sloped keyboard deck, key rows and carriage.
        add(box("Печатная машинка · корпус", -0.25f, 0.345f, -0.38f, 0.90f, 0.22f, 0.62f, "metal"))
        add(box("Печатная машинка · наклонная панель клавиатуры", -0.25f, 0.475f, -0.27f, 0.80f, 0.055f, 0.38f, "metal", rotationX = 0.18f))
        add(box("Печатная машинка · задняя крышка", -0.25f, 0.505f, -0.58f, 0.82f, 0.075f, 0.16f, "metal"))
        add(box("Печатная машинка · направляющая каретки", -0.25f, 0.585f, -0.65f, 1.02f, 0.045f, 0.10f, "brass"))
        add(box("Печатная машинка · каретка", -0.25f, 0.625f, -0.65f, 0.92f, 0.075f, 0.10f, "metal"))
        add(box("Печатная машинка · вал", -0.25f, 0.675f, -0.65f, 0.78f, 0.065f, 0.065f, "ivory"))
        for (row in 0..2) for (column in 0..9) {
            val x = -0.25f + (column - 4.5f) * 0.073f
            val z = -0.15f - row * 0.105f
            val keyY = 0.520f - (z + 0.27f) * 0.18f
            add(box("Печатная машинка · клавиша", x, keyY, z, 0.052f, 0.035f, 0.052f, "ivory"))
            add(box("Печатная машинка · основание клавиши", x, keyY - 0.0235f, z, 0.058f, 0.012f, 0.058f, "brass"))
        }
        add(box("Печатная машинка · клавиша пробела", -0.25f, 0.4795f, -0.045f, 0.32f, 0.035f, 0.052f, "ivory"))
        add(box("Печатная машинка · левая ручка каретки", -0.79f, 0.625f, -0.65f, 0.085f, 0.13f, 0.085f, "brass"))
        add(box("Печатная машинка · правая ручка каретки", 0.29f, 0.625f, -0.65f, 0.085f, 0.13f, 0.085f, "brass"))
        add(box("Печатная машинка · левый боковой рычаг", -0.73f, 0.48f, -0.30f, 0.055f, 0.20f, 0.055f, "brass"))
        add(box("Печатная машинка · правый боковой рычаг", 0.23f, 0.48f, -0.30f, 0.055f, 0.20f, 0.055f, "brass"))

        addAll(lamp(shadeColor))
    }

    /** Replacement design preserves the selected shade color and edits only the lamp group. */
    fun redesignedLamp(shadeColor: String = "cream"): List<Part> = lamp(shadeColor)

    fun parseShadeColor(value: String): String? = when (value.lowercase().trim()) {
        "green", "зелёный", "зеленый", "зелёная", "зеленая" -> "green"
        "red", "красный", "красная" -> "red"
        "blue", "синий", "синяя", "голубой", "голубая" -> "blue"
        "white", "белый", "белая" -> "white"
        "black", "чёрный", "черный", "чёрная", "черная" -> "black"
        "yellow", "жёлтый", "желтый", "жёлтая", "желтая" -> "yellow"
        "purple", "фиолетовый", "фиолетовая" -> "purple"
        "orange", "оранжевый", "оранжевая" -> "orange"
        "cream", "кремовый", "кремовая" -> "cream"
        "pink", "розовый", "розовая" -> "pink"
        "brown", "коричневый", "коричневая" -> "brown"
        "gray", "grey", "серый", "серая" -> "gray"
        "silver", "серебряный", "серебристый" -> "silver"
        "gold", "золотой", "золотая" -> "gold"
        "teal", "бирюзовый", "бирюзовая" -> "teal"
        else -> null
    }

    fun normalizeShadeColor(value: String): String = parseShadeColor(value) ?: "cream"

    fun lamp(shadeColor: String = "green"): List<Part> {
        val shadeMaterial = normalizeShadeColor(shadeColor)
        val prefix = "Настольная лампа · "
        return listOf(
            box(prefix + "тяжёлое основание", 0.92f, 0.2925f, -0.42f, 0.38f, 0.075f, 0.34f, "brass"),
            box(prefix + "нижняя окантовка", 0.92f, 0.36f, -0.42f, 0.32f, 0.018f, 0.29f, "metal"),
            box(prefix + "стойка", 0.92f, 0.56f, -0.42f, 0.055f, 0.39f, 0.055f, "brass"),
            box(prefix + "шарнир", 0.92f, 0.75f, -0.42f, 0.12f, 0.12f, 0.12f, "brass"),
            box(prefix + "абажур", 0.92f, 0.91f, -0.42f, 0.46f, 0.30f, 0.40f, shadeMaterial, emissive = true),
            box(prefix + "внутренний рассеиватель", 0.92f, 0.755f, -0.42f, 0.30f, 0.025f, 0.27f, "glow", emissive = true)
        )
    }

    fun isLampPart(name: String): Boolean = name.startsWith("Настольная лампа · ")

    /** Exact object IDs in the lamp group; all other scene IDs are outside this edit scope. */
    fun lampObjectIds(objects: List<Pair<Int, String>>): Set<Int> =
        objects.filter { isLampPart(it.second) }.map { it.first }.toSet()

    private fun box(
        name: String, x: Float, y: Float, z: Float,
        width: Float, height: Float, depth: Float,
        material: String, emissive: Boolean = false, rotationX: Float = 0f
    ): Part {
        val hx = width * 0.5f; val hy = height * 0.5f; val hz = depth * 0.5f
        val faces = listOf(
            Face(floatArrayOf(-hx,-hy,hz, hx,-hy,hz, hx,hy,hz, -hx,hy,hz), 0f,0f,1f),
            Face(floatArrayOf(hx,-hy,-hz, -hx,-hy,-hz, -hx,hy,-hz, hx,hy,-hz), 0f,0f,-1f),
            Face(floatArrayOf(hx,-hy,hz, hx,-hy,-hz, hx,hy,-hz, hx,hy,hz), 1f,0f,0f),
            Face(floatArrayOf(-hx,-hy,-hz, -hx,-hy,hz, -hx,hy,hz, -hx,hy,-hz), -1f,0f,0f),
            Face(floatArrayOf(-hx,hy,hz, hx,hy,hz, hx,hy,-hz, -hx,hy,-hz), 0f,1f,0f),
            Face(floatArrayOf(-hx,-hy,-hz, hx,-hy,-hz, hx,-hy,hz, -hx,-hy,hz), 0f,-1f,0f)
        )
        val positions = mutableListOf<Float>()
        val normals = mutableListOf<Float>()
        val uvs = mutableListOf<Float>()
        val indices = mutableListOf<Int>()
        val faceUvs = floatArrayOf(0f,0f, 1f,0f, 1f,1f, 0f,1f)
        faces.forEachIndexed { faceIndex, face ->
            for (v in 0 until 4) {
                positions += face.vertices[v*3] ; positions += face.vertices[v*3+1] ; positions += face.vertices[v*3+2]
                normals += face.nx ; normals += face.ny ; normals += face.nz
                uvs += faceUvs[v*2] ; uvs += faceUvs[v*2+1]
            }
            val base = faceIndex * 4
            indices += base; indices += base+1; indices += base+2
            indices += base; indices += base+2; indices += base+3
        }
        val mesh = MeshData(
            id = UUID.nameUUIDFromBytes("$name:$x:$y:$z".toByteArray(Charsets.UTF_8)).toString(),
            name = name,
            positions = positions,
            indices = indices,
            normals = normals,
            uvs = uvs
        )
        return Part(name, x, y, z, mesh, material, emissive, rotationX)
    }

    private data class Face(
        val vertices: FloatArray,
        val nx: Float, val ny: Float, val nz: Float
    )
}
