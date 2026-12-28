package com.coloros.mcs

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w450dp-h800dp-notnight")
class SharedCouiDockJourneyTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val labels=listOf("状态","应用","日志","设置")
    private val tabRole=SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.Tab)
    // Robolectric compose test registry contains attached, INVISIBLE classic ComposeViews;
    // distinguish the actual native dock, while independently checking no extra native tabs.
    private fun nativeTab(name:String)=tabRole and hasText(name) and
        !SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)
    private fun tab(name:String)=tabRole and hasTestTag("coui-dock-item-"+labels.indexOf(name))
    private fun ids()=labels.map { name->
        ui.onAllNodes(nativeTab(name)).assertCountEquals(1)
        ui.onAllNodes(tab(name)).assertCountEquals(1)
        ui.onNode(tab(name)).assert(hasText(name)).fetchSemanticsNode().id
    }
    private fun shellBounds()=ui.onNodeWithTag("coui-dock-shell").fetchSemanticsNode().boundsInRoot
    private fun hiddenClassic(s:ActivityScenario<ReleaseActivity>):android.view.View {
        lateinit var root:android.view.View
        s.onActivity { a->
            root=org.robolectric.util.ReflectionHelpers.getField(a,"root")
            assertEquals("Classic shell must not be visible with native COUI dock",android.view.View.INVISIBLE,root.visibility)
        }
        return root
    }
    private fun selected(name:String)=ui.onNode(tab(name)).assertIsSelected()
    private fun advance(ms:Long){
        Snapshot.sendApplyNotifications()
        repeat(((ms+15)/16).toInt()){
            ui.mainClock.advanceTimeByFrame()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2))
        };ui.waitForIdle()
    }
    private fun start(motion:Boolean):ActivityScenario<ReleaseActivity>{
        val app=ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,if(motion)1f else 0f)
        return ActivityScenario.launch(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
    }
    @Test @Config(sdk=[31,32,35]) fun statusTitleShowsBrandWithoutConsoleSuffix() {
        start(false).use{s->
            if(!ui.onNode(tab("状态")).fetchSemanticsNode().config[SemanticsProperties.Selected])
                ui.onNode(tab("状态")).performClick()
            ui.waitForIdle()
            s.onActivity{a->
                assertTrue(ConsoleSemantics.has(a.window.decorView,"OPush"))
                assertFalse(ConsoleSemantics.has(a.window.decorView,"OPush 控制台"))
                assertFalse(ConsoleSemantics.has(a.window.decorView,"OPush Console"))
            }
            selected("状态")
        }
    }
    @Test fun oneNativeDockSurvivesRapidRouteChangesWithoutOutgoingTabTargets(){
        start(true).use{s->
            ui.waitForIdle()
            hiddenClassic(s)
            val original=ids()
            val shell=shellBounds()
            ui.mainClock.autoAdvance=false
            try{
                for(name in listOf("设置","应用","日志","状态","设置")){
                    if(!ui.onNode(tab(name)).fetchSemanticsNode().config[SemanticsProperties.Selected]){
                        ui.onNode(tab(name)).performClick()
                        advance(48)
                        assertEquals(original,ids())
                        assertEquals("Dock shell must not move with the animated page",shell,shellBounds())
                        selected(name)
                    }
                }
                advance(600)
                assertEquals(original,ids());assertEquals(shell,shellBounds());selected("设置")
                ui.onNodeWithText("通用").assertExists()
            }finally{ui.mainClock.autoAdvance=true}
        }
    }
    @Test @Config(sdk=[31,32,35]) fun dockRemainsVisibleOnSettingsAndHidesForSubpage(){
        start(false).use{s->
            if(!ui.onNode(tab("设置")).fetchSemanticsNode().config[SemanticsProperties.Selected])
                ui.onNode(tab("设置")).performClick()
            val classicRoot=hiddenClassic(s)
            val original=ids();selected("设置")
            ui.onNodeWithText("搜索设置",useUnmergedTree=true).assertDoesNotExist()
            ui.onNode(tab("设置")).assertExists()
            ui.onNodeWithText("外观").performClick()
            ui.onNodeWithText("界面风格").assertExists()
            labels.forEach{ui.onNode(tab(it)).assertDoesNotExist();ui.onNode(nativeTab(it)).assertDoesNotExist()}
            ui.onNodeWithText("主题模式").performClick()
            ui.onNodeWithText("深色").performClick()
            assertEquals(ReleaseAppearance.Mode.DARK,ReleaseAppearance.get(ApplicationProvider.getApplicationContext<Context>()))
            s.onActivity{it.onBackPressed()}
            // Settings home has no search draft.
            if(ui.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() &&
               ui.onAllNodes(tab("设置")).fetchSemanticsNodes().isEmpty()) s.onActivity{it.onBackPressed()}
            val returned=ids()
            // A theme change may recreate the Activity; identity continuity is only meaningful
            // within the same root. A fresh Activity must still have one native dock.
            if(hiddenClassic(s)===classicRoot)assertEquals(original,returned)
            selected("设置")
        }
    }
}
