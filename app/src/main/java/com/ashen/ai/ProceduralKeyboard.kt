package com.ashen.ai

/**
 * Deterministic ANSI-like keyboard assembly. Every keycap is an independent editable
 * mesh object; the spacebar is one wider key spanning six key positions.
 */
object ProceduralKeyboard {
    data class Part(
        val name: String,
        val x: Float,
        val y: Float,
        val z: Float,
        val mesh: MeshData
    )

    fun standardKeyboard(): List<Part> {
        val parts = mutableListOf<Part>()
        val caseWidth = 0.88f
        val caseHeight = 0.04f
        val caseDepth = 0.30f
        val caseCenterY = -0.56f
        val caseTop = caseCenterY + caseHeight * 0.5f
        parts.add(
            Part(
                "Корпус клавиатуры", 0f, caseCenterY, 0f,
                ProceduralMeshFactory.roundedBox(
                    "Корпус клавиатуры", caseWidth, caseHeight, caseDepth, 0.008f, 3
                )
            )
        )

        val keyWidth = 0.046f
        val keyHeight = 0.018f
        val keyDepth = 0.034f
        val gap = 0.008f
        val columns = 14
        val rows = 5
        val pitchX = keyWidth + gap
        val pitchZ = keyDepth + gap
        val startX = -((columns - 1) * pitchX) / 2f
        val startZ = -((rows - 1) * pitchZ) / 2f
        val keyY = caseTop + keyHeight * 0.5f
        var keyNumber = 0

        for (row in 0 until rows) {
            var column = 0
            while (column < columns) {
                val z = startZ + row * pitchZ
                if (row == rows - 1 && column == 4) {
                    val span = 6
                    val width = span * keyWidth + (span - 1) * gap
                    val centerX = startX + (column + (span - 1) / 2f) * pitchX
                    parts.add(
                        Part(
                            "Пробел", centerX, keyY, z,
                            ProceduralMeshFactory.roundedBox(
                                "Пробел", width, keyHeight, keyDepth, 0.004f, 2
                            )
                        )
                    )
                    column += span
                } else {
                    keyNumber++
                    val name = "Клавиша $keyNumber"
                    parts.add(
                        Part(
                            name, startX + column * pitchX, keyY, z,
                            ProceduralMeshFactory.roundedBox(
                                name, keyWidth, keyHeight, keyDepth, 0.004f, 2
                            )
                        )
                    )
                    column++
                }
            }
        }
        return parts
    }
}
