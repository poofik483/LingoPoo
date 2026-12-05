package com.linguacall.app.model

import com.linguacall.app.R

/** A real-life situation the tutor role-plays with the learner. */
enum class Scenario(val id: String, val titleRes: Int) {
    SMALL_TALK("small_talk", R.string.scenario_small_talk),
    RESTAURANT("restaurant", R.string.scenario_restaurant),
    AIRPORT("airport", R.string.scenario_airport),
    SHOPPING("shopping", R.string.scenario_shopping),
    DIRECTIONS("directions", R.string.scenario_directions);

    companion object {
        fun fromId(id: String?): Scenario = entries.firstOrNull { it.id == id } ?: SMALL_TALK
    }
}
