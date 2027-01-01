package com.ella.ai

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.SeekBar
import android.view.View
import android.view.MotionEvent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * ELLA ENGINE Studio — visual language aligned with the main Ella chat.
 * Vulkan status is read from the native renderer; the viewport remains a real Android surface.
 */
class EngineStudioActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var surfaceView: SurfaceView
    private lateinit var status: TextView
    private lateinit var performance: TextView
    @Volatile private var renderThread: Thread? = null
    @Volatile private var running = false
    @Volatile private var surfaceReady = false
    private var recoveryMode = false
    private var cameraYaw = 0.55f
    private var cameraPitch = 0.35f
    private var cameraZoom = 1.0f
    @Volatile private var cameraX = 4.2f * kotlin.math.cos(0.35f) * kotlin.math.sin(0.55f)
    @Volatile private var cameraY = 4.2f * kotlin.math.sin(0.35f)
    @Volatile private var cameraZ = 4.2f * kotlin.math.cos(0.35f) * kotlin.math.cos(0.55f)
    @Volatile private var joystickX = 0f
    @Volatile private var joystickY = 0f
    @Volatile private var cameraZoomInput = 0f
    private var cameraJoystick: CameraJoystick? = null
    private var lastCameraMotionNanos = 0L
    private data class StudioObject(
        val id: Int, var name: String,
        var x: Float, var y: Float, var z: Float, var rotationX: Float, var rotationY: Float, var rotationZ: Float, var scale: Float,
        var meshType: Int = 0,
        var meshData: MeshData? = null,
        var textureWidth: Int = 0,
        var textureHeight: Int = 0,
        var textureRgba: ByteArray = ByteArray(0),
        var materialName: String = "default",
        var assemblyId: String? = null,
        var semanticPartId: String? = null,
        var semanticRole: String = "part",
        var parentPartId: String? = null,
        var editability: String = "mesh",
        var massKg: Float? = null,
        var centerOfMass: List<Float>? = null,
        var rigDataJson: String? = null,
        var rigBindingIndex: Int? = null,
        var skinningSourceJson: String? = null
    )
    private data class AnimatedPart(
        val objectId: Int,
        val source: GlbSkinningSourceData,
        val bindingIndex: Int,
        val originalMesh: MeshData
    )
    private data class AnimationPlayback(
        val assemblyId: String,
        val rig: GlbRigImporter.Rig,
        val animationIndex: Int,
        val startedAtNanos: Long,
        val clipStartSeconds: Float,
        val clipDurationSeconds: Float,
        val parts: List<AnimatedPart>,
        var lastUpdateNanos: Long = 0L
    )
    @Volatile private var animationPlayback: AnimationPlayback? = null
    private val animationPlaybackLock = Any()
    private var animationButton: TextView? = null
    // Start with an intentionally empty viewport. No platform, sun or demo cubes.
    private val sceneObjects = mutableListOf<StudioObject>()
    private var nextObjectId = 1
    private var objectPicker: LinearLayout? = null
    private var hierarchyCount: TextView? = null
    private var toolsDrawer: android.widget.ScrollView? = null
    private var toolsToggle: TextView? = null
    private var activeObjectId: Int? = 102
    private var activeAssemblyId: String? = null
    private var detailEditMode = false
    private var lastTapTime = 0L
    private var lastTapObjectId = -1
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var selectionPanel: android.widget.ScrollView? = null
    private var selectionPanelTitle: TextView? = null
    private var selectionPanelSubtitle: TextView? = null
    private var selectionScaleSlider: SeekBar? = null
    private var selectionRotationSlider: SeekBar? = null
    private var applyDetailMaterialButton: TextView? = null
    private var applyAssemblyMaterialButton: TextView? = null
    private data class MaterialSnapshot(val width: Int, val height: Int, val rgba: ByteArray, val name: String)
    private val materialPreviewBackups = mutableMapOf<Int, MaterialSnapshot>()
    private var materialPreviewKey: String? = null
    private var cameraControlMode = false
    private var transformAxis = 0 // 0=free, 1=X, 2=Y, 3=Z
    private lateinit var cameraModeButton: TextView
    private lateinit var deselectButton: TextView
    private var touchStartedOnObject = false
    private val transformSliders = mutableListOf<SeekBar>()
    private val inspectorValueViews = mutableMapOf<String, TextView>()
    private var inspectorObjectName: TextView? = null
    private var inspectorMaterialName: TextView? = null
    private val objectButtons = mutableMapOf<Int, TextView>()
    private val undoHistory = mutableListOf<String>()
    private val redoHistory = mutableListOf<String>()
    private var editStartState: String? = null
    private val historyButtons = mutableListOf<TextView>()
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var lastPinchDistance = 0f
    private var lastPinchAngle = 0f
    private var lastPinchCenterX = 0f
    private var lastPinchCenterY = 0f
    private var tapDownX = 0f
    private var tapDownY = 0f
    private var touchDragged = false
    private var multiTouchGesture = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var gizmoOverlay: TransformGizmoView? = null
    private val gizmoModeButtons = mutableListOf<TextView>()
    private val diagnosticTransformSnapshots = mutableMapOf<Int, String>()
    private val diagnosticTransformTimes = mutableMapOf<Int, Long>()
    private val diagnosticTransformScales = mutableMapOf<Int, Float>()

    private inner class CameraJoystick(context: android.content.Context) : View(context) {
        private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x553f4854 }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x99aab5c2.toInt(); style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat()
        }
        private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xccdce3eb.toInt() }
        private var axisX = 0f
        private var axisY = 0f
        init { isClickable = true }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f; val cy = height / 2f
            val radius = minOf(width, height) * 0.43f
            canvas.drawCircle(cx, cy, radius, basePaint)
            canvas.drawCircle(cx, cy, radius, ringPaint)
            canvas.drawLine(cx-radius*0.65f, cy, cx+radius*0.65f, cy, ringPaint)
            canvas.drawLine(cx, cy-radius*0.65f, cx, cy+radius*0.65f, ringPaint)
            val knobRadius = radius * 0.34f
            canvas.drawCircle(cx + axisX*radius*0.62f, cy - axisY*radius*0.62f, knobRadius, knobPaint)
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val cx=width/2f; val cy=height/2f
            val radius=minOf(width,height)*0.43f
            when(event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    var dx=(event.x-cx)/radius; var dy=-(event.y-cy)/radius
                    val length=kotlin.math.sqrt(dx*dx+dy*dy)
                    if(length>1f){dx/=length;dy/=length}
                    axisX=dx;axisY=dy
                    joystickX=dx;joystickY=dy
                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate();return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    axisX=0f;axisY=0f;joystickX=0f;joystickY=0f
                    invalidate();return true
                }
            }
            return true
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** Places the camera behind a world-space target; cameraX/Y/Z always store the eye position. */
    private fun setCameraLookAt(targetX: Float, targetY: Float, targetZ: Float, distance: Float) {
        val cp = kotlin.math.cos(cameraPitch)
        cameraX = targetX + kotlin.math.sin(cameraYaw) * cp * distance
        cameraY = targetY + kotlin.math.sin(cameraPitch) * distance
        cameraZ = targetZ + kotlin.math.cos(cameraYaw) * cp * distance
    }

    /** Dolly along the current view direction while keeping camera rotation independent of scene origin. */
    private fun setCameraZoom(nextZoom: Float) {
        val safeZoom = nextZoom.coerceIn(0.15f, 8.0f)
        val oldDistance = 4.2f / cameraZoom
        val newDistance = 4.2f / safeZoom
        val travel = oldDistance - newDistance
        val cp = kotlin.math.cos(cameraPitch)
        cameraX += -kotlin.math.sin(cameraYaw) * cp * travel
        cameraY += -kotlin.math.sin(cameraPitch) * travel
        cameraZ += -kotlin.math.cos(cameraYaw) * cp * travel
        cameraZoom = safeZoom
        try { NativeEngineBridge.nativeSetCameraPosition(cameraX, cameraY, cameraZ) } catch (_: Throwable) {}
    }

    private fun rounded(color: Int, radius: Int) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun showDiagnosticsDialog() {
        val content = TextView(this).apply {
            textSize = 11f
            setTextColor(0xffe0e0e0.toInt())
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            text = "Сохраняются последние 120 событий Studio и Java/Kotlin-сбоев.\n" +
                "При нативном SIGSEGV журнал покажет последние действия, но Android не гарантирует передачу приложению native stack trace.\n\n" +
                StudioDiagnostics.read(this@EngineStudioActivity)
        }
        val scroll = android.widget.ScrollView(this).apply {
            addView(content, android.widget.FrameLayout.LayoutParams(-1, -2))
            minimumHeight = dp(320)
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Журнал диагностики")
            .setView(scroll)
            .setNegativeButton("Очистить", null)
            .setNeutralButton("Копировать", null)
            .setPositiveButton("Закрыть", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                    "ELLA ENGINE diagnostics", StudioDiagnostics.read(this)
                ))
                android.widget.Toast.makeText(this, "Журнал скопирован", android.widget.Toast.LENGTH_SHORT).show()
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                android.app.AlertDialog.Builder(this)
                    .setTitle("Очистить журнал?")
                    .setMessage("Все сохранённые диагностические события будут удалены.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Очистить") { _, _ ->
                        StudioDiagnostics.clear(this)
                        StudioDiagnostics.record(this, "INFO", "Журнал очищен")
                        content.text = "Сохраняются последние 120 событий Studio и Java/Kotlin-сбоев.\n" +
                            "При нативном SIGSEGV журнал покажет последние действия, но Android не гарантирует передачу приложению native stack trace.\n\n" +
                            StudioDiagnostics.read(this)
                    }
                    .show()
            }
        }
        dialog.show()
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        recoveryMode = intent.getBooleanExtra("studio_recovery_mode", false)
        StudioDiagnostics.record(this, "STUDIO", "Открытие Studio" + (if (recoveryMode) " · SAFE RECOVERY" else "") + " · Android " + android.os.Build.VERSION.RELEASE +
            " · SDK " + android.os.Build.VERSION.SDK_INT + " · " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
        restoreScene(recoveryMode)
        if (recoveryMode) StudioDiagnostics.record(this, "RECOVERY", "Безопасный запуск: пользовательская геометрия и текстуры временно отключены; сохранённая сцена не перезаписывается.", commit = true)
        syncSceneToNative()
        val meshObjects = sceneObjects.filter { it.meshData != null }
        StudioDiagnostics.record(this, "SCENE", "Загружено объектов: " + sceneObjects.size +
            " · custom mesh: " + meshObjects.size +
            " · вершин: " + meshObjects.sumOf { it.meshData?.positions?.size?.div(3) ?: 0 } +
            " · треугольников: " + meshObjects.sumOf { it.meshData?.indices?.size?.div(3) ?: 0 } +
            " · выбран ID: " + (activeObjectId ?: -1))
        window.statusBarColor = Color.rgb(33, 33, 33)
        window.navigationBarColor = Color.rgb(33, 33, 33)
        window.decorView.systemUiVisibility = 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(33, 33, 33))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = if (android.os.Build.VERSION.SDK_INT >= 30)
                    insets.getInsets(android.view.WindowInsets.Type.systemBars())
                else null
                val top = bars?.top ?: insets.systemWindowInsetTop
                val bottom = bars?.bottom ?: insets.systemWindowInsetBottom
                view.setPadding(dp(14), dp(8) + top, dp(14), dp(8) + bottom)
                insets
            }
        }

        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(5), dp(2), dp(12))
        }
        val back = label("‹", 29f, 0xffe6e6e6.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff303030.toInt(), 14)
            contentDescription = "Назад"
            setOnClickListener { finish() }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(44), dp(44)))
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        brand.addView(label("Ella", 19f, 0xfff2f2f2.toInt()).apply {
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        })
        brand.addView(label("ENGINE STUDIO", 10f, 0xff999999.toInt()).apply { letterSpacing = 0.08f })
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        fun addHistoryButton(symbol: String, description: String, undo: Boolean) {
            val control = label(symbol, 20f, 0xffeeeeee.toInt()).apply {
                gravity = Gravity.CENTER
                background = rounded(0xff303030.toInt(), 12)
                contentDescription = description
                setOnClickListener { if (undo) undoEdit() else redoEdit() }
            }
            historyButtons.add(control)
            header.addView(control, LinearLayout.LayoutParams(dp(38), dp(44)).apply { marginEnd = dp(4) })
        }
        addHistoryButton("↶", "Отменить действие", true)
        addHistoryButton("↷", "Повторить действие", false)
        val save = label("✓", 19f, 0xff80cbc4.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff303030.toInt(), 14)
            contentDescription = if (recoveryMode) "Сохранение отключено в безопасном режиме" else "Сохранить сцену"
            alpha = if (recoveryMode) 0.4f else 1f
            setOnClickListener {
                if (recoveryMode) {
                    android.widget.Toast.makeText(this@EngineStudioActivity, "Безопасный режим не перезаписывает исходную сцену", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    saveScene()
                    android.widget.Toast.makeText(this@EngineStudioActivity, "Сцена сохранена", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        header.addView(save, LinearLayout.LayoutParams(dp(42), dp(44)).apply { marginEnd = dp(6) })
        val more = label("LOG", 10f, 0xffe6e6e6.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff303030.toInt(), 14)
            contentDescription = "Открыть журнал диагностики"
            setOnClickListener { showDiagnosticsDialog() }
        }
        header.addView(more, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(header)

        status = label(if (recoveryMode) "БЕЗОПАСНЫЙ РЕЖИМ · пользовательские сетки отключены · сцена защищена" else "Подключение Vulkan…", 11f, if (recoveryMode) 0xffffcc80.toInt() else 0xffaaaaaa.toInt()).apply {
            setPadding(dp(3), 0, dp(3), dp(10))
            maxLines = 2
        }
        root.addView(status)

        performance = label("FPS —  ·  CPU — ms", 10f, 0xff80cbc4.toInt()).apply {
            setPadding(dp(3), 0, dp(3), dp(8))
            contentDescription = "Показатели производительности viewport"
        }
        root.addView(performance)

        val viewportCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xff202630.toInt(), 18)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val viewportHeader = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        viewportHeader.addView(label("VIEWPORT", 11f, 0xfff2f2f2.toInt()).apply {
            letterSpacing = 0.12f
            typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, dp(28), 1f))
        viewportHeader.addView(label("VULKAN  ·  3D", 9f, 0xff999999.toInt()).apply {
            letterSpacing = 0.08f
        })
        cameraModeButton=label("◎",20f,0xffeeeeee.toInt()).apply {
            gravity=Gravity.CENTER
            contentDescription="Включить управление камерой"
            background=rounded(0xff3d454f.toInt(),10)
            setOnClickListener {
                cameraControlMode=!cameraControlMode
                cameraJoystick?.visibility=if(cameraControlMode) View.VISIBLE else View.GONE
                gizmoOverlay?.visibility=if(cameraControlMode || activeObjectId==null) View.GONE else View.VISIBLE
            refreshSelectionPanel()
                text=if(cameraControlMode) "◉" else "◎"
                contentDescription=if(cameraControlMode) "Режим камеры включён" else "Включить управление камерой"
                background=rounded(if(cameraControlMode) 0xff356b70.toInt() else 0xff3d454f.toInt(),10)
            }
        }
        deselectButton=label("×",23f,0xffeeeeee.toInt()).apply {
            gravity=Gravity.CENTER
            contentDescription="Снять выделение"
            background=rounded(0xff3d454f.toInt(),10)
            setOnClickListener { clearObjectSelection() }
        }
        viewportHeader.addView(cameraModeButton,LinearLayout.LayoutParams(dp(38),dp(34)).apply{marginStart=dp(6)})
        viewportHeader.addView(deselectButton,LinearLayout.LayoutParams(dp(38),dp(34)).apply{marginStart=dp(5)})
        viewportCard.addView(viewportHeader)

        val viewportFrame = FrameLayout(this).apply {
            background = rounded(0xff11151c.toInt(), 12)
            clipToOutline = true
        }
        surfaceView = SurfaceView(this).apply {
            // Explicitly place the native Vulkan surface above the app window.
            // This isolates SurfaceView composition from the window's dark background.
            setZOrderOnTop(false)
            holder.setFormat(PixelFormat.OPAQUE)
            holder.addCallback(this@EngineStudioActivity)
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        beginEdit()
                        activePointerId=event.getPointerId(0); lastTouchX=event.getX(0); lastTouchY=event.getY(0)
                        tapDownX=lastTouchX; tapDownY=lastTouchY; touchDragged=false; multiTouchGesture=false
                        lastPinchDistance=0f
                        val picked=if(cameraControlMode) -1 else try {
                            NativeEngineBridge.nativePickObject(
                                lastTouchX/surfaceView.width.coerceAtLeast(1)*2f-1f,
                                lastTouchY/surfaceView.height.coerceAtLeast(1)*2f-1f
                            )
                        } catch (_:Throwable) { -1 }
                        touchStartedOnObject=!cameraControlMode && picked>=0
                        if(!cameraControlMode) {
                            if(picked>=0) {
                                val keepDetail = detailEditMode && sceneObjects.firstOrNull { it.id == picked }?.assemblyId == activeAssemblyId
                                selectSceneObject(picked, detail = keepDetail)
                            } else clearObjectSelection()
                        }
                        true
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        multiTouchGesture=true
                        if(event.pointerCount>=2){
                            val dx=event.getX(1)-event.getX(0); val dy=event.getY(1)-event.getY(0)
                            lastPinchDistance=sqrt(dx*dx+dy*dy).coerceAtLeast(1f)
                            lastPinchAngle=atan2(dy,dx)
                            lastPinchCenterX=(event.getX(0)+event.getX(1))*0.5f
                            lastPinchCenterY=(event.getY(0)+event.getY(1))*0.5f
                        }
                        activePointerId=MotionEvent.INVALID_POINTER_ID; true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if(event.pointerCount>=2){
                            val dx=event.getX(1)-event.getX(0); val dy=event.getY(1)-event.getY(0)
                            val distance=sqrt(dx*dx+dy*dy).coerceAtLeast(1f)
                            if(lastPinchDistance>0f){
                                if(cameraControlMode || !touchStartedOnObject){
                                    setCameraZoom(cameraZoom*distance/lastPinchDistance)
                                    try{NativeEngineBridge.nativeSetCamera(cameraYaw,cameraPitch,cameraZoom)}catch(_:Throwable){}
                                    gizmoOverlay?.invalidate()
                                }else if(activeObjectId!=null){
                                    val angle=atan2(dy,dx)
                                    var twist=angle-lastPinchAngle
                                    while(twist>Math.PI)twist-=(2.0*Math.PI).toFloat()
                                    while(twist< -Math.PI)twist+=(2.0*Math.PI).toFloat()
                                    val cx=(event.getX(0)+event.getX(1))*0.5f
                                    val cy=(event.getY(0)+event.getY(1))*0.5f
                                    rotateAndScaleSelection(
                                        (cy-lastPinchCenterY)*0.012f,
                                        (cx-lastPinchCenterX)*0.012f,
                                        twist,
                                        distance/lastPinchDistance
                                    )
                                    lastPinchAngle=angle;lastPinchCenterX=cx;lastPinchCenterY=cy
                                    pushObjectTransform(showContactHighlight = true)
                                }
                            }
                            lastPinchDistance=distance
                            touchDragged=true
                        }else if(event.pointerCount==1){
                            val index=if(activePointerId!=MotionEvent.INVALID_POINTER_ID)event.findPointerIndex(activePointerId) else -1
                            if(index>=0){
                                val x=event.getX(index);val y=event.getY(index)
                                val dx=x-lastTouchX;val dy=y-lastTouchY
                                if(kotlin.math.hypot((x-tapDownX).toDouble(),(y-tapDownY).toDouble())>dp(8)){
                                    touchDragged=true
                                    if(cameraControlMode || !touchStartedOnObject){
                                        val sensitivity = 0.0025f / resources.displayMetrics.density.coerceAtLeast(1f)
                                        cameraYaw -= dx * sensitivity
                                        cameraPitch = (cameraPitch + dy * sensitivity).coerceIn(-1.35f, 1.35f)
                                        try{NativeEngineBridge.nativeSetCamera(cameraYaw,cameraPitch,cameraZoom)}catch(_:Throwable){}
                                        gizmoOverlay?.invalidate()
                                    }else if(touchStartedOnObject&&activeObjectId!=null){
                                        // Move in the camera-facing screen plane: horizontal and vertical
                                        // finger motion both affect world position, including world Y.
                                        val worldPerPixel=(5.4f/cameraZoom)/surfaceView.height.coerceAtLeast(1)
                                        val screenRight=dx*worldPerPixel
                                        val screenUp=-dy*worldPerPixel
                                        val cy=kotlin.math.cos(cameraYaw);val sy=kotlin.math.sin(cameraYaw)
                                        val cp=kotlin.math.cos(cameraPitch);val sp=kotlin.math.sin(cameraPitch)
                                        val moveX=screenRight*cy + screenUp*sp*sy
                                        val moveY=screenUp*cp
                                        val moveZ=-screenRight*sy + screenUp*sp*cy
                                        moveSelectionBy(moveX, moveY, moveZ)
                                        pushObjectTransform(showContactHighlight = true)
                                    }
                                }
                                lastTouchX=x;lastTouchY=y
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_POINTER_UP -> {
                        val remain=if(event.actionIndex==0)1 else 0
                        if(remain<event.pointerCount){activePointerId=event.getPointerId(remain);lastTouchX=event.getX(remain);lastTouchY=event.getY(remain)}
                        else activePointerId=MotionEvent.INVALID_POINTER_ID
                        lastPinchDistance=0f;true
                    }
                    MotionEvent.ACTION_UP -> {
                        if(!touchDragged&&!multiTouchGesture&&!cameraControlMode){
                            val nx=event.getX()/surfaceView.width.coerceAtLeast(1)*2f-1f
                            val ny=event.getY()/surfaceView.height.coerceAtLeast(1)*2f-1f
                            val id=try{NativeEngineBridge.nativePickObject(nx,ny)}catch(_:Throwable){-1}
                            val now=event.eventTime
                            val isDoubleTap = id>=0 && id==lastTapObjectId && now-lastTapTime in 1..350 &&
                                kotlin.math.hypot((event.getX()-lastTapX).toDouble(),(event.getY()-lastTapY).toDouble())<=dp(36)
                            if(isDoubleTap && sceneObjects.firstOrNull { it.id==id }?.assemblyId!=null){
                                val enterDetail = !(detailEditMode && activeAssemblyId == sceneObjects.first { it.id == id }.assemblyId)
                                selectSceneObject(id, detail=enterDetail)
                                val modeLabel = if (enterDetail) "Режим деталей · " + selectedSceneObject().name else "Выбран целый объект · " + assemblyDisplayName(activeAssemblyId)
                                android.widget.Toast.makeText(this@EngineStudioActivity, modeLabel, android.widget.Toast.LENGTH_SHORT).show()
                                lastTapTime=0L;lastTapObjectId=-1
                            } else {
                                if(id>=0 && detailEditMode && sceneObjects.firstOrNull { it.id==id }?.assemblyId==activeAssemblyId) selectSceneObject(id, detail=true)
                                lastTapTime=now;lastTapObjectId=id;lastTapX=event.getX();lastTapY=event.getY()
                            }
                        }
                        try { NativeEngineBridge.nativeSetContactObject(-1) } catch (_: Throwable) {}
                        endEdit()
                        activePointerId=MotionEvent.INVALID_POINTER_ID;lastPinchDistance=0f;touchDragged=false;multiTouchGesture=false;touchStartedOnObject=false;true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        try { NativeEngineBridge.nativeSetContactObject(-1) } catch (_: Throwable) {}
                        endEdit();activePointerId=MotionEvent.INVALID_POINTER_ID;lastPinchDistance=0f;touchDragged=false;multiTouchGesture=false;touchStartedOnObject=false;true
                    }
                    else -> true
                }
            }
        }
        viewportFrame.addView(surfaceView, FrameLayout.LayoutParams(-1, -1))
        val gizmoView = TransformGizmoView(
            this,
            transform = {
                sceneObjects.firstOrNull { it.id == activeObjectId }?.let {
                    GizmoTransform(it.x,it.y,it.z,it.rotationX,it.rotationY,it.rotationZ,it.scale)
                }
            },
            camera = { GizmoCamera(cameraYaw,cameraPitch,cameraZoom,cameraX,cameraY,cameraZ) },
            onStart = { beginEdit() },
            onChange = { value ->
                val selected = sceneObjects.firstOrNull { it.id == activeObjectId }
                if (selected != null) {
                    selected.x=value.x; selected.y=value.y; selected.z=value.z
                    selected.rotationX=value.rotationX; selected.rotationY=value.rotationY
                    selected.rotationZ=value.rotationZ; selected.scale=value.scale
                    pushObjectTransform(showContactHighlight = true)
                }
            },
            onFinish = { endEdit() }
        ).apply { visibility = if (activeObjectId != null) View.VISIBLE else View.GONE }
        gizmoOverlay = gizmoView
        viewportFrame.addView(gizmoView, FrameLayout.LayoutParams(-1,-1))
        cameraJoystick = CameraJoystick(this).apply {
            visibility = View.GONE
            contentDescription = "Джойстик камеры: влево, вправо, вперёд и назад; плюс и минус — зум"
            background = rounded(0x22101820, 50)
        }
        viewportFrame.addView(cameraJoystick, FrameLayout.LayoutParams(dp(104), dp(104), Gravity.BOTTOM or Gravity.START).apply {
            marginStart = dp(12); bottomMargin = dp(12)
        })
        val liftControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        fun liftButton(symbol: String, value: Float) = TextView(this).apply {
            text=symbol; textSize=19f; gravity=Gravity.CENTER
            contentDescription=if(symbol=="＋") "Приблизить камеру" else "Отдалить камеру"
            setTextColor(0xfff0f0f0.toInt()); background=rounded(0x99505a66.toInt(),12)
            setOnTouchListener { _, e ->
                cameraZoomInput = when(e.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> value
                    else -> 0f
                }
                true
            }
        }
        val liftUp=liftButton("＋",1f)
        val liftDown=liftButton("－",-1f)
        liftControls.addView(liftUp,LinearLayout.LayoutParams(dp(42),dp(42)).apply{bottomMargin=dp(6)})
        liftControls.addView(liftDown,LinearLayout.LayoutParams(dp(42),dp(42)))
        viewportFrame.addView(liftControls,FrameLayout.LayoutParams(dp(48),dp(100),Gravity.BOTTOM or Gravity.END).apply{
            marginEnd=dp(12);bottomMargin=dp(14)
        })
        // Keep the exact visual target visible while the user inspects and edits the generated model.
        val referenceEncoded = getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE)
            .getString("visual_review_reference", null)
        val referenceBitmap = try {
            referenceEncoded?.let { encoded ->
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                if (bytes.size in 1..(4 * 1024 * 1024)) BitmapFactory.decodeByteArray(bytes, 0, bytes.size) else null
            }
        } catch (_: Throwable) { null }
        if (referenceBitmap != null) {
            val referencePanel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = rounded(0xee202630.toInt(), 12)
                setPadding(dp(5), dp(5), dp(5), dp(5))
                elevation = dp(8).toFloat()
                isClickable = true
            }
            val referenceCaption = label("РЕФЕРЕНС · УВЕЛИЧИТЬ", 9f, 0xffe6e6e6.toInt()).apply {
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(4))
            }
            val referenceImage = android.widget.ImageView(this).apply {
                setImageBitmap(referenceBitmap)
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                contentDescription = "Визуальный референс, по которому строится модель"
                background = rounded(0xff11151c.toInt(), 8)
            }
            referencePanel.addView(referenceCaption, LinearLayout.LayoutParams(-1, dp(22)))
            referencePanel.addView(referenceImage, LinearLayout.LayoutParams(-1, 0, 1f))
            var expandedReference = false
            referencePanel.setOnClickListener {
                expandedReference = !expandedReference
                referenceCaption.text = if (expandedReference) "РЕФЕРЕНС · УМЕНЬШИТЬ" else "РЕФЕРЕНС · УВЕЛИЧИТЬ"
                referencePanel.layoutParams = (referencePanel.layoutParams as FrameLayout.LayoutParams).apply {
                    width = dp(if (expandedReference) 260 else 140)
                    height = dp(if (expandedReference) 286 else 170)
                }
            }
            viewportFrame.addView(referencePanel, FrameLayout.LayoutParams(dp(140), dp(170), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8); marginEnd = dp(8)
            })
            StudioDiagnostics.record(this, "REFERENCE", "Визуальный референс загружен и показан поверх viewport.")
        }
        buildSelectionPanel(viewportFrame)
        cameraModeButton.setOnClickListener {
            cameraControlMode=!cameraControlMode
            cameraJoystick?.visibility=if(cameraControlMode) View.VISIBLE else View.GONE
            liftControls.visibility=if(cameraControlMode) View.VISIBLE else View.GONE
            cameraModeButton.text=if(cameraControlMode) "◉" else "◎"
            cameraModeButton.contentDescription=if(cameraControlMode) "Режим свободной камеры включён" else "Включить свободную камеру"
            cameraModeButton.background=rounded(if(cameraControlMode) 0xff356b70.toInt() else 0xff3d454f.toInt(),10)
            gizmoOverlay?.visibility=if(cameraControlMode || activeObjectId==null) View.GONE else View.VISIBLE
        }

        viewportCard.addView(viewportFrame, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(6)
        })
        root.addView(viewportCard, LinearLayout.LayoutParams(-1, 0, 1f))

        val toolsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xff303030.toInt(), 18)
            setPadding(dp(13), dp(12), dp(13), dp(12))
        }
        toolsPanel.addView(label("Перетаскивай объект по экрану · двумя пальцами — вращение и масштаб", 10f, 0xffaaaaaa.toInt()).apply {
            setPadding(0, 0, 0, dp(3))
        })
        toolsPanel.addView(label("ОБЪЕКТ · ТРАНСФОРМАЦИЯ", 10f, 0xff80cbc4.toInt()).apply {
            letterSpacing = 0.08f
            setPadding(0, dp(9), 0, dp(2))
        })

        val hierarchyHeader = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(4))
        }
        hierarchyHeader.addView(label("ИЕРАРХИЯ СЦЕНЫ", 10f, 0xff80cbc4.toInt()).apply {
            letterSpacing = 0.08f
        }, LinearLayout.LayoutParams(0, dp(24), 1f))
        hierarchyCount = label("", 10f, 0xffaaaaaa.toInt()).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        hierarchyHeader.addView(hierarchyCount)
        toolsPanel.addView(hierarchyHeader)

        val objectPicker = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(3), 0, dp(3))
        }
        this.objectPicker = objectPicker
        val hierarchyScroll = android.widget.ScrollView(this).apply {
            isFillViewport = false
            isNestedScrollingEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        hierarchyScroll.addView(objectPicker, FrameLayout.LayoutParams(-1, -2))
        toolsPanel.addView(hierarchyScroll, LinearLayout.LayoutParams(-1, dp(176)))

        val inspectorHeader = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(4))
        }
        inspectorHeader.addView(label("INSPECTOR · СВОЙСТВА", 10f, 0xff80cbc4.toInt()).apply {
            letterSpacing = 0.08f
        }, LinearLayout.LayoutParams(0, dp(24), 1f))
        inspectorObjectName = label("Объект не выбран", 10f, 0xffaaaaaa.toInt()).apply {
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        inspectorHeader.addView(inspectorObjectName)
        toolsPanel.addView(inspectorHeader)

        fun addInspectorGroup(title: String, keys: List<Pair<String, String>>) {
            toolsPanel.addView(label(title, 9f, 0xffaaaaaa.toInt()).apply {
                setPadding(0, dp(3), 0, dp(2))
                letterSpacing = 0.06f
            })
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            keys.forEach { (key, caption) ->
                val field = label("$caption  —", 10f, 0xffeeeeee.toInt()).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    background = rounded(0xff252a31.toInt(), 8)
                    setPadding(dp(4), dp(9), dp(4), dp(9))
                    contentDescription = "Изменить $caption"
                    setOnClickListener { editInspectorProperty(key) }
                }
                inspectorValueViews[key] = field
                row.addView(field, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    marginEnd = dp(5)
                })
            }
            toolsPanel.addView(row)
        }
        addInspectorGroup("ПОЗИЦИЯ", listOf("x" to "X", "y" to "Y", "z" to "Z"))
        addInspectorGroup("ВРАЩЕНИЕ · ГРАДУСЫ", listOf("rotationX" to "X", "rotationY" to "Y", "rotationZ" to "Z"))
        addInspectorGroup("МАСШТАБ", listOf("scale" to "Единый"))

        toolsPanel.addView(label("МАТЕРИАЛ · ПОВЕРХНОСТЬ", 10f, 0xff80cbc4.toInt()).apply {
            letterSpacing = 0.08f
            setPadding(0, dp(10), 0, dp(3))
        })
        inspectorMaterialName = label("Стандартный", 10f, 0xffcccccc.toInt()).apply {
            setPadding(dp(2), dp(3), dp(2), dp(5))
        }
        toolsPanel.addView(inspectorMaterialName)
        val materialButton = label("Выбрать материал", 12f, 0xffeeeeee.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff356b70.toInt(), 10)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener {
                val selected = sceneObjects.firstOrNull { it.id == activeObjectId }
                if (selected == null) {
                    android.widget.Toast.makeText(this@EngineStudioActivity, "Сначала выбери объект", android.widget.Toast.LENGTH_SHORT).show()
                } else if (selected.meshData != null && selected.meshData?.uvs.isNullOrEmpty()) {
                    android.widget.Toast.makeText(this@EngineStudioActivity, "Для материала этой сетке нужна UV-развёртка", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    val keys = arrayOf("wood", "wall", "fabric", "metal", "brass", "ivory", "green", "red", "blue", "white", "black", "yellow", "purple", "orange", "pink", "brown", "gray", "silver", "gold", "teal", "cream", "glow")
                    val labels = arrayOf("Дерево", "Штукатурка", "Ткань", "Металл", "Латунь", "Слоновая кость", "Зелёный", "Красный", "Синий", "Белый", "Чёрный", "Жёлтый", "Фиолетовый", "Оранжевый", "Розовый", "Коричневый", "Серый", "Серебро", "Золото", "Бирюзовый", "Кремовый", "Светящийся")
                    android.app.AlertDialog.Builder(this@EngineStudioActivity)
                        .setTitle("Материал · ${selected.name}")
                        .setItems(labels) { _, which -> applySelectedMaterial(keys[which]) }
                        .setNegativeButton("Отмена", null)
                        .show()
                }
            }
        }
        toolsPanel.addView(materialButton, LinearLayout.LayoutParams(-1, dp(36)).apply { topMargin = dp(3) })

        refreshObjectPicker()
        refreshInspector()
        val gizmoModeRow = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(2)) }
        listOf("Перемещение", "Вращение", "Масштаб").forEachIndexed { index, title ->
            val mode = TransformGizmoView.Mode.values()[index]
            val control = label(title, 10f, 0xffeeeeee.toInt()).apply {
                gravity = Gravity.CENTER
                background = rounded(if (index == 0) 0xff356b70.toInt() else 0xff414141.toInt(), 8)
                setOnClickListener {
                    gizmoOverlay?.mode = mode
                    gizmoModeButtons.forEachIndexed { buttonIndex, button ->
                        button.background = rounded(if (buttonIndex == index) 0xff356b70.toInt() else 0xff414141.toInt(), 8)
                    }
                }
            }
            gizmoModeButtons.add(control)
            gizmoModeRow.addView(control, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(5) })
        }
        toolsPanel.addView(gizmoModeRow)
        val axisRow = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(2)) }
        listOf("Свободно", "X", "Y", "Z").forEachIndexed { index, axis ->
            val control = label(axis, 11f, 0xffeeeeee.toInt()).apply {
                gravity = Gravity.CENTER
                background = rounded(if (transformAxis == index) 0xff356b70.toInt() else 0xff414141.toInt(), 8)
                setOnClickListener {
                    transformAxis = index
                    for (i in 0 until axisRow.childCount) axisRow.getChildAt(i).background =
                        rounded(if (i == index) 0xff356b70.toInt() else 0xff414141.toInt(), 8)
                }
            }
            axisRow.addView(control, LinearLayout.LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(5) })
        }
        toolsPanel.addView(axisRow)
        val addPrimitiveButton = label("+ Добавить примитив", 12f, 0xffeeeeee.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff356b70.toInt(), 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener {
                android.app.AlertDialog.Builder(this@EngineStudioActivity)
                    .setTitle("Создать примитив")
                    .setItems(arrayOf("Куб", "Сфера", "Цилиндр", "Плоскость")) { _, which -> addPrimitive(which) }
                    .setNegativeButton("Отмена", null)
                    .show()
            }
        }
        toolsPanel.addView(addPrimitiveButton, LinearLayout.LayoutParams(-1, dp(34)).apply { topMargin = dp(4) })

        val importModelButton = label("⬇ Импортировать 3D-модель · GLB / ELLA3D", 12f, 0xffeeeeee.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff356b70.toInt(), 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            contentDescription = "Импортировать GLB 3D-модель в сцену"
            setOnClickListener {
                if (recoveryMode) {
                    android.widget.Toast.makeText(this@EngineStudioActivity, "Импорт отключён в безопасном режиме", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        // File providers disagree about the registered MIME type for .glb.
                        // Let the parser validate the selected file instead of hiding valid GLBs.
                        type = "*/*"
                    }
                    startActivityForResult(pick, 7402)
                }
            }
        }
        toolsPanel.addView(importModelButton, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(6) })

        val animationControl = label("▶ Воспроизвести анимацию", 12f, 0xffeeeeee.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff356b70.toInt(), 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            contentDescription = "Выбрать и воспроизвести скелетную анимацию выбранной модели"
            setOnClickListener {
                if (animationPlayback != null) stopAnimationPlayback()
                else showAnimationClipPicker()
            }
        }
        animationButton = animationControl
        toolsPanel.addView(animationControl, LinearLayout.LayoutParams(-1, dp(36)).apply { topMargin = dp(5) })

        val textureButton = label("▧ Назначить изображение-текстуру", 12f, 0xffeeeeee.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff356b70.toInt(), 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener {
                if (activeObjectId == null) {
                    android.widget.Toast.makeText(this@EngineStudioActivity, "Сначала выбери объект", android.widget.Toast.LENGTH_SHORT).show()
                } else if (selectedSceneObject().meshData?.uvs.isNullOrEmpty()) {
                    android.widget.Toast.makeText(this@EngineStudioActivity, "Для изображения нужна произвольная сетка с UV-развёрткой", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }
                    startActivityForResult(pick, 7401)
                }
            }
        }
        toolsPanel.addView(textureButton, LinearLayout.LayoutParams(-1, dp(36)).apply { topMargin = dp(4) })

        val deleteObjectButton = label("− Удалить выбранный", 12f, 0xffffb4a9.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff493331.toInt(), 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener { confirmDeleteSelectedObject() }
        }
        toolsPanel.addView(deleteObjectButton, LinearLayout.LayoutParams(-1, dp(34)).apply { topMargin = dp(4) })

        val renameObjectButton = label("✎ Переименовать выбранный", 12f, 0xffeeeeee.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff414141.toInt(), 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener { renameSelectedObject() }
        }
        toolsPanel.addView(renameObjectButton, LinearLayout.LayoutParams(-1, dp(34)).apply { topMargin = dp(4) })

        val resetAllButton = label("↺ Сбросить всё", 12f, 0xffffd0a0.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff55402f.toInt(), 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            contentDescription = "Очистить сцену и сбросить положение камеры"
            setOnClickListener { confirmResetEverything() }
        }
        toolsPanel.addView(resetAllButton, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(8) })

        fun addTransformSlider(
            title: String, maxValue: Int, initialValue: Int,
            display: (Int) -> String, changed: (Int) -> Unit
        ) {
            val row = LinearLayout(this@EngineStudioActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(label(title, 11f, 0xffcccccc.toInt()), LinearLayout.LayoutParams(0, dp(22), 1f))
            val current = label(display(initialValue), 10f, 0xff80cbc4.toInt()).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(current)
            toolsPanel.addView(row)
            val slider = SeekBar(this@EngineStudioActivity).apply {
                max = maxValue
                progress = initialValue
                minimumHeight = dp(38)
                setPadding(dp(2), dp(3), dp(2), dp(3))
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        current.text = display(progress)
                        // Programmatic progress synchronization must not re-enter transform updates.
                        if (fromUser) changed(progress)
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) { beginEdit() }
                    override fun onStopTrackingTouch(seekBar: SeekBar?) { endEdit() }
                })
            }
            transformSliders.add(slider)
            toolsPanel.addView(slider, LinearLayout.LayoutParams(-1, dp(42)))
        }

        addTransformSlider("Положение X", 1000, 500, { value ->
            "%+.2f".format(java.util.Locale.US, (value - 500) / 100f)
        }) { value ->
            moveSelectionAxis(0, (value - 500) / 100f); pushObjectTransform()
        }
        addTransformSlider("Положение Y", 1000, 500, { value ->
            "%+.2f".format(java.util.Locale.US, (value - 500) / 100f)
        }) { value ->
            moveSelectionAxis(1, (value - 500) / 100f); pushObjectTransform()
        }
        addTransformSlider("Вращение Y", 360, 0, { value -> "$value°" }) { value ->
            rotateSelectionTo(1, Math.toRadians(value.toDouble()).toFloat()); pushObjectTransform()
        }
        addTransformSlider("Масштаб", 390, 40, { value ->
            "%.2f×".format(java.util.Locale.US, (value + 10) / 100f)
        }) { value ->
            scaleSelectionTo((value + 10).coerceIn(10, 400) / 100f); pushObjectTransform()
        }
        activeObjectId?.let { selectSceneObject(it) }

        // Keep the viewport dominant: editing controls live in a collapsible,
        // height-limited drawer instead of permanently shrinking the scene.
        val drawer = android.widget.ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            visibility = View.GONE
            addView(toolsPanel, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        toolsDrawer = drawer
        val toggle = label("⌃", 18f, 0xffeeeeee.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff303030.toInt(), 12)
            contentDescription = "Открыть инструменты"
        }
        val toolsBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(0xff303030.toInt(), 14)
            setPadding(dp(13), dp(3), dp(8), dp(3))
            addView(label("ИНСТРУМЕНТЫ СЦЕНЫ", 11f, 0xffcccccc.toInt()).apply {
                letterSpacing = 0.08f
            }, LinearLayout.LayoutParams(0, dp(40), 1f))
            addView(toggle, LinearLayout.LayoutParams(dp(42), dp(38)))
            setOnClickListener {
                val opening = drawer.visibility != View.VISIBLE
                drawer.visibility = if (opening) View.VISIBLE else View.GONE
                toggle.text = if (opening) "⌄" else "⌃"
                toggle.contentDescription = if (opening) "Свернуть инструменты" else "Открыть инструменты"
            }
        }
        root.addView(toolsBar, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        toolsToggle = toggle
        root.addView(drawer, LinearLayout.LayoutParams(-1,
            minOf(dp(250), (resources.displayMetrics.heightPixels * 0.32f).toInt())
        ).apply { topMargin = dp(6) })
        updateHistoryControls()

        root.addView(label("ELLA может ошибаться. Проверяй важные действия.", 10f, 0xff858585.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(2))
        })
        setContentView(root)
        intent?.getStringExtra("ella_scene_actions")?.let { applyAgentActions(it) }
        consumeHunyuanImport(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("ella_scene_actions")?.let { applyAgentActions(it) }
        consumeHunyuanImport(intent)
    }

    private fun parseMeshData(item: JSONObject): MeshData? {
        val raw = item.optJSONObject("meshData") ?: return null
        val positionsJson = raw.optJSONArray("positions") ?: return null
        val indicesJson = raw.optJSONArray("indices") ?: return null
        if (positionsJson.length() > 65536 * 3 || indicesJson.length() > 32768) return null
        val positions = (0 until positionsJson.length()).map { positionsJson.optDouble(it, Double.NaN).toFloat() }
        val indices = (0 until indicesJson.length()).map { indicesJson.optInt(it, -1) }
        val normalsJson = raw.optJSONArray("normals")
        val normals = if (normalsJson == null) emptyList() else
            (0 until normalsJson.length()).map { normalsJson.optDouble(it, Double.NaN).toFloat() }
        val uvsJson = raw.optJSONArray("uvs")
        val uvs = if (uvsJson == null) emptyList() else
            (0 until uvsJson.length()).map { uvsJson.optDouble(it, Double.NaN).toFloat() }
        val mesh = MeshData(            id = raw.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
            name = raw.optString("name", "Custom mesh"),
            positions = positions,
            indices = indices,
            normals = normals,
            uvs = uvs
        )
        return mesh.takeIf { it.validate().isEmpty() }
    }

    private fun uploadTexture(obj: StudioObject): Boolean {
        if (obj.textureRgba.isEmpty()) return true
        return try { NativeEngineBridge.nativeSetObjectTexture(obj.id, obj.textureWidth, obj.textureHeight, obj.textureRgba) }
        catch (_: Throwable) { false }
    }

    private fun consumeHunyuanImport(sourceIntent: Intent?) {
        val path = sourceIntent?.getStringExtra("ella_import_glb_path") ?: return
        val facePath = sourceIntent.getStringExtra("ella_import_face_ids_path")
        val planRaw = sourceIntent.getStringExtra("ella_import_part_plan_json")
        sourceIntent.removeExtra("ella_import_glb_path")
        sourceIntent.removeExtra("ella_import_face_ids_path")
        sourceIntent.removeExtra("ella_import_part_plan_json")
        if (recoveryMode) {
            android.widget.Toast.makeText(this, "Автоимпорт отключён в безопасном режиме. GLB сохранён в кэше приложения.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val file = try { java.io.File(path).canonicalFile } catch (_: Exception) { return }
        val cacheRoot = try { cacheDir.canonicalPath + java.io.File.separator } catch (_: Exception) { return }
        if (!file.path.startsWith(cacheRoot) || !file.isFile) {
            StudioDiagnostics.record(this, "GLB AUTO IMPORT REJECTED", "Путь отсутствует в приватном кэше приложения.", commit = true)
            android.widget.Toast.makeText(this, "Не удалось найти полученный GLB в кэше приложения.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val faceFile = facePath?.let { runCatching { java.io.File(it).canonicalFile }.getOrNull() }
        if (facePath != null && (faceFile == null || !faceFile.path.startsWith(cacheRoot) || !faceFile.isFile)) {
            StudioDiagnostics.record(this, "P3-SAM IMPORT REJECTED", "Файл face labels отсутствует в приватном кэше.", commit = true)
            android.widget.Toast.makeText(this, "Не удалось найти карту сегментов P3-SAM.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        window.decorView.post {
            try {
                val faceIds = faceFile?.let { readHunyuanFaceIds(it) }
                val artPlan = planRaw?.let { JSONObject(it) }
                StudioDiagnostics.record(this, "GLB AUTO IMPORT", "Передаю геометрию, face labels P3-SAM и художественный план в существующую сцену.", commit = true)
                importGlbModel(android.net.Uri.fromFile(file), faceIds, artPlan)
            } catch (error: Throwable) {
                StudioDiagnostics.record(this, "HUNYUAN IMPORT ERROR", error.javaClass.simpleName + ": " + (error.message ?: "ошибка"), commit = true)
                android.widget.Toast.makeText(this, "Импорт Hunyuan3D не завершён: " + (error.message ?: error.javaClass.simpleName), android.widget.Toast.LENGTH_LONG).show()
            } finally {
                file.delete()
                faceFile?.delete()
            }
        }
    }

    private fun readHunyuanFaceIds(file: java.io.File): IntArray {
        val bytes = file.readBytes()
        require(bytes.isNotEmpty() && bytes.size <= 16 * 1024 * 1024 && bytes.size % 4 == 0) {
            "Файл face labels имеет некорректный размер."
        }
        val buffer = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        return IntArray(bytes.size / 4) { buffer.int }
    }

    private fun importGlbModel(
        uri: android.net.Uri,
        p3FaceIds: IntArray? = null,
        artPlan: JSONObject? = null
    ) {
        if (recoveryMode) return
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(chunk)
                    if (count < 0) break
                    total += count
                    require(total <= 96 * 1024 * 1024) { "Размер файла модели превышает 96 МБ" }
                    output.write(chunk, 0, count)
                }
                output.toByteArray()
            } ?: throw IllegalStateException("Не удалось открыть выбранный файл")
            val isElla3d = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte()
            val project = if (isElla3d) Ella3dProject.read(bytes) else null
            val glbBytes = project?.sceneGlb ?: bytes
            var sourceParts = GlbImporter.read(glbBytes, preserveSourceMesh = p3FaceIds == null)
            val semanticSegments = p3FaceIds?.let { MeshSemanticSegmenter.split(sourceParts, it) }
            data class ImportablePart(
                val part: GlbImporter.Part,
                val semanticId: Int? = null,
                val sourceName: String = part.mesh.name,
                val chunkIndex: Int = 0,
                val chunkCount: Int = 1
            )
            var baseImportParts = if (semanticSegments != null) {
                require(artPlan != null) { "Для сегментированной модели отсутствует художественный план." }
                val template = sourceParts.first()
                semanticSegments.map { segment ->
                    val part = template.copy(
                        mesh = segment.mesh,
                        material = template.material.copy(name = "P3-SAM " + segment.id),
                        nodeIndex = -1, meshIndex = -1, primitiveIndex = -1,
                        sourceMesh = segment.mesh
                    )
                    ImportablePart(part, segment.id, part.mesh.name)
                }
            } else sourceParts.map { ImportablePart(it) }
            val importedRig = if (p3FaceIds == null) GlbRigImporter.read(glbBytes) else GlbRigImporter.Rig(emptyList(), emptyList(), emptyList())
            val rigDataJson = if (p3FaceIds == null) GlbRigImporter.toJsonString(importedRig) else ""
            val artStyles = artPlan?.optJSONArray("parts")
            if (semanticSegments != null) {
                require(artStyles != null && artStyles.length() == semanticSegments.size) {
                    "Художественный план не описывает каждую P3-SAM деталь."
                }
            }
            if (project != null) {
                val importedNodeNames = baseImportParts.map { it.part.mesh.name }
                val matches = project.parts.map { metadata ->
                    importedNodeNames.count { it == metadata.glbNodeName || it.startsWith(metadata.glbNodeName + " ·") }
                }
                require(matches.all { it == 1 } && importedNodeNames.size == project.parts.size) {
                    "manifest.json должен однозначно описывать каждый импортируемый GLB-узел и примитив"
                }
            }
            val importParts = baseImportParts.flatMap { imported ->
                val part = imported.part
                val chunks = MeshChunker.split(part.mesh)
                val hasSkinBinding = importedRig.meshSkinBindings.any { binding ->
                    binding.nodeIndex == part.nodeIndex && binding.meshIndex == part.meshIndex &&
                        binding.primitiveIndex == part.primitiveIndex
                }
                require(chunks.size == 1 || !hasSkinBinding) {
                    "Слишком большая skinned-деталь " + part.mesh.name +
                        ": её нельзя разбить без переноса skin-влияний."
                }
                chunks.mapIndexed { chunkIndex, chunk ->
                    val chunkedPart = if (chunks.size == 1) part else part.copy(
                        mesh = chunk, sourceMesh = chunk,
                        nodeIndex = -1, meshIndex = -1, primitiveIndex = -1
                    )
                    imported.copy(
                        part = chunkedPart,
                        chunkIndex = chunkIndex,
                        chunkCount = chunks.size
                    )
                }
            }
            require(importParts.size <= 256 - sceneObjects.size) {
                "После безопасного разбиения потребуется " + importParts.size +
                    " объектов; в сцене доступно " + (256 - sceneObjects.size) + " из лимита 256."
            }
            // Drop the unsplit source lists before uploading chunks to JNI to reduce peak Android heap use.
            baseImportParts = emptyList()
            sourceParts = emptyList()
            val assemblyId = "glb-import-${System.currentTimeMillis()}"
            val created = mutableListOf<StudioObject>()
            beginEdit()
            try {
                importParts.forEachIndexed { index, imported ->
                    val part = imported.part
                    val id = maxOf(nextObjectId, 100).also { nextObjectId = it + 1 }
                    val material = part.material
                    val metadata = project?.parts?.firstOrNull { item ->
                        imported.sourceName == item.glbNodeName || imported.sourceName.startsWith(item.glbNodeName + " ·")
                    }
                    val artStyle = imported.semanticId?.let { segmentId ->
                        (0 until (artStyles?.length() ?: 0)).mapNotNull { artStyles?.optJSONObject(it) }
                            .firstOrNull { it.optInt("segment_id", Int.MIN_VALUE) == segmentId }
                    }
                    val rgba = byteArrayOf(
                        (material.baseColorR * 255f).toInt().toByte(),
                        (material.baseColorG * 255f).toInt().toByte(),
                        (material.baseColorB * 255f).toInt().toByte(),
                        (material.baseColorA * 255f).toInt().toByte()
                    )
                    val hasUvs = part.mesh.uvs.isNotEmpty()
                    val obj = StudioObject(
                        id = id,
                        name = (artStyle?.optString("name")?.takeIf { it.isNotBlank() } ?: metadata?.name ?: imported.sourceName.ifBlank { "GLB · деталь ${index + 1}" }).let { baseName ->
                            if (imported.chunkCount > 1) (baseName + " · фрагмент " + (imported.chunkIndex + 1) + "/" + imported.chunkCount).take(80)
                            else baseName.take(80)
                        },
                        x = 0f, y = 0f, z = 0f,
                        rotationX = 0f, rotationY = 0f, rotationZ = 0f,
                        scale = 1f,
                        meshType = 0,
                        meshData = part.mesh,
                        textureWidth = if (hasUvs) 1 else 0,
                        textureHeight = if (hasUvs) 1 else 0,
                        textureRgba = if (hasUvs) rgba else ByteArray(0),
                        materialName = artStyle?.optString("material")?.takeIf { it.isNotBlank() } ?: material.name.take(32),
                        assemblyId = assemblyId,
                        semanticPartId = artStyle?.optInt("segment_id")?.toString() ?: metadata?.id,
                        semanticRole = artStyle?.optString("role")?.takeIf { it.isNotBlank() } ?: metadata?.role ?: "part",
                        parentPartId = metadata?.parentId,
                        editability = metadata?.editability ?: "mesh",
                        massKg = metadata?.massKg,
                        centerOfMass = metadata?.centerOfMass,
                        // The imported rig belongs to the whole assembly; store it once
                        // instead of duplicating potentially large animation curves per mesh.
                        rigDataJson = rigDataJson.takeIf { index == 0 && p3FaceIds == null },
                        rigBindingIndex = importedRig.meshSkinBindings.indexOfFirst { binding ->
                            binding.nodeIndex == part.nodeIndex && binding.meshIndex == part.meshIndex &&
                                binding.primitiveIndex == part.primitiveIndex
                        }.takeIf { it >= 0 },
                        skinningSourceJson = importedRig.meshSkinBindings.firstOrNull { binding ->
                            binding.nodeIndex == part.nodeIndex && binding.meshIndex == part.meshIndex &&
                                binding.primitiveIndex == part.primitiveIndex
                        }?.let { binding ->
                            require(binding.influences.size == part.sourceMesh.vertexCount) {
                                "Количество skin-влияний не совпадает с вершинами детали ${part.mesh.name}"
                            }
                            GlbSkinningSourceData(part.sourceMesh, part.sourceNodeWorldMatrix,
                                part.modelNormalizationMatrix).toJsonString()
                        }
                    )
                    if (artStyle != null) {
                        val selectedMaterial = artStyle.optString("material", "metal")
                        require(selectedMaterial in agentMaterialNames) { "Неизвестный материал художественного плана: " + selectedMaterial }
                        applyProceduralMaterial(obj, selectedMaterial)
                        applyPainterlyTint(obj, artStyle.optString("color", "#777777"), artStyle.optDouble("wear", 0.35).toFloat())
                    }
                    val added = NativeEngineBridge.nativeAddObject(id, 0f, 0f, 0f, 1f, 0)
                    require(added) { "Vulkan не смог создать деталь ${obj.name}" }
                    sceneObjects.add(obj)
                    created.add(obj)
                    require(uploadMesh(obj)) { "Не удалось передать геометрию детали ${obj.name}" }
                    if (obj.textureRgba.isNotEmpty()) require(uploadTexture(obj)) {
                        "Не удалось передать материал детали ${obj.name}"
                    }
                }
                refreshObjectPicker()
                selectSceneObject(created.first().id, detail = true)
                focusCameraOnCreatedObjects(created)
                endEdit()
                val rigNodeCount = importedRig.nodes.size
                val rigSkinCount = importedRig.skins.size
                val rigClipCount = importedRig.animations.size
                StudioDiagnostics.record(this, "GLB IMPORT", "Импортировано деталей: ${created.size}; вершин: ${created.sumOf { it.meshData?.vertexCount ?: 0 }}; треугольников: ${created.sumOf { it.meshData?.triangleCount ?: 0 }}; rig_nodes=$rigNodeCount; skins=$rigSkinCount; clips=$rigClipCount; skinned_primitives=${importedRig.meshSkinBindings.size}", commit = true)
                android.widget.Toast.makeText(this, "GLB импортирован: ${created.size} деталей; костей/узлов: $rigNodeCount; скелетов: $rigSkinCount; анимаций: $rigClipCount", android.widget.Toast.LENGTH_LONG).show()
            } catch (error: Throwable) {
                created.forEach { NativeEngineBridge.nativeRemoveObject(it.id) }
                sceneObjects.removeAll(created.toSet())
                endEdit()
                syncSceneToNative()
                throw error
            }
        } catch (error: Throwable) {
            StudioDiagnostics.record(this, "GLB IMPORT ERROR", error.javaClass.simpleName + ": " + (error.message ?: "ошибка") + "\n" + error.stackTraceToString().take(1800), commit = true)
            android.app.AlertDialog.Builder(this)
                .setTitle("Не удалось импортировать GLB")
                .setMessage(error.message ?: "Файл повреждён или содержит неподдерживаемые данные.")
                .setPositiveButton("Закрыть", null)
                .show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == 7402) {
            importGlbModel(uri)
            return
        }
        if (requestCode != 7401) return
        val target = sceneObjects.firstOrNull { it.id == activeObjectId } ?: return
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth < 1 || bounds.outHeight < 1) throw IllegalStateException("Файл не является поддерживаемым изображением")
            var sampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > 256) sampleSize *= 2
            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize; inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888 }
            val source = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOptions) } ?: throw IllegalStateException("Не удалось открыть изображение")
            val scale = minOf(1f, 128f / maxOf(source.width, source.height).toFloat())
            val width = maxOf(1, (source.width * scale).toInt())
            val height = maxOf(1, (source.height * scale).toInt())
            val bitmap = if (width != source.width || height != source.height) Bitmap.createScaledBitmap(source, width, height, true) else source
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val rgba = ByteArray(width * height * 4)
            for (i in pixels.indices) {
                val color = pixels[i]; val offset = i * 4
                rgba[offset] = (color shr 16).toByte(); rgba[offset + 1] = (color shr 8).toByte()
                rgba[offset + 2] = color.toByte(); rgba[offset + 3] = (color ushr 24).toByte()
            }
            beginEdit()
            target.textureWidth = width; target.textureHeight = height; target.textureRgba = rgba
            target.materialName = "image"
            val uploaded = uploadTexture(target)
            if (bitmap !== source) bitmap.recycle()
            source.recycle()
            if (!uploaded) throw IllegalStateException("Native renderer отклонил текстуру")
            saveScene(); endEdit()
            android.widget.Toast.makeText(this, "Текстура назначена (${width}×${height})", android.widget.Toast.LENGTH_SHORT).show()
        } catch (error: Throwable) {
            endEdit()
            android.widget.Toast.makeText(this, "Не удалось назначить текстуру: ${error.message ?: "ошибка"}", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** Captures the rendered Vulkan SurfaceView for an honest visual review in the chat. */
    private fun captureViewportForReview() {
        if (android.os.Build.VERSION.SDK_INT < 24 || !::surfaceView.isInitialized ||
            !surfaceView.holder.surface.isValid || surfaceView.width < 2 || surfaceView.height < 2) {
            getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE).edit()
                .putString("last_viewport_review_error", "Снимок viewport недоступен на этом устройстве.")
                .apply()
            return
        }
        val bitmap = Bitmap.createBitmap(surfaceView.width, surfaceView.height, Bitmap.Config.ARGB_8888)
        try {
            android.view.PixelCopy.request(
                surfaceView,
                bitmap,
                { result ->
                    try {
                        if (result == android.view.PixelCopy.SUCCESS) {
                            val scale = minOf(1f, 1200f / maxOf(bitmap.width, bitmap.height).toFloat())
                            val scaled = if (scale < 1f) Bitmap.createScaledBitmap(
                                bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
                                (bitmap.height * scale).toInt().coerceAtLeast(1), true
                            ) else bitmap
                            val bytes = java.io.ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 78, bytes)
                            val encoded = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                            getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE).edit()
                                .putString("last_viewport_review_image", encoded)
                                .remove("last_viewport_review_error")
                                .apply()
                            if (scaled !== bitmap) scaled.recycle()
                        } else {
                            getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE).edit()
                                .putString("last_viewport_review_error", "PixelCopy завершился с кодом $result.")
                                .apply()
                        }
                    } finally { bitmap.recycle() }
                },
                android.os.Handler(android.os.Looper.getMainLooper())
            )
        } catch (error: Throwable) {
            bitmap.recycle()
            getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE).edit()
                .putString("last_viewport_review_error", error.message ?: "Не удалось снять кадр viewport.")
                .apply()
        }
    }

    private fun uploadMesh(obj: StudioObject): Boolean {
        val mesh = obj.meshData ?: return true
        return uploadMeshData(obj.id, mesh)
    }

    private fun uploadMeshData(objectId: Int, mesh: MeshData): Boolean = try {
        NativeEngineBridge.nativeSetObjectMesh(
            objectId, mesh.positions.toFloatArray(), mesh.indices.toIntArray(),
            mesh.normals.toFloatArray(), mesh.uvs.toFloatArray()
        )
    } catch (_: Throwable) { false }

    private fun showAnimationClipPicker() {
        val selected = sceneObjects.firstOrNull { it.id == activeObjectId }
        if (selected == null) {
            android.widget.Toast.makeText(this, "Сначала выбери импортированную GLB-модель", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val assemblyId = selected.assemblyId
        if (assemblyId.isNullOrBlank()) {
            android.widget.Toast.makeText(this, "Выбери импортированную GLB-модель со скелетом", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        try {
            val assembly = sceneObjects.filter { it.assemblyId == assemblyId }
            val rigJson = assembly.firstNotNullOfOrNull { it.rigDataJson?.takeIf(String::isNotBlank) }
                ?: throw IllegalStateException("В сохранённой сборке отсутствуют данные скелета")
            val rig = GlbRigImporter.fromJsonString(rigJson)
            if (rig.animations.isEmpty()) {
                throw IllegalStateException("В этой модели нет импортированных animation clips")
            }
            val labels = rig.animations.mapIndexed { index, clip ->
                val duration = clip.durationSeconds.coerceAtLeast(0f)
                "${index + 1}. ${clip.name} · %.2f с".format(java.util.Locale.US, duration)
            }.toTypedArray()
            android.app.AlertDialog.Builder(this)
                .setTitle("Анимации · ${selected.name}")
                .setItems(labels) { _, which -> startAnimationPlayback(assemblyId, rig, which) }
                .setNegativeButton("Отмена", null)
                .show()
        } catch (error: Throwable) {
            StudioDiagnostics.record(this, "ANIMATION ERROR", error.message ?: error.javaClass.simpleName)
            android.widget.Toast.makeText(this, error.message ?: "Не удалось прочитать анимации", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun startAnimationPlayback(assemblyId: String, rig: GlbRigImporter.Rig, animationIndex: Int) {
        try {
            require(animationIndex in rig.animations.indices) { "Выбранный animation clip отсутствует" }
            val clip = rig.animations[animationIndex]
            val clipStart = clip.samplers.minOfOrNull { it.inputTimes.firstOrNull() ?: 0f } ?: 0f
            val clipEnd = clip.durationSeconds
            val clipDuration = clipEnd - clipStart
            require(clipStart.isFinite() && clipEnd.isFinite() && clipDuration > 1e-6f) {
                "У выбранной анимации нет временного диапазона для воспроизведения"
            }
            val parts = sceneObjects.filter { it.assemblyId == assemblyId }.mapNotNull { obj ->
                val sourceJson = obj.skinningSourceJson ?: return@mapNotNull null
                val bindingIndex = obj.rigBindingIndex
                    ?: throw IllegalStateException("У детали ${obj.name} отсутствует индекс skin binding")
                val source = GlbSkinningSourceData.fromJsonString(sourceJson)
                val binding = rig.meshSkinBindings.getOrNull(bindingIndex)
                    ?: throw IllegalStateException("У детали ${obj.name} повреждена привязка скелета")
                require(binding.influences.size == source.mesh.vertexCount) {
                    "Количество skin-влияний не совпадает с вершинами детали ${obj.name}"
                }
                val original = obj.meshData
                    ?: throw IllegalStateException("У детали ${obj.name} отсутствует исходная геометрия viewport")
                AnimatedPart(obj.id, source, bindingIndex, original)
            }
            require(parts.isNotEmpty()) { "В выбранной модели нет деталей с skin-влияниями" }
            val playback = AnimationPlayback(
                assemblyId, rig, animationIndex, System.nanoTime(), clipStart, clipDuration, parts
            )
            synchronized(animationPlaybackLock) { animationPlayback = playback }
            animationButton?.text = "Ⅱ Остановить анимацию"
            StudioDiagnostics.record(
                this, "ANIMATION",
                "Запуск '${clip.name}' · сборка=$assemblyId · skinned_parts=${parts.size} · CPU preview 30 FPS",
                commit = true
            )
            android.widget.Toast.makeText(this, "Анимация запущена: ${clip.name}", android.widget.Toast.LENGTH_SHORT).show()
        } catch (error: Throwable) {
            animationPlayback = null
            animationButton?.text = "▶ Воспроизвести анимацию"
            StudioDiagnostics.record(this, "ANIMATION ERROR", error.message ?: error.javaClass.simpleName)
            android.widget.Toast.makeText(this, error.message ?: "Не удалось запустить анимацию", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun stopAnimationPlayback() {
        synchronized(animationPlaybackLock) {
            val playback = animationPlayback ?: return
            animationPlayback = null
            playback.parts.forEach { part -> uploadMeshData(part.objectId, part.originalMesh) }
            animationButton?.text = "▶ Воспроизвести анимацию"
            StudioDiagnostics.record(this, "ANIMATION", "Остановлено · восстановлена исходная геометрия · сборка=${playback.assemblyId}")
        }
    }

    /** Called on the render thread; CPU skinning updates the native viewport mesh at 30 Hz. */
    private fun updateAnimationPlayback(nowNanos: Long) {
        synchronized(animationPlaybackLock) {
            val playback = animationPlayback ?: return
            if (nowNanos - playback.lastUpdateNanos < 33_333_333L) return
            playback.lastUpdateNanos = nowNanos
            try {
                val elapsedSeconds = ((nowNanos - playback.startedAtNanos).coerceAtLeast(0L)) / 1_000_000_000f
                val clipTime = playback.clipStartSeconds + (elapsedSeconds % playback.clipDurationSeconds)
                val worldMatrices = SkeletalAnimationRuntime.evaluate(
                    playback.rig, playback.animationIndex, clipTime
                )
                playback.parts.forEach { part ->
                    val deformed = GlbSkinningEvaluator.evaluate(
                        playback.rig, part.source, part.bindingIndex, worldMatrices
                    )
                    val sourceMesh = part.source.mesh
                    val frameMesh = MeshData(
                        id = sourceMesh.id,
                        name = sourceMesh.name,
                        positions = deformed.positions,
                        indices = sourceMesh.indices,
                        normals = deformed.normals,
                        uvs = sourceMesh.uvs
                    )
                    require(frameMesh.validate().isEmpty()) {
                        "Анимация создала некорректную геометрию детали ${sourceMesh.name}"
                    }
                    check(uploadMeshData(part.objectId, frameMesh)) {
                        "Vulkan не принял деформированную геометрию детали ${sourceMesh.name}"
                    }
                }
            } catch (error: Throwable) {
                animationPlayback = null
                playback.parts.forEach { part -> uploadMeshData(part.objectId, part.originalMesh) }
                StudioDiagnostics.record(
                    applicationContext, "ANIMATION ERROR",
                    "Воспроизведение остановлено, исходная геометрия восстановлена: " +
                        (error.message ?: error.javaClass.simpleName), commit = true
                )
                runOnUiThread {
                    animationButton?.text = "▶ Воспроизвести анимацию"
                    android.widget.Toast.makeText(
                        this, "Анимация остановлена: ${error.message ?: "ошибка деформации"}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    /**
     * Frames the actual world-space bounds of all objects created by one agent request.
     * Transforming the eight local AABB corners avoids oversized sphere framing for flat,
     * wide models such as keyboards while retaining the renderer's XYZ rotation order.
     */
    private fun focusCameraOnCreatedObjects(objects: List<StudioObject>) {
        var worldMinX = Float.POSITIVE_INFINITY
        var worldMinY = Float.POSITIVE_INFINITY
        var worldMinZ = Float.POSITIVE_INFINITY
        var worldMaxX = Float.NEGATIVE_INFINITY
        var worldMaxY = Float.NEGATIVE_INFINITY
        var worldMaxZ = Float.NEGATIVE_INFINITY
        var hasBounds = false

        for (obj in objects.filter { it.id != 1 && it.id != 2 && it.meshType != 3 }) {
            val positions = obj.meshData?.positions
            var minX = -1f; var minY = -1f; var minZ = -1f
            var maxX = 1f; var maxY = 1f; var maxZ = 1f
            if (positions != null && positions.size >= 3) {
                minX = Float.POSITIVE_INFINITY; minY = Float.POSITIVE_INFINITY; minZ = Float.POSITIVE_INFINITY
                maxX = Float.NEGATIVE_INFINITY; maxY = Float.NEGATIVE_INFINITY; maxZ = Float.NEGATIVE_INFINITY
                var i = 0
                while (i + 2 < positions.size) {
                    val x = positions[i]; val y = positions[i + 1]; val z = positions[i + 2]
                    if (x.isFinite() && y.isFinite() && z.isFinite()) {
                        minX = minOf(minX, x); minY = minOf(minY, y); minZ = minOf(minZ, z)
                        maxX = maxOf(maxX, x); maxY = maxOf(maxY, y); maxZ = maxOf(maxZ, z)
                    }
                    i += 3
                }
                if (!minX.isFinite() || !minY.isFinite() || !minZ.isFinite()) continue
            }

            val cx = kotlin.math.cos(obj.rotationX); val sx = kotlin.math.sin(obj.rotationX)
            val cy = kotlin.math.cos(obj.rotationY); val sy = kotlin.math.sin(obj.rotationY)
            val cz = kotlin.math.cos(obj.rotationZ); val sz = kotlin.math.sin(obj.rotationZ)
            for (localX in floatArrayOf(minX, maxX)) {
                for (localY in floatArrayOf(minY, maxY)) {
                    for (localZ in floatArrayOf(minZ, maxZ)) {
                        val px = localX * obj.scale
                        val py = localY * obj.scale
                        val pz = localZ * obj.scale
                        val y1 = py * cx - pz * sx
                        val z1 = py * sx + pz * cx
                        val x2 = px * cy + z1 * sy
                        val z2 = -px * sy + z1 * cy
                        val x = x2 * cz - y1 * sz + obj.x
                        val y = x2 * sz + y1 * cz + obj.y
                        val z = z2 + obj.z
                        worldMinX = minOf(worldMinX, x); worldMaxX = maxOf(worldMaxX, x)
                        worldMinY = minOf(worldMinY, y); worldMaxY = maxOf(worldMaxY, y)
                        worldMinZ = minOf(worldMinZ, z); worldMaxZ = maxOf(worldMaxZ, z)
                        hasBounds = true
                    }
                }
            }
        }
        if (!hasBounds) return

        val targetX = (worldMinX + worldMaxX) * 0.5f
        val targetY = (worldMinY + worldMaxY) * 0.5f
        val targetZ = (worldMinZ + worldMaxZ) * 0.5f
        val radius = maxOf(0.12f, sqrt(
            (worldMaxX - worldMinX) * (worldMaxX - worldMinX) +
            (worldMaxY - worldMinY) * (worldMaxY - worldMinY) +
            (worldMaxZ - worldMinZ) * (worldMaxZ - worldMinZ)
        ) * 0.5f)
        val aspect = if (::surfaceView.isInitialized && surfaceView.height > 0)
            (surfaceView.width.toFloat() / surfaceView.height.toFloat()).coerceIn(0.35f, 3f) else 1f
        val limitingAspect = minOf(1f, aspect)
        val requiredDepth = radius + (1.55f * radius) / (0.72f * limitingAspect)
        // Keep a generous framing margin so the QA capture includes peripheral room objects.
        cameraZoom = (4.2f / (requiredDepth * 1.30f)).coerceIn(0.15f, 8f)
        setCameraLookAt(targetX, targetY, targetZ, 4.2f / cameraZoom)
        NativeEngineBridge.nativeSetCamera(cameraYaw, cameraPitch, cameraZoom)
        NativeEngineBridge.nativeSetCameraPosition(cameraX, cameraY, cameraZ)
    }

    private fun applyAgentActions(raw: String) {
        try {
            val actions = JSONArray(raw)
            if (actions.length() == 0) return
            // Complete a clearly identified four-legged chair frame before mesh preparation.
            // Added rails are ordinary editable parts in the original assembly.
            val chairCompletion = ChairAssemblyCompleter.complete(actions)
            // add_object has no agent-supplied transform and places primitives on a fixed editor grid.
            // Reject primitive spam atomically so a complex request cannot become scattered cubes.
            val primitiveAdds = (0 until actions.length()).count {
                actions.optJSONObject(it)?.optString("type") == "add_object"
            }
            if (primitiveAdds > 1) {
                android.widget.Toast.makeText(
                    this,
                    "Изменения не применены: для составного предмета нельзя использовать набор стандартных примитивов. Нужна цельная процедурная геометрия.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return
            }
            val proceduralIndexes = (0 until actions.length()).filter {
                actions.optJSONObject(it)?.optString("type") == "procedural_mesh"
            }
            val missingAssemblyIndexes = proceduralIndexes.filter {
                actions.optJSONObject(it)?.optString("assembly_id").orEmpty().isBlank()
            }
            if (missingAssemblyIndexes.isNotEmpty()) {
                val fallbackAssemblyId = if (proceduralIndexes.size > 1) {
                    "ella-request-${System.currentTimeMillis()}"
                } else {
                    "ella-part-${nextObjectId}"
                }
                missingAssemblyIndexes.forEach { index ->
                    actions.optJSONObject(index)?.put("assembly_id", fallbackAssemblyId)
                }
            }
            val objectIdsBeforeRequest = sceneObjects.map { it.id }.toSet()
            val hasExplicitCameraAction = (0 until actions.length()).any {
                actions.optJSONObject(it)?.optString("type") == "set_camera"
            }
            val preparedMeshes = mutableMapOf<Int, MeshData>()
            val meshFailureReasons = mutableMapOf<Int, String>()
            val meshQaEntries = mutableListOf<String>()
            val failedAssemblyIds = mutableSetOf<String>()
            val assemblyActionIndexes = mutableMapOf<String, MutableList<Int>>()
            val validMaterials = agentMaterialNames
            for (index in 0 until actions.length()) {
                val item = actions.optJSONObject(index) ?: continue
                if (item.optString("type") != "procedural_mesh") continue
                val assemblyId = item.optString("assembly_id").trim().take(64)
                if (assemblyId.isNotBlank()) assemblyActionIndexes.getOrPut(assemblyId) { mutableListOf() }.add(index)
                val material = item.optString("material").trim().lowercase()
                try {
                    require(material.isBlank() || material in validMaterials) { "Unsupported material: $material" }
                    PartPhysicsMetadata.fromAction(item)
                    val builtMesh = ProceduralMeshFactory.fromAction(item)
                    val quality = MeshQualityAnalyzer.inspect(builtMesh)
                    val dimensions = (0..2).map { axis -> quality.boundsMax[axis] - quality.boundsMin[axis] }
                    meshQaEntries += String.format(
                        java.util.Locale.US,
                        "%s: local_size=%.5f×%.5f×%.5f bounds=%s..%s position=(%.5f,%.5f,%.5f) rotation=(%.4f,%.4f,%.4f) scale=%.4f normals=%d triangles=%d inward_normals=%d boundary_edges=%d nonmanifold=%d material=%s",
                        item.optString("name", builtMesh.name), dimensions[0], dimensions[1], dimensions[2],
                        quality.boundsMin, quality.boundsMax,
                        item.optDouble("x", 0.0), item.optDouble("y", 0.0), item.optDouble("z", 0.0),
                        item.optDouble("rotation_x", 0.0), item.optDouble("rotation_y", 0.0), item.optDouble("rotation_z", 0.0),
                        item.optDouble("scale", 1.0), builtMesh.normals.size / 3, quality.triangleCount,
                        quality.normalOrientationErrors, quality.boundaryEdges, quality.nonManifoldEdges,
                        material.ifBlank { "default" }
                    )
                    preparedMeshes[index] = builtMesh
                } catch (error: Throwable) {
                    meshFailureReasons[index] = (error.message ?: error.javaClass.simpleName)
                        .replace(Regex("\\s+"), " ").take(180)
                    if (assemblyId.isNotBlank()) failedAssemblyIds.add(assemblyId)
                }
            }
            val characterProportions = CharacterProportionResolver.resolve(actions, preparedMeshes)
            if (characterProportions.messages.isNotEmpty()) {
                StudioDiagnostics.record(this, "ART DIRECTION · CHARACTER",
                    characterProportions.messages.joinToString("\n").take(3000))
            }
            val characterHierarchy = CharacterHierarchyValidator.validate(actions)
            if (characterHierarchy.characterAssemblies > 0) {
                val hierarchyText = if (characterHierarchy.valid) {
                    "Проверено сборок: " + characterHierarchy.characterAssemblies +
                        "; semantic parts: " + characterHierarchy.partCount +
                        "; циклов и потерянных родителей нет."
                } else {
                    characterHierarchy.issues.joinToString("\n").take(3000)
                }
                StudioDiagnostics.record(this, "CHARACTER HIERARCHY", hierarchyText)
            }
            // Recompute QA after art-direction deformation so the report describes uploaded geometry.
            meshQaEntries.clear()
            for ((index, builtMesh) in preparedMeshes.toSortedMap()) {
                val item = actions.optJSONObject(index) ?: continue
                val quality = MeshQualityAnalyzer.inspect(builtMesh)
                val dimensions = (0..2).map { axis -> quality.boundsMax[axis] - quality.boundsMin[axis] }
                meshQaEntries += String.format(
                    java.util.Locale.US,
                    "%s: role=%s local_size=%.5f×%.5f×%.5f bounds=%s..%s triangles=%d inward_normals=%d boundary_edges=%d nonmanifold=%d",
                    item.optString("name", builtMesh.name), item.optString("semantic_role", "part"),
                    dimensions[0], dimensions[1], dimensions[2], quality.boundsMin, quality.boundsMax,
                    quality.triangleCount, quality.normalOrientationErrors, quality.boundaryEdges, quality.nonManifoldEdges
                )
                val physics = PartPhysicsMetadata.fromAction(item)
                if (physics.massKg != null || physics.centerOfMass != null) {
                    meshQaEntries += "PHYSICS " + item.optString("name", builtMesh.name) +
                        ": mass_kg=" + (physics.massKg?.toString() ?: "unknown") +
                        " center_of_mass_local_m=" + (physics.centerOfMass?.toString() ?: "unknown")
                }
            }
            if (meshQaEntries.isNotEmpty()) {
                StudioDiagnostics.record(this, "MESH QA", meshQaEntries.joinToString("\n").take(6000))
            }
            // Resolve tiny assembly gaps from actual generated mesh bounds before native upload.
            // This is shape-agnostic and only adjusts near-touching parts inside one assembly.
            val jointFixes = AssemblyJointResolver.resolve(actions, preparedMeshes)
            // jointFixes is intentionally kept local; correction is applied before upload.
            beginEdit()
            var applied = 0
            val appliedActionIndexes = mutableSetOf<Int>()
            for (i in 0 until actions.length()) {
                val action = actions.optJSONObject(i) ?: continue
                if (action.optString("type") == "procedural_mesh" &&
                    action.optString("assembly_id").trim().take(64) in failedAssemblyIds) continue
                when (action.optString("type")) {
                    "add_object" -> {
                        val meshType = when (action.optString("mesh_type").lowercase().trim()) {
                            "cube" -> 0
                            "sphere" -> 1
                            "cylinder" -> 2
                            "plane" -> 3
                            else -> -1
                        }
                        if (meshType < 0 || sceneObjects.size >= 256) continue
                        val x = action.optDouble("x", 0.0).toFloat().coerceIn(-5f, 5f)
                        val y = action.optDouble("y", 0.0).toFloat().coerceIn(-5f, 5f)
                        val z = action.optDouble("z", 0.0).toFloat().coerceIn(-5f, 5f)
                        val scale = action.optDouble("scale", 0.42).toFloat().coerceIn(0.1f, 4f)
                        val id = nextObjectId++
                        val created = try { NativeEngineBridge.nativeAddObject(id, x, y, z, scale, meshType) } catch (_: Throwable) { false }
                        if (!created) continue
                        val name = action.optString("name").trim().take(40).ifBlank {
                            "${primitiveName(meshType)} ${sceneObjects.count { it.meshType == meshType } + 1}"
                        }
                        sceneObjects.add(StudioObject(id, name, x, y, z,
                            action.optDouble("rotation_x", 0.0).toFloat(),
                            action.optDouble("rotation_y", 0.0).toFloat(),
                            action.optDouble("rotation_z", 0.0).toFloat(), scale, meshType))
                        activeObjectId = id
                        applied++; appliedActionIndexes.add(i)
                    }
                    "procedural_mesh" -> {
                        val mesh = preparedMeshes[i] ?: continue
                        val assemblyId = action.optString("assembly_id").trim().take(64)
                        if (sceneObjects.size >= 256) {
                            if (assemblyId.isNotBlank()) failedAssemblyIds.add(assemblyId)
                            continue
                        }
                        val id = nextObjectId++
                        val x = action.optDouble("x", 0.0).toFloat().coerceIn(-5f, 5f)
                        val y = action.optDouble("y", 0.0).toFloat().coerceIn(-5f, 5f)
                        val z = action.optDouble("z", 0.0).toFloat().coerceIn(-5f, 5f)
                        val scale = action.optDouble("scale", 1.0).toFloat().coerceIn(0.1f, 4f)
                        val rotationX = action.optDouble("rotation_x", 0.0).toFloat()
                        val rotationY = action.optDouble("rotation_y", 0.0).toFloat()
                        val rotationZ = action.optDouble("rotation_z", 0.0).toFloat()
                        val material = action.optString("material").trim().lowercase()
                        val created = try { NativeEngineBridge.nativeAddObject(id, x, y, z, scale, 0) } catch (_: Throwable) { false }
                        if (!created) {
                            if (assemblyId.isNotBlank()) failedAssemblyIds.add(assemblyId)
                            continue
                        }
                        val obj = StudioObject(id, action.optString("name", mesh.name).take(40), x, y, z,
                            rotationX, rotationY, rotationZ, scale, 0, mesh,
                            assemblyId = assemblyId,
                            semanticPartId = action.optString("semantic_part_id").trim().takeIf { it.isNotBlank() },
                            semanticRole = action.optString("semantic_role").trim().ifBlank { "part" }.take(80),
                            parentPartId = action.optString("parent_part_id").trim().takeIf { it.isNotBlank() },
                            massKg = PartPhysicsMetadata.fromAction(action).massKg,
                            centerOfMass = PartPhysicsMetadata.fromAction(action).centerOfMass)
                        if (material.isNotBlank()) applyProceduralMaterial(obj, material)
                        sceneObjects.add(obj)
                        if (uploadMesh(obj) && (material.isBlank() || uploadTexture(obj))) {
                            NativeEngineBridge.nativeSetObjectTransform(id, x, y, z, rotationX, rotationY, rotationZ, scale)
                            activeObjectId = id
                            applied++; appliedActionIndexes.add(i)
                        } else {
                            sceneObjects.remove(obj)
                            NativeEngineBridge.nativeRemoveObject(id)
                            if (assemblyId.isNotBlank()) failedAssemblyIds.add(assemblyId)
                        }
                    }
                    "set_material" -> {
                        val query = action.optString("target").trim()
                        val material = action.optString("material").trim().lowercase()
                        if (material !in agentMaterialNames) continue
                        val targets = findAgentTargets(query)
                        if (targets.isEmpty() || targets.any { it.meshData?.uvs.isNullOrEmpty() }) continue
                        data class MaterialSnapshot(
                            val objectRef: StudioObject,
                            val width: Int,
                            val height: Int,
                            val pixels: ByteArray,
                            val name: String
                        )
                        val previous = targets.map { MaterialSnapshot(it, it.textureWidth, it.textureHeight,
                            it.textureRgba.copyOf(), it.materialName) }
                        var allUploaded = true
                        for (target in targets) {
                            applyProceduralMaterial(target, material)
                            if (!uploadTexture(target)) { allUploaded = false; break }
                        }
                        if (allUploaded) {
                            applied++; appliedActionIndexes.add(i)
                        } else {
                            previous.forEach { snapshot ->
                                snapshot.objectRef.textureWidth = snapshot.width
                                snapshot.objectRef.textureHeight = snapshot.height
                                snapshot.objectRef.textureRgba = snapshot.pixels
                                snapshot.objectRef.materialName = snapshot.name
                                uploadTexture(snapshot.objectRef)
                            }
                        }
                    }
                    "set_mesh" -> {
                        val target = findAgentTarget(action.optString("target")) ?: continue
                        val positionsJson = action.optJSONArray("positions") ?: continue
                        val indicesJson = action.optJSONArray("indices") ?: continue
                        if (positionsJson.length() > 65536 * 3 || indicesJson.length() > 32768) continue
                        val mesh = MeshData(
                            name = action.optString("name", "Custom mesh").take(80),
                            positions = (0 until positionsJson.length()).map { positionsJson.optDouble(it, Double.NaN).toFloat() },
                            indices = (0 until indicesJson.length()).map { indicesJson.optInt(it, -1) },
                            normals = action.optJSONArray("normals")?.let { values ->
                                (0 until values.length()).map { values.optDouble(it, Double.NaN).toFloat() }
                            } ?: emptyList(),
                            uvs = action.optJSONArray("uvs")?.let { values ->
                                (0 until values.length()).map { values.optDouble(it, Double.NaN).toFloat() }
                            } ?: emptyList()
                        )
                        if (mesh.validate().isNotEmpty()) continue
                        val quality = try { MeshQualityAnalyzer.inspect(mesh) } catch (_: Throwable) { continue }
                        if (quality.degenerateTriangles > 0 || quality.nonManifoldEdges > 0 || quality.normalOrientationErrors > 0) continue
                        val previous = target.meshData
                        target.meshData = mesh
                        if (uploadMesh(target)) { applied++; appliedActionIndexes.add(i) } else target.meshData = previous
                    }
                    "transform_object" -> {
                        val target = findAgentTarget(action.optString("target")) ?: continue
                        if (action.has("x")) target.x = action.optDouble("x", target.x.toDouble()).toFloat().coerceIn(-5f,5f)
                        if (action.has("y")) target.y = action.optDouble("y", target.y.toDouble()).toFloat().coerceIn(-5f,5f)
                        if (action.has("z")) target.z = action.optDouble("z", target.z.toDouble()).toFloat().coerceIn(-5f,5f)
                        if (action.has("rotation_x")) target.rotationX = action.optDouble("rotation_x",target.rotationX.toDouble()).toFloat()
                        if (action.has("rotation_y")) target.rotationY = action.optDouble("rotation_y",target.rotationY.toDouble()).toFloat()
                        if (action.has("rotation_z")) target.rotationZ = action.optDouble("rotation_z",target.rotationZ.toDouble()).toFloat()
                        if (action.has("scale")) target.scale = action.optDouble("scale",target.scale.toDouble()).toFloat().coerceIn(0.1f,4f)
                        activeObjectId = target.id
                        applied++; appliedActionIndexes.add(i)
                    }
                    "select_object" -> {
                        val target = findAgentTarget(action.optString("target")) ?: continue
                        activeObjectId = target.id
                        applied++; appliedActionIndexes.add(i)
                    }
                    "rename_object" -> {
                        val target = findAgentTarget(action.optString("target")) ?: continue
                        val name = action.optString("name").trim().take(40)
                        if (name.isNotBlank()) { target.name = name; applied++; appliedActionIndexes.add(i) }
                    }
                    "delete_object" -> {
                        val target = findAgentTarget(action.optString("target")) ?: continue
                        if (sceneObjects.size > 1) {
                            NativeEngineBridge.nativeRemoveObject(target.id)
                            sceneObjects.remove(target)
                            if (activeObjectId == target.id) activeObjectId = sceneObjects.firstOrNull()?.id
                            applied++; appliedActionIndexes.add(i)
                        }
                    }
                    "set_camera" -> {
                        if (action.has("yaw")) cameraYaw = action.optDouble("yaw",cameraYaw.toDouble()).toFloat()
                        if (action.has("pitch")) cameraPitch = action.optDouble("pitch",cameraPitch.toDouble()).toFloat().coerceIn(-1.35f,1.35f)
                        if (action.has("zoom")) setCameraZoom(action.optDouble("zoom",cameraZoom.toDouble()).toFloat())
                        applied++; appliedActionIndexes.add(i)
                    }
                }
            }
            if (failedAssemblyIds.isNotEmpty()) {
                val failedIndexes = assemblyActionIndexes.filterKeys { it in failedAssemblyIds }.values.flatten().toSet()
                sceneObjects.filter { it.id !in objectIdsBeforeRequest && it.assemblyId in failedAssemblyIds }.toList().forEach { obj ->
                    runCatching { NativeEngineBridge.nativeRemoveObject(obj.id) }
                    sceneObjects.remove(obj)
                    if (activeObjectId == obj.id) activeObjectId = null
                }
                appliedActionIndexes.removeAll(failedIndexes)
                applied = appliedActionIndexes.size
            }
            sceneObjects.forEach { obj ->
                NativeEngineBridge.nativeSetObjectTransform(obj.id,obj.x,obj.y,obj.z,obj.rotationX,obj.rotationY,obj.rotationZ,obj.scale)
            }
            if (!hasExplicitCameraAction) {
                val newlyCreated = sceneObjects.filter { it.id !in objectIdsBeforeRequest }
                if (newlyCreated.isNotEmpty()) focusCameraOnCreatedObjects(newlyCreated)
            }
            NativeEngineBridge.nativeSetCamera(cameraYaw,cameraPitch,cameraZoom)
            NativeEngineBridge.nativeSetCameraPosition(cameraX,cameraY,cameraZ)
            NativeEngineBridge.nativeSetActiveObject(activeObjectId ?: -1)
            refreshObjectPicker()
            activeObjectId?.let { selectSceneObject(it) } ?: clearObjectSelection()
            endEdit()
            try { AgentMemory(this).recordSuccessfulSceneActions(actions, applied) } catch (_: Exception) { /* Learning must not interrupt scene editing. */ }
            val createdIds = sceneObjects.filter { it.id !in objectIdsBeforeRequest }.map { it.id }.toSet()
            val rejectedDetails = (0 until actions.length()).filter { it !in appliedActionIndexes }.joinToString("; ") { index ->
                val rejected = actions.optJSONObject(index)
                val type = rejected?.optString("type").orEmpty().ifBlank { "неизвестная команда" }
                val reason = when (type) {
                    "procedural_mesh" -> meshFailureReasons[index]?.let { "ошибка геометрии: $it" }
                        ?: if (rejected?.optString("assembly_id").orEmpty() in failedAssemblyIds) {
                            "отменено: другая деталь этой сборки не прошла проверку"
                        } else "геометрия не прошла проверку или загрузку"
                    "set_mesh" -> "геометрия не прошла валидацию, превышен лимит меша или загрузка отклонена"
                    "add_object" -> "тип примитива не поддерживается, достигнут лимит сцены или создание не удалось"
                    "transform_object", "select_object", "rename_object", "delete_object" -> "цель не найдена или параметры команды некорректны"
                    else -> "команда не поддерживается или её параметры отклонены"
                }
                "$type: $reason"
            }
            val resultMessage = if (applied == actions.length() && createdIds.isNotEmpty()) {
                "Создание применено: ${createdIds.size} новых редактируемых деталей." +
                    (if (chairCompletion.addedParts > 0) " Проверка каркаса: автоматически добавлены ${chairCompletion.addedParts} боковые перекладины." else "") +
                    " Визуальная проверка выполняется отдельно."
            } else if (applied == actions.length()) {
                "Все операции применены: $applied"
            } else {
                "Применено $applied из ${actions.length()}. Не применено: $rejectedDetails"
            }
            android.widget.Toast.makeText(this, resultMessage, android.widget.Toast.LENGTH_LONG).show()
            getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE).edit()
                .putString("last_apply_report", resultMessage)
                .putLong("last_apply_at", System.currentTimeMillis())
                .apply()
            val needsVisualReview = applied > 0 && createdIds.isNotEmpty()
            if (needsVisualReview) {
                getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE).edit()
                    .putBoolean("pending_visual_review", true)
                    .remove("last_viewport_review_image").remove("last_viewport_review_error")
                    .apply()
                surfaceView.postDelayed({ captureViewportForReview() }, 1000L)
            } else if (actions.length() > 0) {
                getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE).edit()
                    .putBoolean("pending_visual_review", false)
                    .remove("visual_review_reference").remove("visual_review_prompt")
                    .putString("last_viewport_review_error", "Новая геометрия не была создана: операции не прошли проверку или загрузку. Существующая сцена сохранена.")
                    .apply()
            }
        } catch (e: Exception) {
            editStartState = null
            android.widget.Toast.makeText(this, "Не удалось применить команды Эллы: " + (e.message ?: "ошибка"), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** Retained only to render legacy saved lamp objects; no lamp-specific creation action exists. */
    private fun lampShadeEmission(color: String): FloatArray = when (color.lowercase()) {
        "red" -> floatArrayOf(1f, 0.18f, 0.12f)
        "blue" -> floatArrayOf(0.18f, 0.42f, 1f)
        "white", "cream" -> floatArrayOf(1f, 0.92f, 0.78f)
        "black", "gray" -> floatArrayOf(0.42f, 0.46f, 0.50f)
        "yellow", "gold" -> floatArrayOf(1f, 0.72f, 0.22f)
        "purple" -> floatArrayOf(0.62f, 0.28f, 0.92f)
        "orange" -> floatArrayOf(1f, 0.38f, 0.08f)
        "pink" -> floatArrayOf(0.95f, 0.28f, 0.58f)
        "brown" -> floatArrayOf(0.48f, 0.22f, 0.10f)
        "silver" -> floatArrayOf(0.70f, 0.76f, 0.82f)
        "teal" -> floatArrayOf(0.05f, 0.72f, 0.68f)
        else -> floatArrayOf(0.16f, 0.72f, 0.38f)
    }

    private val agentMaterialNames = setOf(
        "wood", "wall", "fabric", "metal", "brass", "ivory", "green", "red", "blue",
        "white", "black", "yellow", "purple", "orange", "pink", "brown", "gray",
        "silver", "gold", "teal", "cream", "glow"
    )

    /** Creates a small procedural material atlas; the renderer applies it through mesh UVs. */
    private fun applyProceduralMaterial(obj: StudioObject, material: String) {
        val size = 64
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val palette = when (material) {
            "wood" -> intArrayOf(0xffa87950.toInt(), 0xffc69465.toInt(), 0xffdfbd8e.toInt())
            "wall" -> intArrayOf(0xff625c56.toInt(), 0xff82786e.toInt(), 0xffa19586.toInt())
            "fabric" -> intArrayOf(0xff172331.toInt(), 0xff26394b.toInt(), 0xff365064.toInt())
            "metal" -> intArrayOf(0xff343b42.toInt(), 0xff7c858b.toInt(), 0xffaeb5b8.toInt())
            "brass" -> intArrayOf(0xff65451f.toInt(), 0xffb58a43.toInt(), 0xffe0bd72.toInt())
            "ivory" -> intArrayOf(0xff777268.toInt(), 0xffc7c0ad.toInt(), 0xffeee6d0.toInt())
            "green" -> intArrayOf(0xff123c2a.toInt(), 0xff17633b.toInt(), 0xff36804d.toInt())
            "red" -> intArrayOf(0xff481515.toInt(), 0xff9a2929.toInt(), 0xffd85a50.toInt())
            "blue" -> intArrayOf(0xff14284f.toInt(), 0xff28569a.toInt(), 0xff568bd0.toInt())
            "white" -> intArrayOf(0xff777777.toInt(), 0xffc7c7c7.toInt(), 0xfff1f1e8.toInt())
            "black" -> intArrayOf(0xff101010.toInt(), 0xff242424.toInt(), 0xff444444.toInt())
            "yellow" -> intArrayOf(0xff594414.toInt(), 0xffa88321.toInt(), 0xffe6c24b.toInt())
            "purple" -> intArrayOf(0xff321744.toInt(), 0xff63328a.toInt(), 0xff9b63c2.toInt())
            "orange" -> intArrayOf(0xff59280e.toInt(), 0xffa64a16.toInt(), 0xffdf7a2d.toInt())
            "pink" -> intArrayOf(0xff61243d.toInt(), 0xffb94d7a.toInt(), 0xffed91b5.toInt())
            "brown" -> intArrayOf(0xff2e1b12.toInt(), 0xff68432b.toInt(), 0xffa87950.toInt())
            "gray" -> intArrayOf(0xff303840.toInt(), 0xff68727c.toInt(), 0xffaab2b8.toInt())
            "silver" -> intArrayOf(0xff4c555d.toInt(), 0xff9ca7b0.toInt(), 0xffe0e5e8.toInt())
            "gold" -> intArrayOf(0xff65451f.toInt(), 0xffb58a43.toInt(), 0xfff0cb70.toInt())
            "teal" -> intArrayOf(0xff073c40.toInt(), 0xff087f83.toInt(), 0xff4ac4bd.toInt())
            "cream" -> intArrayOf(0xff8b7857.toInt(), 0xffd5c49e.toInt(), 0xfff0e2c2.toInt())
            "glow" -> intArrayOf(0xffffb94f.toInt(), 0xffffdf91.toInt(), 0xfffff0c4.toInt())
            else -> intArrayOf(0xff343434.toInt(), 0xff777777.toInt(), 0xffaaaaaa.toInt())
        }
        paint.style = Paint.Style.FILL
        canvas.drawColor(if (material == "wood") palette[1] else palette[0])
        when (material) {
            "wood" -> {
                // Very low-contrast longitudinal grain. The material should read as wood,
                // not as repeated dark stripes on the narrow UV islands of furniture parts.
                for (band in 0..3) {
                    val baseY = 8f + band * 16.0f
                    paint.color = when (band % 3) {
                        0 -> 0xffc18d63.toInt()
                        1 -> palette[1]
                        else -> palette[2]
                    }
                    paint.strokeWidth = 0.3f
                    var previousX = 0f
                    var previousY = baseY
                    for (x in 2..64 step 2) {
                        val phase = band * 0.73f
                        val y = baseY +
                            kotlin.math.sin((x * 0.105f) + phase) * 0.24f +
                            kotlin.math.sin((x * 0.037f) + phase * 1.7f) * 0.12f
                        canvas.drawLine(previousX, previousY, x.toFloat(), y, paint)
                        previousX = x.toFloat()
                        previousY = y
                    }
                }
                // Keep knots small and close in value to the surrounding wood.
                paint.style = Paint.Style.STROKE
                for (k in 0..2) {
                    val x = 10f + k * 21f
                    val y = 10f + (k % 2) * 31f
                    paint.color = 0xffb9875d.toInt()
                    paint.strokeWidth = 0.35f
                    canvas.drawOval(x, y, x + 6f, y + 2.2f, paint)
                }
                paint.style = Paint.Style.FILL
            }
            "wall" -> {
                for (i in 0..15) {
                    paint.color = if (i % 3 == 0) palette[0] else if (i % 2 == 0) palette[2] else palette[1]
                    paint.strokeWidth = if (i % 4 == 0) 1.5f else 0.6f
                    val x = i * 2f
                    canvas.drawLine(x, 0f, x + ((i % 3) - 1), 32f, paint)
                }
                paint.color = 0xffb3a493.toInt(); paint.strokeWidth = 0.7f
                for (y in 3..29 step 7) canvas.drawLine(0f, y.toFloat(), 32f, y.toFloat() + 1f, paint)
            }
            "fabric" -> {
                for (i in 0..31 step 2) {
                    paint.color = if (i % 4 == 0) palette[1] else palette[2]
                    paint.strokeWidth = 1f
                    canvas.drawLine(i.toFloat(), 0f, i.toFloat(), 32f, paint)
                    canvas.drawLine(0f, i.toFloat(), 32f, i.toFloat(), paint)
                }
            }
            "metal", "brass" -> {
                for (i in -32..32 step 4) {
                    paint.color = palette[1]; paint.strokeWidth = 1.2f
                    canvas.drawLine(i.toFloat(), 0f, (i + 32).toFloat(), 32f, paint)
                }
            }
            "green", "cream", "glow" -> {
                paint.color = palette[1]
                canvas.drawRect(0f, 0f, 32f, 3f, paint)
                canvas.drawRect(0f, 29f, 32f, 32f, paint)
                paint.color = palette[2]
                canvas.drawLine(2f, 4f, 30f, 4f, paint)
            }
            else -> {
                paint.color = palette[1]; paint.strokeWidth = 1f
                for (y in 0..32 step 4) canvas.drawLine(0f, y.toFloat(), 32f, y.toFloat(), paint)
            }
        }
        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        val rgba = ByteArray(size * size * 4)
        for (i in pixels.indices) {
            val color = pixels[i]; val offset = i * 4
            rgba[offset] = (color shr 16).toByte()
            rgba[offset + 1] = (color shr 8).toByte()
            rgba[offset + 2] = color.toByte()
            rgba[offset + 3] = (color ushr 24).toByte()
        }
        bitmap.recycle()
        obj.textureWidth = size
        obj.textureHeight = size
        obj.textureRgba = rgba
        obj.materialName = material
    }

    private fun applyPainterlyTint(obj: StudioObject, colorHex: String, wear: Float) {
        if (obj.textureRgba.isEmpty() || !Regex("^#[0-9A-Fa-f]{6}$").matches(colorHex)) return
        val targetR = colorHex.substring(1, 3).toInt(16) / 255f
        val targetG = colorHex.substring(3, 5).toInt(16) / 255f
        val targetB = colorHex.substring(5, 7).toInt(16) / 255f
        val strength = wear.coerceIn(0f, 1f)
        val pixels = obj.textureRgba
        for (i in 0 until pixels.size / 4) {
            val offset = i * 4
            val oldR = (pixels[offset].toInt() and 255) / 255f
            val oldG = (pixels[offset + 1].toInt() and 255) / 255f
            val oldB = (pixels[offset + 2].toInt() and 255) / 255f
            val luminance = (oldR * 0.24f + oldG * 0.66f + oldB * 0.10f).coerceIn(0.25f, 1f)
            val grain = (((i * 1103515245L + obj.id * 12345L) ushr 24) and 255L).toFloat() / 255f
            val worn = if (grain < strength * 0.075f) 0.22f else 0f
            val shade = (0.62f + luminance * 0.38f + worn).coerceIn(0f, 1.15f)
            pixels[offset] = (targetR * shade * 255f).toInt().coerceIn(0, 255).toByte()
            pixels[offset + 1] = (targetG * shade * 255f).toInt().coerceIn(0, 255).toByte()
            pixels[offset + 2] = (targetB * shade * 255f).toInt().coerceIn(0, 255).toByte()
        }
        obj.materialName = obj.materialName + " · hand-painted"
    }

    private fun applySelectedMaterial(material: String) = previewSelectedMaterial(material)

    private fun materialDisplayName(value: String): String = when (value) {
        "image" -> "Изображение"
        "wood" -> "Дерево"; "wall" -> "Штукатурка"; "fabric" -> "Ткань"
        "metal" -> "Металл"; "brass" -> "Латунь"; "ivory" -> "Слоновая кость"
        "green" -> "Зелёный"; "red" -> "Красный"; "blue" -> "Синий"
        "white" -> "Белый"; "black" -> "Чёрный"; "yellow" -> "Жёлтый"
        "purple" -> "Фиолетовый"; "orange" -> "Оранжевый"; "pink" -> "Розовый"
        "brown" -> "Коричневый"; "gray" -> "Серый"; "silver" -> "Серебро"
        "gold" -> "Золото"; "teal" -> "Бирюзовый"; "cream" -> "Кремовый"; "glow" -> "Светящийся"
        else -> "Стандартный"
    }

    private fun findAgentTargets(query: String): List<StudioObject> {
        val q = query.trim()
        if (q.isEmpty()) return listOfNotNull(sceneObjects.firstOrNull { it.id == activeObjectId })
        val id = q.toIntOrNull()
        if (id != null) return sceneObjects.filter { it.id == id }
        val assembly = sceneObjects.filter { it.assemblyId.equals(q, ignoreCase = true) }
        if (assembly.isNotEmpty()) return assembly
        val exact = sceneObjects.filter { it.name.equals(q, ignoreCase = true) }
        if (exact.isNotEmpty()) return exact
        return sceneObjects.filter { it.name.contains(q, ignoreCase = true) }.take(1)
    }

    private fun findAgentTarget(query: String): StudioObject? {
        val q = query.trim()
        if (q.isEmpty()) return sceneObjects.firstOrNull { it.id == activeObjectId }
        val id = q.toIntOrNull()
        return if (id != null) sceneObjects.firstOrNull { it.id == id }
        else sceneObjects.firstOrNull { it.name.equals(q, ignoreCase = true) }
            ?: sceneObjects.firstOrNull { it.name.contains(q, ignoreCase = true) }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        startRenderer(holder)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (surfaceReady && renderThread?.isAlive != true) startRenderer(holder)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        StudioDiagnostics.record(this, "VULKAN", "Surface уничтожена")
        surfaceReady = false
        stopRenderer()
    }

    private fun startRenderer(holder: SurfaceHolder) {
        stopRenderer()
        StudioDiagnostics.record(this, "VULKAN", "Запуск render thread")
        running = true
        val surface = holder.surface
        renderThread = Thread({
            val created = try { NativeEngineBridge.nativeCreateSurface(surface) } catch (error: Throwable) {
                StudioDiagnostics.record(applicationContext, "VULKAN ERROR", "nativeCreateSurface: " + error.javaClass.simpleName + ": " + (error.message ?: "без подробностей"))
                false
            }
            StudioDiagnostics.record(applicationContext, if (created) "VULKAN" else "VULKAN ERROR",
                "nativeCreateSurface=" + created + " · " + (try { NativeEngineBridge.nativeGetStatus() } catch (_: Throwable) { "status недоступен" }))
            runOnUiThread {
                status.text = try { NativeEngineBridge.nativeGetStatus() }
                    catch (_: Throwable) { if (created) "Vulkan renderer создан" else "Ошибка инициализации Vulkan" }
            }
            if (created) {
                val targetFrameNanos = 1_000_000_000L / 60L
                var metricsWindowStart = System.nanoTime()
                var metricsFrameCount = 0
                var metricsCpuNanos = 0L
                var lastStatusUpdate = 0L
                var lastLoggedNativeStatus = ""
                var frameFailureLogged = false
                while (running && surfaceReady && surface.isValid) {
                    val frameStart = System.nanoTime()
                    val motionNow = frameStart
                    val previousMotion = lastCameraMotionNanos
                    lastCameraMotionNanos = motionNow
                    if (cameraControlMode && previousMotion != 0L) {
                        val dt=((motionNow-previousMotion)/1_000_000_000f).coerceIn(0f,0.05f)
                        val speed=2.8f
                        val zoomSpeed=1.35f
                        if (cameraZoomInput != 0f) {
                            setCameraZoom(cameraZoom*kotlin.math.exp(cameraZoomInput*zoomSpeed*dt))
                        }
                        val forward=joystickY*speed*dt
                        val strafe=joystickX*speed*dt
                        val cy=kotlin.math.cos(cameraYaw);val sy=kotlin.math.sin(cameraYaw)
                        val cp=kotlin.math.cos(cameraPitch);val sp=kotlin.math.sin(cameraPitch)
                        // Camera-local basis: right, forward and up, transformed into world space.
                        cameraX += strafe*cy - forward*sy*cp
                        cameraY += -forward*sp
                        cameraZ += -strafe*sy - forward*cy*cp
                        try {                            NativeEngineBridge.nativeSetCameraPosition(cameraX,cameraY,cameraZ)
                            NativeEngineBridge.nativeSetCamera(cameraYaw,cameraPitch,cameraZoom)
                        } catch (_:Throwable) {}
                    }
                    updateAnimationPlayback(frameStart)
                    val frameOk = try { NativeEngineBridge.nativeRenderFrame() } catch (error: Throwable) {
                        if (!frameFailureLogged) StudioDiagnostics.record(applicationContext, "VULKAN ERROR",
                            "nativeRenderFrame exception: " + error.javaClass.simpleName + ": " + (error.message ?: "без подробностей"))
                        false
                    }
                    if (!frameOk && !frameFailureLogged) {
                        StudioDiagnostics.record(applicationContext, "VULKAN ERROR", "nativeRenderFrame вернул false; дальнейшие повторы будут объединены")
                        frameFailureLogged = true
                    } else if (frameOk) frameFailureLogged = false
                    val renderNanos = System.nanoTime() - frameStart
                    val nowMillis = System.currentTimeMillis()
                    if (frameOk) {
                        metricsFrameCount++
                        metricsCpuNanos += renderNanos
                    }
                    if (nowMillis - lastStatusUpdate >= 700L) {
                        lastStatusUpdate = nowMillis
                        val nativeStatus = try { NativeEngineBridge.nativeGetStatus() }
                            catch (_: Throwable) { "Не удалось получить Vulkan status" }
                        if (nativeStatus != lastLoggedNativeStatus) {
                            StudioDiagnostics.record(applicationContext, "VULKAN STATUS", nativeStatus)
                            lastLoggedNativeStatus = nativeStatus
                        }
                        runOnUiThread { status.text = nativeStatus }
                    }
                    val metricsNow = System.nanoTime()
                    val metricsWindowNanos = metricsNow - metricsWindowStart
                    if (metricsWindowNanos >= 500_000_000L) {
                        val fps = metricsFrameCount * 1_000_000_000.0 / metricsWindowNanos
                        val averageCpuMs = if (metricsFrameCount > 0)
                            metricsCpuNanos / metricsFrameCount / 1_000_000.0 else 0.0
                        val metricsText = "FPS %.1f  ·  CPU %.2f ms".format(
                            java.util.Locale.US, fps, averageCpuMs
                        )
                        runOnUiThread { performance.text = metricsText }
                        metricsWindowStart = metricsNow
                        metricsFrameCount = 0
                        metricsCpuNanos = 0L
                    }
                    if (frameOk) {
                        val remainingNanos = targetFrameNanos - (System.nanoTime() - frameStart)
                        if (remainingNanos > 0L) {
                            try {
                                Thread.sleep(
                                    remainingNanos / 1_000_000L,
                                    (remainingNanos % 1_000_000L).toInt()
                                )
                            } catch (_: InterruptedException) { break }
                        }
                    } else {
                        try { Thread.sleep(100) }
                        catch (_: InterruptedException) { break }
                    }
                }
            }
            try { NativeEngineBridge.nativeDestroySurface() } catch (_: Throwable) {}
        }, "EllaVulkanRender").apply { start() }
    }

    private fun primitiveName(meshType: Int): String = when(meshType) {
        1 -> "Сфера"
        2 -> "Цилиндр"
        3 -> "Плоскость"
        else -> "Куб"
    }

    private fun addPrimitive(meshType: Int) {
        if (sceneObjects.size >= 256) {
            android.widget.Toast.makeText(this, "Достигнут лимит: 256 объектов", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        beginEdit()
        val id = nextObjectId++
        val index = sceneObjects.size
        val gridSpacing = 1.05f
        val gridX = (((index % 5) - 2) * gridSpacing).coerceIn(-5f, 5f)
        val y = if (meshType == 3) -0.58f else 0f
        val z = if (meshType == 3) 0f else ((((index / 5) % 5) - 2) * gridSpacing).coerceIn(-5f, 5f)
        val x = if (meshType == 3) 0f else gridX
        val scale = if (meshType == 3) 4.0f else 0.42f
        val created = try { NativeEngineBridge.nativeAddObject(id, x, y, z, scale, meshType) } catch (_: Throwable) { false }
        if (!created) {
            endEdit()
            android.widget.Toast.makeText(this, "Не удалось создать объект", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val count = sceneObjects.count { it.meshType == meshType } + 1
        sceneObjects.add(StudioObject(id, "${primitiveName(meshType)} $count", x, y, z, 0f, 0f, 0f, scale, meshType))
        selectSceneObject(id)
        refreshObjectPicker()
        endEdit()
    }

    private fun renameSelectedObject(objectId: Int? = activeObjectId) {
        val selectedId = objectId ?: run {
            android.widget.Toast.makeText(this, "Сначала выбери объект", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val selected = sceneObjects.firstOrNull { it.id == selectedId } ?: return
        val input = android.widget.EditText(this).apply {
            setSingleLine(true)
            setText(selected.name)
            setSelection(text.length)
            hint = "Название объекта"
            filters = arrayOf(android.text.InputFilter.LengthFilter(40))
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("Переименовать объект")
            .setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newName = input.text.toString().trim()
                if (newName.isEmpty()) {
                    input.error = "Название не должно быть пустым"
                    return@setOnClickListener
                }
                if (sceneObjects.any { it.id != selectedId && it.name.equals(newName, ignoreCase = true) }) {
                    input.error = "Такое название уже используется"
                    return@setOnClickListener
                }
                if (newName != selected.name) {
                    beginEdit()
                    selected.name = newName
                    refreshObjectPicker()
                    selectSceneObject(selectedId)
                    endEdit()
                }
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun confirmDeleteSelectedObject(objectId: Int? = activeObjectId) {
        val selectedId = objectId ?: run {
            android.widget.Toast.makeText(this, "Сначала выбери объект", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val selected = sceneObjects.firstOrNull { it.id == selectedId } ?: return
        android.app.AlertDialog.Builder(this)
            .setTitle("Удалить объект?")
            .setMessage("Объект «${selected.name}» будет удалён из сцены. Действие можно отменить.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Удалить") { _, _ -> deleteSelectedObject(selectedId) }
            .show()
    }

    private fun deleteSelectedObject(objectId: Int) {
        val index = sceneObjects.indexOfFirst { it.id == objectId }
        if (index < 0) return
        beginEdit()
        sceneObjects.removeAt(index)
        try { NativeEngineBridge.nativeRemoveObject(objectId) } catch (_: Throwable) {}
        activeObjectId = sceneObjects.getOrNull(index.coerceAtMost(sceneObjects.lastIndex))?.id
        try {
            NativeEngineBridge.nativeSetActiveObject(activeObjectId ?: -1)
            NativeEngineBridge.nativeSetContactObject(-1)
        } catch (_: Throwable) {}
        refreshObjectPicker()
        if (activeObjectId != null) {
            selectSceneObject(activeObjectId!!)
        } else {
            transformSliders.forEach { it.isEnabled = false }
            objectButtons.values.forEach { it.background = rounded(0xff414141.toInt(), 10) }
            refreshInspector()
        }
        endEdit()
        android.widget.Toast.makeText(this, "Объект удалён", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun refreshObjectPicker() {
        val picker = objectPicker ?: return
        picker.removeAllViews()
        objectButtons.clear()
        hierarchyCount?.text = "${sceneObjects.size} объектов"
        sceneObjects.forEachIndexed { index, obj ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(0xff252a31.toInt(), 9)
                setPadding(dp(5), dp(3), dp(5), dp(3))
            }
            val hierarchyPrefix = if (obj.parentPartId != null) "   ↳ " else ""
            val button = label("${index + 1}.  $hierarchyPrefix${obj.name}", 11f, 0xffeeeeee.toInt()).apply {
                gravity = Gravity.CENTER_VERTICAL
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                background = rounded(if (obj.id == activeObjectId) 0xff356b70.toInt() else 0xff414141.toInt(), 7)
                setPadding(dp(10), dp(7), dp(8), dp(7))
                contentDescription = "Выбрать объект ${obj.name}"
                setOnClickListener { selectSceneObject(obj.id) }
            }
            objectButtons[obj.id] = button
            row.addView(button, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(5) })

            val rename = label("✎", 16f, 0xffd5e0e8.toInt()).apply {
                gravity = Gravity.CENTER
                background = rounded(0xff414a55.toInt(), 7)
                contentDescription = "Переименовать ${obj.name}"
                setOnClickListener {
                    selectSceneObject(obj.id)
                    renameSelectedObject(obj.id)
                }
            }
            row.addView(rename, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(4) })

            val delete = label("×", 19f, 0xffffb4a9.toInt()).apply {
                gravity = Gravity.CENTER
                background = rounded(0xff493331.toInt(), 7)
                contentDescription = "Удалить ${obj.name}"
                setOnClickListener {
                    selectSceneObject(obj.id)
                    confirmDeleteSelectedObject(obj.id)
                }
            }
            row.addView(delete, LinearLayout.LayoutParams(dp(34), dp(34)))
            picker.addView(row, LinearLayout.LayoutParams(-1, dp(42)).apply { bottomMargin = dp(4) })
        }
    }

    private fun restoreScene(safeMode: Boolean = false) {
        val raw = getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE).getString("scene", null) ?: return
        try {
            val root = JSONObject(raw)
            val savedVersion = root.optInt("version", 0)
            if (savedVersion !in 1..4) return
            fun number(key: String, fallback: Float, min: Float, max: Float): Float {
                val value = root.optDouble(key, fallback.toDouble()).toFloat()
                return (if (value.isFinite()) value else fallback).coerceIn(min, max)
            }
            cameraYaw = number("cameraYaw", cameraYaw, -100f, 100f)
            cameraPitch = number("cameraPitch", cameraPitch, -1.35f, 1.35f)
            cameraZoom = number("cameraZoom", cameraZoom, 0.15f, 8.0f)
            cameraX = number("cameraX", 0f, -100f, 100f)
            cameraY = number("cameraY", 0f, -100f, 100f)
            cameraZ = number("cameraZ", 0f, -100f, 100f)
            if (savedVersion < 3) setCameraLookAt(cameraX, cameraY, cameraZ, 4.2f / cameraZoom)
            val storedObjects = root.optJSONArray("objects") ?: JSONArray()
            if (root.has("objects")) {
                sceneObjects.clear()
                val restoreLimit = if (safeMode) 128 else 200
                for (index in 0 until minOf(storedObjects.length(), restoreLimit)) {
                    val item = storedObjects.optJSONObject(index) ?: continue
                    val id = item.optInt("id", -1)
                    if (id < 0) continue
                    sceneObjects.add(StudioObject(
                        id, item.optString("name", "Куб " + (id - 100)),
                        item.optDouble("x", 0.0).toFloat().let { if (it.isFinite()) it.coerceIn(-5f, 5f) else 0f },
                        item.optDouble("y", 0.0).toFloat().let { if (it.isFinite()) it.coerceIn(-5f, 5f) else 0f },
                        item.optDouble("z", 0.0).toFloat().let { if (it.isFinite()) it.coerceIn(-5f, 5f) else 0f },
                        item.optDouble("rotationX", 0.0).toFloat().let { if (it.isFinite()) it else 0f },
                        item.optDouble("rotationY", 0.0).toFloat().let { if (it.isFinite()) it else 0f },
                        item.optDouble("rotationZ", 0.0).toFloat().let { if (it.isFinite()) it else 0f },
                        item.optDouble("scale", 0.5).toFloat().let { if (it.isFinite()) it.coerceIn(0.10f, if (safeMode) 1.0f else 4.0f) else 0.5f },
                        item.optInt("meshType", 0).coerceIn(0, 3),
                        if (safeMode) null else parseMeshData(item),
                        if (safeMode) 0 else item.optInt("textureWidth", 0).coerceIn(0,128),
                        if (safeMode) 0 else item.optInt("textureHeight", 0).coerceIn(0,128),
                        if (safeMode) ByteArray(0) else try { Base64.decode(item.optString("textureRgba", ""), Base64.DEFAULT).takeIf { bytes -> bytes.size == item.optInt("textureWidth",0) * item.optInt("textureHeight",0) * 4 && bytes.size <= 128*128*4 } ?: ByteArray(0) } catch (_: Throwable) { ByteArray(0) },
                         item.optString("materialName", "default").take(32),
                         item.optString("assemblyId", "").takeIf { it.isNotBlank() } ?: inferAssemblyId(item.optString("name", "")),
                         semanticPartId = item.optString("semanticPartId", "").takeIf { it.isNotBlank() },
                         semanticRole = item.optString("semanticRole", "part").take(80),
                         parentPartId = item.optString("parentPartId", "").takeIf { it.isNotBlank() },
                         editability = item.optString("editability", "mesh").takeIf { it in setOf("parametric", "mesh", "hybrid") } ?: "mesh",
                         massKg = if (!item.isNull("massKg") && item.has("massKg")) item.optDouble("massKg", Double.NaN).toFloat().takeIf { it.isFinite() && it in 0.000001f..1_000_000f } else null,
                         centerOfMass = item.optJSONArray("centerOfMass")?.takeIf { it.length() == 3 }?.let { values ->
                             (0..2).map { values.optDouble(it, Double.NaN).toFloat() }
                                 .takeIf { coordinates -> coordinates.all { it.isFinite() && it in -1000f..1000f } }
                         },
                         rigDataJson = item.optString("rigDataJson", "").takeIf { it.isNotBlank() && it != "null" },
                         rigBindingIndex = item.optInt("rigBindingIndex", -1).takeIf { it >= 0 },
                          skinningSourceJson = item.optString("skinningSourceJson", "").takeIf { it.isNotBlank() && it != "null" }
                              ?.also { GlbSkinningSourceData.fromJsonString(it) }
                     ))
                }
            }
            // Version 1 scenes predate the editable starter environment.
            if (root.optInt("version", 1) < 2) {
                if (sceneObjects.none { it.id == 1 }) sceneObjects.add(0,
                    StudioObject(1, "Основание сцены", 0f, -0.58f, 0f, 0f, 0f, 0f, 0.7f, 3))
                if (sceneObjects.none { it.id == 2 }) sceneObjects.add(                    StudioObject(2, "Солнце", 3.2f, 3.0f, -3.5f, 0f, 0f, 0f, 0.42f, 1))
            }
            nextObjectId = (sceneObjects.maxOfOrNull { it.id } ?: 103) + 1
            activeObjectId = root.optInt("selectedObjectId", 102).takeIf { id -> sceneObjects.any { it.id == id } }
            activeAssemblyId = sceneObjects.firstOrNull { it.id == activeObjectId }?.assemblyId
            detailEditMode = root.optBoolean("detailEditMode", false) && activeAssemblyId != null
            StudioDiagnostics.record(this, "SCENE RESTORE", "Восстановлено объектов: ${sceneObjects.size}; safeMode=$safeMode; сохранённая сцена не изменялась.", commit = true)
        } catch (error: Throwable) {
            StudioDiagnostics.record(this, "SCENE RESTORE ERROR", error.javaClass.simpleName + ": " + (error.message ?: "ошибка") + "\n" + error.stackTraceToString().take(2400), commit = true)
            // Ignore a damaged or outdated local save and keep the default scene.
        }
    }

    private fun saveScene() {
        if (recoveryMode) {
            StudioDiagnostics.record(this, "RECOVERY", "Автосохранение пропущено: безопасный режим сохраняет исходную сцену без изменений.")
            return
        }
        try {
            val root = JSONObject()
                .put("version", 4)
                .put("savedAtEpochMs", System.currentTimeMillis())
                .put("cameraYaw", cameraYaw.toDouble())
                .put("cameraPitch", cameraPitch.toDouble())
                .put("cameraZoom", cameraZoom.toDouble())
                .put("cameraX", cameraX.toDouble()).put("cameraY", cameraY.toDouble()).put("cameraZ", cameraZ.toDouble())
                .put("selectedObjectId", activeObjectId ?: -1)
                .put("selectedAssemblyId", activeAssemblyId ?: "")
                .put("detailEditMode", detailEditMode)
            val objects = JSONArray()
            sceneObjects.forEach { obj ->
                objects.put(JSONObject()
                    .put("id", obj.id).put("name", obj.name)
                    .put("x", obj.x.toDouble()).put("y", obj.y.toDouble()).put("z", obj.z.toDouble())
                    .put("rotationX", obj.rotationX.toDouble()).put("rotationY", obj.rotationY.toDouble())
                     .put("rotationZ", obj.rotationZ.toDouble()).put("scale", obj.scale.toDouble())
                    .put("meshType", obj.meshType)
                    .put("textureWidth", obj.textureWidth).put("textureHeight", obj.textureHeight)
                    .put("textureRgba", if (obj.textureRgba.isNotEmpty()) Base64.encodeToString(obj.textureRgba, Base64.NO_WRAP) else "")
                    .put("materialName", obj.materialName)
                 .put("assemblyId", obj.assemblyId ?: "")
                    .put("semanticPartId", obj.semanticPartId ?: "")
                    .put("semanticRole", obj.semanticRole)
                    .put("parentPartId", obj.parentPartId ?: "")
                    .put("editability", obj.editability)
                    .put("massKg", obj.massKg ?: JSONObject.NULL)
                    .put("centerOfMass", obj.centerOfMass?.let { values ->
                        JSONArray().apply { values.forEach { put(it) } }
                    } ?: JSONObject.NULL)
                    .put("rigDataJson", obj.rigDataJson ?: JSONObject.NULL)
                    .put("rigBindingIndex", obj.rigBindingIndex ?: JSONObject.NULL)
                    .put("skinningSourceJson", obj.skinningSourceJson ?: JSONObject.NULL)
                    .apply { obj.meshData?.let { mesh ->
                        put("meshData", JSONObject().put("id", mesh.id).put("name", mesh.name)
                            .put("positions", JSONArray(mesh.positions)).put("indices", JSONArray(mesh.indices)).put("normals", JSONArray(mesh.normals)).put("uvs", JSONArray(mesh.uvs)))
                    } })
            }
            root.put("objects", objects)
            getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE).edit()
                .putString("scene", root.toString()).apply()
        } catch (_: Throwable) {
            // Saving must not interrupt viewport interaction or lifecycle callbacks.
        }
    }

    private fun syncSceneToNative() {
        try {
            StudioDiagnostics.record(this, "NATIVE SYNC", "Начало передачи ${sceneObjects.size} объектов в Vulkan; safeMode=$recoveryMode", commit = true)
            NativeEngineBridge.nativeClearScene()
            sceneObjects.forEach { obj ->
                StudioDiagnostics.record(this, "NATIVE OBJECT", "Передача #${obj.id} ${obj.name}; scale=${obj.scale}; mesh=${if (obj.meshData == null) "primitive" else obj.meshData!!.indices.size / 3}", commit = true)
                NativeEngineBridge.nativeAddObject(obj.id, obj.x, obj.y, obj.z, obj.scale, obj.meshType)
                NativeEngineBridge.nativeSetObjectTransform(
                    obj.id, obj.x, obj.y, obj.z, obj.rotationX, obj.rotationY, obj.rotationZ, obj.scale
                )
                if (obj.meshData != null && !uploadMesh(obj)) {
                    throw IllegalStateException("Не удалось передать сетку объекта ${obj.name} в native renderer")
                }
                if (obj.textureRgba.isNotEmpty() && !uploadTexture(obj)) throw IllegalStateException("Не удалось передать текстуру объекта ${obj.name}")
            }
            val lampParts = sceneObjects.filter {
                it.name == "Настольная лампа · абажур" ||
                    it.name == "Настольная лампа · внутренний рассеиватель"
            }
            val shadeColor = getSharedPreferences(EllaStorageIds.scenePreferences, MODE_PRIVATE)
                .getString("lamp_shade_color", "green") ?: "green"
            lampParts.forEach { lamp ->
                val emission = if (lamp.name.endsWith("абажур")) lampShadeEmission(shadeColor)
                    else floatArrayOf(1f, 0.82f, 0.48f)
                NativeEngineBridge.nativeSetObjectEmission(lamp.id, emission[0], emission[1], emission[2], 1.35f)
            }
            if (lampParts.isNotEmpty()) {
                NativeEngineBridge.nativeSetPointLight(0.92f, 0.72f, -0.42f, 1f, 0.78f, 0.48f, 1.35f, true)
            } else {
                NativeEngineBridge.nativeSetPointLight(0f, 0f, 0f, 1f, 1f, 1f, 0f, false)
            }
            NativeEngineBridge.nativeSetCamera(cameraYaw, cameraPitch, cameraZoom)
            NativeEngineBridge.nativeSetCameraPosition(cameraX,cameraY,cameraZ)
            syncNativeSelection()
            StudioDiagnostics.record(this, "NATIVE SYNC", "Передача сцены завершена успешно.", commit = true)
        } catch (error: Throwable) {
            StudioDiagnostics.record(this, "NATIVE SYNC ERROR", error.javaClass.simpleName + ": " + (error.message ?: "ошибка") + "\n" + error.stackTraceToString().take(2400), commit = true)
            // Keep the Activity usable if JNI setup reports a recoverable error.
        }
    }

    private fun captureEditState(): String {
        val root = JSONObject()
            .put("cameraYaw", cameraYaw.toDouble())
            .put("cameraPitch", cameraPitch.toDouble())
            .put("cameraZoom", cameraZoom.toDouble())
            .put("cameraX",cameraX.toDouble()).put("cameraY",cameraY.toDouble()).put("cameraZ",cameraZ.toDouble())
            .put("selectedObjectId", activeObjectId ?: -1)
            .put("selectedAssemblyId", activeAssemblyId ?: "")
            .put("detailEditMode", detailEditMode)
        val objects = JSONArray()
        sceneObjects.forEach { obj ->
            objects.put(JSONObject()
                .put("id", obj.id).put("name", obj.name).put("x", obj.x.toDouble()).put("y", obj.y.toDouble()).put("z", obj.z.toDouble())
                .put("rotationX", obj.rotationX.toDouble()).put("rotationY", obj.rotationY.toDouble())
                .put("rotationZ", obj.rotationZ.toDouble()).put("scale", obj.scale.toDouble())
                .put("meshType", obj.meshType)
                .put("textureWidth", obj.textureWidth).put("textureHeight", obj.textureHeight)
                .put("textureRgba", if (obj.textureRgba.isNotEmpty()) Base64.encodeToString(obj.textureRgba, Base64.NO_WRAP) else "")
                .put("materialName", obj.materialName)
                 .put("assemblyId", obj.assemblyId ?: "")
                .put("semanticPartId", obj.semanticPartId ?: "")
                .put("semanticRole", obj.semanticRole)
                .put("parentPartId", obj.parentPartId ?: "")
                .put("editability", obj.editability)
                .put("massKg", obj.massKg ?: JSONObject.NULL)
                .put("centerOfMass", obj.centerOfMass?.let { values ->
                        JSONArray().apply { values.forEach { put(it) } }
                    } ?: JSONObject.NULL)
                .put("rigDataJson", obj.rigDataJson ?: JSONObject.NULL)
                .put("rigBindingIndex", obj.rigBindingIndex ?: JSONObject.NULL)
                    .put("skinningSourceJson", obj.skinningSourceJson ?: JSONObject.NULL)
                .apply { obj.meshData?.let { mesh ->
                        put("meshData", JSONObject().put("id", mesh.id).put("name", mesh.name)
                            .put("positions", JSONArray(mesh.positions)).put("indices", JSONArray(mesh.indices)).put("normals", JSONArray(mesh.normals)).put("uvs", JSONArray(mesh.uvs)))
                    } })
        }
        return root.put("objects", objects).toString()
    }

    private fun beginEdit() {
        if (editStartState == null) editStartState = captureEditState()
    }

    private fun endEdit() {
        val before = editStartState ?: return
        editStartState = null
        val after = captureEditState()
        if (before == after) return
        undoHistory.add(before)
        // Room assemblies contain many textured parts; keep their undo snapshots bounded.
        val undoLimit = if (sceneObjects.size > 64) 12 else 100
        while (undoHistory.size > undoLimit) undoHistory.removeAt(0)
        redoHistory.clear()
        updateHistoryControls()
        saveScene()
    }

    private fun updateHistoryControls() {
        if (historyButtons.size == 2) {
            historyButtons[0].isEnabled = undoHistory.isNotEmpty()
            historyButtons[1].isEnabled = redoHistory.isNotEmpty()
            historyButtons[0].alpha = if (undoHistory.isNotEmpty()) 1f else 0.35f
            historyButtons[1].alpha = if (redoHistory.isNotEmpty()) 1f else 0.35f
        }
    }

    private fun applyEditState(raw: String) {
        try {
            val root = JSONObject(raw)
            cameraYaw = root.optDouble("cameraYaw", cameraYaw.toDouble()).toFloat()
            cameraPitch = root.optDouble("cameraPitch", cameraPitch.toDouble()).toFloat()
            cameraZoom = root.optDouble("cameraZoom", cameraZoom.toDouble()).toFloat().coerceIn(0.15f,8.0f)
            cameraX = root.optDouble("cameraX", cameraX.toDouble()).toFloat().coerceIn(-100f,100f)
            cameraY = root.optDouble("cameraY", cameraY.toDouble()).toFloat().coerceIn(-100f,100f)
            cameraZ = root.optDouble("cameraZ", cameraZ.toDouble()).toFloat().coerceIn(-100f,100f)
            val objects = root.optJSONArray("objects") ?: JSONArray()
            val restored = mutableListOf<StudioObject>()
            for (index in 0 until objects.length()) {
                val item = objects.optJSONObject(index) ?: continue
                val id = item.optInt("id", -1)
                if (id < 0) continue
                restored.add(StudioObject(
                    id, item.optString("name", "Куб " + (id - 100)),
                    item.optDouble("x", 0.0).toFloat(),
                    item.optDouble("y", 0.0).toFloat(),
                    item.optDouble("z", 0.0).toFloat(),
                    item.optDouble("rotationX", 0.0).toFloat(),
                    item.optDouble("rotationY", 0.0).toFloat(),
                    item.optDouble("rotationZ", 0.0).toFloat(),
                    item.optDouble("scale", 0.5).toFloat(),
                    item.optInt("meshType", 0).coerceIn(0, 3),
                    parseMeshData(item),
                    item.optInt("textureWidth", 0).coerceIn(0,128),
                    item.optInt("textureHeight", 0).coerceIn(0,128),
                    try { Base64.decode(item.optString("textureRgba", ""), Base64.DEFAULT).takeIf { bytes -> bytes.size == item.optInt("textureWidth",0) * item.optInt("textureHeight",0) * 4 && bytes.size <= 128*128*4 } ?: ByteArray(0) } catch (_: Throwable) { ByteArray(0) },
                     item.optString("materialName", "default").take(32),
                     item.optString("assemblyId", "").takeIf { it.isNotBlank() } ?: inferAssemblyId(item.optString("name", "")),
                     item.optString("semanticPartId", "").takeIf { it.isNotBlank() },
                     item.optString("semanticRole", "part").take(80),
                     item.optString("parentPartId", "").takeIf { it.isNotBlank() },
                     item.optString("editability", "mesh").takeIf { it in setOf("parametric", "mesh", "hybrid") } ?: "mesh",
                     if (!item.isNull("massKg") && item.has("massKg")) item.optDouble("massKg", Double.NaN).toFloat().takeIf { it.isFinite() && it > 0f } else null,
                     item.optJSONArray("centerOfMass")?.takeIf { it.length() == 3 }?.let { a ->
                         (0..2).map { a.optDouble(it, Double.NaN).toFloat() }.takeIf { values -> values.all { it.isFinite() } }
                     },
                     item.optString("rigDataJson", "").takeIf { it.isNotBlank() && it != "null" },
                      item.optInt("rigBindingIndex", -1).takeIf { it >= 0 },
                      item.optString("skinningSourceJson", "").takeIf { it.isNotBlank() && it != "null" }
                          ?.also { GlbSkinningSourceData.fromJsonString(it) }
                 ))
            }
            sceneObjects.clear()
            sceneObjects.addAll(restored)
            nextObjectId = maxOf(nextObjectId, (sceneObjects.maxOfOrNull { it.id } ?: 103) + 1)
            activeObjectId = root.optInt("selectedObjectId", -1).takeIf { id -> sceneObjects.any { it.id == id } }
            activeAssemblyId = sceneObjects.firstOrNull { it.id == activeObjectId }?.assemblyId
            detailEditMode = root.optBoolean("detailEditMode", false) && activeAssemblyId != null
            syncSceneToNative()
            refreshObjectPicker()
            refreshInspector()
            refreshMaterialInspector()
            transformSliders.forEach { it.isEnabled = activeObjectId != null }
            activeObjectId?.let { id ->
                val selected = sceneObjects.first { it.id == id }
                if (transformSliders.size == 4) {
                    transformSliders[0].progress = ((selected.x + 5f) * 100f).toInt().coerceIn(0, 1000)
                    transformSliders[1].progress = ((selected.y + 5f) * 100f).toInt().coerceIn(0, 1000)
                    transformSliders[2].progress = Math.toDegrees(selected.rotationY.toDouble()).toInt().coerceIn(0, 360)
                    transformSliders[3].progress = (selected.scale * 100f - 10f).toInt().coerceIn(0, 390)
                }
                try { NativeEngineBridge.nativeSetContactObject(-1) } catch (_: Throwable) {}
            } ?: run {
                try { NativeEngineBridge.nativeSetActiveObject(-1); NativeEngineBridge.nativeSetContactObject(-1) } catch (_: Throwable) {}
            }
            saveScene()
        } catch (_: Throwable) {
            // Keep the current scene intact if a history entry is malformed.
        }
    }

    private fun resetEverything() {
        beginEdit()
        // Reset means a genuinely empty scene, not the old demo layout.
        sceneObjects.clear()
        nextObjectId = 1
        activeObjectId = null
        cameraYaw = 0.55f
        cameraPitch = 0.35f
        cameraZoom = 1.0f
        setCameraLookAt(0f, 0f, 0f, 4.2f / cameraZoom)
        transformAxis = 0
        syncSceneToNative()
        toolsDrawer?.visibility = View.VISIBLE
        toolsToggle?.text = "⌄"
        toolsToggle?.contentDescription = "Свернуть инструменты"
        refreshObjectPicker()
        applyEditState(captureEditState())
        endEdit()
        updateHistoryControls()
        saveScene()
        android.widget.Toast.makeText(this, "Сцена очищена", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun confirmResetEverything() {
        android.app.AlertDialog.Builder(this)
            .setTitle("Сбросить всё?")
            .setMessage("Все объекты будут удалены. После сброса останется пустой чёрный экран. Это действие можно отменить кнопкой «Отменить».")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сбросить") { _, _ -> resetEverything() }
            .show()
    }

    private fun undoEdit() {
        if (undoHistory.isEmpty()) return
        val current = captureEditState()
        val previous = undoHistory.removeAt(undoHistory.lastIndex)
        redoHistory.add(current)
        applyEditState(previous)
        updateHistoryControls()
    }

    private fun redoEdit() {
        if (redoHistory.isEmpty()) return
        val current = captureEditState()
        val next = redoHistory.removeAt(redoHistory.lastIndex)
        undoHistory.add(current)
        applyEditState(next)
        updateHistoryControls()    }

    private fun selectedSceneObject() = sceneObjects.first { it.id == activeObjectId }

    private fun selectionMembers(): List<StudioObject> {
        val selected = sceneObjects.firstOrNull { it.id == activeObjectId } ?: return emptyList()
        return if (!detailEditMode && selected.assemblyId != null) sceneObjects.filter { it.assemblyId == selected.assemblyId } else listOf(selected)
    }

    private fun assemblyMembers(): List<StudioObject> = activeAssemblyId?.let { id -> sceneObjects.filter { it.assemblyId == id } }.orEmpty()

    private fun moveSelectionBy(dx: Float, dy: Float, dz: Float) {
        selectionMembers().forEach { it.x += dx; it.y += dy; it.z += dz }
    }

    private fun moveSelectionAxis(axis: Int, value: Float) {
        val selected = sceneObjects.firstOrNull { it.id == activeObjectId } ?: return
        val current = when (axis) { 0 -> selected.x; 1 -> selected.y; else -> selected.z }
        val delta = value - current
        selectionMembers().forEach { member -> when (axis) { 0 -> member.x += delta; 1 -> member.y += delta; else -> member.z += delta } }
    }

    private fun rotateSelectionTo(axis: Int, value: Float) {
        val selected = sceneObjects.firstOrNull { it.id == activeObjectId } ?: return
        val current = when (axis) { 0 -> selected.rotationX; 1 -> selected.rotationY; else -> selected.rotationZ }
        val delta = value - current
        rotateAndScaleSelection(if (axis == 0) delta else 0f, if (axis == 1) delta else 0f, if (axis == 2) delta else 0f, 1f)
    }

    private fun scaleSelectionTo(value: Float) {
        val selected = sceneObjects.firstOrNull { it.id == activeObjectId } ?: return
        val factor = (value / selected.scale.coerceAtLeast(0.0001f)).coerceIn(0.01f, 100f)
        rotateAndScaleSelection(0f, 0f, 0f, factor)
    }

    private fun rotateAndScaleSelection(dx: Float, dy: Float, dz: Float, scaleFactor: Float) {
        val members = selectionMembers()
        if (members.isEmpty()) return
        val centerX = members.map { it.x }.average().toFloat()
        val centerY = members.map { it.y }.average().toFloat()
        val centerZ = members.map { it.z }.average().toFloat()
        val sx = kotlin.math.sin(dx); val cx = kotlin.math.cos(dx)
        val sy = kotlin.math.sin(dy); val cy = kotlin.math.cos(dy)
        val sz = kotlin.math.sin(dz); val cz = kotlin.math.cos(dz)
        val factor = scaleFactor.coerceIn(0.01f, 100f)
        members.forEach { member ->
            val px = (member.x - centerX) * factor
            val py = (member.y - centerY) * factor
            val pz = (member.z - centerZ) * factor
            val y1 = py * cx - pz * sx; val z1 = py * sx + pz * cx
            val x2 = px * cy + z1 * sy; val z2 = -px * sy + z1 * cy
            member.x = centerX + x2 * cz - y1 * sz
            member.y = centerY + x2 * sz + y1 * cz
            member.z = centerZ + z2
            member.rotationX += dx; member.rotationY += dy; member.rotationZ += dz
            member.scale = (member.scale * factor).coerceIn(0.01f, 10f)
        }
    }

    private fun inferAssemblyId(name: String): String? {
        val prefix = name.substringBefore(" · ", "")
        if (prefix in setOf("Кресло", "Стол", "Игровой стул", "Печатная машинка", "Настольная лампа", "Комната")) return prefix
        if (name == "Корпус клавиатуры" || name == "Пробел" || name.startsWith("Клавиша ")) return "Клавиатура"
        return null
    }

    private fun assemblyDisplayName(id: String?): String = when (id) {
        "Кресло" -> "Кресло"; "Стол" -> "Стол"; "Игровой стул" -> "Игровой стул"
        "Печатная машинка" -> "Печатная машинка"; "Настольная лампа" -> "Настольная лампа"
        "Комната" -> "Комната"; "Клавиатура" -> "Клавиатура"; else -> id ?: "Объект"
    }

    private fun inspectorNumber(value: Float): String =
        "%.2f".format(java.util.Locale.US, value)

    private fun refreshInspector() {
        val selected = sceneObjects.firstOrNull { it.id == activeObjectId }
        inspectorObjectName?.text = selected?.name ?: "Объект не выбран"
        inspectorValueViews.forEach { (key, view) ->
            val value = when (key) {
                "x" -> selected?.x
                "y" -> selected?.y
                "z" -> selected?.z
                "rotationX" -> selected?.rotationX?.let { Math.toDegrees(it.toDouble()).toFloat() }
                "rotationY" -> selected?.rotationY?.let { Math.toDegrees(it.toDouble()).toFloat() }
                "rotationZ" -> selected?.rotationZ?.let { Math.toDegrees(it.toDouble()).toFloat() }
                "scale" -> selected?.scale
                else -> null
            }
            val caption = when (key) {
                "x" -> "X"; "y" -> "Y"; "z" -> "Z"
                "rotationX" -> "X"; "rotationY" -> "Y"; "rotationZ" -> "Z"
                else -> "Единый"
            }
            val suffix = when {
                key.startsWith("rotation") -> "°"
                key == "scale" -> "×"
                else -> ""
            }
            view.text = if (value == null) "$caption  —" else "$caption  " + inspectorNumber(value) + suffix
            view.isEnabled = selected != null
            view.alpha = if (selected != null) 1f else 0.4f
        }
    }

    private fun editInspectorProperty(key: String) {
        val selected = sceneObjects.firstOrNull { it.id == activeObjectId } ?: run {
            android.widget.Toast.makeText(this, "Сначала выбери объект", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val currentValue = when (key) {
            "x" -> selected.x
            "y" -> selected.y
            "z" -> selected.z
            "rotationX" -> Math.toDegrees(selected.rotationX.toDouble()).toFloat()
            "rotationY" -> Math.toDegrees(selected.rotationY.toDouble()).toFloat()
            "rotationZ" -> Math.toDegrees(selected.rotationZ.toDouble()).toFloat()
            "scale" -> selected.scale
            else -> return
        }
        val title = when (key) {
            "x" -> "Положение X"; "y" -> "Положение Y"; "z" -> "Положение Z"
            "rotationX" -> "Вращение X · градусы"
            "rotationY" -> "Вращение Y · градусы"
            "rotationZ" -> "Вращение Z · градусы"
            else -> "Единый масштаб"
        }
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_SIGNED or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
            setText(inspectorNumber(currentValue))
            setSelection(text.length)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Применить") { _, _ ->
                val value = input.text.toString().trim().replace(',', '.').toFloatOrNull()
                if (value == null || !value.isFinite()) {
                    android.widget.Toast.makeText(this, "Введи корректное число", android.widget.Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                beginEdit()
                when (key) {
                    "x" -> moveSelectionAxis(0, value.coerceIn(-100f, 100f))
                    "y" -> moveSelectionAxis(1, value.coerceIn(-100f, 100f))
                    "z" -> moveSelectionAxis(2, value.coerceIn(-100f, 100f))
                    "rotationX" -> rotateSelectionTo(0, Math.toRadians(value.coerceIn(-3600f, 3600f).toDouble()).toFloat())
                    "rotationY" -> rotateSelectionTo(1, Math.toRadians(value.coerceIn(-3600f, 3600f).toDouble()).toFloat())
                    "rotationZ" -> rotateSelectionTo(2, Math.toRadians(value.coerceIn(-3600f, 3600f).toDouble()).toFloat())
                    "scale" -> scaleSelectionTo(value.coerceIn(0.01f, 10f))
                }
                pushObjectTransform()
                selectSceneObject(selected.id)
                endEdit()
            }
            .show()
    }


    private fun buildSelectionPanel(frame: FrameLayout) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xe51a222d.toInt(), 14)
            setPadding(dp(9), dp(10), dp(9), dp(10))
        }
        selectionPanelTitle = label("Объект", 12f, 0xfff2f5f8.toInt()).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { activeObjectId?.let { renameSelectedObject(it) } }
        }
        content.addView(selectionPanelTitle)
        selectionPanelSubtitle = label("Выбери объект", 9f, 0xffaeb9c5.toInt()).apply {
            setPadding(0, dp(3), 0, dp(7))
            maxLines = 2
        }
        content.addView(selectionPanelSubtitle)
        content.addView(label("МАСШТАБ", 9f, 0xff80cbc4.toInt()))
        selectionScaleSlider = SeekBar(this).apply {
            max = 390
            progress = 40
            setPadding(0, 0, 0, 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) { scaleSelectionTo((progress + 10) / 100f); pushObjectTransform() }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { beginEdit() }
                override fun onStopTrackingTouch(seekBar: SeekBar?) { endEdit() }
            })
        }
        content.addView(selectionScaleSlider, LinearLayout.LayoutParams(-1, dp(34)))
        content.addView(label("ПОВОРОТ Y", 9f, 0xff80cbc4.toInt()))
        selectionRotationSlider = SeekBar(this).apply {
            max = 360
            progress = 0
            setPadding(0, 0, 0, 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) { rotateSelectionTo(1, Math.toRadians(progress.toDouble()).toFloat()); pushObjectTransform() }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { beginEdit() }
                override fun onStopTrackingTouch(seekBar: SeekBar?) { endEdit() }
            })
        }
        content.addView(selectionRotationSlider, LinearLayout.LayoutParams(-1, dp(34)))
        content.addView(label("МАТЕРИАЛ", 9f, 0xff80cbc4.toInt()).apply { setPadding(0, dp(7), 0, dp(5)) })
        val swatches = listOf(
            "wood" to 0xff80512f.toInt(), "wall" to 0xff928579.toInt(), "fabric" to 0xff365064.toInt(),
            "metal" to 0xff929ba2.toInt(), "brass" to 0xffc49a50.toInt(), "ivory" to 0xffe6dcc4.toInt(),
            "green" to 0xff287448.toInt(), "red" to 0xffb83a35.toInt(), "blue" to 0xff376cb0.toInt(),
            "white" to 0xffeeeeea.toInt(), "black" to 0xff202020.toInt(), "yellow" to 0xffdfb83e.toInt(),
            "purple" to 0xff8054a7.toInt(), "orange" to 0xffd77a32.toInt(), "pink" to 0xffd985a7.toInt(),
            "brown" to 0xff79503b.toInt(), "gray" to 0xff858585.toInt(), "silver" to 0xffb8c0c6.toInt(),
            "gold" to 0xffd5aa45.toInt(), "teal" to 0xff329b9b.toInt(), "cream" to 0xffd8c8a4.toInt(),
            "glow" to 0xffffe5a0.toInt()
        )
        swatches.chunked(4).forEach { rowItems ->
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(2), 0, dp(2)) }
            rowItems.forEach { (key, color) ->
                val chip = TextView(this).apply {
                    contentDescription = "Предпросмотр материала: " + materialDisplayName(key)
                    background = rounded(color, 7)
                    setOnClickListener { previewSelectedMaterial(key) }
                }
                row.addView(chip, LinearLayout.LayoutParams(0, dp(25), 1f).apply {
                    marginEnd = dp(4); marginStart = dp(1)
                })
            }
            content.addView(row)
        }
        applyDetailMaterialButton = label("Применить на объект", 10f, 0xfff2f5f8.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff356b70.toInt(), 9)
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnClickListener { commitMaterialPreview(false) }
        }
        content.addView(applyDetailMaterialButton, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(7) })
        applyAssemblyMaterialButton = label("Применить на всё", 10f, 0xfff2f5f8.toInt()).apply {
            gravity = Gravity.CENTER
            background = rounded(0xff45515f.toInt(), 9)
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnClickListener { commitMaterialPreview(true) }
        }
        content.addView(applyAssemblyMaterialButton, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(5) })
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            background = rounded(0xe51a222d.toInt(), 14)
            addView(content, FrameLayout.LayoutParams(-1, -2))
            visibility = View.GONE
            elevation = dp(12).toFloat()
        }
        selectionPanel = scroll
        frame.addView(scroll, FrameLayout.LayoutParams(dp(148), -1, Gravity.END).apply {
            topMargin = dp(44); bottomMargin = dp(8); marginEnd = dp(7)
        })
    }

    private fun refreshSelectionPanel() {
        val selected = sceneObjects.firstOrNull { it.id == activeObjectId }
        val panel = selectionPanel ?: return
        if (selected == null || cameraControlMode) {
            panel.visibility = View.GONE
            return
        }
        panel.visibility = View.VISIBLE
        val group = selected.assemblyId
        selectionPanelTitle?.text = if (group != null && !detailEditMode) assemblyDisplayName(group) else selected.name
        val selectionDescription = when {
            detailEditMode && group != null -> "Деталь объекта · " + assemblyDisplayName(group)
            group != null -> "Целый объект · " + sceneObjects.count { it.assemblyId == group } + " деталей · двойной тап для редактирования части"
            else -> "Отдельный объект"
        }
        selectionPanelSubtitle?.text = if (materialPreviewKey != null) selectionDescription + " · предпросмотр: " + materialDisplayName(materialPreviewKey!!) else selectionDescription
        selectionScaleSlider?.progress = ((selected.scale * 100f).toInt() - 10).coerceIn(0, 390)
        selectionRotationSlider?.progress = ((Math.toDegrees(selected.rotationY.toDouble()).toInt() % 360) + 360).rem(360)
        applyDetailMaterialButton?.text = if (detailEditMode) "Применить на «" + selected.name + "»" else "Применить на «" + assemblyDisplayName(group) + "»"
        applyDetailMaterialButton?.isEnabled = materialPreviewKey != null
        applyDetailMaterialButton?.alpha = if (materialPreviewKey != null) 1f else 0.45f
        applyAssemblyMaterialButton?.text = "Применить на всё · " + assemblyDisplayName(group)
        applyAssemblyMaterialButton?.visibility = if (detailEditMode && group != null) View.VISIBLE else View.GONE
        applyAssemblyMaterialButton?.isEnabled = materialPreviewKey != null
        applyAssemblyMaterialButton?.alpha = if (materialPreviewKey != null) 1f else 0.45f
    }

    private fun previewSelectedMaterial(material: String) {
        val selected = sceneObjects.firstOrNull { it.id == activeObjectId } ?: return
        val targets = selectionMembers()
        if (targets.isEmpty() || targets.any { it.meshData != null && it.meshData?.uvs.isNullOrEmpty() }) {
            android.widget.Toast.makeText(this, "Для этой геометрии пока нет UV-развёртки материала", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (materialPreviewKey == null) {
            beginEdit()
            targets.forEach { target ->
                materialPreviewBackups[target.id] = MaterialSnapshot(target.textureWidth, target.textureHeight, target.textureRgba.copyOf(), target.materialName)
            }
        } else {
            restoreMaterialPreviewTextures()
            targets.forEach { target ->
                if (target.id !in materialPreviewBackups) materialPreviewBackups[target.id] =
                    MaterialSnapshot(target.textureWidth, target.textureHeight, target.textureRgba.copyOf(), target.materialName)
            }
        }
        materialPreviewKey = material
        try {
            targets.forEach { target ->
                applyProceduralMaterial(target, material)
                if (!uploadTexture(target)) throw IllegalStateException("Native renderer отклонил материал")
            }
            refreshMaterialInspector()
            refreshSelectionPanel()
        } catch (error: Throwable) {
            cancelMaterialPreview()
            android.widget.Toast.makeText(this, "Предпросмотр не удался: " + (error.message ?: "ошибка"), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun restoreMaterialPreviewTextures() {
        materialPreviewBackups.forEach { (id, backup) ->
            val target = sceneObjects.firstOrNull { it.id == id } ?: return@forEach
            target.textureWidth = backup.width
            target.textureHeight = backup.height
            target.textureRgba = backup.rgba.copyOf()
            target.materialName = backup.name
            runCatching { uploadTexture(target) }
        }
    }

    private fun cancelMaterialPreview() {
        if (materialPreviewKey == null) return
        restoreMaterialPreviewTextures()
        materialPreviewBackups.clear()
        materialPreviewKey = null
        editStartState = null
        refreshMaterialInspector()
        refreshSelectionPanel()
    }

    private fun commitMaterialPreview(applyToAssembly: Boolean) {
        val material = materialPreviewKey ?: run {
            android.widget.Toast.makeText(this, "Сначала выбери материал для предпросмотра", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val targets = if (applyToAssembly && detailEditMode && activeAssemblyId != null) assemblyMembers() else selectionMembers()
        if (targets.isEmpty()) return
        try {
            if (applyToAssembly) {
                restoreMaterialPreviewTextures()
                targets.forEach { target ->
                    if (target.id !in materialPreviewBackups) materialPreviewBackups[target.id] =
                        MaterialSnapshot(target.textureWidth, target.textureHeight, target.textureRgba.copyOf(), target.materialName)
                }
                targets.forEach { target ->
                    applyProceduralMaterial(target, material)
                    if (!uploadTexture(target)) throw IllegalStateException("Не удалось применить материал к " + target.name)
                }
            }
            materialPreviewBackups.clear()
            materialPreviewKey = null
            endEdit()
            refreshMaterialInspector()
            refreshSelectionPanel()
            android.widget.Toast.makeText(this, "Материал применён", android.widget.Toast.LENGTH_SHORT).show()
        } catch (error: Throwable) {
            restoreMaterialPreviewTextures()
            materialPreviewBackups.clear()
            materialPreviewKey = null
            editStartState = null
            refreshMaterialInspector()
            refreshSelectionPanel()
            android.widget.Toast.makeText(this, "Материал не применён: " + (error.message ?: "ошибка"), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshMaterialInspector() {
        val selected = sceneObjects.firstOrNull { it.id == activeObjectId }
        inspectorMaterialName?.text = selected?.let { materialDisplayName(it.materialName) } ?: "Не выбран объект"
        inspectorMaterialName?.alpha = if (selected != null) 1f else 0.45f
    }

    private fun syncNativeSelection() {
        val ids = if (!detailEditMode && activeAssemblyId != null) assemblyMembers().map { it.id }.toIntArray()
            else activeObjectId?.let { intArrayOf(it) } ?: IntArray(0)
        try { NativeEngineBridge.nativeSetActiveObjects(ids) }
        catch (_: Throwable) { try { NativeEngineBridge.nativeSetActiveObject(activeObjectId ?: -1) } catch (_: Throwable) {} }
    }

    private fun selectSceneObject(objectId: Int, detail: Boolean = false) {
        val target = sceneObjects.firstOrNull { it.id == objectId } ?: return
        if (activeObjectId != objectId || detailEditMode != (detail && target.assemblyId != null)) cancelMaterialPreview()
        activeObjectId = objectId
        activeAssemblyId = target.assemblyId
        detailEditMode = detail && target.assemblyId != null
        gizmoOverlay?.visibility = if (cameraControlMode) View.GONE else View.VISIBLE
        gizmoOverlay?.invalidate()
        val selected = selectedSceneObject()
        StudioDiagnostics.record(this, "SELECT", "Выбран объект #" + selected.id + " · " + selected.name + " · scale=" + inspectorNumber(selected.scale))
        refreshInspector()
        refreshMaterialInspector()
        refreshSelectionPanel()
        transformSliders.forEach { it.isEnabled = true }
        syncNativeSelection()
        objectButtons.forEach { (id, button) ->
            button.background = rounded(
                if (id == objectId || (!detailEditMode && activeAssemblyId != null && sceneObjects.firstOrNull { it.id == id }?.assemblyId == activeAssemblyId)) 0xff356b70.toInt() else 0xff414141.toInt(), 10
            )
        }
        if (transformSliders.size == 4) {
            transformSliders[0].progress = ((selected.x + 5f) * 100f).toInt().coerceIn(0, 1000)
            transformSliders[1].progress = ((selected.y + 5f) * 100f).toInt().coerceIn(0, 1000)
            transformSliders[2].progress = Math.toDegrees(selected.rotationY.toDouble()).toInt().coerceIn(0, 360)
            transformSliders[3].progress = (selected.scale * 100f - 10f).toInt().coerceIn(0, 390)
        }
        try {
            NativeEngineBridge.nativeSetObjectTransform(
                selected.id, selected.x, selected.y, selected.z,
                selected.rotationX, selected.rotationY, selected.rotationZ, selected.scale
            )
            // Contact highlighting is transient feedback for an active drag only.
            NativeEngineBridge.nativeSetContactObject(-1)
        } catch (_: Throwable) {}
    }

    private fun clearObjectSelection() {
        cancelMaterialPreview()
        activeObjectId=null
        activeAssemblyId=null
        detailEditMode=false
        refreshInspector()
        refreshMaterialInspector()
        refreshSelectionPanel()
        gizmoOverlay?.visibility = View.GONE
        gizmoOverlay?.invalidate()
        touchStartedOnObject=false
        try { NativeEngineBridge.nativeSetActiveObject(-1); NativeEngineBridge.nativeSetContactObject(-1) } catch (_:Throwable) {}
        objectButtons.forEach { (_,button) -> button.background=rounded(0xff414141.toInt(),10) }
        transformSliders.forEach { it.isEnabled=false }
    }

    /** Half extents in local mesh space; unit primitives retain their native bounds. */
    private fun localHalfExtents(o: StudioObject): FloatArray {
        val positions = o.meshData?.positions
        if (positions != null && positions.size >= 3) {
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var minZ = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            var maxZ = Float.NEGATIVE_INFINITY
            var i = 0
            while (i + 2 < positions.size) {
                val x = positions[i]
                val y = positions[i + 1]
                val z = positions[i + 2]
                minX = minOf(minX, x); minY = minOf(minY, y); minZ = minOf(minZ, z)
                maxX = maxOf(maxX, x); maxY = maxOf(maxY, y); maxZ = maxOf(maxZ, z)
                i += 3
            }
            if (minX.isFinite() && minY.isFinite() && minZ.isFinite()) {
                return floatArrayOf((maxX-minX)*0.5f, (maxY-minY)*0.5f, (maxZ-minZ)*0.5f)
            }
        }
        return when (o.meshType) {
            3 -> floatArrayOf(10f, 0f, 10f) // Studio ground plane
            else -> floatArrayOf(1f, 1f, 1f)
        }
    }

    private fun contactObjectId(moving:StudioObject):Int {
        fun axes(o:StudioObject):Array<FloatArray>{
            val cx=kotlin.math.cos(o.rotationX);val sx=kotlin.math.sin(o.rotationX)
            val cy=kotlin.math.cos(o.rotationY);val sy=kotlin.math.sin(o.rotationY)
            val cz=kotlin.math.cos(o.rotationZ);val sz=kotlin.math.sin(o.rotationZ)
            val m=arrayOf(floatArrayOf(cz*cy,cz*sy*sx-sz*cx,cz*sy*cx+sz*sx),
                floatArrayOf(sz*cy,sz*sy*sx+cz*cx,sz*sy*cx-cz*sx),floatArrayOf(-sy,cy*sx,cy*cx))
            return Array(3){col->FloatArray(3){row->m[row][col]}}
        }
        fun dot(a:FloatArray,b:FloatArray)=a[0]*b[0]+a[1]*b[1]+a[2]*b[2]
        fun cross(a:FloatArray,b:FloatArray)=floatArrayOf(a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0])
        var bestId=-1;var bestGap=Float.POSITIVE_INFINITY
        for(other in sceneObjects){
            if(other.id==moving.id || (!detailEditMode && activeAssemblyId != null && other.assemblyId == activeAssemblyId))continue
            val a=axes(moving);val b=axes(other)
            val delta=floatArrayOf(moving.x-other.x,moving.y-other.y,moving.z-other.z)
            val tests=mutableListOf<FloatArray>();tests.addAll(a);tests.addAll(b)
            for(i in 0..2)for(j in 0..2)tests.add(cross(a[i],b[j]))
            var minOverlap=Float.POSITIVE_INFINITY
            var hasSeparatedAxis=false
            var largestAxisGap=0f
            val ea=localHalfExtents(moving);val eb=localHalfExtents(other)
            for(raw in tests){
                val len=sqrt(dot(raw,raw));if(len<1e-5f)continue
                val n=floatArrayOf(raw[0]/len,raw[1]/len,raw[2]/len)
                val ra=moving.scale*(ea[0]*kotlin.math.abs(dot(n,a[0]))+ea[1]*kotlin.math.abs(dot(n,a[1]))+ea[2]*kotlin.math.abs(dot(n,a[2])))
                val rb=other.scale*(eb[0]*kotlin.math.abs(dot(n,b[0]))+eb[1]*kotlin.math.abs(dot(n,b[1]))+eb[2]*kotlin.math.abs(dot(n,b[2])))
                val overlap=ra+rb-kotlin.math.abs(dot(delta,n))
                minOverlap=minOf(minOverlap,overlap)
                if(overlap<0f){
                    hasSeparatedAxis=true
                    largestAxisGap=maxOf(largestAxisGap,-overlap)
                }
            }
            // A diagonal gap must be small on every separating axis, not just one.
            val isNearContact=if(hasSeparatedAxis) largestAxisGap<=0.012f else minOverlap<=0.012f
            val gap=if(hasSeparatedAxis) largestAxisGap else -minOverlap
            if(isNearContact&&gap<bestGap){bestGap=gap;bestId=other.id}
        }
        return bestId
    }

    private fun resolveSceneCollisions(moving: StudioObject) {
        fun axes(o:StudioObject):Array<FloatArray>{
            val cx=kotlin.math.cos(o.rotationX);val sx=kotlin.math.sin(o.rotationX)
            val cy=kotlin.math.cos(o.rotationY);val sy=kotlin.math.sin(o.rotationY)
            val cz=kotlin.math.cos(o.rotationZ);val sz=kotlin.math.sin(o.rotationZ)
            val m=arrayOf(floatArrayOf(cz*cy,cz*sy*sx-sz*cx,cz*sy*cx+sz*sx),
                floatArrayOf(sz*cy,sz*sy*sx+cz*cx,sz*sy*cx-cz*sx),floatArrayOf(-sy,cy*sx,cy*cx))
            return Array(3){col->FloatArray(3){row->m[row][col]}}
        }
        fun dot(a:FloatArray,b:FloatArray)=a[0]*b[0]+a[1]*b[1]+a[2]*b[2]
        fun cross(a:FloatArray,b:FloatArray)=floatArrayOf(a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0])
        repeat(12){
            var corrected=false
            for(other in sceneObjects){
                if(other.id==moving.id)continue
                val a=axes(moving);val b=axes(other)
                val delta=floatArrayOf(moving.x-other.x,moving.y-other.y,moving.z-other.z)
                val tests=mutableListOf<FloatArray>();tests.addAll(a);tests.addAll(b)
                for(i in 0..2)for(j in 0..2)tests.add(cross(a[i],b[j]))
                var min=Float.POSITIVE_INFINITY;var best:FloatArray?=null;var separated=false
                val ea=localHalfExtents(moving);val eb=localHalfExtents(other)
                for(raw in tests){
                    val len=sqrt(dot(raw,raw));if(len<1e-5f)continue
                    val n=floatArrayOf(raw[0]/len,raw[1]/len,raw[2]/len)
                    val ra=moving.scale*(ea[0]*kotlin.math.abs(dot(n,a[0]))+ea[1]*kotlin.math.abs(dot(n,a[1]))+ea[2]*kotlin.math.abs(dot(n,a[2])))
                    val rb=other.scale*(eb[0]*kotlin.math.abs(dot(n,b[0]))+eb[1]*kotlin.math.abs(dot(n,b[1]))+eb[2]*kotlin.math.abs(dot(n,b[2])))
                    val signed=dot(delta,n);val overlap=ra+rb-kotlin.math.abs(signed)
                    if(overlap<=0f){separated=true;break}
                    if(overlap<min){min=overlap;val sign=if(signed>=0f)1f else -1f;best=floatArrayOf(n[0]*sign,n[1]*sign,n[2]*sign)}
                }
                if(!separated&&best!=null){
                    val n=best!!;val d=min+0.003f
                    moving.x=(moving.x+n[0]*d).coerceIn(-5f,5f)
                    moving.y=(moving.y+n[1]*d).coerceIn(-5f,5f)
                    moving.z=(moving.z+n[2]*d).coerceIn(-5f,5f);corrected=true
                }
            }
            if(!corrected)return
        }
    }

    private fun pushObjectTransform(showContactHighlight: Boolean = false) {
        val selected = sceneObjects.firstOrNull { it.id==activeObjectId } ?: return
        if (detailEditMode || activeAssemblyId == null) resolveSceneCollisions(selected)
        refreshInspector()
        val now = System.currentTimeMillis()
        val snapshot = String.format(java.util.Locale.US,
            "#%d %s · pos=(%.3f, %.3f, %.3f) · rot=(%.1f, %.1f, %.1f)° · scale=%.3f",
            selected.id, selected.name, selected.x, selected.y, selected.z,
            Math.toDegrees(selected.rotationX.toDouble()), Math.toDegrees(selected.rotationY.toDouble()),
            Math.toDegrees(selected.rotationZ.toDouble()), selected.scale)
        val previousSnapshot = diagnosticTransformSnapshots[selected.id]
        val previousScale = diagnosticTransformScales[selected.id]
        val lastLoggedAt = diagnosticTransformTimes[selected.id] ?: 0L
        val scaleDelta = if (previousScale == null) Float.POSITIVE_INFINITY else kotlin.math.abs(selected.scale - previousScale)
        if (snapshot != previousSnapshot && (previousSnapshot == null || scaleDelta >= 0.025f || now - lastLoggedAt >= 900L)) {
            StudioDiagnostics.record(this, "TRANSFORM", snapshot)
            diagnosticTransformSnapshots[selected.id] = snapshot
            diagnosticTransformScales[selected.id] = selected.scale
            diagnosticTransformTimes[selected.id] = now
        }
        selectionMembers().forEach { member ->
            try {
                NativeEngineBridge.nativeSetObjectTransform(
                    member.id, member.x, member.y, member.z, member.rotationX, member.rotationY, member.rotationZ, member.scale
                )
            } catch (error: Throwable) {
                StudioDiagnostics.record(this, "JNI ERROR", "nativeSetObjectTransform для #" + member.id + ": " +
                    error.javaClass.simpleName + ": " + (error.message ?: "без подробностей"))
            }
        }
        refreshSelectionPanel()
        try { NativeEngineBridge.nativeSetContactObject(if (showContactHighlight) contactObjectId(selected) else -1) } catch (_:Throwable) {}
        gizmoOverlay?.invalidate()
        if (transformSliders.size == 4 && activeObjectId!=null) {
            val xProgress = ((selected.x + 5f) * 100f).toInt().coerceIn(0, 1000)
            if (transformSliders[0].progress != xProgress) transformSliders[0].progress = xProgress
            val yProgress = ((selected.y + 5f) * 100f).toInt().coerceIn(0, 1000)
            if (transformSliders[1].progress != yProgress) transformSliders[1].progress = yProgress
        }
    }

    private fun stopRenderer() {
        running = false
        val thread = renderThread
        if (thread != null && thread !== Thread.currentThread()) {
            thread.interrupt()
            try { thread.join(2000) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
        renderThread = null
    }

    override fun onPause() {
        StudioDiagnostics.record(this, "LIFECYCLE", "Studio onPause · объектов: " + sceneObjects.size)
        saveScene()
        stopRenderer()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::surfaceView.isInitialized && surfaceView.holder.surface.isValid && surfaceReady)
            startRenderer(surfaceView.holder)
    }

    override fun onDestroy() {
        StudioDiagnostics.record(this, "LIFECYCLE", "Studio onDestroy · объектов: " + sceneObjects.size)
        if (!recoveryMode) saveScene()
        stopRenderer()
        super.onDestroy()
    }
}
