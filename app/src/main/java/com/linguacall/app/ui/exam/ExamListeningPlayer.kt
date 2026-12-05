package com.linguacall.app.ui.exam

import android.content.Context
import android.media.MediaPlayer
import androidx.lifecycle.LifecycleCoroutineScope
import com.linguacall.app.R
import com.linguacall.app.data.ApiKeyStore
import com.linguacall.app.data.ApiProvider
import com.linguacall.app.data.SettingsRepository
import com.linguacall.app.data.network.ListeningSpeech
import com.linguacall.app.ui.practice.ListeningPlaybackInfo
import com.linguacall.app.ui.practice.ListeningPlayer
import kotlinx.coroutines.launch
import java.io.File

/**
 * The exam screens' [ListeningPlayer]: synthesizes a listening script on
 * first play — through [ListeningSpeech], so it uses whichever TTS
 * engine and voice the learner selected, exactly as the call screen does
 * — and plays it back, caching the resulting file in memory for the
 * lifetime of the screen.
 *
 * In-memory only, unlike `PracticeFragment`'s persisted cache — an exam's
 * audio is heard once, during the attempt, and there is nothing to gain
 * from keeping it on disk afterwards. [release] must be called from the
 * owning Activity's `onDestroy`.
 *
 * Exists as one class because `ExamActivity`, `ExamResultsActivity` and
 * `FinalExamActivity` all need exactly this and had begun to grow
 * character-identical private copies of it.
 */
internal class ExamListeningPlayer(
    private val context: Context,
    private val scope: LifecycleCoroutineScope,
    private val apiKeyStore: ApiKeyStore,
    private val settingsRepository: SettingsRepository
) : ListeningPlayer {

    private var mediaPlayer: MediaPlayer? = null
    private var loadedExerciseId: String? = null

    /** Cache is keyed by exercise AND the actual engine/voice selection. */
    private data class CachedAudio(val file: File, val voiceTag: String)
    private val audioCache = HashMap<String, CachedAudio>()

    override fun play(exerciseId: String, script: String, onReady: (Int) -> Unit, onError: (String) -> Unit, onFinished: () -> Unit) {
        val currentVoiceTag = ListeningSpeech.currentVoiceTag(settingsRepository)
        val cached = audioCache[exerciseId]
        if (cached != null && cached.voiceTag == currentVoiceTag && cached.file.exists()) {
            load(exerciseId, cached.file, onReady, onError, onFinished)
            return
        }
        scope.launch {
            when (val result = ListeningSpeech.synthesize(context, settingsRepository, apiKeyStore, script)) {
                is ListeningSpeech.Result.Ok -> {
                    audioCache[exerciseId] = CachedAudio(result.file, result.voiceTag)
                    load(exerciseId, result.file, onReady, onError, onFinished)
                }
                is ListeningSpeech.Result.Failed ->
                    onError(context.getString(R.string.exercise_listening_failed_format, result.reason))
            }
        }
    }

    override fun pause(exerciseId: String) {
        if (loadedExerciseId == exerciseId) mediaPlayer?.let { if (it.isPlaying) it.pause() }
    }

    override fun resume(exerciseId: String) {
        if (loadedExerciseId == exerciseId) mediaPlayer?.start()
    }

    override fun seekTo(exerciseId: String, positionMs: Int) {
        if (loadedExerciseId == exerciseId) mediaPlayer?.seekTo(positionMs)
    }

    override fun playbackInfo(exerciseId: String): ListeningPlaybackInfo? {
        if (loadedExerciseId != exerciseId) return null
        val mp = mediaPlayer ?: return null
        return try {
            ListeningPlaybackInfo(mp.isPlaying, mp.currentPosition, mp.duration)
        } catch (e: IllegalStateException) {
            null
        }
    }

    fun hasStartedPlayback(): Boolean = loadedExerciseId != null

    fun release() {
        mediaPlayer?.release()
        mediaPlayer = null
        loadedExerciseId = null
    }

    private fun load(exerciseId: String, file: File, onReady: (Int) -> Unit, onError: (String) -> Unit, onFinished: () -> Unit) {
        mediaPlayer?.release()
        loadedExerciseId = null
        val player = MediaPlayer()
        mediaPlayer = player
        try {
            player.setDataSource(file.absolutePath)
            player.setOnPreparedListener {
                loadedExerciseId = exerciseId
                // Start playback before notifying the UI. The progress timer
                // must never run while synthesis/preparation is still pending.
                it.start()
                onReady(it.duration)
            }
            player.setOnCompletionListener { mp -> mp.seekTo(0); onFinished() }
            player.setOnErrorListener { mp, _, _ ->
                mp.release()
                if (mediaPlayer === mp) mediaPlayer = null
                if (loadedExerciseId == exerciseId) loadedExerciseId = null
                onError(context.getString(R.string.exercise_listening_failed_format, "Playback error"))
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            onError(e.message ?: "Playback error")
        }
    }
}
