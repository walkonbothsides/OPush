package com.coloros.mcs

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w393dp-h750dp-notnight")
class ConsoleAppearanceJourneyTest {
    @get:Rule val compose=createEmptyComposeRule()
    private fun byDesc(v: View, label:String):View? {
        if(v.contentDescription?.toString()==label)return v
        if(v is ViewGroup)for(i in 0 until v.childCount)byDesc(v.getChildAt(i),label)?.let{return it}
        return null
    }
    @Test fun launcherSettingsAppearance_twoIndependentPreferencesAndNavigation() {
        val app=ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.CLASSIC)
        app.getSharedPreferences(ReleaseServiceController.STATE,Context.MODE_PRIVATE).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        val launcher=app.packageManager.getLaunchIntentForPackage(app.packageName)?:error("Missing launcher")
        assertEquals(ReleaseActivity::class.java.name,launcher.component?.className)
        ActivityScenario.launch<ReleaseActivity>(launcher).use { scenario ->
            compose.onNodeWithText("推送服务已停用").assertExists()
            scenario.onActivity { activity -> assertTrue(ConsoleSemantics.click(activity.window.decorView,"设置")) }
            compose.onNodeWithText("外观").performClick()
            compose.onNodeWithText("经典 OPush").assertIsSelected()
            compose.onNodeWithText("跟随系统").assertIsSelected()
            compose.onNodeWithText("COUI",useUnmergedTree=false).performClick()
            compose.onNodeWithText("COUI").assertIsSelected()
            // The ColorOS 17 presentation is an actual OverlayDropdownPreference; its current
            // value is displayed by the collapsed row. Classic retains the three illustrated tiles.
            assertEquals(ReleaseAppearance.Mode.SYSTEM,ReleaseAppearance.get(app))
            compose.onNodeWithText("主题模式").performClick()
            compose.onNodeWithText("浅色").performClick()
            compose.onNodeWithText("COUI").assertIsSelected()
            assertEquals(ReleaseAppearance.Mode.LIGHT,ReleaseAppearance.get(app))
            scenario.recreate()
            compose.onNodeWithText("COUI").assertIsSelected()
            compose.onNodeWithText("浅色").assertExists()
            compose.onNodeWithText("当前使用默认背景").assertExists()
            compose.onNodeWithText("经典 OPush").performClick()
            compose.onNodeWithText("经典 OPush").assertIsSelected()
            compose.onNodeWithText("浅色").assertIsSelected()
            scenario.onActivity { it.onBackPressed() }
            compose.onNodeWithText("通知转发").assertExists()
            assertEquals(ReleaseAppearance.Style.CLASSIC,ReleaseAppearance.style(app))
            assertEquals(ReleaseAppearance.Mode.LIGHT,ReleaseAppearance.get(app))
        }
    }
}
