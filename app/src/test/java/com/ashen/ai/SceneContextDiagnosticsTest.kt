package com.ashen.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneContextDiagnosticsTest {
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

    @Test fun validatesPersistedMeshTopologyInsteadOfOnlyCountingArrays() {
        val mesh = org.json.JSONObject()
            .put("id", "broken-mesh")
            .put("name", "Broken mesh")
            .put("positions", org.json.JSONArray(listOf(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0)))
            .put("indices", org.json.JSONArray(listOf(0, 1, 9)))
            .put("normals", org.json.JSONArray(listOf(0.0, 1.0, 0.0)))
            .put("uvs", org.json.JSONArray(listOf(0.0, 0.0, 1.0, 0.0, 0.0, 1.0)))
        val sceneObject = org.json.JSONObject()
            .put("id", 164).put("name", "Chair seat")
            .put("x", 0.0).put("y", 0.0).put("z", 0.0)
            .put("rotationX", 0.0).put("rotationY", 0.0).put("rotationZ", 0.0)
            .put("scale", 1.0).put("meshType", 0).put("meshData", mesh)
        val root = org.json.JSONObject()
            .put("savedAtEpochMs", 1L)
            .put("objects", org.json.JSONArray().put(sceneObject))

        val result = SceneContextDiagnostics.build(root)

        assertTrue(result.contains("topologyValidation=FAIL"))
        assertTrue(result.contains("index is outside the vertex range"))
        assertTrue(result.contains("not run (structural validation failed)"))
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

        assertTrue(result.contains("topologyValidation=PASS"))
        assertTrue(result.contains("meshQuality={"))
        assertTrue(result.contains("nonManifoldEdges=0"))
    }

}
