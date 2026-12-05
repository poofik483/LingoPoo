package com.linguacall.app.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.linguacall.app.BuildConfig
import com.linguacall.app.R
import com.linguacall.app.data.ApiKeyStore
import com.linguacall.app.data.ApiProvider
import com.linguacall.app.data.SettingsRepository
import com.linguacall.app.data.network.AiHealthChecker
import com.linguacall.app.model.AccentTheme
import com.linguacall.app.model.AppBackground
import com.linguacall.app.ui.common.applyAppBackground
import com.linguacall.app.data.network.ModelCatalogClient
import com.linguacall.app.data.network.RemoteModel
import com.linguacall.app.data.network.SupertonicModelManager
import com.linguacall.app.data.pool.TaskPool
import com.linguacall.app.data.pool.TaskPoolImporter
import com.linguacall.app.ui.common.applyTopInsetOnly
import kotlinx.coroutines.launch

/**
 * API keys and about-the-app info only — everything about the learner
 * (language/level, voice, avatar) now lives in [com.linguacall.app.ui.profile.ProfileFragment].
 * No live network calls happen from here except the explicit "Check
 * connection" action — see [ApiKeyStore]'s docs.
 */
class SettingsFragment : Fragment(R.layout.fragment_settings) {

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var apiKeyStore: ApiKeyStore

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        settingsRepository = SettingsRepository(requireContext())
        apiKeyStore = ApiKeyStore(requireContext())

        applyTopInsetOnly(view.findViewById(R.id.settingsContent))

