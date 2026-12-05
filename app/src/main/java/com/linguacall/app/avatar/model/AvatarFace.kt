package com.linguacall.app.avatar.model

/**
 * The resting face ("статичный вид"): what the avatar looks like when no expression is playing.
 * It is built from four independent parts — [eyes], [mouth], [brows], [cheeks] — so any combination
 * works; [AvatarFacePresets] names a few dozen good ones.
 *
 * The face stays alive on top of it: the eyes still wander and blink, the mouth moves while speaking,
 * expressions play over it and ease back into it, and falling asleep closes it.
 * [DEFAULT] is the original look — plain white pill eyes and nothing else.
 */
data class AvatarFace(
    val eyes: Eyes = Eyes.PLAIN,
    val mouth: Mouth = Mouth.NONE,
    val brows: Brows = Brows.NONE,
    val cheeks: Cheeks = Cheeks.NONE,
    /** How the mouth talks while speaking — see [Talk]. */
    val talk: Talk = Talk.OWN
) {
    /**
     * [OWN]: each mouth talks in its own way (smiles open a little, open mouths switch to normal speech, clenched
     * teeth part slightly). [NORMAL]: always an ordinary talking mouth — for faces whose resting mouth looks odd
     * when it moves (e.g. the awkward 😬 face).
     */
    enum class Talk { OWN, NORMAL }

    enum class Eyes(val label: String) {
        PLAIN("Plain"),
        PUPILS("With pupils"),
        BIG_PUPILS("Big pupils"),
        GLOSSY("Glossy"),
        TINY_PUPILS("Tiny pupils"),
        ROUND("Round"),
        SMALL("Dots"),
        HAPPY("^ ^"),
        CALM("∪ ∪"),
        SLEEPY("Sleepy"),
        SQUINT("Squint"),
        DETERMINED("Determined"),
        SAD("Sad"),
        TEARY("Teary"),
        WINK("Winking"),
        SIDE("Side-eye"),
        LOOK_UP("Looking up"),
        SQUEEZED("> <"),
        HEARTS("Hearts"),
        STARS("Stars")
    }

    enum class Mouth(val label: String) {
        NONE("No mouth"),
        SMALL_SMILE("Small smile"),
        SMILE("Smile"),
        BIG_SMILE("Big smile"),
        OPEN_SMILE("Open smile"),
        LAUGH("Laughing"),
        GRIN("Toothy grin"),
        TEETH("Teeth"),
        CAT(":3"),
        TONGUE("Tongue"),
        YUMMY("Yummy 😋"),
        SMIRK("Smirk"),
        FLAT("Flat"),
        WAVY("Wavy"),
        FROWN("Sad"),
        OPEN("Slightly open"),
        SMALL_O("Small \"o\""),
        O("Surprised \"O\""),
        SCREAM("Screaming"),
        CLENCHED("Clenched teeth")
    }

    enum class Brows(val label: String) {
        NONE("No brows"),
        CALM("Calm"),
        RAISED("Raised"),
        WORRIED("Worried"),
        ANGRY("Angry"),
        SKEPTIC("One raised")
    }

    enum class Cheeks(val label: String) {
        NONE("No blush"),
        BLUSH("Blush"),
        SHY("Blush ///"),
        FLUSH("Flustered")
    }

    val isDefault: Boolean get() = this == DEFAULT

    companion object {
        val DEFAULT = AvatarFace()
    }
}

/** Named resting faces, grouped for the lab's picker. */
object AvatarFacePresets {

    data class Preset(val id: String, val name: String, val face: AvatarFace)

    private fun p(id: String, name: String, eyes: AvatarFace.Eyes, mouth: AvatarFace.Mouth = AvatarFace.Mouth.NONE,
                  brows: AvatarFace.Brows = AvatarFace.Brows.NONE, cheeks: AvatarFace.Cheeks = AvatarFace.Cheeks.NONE,
                  talk: AvatarFace.Talk = AvatarFace.Talk.OWN) =
        Preset(id, name, AvatarFace(eyes, mouth, brows, cheeks, talk))

