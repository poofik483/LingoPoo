package com.linguacall.app.avatar.ui

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `clip_cases.json` holds animations (valid, with warnings and broken) together with what the web app's own
 * `parseAnimation` (js/avatarClipJson.js) answered for each: the normalized animation, the errors and the warnings. The Android
 * port has to answer the same, because an animation written (or fixed) against one app is pasted into the other.
 */
class AvatarClipJsonTest {

    private val cases: JSONArray by lazy {
        JSONArray(javaClass.classLoader!!.getResourceAsStream("clip_cases.json")!!.bufferedReader(Charsets.UTF_8).readText())
    }

    private fun strings(a: JSONArray): List<String> = (0 until a.length()).map { a.getString(it) }

    @Test
    fun parsingMatchesTheWebParser() {
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val input = case.opt("input")
            val result = AvatarClipJson.parseAnimation(input)
            val expected = case.opt("animation")
            assertEquals("errors of case $i", strings(case.getJSONArray("errors")), result.errors)
            assertEquals("warnings of case $i", strings(case.getJSONArray("warnings")), result.warnings)
            if (expected is JSONObject) {
                assertNotNull("case $i should parse", result.animation)
                assertTrue("animation of case $i:\nexpected $expected\nactual   ${result.animation}", expected.similar(result.animation))
            } else {
                assertNull("case $i should be rejected", result.animation)
            }
        }
    }

    @Test
    fun aNormalizedAnimationParsesAgainUnchanged() {
        val first = AvatarClipJson.parseAnimation(cases.getJSONObject(1).getJSONObject("input")).animation!!
        val again = AvatarClipJson.parseAnimation(JSONObject(first.toString()))
        assertTrue(again.errors.isEmpty())
        assertTrue(first.similar(again.animation))
    }

    @Test
    fun importAcceptsAnExportWrapperABareArrayAndASingleAnimation() {
        val one = """{"name":"Blink","durationMs":800,"pose":{"OPEN_L":[[100,0],[300,1]]}}"""
        assertEquals(1, AvatarClipJson.parseAnimations(one).animations.size)
        assertEquals(1, AvatarClipJson.parseAnimations("[$one]").animations.size)
        assertEquals(1, AvatarClipJson.parseAnimations("""{"version":1,"animations":[$one]}""").animations.size)
        assertTrue(AvatarClipJson.parseAnimations("[]").errors.isNotEmpty())
        val broken = runCatching { AvatarClipJson.parseAnimations("{nope") }.exceptionOrNull()
        assertTrue(broken is IllegalArgumentException && broken.message!!.startsWith("JSON:"))
    }
}
