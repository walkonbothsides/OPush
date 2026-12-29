package com.coloros.mcs

import com.coloros.mcs.coloros.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.preference.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.util.function.Consumer

/** A single detail page for both styles. Privileged work remains in the same checked controller. */
internal class ConsoleAppDetail(private val context:Context, initial:ReleaseDashboardState.Client, label:String,
    initialZ:ReleaseZygisk.RowState, val pause:Consumer<Boolean>,val notify:Consumer<Boolean>,
    val changeZ:Consumer<Boolean>,val settings:Runnable,val register:Runnable){
    private var client by mutableStateOf(initial)
    private var name by mutableStateOf(label)
    private var z by mutableStateOf(initialZ)
    fun update(c:ReleaseDashboardState.Client,n:String,s:ReleaseZygisk.RowState){
        client=c;name=n;z=s
    }
    @Composable fun ColorOsPage(back:()->Unit){
        val c=client
        CouiPageScaffold(title=stringResource(R.string.c17_app_detail),onBack=back,wide=isWideWindow(),snapHeaderOnRelease=false){scope->
            LazyColumn(modifier=Modifier.couiPageScroll(scope).testTag("coui-app-detail-scroll"),contentPadding=scope.contentPadding,flingBehavior=rememberCOUIFlingBehavior()){
                item(key="brand"){AppInfoPreference(appName=name,appVersion=c.app(),icon={AppIcon(c.app(),64.dp,name+"应用图标")})}
                item(key="client"){PreferenceCategory(title=stringResource(R.string.c17_app_delivery))
                    Group{
                        item{BasicComponent(title=stringResource(R.string.c17_reg_state),summary=c.stateLabel())}
                        item{SwitchPreference(checked=c.paused(),onCheckedChange={pause.accept(it)},enabled=c.accepted(),title=stringResource(R.string.c17_pause))}
                        item{SwitchPreference(checked=!c.notificationsOff(),onCheckedChange={notify.accept(it)},enabled=c.accepted(),
                            title=stringResource(R.string.c17_forward_as_app),summary=stringResource(R.string.c17_forward_fallback))}
                        item{SwitchPreference(checked=z.checked(),onCheckedChange={changeZ.accept(it)},enabled=z.enabled(),
                            title=stringResource(R.string.c17_zygisk_style),summary=z.description().orEmpty().ifBlank{null})}
                        item{ArrowPreference(title=stringResource(R.string.c17_notification_settings),onClick={settings.run()},enabled=c.accepted(),
                            summary=if(c.pushTime().isNotEmpty())stringResource(R.string.c17_time_set) else null)}
                    }
                }
                item(key="identifier"){PreferenceCategory(title="RegistrationID")
                    DetailCard {
                        RegistrationIdentifier(c.registrationId().orEmpty())
                    }
                }
                item(key="register"){Group{item{CardButtonPreference(title=stringResource(R.string.c17_reregister),onClick={register.run()})}}}
            }
        }
    }
    val view=consoleView(context){
        val c=client
        ConsoleCard(Modifier.fillMaxWidth(),PaddingValues(horizontal=17.dp,vertical=4.dp)){
            Row(Modifier.fillMaxWidth().padding(vertical=20.dp),verticalAlignment=Alignment.CenterVertically){
                AppIcon(c.app(),54.dp,name+"应用图标");Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)){
                    ConsoleText(name,18,weight=FontWeight.Bold)
                    if(name!=c.app()){Spacer(Modifier.height(4.dp));ConsoleText(c.app(),13,color=muted)}
                }
                Spacer(Modifier.width(6.dp));ConsoleText(c.stateLabel(),13,color=muted)
            }
            ConsoleDivider()
            ConsoleSwitchRow("暂停推送",R.drawable.ic_client_pause,c.paused(),enabled=c.accepted()){pause.accept(it)}
            ConsoleDivider()
            ConsoleSwitchRow("以应用身份推送通知",R.drawable.ic_client_send,!c.notificationsOff(),
                enabled=c.accepted(),detail="失败时由推送服务发送"){notify.accept(it)}
            ConsoleDivider()
            ConsoleSwitchRow("Zygisk 伪装",R.drawable.ic_client_cube,z.checked(),enabled=z.enabled(),
                detail=z.description().orEmpty()){changeZ.accept(it)}
            ConsoleDivider()
            ConsoleRow("通知设置",R.drawable.ic_settings_bell,onClick={settings.run()},enabled=c.accepted())
            if(c.pushTime().isNotEmpty()){ConsoleText("已设置推送时段",13,color=muted);Spacer(Modifier.height(10.dp))}
            ConsoleDivider()
            Column(Modifier.padding(vertical=14.dp)){
                ConsoleText("RegistrationID",16,Modifier.semantics{heading()},weight=FontWeight.Bold)
                Spacer(Modifier.height(7.dp))
                RegistrationIdentifier(c.registrationId().orEmpty())
            }
            ConsoleDivider()
            ConsoleRow("请求重新注册",R.drawable.ic_client_refresh,onClick={register.run()})
        }
    }
}

// Both skins expose the complete identifier as selectable, read-only text. Unlike a
// decorative Text selection wrapper, the field exposes actual Android accessibility
// selection/copy operations. readOnly prevents editing and keyboard/IME display.
@Composable private fun RegistrationIdentifier(value:String){
    if(value.isEmpty()){
        if(coui)Text(stringResource(R.string.c17_not_registered),style=COUITheme.textStyles.bodyM,
            color=COUITheme.colorScheme.labelPrimary)
        else ConsoleText("未登记",13,color=muted)
    }else{
        val style=if(coui)COUITheme.textStyles.bodyM.copy(color=COUITheme.colorScheme.labelPrimary)
            else TextStyle(color=muted,fontFamily=consoleSans,fontSize=13.sp,
                fontWeight=FontWeight.Normal,lineHeight=16.9.sp)
        var field by remember(value){mutableStateOf(TextFieldValue(value))}
        BasicTextField(value=field,onValueChange={next->
            // Retain only selection; never alter the registration value with text input.
            if(next.text==value)field=next
        },readOnly=true,modifier=Modifier.fillMaxWidth(),textStyle=style,singleLine=false,
            cursorBrush=SolidColor(Color.Transparent))
    }
}
