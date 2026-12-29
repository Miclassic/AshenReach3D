package com.ella.ai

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

    @Test fun meshEditOperationsRecalculateNormalsAndGenerateUv() {
        val source = ProceduralMeshFactory.roundedBox("editable", 1f, 1f, 1f, 0f, 1)
            .copy(normals = emptyList(), uvs = emptyList())
        val withNormals = MeshEditOperations.apply(source, "recalculate_normals")
        assertEquals(withNormals.vertexCount * 3, withNormals.normals.size)
        val withUv = MeshEditOperations.apply(withNormals, "generate_cylindrical_uv")
        assertEquals(withUv.vertexCount * 2, withUv.uvs.size)
        assertTrue(withUv.validate().isEmpty())
    }

    @Test fun meshEditFlipFacesReversesWindingAndNormals() {
        val source = ProceduralMeshFactory.roundedBox("flip", 1f, 1f, 1f, 0f, 1)
        val flipped = MeshEditOperations.apply(source, "flip_faces")
        assertEquals(source.indices.chunked(3).flatMap { listOf(it[0], it[2], it[1]) }, flipped.indices)
        assertEquals(source.normals.map { -it }, flipped.normals)
        assertTrue(flipped.validate().isEmpty())
    }

    @Test fun meshEditSubdivisionPreservesMaterialAssignmentsAndSubmeshes() {
        val base = ProceduralMeshFactory.roundedBox("slots", 1f, 1f, 1f, 0f, 1)
        val triangles = base.triangleCount
        val source = base.copy(
            triangleMaterialSlots = List(triangles) { it % 2 },
            submeshes = listOf(MeshSubmesh(0, base.indices.size, 0))
        )
        val refined = MeshEditOperations.apply(source, "subdivide")
        assertEquals(triangles * 4, refined.triangleMaterialSlots.size)
        assertEquals(source.submeshes.single().indexCount * 4, refined.submeshes.single().indexCount)
        assertEquals(source.submeshes.single().materialSlot, refined.submeshes.single().materialSlot)
        assertTrue(refined.validate(materialCount = 2).isEmpty())
    }

    @Test fun meshEditRejectsUnsupportedOperations() {
        val source = ProceduralMeshFactory.roundedBox("safe", 1f, 1f, 1f, 0f, 1)
        try {
            MeshEditOperations.apply(source, "boolean_union")
            fail("Unsupported operation must be rejected")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("Unsupported mesh operation"))
        }
    }

    @Test fun componentEditMovesVertexAndRejectsInvalidIndex() {
        val mesh = ProceduralMeshFactory.roundedBox("component", 1f, 1f, 1f, 0f, 1)
        val edited = MeshEditOperations.editComponent(mesh, "move_vertex", listOf(0), delta = listOf(0.1f, 0.2f, 0f))
        assertEquals(mesh.positions[0] + 0.1f, edited.positions[0], 1e-6f)
        assertEquals(mesh.positions[1] + 0.2f, edited.positions[1], 1e-6f)
        assertTrue(edited.validate().isEmpty())
        try {
            MeshEditOperations.editComponent(mesh, "move_vertex", listOf(mesh.vertexCount), delta = listOf(0f, 0f, 0f))
            fail("Out-of-range vertex must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("Invalid or duplicate vertex index"))
        }
    }

    @Test fun componentEditRequiresARealMeshEdge() {
        val mesh = ProceduralMeshFactory.roundedBox("edge", 1f, 1f, 1f, 0f, 1)
        try {
            MeshEditOperations.editComponent(mesh, "move_edge", listOf(0, mesh.vertexCount - 1), delta = listOf(0f, 0.1f, 0f))
            fail("A non-edge vertex pair must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("do not form a mesh edge"))
        }
    }

    @Test fun componentEditMovesFaceVerticesAndExtrudesClosedTriangle() {
        val mesh = ProceduralMeshFactory.roundedBox("face", 1f, 1f, 1f, 0f, 1)
        val moved = MeshEditOperations.editComponent(mesh, "move_face", elementIndex = 0, delta = listOf(0f, 0.1f, 0f))
        assertTrue(moved.validate().isEmpty())
        val extruded = MeshEditOperations.editComponent(mesh, "extrude_face", elementIndex = 0, delta = listOf(0.2f, 0f, 0f))
        assertEquals(mesh.triangleCount + 6, extruded.triangleCount)
        assertEquals(0, MeshQualityAnalyzer.inspect(extruded).boundaryEdges)
        assertEquals(0, MeshQualityAnalyzer.inspect(extruded).nonManifoldEdges)
        assertEquals(0, MeshQualityAnalyzer.inspect(extruded).degenerateTriangles)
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
    @Test fun componentPickerFindsVerticesEdgesAndFacesInViewport() {
        val mesh=MeshData(name="pick",positions=listOf(-0.5f,-0.5f,0f,0.5f,-0.5f,0f,0f,0.5f,0f),indices=listOf(0,1,2))
        val transform=GizmoTransform(0f,0f,0f,0f,0f,0f,1f);val camera=GizmoCamera(0f,0f,1f,0f,0f,4.2f)
        val vertex=MeshComponentPicker.projectVertex(mesh,0,transform,camera,1000,1000)!!
        assertEquals(0,MeshComponentPicker.pick(mesh,transform,camera,1000,1000,vertex.x,vertex.y,MeshComponentMode.VERTEX,12f)?.elementIndex)
        val edge=MeshComponentPicker.pick(mesh,transform,camera,1000,1000,500f,vertex.y,MeshComponentMode.EDGE,12f)
        assertNotNull(edge);assertEquals(2,edge!!.vertexIndices.size)
        val face=MeshComponentPicker.pick(mesh,transform,camera,1000,1000,500f,500f,MeshComponentMode.FACE,12f)
        assertNotNull(face);assertEquals(0,face!!.elementIndex)
    }
    @Test fun componentPickerRejectsMissesAndMapsScreenMotionToLocalDelta() {
        val mesh=MeshData(name="pick",positions=listOf(-0.5f,-0.5f,0f,0.5f,-0.5f,0f,0f,0.5f,0f),indices=listOf(0,1,2))
        val transform=GizmoTransform(0f,0f,0f,0f,0f,0f,1f);val camera=GizmoCamera(0f,0f,1f,0f,0f,4.2f)
        assertNull(MeshComponentPicker.pick(mesh,transform,camera,1000,1000,0f,0f,MeshComponentMode.VERTEX,5f))
        val delta=MeshComponentPicker.screenDeltaToLocal(10f,0f,4.2f,camera,transform,1000,1000)
        assertTrue(delta[0]>0f);assertEquals(0f,delta[1],1e-5f);assertEquals(0f,delta[2],1e-5f)
    }

    @Test fun glbExporterWritesValidContainerAndSceneGraph() {
        val mesh=ProceduralMeshFactory.roundedBox("export cube",1.2f,0.2f,1f,0.08f,4)
        val bytes=GlbExporter.export(listOf(GltfSceneObject("Door leaf",mesh,1f,2f,3f,0f,0.2f,0f,1.5f,"wood")))
        val buffer=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x46546C67,buffer.int);assertEquals(2,buffer.int);assertEquals(bytes.size,buffer.int)
        val jsonLength=buffer.int;assertEquals(0x4E4F534A,buffer.int)
        val jsonBytes=ByteArray(jsonLength);buffer.get(jsonBytes);val json=String(jsonBytes,Charsets.UTF_8).trim()
        assertTrue(json.contains("\"asset\""));assertTrue(json.contains("\"meshes\""));assertTrue(json.contains("Door leaf"));assertTrue(json.contains("\"POSITION\""))
        val binaryLength=buffer.int;assertTrue(binaryLength>0);assertEquals(0x004E4942,buffer.int)
    }
    @Test fun glbExporterRejectsEmptyOrInvalidScenes() {
        var emptyRejected=false
        try { GlbExporter.export(emptyList()) } catch (_: IllegalArgumentException) { emptyRejected=true }
        assertTrue(emptyRejected)
        val invalid=MeshData(name="invalid",positions=listOf(0f,0f,0f),indices=listOf(0,0,0))
        var invalidRejected=false
        try { GlbExporter.export(listOf(GltfSceneObject("bad",invalid,0f,0f,0f,0f,0f,0f,1f))) } catch (_: IllegalArgumentException) { invalidRejected=true }
        assertTrue(invalidRejected)
    }

    @Test fun glbImporterRoundTripsEditableMeshAndNodeTransform() {
        val mesh=ProceduralMeshFactory.roundedBox("roundtrip",1.2f,0.2f,1f,0.08f,4)
        val bytes=GlbExporter.export(listOf(GltfSceneObject("Door leaf",mesh,1f,2f,3f,0f,0.2f,0f,1.5f,"wood")))
        val imported=GlbImporter.parse(bytes)
        assertEquals(1,imported.size)
        assertEquals("Door leaf",imported[0].name)
        assertEquals("wood",imported[0].materialName)
        assertEquals(mesh.triangleCount,imported[0].mesh.triangleCount)
        assertEquals(1f,imported[0].x,1e-5f);assertEquals(2f,imported[0].y,1e-5f);assertEquals(3f,imported[0].z,1e-5f)
        assertTrue(imported[0].mesh.validate().isEmpty())
    }

    @Test fun doorAssemblyBuildsSeparateEditableComponents() {
        val parts=DoorAssemblyFactory.create(DoorSpec(name="Oak door",width=0.9f,height=2.1f,panelCount=2,hingeCount=3))
        assertTrue(parts.size>=25)
        assertTrue(parts.any{it.name=="Door leaf"})
        assertTrue(parts.any{it.name.contains("Hinge")})
        assertTrue(parts.any{it.name.contains("Handle")})
        assertTrue(parts.any{it.material=="metal"})
        assertTrue(parts.all{it.mesh.validate().isEmpty()})
    }
    @Test fun doorAssemblyRejectsImpossibleDimensions() {
        var rejected=false
        try{DoorAssemblyFactory.create(DoorSpec(width=3f))}catch(_:IllegalArgumentException){rejected=true}
        assertTrue(rejected)
    }

}
