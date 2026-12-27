package com.ella.ai

import org.json.JSONArray
import org.json.JSONObject

/**
 * Generic parametric layout solver. The model chooses the DESIGN (rows/cols/sizes/gaps/
 * materials/elevation); this code computes exact coordinates, so the LLM never does spatial
 * arithmetic (the main cause of buried or flush keycaps). Universal grid solver, not a
 * per-object template: any grid-like compound (keyboard, tiles, panes) uses it.
 */
object ParametricLayout {
    /** Expands every parametric_layout action in-place into concrete procedural_mesh parts,
     *  preserving the original action order (parts replace the layout at its position). */
    fun expand(actions: JSONArray) {
        val out = JSONArray()
        for (i in 0 until actions.length()) {
            val item = actions.optJSONObject(i)
            if (item != null && item.optString("type") == "parametric_layout") {
                val parts = expandOne(item, i)
                for (k in 0 until parts.length()) out.put(parts.optJSONObject(k))
            } else {
                out.put(item)
            }
        }
        while (actions.length() > 0) actions.remove(0)
        for (i in 0 until out.length()) actions.put(out.optJSONObject(i))
    }

    fun expandOne(item: JSONObject, indexHint: Int = 0): JSONArray {
        val assembly = item.optString("assembly_id").trim().take(64).ifBlank { "ella-layout-$indexHint" }
        val base = item.optJSONObject("base") ?: JSONObject()
        val grid = item.optJSONObject("grid") ?: JSONObject()
        val bw = base.optDouble("width", 0.44).toFloat()
        val bh = base.optDouble("height", 0.03).toFloat()
        val bd = base.optDouble("depth", 0.15).toFloat()
        val rows = grid.optInt("rows", 4).coerceIn(1, 12)
        val cols = grid.optInt("cols", 10).coerceIn(1, 12)
        val cw = grid.optDouble("cell_width", 0.018).toFloat()
        val ch = grid.optDouble("cell_height", 0.012).toFloat()
        val cd = grid.optDouble("cell_depth", 0.018).toFloat()
        val gx = grid.optDouble("gap_x", 0.006).toFloat()
        val gz = grid.optDouble("gap_z", 0.006).toFloat()
        val elev = item.optDouble("elevation", 0.002).toFloat()
        val baseMat = MaterialPalette.normalize(base.optString("material", "black").trim().lowercase())
        val cellMat = MaterialPalette.normalize(grid.optString("material", "gold").trim().lowercase())
        val cellShape = grid.optString("shape", "beveled_box")
        val cellSeg = grid.optInt("segments", 1)
        val parts = JSONArray()
        parts.put(JSONObject().put("type", "procedural_mesh")
            .put("shape", base.optString("shape", "rounded_box")).put("name", "base")
            .put("width", bw).put("height", bh).put("depth", bd)
            .put("bevel", base.optDouble("bevel", 0.004)).put("segments", base.optInt("segments", 2))
            .put("x", 0).put("y", bh / 2).put("z", 0)
            .put("material", baseMat).put("assembly_id", assembly))
        val gridW = cols * cw + (cols - 1) * gx
        val gridD = rows * cd + (rows - 1) * gz
        for (r in 0 until rows) for (c in 0 until cols) {
            parts.put(JSONObject().put("type", "procedural_mesh").put("shape", cellShape)
                .put("width", cw).put("height", ch).put("depth", cd)
                .put("bevel", 0.002).put("segments", cellSeg)
                .put("x", -gridW / 2 + cw / 2 + c * (cw + gx))
                .put("y", bh + elev + ch / 2)
                .put("z", -gridD / 2 + cd / 2 + r * (cd + gz))
                .put("material", cellMat).put("assembly_id", assembly))
        }
        val space = item.optJSONObject("spacebar")
        if (space != null) {
            val sw = space.optDouble("width", 0.10).toFloat()
            val sd = space.optDouble("depth", cd.toDouble()).toFloat()
            parts.put(JSONObject().put("type", "procedural_mesh").put("shape", cellShape)
                .put("name", "spacebar").put("width", sw).put("height", ch).put("depth", sd)
                .put("bevel", 0.002).put("segments", cellSeg)
                .put("x", 0).put("y", bh + elev + ch / 2).put("z", gridD / 2 + gz + sd / 2)
                .put("material", MaterialPalette.normalize(space.optString("material", cellMat).trim().lowercase()))
                .put("assembly_id", assembly))
        }
        return parts
    }
}
