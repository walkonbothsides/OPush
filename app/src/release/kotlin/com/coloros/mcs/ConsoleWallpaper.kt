package com.coloros.mcs

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

/** Size the drawn image to its aspect ratio before clipping, not the surrounding 160dp letterbox. */
@Composable internal fun WallpaperThumb(bitmap:Bitmap) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(160.dp),contentAlignment=Alignment.Center){
        val ratio=bitmap.width.toFloat()/bitmap.height.coerceAtLeast(1)
        val width=minOf(maxWidth,160.dp*ratio)
        Image(remember(bitmap){bitmap.asImageBitmap()},"自定义壁纸预览",
            Modifier.size(width,width/ratio).clip(RoundedCornerShape(12.dp)),contentScale=ContentScale.Fit)
    }
}
internal class ConsoleWallpaper(context:Context,choose:Runnable,reset:Runnable) {
    private data class State(val image:Bitmap?,val busy:Boolean,val loading:Boolean,val failed:Boolean)
    private var state by mutableStateOf(State(null,false,true,false))
    fun update(image:Bitmap?,busy:Boolean,loading:Boolean,failed:Boolean){state=State(image,busy,loading,failed)}
    val view=settingsConsoleView(context){
        val v=state
        ConsoleCard(Modifier.fillMaxWidth()){
            ConsoleText("自定义壁纸",17,weight=FontWeight.Bold);Spacer(Modifier.height(12.dp))
            if(v.image!=null) WallpaperThumb(v.image) else ConsoleText(when{
                v.loading->"正在读取壁纸…";v.busy->"正在处理壁纸…";v.failed->"无法读取已保存的壁纸"
                else->"当前使用默认背景"},13,color=muted)
            Spacer(Modifier.height(14.dp))
            val enabled=!v.loading&&!v.busy
            if(v.image==null&&!v.failed) ConsoleAction("选择照片",enabled){choose.run()}
            else Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Box(Modifier.weight(1f)){ConsoleAction("恢复默认",enabled){reset.run()}}
                Box(Modifier.weight(1f)){ConsoleAction(if(v.image==null)"选择照片" else "更换壁纸",enabled){choose.run()}}
            }
        }
    }
}
