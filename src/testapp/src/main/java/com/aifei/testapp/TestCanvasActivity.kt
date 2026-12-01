package com.aifei.testapp

import android.os.Bundle
import com.aifei.testapp.databinding.ActivityTestCanvasBinding

class TestCanvasActivity : TestBaseActivity() {
    private lateinit var binding: ActivityTestCanvasBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestCanvasBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.canvasView.setGestureListener { gesture ->
            binding.tvCanvasStatus.text = "手势：$gesture / 笔画：${binding.canvasView.pathCount()}"
        }
        binding.btnCanvasClear.setOnClickListener {
            binding.canvasView.clear()
            binding.tvCanvasStatus.text = "画板已清空"
        }
        binding.btnCanvasUndo.setOnClickListener {
            binding.canvasView.undo()
            binding.tvCanvasStatus.text = "已撤销 / 笔画：${binding.canvasView.pathCount()}"
        }
        binding.btnCanvasHome.setOnClickListener { finish() }
    }
}
