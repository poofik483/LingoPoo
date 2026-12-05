package com.linguacall.app.ui.settings

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.linguacall.app.R
import com.linguacall.app.data.network.SystemTtsClient
import com.linguacall.app.ui.common.appAccentColor

/** Fish Audio-style picker for the embedded SonicTTS voices. */
class SonicVoiceOptionAdapter(
    private var selectedId: String?,
    private val onSelect: (SystemTtsClient.SonicVoice) -> Unit,
    private val onPreview: (SystemTtsClient.SonicVoice) -> Unit,
    private val onStopPreview: () -> Unit,
) : RecyclerView.Adapter<SonicVoiceOptionAdapter.VoiceViewHolder>() {

    private var voices: List<SystemTtsClient.SonicVoice> = emptyList()
    private var playingId: String? = null

    fun submit(items: List<SystemTtsClient.SonicVoice>) {
        voices = items
        notifyDataSetChanged()
    }

    fun setSelected(id: String?) {
        selectedId = id
        notifyDataSetChanged()
    }

    fun setPlaying(id: String?) {
        if (playingId == id) return
        playingId = id
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VoiceViewHolder =
        VoiceViewHolder(
            LayoutInflater.from(parent.context)
                .inflate(R.layout.item_sonic_voice_option, parent, false)
        )

    override fun onBindViewHolder(holder: VoiceViewHolder, position: Int) {
        holder.bind(voices[position])
    }

    override fun getItemCount(): Int = voices.size

    inner class VoiceViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val nameText: TextView = view.findViewById(R.id.sonicVoiceNameText)
        private val idText: TextView = view.findViewById(R.id.sonicVoiceIdText)
        private val playButton: ImageView = view.findViewById(R.id.sonicVoicePlayButton)

        fun bind(voice: SystemTtsClient.SonicVoice) {
            val selected = voice.id == selectedId
            val playing = voice.id == playingId

            nameText.text = voice.label
            idText.text = "${voice.id} · ${voice.gender}"
            nameText.setTextColor(
                if (selected) itemView.context.appAccentColor()
                else ContextCompat.getColor(itemView.context, R.color.text_primary)
            )
            itemView.setBackgroundResource(
                if (selected) R.drawable.bg_voice_option_selected
                else R.drawable.bg_ripple_rounded_8
            )
            playButton.setImageResource(
                if (playing) R.drawable.ic_pause else R.drawable.ic_play
            )

            itemView.setOnClickListener { onSelect(voice) }
            playButton.setOnClickListener {
                if (playing) onStopPreview() else onPreview(voice)
            }
        }
    }
}
