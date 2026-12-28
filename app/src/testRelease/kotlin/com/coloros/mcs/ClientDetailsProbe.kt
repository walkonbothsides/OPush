package com.coloros.mcs

import android.graphics.RectF
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import org.robolectric.Shadows
import java.time.Duration

/** Tests actual Compose semantics and measured layout, rather than simulating old Views. */
internal object ClientDetailsProbe {
    private fun roots(v: View): List<ViewRootForTest> {
        if (v.visibility != View.VISIBLE || v.importantForAccessibility == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) return emptyList()
        return when(v) {
            is ViewRootForTest -> listOf(v)
            is ViewGroup -> (0 until v.childCount).flatMap { roots(v.getChildAt(it)) }
            else -> emptyList()
        }
    }
    private fun nodes(v: View, merged: Boolean): List<SemanticsNode> {
        Snapshot.sendApplyNotifications()
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(34))
        return roots(v).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled=merged) }
    }
    private fun labels(n: SemanticsNode): List<String> =
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            listOfNotNull(n.config.getOrNull(SemanticsProperties.EditableText)?.text)
    private fun locate(v: View, name: String, merged: Boolean = true): SemanticsNode =
        nodes(v, merged).firstOrNull { name in labels(it) }
            ?: error("Missing actual " + (if(merged) "merged " else "unmerged ") + "semantics: " + name)
    @JvmStatic fun hasEditable(v:View,name:String)=nodes(v,true).any{it.config.getOrNull(SemanticsProperties.EditableText)?.text==name}
    @JvmStatic fun copy(v:View,name:String):Boolean=locate(v,name).config.getOrNull(SemanticsActions.CopyText)?.action?.invoke()==true
    @JvmStatic fun bounds(v: View, name: String): RectF {
        val b = locate(v,name,false).boundsInWindow
        return RectF(b.left,b.top,b.right,b.bottom)
    }
    @JvmStatic fun selected(v: View,name: String): Boolean =
        locate(v,name).config.getOrNull(SemanticsProperties.Selected)==true
    @JvmStatic fun heading(v: View,name: String): Boolean =
        SemanticsProperties.Heading in locate(v,name,false).config
    @JvmStatic fun clickable(v: View,name: String): Boolean =
        SemanticsActions.OnClick in locate(v,name,false).config
    @JvmStatic fun setText(v: View,name: String,value: String) {
        val action = locate(v,name).config.getOrNull(SemanticsActions.SetText)?.action
            ?: error("No text editing action for " + name)
        check(action(AnnotatedString(value)))
        Snapshot.sendApplyNotifications()
    }
    @JvmStatic fun editableText(v: View,name: String): String =
        locate(v,name).config.getOrNull(SemanticsProperties.EditableText)?.text
            ?: error("No input text for " + name)
    @JvmStatic fun select(v: View,name: String,start: Int,end: Int) {
        val action = locate(v,name).config.getOrNull(SemanticsActions.SetSelection)?.action
            ?: error("No real text selection action for " + name)
        check(action(start,end,false))
        Snapshot.sendApplyNotifications()
    }
    @JvmStatic fun selection(v: View,name: String): TextRange? =
        locate(v,name).config.getOrNull(SemanticsProperties.TextSelectionRange)
    @JvmStatic fun selectionStart(v: View,name: String): Int = selection(v,name)?.start ?: -1
    @JvmStatic fun selectionEnd(v: View,name: String): Int = selection(v,name)?.end ?: -1
    @JvmStatic fun textLayout(v: View,name: String): TextLayoutResult {
        val n=locate(v,name,false)
        val layouts=mutableListOf<TextLayoutResult>()
        val action=n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            ?: error("No layout result for " + name)
        check(action(layouts))
        return layouts.single()
    }
    @JvmStatic fun lineCount(v: View,name: String)=textLayout(v,name).lineCount
    @JvmStatic fun textClipped(v: View,name: String)=textLayout(v,name).hasVisualOverflow
    @JvmStatic fun textColor(v: View,name: String)=textLayout(v,name).layoutInput.style.color.toArgb()
    private fun press(v:View,name:String,hold:Long) {
        val b=bounds(v,name)
        val pos=IntArray(2);v.getLocationInWindow(pos)
        val x=b.left+minOf(18f,b.width()/2)-pos[0]
        val y=b.top+minOf(12f,b.height()/2)-pos[1]
        val now=SystemClock.uptimeMillis()
        fun event(action:Int,time:Long){
            val e=MotionEvent.obtain(now,time,action,x,y,0)
            try{v.dispatchTouchEvent(e)}finally{e.recycle()}
        }
        event(MotionEvent.ACTION_DOWN,now)
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(hold))
        event(MotionEvent.ACTION_UP,SystemClock.uptimeMillis())
        Snapshot.sendApplyNotifications()
    }
    @JvmStatic fun longPress(v:View,name:String)=press(v,name,700)
    @JvmStatic fun tap(v:View,name:String)=press(v,name,45)
    @JvmStatic fun matchingTypography(v: View, a: String, b: String): Boolean =
        textLayout(v,a).layoutInput.style == textLayout(v,b).layoutInput.style
}
