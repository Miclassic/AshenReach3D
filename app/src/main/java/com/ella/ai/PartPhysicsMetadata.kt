package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject

/** Explicit physical metadata; centerOfMass uses local mesh coordinates in metres. */
internal data class PartPhysicsMetadata(
    val massKg: Float?,
    val centerOfMass: List<Float>?
) {
    companion object {
        fun fromAction(action: JSONObject): PartPhysicsMetadata {
            val mass = if (action.has("mass_kg")) {
                val value = action.opt("mass_kg")
                require(value is Number && value.toDouble().isFinite()) {
                    "mass_kg must be a finite number"
                }
                value.toFloat().also {
                    require(it.isFinite() && it in 0.000001f..1_000_000f) {
                        "mass_kg must be in [0.000001, 1000000]"
                    }
                }
            } else null

            val center = if (action.has("center_of_mass")) {
                val raw = action.opt("center_of_mass")
                require(raw is JSONArray && raw.length() == 3) {
                    "center_of_mass must be a three-number [x,y,z] array"
                }
                (0..2).map { index ->
                    val value = raw.opt(index)
                    require(value is Number && value.toDouble().isFinite()) {
                        "center_of_mass[$index] must be finite"
                    }
                    value.toFloat().also {
                        require(it.isFinite() && it in -1000f..1000f) {
                            "center_of_mass[$index] is outside the supported local-coordinate range"
                        }
                    }
                }
            } else null
            return PartPhysicsMetadata(mass, center)
        }
    }
}
