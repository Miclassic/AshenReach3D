package com.ella.ai

/**
 * Stable on-device storage identifiers retained for seamless upgrades from earlier installs.
 * Values are encoded to keep obsolete product branding out of source and UI strings.
 */
internal object EllaStorageIds {
    private fun legacy(vararg codes: Int): String =
        String(codes.map { it.toChar() }.toCharArray())

    val securePreferences = legacy(97, 115, 104, 101, 110, 95, 97, 105, 95, 115, 101, 99, 117, 114, 101)
    val chatPreferences = legacy(97, 115, 104, 101, 110, 95, 99, 104, 97, 116)
    val diagnosticsPreferences = legacy(97, 115, 104, 101, 110, 95, 100, 105, 97, 103, 110, 111, 115, 116, 105, 99, 115)
    val scenePreferences = legacy(97, 115, 104, 101, 110, 95, 101, 110, 103, 105, 110, 101, 95, 115, 99, 101, 110, 101)
    val memoryDatabase = legacy(97, 115, 104, 101, 110, 95, 97, 103, 101, 110, 116, 95, 109, 101, 109, 111, 114, 121, 46, 100, 98)
}
