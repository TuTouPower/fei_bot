package com.aifei.testapp

import android.content.Intent
import android.os.Bundle
import com.aifei.testapp.databinding.ActivityTestHomeBinding

class TestHomeActivity : TestBaseActivity() {
    private lateinit var binding: ActivityTestHomeBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnList.setOnClickListener {
            startActivity(Intent(this, TestListActivity::class.java))
        }
        binding.btnForm.setOnClickListener {
            startActivity(Intent(this, TestFormActivity::class.java))
        }
        binding.btnUpload.setOnClickListener {
            startActivity(Intent(this, TestUploadActivity::class.java))
        }
        binding.btnCamera.setOnClickListener {
            startActivity(Intent(this, TestCameraActivity::class.java))
        }
        binding.btnInput.setOnClickListener {
            startActivity(Intent(this, TestInputProbeActivity::class.java))
        }
    }
}
