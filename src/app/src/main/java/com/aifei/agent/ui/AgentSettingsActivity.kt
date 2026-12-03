package com.aifei.agent.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.aifei.agent.R
import com.aifei.agent.agent.AgentBackup
import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.AgentScopeMode
import com.aifei.agent.agent.AndroidKeystoreSecretStore
import com.aifei.agent.agent.LocalAgentStore
import com.aifei.agent.agent.SecretStore
import com.aifei.agent.agent.StandaloneAgentHost
import com.aifei.agent.executor.BlePointerPolicy
import com.aifei.agent.executor.BlePointerPreferenceStore
import com.aifei.agent.executor.SharedPrefsBlePointerPreferenceStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.buffer
import okio.source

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
            prefs.clearAllDeviceProbes()
        }
        onChanged(selected)
    }
}

class AgentSettingsActivity : AppCompatActivity() {
    private val store by lazy {
        val secrets = secretStoreFactory?.invoke(this) ?: AndroidKeystoreSecretStore(this)
        LocalAgentStore(this, secrets)
    }
    private val blePointerPrefs by lazy { SharedPrefsBlePointerPreferenceStore(this) }
    private var pendingConnectAction: (() -> Unit)? = null
    private val exportBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        uri?.let { requestBackupPassphrase(it, restore = false) }
    }
    private val restoreBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { requestBackupPassphrase(it, restore = true) }
    }
    private val pickOtaFirmware = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { importOtaFirmware(it) }
    }
    private val bluetoothConnectPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingConnectAction
        pendingConnectAction = null
        if (granted) {
            action?.invoke()
        } else {
            findViewById<TextView>(R.id.tvConfigStatus)?.text = "请允许「附近设备」蓝牙权限以连接外设。"
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StandaloneAgentHost.ensureInitialized()
        setContentView(R.layout.activity_agent_settings)

        val focusSection = intent.getStringExtra(EXTRA_FOCUS_SECTION)

        val asrBase = findViewById<EditText>(R.id.etAsrBase)
        val asrKey = findViewById<EditText>(R.id.etAsrKey)
        val asrModel = findViewById<EditText>(R.id.etAsrModel)
        val vlmBase = findViewById<EditText>(R.id.etVlmBase)
        val vlmKey = findViewById<EditText>(R.id.etVlmKey)
        val vlmModel = findViewById<EditText>(R.id.etVlmModel)
        val maxSteps = findViewById<EditText>(R.id.etMaxSteps)
        val captureShortSide = findViewById<EditText>(R.id.etCaptureShortSide)
        val hidToken = findViewById<EditText>(R.id.etHidToken)
        val peripheralStatus = findViewById<TextView>(R.id.tvPeripheralStatus)
        val wakeSpinner = findViewById<Spinner>(R.id.spinnerWakeWord)
        val otaFirmwareInfo = findViewById<TextView>(R.id.tvOtaFirmwareInfo)
        val otaPackageStatus = findViewById<TextView>(R.id.tvOtaPackageStatus)
        val selectOtaBtn = findViewById<Button>(R.id.btnSelectOtaFirmware)
        val startOtaBtn = findViewById<Button>(R.id.btnStartOta)
        val abortOtaBtn = findViewById<Button>(R.id.btnAbortOta)
        val otaProgressBar = findViewById<ProgressBar>(R.id.pbOtaProgress)
        val otaProgressText = findViewById<TextView>(R.id.tvOtaProgress)
        val pointerGroup = findViewById<RadioGroup>(R.id.rgBlePointerPolicy)
        val scopeGroup = findViewById<RadioGroup>(R.id.rgScopeMode)
        val announceStepsCheck = findViewById<CheckBox>(R.id.cbAnnounceSteps)
        val status = findViewById<TextView>(R.id.tvConfigStatus)

        val saveButton = findViewById<Button>(R.id.btnSaveConfig)
        val config = runCatching { store.loadConfig() }.getOrElse {
            saveButton.isEnabled = false
            AgentConfig()
        }
        asrBase.setText(config.asrBaseUrl)
        asrKey.setText(config.asrApiKey)
        asrModel.setText(config.asrModel)
        vlmBase.setText(config.vlmBaseUrl)
        vlmKey.setText(config.vlmApiKey)
        vlmModel.setText(config.vlmModel)
        maxSteps.setText(config.maxSteps.toString())
        captureShortSide.setText(config.captureMaxShortSide.toString())
        hidToken.setText(config.hidToken)
        scopeGroup.check(
            when (config.scopeMode) {
                AgentScopeMode.DAILY -> R.id.rbScopeDaily
                AgentScopeMode.DEV_TEST -> R.id.rbScopeDevTest
            }
        )
        announceStepsCheck.isChecked = config.announceSteps

        val wakeWords = mutableListOf<String>()
        val wakeAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, wakeWords).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        wakeSpinner.adapter = wakeAdapter

        val applyWakeButton = findViewById<Button>(R.id.btnApplyWakeWord)
        val unpairButton = findViewById<Button>(R.id.btnUnpairPeripheral)

        fun renderPeripheral() {
            val snap = StandaloneAgentHost.peripheralState.value
            val desired = snap.activeWakeWord.takeIf { snap.connected }.orEmpty()
            peripheralStatus.text = buildString {
                append(snap.linkSummary)
                when {
                    snap.blePaired == true -> append(" ｜ 主人已绑定")
                    snap.blePaired == false && snap.pairingWindowOpen == true ->
                        append(" ｜ 配对窗开放中（剩余 ${snap.pairingWindowRemainingSec ?: 0} 秒）")
                    snap.blePaired == false && snap.pairingWindowOpen == false ->
                        append(" ｜ 未绑定且配对窗已关闭")
                }
                when {
                    !snap.connected -> Unit
                    snap.wakeCatalogError != null -> append(" ｜ ").append(snap.wakeCatalogError)
                    desired.isNotBlank() -> append(" ｜ 当前唤醒词：").append(desired)
                    snap.wakeWords.isEmpty() -> append(" ｜ 板载无可用唤醒词")
                }
            }
            if (wakeWords != snap.wakeWords) {
                wakeWords.clear()
                wakeWords.addAll(snap.wakeWords)
                wakeAdapter.notifyDataSetChanged()
            }
            val selectedIndex = wakeWords.indexOf(desired).takeIf { it >= 0 } ?: 0
            if (wakeWords.isNotEmpty() && wakeSpinner.selectedItemPosition != selectedIndex) {
                wakeSpinner.setSelection(selectedIndex)
            }
            applyWakeButton.isEnabled = snap.connected && wakeWords.isNotEmpty()
            unpairButton.isEnabled = snap.connected
            otaFirmwareInfo.text = when {
                !snap.connected -> "当前固件：未连接外设"
                snap.fwVersion.isBlank() -> "当前固件：未知（外设未回报 OTA 信息）"
                else -> buildString {
                    append("当前固件：v").append(snap.fwVersion)
                    if (snap.otaSlot.isNotBlank()) append(" ｜ 分区 ").append(snap.otaSlot)
                    if (snap.otaState.isNotBlank()) append(" ｜ ").append(snap.otaState)
                    if (snap.otaRollbackDetected) {
                        append(" ｜ 已自动回滚（失败槽位：").append(snap.otaLastInvalidSlot ?: "未知").append("）")
                    }
                }
            }
        }
        renderPeripheral()

        fun renderOta() {
            val otaSnap = StandaloneAgentHost.otaState.value
            val peripheral = StandaloneAgentHost.peripheralState.value
            otaPackageStatus.text = otaSnap.selectedSummary
            selectOtaBtn.isEnabled = !otaSnap.active
            startOtaBtn.isEnabled = !otaSnap.active && otaSnap.selectedImage != null && peripheral.connected
            abortOtaBtn.isEnabled = otaSnap.active
            otaProgressBar.visibility = if (otaSnap.active || otaSnap.progressPercent > 0) View.VISIBLE else View.GONE
            otaProgressBar.progress = otaSnap.progressPercent
            otaProgressText.text = otaSnap.errorMessage?.let { "错误：$it" } ?: otaSnap.statusMessage
        }
        renderOta()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    StandaloneAgentHost.peripheralState.collect {
                        renderPeripheral()
                        renderOta()
                    }
                }
                launch {
                    StandaloneAgentHost.otaState.collect { renderOta() }
                }
            }
        }

        val deviceKey = SharedPrefsBlePointerPreferenceStore.currentDeviceKey(
            StandaloneAgentHost.activeTransport()?.peripheralIdentity()?.address
        )
        bindBlePointerPolicy(pointerGroup, blePointerPrefs, deviceKey) { selected ->
            status.text = "已切换蓝牙指针模式：${selected.storageValue}"
        }
        status.text = if (saveButton.isEnabled) {
            "设置、密钥、任务历史和偏好记忆在本机加密保存。"
        } else {
            "无法读取本机数据。可验证并恢复加密备份。"
        }
        findViewById<Button>(R.id.btnExportAgentBackup).setOnClickListener {
            exportBackup.launch("aifei-agent-backup.aifei")
        }
        findViewById<Button>(R.id.btnRestoreAgentBackup).setOnClickListener {
            restoreBackup.launch(arrayOf("*/*"))
        }

        fun doConnectPeripheral() {
            val token = hidToken.text.toString().trim()
            status.text = "正在连接外设并读取板载唤醒词…"
            lifecycleScope.launch {
                val snap = withContext(Dispatchers.IO) {
                    StandaloneAgentHost.connectPeripheral(applicationContext, token)
                }
                status.text = snap.lastError ?: snap.linkSummary
            }
        }

        findViewById<Button>(R.id.btnConnectPeripheral).setOnClickListener {
            if (!hasBluetoothConnectPermission()) {
                pendingConnectAction = ::doConnectPeripheral
                bluetoothConnectPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                doConnectPeripheral()
            }
        }

        unpairButton.setOnClickListener {
            if (!StandaloneAgentHost.peripheralState.value.connected) {
                status.text = "外设未连接"
                return@setOnClickListener
            }
            unpairButton.isEnabled = false
            status.text = "正在解除外设绑定并重开 3 分钟配对窗…"
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    StandaloneAgentHost.unpairPeripheral()
                }
                val snap = StandaloneAgentHost.peripheralState.value
                status.text = if (ok) {
                    "已解除绑定，请在新手机蓝牙中配对并重新连接外设。"
                } else {
                    unpairButton.isEnabled = snap.connected
                    snap.lastError ?: "解除外设绑定失败"
                }
            }
        }

        findViewById<Button>(R.id.btnApplyWakeWord).setOnClickListener {
            if (!StandaloneAgentHost.peripheralState.value.connected) {
                status.text = "外设未连接"
                return@setOnClickListener
            }
            val selectedWord = wakeSpinner.selectedItem?.toString().orEmpty()
            if (selectedWord.isBlank()) {
                status.text = "暂无可切换唤醒词"
                return@setOnClickListener
            }
            status.text = "正在切换板载唤醒词：$selectedWord…"
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    StandaloneAgentHost.selectWakeWord(selectedWord)
                }
                status.text = if (ok) "已切换板载唤醒词：$selectedWord" else "外设未连接或切换唤醒词失败"
            }
        }

        bindOtaControls(
            hidToken = hidToken,
            otaProgressText = otaProgressText,
            status = status,
            selectOtaBtn = selectOtaBtn,
            startOtaBtn = startOtaBtn,
            abortOtaBtn = abortOtaBtn,
        )

        saveButton.setOnClickListener {
            val steps = maxSteps.text.toString().toIntOrNull() ?: AgentConfig.DEFAULT_MAX_STEPS
            val shortSideText = captureShortSide.text.toString().trim()
            val shortSide = if (shortSideText.isEmpty()) {
                AgentConfig.DEFAULT_CAPTURE_SHORT_SIDE.also {
                    captureShortSide.setText(it.toString())
                }
            } else {
                shortSideText.toIntOrNull() ?: -1
            }
            val selectedScope = if (scopeGroup.checkedRadioButtonId == R.id.rbScopeDevTest) {
                AgentScopeMode.DEV_TEST
            } else {
                AgentScopeMode.DAILY
            }
            val updated = config.copy(
                asrBaseUrl = asrBase.text.toString(),
                asrApiKey = asrKey.text.toString(),
                asrModel = asrModel.text.toString(),
                vlmBaseUrl = vlmBase.text.toString(),
                vlmApiKey = vlmKey.text.toString(),
                vlmModel = vlmModel.text.toString(),
                hidToken = hidToken.text.toString().trim(),
                scopeMode = selectedScope,
                announceSteps = announceStepsCheck.isChecked,
                maxSteps = steps,
                captureMaxShortSide = shortSide,
            )
            val error = updated.validationError()
            if (error != null) {
                status.text = error
            } else {
                saveButton.isEnabled = false
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { store.saveConfig(updated) }
                        status.text = "已保存到本机；重启后保持。"
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        status.text = "保存失败；请核对本机存储后重试。"
                    } finally {
                        saveButton.isEnabled = true
                    }
                }
            }
        }

        findViewById<Button>(R.id.btnHardStop).setOnClickListener {
            val elapsed = StandaloneAgentHost.hardStop()
            status.text = "已下发急停并释放外设（${elapsed}ms）。"
        }

        val targetView = when (focusSection) {
            ReadinessDiagnostics.SECTION_ASR -> asrBase
            ReadinessDiagnostics.SECTION_VLM -> vlmBase
            ReadinessDiagnostics.SECTION_PERIPHERAL -> hidToken
            ReadinessDiagnostics.SECTION_BACKUP -> findViewById<Button>(R.id.btnRestoreAgentBackup)
            else -> null
        }
        targetView?.post {
            if (!isDestroyed) {
                if (!targetView.requestFocus()) targetView.requestFocusFromTouch()
                targetView.parent?.requestChildFocus(targetView, targetView)
            }
        }
    }

    private fun requestBackupPassphrase(uri: Uri, restore: Boolean) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
        }
        val status = findViewById<TextView>(R.id.tvConfigStatus)
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (restore) "验证并恢复备份" else "为备份设置独立口令")
            .setMessage(if (restore) {
                "验证通过后将替换本机设置、密钥、任务历史和偏好记忆。"
            } else {
                "请输入至少 12 个字符的口令。换机恢复需要此口令。"
            })
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton(if (restore) "恢复" else "导出", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text
                if (value.length < AgentBackup.MIN_PASSPHRASE_LENGTH) {
                    input.error = "请输入至少 12 个字符的备份口令"
                    return@setOnClickListener
                }
                val passphrase = CharArray(value.length) { value[it] }
                value.clear()
                dialog.dismiss()
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (restore) {
                                store.restoreBackup(readBackup(uri), passphrase)
                            } else {
                                val backup = store.exportBackup(passphrase)
                                val stream = checkNotNull(contentResolver.openOutputStream(uri, "wt"))
                                stream.use { it.write(backup.toByteArray(Charsets.UTF_8)) }
                                store.verifyBackup(readBackup(uri), passphrase)
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        status.text = if (restore) "恢复失败。请核对文件和备份口令。" else "导出或回读验证失败。"
                        return@launch
                    } finally {
                        passphrase.fill('\u0000')
                    }
                    if (restore) {
                        val disconnected = runCatching {
                            StandaloneAgentHost.hardStop()
                            StandaloneAgentHost.disconnectPeripheral()
                        }
                        if (disconnected.isSuccess) {
                            recreate()
                        } else {
                            findViewById<Button>(R.id.btnSaveConfig).isEnabled = false
                            status.text = "已恢复备份；外设未能断开，请重新打开设置并连接。"
                        }
                    } else {
                        status.text = "加密备份已导出并通过回读验证。"
                    }
                }
            }
        }
        dialog.setOnDismissListener { input.text.clear() }
        dialog.show()
    }

    private fun bindOtaControls(
        hidToken: EditText,
        otaProgressText: TextView,
        status: TextView,
        selectOtaBtn: Button,
        startOtaBtn: Button,
        abortOtaBtn: Button,
    ) {
        selectOtaBtn.setOnClickListener {
            pickOtaFirmware.launch(arrayOf("application/octet-stream", "*/*"))
        }

        startOtaBtn.setOnClickListener {
            val token = hidToken.text.toString().trim().ifEmpty {
                StandaloneAgentHost.activeHidToken()
            }
            if (token.isEmpty()) {
                val msg = "请先填写外设鉴权口令（HID Token）"
                otaProgressText.text = msg
                status.text = msg
                return@setOnClickListener
            }
            StandaloneAgentHost.startOtaUpgrade(applicationContext, token)
        }

        abortOtaBtn.setOnClickListener {
            StandaloneAgentHost.abortOtaUpgrade()
        }
    }

    internal fun importOtaFirmware(uri: Uri) {
        val displayName = resolveFileName(uri)
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val opened = runCatching { contentResolver.openInputStream(uri) }
                val stream = opened.getOrNull()
                if (opened.isFailure || stream == null) {
                    val detail = opened.exceptionOrNull()?.message ?: "文件流不可用"
                    StandaloneAgentHost.reportOtaSelectionError("无法读取所选固件文件（$displayName：$detail）")
                } else {
                    stream.use { input ->
                        StandaloneAgentHost.selectOtaFirmware(displayName, input)
                    }
                }
            }
        }
    }

    private fun resolveFileName(uri: Uri): String {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment ?: "firmware.bin"
    }

    private fun readBackup(uri: Uri): String {
        val stream = checkNotNull(contentResolver.openInputStream(uri))
        return stream.source().buffer().use {
            require(!it.request(AgentBackup.MAX_BYTES + 1)) { "备份文件超限" }
            it.readUtf8()
        }
    }

    companion object {
        internal const val EXTRA_FOCUS_SECTION = "aifei.extra.FOCUS_SECTION"
        internal var secretStoreFactory: ((Context) -> SecretStore)? = null
    }
}
