package com.aifei.agent.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.aifei.agent.agent.AgentCoordinator
import com.aifei.agent.config.AgentConfigStore
import com.aifei.agent.config.PermissionHealHelper
import com.aifei.agent.databinding.ActivityMainBinding
import com.aifei.agent.model.MessageRole
import com.aifei.agent.service.AiFeiAccessibilityService
import com.aifei.agent.service.FloatingOverlayService
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val adapter = MessageAdapter()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissionBanner()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        AgentCoordinator.ensureTts(this)
        requestBasicPermissions()

        binding.rvMessages.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        binding.rvMessages.adapter = adapter

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.btnFixAccessibility.setOnClickListener {
            if (!PermissionHealHelper.trySelfHealAccessibility(this)) {
                PermissionHealHelper.openAccessibilitySettings(this)
            }
            refreshPermissionBanner()
        }

        binding.btnFixOverlay.setOnClickListener {
            PermissionHealHelper.openOverlaySettings(this)
        }

        binding.btnOverlayToggle.setOnClickListener {
            if (!PermissionHealHelper.hasOverlayPermission(this)) {
                PermissionHealHelper.openOverlaySettings(this)
                return@setOnClickListener
            }
            if (FloatingOverlayService.isRunning) {
                FloatingOverlayService.stop(this)
            } else {
                FloatingOverlayService.start(this)
            }
            refreshPermissionBanner()
        }

        binding.btnTestLoop.setOnClickListener {
            lifecycleScope.launch {
                val svc = AiFeiAccessibilityService.instance
                if (svc == null) {
                    AgentCoordinator.appendMessage(
                        MessageRole.SYSTEM,
                        "测试失败：无障碍服务未连接，请先开启无障碍。"
                    )
                    return@launch
                }
                val shot = svc.captureScreen()
                if (shot == null) {
                    AgentCoordinator.appendMessage(MessageRole.SYSTEM, "截图返回空，请检查系统权限。")
                } else {
                    AgentCoordinator.appendMessage(
                        MessageRole.SYSTEM,
                        "截图成功！分辨率 ${shot.screenWidth}x${shot.screenHeight}，包名 ${shot.packageName}，识别控件 ${shot.uiNodes.size} 个，图片 base64 长度 ${shot.jpegBase64.length}"
                    )
                }
            }
        }

        binding.btnSendText.setOnClickListener {
            val cmd = binding.etCommand.text?.toString().orEmpty().trim()
            if (cmd.isNotEmpty()) {
                binding.etCommand.setText("")
                AgentCoordinator.runGoal(this, cmd)
            }
        }

        binding.btnHoldToSpeak.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (!PermissionHealHelper.hasAudioPermission(this)) {
                        requestBasicPermissions()
                        return@setOnTouchListener true
                    }
                    binding.btnHoldToSpeak.text = "正在听您说话，松手立即执行..."
                    AgentCoordinator.startVoiceCapture(this)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    binding.btnHoldToSpeak.text = "按住说话（松开开始识别并执行）"
                    AgentCoordinator.finishVoiceCaptureAndRun(this)
                    true
                }
                else -> false
            }
        }

        lifecycleScope.launch {
            AgentCoordinator.state.collectLatest { st ->
                adapter.submitList(st.messages)
                if (st.messages.isNotEmpty()) {
                    binding.rvMessages.scrollToPosition(st.messages.size - 1)
                }
                binding.tvSubtitle.text = st.overlayText
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val cfg = AgentConfigStore(this).load()
        if (cfg.autoHealEnabled) {
            PermissionHealHelper.trySelfHealAccessibility(this)
        }
        refreshPermissionBanner()
    }

    private fun requestBasicPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun refreshPermissionBanner() {
        val a11yOk = PermissionHealHelper.isAccessibilityEnabled(this)
        val overlayOk = PermissionHealHelper.hasOverlayPermission(this)
        val audioOk = PermissionHealHelper.hasAudioPermission(this)
        val healOk = PermissionHealHelper.hasWriteSecureSettings(this)

        binding.tvPermissionSummary.text = buildString {
            append("无障碍: ").append(if (a11yOk) "已开启" else "未开启")
            append("  |  悬浮窗: ").append(if (overlayOk) "已开启" else "未开启")
            append("  |  录音: ").append(if (audioOk) "已授权" else "未授权")
            append("\n自愈权限(WRITE_SECURE_SETTINGS): ").append(if (healOk) "已激活" else "未授权(可用adb授权)")
        }

        binding.btnFixAccessibility.text = if (a11yOk) "无障碍正常" else "开启无障碍"
        binding.btnFixOverlay.text = if (overlayOk) "悬浮窗正常" else "开启悬浮窗"
        binding.btnOverlayToggle.text = if (FloatingOverlayService.isRunning) "关悬浮条" else "开悬浮条"
    }
}
