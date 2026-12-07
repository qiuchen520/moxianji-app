package com.moxianji.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.Base64
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

class AgentAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AgentAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    /* ---------- 手势 ---------- */

    fun tap(x: Float, y: Float): String {
        return try {
            val p = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(p, 0, 60)
            val g = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(g, null, null)
            "ok"
        } catch (e: Exception) { "exception" }
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, duration: Int): String {
        return try {
            val p = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
            val d = duration.coerceIn(80, 3000).toLong()
            val stroke = GestureDescription.StrokeDescription(p, 0, d)
            val g = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(g, null, null)
            "ok"
        } catch (e: Exception) { "exception" }
    }

    /* ---------- 输入 ---------- */

    private fun findEditable(node: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        node ?: return null
        if (depth > 20) return null
        try {
            if (node.isEditable || node.className?.toString()?.contains("EditText") == true) return node
            for (i in 0 until node.childCount) {
                val c = findEditable(node.getChild(i), depth + 1)
                if (c != null) return c
            }
        } catch (e: Exception) {}
        return null
    }

    fun inputText(text: String): String {
        return try {
            val target = findEditable(rootInActiveWindow) ?: return "no_focus"
            val args = android.os.Bundle()
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (ok) "ok" else "fail"
        } catch (e: Exception) { "exception" }
    }

    fun inputAt(text: String, x: Float, y: Float): String {
        tap(x, y)
        Thread.sleep(160)
        return inputText(text)
    }

    /* ---------- 导航 ---------- */

    fun globalBack(): String = try {
        performGlobalAction(GLOBAL_ACTION_BACK); "ok"
    } catch (e: Exception) { "exception" }

    fun globalHome(): String = try {
        performGlobalAction(GLOBAL_ACTION_HOME); "ok"
    } catch (e: Exception) { "exception" }

    /* ---------- 应用信息 ---------- */

    fun currentApp(): String = try {
        val root = rootInActiveWindow
        root?.packageName?.toString() ?: ""
    } catch (e: Exception) { "" }

    fun windowPackages(): String = try {
        val arr = JSONArray()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            windows?.forEach { w ->
                try {
                    val p = w.root?.packageName?.toString()
                    if (!p.isNullOrEmpty()) arr.put(p)
                } catch (e: Exception) {}
            }
        }
        arr.toString()
    } catch (e: Exception) { "[]" }

    fun findPackage(name: String): String {
        return try {
            val pm = packageManager
            val q = name.trim().lowercase()
            // 1) 先按包名匹配
            val byPkg = pm.getInstalledApplications(PackageManager.GET_META_DATA).firstOrNull {
                it.packageName.lowercase() == q || it.packageName.lowercase().endsWith(".$q")
            }
            if (byPkg != null) return byPkg.packageName
            // 2) 再按显示名匹配
            val byLabel = pm.getInstalledApplications(PackageManager.GET_META_DATA).firstOrNull {
                try { pm.getApplicationLabel(it).toString().lowercase().contains(q) } catch (e: Exception) { false }
            }
            byLabel?.packageName ?: ""
        } catch (e: Exception) { "" }
    }

    fun appLabel(pkg: String): String = try {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { "" }

    fun launch(pkg: String): String {
        return try {
            val i = packageManager.getLaunchIntentForPackage(pkg) ?: return "launch_fail"
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
            "ok"
        } catch (e: Exception) { "launch_fail" }
    }

    /* ---------- 屏幕结构 ---------- */

    fun dumpTree(): String {
        return try {
            val root = rootInActiveWindow ?: return "[]"
            val arr = JSONArray()
            walk(root, arr, 0)
            arr.toString()
        } catch (e: Exception) { "[]" }
    }

    private fun walk(node: AccessibilityNodeInfo?, arr: JSONArray, depth: Int) {
        node ?: return
        if (depth > 24 || arr.length() > 1200) return
        try {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val o = JSONObject()
            val t = node.text?.toString()?.take(120) ?: ""
            val d = node.contentDescription?.toString()?.take(120) ?: ""
            if (t.isNotEmpty() || d.isNotEmpty() || node.isClickable) {
                o.put("cls", node.className?.toString() ?: "")
                if (t.isNotEmpty()) o.put("text", t)
                if (d.isNotEmpty()) o.put("desc", d)
                if (node.isClickable) o.put("clickable", true)
                if (node.isEditable) o.put("editable", true)
                o.put("x", bounds.left)
                o.put("y", bounds.top)
                o.put("w", bounds.width())
                o.put("h", bounds.height())
                arr.put(o)
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), arr, depth + 1)
        } catch (e: Exception) {}
    }

    /* ---------- 截屏 ---------- */

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    fun captureApi30(cb: (String) -> Unit) {
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        try {
                            val bmp = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                            val out = ByteArrayOutputStream()
                            bmp?.compress(Bitmap.CompressFormat.JPEG, 70, out)
                            result.hardwareBuffer.close()
                            cb(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                        } catch (e: Exception) { cb("") }
                    }
                    override fun onFailure(errorCode: Int) { cb("") }
                })
        } catch (e: Exception) { cb("") }
    }

    fun capture(cb: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) { cb(""); return }
        captureApi30(cb)
    }
}
