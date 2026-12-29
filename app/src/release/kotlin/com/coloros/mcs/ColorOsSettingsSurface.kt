package com.coloros.mcs

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.*
import com.coloros.mcs.coloros.*
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.*
import io.github.suqi8.coui.kmp.popup.OverlayDropdownPopup
import io.github.suqi8.coui.kmp.preference.*
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.effect.LocalMaterialBackdrop
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import java.util.function.Consumer
import java.util.function.IntConsumer

// One presenter for shared OPush navigation/actions. These are OS design-specific views,
// not a second service, preferences database, update coordinator or navigation stack.
internal class ColorOsSettingsSurface(val context:Context,initial:Display,
    private val navigate:Consumer<ReleaseSettings.Page>, private val service:Consumer<Boolean>,
    private val update:Runnable,private val tab:IntConsumer,private val back:Runnable,
    private val changeStyle:Consumer<ReleaseAppearance.Style>, private val changeMode:Consumer<ReleaseAppearance.Mode>,
    private val chooseWallpaper:Runnable, private val clearWallpaper:Runnable){
    enum class Display { HOME, APPEARANCE, STATUS, APPS, FORM, FORWARD, APP_DETAIL, ADVANCED, ICONS, LOGS, LOG_RAW, LOG_OPTIONS }
    data class Model(val service:Boolean,val connection:String,val warning:String,val icon:String,val forwarding:String,
        val updating:String,val style:ReleaseAppearance.Style,val mode:ReleaseAppearance.Mode,
        val wallpaper:String,val canChoose:Boolean,val canClear:Boolean,val bitmap:android.graphics.Bitmap?)
    private var motionActive=false
    fun isInMotion()=motionActive
    private var destination by mutableStateOf(initial)
    private val confirmations=PageConfirmations()
    private fun routeId()=when(destination){Display.FORM->"form:"+formTitle;Display.APP_DETAIL->"app:"+detailKey;else->destination.name}
    fun confirm(title:String,summary:String?,accept:String,action:Runnable){
        confirmations.show(routeId(),title,summary,accept,action)
    }
    fun select(value:Display){if(value!=destination)confirmations.leave();destination=value}
    private var fromStatus by mutableStateOf(false)
    fun statusOrigin(value:Boolean){fromStatus=value}
    private var checkText by mutableStateOf("")
    fun setUpdateText(label:String){checkText=label}
    private var updatePopup by mutableStateOf<ConsoleUpdatePopup?>(null)
    fun bindUpdatePopup(presenter:ConsoleUpdatePopup){updatePopup=presenter}
    private var wallpaperPreview by mutableStateOf<ConsoleWallpaperPreview?>(null)
    fun bindWallpaperPreview(presenter:ConsoleWallpaperPreview){wallpaperPreview=presenter}
    private var form by mutableStateOf<ConsoleForm?>(null)
    private var formTitle by mutableStateOf("")
    fun setForm(title:String,presenter:ConsoleForm){formTitle=title;form=presenter}
    private var logs by mutableStateOf<ConsoleLogs?>(null)
    private var menu:IntConsumer?=null
    private var searchLogs:Consumer<String>?=null
    fun bindLogs(model:ConsoleLogs,more:IntConsumer,search:Consumer<String>){menu=more;searchLogs=search;logs=model}
    private var raw by mutableStateOf<ConsoleRawLog?>(null)
    private var logOptions by mutableStateOf<ConsoleLogOptions?>(null)
    fun bindRaw(model:ConsoleRawLog){raw=model}
    fun bindLogOptions(model:ConsoleLogOptions){logOptions=model}
    private var advanced by mutableStateOf<ConsoleAdvanced?>(null)
    fun bindAdvanced(presenter:ConsoleAdvanced){advanced=presenter}
    private var icons by mutableStateOf<ConsoleIcons?>(null)
    fun bindIcons(presenter:ConsoleIcons){icons=presenter}
    private var detail by mutableStateOf<ConsoleAppDetail?>(null)
    private var detailKey by mutableStateOf("")
    fun bindDetail(key:String,presenter:ConsoleAppDetail){detailKey=key;detail=presenter}
    private var forwarding by mutableStateOf<ConsoleForwarding?>(null)
    fun bindForward(presenter:ConsoleForwarding){forwarding=presenter}
    private var appList by mutableStateOf<ConsoleApps?>(null)
    fun bindApps(list:ConsoleApps){appList=list}
    private var status by mutableStateOf<StatusUi?>(null)
    private var connection by mutableStateOf(ConnectionTone.Disabled)
    fun updateConnection(state:ReleaseDashboardState){
        connection=when {
            !state.serviceEnabled -> ConnectionTone.Disabled
            state.messageBlocked || state.sessionPhase=="BACKOFF" -> ConnectionTone.Error
            state.sessionOnline -> ConnectionTone.Online
            else -> ConnectionTone.Waiting
        }
    }
    private var actions:StatusActions?=null
    fun showStatus(state:ReleaseDashboardState,setup:String,intents:StatusActions){ actions=intents;status=StatusUi.from(state,setup) }
    private var current by mutableStateOf<Model?>(null)
    fun show(value:Model){current=value}
    val view=consoleView(context){
        val backdropColor=COUITheme.colorScheme.backgroundWithCard.toArgb()
        SideEffect{(context as? ReleaseActivity)?.setCouiWindowBackground(backdropColor)}
        val model=current?:return@consoleView
        val m=if(destination==Display.HOME)model.copy(updating=checkText) else model
        val ink=connectionInk(connection)
        // Freeze the presenter and route identity per visual layer. Live values below are still
        // backed by their original shared controllers, and refresh never changes the route key.
        val dest=destination;val f=form;val title=formTitle;val app=appList;val d=detail;val fw=forwarding
        val adv=advanced;val ico=icons;val timeline=logs;val rawText=raw;val opts=logOptions
        val more=menu;val finder=searchLogs;val intents=actions
        val key=when(dest){Display.FORM->"form:"+title;Display.APP_DETAIL->"app:"+detailKey;else->dest.name}
        val group=when(dest){Display.STATUS->0;Display.APPS,Display.APP_DETAIL->1;Display.LOGS,Display.LOG_RAW,Display.LOG_OPTIONS->2;else->3}
        val parent=when(dest){Display.FORM->when(title){
            ReleaseSettings.Page.DEVICE.title->"form:"+ReleaseSettings.Page.SERVICE.title
            ReleaseSettings.Page.LIBRARY.title->Display.ICONS.name
            else->Display.HOME.name}
            Display.APP_DETAIL->Display.APPS.name;Display.LOG_RAW,Display.LOG_OPTIONS->Display.LOGS.name
            Display.ADVANCED->if(fromStatus)Display.STATUS.name else Display.HOME.name
            Display.FORWARD,Display.APPEARANCE,Display.ICONS->Display.HOME.name;else->null}
        val depth=if(parent==null)0 else if(dest==Display.FORM && title in listOf(ReleaseSettings.Page.DEVICE.title,ReleaseSettings.Page.LIBRARY.title))2 else 1
        // The capsule owns its own native selection/drag/width animation state. Keep that
        // instance OUTSIDE the visual route cache so no outgoing page can duplicate it.
        val dockPages=remember{mutableStateMapOf<String,DockPresentation>()}
        CompositionLocalProvider(LocalColorOsWallpaper provides m.bitmap,
            LocalPageConfirmations provides confirmations,LocalDockPages provides dockPages) {
            // A remembered ComposableLambda updates its captured destination when reused at
            // one call site. Key its CREATION, not the motion host: outgoing and incoming must
            // never render through the same mutable lambda.
            val route=androidx.compose.runtime.key(key){PageSlot(PageKey(key,group,depth),parent){
                when(dest){
                    Display.LOGS->if(more!=null && finder!=null)timeline?.ColorOsPage(more,finder){DockPlaceholder()}
                    Display.LOG_RAW->rawText?.ColorOsPage{back.run()}; Display.LOG_OPTIONS->opts?.ColorOsPage{back.run()}
                    Display.ADVANCED->adv?.ColorOsPage{back.run()};Display.ICONS->ico?.ColorOsPage{back.run()}
                    Display.APP_DETAIL->d?.ColorOsPage{back.run()};Display.FORWARD->fw?.ColorOsPage{back.run()}
                    Display.FORM->f?.ColorOsPage(title){back.run()};Display.APPS->app?.ColorOsPage{DockPlaceholder()}
                    Display.HOME->Home(m);Display.APPEARANCE->Appearance(m)
                    Display.STATUS->status?.let{v->intents?.let{a->ColorOsStatusBody(v,a,ink.value){DockPlaceholder()}}}
                }
            }}
            // Outer COUI Scaffold keeps root Popup/Dialog providers above both the animated
            // page and the dock. Inner pages already reserve their exact own bottom padding,
            // so intentionally ignore the outer contentPadding (never inset twice).
            Scaffold(modifier=Modifier.fillMaxSize().imePadding(),contentWindowInsets=WindowInsets(0,0,0,0),
                bottomBar={
                    val page=dockPages[key]
                    val dockVisible=depth==0 && page?.visible!=false
                    CompositionLocalProvider(LocalMaterialBackdrop provides (if(dockVisible)page?.material else null), LocalPageBackdrop provides (if(dockVisible)page?.backdrop else null)){
                        navBar(group,dockVisible,ink)
                    }
                }){ _ -> MotionPages(route,{motionActive=it},couiSettingsMotion=true){back.run()} }
        }
    }

    @Composable private fun DockPlaceholder(){
        // Native bar is 56dp + 2x16dp outside padding; system insets already applied.
        Spacer(Modifier.fillMaxWidth().height(FloatingNavigationBarDefaults.Height+
            FloatingNavigationBarDefaults.VerticalOutSidePadding*2))
    }

    @Composable private fun navBar(group:Int,visible:Boolean,ink:State<Color>){
        val tabs=listOf(
            Triple(R.string.c17_status,ImageVector.vectorResource(R.drawable.ic_console_status),
                ImageVector.vectorResource(R.drawable.ic_dock_status_selected)),
            Triple(R.string.c17_apps,ImageVector.vectorResource(R.drawable.ic_coui_tiles),
                ImageVector.vectorResource(R.drawable.ic_coui_tiles_selected)),
            Triple(R.string.c17_logs,ImageVector.vectorResource(R.drawable.ic_coui_timeline),
                ImageVector.vectorResource(R.drawable.ic_coui_timeline_selected)),
            Triple(R.string.c17_settings,ImageVector.vectorResource(R.drawable.ic_settings_gear),
                ImageVector.vectorResource(R.drawable.ic_dock_settings_selected)))
        // Keep native layout/gesture/semantics; the built-in COUI 2.3.0 edge shader
        // produces a black stroke on API35. Use the library's real lens/blur/highlight
        // pipeline in the capsule background slot instead, with an opaque fallback.
        val isDark=COUITheme.colorScheme.isDark
        val backdrop=LocalPageBackdrop.current
        val barColor=FloatingNavigationBarDefaults.color()
        val glass=remember(backdrop,isDark,barColor){
            if(backdrop!=null) Modifier.couiDockGlass(backdrop,isDark,barColor) else Modifier
        }
        val selection=updateTransition(group,label="COUI dock selection")
        val primary=COUITheme.colorScheme.primary
        val activeColor=lerp(primary,COUITheme.colorScheme.labelPrimary,if(isDark).48f else .34f)
        val inactiveColor=COUITheme.colorScheme.labelSecondary
        val duration=if(ReleaseUi.motionEnabled(context))ReleaseUi.MOTION_DOCK_MS else 0
        val position=selection.animateFloat(transitionSpec={tween(duration,easing=PrimaryTabEasing)},
            label="Dock position"){it.toFloat()}
        val capsule=glass.drawBehind {
            val inset=FloatingNavigationBarDefaults.HorizontalPadding.toPx()
            val gap=FloatingNavigationBarDefaults.ItemSpacing.toPx()
            val stride=(size.width-2*inset+gap)/tabs.size
            val index=if(layoutDirection==LayoutDirection.Rtl)tabs.lastIndex-position.value else position.value
            val height=FloatingNavigationBarDefaults.ItemHeight.toPx()
            drawRoundRect(primary.copy(alpha=if(isDark).25f else .14f),
                topLeft=Offset(inset+index*stride-gap/2,(size.height-height)/2),
                size=Size(stride.coerceAtLeast(0f),height),cornerRadius=CornerRadius(height/2))
        }
        // ReleaseActivity's windowFrame already reserves the actual system bar insets;
        // keep the library's own capsule outside padding without paying them twice.
        FloatingNavigationBar(modifier=Modifier.testTag("coui-dock-shell"),
            defaultWindowInsetsPadding=false,materialEffect=false,visible=visible,
            color=barColor,backgroundModifier=capsule) {
            tabs.forEachIndexed{i,(label,icon,selectedIcon)->
                val tint by selection.animateColor(transitionSpec={
                    tween(duration,easing=CubicBezierEasing(.18f,.65f,.25f,1f))
                },label="dock tint "+i){active->if(active==i)activeColor else inactiveColor}
                val itemTint=if(i==0)tint.copy(alpha=1f) else tint
                val scale=selection.animateFloat(transitionSpec={tween(duration,easing=PrimaryTabEasing)},
                    label="Dock emphasis "+i){if(it==i)1.07f else 1f}
                FloatingNavigationBarItem(selected=i==group,enabled=visible,modifier=Modifier.testTag("coui-dock-item-"+i)
                    .pressFeedback(visible,.91f).graphicsLayer {
                        scaleX=scale.value;scaleY=scale.value
                        if(i==0)compositingStrategy=CompositingStrategy.Offscreen
                    }.then(if(i!=0)Modifier else Modifier.drawWithContent {
                        drawContent()
                        val iconBottom=(FloatingNavigationBarDefaults.IconTopPadding.roundToPx()+
                            FloatingNavigationBarDefaults.IconSize.roundToPx()).toFloat()
                        drawRect(ink.value,size=Size(size.width,iconBottom),blendMode=BlendMode.SrcIn)
                        drawRect(tint,Offset(0f,iconBottom),Size(size.width,size.height-iconBottom),
                            blendMode=BlendMode.SrcIn)
                    }),
                    onClick={if(visible && i!=group)tab.accept(i)},icon=icon,
                    selectedIcon=selectedIcon,label=stringResource(label),
                    colors=FloatingNavigationBarDefaults.itemColors(selectedColor=itemTint,unselectedColor=itemTint))
            }
        }
    }
    @Composable private fun Home(m:Model){
        val homeState=rememberLazyListState()
        val groups = listOf(
            listOf(Entry.SERVICE, Entry.DEVICE, Entry.FORWARD),
            listOf(Entry.ICONS, Entry.APPEARANCE, Entry.ADVANCED),
            listOf(Entry.UPDATE, Entry.ABOUT)
        )
        CouiPageScaffold(title=stringResource(R.string.c17_settings),bottomBar={DockPlaceholder()}){
            scope->Box(Modifier.fillMaxSize()){
                LazyColumn(state=homeState,modifier=Modifier.couiPageScroll(scope),
                    contentPadding=scope.contentPadding,flingBehavior=rememberCOUIFlingBehavior()){
                    groups.forEach{entries->item(key=entries.first().name){
                        if (Entry.ADVANCED in entries) PreferenceCategory(title=stringResource(R.string.c17_group_general))
                        Group(modifier=if(Entry.SERVICE in entries)Modifier.testTag("coui-root-settings-first-card") else Modifier){entries.forEach{entry->item(key=entry.name){Pref(entry,m)}}}
                    }}
                    item{Spacer(Modifier.height(18.dp))}
                }
                FloatingNavigationBarScrim(Modifier.align(Alignment.BottomCenter))
                updatePopup?.Render()
            }
        }
    }

    private enum class Entry(val title:Int,val route:ReleaseSettings.Page?){
        SERVICE(R.string.c17_push,null),
        DEVICE(R.string.c17_device,ReleaseSettings.Page.SERVICE),
        FORWARD(R.string.c17_forward,ReleaseSettings.Page.FORWARDING),
        ADVANCED(R.string.c17_advanced,ReleaseSettings.Page.ADVANCED),
        ICONS(R.string.c17_icons,ReleaseSettings.Page.ICONS),
        APPEARANCE(R.string.c17_appearance,ReleaseSettings.Page.APPEARANCE),
        UPDATE(R.string.c17_check,null),
        ABOUT(R.string.c17_about,ReleaseSettings.Page.ABOUT)
    }
    @Composable private fun Pref(entry:Entry,m:Model){
        val title=stringResource(entry.title)
        val leading: @Composable () -> Unit = {
            val tint = when (entry) {
                Entry.SERVICE, Entry.UPDATE -> Color(0xFF307AFA)
                Entry.DEVICE -> Color(0xFF19AC77)
                Entry.FORWARD -> Color(0xFF06A5BC)
                Entry.ICONS -> Color(0xFFEF9327)
                Entry.APPEARANCE -> Color(0xFF9967E3)
                Entry.ADVANCED, Entry.ABOUT -> Color(0xFF78859A)
            }
            Box(Modifier.size(32.dp).background(tint.copy(alpha = 0.13f), CircleShape),
                contentAlignment = Alignment.Center) {
                val icon = when(entry) {
                    Entry.SERVICE -> COUIIcons.CloudFill
                    Entry.DEVICE -> null
                    Entry.FORWARD -> COUIIcons.Share
                    Entry.ADVANCED -> COUIIcons.Settings
                    Entry.ICONS -> COUIIcons.GridView
                    Entry.APPEARANCE -> COUIIcons.Theme
                    Entry.UPDATE -> COUIIcons.Refresh
                    Entry.ABOUT -> COUIIcons.Info
                }
                if(icon==null) Icon(painterResource(R.drawable.ic_settings_shield), null,
                    Modifier.size(22.dp).testTag("coui-device-shield"), tint = tint)
                else Icon(icon, null, Modifier.size(22.dp), tint = tint)
            }
        }
        val value=when(entry){Entry.DEVICE->m.warning;Entry.FORWARD->m.forwarding;Entry.ICONS->m.icon;Entry.UPDATE->m.updating;else->""}
        val summary = value.takeIf { it.isNotBlank() }
        when(entry){
            Entry.SERVICE->SwitchPreference(checked=m.service,onCheckedChange={service.accept(it)},title=title,summary=m.connection,startAction=leading)
            Entry.UPDATE->BasicComponent(title=title,summary=summary,startAction=leading,onClick={update.run()})
            else->ArrowPreference(title=title,summary=summary,startAction=leading,onClick={entry.route?.let(navigate::accept)})
        }
    }
    @Composable private fun Appearance(m:Model){
        val styles=ReleaseAppearance.Style.values();val modes=ReleaseAppearance.Mode.values()
        CouiPageScaffold(title=stringResource(R.string.c17_appearance),onBack={back.run()},
            wide=isWideWindow()){scope->
            Box(Modifier.fillMaxSize()){
                LazyColumn(modifier=Modifier.couiPageScroll(scope),contentPadding=scope.contentPadding,flingBehavior=rememberCOUIFlingBehavior()){
                    item(key="style"){
                        PreferenceCategory(title=stringResource(R.string.c17_style))
                        Group{styles.forEach{style->item(key=style.name){
                            RadioButtonPreference(title=stringResource(if(style==ReleaseAppearance.Style.CLASSIC)R.string.c17_classic else R.string.c17_coui),
                                selected=style==m.style,onClick={if(style!=m.style)changeStyle.accept(style)})
                        }}}
                    }
                    item(key="display"){
                        PreferenceCategory(title=stringResource(R.string.c17_display))
                        Group{item{
                            var expanded by remember { mutableStateOf(false) }
                            val labels=modes.associateWith { mode ->
                                stringResource(when(mode){
                                    ReleaseAppearance.Mode.SYSTEM -> R.string.c17_system
                                    ReleaseAppearance.Mode.LIGHT -> R.string.c17_light
                                    ReleaseAppearance.Mode.DARK -> R.string.c17_dark
                                })
                            }
                            BasicComponent(title=stringResource(R.string.c17_mode),
                                role=androidx.compose.ui.semantics.Role.DropdownList,
                                onClick={ expanded=true },endActions={
                                    Text(labels.getValue(m.mode),modifier=Modifier.padding(end=8.dp),
                                        style=COUITheme.textStyles.bodyS,color=COUITheme.colorScheme.labelSecondary)
                                    DropdownArrowEndAction(COUITheme.colorScheme.labelSecondary)
                                    OverlayDropdownPopup(
                                        entry=DropdownEntry(modes.map { mode ->
                                            DropdownItem(text=labels.getValue(mode),selected=mode==m.mode,onClick={
                                                expanded=false
                                                if(mode!=m.mode) changeMode.accept(mode)
                                            })
                                        }),
                                        show=expanded,onDismiss={ expanded=false },onDismissFinished={},
                                        maxHeight=null,dropdownColors=DropdownDefaults.dropdownColors(),
                                        renderInRootScaffold=true
                                    )
                                })
                        }}
                    }
                    item(key="wallpaper"){
                        PreferenceCategory(title=stringResource(R.string.c17_wallpaper))
                        Group{
                            item{ArrowPreference(title=stringResource(R.string.c17_choose),summary=m.wallpaper,enabled=m.canChoose,onClick={chooseWallpaper.run()},
                                bottomAction=if(m.bitmap!=null) {{ WallpaperPixels(m.bitmap) }} else null)}
                            if(m.canClear)item{BasicComponent(title=stringResource(R.string.c17_clear),enabled=m.canChoose,onClick={clearWallpaper.run()})}
                        }
                    }
                }
                wallpaperPreview?.Render()
            }
        }
    }
}

@Composable internal fun DetailCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp),
        insideMargin = PaddingValues(16.dp)
    ) { content() }
}

@Composable internal fun Group(modifier:Modifier=Modifier,content:CardListGroupScope.()->Unit){
    Card(Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(bottom=16.dp).then(modifier)){CardListGroup(content=content)}
}
@Composable private fun WallpaperPixels(bitmap:android.graphics.Bitmap){
    CouiWallpaperImage(bitmap,148.dp,"自定义壁纸预览")
}
