package com.aifei.agent.input

import com.aifei.agent.executor.PointerExecutor

class TextInputException(message: String) : Exception(message)

/** 0..1000 归一化屏幕坐标。 */
data class NormalizedPoint(val x: Int, val y: Int) {
    init {
        require(x in 0..1000 && y in 0..1000) {
            "归一化坐标超出 0..1000 范围: ($x, $y)"
        }
    }
}

/** 目标输入框定位线索；优先在软键盘稳定后重读无障碍聚焦框坐标，避免坐标上移偏差。 */
data class TextInputTarget(
    val point: NormalizedPoint? = null,
    val ensureFocusTap: Boolean = true,
)

/** 免实体键盘四级输入路由结果。 */
enum class InputRoute {
    EMPTY,
    NODE_SET_TEXT,
    MOUSE_PASTE_MENU,
    PAGE_KEYPAD_TAP,
    SOFT_KEYBOARD_TAP,
}

/** 无实体回车键时的提交/确认动作路由结果。 */
enum class SubmitRoute {
    PAGE_SUBMIT_BUTTON,
    SOFT_KEYBOARD_ACTION_KEY,
}

/** 纯鼠标/指针执行接缝，不包含任何外设键盘打字或组合键指令。 */
interface PointerTapper {
    fun tap(x: Int, y: Int)
    fun longPress(x: Int, y: Int, durationMs: Int = DEFAULT_LONG_PRESS_MS)

    companion object {
        const val DEFAULT_LONG_PRESS_MS = 650
    }
}

/** 将双模/纯鼠标 PointerExecutor 适配为纯指针点击接口。 */
class PointerExecutorTapper(
    private val executor: PointerExecutor,
) : PointerTapper {
    override fun tap(x: Int, y: Int) = executor.tap(x, y)
    override fun longPress(x: Int, y: Int, durationMs: Int) = executor.longPress(x, y, durationMs)
}

/** 第 1 级：无障碍节点直填。 */
interface NodeTextWriter {
    fun available(): Boolean
    fun write(text: String): Boolean
    fun focusedInputCenter(): NormalizedPoint? = null
}

/** 写入系统剪贴板并交还焦点至原前台应用。 */
interface ClipboardWriter {
    fun writeAndReturnFocus(text: String): Boolean
}

/** 定位长按唤出的系统/网页「粘贴」气泡或输入法剪贴板入口。 */
interface PasteMenuLocator {
    fun findPasteButton(): NormalizedPoint?
}

/** 第 2 级剪贴板 + 鼠标粘贴菜单执行结果。 */
sealed class PasteAttemptResult {
    object Pasted : PasteAttemptResult()
    data class NotPasted(val reason: String) : PasteAttemptResult()
}

interface ClipboardPaster {
    fun paste(text: String, target: TextInputTarget = TextInputTarget()): PasteAttemptResult
}

/**
 * 第 2 级实现：先确认存在有效输入框锚点 → 写剪贴板并交还焦点 → 聚焦等待软键盘稳定后重读输入框最新坐标 →
 * 驱动外设长按唤出上下文菜单 → 轮询定位「粘贴」按钮并点击；未定位到时绝不盲点。
 */
class MouseMenuClipboardPaster(
    private val clipboardWriter: ClipboardWriter,
    private val pointer: PointerTapper,
    private val pasteMenuLocator: PasteMenuLocator,
    private val inputAnchorProvider: () -> NormalizedPoint? = { null },
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val postFocusSettleMs: Long = 450L,
    private val imeSettleMs: Long = 400L,
    private val longPressMs: Int = PointerTapper.DEFAULT_LONG_PRESS_MS,
    private val menuPollAttempts: Int = 6,
    private val menuPollIntervalMs: Long = 150L,
) : ClipboardPaster {
    override fun paste(text: String, target: TextInputTarget): PasteAttemptResult {
        val preCheckAnchor = target.point ?: inputAnchorProvider()
            ?: return PasteAttemptResult.NotPasted("无法定位目标输入框坐标")

        if (!clipboardWriter.writeAndReturnFocus(text)) {
            return PasteAttemptResult.NotPasted("系统剪贴板写入或焦点交还失败")
        }
        if (postFocusSettleMs > 0) sleeper(postFocusSettleMs)

        // 若调用方指定了目标坐标，优先点目标框切换焦点；否则沿用已聚焦框
        if (target.ensureFocusTap) {
            pointer.tap(preCheckAnchor.x, preCheckAnchor.y)
            if (imeSettleMs > 0) sleeper(imeSettleMs)
        }

        // 软键盘弹出可能顶起输入框，长按前重新读取最新聚焦框位置
        val freshAnchor = inputAnchorProvider() ?: target.point
            ?: return PasteAttemptResult.NotPasted("无法定位目标输入框坐标")

        pointer.longPress(freshAnchor.x, freshAnchor.y, longPressMs)
        return pollAndTapPasteMenu()
    }

    private fun pollAndTapPasteMenu(): PasteAttemptResult {
        repeat(menuPollAttempts.coerceAtLeast(1)) {
            if (menuPollIntervalMs > 0) sleeper(menuPollIntervalMs)
            val button = pasteMenuLocator.findPasteButton()
            if (button != null) {
                pointer.tap(button.x, button.y)
                return PasteAttemptResult.Pasted
            }
        }
        return PasteAttemptResult.NotPasted("长按后未定位到「粘贴」菜单入口")
    }
}

