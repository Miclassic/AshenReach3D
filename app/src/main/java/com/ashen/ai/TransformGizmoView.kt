package com.ashen.ai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal data class GizmoTransform(
    val x: Float, val y: Float, val z: Float,
    val rotationX: Float, val rotationY: Float, val rotationZ: Float,
    val scale: Float
)

internal data class GizmoCamera(
    val yaw: Float, val pitch: Float, val zoom: Float,
    val x: Float, val y: Float, val z: Float
)

/**
 * Touch overlay for the Studio transform manipulator. It deliberately draws above the
 * SurfaceView; scene geometry and transforms remain owned by the native renderer/activity.
 */
internal class TransformGizmoView(
    context: Context,
    private val transform: () -> GizmoTransform?,
    private val camera: () -> GizmoCamera,
    private val onStart: () -> Unit,
    private val onChange: (GizmoTransform) -> Unit,
    private val onFinish: () -> Unit
) : View(context) {
    enum class Mode { MOVE, ROTATE, SCALE }
    var mode: Mode = Mode.MOVE
        set(value) { field = value; invalidate() }

    private data class Point(val x: Float, val y: Float)
    private data class AxisHandle(val axis: Int, val start: Point, val end: Point)
    private var activeAxis = -1
    private var downX = 0f
    private var downY = 0f
    private var previousAngle = 0f
    private var initial = GizmoTransform(0f,0f,0f,0f,0f,0f,1f)
    private var initialCamera = GizmoCamera(0f,0f,1f,0f,0f,0f)
    private var active = false

    private val axisColors = intArrayOf(0xffff625d.toInt(), 0xff67d68a.toInt(), 0xff62a8ff.toInt())
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xfff4f6f8.toInt()
        textSize = dp(11f)
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }

    private fun dp(value: Float) = value * resources.displayMetrics.density
    private fun project(wx: Float, wy: Float, wz: Float, c: GizmoCamera): Point? {
        val x = wx - c.x
        val y = wy - c.y
        val z = wz - c.z
        val cy = cos(c.yaw); val sy = sin(c.yaw)
        val cp = cos(c.pitch); val sp = sin(c.pitch)
        val rx = x * cy - z * sy
        val rz = x * sy + z * cy
        val ry = y * cp - rz * sp
        val depth = 4.2f / c.zoom - (y * sp + rz * cp)
        if (depth <= 0.12f) return null
        val aspect = width.toFloat() / max(1, height).toFloat()
        val ndcX = rx * 1.55f / (depth * aspect)
        val ndcY = -ry * 1.55f / depth
        return Point((ndcX + 1f) * width * 0.5f, (ndcY + 1f) * height * 0.5f)
    }

    private fun center(t: GizmoTransform, c: GizmoCamera) = project(t.x,t.y,t.z,c)

    private fun worldLength(t: GizmoTransform, c: GizmoCamera): Float {
        if (center(t,c) == null) return 0.8f
        val dx=t.x-c.x; val dy=t.y-c.y; val dz=t.z-c.z
        val rz=dx*sin(c.yaw)+dz*cos(c.yaw)
        val depth=4.2f/c.zoom-(dy*sin(c.pitch)+rz*cos(c.pitch))
        return (dp(82f)*depth/(1.55f*max(1,height)*0.5f)).coerceIn(0.18f,2.4f)
    }

    private fun axisPoint(t: GizmoTransform, c: GizmoCamera, axis: Int, amount: Float): Point? {
        val length = worldLength(t,c) * amount
        return when(axis) {
            0 -> project(t.x+length,t.y,t.z,c)
            1 -> project(t.x,t.y+length,t.z,c)
            else -> project(t.x,t.y,t.z+length,c)
        }
    }

    private fun handles(t: GizmoTransform, c: GizmoCamera): List<AxisHandle> {
        val origin = center(t,c) ?: return emptyList()
        return (0..2).mapNotNull { axis ->
            val end = axisPoint(t,c,axis,1f) ?: return@mapNotNull null
            AxisHandle(axis,origin,end)
        }
    }

    private fun distanceToSegment(p: Point, a: Point, b: Point): Float {
        val dx=b.x-a.x; val dy=b.y-a.y
        val length=dx*dx+dy*dy
        if(length<0.001f)return hypot(p.x-a.x,p.y-a.y)
        val u=(((p.x-a.x)*dx+(p.y-a.y)*dy)/length).coerceIn(0f,1f)
        return hypot(p.x-(a.x+u*dx),p.y-(a.y+u*dy))
    }

    private fun ringPoints(t: GizmoTransform, c: GizmoCamera, axis: Int): List<Point> {
        val radius=worldLength(t,c)*0.82f
        val points=ArrayList<Point>(49)
        for(i in 0..48) {
            val a=(i/48f)*(Math.PI*2.0).toFloat()
            val (x,y,z)=when(axis) {
                0 -> Triple(t.x,t.y+cos(a)*radius,t.z+sin(a)*radius)
                1 -> Triple(t.x+cos(a)*radius,t.y,t.z+sin(a)*radius)
                else -> Triple(t.x+cos(a)*radius,t.y+sin(a)*radius,t.z)
            }
            project(x,y,z,c)?.let { points.add(it) }
        }
        return points
    }

    private fun ringDistance(p: Point, points: List<Point>): Float {
        var best=Float.MAX_VALUE
        for(i in 0 until points.size-1) best=min(best,distanceToSegment(p,points[i],points[i+1]))
        return best
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t=transform() ?: return
        val c=camera()
        val origin=center(t,c) ?: return
        if (mode == Mode.ROTATE) {
            for(axis in 0..2) {
                val pts=ringPoints(t,c,axis)
                if(pts.size<2)continue
                val path=Path().apply { moveTo(pts[0].x,pts[0].y); for(p in pts.drop(1))lineTo(p.x,p.y) }
                linePaint.color=axisColors[axis];linePaint.strokeWidth=dp(3f)
                canvas.drawPath(path,linePaint)
            }
        } else {
            for(handle in handles(t,c)) {
                val color=axisColors[handle.axis]
                linePaint.color=color;linePaint.strokeWidth=dp(if(mode==Mode.MOVE)5f else 4f)
                canvas.drawLine(handle.start.x,handle.start.y,handle.end.x,handle.end.y,linePaint)
                if(mode==Mode.MOVE) {
                    val angle=atan2(handle.end.y-handle.start.y,handle.end.x-handle.start.x)
                    val size=dp(12f)
                    val path=Path().apply {
                        moveTo(handle.end.x,handle.end.y)
                        lineTo(handle.end.x-size*cos(angle-0.48f),handle.end.y-size*sin(angle-0.48f))
                        lineTo(handle.end.x-size*cos(angle+0.48f),handle.end.y-size*sin(angle+0.48f))
                        close()
                    }
                    fillPaint.color=color;canvas.drawPath(path,fillPaint)
                } else {
                    fillPaint.color=color
                    val r=dp(7f)
                    canvas.drawRect(handle.end.x-r,handle.end.y-r,handle.end.x+r,handle.end.y+r,fillPaint)
                }
                textPaint.color=color
                canvas.drawText(arrayOf("X","Y","Z")[handle.axis],handle.end.x,handle.end.y-dp(13f),textPaint)
            }
        }
        fillPaint.color=0xfff4f6f8.toInt()
        canvas.drawCircle(origin.x,origin.y,dp(4.5f),fillPaint)
        fillPaint.color=0xff17212b.toInt()
        canvas.drawCircle(origin.x,origin.y,dp(2f),fillPaint)
    }

    private fun hitTest(x: Float,y: Float,t: GizmoTransform,c: GizmoCamera): Int {
        val p=Point(x,y)
        val threshold=dp(20f)
        if(mode==Mode.ROTATE) {
            var bestAxis=-1;var best=threshold
            for(axis in 0..2) {
                val d=ringDistance(p,ringPoints(t,c,axis))
                if(d<best){best=d;bestAxis=axis}
            }
            return bestAxis
        }
        var bestAxis=-1;var best=threshold
        for(h in handles(t,c)) {
            val d=distanceToSegment(p,h.start,h.end)
            if(d<best){best=d;bestAxis=h.axis}
        }
        return bestAxis
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val t=transform() ?: return false
                val c=camera()
                val hit=hitTest(event.x,event.y,t,c)
                if(hit<0)return false
                active=true;activeAxis=hit;downX=event.x;downY=event.y
                initial=t;initialCamera=c
                previousAngle=atan2(event.y-(center(t,c)?.y ?: event.y),event.x-(center(t,c)?.x ?: event.x))
                onStart()
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if(!active)return false
                val t=transform() ?: return true
                val c=initialCamera
                val origin=center(initial,c) ?: return true
                when(mode) {
                    Mode.MOVE -> {
                        val h=handles(initial,c).firstOrNull{it.axis==activeAxis} ?: return true
                        val dx=h.end.x-h.start.x;val dy=h.end.y-h.start.y
                        val denom=dx*dx+dy*dy
                        if(denom>1f) {
                            val amount=((event.x-downX)*dx+(event.y-downY)*dy)/denom*worldLength(initial,c)
                            val delta=amount.coerceIn(-5f,5f)
                            val next=when(activeAxis) {
                                0 -> initial.copy(x=(initial.x+delta).coerceIn(-5f,5f))
                                1 -> initial.copy(y=(initial.y+delta).coerceIn(-5f,5f))
                                else -> initial.copy(z=(initial.z+delta).coerceIn(-5f,5f))
                            }
                            onChange(next)
                        }
                    }
                    Mode.ROTATE -> {
                        val angle=atan2(event.y-origin.y,event.x-origin.x)
                        var delta=angle-previousAngle
                        while(delta>Math.PI)delta-=(Math.PI*2).toFloat()
                        while(delta< -Math.PI)delta+=(Math.PI*2).toFloat()
                        previousAngle=angle
                        val next=when(activeAxis) {
                            0 -> t.copy(rotationX=t.rotationX+delta)
                            1 -> t.copy(rotationY=t.rotationY+delta)
                            else -> t.copy(rotationZ=t.rotationZ+delta)
                        }
                        onChange(next)
                    }
                    Mode.SCALE -> {
                        val handle=handles(initial,c).firstOrNull{it.axis==activeAxis} ?: return true
                        val axisX=handle.end.x-handle.start.x
                        val axisY=handle.end.y-handle.start.y
                        val axisLength=hypot(axisX,axisY).coerceAtLeast(1f)
                        val distance=((event.x-downX)*axisX+(event.y-downY)*axisY)/axisLength
                        val nextScale=(initial.scale*(1f+distance/dp(120f))).coerceIn(0.10f,4f)
                        onChange(initial.copy(scale=nextScale))
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> {
                if(!active)return false
                active=false;activeAxis=-1
                onFinish();invalidate()
                return true
            }
        }
        return active
    }
}
