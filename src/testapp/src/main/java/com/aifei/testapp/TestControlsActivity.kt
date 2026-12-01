package com.aifei.testapp

import android.Manifest
import android.app.DatePickerDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.AdapterView
import android.widget.PopupMenu
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.aifei.testapp.databinding.ActivityTestControlsBinding
import com.aifei.testapp.databinding.ViewTestSheetBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import java.util.Calendar

class TestControlsActivity : TestBaseActivity() {
    private lateinit var binding: ActivityTestControlsBinding
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) postNotification() else show("通知权限未授权")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestControlsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        createNotificationChannel()

        binding.spinnerOptions.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                show("下拉框选择：${parent?.getItemAtPosition(position)}")
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        binding.radioGroup.setOnCheckedChangeListener { _: RadioGroup, checkedId: Int ->
            show(if (checkedId == R.id.radioA) "单选：A" else "单选：B")
        }
        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                show("滑杆：$progress")
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        binding.switchControl.setOnCheckedChangeListener { _, checked ->
            show("开关：${if (checked) "开" else "关"}")
        }

        binding.btnDialog.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("测试对话框")
                .setMessage("这是系统对话框，请选择一个操作。")
                .setPositiveButton("确定") { _, _ -> show("对话框：确定") }
                .setNegativeButton("取消") { _, _ -> show("对话框：取消") }
                .show()
        }
        binding.btnSheet.setOnClickListener { showSheet() }
        binding.btnPopup.setOnClickListener { showPopup() }
        binding.btnDate.setOnClickListener { showDatePicker() }
        binding.btnTime.setOnClickListener { showTimePicker() }
        binding.btnSnackbar.setOnClickListener {
            Snackbar.make(binding.root, "这是 Snackbar", Snackbar.LENGTH_SHORT).show()
            show("已显示 Snackbar")
        }
        binding.btnToast.setOnClickListener {
            Toast.makeText(this, "这是 Toast", Toast.LENGTH_SHORT).show()
            show("已显示 Toast")
        }
        binding.btnNotify.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                postNotification()
            }
        }
        binding.btnCopy.setOnClickListener {
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("AI Fei Test", "AI Fei clipboard text"))
            show("已复制到剪贴板")
        }
        binding.btnPaste.setOnClickListener {
            val clipboard = getSystemService(ClipboardManager::class.java)
            val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            show("剪贴板：${text.ifEmpty { "空" }}")
        }
        binding.btnShare.setOnClickListener {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "AI Fei 测试分享文本")
            }
            startActivity(Intent.createChooser(send, "分享测试"))
            show("已打开系统分享")
        }
        binding.btnControlsHome.setOnClickListener { finish() }
    }

    private fun show(text: String) {
        binding.tvControlsResult.text = text
    }

    private fun showSheet() {
        val sheetBinding = ViewTestSheetBinding.inflate(LayoutInflater.from(this))
        val dialog = BottomSheetDialog(this)
        dialog.setContentView(sheetBinding.root)
        sheetBinding.btnSheetOne.setOnClickListener {
            show("底部弹窗：选项一")
            dialog.dismiss()
        }
        sheetBinding.btnSheetTwo.setOnClickListener {
            show("底部弹窗：取消")
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun showPopup() {
        val popup = PopupMenu(this, binding.btnPopup)
        popup.menu.add("弹出项一")
        popup.menu.add("弹出项二")
        popup.menu.add("弹出项三")
        popup.setOnMenuItemClickListener { item ->
            show("弹出菜单：${item.title}")
            true
        }
        popup.show()
    }

    private fun showDatePicker() {
        val now = Calendar.getInstance()
        DatePickerDialog(
            this,
            { _, year, month, day -> show("日期：$year-${month + 1}-$day") },
            now.get(Calendar.YEAR),
            now.get(Calendar.MONTH),
            now.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun showTimePicker() {
        val now = Calendar.getInstance()
        TimePickerDialog(
            this,
            { _, hour, minute -> show("时间：%02d:%02d".format(hour, minute)) },
            now.get(Calendar.HOUR_OF_DAY),
            now.get(Calendar.MINUTE),
            true
        ).show()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("test_notifications", "测试通知", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun postNotification() {
        val notification = NotificationCompat.Builder(this, "test_notifications")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("AI 飞测试通知")
            .setContentText("这是一条测试通知")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        if (NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            NotificationManagerCompat.from(this).notify(2001, notification)
            show("已发送通知")
        } else {
            show("通知被系统关闭")
        }
    }
}
