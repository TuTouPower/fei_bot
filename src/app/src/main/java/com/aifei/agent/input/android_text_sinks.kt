package com.aifei.agent.input

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val PASTE_TIMEOUT_MS = 3_000L

/** 第二层：直接向已聚焦可编辑节点写文本，不声明手势权限、不切换焦点。 */
class AccessibilityNodeTextWriter(
    private val serviceProvider: () -> AccessibilityService?,
) : NodeTextWriter {
    override fun available(): Boolean {
        val node = editableNode() ?: return false
        node.recycle()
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
            node.recycle()
        }
    }

    private fun editableNode(): AccessibilityNodeInfo? {
        val service = serviceProvider() ?: return null
        val node = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
        if (!node.isEditable) {
            node.recycle()
            return null
        }
        return node
    }
}

/** 第三层：写系统剪贴板，经瞬态焦点页归还原界面，再用物理 Ctrl+V 粘贴。 */
class AndroidClipboardPaster(
    private val context: Context,
    private val hidSender: (String) -> Unit,
    private val focusClick: (() -> Unit)? = null,
) : ClipboardPaster {
    override fun paste(text: String): Boolean {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "剪贴板粘贴必须在后台线程调用，否则瞬态页无法结束并交还焦点"
        }
        val manager = context.applicationContext
            .getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return false
        val completed = CountDownLatch(1)
        val requestId = PasteCallbackRegistry.register {
            focusClick?.invoke()
            hidSender("key ctrl+v")
            completed.countDown()
        }
        manager.setPrimaryClip(ClipData.newPlainText("aifei_input", text))
        val intent = Intent(context, TransientClipboardActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(TransientClipboardActivity.EXTRA_REQUEST_ID, requestId)
        context.startActivity(intent)
        if (!completed.await(PASTE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            PasteCallbackRegistry.cancel(requestId)
            return false
        }
        return true
    }
}

/** 1px 透明瞬态页：只负责短暂取得并立即交还焦点，不承载 UI。 */
class TransientClipboardActivity : Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        PasteCallbackRegistry.fire(intent.getIntExtra(EXTRA_REQUEST_ID, 0))
    }

    companion object {
        const val EXTRA_REQUEST_ID = "aifei_paste_request_id"
    }
}
