package com.assistant.opener

import android.app.Application
import com.google.android.material.color.DynamicColors

/**
 * Application entry applying Material 3 Dynamic Color on Android 12+ with zero extra startup cost.
 */
class AssistLauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}
