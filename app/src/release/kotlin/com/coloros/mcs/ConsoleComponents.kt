package com.coloros.mcs

import android.content.Context
import android.content.res.Configuration
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import io.github.suqi8.coui.kmp.basic.Card as CouiCard
import io.github.suqi8.coui.kmp.basic.Switch as CouiSwitch
import io.github.suqi8.coui.kmp.basic.Text as CouiText
import io.github.suqi8.coui.kmp.theme.*
import io.github.suqi8.coui.kmp.effect.LocalCOUIMaterialEffectEnabled
import com.coloros.mcs.coloros.supportsCouiMaterial

/** Shared renderer; caller owns navigation, business state and actions. No separate app per style. */
internal val LocalConsoleStyle = staticCompositionLocalOf { ReleaseAppearance.Style.CLASSIC }

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal val consoleSans = FontFamily(listOf(100, 200, 300, 400, 450, 500, 550, 600, 700).map { weight ->
    Font(R.font.oppo_sans, weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
})

private fun TextStyles.withConsoleFont() = copy(
    displayL = displayL.copy(fontFamily = consoleSans),
    display = display.copy(fontFamily = consoleSans),
    displayM = displayM.copy(fontFamily = consoleSans),
    displayS = displayS.copy(fontFamily = consoleSans),
    displayXS = displayXS.copy(fontFamily = consoleSans),
    headlineL = headlineL.copy(fontFamily = consoleSans),
    headlineM = headlineM.copy(fontFamily = consoleSans),
    headlineS = headlineS.copy(fontFamily = consoleSans),
    headlineXS = headlineXS.copy(fontFamily = consoleSans),
    bodyXL = bodyXL.copy(fontFamily = consoleSans),
    bodyL = bodyL.copy(fontFamily = consoleSans),
    bodyM = bodyM.copy(fontFamily = consoleSans),
    bodyS = bodyS.copy(fontFamily = consoleSans),
    bodyXS = bodyXS.copy(fontFamily = consoleSans),
    buttonL = buttonL.copy(fontFamily = consoleSans),
    buttonM = buttonM.copy(fontFamily = consoleSans),
    buttonS = buttonS.copy(fontFamily = consoleSans),
    description = description.copy(fontFamily = consoleSans),
    caption = caption.copy(fontFamily = consoleSans),
    tag = tag.copy(fontFamily = consoleSans),
)

@Composable internal fun ConsoleTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val style = ReleaseAppearance.style(context)
    CompositionLocalProvider(LocalConsoleStyle provides style) {
        if (style == ReleaseAppearance.Style.COUI) {
            val mode=ReleaseAppearance.get(context)
            val controller=remember(mode){ThemeController(colorSchemeMode=when(mode){
                ReleaseAppearance.Mode.SYSTEM->ColorSchemeMode.System
                ReleaseAppearance.Mode.LIGHT->ColorSchemeMode.Light
                ReleaseAppearance.Mode.DARK->ColorSchemeMode.Dark
            })}
            val styles = COUITheme.textStyles
            COUITheme(controller=controller, textStyles=remember(styles) { styles.withConsoleFont() }){
                CompositionLocalProvider(LocalCOUIMaterialEffectEnabled provides
                    (supportsCouiMaterial && LocalCOUIMaterialEffectEnabled.current),content=content)
            }
        } else content()
    }
}
/** Settings rows remain clickable/focusable, but Classic draws no transient press tint.
 * Scoped to these pages: COUI, Dock and app/log/status screens keep their own indication. */
