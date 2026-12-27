package com.ella.ai

/**
 * Generic parametric layout solver, pure Kotlin (no org.json / no android) so it is unit-testable
 * on the JVM and in Android unit tests alike. The model chooses the DESIGN (rows/cols/sizes/gaps/
 * materials/elevation); this code computes exact coordinates, so the LLM never does spatial
 * arithmetic (the main cause of buried or flush keycaps). Universal grid solver, not a per-object
 * template. JSON parsing/serialization lives in the android adapter (EngineStudioActivity).
 */
object ParametricLayout {
    data class Part(
        val shape: String, val name: String,
        val width: Float, val height: Float, val depth: Float,
        val bevel: Float, val segments: Int,
        val x: Float, val y: Float, val z: Float,
        val material: String, val assembly: String
    )

    data class Spec(
        val assembly: String,
        val baseShape: String = "rounded_box",
        val baseWidth: Float = 0.44f, val baseHeight: Float = 0.03f, val baseDepth: Float = 0.15f,
        val baseBevel: Float = 0.004f, val baseSegments: Int = 2, val baseMaterial: String = "black",
        val rows: Int = 4, val cols: Int = 10,
        val cellWidth: Float = 0.018f, val cellHeight: Float = 0.012f, val cellDepth: Float = 0.018f,
        val gapX: Float = 0.006f, val gapZ: Float = 0.006f,
        val cellShape: String = "beveled_box", val cellSegments: Int = 1, val cellMaterial: String = "gold",
        val elevation: Float = 0.002f,
        val spacebarWidth: Float? = null, val spacebarMaterial: String? = null
    )

    fun parts(spec: Spec): List<Part> {
        val rows = spec.rows.coerceIn(1, 12)
        val cols = spec.cols.coerceIn(1, 12)
        val out = mutableListOf<Part>()
        out.add(
            Part(
                shape = spec.baseShape, name = "base",
                width = spec.baseWidth, height = spec.baseHeight, depth = spec.baseDepth,
                bevel = spec.baseBevel, segments = spec.baseSegments,
                x = 0f, y = spec.baseHeight / 2, z = 0f,
                material = spec.baseMaterial, assembly = spec.assembly
            )
        )
        val gridW = cols * spec.cellWidth + (cols - 1) * spec.gapX
        val gridD = rows * spec.cellDepth + (rows - 1) * spec.gapZ
        val cellY = spec.baseHeight + spec.elevation + spec.cellHeight / 2
        for (r in 0 until rows) for (c in 0 until cols) {
            out.add(
                Part(
                    shape = spec.cellShape, name = "key_r${r}_c$c",
                    width = spec.cellWidth, height = spec.cellHeight, depth = spec.cellDepth,
                    bevel = 0.002f, segments = spec.cellSegments,
                    x = -gridW / 2 + spec.cellWidth / 2 + c * (spec.cellWidth + spec.gapX),
                    y = cellY,
                    z = -gridD / 2 + spec.cellDepth / 2 + r * (spec.cellDepth + spec.gapZ),
                    material = spec.cellMaterial, assembly = spec.assembly
                )
            )
        }
        val sw = spec.spacebarWidth
        if (sw != null) {
            out.add(
                Part(
                    shape = spec.cellShape, name = "spacebar",
                    width = sw, height = spec.cellHeight, depth = spec.cellDepth,
                    bevel = 0.002f, segments = spec.cellSegments,
                    x = 0f, y = cellY, z = gridD / 2 + spec.gapZ + spec.cellDepth / 2,
                    material = spec.spacebarMaterial ?: spec.cellMaterial, assembly = spec.assembly
                )
            )
        }
        return out
    }
}
