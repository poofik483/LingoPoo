package com.linguacall.app.avatar.model

/**
 * The hands slot: a static pose of the avatar's two cartoon gloves, always on screen (not only during
 * expressions). Combines with every other slot.
 *
 * [Group.CALM] holds the everyday stances — hands simply hanging down (or turned up), loosely resting,
 * on the hips — so the slot can look like a normal posture and not only like a pose struck for the camera.
 *
 * The same gloves the expressions use — when a clip needs its own hands (hiding, giggling, rubbing
 * hands…) the static ones step out of the way on that side and come back after it. Hands breathe with
 * the body, gesture while the avatar talks, lag behind hops, droop when sad and relax while it sleeps;
 * some poses have a small idle loop (waving, tapping fingers, kneading paws).
 *
 * The worn style can recolor the gloves, the cuffs and the pose's paw pads — see
 * [com.linguacall.app.avatar.ui.AvatarHandsRenderer].
 */
enum class AvatarHands(val label: String, val group: Group = Group.CALM) {
    NONE("No hands"),

    DOWN("Hands down", Group.CALM),
    UP("Hands up", Group.CALM),
    IN("Hands in", Group.CALM),
    RELAXED("Relaxed", Group.CALM),
    RELAXED_UP("Relaxed, up", Group.CALM),
    RELAXED_IN("Relaxed, in", Group.CALM),
    ONE_DOWN("One down", Group.CALM),
    CLASSIC("At chest", Group.CALM),
    CALM("Folded", Group.CALM),
    HIPS("On hips", Group.CALM),
    CROSSED("Crossed", Group.CALM),
    CHIN("Chin on hands", Group.CALM),

    CHEEKS("Cheeks", Group.CUTE),
    PAWS("Paws", Group.CUTE),
    POKE("Finger poke", Group.CUTE),
    COVER_MOUTH("Covering mouth", Group.CUTE),

    WAVE("Hello", Group.GESTURES),
    BYE("Bye-bye", Group.GESTURES),
    PEACE("Peace", Group.GESTURES),
    THUMBS_UP("Thumbs up", Group.GESTURES),
    ROCK("Rock", Group.GESTURES),
    IDEA("Idea ☝", Group.GESTURES),
    POINT_YOU("At you", Group.GESTURES),

    SURPRISE("Surprise", Group.FEELINGS),
    SHRUG("Shrug", Group.FEELINGS),
    HUG("Hugs", Group.FEELINGS),
    YAY("Yay!", Group.FEELINGS);

    /** Sections of the picker (all of them are still one slot). */
    enum class Group(val title: String) {
        CALM("Everyday"),
        CUTE("Cute"),
        GESTURES("Gestures"),
        FEELINGS("Feelings")
    }

    companion object {
        fun fromName(name: String?): AvatarHands = values().firstOrNull { it.name == name } ?: NONE
    }
}
