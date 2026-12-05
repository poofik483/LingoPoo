package com.linguacall.app.avatar.lab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import android.content.res.ColorStateList
import com.linguacall.app.R
import com.linguacall.app.avatar.model.AvatarCustomItem
import com.linguacall.app.avatar.model.AvatarCustomJson
import com.linguacall.app.avatar.model.AvatarItemCatalog
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.ui.CallAvatarView
import kotlin.math.roundToInt

/**
 * The lab's item editor: pick a slot, then change what's worn there — the colors of each of its zones (fabric,
 * print, frame, glow…) and its parts ("layers"); effects can also be resized and moved. Changes
 * show on the avatar immediately; "Save as own" keeps the result as a custom item that appears in that
 * slot's list. Export/Import move items as JSON (see [CustomItemStore] for adding them to the app's base).
 */
class ItemEditorPanel(
    private val context: Context,
    private val container: LinearLayout,
    private val avatar: CallAvatarView,
    private val store: CustomItemStore,
    private val host: Host
) {

    interface Host {
        /** Id of the custom item currently worn in [slot], or null when it's a base item. */
        fun selectedCustomId(slot: AvatarSlot): String?
        /** A custom item was created or changed: rebuild that slot's list and mark [item] as worn. */
        fun onCustomSaved(item: AvatarCustomItem)
        /** The worn custom item was deleted (the base item stays on with its current style). */
        fun onCustomDeleted(slot: AvatarSlot)
        /** Items were imported: rebuild every list. */
        fun onImported()
        /** Called for immediate style changes, so the call uses the same avatar even before saving a custom item. */
        fun onAvatarChanged()
    }

    var slot: AvatarSlot = AvatarSlot.HAIR
        private set

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private fun color(id: Int) = ContextCompat.getColor(context, id)

    private val tabs = LinkedHashMap<AvatarSlot, TextView>()
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        container.addView(text("Choose a slot and customize what is worn: colors for each part and layers (effects also support size and position). Changes appear on the avatar immediately.", 12f, R.color.text_secondary).apply {
            setPadding(0, 0, 0, dp(12))
        })
        // rows of four tabs — seven slots don't fit one row on a phone
        AvatarSlot.values().toList().chunked(TABS_PER_ROW).forEachIndexed { rowIndex, slots ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                if (rowIndex > 0) setPadding(0, dp(6), 0, 0)
            }
            for (column in 0 until TABS_PER_ROW) {
                val params = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (column > 0) marginStart = dp(6)
                }
                val s = slots.getOrNull(column)
                if (s == null) {
                    row.addView(View(context), params)
                    continue
                }
                val tab = segment(s.label.replace("On head", "Head")) { showSlot(s) }
                tabs[s] = tab
                row.addView(tab, params)
            }
            container.addView(row)
        }
        container.addView(body)
        refresh()
    }

    fun showSlot(slot: AvatarSlot) {
        this.slot = slot
        refresh()
    }

    /** Rebuilds the panel for the current slot (after the worn item or the style changed from outside). */
    fun refresh() {
        tabs.forEach { (s, tab) -> highlight(tab, s == slot) }
        body.removeAllViews()
        val base = avatar.baseOf(slot)
        if (base == "NONE") {
            body.addView(text("Nothing is worn in this slot. Choose an item above and it will appear here.", 13f, R.color.text_secondary).apply {
                setPadding(0, dp(14), 0, dp(4))
            })
            addTransferButtons()
            return
        }
        val style = avatar.styleOf(slot)
        val spec = AvatarItemCatalog.spec(slot, base)
        val customId = host.selectedCustomId(slot)
        val custom = store.find(customId)
        val isPreset = store.isPreset(customId)

        body.addView(text(AvatarItemCatalog.label(slot, base), 16f, R.color.text_primary).apply {
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(14), 0, 0)
        })
        val subtitle = when {
            custom != null && isPreset -> "Preset “${custom.name}” — edit it and save as your own"
            custom != null -> "Your item “${custom.name}”"
            style.isDefault -> "As designed, no changes"
            else -> "Modified — remember to save"
        }
        body.addView(text(subtitle, 12f, R.color.text_secondary))

        if (spec.colors.isNotEmpty()) {
            caption("Colors")
            spec.colors.forEach { cs ->
                val overridden = style.colors.containsKey(cs.key)
                val value = style.color(cs.key, cs.default)
                colorRow(cs.label, value, overridden) {
                    ColorPickerDialog.show(context, cs.label, value, if (overridden) "Default" else null) { picked ->
                        apply(avatar.styleOf(slot).withColor(cs.key, picked))
                        refresh()
                    }
                }
            }
        }

        if (spec.parts.isNotEmpty()) {
            caption("Layers")
            spec.parts.forEach { part ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(text(part.label, 14f, R.color.text_primary), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                val switch = SwitchMaterial(context).apply {
                    isChecked = style.shows(part)
                    setUseMaterialThemeColors(false)
                    trackDrawable = ContextCompat.getDrawable(context, R.drawable.switch_track)
                    thumbDrawable = ContextCompat.getDrawable(context, R.drawable.switch_thumb_circle)
                    trackTintList = ContextCompat.getColorStateList(context, R.color.switch_tracktint)
                    thumbTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.switch_thumb_color))
                }
                switch.setOnCheckedChangeListener { _, checked -> apply(avatar.styleOf(slot).withPart(part, checked)) }
                row.addView(switch)
                body.addView(row)
            }
        }

        if (spec.colors.isEmpty() && spec.parts.isEmpty()) {
            body.addView(text("This item has no customizable colors or layers yet.", 13f, R.color.text_secondary).apply {
                setPadding(0, dp(12), 0, 0)
            })
        }

        // clothing stays aligned with the head; only effects can be resized and moved
        if (slot == AvatarSlot.EFFECT) {
            caption("Size & position")
            slider("Size", 60, 140, (style.scale * 100).roundToInt(), { "$it%" }) {
                apply(avatar.styleOf(slot).copy(scale = it / 100f))
            }
            slider("Shift left / right", -50, 50, (style.offsetX * 100).roundToInt(), { it.toString() }) {
                apply(avatar.styleOf(slot).copy(offsetX = it / 100f))
            }
            slider("Shift up / down", -50, 50, (style.offsetY * 100).roundToInt(), { it.toString() }) {
                apply(avatar.styleOf(slot).copy(offsetY = it / 100f))
            }
        }

        caption("Saving")
        buttonRow(
            "Reset" to {
                avatar.setStyle(slot, custom?.style ?: AvatarItemStyle.DEFAULT)
                refresh()
            },
            "Save as own" to { askName(custom?.name?.let { "$it (copy)" } ?: AvatarItemCatalog.label(slot, base)) { name -> saveNew(name, base) } }
        )
        if (custom != null && !isPreset) {
            buttonRow(
                "Update “${custom.name}”" to {
                    val updated = custom.copy(style = avatar.styleOf(slot))
                    store.update(updated)
                    toast("Saved")
                    host.onCustomSaved(updated)
                },
                "Delete" to { confirmDelete(custom) }
            )
        }
        addTransferButtons()
        body.addView(text("To add your own variants to the app defaults, tap “Export” and paste the JSON into app/src/main/assets/avatar_presets.json. After rebuilding, they will appear as presets for everyone.", 11f, R.color.text_hint).apply {
            setPadding(0, dp(10), 0, 0)
        })
    }

    private fun apply(style: AvatarItemStyle) {
        avatar.setStyle(slot, style)
        host.onAvatarChanged()
    }

    private fun saveNew(name: String, base: String) {
        val item = store.add(AvatarCustomItem(AvatarCustomJson.newId(), name, slot, base, avatar.styleOf(slot)))
        toast("“${item.name}” added to “${slot.label}”")
        host.onCustomSaved(item)
    }

    private fun addTransferButtons() {
        buttonRow(
            "Export" to { showExport() },
            "Import" to { showImport() }
        )
    }

    // ---------------------------------------------------------------- dialogs

    private fun askName(initial: String, onName: (String) -> Unit) {
        val input = EditText(context).apply {
            setSingleLine(true)
            setText(initial)
            setSelectAllOnFocus(true)
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(input)
        }
        AlertDialog.Builder(context)
            .setTitle("Name")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                onName(if (name.isEmpty()) initial else name)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDelete(item: AvatarCustomItem) {
        AlertDialog.Builder(context)
            .setTitle("Delete «${item.name}»?")
            .setMessage("The item will be removed from the list. The base item will remain worn.")
            .setPositiveButton("Delete") { _, _ ->
                store.delete(item.id)
                host.onCustomDeleted(item.slot)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showExport() {
        val json = store.exportJson()
        if (store.items.isEmpty()) {
            toast("No custom items yet — save at least one first")
            return
        }
        val field = EditText(context).apply {
            setText(json)
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            minLines = 6
            maxLines = 14
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        AlertDialog.Builder(context)
            .setTitle("Export (${store.items.size})")
            .setMessage("JSON for all custom items. You can import it on another device or paste it into assets/avatar_presets.json.")
            .setView(wrap(field))
            .setPositiveButton("Copy") { _, _ ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("avatar items", json))
                toast("Copied")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showImport() {
        val field = EditText(context).apply {
            hint = "Paste JSON"
            typeface = Typeface.MONOSPACE
            textSize = 11f
            minLines = 6
            maxLines = 14
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (clip != null && clip.trimStart().let { it.startsWith("{") || it.startsWith("[") }) field.setText(clip)
        AlertDialog.Builder(context)
            .setTitle("Import")
            .setView(wrap(field))
            .setPositiveButton("Add") { _, _ ->
                try {
                    val count = store.importJson(field.text.toString())
                    toast(if (count == 0) "No matching items found" else "Added: $count")
                    if (count > 0) host.onImported()
                } catch (e: IllegalArgumentException) {
                    toast("Could not read JSON: ${e.message}")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun wrap(view: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    // ------------------------------------------------------------ widgets

    private fun text(value: String, size: Float, colorRes: Int) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color(colorRes))
    }

    private fun caption(title: String) {
        body.addView(text(title, 12f, R.color.text_secondary).apply {
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(16), 0, dp(4))
        })
    }

    private fun segment(label: String, onClick: () -> Unit) = TextView(context, null, 0, R.style.SettingsSegmentButton).apply {
        text = label
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        textSize = 12f
        setOnClickListener { onClick() }
    }

    private fun highlight(button: TextView, selected: Boolean) {
        button.setBackgroundResource(if (selected) R.drawable.bg_segment_selected else R.drawable.bg_segment_unselected)
        button.setTextColor(color(if (selected) R.color.white else R.color.text_secondary))
    }

    private fun colorRow(label: String, value: Int, overridden: Boolean, onClick: () -> Unit) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            setOnClickListener { onClick() }
        }
        row.addView(text(label + if (overridden) "  •" else "", 14f, R.color.text_primary), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val swatch = View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(value)
                setStroke(dp(1), color(R.color.surface_stroke))
            }
        }
        row.addView(swatch, LinearLayout.LayoutParams(dp(56), dp(28)))
        body.addView(row)
    }

    private fun slider(label: String, min: Int, max: Int, value: Int, format: (Int) -> String, onChange: (Int) -> Unit) {
        val head = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }
        val valueText = text(format(value.coerceIn(min, max)), 12f, R.color.text_secondary)
        head.addView(text(label, 13f, R.color.text_primary), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(valueText)
        body.addView(head)
        val bar = SeekBar(context).apply {
            this.max = max - min
            progress = value.coerceIn(min, max) - min
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val v = progress + min
                valueText.text = format(v)
                onChange(v)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        body.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private companion object {
        const val TABS_PER_ROW = 4
    }

    private fun buttonRow(vararg buttons: Pair<String, () -> Unit>) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        buttons.forEachIndexed { index, (label, action) ->
            val b = segment(label, action)
            row.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (index > 0) marginStart = dp(8)
            })
        }
        body.addView(row)
    }
}
