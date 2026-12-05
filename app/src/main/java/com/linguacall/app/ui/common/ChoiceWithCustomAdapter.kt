package com.linguacall.app.ui.common

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.linguacall.app.R

/**
 * A picker whose options are a fixed set of presets plus any number the
 * learner wrote themselves, ending in a row to write another. Shared by
 * the tutor-personality and scenario pickers on the Call tab, which need
 * exactly this and differ only in their icon and wording.
 *
 * A custom adapter rather than
 * `MaterialAlertDialogBuilder.setSingleChoiceItems` because a plain
 * choice list has nowhere to put the per-row delete button that saved
 * entries need.
 *
 * Selection is shown the same way as everywhere else in the app — accent
 * outline and accent text (see `bg_voice_option_selected`) — rather than
 * a checkmark.
 */
class ChoiceWithCustomAdapter(
    private val iconRes: Int,
    private val addLabel: String,
    private val onSelectPreset: (String) -> Unit,
    private val onSelectSaved: (String) -> Unit,
    private val onDeleteSaved: (String) -> Unit,
    private val onAddNew: () -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    /** A built-in option: [key] identifies it, [label] is what's shown. */
    data class Preset(val key: String, val label: String)

    private sealed class Row {
        data class PresetRow(val preset: Preset) : Row()
        data class SavedRow(val text: String) : Row()
        data object AddNew : Row()
    }

    private var rows: List<Row> = emptyList()
    private var selectedPresetKey: String? = null
    private var selectedSavedText: String? = null

    /**
     * Exactly one of [selectedPresetKey]/[selectedSavedText] should be
     * non-null — they're the two mutually exclusive ways an option can be
     * the current one.
     */
    fun submit(
        presets: List<Preset>,
        savedItems: List<String>,
        selectedPresetKey: String?,
        selectedSavedText: String?
    ) {
        this.selectedPresetKey = selectedPresetKey
        this.selectedSavedText = selectedSavedText
        rows = buildList {
            presets.forEach { add(Row.PresetRow(it)) }
            savedItems.forEach { add(Row.SavedRow(it)) }
            add(Row.AddNew)
        }
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_choice_option, parent, false)
        return ChoiceViewHolder(view)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        (holder as ChoiceViewHolder).bind(rows[position])
    }

    /** Private, so [Row] stays an implementation detail rather than part of this adapter's API. */
    private inner class ChoiceViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val row: View = itemView.findViewById(R.id.choiceRow)
        private val icon: ImageView = itemView.findViewById(R.id.choiceIcon)
        private val label: TextView = itemView.findViewById(R.id.choiceLabel)
        private val delete: ImageView = itemView.findViewById(R.id.choiceDelete)

        fun bind(item: Row) {
            when (item) {
                is Row.PresetRow -> {
                    label.text = item.preset.label
                    icon.setImageResource(iconRes)
                    delete.visibility = View.GONE
                    applySelected(item.preset.key == selectedPresetKey)
                    row.setOnClickListener { onSelectPreset(item.preset.key) }
                }
                is Row.SavedRow -> {
                    label.text = item.text
                    icon.setImageResource(iconRes)
                    delete.visibility = View.VISIBLE
                    applySelected(item.text == selectedSavedText)
                    row.setOnClickListener { onSelectSaved(item.text) }
                    delete.setOnClickListener { onDeleteSaved(item.text) }
                }
                Row.AddNew -> {
                    label.text = addLabel
                    icon.setImageResource(R.drawable.ic_add)
                    delete.visibility = View.GONE
                    applySelected(false)
                    // Tinted like a selected row even though nothing is
                    // selected: this is an action, not a choice, and
                    // should read as the one row that does something.
                    tint(itemView.context.appAccentColor())
                    row.setOnClickListener { onAddNew() }
                }
            }
        }

        private fun applySelected(selected: Boolean) {
            row.setBackgroundResource(
                if (selected) R.drawable.bg_voice_option_selected else R.drawable.bg_ripple_rounded_8
            )
            if (selected) {
                tint(itemView.context.appAccentColor())
            } else {
                val context = itemView.context
                tint(
                    ContextCompat.getColor(context, R.color.text_primary),
                    ContextCompat.getColor(context, R.color.text_secondary)
                )
            }
        }

        /** Takes resolved colours, not resource ids — the accent comes from a theme attribute. */
        private fun tint(labelColor: Int, iconColor: Int = labelColor) {
            label.setTextColor(labelColor)
            icon.imageTintList = android.content.res.ColorStateList.valueOf(iconColor)
        }
    }
}
