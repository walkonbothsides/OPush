package com.coloros.mcs
import android.os.Build
import com.coloros.mcs.coloros.LocalCouiBlurEnabled
import io.github.suqi8.coui.kmp.effect.LocalCOUIMaterialEffectEnabled
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import android.view.RoundedCorner
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Presentation only. The existing controller makes and persists every navigation decision. A route
 * key is identity, never a timestamp; new dashboard values do not restart a transition. */
internal data class PageKey(val id:String,val tab:Int,val depth:Int)
internal class PageSlot(val key:PageKey,val parent:String?,val content:@Composable ()->Unit)
internal const val PAGE_DURATION=240
// COUI 17 Activity animation parameters, as published in coui-nav's COUIDefault.
// Keep the existing navigation controller and saveable route identities.
internal const val COUI_SETTINGS_PAGE_DURATION=350
internal const val COUI_SETTINGS_COVERED_SHIFT=.30f
internal val CouiSettingsPageEasing=CubicBezierEasing(.3f,.1f,.3f,1f)
internal fun isCouiSettingsPageMotion(enabled:Boolean,from:PageKey,to:PageKey)=
    enabled && from.tab==3 && to.tab==3 && from.depth!=to.depth
// SeekableTransitionState expects a time fraction. Inverting the tween curve
// keeps the foreground under the finger rather than easing live drag samples.
internal fun couiSettingsSeekFraction(progress:Float):Float {
    val p=progress.coerceIn(0f,1f)
    if(p==0f || p==1f)return p
    var low=0f;var high=1f
    repeat(18){val mid=(low+high)/2f;if(CouiSettingsPageEasing.transform(mid)<p)low=mid else high=mid}
    return (low+high)/2f
}
internal const val PRIMARY_TAB_DURATION=ReleaseUi.MOTION_NAVIGATION_MS
internal val PrimaryTabEasing=CubicBezierEasing(.18f,.65f,.25f,1f)
internal val LocalPaintedRoute=staticCompositionLocalOf<String?>{null}

@Composable internal fun Modifier.pressFeedback(enabled:Boolean=true, pressedScale:Float=.97f):Modifier {
    if(!enabled || !ReleaseUi.motionEnabled(LocalContext.current)) return this
    var pressed by remember { mutableStateOf(false) }
    val scale=animateFloatAsState(if(pressed) pressedScale else 1f,
        tween(if(pressed) 80 else 170, easing=PrimaryTabEasing),label="Press")
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
            pressed=true
            try { waitForUpOrCancellation(pass=PointerEventPass.Initial) }
            finally { pressed=false }
        }
    }.graphicsLayer { scaleX=scale.value;scaleY=scale.value }
}

@Composable internal fun MetricValue(value:String, content:@Composable (String)->Unit) {
    if (!ReleaseUi.motionEnabled(LocalContext.current) || !value.all { it.isDigit() || it=='/' }) {
        content(value)
        return
    }
    AnimatedContent(value, transitionSpec={
        val up=targetState.substringBefore('/').toLongOrNull() ?: 0L
        val old=initialState.substringBefore('/').toLongOrNull() ?: 0L
        val sign=if(up>=old) 1 else -1
        (slideInVertically(tween(210,easing=PrimaryTabEasing)){sign*it/2}+fadeIn(tween(160)))
            .togetherWith(slideOutVertically(tween(160)){-sign*it/2}+fadeOut(tween(120)))
    },label="Metric") { number -> content(number) }
}

