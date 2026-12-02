package com.aifei.agent.ui

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.aifei.agent.R
import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.AgentStopHub
import com.aifei.agent.agent.AndroidKeystoreSecretStore
import com.aifei.agent.agent.LocalAgentStore
import com.aifei.agent.executor.BlePointerPolicy
import com.aifei.agent.executor.BlePointerPreferenceStore
import com.aifei.agent.executor.SharedPrefsBlePointerPreferenceStore

internal fun bindBlePointerPolicy(
    pointerGroup: RadioGroup,
    prefs: BlePointerPreferenceStore,
    deviceKey: String,
    onChanged: (BlePointerPolicy) -> Unit = {},
) {
    var current = prefs.loadPolicy()
    pointerGroup.check(
        when (current) {
            BlePointerPolicy.AUTO -> R.id.rbBlePointerAuto
            BlePointerPolicy.FORCE_ABS -> R.id.rbBlePointerAbs
            BlePointerPolicy.FORCE_REL -> R.id.rbBlePointerRel
        }
    )
    pointerGroup.setOnCheckedChangeListener { _, checkedId ->
        val selected = when (checkedId) {
            R.id.rbBlePointerAbs -> BlePointerPolicy.FORCE_ABS
            R.id.rbBlePointerRel -> BlePointerPolicy.FORCE_REL
            else -> BlePointerPolicy.AUTO
        }
        if (selected == current) return@setOnCheckedChangeListener
        current = selected
        prefs.savePolicy(selected)
        if (selected == BlePointerPolicy.AUTO) {
            prefs.clearDeviceProbe(deviceKey)
        }
        onChanged(selected)
    }
}

class AgentSettingsActivity : AppCompatActivity() {
    private val store by lazy { LocalAgentStore(this, AndroidKeystoreSecretStore(this)) }
    private val blePointerPrefs by lazy { SharedPrefsBlePointerPreferenceStore(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_agent_settings)

        val asrBase = findViewById<EditText>(R.id.etAsrBase)
        val asrKey = findViewById<EditText>(R.id.etAsrKey)
        val asrModel = findViewById<EditText>(R.id.etAsrModel)
        val vlmBase = findViewById<EditText>(R.id.etVlmBase)
        val vlmKey = findViewById<EditText>(R.id.etVlmKey)
        val vlmModel = findViewById<EditText>(R.id.etVlmModel)
        val maxSteps = findViewById<EditText>(R.id.etMaxSteps)
        val pointerGroup = findViewById<RadioGroup>(R.id.rgBlePointerPolicy)
        val status = findViewById<TextView>(R.id.tvConfigStatus)

        val config = store.loadConfig()
        asrBase.setText(config.asrBaseUrl)
        asrKey.setText(config.asrApiKey)
        asrModel.setText(config.asrModel)
        vlmBase.setText(config.vlmBaseUrl)
        vlmKey.setText(config.vlmApiKey)
        vlmModel.setText(config.vlmModel)
        maxSteps.setText(config.maxSteps.toString())
        val deviceKey = SharedPrefsBlePointerPreferenceStore.currentDeviceKey()
        bindBlePointerPolicy(pointerGroup, blePointerPrefs, deviceKey) { selected ->
            status.text = "已切换蓝牙指针模式：${selected.storageValue}"
        }
        status.text = "API Key 仅存于系统 Keystore，不写入明文日志。"

        findViewById<Button>(R.id.btnSaveConfig).setOnClickListener {
            val steps = maxSteps.text.toString().toIntOrNull() ?: AgentConfig.DEFAULT_MAX_STEPS
            val updated = config.copy(
                asrBaseUrl = asrBase.text.toString(),
                asrApiKey = asrKey.text.toString(),
                asrModel = asrModel.text.toString(),
                vlmBaseUrl = vlmBase.text.toString(),
                vlmApiKey = vlmKey.text.toString(),
                vlmModel = vlmModel.text.toString(),
                maxSteps = steps,
            )
            val error = updated.validationError()
            if (error != null) {
                status.text = error
            } else {
                store.saveConfig(updated)
                status.text = "已保存到本机；重启后保持。"
            }
        }

        findViewById<Button>(R.id.btnHardStop).setOnClickListener {
            AgentStopHub.hardStop()
            status.text = "已下发急停；HID 按键释放待 t036 集成后生效。"
        }
    }
}
