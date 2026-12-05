package com.linguacall.app.avatar.lab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.view.View
import com.linguacall.app.avatar.model.AvatarCustomItem
import com.linguacall.app.avatar.model.AvatarFace
import com.linguacall.app.avatar.model.AvatarHandDesign
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.ui.CallAvatarView
import com.linguacall.app.avatar.ui.CallAvatarView.Expression

/**
 * Renders still previews of the avatar for the editor's tiles. It drives a detached [CallAvatarView]: its animation loop and timers
 * never run (it is not attached), the state is set, and one frame is drawn on demand. Port of the web app's
 * `js/lab/previewRenderer.js`.
 *
 * Changes in the view (face morphs, item pop-ins) and expressions animate over time, so the draw runs with the clock moved forward:
 * everything has finished settling, and an expression is shown at its most expressive moment.
 */
internal class AvatarPreviewRenderer(context: Context, private val sizePx: Int) {

    /** What a tile shows swapped into the avatar. */
    sealed class Change {
        /** A base item of a slot, as designed. */
        class Base(val slot: AvatarSlot, val name: String) : Change()
        /** A ready-made or own variant: base item AND colours. */
        class Item(val item: AvatarCustomItem) : Change()
        class Face(val face: AvatarFace) : Change()
        class Expression(val expression: CallAvatarView.Expression) : Change()
        /** A glove design, previewed on a real pose of the hands slot. */
        class HandDesign(val design: AvatarHandDesign, val pose: String) : Change()
    }

    private val view = CallAvatarView(context).apply {
        measure(View.MeasureSpec.makeMeasureSpec(sizePx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(sizePx, View.MeasureSpec.EXACTLY))
        layout(0, 0, sizePx, sizePx)
        clockOffsetMs = SETTLE_MS
        previewNoGlow = true
        refreshAccentTheme()
    }
    private val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)

    /** Copies the look of [source]; [temporary] false leaves out the effect and the hands. */
    fun syncFrom(source: CallAvatarView, temporary: Boolean = false) {
        view.handDesign = source.handDesign
        for (slot in AvatarSlot.values()) {
            if (slot in TEMPORARY_SLOTS && !temporary) {
                view.setBase(slot, "NONE"); view.setStyle(slot, AvatarItemStyle.DEFAULT); continue
            }
            view.setBase(slot, source.baseOf(slot))
            view.setStyle(slot, source.styleOf(slot))
        }
        view.face = source.face
        copyColors(source)
        calm()
    }

    /** The plain avatar: nothing worn, the default face, in the source's colours. */
    fun bareFrom(source: CallAvatarView) {
        view.handDesign = source.handDesign
        for (slot in AvatarSlot.values()) { view.setBase(slot, "NONE"); view.setStyle(slot, AvatarItemStyle.DEFAULT) }
        view.face = AvatarFace.DEFAULT
        copyColors(source)
        calm()
    }

    /** The avatar's own colours (body disc, free aura colours), so a tile shows the avatar the person actually made. */
    private fun copyColors(source: CallAvatarView) {
        view.bodyColor = source.bodyColor
        view.auraBright = source.auraBright
        view.auraSoft = source.auraSoft
    }

    private fun calm() {
        view.sleepy = false
        view.mode = CallAvatarView.Mode.IDLE
        view.previewIsolated = false
    }

    /** Draws the previewed state and returns the shared bitmap (copy it out before the next call). */
    fun render(change: Change?, isolated: Boolean): Bitmap {
        when (change) {
            is Change.Item -> view.wear(change.item)
            is Change.Base -> { view.setBase(change.slot, change.name); view.setStyle(change.slot, AvatarItemStyle.DEFAULT) }
            is Change.Face -> view.face = change.face
            is Change.HandDesign -> { view.handDesign = change.design; view.setBase(AvatarSlot.HANDS, change.pose) }
            is Change.Expression -> {
                view.sleepy = change.expression.duringSleep
                view.playExpressionAtPeak(change.expression, EXPRESSION_PEAK)
            }
            null -> Unit
        }
        view.previewIsolated = isolated
        bitmap.eraseColor(Color.TRANSPARENT)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        view.drawStill(canvas)
        if (change is Change.Expression) { view.stopExpression(); view.sleepy = false }
        view.previewIsolated = false
        return bitmap
    }

    private companion object {
        val TEMPORARY_SLOTS = setOf(AvatarSlot.EFFECT, AvatarSlot.HANDS)
        const val SETTLE_MS = 6000L

        /** How far into an expression's clip the still is taken (0..1). */
        const val EXPRESSION_PEAK = 0.45f
    }
}
