package com.linguacall.app.avatar

import android.os.Bundle
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import com.linguacall.app.ui.common.applyAccentThemeOverlay
import com.linguacall.app.R
import com.linguacall.app.avatar.common.applySystemBarInsets
import com.linguacall.app.avatar.data.AvatarProfileRepository
import com.linguacall.app.avatar.lab.CustomClipStore
import com.linguacall.app.avatar.lab.CustomItemStore
import com.linguacall.app.avatar.lab.ItemEditorPanel
import com.linguacall.app.avatar.model.AvatarAccessory
import com.linguacall.app.avatar.model.AvatarCustomItem
import com.linguacall.app.avatar.model.AvatarEffect
import com.linguacall.app.avatar.model.AvatarEyewear
import com.linguacall.app.avatar.model.AvatarFace
import com.linguacall.app.avatar.model.AvatarFacePresets
import com.linguacall.app.avatar.model.AvatarHair
import com.linguacall.app.avatar.model.AvatarHandDesign
import com.linguacall.app.avatar.model.AvatarHands
import com.linguacall.app.avatar.model.AvatarItemStyle
import com.linguacall.app.avatar.model.AvatarMask
import com.linguacall.app.avatar.model.AvatarNeck
import com.linguacall.app.avatar.model.AvatarSlot
import com.linguacall.app.avatar.lab.AvatarPreviewRenderer.Change
import com.linguacall.app.avatar.lab.AvatarThumbnails
import com.linguacall.app.avatar.lab.TileGrid
import com.linguacall.app.avatar.lab.TileView
import com.linguacall.app.avatar.ui.CallAvatarView
import com.linguacall.app.avatar.ui.CallAvatarView.Expression

/**
 * Standalone copy of the main LinguaCall project's
 * `AvatarPreviewActivity` (Settings → Avatar → "Проверить анимации
 * аватара") — just [avatarView] plus every control it can be driven
 * by. Expression and accessory buttons are generated from their enums,
 * so adding/removing one in [CallAvatarView]/[AvatarAccessory] only
 * needs a label in [EXPRESSION_LABELS] here.
 *
 * The control panel is a column of collapsible cards ([setupSections]): tap a card's header to open its
 * controls; which cards are open is remembered between launches.
 *
 * Every slot's list also shows ready-made variants (assets/avatar_presets.json) and the user's own
 * variants made in the item editor ([ItemEditorPanel], stored by [CustomItemStore]).
 */
class AvatarActivity : AppCompatActivity() {

    private lateinit var avatarView: CallAvatarView
    private lateinit var modeIdleButton: TextView
    private lateinit var modeListeningButton: TextView
    private lateinit var modeSpeakingButton: TextView
    private lateinit var tapStatusText: TextView
    private lateinit var demoButton: TextView

    private val accessoryButtons = LinkedHashMap<AvatarAccessory, TextView>()
    private val eyewearButtons = LinkedHashMap<AvatarEyewear, TextView>()
    private val maskButtons = LinkedHashMap<AvatarMask, TextView>()
    private val hairButtons = LinkedHashMap<AvatarHair, TextView>()
    private val effectButtons = LinkedHashMap<AvatarEffect, TextView>()
    private val handsButtons = LinkedHashMap<AvatarHands, TextView>()
    private val handDesignButtons = LinkedHashMap<AvatarHandDesign, TextView>()
    private val neckButtons = LinkedHashMap<AvatarNeck, TextView>()
    private val expressionButtons = LinkedHashMap<Expression, TextView>()
    private val facePresetButtons = LinkedHashMap<AvatarFacePresets.Preset, TextView>()
    private val faceEyesButtons = LinkedHashMap<AvatarFace.Eyes, TextView>()
    private val faceMouthButtons = LinkedHashMap<AvatarFace.Mouth, TextView>()
    private val faceBrowsButtons = LinkedHashMap<AvatarFace.Brows, TextView>()
    private val faceCheeksButtons = LinkedHashMap<AvatarFace.Cheeks, TextView>()

    private lateinit var clips: CustomClipStore
    private lateinit var customAnimHolder: LinearLayout
    private lateinit var store: CustomItemStore
    private lateinit var profile: AvatarProfileRepository
    private var profileReady = false
    private lateinit var editor: ItemEditorPanel
    private val selectedCustom = HashMap<AvatarSlot, String?>()
    private val customContainers = HashMap<AvatarSlot, LinearLayout>()
    private val customButtons = HashMap<AvatarSlot, LinkedHashMap<String, TextView>>()

    private var selectedMode: CallAvatarView.Mode = CallAvatarView.Mode.IDLE
    private val thumbs by lazy { AvatarThumbnails(this) { avatarView } }
    private class SectionViews(val card: ViewGroup, val header: ViewGroup, val body: View, val arrow: View) {
        val titleView = (header.getChildAt(0) as? ViewGroup)?.getChildAt(0) as? TextView
        val summaryView = (header.getChildAt(0) as? ViewGroup)?.getChildAt(1)
        val cardBackground = card.background
        val cardTopMargin = (card.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin ?: 0
        val headerForeground = header.foreground
        val headerMinHeight = header.minimumHeight
        val headerPadding = intArrayOf(header.paddingLeft, header.paddingTop, header.paddingRight, header.paddingBottom)
        val bodyPadding = intArrayOf(body.paddingLeft, body.paddingTop, body.paddingRight, body.paddingBottom)
    }
    private class Tab(val key: String, val icon: String, val label: String, val sections: List<String>)
    private val gridsList = ArrayList<TileGrid>()
    private val sections = LinkedHashMap<String, SectionViews>()
    private var layoutMode = "live"
    private var activeTab = "face"
    private val layoutButtons = LinkedHashMap<String, TextView>()
    private val tabButtons = LinkedHashMap<String, View>()
    private lateinit var controlsContent: LinearLayout
    private val openSections = LinkedHashSet<String>()
    private var tapCount = 0

