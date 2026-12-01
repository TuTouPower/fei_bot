package com.aifei.testapp

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.aifei.testapp.databinding.ActivityTestUploadBinding
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class TestUploadActivity : TestBaseActivity() {
    private lateinit var binding: ActivityTestUploadBinding
    private var selectedName: String? = null
    private var selectedSize: Long = 0
    private var uploading = false

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) showFile(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestUploadBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnPickFile.setOnClickListener { pickFile.launch(arrayOf("*/*")) }
        binding.btnBuiltInFile.setOnClickListener { useBuiltInFile() }
        binding.btnUpload.setOnClickListener { startUpload() }
        binding.btnUploadHome.setOnClickListener { finish() }
    }

    private fun showFile(uri: Uri) {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "未知文件"
        var size = 0L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    name = cursor.getString(0) ?: name
                    if (!cursor.isNull(1)) size = cursor.getLong(1)
                }
            }
        select(name, size)
    }

    private fun useBuiltInFile() {
        val file = File(cacheDir, "sample.txt").apply {
            writeText("AI Fei test upload sample\n")
        }
        select(file.name, file.length())
    }

    private fun select(name: String, size: Long) {
        if (uploading) return
        selectedName = name
        selectedSize = size
        binding.tvFileInfo.text = "已选择文件：$name（$size 字节）"
        binding.tvUploadResult.text = "等待上传"
        binding.progressUpload.visibility = View.GONE
    }

    private fun startUpload() {
        val name = selectedName ?: run {
            binding.tvUploadResult.text = "请先选择文件"
            return
        }
        if (uploading) return
        uploading = true
        binding.btnUpload.isEnabled = false
        binding.progressUpload.visibility = View.VISIBLE
        binding.progressUpload.progress = 0
        lifecycleScope.launch {
            for (progress in 0..100 step 10) {
                binding.progressUpload.progress = progress
                binding.tvUploadResult.text = "上传中 $progress%"
                delay(120)
            }
            binding.tvUploadResult.text = "上传完成：$name（$selectedSize 字节）"
            uploading = false
            binding.btnUpload.isEnabled = true
        }
    }
}
