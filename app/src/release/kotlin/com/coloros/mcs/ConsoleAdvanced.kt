package com.coloros.mcs

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.res.stringResource
import com.coloros.mcs.coloros.*
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.TopTips
import io.github.suqi8.coui.kmp.basic.TopTipsDefaults
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.*
import androidx.compose.ui.platform.testTag
import io.github.suqi8.coui.kmp.preference.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import android.content.Context
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.util.function.Consumer

// The two symbolic regions are monochrome; national/union flags keep their artwork colors.
internal fun regionUsesThemeTint(region:ServiceRegion.Selection):Boolean =
    region == ServiceRegion.Selection.AUTOMATIC || region == ServiceRegion.Selection.OVERSEAS

@Composable private fun RegionArtwork(region:ServiceRegion.Selection,size:Dp) {
    val filter = if(regionUsesThemeTint(region)) ColorFilter.tint(ink) else null
    Image(painterResource(ReleaseSettings.regionIcon(region)),null,Modifier.size(size),colorFilter=filter)
}

internal class ConsoleAdvanced(private val context:Context, private val save:java.util.function.Function<ServiceRegion.Selection,String?>,
    val toggle:Consumer<Boolean>,val choose:Runnable,val targets:Runnable){
    data class State(val current:ServiceRegion.Selection,val delegation:Boolean,val status:String,val available:Boolean,
        val model:String,val count:String,val pending:Boolean,val moduleDetail:String)
    private var state by mutableStateOf<State?>(null)
    fun show(value:State){state=value}
    @Composable private fun Region(s:State,native:Boolean){
        var expanded by remember{mutableStateOf(false)}
        var baseline by remember{mutableStateOf(s.current)}
        var draft by remember{mutableStateOf(s.current)}
        var error by remember{mutableStateOf<String?>(null)}
        LaunchedEffect(s.current){if(draft==baseline) draft=s.current;baseline=s.current;error=null}
        val transition=updateTransition(expanded,label="region picker")
        val duration=if(ReleaseUi.motionEnabled(context))220 else 0
        val angle by transition.animateFloat({tween(duration)},label="region chevron"){if(it)180f else 0f}
        if(native){
            val expand={baseline=s.current;draft=s.current;error=null;expanded=!expanded}
            BasicComponent(title=stringResource(R.string.c17_push_region),onClick=expand,
                modifier=Modifier.semantics{stateDescription=if(expanded)"已展开" else "已折叠"},
                endActions={Text(s.current.label,style=COUITheme.textStyles.bodyS,color=COUITheme.colorScheme.labelSecondary)
                    ConsoleIcon(R.drawable.ic_expand_more,18.dp,muted,Modifier.rotate(angle))})
        }else{
                Box(Modifier.semantics { stateDescription=if(expanded)"已展开" else "已折叠" }){
                    ConsoleRow("推送区域",null,s.current.label,onClick={
                        baseline=s.current;draft=s.current;error=null;expanded=!expanded
                    }){ConsoleIcon(R.drawable.ic_expand_more,18.dp,muted,Modifier.rotate(angle))}
                }
        }
                transition.AnimatedVisibility(visible={it},enter=expandVertically(tween(duration))+fadeIn(tween(duration)),
                    exit=shrinkVertically(tween(duration))+fadeOut(tween(duration))){
                    Column(Modifier.fillMaxWidth().padding(bottom=12.dp)){
                        if (native) {
                            Column(Modifier.selectableGroup()) {
                                ServiceRegion.Selection.values().forEach { region ->
                                    RadioButtonPreference(
                                        title = region.label,
                                        selected = draft == region,
                                        modifier = Modifier.semantics(mergeDescendants = true) { selected = draft == region },
                                        radioButtonLocation = RadioButtonLocation.End,
                                        startAction = {
                                            RegionArtwork(region,24.dp)
                                        },
                                        onClick = {
                                            draft = region
                                            error = null
                                        }
                                    )
                                }
                            }
                        } else BoxWithConstraints{
                            val tileWidth=((maxWidth-18.dp)/4).coerceAtLeast(74.dp)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                                horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                ServiceRegion.Selection.values().forEach{ item->
                                    val shape=RoundedCornerShape(12.dp)
                                    val selected=draft==item
                                    Column(Modifier.width(tileWidth).clip(shape).background(accent.copy(alpha=if(selected).13f else .035f))
                                        .then(if(selected)Modifier.border(1.dp,accent,shape) else Modifier)
                                        .selectable(selected,role=Role.RadioButton){draft=item;error=null}
                                        .padding(vertical=10.dp,horizontal=3.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                        RegionArtwork(item,31.dp)
                                        Spacer(Modifier.height(6.dp));ConsoleText(item.label,13,weight=FontWeight.Medium)
                                    }
                                }
                            }
                        }
                        AnimatedVisibility(draft!=baseline,enter=expandVertically(tween(duration)),exit=shrinkVertically(tween(duration))){
                            Column(Modifier.padding(horizontal = if (native) 16.dp else 0.dp)) {
                                error?.let{ConsoleText(it,13,Modifier.semantics{liveRegion=LiveRegionMode.Polite},color=accent)}
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    Box(Modifier.weight(1f)){ConsoleAction("取消",true){expanded=false;draft=s.current;error=null}}
                                    Box(Modifier.weight(1f)){ConsoleAction("保存",true){error=save.apply(draft);if(error==null)expanded=false}}
                                }
                            }
                        }
                    }
                }
    }
    @Composable fun ColorOsPage(back:()->Unit){
        val s=state?:return
        CouiPageScaffold(title=stringResource(R.string.c17_advanced),onBack=back,wide=isWideWindow()){scope->
            val status=if(s.pending)stringResource(R.string.c17_probing) else s.moduleDetail
            LazyColumn(modifier=Modifier.couiPageScroll(scope),contentPadding=scope.contentPadding,flingBehavior=rememberCOUIFlingBehavior()){
                if(status.isNotEmpty())item(key="module-tip"){
                        val colors=COUITheme.colorScheme
                        // COUI's persistent contextual TopTips, not a disabled preference or transient toast.
                        // Pending is neutral, confirmed unavailable states retain their precise diagnostic reason.
                        TopTips(text=status,modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp)
                            .padding(bottom=8.dp).testTag(if(s.pending)"coui-module-probing" else "coui-module-warning")
                            .semantics{liveRegion=LiveRegionMode.Polite},
                            startIcon=if(s.pending)null else { {Icon(COUIIcons.Info,null,Modifier.size(20.dp),tint=colors.orange)} },
                            colors=if(s.pending)TopTipsDefaults.topTipsColors() else
                                TopTipsDefaults.topTipsColors(containerColor=colors.containerOrange,
                                    contentColor=colors.labelPrimary))
                    }
                item(key="region"){PreferenceCategory(title=stringResource(R.string.c17_connection_group))
                    Group{item{Column(Modifier.fillMaxWidth()){Region(s,true)}}}}
                item(key="delegate"){PreferenceCategory(title=stringResource(R.string.c17_notifications_group))
                    Group{item{SwitchPreference(title=stringResource(R.string.c17_delegate),checked=s.delegation,
                        enabled=android.os.Build.VERSION.SDK_INT>=29,onCheckedChange={toggle.accept(it)},
                        summary=stringResource(R.string.release_notification_delegation_description),
                        modifier=Modifier.semantics{if(s.status.isNotEmpty())stateDescription=s.status})}
                        item { ThawSettings(context, true) }
                    }}
                item(key="module"){PreferenceCategory(title=stringResource(R.string.c17_module_group))
                    Group(modifier=Modifier.testTag("coui-module-controls")){
                        item{ArrowPreference(title=stringResource(R.string.c17_device_model),summary=s.model.ifBlank{null},
                            modifier=Modifier.semantics(mergeDescendants=true){if(!s.available){disabled();stateDescription=status}},
                            enabled=s.available,onClick={choose.run()})}
                        item{ArrowPreference(title=stringResource(R.string.c17_target_apps),summary=s.count.ifBlank{null},
                            modifier=Modifier.semantics(mergeDescendants=true){if(!s.available){disabled();stateDescription=status}},
                            enabled=s.available,onClick={targets.run()})}
                    }
                }
            }
        }
    }
    val view=settingsConsoleView(context){
        val s=state?:return@settingsConsoleView
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)){
            ConsoleCard(Modifier.fillMaxWidth(),PaddingValues(horizontal=18.dp)){ Region(s,false)
            }
            ConsoleCard(Modifier.fillMaxWidth(),PaddingValues(horizontal=18.dp)){
                Box(Modifier.semantics{if(s.status.isNotEmpty())stateDescription=s.status}){
                    ClassicDelegationSwitch(s.delegation,android.os.Build.VERSION.SDK_INT>=29){toggle.accept(it)}
                }
                ConsoleDivider()
                ThawSettings(context, false)
            }
            Column{
                Box(Modifier.padding(start=18.dp)){
                    ConsoleText("Zygisk 辅助模块",14,Modifier.semantics{heading()},color=muted,weight=FontWeight.Medium)
                }
                Spacer(Modifier.height(7.dp))
                ConsoleCard(Modifier.fillMaxWidth(),PaddingValues(horizontal=18.dp)){
                    val status=if(s.pending)"检查中…" else s.moduleDetail
                    Column(Modifier.semantics{if(status.isNotEmpty())stateDescription=status}){
                        ConsoleRow("伪装机型",null,s.model,onClick={choose.run()},enabled=s.available);ConsoleDivider()
                        ConsoleRow("Zygisk 目标应用",null,s.count,onClick={targets.run()},enabled=s.available)
                        if(s.moduleDetail.isNotEmpty())ConsoleText(s.moduleDetail,13,Modifier.padding(bottom=12.dp),color=muted)
                    }
                }
            }
        }
    }
}


