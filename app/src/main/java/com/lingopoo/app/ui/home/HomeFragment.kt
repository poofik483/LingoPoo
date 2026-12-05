package com.lingopoo.app.ui.home

import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputFilter
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.lingopoo.app.MainActivity
import com.lingopoo.app.R
import com.lingopoo.app.data.ApiKeyStore
import com.lingopoo.app.data.ApiProvider
import com.lingopoo.app.data.SettingsRepository
import com.lingopoo.app.data.network.AiHealthChecker
import com.lingopoo.app.data.network.ChatTurn
import com.lingopoo.app.data.network.ChatTurnClient
import com.lingopoo.app.model.CorrectionStyle
import com.lingopoo.app.model.ExplanationLanguage
import com.lingopoo.app.model.Scenario
import com.lingopoo.app.model.TargetLanguage
import com.lingopoo.app.model.TutorPersonality
import com.lingopoo.app.model.TtsService
import com.lingopoo.app.ui.common.ChoiceWithCustomAdapter
import com.lingopoo.app.ui.call.CallActivity
import com.lingopoo.app.ui.call.CallPrompts
import com.lingopoo.app.ui.call.CallPromptContext
import com.lingopoo.app.ui.call.CallTurnFlags
import com.lingopoo.app.ui.call.SpeakingLimits
import com.lingopoo.app.model.SpeakingExamPlan
import com.lingopoo.app.ui.common.applyTopInsetOnly
import com.lingopoo.app.ui.common.buildOrbBackground
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import android.view.Gravity
import android.view.WindowManager

/**
 * The "Call" tab — the home base of the app, and the place a call is
 * configured before the round [CallSoundButton] hands off to
 * CallActivity.
 *
 * Everything on this screen is a choice that shapes the next
 * conversation, split into two groups: what the call *is* ([TargetLanguage],
 * [ExplanationLanguage], [Scenario], which provider answers) and who the
 * tutor *is* while it happens ([TutorPersonality],
 * [com.lingopoo.app.model.CorrectionStyle], live hints). It
 * deliberately shows no progress counters — a streak/minutes/words
 * readout here said nothing about the call being set up and competed
 * with the controls that do.
 *
 * Personality/corrections/hints are per-call choices, changed between
 * conversations, which is why they sit here rather than only in Profile
 * — same reasoning that already put target language and scenario on
 * this screen. The app's own interface language (menus/buttons —
 * [com.lingopoo.app.data.AppLanguage]) is not a call setting and stays
 * in Profile.
 */
class HomeFragment : Fragment(R.layout.fragment_home) {

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var apiKeyStore: ApiKeyStore
    private var connectionCheckJob: Job? = null
    private var selectedScenario: Scenario = Scenario.SMALL_TALK

    /** The only providers that can actually run a call's conversation — Fish Audio is TTS-only. */
    private val chatProviders = ApiProvider.CHAT_PROVIDERS

    /** First of [chatProviders] with any key configured — the priority order "Auto" resolves to. */
    private fun resolveAutoProvider(): ApiProvider? =
        chatProviders.firstOrNull { apiKeyStore.getAllKeys(it).isNotEmpty() }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        settingsRepository = SettingsRepository(requireContext())
        apiKeyStore = ApiKeyStore(requireContext())
        selectedScenario = settingsRepository.lastScenario

        applyTopInsetOnly(view.findViewById(R.id.homeContent))

