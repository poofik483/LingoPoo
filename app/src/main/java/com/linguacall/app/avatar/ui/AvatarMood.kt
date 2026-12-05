package com.linguacall.app.avatar.ui

import com.linguacall.app.avatar.model.AvatarFace

/**
 * What the avatar should *do* for a line of speech: classifies a sentence into a mood and turns the mood into a "beat" — an
 * optional expression clip, an optional hand gesture and an optional resting face ("an expression without animation").
 * Pure functions (no view), driven at runtime by [AvatarDirector]. Port of the web app's `js/avatarMood.js`.
 *
 * The model tags every sentence with what it feels (`[happy]`, `[sad]`, …) — see [EMOTION_TAGS] and the prompt rule in
 * `CallPrompts.emotionTagRule`; [extractEmotionTags] takes those tags out before the reply is spoken, shown or counted.
 */
object AvatarMood {

    /** The ingredients of one mood. Every list only names things that exist: expression clips, hands poses, face presets. */
    class Mood(val expr: List<String>, val gesture: List<String>, val face: List<String>, val exprChance: Double)

    private fun m(expr: List<String>, gesture: List<String>, face: List<String>, chance: Double) = Mood(expr, gesture, face, chance)

    val MOODS: Map<String, Mood> = mapOf(
        // ---- moods the model asks for with an emotion tag: the clip named for the feeling, every time
        "happy" to m(listOf("HAPPY"), listOf("CLASSIC", "RELAXED_UP", "PEACE", "THUMBS_UP"), listOf("happy", "smile", "pleased"), 1.0),
        "laugh" to m(listOf("LAUGHING", "GIGGLE", "HOLD_LAUGH"), listOf("COVER_MOUTH", "CHEEKS"), listOf("laugh", "toothy"), 1.0),
        "excited" to m(listOf("EXCITED"), listOf("YAY", "ROCK", "THUMBS_UP"), listOf("starry", "happy", "laugh"), 1.0),
        "love" to m(listOf("LOVE"), listOf("CHEEKS", "HUG", "PAWS"), listOf("in_love", "kitty", "pleased"), 1.0),
        "proud" to m(listOf("COOL", "HAPPY"), listOf("THUMBS_UP", "HIPS", "CLASSIC"), listOf("smug", "pleased"), 1.0),
        "shy" to m(listOf("SHY", "SHY_SMUG"), listOf("POKE", "COVER_MOUTH", "CHEEKS", "CROSSED"), listOf("shy", "kitty"), 1.0),
        "sad" to m(listOf("SAD"), listOf("DOWN", "ONE_DOWN", "CROSSED", "HUG"), listOf("sad", "teary"), 1.0),
        "cry" to m(listOf("CRYING"), listOf("DOWN", "CROSSED", "COVER_MOUTH"), listOf("teary", "squeezed", "sad"), 1.0),
        "angry" to m(listOf("ANGRY"), listOf("HIPS", "CROSSED", "ROCK"), listOf("grumpy", "determined"), 1.0),
        "annoyed" to m(listOf("ANNOYED", "SIDE_EYE"), listOf("CROSSED", "HIPS"), listOf("side_eye", "bored", "grumpy"), 1.0),
        "pout" to m(listOf("POUT"), listOf("CROSSED", "HIPS"), listOf("pout"), 1.0),
        "surprise" to m(listOf("SURPRISED"), listOf("SURPRISE"), listOf("surprised", "oh", "shocked"), 1.0),
        "curious" to m(listOf("CURIOUS"), listOf("POINT_YOU", "RELAXED_IN", "CHIN"), listOf("attentive", "oh", "cute"), 1.0),
        "confused" to m(listOf("CONFUSED"), listOf("SHRUG", "CHIN"), listOf("thinking", "awkward"), 1.0),
        "think" to m(listOf("THINKING", "CURIOUS"), listOf("CHIN", "IDEA", "CHEEKS"), listOf("thinking", "attentive"), 1.0),
        "smug" to m(listOf("SMIRK", "COOL", "NERD"), listOf("HIPS", "IDEA", "CROSSED"), listOf("smug", "wink"), 1.0),
        "playful" to m(listOf("PLAYFUL", "WINK", "GIGGLE"), listOf("PEACE", "ROCK", "POKE"), listOf("tongue", "wink", "kitty"), 1.0),

        // ---- moods guessed from the words when the model did not tag its reply (only the safe ones, see FALLBACK_MOODS)
        "greet" to m(listOf("HAPPY", "WINK"), listOf("WAVE"), listOf("happy", "smile", "pleased"), 0.5),
        "bye" to m(listOf("HAPPY", "WINK"), listOf("BYE"), listOf("smile", "kitty"), 0.5),
        "thanks" to m(listOf("SHY", "HAPPY"), listOf("CALM", "CROSSED", "PEACE"), listOf("pleased", "kitty"), 0.4),
        "question" to m(listOf("CURIOUS"), listOf("POINT_YOU", "SHRUG", "CHIN", "RELAXED_IN"), listOf("attentive", "oh", "cute"), 0.3),
        "teach" to m(listOf("NERD", "HINT"), listOf("IDEA", "POINT_YOU", "CALM", "RELAXED_UP"), listOf("attentive", "smile"), 0.3),
        // Nothing in particular: hands and a small change of face, never a clip — a random clip reads as the wrong feeling.
        "neutral" to m(
            emptyList(),
            listOf("CALM", "RELAXED_UP", "RELAXED_IN", "ONE_DOWN", "CLASSIC", "IDEA", "SHRUG", "HIPS"),
            listOf("smile", "cute", "calm", "pleased", "dots", "attentive"), 0.0
        )
    )

