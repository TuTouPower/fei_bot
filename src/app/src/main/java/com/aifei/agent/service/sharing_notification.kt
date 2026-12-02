package com.aifei.agent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aifei.agent.ui.MainActivity

internal class SharingNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "画面共享", NotificationManager.IMPORTANCE_LOW)
        )
    }

    fun isEnabled(): Boolean = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL).importance != NotificationManager.IMPORTANCE_NONE

    fun build(): Notification = Notification.Builder(context, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_menu_camera)
        .setContentTitle("AI 飞画面共享已开启")
        .setContentText("点按「暂停/停止待命」可结束传输")
        .setContentIntent(openIntent())
        .setDeleteIntent(stopIntent())
        .addAction(Notification.Action.Builder(null, "暂停/停止待命", stopIntent()).build())
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setOngoing(true)
        .build()

    fun show() {
        manager.notify(ID, build())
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

    fun hide() {
        manager.cancel(ID)
    }

    internal companion object {
        const val CHANNEL = "screen_sharing"
        const val ID = 1201
    }
}

class StopSharingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AiFeiAccessibilityService.instance?.stopSharing()
        SharingNotification(context).hide()
    }
}
