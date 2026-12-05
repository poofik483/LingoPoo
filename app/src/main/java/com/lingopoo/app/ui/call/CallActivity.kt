package com.lingopoo.app.ui.call

import com.lingopoo.app.ui.common.applyAccentThemeOverlay
import com.lingopoo.app.avatar.ui.AvatarDirector
import com.lingopoo.app.avatar.ui.AvatarMood
import com.lingopoo.app.avatar.ui.CallAvatarView
import com.lingopoo.app.avatar.data.AvatarProfileRepository
import com.lingopoo.app.avatar.lab.CustomItemStore

import android.Manifest
import android.content.pm.PackageManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.lingopoo.app.LingoPooApplication
import com.lingopoo.app.R
import com.lingopoo.app.data.ApiKeyStore
import com.lingopoo.app.data.ApiProvider
import com.lingopoo.app.data.SettingsRepository
import com.lingopoo.app.data.network.ChatTurn
import com.lingopoo.app.data.network.ChatTurnClient
import com.lingopoo.app.data.network.ElevenLabsClient
import com.lingopoo.app.data.network.FishAudioClient
import com.lingopoo.app.data.network.SystemTtsClient
import com.lingopoo.app.data.network.GroqWhisperClient
import com.lingopoo.app.data.network.PracticeAiClient
import com.lingopoo.app.model.CorrectionStyle
import com.lingopoo.app.model.Scenario
import com.lingopoo.app.model.SpeakingExamPlan
import com.lingopoo.app.model.SpeakingTranscriptTurn
import com.lingopoo.app.model.SpeechLanguageDetection
import com.lingopoo.app.model.TutorPersonality
import com.lingopoo.app.model.TtsService
import com.lingopoo.app.ui.common.applySystemBarInsets
import com.lingopoo.app.ui.common.buildAccentFillBackground
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The core screen of the app: a real, live voice call with an AI
 * tutor. Every leg of the round trip is a genuine network call — no
 * scripted phrases, no fabricated waveform:
 *
 * listen (real mic recording, VAD-trimmed, see [recordUserTurn]) ->
 * transcribe ([GroqWhisperClient]) -> reply ([ChatTurnClient], on
 * whichever provider the user configured) -> speak ([FishAudioClient],
 * played through [CallAudioPlayer]) -> listen again, until the learner
 * ends the call.
 *
 * [CallAvatarView]'s pulse is fed real amplitude in both directions —
 * the mic's own level while listening, the TTS clip's own level while
 * speaking (via [CallAudioPlayer]'s [android.media.audiofx.Visualizer])
 * — never a synthetic wave. An earlier version of this screen faked
 * every one of these: a fixed list of phrases played out on a timer
 * regardless of what the learner said, nothing was ever recorded or
 * transcribed, and the avatar animated on its own schedule.
 *
 * Barge-in: while the tutor is speaking, [playWithBargeIn] can listen on
 * a second recorder at the same time. Real, sustained speech from the
 * learner (see [recordTurnWithBargeIn]) would stop playback immediately
 * and switch straight into ordinary listening — the same VAD-driven
 * recording and animation as [recordUserTurn] — instead of making them
 * wait for the tutor to finish, with whatever got captured handed to
 * [runCallFlowBody] as `pendingBargeInRecording` so the next loop
 * iteration transcribes it directly rather than recording a second time.
 * This whole path is currently disabled (see [BARGE_IN_ENABLED]) because
 * it proved unreliable on real devices even after fixing its two real
 * bugs; tapping the avatar ([CallAvatarView.onTapToInterrupt]) is the
 * only interrupt mechanism for now, and it always works because it
 * doesn't depend on the microphone hearing anything.
 *
 * A **first** call — no [SettingsRepository.currentCefrEstimate] exists
 * yet, see [isAssessmentCall] — doubles as a structured speaking
 * assessment with an explicit lifecycle instead of running open-ended
 * forever: [runCallFlowBody]'s `shouldWrapUp` waits for the learner's
 * current turn to actually finish (never interrupts one), then the tutor
 * itself says the speaking part is done before the call ends — see
 * [SpeakingExamPlan]'s turn/duration bounds. [endCall] then always
 * runs [launchAssessment] — a genuine technical failure ([runCallFlow]'s
 * try/catch) or the hard [MAX_CALL_DURATION_SECONDS] ceiling still
 * assesses whatever transcript exists rather than losing it; only a
 * call with no real learner speech at all is skipped. A successful
 * assessment immediately generates a fresh Practice exercise set too
 * (still inside [launchAssessment]) — the learner doesn't have to
 * separately go ask for one.
 *
 * Every reply is markdown-stripped ([stripMarkdown]) before it ever
 * reaches TTS or the caption, and split by script ([splitByScript])
 * before synthesis so a reply that switches between the target and
 * explanation languages mid-message gets each language read in its own
 * voice/language pass instead of one call's auto-detection picking a
 * single (and sometimes wrong) phonetic reading for the whole string.
 */
class CallActivity : AppCompatActivity() {

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var apiKeyStore: ApiKeyStore
    private lateinit var scenario: Scenario

    /**
     * The learner's own roleplay situation when they picked one on the
     * Call tab, blank when a built-in [scenario] is in use — see
     * [scenarioDisplayName], which is what the prompts and the title
     * bar actually read.
     */
    private var customScenario: String = ""
    private lateinit var chatProvider: ApiProvider

    private lateinit var avatarView: CallAvatarView
    private lateinit var statusLabel: TextView
    private lateinit var captionCard: View
    private lateinit var phraseText: TextView
    private lateinit var translationText: TextView
    private lateinit var timerText: TextView
    private lateinit var btnMute: ImageView
    private lateinit var btnCaptions: ImageView
    private lateinit var btnTranslate: ImageView
    private lateinit var btnLongAnswer: ImageView
    private lateinit var btnMonologue: MonologueButtonView
    private lateinit var connectingIndicator: View

    private val audioPlayer = CallAudioPlayer()

    private var isMuted = false

    /**
     * On, real VAD-based silence detection never ends the current
     * recording on its own — see [recordUserTurn]'s doc. A real,
     * user-visible toggle (tap the clock icon in the top bar) rather
     * than a hidden heuristic keyed to internal state: the learner
     * decides when they want room to think mid-answer, for ANY turn —
     * not only the one turn the app happens to guess is a long one (see
     * [CueCardStage], which still auto-suggests this for its own long
     * turn as a convenience default, but doesn't require it and isn't
     * the only way to turn it on). Reset back off after every recorded
     * turn — see its call site in [runCallFlowBody].
     */
    private var longAnswerModeActive = false
    private var captionsOn = true
    private var transcriptOn = true
    private var elapsedSeconds = 0

    /** True only once real conversation has happened — a real "I said something and the tutor replied" round trip. */
    private var phrasesPracticedCount = 0
    private var newWordsThisCall = 0

    private val history = mutableListOf<ChatTurn>()
    /** The TTS clip(s) behind the last reply, in playback order — see [splitByScript] for why there can be more than one. */
    private var lastTutorAudioFiles: List<File> = emptyList()
    private var lastTutorText: String = ""
    private var consecutiveSilentTurns = 0

    /** True only for `ExamActivity`'s Speaking section — see [EXTRA_EXAM_MODE] and [isAssessmentCall]. */
    private var examMode: Boolean = false

    /** How long/deep this examiner call runs — see [SpeakingExamPlan]. [SpeakingExamPlan.STANDARD] unless the caller asked for more (the Final Exam does; see [EXTRA_SPEAKING_PLAN]). Meaningless when [isAssessmentCall] is false. */
    private var speakingPlan: SpeakingExamPlan = SpeakingExamPlan.STANDARD

    /**
     * True when this call is standing in for the learner's first
     * assessment — no [SettingsRepository.currentCefrEstimate] exists
     * yet — OR for [examMode] (an exam's Speaking interview, which always
     * wants the same structured behavior regardless of whether an
     * estimate already exists). Decided once, in [onCreate]: only this
     * kind of call gets the bounded turn/duration lifecycle and the
     * explicit spoken wrap-up (see [runCallFlowBody]'s `shouldWrapUp`) —
     * an ordinary later call, already assessed at least once, stays
     * exactly the open-ended roleplay it's always been; it's still
     * silently reassessed at the end either way (see [launchAssessment]),
     * just without cutting the
     * conversation itself short.
     */
    private var isAssessmentCall = false

    /**
     * Only a TEACHER call (Teacher mode, a scenario / persona that asks for teaching, or an exam interview) ever judges the learner:
     * an ordinary conversation has no level estimate, no practice set and no end of its own — the learner ends it. The first teacher
     * call is the placement interview ([isAssessmentCall]).
     */
    private var teacherCall = false

    /** The turn / time bounds this call runs under: an exam interview keeps its plan's clock, the ordinary first talk has none. */
    private val speakingLimits: SpeakingLimits get() = SpeakingLimits.of(speakingPlan, timed = examMode)

    /** Why the call ended when the learner did NOT end it (shown to them — a stop must never be unexplained). */
    private var endReason: String? = null

    /** Drives the avatar's reactions — mood faces, gestures and clips — from the emotion tags in the tutor's replies. */
    private lateinit var director: AvatarDirector

    /** How many real (transcribed) things the learner has said this call — see [isAssessmentCall]'s turn/duration thresholds. */
    private var userTurnCount = 0

    /** Set once the tutor has actually delivered the "speaking assessment is finished" line — see [runCallFlowBody]. */
    private var assessmentWrappedUp = false

    /**
     * Tracks the IELTS-style Part 2 "long turn" within an examiner call
     * (see [isAssessmentCall]): [NOT_STARTED] until
     * [SpeakingExamPlan.cueCardTurn], when the examiner is instructed to
     * hand the student a cue-card topic instead of a normal follow-up
     * question ([OFFERED]); the VERY NEXT reply — right after the
     * student's own long, uninterrupted answer to it — briefly follows up
     * on that same topic ([FOLLOWED_UP], terminal). Previously every turn
     * was structurally identical (ask a question, get a short answer, ask
     * another) — nothing ever asked for an extended, mostly-uninterrupted
     * response the way a real spoken exam does.
     *
     * [FOLLOWED_UP] is terminal but not the end of the structure: from
     * [SpeakingExamPlan.part3StartTurn] onward the interview enters its
     * Part 3 discussion phase (see `runCallFlowBody`'s `part3ThisTurn`),
     * which used to be "continue the interview normally" — and in
     * practice meant drifting back to Part 1-style personal questions.
     */
    private enum class CueCardStage { NOT_STARTED, OFFERED, FOLLOWED_UP }
    private var cueCardStage = CueCardStage.NOT_STARTED

    /**
     * Character-length-weighted breakdown of what language the
     * student's own speech was actually in this call — keyed by Whisper's
     * own per-turn detected name ("english", "russian", ...) OR
     * [UNCERTAIN_LANGUAGE_KEY], built up ONE INDEPENDENTLY-CLASSIFIED TURN
     * AT A TIME via [SpeechLanguageDetection.classify] (see its class doc
     * on why that's stateless/pure — this map is the only thing that
     * accumulates across turns, and it only ever accumulates, never reads
     * back a previous turn's language to influence the current one).
     * Weighted by character count rather than turn count so one long
     * off-target answer counts for more than a one-word aside. See
     * [transcribeUserTurn] for where each turn's classification happens
     * and [launchAssessment] for where the final breakdown is used.
     */
    private var totalUserSpeechChars = 0
    private val speechLanguageBreakdownChars = LinkedHashMap<String, Int>()

    /** The full transcript with each user turn's detected language attached — see [SpeakingTranscriptTurn]'s doc. Only ever persisted (in [launchAssessment]) for [examMode] calls, where `ExamActivity`/Results has somewhere to show it. */
    private val speakingTranscriptRecord = mutableListOf<SpeakingTranscriptTurn>()

    /** Guards [launchAssessment] from firing twice — [endCall] can be reached from more than one path (see its doc), but the assessment/exercise generation should only ever run once per call. */
    private var assessmentLaunched = false

    private var flowJob: Job? = null
    private var timerJob: Job? = null
    private var currentRecorder: MediaRecorder? = null

    /** The second recorder [recordTurnWithBargeIn] listens on while the tutor is speaking — separate from [currentRecorder] since the two are never active at the same time but serve different phases of the call. */
    private var bargeInRecorder: MediaRecorder? = null

    /** Set the moment the user asks to end the call, so any in-flight recording/network step bails out promptly instead of finishing its full timeout. */
    @Volatile
    private var isEnded = false

    /**
     * Set by tapping the avatar WHILE [recordUserTurn] is running (see
     * its wiring in `bindViews`) — lets the learner cut their own turn
     * short on purpose, e.g. in a noisy room where background noise
     * (cars, other voices) keeps the mic level up so
     * [SILENCE_DURATION_MS] of real silence never happens and the
     * recording would otherwise run all the way to
     * [MAX_TURN_DURATION_MS]. @Volatile: written from the main-thread
     * tap callback, read from [recordUserTurn]'s polling loop on
     * Dispatchers.IO.
     */
    @Volatile
    private var manualStopRequested = false

    private val requestMicPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            beginCall()
        } else {
            Toast.makeText(this, R.string.call_permission_mic_denied, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyAccentThemeOverlay()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_call)

        settingsRepository = SettingsRepository(this)
        apiKeyStore = ApiKeyStore(this)
        examMode = intent.getBooleanExtra(EXTRA_EXAM_MODE, false)
        // The exam's own Speaking section (ExamActivity) gets the exact
        // same bounded, examiner-style interview lifecycle as a genuine
        // first assessment — see the class doc and [buildAssessmentSystemPrompt].
        // Without this, launching CallActivity normally for the exam
        // (an estimate already exists by then) would fall back to the
        // open-ended roleplay tutor prompt, which has no structured
        // end-of-conversation behavior at all.
        speakingPlan = SpeakingExamPlan.fromName(intent.getStringExtra(EXTRA_SPEAKING_PLAN))
        scenario = Scenario.fromId(intent.getStringExtra(EXTRA_SCENARIO_ID))
        customScenario = intent.getStringExtra(EXTRA_CUSTOM_SCENARIO).orEmpty()
        chatProvider = intent.getStringExtra(EXTRA_CHAT_PROVIDER)?.let { name ->
            ApiProvider.entries.firstOrNull { it.name == name }
        } ?: ApiProvider.OPENROUTER
        val promptContext = promptContext()
        teacherCall = examMode || promptContext.teacherModeEnabled ||
            CallPrompts.explicitTeacherInstructionPresent(promptContext, promptContext.scenarioName)
        isAssessmentCall = examMode || (teacherCall && settingsRepository.currentCefrEstimate == null)
        captionsOn = settingsRepository.captionsEnabled

        bindViews()
        applySystemBarInsets(findViewById(R.id.callTopBar), findViewById(R.id.callControlsRow))

        findViewById<TextView>(R.id.callScenarioTitle).text =
            getString(R.string.call_scenario_prefix, scenarioDisplayName())

        onBackPressedDispatcher.addCallback(this) { endCall(userEnded = true) }

        if (hasMicPermission()) {
            beginCall()
        } else {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.call_permission_mic_title)
                .setMessage(R.string.call_permission_mic_message)
                .setCancelable(false)
                .setPositiveButton(R.string.action_continue) { _, _ -> requestMicPermission.launch(Manifest.permission.RECORD_AUDIO) }
                .setNegativeButton(R.string.action_cancel) { _, _ -> finish() }
                .show()
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun beginCall() {
        startTimer()
        runCallFlow()
    }

    private fun bindViews() {
        avatarView = findViewById(R.id.callAvatarView)
        statusLabel = findViewById(R.id.callStatusLabel)
        captionCard = findViewById(R.id.callCaptionCard)
        phraseText = findViewById(R.id.callPhraseText)
        translationText = findViewById(R.id.callTranslationText)
        timerText = findViewById(R.id.callTimerText)
        btnMute = findViewById(R.id.btnMute)
        btnCaptions = findViewById(R.id.callCaptionsToggle)
        btnTranslate = findViewById(R.id.btnTranslateToggle)
        btnLongAnswer = findViewById(R.id.callLongAnswerToggle)
        btnMonologue = findViewById(R.id.btnMonologue)
        connectingIndicator = findViewById(R.id.callConnectingIndicator)

        findViewById<View>(R.id.callBackButton).setOnClickListener { endCall(userEnded = true) }
        findViewById<View>(R.id.btnEndCall).setOnClickListener { endCall(userEnded = true) }
        findViewById<View>(R.id.btnRepeat).setOnClickListener { repeatLastTutorLine() }

        // The call uses the exact avatar assembled in Settings → Avatar.
        // No second call-specific avatar configuration exists.
        AvatarProfileRepository(this).applyTo(avatarView, CustomItemStore(this))
        director = AvatarDirector(avatarView, restrained = examMode)
        avatarView.director = director

        btnMute.setOnClickListener { toggleMute() }
        btnCaptions.setOnClickListener { toggleCaptions() }
        btnTranslate.setOnClickListener { toggleTranscript() }
        // Only meaningful while actually recording the learner's own
        // turn — toggling it any other time just arms it for their next
        // one, same as arming it ahead of a turn you already know will
        // run long.
        btnLongAnswer.setOnClickListener { setLongAnswerModeActive(!longAnswerModeActive) }
        btnMonologue.setOnClickListener { setLongAnswerModeActive(!longAnswerModeActive) }

        // The primary, always-working way to cut the tutor off — see
        // BARGE_IN_ENABLED. CallAvatarView only calls this for a tap
        // that actually landed on the avatar itself (it hit-tests
        // against the drawn circle, not its own — larger — bounds, see
        // CallAvatarView.visualGeometry). What the tap DOES depends on
        // why the avatar is on screen right now:
        //  - tutor speaking: cut playback short, same as before.
        //  - learner's own turn: end the recording — useful in a noisy
        //    room where background noise never lets recordUserTurn's own
        //    silence detector fire on its own, and it's ALSO how a
        //    longAnswerModeActive turn ever ends at all, since silence
        //    detection is switched off for that turn on purpose.
        //  - anything else (thinking/idle): nothing to stop.
        avatarView.onTapToInterrupt = {
            when (avatarView.mode) {
                CallAvatarView.Mode.SPEAKING -> audioPlayer.stopForInterruption()
                CallAvatarView.Mode.LISTENING -> manualStopRequested = true
                CallAvatarView.Mode.IDLE -> Unit
            }
        }

        updateCaptionsVisibility()
        updateTranscriptVisibility()
    }

    private fun startTimer() {
        timerJob = lifecycleScope.launch {
            while (isActive) {
                timerText.text = formatDuration(elapsedSeconds)
                delay(1000)
                elapsedSeconds++
            }
        }
    }

    /** The real conversation loop — see the class doc for the round trip this drives. */
    /**
     * The real conversation loop's entire body runs inside a try/catch:
     * an unexpected exception anywhere in here (a network client
     * throwing something no sealed Result caught, a bug) used to just
     * kill this coroutine silently — the screen stayed on whatever it
     * last showed ("Thinking…", most often) forever, with no way out but
     * the back button, and nothing was ever assessed even though a real
     * transcript existed. Now it always reaches [endCall], the same
     * controlled shutdown a normal hangup uses, so a call always ends in
     * a definite state — see [endCall]'s doc.
     */
    private fun runCallFlow() {
        flowJob = lifecycleScope.launch {
            try {
                runCallFlowBody()
            } catch (e: CancellationException) {
                throw e // normal cancellation (hangup/onDestroy) — not a failure, let it propagate
            } catch (e: Exception) {
                Log.e(TAG, "Call flow failed unexpectedly — ending the call so it never just hangs", e)
                if (!isEnded) {
                    endCall(userEnded = false, reason = listOfNotNull(getString(R.string.call_error_unexpected), e.message).joinToString(" — "))
                }
            }
        }
    }

    private suspend fun runCallFlowBody() {
        statusLabel.text = ""
        connectingIndicator.visibility = View.GONE
        avatarView.mode = CallAvatarView.Mode.IDLE
        // Nothing to say yet, so the avatar rests with its eyes
        // closed rather than idling wide awake for no reason —
        // speakTutorReply wakes it the moment the opening line is
        // actually about to play (see its doc).
        avatarView.sleepy = true
        delay(900)
        if (isEnded) return

        // The tutor opens the roleplay itself — a real generated
        // line for this scenario/level, not a canned greeting.
        val opening = intent.getStringExtra(EXTRA_OPENING_REPLY)?.let {
            ChatTurnClient.ChatTurnResult.Ok(it)
        } ?: fetchTutorReply(OPENING_TOKEN)
        if (isEnded) return

        // Carries a barge-in capture (see the class doc and
        // playWithBargeIn) from "the tutor just got interrupted"
        // into the next loop iteration, so that iteration transcribes
        // what was already recorded instead of calling recordUserTurn
        // and making the learner effectively repeat themselves.
        var pendingBargeInRecording: File? = null

        when (opening) {
            is ChatTurnClient.ChatTurnResult.Ok -> pendingBargeInRecording = speakTutorReply(opening.text)
            is ChatTurnClient.ChatTurnResult.Failed -> {
                endCall(userEnded = false, reason = getString(R.string.call_error_chat_format, opening.reason))
                return
            }
        }

        while (!isEnded) {
            // Hard ceiling on the whole call, independent of everything
            // below — the one thing that guarantees this loop can never
            // run forever no matter what else does or doesn't fire.
            // The maximum length is a safety net, not a guillotine: the tutor gets one last turn to actually close the call.
            if (elapsedSeconds >= (if (examMode) MAX_CALL_DURATION_SECONDS else MAX_ORDINARY_CALL_SECONDS)) {
                closeOutAtTimeLimit()
                break
            }

            waitWhileMuted()
            if (isEnded) break

            val recording: File?
            val captured = pendingBargeInRecording
            if (captured != null) {
                pendingBargeInRecording = null
                recording = captured
            } else {
                // See CueCardStage's doc: cueCardStage is still OFFERED
                // right up until the student's answer to it is fully
                // recorded (it only becomes FOLLOWED_UP once that answer
                // is in) — so this is exactly the recording of their
                // extended, long-turn response. Auto-suggesting long-
                // answer mode here is a convenience default, not the only
                // way in — see [setLongAnswerModeActive]'s doc for why
                // this replaced a hidden, cue-card-only silence tweak.
                if (isAssessmentCall && cueCardStage == CueCardStage.OFFERED) setLongAnswerModeActive(true)
                showCallStatus(if (longAnswerModeActive) R.string.call_status_long_answer else R.string.call_status_your_turn)
                avatarView.mode = CallAvatarView.Mode.LISTENING
                director.setPhase(AvatarDirector.Phase.LISTENING)
                triggerHapticTick()
                recording = recordUserTurn()
                // One toggle press covers one turn — reset after every
                // recording (successful or not) rather than leaving it on
                // for the rest of the call, so there's no "wait, why is
                // this still on" surprise on the next ordinary turn.
                setLongAnswerModeActive(false)
            }
            if (isEnded) break

            if (recording == null) {
                consecutiveSilentTurns++
                if (consecutiveSilentTurns >= SILENT_TURNS_BEFORE_CHECK_IN) {
                    consecutiveSilentTurns = 0
                    val reply = fetchTutorReply(SILENCE_TOKEN)
                    if (reply is ChatTurnClient.ChatTurnResult.Ok) {
                        // A real situation, not decoration: the
                        // learner went quiet, so the tutor is
                        // checking in — the raised-eyebrows "are you
                        // still there?" look only plays for this
                        // specific reply, never for an ordinary one.
                        pendingBargeInRecording = speakTutorReply(reply.text, expression = CallAvatarView.Expression.CURIOUS)
                    }
                }
                continue
            }

            showCallStatus(R.string.call_status_thinking)
            avatarView.mode = CallAvatarView.Mode.IDLE
            director.setPhase(AvatarDirector.Phase.THINKING)
            avatarView.setVoiceLevel(0f)

            val transcription = transcribeUserTurn(recording)
            recording.delete()
            if (isEnded) break

            val (userText, detectedLanguageName) = when (transcription) {
                is GroqWhisperClient.TranscriptionResult.Ok -> transcription.text to transcription.detectedLanguageName
                GroqWhisperClient.TranscriptionResult.NoSpeech -> {
                    consecutiveSilentTurns++
                    continue
                }
                is GroqWhisperClient.TranscriptionResult.Failed -> {
                    toast(getString(R.string.call_error_stt_format, transcription.reason))
                    // A real "something went wrong" moment — STT
                    // itself failed, not just "no speech detected"
                    // (that's NoSpeech, above, and gets no reaction:
                    // silence isn't a mistake).
                    avatarView.playExpression(CallAvatarView.Expression.CONFUSED)
                    continue
                }
            }

            consecutiveSilentTurns = 0
            showUserTranscript(userText)
            userTurnCount++

            // Classified fresh, from ONLY this turn's own Whisper output
            // — see SpeechLanguageDetection's class doc. Never reads
            // anything about a previous turn, so an earlier turn's
            // language can't leak into this one's verdict.
            val wordCount = userText.trim().split(Regex("\\s+")).count { it.isNotBlank() }
            val languageClassification = SpeechLanguageDetection.classify(
                languageName = detectedLanguageName,
                wordCount = wordCount,
                targetLanguageName = SpeechLanguageDetection.whisperNameForLanguageCode(settingsRepository.targetLanguage.code).orEmpty(),
                explanationLanguageName = SpeechLanguageDetection.whisperNameForLanguageCode(settingsRepository.explanationLanguage.code)
            )
            // See [speechLanguageBreakdownChars]'s doc — accumulates,
            // never reads back, so this turn's own classification can
            // only ever add to the tally, never be influenced by it.
            totalUserSpeechChars += userText.length
            val breakdownKey = when {
                languageClassification.confidence == SpeechLanguageDetection.Confidence.UNCERTAIN -> UNCERTAIN_LANGUAGE_KEY
                else -> languageClassification.languageName ?: UNCERTAIN_LANGUAGE_KEY
            }
            speechLanguageBreakdownChars[breakdownKey] = (speechLanguageBreakdownChars[breakdownKey] ?: 0) + userText.length
            speakingTranscriptRecord += SpeakingTranscriptTurn(isUser = true, text = userText, languageName = breakdownKey)
            // Only a CONFIDENT non-target/non-explanation-allowed turn
            // triggers the live redirect below — an uncertain turn (no
            // usable signal at all) is never treated as evidence of
            // anything, in either direction.
            val turnOffTargetLanguage = !languageClassification.matchesTarget &&
                languageClassification.confidence != SpeechLanguageDetection.Confidence.UNCERTAIN

            // Only for a first assessment call (no estimate yet, see
            // isAssessmentCall): once there's enough to go on, the NEXT
            // reply — after this turn the learner just finished, never
            // interrupting them mid-sentence — wraps the speaking part
            // up instead of continuing the roleplay. See buildSystemPrompt's
            // wrapUp param and the class doc's flow summary.
            // A Speaking exam is not allowed to finish merely because the
            // clock/turn floor has been reached. The three IELTS-style phases
            // must actually have happened: Part 1, the Part 2 long turn +
            // follow-up, and the configured number of Part 3 discussion turns.
            // This is especially important because the model can otherwise
            // decide that a handful of short questions is "enough".
            val part3TurnsCompleted = if (cueCardStage == CueCardStage.FOLLOWED_UP) {
                (userTurnCount - speakingLimits.part3StartTurn + 1).coerceAtLeast(0)
            } else {
                0
            }
            val threePartStructureComplete = cueCardStage == CueCardStage.FOLLOWED_UP &&
                part3TurnsCompleted >= speakingLimits.part3Turns
            val minimumEvidenceReady = userTurnCount >= speakingLimits.minUserTurns &&
                elapsedSeconds >= speakingLimits.minDurationSeconds &&
                threePartStructureComplete
            val shouldWrapUp = isAssessmentCall && !assessmentWrappedUp &&
                minimumEvidenceReady &&
                (userTurnCount >= speakingLimits.maxUserTurns || elapsedSeconds >= speakingLimits.maxDurationSeconds)

            // See CueCardStage's doc — never on the same turn as
            // shouldWrapUp (a forced closing turn has no room for a new
            // cue card) and never once the interview is already wrapping
            // up on its own (assessmentWrappedUp).
            val offerCueCardThisTurn = isAssessmentCall && !shouldWrapUp && !assessmentWrappedUp &&
                cueCardStage == CueCardStage.NOT_STARTED && userTurnCount == speakingLimits.cueCardTurn
            val followUpCueCardThisTurn = isAssessmentCall && cueCardStage == CueCardStage.OFFERED
            cueCardStage = when {
                offerCueCardThisTurn -> CueCardStage.OFFERED
                followUpCueCardThisTurn -> CueCardStage.FOLLOWED_UP
                else -> cueCardStage
            }
            // Part 3 — the abstract discussion that follows the long turn
            // in a real IELTS Speaking test, and the part that actually
            // separates B2 from C1: everything before it can be answered
            // from personal experience, this can't. Driven by turn count
            // rather than left to the model, exactly like the cue card,
            // because "continue the interview normally" (what used to
            // happen after the follow-up) reliably drifted straight back
            // to more Part 1-style personal questions.
            val part3ThisTurn = isAssessmentCall && !shouldWrapUp && !offerCueCardThisTurn &&
                !followUpCueCardThisTurn && cueCardStage == CueCardStage.FOLLOWED_UP &&
                userTurnCount >= speakingLimits.part3StartTurn

            val reply = fetchTutorReply(
                userText,
                CallTurnFlags(
                    wrapUp = shouldWrapUp,
                    offTargetLanguageThisTurn = turnOffTargetLanguage,
                    offerCueCardThisTurn = offerCueCardThisTurn,
                    followUpCueCardThisTurn = followUpCueCardThisTurn,
                    part3ThisTurn = part3ThisTurn
                )
            )
            if (isEnded) break

            when (reply) {
                is ChatTurnClient.ChatTurnResult.Ok -> {
                    phrasesPracticedCount++
                    // Checked on the AI's OWN reply text only — never on
                    // userText/the transcript — so the learner saying the
                    // literal phrase can't trigger this by accident. The
                    // examiner-mode prompt (buildAssessmentSystemPrompt)
                    // asks the model to end its own reply with this the
                    // moment IT decides it has enough evidence, not only
                    // when shouldWrapUp forces the closing line — this is
                    // what lets the interview conclude itself instead of
                    // always running to the turn/duration ceiling.
                    val rawEndMarkerFound = reply.text.contains(END_OF_CONVERSATION_MARKER)
                    // The model may think it has enough evidence, but the app owns
                    // the minimum duration/turn floor. This prevents a Final Exam
                    // Speaking paper from ending after a handful of short questions.
                    val endMarkerAllowed = rawEndMarkerFound &&
                        userTurnCount >= speakingLimits.minUserTurns &&
                        elapsedSeconds >= speakingLimits.minDurationSeconds &&
                        cueCardStage == CueCardStage.FOLLOWED_UP &&
                        (userTurnCount - speakingLimits.part3StartTurn + 1) >= speakingLimits.part3Turns
                    if (rawEndMarkerFound && !endMarkerAllowed) {
                        Log.d(TAG, "[Call] END OF CONVERSATION ignored — speaking minimum not reached")
                    } else if (rawEndMarkerFound) {
                        Log.d(TAG, "[Call] END OF CONVERSATION accepted")
                    }
                    // A teacher lesson (not the interview) ends when the tutor says it is done — but never in the first few
                    // turns, and never in an ordinary conversation, where the marker is ignored and stripped.
                    val lessonEndAllowed = rawEndMarkerFound && teacherCall && !isAssessmentCall &&
                        userTurnCount >= TEACHER_MIN_TURNS_BEFORE_END
                    // An ordinary (non-teacher, non-exam) chat has no end of its own: the tutor only says the marker after the
                    // learner asked to finish.
                    val userEndedChat = rawEndMarkerFound && !teacherCall && !examMode
                    if (rawEndMarkerFound && !isAssessmentCall && !lessonEndAllowed && !userEndedChat) {
                        Log.d(TAG, "[Call] END OF CONVERSATION ignored — not a finished teacher lesson")
                    }
                    var spokenText = if (rawEndMarkerFound) reply.text.replace(END_OF_CONVERSATION_MARKER, "").trim() else reply.text
                    val concludesAssessment = shouldWrapUp || endMarkerAllowed || lessonEndAllowed || userEndedChat
                    if (concludesAssessment && !userEndedChat) {
                        // A real closing line: no question hanging in the air. If the model asked one instead of closing (or did
                        // not close at all), it is dropped and a plain closing sentence is said instead.
                        spokenText = CallText.withoutQuestions(spokenText)
                        if (!rawEndMarkerFound || spokenText.length < 20) {
                            spokenText = "$spokenText ${getString(R.string.call_wrapup_closing)}".trim()
                        }
                    }

                    pendingBargeInRecording = speakTutorReply(
                        spokenText,
                        // keywords are only a fallback: when the model tagged its feelings, those decide (a guess played a happy
                        // clip over a sad reply)
                        expression = AvatarMood.extractEmotionTags(spokenText).let { extracted ->
                            if (extracted.tagged.any { it.tag != null } || extracted.commands.isNotEmpty()) null
                            else expressionForContext(userText, extracted.text)
                        },
                        maxCharacters = if (offerCueCardThisTurn) CUE_CARD_REPLY_CHARACTERS else MAX_REPLY_CHARACTERS,
                        // those two turns are allowed to hold more than one question
                        oneQuestion = !offerCueCardThisTurn && !followUpCueCardThisTurn
                    )
                    if (concludesAssessment) {
                        Log.d(TAG, "[Call] Final TTS completed")
                        // The tutor just delivered (or was forced to
                        // deliver) the closing line — end the call right
                        // after it, without starting another recording/
                        // listening cycle. The same controlled shutdown a
                        // manual hangup uses (userEnded is false here only
                        // in the sense that the learner didn't tap the
                        // button; see endCall's doc for why it still shows
                        // the summary).
                        assessmentWrappedUp = true
                        Log.d(TAG, "[Call] Ending assessment call")
                        endCall(userEnded = false)
                        break
                    }
                }
                is ChatTurnClient.ChatTurnResult.Failed -> {
                    toast(getString(R.string.call_error_chat_format, reply.reason))
                    // Same reasoning as the STT failure above: a real
                    // network/API failure mid-call, not a decorative
                    // tic. shouldWrapUp is deliberately NOT marked as
                    // handled here — the next turn re-evaluates the
                    // same thresholds and tries the closing line again
                    // rather than the assessment silently running
                    // forever because one attempt at it failed.
                    avatarView.playExpression(CallAvatarView.Expression.CONFUSED)
                }
            }
        }
    }

    /**
     * The call reached its maximum length. Instead of hanging up mid-conversation: one final tutor turn that thanks the student,
     * says the time is up and closes (no question). If the model fails or asks a question anyway, a plain closing sentence is said.
     * Then the call ends as a properly concluded one (summary shown; a teacher call is judged, an ordinary chat is not).
     */
    private suspend fun closeOutAtTimeLimit() {
        val reply = fetchTutorReply(TIME_LIMIT_TOKEN, CallTurnFlags(wrapUp = true))
        if (isEnded) return
        var text = (reply as? ChatTurnClient.ChatTurnResult.Ok)
            ?.let { CallText.withoutQuestions(it.text.replace(END_OF_CONVERSATION_MARKER, "").trim()) }
            .orEmpty()
        if (text.length < 20) text = "$text ${getString(R.string.call_ended_limit)} ${getString(R.string.call_wrapup_closing)}".trim()
        speakTutorReply(text, oneQuestion = false)
        assessmentWrappedUp = true
        endCall(userEnded = false)
    }

    private suspend fun waitWhileMuted() {
        var shown = false
        while (!isEnded && isMuted) {
            if (!shown) {
                showCallStatus(R.string.call_status_muted)
                avatarView.mode = CallAvatarView.Mode.IDLE
                director.setPhase(AvatarDirector.Phase.IDLE)
                avatarView.setVoiceLevel(0f)
                shown = true
            }
            delay(200)
        }
    }

    /**
     * Transcribes [recording], with one self-correction pass built in —
     * fixes a reported bug where accented/non-native English got
     * misdetected by Whisper as Spanish, French, or (in a later report)
     * Ukrainian/Bulgarian/Latvian — the previous version of this
     * correction only fired for a hardcoded five-language allowlist, so
     * a misdetection into anything outside it slipped through
     * uncorrected every time. This app only ever expects
     * [SettingsRepository.targetLanguage] or
     * [SettingsRepository.explanationLanguage] on any given turn, so
     * ANY OTHER detected language (whether or not this app happens to
     * have a name for it) is far more likely a language-ID misfire than
     * a genuine third language the student was never even offered
     * anywhere in Settings — retried ONCE, forced to the target
     * language, rather than trusting a language nobody configured.
     *
     * Entirely per-call, per-clip — a fresh HTTP request each time,
     * nothing cached or remembered between turns. If both settings
     * already agree on one language, the first attempt is already
     * forced and there's nothing to correct.
     */
    private suspend fun transcribeUserTurn(recording: File): GroqWhisperClient.TranscriptionResult {
        val key = apiKeyStore.getAllKeys(ApiProvider.GROQ).firstOrNull().orEmpty()
        val targetCode = settingsRepository.targetLanguage.code
        val explanationCode = settingsRepository.explanationLanguage.code
        val targetWhisperName = SpeechLanguageDetection.whisperNameForLanguageCode(targetCode)
        val explanationWhisperName = SpeechLanguageDetection.whisperNameForLanguageCode(explanationCode)
        val forcedHint = targetCode.takeIf { explanationCode == targetCode }
        val first = GroqWhisperClient.transcribe(key, recording, forcedHint)
        if (forcedHint != null || first !is GroqWhisperClient.TranscriptionResult.Ok) return first
        val detected = first.detectedLanguageName
        val mismatched = detected != null && detected != targetWhisperName && detected != explanationWhisperName
        if (mismatched) {
            Log.w(TAG, "[STT] turn detected as \"$detected\" (expected \"$targetWhisperName\" or \"$explanationWhisperName\") — retrying forced to target")
            val retry = GroqWhisperClient.transcribe(key, recording, targetCode)
            if (retry is GroqWhisperClient.TranscriptionResult.Ok) return retry
        }
        return first
    }

    private suspend fun fetchTutorReply(
        userText: String,
        flags: CallTurnFlags = CallTurnFlags()
    ): ChatTurnClient.ChatTurnResult {
        val key = apiKeyStore.getAllKeys(chatProvider).firstOrNull()
        val model = apiKeyStore.getModel(chatProvider)
        if (key.isNullOrBlank() || model.isNullOrBlank()) {
            return ChatTurnClient.ChatTurnResult.Failed("No key/model configured for ${chatProvider.id}")
        }
        return ChatTurnClient.send(
            provider = chatProvider,
            key = key,
            model = model,
            systemPrompt = buildSystemPrompt(flags),
            history = history.toList(),
            userText = userText
        )
    }

    /**
     * The prompt for this turn. Branches on [isAssessmentCall] into two genuinely different modes (see [CallPrompts]) — an
     * assessment is a placement interview, not a lesson, and reusing the ordinary tutor prompt for it was exactly why the AI kept
     * correcting every answer during what was supposed to be an assessment. [flags] carry the per-turn instructions (the closing
     * turn, the cue card, the redirect back to the target language, the discussion phase).
     */
    private fun buildSystemPrompt(flags: CallTurnFlags): String =
        CallPrompts.buildSystemPrompt(promptContext(), isAssessmentCall, flags)

    /** The prompt context, built fresh each turn from the current settings. */
    private fun promptContext(): CallPromptContext = CallPromptContext(
        targetName = getString(settingsRepository.targetLanguage.displayNameRes),
        explanationName = getString(settingsRepository.explanationLanguage.displayNameRes),
        sameLanguage = settingsRepository.explanationLanguage.code == settingsRepository.targetLanguage.code,
        declaredLevelName = getString(settingsRepository.level.displayNameRes),
        scenarioName = scenarioDisplayName(),
        teacherModeEnabled = settingsRepository.teacherModeEnabled,
        tutorPersonality = settingsRepository.tutorPersonality,
        customTutorPersonality = settingsRepository.customTutorPersonality,
        correctionStyle = settingsRepository.correctionStyle,
        liveHintsEnabled = settingsRepository.liveHintsEnabled,
        speakingPlan = speakingLimits
    )

    /**
     * What this call's situation is called, everywhere it's shown or
     * sent to the model: the learner's own wording when they picked a
     * custom scenario, otherwise the built-in scenario's name.
     */
    private fun scenarioDisplayName(): String =
        customScenario.takeIf { it.isNotBlank() } ?: getString(scenario.titleRes)

    private fun showUserTranscript(text: String) {
        translationText.text = getString(R.string.call_transcript_prefix_format, text)
        history += ChatTurn(isUser = true, text = text)
    }

    /**
     * Speaks [text] through TTS while listening for barge-in the whole
     * time (see [playWithBargeIn]). Returns the audio already captured
     * from an interruption, or null if the tutor simply finished
     * speaking on its own — see the `pendingBargeInRecording` handling
     * in [runCallFlow].
     *
     * @param expression an optional situational reaction to play the
     *   instant this reply actually starts being heard — e.g.
     *   [CallAvatarView.Expression.CURIOUS] for the "are you still
     *   there?" check-in after silence. Left null for an ordinary
     *   reply: not every line needs a face to go with it.
     */
    /**
     * Lightweight on-device/context classifier for avatar reactions. It does not
     * replace the conversation model; it only maps obvious conversational cues
     * to an animation so the avatar reacts to what was just said.
     */
    private fun expressionForContext(userText: String, tutorText: String): CallAvatarView.Expression? {
        val text = "$userText $tutorText".lowercase(Locale.getDefault())
        return when {
            listOf("😂", "🤣", "haha", "хаха", "lol", "смешно", "joke", "шутк").any(text::contains) -> CallAvatarView.Expression.LAUGHING
            listOf("love", "люблю", "обожаю", "❤️", "😍", "miss you", "скучаю").any(text::contains) -> CallAvatarView.Expression.LOVE
            listOf("congrat", "поздрав", "great job", "молодец", "отлично", "awesome", "perfect").any(text::contains) -> CallAvatarView.Expression.HAPPY
            listOf("sorry", "извин", "sad", "груст", "печаль", "жалко", "плохо").any(text::contains) -> CallAvatarView.Expression.SAD
            listOf("angry", "злюсь", "злит", "раздраж", "annoy", "furious").any(text::contains) -> CallAvatarView.Expression.ANGRY
            listOf("why", "почему", "как так", "what do you mean", "что ты имеешь в виду").any(text::contains) -> CallAvatarView.Expression.CONFUSED
            listOf("?", "интересно", "really", "правда", "seriously").any(text::contains) -> CallAvatarView.Expression.CURIOUS
            listOf("!", "wow", "ого", "неужели", "surprise", "удив").any(text::contains) -> CallAvatarView.Expression.SURPRISED
            else -> null
        }
    }

    private suspend fun speakTutorReply(
        rawText: String,
        expression: CallAvatarView.Expression? = null,
        maxCharacters: Int = MAX_REPLY_CHARACTERS,
        oneQuestion: Boolean = true
    ): File? {
        // MAX_REPLY_CHARACTERS is already in the system prompt, but a
        // length instruction is a request, not a guarantee — this is
        // the actual enforcement. It matters for more than tidiness:
        // this whole screen is sized around short replies (see
        // activity_call.xml / MAX_REPLY_CHARACTERS's own doc), and a
        // model that ignores the prompt would go back to overflowing
        // that layout. Longer, structured content (quizzes, multi-step
        // exercises) is coming to the Practice tab instead of being
        // squeezed into a phone call. [maxCharacters] is only ever
        // raised above the default for the one cue-card-offering reply
        // (see CUE_CARD_REPLY_CHARACTERS) — a real topic-plus-points
        // genuinely doesn't fit in 350 characters, and truncating it
        // mid-point would defeat the whole feature.
        //
        // stripMarkdown runs FIRST: the system prompt already says "no
        // markdown", but a model that ignores it would otherwise have
        // TTS read "asterisk asterisk" out loud, and stripping after
        // length-enforcement could cut mid-token and leave a stray "*"
        // at the very end.
        //
        // The model tags every sentence with what it feels (see CallPrompts.emotionTagRule): the tags steer the avatar and are
        // never spoken, shown or counted. A spoken reply asks ONE question (CallText.limitToOneQuestion) — the prompt says so, but
        // a model can ignore it.
        val extracted = AvatarMood.extractEmotionTags(rawText)
        val stripped = stripMarkdown(extracted.text)
        val text = enforceReplyLength(if (oneQuestion) CallText.limitToOneQuestion(stripped) else stripped, maxCharacters)
        // Recorded/registered right away since it's just bookkeeping —
        // nothing about it is user-visible. The caption and the
        // "speaking" avatar are deliberately NOT set yet: see below.
        // The model's own history keeps its tags, or it would drop the habit after a few turns.
        history += ChatTurn(isUser = false, text = AvatarMood.withEmotionTags(text, extracted.tagged, extracted.commands))
        speakingTranscriptRecord += SpeakingTranscriptTurn(isUser = false, text = text, languageName = null)

        val newWords = tokenize(text)
        if (newWords.isNotEmpty()) {
            newWordsThisCall += settingsRepository.registerWordsHeard(settingsRepository.targetLanguage, newWords)
        }

        val ttsService = settingsRepository.ttsService
        val fishKey = if (ttsService == TtsService.FISH_AUDIO) {
            apiKeyStore.getAllKeys(ApiProvider.FISH_AUDIO).firstOrNull()
        } else null
        if (ttsService == TtsService.FISH_AUDIO && fishKey.isNullOrBlank()) {
            toast(getString(R.string.call_error_tts_format, "No Fish Audio key configured"))
            return null
        }
        val elevenKeys = if (ttsService == TtsService.ELEVENLABS) apiKeyStore.getAllKeys(ApiProvider.ELEVENLABS) else emptyList()
        if (ttsService == TtsService.ELEVENLABS && elevenKeys.isEmpty()) {
            toast(getString(R.string.call_error_tts_format, "No ElevenLabs key configured"))
            return null
        }
        val voiceId = settingsRepository.resolvedTutorVoice().id

        // Stay on "thinking" through the TTS synthesis itself —
        // that alone can take several seconds, and showing the caption
        // plus a "speaking" avatar before any audio exists made the
        // tutor look like it was silently stuck mid-sentence for that
        // whole stretch. The caption and the speaking state below only
        // appear once there's real audio about to play.
        showCallStatus(R.string.call_status_thinking)

        // Almost always one segment (the reply is one language) — see
        // splitByScript's doc for the mixed-language case.
        val segments = splitByScript(text)
        val files = mutableListOf<File>()
        for (segment in segments) {
            if (isEnded) return null
            when (ttsService) {
                TtsService.FISH_AUDIO -> when (
                    val synthesis = FishAudioClient.synthesizeSpeech(this, fishKey.orEmpty(), voiceId, segment.text)
                ) {
                    is FishAudioClient.SynthesisResult.Ok -> files += synthesis.file
                    is FishAudioClient.SynthesisResult.Failed -> {
                        // Partial audio would just be a reply that cuts off
                        // mid-thought — treat the whole line as failed rather
                        // than play only the part that happened to succeed.
                        toast(getString(R.string.call_error_tts_format, synthesis.reason))
                        avatarView.playExpression(CallAvatarView.Expression.CONFUSED)
                        return null
                    }
                }

                TtsService.ELEVENLABS -> when (
                    val synthesis = ElevenLabsClient.synthesizeSpeech(this, elevenKeys, settingsRepository.elevenLabsVoices.resolved().id, segment.text)
                ) {
                    is ElevenLabsClient.SynthesisResult.Ok -> files += synthesis.file
                    is ElevenLabsClient.SynthesisResult.Failed -> {
                        toast(getString(R.string.call_error_tts_format, synthesis.reason))
                        avatarView.playExpression(CallAvatarView.Expression.CONFUSED)
                        return null
                    }
                }

                TtsService.SONIC_TTS -> {
                    val systemLanguageCode = when {
                        segment.isCyrillic -> "ru"
                        settingsRepository.targetLanguage.code == "ru" -> settingsRepository.explanationLanguage.code
                        else -> settingsRepository.targetLanguage.code
                    }
                    when (val synthesis = SystemTtsClient.synthesizeSpeech(
                            this,
                            systemLanguageCode,
                            segment.text,
                            settingsRepository.sonicTtsVoiceId
                        )) {
                        is SystemTtsClient.SynthesisResult.Ok -> files += synthesis.file
                        is SystemTtsClient.SynthesisResult.Failed -> {
                            toast(getString(R.string.call_error_tts_format, synthesis.reason))
                            avatarView.playExpression(CallAvatarView.Expression.CONFUSED)
                            return null
                        }
                    }
                }
            }
        }
        if (isEnded || files.isEmpty()) return null

        lastTutorAudioFiles = files
        lastTutorText = text
        phraseText.text = text
        findViewById<androidx.core.widget.NestedScrollView>(R.id.callCaptionScroll).scrollTo(0, 0)
        showCallStatus(R.string.call_status_ai_speaking_interruptible)
        // Idempotent once the call is past its very first line (see the
        // sleepy setter) — this is simply always the moment the tutor has
        // something real to say.
        avatarView.sleepy = false
        avatarView.mode = CallAvatarView.Mode.SPEAKING
        director.speak(text, extracted.tagged, extracted.commands)
        expression?.let { avatarView.playExpression(it) }
        val bargedInRecording = playWithBargeIn(files)
        if (bargedInRecording == null) avatarView.setVoiceLevel(0f)
        director.setPhase(AvatarDirector.Phase.IDLE)
        return bargedInRecording
    }

    /**
     * Strips the Markdown a model sometimes adds despite the system
     * prompt asking it not to ("no markdown" in [buildSystemPrompt]) —
     * defense in depth, the same reasoning as [enforceReplyLength]
     * existing alongside its own prompt instruction. Markdown syntax is
     * for a visual UI to render; nothing here does, and TTS has no idea
     * `**word**` means emphasis — it would read the asterisks aloud as
     * literal words. Unwraps emphasis/code markers (keeps the enclosed
     * text), drops heading/list/quote markers at the start of a line, and
     * turns `[label](url)` into just `label`.
     */
    private fun stripMarkdown(text: String): String {
        var out = text
        // Links: [label](url) -> label. Must run before the emphasis
        // patterns below, or a bracketed label containing e.g. "*" would
        // be mangled first.
        out = out.replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1")
        // Bold/italic/strikethrough, longest marker first so "**x**" doesn't
        // get caught by the single-"*" pattern first and leave stray marks.
        out = out.replace(Regex("\\*\\*\\*([^*]+)\\*\\*\\*"), "$1")
        out = out.replace(Regex("___([^_]+)___"), "$1")
        out = out.replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
        out = out.replace(Regex("__([^_]+)__"), "$1")
        out = out.replace(Regex("~~([^~]+)~~"), "$1")
        out = out.replace(Regex("\\*([^*]+)\\*"), "$1")
        out = out.replace(Regex("(?<![\\p{L}\\p{N}])_([^_]+)_(?![\\p{L}\\p{N}])"), "$1")
        // Inline/fenced code: `word` or ```block``` -> just the content.
        out = out.replace(Regex("```+([^`]*)```+"), "$1")
        out = out.replace(Regex("`([^`]+)`"), "$1")
        // Line-leading heading/list/quote markers: "# ", "- ", "* ", "1. ", "> ".
        out = out.lines().joinToString("\n") { line ->
            line.replaceFirst(Regex("^\\s*(#{1,6}\\s+|[-*+]\\s+|\\d+\\.\\s+|>\\s+)"), "")
        }
        return out.replace(Regex(" {2,}"), " ").trim()
    }

    /** One same-script run of a reply, ready for its own Fish Audio call — see [splitByScript]. */
    private data class SpeechSegment(val text: String, val isCyrillic: Boolean)

    /**
     * Splits [text] into consecutive sentences grouped by dominant script
     * (Cyrillic vs. Latin), so a reply that switches languages mid-message
     * — e.g. a Russian explanation that quotes an English phrase, "Let me
     * know if you'd like..." — gets synthesized as separate,
     * single-language TTS calls instead of one call whose
     * automatic language detection picks ONE phonetic reading for the
     * whole string. That single-call behavior is exactly what produced a
     * transliterated, Russian-accented reading of an embedded English
     * phrase: nothing in the request tells Fish Audio "this part is a
     * different language", so it never gets the chance to read it as one.
     * Feeding it a pure-English string, on its own, doesn't have that
     * ambiguity.
     *
     * [buildSystemPrompt] also asks the model to keep a language switch at
     * a sentence boundary rather than splicing a foreign word into the
     * middle of a sentence — this only has a clean boundary to split on
     * because of that. When the whole reply is one language (the common
     * case), this returns a single segment and [speakTutorReply] makes
     * exactly the one TTS call.
     */
    private fun splitByScript(text: String): List<SpeechSegment> {
        // Sentence boundaries: keep the delimiter (and any trailing
        // whitespace/newline) attached to the sentence it ends, so each
        // segment is still natural, independently-spoken text.
        val sentences = Regex("[^.!?\\n]+[.!?]*[\\s]*").findAll(text).map { it.value }.filter { it.isNotBlank() }.toList()
        if (sentences.isEmpty()) return listOf(SpeechSegment(text, dominantScriptIsCyrillic(text)))

        val segments = mutableListOf<SpeechSegment>()
        for (sentence in sentences) {
            val cyrillicCount = sentence.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.CYRILLIC }
            val latinCount = sentence.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }
            val isCyrillic = if (cyrillicCount == 0 && latinCount == 0) {
                // Just numbers/punctuation/emoji — no language of its own, stays with whatever came before it.
                segments.lastOrNull()?.isCyrillic ?: false
            } else {
                cyrillicCount > latinCount
            }
            val previous = segments.lastOrNull()
            if (previous != null && previous.isCyrillic == isCyrillic) {
                segments[segments.lastIndex] = previous.copy(text = previous.text + sentence)
            } else {
                segments += SpeechSegment(sentence, isCyrillic)
            }
        }
        return segments
    }

    private fun dominantScriptIsCyrillic(text: String): Boolean {
        val cyrillic = text.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.CYRILLIC }
        val latin = text.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }
        return cyrillic > latin
    }

    /**
     * Cuts [text] down to [MAX_REPLY_CHARACTERS] if the model went over
     * despite the system prompt asking it not to. Prefers cutting at the
     * last sentence end at or past the halfway point of the limit (so
     * TTS never reads half a sentence); falls back to the last space,
     * then — only if the model overshot wildly enough that neither
     * exists in range — a hard cut, each of the fallbacks marked with
     * "…" so it's visibly a cut rather than a real ellipsis the tutor
     * wrote.
     */
    private fun enforceReplyLength(text: String, maxCharacters: Int = MAX_REPLY_CHARACTERS): String {
        val trimmed = text.trim()
        if (trimmed.length <= maxCharacters) return trimmed
        val window = trimmed.substring(0, maxCharacters)
        var lastSentenceEnd = -1
        for (ch in charArrayOf('.', '!', '?')) {
            val idx = window.lastIndexOf(ch)
            if (idx > lastSentenceEnd) lastSentenceEnd = idx
        }
        if (lastSentenceEnd >= maxCharacters / 2) {
            return window.substring(0, lastSentenceEnd + 1)
        }
        val lastSpace = window.lastIndexOf(' ')
        return if (lastSpace >= maxCharacters / 2) {
            window.substring(0, lastSpace).trimEnd() + "…"
        } else {
            window.trimEnd() + "…"
        }
    }

    /**
     * Plays every file in [files] in order (see [splitByScript] for why a
     * single reply can be more than one clip), listening on a second
     * recorder the whole time for the learner talking over the tutor (see
     * [recordTurnWithBargeIn]) — only during the LAST clip, since that's
     * the one still playing by the time a learner would realistically cut
     * in, and it keeps this multi-clip case no more complex than it needs
     * to be. The moment that's confirmed, playback is cut short via
     * [CallAudioPlayer.stopForInterruption] and this returns whatever
     * audio the barge-in listener captured; if the tutor just finishes
     * speaking normally, the listener is cancelled and this returns null.
     */
    private suspend fun playWithBargeIn(files: List<File>): File? = coroutineScope {
        if (files.isEmpty()) return@coroutineScope null
        if (!BARGE_IN_ENABLED) {
            // See BARGE_IN_ENABLED — acoustic detection is set aside for
            // now, so this step is just plain, uninterrupted-by-audio
            // playback of each clip in turn. The tap handler wired in
            // bindViews still cuts it short via
            // CallAudioPlayer.stopForInterruption when the user taps the
            // avatar; playAndAwait below returns normally either way
            // (that's exactly what stopForInterruption is for) and the
            // loop below simply doesn't start the next clip once isEnded.
            for (file in files) {
                if (isEnded) break
                playAndAwait(file)
            }
            return@coroutineScope null
        }

        for (file in files.dropLast(1)) {
            if (isEnded) return@coroutineScope null
            playAndAwait(file)
        }
        if (isEnded) return@coroutineScope null

        val lastFile = files.last()
        val interrupted = AtomicBoolean(false)

        val bargeInJob = async(Dispatchers.IO) {
            recordTurnWithBargeIn {
                interrupted.set(true)
                audioPlayer.stopForInterruption()
            }
        }

        val playbackError = playAndAwait(lastFile)

        if (interrupted.get()) {
            try {
                bargeInJob.await()
            } catch (e: CancellationException) {
                null
            }
        } else {
            if (playbackError != null) toast(getString(R.string.call_error_tts_format, playbackError))
            bargeInJob.cancel()
            try {
                bargeInJob.await()
            } catch (e: CancellationException) {
                // Expected — the tutor finished on its own, this listener's result was never needed.
            }
            null
        }
    }

    /**
     * Plays [file] and suspends until it finishes; returns null on
     * success or the error message on failure. Uses [Continuation.resumeWith]
     * directly rather than the `resume(value)` convenience extension —
     * that extension's exact overload set has shifted across
     * kotlinx.coroutines versions and isn't reliably resolvable here;
     * `resumeWith` is the one method every Continuation always has.
     */
    private suspend fun playAndAwait(file: File): String? = suspendCancellableCoroutine { continuation ->
        audioPlayer.play(
            file = file,
            onAmplitude = { level -> avatarView.setVoiceLevel(level) },
            onComplete = { if (continuation.isActive) continuation.resumeWith(Result.success(null)) },
            onError = { message -> if (continuation.isActive) continuation.resumeWith(Result.success(message)) }
        )
        continuation.invokeOnCancellation { audioPlayer.stop() }
    }

    private fun repeatLastTutorLine() {
        if (lastTutorAudioFiles.isEmpty()) return
        lifecycleScope.launch {
            avatarView.mode = CallAvatarView.Mode.SPEAKING
            director.speak(lastTutorText)
            showCallStatus(R.string.call_status_ai_speaking)
            for (file in lastTutorAudioFiles) {
                if (isEnded) break
                playAndAwait(file)
            }
            avatarView.setVoiceLevel(0f)
            director.setPhase(AvatarDirector.Phase.IDLE)
        }
    }

    /**
     * Records one user turn with amplitude-based voice activity
     * detection: starts recording immediately, and stops on its own once
     * real speech has been heard AND then gone quiet for
     * [SILENCE_DURATION_MS] — the same approach as the reference
     * voicetts project. Returns null (and discards the file) if the turn
     * timed out with no speech at all, or if muted/ended mid-way.
     *
     * That silence-based auto-stop is SKIPPED ENTIRELY while
     * [longAnswerModeActive] is on (checked live, every poll, so toggling
     * it mid-recording takes effect immediately) — see
     * [setLongAnswerModeActive]'s doc. With it on, the ONLY ways this
     * turn ends are the learner tapping the avatar (already wired to
     * [manualStopRequested] for a listening-mode tap) or the absolute
     * [MAX_TURN_DURATION_MS] ceiling — never a mid-thought pause.
     */
    private suspend fun recordUserTurn(): File? = withContext(Dispatchers.IO) {
        val file = File(cacheDir, "call_turn_${System.currentTimeMillis()}.m4a")
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this@CallActivity) else @Suppress("DEPRECATION") MediaRecorder()

        try {
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128000)
                setAudioSamplingRate(44100)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
        } catch (e: Exception) {
            recorder.release()
            return@withContext null
        }

        currentRecorder = recorder
        manualStopRequested = false

        var hasSpoken = false
        var lastLoudAt = System.currentTimeMillis()
        val startedAt = System.currentTimeMillis()
        var readFailures = 0

        try {
            while (isActive && !isEnded && !isMuted && !manualStopRequested) {
                val now = System.currentTimeMillis()
                if (now - startedAt > MAX_TURN_DURATION_MS) break

                val amplitude = try {
                    readFailures = 0
                    recorder.maxAmplitude
                } catch (e: Exception) {
                    readFailures++
                    if (readFailures >= 3) break
                    0
                }

                avatarView.setVoiceLevel(amplitude / AMPLITUDE_VISUAL_SCALE)

                if (amplitude > SILENCE_THRESHOLD) {
                    hasSpoken = true
                    lastLoudAt = now
                }
                if (!longAnswerModeActive && hasSpoken && (now - lastLoudAt) > SILENCE_DURATION_MS) break

                delay(POLL_INTERVAL_MS)
            }
        } finally {
            stopCurrentRecorderSafely()
        }

        if (!hasSpoken || isEnded || isMuted || !file.exists() || file.length() == 0L) {
            file.delete()
            return@withContext null
        }
        file
    }

    private fun stopCurrentRecorderSafely() {
        val recorder = currentRecorder ?: return
        currentRecorder = null
        try {
            recorder.stop()
        } catch (e: Exception) {
            // Stopping within the first moment of recording throws on
            // some devices if literally nothing was captured yet —
            // harmless here, the file is discarded anyway when empty.
        }
        try {
            recorder.release()
        } catch (e: Exception) {
        }
    }

    /**
     * Listens on its own recorder while the tutor is speaking, so a
     * learner talking over the tutor is caught immediately instead of
     * waiting for the reply to finish. Two phases:
     *
     * Phase 1 (before [onConfirmed]): waits for the mic to stay loud
     * ENOUGH RELATIVE TO THE TUTOR'S OWN VOICE for [BARGE_IN_SUSTAIN_MS]
     * straight — see below for why that's relative rather than a fixed
     * number. [onConfirmed] fires the instant that's confirmed, which
     * stops playback and switches the UI into the normal listening
     * state. This phase has no time limit of its own: it lasts exactly
     * as long as the clip does, because [playWithBargeIn] cancels this
     * coroutine when playback ends. (It used to cut itself off at
     * [MAX_TURN_DURATION_MS], which silently killed barge-in entirely
     * for the tail of any reply longer than that.)
     *
     * Phase 2 (after [onConfirmed]): the exact same "keep recording
     * until real silence" rule [recordUserTurn] uses, so the file this
     * returns can be handed straight to transcription like any other
     * turn — no separate re-recording step needed.
     *
     * TWO THINGS THAT MADE THIS NOT WORK, both now fixed:
     *
     * 1. The audio source. This used to be VOICE_COMMUNICATION, chosen
     *    for its built-in echo cancellation. That backfired badly: on
     *    most devices that source isn't a true canceller but an echo
     *    SUPPRESSOR, which mutes the mic hard for as long as the far
     *    end is playing — and the far end here is the tutor. So the
     *    learner's voice barely registered at all until playback ended,
     *    which is exactly the reported "either no reaction, or it fires
     *    at 90%" behaviour: the gate only opened as the clip finished.
     *    Plain MIC gives the raw signal with no gating instead.
     *
     * 2. How the decision was made. With raw MIC the tutor's own voice
     *    bleeds back in, and how loudly depends on device, volume and
     *    how the phone is held — so no fixed amplitude can be right for
     *    everyone, which is what two hand-picked numbers (4500, then
     *    2600) each failed to be. The mic alone also can't settle it:
     *    one mixed level carries no clue about who produced it, and
     *    speech peaks sit far above their own average, so any
     *    "louder than recent average" rule fires on the tutor's own
     *    stressed syllables.
     *
     *    So the decision now uses the one thing that does disambiguate:
     *    [CallAudioPlayer.currentLevel], how loud the tutor is at this
     *    exact moment. A running estimate of "mic level per unit of
     *    playback level" ([gain]) says how much of the tutor comes back
     *    through the mic on this particular device, and the bar to
     *    clear is that prediction plus a margin. The tutor can't clear
     *    a bar computed from the tutor. Meanwhile in the gaps between
     *    the tutor's own words the prediction collapses toward zero, so
     *    the bar drops to [BARGE_IN_MIN_THRESHOLD] and the learner gets
     *    in easily. The estimate is a peak-hold (slow decay) taken only
     *    while no candidate is being evaluated, so the very speech
     *    being detected can never raise its own bar.
     *
     *    Simulated against playback bleed from quiet to very loud, with
     *    both smooth and spiky speech envelopes, this fires in roughly
     *    380-440ms once the learner starts talking, and does not fire
     *    at all on the tutor's own audio or on a one-off loud transient
     *    like a cough or a door.
     *
     * If the tutor finishes speaking naturally first, [playWithBargeIn]
     * cancels this coroutine and the return value is never used.
     */
    private suspend fun recordTurnWithBargeIn(onConfirmed: () -> Unit): File? = withContext(Dispatchers.IO) {
        if (isEnded || isMuted) return@withContext null

        val file = File(cacheDir, "call_bargein_${System.currentTimeMillis()}.m4a")
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this@CallActivity) else @Suppress("DEPRECATION") MediaRecorder()

        try {
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128000)
                setAudioSamplingRate(44100)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
        } catch (e: Exception) {
            // Worth a log line rather than silence: if the mic can't be
            // opened while playback holds the audio path, barge-in is
            // simply dead for this reply and nothing on screen says so.
            Log.w(TAG, "Barge-in recorder failed to start — no interruption possible for this reply", e)
            try { recorder.release() } catch (e2: Exception) {}
            return@withContext null
        }

        bargeInRecorder = recorder

        var confirmed = false
        var loudSince = 0L
        var hasSpoken = false
        var readFailures = 0
        var lastLoudAt = System.currentTimeMillis()
        var lastAboveBarAt = 0L
        var confirmedAt = 0L
        val startedAt = System.currentTimeMillis()
        // Mic level observed per unit of playback level — i.e. how much
        // of the tutor this device's mic hears back. -1 means "not
        // measured yet". Peak-held with a slow decay (see the doc above).
        var gain = -1f
        // The last few playback levels; the bar is built from the LOUDEST
        // of them rather than the instantaneous one, which absorbs the
        // small lag between a sound leaving the speaker and arriving
        // back at the mic (in both directions) instead of mistaking it
        // for the learner.
        val recentRef = FloatArray(BARGE_IN_REF_SAMPLES)
        var refCursor = 0
        var sawReference = false

        try {
            while (isActive && !isEnded && !isMuted) {
                val now = System.currentTimeMillis()
                val sinceStart = now - startedAt
                if (confirmed && now - confirmedAt > MAX_TURN_DURATION_MS) break

                val amplitude = try {
                    readFailures = 0
                    recorder.maxAmplitude
                } catch (e: Exception) {
                    readFailures++
                    if (readFailures >= 3) break
                    0
                }

                if (!confirmed) {
                    // How loud the tutor is right now, before anything
                    // else — this is what the mic reading gets judged
                    // against. Sampled every poll, including during
                    // warm-up, so the window is already full by the time
                    // it starts being used.
                    val playbackLevel = audioPlayer.currentLevel
                    recentRef[refCursor] = playbackLevel
                    refCursor = (refCursor + 1) % recentRef.size
                    if (playbackLevel > BARGE_IN_REF_EPSILON) sawReference = true

                    // Startup transient: the first samples after start()
                    // are the recorder settling, not the room.
                    if (sinceStart < BARGE_IN_WARMUP_MS) {
                        delay(BARGE_IN_POLL_MS)
                        continue
                    }

                    // No reference at all by the end of calibration means
                    // the Visualizer never attached (some OEM audio
                    // stacks refuse it — see CallAudioPlayer). Guessing
                    // from the mic alone is exactly what didn't work, and
                    // a detector with no reference would read the tutor's
                    // own voice as the learner and cut them off
                    // constantly. Better to stop, free the mic, and let
                    // the tap-to-interrupt path handle it.
                    if (!sawReference && sinceStart >= BARGE_IN_CALIBRATION_MS) {
                        Log.w(TAG, "No playback level available — acoustic barge-in disabled for this reply, tap still works")
                        break
                    }

                    // Explicit loop rather than recentRef.max(): that
                    // helper's nullability has moved around between
                    // Kotlin versions, and this project has already been
                    // bitten twice by stdlib calls that resolve
                    // differently on the build machine than here.
                    var refMax = 0f
                    for (sample in recentRef) if (sample > refMax) refMax = sample

                    if (gain < 0f && refMax > BARGE_IN_REF_EPSILON) gain = amplitude / refMax

                    val predictedBleed = if (gain > 0f) gain * refMax else 0f
                    val bar = (predictedBleed * BARGE_IN_REF_MARGIN).coerceAtLeast(BARGE_IN_MIN_THRESHOLD.toFloat())
                    val aboveBar = amplitude > bar && sinceStart >= BARGE_IN_CALIBRATION_MS

                    if (aboveBar) {
                        lastAboveBarAt = now
                        if (loudSince == 0L) loudSince = now
                    } else if (loudSince != 0L && now - lastAboveBarAt > BARGE_IN_DIP_TOLERANCE_MS) {
                        // Short dips are just the gaps between syllables —
                        // only a long one means that wasn't someone
                        // talking after all, and the streak starts over.
                        loudSince = 0L
                    }

                    if (loudSince == 0L) {
                        // Only re-measured while nothing is being
                        // evaluated: folding a candidate's own amplitude
                        // in would let the speech raise the very bar it
                        // has to clear. Peak-hold with a slow decay, so
                        // the estimate tracks the loudest the tutor
                        // actually comes back at and eases down if the
                        // volume or the phone's position changes.
                        if (refMax > BARGE_IN_REF_EPSILON) {
                            val observed = amplitude / refMax
                            gain = maxOf(observed, (if (gain > 0f) gain else 0f) * BARGE_IN_GAIN_DECAY)
                        }
                    } else if (now - loudSince >= BARGE_IN_SUSTAIN_MS) {
                        confirmed = true
                        confirmedAt = now
                        hasSpoken = true
                        lastLoudAt = now
                        Log.d(TAG, "Barge-in confirmed ${sinceStart}ms into playback (amp=$amplitude, bar=${bar.toInt()}, gain=${gain.toInt()})")
                        // runOnUiThread rather than a dispatcher hop —
                        // this callback runs synchronously inside this
                        // IO-dispatched loop, and statusLabel/mode need
                        // the main thread same as everywhere else in
                        // this activity; setVoiceLevel below stays a
                        // direct call, same as recordUserTurn, since
                        // it's a @Volatile field write, not a view
                        // property that needs the main thread.
                        runOnUiThread {
                            showCallStatus(R.string.call_status_your_turn)
                            avatarView.mode = CallAvatarView.Mode.LISTENING
                            triggerHapticTick()
                        }
                        onConfirmed()
                    }
                } else {
                    avatarView.setVoiceLevel(amplitude / AMPLITUDE_VISUAL_SCALE)
                    if (amplitude > SILENCE_THRESHOLD) lastLoudAt = now
                    if ((now - lastLoudAt) > SILENCE_DURATION_MS) break
                }

                delay(if (confirmed) POLL_INTERVAL_MS else BARGE_IN_POLL_MS)
            }
        } finally {
            stopBargeInRecorderSafely()
        }

        if (!confirmed || !hasSpoken || isEnded || isMuted || !file.exists() || file.length() == 0L) {
            file.delete()
            return@withContext null
        }
        file
    }

    private fun stopBargeInRecorderSafely() {
        val recorder = bargeInRecorder ?: return
        bargeInRecorder = null
        try {
            recorder.stop()
        } catch (e: Exception) {
            // Same as stopCurrentRecorderSafely: stopping the instant it started throws on some devices with nothing captured yet — harmless, the file gets discarded anyway.
        }
        try {
            recorder.release()
        } catch (e: Exception) {
        }
    }

    /** Very rough English/Cyrillic-agnostic tokenizer for the "words this call taught" counter — see [SettingsRepository.registerWordsHeard]. */
    private fun tokenize(text: String): List<String> =
        text.lowercase()
            .split(Regex("[^\\p{L}]+"))
            .filter { it.length >= 4 }

    private fun toggleMute() {
        isMuted = !isMuted
        btnMute.setImageResource(if (isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic)
        btnMute.setBackgroundResource(if (isMuted) R.drawable.bg_circle_end_call else R.drawable.bg_circle_soft)
        btnMute.contentDescription = getString(if (isMuted) R.string.call_unmute_content_description else R.string.call_mute_content_description)
        if (isMuted) {
            stopCurrentRecorderSafely()
            stopBargeInRecorderSafely()
        }
    }

    private fun toggleCaptions() {
        captionsOn = !captionsOn
        settingsRepository.captionsEnabled = captionsOn
        updateCaptionsVisibility()
    }

    private fun updateCaptionsVisibility() {
        captionCard.visibility = if (captionsOn) View.VISIBLE else View.GONE
        setCallToggleBackground(btnCaptions, captionsOn)
    }

    /**
     * The single place [longAnswerModeActive] ever changes — keeps the
     * button visual, the status label (only while actually listening;
     * doesn't fight [runCallFlowBody]'s own status text the rest of the
     * time) and the field itself always in sync, whether toggled by hand
     * or auto-suggested for the cue-card long turn.
     */
    private fun setLongAnswerModeActive(active: Boolean) {
        longAnswerModeActive = active
        setCallToggleBackground(btnLongAnswer, active, R.drawable.ripple_circle)
        btnMonologue.setActive(active)
        if (avatarView.mode == CallAvatarView.Mode.LISTENING) {
            showCallStatus(if (active) R.string.call_status_long_answer else R.string.call_status_your_turn)
        }
    }

    private fun showCallStatus(messageRes: Int, connecting: Boolean = false) {
        statusLabel.setText(messageRes)
        connectingIndicator.visibility = if (connecting) View.VISIBLE else View.GONE
    }

    private fun setCallToggleBackground(
        view: View,
        active: Boolean,
        inactiveBackground: Int = R.drawable.bg_circle_soft
    ) {
        view.background = if (active) {
            buildAccentFillBackground(settingsRepository.accentTheme)
        } else {
            ContextCompat.getDrawable(this, inactiveBackground)
        }
    }

    private fun toggleTranscript() {
        transcriptOn = !transcriptOn
        updateTranscriptVisibility()
    }

    private fun updateTranscriptVisibility() {
        translationText.visibility = if (transcriptOn) View.VISIBLE else View.GONE
        setCallToggleBackground(btnTranslate, transcriptOn)
    }

    private fun triggerHapticTick() {
        if (!settingsRepository.hapticsEnabled) return
        val vibrator = ContextCompat.getSystemService(this, Vibrator::class.java) ?: return
        vibrator.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun showSummaryAndFinish(reason: String? = null) {
        val minutes = (elapsedSeconds / 60).coerceAtLeast(1)
        if (elapsedSeconds > 3) settingsRepository.recordSessionCompleted(minutes = minutes, newWords = newWordsThisCall)
        val stats = "${getString(R.string.call_ended_phrases_practiced, phrasesPracticedCount)}\n" +
            "${getString(R.string.call_ended_new_words, newWordsThisCall)}\n" +
            getString(R.string.call_ended_duration, formatDuration(elapsedSeconds))

        MaterialAlertDialogBuilder(this)
            .setTitle(if (reason != null) R.string.call_ended_early_title else R.string.call_ended_title)
            .setMessage(
                if (reason != null) {
                    getString(R.string.call_ended_reason_format, reason) + if (elapsedSeconds > 3) "\n\n$stats" else ""
                } else {
                    stats
                }
            )
            .setCancelable(false)
            .setPositiveButton(R.string.call_ended_close) { _, _ -> finish() }
            .show()
    }

    /**
     * Fire-and-forget: asks the AI to assess this whole call's transcript
     * and, on success, updates [SettingsRepository.currentCefrEstimate] —
     * separate from and never overwriting [SettingsRepository.level] (the
     * learner's own self-reported guess) — then, still in the background,
     * immediately generates a fresh Practice exercise set from that new
     * estimate and saves it to [SettingsRepository.currentExerciseSet].
     * This IS "analyze → estimate level → create personalized tests",
     * triggered by the call actually ending, not by the learner having to
     * separately go open Practice and tap "Generate" themselves.
     *
     * [SettingsRepository.isGeneratingExercises] brackets the whole
     * window — set `true` right before this launches, always cleared in
     * a `finally` no matter how it ends, so Practice's loading state
     * (see `PracticeFragment`) can never get stuck forever even if
     * something here throws.
     *
     * Every stage logs (see the `[Assessment]`/`[Practice]` tags, matched
     * by [PracticeAiClient]'s own logging one level down) — a failure
     * here used to vanish with zero trace, which is exactly why a
     * completed call could produce nothing in Practice with no way to
     * tell why. Nothing here is silently swallowed any more.
     *
     * Called unconditionally from [endCall] (every path — normal hangup,
     * the assessment's own natural wrap-up, or an error-triggered
     * shutdown), guarded by [assessmentLaunched] so it only ever runs
     * once no matter which of those fired. Deliberately NOT awaited
     * before the summary dialog: assessment + generation is two more
     * network round trips the learner shouldn't have to wait through just
     * to see today's summary. Runs on [LingoPooApplication.applicationScope],
     * not `lifecycleScope` — this Activity finishes as soon as the
     * learner taps "Done", which would otherwise cancel the request
     * before a reply ever comes back. Home/Settings/Practice pick up the
     * new estimate/exercises next time they're shown — see their own
     * `onResume`.
     */
    private fun launchAssessment() {
        val key = apiKeyStore.getAllKeys(chatProvider).firstOrNull()
        val model = apiKeyStore.getModel(chatProvider)
        if (key.isNullOrBlank() || model.isNullOrBlank()) {
            Log.w(TAG, "[Assessment] skipped — no key/model configured for ${chatProvider.id}")
            return
        }
        if (history.none { it.isUser }) {
            Log.w(TAG, "[Assessment] skipped — no student speech in this call's transcript")
            return
        }
        Log.d(TAG, "[Assessment] call finished, transcript has ${history.size} turns — starting background assessment")
        val transcript = history.toList()
        val targetName = getString(settingsRepository.targetLanguage.displayNameRes)
        val explanationName = getString(settingsRepository.explanationLanguage.displayNameRes)
        val selfReportedLevel = settingsRepository.level
        val selfReportedLevelName = getString(selfReportedLevel.displayNameRes)
        // See [speechLanguageBreakdownChars]'s doc — captured now, before
        // the background coroutine below, since it reads this Activity's
        // own per-call running tally (name -> fraction of total chars,
        // e.g. {"english": 0.9, "russian": 0.1}).
        val languageBreakdown = if (totalUserSpeechChars > 0) {
            speechLanguageBreakdownChars.mapValues { (_, chars) -> chars.toDouble() / totalUserSpeechChars }
        } else {
            null
        }
        settingsRepository.isGeneratingExercises = true
        (application as LingoPooApplication).applicationScope.launch {
            try {
                val result = PracticeAiClient.requestAssessment(
                    provider = chatProvider,
                    key = key,
                    model = model,
                    targetLanguageDisplayName = targetName,
                    explanationLanguageDisplayName = explanationName,
                    transcript = transcript,
                    speechLanguageBreakdown = languageBreakdown,
                    targetLanguageWhisperName = SpeechLanguageDetection.whisperNameForLanguageCode(settingsRepository.targetLanguage.code),
                    // Only a structured examiner call actually put the
                    // three parts to the student — an ordinary roleplay
                    // call has no long turn and no abstract discussion, so
                    // the grader must not be told to look for evidence
                    // that was never asked for.
                    structuredSpeakingExam = isAssessmentCall
                )
                if (result !is PracticeAiClient.AssessmentResult.Ok) {
                    // Logged one level down in PracticeAiClient with the actual reason. Not invisible any more: Practice shows
                    // why nothing was prepared, and every section can still be generated by hand. The next call tries again.
                    val why = (result as PracticeAiClient.AssessmentResult.Failed).reason
                    val note = getString(R.string.practice_assessment_failed_format, why)
                    settingsRepository.practiceNote = note
                    withContext(Dispatchers.Main) { Toast.makeText(applicationContext, note, Toast.LENGTH_LONG).show() }
                    return@launch
                }
                settingsRepository.currentCefrEstimate = result.estimate
                // Kept alongside the estimate so ExamActivity/Results can
                // show the actual language distribution for this specific
                // attempt — see SettingsRepository's doc.
                settingsRepository.lastSpeakingLanguageBreakdown = languageBreakdown
                // Only exam calls have a Results screen to show this in
                // — see the field's own doc.
                if (examMode) settingsRepository.lastSpeakingTranscript = speakingTranscriptRecord.toList()

                val exercises = PracticeAiClient.requestExercises(
                    provider = chatProvider,
                    key = key,
                    model = model,
                    targetLanguageDisplayName = targetName,
                    explanationLanguageDisplayName = explanationName,
                    selfReportedLevel = selfReportedLevel,
                    selfReportedLevelDisplayName = selfReportedLevelName,
                    currentLevelDisplayName = getString(result.estimate.level.displayNameRes),
                    focusAreas = settingsRepository.topWeaknessTags(3)
                )
                if (exercises is PracticeAiClient.ExerciseGenerationResult.Ok) {
                    settingsRepository.currentExerciseSet = exercises.exerciseSet
                    settingsRepository.practiceNote = null
                    Log.d(TAG, "[Practice] exercises saved (${exercises.exerciseSet.exercises.size} items)")
                    withContext(Dispatchers.Main) {
                        Toast.makeText(applicationContext, R.string.call_results_ready, Toast.LENGTH_LONG).show()
                    }
                } else if (exercises is PracticeAiClient.ExerciseGenerationResult.Failed) {
                    // Never a dead end: Practice opens normally, says why, and every section can be generated by hand.
                    val note = getString(R.string.practice_auto_failed_format, exercises.reason)
                    settingsRepository.practiceNote = note
                    withContext(Dispatchers.Main) { Toast.makeText(applicationContext, note, Toast.LENGTH_LONG).show() }
                }
            } catch (e: Exception) {
                Log.e(TAG, "[Assessment] unexpected error in post-call pipeline", e)
            } finally {
                settingsRepository.isGeneratingExercises = false
            }
        }
    }

    /**
     * The single, controlled way this Activity ever finishes — called
     * from every completion path (manual hangup, the assessment's own
     * natural wrap-up, the hard [MAX_CALL_DURATION_SECONDS] ceiling, and
     * the catch-all in [runCallFlow]), so a call always reaches a
     * definite end state instead of silently hanging (see [runCallFlow]'s
     * doc). [launchAssessment] is attempted from here — not only from a
     * manual hangup — but [shouldRunAssessmentPipeline] gates it: an
     * ordinary reassessment call still assesses on any real hangup, same
     * as before, but a **first** assessment call only proceeds once the
     * teacher itself explicitly wrapped it up ([assessmentWrappedUp]) —
     * a disconnect, timeout or silent hangup on that first call must NOT
     * produce a level estimate from a conversation that was never
     * actually concluded. It's also a no-op if there's no real learner
     * speech to assess either way.
     *
     * The summary dialog shows whenever the call reached a real, complete
     * end — a manual hangup (`userEnded`) or the assessment wrapping up on
     * its own ([assessmentWrappedUp], set just before this is called) —
     * both are the learner having had a real conversation worth
     * summarizing; only a too-short or error-triggered end skips straight
     * to [finish].
     */
    private fun endCall(userEnded: Boolean, reason: String? = null) {
        if (isEnded) return
        isEnded = true
        endReason = if (userEnded) null else reason
        // A teacher call the tutor brought to its own end counts as the first call (unlocks Practice), whatever happens to the
        // estimate after.
        if (teacherCall && assessmentWrappedUp) settingsRepository.firstCallCompleted = true
        flowJob?.cancel()
        timerJob?.cancel()
        stopCurrentRecorderSafely()
        stopBargeInRecorderSafely()
        audioPlayer.stop()
        if (!assessmentLaunched) {
            assessmentLaunched = true
            if (shouldRunAssessmentPipeline()) {
                launchAssessment()
            } else {
                Log.w(TAG, "[Assessment] skipped — first-assessment call ended without the teacher's explicit wrap-up (disconnect, timeout, or silence)")
            }
        }
        if (endReason != null) {
            showSummaryAndFinish(endReason) // the call stopped on its own: say why
        } else if ((userEnded || assessmentWrappedUp) && elapsedSeconds > 3) {
            showSummaryAndFinish()
        } else {
            finish()
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun formatDuration(totalSeconds: Int): String {
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%02d:%02d".format(minutes, seconds)
    }

    override fun onDestroy() {
        isEnded = true
        flowJob?.cancel()
        timerJob?.cancel()
        stopCurrentRecorderSafely()
        stopBargeInRecorderSafely()
        audioPlayer.stop()
        // Normally already done by endCall — this is the fallback for
        // the Activity being torn down some other way (system-initiated,
        // task swipe, etc.) without endCall ever running. assessmentLaunched
        // makes this a no-op on the ordinary path where it already did.
        if (!assessmentLaunched) {
            assessmentLaunched = true
            if (shouldRunAssessmentPipeline()) {
                launchAssessment()
            } else {
                Log.w(TAG, "[Assessment] skipped on destroy — first-assessment call ended without the teacher's explicit wrap-up")
            }
        }
        super.onDestroy()
    }

    /**
     * A first-assessment call ([isAssessmentCall]) only counts as
     * genuinely completed once the AI teacher itself explicitly wrapped
     * it up ([assessmentWrappedUp], set right before [speakTutorReply]
     * finishes delivering that closing line — see [runCallFlowBody]'s
     * `shouldWrapUp`). A disconnect, the hard [MAX_CALL_DURATION_SECONDS]
     * ceiling, the learner hanging up early, or an error-triggered
     * shutdown must NOT look like a finished assessment — that was
     * producing a level estimate/exercises from a conversation the
     * teacher never actually concluded. Calls after the first (already
     * assessed once, [isAssessmentCall] false) keep the original
     * behavior: any real hangup still feeds reassessment — that was never
     * the reported problem, only the first call's premature completion.
     */
    private fun shouldRunAssessmentPipeline(): Boolean {
        // An ordinary (non-teacher) conversation NEVER judges the learner or builds a Practice set. A first-assessment call only
        // counts once the tutor itself explicitly wrapped it up; a later teacher lesson counts unless it was cut short by an error.
        if (!teacherCall) return false
        return if (isAssessmentCall) assessmentWrappedUp else endReason == null
    }

    companion object {
        const val EXTRA_SCENARIO_ID = "extra_scenario_id"
        const val EXTRA_CUSTOM_SCENARIO = "extra_custom_scenario"
        const val EXTRA_CHAT_PROVIDER = "extra_chat_provider"
        const val EXTRA_OPENING_REPLY = "extra_opening_reply"
        /** Set by `ExamActivity` when launching the exam's Speaking section — see [examMode]/[isAssessmentCall]. */
        const val EXTRA_EXAM_MODE = "extra_exam_mode"

        /**
         * Which [SpeakingExamPlan] this examiner call runs (the enum's
         * name; absent means [SpeakingExamPlan.STANDARD]). The examiner
         * lifecycle numbers — cue-card turn, when the discussion phase
         * starts, minimum/maximum turns and duration — live there rather
         * than as constants here because the regular Exam and the Final
         * Exam genuinely need different ones: the Final Exam's Speaking
         * section is the evidence behind a long-form level estimate and
         * has to run at something close to a real spoken exam's length,
         * while an ordinary first-assessment call must not silently turn
         * into a fifteen-minute commitment.
         */
        const val EXTRA_SPEAKING_PLAN = "extra_speaking_plan"

        /** Key used in [speechLanguageBreakdownChars] for a turn [SpeechLanguageDetection] couldn't confidently classify at all — kept separate from any named language so an uncertain turn is never silently folded into "off-target". */
        private const val UNCERTAIN_LANGUAGE_KEY = "uncertain"

        private const val OPENING_TOKEN = CallPrompts.OPENING_TOKEN
        private const val SILENCE_TOKEN = CallPrompts.SILENCE_TOKEN
        private const val TIME_LIMIT_TOKEN = CallPrompts.TIME_LIMIT_TOKEN
        private const val SILENT_TURNS_BEFORE_CHECK_IN = 2

        /** Exams keep the tight ceiling below; an ordinary conversation may run as long as the learner wants (this only stops a forgotten call). */
        private const val MAX_ORDINARY_CALL_SECONDS = 3 * 60 * 60

        /** A teacher lesson may close itself only after the student has really taken part. */
        private const val TEACHER_MIN_TURNS_BEFORE_END = 6

        /**
         * The model's own signal that it has concluded an assessment
         * interview — checked ONLY against the AI's own reply text
         * ([runCallFlowBody]), never against anything the learner said,
         * so the learner can't trigger it by accident by saying the
         * phrase themselves. Stripped out before the text ever reaches
         * TTS, the caption, or [history] — see its call site.
         */
        private const val END_OF_CONVERSATION_MARKER = CallPrompts.END_OF_CONVERSATION_MARKER


        /**
         * Absolute ceiling on any call, assessment or not — the one
         * safety net that doesn't depend on anything else in the flow
         * working correctly (see [runCallFlow]'s try/catch doc for the
         * other half of that guarantee). Generous on purpose: this is not
         * meant to ever actually fire in ordinary use, only to guarantee
         * a call can't run forever if something above it misbehaves.
         */
        private const val MAX_CALL_DURATION_SECONDS = 20 * 60

        /**
         * Hard cap on a tutor reply, enforced twice: as an instruction in
         * [buildSystemPrompt], and — because a model can ignore that —
         * again in [enforceReplyLength] before the text ever reaches TTS
         * or the caption card. 350 keeps every reply to roughly one or
         * two short spoken sentences, which is also what the call screen
         * is actually laid out for. Anything genuinely longer (a full
         * exercise, a multi-step explanation) belongs in the Practice
         * tab's own AI-generated exercises, not squeezed into a call.
         */
        private const val MAX_REPLY_CHARACTERS = CallPrompts.MAX_REPLY_CHARACTERS

        /** Only for the one reply that delivers the cue-card "long turn" topic (see [CueCardStage]) — a real topic, 3-4 points and timing instructions genuinely don't fit in [MAX_REPLY_CHARACTERS]. */
        private const val CUE_CARD_REPLY_CHARACTERS = CallPrompts.CUE_CARD_REPLY_CHARACTERS

        // Amplitude thresholds/timings for the VAD recorder — same values
        // and the same reasoning as the reference voicetts project's own
        // MediaRecorder.getMaxAmplitude() polling (0..32767 range).
        private const val SILENCE_THRESHOLD = 1800
        private const val POLL_INTERVAL_MS = 150L
        private const val SILENCE_DURATION_MS = 1300L

        /**
         * Cap on a single recorded turn — was 20s, which cut a learner
         * off mid-sentence on any answer longer than that (common during
         * an assessment, where a real spoken answer runs long); later
         * raised to 60s, still bounded, but too tight for the IELTS-style
         * "long turn" cue card (see [CueCardStage]), which explicitly
         * asks the student to speak for one to two minutes — 60s would
         * cut that off partway through by design, not by accident. 150s
         * comfortably covers a genuine ~2-minute answer plus a little
         * natural pause/restart room, while still guaranteeing this can't
         * wait indefinitely. Hitting it does NOT lose anything either way
         * — [recordUserTurn] and [recordTurnWithBargeIn] both still
         * return whatever was captured up to this point rather than
         * discarding it, exactly like a turn that ended on its own via
         * silence detection.
         */
        private const val MAX_TURN_DURATION_MS = 150_000L

        /**
         * Acoustic barge-in ([recordTurnWithBargeIn]/[playWithBargeIn])
         * still exists below, fully wired, but is temporarily switched
         * off: even after fixing the two real bugs behind it (the mic
         * source's echo suppressor, and fixed thresholds self-triggering
         * on the tutor's own voice), it was still unreliable enough on
         * real hardware that the user asked to set it aside for now
         * rather than keep tuning it blind. Tapping the avatar
         * ([CallAvatarView.onTapToInterrupt], wired in [bindViews]) is
         * the only interrupt mechanism while this is `false`. Flip this
         * back to `true` to re-enable the acoustic path alongside it —
         * nothing else needs to change to bring it back.
         */
        private const val BARGE_IN_ENABLED = false

        // Barge-in detection — see recordTurnWithBargeIn's doc for the
        // reasoning. Short version: the bar the learner has to clear is
        // computed from how loud the TUTOR is at that moment, not from a
        // fixed amplitude, because the right fixed number depends on the
        // device, the volume and how the phone is held. Two hand-picked
        // constants (4500, then 2600) each failed in real calls for
        // exactly that reason. These values come from simulating the
        // detector against playback bleed from quiet to very loud, with
        // smooth and spiky speech envelopes: no false trigger on the
        // tutor's own audio or on a one-off loud transient, ~380-440ms
        // to react once the learner starts talking.
        private const val BARGE_IN_POLL_MS = 60L
        private const val BARGE_IN_SUSTAIN_MS = 240L
        /** A dip shorter than this doesn't break the loud streak — speech has gaps between syllables. */
        private const val BARGE_IN_DIP_TOLERANCE_MS = 120L
        /** Ignore the recorder's own startup transient before measuring anything. */
        private const val BARGE_IN_WARMUP_MS = 200L
        /** No interruption before this — long enough to have measured how much of the tutor comes back through the mic. */
        private const val BARGE_IN_CALIBRATION_MS = 400L
        /** How far above the tutor's own predicted bleed the learner has to land. Lower reacts sooner but starts cutting the tutor off mid-sentence. */
        private const val BARGE_IN_REF_MARGIN = 1.3f
        /** Playback levels kept for the bar — 3 polls ≈ 180ms, enough to absorb speaker-to-mic lag. */
        private const val BARGE_IN_REF_SAMPLES = 3
        /** Below this the tutor counts as silent: no usable ratio to measure, and the bar simply drops to its minimum. */
        private const val BARGE_IN_REF_EPSILON = 0.08f
        /** Peak-hold decay per poll on the measured mic-per-playback ratio. */
        private const val BARGE_IN_GAIN_DECAY = 0.995f
        /** The bar never goes below this, so room noise in the tutor's pauses can't trigger an interruption. */
        private const val BARGE_IN_MIN_THRESHOLD = 2200

        private const val TAG = "LingoPoo/Call"

        // Rough perceptual scaling from a raw MediaRecorder amplitude
        // (0..32767) down to the avatar's 0f..1f voice level — chosen so
        // ordinary speaking volume visibly moves the pulse without every
        // raised voice instantly pinning it at maximum.
        private const val AMPLITUDE_VISUAL_SCALE = 6000f
    }
}
