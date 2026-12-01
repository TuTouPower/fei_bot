package com.aifei.agent.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.aifei.agent.R
import com.aifei.agent.agent.AgentCoordinator
import com.aifei.agent.config.PermissionHealHelper
import com.aifei.agent.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class FloatingOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        attachOverlayIfPermitted()
        observeAgentState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (overlayView == null) {
            attachOverlayIfPermitted()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        collectJob?.cancel()
        scope.cancel()
        overlayView?.let { v ->
            try {
                windowManager?.removeView(v)
            } catch (_: Throwable) {
            }
        }
        overlayView = null
        super.onDestroy()
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun attachOverlayIfPermitted() {
        if (!PermissionHealHelper.hasOverlayPermission(this)) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val view = LayoutInflater.from(this).inflate(R.layout.view_floating_overlay, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 220
        }

        val btnSpeak = view.findViewById<Button>(R.id.btnOverlaySpeak)
        val btnStop = view.findViewById<Button>(R.id.btnOverlayStop)
        val btnYes = view.findViewById<Button>(R.id.btnConfirmYes)
        val btnNo = view.findViewById<Button>(R.id.btnConfirmNo)

        btnSpeak.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (PermissionHealHelper.hasAudioPermission(this)) {
                        btnSpeak.text = "松开"
                        AgentCoordinator.startVoiceCapture(this)
                    } else {
                        AgentCoordinator.appendMessage(
                            com.aifei.agent.model.MessageRole.SYSTEM,
                            "请先打开主界面授予麦克风录音权限"
                        )
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    btnSpeak.text = "说话"
                    AgentCoordinator.finishVoiceCaptureAndRun(this)
                    true
                }
                else -> false
            }
        }

        btnStop.setOnClickListener {
            AgentCoordinator.stopCurrentTask(this)
        }
        btnYes.setOnClickListener {
            AgentCoordinator.resolveConfirm(true)
        }
        btnNo.setOnClickListener {
            AgentCoordinator.resolveConfirm(false)
        }

        // Allow dragging the pill by its status header text.
        val tvStatus = view.findViewById<TextView>(R.id.tvOverlayStatus)
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        tvStatus.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = e.rawX
                    touchY = e.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX - touchX).toInt()
                    params.y = startY + (e.rawY - touchY).toInt()
                    wm.updateViewLayout(view, params)
                    true
                }
                else -> false
            }
        }

        wm.addView(view, params)
        overlayView = view
        layoutParams = params
    }

    private fun observeAgentState() {
        collectJob = scope.launch {
            AgentCoordinator.state.collectLatest { st ->
                val v = overlayView ?: return@collectLatest
                val tvStatus = v.findViewById<TextView>(R.id.tvOverlayStatus)
                val btnStop = v.findViewById<Button>(R.id.btnOverlayStop)
                val confirmBox = v.findViewById<LinearLayout>(R.id.layoutConfirmBox)
                val tvConfirmReason = v.findViewById<TextView>(R.id.tvConfirmReason)

                tvStatus.text = st.overlayText
                btnStop.visibility = if (st.isRunning) View.VISIBLE else View.GONE
                val reason = st.pendingConfirmReason
                if (reason != null) {
                    confirmBox.visibility = View.VISIBLE
                    tvConfirmReason.text = reason
                } else {
                    confirmBox.visibility = View.GONE
                }
            }
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "AI 飞助手悬浮服务",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("AI 飞助手正在后台守护")
            .setContentText("点击返回主界面，或在悬浮条按住“说话”")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        private const val CHANNEL_ID = "aifei_overlay_channel"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.aifei.agent.STOP_OVERLAY"

        fun start(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, FloatingOverlayService::class.java).apply {
                    action = ACTION_STOP
                }
            )
        }
    }
}
