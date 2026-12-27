package com.ella.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneContextDiagnosticsTest {
    @Test fun creationContextListsExistingObjectsWithoutSendingMeshDiagnostics() {
        val objects = listOf(
            ScenePlanningObjectSnapshot(1, "Designer chair", 0.0, 0.0, 0.0, "Chair"),
            ScenePlanningObjectSnapshot(2, "Ground", 0.0, -0.58, 0.0)
        )
        val result = SceneContextDiagnostics.formatPlanningContext(objects)

        assertTrue(result.contains("object_count=2"))
        assertTrue(result.contains("#1 Designer chair group=Chair"))
        assertTrue(result.contains("#2 Ground"))
        assertTrue(result.contains("must be added, not substituted"))
        assertFalse(result.contains("vertices="))
        assertFalse(result.contains("topology="))
    }

    @Test fun creationPlanningContextRespectsSmallBudget() {
        val objects = (1..12).map { ScenePlanningObjectSnapshot(it, "Object number $it", 0.0, 0.0, 0.0) }
        val result = SceneContextDiagnostics.formatPlanningContext(objects, maxChars = 120)
        assertTrue(result.length <= 120)
        assertTrue(result.contains("omitted="))
    }

    @Test fun reportsObjectIdMeshBoundsAndTextureState() {
        val mesh = SceneMeshSnapshot(
            id = "mesh-oval-7",
            name = "Suspicious floating oval",
            vertexCount = 3,
            triangleCount = 1,
            normalValueCount = 9,
            uvValueCount = 6,
            boundsMin = listOf(-1.0, -0.2, -0.5),
            boundsMax = listOf(1.0, 0.2, 0.5)
        )
        val item = SceneObjectSnapshot(
            id = 47, name = "Black oval",
            x = 0.0, y = 2.4, z = -0.3,
            rotationX = 0.0, rotationY = 0.0, rotationZ = 0.0,
            scale = 1.0, meshType = 0, mesh = mesh,
            textureWidth = 8, textureHeight = 8,
            textureRgbaBase64 = "A".repeat(342) + "=="
        )

        val result = SceneContextDiagnostics.format(listOf(item), savedAtEpochMs = 1798200000000L)

        assertTrue(result.contains("savedAtEpochMs=1798200000000"))
        assertTrue(result.contains("id=47"))
        assertTrue(result.contains("meshName=\"Suspicious floating oval\""))
        assertTrue(result.contains("localBoundsMin=(-1.0000,-0.2000,-0.5000)"))
        assertTrue(result.contains("localBoundsMax=(1.0000,0.2000,0.5000)"))
        assertTrue(result.contains("localSize=(2.0000,0.4000,1.0000)"))
        assertTrue(result.contains("geometryClass=thin-plate candidate"))
        assertTrue(result.contains("worldYRange=(2.2000,2.6000)"))
        assertTrue(result.contains("texture=данные RGBA присутствуют; размер 8x8"))
        assertTrue(result.contains("materialAssignment=НЕ ХРАНИТСЯ"))
        assertTrue(result.contains("creationSource=не записывается"))
    }

    @Test fun reportsBuiltinPrimitiveBoundsAndMissingTexture() {
        val item = SceneObjectSnapshot(
            id = 5, name = "Ground",
            x = 0.0, y = -0.58, z = 0.0,
            rotationX = 0.0, rotationY = 0.0, rotationZ = 0.0,
            scale = 0.7, meshType = 3, mesh = null,
            textureWidth = 0, textureHeight = 0, textureRgbaBase64 = ""
        )
        val result = SceneContextDiagnostics.format(listOf(item))

        assertTrue(result.contains("id=5"))
        assertTrue(result.contains("builtinPrimitive=ground-plane"))
        assertTrue(result.contains("localSize=(20.0000,0.0000,20.0000)"))
        assertTrue(result.contains("texture=нет сохранённой текстуры"))
        assertTrue(result.contains("встроенный цвет пола"))
        assertTrue(result.contains("worldYRange=(-0.5800,-0.5800)"))
        assertFalse(result.contains("material=Ground"))
    }

    @Test fun missingNameDoesNotMeanMissingVisualArtifact() {
        val result = SceneContextDiagnostics.format(emptyList(), totalObjectCount = 0)
        assertTrue(result.contains("geometryClass основан только на AABB"))
        assertTrue(result.contains("ПРЕДУПРЕЖДЕНИЕ: в сохранённой сцене нет встроенного ground-plane"))
        assertTrue(result.contains("Отсутствие объекта с названием «овал» НЕ означает"))
        assertTrue(result.contains("артефактом рендеринга"))
        assertTrue(result.contains("не отвечай просто «объект не найден»"))
    }
    @Test fun broadThinFurniturePanelIsNotLabeledAsOval() {
        val mesh = SceneMeshSnapshot(
            id = "panel",
            name = "Seat frame",
            vertexCount = 8,
            triangleCount = 12,
            normalValueCount = 24,
            uvValueCount = 16,
            boundsMin = listOf(-0.59, -0.08, -0.54),
            boundsMax = listOf(0.59, 0.08, 0.54)
        )
        val item = SceneObjectSnapshot(
            id = 150, name = "Seat frame",
            x = 0.0, y = 0.24, z = 0.0,
            rotationX = 0.0, rotationY = 0.0, rotationZ = 0.0,
            scale = 1.0, meshType = 0, mesh = mesh,
            textureWidth = 0, textureHeight = 0, textureRgbaBase64 = ""
        )
        val result = SceneContextDiagnostics.format(listOf(item))
        assertTrue(result.contains("geometryClass=thin-panel-or-flat-plate candidate"))
        assertTrue(result.contains("worldYRange=(0.1600,0.3200)"))
        assertFalse(result.contains("thin-disc-or-flat-oval"))
    }

    @Test fun reportsInvalidMeshTopologyWithoutAndroidJsonRuntime() {
        val mesh = MeshData(
            id = "broken-mesh", name = "Broken mesh",
            positions = listOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            indices = listOf(0, 1, 9),
            normals = listOf(0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f),
            uvs = listOf(0f, 0f, 1f, 0f, 0f, 1f)
        )
        val validation = mesh.validate()
        val snapshot = SceneMeshSnapshot(
            id = mesh.id, name = mesh.name,
            vertexCount = mesh.vertexCount, triangleCount = mesh.triangleCount,
            normalValueCount = mesh.normals.size, uvValueCount = mesh.uvs.size,
            boundsMin = listOf(0.0, 0.0, 0.0), boundsMax = listOf(1.0, 1.0, 0.0),
            validationIssues = validation,
            qualitySummary = "not run (structural validation failed)"
        )
        val result = SceneContextDiagnostics.format(
            listOf(SceneObjectSnapshot(
                id = 164, name = "Chair seat", x = 0.0, y = 0.0, z = 0.0,
                rotationX = 0.0, rotationY = 0.0, rotationZ = 0.0,
                scale = 1.0, meshType = 0, mesh = snapshot,
                textureWidth = 0, textureHeight = 0, textureRgbaBase64 = ""
            ))
        )

        assertTrue(validation.contains("An index is outside the vertex range"))
        assertTrue(result.contains("topologyValidation=FAIL"))
        assertTrue(result.contains("An index is outside the vertex range"))
        assertTrue(result.contains("not run (structural validation failed)"))
        assertTrue(result.contains("indexIntegrity=FAIL_OR_NOT_AVAILABLE"))
    }

    @Test fun compactPromptKeepsAllFifteenObjectsAndPerMeshValidation() {
        val objects = (1..15).map { id ->
            val mesh = SceneMeshSnapshot(
                id = "mesh-$id", name = "Chair part $id",
                vertexCount = 8, triangleCount = 12,
                normalValueCount = 24, uvValueCount = 16,
                boundsMin = listOf(-0.5, -0.5, -0.5),
                boundsMax = listOf(0.5, 0.5, 0.5),
                validationIssues = emptyList(),
                qualitySummary = "degenerateTriangles=0; boundaryEdges=0; nonManifoldEdges=0; surfaceArea=6.0; usable=true",
                indexValueCount = 36
            )
            SceneObjectSnapshot(
                id = id, name = "Chair part $id",
                x = 0.0, y = 0.0, z = 0.0,
                rotationX = 0.0, rotationY = 0.0, rotationZ = 0.0,
                scale = 1.0, meshType = 0, mesh = mesh,
                textureWidth = 0, textureHeight = 0, textureRgbaBase64 = ""
            )
        }

        val result = SceneContextDiagnostics.formatCompact(objects, totalObjectCount = 15)

        (1..15).forEach { id -> assertTrue("missing object $id", result.contains("#$id Chair part $id")) }
        assertTrue(result.contains("objects=15; listed=15"))
        assertTrue(result.contains("index=PASS topology=PASS"))
        assertTrue(result.contains("nonManifoldEdges=0"))
        assertFalse(result.contains("OMITTED="))
    }

    @Test fun compactPromptExplicitlyReportsObjectsOutsideItsBudget() {
        val objects = (1..15).map { id ->
            SceneObjectSnapshot(
                id = id, name = "Long object name ".repeat(5),
                x = 0.0, y = 0.0, z = 0.0,
                rotationX = 0.0, rotationY = 0.0, rotationZ = 0.0,
                scale = 1.0, meshType = 0, mesh = null,
                textureWidth = 0, textureHeight = 0, textureRgbaBase64 = ""
            )
        }
        val result = SceneContextDiagnostics.formatCompact(objects, totalObjectCount = 15, maxChars = 500)
        assertTrue(result.contains("OMITTED="))
        assertTrue(result.contains("NOT checked by the model"))
    }

    @Test fun reportsMeshQualityAfterStructuralValidationPasses() {
        val mesh = ProceduralMeshFactory.roundedBox("Valid box", 1f, 1f, 1f, 0f, 1)
        val snapshot = SceneMeshSnapshot(
            id = mesh.id, name = mesh.name,
            vertexCount = mesh.vertexCount, triangleCount = mesh.triangleCount,
            normalValueCount = mesh.normals.size, uvValueCount = mesh.uvs.size,
            boundsMin = listOf(-0.5, -0.5, -0.5), boundsMax = listOf(0.5, 0.5, 0.5),
            validationIssues = mesh.validate(),
            qualitySummary = MeshQualityAnalyzer.inspect(mesh).let {
                "degenerateTriangles=${it.degenerateTriangles}; boundaryEdges=${it.boundaryEdges}; nonManifoldEdges=${it.nonManifoldEdges}; usable=${it.isUsable}"
            }
        )
        val result = SceneContextDiagnostics.format(
            listOf(SceneObjectSnapshot(
                id = 165, name = "Valid box", x = 0.0, y = 0.0, z = 0.0,
                rotationX = 0.0, rotationY = 0.0, rotationZ = 0.0,
                scale = 1.0, meshType = 0, mesh = snapshot,
                textureWidth = 0, textureHeight = 0, textureRgbaBase64 = ""
            ))
        )

        assertTrue(result.contains("indexValues=${mesh.indices.size}"))
        assertTrue(result.contains("indexArrayState=PRESENT"))
        assertTrue(result.contains("indexIntegrity=PASS"))
        assertTrue(result.contains("topologyValidation=PASS"))
        assertTrue(result.contains("Не утверждай, что индексы отсутствуют"))
        assertTrue(result.contains("meshQuality={"))
        assertTrue(result.contains("nonManifoldEdges=0"))
    }

}
