package com.aifei.testapp

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.PopupMenu
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aifei.testapp.databinding.ActivityTestAdvancedListBinding

class TestAdvancedListActivity : TestBaseActivity() {
    private lateinit var binding: ActivityTestAdvancedListBinding
    private lateinit var adapter: AdvancedListAdapter
    private lateinit var touch: ItemTouchHelper
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestAdvancedListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val initial = (1..30).map { "条目 %02d".format(it) }
        adapter = AdvancedListAdapter(
            initial,
            onSelectionChanged = { updateStatus() },
            onLongPress = ::showRowMenu,
            onDragHandle = { view ->
                binding.recycler.findContainingViewHolder(view)?.let { touch.startDrag(it) }
            }
        )
        binding.recycler.layoutManager = LinearLayoutManager(this)
        binding.recycler.adapter = adapter
        binding.recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || loading || adapter.isFiltering()) return
                val manager = recyclerView.layoutManager as LinearLayoutManager
                if (manager.findLastVisibleItemPosition() >= adapter.itemCount - 2 && adapter.itemCount < 80) {
                    loading = true
                    binding.recycler.postDelayed({
                        adapter.addItems("新条目", 10)
                        loading = false
                        updateStatus()
                    }, 500)
                }
            }
        })
        binding.etSearch.setShowSoftInputOnFocus(false)
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                adapter.filter(s?.toString().orEmpty())
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.refresh.setOnRefreshListener {
            binding.recycler.postDelayed({
                adapter.addItems("刷新条目", 5)
                binding.refresh.isRefreshing = false
                updateStatus()
            }, 800)
        }
        binding.btnSelectAll.setOnClickListener {
            val check = adapter.selectedCount() < adapter.itemCount
            adapter.selectAll(check)
            binding.btnSelectAll.text = if (check) "取消全选" else "全选"
        }
        binding.btnAdvancedHome.setOnClickListener { finish() }

        touch = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        ) {
            override fun isLongPressDragEnabled(): Boolean = false

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                adapter.move(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val name = adapter.itemAt(viewHolder.bindingAdapterPosition)?.name
                adapter.removeAt(viewHolder.bindingAdapterPosition)
                updateStatus()
                if (name != null) {
                    binding.tvListStatus.text = "已删除：$name"
                }
            }
        })
        touch.attachToRecyclerView(binding.recycler)
        updateStatus()
    }

    private fun updateStatus() {
        binding.tvListStatus.text = "${adapter.selectedCount()} 项已选 / ${adapter.itemCount} 项可见"
    }

    private fun showRowMenu(view: View, name: String) {
        val position = binding.recycler.getChildAdapterPosition(view)
        val popup = PopupMenu(this, view)
        popup.menu.add("标记已选")
        popup.menu.add("删除")
        popup.setOnMenuItemClickListener { item ->
            when (item.title.toString()) {
                "标记已选" -> adapter.markAt(position)
                "删除" -> {
                    adapter.removeAt(position)
                    updateStatus()
                }
            }
            true
        }
        popup.show()
    }
}
