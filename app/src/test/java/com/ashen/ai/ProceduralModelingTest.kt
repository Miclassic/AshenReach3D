package com.ashen.ai

import org.junit.Assert.*
import org.junit.Test

class ProceduralModelingTest {
    @Test fun roundedBoxProducesValidIndexedMesh() {
        val mesh = ProceduralMeshFactory.roundedBox("seat", 1.2f, 0.2f, 1.0f, 0.08f, 4)
        assertTrue(mesh.validate().isEmpty())
        assertEquals(mesh.vertexCount * 3, mesh.normals.size)
        assertEquals(mesh.vertexCount * 2, mesh.uvs.size)
        assertEquals(6 * 4 * 4 * 6, mesh.indices.size)
    }

    @Test fun latheBuildsTurnedProfile() {
        val mesh = ProceduralMeshFactory.lathe("leg", listOf(0.12f to 0f, 0.09f to 0.5f, 0.07f to 1f), 24)
        assertTrue(mesh.validate().isEmpty())
        assertEquals((3 * 25), mesh.vertexCount)
        assertEquals(2 * 24 * 6, mesh.indices.size)
    }

    @Test fun sweepBuildsCurvedSupport() {
        val path = listOf(
            ProceduralMeshFactory.Vec3(0f, 0f, 0f),
            ProceduralMeshFactory.Vec3(0.2f, 0.5f, 0f),
            ProceduralMeshFactory.Vec3(0.5f, 1f, 0.2f)
        )
        val mesh = ProceduralMeshFactory.sweep("curved rail", path, 0.04f, 8)
        assertTrue(mesh.validate().isEmpty())
        assertEquals(3 * 9, mesh.vertexCount)
        assertEquals(2 * 8 * 6, mesh.indices.size)
    }

    @Test fun smoothSweepInterpolatesCurvedControlPath() {
        val path = listOf(
            ProceduralMeshFactory.Vec3(0f, 0f, 0f),
            ProceduralMeshFactory.Vec3(0.3f, 0.5f, 0f),
            ProceduralMeshFactory.Vec3(0.8f, 0.7f, 0.2f)
        )
        val mesh = ProceduralMeshFactory.smoothSweep("curved arm", path, 0.05f, 8, 4)
        assertTrue(mesh.validate().isEmpty())
        assertEquals(9 * 9, mesh.vertexCount)
        assertEquals(8 * 8 * 6, mesh.indices.size)
        assertEquals(0, MeshQualityAnalyzer.inspect(mesh).degenerateTriangles)
    }

    @Test fun convexExtrusionHasCapsAndSides() {
        val mesh = ProceduralMeshFactory.extrude(
            "bracket", listOf(-0.5f to -0.3f, 0.5f to -0.3f, 0.5f to 0.3f, -0.5f to 0.3f), 0.1f
        )
        assertTrue(mesh.validate().isEmpty())
        assertEquals(mesh.vertexCount * 2, mesh.uvs.size)
        assertEquals(12 + 4 * 6, mesh.indices.size)
    }

    @Test fun subdivisionSplitsEachTriangleIntoFour() {
        val source = ProceduralMeshFactory.extrude(
            "panel", listOf(-0.5f to -0.5f, 0.5f to -0.5f, 0.5f to 0.5f, -0.5f to 0.5f), 0.1f
        )
        val refined = ProceduralMeshFactory.subdivide(source)
        assertEquals(source.triangleCount * 4, refined.triangleCount)
        assertTrue(refined.validate().isEmpty())
    }

    @Test fun ellipsoidBuildsClosedSmoothSurface() {
        val mesh = ProceduralMeshFactory.ellipsoid("cushion", 0.6f, 0.25f, 0.5f, 24, 12)
        assertTrue(mesh.validate().isEmpty())
        assertEquals(mesh.vertexCount * 3, mesh.normals.size)
        assertEquals(mesh.vertexCount * 2, mesh.uvs.size)
        val report = MeshQualityAnalyzer.inspect(mesh)
        assertEquals(0, report.degenerateTriangles)
        assertEquals(0, report.boundaryEdges)
        assertEquals(0, report.nonManifoldEdges)
        assertTrue(report.surfaceArea > 0f)
        assertEquals(-0.25f, report.boundsMin[1], 1e-4f)
        assertEquals(0.25f, report.boundsMax[1], 1e-4f)
    }

    @Test fun roundedBoxWeldsHardFaceAndUvSeamVerticesForTopology() {
        val mesh = ProceduralMeshFactory.roundedBox("closed rounded box", 1.2f, 0.8f, 1.0f, 0.08f, 5)
        val report = MeshQualityAnalyzer.inspect(mesh)
        assertEquals(0, report.boundaryEdges)
        assertEquals(0, report.nonManifoldEdges)
        assertEquals(0, report.degenerateTriangles)
    }

    @Test fun closedExtrusionHasNoBoundaryEdgesDespiteSplitFaceVertices() {
        val mesh = ProceduralMeshFactory.extrude(
            "closed extrusion", listOf(-0.5f to -0.3f, 0.5f to -0.3f, 0.5f to 0.3f, -0.5f to 0.3f), 0.1f
        )
        val report = MeshQualityAnalyzer.inspect(mesh)
        assertEquals(0, report.boundaryEdges)
        assertEquals(0, report.nonManifoldEdges)
    }

