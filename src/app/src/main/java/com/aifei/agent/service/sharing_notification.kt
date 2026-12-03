package com.aifei.agent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aifei.agent.agent.AgentStopHub
import com.aifei.agent.ui.MainActivity
import java.util.concurrent.Executors

internal class SharingNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "待命与画面控制", NotificationManager.IMPORTANCE_LOW)
        )
    }

    fun isEnabled(): Boolean = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL).importance != NotificationManager.IMPORTANCE_NONE

    fun build(standalone: Boolean = false): Notification {
        val title = if (standalone) "AI 飞独立助手待命中（闭眼休眠）" else "AI 飞画面共享已开启"
        val body = if (standalone) {
            "空闲期零截图；点按「暂停/停止待命」或「急停释放」"
        } else {
            "点按「暂停/停止待命」可结束传输"
        }
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openIntent())
            .setDeleteIntent(stopIntent())
            .addAction(Notification.Action.Builder(null, "暂停/停止待命", stopIntent()).build())
            .addAction(Notification.Action.Builder(null, "急停释放", hardStopIntent()).build())
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .build()
    }

    fun show(standalone: Boolean = false) {
        manager.notify(ID, build(standalone))
    }

    private fun openIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE
    )

    private fun stopIntent(): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, StopSharingReceiver::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    private fun hardStopIntent(): PendingIntent = PendingIntent.getBroadcast(
        context, 1, Intent(context, HardStopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    fun hide() {
        manager.cancel(ID)
    }

    internal companion object {
        const val CHANNEL = "screen_sharing"
        const val ID = 1201
    }
}

private val receiverStopExecutor = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "aifei-stop-receiver").apply { isDaemon = true }
}

private fun BroadcastReceiver.runStopOffMainThread(work: () -> Unit) {
    val pending = goAsync()
    if (pending == null) {
        // 直接单测调用 onReceive 时无系统 PendingResult，同步执行便于断言
        work()
        return
    }
    receiverStopExecutor.execute {
        try {
            work()
        } finally {
            pending.finish()
        }
    }
}

class StopSharingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AgentStopHub.triggerStopOnly()
        AiFeiAccessibilityService.instance?.stopSharing("已停止待命")
        SharingNotification(context).hide()
        runStopOffMainThread { AgentStopHub.releaseHidOnly() }
    }
}

class HardStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AgentStopHub.triggerStopOnly()
        runStopOffMainThread { AgentStopHub.releaseHidOnly() }
    }
}
