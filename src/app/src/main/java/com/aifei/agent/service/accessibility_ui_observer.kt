package com.aifei.agent.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.aifei.agent.agent.AgentPackages
import com.aifei.agent.agent.UiObserver
import com.aifei.agent.agent.UiSnapshot
import com.aifei.agent.input.boundsToNormalizedCenter

private const val MAX_SUMMARY_ELEMENTS = 40

internal data class ObservedNode(
    val label: String,
    val bounds: Rect,
    val clickable: Boolean,
    val editable: Boolean,
    val password: Boolean,
)

internal data class ObservedWindow(
    val type: Int,
    val isActive: Boolean,
    val packageName: String,
    val nodes: List<ObservedNode>,
)

internal fun buildUiSnapshot(
    windows: List<ObservedWindow>,
    locked: Boolean,
    secureFrame: Boolean,
    packageAllowed: (String) -> Boolean = AgentPackages::isAllowed,
): UiSnapshot {
    val active = activeAppWindow(windows)
    val foregroundPackage = active?.packageName.orEmpty()
    val hasPassword = active?.nodes?.any { it.password } == true
    val allowed = foregroundPackage.isNotEmpty() && packageAllowed(foregroundPackage)
    return UiSnapshot(
        foregroundPackage = foregroundPackage,
        locked = locked,
        secureFrame = secureFrame,
        passwordField = hasPassword,
        allowedPackage = allowed,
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

@Suppress("DEPRECATION")
private fun AccessibilityNodeInfo.safeRecycle() {
    runCatching { recycle() }
}

/** 从无障碍多窗口树实时读取当前活动窗口包名、密码框、锁屏/防截屏标志与精简控件摘要。 */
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

    private fun snapshotOnce(service: AiFeiAccessibilityService): UiSnapshot = buildUiSnapshot(
        windows = collectObservedWindows(service),
        locked = service.isDeviceLocked(),
        secureFrame = secureFrameProvider(),
        packageAllowed = packageAllowed,
    )

    override fun elements(): List<String> {
        val service = serviceProvider() ?: return emptyList()
        val metrics = service.resources.displayMetrics
        return summarizeWindowElements(
            windows = collectObservedWindows(service),
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
        )
    }

    private fun collectObservedWindows(service: AccessibilityService): List<ObservedWindow> {
        val out = mutableListOf<ObservedWindow>()
        for (window in service.windows.orEmpty()) {
            val root = window.root ?: continue
            out.add(readWindowFromRoot(window.type, window.isActive, root))
        }
        if (out.none { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.packageName.isNotEmpty() }) {
            service.rootInActiveWindow?.let { root ->
                out.add(readWindowFromRoot(AccessibilityWindowInfo.TYPE_APPLICATION, true, root))
            }
        }
        return out
    }

    private fun readWindowFromRoot(
        type: Int,
        isActive: Boolean,
        root: AccessibilityNodeInfo,
    ): ObservedWindow {
        val pkg = root.packageName?.toString().orEmpty()
        val nodes = mutableListOf<ObservedNode>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val label = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: ""
            val editable = node.isEditable || node.className?.toString().orEmpty().endsWith("EditText")
            if (label.isNotEmpty() || editable || node.isPassword) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                nodes.add(
                    ObservedNode(
                        label = label,
                        bounds = bounds,
                        clickable = node.isClickable,
                        editable = editable,
                        password = node.isPassword,
                    )
                )
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let(queue::add)
            }
            node.safeRecycle()
        }
        return ObservedWindow(type, isActive, pkg, nodes)
    }

    companion object {
        const val DEFAULT_TRANSITION_RETRIES = 5
        const val DEFAULT_TRANSITION_RETRY_DELAY_MS = 150L
    }
}
