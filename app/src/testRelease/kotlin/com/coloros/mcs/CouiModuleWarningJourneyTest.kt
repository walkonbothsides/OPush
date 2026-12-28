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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercise the actual COUI advanced page as its shared Root snapshot evolves. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w450dp-h800dp-notnight")
class CouiModuleWarningJourneyTest {
    @get:Rule val ui=createEmptyComposeRule()

    @Test fun nativeModuleTipIsIndependentOfControlsAndDisappearsWhenReady(){
        val app=ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        var chooseCalls=0
        var targetCalls=0
        lateinit var advanced:ConsoleAdvanced
        fun module(pending:Boolean,available:Boolean,detail:String)=ConsoleAdvanced.State(
            ServiceRegion.Selection.AUTOMATIC,false,"",available,
            if(available)"一加 15" else "",if(available)"0 个应用" else "",pending,detail)
        ActivityScenario.launch<ReleaseActivity>(app.packageManager.getLaunchIntentForPackage(app.packageName)!!).use { scenario ->
            scenario.onActivity { activity ->
                advanced=ConsoleAdvanced(activity,{null},{},{chooseCalls++},{targetCalls++})
                advanced.show(module(true,false,"正在检查 Zygisk 模块…"))
                activity.setContentView(consoleView(activity){advanced.ColorOsPage{}})
            }
            fun update(value:ConsoleAdvanced.State){scenario.onActivity{advanced.show(value)};ui.waitForIdle()}
            val model=ui.onNodeWithText("伪装机型")
            val targets=ui.onNodeWithText("Zygisk 目标应用")
            ui.onNodeWithTag("coui-module-probing",useUnmergedTree=true).assertExists()
            ui.onNodeWithTag("coui-module-warning",useUnmergedTree=true).assertDoesNotExist()
            model.assertIsNotEnabled();targets.assertIsNotEnabled()

            val missing=ZygiskTargetManager.failureForExit(42,"").userMessage()
            assertEquals("未安装 OPush Zygisk 模块",missing)
            update(module(false,false,missing))
            ui.onNodeWithTag("coui-module-probing",useUnmergedTree=true).assertDoesNotExist()
            val tip=ui.onNodeWithTag("coui-module-warning",useUnmergedTree=true)
            tip.assertExists();ui.onNodeWithText(missing).assertExists()
            val warning=tip.fetchSemanticsNode().boundsInRoot
            val controls=ui.onNodeWithTag("coui-module-controls",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            assertTrue("Warning should be a separate strip above the disabled card",warning.bottom<=controls.top)
            val region=ui.onNodeWithText("推送区域").fetchSemanticsNode().boundsInRoot
            assertTrue("Warning is the first item, before the region",warning.bottom<=region.top)
            assertEquals(warning.left,controls.left,1f)
            assertEquals(warning.right,controls.right,1f)
            model.assertIsNotEnabled();targets.assertIsNotEnabled()
            val denied=ZygiskTargetManager.failureForExit(41,"").userMessage()
            update(module(false,false,denied))
            ui.onNodeWithText(missing).assertDoesNotExist();ui.onNodeWithText(denied).assertExists()
            model.assertIsNotEnabled();targets.assertIsNotEnabled()
            update(module(false,true,""))
            tip.assertDoesNotExist()
            ui.onNodeWithText(denied).assertDoesNotExist()
            model.assertIsEnabled();targets.assertIsEnabled()
            model.performClick();targets.performClick()
            assertEquals(1,chooseCalls);assertEquals(1,targetCalls)
        }
    }
}