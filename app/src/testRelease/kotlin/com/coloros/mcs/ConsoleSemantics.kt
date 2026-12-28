package com.coloros.mcs

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import org.robolectric.Shadows
import java.time.Duration

/** Operates real semantics nodes in mixed-toolkit integration tests, never fabricates a View. */
internal object ConsoleSemantics {
    private fun roots(v:View): List<ViewRootForTest>{
        if(v.visibility!=View.VISIBLE || v.importantForAccessibility==View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)return emptyList()
        return when(v){is ViewRootForTest -> listOf(v);is ViewGroup -> (0 until v.childCount).flatMap{roots(v.getChildAt(it))};else -> emptyList()}
    }
    private fun all(v:View):List<SemanticsNode>{
        // Exercise the same first layout/draw boundary as on a device after navigation.
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(34))
        return roots(v).flatMap{it.semanticsOwner.getAllSemanticsNodes(mergingEnabled=true)}
    }
    private fun labels(n:SemanticsNode)=n.config.getOrNull(SemanticsProperties.Text).orEmpty().map{it.text}+
        n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun matches(n:SemanticsNode,label:String):Boolean{
        val tokens=label.split("，");val nodeLabels=labels(n)
        return label in nodeLabels || tokens.all{it in nodeLabels}
    }
    @JvmStatic fun has(v:View,label:String)=all(v).any{matches(it,label)}
    @JvmStatic fun rowSummary(v:View,label:String)=all(v).filter{label in labels(it)}.map{labels(it)}.toString()
    @JvmStatic fun adjacentInGroup(v:View,group:String,first:String,second:String):Boolean{
        val nodes=all(v)
        val section=nodes.firstOrNull{it.config.getOrNull(SemanticsProperties.TestTag)==group} ?: return false
        val rows=section.children.filter{it.config.getOrNull(SemanticsActions.OnClick)!=null}
        val a=rows.indexOfFirst{matches(it,first)};val b=rows.indexOfFirst{matches(it,second)}
        return a>=0 && b==a+1
    }
    @JvmStatic fun checked(v:View,label:String):Boolean? = all(v).firstOrNull{matches(it,label)}
        ?.config?.getOrNull(SemanticsProperties.ToggleableState)?.let{it==androidx.compose.ui.state.ToggleableState.On}
    @JvmStatic fun click(v:View,label:String):Boolean{
        val hit=all(v).firstOrNull{n->matches(n,label) && n.config.getOrNull(SemanticsActions.OnClick)?.action!=null}
        return hit?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke()==true
    }
    @JvmStatic fun id(v:View,label:String)=all(v).firstOrNull{matches(it,label)}?.id ?: -1
    @JvmStatic fun enabled(v:View,label:String)=all(v).firstOrNull{matches(it,label)}?.let { SemanticsProperties.Disabled !in it.config } ?: false
    @JvmStatic fun center(v:View,label:String):IntArray {
        val n=all(v).firstOrNull{matches(it,label) && it.config.getOrNull(SemanticsActions.OnClick)!=null}
            ?: error("Missing live click action: "+label)
        val bounds=n.boundsInWindow;check(bounds.width>0 && bounds.height>0){"No visible area: "+label+" "+bounds}
        val pos=IntArray(2);v.getLocationInWindow(pos)
        return intArrayOf((bounds.center.x-pos[0]).toInt(),(bounds.center.y-pos[1]).toInt())
    }
    @JvmStatic fun count(v:View,label:String)=all(v).count{label in labels(it)}
}
