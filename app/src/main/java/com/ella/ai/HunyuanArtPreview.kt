package com.ella.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min

/** Lightweight orthographic multi-view preview used only for semantic part recognition. */
internal object HunyuanArtPreview {
    fun render(segments: List<MeshSemanticSegmenter.Segment>): Bitmap {
        require(segments.isNotEmpty())
        val width = 1024
        val legendRows = (segments.size + 3) / 4
        val height = max(700, 575 + legendRows * 38)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(20, 25, 32))
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 25f; typeface = android.graphics.Typeface.create("sans-serif-medium", 0) }
        canvas.drawText("ELLA · P3-SAM PART LABELS", 28f, 38f, text)
        drawView(canvas, segments, RectF(24f, 58f, 500f, 535f), false, "FRONT")
        drawView(canvas, segments, RectF(524f, 58f, 1000f, 535f), true, "SIDE")
        val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 17f }
        val swatch = Paint(Paint.ANTI_ALIAS_FLAG)
        segments.sortedBy { it.id }.forEachIndexed { index, segment ->
            val column = index % 4
            val row = index / 4
            val x = 30f + column * 248f
            val y = 575f + row * 38f
            swatch.color = colorFor(segment.id)
            canvas.drawRoundRect(x, y - 15f, x + 23f, y + 8f, 4f, 4f, swatch)
            canvas.drawText("ID " + segment.id + " · " + segment.triangleCount + " tris", x + 32f, y + 4f, legendPaint)
        }
        return bitmap
    }

    private fun drawView(canvas: Canvas, segments: List<MeshSemanticSegmenter.Segment>,
                         bounds: RectF, side: Boolean, label: String) {
        val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(37, 45, 56); style = Paint.Style.FILL
        }
        canvas.drawRoundRect(bounds, 14f, 14f, frame)
        val all = segments.flatMap { it.mesh.positions.chunked(3) }
        val axisA = if (side) 2 else 0
        val axisB = 1
        val minA = all.minOf { it[axisA] }; val maxA = all.maxOf { it[axisA] }
        val minB = all.minOf { it[axisB] }; val maxB = all.maxOf { it[axisB] }
        val extentA = (maxA - minA).coerceAtLeast(0.001f)
        val extentB = (maxB - minB).coerceAtLeast(0.001f)
        val scale = min((bounds.width() - 70f) / extentA, (bounds.height() - 80f) / extentB)
        val centerX = bounds.centerX()
        val centerY = bounds.centerY() + 8f
        data class Face(val segmentId: Int, val depth: Float, val points: FloatArray)
        val faces = mutableListOf<Face>()
        segments.forEach { segment ->
            val mesh = segment.mesh
            for (triangle in 0 until mesh.triangleCount) {
                val ids = mesh.indices
                val points = FloatArray(6)
                var depth = 0f
                for (corner in 0..2) {
                    val p = ids[triangle * 3 + corner] * 3
                    val a = mesh.positions[p + axisA]
                    val b = mesh.positions[p + axisB]
                    val d = mesh.positions[p + (if (side) 0 else 2)]
                    points[corner * 2] = centerX + (a - (minA + maxA) * 0.5f) * scale
                    points[corner * 2 + 1] = centerY - (b - (minB + maxB) * 0.5f) * scale
                    depth += d / 3f
                }
                faces.add(Face(segment.id, depth, points))
            }
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 0.7f; color = Color.argb(105, 8, 12, 18)
        }
        faces.sortedBy { it.depth }.forEach { face ->
            val path = Path().apply {
                moveTo(face.points[0], face.points[1])
                lineTo(face.points[2], face.points[3])
                lineTo(face.points[4], face.points[5])
                close()
            }
            fill.color = colorFor(face.segmentId)
            canvas.drawPath(path, fill)
            canvas.drawPath(path, edge)
        }
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 16f; typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        canvas.drawText(label, bounds.left + 14f, bounds.top + 24f, title)
    }

    private fun colorFor(id: Int): Int {
        val hue = ((id.toLong() * 67L + 19L) % 360L).toFloat()
        return Color.HSVToColor(floatArrayOf(hue, 0.68f, 0.94f))
    }
}