    val GROUPS: List<Pair<String, List<Preset>>> = listOf(
        "Calm" to listOf(
            p("default", "Default", AvatarFace.Eyes.PLAIN),
            p("cute", "Cute", AvatarFace.Eyes.PUPILS, AvatarFace.Mouth.SMALL_SMILE),
            p("calm", "Peaceful", AvatarFace.Eyes.CALM, AvatarFace.Mouth.SMALL_SMILE),
            p("attentive", "Attentive", AvatarFace.Eyes.BIG_PUPILS, AvatarFace.Mouth.FLAT, AvatarFace.Brows.CALM),
            p("sleepy", "Sleepy", AvatarFace.Eyes.SLEEPY, AvatarFace.Mouth.SMALL_O),
            p("bored", "Bored", AvatarFace.Eyes.SLEEPY, AvatarFace.Mouth.FLAT, AvatarFace.Brows.CALM),
            p("dots", "Dots", AvatarFace.Eyes.SMALL, AvatarFace.Mouth.SMALL_SMILE)
        ),
        "Joy" to listOf(
            p("smile", "Smile", AvatarFace.Eyes.PUPILS, AvatarFace.Mouth.SMILE, AvatarFace.Brows.CALM),
            p("happy", "Happy", AvatarFace.Eyes.HAPPY, AvatarFace.Mouth.OPEN_SMILE),
            p("laugh", "Laughing", AvatarFace.Eyes.HAPPY, AvatarFace.Mouth.LAUGH, AvatarFace.Brows.RAISED),
            p("pleased", "Pleased", AvatarFace.Eyes.CALM, AvatarFace.Mouth.BIG_SMILE, cheeks = AvatarFace.Cheeks.BLUSH),
            p("toothy", "Toothy", AvatarFace.Eyes.HAPPY, AvatarFace.Mouth.GRIN),
            p("starry", "Excitement", AvatarFace.Eyes.STARS, AvatarFace.Mouth.LAUGH, AvatarFace.Brows.RAISED),
            p("in_love", "In love", AvatarFace.Eyes.HEARTS, AvatarFace.Mouth.SMILE, cheeks = AvatarFace.Cheeks.BLUSH)
        ),
        "Cute" to listOf(
            p("kitty", "Kitty", AvatarFace.Eyes.HAPPY, AvatarFace.Mouth.CAT, cheeks = AvatarFace.Cheeks.BLUSH),
            p("shy", "Shy", AvatarFace.Eyes.GLOSSY, AvatarFace.Mouth.WAVY, AvatarFace.Brows.WORRIED, AvatarFace.Cheeks.SHY),
            p("tongue", "Bleh", AvatarFace.Eyes.WINK, AvatarFace.Mouth.TONGUE),
            p("yummy", "Yummy", AvatarFace.Eyes.HAPPY, AvatarFace.Mouth.YUMMY, cheeks = AvatarFace.Cheeks.BLUSH),
            p("pleading", "Pleading", AvatarFace.Eyes.GLOSSY, AvatarFace.Mouth.FROWN, AvatarFace.Brows.WORRIED),
            p("bunny", "Bunny", AvatarFace.Eyes.BIG_PUPILS, AvatarFace.Mouth.TEETH, AvatarFace.Brows.RAISED)
        ),
        "Trickery" to listOf(
            p("wink", "Winking", AvatarFace.Eyes.WINK, AvatarFace.Mouth.SMIRK),
            p("smug", "Smug", AvatarFace.Eyes.SQUINT, AvatarFace.Mouth.SMIRK, AvatarFace.Brows.SKEPTIC),
            p("side_eye", "Side-eye", AvatarFace.Eyes.SIDE, AvatarFace.Mouth.FLAT, AvatarFace.Brows.SKEPTIC),
            p("determined", "Determined", AvatarFace.Eyes.DETERMINED, AvatarFace.Mouth.FLAT, AvatarFace.Brows.ANGRY),
            p("thinking", "Thinking", AvatarFace.Eyes.LOOK_UP, AvatarFace.Mouth.WAVY, AvatarFace.Brows.SKEPTIC)
        ),
        "Surprise" to listOf(
            p("surprised", "Surprised", AvatarFace.Eyes.ROUND, AvatarFace.Mouth.O, AvatarFace.Brows.RAISED),
            p("shocked", "Shocked", AvatarFace.Eyes.TINY_PUPILS, AvatarFace.Mouth.SCREAM, AvatarFace.Brows.RAISED),
            p("oh", "Oh!", AvatarFace.Eyes.PUPILS, AvatarFace.Mouth.SMALL_O, AvatarFace.Brows.RAISED),
            p("awkward", "Awkward", AvatarFace.Eyes.TINY_PUPILS, AvatarFace.Mouth.CLENCHED, AvatarFace.Brows.WORRIED, talk = AvatarFace.Talk.NORMAL)
        ),
        "Sadness & anger" to listOf(
            p("sad", "Sad", AvatarFace.Eyes.SAD, AvatarFace.Mouth.FROWN, AvatarFace.Brows.WORRIED),
            p("teary", "About to cry", AvatarFace.Eyes.TEARY, AvatarFace.Mouth.WAVY, AvatarFace.Brows.WORRIED),
            p("squeezed", "Squeezed shut", AvatarFace.Eyes.SQUEEZED, AvatarFace.Mouth.WAVY, AvatarFace.Brows.WORRIED),
            p("grumpy", "Grumpy", AvatarFace.Eyes.DETERMINED, AvatarFace.Mouth.CLENCHED, AvatarFace.Brows.ANGRY),
            p("pout", "Pout", AvatarFace.Eyes.SIDE, AvatarFace.Mouth.FROWN, AvatarFace.Brows.ANGRY, AvatarFace.Cheeks.FLUSH)
        )
    )

    val ALL: List<Preset> = GROUPS.flatMap { it.second }

    fun byId(id: String?): Preset? = ALL.firstOrNull { it.id == id }
}
