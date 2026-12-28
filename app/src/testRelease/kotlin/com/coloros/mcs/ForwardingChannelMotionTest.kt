package com.coloros.mcs

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w450dp-h800dp-notnight")
class ForwardingChannelMotionTest {
    @get:Rule val ui=createEmptyComposeRule()
    @Test fun incomingFormAnimatesWithoutRetainingOldFormOrMovingHeader(){
        val app=ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f)
        val channel=mutableStateOf("ntfy")
        ActivityScenario.launch<ReleaseActivity>(app.packageManager.getLaunchIntentForPackage(app.packageName)!!).use { scenario ->
            scenario.onActivity { a->
                a.setContentView(consoleView(a){
                    Column {
                        BasicText("unchanged heading",Modifier.testTag("static-header"))
                        ForwardingChannelSwap(channel.value){BasicText("provider-"+channel.value)}
                    }
                })
            }
            val motion=ui.onNodeWithTag("forward-provider-content")
            fun progress()=motion.fetchSemanticsNode().config[ForwardingChannelMotionProgress]
            val header=ui.onNodeWithTag("static-header").fetchSemanticsNode().boundsInRoot
            assertEquals(1f,progress(),.001f)
            fun advance(ms:Long){
                Snapshot.sendApplyNotifications()
                repeat(((ms+15)/16).toInt()){
                    ui.mainClock.advanceTimeByFrame()
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2))
                }
                ui.waitForIdle()
            }
            ui.mainClock.autoAdvance=false
            try{
                scenario.onActivity{channel.value="telegram"}
                advance(48)
                ui.onNodeWithText("provider-ntfy").assertDoesNotExist()
                ui.onNodeWithText("provider-telegram").assertExists()
                val initial=progress()
                val oldTop=motion.fetchSemanticsNode().boundsInRoot.top
                assertTrue("new provider should begin transitioning, got "+initial,initial<1f)
                advance(96)
                val middle=progress()
                assertTrue("motion should progress",middle>initial && middle<1f)
                assertEquals("Fade must not move the provider form",oldTop,motion.fetchSemanticsNode().boundsInRoot.top,.01f)
                assertEquals(header,ui.onNodeWithTag("static-header").fetchSemanticsNode().boundsInRoot)
                // A rapid retarget removes the obsolete provider instantly and runs a new transition.
                scenario.onActivity{channel.value="ntfy"}
                advance(48)
                ui.onNodeWithText("provider-telegram").assertDoesNotExist()
                ui.onNodeWithText("provider-ntfy").assertExists()
                advance(320)
                assertEquals(1f,progress(),.001f)
                Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
                scenario.onActivity{channel.value="telegram"}
                advance(48)
                assertEquals(1f,progress(),.001f)
            }finally{
                ui.mainClock.autoAdvance=true
                Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
            }
        }
    }
}