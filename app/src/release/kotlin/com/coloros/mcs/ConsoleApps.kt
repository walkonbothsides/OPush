package com.coloros.mcs

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import io.github.suqi8.coui.kmp.basic.DropdownImpl
import io.github.suqi8.coui.kmp.basic.DropdownItem
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.basic.ListPopupColumn
import io.github.suqi8.coui.kmp.basic.PopupPositionProvider
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.overlay.OverlayListPopup
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.res.stringResource
import com.coloros.mcs.coloros.*
import io.github.suqi8.coui.kmp.basic.TopAppBarSearchBar
import io.github.suqi8.coui.kmp.basic.SearchBarDefaults
import io.github.suqi8.coui.kmp.basic.topAppBarSearchContent
import io.github.suqi8.coui.kmp.basic.topAppBarSearchResults
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBarScrim
import io.github.suqi8.coui.kmp.basic.EmptyState
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.ButtonMaterial
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import io.github.suqi8.coui.kmp.basic.TagView
import io.github.suqi8.coui.kmp.basic.TagViewDefaults
import io.github.suqi8.coui.kmp.squircle.SquircleShape
import io.github.suqi8.coui.kmp.theme.COUIRoundCorner
import io.github.suqi8.coui.kmp.utils.PressFeedbackType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag

import io.github.suqi8.coui.kmp.preference.PreferenceCategory
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import java.util.Locale
import java.util.function.Consumer


@Composable
private fun AppFilterMenu(labels: List<String>, counts: List<Int>, selected: Int, tag:String, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        val active=selected!=0
        val tint=if(active) COUITheme.colorScheme.onPrimary else COUITheme.colorScheme.labelPrimary
        val rotation by animateFloatAsState(if(expanded)180f else 0f,
            tween(if(ReleaseUi.motionEnabled(LocalContext.current))160 else 0),label="app filter chevron")
        Button(onClick={expanded=!expanded},
            modifier=Modifier.testTag(tag).semantics{this.selected=active},
            cornerRadius=Dp.Unspecified,minWidth=0.dp,minHeight=40.dp,
            colors=if(active)ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors(),
            insideMargin=PaddingValues(horizontal=14.dp,vertical=8.dp),
            material=ButtonMaterial.None,materialBackdrop=false){
            Text(labels[selected],style=COUITheme.textStyles.bodyM,fontWeight=FontWeight.Medium,
                color=tint,maxLines=1,overflow=TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp))
            Icon(painterResource(R.drawable.ic_expand_more),null,Modifier.size(16.dp).rotate(rotation),tint=tint)
        }
        OverlayListPopup(
            show = expanded, onDismissRequest = { expanded = false },
            alignment = PopupPositionProvider.Align.End, minWidth = 184.dp, maxHeight = 320.dp
        ) {
            ListPopupColumn {
                labels.forEachIndexed { index, label ->
                    DropdownImpl(
                        item = DropdownItem(text = "$label  ${counts[index]}"),
                        optionSize = labels.size, isSelected = index == selected, index = index,
                        reserveIconSlot = false, onSelectedIndexChange = {
                            if (expanded) {
                                expanded = false
                                onSelect(index)
                            }
                        }
                    )
                }
            }
        }
    }
}

/** COUI application inventory: use independent native cards rather than preference rows.
 * The badge is only a visual projection of the existing stateLabel, not a new state machine. */
