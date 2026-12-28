package com.coloros.mcs

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.LinearProgressIndicator
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.overlay.OverlayDialog
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Presentation only: use the process-scoped coordinator's immutable state and existing
 * controller actions. The native COUI dialog follows compact / wide window behavior. */
internal class ConsoleUpdatePopup(
    private val primary:Runnable, private val negative:Runnable, private val dismiss:Runnable
) {
    private var snapshot by mutableStateOf<ReleaseUpdateCoordinator.Snapshot?>(null)
    private var opened by mutableStateOf(false)

    fun show(value:ReleaseUpdateCoordinator.Snapshot) {
        if(value.update()==null) return
        snapshot=value
        opened=true
    }

    fun hide(){ opened=false }

    @Composable fun Render(){
        val state=snapshot ?: return
        val candidate=state.update() ?: return
        val phase=state.phase()
        val downloading=phase==ReleaseUpdateCoordinator.Phase.DOWNLOADING
        val cancelling=phase==ReleaseUpdateCoordinator.Phase.CANCELLING
        val downloaded=phase==ReleaseUpdateCoordinator.Phase.DOWNLOADED
        val error=phase==ReleaseUpdateCoordinator.Phase.ERROR
        val busy=downloading || cancelling
        val title=when{
            downloaded->"下载完成"
            error->"下载失败"
            busy->"下载更新"
            else->"发现新版本"
        }
        val primaryText=when{
            downloaded->"完成"
            cancelling->"正在取消"
            downloading->"正在下载"
            error->"重试下载"
            else->"下载更新"
        }
        val negativeText=when{
            downloaded->"重新检查"
            busy->"取消下载"
            else->"跳过此版本"
        }
        val notice=when(phase){
            ReleaseUpdateCoordinator.Phase.DOWNLOADING->if(state.received()>=state.total())"正在校验安装包并保存…" else ""
            ReleaseUpdateCoordinator.Phase.CANCELLING->"正在取消，请稍候…"
            ReleaseUpdateCoordinator.Phase.DOWNLOADED->"校验通过，已保存到 下载/OPush/"+state.filename()
            ReleaseUpdateCoordinator.Phase.CANCELLED->"已取消，可以重新下载。"
            ReleaseUpdateCoordinator.Phase.ERROR->state.message()
            else->""
        }
        val body=remember(candidate.notes()){ReleaseUpdateDialog.formatNotes(candidate.notes()).lineSequence()
            .map{it.trim()}.filter{it.isNotEmpty()}.toList()}
        val percent=ReleaseUpdateDialog.percent(state)
        OverlayDialog(show=opened,maxWidth=440.dp,onDismissRequest={dismiss.run()},
            customContent={
                Column(Modifier.fillMaxWidth().testTag("coui-update-content")
                    .padding(start=24.dp,end=24.dp,top=20.dp,bottom=8.dp),
                    verticalArrangement=Arrangement.spacedBy(16.dp)){
                    // One integrated heading. Version is shown only once and never in a
                    // duplicated badge/old-to-new string, so the eye goes to the update first.
                    Row(Modifier.fillMaxWidth().testTag("coui-update-header"),
                        verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(14.dp)){
                        AppIcon(LocalContext.current.packageName,52.dp)
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)){
                            Text(title,style=COUITheme.textStyles.headlineS,
                                fontWeight=FontWeight.SemiBold,
                                modifier=Modifier.semantics{heading()})
                            Text("v"+candidate.version()+" · "+ReleaseUpdateDialog.size(candidate.size()),
                                style=COUITheme.textStyles.bodyS,color=COUITheme.colorScheme.labelSecondary)
                        }
                    }

                    if(busy){
                        Column(Modifier.fillMaxWidth().testTag("coui-update-progress"),
                            verticalArrangement=Arrangement.spacedBy(8.dp)){
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.SpaceBetween){
                                Text(ReleaseUpdateDialog.size(state.received())+" / "+ReleaseUpdateDialog.size(state.total()),
                                    modifier=Modifier.weight(1f),style=COUITheme.textStyles.bodyS,
                                    color=COUITheme.colorScheme.labelSecondary)
                                Text(percent.toString()+"%",style=COUITheme.textStyles.bodyM,
                                    color=COUITheme.colorScheme.primary,fontWeight=FontWeight.Medium)
                            }
                            LinearProgressIndicator(progress=percent/100f,height=4.dp,
                                modifier=Modifier.fillMaxWidth().semantics{contentDescription="下载进度 "+percent+"%"})
                        }
                    }
                    if(notice.isNotEmpty()) Text(notice,style=COUITheme.textStyles.bodyS,
                        color=if(error)colorResource(R.color.opush_negative) else
                            if(downloaded)colorResource(R.color.opush_positive) else COUITheme.colorScheme.labelSecondary,
                        modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
                    Box(Modifier.fillMaxWidth().height(1.dp)
                        .background(COUITheme.colorScheme.labelSecondary.copy(alpha=.14f)))
                    Column(Modifier.fillMaxWidth().heightIn(max=240.dp)
                        .verticalScroll(rememberScrollState()).testTag("coui-update-notes"),
                        verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Text("更新日志",style=COUITheme.textStyles.bodyM,
                            fontWeight=FontWeight.Medium,modifier=Modifier.semantics{heading()})
                        body.forEach{ line->
                            if(line.startsWith("\u2022 ")){
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                    Box(Modifier.padding(top=9.dp).size(5.dp)
                                        .background(COUITheme.colorScheme.primary,CircleShape))
                                    Text(line.substring(2),Modifier.weight(1f),style=COUITheme.textStyles.bodyM,
                                        color=COUITheme.colorScheme.labelPrimary,lineHeight=23.sp)
                                }
                            }else Text(line,style=COUITheme.textStyles.bodyM,
                                color=COUITheme.colorScheme.labelPrimary,lineHeight=23.sp)
                        }
                    }
                }
            }){
            // Exactly one visually dominant native action. Two secondary actions share
            // a native adaptive button row; its own measured layout can stack for large text.
            Column(Modifier.fillMaxWidth().testTag("coui-update-actions")){
                Button(onClick={primary.run()},enabled=!busy,minHeight=48.dp,
                    modifier=Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=4.dp)
                        .testTag("coui-update-primary"),
                    colors=ButtonDefaults.buttonColorsPrimary()){
                    Text(primaryText,style=COUITheme.textStyles.buttonL,fontWeight=FontWeight.Medium)
                }
                DialogButtonBar(modifier=Modifier.fillMaxWidth().padding(horizontal=8.dp).testTag("coui-update-secondary"),
                    negative=DialogButtonBarAction(text=negativeText,enabled=!cancelling,onClick={negative.run()}),
                    positive=DialogButtonBarAction(text=if(busy)"关闭窗口" else "稍后再说",
                        onClick={dismiss.run()}))
            }
        }
    }
}
