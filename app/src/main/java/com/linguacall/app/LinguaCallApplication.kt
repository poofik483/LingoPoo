package com.linguacall.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.linguacall.app.ui.common.applyAppBackground
import com.linguacall.app.data.SettingsRepository
import com.linguacall.app.data.applyAppLanguage
import com.linguacall.app.ui.common.applyLauncherIconIfNeeded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class LinguaCallApplication : Application() {

    /**
     * Outlives any single Activity/Fragment — for background work that
     * should finish even if the screen that started it is gone by the
     * time the network reply comes back. Today's only user:
     * `CallActivity.launchAssessment`, whose end-of-call assessment
     * request shouldn't get cancelled just because the learner tapped
     * "Done" on the summary dialog before it finished. `SupervisorJob` so
     * one failed request can never cancel another running alongside it.
     */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Activities currently started — 0 means nothing of the app is on screen. */
    private var startedActivities = 0

    override fun onCreate() {
        super.onCreate()
        // Re-apply the saved interface language on every cold start,
        // before any Activity inflates its views/strings.
        // Key / model rotation and the model log read these from anywhere a request is made.
        com.linguacall.app.data.network.KeyRotation.init(this)
        com.linguacall.app.data.network.ModelLog.init(this)
        val settings = SettingsRepository(this)
        applyAppLanguage(settings.appLanguage)
        // Before any Activity resolves a colour: day/night decides which
        // of values/ and values-night/ every surface comes from.
        applyAppBackground(settings.appBackground)
        trackForegroundForLauncherIcon()
    }

    /**
     * Swaps the launcher icon to match the chosen accent theme, but only
     * once the app has left the screen — see [applyLauncherIconIfNeeded]
     * for why doing it in the foreground crashed the app.
     *
     * Counting started (not resumed) activities distinguishes "the user
     * left" from "one screen handed off to another": moving between
     * Activities overlaps, so the count never reaches 0 mid-navigation.
     *
     * [Activity.isChangingConfigurations] is the other half, and the part
     * that was missing: `recreate()` — which is exactly what applying a
     * theme does — stops the Activity *before* starting the new instance,
     * with no overlap. The count therefore does hit 0 mid-theme-change,
     * and swapping the icon there killed the very task the user was
     * looking at. That flag is true throughout a recreate, so it's what
     * separates "going away" from "coming straight back".
     */
    private fun trackForegroundForLauncherIcon() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities--
                if (startedActivities <= 0 && !activity.isChangingConfigurations) {
                    applyLauncherIconIfNeeded()
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