private object ClassicSettingsNoPressIndication : IndicationNodeFactory {
    override fun equals(other:Any?) = other === this
    override fun hashCode() = 0x4f5055
    override fun create(interactionSource: androidx.compose.foundation.interaction.InteractionSource):
        androidx.compose.ui.node.DelegatableNode = object : Modifier.Node() {}
}
private val LocalClassicSettings = staticCompositionLocalOf { false }
internal fun settingsConsoleView(context:Context, block:@Composable () -> Unit) = consoleView(context) {
    if(coui) block()
    else CompositionLocalProvider(LocalIndication provides ClassicSettingsNoPressIndication,
        LocalClassicSettings provides true,content=block)
}
internal fun consoleView(context: Context, block: @Composable () -> Unit) = ComposeView(context).apply {
    // Page views are removed by the navigator; dispose outgoing compositions when their animation ends.
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
    setContent { ConsoleTheme(block) }
}
internal val coui @Composable get() = LocalConsoleStyle.current == ReleaseAppearance.Style.COUI
internal val ink @Composable get() = if (coui) COUITheme.colorScheme.labelPrimary else colorResource(R.color.opush_ink)
internal val muted @Composable get() = if (coui) COUITheme.colorScheme.labelSecondary else colorResource(R.color.opush_muted)
internal val accent @Composable get() = if (coui) COUITheme.colorScheme.primary else colorResource(R.color.opush_accent)

@Composable internal fun ConsoleText(value: String, size: Int, modifier: Modifier = Modifier, color: Color = ink,
                                    weight: FontWeight = FontWeight.Normal, lines: Int = Int.MAX_VALUE) {
    if (coui) CouiText(value, modifier = modifier, color = color, fontSize = size.sp, fontWeight = weight, maxLines = lines)
    else BasicText(value, modifier, style = TextStyle(color = color, fontFamily = consoleSans,
        fontSize = size.sp, lineHeight = (size*1.3f).sp, fontWeight = weight), maxLines = lines)
}
@Composable internal fun ConsoleCard(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(18.dp),
                                     radius: Dp = 22.dp, content: @Composable ColumnScope.() -> Unit) {
    if (coui) CouiCard(modifier = modifier, insideMargin = padding, content = content)
    else {
        val shape = RoundedCornerShape(radius)
        val top=colorResource(R.color.opush_stone_top);val bottom=colorResource(R.color.opush_stone_base)
        // The original stone surface uses a 120-degree lighting direction and stops at 70%.
        Column(modifier.clip(shape).drawWithCache {
            val x=.8660254f;val y=.5f;val length=size.width*x+size.height*y
            val start=Offset((size.width-length*x)/2f,(size.height-length*y)/2f)
            val brush=Brush.linearGradient(listOf(top,bottom),start,start+Offset(length*x*.7f,length*y*.7f))
            onDrawBehind{drawRect(brush)}
        }.border(1.dp,colorResource(R.color.opush_stone_edge),shape).padding(padding), content=content)
    }
}
@Composable internal fun ConsoleDivider() {
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(if(coui) COUITheme.colorScheme.outline else colorResource(R.color.opush_rule)))
}
@Composable internal fun ConsoleIcon(res: Int, size: Dp=21.dp, tint: Color=ink, modifier:Modifier=Modifier) {
    Image(painterResource(res),null,modifier.size(size),colorFilter=ColorFilter.tint(tint))
}
/** The classic cards inset each setting row. Clip its indication to its own
 * rounded hit surface, without touching layout, content padding or COUI. */
@Composable internal fun Modifier.classicSettingsPressClip(radius:Dp=14.dp):Modifier =
    if(coui) this else clip(RoundedCornerShape(radius))
