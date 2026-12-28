package com.coloros.mcs

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

/** Exercises real OPush presenter entry points; no fixtures are rendered as screenshots. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w450dp-h800dp-notnight")
class ColorOsDesignJourneyTest {
    @get:Rule val compose=createEmptyComposeRule()
    @Test fun settingsHasNoSearchAndAppearanceRouteStillWorks(){
        val app=ApplicationProvider.getApplicationContext<Context>()
        assertEquals(ReleaseAppearance.Style.COUI,ReleaseAppearance.style(app))
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        val launch=app.packageManager.getLaunchIntentForPackage(app.packageName)!!
        ActivityScenario.launch<ReleaseActivity>(launch).use { s->
            s.onActivity { a->check(ConsoleSemantics.click(a.window.decorView,"设置")) }
            compose.onNodeWithText("通用").assertExists()
            compose.onNodeWithTag("coui-device-shield",useUnmergedTree=true).assertExists()
            compose.onNodeWithText("搜索设置",useUnmergedTree=true).assertDoesNotExist()
            compose.onNode(hasSetTextAction()).assertDoesNotExist()
            compose.onNodeWithText("外观").performClick()
            compose.onNodeWithText("界面风格").assertExists()
            compose.onNodeWithText("COUI").assertIsSelected()
            compose.onNodeWithText("主题模式").performClick()
            compose.onNodeWithText("深色").performClick()
            assertEquals(ReleaseAppearance.Mode.DARK,ReleaseAppearance.get(app))
            s.recreate();compose.onNodeWithText("COUI").assertIsSelected()
            compose.onNodeWithText("经典 OPush").performClick()
            assertEquals(ReleaseAppearance.Style.CLASSIC,ReleaseAppearance.style(app))
            assertEquals(ReleaseAppearance.Mode.DARK,ReleaseAppearance.get(app))
        }
    }
    @Test fun rootPageTitleSpacingMatchesNativeSearchControl(){
        val app=ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        val launch=app.packageManager.getLaunchIntentForPackage(app.packageName)!!
        ActivityScenario.launch<ReleaseActivity>(launch).use { s->
            fun go(label:String){
                s.onActivity { a->check(ConsoleSemantics.click(a.window.decorView,label)) }
                compose.waitForIdle()
            }
            fun gap(title:String,control:SemanticsMatcher):Float {
                val t=compose.onAllNodesWithText(title,useUnmergedTree=true).fetchSemanticsNodes().minBy{it.boundsInRoot.top}.boundsInRoot
                val c=compose.onNode(control,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
                return c.top-t.bottom
            }
            go("应用")
            val apps=gap("应用",hasSetTextAction())
            go("日志")
            val logs=gap("日志",hasTestTag("coui-root-log-tabs"))
            go("设置")
            val settings=gap("设置",hasTestTag("coui-root-settings-first-card"))
            assertTrue(apps>0f)
            assertEquals("Apps and logs title gaps",apps,logs,1f)
            assertEquals("Apps and settings title gaps",apps,settings,1f)
        }
    }
    @Test fun aboutOmitsHeadingAndKeepsProjectLinkInVersionCard(){
        val app=ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        val launch=app.packageManager.getLaunchIntentForPackage(app.packageName)!!
        ActivityScenario.launch<ReleaseActivity>(launch).use { s->
            s.onActivity { a->check(ConsoleSemantics.click(a.window.decorView,"设置")) }
            compose.onNodeWithText("关于").performClick()
            compose.onNodeWithText("版本信息").assertDoesNotExist()
            val info=hasAnyAncestor(hasTestTag("coui-about-group-0"))
            compose.onNode(hasText("版本") and info,useUnmergedTree=true).assertExists()
            compose.onNode(hasText("兼容 SDK 版本") and info,useUnmergedTree=true).assertExists()
            compose.onNode(hasText("项目主页") and info and hasClickAction()).assertExists()
            fun titleLayout(label:String):Pair<androidx.compose.ui.geometry.Rect,androidx.compose.ui.text.TextStyle>{
                val node=compose.onNode(hasText(label) and info,useUnmergedTree=true)
                val results=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                node.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult){it(results)}
                return node.fetchSemanticsNode().boundsInRoot to results.single().layoutInput.style
            }
            val version=titleLayout("版本")
            val sdk=titleLayout("兼容 SDK 版本")
            val project=titleLayout("项目主页")
            assertEquals(version.first.left,project.first.left,1f)
            assertEquals(sdk.first.left,project.first.left,1f)
            assertEquals(version.second.fontSize,project.second.fontSize)
            assertEquals(version.second.fontWeight,project.second.fontWeight)
            assertEquals(version.second.fontFamily,project.second.fontFamily)
            compose.onNodeWithText("致谢").assertExists()
            compose.onNodeWithText("COUI").assertExists()
        }
    }
}
