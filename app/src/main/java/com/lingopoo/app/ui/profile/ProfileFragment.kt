package com.lingopoo.app.ui.profile

import android.content.Intent
import android.media.MediaPlayer
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import com.lingopoo.app.R
import com.lingopoo.app.data.ApiKeyStore
import com.lingopoo.app.data.ApiProvider
import com.lingopoo.app.data.AppLanguage
import com.lingopoo.app.data.SettingsRepository
import com.lingopoo.app.data.applyAppLanguage
import com.lingopoo.app.data.network.FishAudioClient
import com.lingopoo.app.data.network.SystemTtsClient
import com.lingopoo.app.model.AccentTheme
import com.lingopoo.app.model.AppBackground
import com.lingopoo.app.model.CefrLevel
import com.lingopoo.app.model.ExplanationLanguage
import com.lingopoo.app.model.TargetLanguage
import com.lingopoo.app.model.TutorVoice
import com.lingopoo.app.avatar.AvatarActivity
import com.lingopoo.app.ui.common.applyAppBackground
import com.lingopoo.app.ui.common.applyTopInsetOnly
import com.lingopoo.app.ui.settings.VoiceOptionAdapter
import com.lingopoo.app.ui.settings.SonicVoiceOptionAdapter
import kotlinx.coroutines.launch

/**
 * The learner's own profile: interface language, the language/level being
 * practiced, tutor voice, captions/haptics, and the avatar editor. Split
 * out of what used to be SettingsFragment — Settings itself is now only
 * API keys + About, this tab owns everything about the learner.
 */
class ProfileFragment : Fragment(R.layout.fragment_profile) {

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var apiKeyStore: ApiKeyStore
    private var previewPlayer: MediaPlayer? = null
    private var previewingVoiceId: String? = null
    private var voicePreviewAdapter: VoiceOptionAdapter? = null
    private var sonicVoicePreviewAdapter: SonicVoiceOptionAdapter? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        settingsRepository = SettingsRepository(requireContext())
        apiKeyStore = ApiKeyStore(requireContext())

        applyTopInsetOnly(view.findViewById(R.id.profileContent))

        bindLearningSection(view)
        bindVoiceSection(view)
        bindAvatarSection(view)

