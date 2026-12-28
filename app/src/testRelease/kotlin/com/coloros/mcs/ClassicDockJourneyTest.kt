package com.coloros.mcs

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.geometry.Rect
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

/** Actual Classic launcher dock geometry, selection and rapid retargeting. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w450dp-h800dp-notnight")
class ClassicDockJourneyTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val app:Context get()=ApplicationProvider.getApplicationContext()
    private fun mount(scale:Float):ActivityScenario<ReleaseActivity>{
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.CLASSIC)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,scale)
        return ActivityScenario.launch<ReleaseActivity>(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
    }
    private fun rect(tag:String)=ui.onNodeWithTag(tag,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
    private fun pill()=rect("classic-dock-pill")
    private fun tab(i:Int)=ui.onNodeWithTag("classic-dock-tab-"+i)
    private fun width(i:Int)=rect("classic-dock-tab-"+i).width
    private fun label(i:Int)=rect("classic-dock-label-"+i).width
    private fun advance(ms:Long){
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        repeat(((ms+15)/16).toInt()){
            ui.mainClock.advanceTimeByFrame()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2))
        }
        ui.waitForIdle()
    }
    @Test fun singleCapsuleAndLabelWeightsMoveContinuouslyAndRetarget(){
        mount(1f).use { scenario->
            ui.waitForIdle()
            tab(0).assertIsSelected()
            val initial=pill()
            assertEquals(width(0),initial.width,1.5f)
            assertEquals(width(1)*1.5f,width(0),2f)
            val label0=label(0)
            assertTrue(label0>0f)
            ui.mainClock.autoAdvance=false
            try{
                tab(3).performClick()
                advance(48)
                val a=pill()
                val dest=rect("classic-dock-tab-3")
                assertTrue(initial.center.x<a.center.x && a.center.x<dest.center.x)
                assertTrue(label(0)>0 && label(0)<label0)
                assertTrue(label(3)>0 && label(3)<label0)
                tab(3).assertIsSelected()
                ui.onAllNodesWithTag("classic-dock-pill").assertCountEquals(1)
                tab(0).performClick()
                // First frame of reversal must be near the currently drawn position, not target endpoint.
                advance(16)
                val reversed=pill()
                assertTrue(kotlin.math.abs(reversed.center.x-a.center.x)<initial.width*.65f)
                advance(350)
                assertEquals(initial.center.x,pill().center.x,1.5f)
                assertEquals(initial.width,pill().width,1.5f)
                tab(0).assertIsSelected()
                // Rapidly retarget again; each accessible action remains attached.
                tab(1).performClick();advance(48);tab(2).performClick();advance(350)
                tab(2).assertIsSelected()
                val settled=rect("classic-dock-tab-2")
                assertEquals(settled.left,pill().left,1.5f)
                assertEquals(settled.right,pill().right,1.5f)
                assertEquals(width(1)*1.5f,width(2),2f)
            }finally{ui.mainClock.autoAdvance=true}
        }
    }
    @Test @Config(sdk=[31,32,35]) fun reducedMotionSnapsSingleCapsuleWithoutDelayingAction(){
        mount(0f).use {
            ui.waitForIdle()
            ui.mainClock.autoAdvance=false
            try{
                tab(1).performClick();advance(32)
                tab(1).assertIsSelected()
                val destination=rect("classic-dock-tab-1")
                assertEquals(destination.left,pill().left,1.5f)
                assertEquals(destination.right,pill().right,1.5f)
                assertEquals(0f,label(0),.5f)
                assertTrue(label(1)>0f)
            }finally{ui.mainClock.autoAdvance=true}
        }
    }
}
