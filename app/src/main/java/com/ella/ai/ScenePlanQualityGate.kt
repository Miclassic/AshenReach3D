package com.ella.ai

import org.json.JSONArray

/**
 * Generic structural guard for multi-part scene plans.
 * It catches complex assemblies made almost entirely from box primitives,
 * without identifying object classes or prescribing object-specific templates.
 */
object ScenePlanQualityGate {
    data class Assessment(
        val accepted: Boolean,
        val meshCount: Int,
        val boxLikeCount: Int,
        val nonBoxCount: Int,
        val boxLikeRatio: Double,
        val reason: String
    )

    fun assess(actions: JSONArray): Assessment {
        val meshes = (0 until actions.length()).mapNotNull { index ->
            actions.optJSONObject(index)?.takeIf {
                it.optString("type").equals("procedural_mesh", ignoreCase = true)
            }
        }
        val count = meshes.size
        val boxLike = meshes.count { it.optString("shape").lowercase().ifBlank { "rounded_box" } in BOX_SHAPES }
        val nonBox = count - boxLike
        val ratio = if (count == 0) 0.0 else boxLike.toDouble() / count.toDouble()
        val needsRepair = count >= MIN_COMPLEX_PARTS &&
            ratio >= MAX_BOX_LIKE_RATIO &&
            nonBox < MIN_NON_BOX_DETAILS

        val reason = if (needsRepair) {
            "сборка из $count деталей содержит $boxLike коробчатых мешей (${(ratio * 100).toInt()}%); " +
                "для сложной модели нужны формы, соответствующие реальным деталям, а не только бруски и панели"
        } else {
            "план не имеет признака коробчатой заглушки: мешей=$count, коробчатых=$boxLike, других=$nonBox"
        }
        return Assessment(!needsRepair, count, boxLike, nonBox, ratio, reason)
    }

    private val BOX_SHAPES = setOf("box", "rounded_box", "beveled_box")
    private const val MIN_COMPLEX_PARTS = 4
    private const val MAX_BOX_LIKE_RATIO = 0.75
    private const val MIN_NON_BOX_DETAILS = 2
}