@Composable private fun ThawSettings(context: Context, native: Boolean) {
    var enabled by remember { mutableStateOf(NotificationThaw.enabled(context)) }
    val change: (Boolean) -> Unit = { value ->
        NotificationThaw.setEnabled(context, value)
        enabled = value
    }
    val title = stringResource(R.string.thaw_title)
    val summary = stringResource(R.string.thaw_summary)
    Column {
        if (native) {
            SwitchPreference(title = title, summary = summary, checked = enabled, onCheckedChange = change)
        } else {
            Row(Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
                    ConsoleText(title, 17, weight = FontWeight.Bold)
                    ConsoleText(summary, 13, Modifier.padding(top = 4.dp, end = 6.dp), color = muted)
                }
                ClassicSwitch(enabled, true, title, change)
            }
        }
    }
}

@Composable private fun ClassicDelegationSwitch(value:Boolean, enabled:Boolean, action:(Boolean)->Unit) {
    val hint=stringResource(R.string.release_notification_delegation_description)
    Row(Modifier.fillMaxWidth().alpha(if(enabled)1f else .45f).heightIn(min=56.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical=9.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                ConsoleText("通知委托",17,weight=FontWeight.Bold)
                Spacer(Modifier.width(7.dp)); ConsoleText("Root",11,color=muted)
            }
            Spacer(Modifier.height(4.dp)); ConsoleText(hint,13,color=muted)
        }
        Spacer(Modifier.width(6.dp))
        ClassicSwitch(value, enabled, "通知委托（Root）", action)
    }
}

@Composable private fun ClassicSwitch(value:Boolean, enabled:Boolean, label:String, action:(Boolean)->Unit) {
        val shift by animateDpAsState(if(value)24.dp else 4.dp,tween(if(ReleaseUi.motionEnabled(androidx.compose.ui.platform.LocalContext.current))250 else 0),label="delegation switch")
        val shape=RoundedCornerShape(24.dp)
        Box(Modifier.sizeIn(minWidth=52.dp,minHeight=48.dp).clip(shape)
            .toggleable(value,enabled=enabled,role=Role.Switch,onValueChange=action)
            .semantics { contentDescription=label },
            contentAlignment=Alignment.Center) {
            Box(Modifier.size(52.dp,32.dp).background(if(value)ink else androidx.compose.ui.res.colorResource(R.color.opush_stone_sunk),shape)
                .border(1.dp,androidx.compose.ui.res.colorResource(R.color.opush_stone_edge),shape),
                contentAlignment=Alignment.CenterStart) {
                Spacer(Modifier.offset(x=shift).size(24.dp).background(androidx.compose.ui.res.colorResource(R.color.opush_surface),shape))
            }
        }
}
