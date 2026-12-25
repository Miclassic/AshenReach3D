package com.ashen.ai

/**
 * Deterministic, proportioned furniture assemblies. Each part remains an independent
 * Studio object with its own mesh and transform; the language model chooses the design,
 * while this builder owns the exact spatial layout for the supported starter chair.
 */
data class ProceduralFurniturePart(
    val name: String,
    val mesh: MeshData,
    val x: Float,
    val y: Float,
    val z: Float,
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val rotationZ: Float = 0f
)

object ProceduralFurnitureFactory {
    /**
     * A compact upholstered lounge chair sized around the Studio's default floor at y=-0.58.
     * Front faces +Z. All dimensions are in the engine's world units.
     */
    fun modernChair(): List<ProceduralFurniturePart> = listOf(
        part("Кресло · каркас сиденья",
            ProceduralMeshFactory.roundedBox("Каркас сиденья", 1.18f, 0.16f, 1.08f, 0.055f, 5),
            0f, 0.24f, 0f),
        part("Кресло · мягкое сиденье",
            ProceduralMeshFactory.ellipsoid("Мягкое сиденье", 0.60f, 0.16f, 0.55f, 40, 20),
            0f, 0.39f, 0.015f),
        part("Кресло · задняя панель",
            ProceduralMeshFactory.roundedBox("Задняя панель", 1.12f, 1.22f, 0.13f, 0.055f, 5),
            0f, 1.035f, -0.48f, 0.10f),
        part("Кресло · мягкая спинка",
            ProceduralMeshFactory.ellipsoid("Мягкая спинка", 0.535f, 0.57f, 0.145f, 40, 24),
            0f, 1.055f, -0.365f, 0.10f),

        // Front legs stop at the underside of the seat; rear uprights continue into the back.
        part("Кресло · передняя левая ножка",
            ProceduralMeshFactory.roundedBox("Передняя левая ножка", 0.095f, 0.74f, 0.095f, 0.025f, 4),
            -0.47f, -0.21f, 0.405f, 0f, 0f, -0.035f),
        part("Кресло · передняя правая ножка",
            ProceduralMeshFactory.roundedBox("Передняя правая ножка", 0.095f, 0.74f, 0.095f, 0.025f, 4),
            0.47f, -0.21f, 0.405f, 0f, 0f, 0.035f),
        part("Кресло · задняя левая стойка",
            ProceduralMeshFactory.roundedBox("Задняя левая стойка", 0.09f, 1.98f, 0.10f, 0.022f, 4),
            -0.50f, 0.41f, -0.405f, 0.10f),
        part("Кресло · задняя правая стойка",
            ProceduralMeshFactory.roundedBox("Задняя правая стойка", 0.09f, 1.98f, 0.10f, 0.022f, 4),
            0.50f, 0.41f, -0.405f, 0.10f),

        // Two padded armrests and four short supports; no floating decorative strips.
        part("Кресло · левый подлокотник",
            ProceduralMeshFactory.roundedBox("Левый подлокотник", 0.15f, 0.13f, 0.94f, 0.055f, 5),
            -0.625f, 0.70f, -0.005f),
        part("Кресло · правый подлокотник",
            ProceduralMeshFactory.roundedBox("Правый подлокотник", 0.15f, 0.13f, 0.94f, 0.055f, 5),
            0.625f, 0.70f, -0.005f),
        part("Кресло · левая передняя опора подлокотника",
            ProceduralMeshFactory.roundedBox("Левая передняя опора", 0.075f, 0.43f, 0.075f, 0.018f, 4),
            -0.625f, 0.475f, 0.365f),
        part("Кресло · правая передняя опора подлокотника",
            ProceduralMeshFactory.roundedBox("Правая передняя опора", 0.075f, 0.43f, 0.075f, 0.018f, 4),
            0.625f, 0.475f, 0.365f),
        part("Кресло · левая задняя опора подлокотника",
            ProceduralMeshFactory.roundedBox("Левая задняя опора", 0.075f, 0.43f, 0.075f, 0.018f, 4),
            -0.625f, 0.475f, -0.365f),
        part("Кресло · правая задняя опора подлокотника",
            ProceduralMeshFactory.roundedBox("Правая задняя опора", 0.075f, 0.43f, 0.075f, 0.018f, 4),
            0.625f, 0.475f, -0.365f)
    )

    private fun part(
        name: String, mesh: MeshData, x: Float, y: Float, z: Float,
        rotationX: Float = 0f, rotationY: Float = 0f, rotationZ: Float = 0f
    ) = ProceduralFurniturePart(name, mesh, x, y, z, rotationX, rotationY, rotationZ)
}
