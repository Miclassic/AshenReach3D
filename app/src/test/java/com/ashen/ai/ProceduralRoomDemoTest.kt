package com.ashen.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProceduralRoomDemoTest {
    @Test fun roomContainsAllFourNamedPropsAndRoomShell() {
        val parts = ProceduralRoomDemo.roomScene()
        assertTrue(parts.any { it.name == "Комната · деревянный пол" })
        assertTrue(parts.any { it.name == "Комната · задняя стена" })
        assertTrue(parts.any { it.name.startsWith("Стол · столешница") })
        assertTrue(parts.any { it.name.startsWith("Игровой стул · высокая спинка") })
        assertTrue(parts.any { it.name.startsWith("Печатная машинка · корпус") })
        assertEquals(1, parts.count { it.name == "Настольная лампа · абажур" })
        assertTrue(parts.size in 60..100)
    }

    @Test fun everyPartHasValidEditableMeshAndFiniteWorldCoordinates() {
        ProceduralRoomDemo.roomScene().forEach { part ->
            assertTrue(part.name + ": " + part.mesh.validate(), part.mesh.validate().isEmpty())
            assertTrue(part.mesh.positions.all { it.isFinite() })
            assertTrue(part.mesh.normals.all { it.isFinite() })
            assertTrue(part.mesh.uvs.all { it.isFinite() })
            assertTrue(part.mesh.indices.all { it in 0 until part.mesh.vertexCount })
            assertTrue(listOf(part.x, part.y, part.z).all { it.isFinite() && it in -5f..5f })
            val quality = MeshQualityAnalyzer.inspect(part.mesh)
            assertEquals(part.name, 0, quality.degenerateTriangles)
            assertEquals(part.name, 0, quality.nonManifoldEdges)
        }
    }

    @Test fun lampRedesignScopeMatchesOnlyLampParts() {
        val names = listOf(
            "Настольная лампа · абажур",
            "Настольная лампа · стойка",
            "Стол · столешница",
            "Печатная машинка · корпус",
            "Игровой стул · сиденье"
        )
        assertEquals(2, names.count(ProceduralRoomDemo::isLampPart))
        assertTrue(ProceduralRoomDemo.redesignedLamp().all { ProceduralRoomDemo.isLampPart(it.name) })
        assertTrue(ProceduralRoomDemo.redesignedLamp().any { it.material == "cream" && it.emissive })
    }

    @Test fun lampIsEmissiveAndDefaultShadeIsGreen() {
        val lamp = ProceduralRoomDemo.lamp()
        assertTrue(lamp.any { it.name.endsWith("абажур") && it.material == "green" && it.emissive })
        assertTrue(lamp.any { it.material == "glow" && it.emissive })
    }
}
