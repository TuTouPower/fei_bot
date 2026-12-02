package com.aifei.agent.input

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

private const val PASTE_TIMEOUT_MS = 3_000L
private const val FALLBACK_COMMIT_DELAY_MS = 150L
private const val MIN_PAGE_KEYPAD_DISTINCT_DIGITS = 6
private const val MIN_IME_WIDTH_PX = 200
private const val MIN_IME_HEIGHT_PX = 150

private val PRIMARY_PASTE_LABELS = setOf("粘贴", "paste")
private val IME_PASTE_LABELS = setOf("粘贴", "paste", "粘贴剪贴板")
private val SPACE_KEY_LABELS = setOf("空格", "space")
private val SUBMIT_BUTTON_LABELS = setOf(
    "搜索", "发送", "提交", "提交表单", "提交网页表单", "确认", "确定", "完成", "前往",
    "search", "send", "submit", "done", "go",
)
private val IME_ACTION_LABELS = setOf(
    "搜索", "发送", "完成", "前往", "确认", "下一步", "换行",
    "search", "send", "done", "go", "next", "enter",
)

/** 窗口与节点纯数据快照，便于 JVM / Robolectric 单测覆盖真实筛选逻辑。 */
internal data class NodeSnapshot(
    val label: String,
    val bounds: Rect,
    val clickable: Boolean,
    val enabled: Boolean = true,
    val editable: Boolean = false,
    val focused: Boolean = false,
)

internal data class WindowSnapshot(
    val type: Int,
    val isActive: Boolean,
    val bounds: Rect,
    val nodes: List<NodeSnapshot>,
)

internal fun boundsToNormalizedCenter(
    bounds: Rect,
    screenWidth: Int,
    screenHeight: Int,
): NormalizedPoint? {
    if (screenWidth <= 0 || screenHeight <= 0 || bounds.isEmpty) return null
    val visibleLeft = bounds.left.coerceIn(0, screenWidth)
    val visibleTop = bounds.top.coerceIn(0, screenHeight)
    val visibleRight = bounds.right.coerceIn(0, screenWidth)
    val visibleBottom = bounds.bottom.coerceIn(0, screenHeight)
    if (visibleRight <= visibleLeft || visibleBottom <= visibleTop) return null
    val centerX = (visibleLeft + visibleRight) / 2.0
    val centerY = (visibleTop + visibleBottom) / 2.0
    val nx = (centerX / screenWidth * 1000.0).roundToInt().coerceIn(0, 1000)
    val ny = (centerY / screenHeight * 1000.0).roundToInt().coerceIn(0, 1000)
    return NormalizedPoint(nx, ny)
}

internal fun findPasteMenuPoint(
    windows: List<WindowSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
): NormalizedPoint? {
    // 仅在浮窗中定位粘贴入口：1) 非活跃应用浮窗（系统/WebView 粘贴气泡）；2) IME 候选浮窗。
    // 绝不匹配活跃应用正文窗口内的普通文本/按钮或可编辑输入框，避免未弹菜单时盲点无关区域。
    val popupWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isActive }
    findMatchingClickableNode(popupWindows, PRIMARY_PASTE_LABELS, screenWidth, screenHeight)?.let { return it }

    val imeWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    return findMatchingClickableNode(imeWindows, IME_PASTE_LABELS, screenWidth, screenHeight)
}

private fun findMatchingClickableNode(
    windows: List<WindowSnapshot>,
    labels: Set<String>,
    screenWidth: Int,
    screenHeight: Int,
): NormalizedPoint? {
    for (window in windows) {
        val match = window.nodes.firstOrNull { node ->
            node.enabled && node.clickable && !node.editable &&
                node.label.trim().lowercase() in labels &&
                boundsToNormalizedCenter(node.bounds, screenWidth, screenHeight) != null
        }
        if (match != null) {
            return boundsToNormalizedCenter(match.bounds, screenWidth, screenHeight)
        }
    }
    return null
}

internal fun findPageKeypadPoints(
    windows: List<WindowSnapshot>,
    text: String,
    screenWidth: Int,
    screenHeight: Int,
): List<NormalizedPoint>? {
    if (text.isEmpty()) return null
    val active = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
        ?: return null
    val keyPoints = linkedMapOf<Char, NormalizedPoint>()
    for (node in active.nodes) {
        if (!node.enabled || !node.clickable || node.editable) continue
        val label = node.label.trim()
        if (label.length != 1) continue
        val ch = label[0]
        val center = boundsToNormalizedCenter(node.bounds, screenWidth, screenHeight) ?: continue
        keyPoints.putIfAbsent(ch, center)
    }
    val distinctDigits = keyPoints.keys.count { it in '0'..'9' }
    if (distinctDigits < MIN_PAGE_KEYPAD_DISTINCT_DIGITS) return null
    return text.map { ch -> keyPoints[ch] ?: return null }
}