        refreshAll(view)
    }

    override fun onResume() {
        super.onResume()
        // The current estimated level may have changed after a call
        // finished while this tab was hidden.
        view?.let(::refreshCurrentLevelRow)
    }

    override fun onDestroyView() {
        previewPlayer?.release()
        previewPlayer = null
        previewingVoiceId = null
        voicePreviewAdapter = null
        sonicVoicePreviewAdapter = null
        super.onDestroyView()
    }

    private fun refreshAll(view: View) {
        refreshLearningRows(view)
        refreshSwitches(view)
    }

    // ---- Learning ------------------------------------------------------

    private fun bindLearningSection(view: View) {
        view.findViewById<View>(R.id.rowInterfaceLanguage).setOnClickListener {
            showInterfaceLanguageDialog()
        }
        view.findViewById<View>(R.id.rowTargetLanguage).setOnClickListener {
            showTargetLanguageDialog(view)
        }
        view.findViewById<View>(R.id.rowExplanationLanguage).setOnClickListener {
            showExplanationLanguageDialog(view)
        }
        view.findViewById<View>(R.id.rowLevel).setOnClickListener {
            showLevelDialog(view)
        }
    }

    private fun refreshLearningRows(view: View) {
        view.findViewById<TextView>(R.id.interfaceLanguageValue).text =
            when (settingsRepository.appLanguage) {
                AppLanguage.SYSTEM -> getString(R.string.interface_language_system)
                AppLanguage.RUSSIAN -> getString(R.string.interface_language_name_ru)
                AppLanguage.ENGLISH -> getString(R.string.interface_language_name_en)
                AppLanguage.THAI -> getString(R.string.interface_language_name_th)
                AppLanguage.INDONESIAN -> getString(R.string.interface_language_name_id)
                AppLanguage.MALAY -> getString(R.string.interface_language_name_ms)
            }

        val target = settingsRepository.targetLanguage
        view.findViewById<TextView>(R.id.targetLanguageValue).text =
            "${target.flag} ${getString(target.displayNameRes)}"

        view.findViewById<TextView>(R.id.explanationLanguageValue).text =
            getString(settingsRepository.explanationLanguage.displayNameRes)

        view.findViewById<TextView>(R.id.levelValue).text =
            getString(settingsRepository.level.displayNameRes)

        refreshCurrentLevelRow(view)
    }

    /**
     * Read-only — never a click target, never editable here. Shows
     * [SettingsRepository.currentCefrEstimate], the AI's own latest
     * estimate of the learner's ability, kept visually and conceptually
     * separate from [rowLevel] (the learner's own hand-picked target)
     * right above it.
     */
    private fun refreshCurrentLevelRow(view: View) {
        val estimate = settingsRepository.currentCefrEstimate
        view.findViewById<TextView>(R.id.currentLevelValue).text = if (estimate == null) {
            getString(R.string.settings_current_level_not_assessed)
        } else {
            // .name, not displayNameRes — CEFR code only ("B2"), never
            // the descriptive word ("Upper-Intermediate") that "Your
            // level" above it shows; that distinction is the whole point
            // of the two rows being visually different.
            val levelLabel = estimate.level.name
            val ielts = estimate.ieltsEquivalent
            if (ielts != null) {
                getString(R.string.settings_current_level_format_ielts, levelLabel, String.format(java.util.Locale.US, "%.1f", ielts))
            } else {
                levelLabel
            }
        }
    }

    /** The learner's self-assessed current CEFR level (A1-C2) — see [CefrLevel]'s doc for why this replaced the old three-button Beginner/Intermediate/Advanced segmented control. */
    private fun showLevelDialog(view: View) {
        val levels = CefrLevel.entries
        val current = levels.indexOf(settingsRepository.level).coerceAtLeast(0)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.settings_level)
            .setSingleChoiceItems(
                levels.map { getString(it.displayNameRes) }.toTypedArray(),
                current
            ) { _, which ->
                settingsRepository.level = levels[which]
                refreshLearningRows(view)
            }
            .setNegativeButton(R.string.action_done, null)
            .show()
    }

    private fun showInterfaceLanguageDialog() {
        val options = listOf(
            AppLanguage.SYSTEM to getString(R.string.interface_language_system),
            AppLanguage.RUSSIAN to getString(R.string.interface_language_name_ru),
            AppLanguage.ENGLISH to getString(R.string.interface_language_name_en),
            AppLanguage.THAI to getString(R.string.interface_language_name_th),
            AppLanguage.INDONESIAN to getString(R.string.interface_language_name_id),
            AppLanguage.MALAY to getString(R.string.interface_language_name_ms)
        )
        val current = options.indexOfFirst { it.first == settingsRepository.appLanguage }.coerceAtLeast(0)

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.settings_interface_language)
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), current) { dialog, which ->
                val chosen = options[which].first
                settingsRepository.appLanguage = chosen
                applyAppLanguage(chosen)
                // The one picker that still closes on selection: changing
                // the interface language recreates the Activity, which
                // tears this dialog down anyway — leaving it "open" would
                // just mean leaking a window onto a dead Activity.
                dialog.dismiss()
                requireActivity().recreate()
            }
            .setNegativeButton(R.string.action_cancel, null)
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
                refreshLearningRows(view)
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
                refreshLearningRows(view)
            }
            .setNegativeButton(R.string.action_done, null)
            .show()
    }

    // ---- Voice & call ----------------------------------------------------

    private fun bindVoiceSection(view: View) {
        view.findViewById<View>(R.id.rowVoice).setOnClickListener { showVoiceDialog(view, VoiceService.FISH) }
        view.findViewById<View>(R.id.rowElevenLabsVoice).setOnClickListener { showVoiceDialog(view, VoiceService.ELEVEN) }
        view.findViewById<View>(R.id.rowSonicTtsVoice).setOnClickListener { showSonicTtsVoiceDialog(view) }

        view.findViewById<SwitchMaterial>(R.id.switchCaptions).setOnCheckedChangeListener { _, checked ->
            settingsRepository.captionsEnabled = checked
        }
        view.findViewById<SwitchMaterial>(R.id.switchHaptics).setOnCheckedChangeListener { _, checked ->
            settingsRepository.hapticsEnabled = checked
        }

        refreshVoiceValue(view)
        refreshSonicTtsVoiceValue(view)
    }

    private fun refreshSwitches(view: View) {
        view.findViewById<SwitchMaterial>(R.id.switchCaptions).isChecked = settingsRepository.captionsEnabled
        view.findViewById<SwitchMaterial>(R.id.switchHaptics).isChecked = settingsRepository.hapticsEnabled
    }

    private fun refreshVoiceValue(view: View) {
        view.findViewById<TextView>(R.id.voiceValue).text = settingsRepository.resolvedTutorVoice().name
        view.findViewById<TextView>(R.id.elevenLabsVoiceValue).text = settingsRepository.elevenLabsVoices.resolved().name
    }

    /**
     * A custom dialog (not [MaterialAlertDialogBuilder.setSingleChoiceItems])
     * because each row needs its own play button to preview the voice —
     * a plain choice list has no room for that. Preview downloads that
     * voice's own existing demo clip from Fish Audio (no TTS credits
     * spent — see [FishAudioClient]) using whichever Fish Audio key/
     * backups are configured in Settings.
     *
     * Lists the curated catalog plus any voices added by hand, and ends
     * with a row to add another — see [SettingsRepository.customVoices].
     */
    private fun refreshSonicTtsVoiceValue(view: View) {
        val value = view.findViewById<TextView>(R.id.sonicTtsVoiceValue)
        val selected = settingsRepository.sonicTtsVoiceId
        value.text = if (selected.isNullOrBlank()) {
            getString(R.string.settings_sonic_tts_voice_default)
        } else {
            selected
        }
    }

    private fun showSonicTtsVoiceDialog(view: View) {
        viewLifecycleOwner.lifecycleScope.launch {
            val voices = SystemTtsClient.getSonicVoices(requireContext())
            if (voices.isEmpty()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.settings_sonic_tts_voice_title)
                    .setMessage(R.string.settings_sonic_tts_voice_unavailable)
                    .setPositiveButton(R.string.action_done, null)
                    .show()
                return@launch
            }

            val dialogView = LayoutInflater.from(requireContext())
                .inflate(R.layout.dialog_sonic_tts_voice_picker, null)
            val recyclerView = dialogView.findViewById<RecyclerView>(R.id.sonicTtsVoiceRecyclerView)
            recyclerView.layoutManager = LinearLayoutManager(requireContext())

            lateinit var dialog: androidx.appcompat.app.AlertDialog
            lateinit var adapter: SonicVoiceOptionAdapter

            adapter = SonicVoiceOptionAdapter(
                selectedId = settingsRepository.sonicTtsVoiceId,
                onSelect = { voice ->
                    settingsRepository.sonicTtsVoiceId = voice.id
                    adapter.setSelected(voice.id)
                    refreshSonicTtsVoiceValue(view)
                },
                onPreview = { voice -> previewSonicVoice(voice, adapter) },
                onStopPreview = { stopPreview() }
            )
            adapter.submit(voices)
            recyclerView.adapter = adapter
            sonicVoicePreviewAdapter = adapter

            dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_sonic_tts_voice_title)
                .setView(dialogView)
                .setPositiveButton(R.string.action_done, null)
                .create()
            dialog.setCanceledOnTouchOutside(false)
            dialog.setCancelable(false)
            dialog.setOnDismissListener {
                stopPreview()
                sonicVoicePreviewAdapter = null
            }
            dialog.show()
        }
    }

    private fun previewSonicVoice(
        voice: SystemTtsClient.SonicVoice,
        adapter: SonicVoiceOptionAdapter
    ) {
        if (!SystemTtsClient.isAvailable(requireContext())) {
            Toast.makeText(
                requireContext(),
                R.string.home_tts_service_sonic_unavailable,
                Toast.LENGTH_LONG
            ).show()
            return
        }

        stopPreview()
        Toast.makeText(requireContext(), R.string.settings_voice_preview_playing, Toast.LENGTH_SHORT).show()
        viewLifecycleOwner.lifecycleScope.launch {
            val result = SystemTtsClient.synthesizeSpeech(
                context = requireContext(),
                languageCode = "en",
                text = "Hello! This is a preview of this SonicTTS voice.",
                voiceName = voice.id
            )
            when (result) {
                is SystemTtsClient.SynthesisResult.Ok -> playSonicPreviewFile(result.file, voice.id, adapter)
                is SystemTtsClient.SynthesisResult.Failed -> {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.settings_voice_preview_failed_format, result.reason),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun playSonicPreviewFile(
        file: java.io.File,
        voiceId: String,
        adapter: SonicVoiceOptionAdapter
    ) {
        previewPlayer?.release()
        previewingVoiceId = voiceId
        adapter.setPlaying(voiceId)
        previewPlayer = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            setOnPreparedListener {
                try {
                    it.start()
                } catch (e: Exception) {
                    it.release()
                    previewPlayer = null
                    previewingVoiceId = null
                    voicePreviewAdapter?.setPlaying(null)
                    Toast.makeText(requireContext(), "Could not play voice preview: ${e.message ?: "unsupported audio"}", Toast.LENGTH_LONG).show()
                }
            }
            setOnCompletionListener {
                it.release()
                previewPlayer = null
                previewingVoiceId = null
                adapter.setPlaying(null)
            }
            setOnErrorListener { mp, _, _ ->
                mp.release()
                previewPlayer = null
                previewingVoiceId = null
                adapter.setPlaying(null)
                true
            }
            prepareAsync()
        }
    }

    /** The cloud speech services whose voices the learner picks from a list (SonicTTS has its own picker). */
    private enum class VoiceService { FISH, ELEVEN }

    private fun voiceBook(service: VoiceService) = if (service == VoiceService.FISH) settingsRepository.fishVoices else settingsRepository.elevenLabsVoices

    private fun showVoiceDialog(view: View, service: VoiceService) {
        val book = voiceBook(service)
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_voice_picker, null)
        val recyclerView = dialogView.findViewById<RecyclerView>(R.id.voiceOptionsRecyclerView)
        if (service == VoiceService.ELEVEN) dialogView.findViewById<TextView>(R.id.voicePickerHint).setText(R.string.settings_elevenlabs_voice_preview_hint)
        recyclerView.layoutManager = LinearLayoutManager(requireContext())

        lateinit var dialog: androidx.appcompat.app.AlertDialog
        lateinit var adapter: VoiceOptionAdapter

        fun refreshVoices() {
            adapter.submit(book.voices)
            adapter.setSelected(book.selectedId)
        }

        adapter = VoiceOptionAdapter(
            selectedId = book.selectedId,
            onSelect = { voice ->
                book.selectedId = voice.id
                adapter.setSelected(voice.id)
                refreshVoiceValue(view)
            },
            onPreview = { voice -> previewVoice(voice, service) },
            onStopPreview = { stopPreview() },
            onEdit = { voice ->
                stopPreview()
                dialog.dismiss()
                showVoiceEditorDialog(view, voice, service)
            },
            onDelete = { voice ->
                confirmDeleteVoice(view, voice, service) { refreshVoices() }
            },
            onAddCustom = {
                // A preview from this dialog shouldn't keep playing over
                // the editor dialog that replaces it.
                stopPreview()
                dialog.dismiss()
                showVoiceEditorDialog(view, existing = null, service = service)
            }
        )
        recyclerView.adapter = adapter
        refreshVoices()
        voicePreviewAdapter = adapter

        dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (service == VoiceService.FISH) R.string.settings_tutor_voice else R.string.settings_elevenlabs_voice)
            .setView(dialogView)
            .setNegativeButton(R.string.action_done, null)
            .create()
        // Leaving the dialog (Done, outside tap, back press) shouldn't
        // leave a preview quietly playing with no way left to stop it.
        dialog.setOnDismissListener {
            stopPreview()
            voicePreviewAdapter = null
        sonicVoicePreviewAdapter = null
        }
        dialog.show()
    }

    /**
     * One editor for both adding and editing — the fields are identical,
     * and [existing] being null is the only difference. A voice is its
     * Fish Audio `reference_id` (the id in its fish.audio URL), a name,
     * and an optional short language tag.
     *
     * Nothing is fetched to validate the id here; the first real check is
     * the preview, which is also where a wrong id is most obvious (it
     * simply won't play).
     */
    private fun showVoiceEditorDialog(view: View, existing: TutorVoice?, service: VoiceService) {
        val book = voiceBook(service)
        val dialogView = LayoutInflater.from(requireContext())
            .inflate(R.layout.dialog_add_voice, null)
        val idInput = dialogView.findViewById<EditText>(R.id.voiceIdInput)
        val nameInput = dialogView.findViewById<EditText>(R.id.voiceNameInput)
        val languageInput = dialogView.findViewById<EditText>(R.id.voiceLanguageInput)
        if (service == VoiceService.ELEVEN) {
            dialogView.findViewById<TextView>(R.id.voiceAddMessage).setText(R.string.settings_elevenlabs_voice_add_message)
            idInput.setHint(R.string.settings_elevenlabs_voice_add_id_hint)
        }

        if (existing != null) {
            idInput.setText(existing.id)
            nameInput.setText(existing.name)
            languageInput.setText(existing.language)
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (existing == null) R.string.settings_voice_add_custom else R.string.settings_voice_edit_title)
            .setView(dialogView)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val id = idInput.text?.toString().orEmpty()
                val name = nameInput.text?.toString().orEmpty()
                val language = languageInput.text?.toString().orEmpty()

                val saved = if (existing == null) {
                    book.add(id, name, language)
                } else {
                    book.update(existing.id, id, name, language)
                }

                if (saved == null) {
                    // Both add and update return null for blank fields and
                    // for an id that collides with another voice — worth
                    // saying out loud rather than silently doing nothing.
                    val message = if (id.isBlank() || name.isBlank()) {
                        R.string.settings_voice_add_incomplete
                    } else {
                        R.string.settings_voice_add_duplicate
                    }
                    Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
                } else {
                    // A newly added voice becomes the selected one; editing
                    // an existing voice leaves the selection where it was
                    // (updateVoice already followed it across an id change).
                    if (existing == null) book.selectedId = saved.id
                    refreshVoiceValue(view)
                }
                // Either way, go back to the picker the user came from.
                showVoiceDialog(view, service)
            }
            .show()
    }

    /**
     * [SettingsRepository.removeVoice] refuses to delete the last voice —
     * a call has to synthesize with something — so that case is reported
     * rather than silently ignored.
     */
    private fun confirmDeleteVoice(view: View, voice: TutorVoice, service: VoiceService, onDeleted: () -> Unit) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.settings_voice_delete_confirm_title)
            .setMessage(getString(R.string.settings_voice_delete_confirm_message_format, voice.name))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                if (voiceBook(service).remove(voice.id)) {
                    refreshVoiceValue(view)
                    onDeleted()
                } else {
                    Toast.makeText(requireContext(), R.string.settings_voice_delete_last, Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun previewVoice(voice: TutorVoice, service: VoiceService) {
        if (service == VoiceService.ELEVEN) {
            // No key needed for a voice from the public Voice Library — the sample is published; only the account's own voices ask for one.
            stopPreview()
            Toast.makeText(requireContext(), R.string.settings_voice_preview_playing, Toast.LENGTH_SHORT).show()
            val sampleLine = if (voice.language.trim().startsWith("ru", ignoreCase = true)) "Привет! Это пример голоса ElevenLabs." else "Hello! This is a preview of this ElevenLabs voice."
            viewLifecycleOwner.lifecycleScope.launch {
                when (val result = com.lingopoo.app.data.network.ElevenLabsClient.fetchVoiceSample(
                    requireContext(), apiKeyStore.getAllKeys(ApiProvider.ELEVENLABS), voice.id, sampleLine
                )) {
                    is com.lingopoo.app.data.network.ElevenLabsClient.PreviewResult.Ok -> {
                        when {
                            result.url != null -> playPreviewUrl(result.url, voice.id)
                            result.file != null -> playPreviewFile(result.file, voice.id)
                            else -> Toast.makeText(requireContext(), "ElevenLabs returned no playable preview", Toast.LENGTH_LONG).show()
                        }
                    }
                    is com.lingopoo.app.data.network.ElevenLabsClient.PreviewResult.Failed -> if (view != null) {
                        Toast.makeText(requireContext(), getString(R.string.settings_voice_preview_failed_format, result.reason), Toast.LENGTH_LONG).show()
                    }
                }
            }
            return
        }
        // A public voice's sample needs no key at all; the key is only tried for a private voice.
        val key = apiKeyStore.getAllKeys(ApiProvider.FISH_AUDIO).firstOrNull()

        // Only one preview plays at a time — starting a new one always
        // stops whichever row was mid-playback first.
        stopPreview()

        Toast.makeText(requireContext(), R.string.settings_voice_preview_playing, Toast.LENGTH_SHORT).show()
        viewLifecycleOwner.lifecycleScope.launch {
            val result = FishAudioClient.fetchVoiceSample(requireContext(), key, voice.id)
            when (result) {
                is FishAudioClient.PreviewResult.Ok -> playPreviewFile(result.file, voice.id)
                is FishAudioClient.PreviewResult.Failed -> {
                    if (view != null) {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.settings_voice_preview_failed_format, result.reason),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    /**
     * Swaps the row's play icon to "||" (matching voicetts) for exactly
     * as long as that voice's sample is actually audible, and the same
     * button doubles as the stop control while it's shown — see
     * [VoiceOptionAdapter].
     */
    private fun playPreviewFile(file: java.io.File, voiceId: String) {
        playPreviewSource(file.absolutePath, voiceId)
    }

    private fun playPreviewUrl(url: String, voiceId: String) {
        playPreviewSource(url, voiceId)
    }

    private fun playPreviewSource(source: String, voiceId: String) {
        previewPlayer?.release()
        previewingVoiceId = voiceId
        voicePreviewAdapter?.setPlaying(voiceId)
        previewPlayer = MediaPlayer().apply {
            setDataSource(source)
            setOnPreparedListener {
                try {
                    it.start()
                } catch (e: Exception) {
                    it.release()
                    previewPlayer = null
                    previewingVoiceId = null
                    voicePreviewAdapter?.setPlaying(null)
                    if (view != null) Toast.makeText(requireContext(), "Could not play voice preview: ${e.message ?: "unsupported audio"}", Toast.LENGTH_LONG).show()
                }
            }
            setOnCompletionListener {
                it.release()
                previewingVoiceId = null
                voicePreviewAdapter?.setPlaying(null)
            }
            setOnErrorListener { mp, what, extra ->
                mp.release()
                previewPlayer = null
                previewingVoiceId = null
                voicePreviewAdapter?.setPlaying(null)
                if (view != null) Toast.makeText(requireContext(), "Could not play voice preview (audio error $what/$extra)", Toast.LENGTH_LONG).show()
                true
            }
            try {
                prepareAsync()
            } catch (e: Exception) {
                release()
                previewPlayer = null
                previewingVoiceId = null
                voicePreviewAdapter?.setPlaying(null)
                Toast.makeText(requireContext(), "Could not prepare voice preview: ${e.message ?: "unsupported audio"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun stopPreview() {
        previewPlayer?.release()
        previewPlayer = null
        previewingVoiceId = null
        voicePreviewAdapter?.setPlaying(null)
        sonicVoicePreviewAdapter?.setPlaying(null)
    }

    // ---- Avatar ----------------------------------------------------------

    /** One entry point for the complete Avatar editor. The call reads the same persisted profile. */
    private fun bindAvatarSection(view: View) {
        view.findViewById<View>(R.id.rowAvatarPreview).setOnClickListener {
            startActivity(Intent(requireContext(), AvatarActivity::class.java))
        }
    }
}
