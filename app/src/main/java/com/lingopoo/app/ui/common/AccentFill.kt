package com.lingopoo.app.ui.common

import android.content.Context
import android.graphics.drawable.GradientDrawable
import androidx.core.content.ContextCompat
import com.lingopoo.app.R
import com.lingopoo.app.model.AccentTheme

/** Active call controls use the same 120° gradient fill as the web's Default accent. */
fun Context.buildAccentFillBackground(theme: AccentTheme, shape: Int = GradientDrawable.OVAL): GradientDrawable {
    val colors = if (theme == AccentTheme.DEFAULT) {
        intArrayOf(
            ContextCompat.getColor(this, R.color.fill_default_start),
            ContextCompat.getColor(this, R.color.fill_default_mid),
            ContextCompat.getColor(this, R.color.fill_default_end)
        )
    } else {
        intArrayOf(ContextCompat.getColor(this, theme.brightRes))
    }
    return GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
        this.shape = shape
    }
}
