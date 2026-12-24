package com.ashen.ai

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color

/**
 * Native Studio viewport with a Vulkan swapchain and first triangle draw pipeline.
 */
class EngineStudioActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var surfaceView: SurfaceView
    private lateinit var status: TextView
    @Volatile private var renderThread: Thread? = null
    @Volatile private var running = false
    @Volatile private var surfaceReady = false
    private var surfaceWidth = 0
    private var surfaceHeight = 0

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(13, 17, 25)
        window.navigationBarColor = Color.rgb(13, 17, 25)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(13, 17, 25))
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "ASHEN ENGINE  /  STUDIO"
            textSize = 17f
            setTextColor(Color.rgb(232, 210, 170))
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        top.addView(TextView(this).apply {
            text = "ГОТОВО"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-2, dp(44)))
        root.addView(top)

        status = TextView(this).apply {
            text = "Vulkan: ожидание Android Surface"
            textSize = 11f
            setTextColor(Color.rgb(155, 166, 184))
            setPadding(0, dp(4), 0, dp(10))
        }
        root.addView(status)

        surfaceView = SurfaceView(this).apply {
            setBackgroundColor(Color.rgb(9, 12, 18))
            holder.addCallback(this@EngineStudioActivity)
        }
        root.addView(surfaceView, LinearLayout.LayoutParams(-1, 0, 1f))

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(Color.rgb(25, 32, 44))
        }
        panel.addView(TextView(this).apply {
            text = "VIEWPORT  ·  VULKAN"
            textSize = 12f
            setTextColor(Color.rgb(232, 210, 170))
        })
        panel.addView(TextView(this).apply {
            text = "Vulkan draw pipeline  •  SPIR-V shaders  •  vertex buffer\nСледующий этап: 3D mesh, depth buffer и камера."
            textSize = 12f
            setTextColor(Color.rgb(190, 198, 211))
            setPadding(0, dp(6), 0, 0)
        })
        root.addView(panel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        setContentView(root)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        surfaceWidth = holder.surfaceFrame.width()
        surfaceHeight = holder.surfaceFrame.height()
        startRenderer(holder)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val resized = surfaceWidth != 0 && surfaceHeight != 0 &&
            (surfaceWidth != width || surfaceHeight != height)
        surfaceWidth = width
        surfaceHeight = height
        if (surfaceReady && (resized || renderThread?.isAlive != true)) startRenderer(holder)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        surfaceWidth = 0
        surfaceHeight = 0
        stopRenderer()
    }

    private fun startRenderer(holder: SurfaceHolder) {
        stopRenderer()
        running = true
        val surface = holder.surface
        renderThread = Thread({
            val created = try { NativeEngineBridge.nativeCreateSurface(surface) } catch (_: Throwable) { false }
            runOnUiThread {
                status.text = try { NativeEngineBridge.nativeGetStatus() }
                    catch (_: Throwable) { if (created) "Vulkan: renderer создан" else "Ошибка инициализации Vulkan" }
            }
            if (created) {
                var firstFramePresented = false
                var lastStatusUpdate = 0L
                while (running && surfaceReady && surface.isValid) {
                    val frameOk = try { NativeEngineBridge.nativeRenderFrame() } catch (_: Throwable) { false }
                    if (frameOk && !firstFramePresented) firstFramePresented = true
                    val now = System.currentTimeMillis()
                    if (now - lastStatusUpdate >= 500L) {
                        lastStatusUpdate = now
                        val nativeStatus = try { NativeEngineBridge.nativeGetStatus() }
                            catch (_: Throwable) { "Не удалось получить native Vulkan status" }
                        runOnUiThread { status.text = nativeStatus }
                    }
                    try { Thread.sleep(if (frameOk) 16 else 100) } catch (_: InterruptedException) { break }
                }
            }
            try { NativeEngineBridge.nativeDestroySurface() } catch (_: Throwable) {}
        }, "AshenVulkanRender").apply { start() }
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
        stopRenderer()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::surfaceView.isInitialized && surfaceView.holder.surface.isValid && surfaceReady) {
            startRenderer(surfaceView.holder)
        }
    }

    override fun onDestroy() {
        stopRenderer()
        super.onDestroy()
    }
}
