package com.nexus.music.rooms.chat

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.nexus.music.R
import com.nexus.music.ui.NexusDesignSystem
import java.util.UUID

internal class ChatMessageAdapter(
    context: Context,
    private val localUserId: () -> String?,
    private val foreground: Int,
    private val muted: Int,
    private val raised: Int,
    private val formatTime: (String) -> String,
    private val maxBubbleWidthPx: () -> Int,
    private val onRetry: (String) -> Unit
) : ListAdapter<ChatMessageState, ChatMessageAdapter.MessageHolder>(DIFF) {
    private val rowContext = context
    private val interfaceTypeface = NexusDesignSystem.Type.interfaceText(context)

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long {
        val raw = getItem(position).message.id
        val stable = runCatching { UUID.fromString(raw) }
            .getOrElse { UUID.nameUUIDFromBytes(raw.toByteArray(Charsets.UTF_8)) }
        return stable.mostSignificantBits xor stable.leastSignificantBits
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageHolder {
        val row = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = RecyclerView.LayoutParams(-1, -2)
        }
        val bubble = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), dp(8), dp(11), dp(7))
        }
        val body = TextView(appContext).apply {
            includeFontPadding = false
            textSize = 13f
            typeface = interfaceTypeface
            setLineSpacing(dp(1).toFloat(), 1f)
        }
        bubble.addView(body, LinearLayout.LayoutParams(-2, -2))
        val footer = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val time = TextView(appContext).apply {
            includeFontPadding = false
            textSize = 8.5f
            typeface = interfaceTypeface
            maxLines = 1
        }
        val icon = ImageView(appContext).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        footer.addView(time, LinearLayout.LayoutParams(-2, -2))
        footer.addView(icon, LinearLayout.LayoutParams(dp(13), dp(10)).apply {
            marginStart = dp(3)
        })
        bubble.addView(footer, LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = dp(3)
        })
        row.addView(bubble, LinearLayout.LayoutParams(-2, -2).apply {
            bottomMargin = dp(7)
        })
        return MessageHolder(row, bubble, body, footer, time, icon)
    }

    override fun onBindViewHolder(holder: MessageHolder, position: Int) {
        val state = getItem(position)
        val mine = state.message.senderId == localUserId()
        val bubbleText = if (mine) Color.rgb(8, 9, 10) else foreground
        val bubbleMeta = if (mine) Color.rgb(78, 84, 90) else muted

        holder.row.gravity = if (mine) Gravity.END else Gravity.START
        holder.bubble.background = rounded(if (mine) Color.rgb(232, 235, 238) else raised, 17)
        holder.body.text = state.message.body
        holder.body.setTextColor(bubbleText)
        holder.body.maxWidth = (maxBubbleWidthPx() - dp(22)).coerceAtLeast(dp(90))
        holder.time.text = formatTime(state.message.createdAt)
        holder.time.setTextColor(bubbleMeta)
        holder.footer.gravity = (if (mine) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL

        val icon = when {
            !mine -> null
            state.delivery == ChatDeliveryState.SENDING -> R.drawable.ic_chat_clock
            state.delivery == ChatDeliveryState.FAILED -> R.drawable.ic_chat_retry
            state.delivery == ChatDeliveryState.SEEN -> R.drawable.ic_chat_check_double
            else -> R.drawable.ic_chat_check_single
        }
        if (icon == null) {
            holder.deliveryIcon.visibility = View.GONE
            holder.deliveryIcon.setOnClickListener(null)
        } else {
            holder.deliveryIcon.visibility = View.VISIBLE
            holder.deliveryIcon.setImageResource(icon)
            holder.deliveryIcon.setColorFilter(
                when (state.delivery) {
                    ChatDeliveryState.SEEN -> Color.rgb(60, 145, 205)
                    ChatDeliveryState.FAILED -> Color.rgb(190, 74, 74)
                    else -> bubbleMeta
                }
            )
            holder.deliveryIcon.contentDescription = when (state.delivery) {
                ChatDeliveryState.SENDING -> "Sending"
                ChatDeliveryState.SENT -> "Sent"
                ChatDeliveryState.SEEN -> "Seen"
                ChatDeliveryState.FAILED -> "Retry sending message"
                ChatDeliveryState.RECEIVED -> null
            }
            holder.deliveryIcon.setOnClickListener {
                if (state.delivery == ChatDeliveryState.FAILED) onRetry(state.message.id)
            }
        }
    }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun dp(value: Int): Int =
        (value * rowContext.resources.displayMetrics.density).toInt()

    class MessageHolder(
        val row: LinearLayout,
        val bubble: LinearLayout,
        val body: TextView,
        val footer: LinearLayout,
        val time: TextView,
        val deliveryIcon: ImageView
    ) : RecyclerView.ViewHolder(row)

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<ChatMessageState>() {
            override fun areItemsTheSame(oldItem: ChatMessageState, newItem: ChatMessageState): Boolean =
                oldItem.message.id == newItem.message.id

            override fun areContentsTheSame(oldItem: ChatMessageState, newItem: ChatMessageState): Boolean =
                oldItem == newItem
        }
    }
}