    private var demoIndex = -1
    private val demoRunnable = object : Runnable {
        override fun run() {
            demoIndex++
            // only what fits the current state: sleep animations while asleep, the rest while awake
            val all = Expression.values().filter { it.duringSleep == avatarView.sleepy }
            if (demoIndex >= all.size) {
                stopDemo()
                return
            }
            playExpression(all[demoIndex])
            avatarView.postDelayed(this, DEMO_STEP_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyAccentThemeOverlay()
        super.onCreate(savedInstanceState)
        profile = AvatarProfileRepository(this)
        setContentView(R.layout.activity_avatar)

        applySystemBarInsets(
            findViewById(R.id.labTopBar),
            findViewById(R.id.labRoot)
        )

        controlsContent = findViewById(R.id.labControlsContent)
        loadOpenSections()
        loadLayout()
        setupSections()

        avatarView = findViewById(R.id.labAvatarView)
        avatarView.tapHitMargin = PREVIEW_TAP_HIT_MARGIN

        modeIdleButton = findViewById(R.id.labModeIdle)
        modeListeningButton = findViewById(R.id.labModeListening)
        modeSpeakingButton = findViewById(R.id.labModeSpeaking)
        tapStatusText = findViewById(R.id.labTapStatus)
        demoButton = findViewById(R.id.labExpressionDemo)

        findViewById<View>(R.id.labBackButton).setOnClickListener { finish() }

        modeIdleButton.setOnClickListener { selectMode(CallAvatarView.Mode.IDLE) }
        modeListeningButton.setOnClickListener { selectMode(CallAvatarView.Mode.LISTENING) }
        modeSpeakingButton.setOnClickListener { selectMode(CallAvatarView.Mode.SPEAKING) }
        selectMode(CallAvatarView.Mode.IDLE)

        val amplitudeSeekBar = findViewById<SeekBar>(R.id.labAmplitudeSeekBar)
        avatarView.setVoiceLevel(amplitudeSeekBar.progress / 100f)
        amplitudeSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                avatarView.setVoiceLevel(progress / 100f)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })

        findViewById<SwitchMaterial>(R.id.labSleepySwitch).setOnCheckedChangeListener { _, checked ->
            stopDemo()
            avatarView.sleepy = checked
            updateExpressionAvailability()
        }

        buildFacePicker(findViewById(R.id.labFaceGrid))

        val expressionContainer = findViewById<LinearLayout>(R.id.labExpressionGrid)
        clips = CustomClipStore(this)
        customAnimHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        expressionContainer.addView(customAnimHolder)
        rebuildCustomAnimations()
        val grouped = EXPRESSION_GROUPS.flatMap { it.second }.toSet()
        val ungrouped = Expression.values().filterNot { it in grouped }
        val groups = if (ungrouped.isEmpty()) EXPRESSION_GROUPS else EXPRESSION_GROUPS + ("Other" to ungrouped)
        groups.forEachIndexed { index, (title, expressions) ->
            expressionContainer.addView(groupCaption(title, first = index == 0 && customAnimHolder.childCount == 0))
            val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            expressionContainer.addView(grid)
            buildGrid(grid, expressions, EXPRESSION_COLUMNS) { expression, button ->
                button.text = EXPRESSION_LABELS[expression] ?: expression.name
                thumbs.add(button, AvatarThumbnails.Kind.LOOK) { Change.Expression(expression) }
                button.setOnClickListener {
                    stopDemo()
                    playExpression(expression)
                }
                expressionButtons[expression] = button
            }
        }
        demoButton.setOnClickListener { if (demoIndex >= 0) stopDemo() else startDemo() }
        updateExpressionAvailability()

        buildGrid(findViewById(R.id.labHairGrid), AvatarHair.values().toList(), EXPRESSION_COLUMNS) { hair, button ->
            button.text = hair.label
            thumbs.add(button, AvatarThumbnails.Kind.ITEM) { Change.Base(AvatarSlot.HAIR, hair.name) }
            button.setOnClickListener { selectHair(hair) }
            hairButtons[hair] = button
        }
        selectHair(AvatarHair.NONE)

        val accessoryContainer = findViewById<LinearLayout>(R.id.labAccessoryGrid)
        val bindAccessory: (AvatarAccessory, TileView) -> Unit = { accessory, button ->
            button.text = accessory.label
            thumbs.add(button, AvatarThumbnails.Kind.ITEM) { Change.Base(AvatarSlot.HEAD, accessory.name) }
            button.setOnClickListener { selectAccessory(accessory) }
            accessoryButtons[accessory] = button
        }
        buildGrid(accessoryContainer, listOf(AvatarAccessory.NONE), ACCESSORY_COLUMNS, bindAccessory)
        AvatarAccessory.Group.values().forEach { group ->
            val items = AvatarAccessory.values().filter { it.group == group && it != AvatarAccessory.NONE }
            if (items.isEmpty()) return@forEach
            accessoryContainer.addView(groupCaption(group.title, first = false))
            val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            accessoryContainer.addView(grid)
            buildGrid(grid, items, ACCESSORY_COLUMNS, bindAccessory)
        }
        selectAccessory(AvatarAccessory.NONE)

        buildGrid(findViewById(R.id.labNeckGrid), AvatarNeck.values().toList(), EXPRESSION_COLUMNS) { neck, button ->
            button.text = neck.label
            thumbs.add(button, AvatarThumbnails.Kind.ITEM) { Change.Base(AvatarSlot.NECK, neck.name) }
            button.setOnClickListener { selectNeck(neck) }
            neckButtons[neck] = button
        }
        selectNeck(AvatarNeck.NONE)

        val handsContainer = findViewById<LinearLayout>(R.id.labHandsGrid)

        // Design first: it applies to every pose underneath, so it reads
        // as a property of the hands rather than one more pose to pick.
        handsContainer.addView(groupCaption(getString(R.string.avatar_editor_hands_design), first = true))
        val designGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        handsContainer.addView(designGrid)
        buildGrid(designGrid, AvatarHandDesign.entries.toList(), ACCESSORY_COLUMNS) { design, button ->
            button.text = design.label
            thumbs.add(button, AvatarThumbnails.Kind.ITEM) { Change.HandDesign(design, AvatarHands.CLASSIC.name) }
            button.setOnClickListener { selectHandDesign(design) }
            handDesignButtons[design] = button
        }
        handsContainer.addView(groupCaption(getString(R.string.avatar_editor_hands_pose), first = false))

        val bindHands: (AvatarHands, TileView) -> Unit = { hands, button ->
            button.text = hands.label
            thumbs.add(button, AvatarThumbnails.Kind.ITEM) { Change.Base(AvatarSlot.HANDS, hands.name) }
            button.setOnClickListener { selectHands(hands) }
            handsButtons[hands] = button
        }
        buildGrid(handsContainer, listOf(AvatarHands.NONE), ACCESSORY_COLUMNS, bindHands)
        AvatarHands.Group.values().forEach { group ->
            val items = AvatarHands.values().filter { it.group == group && it != AvatarHands.NONE }
            if (items.isEmpty()) return@forEach
            handsContainer.addView(groupCaption(group.title, first = false))
            val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            handsContainer.addView(grid)
            buildGrid(grid, items, ACCESSORY_COLUMNS, bindHands)
        }
        selectHands(AvatarHands.NONE)

        buildGrid(findViewById(R.id.labMaskGrid), AvatarMask.values().toList(), EXPRESSION_COLUMNS) { mask, button ->
            button.text = mask.label
            thumbs.add(button, AvatarThumbnails.Kind.ITEM) { Change.Base(AvatarSlot.FACE, mask.name) }
            button.setOnClickListener { selectMask(mask) }
            maskButtons[mask] = button
        }
        selectMask(AvatarMask.NONE)

        buildGrid(findViewById(R.id.labEffectGrid), AvatarEffect.values().toList(), EXPRESSION_COLUMNS) { effect, button ->
            button.text = effect.label
            thumbs.add(button, AvatarThumbnails.Kind.ITEM) { Change.Base(AvatarSlot.EFFECT, effect.name) }
            button.setOnClickListener { selectEffect(effect) }
            effectButtons[effect] = button
        }
        selectEffect(AvatarEffect.NONE)

        val eyewearContainer = findViewById<LinearLayout>(R.id.labEyewearGrid)
        listOf(
            "Plain" to AvatarEyewear.values().filter { it.everyday },
            "Unusual" to AvatarEyewear.values().filter { !it.everyday }
        ).forEachIndexed { index, (title, styles) ->
            eyewearContainer.addView(groupCaption(title, first = index == 0))
            val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            eyewearContainer.addView(grid)
            buildGrid(grid, styles, EXPRESSION_COLUMNS) { eyewear, button ->
                button.text = eyewear.label
                thumbs.add(button, AvatarThumbnails.Kind.ITEM) { Change.Base(AvatarSlot.EYEWEAR, eyewear.name) }
                button.setOnClickListener { selectEyewear(eyewear) }
                eyewearButtons[eyewear] = button
            }
        }
        selectEyewear(AvatarEyewear.NONE)

        store = CustomItemStore(this)
        mapOf(
            AvatarSlot.HAIR to R.id.labHairGrid,
            AvatarSlot.HEAD to R.id.labAccessoryGrid,
            AvatarSlot.FACE to R.id.labMaskGrid,
            AvatarSlot.EYEWEAR to R.id.labEyewearGrid,
            AvatarSlot.EFFECT to R.id.labEffectGrid,
            AvatarSlot.HANDS to R.id.labHandsGrid,
            AvatarSlot.NECK to R.id.labNeckGrid
        ).forEach { (slot, gridId) ->
            val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            findViewById<LinearLayout>(gridId).addView(holder)
            customContainers[slot] = holder
            rebuildCustomList(slot)
        }
        editor = ItemEditorPanel(this, findViewById(R.id.labEditorPanel), avatarView, store, object : ItemEditorPanel.Host {
            override fun selectedCustomId(slot: AvatarSlot): String? = selectedCustom[slot]
            override fun onCustomSaved(item: AvatarCustomItem) {
                selectedCustom[item.slot] = item.id
                persistAvatar()

                rebuildCustomList(item.slot)
                refreshSlotHighlights(item.slot)
                editor.refresh()
            }
            override fun onCustomDeleted(slot: AvatarSlot) {
                selectedCustom[slot] = null
                persistAvatar()

                rebuildCustomList(slot)
                refreshSlotHighlights(slot)
                editor.refresh()
            }
            override fun onImported() {
                AvatarSlot.values().forEach { rebuildCustomList(it) }
                persistAvatar()
                editor.refresh()
            }
            override fun onAvatarChanged() = persistAvatar()
        })

        avatarView.onTapToInterrupt = {
            tapCount++
            updateTapStatus()
        }
        updateTapStatus()

        buildLookSection(findViewById(R.id.labLookRows))
        buildLayoutBar()

        // Replace the temporary lab defaults with the avatar the learner last built.
        applyPersistedAvatar()
        profileReady = true
        persistAvatar()
    }

