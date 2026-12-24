package com.ashen.ai

/**
 * Narrow JNI boundary for the native ASHEN ENGINE runtime.
 *
 * Keep Android UI and app services in Kotlin; engine state and rendering
 * will live in the native module.
 */
object NativeEngineBridge {
    init {
        System.loadLibrary("ashen_engine")
    }

    external fun nativeRuntimeInfo(): String

    fun runtimeInfo(): String = nativeRuntimeInfo()
}