    /** Moods that are still guessed from the words of an untagged reply: the ones where a wrong guess costs nothing. */
    val FALLBACK_MOODS = setOf("greet", "bye", "thanks", "question", "teach", "think")

    /** The emotion tags the model is asked to put in front of every sentence, and the mood each one plays. */
    val EMOTION_TAGS: Map<String, String> = mapOf(
        "calm" to "neutral", "happy" to "happy", "laugh" to "laugh", "excited" to "excited", "love" to "love", "proud" to "proud",
        "shy" to "shy", "sad" to "sad", "cry" to "cry", "angry" to "angry", "annoyed" to "annoyed", "pout" to "pout",
        "surprised" to "surprise", "curious" to "curious", "confused" to "confused", "think" to "think", "smug" to "smug", "playful" to "playful"
    )

    /** Other words a model tends to use for the same thing. */
    private val TAG_ALIASES = mapOf(
        "wink" to "playful", "joy" to "happy", "glad" to "happy", "laughing" to "laugh", "crying" to "cry", "mad" to "angry",
        "furious" to "angry", "upset" to "sad", "worried" to "sad", "embarrassed" to "shy", "flustered" to "shy", "surprise" to "surprised",
        "thinking" to "think", "neutral" to "calm", "smirk" to "smug"
    )

    /** Tags a serious exam interview may use. */
    val RESTRAINED_TAGS = setOf("calm", "happy", "curious", "think", "surprised", "proud")

    /** Clips that stay fine in a serious setting (an exam interview): nothing cheeky, tearful or loud. */
    val RESTRAINED_EXPRESSIONS = setOf("HAPPY", "CURIOUS", "THINKING", "RELIEVED", "NERD", "HINT", "SURPRISED")

    /** Hands poses that stay fine in a serious setting. */
    val RESTRAINED_GESTURES = setOf("CALM", "RELAXED_UP", "RELAXED_IN", "ONE_DOWN", "CLASSIC", "IDEA", "POINT_YOU", "CHIN", "SHRUG", "WAVE", "BYE")

