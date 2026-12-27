package com.ella.ai

/**
 * Fresh Ella-only local storage namespaces.
 * Existing pre-Ella data is intentionally not migrated.
 */
internal object EllaStorageIds {
    const val securePreferences = "ella_secure"
    const val chatPreferences = "ella_chat"
    const val diagnosticsPreferences = "ella_diagnostics"
    const val scenePreferences = "ella_engine_scene"
    const val memoryDatabase = "ella_agent_memory.db"
}