@Composable private fun CouiAppCard(client:ReleaseDashboardState.Client,label:String,providers:Set<SupportedPushApps.Provider>,pageInset:Dp,onClick:()->Unit) {
    Card(
        modifier=Modifier.fillMaxWidth().padding(horizontal=pageInset).padding(bottom=8.dp)
            .testTag("coui-app-card:"+client.scopeId()),
        insideMargin=PaddingValues(start=12.dp,end=14.dp,top=10.dp,bottom=10.dp),
        showIndication=true,pressFeedbackType=PressFeedbackType.Sink,onClick=onClick
    ){
        BoxWithConstraints(Modifier.fillMaxWidth()){
            // At large font scales the tag moves below the subtitle, never over the label or chevron.
            val stacked=maxWidth.value < 260f*LocalDensity.current.fontScale
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Box(Modifier.size(48.dp).testTag("coui-app-icon:"+client.scopeId())){AppIcon(client.app(),48.dp)}
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)){
                    Text(label,style=COUITheme.textStyles.bodyL,fontWeight=FontWeight(550),
                        color=COUITheme.colorScheme.labelPrimary,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(label!=client.app()){
                        Spacer(Modifier.height(2.dp))
                        Text(client.app(),fontSize=12.sp,fontWeight=FontWeight.Normal,
                            color=COUITheme.colorScheme.labelSecondaryVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    if(stacked){Spacer(Modifier.height(5.dp));CouiAppLabels(client,providers,true)}
                }
                if(!stacked){Spacer(Modifier.width(10.dp));CouiAppLabels(client,providers,false)}
                Spacer(Modifier.width(8.dp))
                Icon(painterResource(R.drawable.ic_expand_more),null,
                    Modifier.size(16.dp).rotate(if(LocalLayoutDirection.current==LayoutDirection.Rtl)90f else -90f),
                    tint=COUITheme.colorScheme.labelTertiary)
            }
        }
    }
}
/** Detection is already cached by ConsoleApps. Never display UNKNOWN as an identified SDK. */
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun CouiAppLabels(client:ReleaseDashboardState.Client,providers:Set<SupportedPushApps.Provider>,stacked:Boolean){
    val identified=providers.filter{it!=SupportedPushApps.Provider.UNKNOWN}.sorted()
    Column(horizontalAlignment=if(stacked)Alignment.Start else Alignment.End,
        verticalArrangement=Arrangement.spacedBy(3.dp)){
        CouiAppStatus(client)
        if(identified.isNotEmpty()){
            FlowRow(
                modifier=Modifier.widthIn(max=if(stacked)180.dp else 124.dp)
                    .testTag("coui-app-sdk:"+client.scopeId()),
                horizontalArrangement=Arrangement.spacedBy(4.dp,if(stacked)Alignment.Start else Alignment.End),
                verticalArrangement=Arrangement.spacedBy(3.dp),
                itemVerticalAlignment=Alignment.CenterVertically
            ){
                identified.forEach{provider->
                    CouiAppTag(provider.label,"coui-app-sdk:"+client.scopeId()+":"+provider.name,
                        COUITheme.colorScheme.secondaryVariant,COUITheme.colorScheme.labelSecondary)
                }
            }
        }
    }
}
@Composable private fun CouiAppStatus(client:ReleaseDashboardState.Client){
    val colors=COUITheme.colorScheme
    val label=client.stateLabel()
    val (background,foreground)=when(label){
        "活跃" -> colorResource(R.color.opush_positive_soft) to colorResource(R.color.opush_positive)
        "已注册" -> colors.primary.copy(alpha=.12f) to colors.primary
        "接入异常","目标不可用" -> colorResource(R.color.opush_negative_soft) to colorResource(R.color.opush_negative)
        "等待重新注册","已暂停" -> colorResource(R.color.opush_warning_soft) to colorResource(R.color.opush_warning)
        else -> colors.secondaryVariant to colors.labelSecondary
    }
    CouiAppTag(label,"coui-app-status:"+client.scopeId(),background,foreground)
}

/** Status and SDK pills share their sizing so the two rows remain visually consistent. */
@Composable private fun CouiAppTag(label:String,tag:String,background:Color,foreground:Color){
    TagView(text=label,modifier=Modifier.heightIn(min=22.dp).testTag(tag),
        shape=SquircleShape(6.dp,COUIRoundCorner.UnspecifiedWeight),
        colors=TagViewDefaults.tagViewColors(containerColor=background,contentColor=foreground),
        textSize=11.dp,insideMargin=PaddingValues(horizontal=6.dp,vertical=3.dp))
}

