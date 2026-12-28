package com.ella.ai

import android.view.Surface

/**
 * JNI boundary for the ELLA ENGINE Vulkan runtime and Android presentation surface.
 */
object NativeEngineBridge {
    init { System.loadLibrary("ella_engine") }

    external fun nativeRuntimeInfo(): String
    external fun nativeCreateSurface(surface: Surface): Boolean
    external fun nativeRenderFrame(): Boolean
    external fun nativeSetCamera(yaw: Float, pitch: Float, zoom: Float)
    external fun nativeSetCameraPosition(x: Float, y: Float, z: Float)
    external fun nativeSetActiveObject(objectId: Int)
    external fun nativeSetActiveObjects(objectIds: IntArray)
    external fun nativeSetContactObject(objectId: Int)
    external fun nativePickObject(ndcX: Float, ndcY: Float): Int
    external fun nativeSetObjectTransform(objectId: Int, x: Float, y: Float, z: Float, rotationX: Float, rotationY: Float, rotationZ: Float, scale: Float)
    external fun nativeClearScene()
    external fun nativeAddObject(objectId: Int, x: Float, y: Float, z: Float, scale: Float, meshType: Int): Boolean
    external fun nativeRemoveObject(objectId: Int)
    external fun nativeSetObjectMesh(objectId: Int, positions: FloatArray, indices: IntArray, normals: FloatArray, uvs: FloatArray): Boolean
    external fun nativeSetObjectTexture(objectId: Int, width: Int, height: Int, rgba: ByteArray): Boolean
    external fun nativeSetObjectEmission(objectId: Int, red: Float, green: Float, blue: Float, intensity: Float)
    external fun nativeSetPointLight(x: Float, y: Float, z: Float, red: Float, green: Float, blue: Float, intensity: Float, enabled: Boolean)
    external fun nativeSetWater(enabled: Boolean, level: Float, seaState: Float, tsunami: Float, tsunamiCenter: Float, simulationTime: Float)
    external fun nativeSetCameraMode(orthographic: Boolean)
    external fun nativeSpawnSplash(x: Float, y: Float, z: Float, strength: Float, count: Int)
    external fun nativeSetRaftInfluence(x: Float, z: Float, radius: Float, strength: Float)
    external fun nativeGetStatus(): String
    external fun nativeDestroySurface()

    fun runtimeInfo(): String = nativeRuntimeInfo()
}
