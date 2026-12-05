package com.linguacall.app.ui.settings

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.linguacall.app.R
import com.linguacall.app.ui.common.appAccentColor
import com.linguacall.app.model.TutorVoice

/**
 * Backs the custom voice-picker dialog (see
 * `ProfileFragment.showVoiceDialog`): one row per [TutorVoice] with a
 * play button that previews it from Fish Audio. A plain
 * [android.app.AlertDialog.setSingleChoiceItems] list has no room for
 * that play button, which is exactly why this dialog uses a custom view
 * instead.
 *
 * The list is whatever [com.linguacall.app.data.SettingsRepository.voices]
 * holds — seeded from the built-in catalog but fully owned by the learner
 * from then on — followed by a final row to add another. Every row can be
 * edited or deleted, including the voices the app shipped with.
 *
 * The selected row is shown with an accent outline/tint (bg_voice_option_selected)
 * and accent text — matching the accent color used for "selected" states
 * elsewhere in the app — instead of a checkmark, which is now redundant
 * next to that and has been removed.
 *
 * The play button also doubles as a stop button while its own preview
 * is playing (icon swaps to "||", matching voicetts) — [setPlaying]
 * tracks which single voice (if any) is currently audible so only that
 * row's icon flips.
 */
class VoiceOptionAdapter(
    private var selectedId: String,
    private val onSelect: (TutorVoice) -> Unit,
    private val onPreview: (TutorVoice) -> Unit,
    private val onStopPreview: () -> Unit,
    private val onEdit: (TutorVoice) -> Unit,
    private val onDelete: (TutorVoice) -> Unit,
    private val onAddCustom: () -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private sealed class Row {
        data class Voice(val voice: TutorVoice) : Row()
        data object AddCustom : Row()
    }

    private var rows: List<Row> = emptyList()
    private var playingId: String? = null

    fun submit(voices: List<TutorVoice>) {
        rows = buildList {
            voices.forEach { add(Row.Voice(it)) }
            add(Row.AddCustom)
        }
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int =
        if (rows[position] is Row.AddCustom) TYPE_ADD else TYPE_VOICE

    fun setSelected(id: String) {
        selectedId = id
        notifyDataSetChanged()
    }

    /** Pass the voice id currently audible, or null once playback stops/finishes. */
    fun setPlaying(id: String?) {
        if (playingId == id) return
        playingId = id
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_ADD) {
            AddViewHolder(inflater.inflate(R.layout.item_voice_add, parent, false))
        } else {
            VoiceViewHolder(inflater.inflate(R.layout.item_voice_option, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.Voice -> (holder as VoiceViewHolder)
                .bind(row.voice, row.voice.id == selectedId, row.voice.id == playingId)
            Row.AddCustom -> (holder as AddViewHolder).bind()
        }
    }

    inner class VoiceViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val nameText: TextView = view.findViewById(R.id.voiceNameText)
        private val languageBadge: TextView = view.findViewById(R.id.voiceLanguageBadge)
        private val playButton: ImageView = view.findViewById(R.id.voicePlayButton)
        private val editButton: ImageView = view.findViewById(R.id.voiceEdit)
        private val deleteButton: ImageView = view.findViewById(R.id.voiceDelete)

        fun bind(voice: TutorVoice, isSelected: Boolean, isPlaying: Boolean) {
            nameText.text = voice.name
            // A free-text tag the learner sets (EN/RU/KR/...), so the
            // language doesn't have to be baked into the name. Blank is
            // allowed and simply shows no badge.
            languageBadge.text = voice.language.uppercase()
            languageBadge.visibility = if (voice.language.isBlank()) View.GONE else View.VISIBLE
            nameText.setTextColor(
                if (isSelected) itemView.context.appAccentColor()
                else ContextCompat.getColor(itemView.context, R.color.text_primary)
            )
            itemView.setBackgroundResource(
                if (isSelected) R.drawable.bg_voice_option_selected else R.drawable.bg_ripple_rounded_8
            )
            playButton.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            itemView.setOnClickListener { onSelect(voice) }
            playButton.setOnClickListener {
                if (isPlaying) onStopPreview() else onPreview(voice)
            }
            editButton.setOnClickListener { onEdit(voice) }
            deleteButton.setOnClickListener { onDelete(voice) }
        }
    }

    inner class AddViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        fun bind() {
            itemView.setOnClickListener { onAddCustom() }
        }
    }

    private companion object {
        const val TYPE_VOICE = 0
        const val TYPE_ADD = 1
    }
}
