package com.ella.ai

import org.json.JSONObject

/** Validates and resolves Ella Art Direction Profile v0.2.0. */
object ArtDirectionProfile {
    private const val PROFILE_ID = "ella.painterly"
    private const val VERSION = "0.2.0"
    private val categories = setOf("character", "environment", "prop")

    data class Resolved(
        val profileId: String,
        val version: String,
        val category: String,
        val seed: Int,
        val values: Map<String, Any>
    ) {
        fun number(key: String): Float = (values[key] as? Number)?.toFloat()
            ?: error("Art direction value '$key' is not numeric")
        fun string(key: String): String = values[key] as? String
            ?: error("Art direction value '$key' is not a string")
        fun boolean(key: String): Boolean = values[key] as? Boolean
            ?: error("Art direction value '$key' is not boolean")

        fun toJson(): JSONObject = JSONObject().put("profile_id", profileId).put("version", version)
            .put("category", category).put("seed", seed)
            .put("resolved", JSONObject().also { out -> values.toSortedMap().forEach { (key, value) -> out.put(key, value) } })
    }

    fun resolve(
        profileJson: String,
        category: String,
        assetOverrides: JSONObject = JSONObject(),
        diagnostic: (String) -> Unit = {}
    ): Resolved {
        require(category in categories) { "Unsupported art direction category: $category" }
        val root = JSONObject(profileJson)
        require(root.keys().asSequence().all { it in setOf("profile_id", "version", "units", "core", "categories", "seed") }) {
            "Unknown top-level art direction field"
        }
        require(root.optString("profile_id") == PROFILE_ID) { "Unsupported art direction profile id" }
        require(root.optString("version") == VERSION) { "Unsupported art direction profile version" }
        val units = root.optJSONObject("units") ?: error("Art direction units are required")
        require(units.keys().asSequence().toSet() == setOf("length", "up", "color_space")) {
            "Art direction units contain missing or unknown fields"
        }
        require(units.optString("length") == "m" && units.optString("up") == "+Y" &&
            units.optString("color_space") == "linear_srgb") { "Unsupported art direction units" }
        val seedValue = root.opt("seed")
        require(seedValue is Number && seedValue.toDouble().isFinite() &&
            seedValue.toDouble() == seedValue.toInt().toDouble() && seedValue.toLong() in 0L..Int.MAX_VALUE.toLong()) {
            "Art direction seed must be a non-negative 32-bit integer"
        }
        val seed = seedValue.toInt()

        val defaults = linkedMapOf<String, Any>(
            "edge_policy" to "chamfer_soft",
            "thickness_bias" to 1.0,
            "palette" to "muted_warm_cold",
            "wear_intensity" to 0.35
        )
        when (category) {
            "character" -> {
                defaults["head_to_body"] = 6.7
                defaults["hand_scale"] = 1.0
                defaults["face_planes"] = "planar_sculpt"
                defaults["silhouette_first"] = true
            }
            "environment" -> defaults["weathering"] = 0.5
            "prop" -> {
                defaults["prop_thickness_bias"] = 1.0
                defaults["prop_edge_policy"] = "chamfer_soft"
            }
        }

        require(!root.has("core") || root.optJSONObject("core") != null) { "Art direction core must be an object" }
        require(!root.has("categories") || root.optJSONObject("categories") != null) {
            "Art direction categories must be an object"
        }
        val core = root.optJSONObject("core") ?: JSONObject()
        val categoryRoot = root.optJSONObject("categories") ?: JSONObject()
        require(categoryRoot.keys().asSequence().all { it in categories }) { "Unknown art direction category block" }
        val categoryValues = categoryRoot.optJSONObject(category) ?: JSONObject()
        val layers = listOf(core, categoryValues, assetOverrides)
        val allowed = defaults.keys
        for ((index, layer) in layers.withIndex()) {
            require(layer.keys().asSequence().all { it in allowed }) {
                "Unknown art direction key in ${listOf("core", "category", "asset override")[index]}"
            }
        }

        val resolved = LinkedHashMap(defaults)
        for ((key, defaultValue) in defaults) {
            var wasSet = false
            for (layer in layers) {
                if (layer.has(key)) {
                    resolved[key] = jsonValue(layer, key)
                    wasSet = true
                }
            }
            if (!wasSet) diagnostic("ArtDirection default applied: $key=$defaultValue")
        }
        validateValues(resolved)
        return Resolved(PROFILE_ID, VERSION, category, seed, resolved.toMap())
    }

    private fun jsonValue(json: JSONObject, key: String): Any {
        val value = json.get(key)
        require(value != JSONObject.NULL) { "Art direction '$key' cannot be null" }
        return when (value) {
            is String, is Boolean -> value
            is Number -> {
                val number = value.toDouble()
                require(number.isFinite()) { "Art direction '$key' must be finite" }
                number
            }
            else -> error("Art direction '$key' must be a scalar value")
        }
    }

    private fun validateValues(values: Map<String, Any>) {
        fun number(key: String, min: Double, max: Double) {
            val value = values[key] as? Number ?: error("Art direction '$key' must be numeric")
            require(value.toDouble() in min..max) { "Art direction '$key' must be in [$min, $max]" }
        }
        fun oneOf(key: String, options: Set<String>) {
            val value = values[key] as? String ?: error("Art direction '$key' must be a string")
            require(value in options) { "Unsupported art direction $key: $value" }
        }
        oneOf("edge_policy", setOf("hard", "chamfer_soft", "chamfer_broad"))
        number("thickness_bias", 0.5, 2.0)
        oneOf("palette", setOf("muted_warm_cold", "earth_muted", "custom"))
        number("wear_intensity", 0.0, 1.0)
        if ("head_to_body" in values) number("head_to_body", 4.0, 10.0)
        if ("hand_scale" in values) number("hand_scale", 0.75, 1.5)
        if ("face_planes" in values) oneOf("face_planes", setOf("planar_sculpt", "soft_planes", "graphic_planes"))
        if ("silhouette_first" in values) require(values["silhouette_first"] is Boolean)
        if ("weathering" in values) number("weathering", 0.0, 1.0)
        if ("prop_thickness_bias" in values) number("prop_thickness_bias", 0.5, 2.0)
        if ("prop_edge_policy" in values) oneOf("prop_edge_policy", setOf("hard", "chamfer_soft", "chamfer_broad"))
    }
}
