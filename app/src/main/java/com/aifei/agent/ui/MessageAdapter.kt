package com.aifei.agent.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.aifei.agent.R
import com.aifei.agent.model.ChatMessage
import com.aifei.agent.model.MessageRole

class MessageAdapter : RecyclerView.Adapter<MessageAdapter.Holder>() {
    private val items = mutableListOf<ChatMessage>()

    fun submitList(newItems: List<ChatMessage>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_chat_message, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val container: LinearLayout = view.findViewById(R.id.bubbleContainer)
        private val tvRole: TextView = view.findViewById(R.id.tvRole)
        private val tvContent: TextView = view.findViewById(R.id.tvContent)

        fun bind(item: ChatMessage) {
            val ctx = itemView.context
            when (item.role) {
                MessageRole.USER -> {
                    tvRole.text = "您说"
                    container.setBackgroundColor(ContextCompat.getColor(ctx, R.color.user_bubble))
                }
                MessageRole.AI -> {
                    tvRole.text = "AI 飞"
                    container.setBackgroundColor(ContextCompat.getColor(ctx, R.color.ai_bubble))
                }
                MessageRole.SYSTEM -> {
                    tvRole.text = "执行日志"
                    container.setBackgroundColor(ContextCompat.getColor(ctx, R.color.system_bubble))
                }
            }
            tvContent.text = item.content
        }
    }
}
