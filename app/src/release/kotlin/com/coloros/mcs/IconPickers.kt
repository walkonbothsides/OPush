package com.coloros.mcs

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.basic.Text
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.basic.InputField
import io.github.suqi8.coui.kmp.basic.SegmentButton
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.overlay.OverlayBottomSheet
import io.github.suqi8.coui.kmp.overlay.OverlayDialog
import io.github.suqi8.coui.kmp.overlay.OverlayInputDialog
import io.github.suqi8.coui.kmp.preference.RadioButtonLocation
import io.github.suqi8.coui.kmp.preference.RadioButtonPreference
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun IconPreviewSheet(
    context: Context,
    preview: ReleaseIconPreview,
    dismissed: () -> Unit,
    snapshot: @Composable (ReleaseIconPreview.PreviewProjection) -> Unit
) {
    var open by remember { mutableStateOf(true) }
    var apps by remember { mutableStateOf<List<ZygiskTargetManager.TargetApp>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ZygiskTargetManager.TargetApp?>(null) }
    var loaded by remember { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(NotificationIconCatalog.mode(context)) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val installed = withContext(Dispatchers.IO) {
            try { ZygiskTargetManager.installedApps(context.applicationContext) }
            catch (_: RuntimeException) { null }
        }
        failed = installed == null
        apps = installed.orEmpty()
        selected = installed?.firstOrNull { it.packageName() == preview.samplePackage() }
            ?: installed?.firstOrNull()
    }
    selected?.takeIf { open }?.let { app ->
        DisposableEffect(app) {
            val request = preview.previewApp(app) { loaded = app.packageName() }
            onDispose { preview.cancelPreview(request) }
        }
    }
    val matches = remember(apps, query) {
        val needle = query.trim()
        apps.orEmpty().filter { it.label().contains(needle, true) || it.packageName().contains(needle, true) }
    }
    OverlayBottomSheet(show=open,title="选择预览应用",showDragHandle=true,
        onDismissRequest={open=false},onDismissFinished=dismissed){
        val focus=LocalFocusManager.current
        LazyColumn(Modifier.fillMaxWidth().heightIn(max=560.dp).testTag("coui-icon-preview-sheet"),
            flingBehavior=rememberCOUIFlingBehavior(),
            contentPadding=PaddingValues(start=20.dp,end=20.dp,top=4.dp,bottom=16.dp),
            verticalArrangement=Arrangement.spacedBy(3.dp)){
            item(key="preview"){
                Column(Modifier.fillMaxWidth().testTag("coui-preview-header").padding(bottom=14.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp)){
                    val ready=loaded!=null && loaded==selected?.packageName()
                    if(ready)snapshot(preview.projection(mode))
                    else Box(Modifier.fillMaxWidth().heightIn(min=80.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(COUITheme.colorScheme.surfaceContainerHighest),
                        contentAlignment=Alignment.Center){
                        Text(if(failed)"无法加载预览" else if(apps?.isEmpty()==true)"没有可预览的应用" else "正在加载预览…",
                            style=COUITheme.textStyles.bodyS,color=COUITheme.colorScheme.labelSecondary)
                    }
                    SegmentButton(listOf("原始图标","应用图标","ANIP 图标"),mode.ordinal,
                        {mode=NotificationIconCatalog.Mode.values()[it]},Modifier.fillMaxWidth())
                    if(ready)Text(preview.status(mode),style=COUITheme.textStyles.description,
                        modifier=Modifier.padding(horizontal=2.dp),
                        color=if(preview.warning(mode))colorResource(R.color.opush_warning)
                            else COUITheme.colorScheme.labelSecondary)
                }
            }
            item(key="search"){
                Column(Modifier.fillMaxWidth().padding(bottom=4.dp),
                    verticalArrangement=Arrangement.spacedBy(8.dp)){
                    InputField(query=query,onQueryChange={query=it},onSearch={focus.clearFocus()},
                        expanded=false,onExpandedChange={},label="搜索应用名称或包名",
                        modifier=Modifier.fillMaxWidth().testTag("coui-preview-search"))
                    Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),
                        horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                        Text("应用",style=COUITheme.textStyles.bodyS,color=COUITheme.colorScheme.labelSecondary)
                        if(apps!=null)Text(matches.size.toString()+" 个",style=COUITheme.textStyles.description,
                            color=COUITheme.colorScheme.labelSecondary)
                    }
                }
            }
            if(matches.isEmpty())item(key="empty"){
                Box(Modifier.fillMaxWidth().padding(vertical=20.dp),contentAlignment=Alignment.Center){
                    Text(when{
                        apps==null->"正在读取应用…"
                        failed->"无法读取应用列表"
                        query.isBlank()->"没有可预览的应用"
                        else->"没有匹配的应用"
                    },style=COUITheme.textStyles.bodyS,color=COUITheme.colorScheme.labelSecondary)
                }
            }
            items(matches,key={it.packageName()}){app->
                val active=selected==app
                // Flat native preference rows. Only the selected app gets a subtle tint;
                // no thick outline, artificial list card, or nested surfaces on every row.
                RadioButtonPreference(title=app.label(),summary=app.packageName(),
                    modifier=Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(if(active)COUITheme.colorScheme.primary.copy(alpha=.08f) else Color.Transparent)
                        .testTag("coui-preview-row-"+app.packageName()),
                    insideMargin=PaddingValues(horizontal=10.dp,vertical=9.dp),
                    selected=active,radioButtonLocation=RadioButtonLocation.End,
                    startAction={AppIcon(app.packageName(),40.dp)},
                    onClick={focus.clearFocus();selected=app})
            }
        }
    }
}