    override fun onDestroy() {
        avatarView.removeCallbacks(demoRunnable)
        thumbs.destroy()
        super.onDestroy()
    }

    private fun groupCaption(title: String, first: Boolean) = TextView(this).apply {
        text = title
        textSize = 12f
        setTextColor(ContextCompat.getColor(this@AvatarActivity, R.color.text_secondary))
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = if (first) 0 else resources.getDimensionPixelSize(R.dimen.spacing_m)
            bottomMargin = resources.getDimensionPixelSize(R.dimen.spacing_xs)
        }
    }

    /** Lays [items] out in a [TileGrid] of [columns] cells; each cell is a [TileView] (text button, or a preview tile once [AvatarThumbnails] adopts it). */
    private fun <T> buildGrid(container: LinearLayout, items: List<T>, columns: Int, bind: (T, TileView) -> Unit) {
        val grid = TileGrid(this, columns, resources.getDimensionPixelSize(R.dimen.spacing_s))
        items.forEach { item ->
            val button = TileView(this)
            bind(item, button)
            grid.addView(button)
        }
        gridsList.add(grid)
        container.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }
    /** "Resting face": the ready-made faces by mood, then the four parts to build your own. */
    private fun buildFacePicker(container: LinearLayout) {
        AvatarFacePresets.GROUPS.forEachIndexed { index, (title, items) ->
            container.addView(groupCaption(title, first = index == 0))
            val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            container.addView(grid)
            buildGrid(grid, items, EXPRESSION_COLUMNS) { preset, button ->
                button.text = preset.name
                thumbs.add(button, AvatarThumbnails.Kind.LOOK) { Change.Face(preset.face) }
                button.setOnClickListener { selectFace(preset.face) }
                facePresetButtons[preset] = button
            }
        }
        fun <T> part(title: String, items: Array<T>, buttons: LinkedHashMap<T, TextView>, label: (T) -> String, with: (AvatarFace, T) -> AvatarFace) {
            container.addView(groupCaption(title, first = false))
            val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            container.addView(grid)
            buildGrid(grid, items.toList(), EXPRESSION_COLUMNS) { item, button ->
                button.text = label(item)
                thumbs.add(button, AvatarThumbnails.Kind.LOOK) { Change.Face(with(avatarView.face, item)) }
                button.setOnClickListener { selectFace(with(avatarView.face, item)) }
                buttons[item] = button
            }
        }
        part("Eyes", AvatarFace.Eyes.values(), faceEyesButtons, { it.label }) { f, v -> f.copy(eyes = v) }
        part("Mouth", AvatarFace.Mouth.values(), faceMouthButtons, { it.label }) { f, v -> f.copy(mouth = v, talk = AvatarFace.Talk.OWN) }
        part("Brows", AvatarFace.Brows.values(), faceBrowsButtons, { it.label }) { f, v -> f.copy(brows = v) }
        part("Cheeks", AvatarFace.Cheeks.values(), faceCheeksButtons, { it.label }) { f, v -> f.copy(cheeks = v) }
        selectFace(AvatarFace.DEFAULT)
    }

