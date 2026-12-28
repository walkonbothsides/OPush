package com.coloros.mcs

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import com.coloros.mcs.coloros.*

internal class StatusActions(val restart:Runnable,val resetQueue:Runnable,val apps:Runnable,val region:Runnable,val configure:Runnable)

internal enum class ConnectionTone { Disabled, Error, Online, Waiting }

@Composable internal fun connectionInk(tone:ConnectionTone):State<Color>{
    val tint=when(tone){
        ConnectionTone.Disabled -> COUITheme.colorScheme.labelSecondary
        ConnectionTone.Error -> colorResource(R.color.opush_negative)
        ConnectionTone.Online -> colorResource(R.color.opush_positive)
        ConnectionTone.Waiting -> colorResource(R.color.opush_warning)
    }
    val motion=ReleaseUi.motionEnabled(LocalContext.current)
    return animateColorAsState(tint, if (motion) tween(350) else snap(), label = "statusTint")
}

/** This is a dashboard, not a list of preferences. Its single state projection and actions are the
 * same as Classic; only the components, type scale, native press response and surfaces differ. */
@Composable internal fun ColorOsStatusBody(v:StatusUi,actions:StatusActions,statusInk:Color,bottom:@Composable ()->Unit){
    val color=COUITheme.colorScheme
    val context=LocalContext.current
    val motion = ReleaseUi.motionEnabled(context)
    val connecting = v.enabled && v.enrolled && !v.online && !v.blocked &&
        v.sessionPhase in setOf("PREPARING", "CONNECTING", "CONNECTED")
    val header=stringResource(R.string.c17_console_brand)
    CouiPageScaffold(title=header,initialColor=statusInk,bottomBar=bottom,topBarBottomContent={
        val pulse = if (connecting && motion) {
            rememberInfiniteTransition(label = "connecting").animateFloat(
                initialValue = 1f, targetValue = .4f,
                animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
                label = "statusDot"
            )
        } else null
        RootBarSummary(context.packageName+" · "+BuildConfig.VERSION_NAME,statusInk,pulse)
    }){scope->
        Box(Modifier.fillMaxSize()){
            LazyColumn(modifier=Modifier.couiPageScroll(scope),contentPadding=scope.contentPadding,flingBehavior=rememberCOUIFlingBehavior()){
                item(key="overview"){Card(Modifier.fillMaxWidth().padding(horizontal=16.dp),cornerRadius=28.dp,insideMargin=PaddingValues(0.dp)){
                    Column(Modifier.fillMaxWidth().drawWithCache {
                        val wash = Brush.radialGradient(
                            colors = listOf(statusInk.copy(alpha = .16f), statusInk.copy(alpha = 0f)),
                            center = Offset(size.width, 0f),
                            radius = minOf(size.width * .6f, 240.dp.toPx())
                        )
                        onDrawBehind { drawRect(wash) }
                    }.padding(20.dp)) {
                    Text(v.headline,Modifier.semantics{heading()},color=color.labelPrimary,fontSize=if(v.headline.length>5)32.sp else 36.sp,
                        fontWeight=FontWeight.Bold,letterSpacing=(-1).sp,lineHeight=44.sp)
                    if(v.description.isNotBlank()){Spacer(Modifier.height(5.dp));Text(v.description,style=COUITheme.textStyles.bodyS,color=color.labelSecondary)}
                    if(!v.enrolled||v.blocked){Spacer(Modifier.height(6.dp));Text(stringResource(if(!v.enrolled)R.string.c17_not_registered else R.string.c17_queue_warning),
                        style=COUITheme.textStyles.bodyS,color=colorResource(R.color.opush_warning))}
                    Spacer(Modifier.height(16.dp))
                    if(v.blocked){Button(onClick=actions.resetQueue::run,enabled=v.enabled,modifier=Modifier.fillMaxWidth().pressFeedback(v.enabled)){
                        Text(stringResource(R.string.c17_queue_reset),style=COUITheme.textStyles.bodyM)};Spacer(Modifier.height(6.dp))}
                    Button(onClick=actions.restart::run,enabled=v.enabled,modifier=Modifier.fillMaxWidth().pressFeedback(v.enabled),minHeight=46.dp){
                        Text(stringResource(R.string.c17_restart),style=COUITheme.textStyles.bodyM,fontWeight=FontWeight.Medium)}
                    }
                }}
                item(key="metrics"){Column(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,top=10.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        MetricTile(stringResource(R.string.c17_reg_ratio),"${v.registered}/${v.integrated}",Modifier.weight(1f),
                            stringResource(R.string.c17_reg_units),actions.apps::run)
                        MetricTile(stringResource(R.string.c17_recent_metric),v.recent.toString(),Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        MetricTile(stringResource(R.string.c17_region),v.region,Modifier.weight(1f),click=actions.region::run)
                        MetricTile(stringResource(R.string.c17_duration_metric),v.duration,Modifier.weight(1f),duration=true)
                    }
                }}
                if(v.needsSetup)item(key="enroll"){
                    Card(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,top=12.dp),cornerRadius=22.dp,insideMargin=PaddingValues(17.dp)){
                        Text(stringResource(R.string.c17_complete_enroll),style=COUITheme.textStyles.bodyXL,fontWeight=FontWeight.SemiBold)
                        Spacer(Modifier.height(5.dp));Text(v.setup,style=COUITheme.textStyles.bodyS,color=color.labelSecondary)
                        Spacer(Modifier.height(12.dp));Button(onClick=actions.configure::run,enabled=v.canConfigure,
                            modifier=Modifier.fillMaxWidth().pressFeedback(v.canConfigure)){Text(stringResource(R.string.c17_setup_action),style=COUITheme.textStyles.bodyM)}
                    }
                }
                item{Spacer(Modifier.height(18.dp))}
            }
            FloatingNavigationBarScrim(Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun MetricTile(
    title: String,
    value: String,
    modifier: Modifier,
    unit: String = "",
    click: (() -> Unit)? = null,
    duration: Boolean = false
) {
    val secondary = COUITheme.colorScheme.labelSecondary
    val content: @Composable ColumnScope.() -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = COUITheme.textStyles.bodyS, color = secondary)
            if (click != null) {
                Icon(
                    painterResource(R.drawable.ic_arrow_back), null,
                    Modifier.size(14.dp).graphicsLayer { rotationZ = 180f }, tint = secondary
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        MetricValue(value) { number ->
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val showUnit = unit.isNotEmpty() && number.length <= 5 &&
                maxWidth >= 126.dp * LocalDensity.current.fontScale
            val label = buildAnnotatedString {
                append(number)
                if (unit.isNotEmpty()) {
                    val slash = number.indexOf('/')
                    if (slash >= 0) {
                        addStyle(SpanStyle(color = secondary, fontSize = .76.em, fontWeight = FontWeight.Medium), slash, length)
                    }
                    if (showUnit) {
                        withStyle(SpanStyle(color = secondary, fontSize = .48.em, fontWeight = FontWeight.Normal)) {
                            append(" $unit")
                        }
                    }
                } else if (duration && value.any { it.isDigit() }) {
                    val unitStyle = SpanStyle(color = secondary, fontSize = .55.em, fontWeight = FontWeight.Normal)
                    value.forEachIndexed { index, character ->
                        if (!character.isDigit()) addStyle(unitStyle, index, index + 1)
                    }
                }
            }
            BasicText(
                text = label,
                style = COUITheme.textStyles.bodyXL.copy(
                    color = COUITheme.colorScheme.labelPrimary,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 34.sp,
                    letterSpacing = 0.sp,
                    fontFeatureSettings = "tnum"
                ),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 28.sp, stepSize = 1.sp)
            )
        }
    }
    }
    val tile = modifier.heightIn(min = 96.dp).pressFeedback(click != null)
    val padding = PaddingValues(horizontal = 16.dp, vertical = 15.dp)
    if (click != null) {
        Card(modifier = tile, cornerRadius = 22.dp, insideMargin = padding, onClick = click, content = content)
    } else {
        Card(modifier = tile, cornerRadius = 22.dp, insideMargin = padding, content = content)
    }
}
