package com.coloros.mcs

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Presentation snapshot. A polling tick that does not change visible information is a no-op. */
internal data class StatusUi(
    val headline:String,val description:String,val enrolled:Boolean,val blocked:Boolean,val enabled:Boolean,
    val registered:Int,val integrated:Int,val recent:Int,val region:String,val duration:String,
    val needsSetup:Boolean,val canConfigure:Boolean,val setup:String,val online:Boolean,
    val sessionPhase: String
){
    companion object {
        fun from(state:ReleaseDashboardState,setup:String)=StatusUi(state.connectionHeadline(),state.sessionDescription(),
            state.deviceEnrolled,state.messageBlocked,state.serviceEnabled,state.registeredAppCount(),
            state.integratedAppCount(),state.recentNotifications,state.region.flag+" "+state.region.code,
            state.connectionDuration(),!state.deviceEnrolled || state.setupStatus!="SETUP_COMPLETE",
            state.setupStatus !in setOf("ENROLLING_CN","VALIDATING"),setup,state.sessionOnline,state.sessionPhase)
    }
}
internal class ConsoleStatus(
    context:Context, initial:ReleaseDashboardState, setup:String,
    private val restart:Runnable,private val resetQueue:Runnable,private val apps:Runnable,
    private val region:Runnable,private val configure:Runnable
){
    private var model by mutableStateOf(StatusUi.from(initial,setup))
    fun update(state:ReleaseDashboardState,setup:String){model=StatusUi.from(state,setup)}
    val view=consoleView(context){
        val v=model
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            ConsoleCard(Modifier.fillMaxWidth(),PaddingValues(20.dp),28.dp){
                ConsoleText(v.headline,if(v.headline.length>4)34 else 42,weight=FontWeight.Bold)
                if(v.description.isNotBlank()){Spacer(Modifier.height(7.dp));ConsoleText(v.description,13,color=muted)}
                if(!v.enrolled||v.blocked){Spacer(Modifier.height(12.dp));ConsoleText(if(!v.enrolled)"未注册" else "需重置",13,color=colorResource(R.color.opush_warning),weight=FontWeight.Medium)}
                Spacer(Modifier.height(20.dp))
                if(v.blocked) {ConsoleAction("重置消息队列",v.enabled){resetQueue.run()};Spacer(Modifier.height(8.dp))}
                ConsoleAction("重启服务",v.enabled){restart.run()}
            }
            Row(horizontalArrangement=Arrangement.spacedBy(7.dp)){
                Metric("已注册/已接入","${v.registered}/${v.integrated}","应用数",Modifier.weight(1f)){apps.run()}
                Metric("近 24 小时通知",v.recent.toString(),"",Modifier.weight(1f))
            }
            Row(horizontalArrangement=Arrangement.spacedBy(7.dp)){
                Metric("连接区域",v.region,"",Modifier.weight(1f)){region.run()}
                Metric("长连接时长",v.duration,"",Modifier.weight(1f))
            }
            if(v.needsSetup) ConsoleCard(Modifier.fillMaxWidth()){
                ConsoleText("完成设备登记与连接",18,weight=FontWeight.Bold)
                Spacer(Modifier.height(6.dp));ConsoleText(v.setup,13,color=muted)
                Spacer(Modifier.height(6.dp));ConsoleText("需要操作",12,color=colorResource(R.color.opush_warning))
                Spacer(Modifier.height(14.dp));ConsoleAction("完成设备登记并启用",v.canConfigure){configure.run()}
            }
        }
    }
}
@Composable internal fun ConsoleAction(text:String,enabled:Boolean=true,click:()->Unit){
    if (coui) {
        Button(onClick = click, enabled = enabled, modifier = Modifier.fillMaxWidth().pressFeedback(enabled)) {
            Text(text, style = COUITheme.textStyles.bodyM, fontWeight = FontWeight.Medium)
        }
        return
    }
    val shape=RoundedCornerShape(14.dp)
    Box(Modifier.fillMaxWidth().pressFeedback(enabled).clip(shape).background(colorResource(R.color.opush_stone_sunk))
        .clickable(enabled=enabled,role=Role.Button,onClick=click).heightIn(min=48.dp).padding(8.dp),contentAlignment=Alignment.Center){
        ConsoleText(text,15,color=if(enabled)ink else muted,weight=FontWeight.Medium)
    }
}
@Composable private fun Metric(label:String,value:String,unit:String,modifier:Modifier,onClick:(()->Unit)?=null){
    ConsoleCard(modifier.pressFeedback(onClick!=null).then(if(onClick==null)Modifier else Modifier.clickable(role=Role.Button,onClickLabel=if(label=="连接区域")"打开高级设置" else null,onClick=onClick)),
        PaddingValues(start=16.dp,top=16.dp,end=12.dp,bottom=14.dp),20.dp){
        ConsoleText(label,13,color=muted);Spacer(Modifier.height(8.dp))
        Row(verticalAlignment=Alignment.Bottom){
            MetricValue(value){number->ConsoleText(number,if(number.length>9)20 else 28,weight=FontWeight.Bold)}
            if(unit.isNotEmpty()){
                Spacer(Modifier.width(5.dp));ConsoleText(unit,12,Modifier.padding(bottom=2.dp),color=muted)
            }
        }
    }
}