    // Substring keywords per mood (lower-case). English + Russian, the app's two main languages, plus the common ones of the
    // other languages the tutor can speak. Order = priority: the first mood that matches wins. A keyword starting with "="
    // only matches as a whole word ("=hey" is not "they", "=пока" is not "показать").
    private val KEYWORDS: List<Pair<String, List<String>>> = listOf(
        "bye" to listOf("goodbye", "=bye", "see you", "take care", "talk soon", "до свидания", "=пока", "до встречи", "adiós", "hasta luego", "au revoir", "tschüss", "auf wiedersehen", "=ciao"),
        "greet" to listOf("hello", "=hi", "=hey", "welcome", "good morning", "good evening", "nice to meet", "привет", "здравствуйте", "добро пожаловать", "приятно познаком", "hola", "bonjour", "hallo", "buongiorno"),
        "joke" to listOf("haha", "hehe", "=lol", "funny", "joke", "kidding", "😂", "🤣", "😄", "хаха", "смешно", "шутк", "шучу", "jaja", "blague", "witz"),
        "praise" to listOf("great", "excellent", "well done", "good job", "nice one", "=perfect", "awesome", "amazing", "wonderful", "fantastic", "brilliant", "=correct", "=exactly", "congrat", "that's right", "you did", "молодец", "отлично", "здорово", "прекрасно", "замечательно", "супер", "верно", "правильно", "поздравля", "muy bien", "genial", "très bien", "=bravo", "sehr gut", "=super", "ottimo"),
        "thanks" to listOf("=thank", "=thanks", "appreciate", "спасибо", "благодар", "gracias", "merci", "danke", "grazie"),
        "sorry" to listOf("sorry", "apolog", "my bad", "my mistake", "извини", "прости", "простите", "виноват", "lo siento", "désolé", "entschuldig", "scusa"),
        "angry" to listOf("angry", "annoy", "furious", "frustrat", "злюсь", "злит", "раздраж", "бесит", "enfad", "wütend"),
        "sad" to listOf("=sad", "unfortunately", "too bad", "pity", "miss you", "sorry to hear", "груст", "печаль", "=жаль", "к сожалению", "=плохо", "triste", "lástima", "malheureusement", "leider"),
        "surprise" to listOf("=wow", "really?", "seriously", "no way", "oh!", "whoa", "can't believe", "ого", "неужели", "правда?", "серьёзно", "серьезно", "ничего себе", "удив", "increíble", "vraiment", "wirklich"),
        "excited" to listOf("let's go", "can't wait", "so excited", "exciting", "yay", "hooray", "=ура", "=давай", "круто", "=класс", "не терпится", "vamos", "allons", "los geht"),
        "think" to listOf("=hmm", "let me think", "well,", "let's see", "i wonder", "perhaps", "maybe", "=хм", "дай подумать", "посмотрим", "интересно", "наверное", "может быть", "quizás", "peut-être", "vielleicht"),
        "teach" to listOf("=remember", "=notice", "=tip", "=rule", "=means", "for example", "for instance", "the word", "grammar", "we say", "you can say", "better to say", "in english", "помни", "запомни", "обрати внимание", "совет", "=правило", "означает", "например", "=слово", "грамматик", "можно сказать", "лучше сказать", "recuerda", "por ejemplo", "par exemple", "zum beispiel")
    )

    private val wordRegexes = HashMap<String, Regex>()

    private fun hasKeyword(text: String, word: String): Boolean {
        if (!word.startsWith("=")) return text.contains(word)
        val re = wordRegexes.getOrPut(word) { Regex("(?<![\\p{L}\\p{N}])${Regex.escape(word.substring(1))}(?![\\p{L}\\p{N}])") }
        return re.containsMatchIn(text)
    }

    /** A key of [MOODS]-or-a-raw-keyword-mood: unknown ones (praise, sorry, joke) are only meaningful to [FALLBACK_MOODS]. */
    fun classifySentence(sentence: String): String {
        val text = " ${sentence.lowercase()}"
        for ((mood, words) in KEYWORDS) {
            if (words.any { hasKeyword(text, it) }) return mood
        }
        if (text.contains('?')) return "question"
        if (text.contains('!')) return "excited"
        return "neutral"
    }

    private val TAG_RE = Regex("\\[([A-Za-z_]{2,14})(?::\\s*([A-Za-z_]{1,14}))?\\]")
    private val SENTENCE_RE = Regex("[^.!?…\\n]+[.!?…]*")
    private val FACE_RESET = setOf("DEFAULT", "RESET", "NORMAL")
    private val KEY_JUNK = Regex("[^\\p{L}\\p{N}]")

    private fun keyOf(sentence: String): String = sentence.lowercase().replace(KEY_JUNK, "").take(12)