/** 第 3 级页面自带数字盘与第 4 级短文本屏幕软键盘按键定位器。 */
interface KeypadLocator {
    fun findPageKeypad(text: String): List<NormalizedPoint>?
    fun findSoftKeyboardKeys(text: String): List<NormalizedPoint>?
}

/** 提交/确认动作定位器：优先页面按钮，其次屏幕软键盘右下角动作键。 */
interface SubmitActionLocator {
    fun findPageSubmitButton(): NormalizedPoint?
    fun findSoftKeyboardActionKey(): NormalizedPoint?
}

/**
 * 免实体键盘四级文字输入路由器：
 * 1. 优先无障碍直填（支持中英文与混合文本，零剪贴板污染、零弹窗闪烁）；
 * 2. 其次剪贴板写入 + 交还焦点 + 外设长按唤出「粘贴」菜单并点击；
 * 3. 再次识别页面自带数字/自定义按键面板由鼠标依次点击；
 * 4. 最后仅对短英文/数字/常用符号点击屏幕软键盘兜底；超长或非短文本安全中止并提示用户。
 * 全链路不向默认纯鼠标外设发送任何 `type` 或 `Ctrl+V` 键盘指令。
 */
class TextInputRouter(
    private val pointer: PointerTapper? = null,
    private val nodeWriter: NodeTextWriter? = null,
    private val clipboardPaster: ClipboardPaster? = null,
    private val keypadLocator: KeypadLocator? = null,
    private val submitLocator: SubmitActionLocator? = null,
    private val maxSoftKeyboardLength: Int = DEFAULT_MAX_SOFT_KEYBOARD_LENGTH,
    private val keyTapIntervalMs: Long = 80L,
    private val focusSettleMs: Long = 200L,
    private val softKeyboardSettleMs: Long = 350L,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) {
    fun dispatch(text: String, target: TextInputTarget = TextInputTarget()): InputRoute {
        if (text.contains('\n') || text.contains('\r')) {
            throw TextInputException("输入文本不支持换行符")
        }
        if (text.isEmpty()) return InputRoute.EMPTY

        val (directFilled, fallbackTarget) = tryDirectFill(text, target)
        if (directFilled) return InputRoute.NODE_SET_TEXT

        val pasteResult = tryMousePaste(text, fallbackTarget)
        if (pasteResult == null) return InputRoute.MOUSE_PASTE_MENU

        if (tryPageKeypad(text)) return InputRoute.PAGE_KEYPAD_TAP

        if (!isShortSoftKeyboardEligible(text)) {
            throw TextInputException(
                "直填与粘贴菜单均不可用（$pasteResult），超长或含非短文本字符（长度=${text.length}，上限=$maxSoftKeyboardLength），已安全中止，请用户手动输入"
            )
        }

        if (trySoftKeyboard(text, fallbackTarget)) return InputRoute.SOFT_KEYBOARD_TAP

        throw TextInputException(
            "免键盘文字输入失败：直填不可用；粘贴失败（$pasteResult）；未定位到页面数字盘或软键盘按键，已安全中止，请用户手动输入"
        )
    }

    /** 无实体回车键时的提交/确认：优先点击页面按钮，其次点击屏幕软键盘右下角动作键，绝不盲点。 */
    fun submit(): SubmitRoute {
        val activePointer = pointer
            ?: throw TextInputException("未配置纯鼠标指针执行器，无法执行提交点击")
        val locator = submitLocator
            ?: throw TextInputException("未配置提交动作定位器，拒绝盲点")

        locator.findPageSubmitButton()?.let { button ->
            activePointer.tap(button.x, button.y)
            return SubmitRoute.PAGE_SUBMIT_BUTTON
        }
        locator.findSoftKeyboardActionKey()?.let { actionKey ->
            activePointer.tap(actionKey.x, actionKey.y)
            return SubmitRoute.SOFT_KEYBOARD_ACTION_KEY
        }
        throw TextInputException("未定位到页面提交按钮或屏幕软键盘右下角动作键，拒绝盲点")
    }

    private fun tryDirectFill(text: String, target: TextInputTarget): Pair<Boolean, TextInputTarget> {
        val writer = nodeWriter ?: return false to target
        val targetPoint = target.point
        var didFocusTap = false
        if (targetPoint != null && target.ensureFocusTap && pointer != null && !isAlreadyFocusedAt(writer, targetPoint)) {
            pointer.tap(targetPoint.x, targetPoint.y)
            if (focusSettleMs > 0) sleeper(focusSettleMs)
            didFocusTap = true
        }
        if (writer.available() && writer.write(text)) {
            return true to target
        }
        if (!didFocusTap) return false to target
        // 已点击目标框聚焦（可能已弹起软键盘并顶起输入框），回退第 2 级时刷新最新锚点且不再重复点击旧坐标
        val refreshedPoint = writer.focusedInputCenter() ?: targetPoint
        return false to target.copy(point = refreshedPoint, ensureFocusTap = false)
    }

    private fun isAlreadyFocusedAt(writer: NodeTextWriter, targetPoint: NormalizedPoint): Boolean {
        val current = writer.focusedInputCenter() ?: return false
        return kotlin.math.abs(current.x - targetPoint.x) <= FOCUS_MATCH_TOLERANCE &&
            kotlin.math.abs(current.y - targetPoint.y) <= FOCUS_MATCH_TOLERANCE
    }

    /** 成功返回 null，否则返回可诊断失败原因。 */
    private fun tryMousePaste(text: String, target: TextInputTarget): String? {
        val paster = clipboardPaster ?: return "未配置鼠标粘贴菜单路径"
        return when (val result = paster.paste(text, target)) {
            PasteAttemptResult.Pasted -> null
            is PasteAttemptResult.NotPasted -> result.reason
        }
    }

    private fun tryPageKeypad(text: String): Boolean {
        val activePointer = pointer ?: return false
        val locator = keypadLocator ?: return false
        val pageKeys = locator.findPageKeypad(text) ?: return false
        if (pageKeys.size != text.length) return false
        tapSequence(activePointer, pageKeys)
        return true
    }

    private fun trySoftKeyboard(text: String, target: TextInputTarget): Boolean {
        val activePointer = pointer ?: return false
        val locator = keypadLocator ?: return false
        var softKeys = locator.findSoftKeyboardKeys(text)
        if (softKeys == null) {
            val wakeAnchor = nodeWriter?.focusedInputCenter() ?: target.point
            if (wakeAnchor != null) {
                activePointer.tap(wakeAnchor.x, wakeAnchor.y)
                if (softKeyboardSettleMs > 0) sleeper(softKeyboardSettleMs)
                softKeys = locator.findSoftKeyboardKeys(text)
            }
        }
        if (softKeys == null || softKeys.size != text.length) return false
        tapSequence(activePointer, softKeys)
        return true
    }

    private fun isShortSoftKeyboardEligible(text: String): Boolean =
        text.length <= maxSoftKeyboardLength && text.all { ch -> ch.code in 32..126 }

    private fun tapSequence(activePointer: PointerTapper, points: List<NormalizedPoint>) {
        points.forEachIndexed { index, point ->
            if (index > 0 && keyTapIntervalMs > 0) sleeper(keyTapIntervalMs)
            activePointer.tap(point.x, point.y)
        }
    }

    companion object {
        const val DEFAULT_MAX_SOFT_KEYBOARD_LENGTH = 24
        private const val FOCUS_MATCH_TOLERANCE = 25
    }
}
