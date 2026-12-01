package com.aifei.testapp

import android.graphics.Color
import android.os.Bundle
import android.widget.CheckBox
import android.widget.TextView
import com.aifei.testapp.databinding.ActivityTestListBinding

class TestListActivity : TestBaseActivity() {
    private lateinit var binding: ActivityTestListBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        for (index in 1..30) {
            val row = CheckBox(this).apply {
                text = "条目 %02d".format(index)
                textSize = 17f
                setPadding(0, 18, 0, 18)
            }
            binding.listContainer.addView(row)
        }
        binding.listContainer.addView(
            TextView(this).apply {
                text = "列表底部：已到达"
                textSize = 16f
                setTextColor(Color.parseColor("#15803D"))
                setPadding(0, 32, 0, 32)
            }
        )
        binding.btnListHome.setOnClickListener { finish() }
    }
}
