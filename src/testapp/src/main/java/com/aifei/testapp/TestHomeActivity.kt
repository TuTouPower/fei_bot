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
        binding.btnTabs.setOnClickListener {
            startActivity(Intent(this, TestTabsActivity::class.java))
        }
        binding.btnControls.setOnClickListener {
            startActivity(Intent(this, TestControlsActivity::class.java))
        }
        binding.btnAdvancedList.setOnClickListener {
            startActivity(Intent(this, TestAdvancedListActivity::class.java))
        }
        binding.btnWeb.setOnClickListener {
            startActivity(Intent(this, TestWebActivity::class.java))
        }
        binding.btnMedia.setOnClickListener {
            startActivity(Intent(this, TestMediaActivity::class.java))
        }
        binding.btnCanvas.setOnClickListener {
            startActivity(Intent(this, TestCanvasActivity::class.java))
        }
        route(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        route(intent)
    }

    private fun route(intent: Intent?) {
        when (intent?.data?.host) {
            "tabs" -> startActivity(Intent(this, TestTabsActivity::class.java))
            "controls" -> startActivity(Intent(this, TestControlsActivity::class.java))
            "list" -> startActivity(Intent(this, TestAdvancedListActivity::class.java))
            "web" -> startActivity(Intent(this, TestWebActivity::class.java))
            "media" -> startActivity(Intent(this, TestMediaActivity::class.java))
            "canvas" -> startActivity(Intent(this, TestCanvasActivity::class.java))
            "input" -> startActivity(Intent(this, TestInputProbeActivity::class.java))
        }
    }
}
