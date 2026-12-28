package com.coloros.mcs

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.basic.Button
import io.github.suqi8.coui.kmp.basic.ButtonDefaults
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.layout.DialogButtonBar
import io.github.suqi8.coui.kmp.layout.DialogButtonBarAction
import io.github.suqi8.coui.kmp.overlay.OverlayDialog
import io.github.suqi8.coui.kmp.theme.COUITheme

/** Present the decoded pixels in their true aspect ratio, without clipping the photo
 * to a fixed-height letterbox. Also shared by the applied-wallpaper thumbnail. */
@Composable internal fun CouiWallpaperImage(bitmap:Bitmap,maxHeight:Dp,description:String){
    BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
        val ratio=bitmap.width.toFloat()/bitmap.height.coerceAtLeast(1)
        val width=minOf(maxWidth,maxHeight*ratio)
        Image(remember(bitmap){bitmap.asImageBitmap()},description,
            modifier=Modifier.size(width,width/ratio).clip(RoundedCornerShape(16.dp)),
            contentScale=ContentScale.Fit)
    }
}

/** Only owns the native overlay and its motion. The controller retains selection URI,
 * generation, async decoding and atomic wallpaper persistence. */
internal class ConsoleWallpaperPreview {
    private data class Preview(
        val bitmap:Bitmap?,val error:String?,val replace:Runnable,
        val apply:Runnable?,val cancel:Runnable)
    private var snapshot by mutableStateOf<Preview?>(null)
    private var opened by mutableStateOf(false)

    fun show(bitmap:Bitmap,replace:Runnable,apply:Runnable,cancel:Runnable){
        snapshot=Preview(bitmap,null,replace,apply,cancel)
        opened=true
    }
    fun showError(message:String,retry:Runnable,cancel:Runnable){
        snapshot=Preview(null,message,retry,null,cancel)
        opened=true
    }
    private fun perform(value:Preview,action:Runnable){
        if(!opened || snapshot!==value)return
        opened=false
        action.run()
    }

    @Composable fun Render(){
        val value=snapshot ?: return
        val title=if(value.bitmap!=null)"壁纸预览" else "自定义壁纸"
        val maxPhotoHeight=(LocalConfiguration.current.screenHeightDp*.42f)
            .coerceIn(84f,340f).dp
        OverlayDialog(show=opened,maxWidth=440.dp,onDismissRequest={perform(value,value.cancel)},
            onDismissFinished={if(!opened && snapshot===value)snapshot=null},
            customContent={
                Column(Modifier.fillMaxWidth().testTag("coui-wallpaper-dialog")
                    .padding(start=24.dp,end=24.dp,top=20.dp,bottom=8.dp)
                    .verticalScroll(rememberScrollState()),
                    verticalArrangement=Arrangement.spacedBy(16.dp)){
                    Text(title,style=COUITheme.textStyles.headlineS,fontWeight=FontWeight.SemiBold,
                        modifier=Modifier.semantics{heading()})
                    if(value.bitmap!=null){
                        CouiWallpaperImage(value.bitmap,maxPhotoHeight,"待应用壁纸预览")
                    }else Text(value.error.orEmpty(),style=COUITheme.textStyles.bodyM,
                        color=COUITheme.colorScheme.labelSecondary)
                }
            }){
            Column(Modifier.fillMaxWidth()){
                Button(onClick={perform(value,value.apply ?: value.replace)},minHeight=48.dp,
                    modifier=Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=4.dp)
                        .testTag("coui-wallpaper-primary"),
                    colors=ButtonDefaults.buttonColorsPrimary()){
                    Text(if(value.bitmap!=null)"应用壁纸" else "重新选择",
                        style=COUITheme.textStyles.buttonL,fontWeight=FontWeight.Medium)
                }
                if(value.bitmap!=null){
                    DialogButtonBar(modifier=Modifier.fillMaxWidth().padding(horizontal=8.dp),
                        negative=DialogButtonBarAction(text="换一张",onClick={perform(value,value.replace)}),
                        positive=DialogButtonBarAction(text="取消",onClick={perform(value,value.cancel)}))
                }else{
                    DialogButtonBar(modifier=Modifier.fillMaxWidth().padding(horizontal=8.dp),
                        negative=null,positive=DialogButtonBarAction(text="返回外观",onClick={perform(value,value.cancel)}))
                }
            }
        }
    }
}