        bindAppearanceSection(view)
        bindModelLogSection(view)
        bindApiKeysSection(view)
        bindSonicTtsSection(view)
        bindTaskPoolSection(view)
        bindAboutSection(view)
    }


    override fun onResume() {
        super.onResume()
        view?.let { bindSonicTtsSection(it) }
    }

    // ---- Appearance ------------------------------------------------------

    /**
     * One choice re-tints the call button, its halo and the avatar — see
     * [AccentTheme]. The two custom views read the setting themselves, so
     * nothing here has to push the change to them; they pick it up next
     * time they're attached.
     */
    private fun bindAppearanceSection(view: View) {
        refreshAccentThemeValue(view)
        refreshAppBackgroundValue(view)
        view.findViewById<View>(R.id.rowAppBackground).setOnClickListener {
            val options = AppBackground.entries
            val current = options.indexOf(settingsRepository.appBackground).coerceAtLeast(0)
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_app_background)
                .setSingleChoiceItems(
                    options.map { getString(it.labelRes) }.toTypedArray(),
                    current
                ) { dialog, which ->
                    settingsRepository.appBackground = options[which]
                    dialog.dismiss()
                    // Recreates every Activity by itself, which is exactly
                    // what re-resolves values/ vs values-night/ — and also
                    // registers the choice with the system so the next cold
                    // start doesn't flash the device's theme instead.
                    requireContext().applyAppBackground(options[which])
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        }
        view.findViewById<View>(R.id.rowAccentTheme).setOnClickListener {
            val themes = AccentTheme.entries
            val current = themes.indexOf(settingsRepository.accentTheme).coerceAtLeast(0)
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_accent_theme)
                .setSingleChoiceItems(
                    themes.map { getString(it.labelRes) }.toTypedArray(),
                    current
                ) { dialog, which ->
                    settingsRepository.accentTheme = themes[which]
                    dialog.dismiss()
                    // The accent lives in the Activity's theme (applied in
                    // onCreate), so already-created screens keep the old
                    // one until they're rebuilt — recreate() is what makes
                    // the change visible now instead of after a restart.
                    // Same reasoning as the interface-language picker, and
                    // the same reason this one picker closes on selection.
                    requireActivity().recreate()
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        }
    }

    private fun refreshAppBackgroundValue(view: View) {
        view.findViewById<TextView>(R.id.appBackgroundValue).text =
            getString(settingsRepository.appBackground.labelRes)
    }

    private fun refreshAccentThemeValue(view: View) {
        view.findViewById<TextView>(R.id.accentThemeValue).text =
            getString(settingsRepository.accentTheme.labelRes)
    }

    // ---- Task pool --------------------------------------------------------

    private val importTasksLauncher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runTaskImport { TaskPoolImporter.importFile(TaskPool.get(requireContext()), { requireContext().contentResolver.openInputStream(uri) ?: throw java.io.FileNotFoundException(uri.toString()) }, it) }
    }

    private fun bindTaskPoolSection(view: View) {
        val pool = TaskPool.get(requireContext())
        val status = view.findViewById<TextView>(R.id.taskPoolStatus)
        val reuse = view.findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.switchTaskPoolReuse)
        val unique = view.findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.switchTaskPoolUnique)

        fun refresh() {
            val totals = pool.totals()
            status.text = getString(R.string.settings_task_pool_status_format, totals.tasks, totals.active, totals.uses)
            reuse.isChecked = pool.enabled
            unique.isChecked = pool.uniqueOnly
            view.findViewById<View>(R.id.rowTaskPoolUnique).alpha = if (pool.enabled) 1f else 0.5f
        }
        refresh()
        taskPoolRefresh = ::refresh

        view.findViewById<View>(R.id.rowTaskPoolReuse).setOnClickListener { pool.enabled = !pool.enabled; refresh() }
        view.findViewById<View>(R.id.rowTaskPoolUnique).setOnClickListener {
            if (!pool.enabled) return@setOnClickListener
            pool.uniqueOnly = !pool.uniqueOnly
            refresh()
        }
        view.findViewById<View>(R.id.rowTaskPoolImportFile).setOnClickListener {
            // Exports from D1 are .sql or .json, but file managers label them text/plain or octet-stream: ask for anything.
            importTasksLauncher.launch(arrayOf("*/*"))
        }
        view.findViewById<View>(R.id.rowTaskPoolPullD1).setOnClickListener { showD1Dialog() }
        view.findViewById<View>(R.id.rowTaskPoolClear).setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_task_pool_clear_title)
                .setMessage(R.string.settings_task_pool_clear_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_confirm) { _, _ ->
                    pool.clear()
                    refresh()
                    Toast.makeText(requireContext(), R.string.settings_task_pool_cleared, Toast.LENGTH_SHORT).show()
                }
                .show()
        }
    }

    private var taskPoolRefresh: (() -> Unit)? = null

    /** Credentials for Cloudflare's D1 API, kept encrypted next to the provider keys. */
    private fun showD1Dialog() {
        val ctx = requireContext()
        val pad = (20 * resources.displayMetrics.density).toInt()
        fun field(hintRes: Int, secret: String, password: Boolean) = EditText(ctx).apply {
            setHint(hintRes)
            setText(apiKeyStore.getSecret(secret).orEmpty())
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                if (password) android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD else android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        val account = field(R.string.settings_task_pool_d1_account, SECRET_D1_ACCOUNT, false)
        val database = field(R.string.settings_task_pool_d1_database, SECRET_D1_DATABASE, false)
        val token = field(R.string.settings_task_pool_d1_token, SECRET_D1_TOKEN, true)
        val form = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(account); addView(database); addView(token)
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.settings_task_pool_d1_title)
            .setMessage(R.string.settings_task_pool_d1_message)
            .setView(form)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.settings_task_pool_d1_download) { _, _ ->
                val a = account.text.toString().trim()
                val d = database.text.toString().trim()
                val t = token.text.toString().trim()
                if (a.isEmpty() || d.isEmpty() || t.isEmpty()) {
                    Toast.makeText(ctx, R.string.settings_task_pool_d1_missing, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                apiKeyStore.setSecret(SECRET_D1_ACCOUNT, a)
                apiKeyStore.setSecret(SECRET_D1_DATABASE, d)
                apiKeyStore.setSecret(SECRET_D1_TOKEN, t)
                runTaskImport { progress -> TaskPoolImporter.pullFromD1(TaskPool.get(ctx), a, d, t, progress) }
            }
            .show()
    }

    /** Runs an import with a small progress dialog and reports the outcome. */
    private fun runTaskImport(work: suspend (onProgress: (Int) -> Unit) -> TaskPoolImporter.Result) {
        val ctx = requireContext()
        val message = TextView(ctx).apply {
            text = getString(R.string.settings_task_pool_importing, 0)
            setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.settings_task_pool_import_title)
            .setView(message)
            .setCancelable(false)
            .create()
        dialog.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = runCatching { work { count -> message.post { message.text = getString(R.string.settings_task_pool_importing, count) } } }
            dialog.dismiss()
            if (view == null) return@launch
            taskPoolRefresh?.invoke()
            val text = outcome.fold(
                onSuccess = { getString(R.string.settings_task_pool_import_done_format, it.imported, it.skipped) },
                onFailure = { getString(R.string.settings_task_pool_import_failed_format, it.message ?: it.javaClass.simpleName) }
            )
            MaterialAlertDialogBuilder(ctx).setMessage(text).setPositiveButton(R.string.action_done, null).show()
        }
    }

    // ---- SonicTTS model ---------------------------------------------------

    private fun bindSonicTtsSection(view: View) {
        val card = view.findViewById<View>(R.id.sonicTtsModelCard)
        val status = view.findViewById<TextView>(R.id.sonicTtsModelStatus)
        val action = view.findViewById<TextView>(R.id.sonicTtsModelAction)

        fun refresh() {
            val installed = SupertonicModelManager.isInstalled(requireContext())
            status.text = getString(
                if (installed) R.string.settings_sonic_tts_model_installed
                else R.string.settings_sonic_tts_model_not_installed
            )
            action.text = getString(
                if (installed) R.string.settings_sonic_tts_model_reinstall
                else R.string.settings_sonic_tts_model_download
            )
        }

        refresh()
        card.setOnClickListener {
            SonicDownloadDialog.show(requireContext(), viewLifecycleOwner.lifecycleScope, { view != null }) { refresh() }
        }
    }

    private fun showSonicTtsModelDownloadDialog(status: TextView, action: TextView) {
        val progress = android.widget.ProgressBar(requireContext(), null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        val sizeText = TextView(requireContext()).apply {
            text = getString(R.string.settings_sonic_tts_model_progress_format, "0", "?")
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
            textSize = 12f
        }
        val padding = (24 * resources.displayMetrics.density).toInt()
        val container = android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
            addView(progress, android.widget.LinearLayout.LayoutParams(-1, (8 * resources.displayMetrics.density).toInt()))
            addView(sizeText, android.widget.LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = (8 * resources.displayMetrics.density).toInt()
            })
        }

        var downloadJob: kotlinx.coroutines.Job? = null
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.settings_sonic_tts_model_download_title)
            .setMessage(R.string.settings_sonic_tts_model_download_message)
            .setView(container)
            .setCancelable(false)
            .setNegativeButton(R.string.action_cancel) { _, _ -> downloadJob?.cancel() }
            .create()
        dialog.show()

        downloadJob = viewLifecycleOwner.lifecycleScope.launch {
            val appContext = requireContext().applicationContext
            val result = SupertonicModelManager.download(appContext, force = true) { downloadedBytes, totalBytes ->
                if (!isAdded || view == null || !viewLifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return@download
                val percent = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                progress.post {
                    if (!isAdded || view == null) return@post
                    progress.progress = percent
                    sizeText.text = if (totalBytes > 0L) {
                        getString(R.string.settings_sonic_tts_model_progress_format, formatMegabytes(downloadedBytes), formatMegabytes(totalBytes))
                    } else {
                        getString(R.string.settings_sonic_tts_model_progress_single_format, formatMegabytes(downloadedBytes))
                    }
                }
            }
            if (!isAdded || view == null) return@launch
            dialog.dismiss()
            result.onSuccess {
                if (!isAdded || view == null) return@onSuccess
                status.text = getString(R.string.settings_sonic_tts_model_installed)
                action.text = getString(R.string.settings_sonic_tts_model_reinstall)
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.settings_sonic_tts_model_ready_title)
                    .setMessage(R.string.settings_sonic_tts_model_ready_message)
                    .setPositiveButton(R.string.action_done, null)
                    .show()
            }.onFailure { error ->
                if (!isAdded || view == null) return@onFailure
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.settings_sonic_tts_model_failed_title)
                    .setMessage(error.message ?: getString(R.string.settings_sonic_tts_model_failed_message))
                    .setPositiveButton(R.string.action_done, null)
                    .show()
            }
        }
    }

    private fun formatMegabytes(bytes: Long): String =
        String.format(java.util.Locale.US, "%.0f MB", bytes / 1_000_000.0)

    // ---- API keys ----------------------------------------------------------

    private fun bindApiKeysSection(view: View) {
        val container = view.findViewById<LinearLayout>(R.id.apiKeysContainer)
        val inflater = LayoutInflater.from(requireContext())
        container.removeAllViews()

        view.findViewById<View>(R.id.btnClearAllKeys).setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_api_clear_all_title)
                .setMessage(R.string.settings_api_clear_all_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.settings_api_clear_all) { _, _ ->
                    apiKeyStore.clearAll()
                    bindApiKeysSection(view)
                    Toast.makeText(requireContext(), R.string.settings_api_clear_all_done, Toast.LENGTH_SHORT).show()
                }
                .show()
        }

        ApiProvider.entries.forEach { provider ->
            val row = inflater.inflate(R.layout.item_api_key_row, container, false)
            val label = row.findViewById<TextView>(R.id.providerLabel)
            val input = row.findViewById<EditText>(R.id.apiKeyInput)
            val toggleVisibility = row.findViewById<ImageView>(R.id.apiKeyToggleVisibility)
            val saveButton = row.findViewById<TextView>(R.id.btnSaveKey)
            val removeButton = row.findViewById<TextView>(R.id.btnRemoveKey)
            val modelRow = row.findViewById<LinearLayout>(R.id.modelRow)
            val modelValue = row.findViewById<TextView>(R.id.modelValue)
            val rotationRow = row.findViewById<LinearLayout>(R.id.rotationRow)
            val rotationValue = row.findViewById<TextView>(R.id.rotationValue)
            val getKeyButton = row.findViewById<TextView>(R.id.btnGetKey)
            val fallbackContainer = row.findViewById<LinearLayout>(R.id.fallbackKeysContainer)
            val addFallbackButton = row.findViewById<TextView>(R.id.btnAddFallbackKey)
            val checkButton = row.findViewById<TextView>(R.id.btnCheckConnection)
            val statusText = row.findViewById<TextView>(R.id.connectionStatusText)

            label.text = getString(provider.labelRes)
            input.setText(apiKeyStore.getKey(provider).orEmpty())
            bindKeyVisibilityToggle(input, toggleVisibility)

            getKeyButton.setOnClickListener {
                runCatching {
                    startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(PROVIDER_KEY_URLS.getValue(provider.id))))
                }
            }

            if (!provider.supportsTextModels) {
                modelRow.visibility = View.GONE
                rotationRow.visibility = View.GONE
            } else {
                refreshModelValue(provider, modelValue, rotationValue)
                // With a rotation on, the model IS the rotation's first entry, so the row opens the rotation instead of a single-model picker.
                modelRow.setOnClickListener {
                    if (apiKeyStore.getModelRotation(provider).enabled) showRotationDialog(provider, modelValue, rotationValue, input)
                    else showModelDialog(provider, modelValue, input, rotationValue)
                }
                rotationRow.setOnClickListener { showRotationDialog(provider, modelValue, rotationValue, input) }
                // A provider with no key (typed, saved or backup) has nothing to pick a model for: the rows show once there is one.
                val syncModelRows = {
                    val hasKey = input.text.isNotBlank() || apiKeyStore.getAllKeys(provider).isNotEmpty()
                    modelRow.visibility = if (hasKey) View.VISIBLE else View.GONE
                    rotationRow.visibility = if (hasKey) View.VISIBLE else View.GONE
                }
                syncModelRows()
                input.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = syncModelRows()
                    override fun afterTextChanged(s: android.text.Editable?) = Unit
                })
                fallbackContainer.setOnHierarchyChangeListener(object : android.view.ViewGroup.OnHierarchyChangeListener {
                    override fun onChildViewAdded(parent: View?, child: View?) = syncModelRows()
                    override fun onChildViewRemoved(parent: View?, child: View?) = syncModelRows()
                })
            }

            refreshFallbackKeys(provider, fallbackContainer)

            saveButton.setOnClickListener {
                apiKeyStore.setKey(provider, input.text?.toString().orEmpty())
                Toast.makeText(requireContext(), R.string.settings_api_key_saved, Toast.LENGTH_SHORT).show()
            }
            removeButton.setOnClickListener {
                apiKeyStore.clearKey(provider)
                input.setText("")
                Toast.makeText(requireContext(), R.string.settings_api_key_cleared, Toast.LENGTH_SHORT).show()
            }
            addFallbackButton.setOnClickListener {
                // NOTE: addFallbackKey("") used to be called here and
                // silently did nothing — it rejects blank values by
                // design (that guard is what "Add backup key" looked
                // like it was missing). addEmptyFallbackSlot() is the
                // one meant for this: it adds an empty row for the user
                // to type into.
                apiKeyStore.addEmptyFallbackSlot(provider)
                refreshFallbackKeys(provider, fallbackContainer)
            }
            checkButton.setOnClickListener {
                runConnectionCheck(provider, input.text?.toString().orEmpty(), statusText)
            }

            container.addView(row)
        }
    }

    private fun bindKeyVisibilityToggle(input: EditText, toggle: ImageView) {
        fun applyVisibility(showPlain: Boolean) {
            val selection = input.selectionEnd
            input.inputType = if (showPlain) {
                android.text.InputType.TYPE_CLASS_TEXT
            } else {
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            input.setSelection(selection.coerceIn(0, input.text?.length ?: 0))
            toggle.setImageResource(if (showPlain) R.drawable.ic_eye_off else R.drawable.ic_eye)
            toggle.contentDescription = getString(if (showPlain) R.string.settings_api_key_hide else R.string.settings_api_key_show)
        }
        applyVisibility(false)
        toggle.setOnClickListener {
            val currentlyPlain = input.inputType == android.text.InputType.TYPE_CLASS_TEXT
            applyVisibility(!currentlyPlain)
        }
    }

    private fun refreshModelValue(provider: ApiProvider, modelValue: TextView, rotationValue: TextView? = null) {
        val modelId = apiKeyStore.getModel(provider)
        val rotation = apiKeyStore.getModelRotation(provider)
        modelValue.text = when {
            modelId == null -> getString(R.string.settings_api_model_not_selected)
            rotation.enabled -> modelId
            else -> apiKeyStore.getModelLabel(provider) ?: modelId
        }
        rotationValue?.text =
            if (rotation.enabled) getString(R.string.rotation_value_on_format, rotation.models.size) else getString(R.string.rotation_value_off)
    }

    /**
     * Fetches the provider's REAL, current model list with whatever key
     * is available (preferring what's typed but not yet saved, so
     * picking a model doesn't require saving the key first) and shows
     * it as a single-choice dialog — never a hardcoded/invented list.
     * Falls back to the last successfully fetched list (see
     * [ApiKeyStore.getCachedModels]) if this fetch fails, e.g. offline.
     */
    private fun showModelDialog(provider: ApiProvider, modelValue: TextView, keyInput: EditText, rotationValue: TextView? = null) {
        val key = keyInput.text?.toString()?.trim()?.takeIf { it.isNotBlank() }
            ?: apiKeyStore.getAllKeys(provider).firstOrNull()
        if (key.isNullOrBlank()) {
            Toast.makeText(requireContext(), R.string.settings_api_model_no_key, Toast.LENGTH_SHORT).show()
            return
        }

        val loadingToast = Toast.makeText(requireContext(), R.string.settings_api_model_loading, Toast.LENGTH_SHORT)
        loadingToast.show()

        viewLifecycleOwner.lifecycleScope.launch {
            val result = ModelCatalogClient.listModels(provider, key)
            loadingToast.cancel()
            if (view == null) return@launch

            when (result) {
                is ModelCatalogClient.ModelListResult.Ok -> {
                    apiKeyStore.setCachedModels(provider, result.models)
                    if (result.models.isEmpty()) {
                        Toast.makeText(requireContext(), R.string.settings_api_model_empty, Toast.LENGTH_SHORT).show()
                    } else {
                        presentModelChoices(provider, result.models, modelValue, rotationValue)
                    }
                }
                is ModelCatalogClient.ModelListResult.Failed -> {
                    if (result.likelyRegionBlock) {
                        // Deliberately NOT followed by the cached list:
                        // this needs to be read, not dismissed on the way
                        // to a second dialog.
                        showRegionBlockDialog(provider, result.reason)
                    } else {
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.settings_api_model_fetch_failed_format, result.reason),
                            Toast.LENGTH_LONG
                        ).show()
                        val cached = apiKeyStore.getCachedModels(provider)
                        if (cached.isNotEmpty()) presentModelChoices(provider, cached, modelValue, rotationValue)
                    }
                }
            }
        }
    }

    private fun presentModelChoices(provider: ApiProvider, models: List<RemoteModel>, modelValue: TextView, rotationValue: TextView? = null) {
        val current = models.indexOfFirst { it.id == apiKeyStore.getModel(provider) }.coerceAtLeast(0)
        val labels = models.map { model ->
            if (model.priceLabel != null) "${model.id}  ·  ${model.priceLabel}" else model.id
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.settings_api_model_label)
            .setSingleChoiceItems(labels.toTypedArray(), current) { _, which ->
                val chosen = models[which]
                apiKeyStore.setModel(provider, chosen.id, labels[which])
                refreshModelValue(provider, modelValue, rotationValue)
            }
            .setNegativeButton(R.string.action_done, null)
            .show()
    }

    /** Rebuilds the backup-key rows for [provider] from scratch — simplest way to stay in sync after an add/remove. */
    private fun refreshFallbackKeys(provider: ApiProvider, container: LinearLayout) {
        container.removeAllViews()
        val inflater = LayoutInflater.from(requireContext())
        apiKeyStore.getFallbackKeys(provider).forEachIndexed { index, key ->
            val row = inflater.inflate(R.layout.item_fallback_key_row, container, false)
            val input = row.findViewById<EditText>(R.id.fallbackKeyInput)
            val toggle = row.findViewById<ImageView>(R.id.fallbackKeyToggleVisibility)
            val remove = row.findViewById<ImageView>(R.id.fallbackKeyRemove)

            input.setText(key)
            bindKeyVisibilityToggle(input, toggle)
            input.setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) {
                    val keys = apiKeyStore.getFallbackKeys(provider).toMutableList()
                    if (index in keys.indices) {
                        keys[index] = input.text?.toString().orEmpty()
                        apiKeyStore.setFallbackKeys(provider, keys)
                    }
                }
            }
            remove.setOnClickListener {
                apiKeyStore.removeFallbackKeyAt(provider, index)
                refreshFallbackKeys(provider, container)
            }

            container.addView(row)
        }
    }

    private fun runConnectionCheck(provider: ApiProvider, primaryKeyInput: String, statusText: TextView) {
        // getFallbackKeys() now deliberately returns blank placeholder
        // slots too (see ApiKeyStore — needed so "Add backup key" can add
        // an empty row to type into); filter them out here since an empty
        // key has nothing to check.
        val keys = (listOf(primaryKeyInput).filter { it.isNotBlank() }) +
            apiKeyStore.getFallbackKeys(provider).filter { it.isNotBlank() }
        if (keys.isEmpty()) {
            statusText.visibility = View.VISIBLE
            statusText.setTextColor(ContextCompat.getColor(requireContext(), R.color.status_error))
            statusText.text = getString(R.string.settings_api_check_failed_format, getString(R.string.settings_api_no_key_to_check))
            return
        }

        statusText.visibility = View.VISIBLE
        statusText.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
        statusText.text = getString(R.string.settings_api_checking)

        viewLifecycleOwner.lifecycleScope.launch {
            val result = AiHealthChecker.checkAnyKey(provider, keys, apiKeyStore.getModel(provider))
            if (view == null) return@launch
            when (result) {
                is AiHealthChecker.CheckResult.Ok -> {
                    statusText.setTextColor(ContextCompat.getColor(requireContext(), R.color.status_success))
                    statusText.text = getString(R.string.settings_api_check_ok_format, result.detail)
                }
                is AiHealthChecker.CheckResult.Failed -> {
                    statusText.setTextColor(ContextCompat.getColor(requireContext(), R.color.status_error))
                    statusText.text = getString(R.string.settings_api_check_failed_format, result.reason)
                    // The one-line status has no room to explain that the
                    // key is fine and the network isn't — so say it properly.
                    if (result.likelyRegionBlock) showRegionBlockDialog(provider, result.reason)
                }
            }
        }
    }

    private companion object {
        /** Where each provider hands out API keys. */
        val PROVIDER_KEY_URLS = mapOf(
            "openrouter" to "https://openrouter.ai/settings/keys",
            "groq" to "https://console.groq.com/keys",
            "gemini" to "https://aistudio.google.com/apikey",
            "openai" to "https://platform.openai.com/api-keys",
            "fish_audio" to "https://fish.audio/go-api/api-keys",
            "elevenlabs" to "https://elevenlabs.io/app/settings/api-keys"
        )
        private val MODEL_ID = Regex("^[\\w.\\-:/]{1,100}$")
        const val SECRET_D1_ACCOUNT = "d1_account"
        const val SECRET_D1_DATABASE = "d1_database"
        const val SECRET_D1_TOKEN = "d1_token"
    }

    /**
     * Shown when a provider refused the request because of its origin
     * rather than its key (see
     * [com.linguacall.app.data.network.RegionBlockHeuristic]). Worth a
     * full dialog rather than a toast: the natural reaction to "HTTP
     * 403" is to go replace a key that was never the problem.
     */
    private fun showRegionBlockDialog(provider: ApiProvider, reason: String) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.settings_api_region_block_title)
            .setMessage(
                getString(
                    R.string.settings_api_region_block_message_format,
                    getString(provider.labelRes),
                    reason
                )
            )
            .setPositiveButton(R.string.action_ok, null)
            .show()
    }

    // ---- Model rotation ----------------------------------------------------

    /**
     * The learner's own model priority list for [provider]: tried top to bottom, moving on when a model is unavailable, overloaded or out
     * of quota. Off = the single model picked in the row above keeps being used. A new model id can be typed the day it ships.
     */
    private fun showRotationDialog(provider: ApiProvider, modelValue: TextView, rotationValue: TextView, keyInput: EditText) {
        ModelRotationPage(requireContext(), viewLifecycleOwner.lifecycleScope, provider, apiKeyStore, { keyInput.text?.toString() }) {
            if (view != null) refreshModelValue(provider, modelValue, rotationValue)
        }.show()
    }
    // ---- Model log ---------------------------------------------------------

    private fun bindModelLogSection(view: View) {
        view.findViewById<View>(R.id.rowModelLog).setOnClickListener { showModelLog() }
    }

    /** The models this device used for AI requests (one line per attempt, so rotation moves are visible). Local only. */
    private fun showModelLog() {
        val ctx = requireContext()
        val entries = com.linguacall.app.data.network.ModelLog.read()
        val density = resources.displayMetrics.density
        val list = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * density).toInt(), (8 * density).toInt(), (20 * density).toInt(), 0)
        }
        if (entries.isEmpty()) {
            list.addView(TextView(ctx).apply {
                setText(R.string.modellog_empty)
                setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            })
        }
        val format = java.text.SimpleDateFormat("MMM d, HH:mm:ss", java.util.Locale.getDefault())
        fun providerName(id: String) = ApiProvider.entries.firstOrNull { it.id == id }?.let { getString(it.labelRes) } ?: id
        fun purposeName(p: String?) = when (p) {
            "practice" -> getString(R.string.modellog_purpose_practice)
            "assessment" -> getString(R.string.modellog_purpose_assessment)
            "exam" -> getString(R.string.modellog_purpose_exam)
            "writing" -> getString(R.string.modellog_purpose_writing)
            else -> getString(R.string.modellog_purpose_call)
        }
        for (e in entries) {
            val badge = if (e.ok) getString(R.string.modellog_ok) else (e.status?.toString() ?: getString(R.string.modellog_failed))
            list.addView(TextView(ctx).apply {
                text = "${e.model}  ·  $badge"
                setTextColor(ContextCompat.getColor(ctx, if (e.ok) R.color.status_success else R.color.status_error))
                setPadding(0, (8 * density).toInt(), 0, 0)
            })
            list.addView(TextView(ctx).apply {
                text = listOf(providerName(e.provider), purposeName(e.purpose), format.format(java.util.Date(e.at))).joinToString(" · ") +
                    (if (!e.ok && !e.reason.isNullOrBlank()) "\n${e.reason}" else "")
                setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
                textSize = 12f
            })
        }
        val builder = MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.modellog_title)
            .setView(android.widget.ScrollView(ctx).apply { addView(list) })
            .setPositiveButton(R.string.action_done, null)
        if (entries.isNotEmpty()) builder.setNeutralButton(R.string.modellog_clear) { _, _ -> com.linguacall.app.data.network.ModelLog.clear() }
        builder.show()
    }

    // ---- About ---------------------------------------------------------

    private fun bindAboutSection(view: View) {
        view.findViewById<TextView>(R.id.versionText).text =
            getString(R.string.settings_version_format, BuildConfig.VERSION_NAME)

        view.findViewById<View>(R.id.rowResetProgress).setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.settings_reset_progress_confirm_title)
                .setMessage(R.string.settings_reset_progress_confirm_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_confirm) { _, _ ->
                    settingsRepository.resetProgress()
                    Toast.makeText(requireContext(), R.string.settings_reset_progress_done, Toast.LENGTH_SHORT).show()
                }
                .show()
        }
    }
}
