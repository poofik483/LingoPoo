package com.lingopoo.app.ui.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.lingopoo.app.R

class ConnectSpinnerView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val accent = context.obtainStyledAttributes(intArrayOf(R.attr.appAccent)).let {
        try {
            it.getColor(0, 0xFF5EB5F7.toInt())
        } finally {
            it.recycle()
        }
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
    }
    private var startedAt = 0L

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startedAt = SystemClock.uptimeMillis()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = paint.strokeWidth / 2f
        val angle = ((SystemClock.uptimeMillis() - startedAt) % 800L) * 360f / 800f
        paint.color = ColorUtils.setAlphaComponent(accent, 56)
        canvas.drawArc(inset, inset, width - inset, height - inset, angle - 45f, 270f, false, paint)
        paint.color = accent
        canvas.drawArc(inset, inset, width - inset, height - inset, angle - 135f, 90f, false, paint)
        if (isShown) postInvalidateOnAnimation()
    }
}
