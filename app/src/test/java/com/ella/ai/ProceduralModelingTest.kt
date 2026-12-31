package com.ella.ai

import org.junit.Assert.*
import org.junit.Test

class ProceduralModelingTest {
    @Test fun weldedSmoothNormalsBlendCoincidentSeamVertices() {
        val mesh = MeshData(
            name = "Seam test",
            positions = listOf(
                0f,0f,0f, 1f,0f,0f, 0f,1f,0f,
                0f,0f,0f, 0f,0f,1f, 1f,0f,0f
            ),
            indices = listOf(0,1,2, 3,4,5)
        )
        val smoothed = ProceduralMeshFactory.withWeldedSmoothNormals(mesh)
        val expected = 0.7071067f
        assertEquals(expected, smoothed.normals[1], 0.001f)
        assertEquals(expected, smoothed.normals[2], 0.001f)
        assertEquals(smoothed.normals[1], smoothed.normals[10], 0.001f)
        assertEquals(smoothed.normals[2], smoothed.normals[11], 0.001f)
        assertTrue(smoothed.validate().isEmpty())
    }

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

    @Test fun latheCanBeAlignedToFrontFacingZAxis() {
        val action = org.json.JSONObject()
            .put("type", "procedural_mesh").put("shape", "lathe").put("axis", "z")
            .put("profile", org.json.JSONArray()
                .put(org.json.JSONArray(listOf(0.0, -0.001)))
                .put(org.json.JSONArray(listOf(0.12, -0.001)))
                .put(org.json.JSONArray(listOf(0.16, 0.0)))
                .put(org.json.JSONArray(listOf(0.12, 0.001)))
                .put(org.json.JSONArray(listOf(0.0, 0.001))))
            .put("segments", 32)
        val mesh = ProceduralMeshFactory.fromAction(action)
        val report = MeshQualityAnalyzer.inspect(mesh)
        assertTrue(mesh.validate().isEmpty())
        assertEquals(-0.001f, report.boundsMin[2], 1e-4f)
        assertEquals(0.001f, report.boundsMax[2], 1e-4f)
        assertTrue("front-facing lathe must be thin along Z", report.boundsMax[2] - report.boundsMin[2] < 0.0021f)
        assertTrue(report.boundsMax[0] - report.boundsMin[0] > 0.3f)
        assertEquals(0, report.degenerateTriangles)
        assertEquals(0, report.nonManifoldEdges)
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

    @Test fun genericModifierStackDeformsDifferentMeshesAndKeepsTopology() {
        val source = ProceduralMeshFactory.roundedBox("generic part", 1f, 2f, 1f, 0.05f, 3)
        val modified = MeshModifierStack.apply(source, org.json.JSONArray()
            .put(org.json.JSONObject().put("type", "taper").put("amount", 0.6).put("axis", "y"))
            .put(org.json.JSONObject().put("type", "twist").put("degrees", 35).put("axis", "y")))
        assertEquals(source.indices, modified.indices)
        assertEquals(source.uvs, modified.uvs)
        assertEquals(source.positions.size, modified.positions.size)
        assertTrue(modified.positions.all { it.isFinite() })
        assertTrue(modified.validate().isEmpty())
        assertEquals(0, MeshQualityAnalyzer.inspect(modified).degenerateTriangles)
    }

    @Test fun modifierRejectsInvalidAxisAndNonFiniteParameters() {
        val source = ProceduralMeshFactory.ellipsoid("test", 0.5f, 1f, 0.5f, 16, 8)
        try {
            MeshModifierStack.taper(source, Float.NaN, "y")
            fail("NaN taper must be rejected")
        } catch (_: IllegalArgumentException) { }
        try {
            MeshModifierStack.twist(source, 20f, "q")
            fail("Unknown axis must be rejected")
        } catch (_: IllegalStateException) { }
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

    @Test fun qualityAnalyzerRejectsInwardVertexNormals() {
        val outward = ProceduralMeshFactory.ellipsoid("normal test", 0.5f, 0.7f, 0.4f, 24, 16)
        val inward = outward.copy(normals = outward.normals.map { -it })
        val report = MeshQualityAnalyzer.inspect(inward)
        assertTrue(report.normalOrientationErrors > 0)
        assertFalse(report.isUsable)
        assertTrue(MeshQualityAnalyzer.inspect(outward).isUsable)
    }

    @Test fun genericLoftCreatesClosedTaperedEditableSolid() {
        val action = org.json.JSONObject()
            .put("type", "procedural_mesh")
            .put("shape", "loft")
            .put("profile", org.json.JSONArray()
                .put(org.json.JSONArray(listOf(-0.5, -0.4)))
                .put(org.json.JSONArray(listOf(0.5, -0.4)))
                .put(org.json.JSONArray(listOf(0.5, 0.4)))
                .put(org.json.JSONArray(listOf(-0.5, 0.4))))
            .put("sections", org.json.JSONArray()
                .put(org.json.JSONObject().put("z", -0.5).put("scale_x", 1.0).put("scale_y", 1.0))
                .put(org.json.JSONObject().put("z", 0.5).put("scale_x", 0.55).put("scale_y", 0.7).put("offset_x", 0.12)))
        val mesh = ProceduralMeshFactory.fromAction(action)
        val report = MeshQualityAnalyzer.inspect(mesh)
        assertTrue(mesh.validate().isEmpty())
        assertEquals(0, report.degenerateTriangles)
        assertEquals(0, report.boundaryEdges)
        assertEquals(0, report.nonManifoldEdges)
        assertEquals(0, report.normalOrientationErrors)
        assertTrue(report.isUsable)
        assertEquals(10, mesh.vertexCount)
        assertEquals(16, mesh.triangleCount)
        assertEquals(mesh.vertexCount * 2, mesh.uvs.size)
    }

    @Test fun loftNormalizesClockwiseProfilesAndAppliesSectionOffsets() {
        val clockwise = listOf(
            0.5f to 0.5f, 0.5f to -0.5f, -0.5f to -0.5f, -0.5f to 0.5f
        )
        val mesh = ProceduralMeshFactory.loft("offset loft", clockwise, listOf(
            listOf(-1f, 1f, 1f, 0f, 0f),
            listOf(1f, 0.5f, 0.75f, 0.2f, -0.1f)
        ))
        val report = MeshQualityAnalyzer.inspect(mesh)
        assertEquals(0, report.boundaryEdges)
        assertEquals(0, report.nonManifoldEdges)
        assertEquals(0, report.normalOrientationErrors)
        assertEquals(-1f, report.boundsMin[2], 1e-5f)
        assertEquals(1f, report.boundsMax[2], 1e-5f)
        assertEquals(0.5f, report.boundsMax[0], 1e-5f)
    }

    @Test fun loftRejectsCrossingOrUnorderedSections() {
        val profile = listOf(-0.5f to -0.5f, 0.5f to -0.5f, 0.5f to 0.5f, -0.5f to 0.5f)
        try {
            ProceduralMeshFactory.loft("bad", profile, listOf(
                listOf(0f, 1f, 1f, 0f, 0f), listOf(0f, 1f, 1f, 0f, 0f)
            ))
            fail("Duplicate section depths must be rejected")
        } catch (_: IllegalArgumentException) { }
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
    @Test fun rejectsMalformedArtDirectionActionInsteadOfSilentlyIgnoringIt() {
        val base = org.json.JSONObject().put("shape", "rounded_box")
            .put("width", 1.0).put("height", 1.0).put("depth", 1.0)

        val scalarConfig = org.json.JSONObject(base.toString()).put("art_direction", "ella.painterly")
        assertActionRejected(scalarConfig)

        val unknownField = org.json.JSONObject(base.toString()).put("art_direction",
            org.json.JSONObject().put("profile", validArtDirectionProfile())
                .put("category", "prop").put("debug", true))
        assertActionRejected(unknownField)

        val scalarOverrides = org.json.JSONObject(base.toString()).put("art_direction",
            org.json.JSONObject().put("profile", validArtDirectionProfile())
                .put("category", "prop").put("overrides", "hard"))
        assertActionRejected(scalarOverrides)
    }

    private fun validArtDirectionProfile() = org.json.JSONObject()
        .put("profile_id", "ella.painterly").put("version", "0.2.0")
        .put("units", org.json.JSONObject().put("length", "m").put("up", "+Y").put("color_space", "linear_srgb"))
        .put("core", org.json.JSONObject()).put("categories", org.json.JSONObject()).put("seed", 730142)

    private fun assertActionRejected(action: org.json.JSONObject) {
        try {
            ProceduralMeshFactory.fromAction(action)
            fail("Malformed art_direction must be rejected")
        } catch (_: IllegalArgumentException) {
        } catch (_: IllegalStateException) {
        }
    }

    @Test fun artDirectionHardEdgePolicyDisablesRequestedBevel() {
        val profile = org.json.JSONObject()
            .put("profile_id", "ella.painterly").put("version", "0.2.0")
            .put("units", org.json.JSONObject().put("length", "m").put("up", "+Y").put("color_space", "linear_srgb"))
            .put("core", org.json.JSONObject().put("edge_policy", "hard"))
            .put("categories", org.json.JSONObject()).put("seed", 730142)
        val plain = org.json.JSONObject().put("shape", "rounded_box")
            .put("width", 1.0).put("height", 1.0).put("depth", 1.0).put("bevel", 0.1).put("segments", 3)
        val styled = org.json.JSONObject(plain.toString()).put("art_direction",
            org.json.JSONObject().put("profile", profile).put("category", "prop"))
        val plainMesh = ProceduralMeshFactory.fromAction(plain)
        val styledMesh = ProceduralMeshFactory.fromAction(styled)
        assertNotEquals(plainMesh.positions, styledMesh.positions)
        assertTrue(styledMesh.validate().isEmpty())
    }

    @Test fun artDirectionBroadChamferExpandsBevelDeterministically() {
        val profile = org.json.JSONObject()
            .put("profile_id", "ella.painterly").put("version", "0.2.0")
            .put("units", org.json.JSONObject().put("length", "m").put("up", "+Y").put("color_space", "linear_srgb"))
            .put("core", org.json.JSONObject().put("edge_policy", "chamfer_broad"))
            .put("categories", org.json.JSONObject()).put("seed", 730142)
        val action = org.json.JSONObject().put("shape", "rounded_box")
            .put("width", 1.0).put("height", 1.0).put("depth", 1.0).put("bevel", 0.08).put("segments", 4)
            .put("art_direction", org.json.JSONObject().put("profile", profile).put("category", "prop"))
        val first = ProceduralMeshFactory.fromAction(action)
        val second = ProceduralMeshFactory.fromAction(action)
        assertEquals(first.positions, second.positions)
        assertTrue(first.validate().isEmpty())
    }

}
