package com.coloros.mcs

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.util.function.Consumer

/** Native Compose content for both Classic and ColorOS styles, sharing every callback. */
internal object ConsoleSettings {
    @JvmStatic fun appearance(context: Context, recreate: Runnable) = settingsConsoleView(context) {
        val mode = ReleaseAppearance.get(context)
        val style = ReleaseAppearance.style(context)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ConsoleCard(Modifier.fillMaxWidth()) {
                ConsoleText("界面风格",17,weight=FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    ReleaseAppearance.Style.values().forEach { value ->
                        ChoiceTile(value.label,style==value,Modifier.weight(1f)) {
                            if (value!=style) { ReleaseAppearance.setStyle(context,value);recreate.run() }
                        }
                    }
                }
            }
            ConsoleCard(Modifier.fillMaxWidth()) {
                ConsoleText("主题模式",17,weight=FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val stacked = maxWidth < 255.dp || maxWidth.value/3 < 66f*LocalDensity.current.fontScale
                    val options: @Composable (Modifier)->Unit = { modifier ->
                        ReleaseAppearance.Mode.values().forEach { option ->
                            val thumb = when(option) {
                                ReleaseAppearance.Mode.SYSTEM -> R.drawable.theme_system
                                ReleaseAppearance.Mode.LIGHT -> R.drawable.theme_light
                                ReleaseAppearance.Mode.DARK -> R.drawable.theme_dark
                            }
                            ClassicThemeTile(option,mode==option,modifier,thumb,stacked) {
                                if(mode!=option){ ReleaseAppearance.set(context,option);recreate.run() }
                            }
                        }
                    }
                    if(stacked) Column(Modifier.fillMaxWidth().selectableGroup(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        options(Modifier.fillMaxWidth()) }
                    else Row(Modifier.fillMaxWidth().selectableGroup(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        options(Modifier.weight(1f)) }
                }
            }
        }
    }
    /** Restore the original classic preview ratio and the narrow-screen left-image row. */
    @Composable private fun ClassicThemeTile(mode:ReleaseAppearance.Mode,selected:Boolean,modifier:Modifier,res:Int,stacked:Boolean,onClick:()->Unit){
        val shape=RoundedCornerShape(14.dp)
        val fill=colorResource(if(selected)R.color.opush_raised else R.color.opush_stone_sunk)
        val tile=modifier.clip(shape).background(fill)
            .then(if(selected)Modifier.border(1.dp,accent,shape) else Modifier)
            .selectable(selected,role=Role.RadioButton,onClick=onClick).heightIn(min=72.dp)
            .padding(horizontal=6.dp,vertical=9.dp)
        val art=Modifier.testTag("classic_theme_preview_"+mode.name)
        if(stacked){
            Row(tile,verticalAlignment=Alignment.CenterVertically){
                Image(painterResource(res),null,art.width(64.dp).aspectRatio(1f/.86f),contentScale=ContentScale.Fit)
                Spacer(Modifier.width(8.dp));ConsoleText(mode.label,14,color=if(selected)ink else muted,weight=FontWeight.Medium)
            }
        }else{
            Column(tile,horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                Image(painterResource(res),null,art.widthIn(max=100.dp).fillMaxWidth().aspectRatio(1f/.86f),contentScale=ContentScale.Fit)
                Spacer(Modifier.height(8.dp));ConsoleText(mode.label,14,color=if(selected)ink else muted,weight=FontWeight.Medium)
            }
        }
    }

    internal class UpdateLabel {
        var value by mutableStateOf("")
            private set
        fun setText(value:String) { this.value=value }
    }
    @JvmStatic fun home(context:Context, enabled:Boolean, warning:String?, iconMode:String, forwarding:String,
                        update:UpdateLabel, select:Consumer<ReleaseSettings.Page>, service:Consumer<Boolean>,
                        check:Runnable) = settingsConsoleView(context) {
        val inner=PaddingValues(horizontal=20.dp,vertical=6.dp)
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            ConsoleCard(Modifier.fillMaxWidth(),inner) {
                ConsoleSwitchRow("推送服务",R.drawable.ic_settings_bell,enabled){service.accept(it)}
                ConsoleDivider()
                ConsoleRow("设备与权限",R.drawable.ic_settings_shield,warning.orEmpty(),{select.accept(ReleaseSettings.Page.SERVICE)},valueColor=if(warning!=null)colorResource(R.color.opush_warning) else muted)
            }
            ConsoleCard(Modifier.fillMaxWidth(),inner){
                ConsoleRow("通知转发",R.drawable.ic_client_send,forwarding,{select.accept(ReleaseSettings.Page.FORWARDING)})
            }
            ConsoleCard(Modifier.fillMaxWidth().testTag("settings_general"),inner){
                ConsoleRow("通知图标",R.drawable.ic_settings_notification,iconMode,{select.accept(ReleaseSettings.Page.ICONS)})
                ConsoleDivider()
                ConsoleRow("外观",R.drawable.ic_settings_palette,onClick={select.accept(ReleaseSettings.Page.APPEARANCE)})
                ConsoleDivider()
                ConsoleRow("高级设置",R.drawable.ic_settings_gear,onClick={select.accept(ReleaseSettings.Page.ADVANCED)})
                ConsoleDivider()
                ConsoleRow("检查更新",R.drawable.ic_client_refresh,update.value,{check.run()})
                ConsoleDivider()
                ConsoleRow("关于",R.drawable.ic_settings_info,onClick={select.accept(ReleaseSettings.Page.ABOUT)})
            }
        }
    }
}