@Composable internal fun ConsoleRow(title:String, icon:Int?, text:String="", onClick:()->Unit, valueColor:Color=muted, enabled:Boolean=true, trailing:@Composable (()->Unit)?=null) {
    Row(Modifier.fillMaxWidth().alpha(if(enabled)1f else .45f).classicSettingsPressClip().clickable(interactionSource=null,indication=LocalIndication.current,enabled=enabled,role = Role.Button,onClick = onClick).heightIn(min=56.dp)
        .padding(vertical=6.dp), verticalAlignment=Alignment.CenterVertically) {
        if (icon!=null) { ConsoleIcon(icon); Spacer(Modifier.width(12.dp)) }
        ConsoleText(title,17,Modifier.weight(1f),weight=if(coui) FontWeight.Medium else FontWeight.Bold)
        // Keep a real, geometrically centered chevron rather than a differently sized
        // font glyph whose baseline shifts its optical center relative to the value.
        // Scope to Classic settings; COUI, app details and custom dropdowns are unchanged.
        if (LocalClassicSettings.current && trailing == null) {
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment=Alignment.CenterVertically) {
                if (text.isNotEmpty()) {
                    ConsoleText(text,12,Modifier.testTag("classic-setting-value:$title"),color=valueColor)
                    Spacer(Modifier.width(6.dp))
                }
                ConsoleIcon(R.drawable.ic_client_next,size=18.dp,tint=muted,
                    modifier=Modifier.testTag("classic-setting-arrow:$title"))
            }
        } else {
            if (text.isNotEmpty()) { Spacer(Modifier.width(8.dp));ConsoleText(text,12,color=valueColor) }
            if(trailing!=null) trailing() else { Spacer(Modifier.width(6.dp));ConsoleText("›",22,color=muted) }
        }
    }
}
@Composable internal fun ConsoleSwitchRow(title:String, icon:Int, value:Boolean, enabled:Boolean=true, detail:String="", badge:String="", action:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().alpha(if(enabled)1f else .45f).classicSettingsPressClip().toggleable(value, interactionSource=null,indication=LocalIndication.current,enabled=enabled, role=Role.Switch, onValueChange=action).heightIn(min=56.dp),
        verticalAlignment=Alignment.CenterVertically){
        ConsoleIcon(icon);Spacer(Modifier.width(12.dp));Column(Modifier.weight(1f).padding(vertical=9.dp)){Row(verticalAlignment=Alignment.CenterVertically){ConsoleText(title,17,weight=FontWeight.Bold);if(badge.isNotEmpty()){Spacer(Modifier.width(7.dp));ConsoleText(badge,11,color=muted)}}; if(detail.isNotEmpty()){Spacer(Modifier.height(4.dp));ConsoleText(detail,13,color=muted)}};Spacer(Modifier.width(6.dp))
        if(coui) CouiSwitch(checked=value,onCheckedChange=null)
        else {
            val shift by animateDpAsState(if(value) 24.dp else 4.dp, tween(if(ReleaseUi.motionEnabled(LocalContext.current))250 else 0),label="switch")
            val shape=RoundedCornerShape(24.dp)
            Box(Modifier.size(52.dp,32.dp).background(if(value)ink else colorResource(R.color.opush_stone_sunk),shape)
                .border(1.dp,colorResource(R.color.opush_stone_edge),shape),contentAlignment=Alignment.CenterStart){
                Spacer(Modifier.offset(x=shift).testTag("console-switch-thumb:$title").size(24.dp).background(colorResource(R.color.opush_surface),shape))
            }
        }
    }
}
@Composable internal fun ChoiceTile(label:String, selected:Boolean, modifier:Modifier=Modifier, res:Int?=null, action:()->Unit){
    val shape=RoundedCornerShape(if(coui)18.dp else 14.dp)
    val fill=if(coui) {if(selected) COUITheme.colorScheme.secondary else COUITheme.colorScheme.secondaryVariant}
        else colorResource(if(selected) R.color.opush_raised else R.color.opush_stone_sunk)
    Column(modifier.clip(shape).background(fill).then(if(selected)Modifier.border(1.dp,accent,shape)else Modifier)
        .selectable(selected,role=Role.RadioButton,onClick=action).heightIn(min=48.dp).padding(horizontal=5.dp,vertical=9.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
        if(res!=null){Image(painterResource(res),null,Modifier.widthIn(max=100.dp).fillMaxWidth().height(58.dp));Spacer(Modifier.height(8.dp))}
        ConsoleText(label,14,color=if(selected) ink else muted,weight=FontWeight.Medium)
    }
}
