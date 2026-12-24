package com.ashen.ai

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView

class AgentAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: AgentAccessibilityService? = null
        @Volatile var pendingScreenCapture: Bitmap? = null
    }

    private var windowManager: WindowManager? = null
    private var captureButton: TextView? = null
    @Volatile private var captureInProgress = false
    @Volatile private var lastCaptureStartedAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        showCaptureButton()
    }

    override fun onDestroy() {
        removeCaptureButton()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) removeCaptureButton() else showCaptureButton()
    }

    override fun onInterrupt() {}

    private fun showCaptureButton() {
        if (Build.VERSION.SDK_INT < 30 || captureButton != null || captureInProgress) return
        val wm = windowManager ?: return
        val button = TextView(this).apply {
            text = "↗  В Ashen"
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(18, 12, 18, 12)
            background = GradientDrawable().apply {
                setColor(Color.rgb(28, 32, 42))
                cornerRadius = 48f
                setStroke(2, Color.rgb(221, 185, 112))
            }
            elevation = 12f
            contentDescription = "Снять экран и отправить график в Ashen AI"
            setOnClickListener { captureCurrentScreen() }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 14
            y = 150
        }
        try {
            wm.addView(button, params)
            captureButton = button
        } catch (_: Exception) { captureButton = null }
    }

    private fun removeCaptureButton() {
        val button = captureButton ?: return
        try { windowManager?.removeView(button) } catch (_: Exception) {}
        captureButton = null
    }

    @Suppress("DEPRECATION")
    private fun captureCurrentScreen() {
        if (Build.VERSION.SDK_INT < 30 || captureInProgress) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastCaptureStartedAt < 2500L) return
        captureInProgress = true
        lastCaptureStartedAt = now
        val button = captureButton
        button?.apply { isEnabled = false; alpha = 0.65f; text = "Сканирую…" }
        removeCaptureButton()
        try {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        try {
                            val hardware = result.hardwareBuffer
                            val wrapped = Bitmap.wrapHardwareBuffer(hardware, result.colorSpace)
                            val bitmap = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            wrapped?.let { if (it !== bitmap) it.recycle() }
                            hardware.close()
                            if (bitmap == null) {
                                captureInProgress = false
                                showCaptureButton()
                                return
                            }
                            pendingScreenCapture?.recycle()
                            pendingScreenCapture = bitmap
                            val launch = Intent(this@AgentAccessibilityService, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra("visual_analysis", true)
                            }
                            startActivity(launch)
                        } catch (_: Exception) {
                            captureInProgress = false
                            showCaptureButton()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        captureInProgress = false
                        showCaptureButton()
                    }
                }
            )
        } catch (_: Exception) {
            captureInProgress = false
            showCaptureButton()
        }
    }

    fun onCaptureConsumed() { captureInProgress = false }

    fun openApp(packageName: String, appName: String = ""): Boolean {
        return try {
            var resolvedPackage = packageName.takeIf { it.isNotBlank() && packageManager.getLaunchIntentForPackage(it) != null }
            if (resolvedPackage == null) {
                val query = (appName.ifBlank { packageName }).trim()
                if (query.isBlank()) return false
                val apps = packageManager.getInstalledApplications(0)
                val matches = apps.mapNotNull { info ->
                    val launchIntent = packageManager.getLaunchIntentForPackage(info.packageName) ?: return@mapNotNull null
                    val label = packageManager.getApplicationLabel(info).toString()
                    val exact = label.equals(query, ignoreCase = true)
                    val contains = label.contains(query, ignoreCase = true) || query.contains(label, ignoreCase = true)
                    if (exact || contains) Triple(info.packageName, label, exact) else null
                }.sortedWith(compareByDescending<Triple<String, String, Boolean>> { it.third }.thenBy { it.second.length })
                resolvedPackage = matches.firstOrNull()?.first
            }
            val target = resolvedPackage ?: return false
            val launch = packageManager.getLaunchIntentForPackage(target) ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
            true
        } catch (_: Exception) { false }
    }

    fun inputText(value: String): Boolean {
        if (value.isEmpty()) return false
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val target = if (focused?.isEditable == true && focused.isEnabled) focused else findEditableNode(root) ?: return false
        if (!target.isFocused) target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findEditableNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isEnabled) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findEditableNode(child)
            if (found != null) return found
        }
        return null
    }

    fun clickText(target: String): Boolean {
        if (target.isBlank()) return false
        val root = rootInActiveWindow ?: return false
        val nodes = root.findAccessibilityNodeInfosByText(target)
        for (node in nodes) {
            if (node.isClickable && node.isEnabled) return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            var parent = node.parent
            while (parent != null) {
                if (parent.isClickable && parent.isEnabled) return parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                parent = parent.parent
            }
        }
        return false
    }

    fun scroll(direction: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val action = if (direction.equals("up", true)) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        return root.performAction(action)
    }
}
