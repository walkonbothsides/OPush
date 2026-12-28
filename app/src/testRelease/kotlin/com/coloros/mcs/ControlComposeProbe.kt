package com.coloros.mcs

import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import androidx.compose.ui.graphics.toArgb

/** Exercises the actual mounted semantics, including the real Popup window. */
class ControlComposeProbe : TestRule {
    private val ui=createEmptyComposeRule()
    override fun apply(base:Statement,description:Description):Statement=ui.apply(base,description)
    fun idle()=ui.waitForIdle()
    private fun node(label:String)=ui.onNodeWithText(label)
    private fun action(label:String)=ui.onNode(hasText(label) and hasClickAction())
    fun exists(label:String)=node(label).assertExists()
    fun diagnosticExists(label:String)=ui.onNode(hasAnyAncestor(hasTestTag("log_diagnostics")) and hasText(label)).assertExists()
    fun diagnosticPrimaryNonClickable(label:String)=ui.onNode(hasAnyAncestor(hasTestTag("log_diagnostics")) and hasText(label) and hasClickAction()).assertDoesNotExist()
    fun groupCount(group:String,label:String)=ui.onAllNodes(hasAnyAncestor(hasTestTag("log_diagnostic_group:"+group)) and hasText(label)).fetchSemanticsNodes().size
    fun groupExists(group:String,label:String)=ui.onNode(hasAnyAncestor(hasTestTag("log_diagnostic_group:"+group)) and hasText(label)).assertExists()
    fun diagnosticHas(label:String)=ui.onAllNodes(hasAnyAncestor(hasTestTag("log_diagnostics")) and hasText(label)).fetchSemanticsNodes().isNotEmpty()
    fun absent(label:String)=node(label).assertDoesNotExist()
    fun substring(label:String)=ui.onNodeWithText(label,substring=true).assertExists()
    fun noSubstring(label:String)=ui.onNodeWithText(label,substring=true).assertDoesNotExist()
    fun click(label:String)=action(label).performClick()
    fun enabled(label:String,value:Boolean){if(value)action(label).assertIsEnabled()else action(label).assertIsNotEnabled()}
    fun checked(label:String,value:Boolean){if(value)action(label).assertIsOn()else action(label).assertIsOff()}
    fun switchCount()=ui.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.Switch)).fetchSemanticsNodes().size
    fun assertClassicChannelAlignment(){
        val value=ui.onNodeWithTag("classic-forward-channel-value",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val arrow=ui.onNodeWithTag("classic-forward-channel-arrow",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val icon=ui.onNodeWithTag("classic-forward-channel-icon-current",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertEquals("Channel logo vertical alignment",icon.center.y,value.center.y,2f)
        org.junit.Assert.assertTrue("Channel logo before text",icon.right<value.left)
        org.junit.Assert.assertTrue("Channel arrow gap",arrow.left-value.right>=arrow.width*.55f)
        org.junit.Assert.assertEquals("Channel arrow vertical alignment",value.center.y,arrow.center.y,2f)
    }
    fun chooseNtfy(){
        click("转发渠道")
        ui.onAllNodesWithText("ntfy").assertCountEquals(2)
        ui.onNodeWithTag("classic-forward-channel-icon-ntfy",useUnmergedTree=true).assertExists()
        ui.onNodeWithTag("classic-forward-channel-ntfy").assertIsSelected().performClick()
        ui.onNodeWithTag("classic-forward-channel-menu").assertDoesNotExist()
    }
    fun top(label:String)=node(label).fetchSemanticsNode().boundsInRoot.top
    fun rowWith(label:String,summary:String)=ui.onNode(hasText(label) and hasText(summary)).assertExists()
    fun id(label:String)=node(label).fetchSemanticsNode().id
    fun scrollByLabel(label:String){
        val matcher=hasScrollAction() and hasAnyDescendant(hasText(label))
        ui.onNode(matcher,useUnmergedTree=true).performScrollToNode(hasText(label))
    }
    fun position(label:String)=node(label).fetchSemanticsNode().positionInRoot.y
    fun scrollByTag(tag:String,delta:Float){
        ui.onNodeWithTag(tag,useUnmergedTree=true).performSemanticsAction(SemanticsActions.ScrollBy){it(0f,delta)}
    }
    fun scrollTagToLabel(tag:String,label:String)=ui.onNodeWithTag(tag,useUnmergedTree=true).performScrollToNode(hasText(label))
    fun groupHeight(group:String)=ui.onNodeWithTag("log_diagnostic_group:"+group,useUnmergedTree=true).fetchSemanticsNode().size.height
    fun scrollMaximum(tag:String):Float=ui.onNodeWithTag(tag,useUnmergedTree=true).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
    fun scrollValue(tag:String):Float=ui.onNodeWithTag(tag,useUnmergedTree=true).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
    fun selected(label:String)=action(label).assertIsSelected()
    fun stopClock(){ui.mainClock.autoAdvance=false}
    fun resumeClock(){ui.mainClock.autoAdvance=true}
    fun frame(ms:Long){
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        repeat(((ms+15)/16).toInt()){
            ui.mainClock.advanceTimeByFrame()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2))
        }
        ui.waitForIdle()
    }
    fun touch(label:String)=node(label).performTouchInput{click(center)}
    fun diagnosticTextColor(label:String):Int{
        val result=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        ui.onNode(hasAnyAncestor(hasTestTag("log_diagnostics")) and hasText(label)).performSemanticsAction(SemanticsActions.GetTextLayoutResult){it(result)}
        return result.last().layoutInput.style.color.toArgb()
    }
    fun pillProgress():Float {
        val pill=ui.onNodeWithTag("log_deck_pill",useUnmergedTree=true).fetchSemanticsNode()
        val first=node("运行日志").fetchSemanticsNode()
        val last=node("诊断信息").fetchSemanticsNode()
        return (pill.positionInRoot.x-first.positionInRoot.x)/(last.positionInRoot.x-first.positionInRoot.x)
    }
    fun assertDeck(expected:Float):Float{
        val p=pillProgress()
        org.junit.Assert.assertEquals(expected,p,.08f)
        val deck=ui.onNodeWithTag("log_deck",useUnmergedTree=true).fetchSemanticsNode()
        val width=deck.size.width.toFloat()
        org.junit.Assert.assertTrue(width>0)
        if(p<.98f){
            val timeline=ui.onNodeWithTag("log_timeline",useUnmergedTree=true).fetchSemanticsNode()
            org.junit.Assert.assertEquals(-width*p,timeline.positionInRoot.x-deck.positionInRoot.x,3f)
        }
        if(p>.02f){
            val diag=ui.onNodeWithTag("log_diagnostics",useUnmergedTree=true).fetchSemanticsNode()
            org.junit.Assert.assertEquals(width*(1-p),diag.positionInRoot.x-deck.positionInRoot.x,3f)
        }
        return p
    }
    fun editor(view:View,label:String):EditText?{
        if(view is EditText&& view.contentDescription?.toString()==label)return view
        if(view is ViewGroup)for(i in 0 until view.childCount)editor(view.getChildAt(i),label)?.let{return it}
        return null
    }
    fun wrapsWithoutEllipsis(label:String){
        val result=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node(label).performSemanticsAction(SemanticsActions.GetTextLayoutResult){it(result)}
        org.junit.Assert.assertTrue(result.isNotEmpty())
        val text=result.last()
        org.junit.Assert.assertTrue(text.lineCount>1)
        org.junit.Assert.assertFalse(text.hasVisualOverflow)
        org.junit.Assert.assertEquals(label.length,text.getLineEnd(text.lineCount-1))
    }
}
