package com.linguacall.app.avatar.ui

import com.linguacall.app.avatar.model.AvatarFace
import com.linguacall.app.avatar.model.AvatarFacePresets
import com.linguacall.app.avatar.model.AvatarHands
import kotlin.random.Random

/**
 * Gives the avatar something to do during a call. The director keeps the whole avatar alive:
 *
 *  - SPEAKING: the reply is cut into sentences ([AvatarMood.splitSentences]), each one classified into a mood, and as the speech
 *    moves on it plays a "beat" per sentence — a mood face (an expression without an animation), a hand gesture and now and then a
 *    full expression clip. Long sentences get an extra emphasis gesture. Recently used things are avoided, so the same clip does
 *    not come round again and again.
 *  - LISTENING: an attentive face and small reactions every few seconds while the learner is actually talking.
 *  - THINKING (the reply is being fetched): a thinking face, chin-in-hands / idea gestures and a thinking clip.
 *
 * Gestures are just the poses of the learner's hands slot, drawn with their own glove / paw design, and they always return to the
 * pose they chose; without hands nothing moves there. Mood faces are laid over the chosen face and cleared afterwards.
 * [restrained] (exam interviews) keeps to the calm part of the repertoire. Port of the web app's `js/avatarDirector.js`.
 */
class AvatarDirector(
    private val view: CallAvatarView,
    private val restrained: Boolean = false,
    private val rand: () -> Double = { Random.nextDouble() }
) {
    enum class Phase { IDLE, LISTENING, THINKING, SPEAKING }

    var enabled = true
    var phase = Phase.IDLE
        private set

    private val recent = ArrayList<String>()
    private var faceUntil = 0L
    private var lastExpressionAt = -1_000_000_000_000L
    private var lastBeatAt = -1_000_000_000_000L

    // speaking
    private var sentences: List<AvatarMood.Sentence> = emptyList()
    private var speechSeconds = 1.0
    private var spoken = 0.0
    private var sentenceIndex = -1

    /** Mood and mood face of the sentence before, which an untagged sentence keeps. */
    private var lastMood = "neutral"
    private var lastFaceId: String? = null
    private var lastClipMood: String? = null
    private var lastClipAt = -1_000_000_000_000L

    /** A look the model was asked for ("remove the mouth", "dots for eyes"): worn until it is changed or reset, and no mood face replaces it. */
    private var customFace: AvatarFace? = null

    // listening / thinking
    private var talkMs = 0f
    private var nextReactionAt = 0.0
    private var nextThoughtAt = 0L

    /**
     * The reply about to be spoken, with the emotion tags and face commands the model put in it ([AvatarMood.extractEmotionTags]);
     * call it when the audio starts.
     */
    fun speak(text: String, tagged: List<AvatarMood.Tagged> = emptyList(), commands: List<AvatarMood.FaceCommand> = emptyList()) {
        if (commands.isNotEmpty()) {
            customFace = AvatarMood.applyFaceCommands(view.face, customFace, commands)
            view.setMoodFace(customFace)
        }
        sentences = AvatarMood.splitSentences(text, tagged)
        lastMood = "neutral"
        lastFaceId = null
        speechSeconds = AvatarMood.estimateSpeechSeconds(text)
        spoken = 0.0
        sentenceIndex = -1
        enter(Phase.SPEAKING)
    }

    /** IDLE | LISTENING | THINKING (speaking starts with [speak]). */
    fun setPhase(next: Phase) {
        if (next == phase) return
        enter(next)
    }

    private fun enter(next: Phase) {
        val now = android.os.SystemClock.uptimeMillis()
        phase = next
        // whatever face or gesture the last phase set is over, unless the new phase sets its own right now
        clearMood()
        view.clearGesture()
        if (next == Phase.LISTENING) {
            talkMs = 0f
            nextReactionAt = between(2500.0, 4500.0)
            showFace(AvatarMood.pickFresh(listOf("attentive", "cute", "smile"), recent, rand), Long.MAX_VALUE, now)
        } else if (next == Phase.THINKING) {
            // waiting is calm: one thinking face and one pose held for the whole wait, and only now and then a clip
            nextThoughtAt = now + between(2500.0, 3500.0).toLong()
            showFace("thinking", Long.MAX_VALUE, now)
            gesture(AvatarMood.pickFresh(AvatarMood.MOODS.getValue("think").gesture, recent, rand), THINKING_HOLD_MS)
        }
    }

    /** Called every frame by the view. */
    fun update(now: Long, dtMs: Float) {
        if (!enabled || view.sleepy) { clearMood(); return }
        if (faceUntil != 0L && now >= faceUntil) clearMood()
        when (phase) {
            Phase.SPEAKING -> updateSpeaking(now, dtMs)
            Phase.LISTENING -> updateListening(now, dtMs)
            Phase.THINKING -> updateThinking(now)
            Phase.IDLE -> Unit
        }
    }

    // ---------------------------------------------------------------- speaking

    private fun updateSpeaking(now: Long, dtMs: Float) {
        // progress is counted in time actually spent speaking, so pauses, buffering and interruptions don't run ahead of the audio
        if (view.mode == CallAvatarView.Mode.SPEAKING && view.speakAmplitudeNow > SPEAKING_LEVEL) spoken += dtMs / 1000.0
        if (sentences.isEmpty()) return
        val progress = spoken / speechSeconds
        var index = sentences.indexOfFirst { progress < it.end }
        if (index < 0) index = sentences.lastIndex
        val gap = now - lastBeatAt
        if (index != sentenceIndex) {
            // a new sentence: a fresh beat, but not right on the heels of the last one — it waits its turn. A sentence the model
            // tagged with a feeling is acted out promptly instead.
            val s = sentences[index]
            if (sentenceIndex >= 0 && gap < (if (s.explicit) MIN_TAGGED_GAP_MS else MIN_BEAT_GAP_MS)) return
            sentenceIndex = index
            val ms = ((s.end - s.start) * speechSeconds * 1000).toLong()
            if (s.mood == "inherit") {
                // no tag of its own: it feels like the sentence before — same face, no new clip, no new gesture
                beat(AvatarMood.Beat(s.mood, null, null, lastFaceId), ms, now, false)
            } else {
                var beat = AvatarMood.chooseBeat(s.mood, recent, restrained, view.hands != AvatarHands.NONE, s.explicit, rand)
                if (s.mood == lastMood && s.mood != "neutral") {
                    // the same feeling again: keep the face it already has, and rarely move the hands again
                    beat = AvatarMood.Beat(beat.mood, beat.expression, if (rand() < 0.5) null else beat.gesture, lastFaceId)
                }
                lastMood = s.mood
                beat(beat, ms, now, s.explicit)
            }
        } else if (gap > LONG_SENTENCE_MS) {
            // still on the same long sentence: keep the hands moving, with a gesture that fits its feeling
            lastBeatAt = now
            gesture(freshGesture((AvatarMood.MOODS[lastMood] ?: AvatarMood.MOODS.getValue("neutral")).gesture), 1500)
        }
    }

    // ---------------------------------------------------------------- listening / thinking

    private fun updateListening(now: Long, dtMs: Float) {
        if (view.mode != CallAvatarView.Mode.LISTENING || view.speakAmplitudeNow < LISTENING_LEVEL) return
        talkMs += dtMs
        if (talkMs < nextReactionAt) return
        talkMs = 0f
        nextReactionAt = between(9000.0, 15000.0)
        // "mm-hm": now and then a small clip, rarely a gesture; the attentive face stays as it is
        val expressions = allowedExpressions(listOf("CURIOUS", "HAPPY", "RELIEVED"))
        beat(
            AvatarMood.Beat(
                "listen",
                if (rand() < 0.4) AvatarMood.pickFresh(expressions, recent, rand) else null,
                if (rand() < 0.2) freshGesture(listOf("RELAXED_IN", "CLASSIC", "CALM", "CHIN")) else null,
                null
            ),
            4000, now, false
        )
    }

    private fun updateThinking(now: Long) {
        if (now < nextThoughtAt) return
        nextThoughtAt = now + between(7000.0, 10000.0).toLong()
        beat(
            AvatarMood.Beat("think", AvatarMood.pickFresh(allowedExpressions(AvatarMood.MOODS.getValue("think").expr), recent, rand), null, null),
            2400, now, false
        )
    }

    // ---------------------------------------------------------------- doing things

    /** Plays a beat: the face for [ms], the gesture for about as long, the clip when none is running. */
    private fun beat(beat: AvatarMood.Beat, ms: Long, now: Long, force: Boolean) {
        lastBeatAt = now
        if (beat.face != null) showFace(beat.face, ms + 500, now)
        if (beat.gesture != null) gesture(beat.gesture, (ms * 0.8).toLong().coerceIn(1300, 2800))
        // `force`: the model asked for this feeling, so its clip plays even over another one — but not over and over
        val clipGap = now - lastClipAt
        val allowed = if (customFace != null) false
        else if (force) clipGap > (if (beat.mood == lastClipMood) REPEAT_CLIP_MS else CHANGE_CLIP_MS)
        else !view.hasActiveClip && now - lastExpressionAt > EXPRESSION_GAP_MS
        val expression = beat.expression?.let { runCatching { CallAvatarView.Expression.valueOf(it) }.getOrNull() }
        if (expression != null && allowed && view.playExpression(expression)) {
            lastExpressionAt = now
            if (force) { lastClipAt = now; lastClipMood = beat.mood }
            remember(beat.expression)
        }
    }

    private fun showFace(id: String?, ms: Long, now: Long) {
        val preset = id?.let { AvatarFacePresets.byId(it) }
        if (preset == null || customFace != null) return // a look the model was asked for wins over any mood face (and over clips, see beat)
        view.setMoodFace(preset.face)
        faceUntil = if (ms == Long.MAX_VALUE) 0 else now + ms
        lastFaceId = id
        remember(id)
    }

    private fun gesture(pose: String?, holdMs: Long) {
        val hands = pose?.let { runCatching { AvatarHands.valueOf(it) }.getOrNull() } ?: return
        if (view.playGesture(hands, holdMs)) remember(pose)
    }

    private fun clearMood() {
        faceUntil = 0
        view.setMoodFace(customFace)
    }

    // ---------------------------------------------------------------- helpers

    private fun allowedExpressions(list: List<String>) = if (restrained) list.filter { it in AvatarMood.RESTRAINED_EXPRESSIONS } else list

    private fun freshGesture(list: List<String>): String? =
        AvatarMood.pickFresh(if (restrained) list.filter { it in AvatarMood.RESTRAINED_GESTURES } else list, recent, rand)

    private fun remember(name: String) {
        recent.add(name)
        if (recent.size > RECENT_MEMORY) recent.removeAt(0)
    }

    private fun between(lo: Double, hi: Double) = lo + rand() * (hi - lo)

    companion object {
        /** Fewest ms between two beats, and how long a sentence may run before it gets an extra emphasis gesture. */
        private const val MIN_BEAT_GAP_MS = 3000L
        private const val MIN_TAGGED_GAP_MS = 900L
        private const val LONG_SENTENCE_MS = 7000L

        /** Fewest ms between two expression clips the director starts on its own. */
        private const val EXPRESSION_GAP_MS = 5000L

        /** A clip the model asked for: the same feeling again waits this long ("[happy]" on every sentence is one smile, not five); a different feeling only this long. */
        private const val REPEAT_CLIP_MS = 9000L
        private const val CHANGE_CLIP_MS = 1500L

        /** The speaker counts as talking above this voice level (same threshold the view uses for the talking mouth). */
        private const val SPEAKING_LEVEL = 0.06f
        private const val LISTENING_LEVEL = 0.12f
        private const val RECENT_MEMORY = 8

        /** A thinking pose is held until the phase ends (the wait is never longer than this). */
        private const val THINKING_HOLD_MS = 30_000L
    }
}
