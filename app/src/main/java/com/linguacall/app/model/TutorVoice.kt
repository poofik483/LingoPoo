package com.linguacall.app.model

/**
 * A tutor voice available for TTS playback. Reuses the exact
 * fish.audio `reference_id`s already curated in the reference project
 * (see its `FishVoiceOption`/`FishVoiceCatalog`) so that wiring up a
 * real Fish Audio TTS client later is a drop-in — this app doesn't
 * call any TTS API yet, this is purely the selection UI.
 */
data class TutorVoice(val id: String, val name: String, val language: String)

object TutorVoiceCatalog {
    val voices: List<TutorVoice> = listOf(
        TutorVoice("df3144db39a34a02bdeeb2d3ad172211", "Miyuki", "ru"),
        TutorVoice("036fa03501204feeace433d2a0f46bcf", "Asa", "ru"),
        TutorVoice("6dc11f3f67a543f6ad4537a4a347e224", "Mita", "ru"),
        TutorVoice("a2e5329824cf499bb23f05d3df98a983", "Professional", "ru"),
        TutorVoice("8d7224f304a44323bdfbb049cff128ff", "Aiobahn", "ru"),
        TutorVoice("413ec62e8a25441699ea01839d9fcf8e", "Professional 2", "ru"),
        TutorVoice("030821e263244933a7209e037bfbb3b5", "Ayanami Rei", "ru"),
        TutorVoice("287a9a01a5d241a6bccf43f199a89109", "Ester", "ru"),
        TutorVoice("99af5cb2dfe2478c83cb6fc991feb216", "Calm", "ru"),
        TutorVoice("3470897af0314b41956a6f26a99a2d2d", "Marinett", "ru"),
        TutorVoice("09f3f59b50254dc29f419fde998fd474", "Toph", "ru"),
        TutorVoice("e5d3af1e493a49249de46678162c5c55", "Zarina", "ru"),
        TutorVoice("d9dcbd30d73546bb96c478b4769fb365", "Vlada", "ru"),
        TutorVoice("13e36c53729d475dae8c6d34967f2889", "Reze", "ru"),
        TutorVoice("616f682a204b46729b8886dd661f5c3c", "Woman", "ru"),
        TutorVoice("8c3ffc55cd4d4ad1ad10eded8d063369", "Utena", "ru"),
        TutorVoice("580d3b8857ac45d69f32912f57f112c6", "Nora", "ru"),
        TutorVoice("98655a12fa944e26b274c535e5e03842", "E-girl", "en"),
        TutorVoice("22bff164a7104976ba3ade3b7ec1877c", "E-girl 2", "en"),
        TutorVoice("fb43143e46f44cc6ad7d06230215bab6", "Megan", "en"),
        TutorVoice("5233336f5f44460ea0902b0802375451", "Tenisha", "en"),
        TutorVoice("52e1cdfca8cd40edb14226204e82cf66", "Sultry", "en"),
        TutorVoice("ce3b16c14af54adebba5ebe50a3d4417", "Dolly", "en"),
        TutorVoice("7a3ace23de0d4255b3d2e2cf3b4c536f", "Aly", "en")
    )

    val default: TutorVoice = voices.first()

    /** The same for ElevenLabs: voice_ids (not Fish reference ids). */
    val elevenLabsVoices: List<TutorVoice> = listOf(
        TutorVoice("XJVfsOvSwUXluggMM5Jj", "Stephanie", "en"),
        TutorVoice("xcVbjGhhLIoKi3va6mAe", "Viktoriya", "ru")
    )

    val elevenLabsDefault: TutorVoice = elevenLabsVoices.first()
}
