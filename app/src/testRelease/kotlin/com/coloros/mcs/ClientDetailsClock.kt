package com.coloros.mcs

import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Shadows
import java.time.Duration

/** A finite Compose horizon during intentionally interrupted navigation. */
class ClientDetailsClock:TestRule {
    private val ui=createEmptyComposeRule()
    override fun apply(base:Statement,description:Description):Statement=ui.apply(base,description)
    fun awaitComposition(){ui.waitForIdle()}
    fun longPress(label:String){ui.onNodeWithText(label,useUnmergedTree=true).performTouchInput{longClick()}}
    fun manualFrames(){ui.mainClock.autoAdvance=false}
    fun advance(ms:Long){
        Snapshot.sendApplyNotifications()
        repeat(((ms+15)/16).toInt()){
            ui.mainClock.advanceTimeByFrame()
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2))
        }
        ui.waitForIdle()
    }
}
