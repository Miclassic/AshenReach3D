package com.ella.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class GlbSkinningEvaluatorTest {
    private fun identity() = listOf(
        1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 0f,0f,0f,1f
    )

    @Test fun evaluatesAnimatedSkinIntoEllaNormalizedCoordinates() {
        val rig = GlbRigImporter.Rig(
            nodes = listOf(GlbRigImporter.Node(
                index = 0, name = "Root", parentIndex = null,
                translation = listOf(0f,0f,0f), rotation = listOf(0f,0f,0f,1f),
                scale = listOf(1f,1f,1f)
            )),
            skins = listOf(GlbRigImporter.Skin("Body", null, listOf(0), listOf(identity()))),
            animations = listOf(GlbRigImporter.Animation(
                "Move", listOf(GlbRigImporter.AnimationSampler(
                    inputTimes = listOf(0f,1f),
                    outputValues = listOf(0f,0f,0f, 1f,0f,0f),
                    interpolation = "LINEAR", componentCount = 3
                )),
                listOf(GlbRigImporter.AnimationChannel(0,0,"translation")), 1f
            )),
            meshSkinBindings = listOf(GlbRigImporter.MeshSkinBinding(
                nodeIndex = 0, meshIndex = 0, skinIndex = 0, primitiveIndex = 0,
                influences = List(3) { GlbRigImporter.VertexInfluence(
                    joints = listOf(0,0,0,0), weights = listOf(1f,0f,0f,0f)
                ) }
            ))
        )
        val mesh = MeshData(
            id = "triangle", name = "Triangle",
            positions = listOf(0f,0f,0f, 1f,0f,0f, 0f,1f,0f),
            indices = listOf(0,1,2)
        )
        val source = GlbSkinningSourceData(mesh, identity(), identity())
        val result = GlbSkinningEvaluator.evaluate(rig, source, 0, 0, 1f)
        assertEquals(1f, result.positions[0], 0.0001f)
        assertEquals(2f, result.positions[3], 0.0001f)
        assertEquals(1f, result.positions[6], 0.0001f)
        assertEquals(0f, result.positions[1], 0.0001f)

        // Studio evaluates the pose once per clip frame and reuses it for every mesh.
        val pose = SkeletalAnimationRuntime.evaluate(rig, 0, 1f)
        val reusedPoseResult = GlbSkinningEvaluator.evaluate(rig, source, 0, pose)
        assertEquals(result.positions, reusedPoseResult.positions)
        assertEquals(result.normals, reusedPoseResult.normals)
    }

    @Test fun rejectsInfluenceCountMismatch() {
        val rig = GlbRigImporter.Rig(
            nodes = listOf(GlbRigImporter.Node(0,"Root",null,
                listOf(0f,0f,0f),listOf(0f,0f,0f,1f),listOf(1f,1f,1f))),
            skins = listOf(GlbRigImporter.Skin("Body",null,listOf(0),listOf(identity()))),
            animations = listOf(GlbRigImporter.Animation("Idle",
                listOf(GlbRigImporter.AnimationSampler(listOf(0f),listOf(0f,0f,0f),"LINEAR",3)),
                listOf(GlbRigImporter.AnimationChannel(0,0,"translation")),0f)),
            meshSkinBindings = listOf(GlbRigImporter.MeshSkinBinding(0,0,0,0,emptyList()))
        )
        val mesh = MeshData(positions=listOf(0f,0f,0f, 1f,0f,0f, 0f,1f,0f),indices=listOf(0,1,2))
        try {
            GlbSkinningEvaluator.evaluate(rig, GlbSkinningSourceData(mesh,identity(),identity()),0,0,0f)
            throw AssertionError("Expected mismatched influences to be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }
}
