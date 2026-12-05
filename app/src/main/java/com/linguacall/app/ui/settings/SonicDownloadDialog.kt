package com.linguacall.app.ui.settings

import android.content.Context
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.linguacall.app.R
import com.linguacall.app.data.network.SupertonicModelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The SonicTTS model download, shared by Settings and Home (the web's `sonicDownloadDialog.js`): choosing SonicTTS without the model
 * offers the download right there instead of only pointing at Settings.
 */
object SonicDownloadDialog {

    /** Asks first, then downloads with a progress dialog. [isAlive] says whether the screen is still there when something finishes. */
    fun offer(context: Context, scope: CoroutineScope, isAlive: () -> Boolean, onFinished: () -> Unit = {}) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.settings_sonic_tts_model_download_title)
            .setMessage(R.string.settings_sonic_tts_model_download_message)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.settings_sonic_tts_model_download) { _, _ -> show(context, scope, isAlive, onFinished) }
            .show()
    }

    fun show(context: Context, scope: CoroutineScope, isAlive: () -> Boolean, onFinished: () -> Unit = {}) {
        val density = context.resources.displayMetrics.density
        val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; this.progress = 0 }
        val sizeText = TextView(context).apply {
            text = context.getString(R.string.settings_sonic_tts_model_progress_format, "0", "?")
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            textSize = 12f
        }
        val padding = (24 * density).toInt()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
            addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (8 * density).toInt()))
            addView(sizeText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (8 * density).toInt() })
        }
        var job: Job? = null
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.settings_sonic_tts_model_download_title)
            .setMessage(R.string.settings_sonic_tts_model_download_message)
            .setView(container)
            .setCancelable(false)
            .setNegativeButton(R.string.action_cancel) { _, _ -> job?.cancel() }
            .create()
        dialog.show()
        fun mb(bytes: Long) = String.format(java.util.Locale.US, "%.0f MB", bytes / 1_000_000.0)
        job = scope.launch {
            val result = SupertonicModelManager.download(context.applicationContext, force = true) { done, total ->
                progress.post {
                    val percent = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
                    progress.progress = percent
                    sizeText.text = if (total > 0L) context.getString(R.string.settings_sonic_tts_model_progress_format, mb(done), mb(total))
                    else context.getString(R.string.settings_sonic_tts_model_progress_single_format, mb(done))
                }
            }
            dialog.dismiss()
            if (!isAlive()) return@launch
            onFinished()
            result.onSuccess {
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.settings_sonic_tts_model_ready_title)
                    .setMessage(R.string.settings_sonic_tts_model_ready_message)
                    .setPositiveButton(R.string.action_done, null)
                    .show()
            }.onFailure { error ->
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.settings_sonic_tts_model_failed_title)
                    .setMessage(error.message ?: context.getString(R.string.settings_sonic_tts_model_failed_message))
                    .setPositiveButton(R.string.action_done, null)
                    .show()
            }
        }
    }
}
