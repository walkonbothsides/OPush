package com.coloros.mcs
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Shadows
import java.time.Duration

/** Real layout tree and frame clock for legacy Java fixture tests. */
class MotionProbe: TestRule {
    private val ui=createEmptyComposeRule()
    override fun apply(base:Statement,description:Description):Statement=ui.apply(base,description)
    // Explicit finite frame horizon: periodic app refresh must not extend the fixture clock forever.
    fun settle(){ui.mainClock.autoAdvance=false;advance(400)}
    fun pause(){ui.mainClock.autoAdvance=false}
    fun advance(ms:Long){
        Snapshot.sendApplyNotifications()
        repeat(((ms+15)/16).toInt()){
            ui.mainClock.advanceTimeByFrame()
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2))
        }
        ui.waitForIdle()
    }
    private fun roots(v:View): List<ViewRootForTest>{
        if(v.visibility!=View.VISIBLE || v.importantForAccessibility==View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)return emptyList()
        return when(v){is ViewRootForTest-> listOf(v);is ViewGroup -> (0 until v.childCount).flatMap{roots(v.getChildAt(it))};else->emptyList()}
    }
    private fun nodes(v:View,merged:Boolean=true)=roots(v).flatMap{it.semanticsOwner.getAllSemanticsNodes(mergingEnabled=merged)}
    private fun labels(n:SemanticsNode)=n.config.getOrNull(SemanticsProperties.Text).orEmpty().map{it.text}+n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun named(v:View,label:String)=nodes(v).firstOrNull{label in labels(it)}
    private fun tagged(v:View,label:String)=nodes(v,false).firstOrNull{it.config.getOrNull(SemanticsProperties.TestTag)==label}
    fun has(v:View,label:String)=named(v,label)!=null
    fun click(v:View,label:String)=nodes(v).firstOrNull{ label in labels(it) && it.config.getOrNull(SemanticsActions.OnClick)?.action!=null }?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke()==true
    fun clickLabel(v:View,label:String)=named(v,label)?.config?.getOrNull(SemanticsActions.OnClick)?.label
    fun clickable(v:View,label:String)=named(v,label)?.config?.getOrNull(SemanticsActions.OnClick)?.action!=null
    fun state(v:View,label:String)=named(v,label)?.config?.getOrNull(SemanticsProperties.StateDescription)
    fun checked(v:View,label:String)=named(v,label)?.config?.getOrNull(SemanticsProperties.ToggleableState)==ToggleableState.On
    fun selected(v:View,label:String)=named(v,label)?.config?.getOrNull(SemanticsProperties.Selected)==true
    fun id(v:View,label:String)=named(v,label)?.id ?: -1
    fun bounds(v:View,label:String):Rect=requireNotNull(named(v,label)){"Missing $label; "+nodes(v).flatMap(::labels)}.boundsInWindow
    fun tagBounds(v:View,label:String):Rect=requireNotNull(tagged(v,label)){"Missing test tag $label"}.boundsInWindow
    fun tagId(v:View,label:String)=tagged(v,label)?.id ?: -1
    fun owner(v:View,label:String):View {
        val r=roots(v).firstOrNull{it.semanticsOwner.getAllSemanticsNodes(mergingEnabled=true).any{n->label in labels(n)}}
        return requireNotNull(r){"Missing root for $label"} as View
    }
    fun center(v:View,label:String):IntArray {
        val b=bounds(v,label);check(b.width>0 && b.height>0){"Hidden target $label $b"}
        val p=IntArray(2);v.getLocationInWindow(p)
        return intArrayOf((b.center.x-p[0]).toInt(),(b.center.y-p[1]).toInt())
    }
}