    @Test fun torusBuildsRoundedClosedTrim() {
        val mesh = ProceduralMeshFactory.torus("rounded rail", 0.5f, 0.08f, 24, 8)
        assertTrue(mesh.validate().isEmpty())
        assertEquals(mesh.vertexCount * 3, mesh.normals.size)
        assertEquals(mesh.vertexCount * 2, mesh.uvs.size)
        val report = MeshQualityAnalyzer.inspect(mesh)
        assertEquals(0, report.degenerateTriangles)
        assertEquals(0, report.nonManifoldEdges)
        assertTrue(report.surfaceArea > 0f)
    }

    @Test fun meshValidationRejectsZeroAreaTriangles() {
        val mesh = MeshData(
            name = "invalid",
            positions = listOf(0f, 0f, 0f, 1f, 0f, 0f, 2f, 0f, 0f),
            indices = listOf(0, 1, 2)
        )
        assertTrue(mesh.validate().any { it.contains("degenerate") })
    }

    @Test fun roundedBoxNormalsPointOutwardAndUvsAreComplete() {
        val mesh = ProceduralMeshFactory.roundedBox("outward", 1.2f, 0.8f, 1.0f, 0.08f, 4)
        assertEquals(mesh.vertexCount * 3, mesh.normals.size)
        assertEquals(mesh.vertexCount * 2, mesh.uvs.size)
        for (i in mesh.positions.indices step 3) {
            val dot = mesh.positions[i] * mesh.normals[i] + mesh.positions[i + 1] * mesh.normals[i + 1] + mesh.positions[i + 2] * mesh.normals[i + 2]
            assertTrue("normal points inward at vertex ${i / 3}: $dot", dot > 0f)
        }
    }

    @Test fun chairUpholsteryUsesRoundedRectangularCushionsNotEllipsoids() {
        val parts = ProceduralFurnitureFactory.modernChair()
        val seat = parts.single { it.name == "Кресло · мягкое сиденье" }
        val back = parts.single { it.name == "Кресло · мягкая спинка" }
        val seatBounds = seat.mesh.positions.chunked(3)
        val backBounds = back.mesh.positions.chunked(3)
        assertEquals(1.08f, seatBounds.maxOf { it[0] } - seatBounds.minOf { it[0] }, 1e-4f)
        assertEquals(0.92f, seatBounds.maxOf { it[2] } - seatBounds.minOf { it[2] }, 1e-4f)
        assertEquals(1.00f, backBounds.maxOf { it[0] } - backBounds.minOf { it[0] }, 1e-4f)
        assertEquals(1.10f, backBounds.maxOf { it[1] } - backBounds.minOf { it[1] }, 1e-4f)
        assertTrue(seat.mesh.triangleCount < 1000)
        assertTrue(back.mesh.triangleCount < 1000)
        assertEquals(0, MeshQualityAnalyzer.inspect(seat.mesh).boundaryEdges)
        assertEquals(0, MeshQualityAnalyzer.inspect(back.mesh).boundaryEdges)
    }

    @Test fun deterministicChairHasCompleteEditablePartsWithValidMeshes() {
        val parts = ProceduralFurnitureFactory.modernChair()
        assertEquals(14, parts.size)
        assertTrue(parts.any { it.name.contains("сиденье", ignoreCase = true) })
        assertTrue(parts.any { it.name.contains("спинка", ignoreCase = true) })
        assertTrue(parts.count { it.name.contains("подлокотник", ignoreCase = true) } >= 2)
        assertTrue(parts.count { it.name.contains("ножка", ignoreCase = true) } >= 2)
        parts.forEach { part ->
            assertTrue(part.name + ": " + part.mesh.validate(), part.mesh.validate().isEmpty())
            val quality = MeshQualityAnalyzer.inspect(part.mesh)
            assertEquals(part.name, 0, quality.degenerateTriangles)
            assertEquals(part.name, 0, quality.nonManifoldEdges)
            assertTrue(part.mesh.positions.all { it in -2.0f..2.0f })
            assertTrue(listOf(part.x, part.y, part.z).all { it in -2.0f..2.0f })
        }
        assertTrue(parts.all { it.rotationX == 0f && it.rotationY == 0f && it.rotationZ == 0f })
        val worldMinY = parts.minOf { part -> part.mesh.positions.chunked(3).minOf { it[1] } + part.y }
        val worldMaxY = parts.maxOf { part -> part.mesh.positions.chunked(3).maxOf { it[1] } + part.y }
        assertEquals(-0.58f, worldMinY, 1e-4f)
        assertTrue(worldMaxY >= 1.5f)
        val frontLegs = parts.filter { it.name.contains("передняя", true) && it.name.contains("ножка", true) }
        assertEquals(2, frontLegs.size)
        frontLegs.forEach { leg ->
            val bounds = leg.mesh.positions.chunked(3)
            assertEquals(0.74f, bounds.maxOf { it[1] } - bounds.minOf { it[1] }, 1e-4f)
            assertEquals(-0.58f, bounds.minOf { it[1] } + leg.y, 1e-4f)
        }
    }
    @Test fun qualityAnalyzerReportsBoundsAndArea() {
        val mesh = ProceduralMeshFactory.roundedBox("block", 1f, 1f, 1f, 0f, 1)
        val report = MeshQualityAnalyzer.inspect(mesh)
        assertEquals(mesh.vertexCount, report.vertexCount)
        assertEquals(mesh.triangleCount, report.triangleCount)
        assertTrue(report.surfaceArea > 0f)
        assertEquals(-0.5f, report.boundsMin[0], 1e-4f)
        assertEquals(0.5f, report.boundsMax[2], 1e-4f)
    }
}