internal class ConsoleApps(
    context:Context,
    seed:ReleaseDashboardState,
    query:String,
    filter:ReleaseDashboardState.ClientFilter,
    provider:SupportedPushApps.Provider?,
    private val metadata:AppMetadataCache,
    private val onQuery:Consumer<String>,
    private val onFilter:Consumer<ReleaseDashboardState.ClientFilter>,
    private val onProvider:Consumer<SupportedPushApps.Provider?>,
    private val open:Consumer<ReleaseDashboardState.Client>
) {
    private var clients by mutableStateOf(seed.clients.toList())
    private var selected by mutableStateOf(filter)
    private var sdk by mutableStateOf(provider)
    private var search by mutableStateOf(query)
    private var knownProviders by mutableStateOf(emptyMap<String,Set<SupportedPushApps.Provider>>())
    private var names by mutableStateOf(emptyMap<String,String>())
    private var matching by mutableStateOf(emptyMap<ReleaseDashboardState.ClientFilter,Set<String>>())
    private fun refreshMatching(state:ReleaseDashboardState) {
        matching=ReleaseDashboardState.ClientFilter.values().associateWith { f -> state.filtered(f).map { it.scopeId() }.toSet() }
    }
    private fun packageSet()=clients.mapTo(linkedSetOf()){it.app()}
    fun refreshMetadata() {
        val packages=packageSet()
        names=clients.associate { c ->
            val label=metadata.get(c.app())?.label()?:c.app()
            c.scopeId() to if(c.mini().isEmpty())label else "$label / ${c.mini()}"
        }
        knownProviders=packages.mapNotNull{p->metadata.get(p)?.let{p to it.providers()}}.toMap()
        if(metadata.complete(packages) && sdk!=null && knownProviders.values.none { sdk in it }){
            sdk=null;onProvider.accept(null)
        }
    }
    private val context=context
    init{refreshMatching(seed);metadata.request(packageSet());refreshMetadata()}
    fun update(s:ReleaseDashboardState){
        if(s.clients!=clients){
            val previous=clients.mapTo(linkedSetOf()){it.scopeId()}
            clients=s.clients.toList()
            refreshMatching(s)
            if(previous!=clients.mapTo(linkedSetOf()){it.scopeId()}){
                metadata.request(packageSet());refreshMetadata()
            }
        }
    }
    private fun matches(c:ReleaseDashboardState.Client,f:ReleaseDashboardState.ClientFilter) =
        matching[f]?.contains(c.scopeId()) == true
    // Both skins read the same live package/filter/search model and invoke the same callbacks.
    private val colorListState=androidx.compose.foundation.lazy.LazyListState()
    private val colorResultState=androidx.compose.foundation.lazy.LazyListState()
    private var colorSearch by mutableStateOf(search.isNotEmpty())
    @OptIn(ExperimentalLayoutApi::class) @Composable fun ColorOsPage(bottom:@Composable ()->Unit) {
        val state=io.github.suqi8.coui.kmp.basic.rememberTopAppBarSearchState(active=colorSearch)
        val focus=LocalFocusManager.current
        val filters=listOf(ReleaseDashboardState.ClientFilter.ALL to R.string.c17_all_states,
            ReleaseDashboardState.ClientFilter.REGISTERED to R.string.c17_filter_registered,
            ReleaseDashboardState.ClientFilter.UNREGISTERED to R.string.c17_filter_unregistered,
            ReleaseDashboardState.ClientFilter.PAUSED to R.string.c17_filter_paused,
            ReleaseDashboardState.ClientFilter.MUTED to R.string.c17_filter_muted)
        val allFiltered=clients.filter{matches(it,selected) && (sdk==null || knownProviders[it.app()]?.contains(sdk)==true)}
        val searched=allFiltered.filter{(names[it.scopeId()].orEmpty()+"\n"+it.app()).contains(search.trim(),ignoreCase=true)}
        val close={colorSearch=false;search="";onQuery.accept("");focus.clearFocus()}
        androidx.activity.compose.BackHandler(colorSearch){close()}
        CouiPageScaffold(title=stringResource(R.string.c17_apps),
            topBarSearchState=state,topBarBottomContent={
                TopAppBarSearchBar(query=search,onQueryChange={search=it;onQuery.accept(it)},expanded=colorSearch,
                    onExpandedChange={if(it)colorSearch=true else close()},cancelText=stringResource(R.string.c17_cancel),
                    label=stringResource(R.string.c17_app_search))
            },bottomBar={if(!colorSearch)bottom()}){
            scope->BoxWithConstraints(Modifier.fillMaxSize()){
                // Use the same COUI responsive page inset as the native search capsule (16dp
                // on phones). Keep cards and filter pills aligned when window width changes.
                val pageInset=SearchBarDefaults.responsiveHorizontalPadding(maxWidth,LocalWindowInfo.current.containerDpSize.height)
                val rows:@Composable (List<ReleaseDashboardState.Client>,androidx.compose.foundation.lazy.LazyListState,Modifier,Boolean)->Unit=
                    {visible,ls,modifier,showFilters ->
                        LazyColumn(state=ls,modifier=modifier.couiPageScroll(scope),contentPadding=scope.contentPadding,
                            flingBehavior=rememberCOUIFlingBehavior()){
                            if(showFilters)item(key="filters"){
                                val providers = knownProviders.values.flatten().distinct().sorted()
                                FlowRow(
                                    Modifier.fillMaxWidth().padding(horizontal=pageInset,vertical=6.dp)
                                        .padding(bottom=6.dp),
                                    horizontalArrangement=Arrangement.spacedBy(8.dp),
                                    verticalArrangement=Arrangement.spacedBy(8.dp)
                                ) {
                                    AppFilterMenu(
                                        filters.map { stringResource(it.second) },
                                        filters.map { matching[it.first].orEmpty().size },
                                        filters.indexOfFirst { it.first == selected }.coerceAtLeast(0), "coui-filter-status"
                                    ) { index ->
                                        selected = filters[index].first
                                        onFilter.accept(selected)
                                    }
                                    if (providers.isNotEmpty()) {
                                        AppFilterMenu(
                                            listOf(stringResource(R.string.c17_all_providers)) + providers.map { it.label },
                                            listOf(knownProviders.size) + providers.map { provider ->
                                                knownProviders.values.count { provider in it }
                                            },
                                            providers.indexOfFirst { it == sdk } + 1, "coui-filter-provider"
                                        ) { index ->
                                            sdk = providers.getOrNull(index - 1)
                                            onProvider.accept(sdk)
                                        }
                                    }
                                }
                            }
                            if(visible.isEmpty())item(key="empty"){
                                EmptyState(title=stringResource(if(clients.isEmpty())R.string.c17_no_apps else R.string.c17_no_matches),
                                    modifier=Modifier.fillMaxWidth().padding(top=42.dp))
                            }else{
                                if (!showFilters) item(key="heading"){PreferenceCategory(title=stringResource(R.string.c17_results))}
                                // Each row stays separately lazy, even in inventories of hundreds of packages.
                                itemsIndexed(visible,key={_,c->c.scopeId()}) { _,c ->
                                    CouiAppCard(c,names[c.scopeId()]?:c.app(),knownProviders[c.app()].orEmpty(),pageInset){
                                        focus.clearFocus();open.accept(c)
                                    }
                                }
                            }
                            item {Spacer(Modifier.height(16.dp))}
                        }
                    }
                if(state.isContentVisible)rows(allFiltered,colorListState,Modifier.topAppBarSearchContent(state),true)
                if(state.isResultsVisible)rows(searched,colorResultState,Modifier.topAppBarSearchResults(state),false)
                if(!colorSearch)FloatingNavigationBarScrim(Modifier.align(Alignment.BottomCenter))
            }
        }
    }
    val view=consoleView(context){
        val focus=LocalFocusManager.current
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(colorResource(R.color.opush_active))
                .heightIn(min=46.dp).padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically){
                ConsoleIcon(R.drawable.ic_log_search,19.dp,muted);Spacer(Modifier.width(10.dp))
                BasicTextField(search,{search=it;onQuery.accept(it)},Modifier.weight(1f).semantics{contentDescription="应用名称或包名"},
                    singleLine=true,textStyle=TextStyle(color=ink,fontFamily=consoleSans,fontSize=15.sp),cursorBrush=SolidColor(accent),
                    decorationBox={input->Box{if(search.isEmpty())ConsoleText("应用名称或包名",15,color=muted);input()}})
                if(search.isNotEmpty()) Box(Modifier.size(44.dp).clickable(role=Role.Button){search="";onQuery.accept("")}
                        .semantics { contentDescription="清空搜索" },contentAlignment=Alignment.Center){ConsoleText("×",21,color=muted)}
            }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                listOf(ReleaseDashboardState.ClientFilter.REGISTERED to "已注册",ReleaseDashboardState.ClientFilter.UNREGISTERED to "未注册",
                    ReleaseDashboardState.ClientFilter.PAUSED to "已暂停",ReleaseDashboardState.ClientFilter.MUTED to "通知关闭").forEach{(f,label)->
                    Chip(label+" "+clients.count{matches(it,f)},selected==f){
                        selected=if(selected==f)ReleaseDashboardState.ClientFilter.ALL else f;onFilter.accept(selected) }
                }
            }
            val providers=knownProviders.values.flatten().toSortedSet()
            if(providers.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                providers.forEach { p->Chip(p.label+" "+knownProviders.values.count{p in it},sdk==p){
                    sdk=if(sdk==p)null else p;onProvider.accept(sdk)} }
            }
            val rows=clients.filter { c ->
                matches(c,selected) && (sdk==null || knownProviders[c.app()]?.contains(sdk)==true) &&
                    (names[c.scopeId()].orEmpty()+"\n"+c.app()).contains(search.trim(),ignoreCase=true)
            }
            if(rows.isEmpty()) Box(Modifier.fillMaxWidth().heightIn(min=130.dp),contentAlignment=Alignment.Center){
                ConsoleText(if(clients.isEmpty())"未发现声明 OPPO / Heytap 推送接收入口的应用。" else "没有匹配的应用",13,color=muted)
            } else ConsoleCard(Modifier.fillMaxWidth(),PaddingValues(vertical=2.dp)){
                rows.forEachIndexed { i,c -> key(c.scopeId()){
                    if(i>0) Box(Modifier.padding(start=66.dp,end=14.dp)){ConsoleDivider()}
                    val label=names[c.scopeId()]?:c.app()
                    Row(Modifier.fillMaxWidth().clickable(role=Role.Button){focus.clearFocus();open.accept(c)}
                        .heightIn(min=70.dp).padding(horizontal=14.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                        AppIcon(c.app(),40.dp);Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)){
                            Row(verticalAlignment=Alignment.CenterVertically){
                                ConsoleText(label,15,Modifier.weight(1f),lines=1)
                                Spacer(Modifier.width(4.dp));ConsoleText(c.stateLabel(),12,color=muted)
                            }
                            if(label!=c.app()){Spacer(Modifier.height(5.dp));ConsoleText(c.app(),12,color=muted,lines=1)}
                        }
                    }
                }}
            }
        }
    }
}
@Composable internal fun AppIcon(pkg:String,size:Dp,description:String?=null) {
    val manager=LocalContext.current.packageManager
    val icon=remember(pkg,manager){val drawable=try{manager.getApplicationIcon(pkg)}
        catch(_:PackageManager.NameNotFoundException){manager.defaultActivityIcon};drawable.toBitmap(96,96).asImageBitmap()}
    Image(icon,description,Modifier.size(size))
}
@Composable private fun Chip(label:String,selected:Boolean,action:()->Unit){
    val shape=RoundedCornerShape(22.dp)
    Box(Modifier.clip(shape).background(if(selected)accent else colorResource(R.color.opush_active))
        .clickable(role=Role.Button,onClick=action).heightIn(min=44.dp).padding(horizontal=12.dp).semantics{this.selected=selected},
        contentAlignment=Alignment.Center){ConsoleText(label,13,color=if(selected)colorResource(R.color.opush_surface) else ink,weight=FontWeight.Medium)}
}