@Composable
internal fun IconProxyDialog(context: Context, saved: Runnable, dismissed: () -> Unit) {
    val routes = remember { listOf("", "https://gh-proxy.com", "https://gh-proxy.org") }
    val current = remember { NotificationIconCatalog.proxy(context) }
    var open by remember { mutableStateOf(true) }
    var custom by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf(if(current in routes) "" else current) }
    var error by remember { mutableStateOf<String?>(null) }
    fun save(value: String) {
        if (!open) return
        try {
            if (!NotificationIconCatalog.setProxy(context,value)) {
                error="图标库正在更新，请结束后再切换线路"
                return
            }
        } catch (invalid: IllegalArgumentException) {
            error=invalid.message
            return
        }
        open=false
        saved.run()
    }
    if(custom){
        // Native SingleEdit dialog: no second label, nested form card or duplicate hint.
        // Native padding, underline, clear control, IME focus, and action bar share
        // the actual COUI dialog typography and material behavior.
        OverlayInputDialog(show=open,value=address,onValueChange={address=it;error=null},
            title="自定义 GitHub 代理",label="代理地址",
            summary=error ?: "填入 HTTPS 代理地址，留空使用 GitHub 直连。",
            summaryColor=if(error==null)COUITheme.colorScheme.labelSecondary else colorResource(R.color.opush_negative),
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri),
            negative=DialogButtonBarAction(text="取消",onClick={open=false}),
            positive=DialogButtonBarAction(text="保存",recommended=true,onClick={save(address)}),
            onDismissRequest={open=false},onDismissFinished=dismissed)
    }else{
        OverlayDialog(show=open,onDismissRequest={open=false},onDismissFinished={if(!custom)dismissed()},
            title="图标库下载线路",summary="下次更新图标库时生效",customContent={
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())){
                    routes.forEach { route ->
                        RadioButtonPreference(title=if(route.isEmpty())"GitHub 直连" else route.removePrefix("https://"),
                            selected=current==route,onClick={save(route)})
                    }
                    RadioButtonPreference(title="自定义",selected=current !in routes,
                        summary=if(current !in routes)"当前使用自定义代理" else "填写代理前缀或留空恢复直连",
                        onClick={error=null;custom=true})
                    error?.let{Text(it,modifier=Modifier.padding(horizontal=4.dp,vertical=8.dp),
                        style=COUITheme.textStyles.description,color=colorResource(R.color.opush_negative))}
                }
            }){
            DialogButtonBar(negative=DialogButtonBarAction(text="取消",onClick={open=false}),positive=null)
        }
    }
}
