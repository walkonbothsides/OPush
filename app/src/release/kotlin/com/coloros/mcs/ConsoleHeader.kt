package com.coloros.mcs

import android.content.Context
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.*
import io.github.suqi8.coui.kmp.basic.SmallTopAppBar
import java.util.function.Consumer

internal class ConsoleHeader(context:Context,private val back:Runnable,private val menu:Runnable,
        private val startSearch:Runnable,private val onQuery:Consumer<String>){
    private var pageTitle by mutableStateOf("OPush")
    private var detail by mutableStateOf(false)
    private var logs by mutableStateOf(false)
    private var isStatus by mutableStateOf(true)
    private var statusText by mutableStateOf("")
    private var tone by mutableIntStateOf(context.getColor(R.color.opush_faint))
    private var searching by mutableStateOf(false)
    private var query by mutableStateOf("")
    fun setPage(title:String,subpage:Boolean,logHome:Boolean,status:Boolean){
        pageTitle=title;detail=subpage;logs=logHome;isStatus=status
    }
    fun isSubpage()=detail
    fun setStatus(text:String,color:Int){statusText=text;tone=color}
    fun closeSearch():Boolean {
        if(!searching) return false
        searching=false;query="";onQuery.accept("");return true
    }
    val view=consoleView(context){
        val v=LocalView.current
        val keyboard=LocalSoftwareKeyboardController.current
        if(searching && logs){
            val request=remember{FocusRequester()}
            Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=18.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                Box(Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(colorResource(R.color.opush_active)).padding(12.dp)){
                    BasicTextField(query,{query=it;onQuery.accept(it.trim())},Modifier.fillMaxWidth().focusRequester(request).semantics{contentDescription="搜索事件、应用或包名"},
                        textStyle=TextStyle(color=ink,fontFamily=consoleSans,fontSize=15.sp),singleLine=true,cursorBrush=SolidColor(accent),
                        decorationBox={field->Box{if(query.isEmpty())ConsoleText("搜索事件、应用或包名",15,color=muted);field()}})
                }
                Box(Modifier.clickable(role=Role.Button){keyboard?.hide();closeSearch()}.heightIn(min=48.dp).padding(8.dp),contentAlignment=Alignment.Center){ConsoleText("取消",15)}
            }
            LaunchedEffect(Unit){request.requestFocus();keyboard?.show()}
        } else {
            val backAction:@Composable ()->Unit={if(detail)HeaderIcon("返回",R.drawable.ic_arrow_back){back.run()}}
            val actions:@Composable RowScope.()->Unit={
                if(logs){HeaderIcon("搜索",R.drawable.ic_log_search){startSearch.run();searching=true}
                    HeaderIcon("更多",R.drawable.ic_log_more){menu.run()}}
            }
            if(coui) SmallTopAppBar(title=pageTitle,subtitle=if(detail)"" else statusText,
                defaultWindowInsetsPadding=false,color=Color.Transparent,showDivider=false,
                navigationIcon=backAction,actions=actions)
            else Row(Modifier.fillMaxWidth().padding(start=22.dp,end=16.dp,top=18.dp,bottom=10.dp),verticalAlignment=Alignment.CenterVertically){
                backAction()
                Column(Modifier.weight(1f).padding(start=10.dp)){
                    val statusInk=Color(tone)
                    val text=buildAnnotatedString{if(isStatus && pageTitle.startsWith("O")){
                        withStyle(SpanStyle(color=statusInk)){append("O")};append(pageTitle.drop(1))
                    }else append(pageTitle)}
                    // Reserve the same scalable single-line boxes on every root page. Geist
                    // falls back to CJK fonts with different ascent/descent; natural intrinsic
                    // heights alone make the body jump as Latin/CJK text changes. These are
                    // minima, not fixed heights, so large fonts and wrapped lines remain visible.
                    val density=LocalDensity.current
                    val untrimmed=LineHeightStyle(LineHeightStyle.Alignment.Center,LineHeightStyle.Trim.None)
                    val titleStyle=TextStyle(color=ink,fontSize=30.sp,fontFamily=consoleSans,
                        fontWeight=FontWeight.Bold,letterSpacing=(-1.05f).sp,lineHeight=36.sp,lineHeightStyle=untrimmed)
                    val subtitleStyle=TextStyle(color=muted,fontFamily=consoleSans,
                        fontSize=12.sp,lineHeight=15.6.sp,lineHeightStyle=untrimmed)
                    // OPush is now Latin-only; reserve the actual CJK fallback metrics so the
                    // shorter title does not vertically shift the pages when switching tabs.
                    val textMeasurer=rememberTextMeasurer()
                    val titleHeight=textMeasurer.measure(AnnotatedString("设置"),style=titleStyle,
                        maxLines=1,softWrap=false).size.height
                    val subtitleHeight=textMeasurer.measure(AnnotatedString("推送服务未连接"),style=subtitleStyle,
                        maxLines=1,softWrap=false).size.height
                    val titleMin=with(density){maxOf(40.sp.toDp(),titleHeight.toDp())}
                    val subtitleMin=with(density){maxOf(18.sp.toDp(),subtitleHeight.toDp())}
                    Box(Modifier.fillMaxWidth().heightIn(min=titleMin),contentAlignment=Alignment.CenterStart){
                        BasicText(text,Modifier.semantics{heading()},style=titleStyle)
                    }
                    if(!detail){Spacer(Modifier.height(7.dp));Row(Modifier.heightIn(min=subtitleMin),verticalAlignment=Alignment.CenterVertically){
                        ConsoleText("●",8,color=statusInk);Spacer(Modifier.width(12.dp));AnimatedContent(statusText,transitionSpec={
                            fadeIn(tween(ReleaseUi.MOTION_TEXT_IN_MS)) togetherWith fadeOut(tween(ReleaseUi.MOTION_TEXT_OUT_MS))
                        },label="headerStatus"){value->
                            BasicText(value,style=subtitleStyle)
                        }
                    }}
                }
                actions()
            }
        }
    }
}
@Composable private fun HeaderIcon(label:String,res:Int,onClick:()->Unit){Box(Modifier.size(48.dp).clip(RoundedCornerShape(24.dp))
    .clickable(role=Role.Button,onClick=onClick).semantics{contentDescription=label},contentAlignment=Alignment.Center){ConsoleIcon(res,21.dp)}}
