package com.linguacall.app.avatar.lab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import com.linguacall.app.avatar.ui.CallAvatarView

/**
 * Turns the editor's plain text buttons into preview tiles (a picture above the label). What a tile shows depends on the layout
 * variant ([mode]) — port of the web app's `js/lab/avatarThumbs.js`:
 *  - `live`    your CURRENT avatar (without the temporary effect / hands) with that one choice swapped in. Follows the avatar: when it
 *              changes, the visible tiles are redrawn.
 *  - `item`    the item ALONE — no body, no face, no glow — fitted to the card. Faces and expressions show the plain avatar.
 *  - `avatar`  the plain avatar (no clothes, default face) wearing ONLY that item.
 *  - `classic` no previews: the original text buttons.
 * `item` and `avatar` tiles do not depend on what is worn now, so they are drawn once. Tiles are drawn lazily (only what is on
 * screen), one at a time between frames, and released again when they are hidden.
 */
internal class AvatarThumbnails(private val context: Context, private val source: () -> CallAvatarView) {

    enum class Kind { ITEM, LOOK }

    private class Tile(val view: TileView, val kind: Kind, val change: () -> AvatarPreviewRenderer.Change) {
        var stamp: String? = null
        var queued = false
    }

    private val density = context.resources.displayMetrics.density
    private val tilePx = (TILE_DP * density).toInt()
    private val renderer = AvatarPreviewRenderer(context, (tilePx * 1.6f).toInt())
    private val tiles = ArrayList<Tile>()
    private val queue = ArrayDeque<Tile>()
    private val handler = Handler(Looper.getMainLooper())
    private var pumping = false
    private var version = 0

    var mode = "live"
        private set

    val enabled: Boolean get() = mode != "classic"

    /** Wraps [view] (a text button) in a tile. [change] says what that tile swaps into the avatar. */
    fun add(view: TileView, kind: Kind, change: () -> AvatarPreviewRenderer.Change) {
        tiles.removeAll { it.view === view }
        view.previewCapable = true
        view.setStyle(styleFor(mode))
        tiles.add(Tile(view, kind, change))
        if (enabled) enqueue(tiles.last())
    }

    /** Drops tiles whose buttons were removed (a rebuilt list). */
    private fun prune() {
        tiles.removeAll { !it.view.isAttachedToWindow && it.stamp != null }
    }

    private fun stampNow(): String = if (mode == "live") "live:$version" else mode

    private fun styleFor(m: String) = when (m) { "live" -> TileView.Style.WIDE; "item", "avatar" -> TileView.Style.SLIM; else -> TileView.Style.PLAIN }

    fun setMode(newMode: String) {
        mode = newMode
        tiles.forEach { it.view.setStyle(styleFor(newMode)) }
        if (!enabled) {
            tiles.forEach { release(it) }
            return
        }
        tiles.forEach { it.stamp = null }
        refreshVisible()
    }

    /** The avatar changed. Only live tiles follow it: the visible ones are redrawn soon, the rest when they come into view. */
    fun invalidate() {
        if (mode != "live") return
        version++
        handler.removeCallbacks(refresh)
        handler.postDelayed(refresh, 350)
    }

    private val refresh = Runnable { refreshVisible() }

    /** Draws what is on screen and frees the pictures of what is not (a tab that was left). */
    fun refreshVisible() {
        if (!enabled) return
        prune()
        tiles.forEach { tile -> if (isVisible(tile)) enqueue(tile) else if (!tile.view.isShown) release(tile) }
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
        tiles.clear()
        queue.clear()
    }

    private fun isVisible(tile: Tile): Boolean = tile.view.isShown && tile.view.getGlobalVisibleRect(Rect())

    private fun release(tile: Tile) {
        tile.stamp = null
        tile.view.thumb = null
    }

    private fun enqueue(tile: Tile) {
        if (!enabled || tile.queued || tile.stamp == stampNow()) return
        tile.queued = true
        queue.addLast(tile)
        pump()
    }

    /** One tile per turn, yielding between them so scrolling and taps stay smooth. */
    private fun pump() {
        if (pumping) return
        pumping = true
        val step = object : Runnable {
            override fun run() {
                var tile = queue.removeFirstOrNull()
                while (tile != null && !isVisible(tile)) {
                    tile.queued = false // drawn when it comes back into view
                    tile = queue.removeFirstOrNull()
                }
                if (tile == null) { pumping = false; return }
                tile.queued = false
                val stamp = stampNow()
                try {
                    draw(tile)
                } catch (e: Exception) {
                    android.util.Log.w("AvatarThumbnails", "preview failed", e)
                }
                tile.stamp = stamp // also after a failure: a broken tile is not retried on every change
                handler.postDelayed(this, 12)
            }
        }
        handler.post(step)
    }

    private fun draw(tile: Tile) {
        val isolated = mode == "item" && tile.kind == Kind.ITEM
        if (mode == "live") renderer.syncFrom(source()) else renderer.bareFrom(source())
        val shot = renderer.render(tile.change(), isolated)
        val w = shot.width
        val h = shot.height
        var sx = (w * CROP_X).toInt(); var sy = (h * CROP_Y).toInt(); var sw = (w * CROP_W).toInt(); var sh = (h * CROP_H).toInt()
        if (isolated) {
            // Fit the item itself: a square around what is visible, with a little air, so a hat and a pair of glasses fill their cards alike.
            visibleBounds(shot)?.let { box ->
                val side = (maxOf(box.width(), box.height()) * 1.18f).toInt()
                sx = box.centerX() - side / 2
                sy = box.centerY() - side / 2
                sw = side; sh = side
            }
        }
        val out = Bitmap.createBitmap(tilePx, tilePx, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(shot, Rect(sx, sy, sx + sw, sy + sh), Rect(0, 0, tilePx, tilePx), null)
        tile.view.thumb = out

    }

    /** Bounding box of the visible pixels of [bitmap], or null when it is empty. */
    private fun visibleBounds(bitmap: Bitmap): Rect? {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h) for (x in 0 until w) {
            if ((pixels[y * w + x] ushr 24) > ALPHA_THRESHOLD) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        return if (maxX < 0) null else Rect(minX, minY, maxX + 1, maxY + 1)
    }

    private companion object {
        const val TILE_DP = 92

        /** Part of a render that is copied into a tile when the avatar is shown: its head-and-shoulders area, so it reads at thumbnail size. */
        const val CROP_X = 0.14f
        const val CROP_Y = 0.11f
        const val CROP_W = 0.72f
        const val CROP_H = 0.72f
        const val ALPHA_THRESHOLD = 12
    }
}
