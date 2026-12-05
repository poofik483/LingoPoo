package com.linguacall.app.avatar.lab

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog

/** A small HSV color picker: preview, hex field, hue / saturation / brightness sliders and a palette. */
object ColorPickerDialog {

    private val PALETTE = intArrayOf(
        0xFFFFFFFF.toInt(), 0xFFD9DCE6.toInt(), 0xFF8A8FA3.toInt(), 0xFF2B2838.toInt(), 0xFF141018.toInt(), 0xFF7A4B2E.toInt(),
        0xFFE8C9A0.toInt(), 0xFFFF4D5E.toInt(), 0xFFFF8A3D.toInt(), 0xFFFFD34D.toInt(), 0xFF9BE15D.toInt(), 0xFF2EBD73.toInt(),
        0xFF2CD4C4.toInt(), 0xFF5CC8FF.toInt(), 0xFF3B6CFF.toInt(), 0xFF7B5CFF.toInt(), 0xFFC45CFF.toInt(), 0xFFFF6FB5.toInt()
    )

    fun show(context: Context, title: String, initial: Int, defaultLabel: String?, onResult: (Int?) -> Unit) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val hsv = FloatArray(3)
        Color.colorToHSV(initial, hsv)
        var current = initial or (0xFF shl 24)
        var syncing = false

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), 0)
        }
        val previewBg = GradientDrawable().apply { cornerRadius = dp(12).toFloat() }
        val preview = View(context).apply { background = previewBg }
        root.addView(preview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))

        val hex = EditText(context).apply {
            setSingleLine(true)
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        root.addView(hex, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val bars = ArrayList<SeekBar>()
        fun label(text: String) = TextView(context).apply {
            this.text = text
            textSize = 12f
            setPadding(0, dp(8), 0, 0)
        }

        fun refresh(fromHex: Boolean) {
            syncing = true
            previewBg.setColor(current)
            if (!fromHex) hex.setText(String.format(java.util.Locale.US, "#%06X", current and 0xFFFFFF))
            bars.getOrNull(0)?.progress = hsv[0].toInt()
            bars.getOrNull(1)?.progress = (hsv[1] * 100).toInt()
            bars.getOrNull(2)?.progress = (hsv[2] * 100).toInt()
            syncing = false
        }

        listOf("Hue" to 360, "Saturation" to 100, "Brightness" to 100).forEachIndexed { index, (name, max) ->
            root.addView(label(name))
            val bar = SeekBar(context).apply { this.max = max }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (syncing || !fromUser) return
                    hsv[index] = if (index == 0) progress.toFloat() else progress / 100f
                    current = Color.HSVToColor(hsv)
                    refresh(fromHex = false)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
            })
            bars += bar
            root.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        hex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val parsed = com.linguacall.app.avatar.model.AvatarCustomJson.parseColor(s?.toString()) ?: return
                current = parsed or (0xFF shl 24)
                Color.colorToHSV(current, hsv)
                refresh(fromHex = true)
            }
        })

        // palette
        val cols = 6
        PALETTE.toList().chunked(cols).forEach { rowColors ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            rowColors.forEach { c ->
                val swatch = View(context).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(8).toFloat()
                        setColor(c)
                        setStroke(dp(1), 0x33000000)
                    }
                    setOnClickListener {
                        current = c
                        Color.colorToHSV(c, hsv)
                        refresh(fromHex = false)
                    }
                }
                row.addView(swatch, LinearLayout.LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(6) })
            }
            root.addView(row)
        }
        refresh(fromHex = false)

        val builder = AlertDialog.Builder(context)
            .setTitle(title)
            .setView(root)
            .setPositiveButton("Done") { _, _ -> onResult(current) }
            .setNegativeButton("Cancel", null)
        if (defaultLabel != null) builder.setNeutralButton(defaultLabel) { _, _ -> onResult(null) }
        builder.show()
    }
}