    // --- Collapsible sections ---------------------------------------------------------------------------

    private fun loadOpenSections() {
        val saved = getSharedPreferences(UI_PREFS, MODE_PRIVATE).getString(KEY_OPEN_SECTIONS, null)
        openSections.clear()
        if (saved == null) openSections.addAll(DEFAULT_OPEN_SECTIONS)
        else saved.split(',').filter { it.isNotBlank() }.forEach { openSections.add(it) }
    }

    private fun saveOpenSections() {
        getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit().putString(KEY_OPEN_SECTIONS, openSections.joinToString(",")).apply()
    }

    /** Wires every "section:<key>" card of the control panel: its header (texts + chevron) toggles its body. */
    private fun setupSections() {
        for (i in 0 until controlsContent.childCount) {
            val section = controlsContent.getChildAt(i) as? ViewGroup ?: continue
            val key = (section.tag as? String)?.takeIf { it.startsWith("section:") }?.removePrefix("section:") ?: continue
            val header = section.getChildAt(0) as? ViewGroup ?: continue
            val body = section.getChildAt(1) ?: continue
            val arrow = header.getChildAt(header.childCount - 1) ?: continue
            sections[key] = SectionViews(section, header, body, arrow)
            bindCollapsible(key, header, body, arrow)
        }
    }

    private fun bindCollapsible(key: String, header: View, body: View, arrow: View) {
        fun show(open: Boolean, animate: Boolean) {
            if (animate) {
                TransitionManager.beginDelayedTransition(controlsContent, AutoTransition().setDuration(SECTION_ANIM_MS))
                arrow.animate().rotation(if (open) 180f else 0f).setDuration(SECTION_ANIM_MS).start()
            } else {
                arrow.rotation = if (open) 180f else 0f
            }
            body.visibility = if (open) View.VISIBLE else View.GONE
        }
        show(key in openSections, animate = false)
        header.setOnClickListener {
            val open = key !in openSections
            if (open) openSections.add(key) else openSections.remove(key)
            saveOpenSections()
            show(open, animate = true)
        }
    }

    // --- Layout variants (A·Live, B·Item, C·Avatar, D·Classic) — port of the web lab's applyLayout / showTab / togglePreview ----------