internal fun findSoftKeyboardKeyPoints(
    windows: List<WindowSnapshot>,
    text: String,
    screenWidth: Int,
    screenHeight: Int,
): List<NormalizedPoint>? {
    if (text.isEmpty()) return null
    val imeWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    if (imeWindows.isEmpty()) return null
    val exactMap = linkedMapOf<Char, NormalizedPoint>()
    for (window in imeWindows) {
        for (node in window.nodes) {
            if (!node.enabled) continue
            val center = boundsToNormalizedCenter(node.bounds, screenWidth, screenHeight) ?: continue
            val raw = node.label
            val trimmed = raw.trim()
            when {
                raw == " " || trimmed.lowercase() in SPACE_KEY_LABELS -> exactMap.putIfAbsent(' ', center)
                trimmed.length == 1 -> exactMap.putIfAbsent(trimmed[0], center)
            }
        }
    }
    if (exactMap.isEmpty()) return null
    return text.map { ch -> exactMap[ch] ?: return null }
}

internal fun findPageSubmitButtonPoint(
    windows: List<WindowSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
): NormalizedPoint? {
    val active = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
        ?: return null
    val match = active.nodes.firstOrNull { node ->
        node.enabled && node.clickable && !node.editable &&
            node.label.trim().lowercase() in SUBMIT_BUTTON_LABELS &&
            boundsToNormalizedCenter(node.bounds, screenWidth, screenHeight) != null
    } ?: return null
    return boundsToNormalizedCenter(match.bounds, screenWidth, screenHeight)
}

internal fun findSoftKeyboardActionKeyPoint(
    windows: List<WindowSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
): NormalizedPoint? {
    val imeWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    if (imeWindows.isEmpty()) return null

    // 优先使用 IME 窗口暴露的显式动作键节点
    for (window in imeWindows) {
        val explicit = window.nodes.firstOrNull { node ->
            node.enabled && node.label.trim().lowercase() in IME_ACTION_LABELS &&
                boundsToNormalizedCenter(node.bounds, screenWidth, screenHeight) != null
        }
        if (explicit != null) {
            return boundsToNormalizedCenter(explicit.bounds, screenWidth, screenHeight)
        }
    }

    // 自绘软键盘（如搜狗）无独立子节点时，仅在可见 IME 窗口有效矩形内定位右下角动作键
    val visibleIme = imeWindows.firstOrNull { window ->
        !window.bounds.isEmpty &&
            window.bounds.width() >= MIN_IME_WIDTH_PX &&
            window.bounds.height() >= MIN_IME_HEIGHT_PX
    } ?: return null

    val actionX = (visibleIme.bounds.left + visibleIme.bounds.width() * 0.90f).roundToInt()
    val actionY = (visibleIme.bounds.top + visibleIme.bounds.height() * 0.88f).roundToInt()
    return boundsToNormalizedCenter(
        Rect(actionX - 1, actionY - 1, actionX + 1, actionY + 1),
        screenWidth,
        screenHeight,
    )
}

internal fun findFocusedEditablePoint(
    windows: List<WindowSnapshot>,
    screenWidth: Int,
    screenHeight: Int,
): NormalizedPoint? {
    val active = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
        ?: return null
    val focusedEditable = active.nodes.firstOrNull { node ->
        node.enabled && node.editable && node.focused &&
            boundsToNormalizedCenter(node.bounds, screenWidth, screenHeight) != null
    } ?: return null
    return boundsToNormalizedCenter(focusedEditable.bounds, screenWidth, screenHeight)
}

internal fun captureWindowSnapshots(service: AccessibilityService): List<WindowSnapshot> {
    val result = mutableListOf<WindowSnapshot>()
    val windows = service.windows.orEmpty()
    for (window in windows) {
        val windowBounds = Rect()
        window.getBoundsInScreen(windowBounds)
        val root = window.root
        val nodes = mutableListOf<NodeSnapshot>()
        if (root != null) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                val label = node.text?.toString()?.takeIf { it.isNotEmpty() }
                    ?: node.contentDescription?.toString()?.takeIf { it.isNotEmpty() }
                val editable = isEditableInputNode(node)
                if (label != null || editable) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    val clickable = isSelfOrParentClickable(node)
                    nodes.add(
                        NodeSnapshot(
                            label = label.orEmpty(),
                            bounds = rect,
                            clickable = clickable,
                            enabled = node.isEnabled,
                            editable = editable,
                            focused = node.isFocused,
                        )
                    )
                }
                for (index in 0 until node.childCount) {
                    node.getChild(index)?.let(queue::add)
                }
                node.safeRecycle()
            }
        }
        result.add(WindowSnapshot(window.type, window.isActive, windowBounds, nodes))
    }
    return result
}