@OptIn(ExperimentalTransitionApi::class)
@Composable internal fun MotionPages(slot:PageSlot,onMotion:(Boolean)->Unit={},couiSettingsMotion:Boolean=false,back:()->Unit){
    val tabOffset=with(LocalDensity.current){ReleaseUi.MOTION_TAB_OFFSET_DP.dp.roundToPx()}
    val enabled=ReleaseUi.motionEnabled(LocalContext.current)
    val readingDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val insets=LocalView.current.rootWindowInsets
    val cornerRadius=with(LocalDensity.current){
        val top=if(readingDirection==1)RoundedCorner.POSITION_TOP_LEFT else RoundedCorner.POSITION_TOP_RIGHT
        val bottom=if(readingDirection==1)RoundedCorner.POSITION_BOTTOM_LEFT else RoundedCorner.POSITION_BOTTOM_RIGHT
        maxOf(insets?.getRoundedCorner(top)?.radius?:0,insets?.getRoundedCorner(bottom)?.radius?:0).toDp()
    }
    val state=remember{SeekableTransitionState(slot.key)}
    val transition=rememberTransition(state,label="OPush navigation")
    val save=rememberSaveableStateHolder()
    val cache=remember{mutableMapOf<String,PageSlot>()}
    val scope=rememberCoroutineScope()
    val active by rememberUpdatedState(slot)
    // Retain only the ancestor chain and actively transitioning entries, never arbitrary screens
    // containing editors, a registration identifier or raw logs. No bitmap capture is performed.
    val moving=transition.isRunning || state.currentState!=state.targetState || state.currentState!=slot.key
    SideEffect{onMotion(moving)}
    DisposableEffect(Unit){onDispose{onMotion(false)}}
    val renderingFrom=state.currentState.id
    val renderingTo=state.targetState.id
    SideEffect{cache[slot.key.id]=slot
        val keep=mutableSetOf(slot.key.id,renderingFrom,renderingTo)
        val visited=mutableSetOf<String>()
        var next=slot.parent;while(next!=null && visited.add(next)){keep+=next;next=cache[next]?.parent}
        cache.keys.retainAll(keep)
    }
    LaunchedEffect(slot.key,enabled){
        if(!enabled)state.snapTo(slot.key) else state.animateTo(slot.key)
    }
    val previous=slot.parent?.let(cache::get)
    val latestBack by rememberUpdatedState(back)
    if(Build.VERSION.SDK_INT>=34 && previous!=null){
        PredictiveBackHandler(enabled=slot.key.depth>0){events->
            val original=active.key
            try{
                events.collect{event->if(enabled && active.key==original)
                    state.seekTo(if(isCouiSettingsPageMotion(couiSettingsMotion,original,previous.key))
                        couiSettingsSeekFraction(event.progress) else event.progress.coerceIn(0f,1f),previous.key)}
                if(active.key==original)latestBack()
            }catch(cancel:CancellationException){
                // Cancellation is not navigation. Resume the exact displayed fraction and keep all drafts.
                scope.launch{if(active.key==original)state.animateTo(original)}
                throw cancel
            }
        }
    }
    transition.AnimatedContent(modifier=Modifier.fillMaxSize().clipToBounds(),
        transitionSpec={
            val subpage=targetState.depth!=initialState.depth
            val forward=if(subpage)targetState.depth>initialState.depth else targetState.tab>=initialState.tab
            val direction=if(forward)readingDirection else -readingDirection
            val primary=initialState.depth==0 && targetState.depth==0
            val official=isCouiSettingsPageMotion(couiSettingsMotion,initialState,targetState)
            val duration=if(enabled)when{primary->PRIMARY_TAB_DURATION;official->COUI_SETTINGS_PAGE_DURATION;else->PAGE_DURATION} else 0
            val easing=when{primary->PrimaryTabEasing;official->CouiSettingsPageEasing;else->FastOutSlowInEasing}
            val spec=tween<androidx.compose.ui.unit.IntOffset>(duration,easing=easing)
            val opacity=tween<Float>(duration,easing=easing)
            // The root dock lives outside these layers. For primary tabs, give the
            // incoming screen a shallow directional motion and let the outgoing
            // screen remain opaque underneath it. Two simultaneous 0->1 fades
            // previously exposed a blank background in the middle of each click.
            // SeekableTransitionState still owns all interruption/reversal progress.
            val entering=if(official)slideInHorizontally(spec){width->
                direction*(width*(if(forward)1f else COUI_SETTINGS_COVERED_SHIFT)).roundToInt()
            } else slideInHorizontally(spec){width->
                direction * if(primary) tabOffset else (width * if(forward) .28f else .08f).toInt()
            }+fadeIn(opacity,initialAlpha=if(subpage && !forward).75f else .0f)
            val exiting=if(official)slideOutHorizontally(spec){width->
                -direction*(width*(if(forward)COUI_SETTINGS_COVERED_SHIFT else 1f)).roundToInt()
            } else slideOutHorizontally(spec){width->
                -direction * if(primary) tabOffset/2 else (width * if(forward) .08f else .28f).toInt()
            }+fadeOut(opacity,targetAlpha=if(primary)1f else if(subpage&&forward).75f else .0f)
            (entering togetherWith exiting).apply {
                targetContentZIndex = targetState.depth.toFloat()
            }.using(null)
        },contentKey={it.id}){key->
            val content=if(key==active.key)active else cache[key.id]
            if(content!=null){
                val live=key==active.key
                val primary=state.currentState.depth==0 && state.targetState.depth==0
                val official=isCouiSettingsPageMotion(couiSettingsMotion,state.currentState,state.targetState)
                val movingForeground=key.depth>minOf(state.currentState.depth,state.targetState.depth)
                val effect by this.transition.animateFloat(transitionSpec={
                    tween(if(enabled)when{primary->PRIMARY_TAB_DURATION;official->COUI_SETTINGS_PAGE_DURATION;else->PAGE_DURATION} else 0,
                        easing=when{primary->PrimaryTabEasing;official->CouiSettingsPageEasing;else->FastOutSlowInEasing})
                },label="OPush page scrim"){
                    if(official) {
                        if(!movingForeground && it!=EnterExitState.Visible).5f else 0f
                    }else if(primary || it==EnterExitState.Visible)0f else .065f
                }
                val clipPage=official && movingForeground && cornerRadius>0.dp && moving
                val corner=RoundedCornerShape(topStart=cornerRadius,bottomStart=cornerRadius)
                Box(Modifier.fillMaxSize().then(if(clipPage)Modifier.graphicsLayer{shape=corner;clip=true} else Modifier)
                    .then(if(live)Modifier else Modifier.clearAndSetSemantics{})){
                    save.SaveableStateProvider(key.id){
                        // While both pages are composited, use COUI's documented opaque material,
                        // rather than recording and filtering two live GPU backdrops at once.
                        // Ordinary native materials immediately resume when the same clock settles.
                        CompositionLocalProvider(LocalPaintedRoute provides key.id,
                            LocalCouiBlurEnabled provides (LocalCouiBlurEnabled.current && !moving),
                            LocalCOUIMaterialEffectEnabled provides (LocalCOUIMaterialEffectEnabled.current && !moving)){
                            content.content()
                        }
                    }
                    if(effect>0f)Spacer(Modifier.fillMaxSize().background(Color.Black.copy(alpha=effect)))
                    if(!live)Spacer(Modifier.fillMaxSize().pointerInput(Unit){
                        awaitEachGesture{do{val e=awaitPointerEvent(PointerEventPass.Initial);e.changes.forEach{it.consume()}}while(e.changes.any{it.pressed})}
                    })
                }
            }
        }
}
