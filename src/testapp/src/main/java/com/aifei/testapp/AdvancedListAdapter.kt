package com.aifei.testapp

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aifei.testapp.databinding.ItemTestRowBinding

class AdvancedListAdapter(
    initial: List<String>,
    private val onSelectionChanged: () -> Unit,
    private val onLongPress: (View, String) -> Unit,
    private val onDragHandle: (View) -> Unit
) : RecyclerView.Adapter<AdvancedListAdapter.Holder>() {
    data class Row(val name: String, var checked: Boolean = false)

    private val all = initial.map { Row(it) }.toMutableList()
    private val visible = all.toMutableList()
    private var query = ""

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemTestRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = visible[position]
        holder.binding.rowCheck.setOnCheckedChangeListener(null)
        holder.binding.rowCheck.isChecked = row.checked
        holder.binding.rowText.text = row.name
        holder.binding.rowCheck.setOnCheckedChangeListener { _, checked ->
            row.checked = checked
            onSelectionChanged()
        }
        holder.binding.root.setOnClickListener {
            holder.binding.rowCheck.isChecked = !holder.binding.rowCheck.isChecked
        }
        holder.binding.root.setOnLongClickListener { view ->
            onLongPress(view, row.name)
            true
        }
        holder.binding.rowDrag.setOnTouchListener { view, event ->
            if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                onDragHandle(view)
                true
            } else {
                false
            }
        }
    }

    override fun getItemCount() = visible.size

    fun itemAt(position: Int): Row? = visible.getOrNull(position)

    fun filter(text: String) {
        query = text.trim()
        visible.clear()
        visible.addAll(all.filter(::matchesQuery))
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun selectAll(checked: Boolean) {
        visible.forEach { it.checked = checked }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun addItems(prefix: String, count: Int) {
        val start = all.size + 1
        repeat(count) { index ->
            val row = Row("$prefix %02d".format(start + index))
            all.add(row)
            if (matchesQuery(row)) visible.add(row)
        }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun removeAt(position: Int): Row? {
        val row = visible.getOrNull(position) ?: return null
        visible.removeAt(position)
        all.removeAll { it === row }
        notifyItemRemoved(position)
        onSelectionChanged()
        return row
    }

    fun markAt(position: Int) {
        val row = visible.getOrNull(position) ?: return
        row.checked = true
        notifyItemChanged(position)
        onSelectionChanged()
    }

    fun move(from: Int, to: Int) {
        if (from !in visible.indices || to !in visible.indices) return
        val row = visible.removeAt(from)
        visible.add(to, row)
        // Rewrite only the slots occupied by matching rows so hidden rows stay in place.
        var visibleIndex = 0
        for (index in all.indices) {
            if (matchesQuery(all[index])) all[index] = visible[visibleIndex++]
        }
        notifyItemMoved(from, to)
    }

    fun areAllVisibleSelected() = visible.isNotEmpty() && visible.all { it.checked }

    fun selectedCount() = all.count { it.checked }

    fun isFiltering() = query.isNotEmpty()

    private fun matchesQuery(row: Row) = row.name.contains(query, ignoreCase = true)

    inner class Holder(val binding: ItemTestRowBinding) : RecyclerView.ViewHolder(binding.root)
}
