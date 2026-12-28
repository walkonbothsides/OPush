package com.coloros.mcs

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import com.coloros.mcs.coloros.*
import io.github.suqi8.coui.kmp.basic.Icon
import io.github.suqi8.coui.kmp.icon.COUIIcons
import io.github.suqi8.coui.kmp.icon.extended.*
import io.github.suqi8.coui.kmp.basic.IconButton
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.basic.FloatingNavigationBarScrim
import io.github.suqi8.coui.kmp.theme.COUITheme
import android.content.Context
import androidx.compose.animation.core.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.layout.Layout
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontFamily
import io.github.suqi8.coui.kmp.utils.rememberCOUIFlingBehavior
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.time.LocalDate
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import java.util.function.Consumer
import java.util.function.IntConsumer
import java.util.function.Function
import kotlinx.coroutines.launch

private val logDatePattern = DateTimeFormatter.ofPattern("MM-dd", java.util.Locale.ROOT)

@Composable
private fun LogDayHeader(stamp: String, today: LocalDate) {
    val day = remember(stamp) { runCatching { MonthDay.parse(stamp, logDatePattern) }.getOrNull() }
    val relative = when (day) {
        MonthDay.from(today) -> stringResource(R.string.c17_log_today)
        MonthDay.from(today.minusDays(1)) -> stringResource(R.string.c17_log_yesterday)
        else -> null
    }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val format = remember(locale) {
        DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd"), locale)
    }
    ConsoleText(relative ?: day?.format(format) ?: stamp, 15,
        Modifier.fillMaxWidth().semantics { heading() }.padding(horizontal = 6.dp, vertical = 8.dp),
        weight = FontWeight.Medium)
}

@Composable
private fun rememberPastFirstPage(state: LazyListState): Boolean {
    var past by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state) {
        var boundaryIndex = -1
        var boundaryOffset = 0
        var height = 0
        snapshotFlow { state.layoutInfo }.collect { layout ->
            val items = layout.visibleItemsInfo
            val first = items.firstOrNull()
            if (first == null) {
                past = false
                return@collect
            }
            val viewport = layout.viewportSize.height
            if (viewport <= 0) return@collect
            if (first.index == 0 || height != viewport || boundaryIndex < 0) {
                height = viewport
                val edge = viewport + if (first.index == 0) first.offset else 0
                val boundary = items.last { it.offset < edge }
                boundaryIndex = boundary.index - first.index
                boundaryOffset = edge - boundary.offset
            }
            past = first.index > boundaryIndex ||
                (first.index == boundaryIndex && -first.offset >= boundaryOffset)
        }
    }
    return past
}

