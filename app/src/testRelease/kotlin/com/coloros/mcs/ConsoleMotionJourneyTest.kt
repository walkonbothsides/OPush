package com.coloros.mcs

import android.content.Context
import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import org.junit.After
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[33],qualifiers="zh-rCN-w400dp-h800dp")
class ConsoleMotionJourneyTest {
    @get:Rule val ui=createEmptyComposeRule()
    private var scenario:ActivityScenario<ReleaseActivity>?=null
    @After fun close(){ui.mainClock.autoAdvance=true;scenario?.close()}
    private val app=ApplicationProvider.getApplicationContext<Context>()
    private val home=PageKey("home",3,0)
    private val child=PageKey("child",3,1)
    private var key by mutableStateOf(home)
    private var poll by mutableIntStateOf(0)
    private var clicks=0
    private val painted=mutableMapOf<String,String>()
    private fun mount(enabled:Boolean,couiMotion:Boolean=false){
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,if(enabled)1f else 0f)
        scenario=ActivityScenario.launch(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        scenario!!.onActivity{a->a.setContent{
            val dest=key;val refresh=poll
            val page=androidx.compose.runtime.key(dest.id){PageSlot(dest,if(dest==child)home.id else null){
                val layer=LocalPaintedRoute.current!!;SideEffect{painted[layer]=dest.id}
                Box(Modifier.fillMaxSize()){
                    BasicText(dest.id,Modifier.offset(x=20.dp,y=40.dp).testTag("heading-"+dest.id))
                    BasicText("row "+refresh,Modifier.offset(x=20.dp,y=130.dp).testTag("body-"+dest.id).clickable{clicks++})
                }
            }};MotionPages(page,couiSettingsMotion=couiMotion){key=home}
        }};ui.waitForIdle()
    }
    private fun x(tag:String)=ui.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.left
    private fun advance(ms:Long){
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        repeat(((ms+15)/16).toInt()){
            ui.mainClock.advanceTimeByFrame()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2))
        }
        ui.waitForIdle()
    }
    @Test fun progressMovesHeaderAndBodyTogetherAndDoesNotRestartOnRefresh(){
        mount(true)
        val settled=x("heading-home")
        ui.mainClock.autoAdvance=false
        ui.runOnUiThread{key=child};advance(48)
        assertTrue(ui.onRoot(useUnmergedTree=true).printToString(),ui.onAllNodesWithTag("heading-child").fetchSemanticsNodes().isNotEmpty());val a=x("heading-child");val b=x("body-child")
        assertEquals("home",painted["home"]);assertEquals("child",painted["child"]);assertEquals(a,b,1.1f);assertTrue("Child must enter from the trailing side: origin=$settled mid=$a",a>settled+1f)
        ui.runOnUiThread{poll++};advance(72)
        val c=x("heading-child");assertTrue("A state refresh must not restart the slide: $a -> $c",c<a)
        assertEquals(c,x("body-child"),1.1f)
        advance(350);assertEquals(settled,x("heading-child"),1.1f)
        ui.onNodeWithTag("body-child").performClick();assertEquals(1,clicks)
    }
    @Test fun couiOfficialSettingsMotionIsScopedAndUsesFullWidthEnter(){
        assertTrue(isCouiSettingsPageMotion(true,home,child))
        assertFalse(isCouiSettingsPageMotion(false,home,child))
        assertFalse(isCouiSettingsPageMotion(true,PageKey("apps",1,0),PageKey("detail",1,1)))
        assertFalse(isCouiSettingsPageMotion(true,PageKey("logs",2,0),home))
        assertEquals(350,COUI_SETTINGS_PAGE_DURATION)
        assertEquals(.30f,COUI_SETTINGS_COVERED_SHIFT,0f)
        for(p in listOf(0f,.12f,.25f,.5f,.8f,1f))
            assertEquals(p,CouiSettingsPageEasing.transform(couiSettingsSeekFraction(p)),.001f)
        mount(true,couiMotion=true)
        val settled=x("heading-home")
        ui.mainClock.autoAdvance=false
        ui.runOnUiThread{key=child}
        advance(96)
        val mid=x("heading-child")
        // With the COUI width-based slide, the heading is substantially further
        // right at this point than the old 28%-width entry.
        assertTrue("Full width COUI enter: settled=$settled mid=$mid",mid>settled+100f)
        assertEquals(mid,x("body-child"),1.1f)
        advance(350)
        assertEquals(settled,x("heading-child"),1.1f)
        ui.runOnUiThread{key=home};advance(96)
        assertTrue("Covered parent enters from the left",x("heading-home")<settled)
        advance(350)
        assertEquals(settled,x("heading-home"),1.1f)
    }
    @Test fun rapidReverseKeepsTheOriginalDestinationAndReducedMotionDoesNotDelayControls(){
        mount(true);ui.mainClock.autoAdvance=false
        ui.runOnUiThread{key=child};advance(64)
        ui.runOnUiThread{key=home};advance(40)
        ui.runOnUiThread{key=child};advance(60)
        ui.runOnUiThread{key=home};advance(430)
        ui.onNodeWithTag("heading-home").assertExists();ui.onNodeWithTag("heading-child").assertDoesNotExist()
        ui.onNodeWithTag("body-home").performClick();assertEquals(1,clicks)
        ui.runOnUiThread{Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f);key=child}
        advance(32);ui.onNodeWithTag("body-child").performClick();assertEquals(2,clicks)
        ui.onNodeWithTag("heading-home").assertDoesNotExist()
    }
    @Test @Config(sdk=[35],qualifiers="zh-rCN-w400dp-h800dp")
    fun predictiveGestureSeeksCancelsThenCommitsOnlyOnce(){
        mount(true,couiMotion=true);ui.mainClock.autoAdvance=false
        ui.runOnUiThread{key=child};advance(420)
        val origin=x("heading-child")
        fun gesture(p:Float)=BackEventCompat(0f,128f,p,BackEventCompat.EDGE_LEFT)
        scenario!!.onActivity{it.onBackPressedDispatcher.dispatchOnBackStarted(gesture(0f))};advance(16)
        scenario!!.onActivity{it.onBackPressedDispatcher.dispatchOnBackProgressed(gesture(.65f))};advance(80)
        val midway=x("heading-child")
        assertTrue("Seek must move the foreground before committing: $midway vs $origin",midway>origin+1f)
        assertEquals(child,key)
        scenario!!.onActivity{it.onBackPressedDispatcher.dispatchOnBackCancelled()};advance(420)
        assertEquals(child,key);assertEquals(origin,x("heading-child"),1.1f)
        scenario!!.onActivity{it.onBackPressedDispatcher.dispatchOnBackStarted(gesture(0f))};advance(16)
        scenario!!.onActivity{it.onBackPressedDispatcher.dispatchOnBackProgressed(gesture(.8f))};advance(32)
        scenario!!.onActivity{it.onBackPressedDispatcher.onBackPressed()};advance(420)
        assertEquals(home,key);ui.onNodeWithTag("heading-child").assertDoesNotExist()
    }

}