private fun isSelfOrParentClickable(node: AccessibilityNodeInfo): Boolean {
    if (node.isClickable) return true
    val parent = node.parent ?: return false
    return try {
        parent.isClickable
    } finally {
        parent.safeRecycle()
    }
}

private fun isEditableInputNode(node: AccessibilityNodeInfo): Boolean {
    if (node.isEditable) return true
    val className = node.className?.toString().orEmpty()
    return className.endsWith("EditText")
}

private fun defaultScreenSize(service: AccessibilityService): Pair<Int, Int> {
    val metrics = service.resources.displayMetrics
    return Pair(metrics.widthPixels, metrics.heightPixels)
}

@Suppress("DEPRECATION")
private fun AccessibilityNodeInfo.safeRecycle() {
    runCatching { recycle() }
}

/** 第 1 级：直接向已聚焦可编辑节点写完整中英文文本，不声明手势权限、不改写剪贴板。 */
class AccessibilityNodeTextWriter(
    private val serviceProvider: () -> AccessibilityService?,
    private val screenSizeProvider: ((AccessibilityService) -> Pair<Int, Int>)? = null,
) : NodeTextWriter {
    override fun available(): Boolean {
        val node = editableNode() ?: return false
        node.safeRecycle()
        return true
    }

    override fun write(text: String): Boolean {
        val node = editableNode() ?: return false
        val arguments = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                text,
            )
        }
        return try {
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        } finally {
            node.safeRecycle()
        }
    }

    override fun focusedInputCenter(): NormalizedPoint? {
        val service = serviceProvider() ?: return null
        val (width, height) = screenSizeProvider?.invoke(service) ?: defaultScreenSize(service)
        val focused = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null) {
            try {
                if (isEditableInputNode(focused) && focused.isEnabled) {
                    val rect = Rect()
                    focused.getBoundsInScreen(rect)
                    return boundsToNormalizedCenter(rect, width, height)
                }
            } finally {
                focused.safeRecycle()
            }
        }
        // WebView 等容器下 findFocus(FOCUS_INPUT) 可能返回非可编辑外层容器，改从活跃窗口节点中找真实聚焦输入框
        return findFocusedEditablePoint(captureWindowSnapshots(service), width, height)
    }

    private fun editableNode(): AccessibilityNodeInfo? {
        val service = serviceProvider() ?: return null
        val node = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
        val supportsSetText = node.actionList.isEmpty() ||
            node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
        if (!node.isEditable || !node.isEnabled || !supportsSetText) {
            node.safeRecycle()
            return null
        }
        return node
    }
}

/** 第 2 级粘贴菜单定位器：优先通过无障碍跨窗口树定位「粘贴」气泡，自绘不可读时允许回退视觉定位。 */
class AccessibilityPasteMenuLocator(
    private val serviceProvider: () -> AccessibilityService?,
    private val screenSizeProvider: ((AccessibilityService) -> Pair<Int, Int>)? = null,
    private val visualFallback: (() -> NormalizedPoint?)? = null,
) : PasteMenuLocator {
    override fun findPasteButton(): NormalizedPoint? {
        val service = serviceProvider()
        if (service != null) {
            val (width, height) = screenSizeProvider?.invoke(service) ?: defaultScreenSize(service)
            val snapshots = captureWindowSnapshots(service)
            findPasteMenuPoint(snapshots, width, height)?.let { return it }
        }
        return visualFallback?.invoke()
    }
}

/** 第 3/4 级按键定位器：识别页面内建数字盘及屏幕软键盘按键坐标。 */
class AccessibilityKeypadLocator(
    private val serviceProvider: () -> AccessibilityService?,
    private val screenSizeProvider: ((AccessibilityService) -> Pair<Int, Int>)? = null,
    private val softKeyboardFallback: ((String, Rect?) -> List<NormalizedPoint>?)? = null,
) : KeypadLocator {
    override fun findPageKeypad(text: String): List<NormalizedPoint>? {
        val service = serviceProvider() ?: return null
        val (width, height) = screenSizeProvider?.invoke(service) ?: defaultScreenSize(service)
        return findPageKeypadPoints(captureWindowSnapshots(service), text, width, height)
    }

    override fun findSoftKeyboardKeys(text: String): List<NormalizedPoint>? {
        val service = serviceProvider() ?: return null
        val (width, height) = screenSizeProvider?.invoke(service) ?: defaultScreenSize(service)
        val snapshots = captureWindowSnapshots(service)
        findSoftKeyboardKeyPoints(snapshots, text, width, height)?.let { return it }
        val imeBounds = snapshots
            .firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && !it.bounds.isEmpty }
            ?.bounds
        return softKeyboardFallback?.invoke(text, imeBounds)
    }
}

