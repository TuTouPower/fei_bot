package com.aifei.testapp

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import com.aifei.testapp.databinding.ActivityTestTabsBinding
import com.aifei.testapp.databinding.ViewTestTabPageBinding
import com.google.android.material.tabs.TabLayoutMediator

class TestTabsActivity : TestBaseActivity() {
    private lateinit var binding: ActivityTestTabsBinding
    private val titles = listOf("首页", "发现", "我的")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestTabsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.pager.adapter = PageAdapter()
        TabLayoutMediator(binding.tabs, binding.pager) { tab, position ->
            tab.text = titles[position]
        }.attach()
        binding.pager.registerOnPageChangeCallback(object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                binding.tvTabsStatus.text = "当前标签：${position + 1} ${titles[position]}"
            }
        })
        binding.btnTabsHome.setOnClickListener { finish() }
    }

    private inner class PageAdapter : RecyclerView.Adapter<PageAdapter.Holder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val item = ViewTestTabPageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(item)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.binding.tvTabPage.text = "标签页 ${position + 1}：${titles[position]}"
            holder.binding.btnTabPage.setOnClickListener {
                Toast.makeText(this@TestTabsActivity, "点击了 ${titles[position]}", Toast.LENGTH_SHORT).show()
            }
        }

        override fun getItemCount() = titles.size

        inner class Holder(val binding: ViewTestTabPageBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
