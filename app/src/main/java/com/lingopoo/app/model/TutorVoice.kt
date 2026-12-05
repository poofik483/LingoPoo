package com.lingopoo.app.model

/**
 * A tutor voice available for cloud TTS playback. Fish Audio uses a
 * `reference_id`; ElevenLabs uses a `voice_id`.
 */
data class TutorVoice(val id: String, val name: String, val language: String)

object TutorVoiceCatalog {
    val voices: List<TutorVoice> = listOf(
        TutorVoice("9a9cf47702da476aa4629e2506d4a857", "Hannah", "en"),
        TutorVoice("bf322df2096a46f18c579d0baa36f41d", "Adrian", "en")
    )

    val default: TutorVoice = voices.first()

    val legacyFishVoiceIds: Set<String> = setOf(
        "df3144db39a34a02bdeeb2d3ad172211", "036fa03501204feeace433d2a0f46bcf",
        "6dc11f3f67a543f6ad4537a4a347e224", "a2e5329824cf499bb23f05d3df98a983",
        "8d7224f304a44323bdfbb049cff128ff", "413ec62e8a25441699ea01839d9fcf8e",
        "030821e263244933a7209e037bfbb3b5", "287a9a01a5d241a6bccf43f199a89109",
        "99af5cb2dfe2478c83cb6fc991feb216", "3470897af0314b41956a6f26a99a2d2d",
        "09f3f59b50254dc29f419fde998fd474", "e5d3af1e493a49249de46678162c5c55",
        "d9dcbd30d73546bb96c478b4769fb365", "13e36c53729d475dae8c6d34967f2889",
        "616f682a204b46729b8886dd661f5c3c", "8c3ffc55cd4d4ad1ad10eded8d063369",
        "580d3b8857ac45d69f32912f57f112c6", "98655a12fa944e26b274c535e5e03842",
        "22bff164a7104976ba3ade3b7ec1877c", "fb43143e46f44cc6ad7d06230215bab6",
        "5233336f5f44460ea0902b0802375451", "52e1cdfca8cd40edb14226204e82cf66",
        "ce3b16c14af54adebba5ebe50a3d4417", "7a3ace23de0d4255b3d2e2cf3b4c536f"
    )
    val legacyElevenLabsVoiceIds: Set<String> = setOf(
        "XJVfsOvSwUXluggMM5Jj", "xcVbjGhhLIoKi3va6mAe",
        "yj30vwTGJxSHezdAGsv9", "pVnrL6sighQX7hVz89cp"
    )

    /** The same for ElevenLabs: voice_ids (not Fish reference ids). */
    val elevenLabsVoices: List<TutorVoice> = listOf(
        TutorVoice("pNInz6obpgDQGcFmaJgB", "Adam", "en"),
        TutorVoice("EXAVITQu4vr4xnSDxMaL", "Alice", "en")
    )

    val elevenLabsDefault: TutorVoice = elevenLabsVoices.first()
}
