package com.linguacall.app.ui.call

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import java.io.File
import kotlin.math.abs

/**
 * Plays one TTS clip and reports a REAL, continuously updated playback
 * level (0f..1f) read from the audio itself via [Visualizer] — not a
 * synthetic sine wave. [CallAvatarView] consumes this directly while
 * the tutor is speaking, the same way [CallActivity]'s recording loop
 * feeds it real microphone amplitude while listening — so the "pulse"
 * on screen actually tracks sound in both directions instead of
 * animating on its own regardless of what's really happening.
 */
class CallAudioPlayer {

    private var mediaPlayer: MediaPlayer? = null
    private var visualizer: Visualizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * The current clip's completion callback, kept around only so
     * [stopForInterruption] can still fire it — see that method for why.
     */
    private var activeOnComplete: (() -> Unit)? = null

    /**
     * The clip's current playback level, 0f..1f — the same number fed to
     * the avatar, kept readable at any moment from any thread.
     *
     * This is the reference signal CallActivity's barge-in listener needs:
     * knowing how loud the tutor is RIGHT NOW is what lets it tell the
     * tutor's own voice (bleeding from the speaker back into the mic)
     * apart from the learner talking over it. Without it, the listener
     * only sees one mixed number and has no way to attribute it — which
     * is why the earlier threshold-only attempts kept either ignoring
     * the learner or interrupting the tutor mid-sentence with nobody
     * having said anything. @Volatile because the Visualizer callback
     * writes it and a background polling loop reads it.
     */
    @Volatile
    var currentLevel: Float = 0f
        private set

    /** @param onAmplitude called on the main thread, repeatedly, with the current 0f..1f playback level. */
    fun play(
        file: File,
        onAmplitude: (Float) -> Unit,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ) {
        stop()
        if (!file.exists() || file.length() == 0L) {
            onError("Audio file missing")
            return
        }

        activeOnComplete = onComplete
        val player = MediaPlayer()
        mediaPlayer = player
        try {
            // USAGE_MEDIA, not USAGE_VOICE_COMMUNICATION. That was tried
            // (to give the platform echo canceller a reference signal)
            // and reverted along with the VOICE_COMMUNICATION recording
            // source it was meant to pair with — see
            // CallActivity.recordTurnWithBargeIn. Two reasons it was
            // wrong: the mic side now takes the raw signal and does its
            // own relative-level detection, so there is no canceller
            // left to feed, and voice-communication usage routes
            // playback to the EARPIECE on many devices, which would have
            // made the tutor barely audible on speakerphone.
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            player.setDataSource(file.absolutePath)
            player.setOnCompletionListener {
                val wasCurrent = mediaPlayer === it
                releasePlayer(it)
                if (wasCurrent) {
                    activeOnComplete = null
                    mainHandler.post(onComplete)
                }
            }
            player.setOnErrorListener { mp, what, extra ->
                val wasCurrent = mediaPlayer === mp
                releasePlayer(mp)
                if (wasCurrent) {
                    activeOnComplete = null
                    mainHandler.post { onError("Playback error ($what/$extra)") }
                }
                true
            }
            player.prepare()
            attachVisualizer(player, onAmplitude)
            player.start()
        } catch (e: Exception) {
            activeOnComplete = null
            releasePlayer(player)
            onError(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun attachVisualizer(player: MediaPlayer, onAmplitude: (Float) -> Unit) {
        try {
            val viz = Visualizer(player.audioSessionId)
            viz.captureSize = Visualizer.getCaptureSizeRange()[0]
            viz.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(visualizer: Visualizer?, waveform: ByteArray?, samplingRate: Int) {
                        // Written as an explicit null check (not
                        // isNullOrEmpty()) so the compiler smart-casts
                        // waveform to non-null below — ByteArray? doesn't
                        // reliably get that treatment through the
                        // isNullOrEmpty() extension across Kotlin versions.
                        if (waveform == null || waveform.isEmpty()) return
                        // 8-bit unsigned PCM samples centered on 128 —
                        // largest deviation from center in this frame is a
                        // cheap, real stand-in for playback amplitude.
                        var peakDeviation = 0
                        for (sample in waveform) {
                            val deviation = abs((sample.toInt() and 0xFF) - 128)
                            if (deviation > peakDeviation) peakDeviation = deviation
                        }
                        val level = (peakDeviation / 128f).coerceIn(0f, 1f)
                        currentLevel = level
                        mainHandler.post { onAmplitude(level) }
                    }

                    override fun onFftDataCapture(visualizer: Visualizer?, fft: ByteArray?, samplingRate: Int) = Unit
                },
                Visualizer.getMaxCaptureRate() / 2,
                true,
                false
            )
            viz.setEnabled(true)
            visualizer = viz
        } catch (e: Exception) {
            // Some OEM audio stacks refuse to attach a Visualizer.
            // Playback still works either way — the avatar just won't
            // have a real amplitude to show for this particular clip.
        }
    }

    fun stop() {
        activeOnComplete = null
        mediaPlayer?.let { releasePlayer(it) }
    }

    /**
     * Stops playback for barge-in specifically: [stop] tears playback
     * down silently (right for a call ending, or for
     * CallActivity.playAndAwait's own cancellation handler, where
     * something else is already unwinding the wait). Barge-in isn't
     * either of those — CallActivity is still suspended in
     * `playAndAwait`, genuinely waiting for this clip to resolve, just
     * cut short instead of finishing on its own. Firing the same
     * completion callback [play] would have called anyway is what lets
     * that suspend call return normally instead of hanging forever.
     */
    fun stopForInterruption() {
        val callback = activeOnComplete
        activeOnComplete = null
        mediaPlayer?.let { releasePlayer(it) }
        if (callback != null) mainHandler.post(callback)
    }

    private fun releasePlayer(player: MediaPlayer) {
        // Nothing is playing once this returns, so the reference level
        // has to read as silence — a stale value left behind here would
        // keep the barge-in listener's bar propped up against a tutor
        // who already stopped talking.
        currentLevel = 0f
        try {
            visualizer?.setEnabled(false)
            visualizer?.release()
        } catch (_: Exception) {
        }
        visualizer = null
        if (mediaPlayer === player) mediaPlayer = null
        try {
            player.stop()
        } catch (_: Exception) {
        }
        try {
            player.release()
        } catch (_: Exception) {
        }
    }
}
