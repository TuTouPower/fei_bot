package com.aifei.agent.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.HidLinkException
import com.aifei.agent.bridge.HidMode
import com.aifei.agent.executor.ExecutorAborted
import com.aifei.agent.executor.PointerExecutor
import com.aifei.agent.input.AccessibilityKeypadLocator
import com.aifei.agent.input.AccessibilityNodeTextWriter
import com.aifei.agent.input.AccessibilityPasteMenuLocator
import com.aifei.agent.input.AccessibilitySubmitActionLocator
import com.aifei.agent.input.AndroidClipboardWriter
import com.aifei.agent.input.MouseMenuClipboardPaster
import com.aifei.agent.input.PointerExecutorTapper
import com.aifei.agent.input.TextInputException
import com.aifei.agent.input.TextInputRouter
import com.aifei.agent.service.AiFeiAccessibilityService

private val VALID_PACKAGE_NAME = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")

/** 校验应用拉起目标：仅允许安全深链（aifei://）或受当前模式围栏放行的包名。 */
internal fun isLaunchTargetAllowed(
    target: String,
    scopeMode: AgentScopeMode = AgentScopeMode.DEV_TEST,
    packageAllowed: (String) -> Boolean = { pkg -> AgentPackages.isPackageAllowed(pkg, scopeMode) },
): Boolean {
    val trimmed = target.trim()
    if (trimmed.isEmpty()) return false
    if (trimmed.contains("://")) {
        return trimmed.startsWith("aifei://", ignoreCase = true)
    }
    if (trimmed.contains(':')) return false
    if (scopeMode == AgentScopeMode.DAILY && !VALID_PACKAGE_NAME.matches(trimmed)) return false
    return packageAllowed(trimmed)
}

