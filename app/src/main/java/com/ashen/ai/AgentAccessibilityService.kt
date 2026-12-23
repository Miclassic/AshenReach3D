package com.ashen.ai

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class AgentAccessibilityService : AccessibilityService() {
    companion object { @Volatile var instance: AgentAccessibilityService? = null }
    override fun onServiceConnected() { super.onServiceConnected(); instance = this }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun openApp(packageName: String, appName: String = ""): Boolean {
        return try {
            // First try an exact Android package ID, if the model supplied one.
            var resolvedPackage = packageName.takeIf { it.isNotBlank() && packageManager.getLaunchIntentForPackage(it) != null }

            // Otherwise resolve the human-readable app name against installed launcher apps.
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
        val target = if (focused?.isEditable == true && focused.isEnabled) {
            focused
        } else {
            findEditableNode(root)
        } ?: return false
        if (!target.isFocused) target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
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
