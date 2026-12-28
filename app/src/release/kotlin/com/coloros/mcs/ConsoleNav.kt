package com.coloros.mcs

import android.content.Context
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import io.github.suqi8.coui.kmp.basic.NavigationBar
import io.github.suqi8.coui.kmp.basic.NavigationBarItem
import java.util.function.IntConsumer

/** Four shared destinations; each style supplies its own navigation chrome, not a second controller. */
internal class ConsoleNav(context:Context,initial:Int,choose:IntConsumer){
    private var tab by mutableIntStateOf(initial)
    private var statusColor by mutableIntStateOf(context.getColor(R.color.opush_faint))
    fun select(newTab:Int){tab=newTab}
    fun status(color:Int){statusColor=color}
    val view=consoleView(context){
        val labels=listOf("状态","应用","日志","设置")
        val drawables=listOf(R.drawable.ic_console_status,R.drawable.ic_console_apps,R.drawable.ic_log_raw,R.drawable.ic_settings_gear)
        val native=LocalView.current
        val click:(Int)->Unit={i->if(i!=tab)native.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);choose.accept(i)}
        if(coui){
            NavigationBar(modifier=Modifier.fillMaxWidth(),defaultWindowInsetsPadding=false,showDivider=true){
                labels.forEachIndexed{i,label->NavigationBarItem(selected=tab==i,onClick={click(i)},icon=ImageVector.vectorResource(drawables[i]),label=label)}
            }
        }else{
            // Native host owns the classic capsule outline, fill and elevation. Shadow
            // must be outside its fixed 60dp ComposeView; drawing it inside that layer
            // clips the blur into the rectangular dark strip at the bottom corners.
            ClassicDock(tab,statusColor,labels,drawables,click)
        }
    }
}


/** One animated vector owns the dock geometry, text visibility and foreground contrast. */
private data class DockFocus(val a:Float,val b:Float,val c:Float,val d:Float){
    fun values()=listOf(a,b,c,d)
    companion object{
        fun at(index:Int)=DockFocus(if(index==0)1f else 0f,if(index==1)1f else 0f,
            if(index==2)1f else 0f,if(index==3)1f else 0f)
        val converter=TwoWayConverter<DockFocus,AnimationVector4D>(
            convertToVector={AnimationVector4D(it.a,it.b,it.c,it.d)},
            convertFromVector={DockFocus(it.v1,it.v2,it.v3,it.v4)})
    }
}
@Composable private fun ClassicDock(tab:Int,statusColor:Int,labels:List<String>,drawables:List<Int>,choose:(Int)->Unit){
    val duration=if(ReleaseUi.motionEnabled(LocalContext.current))ReleaseUi.MOTION_DOCK_MS else 0
    val current by animateValueAsState(DockFocus.at(tab),DockFocus.converter,
        tween(duration,easing=CubicBezierEasing(.32f,.44f,.36f,1f)),label="classic dock focus")
    val focus=current.values().map{it.coerceIn(0f,1f)}
    val weights=focus.map{1f+.5f*it}
    val capsule=RoundedCornerShape(23.dp)
    val surface=colorResource(R.color.opush_surface)
    val rest=muted
    // The label's full width is derived from scaled text size; the visible slice and gap
    // shrink smoothly with focus. Its layout remains alive during reversal.
    val labelWidth=with(LocalDensity.current){24.sp.toDp()}+8.dp
    BoxWithConstraints(Modifier.fillMaxWidth().height(60.dp).padding(6.dp).selectableGroup()){
        val widths=weights.map{maxWidth*(it/weights.sum())}
        val lefts=widths.indices.map{i->widths.take(i).fold(0.dp){total,w->total+w}}
        val center=widths.indices.fold(0.dp){total,i->total+(lefts[i]+widths[i]/2)*focus[i]}
        val pillWidth=widths.indices.fold(0.dp){total,i->total+widths[i]*focus[i]}
        val pillLeft=center-pillWidth/2
        // Exactly one visual selected capsule, moving behind the four live touch targets.
        Box(Modifier.offset(x=pillLeft).width(pillWidth).height(48.dp)
            .background(ink,capsule).testTag("classic-dock-pill"))
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            labels.forEachIndexed{i,label->
                val sel=tab==i
                val overlap=(minOf(lefts[i]+widths[i],pillLeft+pillWidth)-maxOf(lefts[i],pillLeft))
                    .coerceAtLeast(0.dp)
                val color=lerp(rest,surface,(overlap/widths[i]).coerceIn(0f,1f))
                Row(Modifier.weight(weights[i]).height(48.dp).pressFeedback().clip(capsule)
                    .selectable(sel,role=Role.Tab){choose(i)}
                    .semantics{contentDescription=if(sel)label+"，当前页" else label}
                    .testTag("classic-dock-tab-"+i),
                    horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){
                    Image(imageVector=ImageVector.vectorResource(drawables[i]),contentDescription=null,
                        modifier=Modifier.size(21.dp),
                        colorFilter=ColorFilter.tint(if(i==0)Color(statusColor) else color))
                    Spacer(Modifier.width(6.dp*focus[i]))
                    Box(Modifier.width((labelWidth*focus[i]).coerceAtMost(widths[i]*.60f)).clipToBounds()
                        .testTag("classic-dock-label-"+i),contentAlignment=Alignment.CenterStart){
                        if(focus[i]>.001f) ConsoleText(label,12,
                            Modifier.wrapContentWidth(Alignment.Start,unbounded=true).width(labelWidth).alpha(focus[i]).clearAndSetSemantics{},
                            color=color,weight=FontWeight.Medium,lines=1)
                    }
                }
            }
        }
    }
}