    /** Face parts the model may set on request ("[eyes:SMALL] [mouth:NONE]") and the values each accepts. */
    val FACE_PARTS: Map<String, List<String>> = mapOf(
        "eyes" to AvatarFace.Eyes.entries.map { it.name },
        "mouth" to AvatarFace.Mouth.entries.map { it.name },
        "brows" to AvatarFace.Brows.entries.map { it.name },
        "cheeks" to AvatarFace.Cheeks.entries.map { it.name }
    )

    class Tagged(val key: String, val tag: String?, val fresh: Boolean)
    class FaceCommand(val part: String, val value: String)
    class Extracted(val text: String, val tagged: List<Tagged>, val commands: List<FaceCommand>)

    /**
     * Takes the emotion tags out of a raw model reply. Any short bracketed word counts as a tag ("[sighs]" must never be read
     * aloud either); only the known ones ([EMOTION_TAGS] and aliases) mean something. Longer brackets such as the
     * end-of-conversation marker are left alone. A tag holds for the sentences after it until the next tag.
     * "[part:VALUE]" tags ([FACE_PARTS], or "[face:default]") are face commands, collected apart from the emotions.
     */
    fun extractEmotionTags(raw: String): Extracted {
        val text = StringBuilder()
        class Mark(val pos: Int, val tag: String)
        val marks = ArrayList<Mark>()
        val commands = ArrayList<FaceCommand>()
        var last = 0
        for (match in TAG_RE.findAll(raw)) {
            text.append(raw, last, match.range.first)
            last = match.range.last + 1
            val name = match.groupValues[1].lowercase()
            val valueRaw = match.groups[2]?.value
            if (valueRaw != null) {
                val value = valueRaw.uppercase()
                if (name == "face" && value in FACE_RESET) commands.add(FaceCommand("face", "DEFAULT"))
                else if (FACE_PARTS[name]?.contains(value) == true) commands.add(FaceCommand(name, value))
                continue
            }
            val canonical = if (name in EMOTION_TAGS) name else TAG_ALIASES[name]
            if (canonical != null) marks.add(Mark(text.length, canonical))
        }
        text.append(raw, last, raw.length)
        val plain = text.toString()
        val tagged = ArrayList<Tagged>()
        var mark = -1
        for (m in SENTENCE_RE.findAll(plain)) {
            val sentence = m.value.trim()
            if (sentence.isEmpty()) continue
            val at = m.range.first + (m.value.length - m.value.trimStart().length)
            var fresh = false
            while (mark + 1 < marks.size && marks[mark + 1].pos <= at) { mark++; fresh = true }
            tagged.add(Tagged(keyOf(sentence), if (mark >= 0) marks[mark].tag else null, fresh))
        }
        return Extracted(plain.replace(Regex(" {2,}"), " ").trim(), tagged, commands)
    }

    /**
     * The face the avatar wears after face commands: [custom] (what an earlier command left, or null for the chosen face) with
     * each command applied to it in turn, starting from [base] (the chosen face). null = back to the chosen face.
     */
    fun applyFaceCommands(base: AvatarFace, custom: AvatarFace?, commands: List<FaceCommand>): AvatarFace? {
        var face = custom
        for (c in commands) {
            if (c.part == "face") { face = null; continue }
            val from = face ?: base
            face = when (c.part) {
                "eyes" -> from.copy(eyes = AvatarFace.Eyes.valueOf(c.value))
                "mouth" -> from.copy(mouth = AvatarFace.Mouth.valueOf(c.value))
                "brows" -> from.copy(brows = AvatarFace.Brows.valueOf(c.value))
                "cheeks" -> from.copy(cheeks = AvatarFace.Cheeks.valueOf(c.value))
                else -> from
            }
        }
        return face
    }

    /** The reply without any emotion tags. */
    fun stripEmotionTags(raw: String): String = extractEmotionTags(raw).text

    /** One sentence of a reply with its share of the speaking time and the mood it plays. */
    class Sentence(val text: String, val mood: String, val tag: String?, val explicit: Boolean, val start: Double, val end: Double)

