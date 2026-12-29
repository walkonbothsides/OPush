package com.coloros.mcs

import androidx.compose.foundation.lazy.LazyColumn
import com.coloros.mcs.coloros.couiPageScroll
import io.github.suqi8.coui.kmp.basic.BasicComponent
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.preference.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import rikka.shizuku.Shizuku

/**
 * Small typed forms share one renderer for both styles. Values and intent handlers come from
 * the existing controller; keyboard focus, scroll position and semantics survive refresh ticks.
 */
internal class ConsoleForm(private val context:Context) {
    data class Cell(val kind:String,val name:String,val detail:String,val enabled:Boolean,val action:Runnable?)
    data class Block(val heading:String,val cells:List<Cell>)
    data class Model(val brand:Boolean,val blocks:List<Block>)
    private var model by mutableStateOf(Model(false,emptyList()))
    fun show(brand:Boolean,groups:List<Block>){model=Model(brand,groups)}
    @Composable fun ColorOsPage(title:String,back:()->Unit){
        var proxySaved by remember { mutableStateOf<Runnable?>(null) }
        proxySaved?.let { saved -> IconProxyDialog(context, saved) { proxySaved=null } }
        val stackDetails = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f
        com.coloros.mcs.coloros.CouiPageScaffold(title=title,onBack=back,wide=com.coloros.mcs.coloros.isWideWindow()){scope->
            LazyColumn(modifier=Modifier.couiPageScroll(scope),contentPadding=scope.contentPadding,
                flingBehavior=rememberCOUIFlingBehavior()){
                if(model.brand){
                    item(key="about-brand"){
                        Column(Modifier.fillMaxWidth().padding(top=20.dp,bottom=26.dp),
                            horizontalAlignment=Alignment.CenterHorizontally){
                            AppIcon(context.packageName,80.dp)
                            Spacer(Modifier.height(12.dp))
                            Text(context.getString(R.string.opush_name),style=COUITheme.textStyles.headlineS,
                                color=COUITheme.colorScheme.labelPrimary,fontWeight=FontWeight.Medium,
                                modifier=Modifier.semantics{heading()})
                        }
                    }
                    model.blocks.forEachIndexed{index,g->item(key="about-group-$index"){
                        Column(Modifier.testTag("coui-about-group-$index")){
                            if(g.heading.isNotEmpty())PreferenceCategory(title=g.heading)
                            Group{ g.cells.forEachIndexed{n,c->item(key=n){
                                if(c.kind=="external" && index==0)AboutProject(c)
                                else if(c.kind=="external")AboutExternal(c) else AboutField(c,stackDetails)
                            }} }
                        }
                    }}
                } else model.blocks.forEachIndexed{index,g->item(key=index){
                    if(g.heading.isNotEmpty())PreferenceCategory(title=g.heading)
                    Group{ g.cells.forEachIndexed{n,cell->item(key=n){
                        val c = if (cell.kind == "shizuku") shizukuPermission() else cell
                        when(c.kind){
                            "iconUpdate" -> IconUpdate(c, stackDetails)
                            "iconProxy"->if (stackDetails) ArrowPreference(title=c.name,summary=c.detail,onClick={proxySaved=c.action})
                            else ArrowPreference(title=c.name,endActions={
                                Text(c.detail,style=COUITheme.textStyles.bodyS,color=COUITheme.colorScheme.labelSecondary)
                            },onClick={proxySaved=c.action})
                            "action"->CardButtonPreference(title=c.name,onClick={c.action?.run()},enabled=c.enabled)
                            "external"->ArrowPreference(title=c.name,summary=c.detail.ifEmpty{null},onClick={c.action?.run()},enabled=c.enabled)
                            "link"->ArrowPreference(title=c.name,endActions={if(c.detail.isNotBlank())Text(c.detail,
                                style=COUITheme.textStyles.bodyS,color=COUITheme.colorScheme.labelSecondary)},
                                onClick={c.action?.run()},enabled=c.enabled)
                            "note"->BasicComponent(summary=c.detail)
                            else->if(stackDetails) BasicComponent(title=c.name,summary=c.detail.ifEmpty{null})
                            else BasicComponent(title=c.name,endActions={Text(c.detail,style=COUITheme.textStyles.bodyS,
                                color=COUITheme.colorScheme.labelSecondary)})
                        }
                    }} }
                }}
            }
        }
    }
    @Composable private fun IconUpdate(cell: Cell, stackDetails: Boolean) {
        val status: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ConsoleText(cell.name, 17, weight = FontWeight.Medium)
                if (cell.detail.isNotEmpty()) ConsoleText(cell.detail, 13, color = muted)
            }
        }
        val update: @Composable () -> Unit = {
            Button(onClick = { cell.action?.run() }, enabled = cell.enabled, minHeight = 40.dp,
                insideMargin = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(color = accent.copy(alpha = .14f), contentColor = accent)) {
                Text("更新图标库", fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFamily = consoleSans)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp)) {
            if (stackDetails || maxWidth < 260.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    status()
                    update()
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) { status() }
                    update()
                }
            }
        }
    }

    @Composable private fun AboutField(cell:Cell,stackDetails:Boolean){
        if(stackDetails || androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp<=340)
            BasicComponent(title=cell.name,summary=cell.detail.ifEmpty{null})
        else BasicComponent(title=cell.name,endActions={
            Text(cell.detail,style=COUITheme.textStyles.bodyS,color=COUITheme.colorScheme.labelSecondary)
        })
    }

    /** Use exactly the same native title and horizontal metrics as the version rows. */
    @Composable private fun AboutProject(cell:Cell){
        BasicComponent(title=cell.name,summary=cell.detail.ifEmpty{null},enabled=cell.enabled,
            onClick={cell.action?.run()},endActions={
                ConsoleIcon(R.drawable.ic_arrow_back,18.dp,COUITheme.colorScheme.labelSecondary,Modifier.rotate(135f))
            })
    }
    /** COUI About rows can wrap long credit names, keep the native group surface and
     * indicate external links without suggesting another in-app settings page. */
    @Composable private fun AboutExternal(cell:Cell){
        Row(Modifier.fillMaxWidth().clickable(enabled=cell.enabled,role=Role.Button){cell.action?.run()}
            .heightIn(min=56.dp).padding(horizontal=16.dp,vertical=12.dp),
            verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                Text(cell.name,style=COUITheme.textStyles.bodyL,color=COUITheme.colorScheme.labelPrimary,
                    maxLines=Int.MAX_VALUE)
                if(cell.detail.isNotEmpty()){
                    Spacer(Modifier.height(4.dp))
                    Text(cell.detail,style=COUITheme.textStyles.bodyS,color=COUITheme.colorScheme.labelSecondary,
                        maxLines=Int.MAX_VALUE)
                }
            }
            Spacer(Modifier.width(12.dp))
            ConsoleIcon(R.drawable.ic_arrow_back,18.dp,COUITheme.colorScheme.labelSecondary,
                Modifier.rotate(135f))
        }
    }

    val view=settingsConsoleView(context){
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)){
            if(model.brand)Column(Modifier.fillMaxWidth().padding(vertical=24.dp),horizontalAlignment=Alignment.CenterHorizontally){
                AppIcon(context.packageName,72.dp);Spacer(Modifier.height(12.dp));ConsoleText(context.getString(R.string.opush_name),24,weight=FontWeight.Medium)
            }
            model.blocks.forEach{g->Column{
                if(g.heading.isNotEmpty()){
                    Box(Modifier.padding(start=18.dp,end=18.dp)){
                        ConsoleText(g.heading,14,Modifier.semantics{heading()},color=muted,weight=FontWeight.Medium)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                ConsoleCard(Modifier.fillMaxWidth(),PaddingValues(horizontal=18.dp,vertical=6.dp)){
                    g.cells.forEachIndexed{i,cell->
                        val c = if (cell.kind == "shizuku") shizukuPermission() else cell
                        if(i>0 && c.kind !in setOf("note","action") && g.cells[i-1].kind!="section") ConsoleDivider()
                        when(c.kind){
                            "section" -> { Spacer(Modifier.height(14.dp));ConsoleText(c.name,13,Modifier.semantics{heading()},color=muted,weight=FontWeight.Medium);Spacer(Modifier.height(12.dp)) }
                            "note" -> { Spacer(Modifier.height(8.dp));ConsoleText(c.detail,13,color=muted); Spacer(Modifier.height(8.dp)) }
                            "action" -> { Spacer(Modifier.height(6.dp));ConsoleAction(c.name,c.enabled){c.action?.run()};Spacer(Modifier.height(6.dp)) }
                            "link", "external" -> {
                                Row(Modifier.fillMaxWidth().classicSettingsPressClip().clickable(enabled=c.enabled,role=Role.Button){c.action?.run()}
                                    .heightIn(min=56.dp).padding(vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
                                    Column(Modifier.weight(1f)){ConsoleText(c.name,17,weight=FontWeight.Bold)
                                        if(c.kind=="external" && c.detail.isNotEmpty()){Spacer(Modifier.height(5.dp));ConsoleText(c.detail,13,color=muted)} }
                                    if(c.kind=="link" && c.detail.isNotEmpty()){Spacer(Modifier.width(12.dp));ConsoleText(c.detail,15,color=muted)}
                                    Spacer(Modifier.width(6.dp));ConsoleText(if(c.kind=="external")"↗" else "›",18,color=muted)
                                }
                            }
                            else -> Row(Modifier.fillMaxWidth().heightIn(min=48.dp).padding(vertical=8.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                                ConsoleText(c.name,17,Modifier.weight(1f),weight=FontWeight.Bold);Spacer(Modifier.width(12.dp))
                                ConsoleText(c.detail,15,color=muted)
                            }
                        }
                    }
                }
            }}
        }
    }
    @Composable private fun shizukuPermission(): Cell {
        var granted by remember { mutableStateOf(NotificationThaw.authorized()) }
        val requestCode = 4101
        DisposableEffect(context) {
            val result = Shizuku.OnRequestPermissionResultListener { code, _ ->
                if (code == requestCode) granted = NotificationThaw.authorized()
            }
            val received = Shizuku.OnBinderReceivedListener { granted = NotificationThaw.authorized() }
            val died = Shizuku.OnBinderDeadListener { granted = false }
            Shizuku.addRequestPermissionResultListener(result)
            Shizuku.addBinderReceivedListenerSticky(received)
            Shizuku.addBinderDeadListener(died)
            onDispose {
                Shizuku.removeRequestPermissionResultListener(result)
                Shizuku.removeBinderReceivedListener(received)
                Shizuku.removeBinderDeadListener(died)
            }
        }
        val request: () -> Unit = {
            val sent = runCatching {
                if (!Shizuku.pingBinder() || Shizuku.shouldShowRequestPermissionRationale()) false
                else {
                    Shizuku.requestPermission(requestCode)
                    true
                }
            }.getOrDefault(false)
            if (!sent) android.widget.Toast.makeText(context, R.string.thaw_unavailable, android.widget.Toast.LENGTH_LONG).show()
        }
        val title = context.getString(R.string.thaw_permission)
        return if (granted) field(title, context.getString(R.string.thaw_granted))
        else link(title, context.getString(R.string.thaw_grant), true, request)
    }

    companion object{
        @JvmStatic fun shizuku() = Cell("shizuku", "", "", true, null)
        @JvmStatic fun iconUpdate(title: String, state: ReleaseDashboardState, refresh: Runnable): Cell {
            val today = LocalDate.now()
            fun timestamp(millis: Long): String {
                if (millis <= 0) return "从未"
                val time = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
                val pattern = when {
                    time.toLocalDate() == today -> "'今天' HH:mm"
                    time.year == today.year -> "M月d日 HH:mm"
                    else -> "yyyy/M/d HH:mm"
                }
                return time.format(DateTimeFormatter.ofPattern(pattern, java.util.Locale.CHINA))
            }
            val detail = when {
                state.iconStatus == "update_failed" || state.iconStatus == "interrupted" ->
                    "上次尝试  ${timestamp(state.iconLastAttempt)}\n上次成功  ${timestamp(state.iconLastSuccess)}"
                state.iconLastSuccess > 0 -> "上次更新  ${timestamp(state.iconLastSuccess)}"
                else -> ""
            }
            return Cell("iconUpdate", title, detail, state.iconStatus != "updating", refresh)
        }
        @JvmStatic fun link(name:String,value:String,enabled:Boolean,action:Runnable)=Cell("link",name,value,enabled,action)
        @JvmStatic fun iconProxy(value:String,saved:Runnable)=Cell("iconProxy","下载线路",value,true,saved)
        @JvmStatic fun external(name:String,desc:String?,action:Runnable)=Cell("external",name,desc.orEmpty(),true,action)
        @JvmStatic fun field(name:String,value:String)=Cell("field",name,value,true,null)
        @JvmStatic fun section(name:String)=Cell("section",name,"",true,null)
        @JvmStatic fun note(value:String)=Cell("note","",value,true,null)
        @JvmStatic fun button(name:String,enabled:Boolean,action:Runnable)=Cell("action",name,"",enabled,action)
        @JvmStatic fun block(heading:String,vararg cells:Cell)=Block(heading,cells.toList())
    }
}
