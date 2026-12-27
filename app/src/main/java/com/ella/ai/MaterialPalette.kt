package com.ella.ai

/** Pure material palette + synonym normalization, shared by the executor and layout solver. */
object MaterialPalette {
    val names = setOf(
        "wood", "wall", "fabric", "metal", "brass", "ivory", "green", "red", "blue",
        "white", "black", "yellow", "purple", "orange", "pink", "brown", "gray",
        "silver", "gold", "teal", "cream", "glow"
    )

    /** Maps common model-invented names onto the supported palette so a synonym never
     *  atomically rejects a whole assembly (e.g. beige -> cream). */
    fun normalize(raw: String): String = when (raw) {
        "beige", "tan", "sand", "бежевый" -> "cream"
        "dark", "darkgray", "darkgrey", "charcoal" -> "gray"
        "light", "lightgray", "lightgrey", "offwhite" -> "white"
        "metallic", "steel", "iron", "chrome" -> "metal"
        "wooden", "oak", "walnut", "pine" -> "wood"
        "golden" -> "gold"
        "glass", "transparent" -> "silver"
        else -> raw
    }
}
