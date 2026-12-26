package com.assistant.opener.ui

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

object EdgeToEdgeHelper {

    fun apply(activity: Activity, rootView: View, topBarView: View, bottomScrollView: View) {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val isNightMode = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isNightMode
            isAppearanceLightNavigationBars = !isNightMode
        }

        val topLeft = topBarView.paddingLeft
        val topTop = topBarView.paddingTop
        val topRight = topBarView.paddingRight
        val topBottom = topBarView.paddingBottom

        val botLeft = bottomScrollView.paddingLeft
        val botTop = bottomScrollView.paddingTop
        val botRight = bottomScrollView.paddingRight
        val botBottom = bottomScrollView.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topBarView.setPadding(
                topLeft + bars.left,
                topTop + bars.top,
                topRight + bars.right,
                topBottom
            )
            bottomScrollView.setPadding(
                botLeft + bars.left,
                botTop,
                botRight + bars.right,
                botBottom + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(rootView)
    }
}
