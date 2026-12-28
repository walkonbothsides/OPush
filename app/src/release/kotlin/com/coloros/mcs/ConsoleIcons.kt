package com.coloros.mcs

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.res.stringResource
import com.coloros.mcs.coloros.*
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.preference.*
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import android.app.Activity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

internal class ConsoleIcons(private val activity:Activity,private val preview:ReleaseIconPreview,
                           private val openLibrary:Runnable) {
    private var mode by mutableStateOf(NotificationIconCatalog.mode(activity))
    private var color by mutableStateOf(NotificationIconCatalog.colorizeEnabled(activity))
    private var status by mutableStateOf("")
    private var thumb by mutableStateOf(preview.projection())
    fun refresh(value:String){status=value;sync()}
    fun sync(){mode=NotificationIconCatalog.mode(activity);color=NotificationIconCatalog.colorizeEnabled(activity);thumb=preview.projection()}
    @Composable private fun IconSnapshot(snap:ReleaseIconPreview.PreviewProjection=thumb,compact:Boolean=false){
                val backdrop = if (coui) COUITheme.colorScheme.backgroundWithCard else colorResource(R.color.opush_stone_sunk)
                val surface = if (coui) COUITheme.colorScheme.surfaceContainerHighest else colorResource(R.color.opush_surface)
                val iconBackground = if (coui) COUITheme.colorScheme.secondaryVariant else colorResource(R.color.opush_raised)
                Box(Modifier.fillMaxWidth().then(if(compact)Modifier else Modifier
                    .clip(RoundedCornerShape(18.dp)).background(backdrop).padding(horizontal=12.dp,vertical=20.dp))){
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(if(compact)20.dp else 24.dp)).background(surface)
                        .padding(start=14.dp,top=if(compact)12.dp else 14.dp,end=20.dp,bottom=if(compact)12.dp else 14.dp),verticalAlignment=Alignment.Top){
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(iconBackground)
                            .padding(7.dp),contentAlignment=Alignment.Center){
                            val b=snap.bitmap()
                            if(snap.sample()){
                                if(b!=null) Image(remember(b){b.asImageBitmap()},snap.description(),Modifier.fillMaxSize(),
                                    colorFilter=if(snap.tint()==null)null else ColorFilter.tint(Color(snap.tint())))
                            } else if(mode==NotificationIconCatalog.Mode.APPLICATION)AppIcon(activity.packageName,26.dp)
                            else ConsoleIcon(if(mode==NotificationIconCatalog.Mode.ORIGINAL)R.drawable.ic_push_notification else R.drawable.ic_settings_bell,
                                26.dp,if(mode==NotificationIconCatalog.Mode.ANIP&&color)colorResource(R.color.opush_warning)else ink)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)){
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                ConsoleText(snap.name(),11,Modifier.weight(1f),weight=FontWeight.Medium,lines=1)
                                Spacer(Modifier.width(8.dp));ConsoleText("刚刚",10,color=muted)
                            }
                            Spacer(Modifier.height(7.dp));ConsoleText("推送通知预览",14,weight=FontWeight.Medium)
                        }
                    }
                }
    }
    @Composable fun ColorOsPage(back:()->Unit){
        var showPreview by remember { mutableStateOf(false) }
        if(showPreview) IconPreviewSheet(activity,preview,{showPreview=false}) { IconSnapshot(it,compact=true) }
        CouiPageScaffold(title=stringResource(R.string.c17_icons),onBack=back,wide=isWideWindow()){scope->
            LazyColumn(modifier=Modifier.couiPageScroll(scope),contentPadding=scope.contentPadding,flingBehavior=rememberCOUIFlingBehavior()){
                item(key="preview"){PreferenceCategory(title=stringResource(R.string.c17_icon_preview))
                    Group{item{BasicComponent(bottomAction={IconSnapshot()})}
                        item{ArrowPreference(title=stringResource(R.string.c17_other_preview),onClick={showPreview=true})}}}
                item(key="style"){PreferenceCategory(title=stringResource(R.string.c17_icon_style))
                    Group{NotificationIconCatalog.Mode.values().forEach{opt->item(key=opt.name){RadioButtonPreference(title=opt.label,
                        selected=mode==opt,onClick={NotificationIconCatalog.setMode(activity,opt);sync()})}}
                        if(mode==NotificationIconCatalog.Mode.ANIP)item{SwitchPreference(title=stringResource(R.string.c17_icon_tint),
                            checked=color,onCheckedChange={NotificationIconCatalog.setColorizeEnabled(activity,it);sync()})}}}
                item(key="library"){Group{item{ArrowPreference(title=stringResource(R.string.c17_icon_library),summary=status.ifBlank{null},onClick={openLibrary.run()})}}}
            }
        }
    }
    val view=settingsConsoleView(activity){
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            ConsoleCard(Modifier.fillMaxWidth()){
                ConsoleText("通知预览",17,weight=FontWeight.Bold);Spacer(Modifier.height(12.dp))
                IconSnapshot()
                Spacer(Modifier.height(16.dp));ConsoleText("图标样式",13,color=muted,weight=FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                ClassicIconModeSelector(mode){NotificationIconCatalog.setMode(activity,it);sync()}
                if(mode==NotificationIconCatalog.Mode.ANIP){
                    Spacer(Modifier.height(8.dp));ConsoleSwitchRow("图标着色",R.drawable.ic_settings_palette,color){
                        NotificationIconCatalog.setColorizeEnabled(activity,it);sync()};ConsoleDivider()
                }
                ConsoleRow("预览其他应用",null,onClick={preview.show()})
            }
            ConsoleCard(Modifier.fillMaxWidth(),PaddingValues(horizontal=18.dp,vertical=3.dp)){
                ConsoleRow("图标库",null,status,{openLibrary.run()})
            }
        }
    }
}


/** One moving pill is the source of selection geometry, and persists through refresh. */
@Composable private fun ClassicIconModeSelector(mode:NotificationIconCatalog.Mode,action:(NotificationIconCatalog.Mode)->Unit){
    val modes=NotificationIconCatalog.Mode.values()
    val duration=if(ReleaseUi.motionEnabled(LocalContext.current))ReleaseUi.SEGMENT_DURATION_MS.toInt() else 0
    val selection by animateFloatAsState(modes.indexOf(mode).toFloat(),tween(duration),label="icon mode pill")
    val shape=RoundedCornerShape(14.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().clip(shape).background(colorResource(R.color.opush_stone_sunk))
        .padding(3.dp).testTag("classic-icon-modes")) {
        val tile=maxWidth/modes.size
        Box(Modifier.matchParentSize()) {
            Box(Modifier.offset(x=tile*selection).width(tile).fillMaxHeight()
                .clip(shape).background(colorResource(R.color.opush_raised))
                .border(1.dp,accent,shape).testTag("classic-icon-pill"))
        }
        Row(Modifier.fillMaxWidth().selectableGroup(),verticalAlignment=Alignment.CenterVertically) {
            modes.forEach{opt->
                Box(Modifier.weight(1f).heightIn(min=48.dp).clip(shape).selectable(opt==mode,role=Role.RadioButton){action(opt)}
                    .padding(horizontal=5.dp,vertical=9.dp),contentAlignment=Alignment.Center){
                    ConsoleText(opt.label,14,color=lerp(muted,ink,(1f-kotlin.math.abs(selection-modes.indexOf(opt))).coerceIn(0f,1f)),weight=FontWeight.Medium)
                }
            }
        }
    }
}
