package com.linguacall.app

import android.os.Bundle
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.linguacall.app.ui.common.appAccentColor
import com.linguacall.app.ui.common.applyAccentThemeOverlay
import com.linguacall.app.ui.common.applyBottomInsetOnly
import com.linguacall.app.ui.common.applyImeResize
import com.linguacall.app.ui.home.HomeFragment
import com.linguacall.app.ui.practice.PracticeFragment
import com.linguacall.app.ui.profile.ProfileFragment
import com.linguacall.app.ui.settings.SettingsFragment

class MainActivity : AppCompatActivity() {

    private enum class Tab { HOME, PRACTICE, PROFILE, SETTINGS }

    private var currentTab: Tab? = null
    private val fragments = mutableMapOf<Tab, Fragment>()

    override fun onCreate(savedInstanceState: Bundle?) {
        applyAccentThemeOverlay()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        applyBottomInsetOnly(findViewById(R.id.bottomNavCard))
        // Practice exercises take typed answers — see applyImeResize.
        applyImeResize()

        findViewById<LinearLayout>(R.id.navHome).setOnClickListener { selectTab(Tab.HOME) }
        findViewById<LinearLayout>(R.id.navPractice).setOnClickListener { selectTab(Tab.PRACTICE) }
        findViewById<LinearLayout>(R.id.navProfile).setOnClickListener { selectTab(Tab.PROFILE) }
        findViewById<LinearLayout>(R.id.navSettings).setOnClickListener { selectTab(Tab.SETTINGS) }

        if (savedInstanceState == null) {
            selectTab(Tab.HOME)
        } else {
            // After a recreate (theme change, rotation) the FragmentManager
            // restores the fragment itself, but the nav highlight is still
            // whatever the layout hardcodes — Call. Restoring currentTab
            // alone left the bar pointing at the wrong tab, so re-tint it
            // here, and adopt the restored fragment so switching away and
            // back doesn't build a second copy of it.
            val restored = Tab.entries.getOrNull(savedInstanceState.getInt(STATE_TAB, 0)) ?: Tab.HOME
            currentTab = restored
            supportFragmentManager.findFragmentById(R.id.fragmentContainer)?.let { fragments[restored] = it }
            updateNavHighlight(restored)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        currentTab?.let { outState.putInt(STATE_TAB, it.ordinal) }
    }

    /** Lets another screen (e.g. Home's "add a key first" prompt) jump straight to the Settings tab. */
    fun openSettingsTab() {
        findViewById<LinearLayout>(R.id.navSettings).performClick()
    }

    private fun selectTab(tab: Tab) {
        if (currentTab == tab) return
        currentTab = tab

        val fragment = fragments.getOrPut(tab) {
            when (tab) {
                Tab.HOME -> HomeFragment()
                Tab.PRACTICE -> PracticeFragment()
                Tab.PROFILE -> ProfileFragment()
                Tab.SETTINGS -> SettingsFragment()
            }
        }

        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
            .commit()

        updateNavHighlight(tab)
    }

    private fun updateNavHighlight(tab: Tab) {
        val selectedColor = appAccentColor()
        val unselectedColor = ContextCompat.getColor(this, R.color.bottom_nav_unselected)

        val items = mapOf(
            Tab.HOME to R.id.navHome,
            Tab.PRACTICE to R.id.navPractice,
            Tab.PROFILE to R.id.navProfile,
            Tab.SETTINGS to R.id.navSettings
        )
        val icons = mapOf(
            Tab.HOME to R.id.navHomeIcon,
            Tab.PRACTICE to R.id.navPracticeIcon,
            Tab.PROFILE to R.id.navProfileIcon,
            Tab.SETTINGS to R.id.navSettingsIcon
        )
        val labels = mapOf(
            Tab.HOME to R.id.navHomeLabel,
            Tab.PRACTICE to R.id.navPracticeLabel,
            Tab.PROFILE to R.id.navProfileLabel,
            Tab.SETTINGS to R.id.navSettingsLabel
        )

        for (t in Tab.entries) {
            val isSelected = t == tab
            val color = if (isSelected) selectedColor else unselectedColor
            // Like voicetts: the selected tab is shown ONLY by tinting its
            // icon/label below — no persistent background behind it.
            // isSelected is still set (bg_nav_item_selectable has no
            // state_selected layer, only the press ripple) purely for
            // accessibility/state consistency.
            findViewById<LinearLayout>(items.getValue(t)).isSelected = isSelected
            findViewById<ImageView>(icons.getValue(t)).imageTintList =
                android.content.res.ColorStateList.valueOf(color)
            findViewById<TextView>(labels.getValue(t)).setTextColor(color)
        }
    }

    companion object {
        private const val STATE_TAB = "state_tab"
    }
}