    /**
     * Splits a reply into sentences with their share of the speaking time (by length, min a few characters so "Hi." is not
     * free) and the mood each plays. With [tagged] (from [extractEmotionTags]) the moods are the model's own; a sentence it left
     * untagged is 'inherit' (keeps the feeling of the one before). Without any tags the mood is guessed from the words, for the
     * safe moods only.
     */
    fun splitSentences(text: String, tagged: List<Tagged> = emptyList()): List<Sentence> {
        val parts = SENTENCE_RE.findAll(text).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
        if (parts.isEmpty()) return emptyList()
        val weights = parts.map { maxOf(8, it.length) }
        val total = weights.sum().toDouble()
        val usesTags = tagged.any { it.tag != null }
        var ptr = 0
        var acc = 0
        return parts.mapIndexed { i, s ->
            val start = acc / total
            acc += weights[i]
            val mood: String
            var tag: String? = null
            var fresh = false
            if (usesTags) {
                val key = keyOf(s)
                val at = tagged.withIndex().firstOrNull { (j, x) -> j >= ptr && x.key == key }?.index ?: -1
                if (at >= 0) { ptr = at + 1; tag = tagged[at].tag; fresh = tagged[at].fresh }
                mood = if (tag != null && fresh) EMOTION_TAGS.getValue(tag) else "inherit"
            } else {
                val guess = classifySentence(s)
                mood = if (guess in FALLBACK_MOODS) guess else "neutral"
            }
            Sentence(s, mood, tag, fresh, start, acc / total)
        }
    }

    /** The (already tag-free) reply with its emotion tags and face commands put back — for the model's own history. */
    fun withEmotionTags(text: String, tagged: List<Tagged>, commands: List<FaceCommand> = emptyList()): String {
        val faces = commands.joinToString(" ") { "[${it.part}:${it.value}]" }
        val body = if (tagged.any { it.tag != null }) {
            splitSentences(text, tagged).joinToString(" ") { if (it.explicit) "[${it.tag}] ${it.text}" else it.text }
        } else {
            text
        }
        return if (faces.isNotEmpty()) "$faces $body" else body
    }

    /** Rough speaking time of a reply in seconds — what the sentence shares are stretched over. */
    fun estimateSpeechSeconds(text: String): Double = maxOf(1.5, text.length / 14.0)

    /** Random pick that avoids anything in [recent] when there is any other choice. */
    fun pickFresh(list: List<String>?, recent: List<String>, rand: () -> Double): String? {
        if (list.isNullOrEmpty()) return null
        val fresh = list.filter { it !in recent }
        val pool = fresh.ifEmpty { list }
        return pool[(rand() * pool.size).toInt().coerceAtMost(pool.size - 1)]
    }

    /** The beat for one sentence's mood: an expression clip, a hand gesture and a resting face (each optional). */
    class Beat(val mood: String, val expression: String?, val gesture: String?, val face: String?)

    fun chooseBeat(
        mood: String,
        recent: List<String> = emptyList(),
        restrained: Boolean = false,
        hasHands: Boolean = true,
        explicit: Boolean = false,
        rand: () -> Double = { kotlin.random.Random.nextDouble() }
    ): Beat {
        val m = MOODS[mood] ?: MOODS.getValue("neutral")
        val exprs = if (restrained) m.expr.filter { it in RESTRAINED_EXPRESSIONS } else m.expr
        val gestures = if (restrained) m.gesture.filter { it in RESTRAINED_GESTURES } else m.gesture
        val chance = if (explicit) 1.0 else m.exprChance * (if (restrained) 0.6 else 1.0)
        // Restraint: an avatar that acts on every sentence looks restless. A plain sentence rarely changes anything, a felt one
        // usually changes the face and sometimes the hands.
        val plain = mood == "neutral"
        val gestureChance = if (plain) 0.25 else if (explicit) 0.6 else 0.4
        val faceChance = if (plain) 0.15 else if (explicit) 1.0 else 0.5
        return Beat(
            mood,
            if (exprs.isNotEmpty() && rand() < chance) pickFresh(exprs, recent, rand) else null,
            if (hasHands && gestures.isNotEmpty() && rand() < gestureChance) pickFresh(gestures, recent, rand) else null,
            if (m.face.isNotEmpty() && rand() < faceChance) pickFresh(m.face, recent, rand) else null
        )
    }
}