    private fun loadLayout() {
        val prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
        layoutMode = prefs.getString(KEY_LAYOUT, "live")?.takeIf { it in LAYOUTS.map { l -> l.first } } ?: "live"
        activeTab = prefs.getString(KEY_TAB, null) ?: TABS[0].key
        thumbs.setMode(layoutMode)
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    private fun buildLayoutBar() {
        val switch = findViewById<LinearLayout>(R.id.labLayoutSwitch)
        LAYOUTS.forEachIndexed { index, (key, label) ->
            val button = TextView(this).apply {
                text = label
                maxLines = 1
                gravity = android.view.Gravity.CENTER
                textSize = 12f
                setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
                setOnClickListener { setLayout(key) }
            }
            layoutButtons[key] = button
            switch.addView(button, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (index > 0) marginStart = dp(6f) })
        }
        val tabs = findViewById<LinearLayout>(R.id.labTabs)
        TABS.forEachIndexed { index, tab ->
            val view = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                minimumWidth = dp(70f)
                clipChildren = false
                clipToPadding = false
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
                isClickable = true
                isFocusable = true
                addView(TextView(this@AvatarActivity).apply { text = tab.icon; textSize = 22f; setTextColor(android.graphics.Color.WHITE); alpha = 1f; includeFontPadding = true; gravity = android.view.Gravity.CENTER; minHeight = dp(32f); setPadding(0, dp(2f), 0, dp(2f)) })
                addView(TextView(this@AvatarActivity).apply {
                    text = tab.label; textSize = 12f; maxLines = 1
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2f) }
                })
                setOnClickListener { setTab(tab.key) }
            }
            tabButtons[tab.key] = view
            tabs.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (index > 0) marginStart = dp(6f) })
        }
        findViewById<androidx.core.widget.NestedScrollView>(R.id.labControlsScroll).setOnScrollChangeListener(androidx.core.widget.NestedScrollView.OnScrollChangeListener { v, _, _, _, _ ->
            v.removeCallbacks(refreshTiles)
            v.postDelayed(refreshTiles, 150)
        })
        findViewById<View>(R.id.labPreviewButton).setOnClickListener { togglePreview() }
        findViewById<View>(R.id.labDoneButton).setOnClickListener { finish() }
        findViewById<View>(R.id.labRoot).addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ -> sizeStage(bottom - top) }
        applyLayout()
    }

    private val refreshTiles = Runnable { thumbs.refreshVisible() }

    private fun setLayout(key: String) {
        layoutMode = key
        getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit().putString(KEY_LAYOUT, key).apply()
        applyLayout()
    }

    /** Tabbed layouts give the avatar 36% of the height (`#labStage {flex: 0 0 36%}`); classic splits the rest evenly with the controls. Preview fills it. */
    private fun sizeStage(rootHeight: Int) {
        val stage = findViewById<View>(R.id.labStage)
        val lp = stage.layoutParams as LinearLayout.LayoutParams
        val wanted = when {
            previewing || rootHeight <= 0 -> 0
            layoutMode != "classic" -> (rootHeight * 0.36f).toInt()
            else -> 0
        }
        val avatar = avatarView.layoutParams
        if (wanted > 0 && lp.height != wanted) { lp.height = wanted; lp.weight = 0f; stage.layoutParams = lp }
        else if (wanted == 0 && (lp.height != 0 || lp.weight != 1f)) { lp.height = 0; lp.weight = 1f; stage.layoutParams = lp }
        // preview: the avatar large and centred — min(100vw, 64vh)
        val side = if (previewing) minOf(resources.displayMetrics.widthPixels, (rootHeight * 0.64f).toInt()) else ViewGroup.LayoutParams.MATCH_PARENT
        val h = if (previewing) side else ViewGroup.LayoutParams.MATCH_PARENT
        if (avatar.width != side || avatar.height != h) { avatar.width = side; avatar.height = h; avatarView.layoutParams = avatar }
    }

    private var previewing = false

    private fun togglePreview() {
        previewing = !previewing
        applyLayout()
    }

    private fun setTab(key: String) {
        activeTab = key
        getSharedPreferences(UI_PREFS, MODE_PRIVATE).edit().putString(KEY_TAB, key).apply()
        applyLayout()
        findViewById<View>(R.id.labControlsScroll).scrollTo(0, 0)
    }

    /** D keeps the collapsible cards; A–C show one category at a time (tabs), without card chrome, with a Done bar. */
    private fun applyLayout() {
        val tiled = layoutMode != "classic"
        val edit = !previewing
        val root = findViewById<View>(R.id.labRoot)
        findViewById<View>(R.id.labLayoutBar).visibility = if (edit) View.VISIBLE else View.GONE
        findViewById<View>(R.id.labTabsScroll).visibility = if (edit && tiled) View.VISIBLE else View.GONE
        findViewById<View>(R.id.labControlsScroll).visibility = if (edit) View.VISIBLE else View.GONE
        findViewById<View>(R.id.labDoneBar).visibility = if (edit && tiled) View.VISIBLE else View.GONE
        findViewById<View>(R.id.labPreviewButton).visibility = if (tiled) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.labPreviewText).setText(if (previewing) R.string.avatar_editor_edit else R.string.avatar_editor_preview)
        thumbs.setMode(layoutMode)
        gridsList.forEach { it.columns = if (tiled && it.previewTiles) (if (layoutMode == "live") 3 else 4) else 3 }

        layoutButtons.forEach { (key, b) -> styleChip(b, key == layoutMode, 12) }
        val active = TABS.firstOrNull { it.key == activeTab } ?: TABS[0]
        tabButtons.forEach { (key, b) -> styleTab(b, key == active.key) }
        val single = active.sections.size == 1
        sections.forEach { (key, s) ->
            val show = key in active.sections
            val lp = s.card.layoutParams as LinearLayout.LayoutParams
            if (tiled) {
                s.card.visibility = if (show) View.VISIBLE else View.GONE
                s.card.background = null
                lp.topMargin = 0
                s.header.visibility = if (single) View.GONE else View.VISIBLE
                s.header.isClickable = false
                s.header.foreground = null
                s.header.minimumHeight = 0
                s.header.setPadding(0, dp(14f), 0, dp(8f))
                s.titleView?.textSize = 17f
                s.summaryView?.visibility = View.GONE
                s.arrow.visibility = View.GONE
                s.body.visibility = View.VISIBLE
                s.body.setPadding(0, 0, 0, dp(16f))
            } else {
                s.card.visibility = View.VISIBLE
                s.card.background = s.cardBackground
                lp.topMargin = s.cardTopMargin
                s.header.visibility = View.VISIBLE
                s.header.isClickable = true
                s.header.foreground = s.headerForeground
                s.header.minimumHeight = s.headerMinHeight
                s.header.setPadding(s.headerPadding[0], s.headerPadding[1], s.headerPadding[2], s.headerPadding[3])
                s.titleView?.textSize = 16f
                s.summaryView?.visibility = View.VISIBLE
                s.arrow.visibility = View.VISIBLE
                s.body.visibility = if (key in openSections) View.VISIBLE else View.GONE
                s.body.setPadding(s.bodyPadding[0], s.bodyPadding[1], s.bodyPadding[2], s.bodyPadding[3])
            }
            s.card.layoutParams = lp
        }
        root.post { sizeStage(root.height); thumbs.refreshVisible() }
    }

    /** `.seg` of the layout switch: surface fill + 1dp border, accent fill when chosen. */
    private fun styleChip(b: TextView, selected: Boolean, @Suppress("UNUSED_PARAMETER") size: Int) {
        b.setBackgroundResource(if (selected) R.drawable.bg_lab_layout_selected else R.drawable.bg_lab_layout_unselected)
        b.setTextColor(ContextCompat.getColor(this, if (selected) R.color.white else R.color.text_secondary))
    }

    private fun styleTab(tab: View, selected: Boolean) {
        tab.setBackgroundResource(if (selected) R.drawable.bg_lab_tab_selected else R.drawable.bg_lab_tab_unselected)
        tab.elevation = if (selected) dp(4f).toFloat() else 0f
        val label = (tab as ViewGroup).getChildAt(1) as TextView
        label.setTextColor(ContextCompat.getColor(this, if (selected) R.color.white else R.color.text_secondary))
    }
    private fun selectFace(face: AvatarFace) {
        avatarView.face = face
        thumbs.invalidate()
        if (profileReady) persistAvatar()
        facePresetButtons.forEach { (preset, button) -> highlightSegment(button, preset.face == face) }
        faceEyesButtons.forEach { (v, button) -> highlightSegment(button, v == face.eyes) }
        faceMouthButtons.forEach { (v, button) -> highlightSegment(button, v == face.mouth) }
        faceBrowsButtons.forEach { (v, button) -> highlightSegment(button, v == face.brows) }
        faceCheeksButtons.forEach { (v, button) -> highlightSegment(button, v == face.cheeks) }
    }

    /** Awake animations are disabled while the avatar sleeps, sleep animations while it's awake. */
    private fun updateExpressionAvailability() {
        val asleep = avatarView.sleepy
        expressionButtons.forEach { (expression, button) ->
            val available = expression.duringSleep == asleep
            button.isEnabled = available
            button.alpha = 1f
        }
    }

    private fun playExpression(expression: Expression) {
        if (!avatarView.playExpression(expression)) return
        expressionButtons.forEach { (e, button) -> highlightSegment(button, e == expression) }
        avatarView.removeCallbacks(clearExpressionHighlight)
        avatarView.postDelayed(clearExpressionHighlight, EXPRESSION_HIGHLIGHT_MS)
    }

    private val clearExpressionHighlight = Runnable {
        expressionButtons.values.forEach { highlightSegment(it, false) }
    }

    private fun startDemo() {
        demoIndex = -1
        demoButton.text = getString(R.string.avatar_editor_stop_demo)
        avatarView.post(demoRunnable)
    }

    private fun stopDemo() {
        avatarView.removeCallbacks(demoRunnable)
        demoIndex = -1
        demoButton.text = getString(R.string.avatar_editor_demo)
    }

    private fun selectMode(mode: CallAvatarView.Mode) {
        selectedMode = mode
        avatarView.mode = mode
        highlightSegment(modeIdleButton, mode == CallAvatarView.Mode.IDLE)
        highlightSegment(modeListeningButton, mode == CallAvatarView.Mode.LISTENING)
        highlightSegment(modeSpeakingButton, mode == CallAvatarView.Mode.SPEAKING)
        updateTapStatus()
    }

    private fun selectAccessory(accessory: AvatarAccessory) = selectBase(AvatarSlot.HEAD, accessory.name)

    private fun selectHair(hair: AvatarHair) = selectBase(AvatarSlot.HAIR, hair.name)

    private fun selectEffect(effect: AvatarEffect) = selectBase(AvatarSlot.EFFECT, effect.name)

    private fun selectMask(mask: AvatarMask) = selectBase(AvatarSlot.FACE, mask.name)

    private fun selectEyewear(eyewear: AvatarEyewear) = selectBase(AvatarSlot.EYEWEAR, eyewear.name)

    private fun selectHands(hands: AvatarHands) = selectBase(AvatarSlot.HANDS, hands.name)

    private fun selectNeck(neck: AvatarNeck) = selectBase(AvatarSlot.NECK, neck.name)

    /**
     * Not a [selectBase] call: the design is its own setting rather than a
     * worn item, so it persists separately and survives changing pose.
     */
    private fun selectHandDesign(design: AvatarHandDesign) {
        avatarView.handDesign = design
        thumbs.invalidate()
        refreshHandDesignHighlights()
        if (profileReady) profile.saveHandDesign(design)
    }

    private fun refreshHandDesignHighlights() {
        handDesignButtons.forEach { (d, b) -> highlightSegment(b, d == avatarView.handDesign) }
    }

    /** Wears a base item as designed (no custom style) and points the editor at its slot. */
    private fun selectBase(slot: AvatarSlot, name: String) {
        avatarView.setBase(slot, name)
        avatarView.setStyle(slot, AvatarItemStyle.DEFAULT)
        selectedCustom[slot] = null
        refreshSlotHighlights(slot)
        if (::editor.isInitialized) editor.showSlot(slot)
        if (profileReady) persistAvatar()
    }

    /** Wears a ready-made or own variant. */
    private fun selectCustom(item: AvatarCustomItem) {
        if (!avatarView.wear(item)) return
        selectedCustom[item.slot] = item.id
        refreshSlotHighlights(item.slot)
        if (::editor.isInitialized) editor.showSlot(item.slot)
        if (profileReady) persistAvatar()
    }

    // --- My animations (JSON) ---------------------------------------------------------------------------

    /**
     * "My animations": animations made from JSON (see AvatarClipJson) that live on this device only, so they can be tested on the
     * avatar. Each row: play, delete.
     */
    private fun rebuildCustomAnimations() {
        val holder = customAnimHolder
        holder.removeAllViews()
        holder.addView(groupCaption(getString(R.string.avatar_anim_my), first = true))
        val importButton = TextView(this, null, 0, R.style.SettingsSegmentButton).apply {
            text = getString(R.string.avatar_anim_import)
            setOnClickListener { showAnimationImport() }
        }
        holder.addView(importButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val gap = resources.getDimensionPixelSize(R.dimen.spacing_s)
        for (anim in clips.items) {
            val id = anim.getString("id")
            val name = anim.getString("name")
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = gap }
            }
            val play = TextView(this, null, 0, R.style.SettingsSegmentButton).apply {
                text = name
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setOnClickListener { stopDemo(); playCustomAnimation(CustomClipStore.nameOf(id)) }
            }
            val delete = TextView(this, null, 0, R.style.SettingsSegmentButton).apply {
                text = "✕"
                setOnClickListener {
                    androidx.appcompat.app.AlertDialog.Builder(this@AvatarActivity)
                        .setTitle(getString(R.string.avatar_anim_delete_title_format, name))
                        .setMessage(R.string.avatar_anim_delete_message)
                        .setNegativeButton(R.string.action_cancel, null)
                        .setPositiveButton(R.string.action_delete) { _, _ -> clips.delete(id); rebuildCustomAnimations() }
                        .show()
                }
            }
            row.addView(play, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(delete, LinearLayout.LayoutParams((56 * resources.displayMetrics.density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = gap })
            holder.addView(row)
        }
        val hint = TextView(this).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@AvatarActivity, R.color.text_secondary))
            text = if (clips.dropped.isNotEmpty()) getString(R.string.avatar_anim_dropped_format, clips.dropped.size, clips.dropped.first())
            else getString(if (clips.items.isEmpty()) R.string.avatar_anim_import_hint else R.string.avatar_anim_tap_hint)
            setPadding(0, gap, 0, 0)
        }
        holder.addView(hint)
    }

    private fun playCustomAnimation(name: String) {
        if (avatarView.playCustom(name)) {
            expressionButtons.values.forEach { highlightSegment(it, false) }
        }
    }

    /** "Paste JSON" dialog. The JSON usually comes from an AI, so it is forgiving about how it was copied and says what to tell the AI when something is wrong. */
    private fun showAnimationImport() {
        val field = android.widget.EditText(this).apply {
            hint = getString(R.string.avatar_anim_import_placeholder)
            minLines = 6
            maxLines = 12
            gravity = android.view.Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        // A clipboard that already holds animations is the likely thing to paste.
        (getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager)?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString()?.takeIf { Regex("\"animations\"|\"durationMs\"").containsMatchIn(it) }
            ?.let { field.setText(it) }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val form = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(field) }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.avatar_anim_import_title)
            .setMessage(R.string.avatar_anim_import_message)
            .setView(form)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.avatar_anim_import_add) { _, _ ->
                val result = try {
                    clips.importJson(CustomClipStore.extractJson(field.text.toString()))
                } catch (e: IllegalArgumentException) {
                    showAnimationNotes(getString(R.string.avatar_anim_json_error_title), listOf(e.message.orEmpty()))
                    return@setPositiveButton
                }
                if (result.added.isNotEmpty()) {
                    android.widget.Toast.makeText(
                        this,
                        if (result.added.size == 1) getString(R.string.avatar_anim_added_one_format, result.added[0].getString("name"))
                        else getString(R.string.avatar_anim_added_many_format, result.added.size),
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    rebuildCustomAnimations()
                    stopDemo()
                    playCustomAnimation(CustomClipStore.nameOf(result.added[0].getString("id")))
                }
                val lines = ArrayList<String>()
                if (result.errors.isNotEmpty()) { lines.add(getString(R.string.avatar_anim_notes_fix)); result.errors.forEach { lines.add("- $it") } }
                if (result.warnings.isNotEmpty()) {
                    if (lines.isNotEmpty()) lines.add("")
                    lines.add(getString(R.string.avatar_anim_notes_warnings)); result.warnings.forEach { lines.add("- $it") }
                }
                if (lines.isNotEmpty()) {
                    showAnimationNotes(
                        if (result.added.isNotEmpty()) getString(R.string.avatar_anim_notes_title_some_format, result.added.size) else getString(R.string.avatar_anim_notes_title_none),
                        lines
                    )
                }
            }
            .show()
    }

    private fun showAnimationNotes(title: String, lines: List<String>) {
        val text = lines.joinToString("\n")
        val field = android.widget.TextView(this).apply {
            this.text = text
            setTextIsSelectable(true)
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@AvatarActivity, R.color.text_primary))
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val scroll = android.widget.ScrollView(this).apply { setPadding(pad, pad / 2, pad, 0); addView(field) }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(R.string.avatar_anim_notes_message)
            .setView(scroll)
            .setNegativeButton(R.string.action_done, null)
            .setPositiveButton(R.string.avatar_anim_copy) { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("animation notes", text))
                android.widget.Toast.makeText(this, R.string.avatar_anim_copied, android.widget.Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    // --- Body & aura ------------------------------------------------------------------------------------

    private class LookRow(
        val label: String,
        val get: () -> Int?,
        val default: () -> Int,
        val set: (Int?) -> Unit,
        val swatch: View,
        val text: TextView
    )

    private val lookRows = ArrayList<LookRow>()

    /** "Body & aura": free colour choice for what used to be fixed — the aura (bright / soft) and the body disc. Saved with the avatar. */
    private fun buildLookSection(container: LinearLayout) {
        data class Spec(val labelRes: Int, val get: () -> Int?, val default: () -> Int, val set: (Int?) -> Unit)
        val specs = listOf(
            Spec(R.string.avatar_editor_look_aura_bright, { avatarView.auraBright }, { avatarView.themeAuraBright }, { avatarView.auraBright = it }),
            Spec(R.string.avatar_editor_look_aura_soft, { avatarView.auraSoft }, { avatarView.themeAuraSoft }, { avatarView.auraSoft = it }),
            Spec(R.string.avatar_editor_look_body, { avatarView.bodyColor }, { avatarView.standardCoreColor }, { avatarView.bodyColor = it })
        )
        val density = resources.displayMetrics.density
        specs.forEach { spec ->
            val label = getString(spec.labelRes)
            val text = TextView(this).apply {
                setTextColor(ContextCompat.getColor(this@AvatarActivity, R.color.text_primary))
                textSize = 15f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val swatch = View(this).apply {
                layoutParams = LinearLayout.LayoutParams((36 * density).toInt(), (24 * density).toInt())
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
                isClickable = true
                isFocusable = true
                addView(text)
                addView(swatch)
            }
            val lookRow = LookRow(label, spec.get, spec.default, spec.set, swatch, text)
            row.setOnClickListener {
                com.linguacall.app.avatar.lab.ColorPickerDialog.show(this, label, spec.get() ?: spec.default(), getString(R.string.avatar_editor_look_default)) { picked ->
                    spec.set(picked) // null = back to the default
                    refreshLookRows()
                    if (profileReady) persistAvatar()
                }
            }
            lookRows.add(lookRow)
            container.addView(row)
        }
        refreshLookRows()
    }

    private fun refreshLookRows() {
        lookRows.forEach { row ->
            val own = row.get()
            row.swatch.setBackgroundColor(own ?: row.default())
            row.text.text = row.label + if (own != null) "  •" else ""
        }
    }

    private fun applyPersistedAvatar() {
        profile.applyTo(avatarView, store)
        refreshLookRows()
        refreshHandDesignHighlights()
        AvatarSlot.values().forEach { slot ->
            selectedCustom[slot] = profile.loadSlot(slot).customId
            refreshSlotHighlights(slot)
        }
        if (::editor.isInitialized) editor.refresh()
    }

    private fun persistAvatar() {
        if (!::profile.isInitialized || !::avatarView.isInitialized || !profileReady) return
        thumbs.invalidate()
        profile.saveFace(avatarView.face)
        profile.saveColors(AvatarProfileRepository.Colors(avatarView.auraBright, avatarView.auraSoft, avatarView.bodyColor))
        AvatarSlot.values().forEach { slot ->
            profile.saveSlot(slot, avatarView.baseOf(slot), avatarView.styleOf(slot), selectedCustom[slot])
        }
    }

    private fun refreshSlotHighlights(slot: AvatarSlot) {
        val custom = selectedCustom[slot]
        val base = if (custom == null) avatarView.baseOf(slot) else null
        when (slot) {
            AvatarSlot.HAIR -> hairButtons.forEach { (h, b) -> highlightSegment(b, h.name == base) }
            AvatarSlot.HEAD -> accessoryButtons.forEach { (a, b) -> highlightSegment(b, a.name == base) }
            AvatarSlot.FACE -> maskButtons.forEach { (m, b) -> highlightSegment(b, m.name == base) }
            AvatarSlot.EYEWEAR -> eyewearButtons.forEach { (g, b) -> highlightSegment(b, g.name == base) }
            AvatarSlot.EFFECT -> effectButtons.forEach { (e, b) -> highlightSegment(b, e.name == base) }
            AvatarSlot.HANDS -> handsButtons.forEach { (h, b) -> highlightSegment(b, h.name == base) }
            AvatarSlot.NECK -> neckButtons.forEach { (n, b) -> highlightSegment(b, n.name == base) }
        }
        customButtons[slot]?.forEach { (id, b) -> highlightSegment(b, id == custom) }
    }

    /** The "Presets" / "My items" rows under a slot's base items. */
    private fun rebuildCustomList(slot: AvatarSlot) {
        val holder = customContainers[slot] ?: return
        holder.removeAllViews()
        val buttons = LinkedHashMap<String, TextView>()
        customButtons[slot] = buttons
        listOf("Presets" to store.presetsFor(slot), "My items" to store.itemsFor(slot)).forEach { (title, items) ->
            if (items.isEmpty()) return@forEach
            holder.addView(groupCaption(title, first = false))
            val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            holder.addView(grid)
            buildGrid(grid, items, ACCESSORY_COLUMNS) { item, button ->
                button.text = item.name
                thumbs.add(button, AvatarThumbnails.Kind.ITEM) { Change.Item(item) }
                button.setOnClickListener { selectCustom(item) }
                buttons[item.id] = button
            }
        }
        refreshSlotHighlights(slot)
    }

    private fun highlightSegment(button: TextView, selected: Boolean) {
        if (button is TileView) { button.setChosen(selected); return }
        button.setBackgroundResource(if (selected) R.drawable.bg_segment_selected else R.drawable.bg_segment_unselected)
        button.setTextColor(
            ContextCompat.getColor(this, if (selected) R.color.white else R.color.text_secondary)
        )
    }

    private fun updateTapStatus() {
        if (tapCount == 0) {
            tapStatusText.text = "No taps yet"
            return
        }
        val meaning = when (selectedMode) {
            CallAvatarView.Mode.IDLE -> "in a real call: the tutor is idle, so tapping does not stop anything"
            CallAvatarView.Mode.LISTENING -> "in a real call: this would end your recording early"
            CallAvatarView.Mode.SPEAKING -> "in a real call: this would stop playback and start listening"
        }
        tapStatusText.text = "Taps registered: $tapCount — $meaning"
    }

    private companion object {
        /** Same value the main project's AvatarPreviewActivity uses — well beyond CallAvatarView's real-call default (1.15f). */
        private const val PREVIEW_TAP_HIT_MARGIN = 1.9f

        private const val UI_PREFS = "lab_ui"
        private const val KEY_OPEN_SECTIONS = "open_sections"
        private const val KEY_LAYOUT = "layout"
        private const val KEY_TAB = "tab"
        private val TABS = listOf(
            Tab("face", "🙂", "Face", listOf("face", "look")),
            Tab("anim", "🎭", "Animations", listOf("expressions")),
            Tab("hair", "💇", "Hair", listOf("hair")),
            Tab("head", "🎩", "Headwear", listOf("head")),
            Tab("neck", "🧣", "Neck", listOf("neck")),
            Tab("masks", "🥸", "Masks", listOf("masks")),
            Tab("eyewear", "👓", "Eyewear", listOf("eyewear")),
            Tab("hands", "🧤", "Hands", listOf("hands")),
            Tab("effects", "✨", "Effects", listOf("effects")),
            Tab("colors", "🎨", "Colors", listOf("editor")),
            Tab("test", "🎛️", "Test", listOf("mode", "touch"))
        )
        private val LAYOUTS =listOf("live" to "A · Live", "item" to "B · Item", "avatar" to "C · Avatar", "classic" to "D · Classic")
        /** First launch: only the mode card and the ready-made faces are open. */
        private val DEFAULT_OPEN_SECTIONS = listOf("mode")
        private const val SECTION_ANIM_MS = 180L

        private const val EXPRESSION_COLUMNS = 3
        private const val ACCESSORY_COLUMNS = 3
        private const val EXPRESSION_HIGHLIGHT_MS = 1600L
        private const val DEMO_STEP_MS = 3000L

        private val EXPRESSION_LABELS = mapOf(
            Expression.HAPPY to "Joy",
            Expression.LAUGHING to "Laughter",
            Expression.EXCITED to "Excitement",
            Expression.LOVE to "In love",
            Expression.HOLD_LAUGH to "Snicker",
            Expression.HIDE to "Hiding",
            Expression.GIGGLE to "Giggle",
            Expression.HINT to "Hint",
            Expression.SIDE_EYE to "Side-eye",
            Expression.POUT to "Pout",
            Expression.ANNOYED to "Annoyed",
            Expression.SLEEP_BUBBLE to "Bubble",
            Expression.SLEEP_DREAM to "Sweet dream",
            Expression.SLEEP_STIR to "Stirring",
            Expression.DROOLING to "Drooling",
            Expression.SHY to "Shyness",
            Expression.SHY_POKE to "Embarrassed",
            Expression.FLUSTERED to "Flustered",
            Expression.SHY_SMUG to "Hehe",
            Expression.AWKWARD to "Awkward",
            Expression.WINK to "Wink",
            Expression.PLAYFUL to "Playful",
            Expression.COOL to "Cool",
            Expression.SMIRK to "Sly :3",
            Expression.NERD to "Nerd",
            Expression.EVIL to "Mischievous",
            Expression.CURIOUS to "Curious",
            Expression.THINKING to "Thinking",
            Expression.CONFUSED to "Confused",
            Expression.SURPRISED to "Surprise",
            Expression.SAD to "Sadness",
            Expression.CRYING to "Crying",
            Expression.PLEADING to "Pleading",
            Expression.ANGRY to "Angry",
            Expression.RELIEVED to "Relief",
            Expression.SPLASH to "Splash"
        )

        private val EXPRESSION_GROUPS = listOf(
            "Joy" to listOf(Expression.HAPPY, Expression.LAUGHING, Expression.EXCITED, Expression.LOVE, Expression.HOLD_LAUGH, Expression.DROOLING),
            "Shyness" to listOf(Expression.SHY, Expression.SHY_POKE, Expression.FLUSTERED, Expression.SHY_SMUG, Expression.AWKWARD, Expression.HIDE, Expression.GIGGLE),
            "Trickery & hints" to listOf(Expression.WINK, Expression.PLAYFUL, Expression.COOL, Expression.SMIRK, Expression.NERD, Expression.EVIL, Expression.HINT, Expression.SIDE_EYE),
            "Attention" to listOf(Expression.CURIOUS, Expression.THINKING, Expression.CONFUSED, Expression.SURPRISED),
            "Sadness" to listOf(Expression.SAD, Expression.CRYING, Expression.PLEADING, Expression.RELIEVED),
            "Anger" to listOf(Expression.ANGRY, Expression.POUT, Expression.ANNOYED),
            "Reactions" to listOf(Expression.SPLASH),
            "While asleep (only when sleeping)" to listOf(Expression.SLEEP_BUBBLE, Expression.SLEEP_DREAM, Expression.SLEEP_STIR)
        )
    }
}
