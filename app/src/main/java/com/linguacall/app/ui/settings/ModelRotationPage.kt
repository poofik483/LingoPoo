package com.linguacall.app.ui.settings

import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.switchmaterial.SwitchMaterial
import com.linguacall.app.R
import com.linguacall.app.data.ApiKeyStore
import com.linguacall.app.data.ApiProvider
import com.linguacall.app.data.network.ModelCatalogClient
import com.linguacall.app.ui.common.appAccentColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The model-rotation editor, laid out like the web's `modelRotationDialog.js` / `.rs-*` CSS: a full-screen page with
 * Cancel | title | Save on top, then the hint, the on/off card, the ordered list (reorder / remove), a search box and every known model
 * in one list (tap a row to add or remove it). Edge to edge: the top bar clears the status bar, the list the navigation bar and keyboard.
 */
internal class ModelRotationPage(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val provider: ApiProvider,
    private val store: ApiKeyStore,
    private val typedKey: () -> String?,
    private val onSaved: () -> Unit
) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private fun color(id: Int) = ContextCompat.getColor(ctx, id)

    private val rotation = store.getModelRotation(provider)
    private val list = (if (rotation.models.isNotEmpty()) rotation.models else listOfNotNull(store.getModel(provider))).toMutableList()
    private var enabled = rotation.enabled
    private var known: List<String> = emptyList()
    private var prices: Map<String, String?> = emptyMap()

    private val page = Dialog(ctx, R.style.Theme_LinguaCall_Page)
    private val status = TextView(ctx)
    private val order = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val catalog = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val search = EditText(ctx)

    private fun text(value: CharSequence, sizeSp: Float, colorRes: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = value
        textSize = sizeSp
        setTextColor(color(colorRes))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun gap(h: Int) = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

    fun show() {
        loadKnown()
        buildPage()
        renderOrder()
        renderCatalog()
        page.setOnDismissListener { handler.removeCallbacksAndMessages(null); catalogPass++ }
        page.show()
    }

    /** The provider's model names from the last fetch; fetched once more (when there is a key) if nothing is cached yet. */
    private fun loadKnown() {
        // The catalog already comes ordered: free models first, then paid ones cheapest-first. Ids typed by hand go last.
        fun merge(models: List<com.linguacall.app.data.network.RemoteModel>) {
            known = (models.map { it.id } + list).distinct()
            prices = models.associate { it.id to it.priceLabel }
        }
        merge(store.getCachedModels(provider))
        if (store.getCachedModels(provider).isEmpty()) {
            val key = typedKey()?.trim()?.takeIf { it.isNotBlank() } ?: store.getAllKeys(provider).firstOrNull() ?: return
            scope.launch {
                (ModelCatalogClient.listModels(provider, key) as? ModelCatalogClient.ModelListResult.Ok)?.let {
                    store.setCachedModels(provider, it.models)
                    merge(it.models)
                    if (page.isShowing) renderCatalog()
                }
            }
        }
    }

    // ---- page ---------------------------------------------------------------------------------------------

    private fun buildPage() {
        val night = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.setDecorFitsSystemWindows(page.window!!, false)
        WindowCompat.getInsetsController(page.window!!, page.window!!.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }

        // .rs-bar: padding 8 + safe-top / 16 / 8, gap 8
        val cancel = TextView(ctx).apply {
            setText(R.string.action_cancel)
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(R.color.text_secondary))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setBackgroundResource(R.drawable.bg_ripple_rounded_12)
            setOnClickListener { page.dismiss() }
        }
        val save = TextView(ctx).apply {
            setText(R.string.action_save)
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(R.color.white))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setBackgroundResource(R.drawable.bg_rs_save)
            setOnClickListener { save() }
        }
        val title = text(ctx.getString(R.string.rotation_title_format, ctx.getString(provider.labelRes)), 18f, R.color.text_primary, bold = true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(cancel)
            addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8); marginEnd = dp(8) })
            addView(save)
        }

        // .rs-status
        status.apply {
            textSize = 13f
            setTextColor(color(R.color.status_error))
            setPadding(dp(16), 0, dp(16), 0)
            visibility = View.GONE
        }

        // search: a pill
        search.apply {
            setHint(R.string.rotation_search_hint)
            setHintTextColor(color(R.color.text_hint))
            setTextColor(color(R.color.text_primary))
            textSize = 15f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setBackgroundResource(R.drawable.bg_rs_search)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) = renderCatalog()
            })
            setOnEditorActionListener { _, _, _ -> addTyped(); true }
        }

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(24))
            // .rs-hint
            addView(text(ctx.getString(R.string.rotation_dev_hint), 13f, R.color.text_secondary).apply {
                setLineSpacing(0f, 1.1f)
                setPadding(dp(4), dp(4), dp(4), dp(12))
            })
            addView(toggleCard())
            addView(label(ctx.getString(R.string.rotation_order_label)))
            addView(order)
            addView(label(ctx.getString(R.string.rotation_models_label)))
            addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
            addView(catalog)
        }
        val scroll = ScrollView(ctx).apply {
            clipToPadding = false
            isFillViewport = false
            addView(body)
        }

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.surface_bg))
            addView(bar)
            addView(status)
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        // system margins: top bar under the status bar; list above the navigation bar / keyboard
        val barPadTop = bar.paddingTop
        val bodyPadBottom = body.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            bar.updatePadding(top = barPadTop + bars.top)
            body.updatePadding(bottom = bodyPadBottom + maxOf(bars.bottom, ime.bottom))
            root.updatePadding(left = bars.left, right = bars.right)
            insets
        }
        page.setContentView(root)
        page.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        page.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        ViewCompat.requestApplyInsets(root)
    }

    /** .rs-label */
    private fun label(value: String) = text(value, 13f, R.color.text_secondary, bold = true).apply {
        letterSpacing = 0.02f
        setPadding(dp(4), dp(18), dp(4), dp(8))
    }

    /** The on/off card: title + one line saying what the current state does, and the app's own gradient switch. */
    private fun toggleCard(): View {
        val caption = text("", 12f, R.color.text_hint).apply { setLineSpacing(0f, 1.1f); setPadding(0, dp(2), 0, 0) }
        val switch = SwitchMaterial(ctx).apply {
            setUseMaterialThemeColors(false)
            trackDrawable = ContextCompat.getDrawable(ctx, R.drawable.switch_track)
            thumbDrawable = ContextCompat.getDrawable(ctx, R.drawable.switch_thumb_circle)
            trackTintList = null
            thumbTintList = null
            isChecked = enabled
            isClickable = false
            isFocusable = false
        }
        fun showState() { caption.setText(if (enabled) R.string.rotation_enable_on else R.string.rotation_enable_off) }
        showState()
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(ctx.getString(R.string.rotation_enable), 15f, R.color.text_primary, bold = true))
            addView(caption)
        }
        val row = LinearLayout(ctx, null, 0, R.style.SettingsCard).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            foreground = ContextCompat.getDrawable(ctx, R.drawable.bg_ripple_card)
            isClickable = true
            isFocusable = true
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(16) })
            addView(switch)
            setOnClickListener { enabled = !enabled; switch.isChecked = enabled; showState() }
        }
        return row
    }

    // ---- ordered list ---------------------------------------------------------------------------------------

    private fun smallButton(label: String, description: Int, enabledButton: Boolean, red: Boolean = false, action: () -> Unit) = TextView(ctx).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(color(if (red) R.color.status_error else R.color.text_primary))
        contentDescription = ctx.getString(description)
        isEnabled = enabledButton
        alpha = if (enabledButton) 1f else 0.25f
        setBackgroundResource(R.drawable.bg_ripple_rounded_12)
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        setOnClickListener { action() }
    }

    private fun renderOrder() {
        order.removeAllViews()
        if (list.isEmpty()) {
            order.addView(text(ctx.getString(R.string.rotation_empty), 14f, R.color.text_secondary).apply { setPadding(dp(4), dp(14), dp(4), dp(14)) })
        }
        list.forEachIndexed { i, id ->
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_rs_item)
                setPadding(dp(14), dp(8), dp(8), dp(8))
                addView(text("${i + 1}", 13f, R.color.accent, bold = true).apply {
                    setTextColor(ctx.appAccentColor())
                    layoutParams = LinearLayout.LayoutParams(dp(22), ViewGroup.LayoutParams.WRAP_CONTENT)
                })
                addView(text(id, 15f, R.color.text_primary), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
                addView(smallButton("▲", R.string.rotation_move_up, i > 0) { list.add(i - 1, list.removeAt(i)); renderOrder() })
                addView(smallButton("▼", R.string.rotation_move_down, i < list.lastIndex) { list.add(i + 1, list.removeAt(i)); renderOrder() })
                addView(smallButton("✕", R.string.action_delete, true, red = true) { toggle(id) })
            }
            order.addView(item, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) topMargin = dp(8) })
        }
    }

    // ---- catalog ----------------------------------------------------------------------------------------------

    private fun toggle(id: String) {
        if (!list.remove(id)) list.add(id)
        renderOrder()
        // only that one row changes: swap it in place instead of rebuilding hundreds
        val old = rowViews[id]
        val at = if (old != null) catalog.indexOfChild(old) else -1
        if (old != null && at >= 0) {
            val fresh = catalogRow(id)
            val lp = old.layoutParams
            catalog.removeViewAt(at)
            catalog.addView(fresh, at, lp)
            rowViews[id] = fresh
        } else renderCatalog()
    }

    private fun addTyped() {
        val id = search.text.toString().trim()
        if (id.isEmpty()) return
        if (!MODEL_ID.matches(id)) { Toast.makeText(ctx, R.string.rotation_invalid_id, Toast.LENGTH_SHORT).show(); return }
        if (id !in list) list.add(id)
        search.setText("")
        renderOrder()
        renderCatalog()
    }

    private fun row(id: String, mark: String, added: Boolean, custom: Boolean = false, price: String? = null, onClick: () -> Unit): View {
        val accent = ctx.appAccentColor()
        val idView = text(id, 15f, R.color.text_primary).apply { if (custom) { setTextColor(accent); setTypeface(typeface, Typeface.BOLD) } }
        val markView = text(mark, 18f, R.color.text_hint).apply {
            gravity = Gravity.CENTER
            if (added || custom) setTextColor(accent)
            if (custom) setTypeface(typeface, Typeface.BOLD)
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(if (added) R.drawable.bg_rs_row_added else R.drawable.bg_rs_item)
            foreground = ContextCompat.getDrawable(ctx, R.drawable.bg_ripple_card)
            setPadding(dp(16), dp(13), dp(16), dp(13))
            isClickable = true
            isFocusable = true
            addView(idView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(12) })
            if (price != null) addView(text(price, 12f, R.color.text_secondary), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) })
            addView(markView, LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT))
            setOnClickListener { onClick() }
        }
    }

    private val rowViews = HashMap<String, View>()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var catalogPass = 0

    private fun catalogRow(id: String) = row(id, if (id in list) "✓" else "＋", id in list, price = prices[id]) { toggle(id) }

    private fun addToCatalog(view: View) = catalog.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        if (catalog.childCount > 0) topMargin = dp(8)
    })

    /** A provider can list hundreds of models. Building them all at once froze the screen as it opened, so the rows are added a few at a time. */
    private fun renderCatalog() {
        val pass = ++catalogPass
        handler.removeCallbacksAndMessages(null)
        catalog.removeAllViews()
        rowViews.clear()
        val typed = search.text.toString().trim()
        val q = typed.lowercase()
        if (typed.isNotEmpty() && typed !in known && typed !in list && MODEL_ID.matches(typed)) {
            addToCatalog(row(ctx.getString(R.string.rotation_add_typed_format, typed), "＋", added = false, custom = true) { addTyped() })
        }
        val shown = known.filter { q.isEmpty() || it.lowercase().contains(q) }
        if (shown.isEmpty() && catalog.childCount == 0) {
            addToCatalog(text(ctx.getString(if (known.isEmpty()) R.string.rotation_no_catalog else R.string.rotation_no_match), 14f, R.color.text_secondary).apply { setPadding(dp(4), dp(14), dp(4), dp(14)) })
            return
        }
        var next = 0
        fun addChunk(count: Int) {
            val end = minOf(next + count, shown.size)
            while (next < end) { val id = shown[next++]; val v = catalogRow(id); rowViews[id] = v; addToCatalog(v) }
        }
        addChunk(FIRST_ROWS)
        if (next < shown.size) {
            val step = object : Runnable {
                override fun run() {
                    if (pass != catalogPass || !page.isShowing) return
                    addChunk(CHUNK_ROWS)
                    if (next < shown.size) handler.postDelayed(this, 16)
                }
            }
            handler.postDelayed(step, 32)
        }
    }

    // ---- save ---------------------------------------------------------------------------------------------------

    private fun save() {
        val pending = search.text.toString().trim()
        if (pending.isNotEmpty() && MODEL_ID.matches(pending) && pending !in list) list.add(pending)
        if (list.isEmpty() && enabled) {
            status.setText(R.string.rotation_need_one)
            status.visibility = View.VISIBLE
            return
        }
        store.setModelRotation(provider, enabled, list)
        onSaved()
        page.dismiss()
    }

    private companion object {
        const val FIRST_ROWS = 12
        const val CHUNK_ROWS = 20
        val MODEL_ID = Regex("^[\\w.\\-:/]{1,100}$")
    }
}
