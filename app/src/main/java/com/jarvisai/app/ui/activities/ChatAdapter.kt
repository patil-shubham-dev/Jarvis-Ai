package com.jarvisai.app.ui.activities

import android.animation.ValueAnimator
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.jarvisai.app.R
import com.jarvisai.app.data.models.ChatMessage
import com.jarvisai.app.data.models.MessageRole
import com.jarvisai.app.databinding.ItemMessageAssistantBinding
import com.jarvisai.app.databinding.ItemMessageUserBinding
import io.noties.markwon.Markwon

class ChatAdapter : ListAdapter<ChatMessage, RecyclerView.ViewHolder>(ChatMessageDiffCallback()) {
    private var markwon: Markwon? = null

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position).role) {
            MessageRole.USER -> VIEW_TYPE_USER
            MessageRole.ERROR -> VIEW_TYPE_ERROR
            else -> VIEW_TYPE_ASSISTANT
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        if (markwon == null) {
            markwon = Markwon.create(parent.context)
        }
        return when (viewType) {
            VIEW_TYPE_USER -> UserViewHolder(
                ItemMessageUserBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            )
            VIEW_TYPE_ERROR -> AssistantViewHolder(
                ItemMessageAssistantBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            ).apply { isError = true }
            else -> AssistantViewHolder(
                ItemMessageAssistantBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is UserViewHolder -> holder.bind(getItem(position), position)
            is AssistantViewHolder -> holder.bind(getItem(position), position)
        }
    }

    inner class UserViewHolder(private val binding: ItemMessageUserBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(message: ChatMessage, position: Int) {
            markwon?.setMarkdown(binding.textMessage, message.content)
            // One time per exchange: the assistant reply carries it, except
            // when a user message is the last thing in the thread.
            binding.textTimestamp.text = formatTime(message.timestamp)
            binding.textTimestamp.visibility =
                if (position == itemCount - 1) View.VISIBLE else View.GONE
        }
    }

    inner class AssistantViewHolder(private val binding: ItemMessageAssistantBinding) :
        RecyclerView.ViewHolder(binding.root) {
        var isError = false
        private var thinkingAnimator: ValueAnimator? = null

        fun bind(message: ChatMessage, position: Int) {
            stopThinkingAnimation()
            resetAppearance()

            when {
                isError -> bindError(message)
                message.isSystemUpdate -> bindSystemUpdate(message)
                else -> bindAssistant(message)
            }

            if (!isError && message.content == THINKING_PLACEHOLDER) {
                startThinkingAnimation(binding.textMessage)
            } else {
                stopThinkingAnimation()
            }
            binding.textTimestamp.text = formatTime(message.timestamp)
            binding.textTimestamp.visibility = when {
                message.isSystemUpdate && !isError -> View.GONE
                shouldShowAssistantTime(position) -> View.VISIBLE
                else -> View.GONE
            }
        }

        private fun resetAppearance() {
            val context = binding.root.context
            binding.imageAvatar.visibility = View.VISIBLE
            binding.textAssistantName.visibility = View.GONE
            binding.textMessage.alpha = 1f
            binding.textMessage.textSize = 15f
            binding.root.setPadding(
                dp(16), dp(6), dp(16), dp(6)
            )
            binding.cardMessage.setCardBackgroundColor(
                ContextCompat.getColor(context, R.color.raised)
            )
            binding.cardMessage.strokeColor = ContextCompat.getColor(context, R.color.line)
            binding.cardMessage.strokeWidth = dp(1)
            binding.textMessage.setTextColor(ContextCompat.getColor(context, R.color.ink))
        }

        private fun bindError(message: ChatMessage) {
            val context = binding.root.context
            binding.imageAvatar.visibility = View.GONE
            binding.textAssistantName.visibility = View.VISIBLE
            binding.textAssistantName.text = context.getString(R.string.message_error_label)
            binding.textAssistantName.setTextColor(ContextCompat.getColor(context, R.color.bad))
            binding.cardMessage.setCardBackgroundColor(
                ContextCompat.getColor(context, R.color.bad_wash)
            )
            binding.cardMessage.strokeColor = ContextCompat.getColor(context, R.color.bad)
            binding.cardMessage.strokeWidth = dp(1)
            binding.textMessage.setTextColor(ContextCompat.getColor(context, R.color.ink))
            binding.textMessage.textSize = 14f
            binding.textMessage.alpha = 1f
            markwon?.setMarkdown(binding.textMessage, message.content)
        }

        private fun bindSystemUpdate(message: ChatMessage) {
            val context = binding.root.context
            // Progress belongs in the strip. Any status line that still lands
            // in the thread reads as a quiet trace, not a second bubble.
            binding.imageAvatar.visibility = View.GONE
            binding.textAssistantName.visibility = View.GONE
            binding.textTimestamp.visibility = View.GONE
            binding.root.setPadding(dp(16), dp(2), dp(16), dp(2))
            binding.cardMessage.setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
            binding.cardMessage.strokeWidth = 0
            binding.textMessage.setTextColor(ContextCompat.getColor(context, R.color.sub))
            binding.textMessage.textSize = 13f
            binding.textMessage.alpha = 1f
            markwon?.setMarkdown(binding.textMessage, message.content)
        }

        private fun bindAssistant(message: ChatMessage) {
            binding.imageAvatar.visibility = View.VISIBLE
            binding.textAssistantName.visibility = View.GONE
            binding.textMessage.alpha = 1f
            markwon?.setMarkdown(binding.textMessage, message.content)
        }

        private fun shouldShowAssistantTime(position: Int): Boolean {
            if (position == itemCount - 1) return true
            val next = getItem(position + 1)
            return next.role != MessageRole.ASSISTANT ||
                next.timestamp - getItem(position).timestamp > GROUP_WINDOW_MS
        }

        private fun startThinkingAnimation(textView: TextView) {
            stopThinkingAnimation()

            val frames = listOf(
                "Jarvis is thinking.",
                "Jarvis is thinking..",
                "Jarvis is thinking..."
            )

            // Reduced motion: show the settled label instead of looping dots.
            if (!ValueAnimator.areAnimatorsEnabled()) {
                textView.text = frames.last()
                textView.alpha = 1f
                return
            }

            thinkingAnimator = ValueAnimator.ofInt(0, frames.lastIndex).apply {
                duration = 1200L
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { animator ->
                    val index = animator.animatedValue as Int
                    textView.text = frames[index]
                    textView.alpha = 0.75f + (0.25f * (index + 1) / frames.size)
                }
                start()
            }
        }

        private fun stopThinkingAnimation() {
            thinkingAnimator?.cancel()
            thinkingAnimator = null
        }

        private fun dp(value: Int): Int =
            (value * binding.root.resources.displayMetrics.density).toInt()
    }

    private fun formatTime(timestamp: Long): String {
        val sdf = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        return sdf.format(java.util.Date(timestamp))
    }

    class ChatMessageDiffCallback : DiffUtil.ItemCallback<ChatMessage>() {
        override fun areItemsTheSame(oldItem: ChatMessage, newItem: ChatMessage): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: ChatMessage, newItem: ChatMessage): Boolean {
            return oldItem.content == newItem.content &&
                oldItem.timestamp == newItem.timestamp &&
                oldItem.isSystemUpdate == newItem.isSystemUpdate
        }
    }

    companion object {
        private const val THINKING_PLACEHOLDER = "Jarvis is thinking"
        private const val GROUP_WINDOW_MS = 2 * 60 * 1000L
        private const val VIEW_TYPE_USER = 1
        private const val VIEW_TYPE_ASSISTANT = 2
        private const val VIEW_TYPE_ERROR = 3
    }
}