        bindLanguageAndScenarioRows(view)
        bindCallButton(view)
        refreshDynamicText(view)
    }

    override fun onResume() {
        super.onResume()
        // Streak/level may have changed in Settings or after a call while this tab was hidden.
        view?.let(::refreshDynamicText)
    }

    private fun refreshDynamicText(view: View) {
        val targetLanguage = settingsRepository.targetLanguage
        view.findViewById<TextView>(R.id.homeSubtitle).text = getString(
            R.string.home_subtitle,
            getString(targetLanguage.displayNameRes)
        )
        view.findViewById<TextView>(R.id.homeLevelLabel).text =
            getString(R.string.home_level_prefix, getString(settingsRepository.level.displayNameRes))

        val estimate = settingsRepository.currentCefrEstimate
        view.findViewById<TextView>(R.id.homeCurrentLevelLabel).apply {
            visibility = if (estimate == null) View.GONE else View.VISIBLE
            // .name, not displayNameRes — CEFR code only ("B2"), unlike
            // homeLevelLabel above (the declared level), which keeps its
            // descriptive word.
            if (estimate != null) text = getString(R.string.home_current_level_format, estimate.level.name)
        }

        // A small nudge towards the next conversation once there's
        // something to build on — rotated so it doesn't read as a static
        // label sitting under the button forever.
        val hints = resources.getStringArray(R.array.home_call_hints_progress)
        view.findViewById<TextView>(R.id.homeCallButtonHint).text =
            if (estimate == null) getString(R.string.home_call_button_hint) else hints.random()

        // The flag trails the language name ("English 🇬🇧") rather than
        // sitting in the row's leading slot — that slot belongs to the
        // row's own icon, so every row in the card lines up on one icon
        // column instead of alternating flag/icon.
        view.findViewById<TextView>(R.id.homeTargetLanguageValue).text =
            getString(R.string.home_language_value_format, getString(targetLanguage.displayNameRes), targetLanguage.flag)

        val explanationLanguage = settingsRepository.explanationLanguage
        view.findViewById<TextView>(R.id.homeExplanationLanguageValue).text = getString(
            R.string.home_language_value_format,
            getString(explanationLanguage.displayNameRes),
            explanationLanguage.flag,
        )
        view.findViewById<TextView>(R.id.homeScenarioValue).text = scenarioValueText()
        view.findViewById<TextView>(R.id.homeAiServiceValue).text = aiServiceValueText()

        view.findViewById<TextView>(R.id.homePersonalityValue).text = personalityValueText()
        view.findViewById<TextView>(R.id.homeCorrectionStyleValue).text =
            getString(settingsRepository.correctionStyle.shortLabelRes)
        view.findViewById<TextView>(R.id.homeTtsServiceValue).text =
            when (settingsRepository.ttsService) {
                TtsService.SONIC_TTS -> getString(R.string.home_tts_service_sonic)
                TtsService.FISH_AUDIO -> getString(R.string.home_tts_service_fish)
                TtsService.ELEVENLABS -> getString(R.string.home_tts_service_elevenlabs)
            }
        view.findViewById<SwitchMaterial>(R.id.switchTeacherMode).isChecked =
            settingsRepository.teacherModeEnabled
        view.findViewById<SwitchMaterial>(R.id.switchLiveHints).isChecked =
            settingsRepository.liveHintsEnabled

        applyOrbTheme(view)
    }

    /**
     * Re-tints the call button's orb to match [SettingsRepository.accentTheme].
     * Built here rather than as a drawable because the gradient's three
     * stops come from the chosen theme; `bg_call_center` stays in the
     * layout purely so the design-time preview isn't empty.
     *
     * The halo behind it and the avatar re-read the same setting
     * themselves (see CallSoundButton/CallAvatarView), so all three move
     * together.
     */
    private fun applyOrbTheme(view: View) {
        val theme = settingsRepository.accentTheme
        fun color(res: Int) = ContextCompat.getColor(requireContext(), res)

        // The hero wash behind the title and the setup cards. Replaces
        // bg_home_hero's baked-in purple, which stayed purple no matter
        // which theme was picked — the single most visible thing the
        // first pass missed.
        view.findViewById<ImageView>(R.id.heroBackground).apply {
            setImageDrawable(null)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                gradientType = GradientDrawable.RADIAL_GRADIENT
                setGradientCenter(0.5f, 0.14f)
                gradientRadius = 340 * resources.displayMetrics.density
                // Ends on the real surface colour so the wash dissolves
                // into the page in light and dark alike.
                colors = intArrayOf(
                    color(theme.heroRes),
                    color(R.color.surface_card),
                    color(R.color.surface_bg)
                )
            }
        }

        view.findViewById<ImageView>(R.id.callButton).background = requireContext().buildOrbBackground(theme)
    }

    /**
     * What the "AI service" row shows: the explicitly pinned provider's
     * name, or — when none is pinned (the default) — "Auto (X)" naming
     * whichever provider Auto currently resolves to, or "Not set up yet"
     * if nothing has a key at all. Before this row existed there was no
     * way to see (or control) which provider a call actually used.
     */
    private fun aiServiceValueText(): String {
        val preferred = settingsRepository.preferredChatProvider
        if (preferred != null) return getString(preferred.labelRes)
        val auto = resolveAutoProvider()
        return if (auto != null) {
            getString(R.string.home_ai_service_auto, getString(auto.labelRes))
        } else {
            getString(R.string.home_ai_service_not_configured)
        }
    }

    /**
     * A custom persona shows its own first few words rather than the
     * word "Custom" — the whole point of writing one is that the preset
     * names didn't describe it, so repeating a generic label back would
     * hide the only part worth seeing at a glance.
     */
    private fun personalityValueText(): String {
        val personality = settingsRepository.tutorPersonality
        if (personality != TutorPersonality.CUSTOM) return getString(personality.shortLabelRes)
        val described = settingsRepository.customTutorPersonality
        if (described.isBlank()) return getString(personality.shortLabelRes)
        return if (described.length <= PERSONALITY_PREVIEW_CHARS) {
            described
        } else {
            getString(R.string.home_personality_custom_preview_format, described.take(PERSONALITY_PREVIEW_CHARS).trimEnd())
        }
    }

    /** A custom scenario shows its own wording, elided — same reasoning as [personalityValueText]. */
    private fun scenarioValueText(): String {
        val custom = settingsRepository.activeCustomScenario
        if (custom.isBlank()) return getString(selectedScenario.titleRes)
        return if (custom.length <= PERSONALITY_PREVIEW_CHARS) {
            custom
        } else {
            getString(R.string.home_personality_custom_preview_format, custom.take(PERSONALITY_PREVIEW_CHARS).trimEnd())
        }
    }

    private fun bindLanguageAndScenarioRows(view: View) {
        view.findViewById<View>(R.id.rowTargetLanguage).setOnClickListener {
            showTargetLanguageDialog(view)
        }
        view.findViewById<View>(R.id.rowExplanationLanguage).setOnClickListener {
            showExplanationLanguageDialog(view)
        }
        view.findViewById<View>(R.id.rowScenario).setOnClickListener {
            showScenarioDialog(view)
        }
        view.findViewById<View>(R.id.rowAiService).setOnClickListener {
            showAiServiceDialog(view)
        }
        view.findViewById<View>(R.id.rowPersonality).setOnClickListener {
            showPersonalityDialog(view)
        }
        view.findViewById<View>(R.id.rowCorrectionStyle).setOnClickListener {
            showCorrectionStyleDialog(view)
        }
        view.findViewById<View>(R.id.rowTtsService).setOnClickListener {
            showTtsServiceDialog(view)
        }
        // The whole row toggles, not just the switch — the switch itself
        // is non-clickable (see the layout) so there is exactly one tap
        // target here rather than two with different hit areas.
        view.findViewById<View>(R.id.rowTeacherMode).setOnClickListener {
            settingsRepository.teacherModeEnabled = !settingsRepository.teacherModeEnabled
            refreshDynamicText(view)
        }
        view.findViewById<View>(R.id.rowLiveHints).setOnClickListener {
            settingsRepository.liveHintsEnabled = !settingsRepository.liveHintsEnabled
            refreshDynamicText(view)
        }
    }

    /**
     * Who the tutor is on this call — see [TutorPersonality]. Lives here
     * rather than only in Profile because it's a per-call choice people
     * change between conversations, the same reasoning that put target
     * language and scenario on this screen.
     *
     * Lists the presets, every custom persona the learner has saved, and
     * a row to write another — see [ChoiceWithCustomAdapter]. Like every
     * other picker in the app, selecting applies immediately and leaves
     * the dialog open; only the "write a new one" row closes it, because
     * that navigates to a different dialog rather than making a choice.
     */
    private fun showPersonalityDialog(view: View) {
        showChoiceDialog(
            titleRes = R.string.home_personality_row_title,
            hintRes = R.string.home_personality_picker_hint,
            iconRes = R.drawable.ic_face,
            addLabelRes = R.string.home_personality_add_custom,
            // CUSTOM is deliberately not a preset row — on its own it
            // selects nothing, since a custom persona IS its text.
            presets = TutorPersonality.entries
                .filterNot { it == TutorPersonality.CUSTOM }
                .map { ChoiceWithCustomAdapter.Preset(it.name, getString(it.shortLabelRes)) },
            savedItems = { settingsRepository.savedCustomPersonalities },
            selectedPresetKey = {
                settingsRepository.tutorPersonality
                    .takeIf { it != TutorPersonality.CUSTOM }
                    ?.name
            },
            selectedSavedText = {
                settingsRepository.customTutorPersonality
                    .takeIf { settingsRepository.tutorPersonality == TutorPersonality.CUSTOM }
            },
            onSelectPreset = { key ->
                settingsRepository.tutorPersonality = TutorPersonality.fromName(key)
                refreshDynamicText(view)
            },
            onSelectSaved = { text ->
                settingsRepository.customTutorPersonality = text
                settingsRepository.tutorPersonality = TutorPersonality.CUSTOM
                refreshDynamicText(view)
            },
            onDeleteSaved = { text, onDeleted -> confirmDeletePersonality(view, text, onDeleted) },
            onAddNew = { showCustomPersonalityDialog(view) }
        )
    }

    /**
     * The shared body of the personality and scenario pickers, which are
     * the same dialog with different wording: presets, then saved custom
     * entries, then a row to write another.
     *
     * The state accessors are lambdas rather than plain values because
     * the dialog stays open across selections and deletions and has to
     * re-read what's current each time.
     */
    private fun showChoiceDialog(
        titleRes: Int,
        hintRes: Int,
        iconRes: Int,
        addLabelRes: Int,
        presets: List<ChoiceWithCustomAdapter.Preset>,
        savedItems: () -> List<String>,
        selectedPresetKey: () -> String?,
        selectedSavedText: () -> String?,
        onSelectPreset: (String) -> Unit,
        onSelectSaved: (String) -> Unit,
        onDeleteSaved: (String, () -> Unit) -> Unit,
        onAddNew: () -> Unit
    ) {
        val dialogView = LayoutInflater.from(requireContext())
            .inflate(R.layout.dialog_choice_picker, null)
        dialogView.findViewById<TextView>(R.id.choicePickerHint).setText(hintRes)
        val recyclerView = dialogView.findViewById<RecyclerView>(R.id.choiceOptionsRecyclerView)
        recyclerView.layoutManager = LinearLayoutManager(requireContext())

        lateinit var dialog: androidx.appcompat.app.AlertDialog
        lateinit var adapter: ChoiceWithCustomAdapter

        fun refreshOptions() {
            adapter.submit(presets, savedItems(), selectedPresetKey(), selectedSavedText())
        }

        adapter = ChoiceWithCustomAdapter(
            iconRes = iconRes,
            addLabel = getString(addLabelRes),
            onSelectPreset = { key ->
                onSelectPreset(key)
                refreshOptions()
            },
            onSelectSaved = { text ->
                onSelectSaved(text)
                refreshOptions()
            },
            onDeleteSaved = { text -> onDeleteSaved(text) { refreshOptions() } },
            onAddNew = {
                dialog.dismiss()
                onAddNew()
            }
        )
        recyclerView.adapter = adapter
        refreshOptions()

        dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(titleRes)
            .setView(dialogView)
            .setNegativeButton(R.string.action_done, null)
            .create()
        dialog.show()
    }

    /**
     * Deleting a persona is irreversible (there's nowhere to recover the
     * text from), so it asks first. [SettingsRepository.removeCustomPersonality]
     * handles the case where the deleted one was the persona currently
     * in use.
     */
    private fun confirmDeletePersonality(view: View, text: String, onDeleted: () -> Unit) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_personality_delete_confirm_title)
            .setMessage(getString(R.string.home_personality_delete_confirm_message_format, text))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                settingsRepository.removeCustomPersonality(text)
                refreshDynamicText(view)
                onDeleted()
            }
            .show()
    }

    /**
     * Free-text persona editor. Saving adds it to the library
     * ([SettingsRepository.addCustomPersonality]) and selects it.
     * Cancelling, or saving it empty, leaves
     * [SettingsRepository.tutorPersonality] exactly as it was — so
     * backing out of this dialog can never strand the call with a custom
     * persona that has nothing in it.
     */
    /** The web's feedback-style field: rounded, one line to start with, growing with the text (then scrolling). */
    private fun EditText.styleAsGrowingField() {
        val d = resources.displayMetrics.density
        setBackgroundResource(R.drawable.bg_growing_field)
        setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
        setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
        setHintTextColor(ContextCompat.getColor(requireContext(), R.color.text_hint))
        textSize = 14f
        highlightColor = ContextCompat.getColor(requireContext(), R.color.surface_stroke)
        minLines = 1
        gravity = android.view.Gravity.TOP
        isVerticalScrollBarEnabled = true
    }

    /** The editor field with a live "n/limit" counter under it, padded like the dialog body. */
    private fun customTextForm(input: EditText): View {
        val max = SettingsRepository.MAX_CUSTOM_PERSONALITY_CHARS
        val counter = TextView(requireContext()).apply {
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
            textSize = 12f
            gravity = android.view.Gravity.END
        }
        fun update() { counter.text = "${input.text?.length ?: 0}/$max" }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = update()
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        update()
        val padding = (20 * resources.displayMetrics.density).toInt()
        return android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
            addView(counter)
        }
    }

    private fun showCustomPersonalityDialog(view: View) {
        val input = EditText(requireContext()).apply {
            styleAsGrowingField()
            setText(settingsRepository.customTutorPersonality)
            setSelection(text.length)
            hint = getString(R.string.home_personality_custom_hint)
            setSingleLine(false)
            // Grows with what is typed (up to a screenful, then scrolls) — a persona or a situation can run to a few paragraphs.
            maxLines = 10
            filters = arrayOf(InputFilter.LengthFilter(SettingsRepository.MAX_CUSTOM_PERSONALITY_CHARS))
        }
        val container = customTextForm(input)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_personality_custom_title)
            .setMessage(R.string.home_personality_custom_message)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val typed = input.text?.toString().orEmpty()
                if (typed.isBlank()) {
                    Toast.makeText(requireContext(), R.string.home_personality_custom_empty, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                // Select the exact string that was stored, not what was
                // typed — addCustomPersonality normalizes whitespace and
                // length, and the two must match for the saved row to
                // show up as the selected one.
                settingsRepository.customTutorPersonality = settingsRepository.addCustomPersonality(typed)
                settingsRepository.tutorPersonality = TutorPersonality.CUSTOM
                refreshDynamicText(view)
            }
            .show()
    }

    /** Same [SettingsRepository.correctionStyle] the Profile tab edits — changing it in either place is the same setting. */
    private fun showCorrectionStyleDialog(view: View) {
        val styles = CorrectionStyle.entries
        val current = styles.indexOf(settingsRepository.correctionStyle).coerceAtLeast(0)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_corrections_row_title)
            .setSingleChoiceItems(
                styles.map { getString(it.shortLabelRes) }.toTypedArray(),
                current
            ) { _, which ->
                settingsRepository.correctionStyle = styles[which]
                refreshDynamicText(view)
            }
            .setNegativeButton(R.string.action_done, null)
            .show()
    }

    private fun showTtsServiceDialog(view: View) {
        val services = TtsService.entries
        val labels = arrayOf(
            getString(R.string.home_tts_service_sonic),
            getString(R.string.home_tts_service_fish),
            getString(R.string.home_tts_service_elevenlabs)
        )
        val current = services.indexOf(settingsRepository.ttsService).coerceAtLeast(0)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_tts_service_row_title)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                val selected = services[which]
                settingsRepository.ttsService = selected
                refreshDynamicText(view)
                dialog.dismiss()
                if (selected == TtsService.SONIC_TTS &&
                    !com.lingopoo.app.data.network.SupertonicModelManager.isInstalled(requireContext())
                ) {
                    com.lingopoo.app.ui.settings.SonicDownloadDialog.offer(requireContext(), viewLifecycleOwner.lifecycleScope, { view != null })
                }
            }
            .setNegativeButton(R.string.action_done, null)
            .show()
    }

    private fun showTargetLanguageDialog(view: View) {
        val languages = TargetLanguage.entries
        val current = languages.indexOf(settingsRepository.targetLanguage).coerceAtLeast(0)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.settings_target_language)
            .setSingleChoiceItems(
                languages.map { "${it.flag}  ${getString(it.displayNameRes)}" }.toTypedArray(),
                current
            ) { _, which ->
                settingsRepository.targetLanguage = languages[which]
                refreshDynamicText(view)
            }
            .setNegativeButton(R.string.action_done, null)
            .show()
    }

    private fun showExplanationLanguageDialog(view: View) {
        val languages = ExplanationLanguage.entries
        val current = languages.indexOf(settingsRepository.explanationLanguage).coerceAtLeast(0)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.settings_explanation_language)
            .setSingleChoiceItems(
                languages.map { getString(it.displayNameRes) }.toTypedArray(),
                current
            ) { _, which ->
                settingsRepository.explanationLanguage = languages[which]
                refreshDynamicText(view)
            }
            .setNegativeButton(R.string.action_done, null)
            .show()
    }

    /** Built-in situations plus any the learner wrote — same picker shape as personality. */
    private fun showScenarioDialog(view: View) {
        showChoiceDialog(
            titleRes = R.string.home_scenario_row_title,
            hintRes = R.string.home_scenario_picker_hint,
            iconRes = R.drawable.ic_book,
            addLabelRes = R.string.home_scenario_add_custom,
            presets = Scenario.entries.map {
                ChoiceWithCustomAdapter.Preset(it.id, getString(it.titleRes))
            },
            savedItems = { settingsRepository.savedCustomScenarios },
            selectedPresetKey = {
                selectedScenario.id.takeIf { settingsRepository.activeCustomScenario.isBlank() }
            },
            selectedSavedText = { settingsRepository.activeCustomScenario.takeIf { it.isNotBlank() } },
            onSelectPreset = { id ->
                selectedScenario = Scenario.fromId(id)
                settingsRepository.lastScenario = selectedScenario
                // Picking a built-in is how you get back off a custom one.
                settingsRepository.activeCustomScenario = ""
                refreshDynamicText(view)
            },
            onSelectSaved = { text ->
                settingsRepository.activeCustomScenario = text
                refreshDynamicText(view)
            },
            onDeleteSaved = { text, onDeleted -> confirmDeleteScenario(view, text, onDeleted) },
            onAddNew = { showCustomScenarioDialog(view) }
        )
    }

    private fun confirmDeleteScenario(view: View, text: String, onDeleted: () -> Unit) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_scenario_delete_confirm_title)
            .setMessage(getString(R.string.home_scenario_delete_confirm_message_format, text))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                settingsRepository.removeCustomScenario(text)
                refreshDynamicText(view)
                onDeleted()
            }
            .show()
    }

    /**
     * Free-text scenario editor — the situation the tutor roleplays.
     * Saving adds it to the library and selects it; cancelling or saving
     * it blank leaves the current selection untouched.
     */
    private fun showCustomScenarioDialog(view: View) {
        val input = EditText(requireContext()).apply {
            styleAsGrowingField()
            setText(settingsRepository.activeCustomScenario)
            setSelection(text.length)
            hint = getString(R.string.home_scenario_custom_hint)
            setSingleLine(false)
            // Grows with what is typed (up to a screenful, then scrolls) — a persona or a situation can run to a few paragraphs.
            maxLines = 10
            filters = arrayOf(InputFilter.LengthFilter(SettingsRepository.MAX_CUSTOM_PERSONALITY_CHARS))
        }
        val container = customTextForm(input)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_scenario_custom_title)
            .setMessage(R.string.home_scenario_custom_message)
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val typed = input.text?.toString().orEmpty()
                if (typed.isBlank()) {
                    Toast.makeText(requireContext(), R.string.home_scenario_custom_empty, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                // Select the stored (normalized) string, not what was
                // typed — they must match for the saved row to show as
                // selected. Same reasoning as the personality editor.
                settingsRepository.activeCustomScenario = settingsRepository.addCustomScenario(typed)
                refreshDynamicText(view)
            }
            .show()
    }

    /**
     * "Auto" (`null`) plus every provider that can run a call's
     * conversation. Picking a provider here pins the call to it — no
     * more guessing which of several configured services actually
     * answered. Providers missing a key or a chosen model are still
     * selectable (so the user can pin one ahead of finishing setup) but
     * labelled as unavailable, matching how the dialog looks before a
     * key/model exists for any other picker in this app.
     */
    private fun showAiServiceDialog(view: View) {
        val options: List<ApiProvider?> = listOf(null) + chatProviders
        val current = options.indexOf(settingsRepository.preferredChatProvider).coerceAtLeast(0)
        val autoLabel = resolveAutoProvider()?.let { getString(it.labelRes) }
            ?: getString(R.string.home_ai_service_not_configured)

        val labels = options.map { provider ->
            when {
                provider == null -> getString(R.string.home_ai_service_option_auto_format, autoLabel)
                apiKeyStore.getAllKeys(provider).isNotEmpty() && apiKeyStore.getModel(provider) != null ->
                    getString(provider.labelRes)
                else -> getString(R.string.home_ai_service_option_unavailable_format, getString(provider.labelRes))
            }
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_ai_service_dialog_title)
            .setSingleChoiceItems(labels.toTypedArray(), current) { _, which ->
                settingsRepository.preferredChatProvider = options[which]
                refreshDynamicText(view)
            }
            .setNegativeButton(R.string.action_done, null)
            .show()
    }

    private fun bindCallButton(view: View) {
        val soundButton = view.findViewById<CallSoundButton>(R.id.callSoundButton)
        val callButton = view.findViewById<ImageView>(R.id.callButton)

        // The halo speeding up was the only feedback a press gave — the
        // orb itself stayed put, so a tap read as "did that register?".
        // Press it in (scale + dim) for as long as the finger is down.
        callButton.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    soundButton.setActive(true)
                    animateCallButtonPress(view, pressed = true)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    soundButton.setActive(false)
                    animateCallButtonPress(view, pressed = false)
                }
            }
            false
        }

        callButton.setOnClickListener { startCallAfterKeyCheck() }
    }

    /**
     * Press-in / release for the call orb. Down is quick so it lands
     * under the finger; release is slower with an overshoot so the orb
     * springs back the way a physical button would.
     */
    private fun animateCallButtonPress(view: View, pressed: Boolean) {
        val scale = if (pressed) CALL_BUTTON_PRESSED_SCALE else 1f
        view.animate().cancel()
        view.animate()
            .scaleX(scale)
            .scaleY(scale)
            .alpha(if (pressed) CALL_BUTTON_PRESSED_ALPHA else 1f)
            .setDuration(if (pressed) 90L else 220L)
            .setInterpolator(
                if (pressed) DecelerateInterpolator() else OvershootInterpolator(2.2f)
            )
            .start()
    }

    /**
     * The call used to always start regardless of whether any AI
     * provider key was even configured — this checks that a key exists
     * AND actually works (the same health check Settings' "Check
     * connection" uses) before handing off to CallActivity. Which
     * provider is tried is now explicit: [SettingsRepository.preferredChatProvider]
     * when the user pinned one on the "AI service" row, otherwise the
     * same auto priority order as before (OpenRouter, then Groq, then
     * Gemini — see [resolveAutoProvider]).
     */
    private fun startCallAfterKeyCheck() {
        if (connectionCheckJob?.isActive == true) return
        val preferred = settingsRepository.preferredChatProvider
        val candidate = preferred ?: resolveAutoProvider()

        if (candidate == null) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.home_call_no_key_title)
                .setMessage(R.string.home_call_no_key_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.home_call_open_settings) { _, _ ->
                    (activity as? MainActivity)?.openSettingsTab()
                }
                .show()
            return
        }

        // The user pinned a specific service but it has no key right
        // now — a different message from "nothing at all is
        // configured": the fix here is "add a key for THIS provider" or
        // "switch the AI service row back to Auto", not "add any key".
        if (preferred != null && apiKeyStore.getAllKeys(preferred).isEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.home_call_no_key_title)
                .setMessage(getString(R.string.home_call_provider_no_key_format, getString(preferred.labelRes)))
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.home_call_open_settings) { _, _ ->
                    (activity as? MainActivity)?.openSettingsTab()
                }
                .show()
            return
        }

        // A call needs two more things beyond a chat provider, and
        // neither is optional: Groq is the only provider this app talks
        // to that transcribes speech at all (see GroqWhisperClient), so
        // recording needs a Groq key even when the conversation itself
        // runs on OpenRouter or Gemini — and Fish Audio is the only
        // voice, so nothing plays back at all without it either. Both
        // used to be silently ignored because the call never actually
        // called anything.
        val missing = buildList {
            if (apiKeyStore.getAllKeys(ApiProvider.GROQ).isEmpty()) add(getString(R.string.provider_groq))
            if (settingsRepository.ttsService == TtsService.FISH_AUDIO &&
                apiKeyStore.getAllKeys(ApiProvider.FISH_AUDIO).isEmpty()
            ) add(getString(R.string.provider_fish_audio))
            if (settingsRepository.ttsService == TtsService.ELEVENLABS &&
                apiKeyStore.getAllKeys(ApiProvider.ELEVENLABS).isEmpty()
            ) add(getString(R.string.provider_elevenlabs))
        }
        if (missing.isNotEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.home_call_no_key_title)
                .setMessage(getString(R.string.home_call_missing_voice_keys_format, missing.joinToString(", ")))
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.home_call_open_settings) { _, _ ->
                    (activity as? MainActivity)?.openSettingsTab()
                }
                .show()
            return
        }

        if (apiKeyStore.getModel(candidate) == null) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.home_call_no_key_title)
                .setMessage(getString(R.string.home_call_missing_model_format, getString(candidate.labelRes)))
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.home_call_open_settings) { _, _ ->
                    (activity as? MainActivity)?.openSettingsTab()
                }
                .show()
            return
        }

        val connectContent = layoutInflater.inflate(R.layout.dialog_call_connecting, null)
        connectContent.findViewById<TextView>(R.id.callConnectStatus).text =
            getString(R.string.home_call_connect_trying_format, getString(candidate.labelRes))
        val connectDialog = MaterialAlertDialogBuilder(requireContext())
            .setView(connectContent)
            .create()
        connectDialog.setCanceledOnTouchOutside(false)
        connectContent.findViewById<TextView>(R.id.callConnectCancel).setOnClickListener {
            connectionCheckJob?.cancel()
            connectDialog.dismiss()
        }
        connectDialog.show()
        connectDialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            val density = resources.displayMetrics.density
            val cardWidth = (320 * density).toInt().coerceAtMost(resources.displayMetrics.widthPixels - (32 * density).toInt())
            setLayout(cardWidth, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.5f)
        }
        connectContent.alpha = 0f
        connectContent.scaleX = 0.98f
        connectContent.scaleY = 0.98f
        connectContent.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220L).start()

        connectionCheckJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val keys = apiKeyStore.getAllKeys(candidate)
                val result = AiHealthChecker.checkAnyKey(candidate, keys, apiKeyStore.getModel(candidate))
                if (!isActive || view == null) return@launch
                when (result) {
                    is AiHealthChecker.CheckResult.Ok -> {
                        val model = apiKeyStore.getModel(candidate)
                        val key = apiKeyStore.getAllKeys(candidate).firstOrNull()
                        if (key.isNullOrBlank() || model.isNullOrBlank()) {
                            connectDialog.dismiss()
                            showCallConnectionFailure(candidate, "No key/model configured")
                            return@launch
                        }
                        val context = buildPreflightPromptContext()
                        val opening = ChatTurnClient.send(
                            provider = candidate,
                            key = key,
                            model = model,
                            systemPrompt = CallPrompts.buildSystemPrompt(context, isAssessmentCall = context.teacherModeEnabled && settingsRepository.currentCefrEstimate == null, flags = CallTurnFlags()),
                            history = emptyList<ChatTurn>(),
                            userText = CallPrompts.OPENING_TOKEN
                        )
                        if (!isActive || view == null) return@launch
                        when (opening) {
                            is ChatTurnClient.ChatTurnResult.Ok -> {
                                connectDialog.dismiss()
                                launchCall(candidate, opening.text)
                            }
                            is ChatTurnClient.ChatTurnResult.Failed -> {
                                connectDialog.dismiss()
                                showCallConnectionFailure(candidate, opening.reason)
                            }
                        }
                    }
                    is AiHealthChecker.CheckResult.Failed -> {
                        connectDialog.dismiss()
                        // A region block isn't a key problem, so saying "your
                        // key didn't pass its check" here would send the user
                        // to replace a key that works fine.
                        val title = if (result.likelyRegionBlock) {
                            R.string.settings_api_region_block_title
                        } else {
                            R.string.home_call_key_failed_title
                        }
                        val message = if (result.likelyRegionBlock) {
                            getString(
                                R.string.settings_api_region_block_message_format,
                                getString(candidate.labelRes),
                                result.reason
                            )
                        } else {
                            getString(
                                R.string.home_call_key_failed_message_format,
                                getString(candidate.labelRes),
                                result.reason
                            )
                        }
                        MaterialAlertDialogBuilder(requireContext())
                            .setTitle(title)
                            .setMessage(message)
                            .setNegativeButton(R.string.action_cancel, null)
                            .setPositiveButton(R.string.home_call_open_settings) { _, _ ->
                                (activity as? MainActivity)?.openSettingsTab()
                            }
                            .show()
                    }
                }
            } finally {
                connectDialog.dismiss()
                if (connectionCheckJob?.isActive == false) connectionCheckJob = null
            }
        }
    }

    private fun buildPreflightPromptContext(): CallPromptContext {
        val customScenario = settingsRepository.activeCustomScenario
        return CallPromptContext(
            targetName = getString(settingsRepository.targetLanguage.displayNameRes),
            explanationName = getString(settingsRepository.explanationLanguage.displayNameRes),
            sameLanguage = settingsRepository.explanationLanguage.code == settingsRepository.targetLanguage.code,
            declaredLevelName = getString(settingsRepository.level.displayNameRes),
            scenarioName = customScenario.takeIf { it.isNotBlank() } ?: getString(selectedScenario.titleRes),
            teacherModeEnabled = settingsRepository.teacherModeEnabled,
            tutorPersonality = settingsRepository.tutorPersonality,
            customTutorPersonality = settingsRepository.customTutorPersonality,
            correctionStyle = settingsRepository.correctionStyle,
            liveHintsEnabled = settingsRepository.liveHintsEnabled,
            speakingPlan = SpeakingLimits.of(SpeakingExamPlan.FULL, timed = false)
        )
    }

    private fun showCallConnectionFailure(provider: ApiProvider, reason: String) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.home_call_key_failed_title)
            .setMessage(getString(R.string.home_call_key_failed_message_format, getString(provider.labelRes), reason))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.home_call_open_settings) { _, _ ->
                (activity as? MainActivity)?.openSettingsTab()
            }
            .show()
    }

    private fun launchCall(chatProvider: ApiProvider, openingReply: String) {
        val intent = Intent(requireContext(), CallActivity::class.java)
            .putExtra(CallActivity.EXTRA_SCENARIO_ID, selectedScenario.id)
            .putExtra(CallActivity.EXTRA_CUSTOM_SCENARIO, settingsRepository.activeCustomScenario)
            .putExtra(CallActivity.EXTRA_CHAT_PROVIDER, chatProvider.name)
            .putExtra(CallActivity.EXTRA_OPENING_REPLY, openingReply)
        startActivity(intent)
    }

    private companion object {
        /** How much of a custom persona the row shows before eliding it. */
        const val PERSONALITY_PREVIEW_CHARS = 22

        /** Deep enough to feel like a press, shallow enough not to wobble the halo it sits in. */
        const val CALL_BUTTON_PRESSED_SCALE = 0.92f
        const val CALL_BUTTON_PRESSED_ALPHA = 0.85f
    }
}
