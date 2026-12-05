package com.linguacall.app.ui.practice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.linguacall.app.R
import com.linguacall.app.model.FigureType
import com.linguacall.app.model.WritingFigure
import kotlin.math.max
import kotlin.math.min

/**
 * Draws an IELTS Academic Writing Task 1 figure — the chart, table or
 * process diagram the candidate has to describe.
 *
 * The app previously had no way to show a figure, so Task 1 prompts
 * spelled every data point out in a sentence. That is not the task: Task
 * 1 is assessed on selecting and comparing what matters IN a visual, and
 * a prompt that has already listed the numbers has done the selecting.
 * This view exists so the candidate reads a chart, as they would on the
 * day.
 *
 * Deliberately plain: no animation, no gradients, no interaction. An
 * exam figure is printed in black and white and the candidate's job is
 * to read it, so legibility at small sizes is the only design goal.
 * Series colours come from the app's status palette rather than a new
 * one, so the chart sits inside the existing theme.
 */
class WritingFigureView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    var figure: WritingFigure? = null
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.5f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(10f)
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(13f)
        isFakeBoldText = true
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /**
     * Distinguishable in greyscale as well as colour — a chart whose
     * series can only be told apart by hue is unreadable to a
     * colour-blind candidate, and this one has no interaction to fall
     * back on.
     */
    private val seriesColors: List<Int> by lazy {
        listOf(
            ContextCompat.getColor(context, R.color.status_success),
            ContextCompat.getColor(context, R.color.status_error),
            ContextCompat.getColor(context, R.color.status_warning),
            ContextCompat.getColor(context, R.color.text_secondary)
        )
    }

    private fun textColor() = ContextCompat.getColor(context, R.color.text_primary)
    private fun mutedColor() = ContextCompat.getColor(context, R.color.text_secondary)
    private fun contentLeft() = paddingLeft + dp(8f)
    private fun contentRight() = width - paddingRight - dp(8f)
    private fun contentWidth() = (contentRight() - contentLeft()).coerceAtLeast(dp(40f))

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val f = figure
        // Height is content-driven: a table grows with its rows, a
        // process with its stages, and a chart gets a fixed plot plus
        // room for however many legend rows it needs.
        val height = when {
            f == null -> 0f
            f.type == FigureType.TABLE -> dp(34f) + (f.series.size + 2) * dp(22f)
            f.type == FigureType.PROCESS -> dp(34f) + f.categories.size * dp(46f)
            f.type == FigureType.PIE -> dp(34f) + dp(150f) + f.categories.size * dp(16f) + dp(24f)
            else -> dp(34f) + dp(170f) + f.series.size * dp(16f) + dp(24f)
        }
        setMeasuredDimension(width, (height + paddingTop + paddingBottom).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val f = figure ?: return
        labelPaint.color = mutedColor()
        titlePaint.color = textColor()
        axisPaint.color = mutedColor()
        gridPaint.color = Color.argb(60, Color.red(mutedColor()), Color.green(mutedColor()), Color.blue(mutedColor()))

        var top = paddingTop + dp(6f)
        val left = contentLeft()
        val maxTextWidth = contentWidth()
        if (f.title.isNotBlank()) {
            canvas.drawText(ellipsise(f.title, maxTextWidth), left, top + dp(14f), titlePaint)
            top += dp(20f)
        }
        if (!f.unit.isNullOrBlank() && f.type != FigureType.PROCESS) {
            canvas.drawText(ellipsise(f.unit.orEmpty(), maxTextWidth), left, top + dp(10f), labelPaint)
            top += dp(13f)
        }

        when (f.type) {
            FigureType.TABLE -> drawTable(canvas, f, top)
            FigureType.PROCESS -> drawProcess(canvas, f, top)
            FigureType.PIE -> drawPie(canvas, f, top)
            FigureType.LINE -> drawPlot(canvas, f, top, asLine = true)
            FigureType.BAR -> drawPlot(canvas, f, top, asLine = false)
        }
    }

    // ------------------------------------------------------------ bar and line

    /**
     * Bar and line share everything except how a series is marked, so
     * they share one routine: same axes, same scale, same category
     * spacing. A grouped bar chart and a multi-line graph really are the
     * same plot drawn two ways.
     */
    private fun drawPlot(canvas: Canvas, f: WritingFigure, top: Float, asLine: Boolean) {
        val leftGutter = dp(40f)
        val bottomGutter = dp(26f)
        val plotLeft = contentLeft() + leftGutter
        val plotRight = contentRight()
        val plotTop = top + dp(1f)
        val plotBottom = top + dp(166f) - bottomGutter

        val allValues = f.series.flatMap { it.values }
        // Always anchor at zero: a bar chart that doesn't is actively
        // misleading, and the candidate is being marked on proportions.
        val maxValue = max(allValues.maxOrNull() ?: 0.0, 0.0)
        val minValue = min(allValues.minOrNull() ?: 0.0, 0.0)
        val span = (maxValue - minValue).takeIf { it > 0 } ?: 1.0

        fun y(value: Double) = (plotBottom - ((value - minValue) / span) * (plotBottom - plotTop)).toFloat()

        // Horizontal gridlines with value labels, so figures can be read
        // off the chart — without them nobody can quote a number, and
        // quoting numbers is half of Task Achievement.
        val steps = 4
        for (i in 0..steps) {
            val value = minValue + span * i / steps
            val lineY = y(value)
            canvas.drawLine(plotLeft, lineY, plotRight, lineY, gridPaint)
            canvas.drawText(formatValue(value), contentLeft(), lineY + dp(3f), labelPaint)
        }
        canvas.drawLine(plotLeft, plotTop, plotLeft, plotBottom, axisPaint)
        canvas.drawLine(plotLeft, plotBottom, plotRight, plotBottom, axisPaint)

        val slotWidth = (plotRight - plotLeft) / f.categories.size
        f.categories.forEachIndexed { index, category ->
            val centre = plotLeft + slotWidth * (index + 0.5f)
            val categoryLabel = ellipsise(category, slotWidth - dp(6f))
            canvas.drawText(
                categoryLabel,
                centre - labelPaint.measureText(categoryLabel) / 2f,
                plotBottom + dp(16f),
                labelPaint
            )
        }

        if (asLine) {
            f.series.forEachIndexed { si, series ->
                linePaint.color = seriesColors[si % seriesColors.size]
                val path = Path()
                series.values.forEachIndexed { index, value ->
                    val px = plotLeft + slotWidth * (index + 0.5f)
                    val py = y(value)
                    if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                canvas.drawPath(path, linePaint)
                fillPaint.color = linePaint.color
                series.values.forEachIndexed { index, value ->
                    canvas.drawCircle(plotLeft + slotWidth * (index + 0.5f), y(value), dp(2.5f), fillPaint)
                }
            }
        } else {
            val groupPadding = slotWidth * 0.18f
            val barWidth = (slotWidth - groupPadding * 2) / f.series.size
            f.series.forEachIndexed { si, series ->
                fillPaint.color = seriesColors[si % seriesColors.size]
                series.values.forEachIndexed { index, value ->
                    val left = plotLeft + slotWidth * index + groupPadding + barWidth * si
                    canvas.drawRect(left, y(value), left + barWidth - dp(1f), y(0.0), fillPaint)
                }
            }
        }

        drawLegend(canvas, f, plotBottom + dp(20f))
    }

    private fun drawLegend(canvas: Canvas, f: WritingFigure, startY: Float) {
        if (f.series.size <= 1 && f.series.firstOrNull()?.name.isNullOrBlank()) return
        var y = startY
        f.series.forEachIndexed { index, series ->
            fillPaint.color = seriesColors[index % seriesColors.size]
            canvas.drawRect(contentLeft(), y - dp(7f), contentLeft() + dp(10f), y + dp(1f), fillPaint)
            canvas.drawText(ellipsise(series.name, contentWidth() - dp(24f)), contentLeft() + dp(15f), y, labelPaint)
            y += dp(16f)
        }
        f.note?.takeIf { it.isNotBlank() }?.let { canvas.drawText(ellipsise(it, contentWidth()), contentLeft(), y + dp(2f), labelPaint) }
    }

    // ------------------------------------------------------------ pie

    private fun drawPie(canvas: Canvas, f: WritingFigure, top: Float) {
        val values = f.series.firstOrNull()?.values ?: return
        val total = values.sum().takeIf { it > 0 } ?: return
        val size = min(dp(142f), contentWidth() * 0.55f)
        val left = contentLeft() + (contentWidth() - size) / 2f
        val bounds = RectF(left, top, left + size, top + size)

        var startAngle = -90f
        values.forEachIndexed { index, value ->
            val sweep = (value / total * 360.0).toFloat()
            fillPaint.color = seriesColors[index % seriesColors.size]
            canvas.drawArc(bounds, startAngle, sweep, true, fillPaint)
            startAngle += sweep
        }

        // Keep the legend below the pie so long category names never collide
        // with the chart or run outside the card on a narrow phone.
        var y = top + size + dp(18f)
        f.categories.forEachIndexed { index, category ->
            val value = values.getOrNull(index) ?: return@forEachIndexed
            fillPaint.color = seriesColors[index % seriesColors.size]
            canvas.drawRect(contentLeft(), y - dp(7f), contentLeft() + dp(10f), y + dp(1f), fillPaint)
            val percent = (value / total * 100).toInt()
            val text = "$category — ${formatValue(value)} ($percent%)"
            canvas.drawText(ellipsise(text, contentWidth() - dp(16f)), contentLeft() + dp(15f), y, labelPaint)
            y += dp(16f)
        }
    }

    // ------------------------------------------------------------ table

    private fun drawTable(canvas: Canvas, f: WritingFigure, top: Float) {
        val rowHeight = dp(22f)
        val labelWidth = contentWidth() * 0.34f
        val colWidth = (contentWidth() - labelWidth) / f.categories.size.coerceAtLeast(1)

        labelPaint.isFakeBoldText = true
        f.categories.forEachIndexed { index, category ->
            canvas.drawText(
                ellipsise(category, colWidth - dp(4f)),
                contentLeft() + labelWidth + colWidth * index,
                top + dp(14f),
                labelPaint
            )
        }
        labelPaint.isFakeBoldText = false

        var y = top + rowHeight
        canvas.drawLine(contentLeft(), y - dp(6f), contentRight(), y - dp(6f), axisPaint)
        f.series.forEach { series ->
            canvas.drawText(ellipsise(series.name, labelWidth - dp(6f)), contentLeft(), y + dp(10f), labelPaint)
            series.values.forEachIndexed { index, value ->
                canvas.drawText(formatValue(value), contentLeft() + labelWidth + colWidth * index, y + dp(10f), labelPaint)
            }
            y += rowHeight
        }
        f.note?.takeIf { it.isNotBlank() }?.let { canvas.drawText(ellipsise(it, contentWidth()), contentLeft(), y + dp(10f), labelPaint) }
    }

    // ------------------------------------------------------------ process

    /**
     * A process diagram as a vertical chain of labelled boxes with
     * arrows — the stages and their order, which is exactly what a Task
     * 1 process answer has to report. Not a faithful redrawing of the
     * pictorial diagrams the real paper uses, but it carries the same
     * information in the same sequence.
     */
    private fun drawProcess(canvas: Canvas, f: WritingFigure, top: Float) {
        val boxHeight = dp(32f)
        val gap = dp(14f)
        var y = top
        f.categories.forEachIndexed { index, stage ->
            fillPaint.color = Color.argb(28, Color.red(textColor()), Color.green(textColor()), Color.blue(textColor()))
            val box = RectF(contentLeft(), y, contentRight(), y + boxHeight)
            canvas.drawRoundRect(box, dp(8f), dp(8f), fillPaint)
            axisPaint.color = mutedColor()
            canvas.drawRoundRect(box, dp(8f), dp(8f), axisPaint)

            labelPaint.color = textColor()
            canvas.drawText(
                ellipsise("${index + 1}.  $stage", box.width() - dp(20f)),
                box.left + dp(10f),
                y + boxHeight / 2 + dp(4f),
                labelPaint
            )
            labelPaint.color = mutedColor()

            if (index < f.categories.lastIndex) {
                val arrowX = width / 2f
                canvas.drawLine(arrowX, y + boxHeight, arrowX, y + boxHeight + gap, axisPaint)
                val head = Path().apply {
                    moveTo(arrowX - dp(4f), y + boxHeight + gap - dp(4f))
                    lineTo(arrowX + dp(4f), y + boxHeight + gap - dp(4f))
                    lineTo(arrowX, y + boxHeight + gap)
                    close()
                }
                fillPaint.color = mutedColor()
                canvas.drawPath(head, fillPaint)
            }
            y += boxHeight + gap
        }
    }

    // ------------------------------------------------------------ helpers

    /** Whole numbers stay whole ("1200", not "1200.0"); anything else keeps one decimal. */
    private fun formatValue(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else "%.1f".format(value)

    private fun ellipsise(text: String, maxWidth: Float): String {
        if (labelPaint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && labelPaint.measureText(text.substring(0, end) + "…") > maxWidth) end--
        return text.substring(0, end) + "…"
    }
}
