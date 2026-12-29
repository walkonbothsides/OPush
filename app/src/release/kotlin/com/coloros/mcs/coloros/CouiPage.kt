package com.coloros.mcs.coloros

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.*
import io.github.suqi8.coui.kmp.basic.*
import io.github.suqi8.coui.kmp.effect.*
import io.github.suqi8.coui.kmp.blur.layerBackdrop
import io.github.suqi8.coui.kmp.blur.TopAppBarGlow
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.utils.overScrollVertical
import io.github.suqi8.coui.kmp.utils.scrollEndHaptic
import com.coloros.mcs.LocalPaintedRoute
import com.coloros.mcs.R

internal val LocalColorOsWallpaper=staticCompositionLocalOf<android.graphics.Bitmap?>{null}
// Page owns search state; shared root dock listens to route-specific visibility, never
// infers search activation from title text or reads a stale outgoing composable.
internal data class DockPresentation(val visible:Boolean,val material:MaterialBackdropProvider?,val backdrop:io.github.suqi8.coui.kmp.blur.LayerBackdrop?)
internal val LocalDockPages=staticCompositionLocalOf<MutableMap<String,DockPresentation>?>{null}
private val dockRoutes=setOf("STATUS","APPS","LOGS","HOME")
@Composable internal fun RootBarSummary(text:String,tone:Color,pulse:State<Float>?=null){
    val style=COUITheme.textStyles.bodyS
    val halfXHeight=with(LocalDensity.current){ (style.fontSize.toPx() * .27f).toInt() }
    Row(Modifier.fillMaxWidth().padding(start=24.dp,end=16.dp,bottom=14.dp),
        verticalAlignment=Alignment.CenterVertically){
        Spacer(Modifier.size(6.dp).alignBy { it.measuredHeight / 2 + halfXHeight }
            .graphicsLayer { alpha=pulse?.value ?: 1f }.background(tone,CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(text,modifier=Modifier.alignByBaseline(),style=style,color=COUITheme.colorScheme.labelSecondary)
    }
}
internal data class CouiPageContentScope(val contentPadding:PaddingValues,val scrollBehavior:ScrollBehavior)
internal fun Modifier.couiPageScroll(scope:CouiPageContentScope)=scrollEndHaptic().overScrollVertical().nestedScroll(scope.scrollBehavior.nestedScrollConnection).fillMaxSize()
@Composable internal fun isWideWindow():Boolean { val c=LocalConfiguration.current; return c.screenWidthDp>=840 || (c.screenWidthDp>=600 && c.screenWidthDp>c.screenHeightDp) }

/** Keep the reference 116dp header on full-size phones. Only a genuinely short safe viewport
 * gets a shorter expanded title band; never subtract the system status bar a second time.
 * Reserve extra space for scaled title text (notably the custom zero-height status brand). */
internal fun rootExpandedHeaderHeight(usableHeight:Dp,scaledTitleSize:Dp):Dp{
    val compactFraction=((680f-usableHeight.value)/160f).coerceIn(0f,1f)
    val base=(116f-16f*compactFraction).dp
    val titleFit=(scaledTitleSize.value*1.25f+30f).dp
    return maxOf(base,titleFit)
}
@Composable private fun BrandTitle(title:String,ink:Color,compact:Boolean,scroll:ScrollBehavior){
    val text=buildAnnotatedString {
        append(title)
        if(title.isNotEmpty())addStyle(SpanStyle(color=ink),0,1)
    }
    val style=if(compact)COUITheme.textStyles.headlineS.copy(
        fontSize=with(LocalDensity.current){TopAppBarDefaults.SmallTitleTextSize.toSp()},
        fontWeight=FontWeight(550)
    ) else COUITheme.textStyles.bodyXL.copy(fontSize=40.sp,fontWeight=FontWeight.SemiBold,
        lineHeight=TextUnit.Unspecified,lineHeightStyle=null)
    val placement=if(compact)Modifier else Modifier.padding(horizontal=24.dp).layout { measurable,constraints ->
        val label=measurable.measure(constraints.copy(minHeight=0))
        val gap=TopAppBarDefaults.LargeTitleBottomPadding.roundToPx()
        layout(label.width,0){
            val range=(-scroll.state.heightOffsetLimit-TopAppBarDefaults.CollapsedHeight.roundToPx()).coerceAtLeast(1f)
            val fraction=(-scroll.state.displayedHeightOffset/range).coerceIn(0f,1f)
            label.placeRelativeWithLayer(0,-label.height-gap){
                transformOrigin=TransformOrigin(if(layoutDirection==LayoutDirection.Rtl)1f else 0f,0f)
                scaleX=1f-.3f*fraction
                scaleY=scaleX
                alpha=1f-fraction
            }
        }
    }
    Text(text,modifier=placement,style=style,color=COUITheme.colorScheme.labelPrimary,
        maxLines=1,softWrap=false,overflow=TextOverflow.Ellipsis)
}

/** API-33+ official COUI material host. Null providers opt into the library's opaque fallback. */
@Composable internal fun CouiPageScaffold(title:String,modifier:Modifier=Modifier,onBack:(()->Unit)?=null,
    wide:Boolean=isWideWindow(),
    topBarSearchState:TopAppBarSearchState?=null,topBarBottomContent:@Composable ()->Unit={},
    topBarActions: @Composable RowScope.() -> Unit = {},
    initialColor:Color?=null,
    bottomBar:@Composable ()->Unit={},hideDock:Boolean=false,snapHeaderOnRelease:Boolean=true,content:@Composable (CouiPageContentScope)->Unit){
    // Near-fitting detail pages must keep a partially collapsed header where the user stops;
    // snapping it open again can cover the last action. All other routes retain native snap.
    val scroll=COUIScrollBehavior(snapAnimationSpec=if(snapHeaderOnRelease)TopAppBarDefaults.SnapAnimationSpec else null)
    val paintedRoute=LocalPaintedRoute.current
    val dockPages=LocalDockPages.current
    val showDock=!hideDock && topBarSearchState?.isActive!=true
    val secondary = onBack != null
    val compact = wide || (secondary && LocalConfiguration.current.screenHeightDp in 1..479)
    val background=COUITheme.colorScheme.backgroundWithCard
    val nav:@Composable ()->Unit={ if(onBack!=null)IconButton(onClick=onBack){
        Icon(COUIIcons.Back,stringResource(R.string.c17_back),tint=COUITheme.colorScheme.labelPrimary)
    } }
    val wallpaper=LocalColorOsWallpaper.current
    val capture=rememberPageBackdrop()
    val barColor = if (capture != null || wallpaper != null) Color.Transparent else background
    val glow: (@Composable BoxScope.() -> Unit)? = if (capture != null) {
        {
            TopAppBarGlow(
                backdrop = capture,
                scrollOffsetPx = { scroll.state.glowScrollOffsetPx },
                isDark = COUITheme.colorScheme.isDark,
                baseColor = background,
                enabled = true,
            )
        }
    } else null
    val material=rememberMaterialBackdropProvider(capture)
    if(paintedRoute!=null && paintedRoute in dockRoutes && dockPages!=null){
        DisposableEffect(dockPages,paintedRoute,showDock,material,capture){
            val presentation=DockPresentation(showDock,if(showDock)material else null,if(showDock)capture else null)
            dockPages[paintedRoute]=presentation
            onDispose{
                if(dockPages[paintedRoute]===presentation)dockPages.remove(paintedRoute)
            }
        }
    }
    val popup=rememberPopupMaterialBlur(capture)
    // Activity owns and consumes system bar/cutout padding. The constraints here therefore
    // represent the actual safe viewport regardless of OS version or cutout height.
    BoxWithConstraints(modifier.fillMaxSize().background(background)){
        val expandedRootHeight=rootExpandedHeaderHeight(maxHeight,with(LocalDensity.current){40.sp.toDp()})
        Scaffold(modifier=Modifier.fillMaxSize(),containerColor=if(wallpaper!=null)Color.Transparent else background,contentWindowInsets=WindowInsets(0,0,0,0),
        topBar={
          // App-bar popup anchors live outside the sampled content layer, but require its providers.
          CompositionLocalProvider(LocalPageBackdrop provides capture,LocalPopupMaterialBlur provides popup,LocalPanelMaterialBlur provides popup){
            val barTitle=if(initialColor==null)title else ""
            if(compact)SmallTopAppBar(title=barTitle,scrollBehavior=scroll,navigationIcon={
                if(initialColor!=null)BrandTitle(title,initialColor,true,scroll) else nav()
            },
                defaultWindowInsetsPadding=false,color=barColor,glow=glow,actions=topBarActions,bottomContent=topBarBottomContent)
            else{
                val home=!secondary
                TopAppBar(title=barTitle,scrollBehavior=scroll,navigationIcon=nav,defaultWindowInsetsPadding=false,
                    color=barColor,glow=glow,expandedHeight=if(home)expandedRootHeight else TopAppBarDefaults.ExpandedHeight,
                    largeTitleFontSize=if(home)40.sp else TopAppBarDefaults.largeTitleFontSize(),
                    titlePadding=if(home)24.dp else Dp.Unspecified,largeTitleBottomMargin=if(home)18.dp else Dp.Unspecified,
                    fadeLargeTitleOnCollapse=true,actions=topBarActions,searchState=topBarSearchState,bottomContent={
                        if(initialColor!=null)BrandTitle(title,initialColor,false,scroll)
                        topBarBottomContent()
                    })
            }
          }
        },bottomBar={CompositionLocalProvider(LocalPageBackdrop provides capture,LocalMaterialBackdrop provides material){bottomBar()}}){padding->
            // Match the native search capsule's visual inset, not its expanded touch target.
            val rootInset=if(!secondary && initialColor==null && topBarSearchState==null)SearchBarDefaults.InsideMargin.height else 0.dp
            val direction=androidx.compose.ui.platform.LocalLayoutDirection.current
            val alignedPadding=PaddingValues(
                start=padding.calculateStartPadding(direction),
                top=padding.calculateTopPadding()+rootInset,
                end=padding.calculateEndPadding(direction),
                bottom=padding.calculateBottomPadding())
            val scope=remember(alignedPadding,scroll){CouiPageContentScope(alignedPadding,scroll)}
            // Record exactly one page layer; the scaffold's bars and overlay host are outside it.
            Box(Modifier.fillMaxSize().then(if(capture!=null)Modifier.layerBackdrop(capture)else Modifier)){
                if(wallpaper!=null){
                    Image(wallpaper.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                    Box(Modifier.fillMaxSize().background(background.copy(alpha=.73f)))
                }
                CompositionLocalProvider(LocalPageBackdrop provides capture,LocalPopupMaterialBlur provides popup,LocalPanelMaterialBlur provides popup){
                    content(scope)
                }
            }
            // The material dialog is hosted by the scaffold, outside the captured layer.
            CompositionLocalProvider(LocalPanelMaterialBlur provides popup){LocalPageConfirmations.current?.Render()}
        }
    }
}
