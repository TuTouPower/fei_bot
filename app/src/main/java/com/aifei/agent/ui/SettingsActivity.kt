package com.aifei.agent.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.aifei.agent.BuildConfig
import com.aifei.agent.config.AgentConfig
import com.aifei.agent.config.AgentConfigStore
import com.aifei.agent.databinding.ActivitySettingsBinding
import com.aifei.agent.net.LlmVisionClient
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var store: AgentConfigStore
    private val llmClient = LlmVisionClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        store = AgentConfigStore(this)

        loadIntoForm(store.load())

        binding.btnBack.setOnClickListener { finish() }

        binding.btnPresetAdb.setOnClickListener {
            binding.etLlmBaseUrl.setText("http://127.0.0.1:7864/v1")
            if (binding.etProxyHost.text.isNullOrBlank()) {
                binding.etProxyHost.setText("127.0.0.1")
                binding.etProxyPort.setText("7890")
            }
            Toast.makeText(this, "已填入 USB adb reverse 转发地址", Toast.LENGTH_SHORT).show()
        }

        binding.btnPresetLan.setOnClickListener {
            val lanIp = BuildConfig.DEFAULT_MAC_LAN_IP.ifBlank { "192.168.31.76" }
            binding.etLlmBaseUrl.setText("http://$lanIp:7864/v1")
            Toast.makeText(this, "已填入局域网 Mac 地址 ($lanIp)", Toast.LENGTH_SHORT).show()
        }

        binding.btnSave.setOnClickListener {
            val saved = readFromForm()
            store.save(saved)
            Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
        }

        binding.btnTestLlm.setOnClickListener {
            val current = readFromForm()
            store.save(current)
            binding.tvTestResult.text = "正在连接 ${current.llmBaseUrl} (${current.llmModel}) ..."
            lifecycleScope.launch {
                try {
                    val reply = llmClient.testConnection(current)
                    binding.tvTestResult.text = reply
                } catch (e: Throwable) {
                    binding.tvTestResult.text = "连接失败：${e.message}"
                }
            }
        }
    }

    private fun loadIntoForm(cfg: AgentConfig) {
        binding.etLlmBaseUrl.setText(cfg.llmBaseUrl)
        binding.etLlmApiKey.setText(cfg.llmApiKey)
        binding.etLlmModel.setText(cfg.llmModel)
        binding.etWhisperUrl.setText(cfg.whisperUrl)
        binding.etWhisperApiKey.setText(cfg.whisperApiKey)
        binding.etWhisperModel.setText(cfg.whisperModel)
        binding.etProxyHost.setText(cfg.proxyHost)
        binding.etProxyPort.setText(if (cfg.proxyPort > 0) cfg.proxyPort.toString() else "")
        binding.cbTtsEnabled.isChecked = cfg.ttsEnabled
        binding.cbSafetyGuard.isChecked = cfg.safetyGuardEnabled
        binding.cbAutoHeal.isChecked = cfg.autoHealEnabled
    }

    private fun readFromForm(): AgentConfig {
        val current = store.load()
        return current.copy(
            llmBaseUrl = binding.etLlmBaseUrl.text.toString().trim(),
            llmApiKey = binding.etLlmApiKey.text.toString().trim(),
            llmModel = binding.etLlmModel.text.toString().trim(),
            whisperUrl = binding.etWhisperUrl.text.toString().trim(),
            whisperApiKey = binding.etWhisperApiKey.text.toString().trim(),
            whisperModel = binding.etWhisperModel.text.toString().trim(),
            proxyHost = binding.etProxyHost.text.toString().trim(),
            proxyPort = binding.etProxyPort.text.toString().trim().toIntOrNull() ?: 7890,
            ttsEnabled = binding.cbTtsEnabled.isChecked,
            safetyGuardEnabled = binding.cbSafetyGuard.isChecked,
            autoHealEnabled = binding.cbAutoHeal.isChecked
        )
    }
}