/** 提交/确认定位器：优先页面搜索/发送/提交按钮，其次可见软键盘右下角动作键。 */
class AccessibilitySubmitActionLocator(
    private val serviceProvider: () -> AccessibilityService?,
    private val screenSizeProvider: ((AccessibilityService) -> Pair<Int, Int>)? = null,
) : SubmitActionLocator {
    override fun findPageSubmitButton(): NormalizedPoint? {
        val service = serviceProvider() ?: return null
        val (width, height) = screenSizeProvider?.invoke(service) ?: defaultScreenSize(service)
        return findPageSubmitButtonPoint(captureWindowSnapshots(service), width, height)
    }

    override fun findSoftKeyboardActionKey(): NormalizedPoint? {
        val service = serviceProvider() ?: return null
        val (width, height) = screenSizeProvider?.invoke(service) ?: defaultScreenSize(service)
        return findSoftKeyboardActionKeyPoint(captureWindowSnapshots(service), width, height)
    }
}

/** 写系统剪贴板并经 1px 透明瞬态页立即交还焦点；全程不发送任何外设键盘或 Ctrl+V 指令。 */
class AndroidClipboardWriter(
    private val context: Context,
    private val timeoutMs: Long = PASTE_TIMEOUT_MS,
) : ClipboardWriter {
    override fun writeAndReturnFocus(text: String): Boolean {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "剪贴板写入必须在后台线程调用，否则瞬态页无法结束并交还焦点"
        }
        val completed = CountDownLatch(1)
        val requestId = PasteCallbackRegistry.register {
            completed.countDown()
        }
        TransientClipboardActivity.stageText(requestId, text)
        val finished = try {
            val intent = Intent(context, TransientClipboardActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(TransientClipboardActivity.EXTRA_REQUEST_ID, requestId)
            context.startActivity(intent)
            completed.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            false
        }
        if (!finished) {
            PasteCallbackRegistry.cancel(requestId)
            TransientClipboardActivity.clearText(requestId)
            return false
        }
        return TransientClipboardActivity.consumeResult(requestId)
    }
}

/** 1px 透明瞬态页：短暂取得窗口焦点写入系统剪贴板后立即关闭，将焦点交还原前台应用。 */
class TransientClipboardActivity : Activity() {
    private val written = AtomicBoolean(false)
    private var requestId: Int = 0
    private val fallbackCommit = Runnable { commitAndFinish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = intent.getIntExtra(EXTRA_REQUEST_ID, 0)
        // 无待写文本（旧调用方或直接拉起）时立即关闭交还焦点
        if (!hasStagedText(requestId)) {
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasStagedText(requestId)) {
            window?.decorView?.postDelayed(fallbackCommit, FALLBACK_COMMIT_DELAY_MS)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && hasStagedText(requestId)) {
            commitAndFinish()
        }
    }

    override fun onDestroy() {
        window?.decorView?.removeCallbacks(fallbackCommit)
        super.onDestroy()
        stagedTexts.remove(requestId)
        PasteCallbackRegistry.fire(requestId)
    }

    private fun commitAndFinish() {
        if (!written.compareAndSet(false, true)) return
        window?.decorView?.removeCallbacks(fallbackCommit)
        val text = stagedTexts.remove(requestId)
        if (text != null) {
            val ok = runCatching {
                val manager = applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    ?: return@runCatching false
                manager.setPrimaryClip(ClipData.newPlainText("aifei_input", text))
                true
            }.getOrDefault(false)
            writeResults[requestId] = ok
        }
        finish()
    }

    companion object {
        const val EXTRA_REQUEST_ID = "aifei_paste_request_id"
        private val stagedTexts = ConcurrentHashMap<Int, String>()
        private val writeResults = ConcurrentHashMap<Int, Boolean>()

        internal fun stageText(requestId: Int, text: String) {
            stagedTexts[requestId] = text
        }

        internal fun clearText(requestId: Int) {
            stagedTexts.remove(requestId)
            writeResults.remove(requestId)
        }

        internal fun consumeResult(requestId: Int): Boolean =
            writeResults.remove(requestId) ?: false

        internal fun pendingResultCount(): Int = writeResults.size

        internal fun pendingStagedCount(): Int = stagedTexts.size

        private fun hasStagedText(requestId: Int): Boolean =
            stagedTexts.containsKey(requestId)
    }
}
