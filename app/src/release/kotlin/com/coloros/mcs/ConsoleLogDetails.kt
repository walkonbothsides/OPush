package com.coloros.mcs

import com.coloros.mcs.coloros.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.res.stringResource
import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.preference.OverlayDropdownPreference
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import android.content.Context
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.preference.SwitchPreference
import io.github.suqi8.coui.kmp.theme.COUITheme
import java.util.function.Consumer

/** Retain the exact OS selection while a refresh arrives. Nothing is written to the clipboard or
 * persisted by this view; a user explicitly selects and copies via the Android text toolbar. */
internal class ConsoleRawLog(context:Context,private val initial:String){
    private var latest by mutableStateOf(initial)
    fun update(text:String){latest=text}
    val view=consoleView(context){Body()}
    @Composable fun ColorOsPage(back:()->Unit){
        CouiPageScaffold(title=stringResource(R.string.c17_raw_log),onBack=back,wide=isWideWindow()){scope->
            LazyColumn(modifier=Modifier.couiPageScroll(scope),contentPadding=scope.contentPadding,flingBehavior=rememberCOUIFlingBehavior()){
                item { DetailCard { Body() } }
            }
        }
    }
    @Composable private fun Body(){
        var field by remember{mutableStateOf(TextFieldValue(initial))}
        var touching by remember{mutableStateOf(false)}
        LaunchedEffect(latest,touching,field.selection.collapsed){
            if(!touching && field.selection.collapsed && latest!=field.text){
                val cursor=field.selection.start.coerceIn(0,latest.length)
                field=TextFieldValue(latest,TextRange(cursor))
            }
        }
        val fieldUi:@Composable ()->Unit={
            if(field.text.isEmpty())ConsoleText("暂无运行日志",13,color=muted)
            else BasicTextField(value=field,onValueChange={field=it},readOnly=true,
                modifier=Modifier.fillMaxWidth().semantics{contentDescription="原始运行日志"}.pointerInput(Unit){
                    awaitEachGesture{
                        awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                        touching=true
                        try{do{val e=awaitPointerEvent(PointerEventPass.Initial)}while(e.changes.any{it.pressed})}
                        finally{touching=false}
                    }
                },textStyle=TextStyle(color=ink,fontSize=12.sp,lineHeight=18.sp,fontFamily=FontFamily.Monospace))
        }
        if(coui)fieldUi() else ConsoleCard(Modifier.fillMaxWidth()){fieldUi()}
    }
}

internal class ConsoleLogOptions(private val ctx:Context,private val chooseLimit:Runnable){
    private data class Flag(val title:String,val detail:String,val get:()->Boolean,val set:(Boolean)->Unit)
    private val normal=listOf(
        Flag("记录心跳日志","",{ServiceEventLog.heartbeatEnabled(ctx)},{ServiceEventLog.setHeartbeatEnabled(ctx,it)}),
        Flag("合并重复心跳","",{ServiceEventLog.mergeHeartbeats(ctx)},{ServiceEventLog.setMergeHeartbeats(ctx,it)}))
    private val sensitive=listOf(
        Flag("记录消息正文","包含通知标题和正文",{ServiceEventLog.messageBodyEnabled(ctx)},{ServiceEventLog.setMessageBodyEnabled(ctx,it)}),
        Flag("记录认证输入摘要","仅记录哈希值和长度",{ServiceEventLog.authInputsEnabled(ctx)},{ServiceEventLog.setAuthInputsEnabled(ctx,it)}),
        Flag("记录完整 RegistrationID","记录完整注册标识",{ServiceEventLog.registrationIdEnabled(ctx)},{ServiceEventLog.setRegistrationIdEnabled(ctx,it)}),
        Flag("记录真实设备标识","明文记录设备标识",{ServiceEventLog.deviceIdEnabled(ctx)},{ServiceEventLog.setDeviceIdEnabled(ctx,it)}))
    private data class State(val limit:Int,val flags:List<Boolean>)
    private fun read()=State(ServiceEventLog.limit(ctx),(normal+sensitive).map{it.get()})
    private var state by mutableStateOf(read())
    fun refresh(){state=read()}
    @Composable private fun Op(f:Flag,i:Int){
        val checked=state.flags[i];val toggle:(Boolean)->Unit={f.set(it);refresh()}
        if(coui)SwitchPreference(checked,toggle,title=f.title,summary=f.detail.ifBlank{null})
        else ConsoleSwitchRow(f.title,R.drawable.ic_log_settings,checked,detail=f.detail,action=toggle)
    }
    @Composable fun ColorOsPage(back:()->Unit){
        CouiPageScaffold(title=stringResource(R.string.c17_log_options),onBack=back,wide=isWideWindow()){scope->
            LazyColumn(modifier=Modifier.couiPageScroll(scope),contentPadding=scope.contentPadding,flingBehavior=rememberCOUIFlingBehavior()){
                item{PreferenceCategory(title=stringResource(R.string.c17_records))
                    val limits=listOf(100,500,1000,5000)
                    Group{item{OverlayDropdownPreference(title="保留条数",items=limits.map(Int::toString),
                        selectedIndex=limits.indexOf(state.limit).coerceAtLeast(0),onSelectedIndexChange={i->
                            limits.getOrNull(i)?.let{ServiceEventLog.setLimit(ctx,it);refresh()}
                        })}
                        normal.forEachIndexed{i,f->item(key=f.title){Op(f,i)}}}}
                item{PreferenceCategory(title=stringResource(R.string.c17_sensitive_records))
                    Group{sensitive.forEachIndexed{i,f->item(key=f.title){Op(f,i+normal.size)}}
                        item{BasicComponent(summary="已写入的敏感内容可用“清空日志”删除。")}}}
            }
        }
    }
    val view=consoleView(ctx){
        if(coui)Column{
            Group{item{BasicComponent(title="保留条数",summary=state.limit.toString(),onClick=chooseLimit::run)}
                normal.forEachIndexed{i,f->item(key=f.title){Op(f,i)}}}
            Group{sensitive.forEachIndexed{i,f->item(key=f.title){Op(f,i+normal.size)}}
                item{BasicComponent(summary="已写入的敏感内容可用“清空日志”删除。")}}
        }else Column(verticalArrangement=Arrangement.spacedBy(14.dp)){
            ConsoleCard(Modifier.fillMaxWidth(),PaddingValues(horizontal=18.dp)){
                ConsoleRow("保留条数",null,state.limit.toString(),chooseLimit::run)
                normal.forEachIndexed{i,f->ConsoleDivider();Op(f,i)}
            }
            ConsoleCard(Modifier.fillMaxWidth(),PaddingValues(horizontal=18.dp,vertical=6.dp)){
                sensitive.forEachIndexed{i,f->if(i>0)ConsoleDivider();Op(f,i+normal.size)}
                Spacer(Modifier.height(10.dp));ConsoleText("已写入的敏感内容可用“清空日志”删除。",13,color=muted);Spacer(Modifier.height(8.dp))
            }
        }
    }
}
