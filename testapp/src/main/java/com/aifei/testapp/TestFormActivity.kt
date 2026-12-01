package com.aifei.testapp

import android.os.Bundle
import com.aifei.testapp.databinding.ActivityTestFormBinding

class TestFormActivity : TestBaseActivity() {
    private lateinit var binding: ActivityTestFormBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestFormBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.etName.setShowSoftInputOnFocus(false)
        binding.etNote.setShowSoftInputOnFocus(false)

        binding.btnSubmit.setOnClickListener {
            val name = binding.etName.text.toString().trim()
            val note = binding.etNote.text.toString().trim()
            val agreed = binding.switchAgree.isChecked
            binding.tvFormResult.text = when {
                name.isEmpty() -> "提交失败：请输入姓名"
                !agreed -> "提交失败：请同意测试条款"
                else -> "提交成功：姓名=$name，备注=${note.ifEmpty { "无" }}"
            }
        }
        binding.btnFormHome.setOnClickListener { finish() }
    }
}
