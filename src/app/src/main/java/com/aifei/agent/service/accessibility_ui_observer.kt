package com.aifei.agent.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.aifei.agent.agent.AgentPackages
import com.aifei.agent.agent.ClickableTarget
import com.aifei.agent.agent.EditableFieldState
import com.aifei.agent.agent.NormalizedRect
import com.aifei.agent.agent.UiObserver
import com.aifei.agent.agent.UiSnapshot
import com.aifei.agent.input.boundsToNormalizedCenter
import com.aifei.agent.input.clampVisibleBounds
import com.aifei.agent.input.isSelfOrParentClickable
import com.aifei.agent.input.safeRecycle
import kotlin.math.roundToInt

private const val MAX_SUMMARY_ELEMENTS = 40
private const val DEFAULT_SCREEN_WIDTH = 1080
private const val DEFAULT_SCREEN_HEIGHT = 2400

internal data class ObservedNode(
    val label: String,
    val bounds: Rect,
    val clickable: Boolean,
    val editable: Boolean,
    val password: Boolean,
    val actualText: String = label,
    val focused: Boolean = false,
    val enabled: Boolean = true,
    val viewId: String = "",
)

internal data class ObservedWindow(
    val type: Int,
    val isActive: Boolean,
    val packageName: String,
    val nodes: List<ObservedNode>,
    val bounds: Rect = Rect(),
)

internal fun boundsToNormalizedRect(
    bounds: Rect,
    screenWidth: Int,
    screenHeight: Int,
): NormalizedRect? {
    val visible = clampVisibleBounds(bounds, screenWidth, screenHeight) ?: return null
    val left = (visible.left.toDouble() / screenWidth * 1000.0).roundToInt().coerceIn(0, 1000)
    val top = (visible.top.toDouble() / screenHeight * 1000.0).roundToInt().coerceIn(0, 1000)
    val right = (visible.right.toDouble() / screenWidth * 1000.0).roundToInt().coerceIn(0, 1000)
    val bottom = (visible.bottom.toDouble() / screenHeight * 1000.0).roundToInt().coerceIn(0, 1000)
    if (right <= left || bottom <= top) return null
    return NormalizedRect(left, top, right, bottom)
}

internal fun buildUiSnapshot(
    windows: List<ObservedWindow>,
    locked: Boolean,
    secureFrame: Boolean,
    packageAllowed: (String) -> Boolean = AgentPackages::isAllowed,
    screenWidth: Int = DEFAULT_SCREEN_WIDTH,
    screenHeight: Int = DEFAULT_SCREEN_HEIGHT,
): UiSnapshot {
    val active = activeAppWindow(windows)
    val foregroundPackage = active?.packageName.orEmpty()
    val hasPassword = active?.nodes?.any { it.password } == true
    val allowed = foregroundPackage.isNotEmpty() && packageAllowed(foregroundPackage)
    val incomingCall = CallScreenDetector.isIncomingCallScreen(active)
    val callBanners = if (incomingCall) {
        emptyList()
    } else {
        CallScreenDetector.detectCallBannerRegions(windows, active, screenWidth, screenHeight)
    }
    val editableFields = active?.nodes
        ?.filter { it.editable && !it.password }
        ?.map { node ->
            EditableFieldState(
                text = node.actualText,
                focused = node.focused,
                bounds = boundsToNormalizedRect(node.bounds, screenWidth, screenHeight),
            )
        }
        .orEmpty()
    val clickableTargets = active?.nodes
        ?.filter { it.clickable && it.enabled && !it.editable && (it.label.isNotBlank() || it.viewId.isNotBlank()) }
        ?.mapNotNull { node ->
            val rect = boundsToNormalizedRect(node.bounds, screenWidth, screenHeight) ?: return@mapNotNull null
            ClickableTarget(label = node.label, bounds = rect, viewId = node.viewId)
        }
        .orEmpty()

    return UiSnapshot(
        foregroundPackage = foregroundPackage,
        locked = locked,
        secureFrame = secureFrame,
        passwordField = hasPassword,
        allowedPackage = allowed,
        incomingCall = incomingCall,
        callBannerRegions = callBanners,
        editableFields = editableFields,
        clickableTargets = clickableTargets,
    )
}

internal fun summarizeWindowElements(
    windows: List<ObservedWindow>,
    screenWidth: Int,
    screenHeight: Int,
): List<String> {
    val active = activeAppWindow(windows) ?: return emptyList()
    val summaries = mutableListOf<String>()
    for (node in active.nodes) {
        if (summaries.size >= MAX_SUMMARY_ELEMENTS) break
        if (node.label.isBlank() && !node.editable) continue
        val center = boundsToNormalizedCenter(node.bounds, screenWidth, screenHeight) ?: continue
        val tag = when {
            node.password -> "密码框"
            node.editable -> "输入框"
            node.clickable -> "可点"
            else -> "文本"
        }
        val text = if (node.password) "***" else node.label.take(32)
        summaries.add("$tag:$text(${center.x},${center.y})")
    }
    return summaries
}

