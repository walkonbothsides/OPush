package com.coloros.mcs

import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import org.junit.Assert.*

/** Exercise actual semantics, selection and measured bounds; no synthetic Android widgets. */
internal object LegacySettingsProbe {
    private fun roots(v: View): List<ViewRootForTest> =
        if(v.visibility!=View.VISIBLE || v.importantForAccessibility==View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) emptyList()
        else when(v){is ViewRootForTest->listOf(v);is ViewGroup->(0 until v.childCount).flatMap{roots(v.getChildAt(it))};else->emptyList()}
    private fun all(v: View, merged:Boolean=false) = roots(v).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled=merged) }
    private fun labels(n:SemanticsNode) = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map{it.text}+
        n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun node(v:View, label:String, merged:Boolean=false):SemanticsNode =
        all(v,merged).firstOrNull{label in labels(it)} ?: error("Missing live semantics: "+label)
    private fun rect(b:Rect)=RectF(b.left,b.top,b.right,b.bottom)
    @JvmStatic fun present(v:View,label:String)=all(v).any{label in labels(it)}
    @JvmStatic fun bounds(v:View,label:String)=rect(node(v,label).layoutInfo.coordinates.boundsInWindow(false))
    @JvmStatic fun tagBounds(v:View,tag:String)=rect(all(v).firstOrNull{
        it.config.getOrNull(SemanticsProperties.TestTag)==tag
    }?.layoutInfo?.coordinates?.boundsInWindow(false) ?: error("Missing tag "+tag))
    @JvmStatic fun actionBounds(v:View,label:String)=rect(all(v,true).firstOrNull{
        label in labels(it) && it.config.getOrNull(SemanticsActions.OnClick)!=null
    }?.boundsInWindow ?: error("No action for "+label))
    private fun radioNode(v:View,label:String)=all(v,true).firstOrNull{label in labels(it)&&
        it.config.getOrNull(SemanticsProperties.Role)==Role.RadioButton &&
        it.config.getOrNull(SemanticsProperties.Selected)!=null}
    @JvmStatic fun selected(v:View,label:String)=radioNode(v,label)?.config?.getOrNull(SemanticsProperties.Selected)
    @JvmStatic fun radio(v:View,label:String)=radioNode(v,label)!=null
    @JvmStatic fun clickRadio(v:View,label:String)=radioNode(v,label)?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke()==true
    @JvmStatic fun radioId(v:View,label:String)=radioNode(v,label)?.id ?: -1
    @JvmStatic fun radioBounds(v:View,label:String)=rect(radioNode(v,label)?.layoutInfo?.coordinates?.boundsInWindow(false) ?: error("No radio "+label))
    @JvmStatic fun heading(v:View,label:String)=node(v,label,true).config.getOrNull(SemanticsProperties.Heading)!=null
    @JvmStatic fun state(v:View,label:String):String? = generateSequence(node(v,label)){it.parent}
        .mapNotNull{it.config.getOrNull(SemanticsProperties.StateDescription)}.firstOrNull()
    @JvmStatic fun textSize(v:View,label:String)=layout(v,label).layoutInput.style.fontSize.value
    @JvmStatic fun textColor(v:View,label:String)=layout(v,label).layoutInput.style.color.value.toLong()
    @JvmStatic fun textWeight(v:View,label:String)=layout(v,label).layoutInput.style.fontWeight?.weight ?: 400
    @JvmStatic fun lineCount(v:View,label:String)=layout(v,label).lineCount
    private fun layout(v:View,label:String):TextLayoutResult{
        val data=mutableListOf<TextLayoutResult>()
        val action=node(v,label).config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        check(action?.invoke(data)==true && data.isNotEmpty()){ "No live text layout: "+label }
        return data.first()
    }
    @JvmStatic fun assertRadio(v:View,label:String){
        assertTrue("Radio accessibility role "+label,radio(v,label))
        val box=radioBounds(v,label);val px=48*v.resources.displayMetrics.density
        assertTrue("48dp hit area "+box,box.width()>=px-1 && box.height()>=px-1)
    }
    /** Compare real Compose layout ancestry, even when decorative Card does not add semantics. */
    @JvmStatic fun closerGroup(v:View,a:String,b:String,outside:String):Boolean{
        fun chain(label:String)=generateSequence(node(v,label).layoutInfo){it.parentInfo}.toList()
        val first=chain(a);val second=chain(b);val other=chain(outside)
        val within=first.indexOfFirst{n->second.any{it===n}}
        val cross=first.indexOfFirst{n->other.any{it===n}}
        return within>=0 && (cross<0 || cross>within)
    }
    @JvmStatic fun scroll(v:View,horizontal:Boolean,delta:Float):Boolean{
        val n=all(v).firstOrNull{
            it.config.getOrNull(if(horizontal)SemanticsProperties.HorizontalScrollAxisRange else SemanticsProperties.VerticalScrollAxisRange)?.maxValue()?.let{m->m>0}==true
                    && it.config.getOrNull(SemanticsActions.ScrollBy)!=null
        }?:return false
        return n.config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(if(horizontal)delta else 0f,if(horizontal)0f else delta)==true
    }
    @JvmStatic fun horizontalScroll(v:View):Float? = all(v).mapNotNull{
        it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
    }.firstOrNull{it.maxValue()>0}?.value?.invoke()
}

/** Test-owned clock to sample actual Compose transition frames without auto-advancing. */
class LegacySettingsClock : org.junit.rules.TestRule {
    private val compose=androidx.compose.ui.test.junit4.createEmptyComposeRule()
    override fun apply(base:org.junit.runners.model.Statement, description:org.junit.runner.Description)=compose.apply(base,description)
    fun awaitComposition(){compose.waitForIdle()}
    fun tapLabel(label:String){compose.onNodeWithText(label).performClick()}
    fun tapRadio(label:String){
        compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).performClick()
    }
    fun manual(enabled:Boolean){compose.mainClock.autoAdvance=!enabled}
    fun advance(millis:Long){
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        repeat(((millis+15)/16).toInt()){
            compose.mainClock.advanceTimeByFrame()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(2))
        }
        compose.waitForIdle()
    }
}
