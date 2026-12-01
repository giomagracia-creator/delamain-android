package com.delamain.ops.bridge

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class DelamainAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (PolicyEngine.isPackageBlocked(pkg)) {
            latestScreenPackage = "BLOCKED_SENSITIVE_APP"
            latestScreenSummary = ""
            return
        }
        latestScreenPackage = pkg
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
    }

    fun captureVisibleText(maxChars: Int = 1800): String {
        val root = rootInActiveWindow ?: return ""
        val pkg = root.packageName?.toString().orEmpty()
        if (PolicyEngine.isPackageBlocked(pkg)) {
            return "[Blocked: sensitive app]"
        }
        val sb = StringBuilder()
        collectText(root, sb, maxChars)
        latestScreenSummary = sb.toString().trim()
        return latestScreenSummary
    }

    fun tryPasteIntoFirstInput(textToInsert: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        if (PolicyEngine.isPackageBlocked(pkg)) return false

        val editable = findFirstEditable(root) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, textToInsert)
        }
        return editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun collectText(node: AccessibilityNodeInfo?, out: StringBuilder, maxChars: Int) {
        if (node == null || out.length >= maxChars) return
        val txt = node.text?.toString()?.trim()
        if (!txt.isNullOrEmpty()) {
            out.append(txt).append('\n')
        }
        for (i in 0 until node.childCount) {
            if (out.length >= maxChars) break
            collectText(node.getChild(i), out, maxChars)
        }
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    companion object {
        @Volatile
        var instance: DelamainAccessibilityService? = null
            private set

        @Volatile
        var latestScreenPackage: String = ""
            private set

        @Volatile
        var latestScreenSummary: String = ""
            private set

        val isConnected: Boolean
            get() = instance != null
    }
}