internal class ConsoleLogs(
    context:Context, initialDiagnostic:Boolean, initialFilter:Int, initialQuery:String,
    val initialIndex:Int,val initialOffset:Int, val expanded:MutableSet<String>,
    val section:Consumer<Boolean>,val select: IntConsumer,val copy:Consumer<ReleaseLogEvent>,
    val label:Function<String,String>
) {
    private var diagnostic by mutableStateOf(initialDiagnostic)
    private var filter by mutableIntStateOf(initialFilter)
    private var query by mutableStateOf(initialQuery)
    private var live by mutableStateOf(emptyList<ReleaseLogEvent>())
    private var today by mutableStateOf(LocalDate.now())
    private var groups by mutableStateOf(emptyList<ReleaseLogs.DiagnosticGroup>())
    private var scrollRequest by mutableIntStateOf(0)
    var lastIndex = initialIndex
        private set
    var lastOffset = initialOffset
        private set
    fun search(text:String){if(query!=text){query=text;scrollRequest++}}
    fun showSection(diag:Boolean){if(diagnostic!=diag){diagnostic=diag;section.accept(diag)}}
    fun update(events:List<ReleaseLogEvent>,sections:List<ReleaseLogs.DiagnosticGroup>){
        today = LocalDate.now()
        live=events;groups=sections
    }
    fun reset(){scrollRequest++}
    val view=consoleView(context){Body(false)}
    @Composable fun ColorOsPage(menu:IntConsumer,onQuery:Consumer<String>,bottom:@Composable ()->Unit){
        var active by rememberSaveable{mutableStateOf(query.isNotEmpty())}
        val timelineState = rememberLazyListState(initialIndex, initialOffset.coerceAtLeast(0))
        val pastFirstPage = rememberPastFirstPage(timelineState)
        val motion = ReleaseUi.motionEnabled(LocalContext.current)
        val actions = rememberCoroutineScope()
        val focus=LocalFocusManager.current
        val keyboard=LocalSoftwareKeyboardController.current
        val close={focus.clearFocus();keyboard?.hide();active=false;onQuery.accept("");Unit}
        BackHandler(active){close()}
        CouiPageScaffold(title=stringResource(R.string.c17_logs),
            hideDock=active,bottomBar={if(!active)bottom()}){scope->
            Box(Modifier.fillMaxSize()){
                Box(Modifier.couiPageScroll(scope).padding(scope.contentPadding).padding(horizontal=16.dp)){
                    Body(true,state=timelineState,bottomClearance=if(active)0.dp else 68.dp,searchContent={
                        val duration=if(ReleaseUi.motionEnabled(LocalContext.current))180 else 0
                        AnimatedVisibility(active,enter=expandVertically(tween(duration),expandFrom=Alignment.Top)+fadeIn(tween(duration)),
                            exit=shrinkVertically(tween(duration),shrinkTowards=Alignment.Top)+fadeOut(tween(duration/2))){
                            InlineSearch(query,onQuery::accept,close)
                        }
                    },beforeDiagnostic={if(active)close()})
                }
                if(!active){
                    FloatingNavigationBarScrim(Modifier.align(Alignment.BottomCenter))
                    val shape=RoundedCornerShape(28.dp)
                    val surface=COUITheme.colorScheme.surfaceContainerHighest.copy(alpha=1f)
                    Row(Modifier.align(Alignment.BottomEnd)
                        .padding(end=20.dp,bottom=scope.contentPadding.calculateBottomPadding()+10.dp)
                        .testTag("coui-log-floating-tools")
                        .shadow(6.dp,shape,clip=false)
                        .background(surface,shape)
                        .border(0.5.dp,COUITheme.colorScheme.labelSecondary.copy(alpha=.14f),shape)
                        .clip(shape).padding(horizontal=4.dp,vertical=2.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        val divider = Modifier.width(1.dp).height(20.dp)
                            .background(COUITheme.colorScheme.labelSecondary.copy(alpha=.18f))
                        val tint = COUITheme.colorScheme.labelPrimary
                        val duration = if (motion) 190 else 0
                        AnimatedVisibility(visible = !diagnostic && pastFirstPage,
                            enter = expandHorizontally(tween(duration), expandFrom = Alignment.End) + fadeIn(tween(duration)),
                            exit = shrinkHorizontally(tween(duration), shrinkTowards = Alignment.End) + fadeOut(tween(duration))) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = {
                                    actions.launch {
                                        if (motion) timelineState.animateScrollToItem(0)
                                        reset()
                                    }
                                }) {
                                    val description = stringResource(R.string.c17_log_top)
                                    Canvas(Modifier.size(22.dp).semantics { contentDescription = description }) {
                                        val unit = size.width / 24f
                                        fun line(startX: Float, startY: Float, endX: Float, endY: Float) {
                                            drawLine(tint, Offset(startX, startY) * unit, Offset(endX, endY) * unit,
                                                1.9f * unit, StrokeCap.Round)
                                        }
                                        line(5f, 4f, 19f, 4f)
                                        line(5f, 14f, 12f, 7f)
                                        line(12f, 7f, 19f, 14f)
                                        line(12f, 7f, 12f, 21f)
                                    }
                                }
                                Spacer(divider)
                            }
                        }
                        IconButton(onClick={showSection(false);active=true}){
                            Icon(COUIIcons.Search,stringResource(R.string.c17_search_log),
                                tint=COUITheme.colorScheme.labelPrimary)
                        }
                        Spacer(divider)
                        ConsoleLogMoreMenu(menu)
                    }
                }
            }
        }
    }

    @Composable private fun InlineSearch(value:String,change:(String)->Unit,close:()->Unit){
        val request=remember{FocusRequester()}
        val keyboard=LocalSoftwareKeyboardController.current
        val style=COUITheme.textStyles.bodyM.copy(color=COUITheme.colorScheme.labelPrimary)
        Row(Modifier.fillMaxWidth().testTag("coui-log-inline-search").padding(top=8.dp,bottom=2.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Row(Modifier.weight(1f).heightIn(min=48.dp).clip(RoundedCornerShape(24.dp))
                .background(COUITheme.colorScheme.secondaryVariant).padding(horizontal=12.dp),
                verticalAlignment=Alignment.CenterVertically){
                Icon(COUIIcons.Search,null,modifier=Modifier.size(18.dp),tint=COUITheme.colorScheme.labelSecondary)
                Spacer(Modifier.width(8.dp))
                BasicTextField(value,change,Modifier.weight(1f).focusRequester(request)
                    .semantics{contentDescription="搜索事件、应用或包名"},singleLine=true,
                    textStyle=style,cursorBrush=SolidColor(accent),
                    keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
                    decorationBox={field->Box{if(value.isEmpty())Text("搜索事件、应用或包名",
                        style=style,color=COUITheme.colorScheme.labelSecondary,maxLines=1,
                        overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis);field()}})
                if(value.isNotEmpty())Box(Modifier.size(40.dp).clip(CircleShape)
                    .clickable(role=Role.Button){change("")}
                    .semantics{contentDescription="清空搜索"},contentAlignment=Alignment.Center){
                    Text("×",style=COUITheme.textStyles.bodyL,color=COUITheme.colorScheme.labelSecondary)
                }
            }
            Box(Modifier.heightIn(min=48.dp).clip(RoundedCornerShape(14.dp)).clickable(role=Role.Button,onClick=close)
                .padding(horizontal=8.dp),contentAlignment=Alignment.Center){
                Text(stringResource(R.string.c17_cancel),style=COUITheme.textStyles.bodyM,color=accent)
            }
        }
        LaunchedEffect(Unit){request.requestFocus();keyboard?.show()}
    }
    @Composable
    @OptIn(ExperimentalLayoutApi::class)
    private fun TimelineEvent(
        native: Boolean,
        event: ReleaseLogEvent,
        first: Boolean,
        last: Boolean,
        expanded: Boolean,
        toggle: () -> Unit
    ) {
        val category = if (native) event.category() else 0
        val tone = when {
            event.failed() -> colorResource(R.color.opush_negative)
            event.heartbeat() -> muted
            category == 1 -> accent
            category == 2 -> Color(if (COUITheme.colorScheme.isDark) 0xFFBB92FF else 0xFF8757D8)
            event.success() || category == 3 -> colorResource(R.color.opush_positive)
            else -> accent
        }
        val track = muted.copy(alpha = if (native) .25f else .42f)
        val timeWidth = with(LocalDensity.current) { (if (native) 58.sp else 54.sp).toDp() }
        val axis = if (native) 11.5.dp else 12.dp + timeWidth + 12.5.dp
        val owner = label.apply(event.app())
        val quiet = native && event.heartbeat()
        val titleColor = when {
            event.failed() -> tone
            quiet -> muted
            else -> ink
        }
        val timestamp: @Composable () -> Unit = {
            BasicText(event.time(), Modifier.width(timeWidth),
                style = if (native) TextStyle(color = muted, fontFamily = consoleSans, fontSize = 12.sp,
                    fontFeatureSettings = "tnum", textAlign = androidx.compose.ui.text.style.TextAlign.End)
                else TextStyle(color = muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp), maxLines = 1)
        }
        Row(
            Modifier.fillMaxWidth().drawBehind {
                val center = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - axis.toPx() else axis.toPx(), size.height / 2)
                val gap = Offset(0f, (if (native) 6.dp else 3.5.dp).toPx())
                if (!first) drawLine(track, center.copy(y = 0f), center - gap, 1.dp.toPx())
                if (!last) drawLine(track, center + gap, center.copy(y = size.height), 1.dp.toPx())
                if (quiet) drawCircle(tone, 2.75.dp.toPx(), center, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                else drawCircle(tone, 3.5.dp.toPx(), center)
            }.clip(RoundedCornerShape(15.dp)).combinedClickable(
                role = Role.Button, onClick = toggle, onLongClickLabel = "复制日志",
                onLongClick = { copy.accept(event) }
            ).heightIn(min = if (native) 48.dp else 51.dp)
                .padding(start = if (native) 28.dp else 12.dp, end = if (native) 4.dp else 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (native) {
                FlowRow(Modifier.weight(1f).padding(end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(event.title(), modifier = Modifier.weight(1f, fill = false), color = titleColor, fontFamily = consoleSans,
                            fontSize = 15.sp, lineHeight = 21.sp, maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            fontWeight = if (quiet) FontWeight.Normal else FontWeight.Medium)
                        if (event.count() > 1) {
                            ConsoleText("×${event.count()}", 11, Modifier
                                .background(COUITheme.colorScheme.secondaryVariant, RoundedCornerShape(6.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp), muted)
                        }
                    }
                    if (owner.isNotBlank()) {
                        Text(owner, modifier = Modifier.align(Alignment.CenterVertically), fontFamily = consoleSans,
                            color = muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
                timestamp()
            } else {
                timestamp()
                Spacer(Modifier.width(28.dp))
                val source = if (event.count() > 1) "× ${event.count()}" else owner
                if (source.isEmpty()) {
                    ConsoleText(event.title(), 14, Modifier.weight(1f), titleColor, FontWeight.Medium, lines = 2)
                } else {
                    AdaptivePair(Modifier.weight(1f), {
                        ConsoleText(event.title(), 14, color = titleColor, weight = FontWeight.Medium, lines = 2)
                    }, {
                        ConsoleText(source, 12, color = muted, lines = 2)
                    })
                }
            }
            DisclosureArrow(expanded)
        }
        val duration = if (ReleaseUi.motionEnabled(LocalContext.current)) 200 else 0
        AnimatedVisibility(expanded,
            enter = expandVertically(tween(duration, easing = PrimaryTabEasing), expandFrom = Alignment.Top) +
                fadeIn(tween(duration)),
            exit = shrinkVertically(tween(duration, easing = PrimaryTabEasing), shrinkTowards = Alignment.Top) +
                fadeOut(tween(duration / 2))) {
            val fill = if (coui) COUITheme.colorScheme.secondaryVariant else colorResource(R.color.opush_stone_sunk)
            Column(Modifier.fillMaxWidth().drawBehind {
                val axisX = if (layoutDirection == LayoutDirection.Rtl) size.width - axis.toPx() else axis.toPx()
                if (!last) drawLine(track, Offset(axisX, 0f), Offset(axisX, size.height), 1.dp.toPx())
            }.padding(start = if (native) 28.dp else 100.dp, end = if (native) 4.dp else 12.dp, bottom = 8.dp)
                .background(fill, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                SelectionContainer {
                    BasicText(event.raw(), modifier = Modifier.testTag("log-expanded-detail"), style = TextStyle(color = ink, fontFamily = if (native) consoleSans else FontFamily.Monospace,
                        fontSize = 12.sp, lineHeight = 17.sp))
                }
            }
        }
    }

    @Composable private fun DisclosureArrow(expanded: Boolean) {
        val angle = animateFloatAsState(if (expanded) 180f else 0f,
            if (ReleaseUi.motionEnabled(LocalContext.current)) tween(200, easing = PrimaryTabEasing) else snap(),
            label = "Disclosure")
        Image(painterResource(R.drawable.ic_expand_more), null,
            Modifier.padding(start = 6.dp).size(18.dp).graphicsLayer { rotationZ = angle.value },
            colorFilter = ColorFilter.tint(muted))
    }

    @Composable private fun DiagnosticField(name: String, value: String, forceStack: Boolean) {
        AdaptivePair(Modifier.fillMaxWidth().padding(vertical = if (coui) 5.dp else 7.dp), {
            ConsoleText(name, if (coui) 13 else 12, color = muted,
                weight = if (coui) FontWeight.Normal else FontWeight.Medium)
        }, {
            ConsoleText(value, 13)
        }, diagnostic = true, forceStack = forceStack || value.contains('\n'))
    }

    @Composable private fun AdaptivePair(
        modifier: Modifier,
        leading: @Composable () -> Unit,
        trailing: @Composable () -> Unit,
        diagnostic: Boolean = false,
        forceStack: Boolean = false
    ) {
        Layout(content = { leading(); trailing() }, modifier = modifier) { children, constraints ->
            val width = constraints.maxWidth
            val gap = 12.dp.roundToPx()
            val leadingWidth = children[0].maxIntrinsicWidth(Constraints.Infinity)
            val trailingWidth = children[1].maxIntrinsicWidth(Constraints.Infinity)
            val stacked = forceStack || if (diagnostic) {
                leadingWidth > width * .38f || trailingWidth > width * .62f - gap
            } else leadingWidth + trailingWidth + gap > width
            val loose = constraints.copy(minWidth = 0)
            val key = children[0].measure(loose)
            val detail = children[1].measure(loose)
            val offset = if (stacked) key.height + 3.dp.roundToPx() else 0
            layout(width, maxOf(key.height, offset + detail.height)) {
                key.placeRelative(0, 0)
                detail.placeRelative(if (stacked) 0 else width - detail.width,
                    if (stacked || diagnostic) offset else (key.height - detail.height).coerceAtLeast(0) / 2)
            }
        }
    }

    @Composable private fun DiagnosticCard(group: ReleaseLogs.DiagnosticGroup) {
        val primary = group.primary()
        val classic = !coui
        val visibility = remember(group.title()) { MutableTransitionState(primary || expanded.contains(group.title())) }
        val isOpen = visibility.targetState
        val duration = if (ReleaseUi.motionEnabled(LocalContext.current)) 200 else 0
        val requester = remember { BringIntoViewRequester() }
        var reveal by remember { mutableStateOf(false) }
        LaunchedEffect(reveal, visibility.isIdle) {
            if (reveal && visibility.isIdle && visibility.currentState) {
                withFrameNanos { }
                requester.bringIntoView()
                reveal = false
            }
        }
        val fullPress = !classic && !primary
        val inset = PaddingValues(start = 16.dp, end = 16.dp, top = if (primary) 14.dp else 8.dp,
            bottom = if (!primary) 8.dp else if (classic) 12.dp else 14.dp)
        ConsoleCard(Modifier.fillMaxWidth().bringIntoViewRequester(requester).testTag("log_diagnostic_group:" + group.title()),
            padding = if (fullPress) PaddingValues(0.dp) else inset) {
            val toggle = {
                val opening = !visibility.targetState
                visibility.targetState = opening
                reveal = opening
                if (opening) expanded.add(group.title()) else expanded.remove(group.title())
                Unit
            }
            val header = when {
                primary -> Modifier
                classic -> Modifier.clickable(role = Role.Button, onClick = toggle)
                else -> {
                    val source = remember { MutableInteractionSource() }
                    val pressed by source.collectIsPressedAsState()
                    val opacity by animateFloatAsState(if (pressed) .04f else 0f,
                        if (ReleaseUi.motionEnabled(LocalContext.current)) tween(if (pressed) 85 else 110,
                            easing = LinearOutSlowInEasing) else snap(), label = "diagnosticPress")
                    Modifier.background(ink.copy(alpha = opacity))
                        .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = toggle)
                        .padding(inset)
                }
            }
            Row(Modifier.fillMaxWidth().then(header).heightIn(min = if (classic && primary) 0.dp else 54.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    ConsoleText(group.title(), if (primary) 13 else 16, Modifier.semantics { heading() }, color = if (primary) muted else ink,
                        weight = if (primary) FontWeight.Medium else FontWeight.Bold)
                    Spacer(Modifier.height(if (classic && primary) 5.dp else 4.dp))
                    ConsoleText(group.summary(), if (primary) 21 else 13, color = Color(group.tone()),
                        weight = if (primary) FontWeight.Bold else FontWeight.Normal)
                }
                if (!primary) DisclosureArrow(isOpen)
            }
            AnimatedVisibility(
                visibleState = visibility,
                enter = expandVertically(tween(duration, easing = PrimaryTabEasing), expandFrom = Alignment.Top) +
                    fadeIn(tween(duration)),
                exit = shrinkVertically(tween(duration, easing = PrimaryTabEasing), shrinkTowards = Alignment.Top) +
                    fadeOut(tween(duration / 2)),
                label = "DiagnosticDetails"
            ) {
                DiagnosticDetails(group, classic, fullPress)
            }
        }
    }

    @Composable private fun DiagnosticDetails(group: ReleaseLogs.DiagnosticGroup, classic: Boolean, fullPress: Boolean) {
        Column(if (fullPress) Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp) else Modifier) {
            if (!fullPress) Spacer(Modifier.height(8.dp))
            if (classic) ConsoleDivider()
            else Spacer(Modifier.fillMaxWidth().height(1.dp).background(muted.copy(alpha = .16f)))
            Spacer(Modifier.height(if (classic) 3.dp else 8.dp))
            group.lines().forEachIndexed { index, line ->
                if (line.group()) {
                    if (classic && index > 0) {
                        Spacer(Modifier.height(8.dp))
                        ConsoleDivider()
                        Spacer(Modifier.height(10.dp))
                    }
                    val padding = if (classic) PaddingValues(top = 5.dp, bottom = 4.dp) else PaddingValues(vertical = 6.dp)
                    ConsoleText(line.label(), if (classic) 13 else 14, Modifier.padding(padding).semantics { heading() },
                        weight = if (classic) FontWeight.Medium else FontWeight.Bold)
                } else DiagnosticField(line.label(), line.value(), line.stack())
            }
        }
    }

    @Composable private fun Body(native:Boolean,bottomClearance:Dp=0.dp,
        state: LazyListState = rememberLazyListState(initialIndex,initialOffset.coerceAtLeast(0)),
        searchContent:@Composable ()->Unit={},beforeDiagnostic:()->Unit={}){
        val enabled=ReleaseUi.motionEnabled(LocalContext.current)
        val filterPosition = animateFloatAsState(filter.toFloat(),
            if (enabled) tween(210, easing = PrimaryTabEasing) else snap(), label = "Log filter")
        val resultsAlpha = remember { Animatable(1f) }
        var displayedFilter by remember { mutableIntStateOf(filter) }
        val p by animateFloatAsState(if(diagnostic)1f else 0f,
            if(enabled)tween(ReleaseUi.MOTION_CONTENT_MS,easing=CubicBezierEasing(.18f,.65f,.25f,1f)) else snap(),label="logDeck")
        val diagnosticState=rememberLazyListState()
        val moving=p!=(if(diagnostic)1f else 0f)
        val scope=rememberCoroutineScope()
        var presented by remember { mutableStateOf(live) }
        var opened by remember {mutableStateOf<ReleaseLogEvent?>(null)}
        var pending by remember{mutableStateOf(false)}
        val q=query
        val backAtTop by remember(state) { derivedStateOf { !state.canScrollBackward && !state.isScrollInProgress } }
        LaunchedEffect(live,moving,native && backAtTop,native && opened == null) {
            if(moving)return@LaunchedEffect
            if(live.isEmpty()|| (state.firstVisibleItemIndex==0 && state.firstVisibleItemScrollOffset==0 && opened==null)) {
                presented=live;pending=false
            } else if(!native && presented!=live) pending=true
        }
        LaunchedEffect(scrollRequest){if(scrollRequest>0){opened=null;presented=live;pending=false;state.scrollToItem(0)}}
        LaunchedEffect(state){snapshotFlow{state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset}.collect{
            lastIndex=it.first;lastOffset=it.second
        }}
        LaunchedEffect(filter, enabled) {
            if (displayedFilter != filter) {
                if (native) {
                    if (enabled) resultsAlpha.animateTo(0f, tween(80, easing = FastOutLinearInEasing))
                    opened = null
                    presented = live
                    pending = false
                    state.requestScrollToItem(0)
                } else if (enabled) resultsAlpha.snapTo(.55f)
                displayedFilter = filter
            }
            if (enabled && resultsAlpha.value < 1f) {
                resultsAlpha.animateTo(1f, tween(if (native) 130 else 160, easing = PrimaryTabEasing))
            } else resultsAlpha.snapTo(1f)
        }
        val visibleFilter = if (native) displayedFilter else filter
        val shown=remember(presented,visibleFilter,q){presented.filter{it.matches(visibleFilter,q,if(q.isEmpty())"" else label.apply(it.app()))}}
        var shownGroups by remember{mutableStateOf(groups)}
        LaunchedEffect(groups,moving){if(!moving)shownGroups=groups}
        Column(Modifier.fillMaxSize()){
            val activeText = if (native) COUITheme.colorScheme.backgroundWithCard else colorResource(R.color.opush_surface)
            val inactiveText = if (native) muted else colorResource(R.color.opush_ink_soft)

            BoxWithConstraints(Modifier.fillMaxWidth().then(if(native)Modifier.testTag("coui-root-log-tabs") else Modifier).height(if (native) 48.dp else 52.dp).clip(RoundedCornerShape(22.dp))
                .background(if (native) COUITheme.colorScheme.secondaryVariant else colorResource(R.color.opush_active)).padding(4.dp)){
                val half = maxWidth/2
                val tabShape = RoundedCornerShape(18.dp)
                val presses = remember { List(2) { MutableInteractionSource() } }
                Row(Modifier.fillMaxSize()) {
                    presses.forEachIndexed { index, source ->
                        val pressed by source.collectIsPressedAsState()
                        val highlight = pressed && !moving && diagnostic != (index == 1)
                        val opacity by animateFloatAsState(
                            targetValue = if (highlight) .04f else 0f,
                            animationSpec = if (enabled) tween(if (highlight) 85 else 110,
                                easing = LinearOutSlowInEasing) else snap(),
                            label = "logTabPress"
                        )
                        Spacer(Modifier.weight(1f).fillMaxHeight().background(ink.copy(alpha = opacity), tabShape))
                    }
                }
                Spacer(Modifier.offset(x=half*p).testTag("log_deck_pill").width(half).fillMaxHeight().background(
                    if (native) COUITheme.colorScheme.surfaceContainerHighest else ink, tabShape))
                Row(Modifier.fillMaxSize().selectableGroup()){
                    listOf("运行日志","诊断信息").forEachIndexed{i,name->
                        val selected = diagnostic == (i == 1)
                        Box(Modifier.fillMaxHeight().weight(1f).clip(tabShape)
                            .selectable(selected, interactionSource=presses[i], indication=null,
                                role=Role.Tab, onClick={if(i==1)beforeDiagnostic();showSection(i==1)}),
                            contentAlignment=Alignment.Center){
                            ConsoleText(name, if (native) 15 else 12,
                                color = if (selected) { if (native) ink else activeText } else inactiveText,
                                weight = if (!native || selected) FontWeight.Medium else FontWeight.Normal)
                        }
                    }
                }
            }
            searchContent()
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clipToBounds().testTag("log_deck").pointerInput(moving){
                if(moving)awaitPointerEventScope{
                    while(true)awaitPointerEvent(PointerEventPass.Initial).changes.forEach{it.consume()}
                }
            }){
                val width = maxWidth
                // One animated fraction drives the pill, both panes and their relative positions.
                if(p<1f)Column(Modifier.fillMaxSize().offset(x=-(width*p))
                    .then(if(diagnostic)Modifier.clearAndSetSemantics{testTag="log_timeline"} else Modifier.testTag("log_timeline"))){
                    val options = listOf("全部", "推送", "注册", "连接", "异常")
                    val fill = if (native) COUITheme.colorScheme.secondaryVariant else colorResource(R.color.opush_stone_mid)
                    val edge = colorResource(R.color.opush_stone_edge)
                    val foreground = ink
                    val filterGap = if (native) 12.dp else 14.dp
                    Row(Modifier.fillMaxWidth().padding(vertical = filterGap)
                        .then(if (native) Modifier.testTag("coui-log-filter-row") else Modifier)
                        .selectableGroup().drawBehind {
                        val gap = 6.dp.toPx()
                        val stride = (size.width + gap) / options.size
                        val chip = Size((stride - gap).coerceAtLeast(0f), size.height)
                        val corner = CornerRadius(size.height / 2)
                        options.indices.forEach { index ->
                            drawRoundRect(fill, Offset(index * stride, 0f), chip, corner)
                            if (!native) drawRoundRect(edge, Offset(index * stride, 0f), chip, corner,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                        }
                        val position = if (layoutDirection == LayoutDirection.Rtl)
                            options.lastIndex - filterPosition.value else filterPosition.value
                        drawRoundRect(foreground, Offset(position * stride, 0f), chip, corner)
                    },
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        options.forEachIndexed { index, name ->
                            val selected = filter == index
                            Box(Modifier.weight(1f).clip(CircleShape)
                                .selectable(selected, role = Role.RadioButton) {
                                    if (!selected) { filter = index; select.accept(index); if (!native) scrollRequest++ }
                                }.heightIn(min = 36.dp).padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                ConsoleText(name, 13, color = if (kotlin.math.abs(index - filterPosition.value) < .5f) activeText
                                    else if (native) foreground else inactiveText,
                                    weight = if (selected) FontWeight.Medium else FontWeight.Normal)
                            }
                        }
                    }
                    val latest: () -> Unit = {
                        presented = live
                        pending = false
                        opened = null
                        scope.launch { state.scrollToItem(0) }
                    }
                    val timeline: @Composable () -> Unit = {
                        val results = if (native) Modifier.fillMaxSize()
                            else Modifier.fillMaxSize().graphicsLayer { alpha = resultsAlpha.value }
                        if(shown.isEmpty())Box(results,contentAlignment=Alignment.Center){
                            ConsoleText(if(live.isEmpty())"暂无运行日志" else "没有匹配的日志",13,color=muted)
                        } else LazyColumn(
                            state = state,
                            modifier = results.clip(RoundedCornerShape(22.dp)).testTag("log_timeline_list"),
                            contentPadding = PaddingValues(bottom=bottomClearance),
                            flingBehavior = if (native) rememberCOUIFlingBehavior() else androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior()
                        ) {
                            itemsIndexed(shown) { index, event ->
                                val first = index == 0 || (native && shown[index - 1].date() != event.date())
                                val last = index == shown.lastIndex || (native && shown[index + 1].date() != event.date())
                                val toggle = {
                                    opened = if (opened == event) null else event
                                }
                                if (native) {
                                    val top = if (first) 18.dp else 0.dp
                                    val bottom = if (last) 18.dp else 0.dp
                                    val shape = RoundedCornerShape(top, top, bottom, bottom)
                                    Column(Modifier.fillMaxWidth()
                                        .padding(top = if (first && index > 0) 12.dp else 0.dp)
                                        .background(COUITheme.colorScheme.surfaceContainerHighest, shape)
                                        .then(if (index == 0) Modifier.testTag("coui-log-first-card") else Modifier)
                                        .padding(horizontal = 8.dp)
                                        .padding(top = if (first) 6.dp else 0.dp, bottom = if (last) 8.dp else 0.dp)) {
                                        if (first && event.date().isNotBlank()) LogDayHeader(event.date(), today)
                                        TimelineEvent(true, event, first, last, opened == event, toggle)
                                    }
                                } else TimelineEvent(false, event, first, last, opened == event, toggle)
                            }
                        }
                    }
                    if (native) Column(Modifier.fillMaxSize().graphicsLayer { alpha = resultsAlpha.value }) {
                        key(displayedFilter) { timeline() }
                    }
                    else ConsoleCard(Modifier.fillMaxSize(), padding = PaddingValues(0.dp)) {
                        Box(Modifier.fillMaxSize()) {
                            timeline()
                            val scrolled by remember { derivedStateOf { state.firstVisibleItemIndex > 0 } }
                            if (pending || (shown.isNotEmpty() && scrolled)) {
                                Box(Modifier.align(Alignment.BottomEnd).padding(12.dp).size(44.dp)
                                    .shadow(3.dp, CircleShape).background(colorResource(R.color.opush_active), CircleShape)
                                    .clip(CircleShape).clickable(role = Role.Button, onClick = latest)
                                    .semantics { contentDescription = "返回最新" }, contentAlignment = Alignment.Center) {
                                    ConsoleText("↑", 20)
                                }
                            }
                        }
                    }
                }
                val diagnosticGap = if (native) 10.dp else 12.dp
                if(p>0f)LazyColumn(Modifier.fillMaxSize().offset(x=width*(1f-p))
                    .then(if(!diagnostic)Modifier.clearAndSetSemantics{testTag="log_diagnostics"} else Modifier.testTag("log_diagnostics")),state=diagnosticState,
                    verticalArrangement=Arrangement.spacedBy(diagnosticGap),contentPadding=PaddingValues(top=diagnosticGap,bottom=diagnosticGap+bottomClearance)){
                    items(shownGroups, key = { it.title() }) { group -> DiagnosticCard(group) }
                }
            }
        }
    }
}
