package com.aifei.agent.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Base64
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.aifei.agent.hardware.InputDriver
import com.aifei.agent.model.ScreenSnapshot
import com.aifei.agent.model.UiNodeSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlin.math.roundToInt

class AiFeiAccessibilityService : AccessibilityService(), InputDriver {

    override val name: String = "Android 无障碍驱动"

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Events drive real-time window freshness; active loop pulls fresh tree & screenshot.
    }

    override fun onInterrupt() {
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    override suspend fun isReady(): Boolean = true

    override suspend fun captureScreen(): ScreenSnapshot? {
        val (width, height) = getScreenDimensions()
        val jpegBase64 = captureScreenshotBase64() ?: return null
        val nodes = mutableListOf<UiNodeSummary>()
        val corpus = StringBuilder()
        var pkg = "unknown"

        val root = rootInActiveWindow
        if (root != null) {
            pkg = root.packageName?.toString().orEmpty().ifBlank { "unknown" }
            collectNodes(root, width, height, nodes, corpus)
            @Suppress("DEPRECATION")
            root.recycle()
        }

        return ScreenSnapshot(
            packageName = pkg,
            screenWidth = width,
            screenHeight = height,
            jpegBase64 = jpegBase64,
            uiNodes = nodes,
            screenTextCorpus = corpus.toString()
        )
    }

    override suspend fun tap(nx: Int, ny: Int): Boolean {
        val (x, y) = toPixel(nx, ny)
        return dispatchStroke(x, y, x, y, 70L)
    }

    override suspend fun longPress(nx: Int, ny: Int): Boolean {
        val (x, y) = toPixel(nx, ny)
        return dispatchStroke(x, y, x, y, 650L)
    }

    override suspend fun swipe(nx1: Int, ny1: Int, nx2: Int, ny2: Int, durationMs: Long): Boolean {
        val (x1, y1) = toPixel(nx1, ny1)
        val (x2, y2) = toPixel(nx2, ny2)
        return dispatchStroke(x1, y1, x2, y2, durationMs.coerceIn(120L, 2000L))
    }

    override suspend fun inputText(nx: Int, ny: Int, text: String): Boolean {
        val (px, py) = toPixel(nx, ny)
        val root = rootInActiveWindow
        if (root != null) {
            try {
                val target = findEditableNear(root, px, py)
                if (target != null) {
                    target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val args = Bundle().apply {
                        putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                            text
                        )
                    }
                    val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    if (ok) return true
                }
            } finally {
                @Suppress("DEPRECATION")
                root.recycle()
            }
        }

        // Fallback: tap target box, focus, then set text on newly focused node.
        tap(nx, ny)
        delay(350L)
        val rootAfterTap = rootInActiveWindow ?: return false
        return try {
            val focused = rootAfterTap.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: findEditableNear(rootAfterTap, px, py)
                ?: return false
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } finally {
            @Suppress("DEPRECATION")
            rootAfterTap.recycle()
        }
    }

    override suspend fun pressBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    override suspend fun pressHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    override suspend fun pressRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    override suspend fun openApp(appQuery: String): Boolean {
        val query = appQuery.trim()
        if (query.isBlank()) return false

        KNOWN_PACKAGES[query]?.let { pkg ->
            packageManager.getLaunchIntentForPackage(pkg)?.let { intent ->
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return true
            }
        }

        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val infos = packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        val matched = infos.firstOrNull { info ->
            val label = info.loadLabel(packageManager).toString()
            val pkg = info.activityInfo?.packageName.orEmpty()
            label.contains(query, ignoreCase = true) ||
                query.contains(label, ignoreCase = true) && label.isNotBlank() ||
                pkg.equals(query, ignoreCase = true)
        } ?: return false

        val launch = packageManager.getLaunchIntentForPackage(matched.activityInfo.packageName)
            ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        return true
    }

    private fun toPixel(nx: Int, ny: Int): Pair<Float, Float> {
        val (w, h) = getScreenDimensions()
        val x = (nx.coerceIn(0, 1000) / 1000f) * w
        val y = (ny.coerceIn(0, 1000) / 1000f) * h
        return x.coerceIn(1f, (w - 1).toFloat()) to y.coerceIn(1f, (h - 1).toFloat())
    }

    private fun getScreenDimensions(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val bounds = wm.currentWindowMetrics.bounds
        if (bounds.width() > 0 && bounds.height() > 0) {
            return bounds.width() to bounds.height()
        }
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return dm.widthPixels.coerceAtLeast(1080) to dm.heightPixels.coerceAtLeast(1920)
    }

    private suspend fun dispatchStroke(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long
    ): Boolean = suspendCancellableCoroutine { cont ->
        val path = Path().apply {
            moveTo(x1, y1)
            if (x1 != x2 || y1 != y2) {
                lineTo(x2, y2)
            }
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null
        )
        if (!accepted && cont.isActive) {
            cont.resume(false)
        }
    }

    private suspend fun captureScreenshotBase64(): String? {
        val bitmap: Bitmap = suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val buffer = screenshot.hardwareBuffer
                        val colorSpace: ColorSpace = screenshot.colorSpace
                        val hwBitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                        val soft = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                        hwBitmap?.recycle()
                        buffer.close()
                        if (cont.isActive) cont.resume(soft)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        } ?: return null

        return withContext(Dispatchers.Default) {
            try {
                val maxWidth = 720
                val scaled = if (bitmap.width > maxWidth) {
                    val ratio = maxWidth.toFloat() / bitmap.width.toFloat()
                    val targetH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(bitmap, maxWidth, targetH, true)
                } else {
                    bitmap
                }
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
                if (scaled !== bitmap) scaled.recycle()
                bitmap.recycle()
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            } catch (_: Throwable) {
                bitmap.recycle()
                null
            }
        }
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int,
        out: MutableList<UiNodeSummary>,
        corpus: StringBuilder
    ) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val rawText = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val hint = node.hintText?.toString()?.trim().orEmpty()
        val label = listOf(rawText, desc, hint).firstOrNull { it.isNotBlank() }.orEmpty()

        if (label.isNotBlank()) {
            corpus.append(label).append(' ')
        }

        val interesting = (node.isClickable || node.isEditable || label.isNotBlank()) &&
            rect.width() > 6 && rect.height() > 6 &&
            rect.centerX() in 0..screenW && rect.centerY() in 0..screenH

        if (interesting && out.size < 65 && (label.isNotBlank() || node.isEditable)) {
            val nx = ((rect.centerX().toFloat() / screenW) * 1000f).roundToInt().coerceIn(0, 1000)
            val ny = ((rect.centerY().toFloat() / screenH) * 1000f).roundToInt().coerceIn(0, 1000)
            out.add(
                UiNodeSummary(
                    label = label.ifBlank { "输入框" }.take(40),
                    nx = nx,
                    ny = ny,
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    className = node.className?.toString()?.substringAfterLast('.').orEmpty()
                )
            )
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodes(child, screenW, screenH, out, corpus)
            @Suppress("DEPRECATION")
            child.recycle()
        }
    }

    private fun findEditableNear(
        node: AccessibilityNodeInfo,
        targetX: Float,
        targetY: Float
    ): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestDist = Float.MAX_VALUE

        fun walk(cur: AccessibilityNodeInfo) {
            if (cur.isEditable) {
                val rect = Rect()
                cur.getBoundsInScreen(rect)
                val d = hypot((rect.centerX() - targetX).toDouble(), (rect.centerY() - targetY).toDouble()).toFloat()
                if (d < bestDist) {
                    bestDist = d
                    best = cur
                }
            }
            for (i in 0 until cur.childCount) {
                val child = cur.getChild(i) ?: continue
                walk(child)
            }
        }

        walk(node)
        return best
    }

    companion object {
        @Volatile
        var instance: AiFeiAccessibilityService? = null
            private set

        private val KNOWN_PACKAGES = mapOf(
            "微信" to "com.tencent.mm",
            "WeChat" to "com.tencent.mm",
            "支付宝" to "com.eg.android.AlipayGphone",
            "抖音" to "com.ss.android.ugc.aweme",
            "淘宝" to "com.taobao.taobao",
            "美团" to "com.sankuai.meituan",
            "高德地图" to "com.autonavi.minimap",
            "百度地图" to "com.baidu.BaiduMap",
            "京东" to "com.jingdong.app.mall",
            "拼多多" to "com.xunmeng.pinduoduo",
            "设置" to "com.android.settings"
        )
    }
}
