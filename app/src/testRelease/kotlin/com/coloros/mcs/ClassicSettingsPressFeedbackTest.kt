package com.coloros.mcs

import android.content.Context
import androidx.compose.ui.ExperimentalComposeUiApi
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

/** Inspect actual settings row layout modifiers and touch semantics in both classic color modes.
 * Robolectric's window PixelCopy does not support these native graphics surfaces. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w450dp-h800dp-notnight")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalComposeUiApi::class)
class ClassicSettingsPressFeedbackTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val app:Context get()=ApplicationProvider.getApplicationContext()

    @Test fun classicLightSettingsRowsKeepRoundedHitAreaWithoutPressTint()=check(ReleaseAppearance.Mode.LIGHT)
    @Test fun classicDarkSettingsRowsKeepRoundedHitAreaWithoutPressTint()=check(ReleaseAppearance.Mode.DARK)

    private fun check(mode:ReleaseAppearance.Mode){
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.CLASSIC)
        ReleaseAppearance.set(app,mode)
        ActivityScenario.launch<ReleaseActivity>(app.packageManager.getLaunchIntentForPackage(app.packageName)!!).use{scenario->
            ui.waitForIdle()
            ui.onNodeWithTag("classic-dock-tab-3").performClick()
            ui.waitForIdle()
            verifyRow("外观")
            verifyRow("推送服务")
            ui.onNodeWithText("高级设置").assertExists()
            ui.onNode(hasText("外观") and hasClickAction()).performClick()
            ui.waitForIdle()
            ui.onNodeWithText("界面风格").assertExists()
            scenario.onActivity{ it.onBackPressed() }
            ui.waitForIdle()
            ui.onNodeWithText("高级设置").assertExists()
        }
    }

    private fun verifyRow(label:String){
        val node=ui.onNode(hasText(label) and hasClickAction())
        node.assertIsEnabled()
        val info=node.fetchSemanticsNode().layoutInfo
        val mods=info.getModifierInfo().map{it.modifier.toString()}
        val factories=info.getModifierInfo().flatMap{item->
            val element=item.modifier
            element.javaClass.declaredFields.filter{
                androidx.compose.foundation.IndicationNodeFactory::class.java.isAssignableFrom(it.type)
            }.map{field->field.isAccessible=true;field.get(element)?.javaClass?.simpleName}
        }
        assertTrue("Missing scoped no-press indication for $label: $factories",
            factories.contains("ClassicSettingsNoPressIndication"))
        assertTrue("Missing rounded clipping layer for $label: $mods",
            mods.any{it.contains("clip=true",ignoreCase=true) && it.contains("RoundedCornerShape")}
            || mods.any{it.contains("clip=true",ignoreCase=true) && it.contains("CornerSize")})
        val bounds=node.fetchSemanticsNode().boundsInRoot
        assertTrue("settings hit area shrunk", bounds.height>=48*app.resources.displayMetrics.density)
        node.performTouchInput{down(center);advanceEventTime(80);cancel()}
        ui.waitForIdle()
        ui.onNodeWithText("高级设置").assertExists()
    }
}
