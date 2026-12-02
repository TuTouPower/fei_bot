package com.aifei.testapp

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo

/**
 * 调试广播是仅限测试的通道：只在 debug 变体声明，运行时还要求进程可调试且动作匹配。
 * release 构建即使被注入接收器也会直接拒绝。
 */
internal object BroadcastAuthorization {
    fun isAuthorized(context: Context, intent: Intent, expectedAction: String): Boolean {
        val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        return debuggable && intent.action == expectedAction
    }
}
