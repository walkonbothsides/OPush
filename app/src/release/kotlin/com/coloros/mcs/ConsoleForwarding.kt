package com.coloros.mcs

import com.coloros.mcs.coloros.*
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.TopTips
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.*
import io.github.suqi8.coui.kmp.basic.DropdownArrowEndAction
import io.github.suqi8.coui.kmp.basic.DropdownDefaults
import io.github.suqi8.coui.kmp.basic.DropdownEntry
import io.github.suqi8.coui.kmp.basic.DropdownItem
import io.github.suqi8.coui.kmp.popup.OverlayDropdownPopup
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.preference.*
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.util.TypedValue
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.widget.doAfterTextChanged
import java.util.function.Consumer

/** The existing provider registry is the destination of truth. No credential is saved to Compose/Bundle state. */
internal class ConsoleForwarding(private val activity:Activity,private val toast:Consumer<String>) {
    private var config by mutableStateOf(NotificationForwarding.settings(activity))
    private var channels by mutableStateOf(NotificationForwarding.channels(activity))
    private var selected by mutableStateOf(NotificationForwarding.selectedChannel(activity))
    private var enabled by mutableStateOf(NotificationForwarding.masterEnabled(activity))
    private fun serverOf(s:NotificationForwarding.Settings)=if(s.server().isEmpty() && s.topic().isEmpty() && !s.hasToken())"https://ntfy.sh" else s.server()
    private var server by mutableStateOf(serverOf(config))
    private var topic by mutableStateOf(config.topic())
    private var tokenLength by mutableIntStateOf(0)
    private var clearing by mutableStateOf(false)
    private var error by mutableStateOf("")
    private var secret:EditText?=null
    private var telegramConfig by mutableStateOf(NotificationForwarding.telegramSettings(activity))
    private var chatId by mutableStateOf(telegramConfig.chatId())
    private var telegramTokenLength by mutableIntStateOf(0)
    private var telegramClearing by mutableStateOf(false)
    private var telegramError by mutableStateOf("")
    private var telegramSecret:EditText?=null
    private val ntfyDirty get()=server.trim()!=serverOf(config)||topic.trim()!=config.topic()||tokenLength!=0||clearing
    private val telegramDirty get()=chatId.trim()!=telegramConfig.chatId()||telegramTokenLength!=0||telegramClearing
    private val dirty get()=if(selected==NotificationForwarding.TELEGRAM_ID)telegramDirty else ntfyDirty
    fun clear(){
        secret?.text?.clear();secret=null;tokenLength=0;server="";topic="";error="";clearing=false
        telegramSecret?.text?.clear();telegramSecret=null;telegramTokenLength=0;chatId="";telegramError="";telegramClearing=false
    }
    fun refresh() {
        val s=NotificationForwarding.settings(activity)
        val t=NotificationForwarding.telegramSettings(activity)
        val next=NotificationForwarding.selectedChannel(activity)
        val switched=next!=selected
        if(switched || (!ntfyDirty && (s.server()!=config.server() || s.topic()!=config.topic() || s.hasToken()!=config.hasToken()))){
            server=serverOf(s);topic=s.topic();secret?.text?.clear();tokenLength=0;clearing=false;error=""
        }
        if(switched || (!telegramDirty && (t.chatId()!=telegramConfig.chatId() || t.hasToken()!=telegramConfig.hasToken()))){
            chatId=t.chatId();telegramSecret?.text?.clear();telegramTokenLength=0;telegramClearing=false;telegramError=""
        }
        config=s;telegramConfig=t;channels=NotificationForwarding.channels(activity)
        enabled=NotificationForwarding.masterEnabled(activity);selected=next
    }
    private fun setMaster(value:Boolean){
        if(value && dirty){toast.accept("请先保存当前渠道配置");return}
        try{NotificationForwarding.setMasterEnabled(activity,value)}catch(_:RuntimeException){toast.accept("无法切换转发，请检查配置。")};refresh()
    }
    private fun select(id:String,focus:androidx.compose.ui.focus.FocusManager){
        if(id==selected)return
        try{
            NotificationForwarding.selectChannel(activity,id)
            // Changing recipient/provider invalidates pending sends and clears unsaved credentials.
            focus.clearFocus();refresh()
        }catch(_:RuntimeException){toast.accept("无法切换转发渠道，请重试。")}
    }
    private fun summary(configured:Boolean)=when{
        enabled && dirty->"使用已保存的配置 · 修改尚未保存"
        enabled->"已开启 · "+(if(selected==NotificationForwarding.TELEGRAM_ID)telegramConfig.status() else config.status())
        dirty->"配置尚未保存"
        configured->"已配置 · 手动开启后才会发送"
        else->"未配置 · 请先填写并保存"
    }
    @Composable fun ColorOsPage(back:()->Unit){
        val focus=LocalFocusManager.current
        val c=channels.firstOrNull{it.id()==selected}
        val can=enabled || (c?.configured()==true && !dirty)
        CouiPageScaffold(title=stringResource(R.string.c17_forward),onBack=back,wide=isWideWindow()){scope->
            LazyColumn(Modifier.couiPageScroll(scope),contentPadding=scope.contentPadding,flingBehavior=rememberCOUIFlingBehavior()){
                item(key="privacy"){ForwardingInfoTip(stringResource(R.string.c17_forward_privacy),"coui-forward-info")}
                item(key="master"){
                    PreferenceCategory(title=stringResource(R.string.c17_forward_group))
                    Group{
                        item{SwitchPreference(modifier=Modifier.testTag("forward_master").semantics(mergeDescendants=true){if(!can)disabled()},checked=enabled,onCheckedChange=::setMaster,title=stringResource(R.string.c17_forward_auto),
                            summary=summary(c?.configured()==true),enabled=can)}
                        item {
                            var expanded by remember { mutableStateOf(false) }
                            BasicComponent(title=stringResource(R.string.c17_forward_channel),
                                enabled=channels.isNotEmpty(), role=androidx.compose.ui.semantics.Role.DropdownList,
                                onClick={ focus.clearFocus(); expanded=true },
                                endActions={
                                    Row(Modifier.padding(end=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                        c?.let{ForwardingChannelIcon(it.id(),Modifier.testTag("coui-forward-channel-icon-current"))}
                                        io.github.suqi8.coui.kmp.basic.Text(c?.displayName().orEmpty(),style=COUITheme.textStyles.bodyS,color=COUITheme.colorScheme.labelSecondary)
                                    }
                                    DropdownArrowEndAction(COUITheme.colorScheme.labelSecondary)
                                    if (channels.isNotEmpty()) {
                                        OverlayDropdownPopup(
                                            entry=DropdownEntry(channels.map { channel ->
                                                DropdownItem(text=channel.displayName(), selected=channel.id()==selected,
                                                    leadingContent={ForwardingChannelIcon(channel.id(),Modifier.testTag("coui-forward-channel-icon-"+channel.id()))},
                                                    onClick={ select(channel.id(),focus) })
                                            }),
                                            show=expanded, onDismiss={ expanded=false }, onDismissFinished={},
                                            maxHeight=null, dropdownColors=DropdownDefaults.dropdownColors(),
                                            renderInRootScaffold=true
                                        )
                                    }
                                })
                        }
                    }
                }

                item(key="provider-fields"){
                    ForwardingChannelSwap(selected){
                        when(selected){
                            NotificationForwarding.NTFY_ID -> {
                                PreferenceCategory(title=stringResource(R.string.c17_ntfy_config))
                                ForwardingInfoTip("公开主题不等于私密，建议使用有访问控制的私有主题。","coui-forward-ntfy-info")
                                DetailCard { Fields() }
                            }
                            NotificationForwarding.TELEGRAM_ID -> {
                                PreferenceCategory(title=stringResource(R.string.c17_telegram_config))
                                ForwardingInfoTip("请先向 Bot 发送 /start 或将 Bot 加入有发言权限的群组、频道。通知将发送至你填写的聊天。为避免循环，不转发 Telegram 客户端自身的通知。",
                                    "coui-forward-telegram-info")
                                DetailCard { TelegramFields() }
                            }
                        }
                    }
                }
            }
        }
    }
    @Composable private fun ForwardingInfoTip(text:String,tag:String){
        TopTips(text=text,modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(bottom=8.dp).testTag(tag),
            startIcon={Icon(COUIIcons.Info,null,Modifier.size(20.dp).testTag(tag+"-icon"),
                tint=COUITheme.colorScheme.labelSecondary)})
    }

    @Composable private fun Fields(){
        val focus=LocalFocusManager.current
                if(!coui){
                    ForwardingHelp("公开主题不等于私密，建议使用有访问控制的私有主题。")
                    Spacer(Modifier.height(14.dp))
                }
                PrivateField("服务器地址","https://ntfy.sh",server,InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI){server=it;error=""}
                Spacer(Modifier.height(14.dp))
                PrivateField("Topic","请输入 Topic",topic,InputType.TYPE_CLASS_TEXT){topic=it;error=""}
                Spacer(Modifier.height(14.dp));ForwardingFieldLabel("访问令牌（选填）")
                // Deliberately keep a single platform password editor for IME no-learning, autofill,
                // state-saving semantics and immediate mutable-buffer clearing; never prefill the token.
                val hint=if(clearing)"保存后清除令牌" else if(config.hasToken())"已保存 · 同服务器留空保留" else "Bearer 访问令牌"
                val color=ink.toArgb();val hintColor=muted.toArgb()
                val native = coui
                val editorSize = forwardingEditorTextSize()
                AndroidView(factory={c->privateEditor(c,InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,native,editorSize).also{v->
                    secret=v;v.contentDescription="访问令牌（选填）";v.transformationMethod=PasswordTransformationMethod.getInstance()
                    v.applyForwardingTypography(editorSize)
                    v.imeOptions=EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    v.doAfterTextChanged{tokenLength=it?.length?:0;if(tokenLength>0)clearing=false;error=""}
                }},modifier=editorModifier(),onRelease={v->v.text?.clear();if(secret===v){secret=null;tokenLength=0}},update={v->v.hint=hint;v.setTextColor(color);v.setHintTextColor(hintColor)})
                if(config.hasToken())ConsoleAction(if(clearing)"撤销清除令牌" else "清除已保存令牌"){clearing=!clearing;if(clearing)secret?.text?.clear()}
                if(error.isNotEmpty()){Spacer(Modifier.height(8.dp));ForwardingHelp(error,color=colorResource(R.color.opush_negative))}
                Spacer(Modifier.height(8.dp));ConsoleAction("保存配置"){
                    try{
                        NotificationForwarding.save(activity,server,topic,secret?.text?.toString().orEmpty(),clearing && tokenLength==0)
                        val saved=NotificationForwarding.settings(activity);config=saved;server=serverOf(saved);topic=saved.topic()
                        secret?.text?.clear();clearing=false;error="";refresh()
                        secret?.let{activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken,0)}
                        focus.clearFocus();toast.accept("配置已保存，请手动开启转发")
                    }catch(_:IllegalArgumentException){error="请输入有效的 HTTPS 服务器根地址、1–64 位字母/数字/下划线/连字符 Topic，并检查访问令牌。"}
                    catch(_:RuntimeException){error="无法安全保存配置，请重试。"}
                }
    }
    @Composable private fun TelegramFields(){
        val focus=LocalFocusManager.current
        if(!coui){
            ForwardingHelp("请先向 Bot 发送 /start 或将 Bot 加入有发言权限的群组、频道。通知将发送至你填写的聊天。")
            Spacer(Modifier.height(14.dp))
        }
        PrivateField("Chat ID","数字 ID 或 @频道用户名",chatId,InputType.TYPE_CLASS_TEXT){chatId=it;telegramError=""}
        Spacer(Modifier.height(14.dp))
        ForwardingFieldLabel("Bot Token")
        val hint=if(telegramClearing)"保存后清除令牌" else if(telegramConfig.hasToken())"已保存 · 留空保留" else "请输入 Bot Token"
        val color=ink.toArgb();val hintColor=muted.toArgb()
        val native=coui
        val editorSize=forwardingEditorTextSize()
        AndroidView(factory={c->privateEditor(c,InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,native,editorSize).also{v->
            telegramSecret=v;v.contentDescription="Bot Token";v.transformationMethod=PasswordTransformationMethod.getInstance()
            v.applyForwardingTypography(editorSize)
            v.imeOptions=EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            v.doAfterTextChanged{telegramTokenLength=it?.length?:0;if(telegramTokenLength>0)telegramClearing=false;telegramError=""}
        }},modifier=editorModifier(),onRelease={v->v.text?.clear();if(telegramSecret===v){telegramSecret=null;telegramTokenLength=0}},
            update={v->v.hint=hint;v.setTextColor(color);v.setHintTextColor(hintColor)})
        if(telegramConfig.hasToken())ConsoleAction(if(telegramClearing)"撤销清除 Bot Token" else "清除已保存 Bot Token"){
            telegramClearing=!telegramClearing;if(telegramClearing)telegramSecret?.text?.clear()
        }
        Spacer(Modifier.height(8.dp))
        if(!coui)ForwardingHelp("为避免循环，不转发 Telegram 客户端自身的通知。")
        if(telegramError.isNotEmpty()){
            Spacer(Modifier.height(8.dp));ForwardingHelp(telegramError,color=colorResource(R.color.opush_negative))
        }
        Spacer(Modifier.height(8.dp));ConsoleAction("保存配置"){
            try{
                NotificationForwarding.saveTelegram(activity,chatId,telegramSecret?.text?.toString().orEmpty(),telegramClearing && telegramTokenLength==0)
                telegramConfig=NotificationForwarding.telegramSettings(activity);chatId=telegramConfig.chatId()
                telegramSecret?.text?.clear();telegramClearing=false;telegramError="";refresh()
                telegramSecret?.let{activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken,0)}
                focus.clearFocus();toast.accept("配置已保存，请手动开启转发")
            }catch(_:IllegalArgumentException){telegramError="请检查 Chat ID 与 Bot Token 格式。"}
            catch(_:RuntimeException){telegramError="无法安全保存配置，请重试。"}
        }
    }

    val view=settingsConsoleView(activity){
        var expanded by remember { mutableStateOf(false) }
        val focus=LocalFocusManager.current
        val channel=channels.firstOrNull{it.id()==selected}
        val canToggle=enabled || (channel?.configured()==true && !dirty)
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            ConsoleCard(Modifier.fillMaxWidth()){
                Row(Modifier.fillMaxWidth().classicSettingsPressClip().toggleable(enabled,canToggle,Role.Switch){
                    setMaster(it)
                }.heightIn(min=54.dp).alpha(if(canToggle)1f else .65f),verticalAlignment=Alignment.CenterVertically){
                    ConsoleText("自动转发",17,Modifier.weight(1f),weight=FontWeight.Bold)
                    if(coui)io.github.suqi8.coui.kmp.basic.Switch(enabled,null,enabled=canToggle)
                    else {
                        val shape=RoundedCornerShape(22.dp)
                        Box(Modifier.size(48.dp,28.dp).background(if(enabled)accent else colorResource(R.color.opush_stone_sunk),shape)
                            .border(1.dp,colorResource(R.color.opush_stone_edge),shape),contentAlignment=if(enabled)Alignment.CenterEnd else Alignment.CenterStart){
                            Spacer(Modifier.padding(horizontal=2.dp).size(22.dp).background(colorResource(R.color.opush_raised),shape))
                        }
                    }
                }
                val summary=summary(channel?.configured()==true)
                ForwardingHelp(summary,Modifier.semantics{liveRegion=LiveRegionMode.Polite})
                Spacer(Modifier.height(10.dp));ForwardingHelp("开启后，OPush 正常发布的新通知（来源应用、标题和正文）发送至所选渠道。接收服务器可能保留这些内容。")
                Spacer(Modifier.height(12.dp));ConsoleDivider()
                val arrowRotation by animateFloatAsState(
                    if(expanded)180f else 0f,
                    tween(if(ReleaseUi.motionEnabled(activity))160 else 0),label="classic forwarding channel arrow")
                val gapPx=with(LocalDensity.current){6.dp.roundToPx()}
                val position=remember(gapPx){BelowAnchor(gapPx)}
                Box(Modifier.fillMaxWidth()) {
                    ConsoleRow("转发渠道",null,onClick={expanded=!expanded},trailing={
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                channel?.let{ForwardingChannelIcon(it.id(),Modifier.testTag("classic-forward-channel-icon-current"))}
                                ConsoleText(channel?.displayName()?:"请选择",15,
                                    Modifier.testTag("classic-forward-channel-value"),color=muted)
                            }
                            ConsoleIcon(R.drawable.ic_expand_more,18.dp,muted,
                                Modifier.rotate(arrowRotation).testTag("classic-forward-channel-arrow"))
                        }
                    })
                    if(expanded) Popup(popupPositionProvider=position,onDismissRequest={expanded=false},
                        properties=PopupProperties(focusable=true)){
                        val menuShape=RoundedCornerShape(16.dp)
                        ConsoleCard(Modifier.width(176.dp).shadow(7.dp,menuShape,clip=false)
                            .testTag("classic-forward-channel-menu"),PaddingValues(6.dp),16.dp){
                            Column(Modifier.fillMaxWidth().selectableGroup()){
                                channels.forEach{c->
                                    val chosen=c.id()==selected
                                    val rowShape=RoundedCornerShape(12.dp)
                                    Row(Modifier.fillMaxWidth().clip(rowShape)
                                        .background(if(chosen)accent.copy(alpha=.08f) else androidx.compose.ui.graphics.Color.Transparent)
                                        .selectable(chosen,role=Role.RadioButton,onClick={
                                            expanded=false;select(c.id(),focus)
                                        })
                                        .heightIn(min=48.dp).padding(horizontal=12.dp,vertical=8.dp)
                                        .testTag("classic-forward-channel-"+c.id()),
                                        verticalAlignment=Alignment.CenterVertically){
                                        ForwardingChannelIcon(c.id(),Modifier.testTag("classic-forward-channel-icon-"+c.id()))
                                        Spacer(Modifier.width(8.dp))
                                        ConsoleText(c.displayName(),15,Modifier.weight(1f),
                                            color=if(chosen)ink else muted,weight=if(chosen)FontWeight.Medium else FontWeight.Normal)
                                        Spacer(Modifier.width(12.dp))
                                        if(chosen)ConsoleIcon(R.drawable.ic_region_check,18.dp,accent)
                                        else Spacer(Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            ForwardingChannelSwap(selected){
                when(selected){
                    NotificationForwarding.NTFY_ID -> ConsoleCard(Modifier.fillMaxWidth()){
                        ConsoleText("ntfy 配置",17,weight=FontWeight.Bold);Spacer(Modifier.height(8.dp))
                        Fields()
                    }
                    NotificationForwarding.TELEGRAM_ID -> ConsoleCard(Modifier.fillMaxWidth()){
                        ConsoleText(stringResource(R.string.c17_telegram_config),17,weight=FontWeight.Bold);Spacer(Modifier.height(8.dp))
                        TelegramFields()
                    }
                }
            }
        }
    }
}
internal val ForwardingChannelMotionProgress = SemanticsPropertyKey<Float>("ForwardingChannelMotionProgress")
private var SemanticsPropertyReceiver.forwardingChannelMotion by ForwardingChannelMotionProgress

/** Never retain an outgoing provider form: the previous native password editor is disposed immediately.
 *  Only the incoming content is animated; the switch, dropdown and shared description stay stationary. */
@Composable internal fun ForwardingChannelSwap(channel:String,content:@Composable ColumnScope.()->Unit){
    val enabled=ReleaseUi.motionEnabled(LocalContext.current)
    var presented by remember { mutableStateOf(channel) }
    val progress=remember(channel,enabled){Animatable(if(enabled && channel!=presented)0f else 1f)}
    LaunchedEffect(channel,enabled){
        presented=channel
        if(enabled && progress.value<1f)progress.animateTo(1f,tween(240,easing=CubicBezierEasing(.2f,0f,.2f,1f)))
    }
    Column(Modifier.fillMaxWidth().testTag("forward-provider-content")
        .semantics{forwardingChannelMotion=progress.value}
        .graphicsLayer{
            alpha=.2f+.8f*progress.value
        }){
        key(channel){content()}
    }
}
/** Local, provider-specific icon; no network or remote image loading on this settings page. */
@Composable private fun ForwardingChannelIcon(id:String,modifier:Modifier=Modifier){
    val icon=when(id){
        NotificationForwarding.NTFY_ID->R.drawable.ic_forward_channel_ntfy
        NotificationForwarding.TELEGRAM_ID->R.drawable.ic_forward_channel_telegram
        else->R.drawable.ic_client_send
    }
    if(id==NotificationForwarding.NTFY_ID || id==NotificationForwarding.TELEGRAM_ID) Image(painterResource(icon),null,modifier.size(20.dp))
    else ConsoleIcon(icon,20.dp,muted,modifier)
}
@Composable private fun editorModifier(): Modifier {
    val base = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    if (!coui) return base
    return Modifier.padding(top = 4.dp)
        .background(COUITheme.colorScheme.secondaryVariant, RoundedCornerShape(10.dp))
        .padding(horizontal = 12.dp).then(base)
}

/** Labels, helper copy and editor values use a single hierarchy per theme.
 * Native EditText is retained for selection, IME and password privacy. */
@Composable private fun ForwardingFieldLabel(label:String) {
    if(coui) io.github.suqi8.coui.kmp.basic.Text(label,style=COUITheme.textStyles.bodyS,
        color=COUITheme.colorScheme.labelSecondary)
    else ConsoleText(label,14,color=muted,weight=FontWeight.Medium)
}

@Composable private fun ForwardingHelp(text:String,modifier:Modifier=Modifier,color:Color=muted) {
    if(coui) io.github.suqi8.coui.kmp.basic.Text(text,modifier=modifier,
        style=COUITheme.textStyles.description,color=color)
    else ConsoleText(text,13,modifier,color=color)
}

@Composable private fun forwardingEditorTextSize():Float =
    if(coui) COUITheme.textStyles.bodyM.fontSize.value else 15f

private fun EditText.applyForwardingTypography(sizeSp:Float) {
    val sans=try{resources.getFont(R.font.oppo_sans)}catch(_:RuntimeException){Typeface.DEFAULT}
    // InputType.TEXT_VARIATION_PASSWORD otherwise chooses a platform monospace
    // face. Apply our regular typeface after setting the input type/mask.
    typeface=Typeface.create(sans,400,false)
    setTextSize(TypedValue.COMPLEX_UNIT_SP,sizeSp)
    includeFontPadding=false
    gravity=Gravity.CENTER_VERTICAL or Gravity.START
}

private fun privateEditor(context:Context,type:Int,native:Boolean,sizeSp:Float)=EditText(context).apply {
    if (native) background = null
    setSingleLine(true);inputType=type or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    imeOptions=EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO;isSaveEnabled=false;isSaveFromParentEnabled=false
    applyForwardingTypography(sizeSp)
}
@Composable private fun PrivateField(label:String,hint:String,value:String,type:Int,change:(String)->Unit) {
    val latest by rememberUpdatedState(change)
    ForwardingFieldLabel(label)
    val color=ink.toArgb();val hintColor=muted.toArgb()
    val native = coui
    val editorSize = forwardingEditorTextSize()
    AndroidView(factory={c->privateEditor(c,type,native,editorSize).also{v->v.contentDescription=label;v.setText(value);v.doAfterTextChanged{latest(it?.toString().orEmpty())}}},
        modifier=editorModifier(),update={v->
            v.hint=hint;v.setTextColor(color);v.setHintTextColor(hintColor)
            if(v.text.toString()!=value){v.setText(value);v.setSelection(value.length)}
        })
}
private class BelowAnchor(private val gapPx:Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds:IntRect,windowSize:IntSize,layoutDirection:LayoutDirection,popupContentSize:IntSize):IntOffset {
        val x=if(layoutDirection==LayoutDirection.Ltr) anchorBounds.right-popupContentSize.width else anchorBounds.left
        val below=anchorBounds.bottom+gapPx
        val y=if(below+popupContentSize.height<=windowSize.height) below else anchorBounds.top-gapPx-popupContentSize.height
        return IntOffset(x.coerceIn(0,(windowSize.width-popupContentSize.width).coerceAtLeast(0)),y.coerceIn(0,(windowSize.height-popupContentSize.height).coerceAtLeast(0)))
    }
}