private fun activeAppWindow(windows: List<ObservedWindow>): ObservedWindow? =
    windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
        ?: windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }

/** 从无障碍多窗口树实时读取当前活动窗口包名、来电状态、输入框、密码框、锁屏/防截屏标志与精简控件摘要。 */
internal class AccessibilityUiObserver(
    private val serviceProvider: () -> AiFeiAccessibilityService?,
    private val secureFrameProvider: () -> Boolean = { false },
    private val packageAllowed: (String) -> Boolean = AgentPackages::isAllowed,
    private val transitionRetries: Int = DEFAULT_TRANSITION_RETRIES,
    private val transitionRetryDelayMs: Long = DEFAULT_TRANSITION_RETRY_DELAY_MS,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) : UiObserver {
    override fun snapshot(): UiSnapshot {
        val service = serviceProvider()
            ?: return UiSnapshot(foregroundPackage = "", locked = false, allowedPackage = false)
        var lastSnapshot = snapshotOnce(service)
        var retries = 0
        while (lastSnapshot.foregroundPackage.isEmpty() && !lastSnapshot.locked && retries < transitionRetries) {
            if (transitionRetryDelayMs > 0L) sleeper(transitionRetryDelayMs)
            lastSnapshot = snapshotOnce(service)
            retries++
        }
        return lastSnapshot
    }

    private fun snapshotOnce(service: AiFeiAccessibilityService): UiSnapshot {
        val metrics = service.resources.displayMetrics
        return buildUiSnapshot(
            windows = collectObservedWindows(service),
            locked = service.isDeviceLocked(),
            secureFrame = secureFrameProvider(),
            packageAllowed = packageAllowed,
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
        )
    }

    override fun elements(): List<String> {
        val service = serviceProvider() ?: return emptyList()
        return summarizeServiceWindow(service).second
    }

    override fun contentSignature(): String? {
        val service = serviceProvider() ?: return null
        val (pkg, summary) = summarizeServiceWindow(service)
        return "$pkg|${summary.joinToString("\n")}"
    }

    private fun summarizeServiceWindow(service: AiFeiAccessibilityService): Pair<String, List<String>> {
        val metrics = service.resources.displayMetrics
        val windows = collectObservedWindows(service)
        val pkg = activeAppWindow(windows)?.packageName.orEmpty()
        val summary = summarizeWindowElements(
            windows = windows,
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
        )
        return pkg to summary
    }

    private fun collectObservedWindows(service: AccessibilityService): List<ObservedWindow> {
        val out = mutableListOf<ObservedWindow>()
        for (window in service.windows.orEmpty()) {
            val root = window.root ?: continue
            val windowBounds = Rect()
            window.getBoundsInScreen(windowBounds)
            out.add(readWindowFromRoot(window.type, window.isActive, windowBounds, root))
        }
        if (out.none { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.packageName.isNotEmpty() }) {
            service.rootInActiveWindow?.let { root ->
                val windowBounds = Rect()
                root.getBoundsInScreen(windowBounds)
                out.add(readWindowFromRoot(AccessibilityWindowInfo.TYPE_APPLICATION, true, windowBounds, root))
            }
        }
        return out
    }

    private fun readWindowFromRoot(
        type: Int,
        isActive: Boolean,
        windowBounds: Rect,
        root: AccessibilityNodeInfo,
    ): ObservedWindow {
        val pkg = root.packageName?.toString().orEmpty()
        val nodes = mutableListOf<ObservedNode>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            extractObservedNode(node)?.let(nodes::add)
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let(queue::add)
            }
            node.safeRecycle()
        }
        return ObservedWindow(type, isActive, pkg, nodes, windowBounds)
    }

    private fun extractObservedNode(node: AccessibilityNodeInfo): ObservedNode? {
        val actualText = if (node.isShowingHintText) "" else node.text?.toString()?.trim().orEmpty()
        val label = resolveNodeLabel(node, actualText)
        val editable = node.isEditable || node.className?.toString().orEmpty().endsWith("EditText")
        val clickable = isSelfOrParentClickable(node)
        val viewId = node.viewIdResourceName.orEmpty()
        if (label.isEmpty() && !editable && !node.isPassword && !(clickable && viewId.isNotEmpty())) {
            return null
        }
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return ObservedNode(
            label = label,
            bounds = bounds,
            clickable = clickable,
            editable = editable,
            password = node.isPassword,
            actualText = actualText,
            focused = node.isFocused,
            enabled = node.isEnabled,
            viewId = viewId,
        )
    }

    private fun resolveNodeLabel(node: AccessibilityNodeInfo, actualText: String): String {
        if (actualText.isNotEmpty()) return actualText
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (desc.isNotEmpty()) return desc
        return node.hintText?.toString()?.trim().orEmpty()
    }

    companion object {
        const val DEFAULT_TRANSITION_RETRIES = 5
        const val DEFAULT_TRANSITION_RETRY_DELAY_MS = 150L
    }
}
