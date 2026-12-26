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
        assertTrue(parts.size in 110..130)
        assertEquals(30, parts.count { it.name == "Печатная машинка · клавиша" })
        assertEquals(30, parts.count { it.name == "Печатная машинка · основание клавиши" })
        assertTrue(parts.any { it.name == "Печатная машинка · наклонная панель клавиатуры" })
        assertTrue(parts.any { it.name == "Печатная машинка · направляющая каретки" })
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

    @Test fun lampRedesignScopeMatchesOnlyLampObjectIds() {
        val existing = listOf(
            10 to "Настольная лампа · абажур",
            11 to "Настольная лампа · стойка",
            12 to "Стол · столешница",
            13 to "Печатная машинка · корпус",
            14 to "Игровой стул · сиденье"
        )
        assertEquals(setOf(10, 11), ProceduralRoomDemo.lampObjectIds(existing))
        assertTrue(ProceduralRoomDemo.redesignedLamp().all { ProceduralRoomDemo.isLampPart(it.name) })
        assertTrue(ProceduralRoomDemo.redesignedLamp().any { it.material == "cream" && it.emissive })
        val nonLampIds = existing.filterNot { ProceduralRoomDemo.isLampPart(it.second) }.map { it.first }.toSet()
        assertTrue(nonLampIds.intersect(ProceduralRoomDemo.lampObjectIds(existing)).isEmpty())
    }

    @Test fun lampShadeMaterialTracksRequestedColor() {
        listOf("green", "red", "blue", "white", "black", "yellow", "purple", "orange", "pink", "brown", "gray", "silver", "gold", "teal").forEach { color ->
            val shade = ProceduralRoomDemo.lamp(color).single { it.name.endsWith("абажур") }
            assertEquals(color, shade.material)
            assertTrue(shade.emissive)
        }
        assertEquals("green", ProceduralRoomDemo.normalizeShadeColor("зелёная"))
        assertEquals("blue", ProceduralRoomDemo.normalizeShadeColor("синяя"))
        assertEquals("cream", ProceduralRoomDemo.normalizeShadeColor("неизвестный цвет"))
        assertEquals(null, ProceduralRoomDemo.parseShadeColor("неизвестный цвет"))
        assertEquals("pink", ProceduralRoomDemo.parseShadeColor("розовый"))
        assertEquals("teal", ProceduralRoomDemo.parseShadeColor("бирюзовый"))
        assertEquals("red", ProceduralRoomDemo.roomScene("red").single { it.name.endsWith("абажур") }.material)
        assertEquals("blue", ProceduralRoomDemo.redesignedLamp("blue").single { it.name.endsWith("абажур") }.material)
        assertTrue(ProceduralRoomDemo.lamp().any { it.material == "glow" && it.emissive })
    }
}