internal fun launchAllowedTarget(
    context: Context,
    target: String,
    scopeMode: AgentScopeMode = AgentScopeMode.DEV_TEST,
): Boolean {
    val clean = target.trim()
    if (!isLaunchTargetAllowed(clean, scopeMode)) return false
    return runCatching {
        val intent = if (clean.contains("://")) {
            Intent(Intent.ACTION_VIEW, Uri.parse(clean))
        } else {
            context.packageManager.getLaunchIntentForPackage(clean) ?: return false
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

internal fun buildStandaloneTextRouter(context: Context, executor: PointerExecutor): TextInputRouter {
    val tapper = PointerExecutorTapper(executor)
    val nodeWriter = AccessibilityNodeTextWriter(serviceProvider = { AiFeiAccessibilityService.instance })
    val clipboardPaster = MouseMenuClipboardPaster(
        clipboardWriter = AndroidClipboardWriter(context),
        pointer = tapper,
        pasteMenuLocator = AccessibilityPasteMenuLocator(serviceProvider = { AiFeiAccessibilityService.instance }),
        inputAnchorProvider = { nodeWriter.focusedInputCenter() },
    )
    return TextInputRouter(
        pointer = tapper,
        nodeWriter = nodeWriter,
        clipboardPaster = clipboardPaster,
        keypadLocator = AccessibilityKeypadLocator(serviceProvider = { AiFeiAccessibilityService.instance }),
        submitLocator = AccessibilitySubmitActionLocator(serviceProvider = { AiFeiAccessibilityService.instance }),
    )
}

/** 外设连接与板载唤醒词状态快照，供设置页与主界面观察。 */
internal data class PeripheralStatusSnapshot(
    val connected: Boolean = false,
    val linkSummary: String = "外设未连接",
    val mode: HidMode = HidMode.UNKNOWN,
    val wakeWords: List<String> = emptyList(),
    val activeWakeWord: String = "",
    val wakeCatalogError: String? = null,
    val lastError: String? = null,
    val blePaired: Boolean? = null,
    val pairingWindowOpen: Boolean? = null,
    val pairingWindowRemainingSec: Int? = null,
    val fwVersion: String = "",
    val otaSlot: String = "",
    val otaState: String = "",
    val otaRollbackDetected: Boolean = false,
    val otaLastInvalidSlot: String? = null,
)

/** 端侧任务执行器：将 LocalAgentRuntime 动作绑定到纯鼠标 PointerExecutor、免键盘 TextInputRouter 与全局急停。 */
internal class PeripheralActuator(
    private val clientProvider: () -> BleHidClient?,
    private val pointerProvider: () -> PointerExecutor?,
    private val textRouterProvider: () -> TextInputRouter?,
    private val launcher: (String) -> Boolean,
    private val stop: HardStopController,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val uiSignatureProvider: (() -> String?)? = null,
) : Actuator {
    override fun execute(action: AgentAction): ExecutionResult {
        if (stop.isStopped()) return ExecutionResult(false, "已急停")
        return try {
            dispatchAction(action)
        } catch (e: ExecutorAborted) {
            ExecutionResult(false, e.message ?: "外设执行中止")
        } catch (e: TextInputException) {
            ExecutionResult(false, e.message ?: "文字输入失败")
        } catch (e: HidLinkException) {
            ExecutionResult(false, e.message ?: "外设通信失败")
        } catch (e: Exception) {
            ExecutionResult(false, e.message ?: "执行异常")
        }
    }

    override fun releaseAll() {
        runCatching { clientProvider()?.emergencyStop() }
    }

    private fun dispatchAction(action: AgentAction): ExecutionResult = when (action) {
        is AgentAction.Tap -> runPointer { it.tap(action.x, action.y) }
        is AgentAction.LongPress -> runPointer { it.longPress(action.x, action.y, DEFAULT_HOLD_MS) }
        is AgentAction.Swipe -> runPointer {
            it.swipe(action.x1, action.y1, action.x2, action.y2, action.durationMs)
        }
        is AgentAction.Type -> handleType(action.text)
        is AgentAction.Key -> handleKey(action.combo)
        is AgentAction.Launch -> if (launcher(action.packageName)) {
            ExecutionResult(true)
        } else {
            ExecutionResult(false, "无法打开目标应用：${action.packageName}")
        }
        is AgentAction.Wait -> {
            waitAdaptively(action.ms.toLong())
            ExecutionResult(!stop.isStopped(), if (stop.isStopped()) "已急停" else "")
        }
        AgentAction.Back -> runClient { it.send("back") }
        AgentAction.Home -> runClient { it.send("homescreen") }
        AgentAction.Finish -> ExecutionResult(true)
    }

    private fun handleType(text: String): ExecutionResult {
        val router = textRouterProvider() ?: return ExecutionResult(false, "文字输入路由未就绪")
        val route = router.dispatch(text)
        val committed = route != com.aifei.agent.input.InputRoute.EMPTY
        return ExecutionResult(
            ok = true,
            reason = if (committed) "" else "输入内容为空，未执行上屏",
            textCommitted = committed,
        )
    }

    private fun handleKey(combo: String): ExecutionResult = when (combo.trim().lowercase()) {
        "back" -> runClient { it.send("back") }
        "home", "homescreen" -> runClient { it.send("homescreen") }
        "enter", "return", "search", "send", "done", "go" -> runText { it.submit() }
        else -> ExecutionResult(false, "纯鼠标外设不支持实体按键组合：$combo")
    }

    private inline fun runPointer(block: (PointerExecutor) -> Unit): ExecutionResult {
        val pointer = pointerProvider() ?: return ExecutionResult(false, "外设未连接，无法执行指针操作")
        block(pointer)
        return ExecutionResult(true)
    }

    private inline fun runClient(block: (BleHidClient) -> Unit): ExecutionResult {
        val client = clientProvider() ?: return ExecutionResult(false, "外设未连接，无法发送指令")
        block(client)
        return ExecutionResult(true)
    }

    private inline fun runText(block: (TextInputRouter) -> Any?): ExecutionResult {
        val router = textRouterProvider() ?: return ExecutionResult(false, "文字输入路由未就绪")
        block(router)
        return ExecutionResult(true)
    }

    private fun waitAdaptively(ms: Long) {
        val budget = ms.coerceAtLeast(0L)
        if (budget == 0L || stop.isStopped()) return
        val initialSignature = uiSignatureProvider?.invoke()
        val startMs = clockMs()
        var slept = 0L
        while (!stop.isStopped()) {
            val elapsed = maxOf(slept, clockMs() - startMs)
            val remaining = budget - elapsed
            if (remaining <= 0L) break
            val chunk = minOf(remaining, WAIT_SLICE_MS)
            sleeper(chunk)
            slept += chunk
            if (stop.isStopped()) break
            val currentSignature = uiSignatureProvider?.invoke()
            if (initialSignature != null && currentSignature != null && currentSignature != initialSignature) {
                break
            }
        }
    }

    private companion object {
        const val DEFAULT_HOLD_MS = 650
        const val WAIT_SLICE_MS = 100L
    }
}
