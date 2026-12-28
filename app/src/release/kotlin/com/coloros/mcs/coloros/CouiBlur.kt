// Adapted from suqi8/coui v2.3.0, coui-app page scaffold, under the Apache License 2.0.
package com.coloros.mcs.coloros

import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.*
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import io.github.suqi8.coui.kmp.blur.Backdrop
import io.github.suqi8.coui.kmp.blur.LayerBackdrop
import io.github.suqi8.coui.kmp.blur.MaterialBlendMode
import io.github.suqi8.coui.kmp.blur.MaterialBlurStyle
import io.github.suqi8.coui.kmp.blur.ViewBlurStyle
import io.github.suqi8.coui.kmp.blur.couiMaterialBlur
import io.github.suqi8.coui.kmp.blur.couiViewBlur
import io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported
import io.github.suqi8.coui.kmp.blur.rememberLayerBackdrop
import io.github.suqi8.coui.kmp.effect.MaterialBackdropProvider
import io.github.suqi8.coui.kmp.effect.MaterialBackdropSpec
import io.github.suqi8.coui.kmp.effect.MaterialBlurBlendMode
import io.github.suqi8.coui.kmp.effect.MaterialBlurProvider
import io.github.suqi8.coui.kmp.effect.MaterialBlurSpec
import io.github.suqi8.coui.kmp.theme.COUITheme

internal val supportsCouiMaterial:Boolean get()=Build.VERSION.SDK_INT >= 33
val LocalCouiBlurEnabled = staticCompositionLocalOf { supportsCouiMaterial }

/**
 * The backdrop recording the current page, provided by [CouiPageScaffold] so dialogs, sheets and
 * menus opened from the page can blur it.
 */
val LocalPageBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

/** Returns a backdrop recording a page over the window background, or null when the blur is off. */
@Composable
fun rememberPageBackdrop(): LayerBackdrop? {
    if(!supportsCouiMaterial)return null
    val view=LocalView.current;val context=LocalContext.current
    var systemOff by remember(context){mutableStateOf(blurDisabled(context))}
    var hw by remember(view){mutableStateOf(view.isHardwareAccelerated)}
    DisposableEffect(context,view){
        val cr=context.contentResolver
        val observer=object:ContentObserver(Handler(Looper.getMainLooper())){
            override fun onChange(selfChange:Boolean){systemOff=blurDisabled(context)}
        }
        val att=object:android.view.View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:android.view.View){hw=v.isHardwareAccelerated}
            override fun onViewDetachedFromWindow(v:android.view.View){hw=false}
        }
        view.addOnAttachStateChangeListener(att);cr.registerContentObserver(Settings.Global.getUriFor("disable_window_blurs"),false,observer)
        onDispose{view.removeOnAttachStateChangeListener(att);cr.unregisterContentObserver(observer)}
    }
    if(!enabledForMaterial(hw,LocalCouiBlurEnabled.current,systemOff,isRuntimeShaderSupported()))return null
    val background = COUITheme.colorScheme.backgroundWithCard
    return rememberLayerBackdrop(backgroundColor = background)
}

/**
 * Bridges a backdrop to coui-ui's `LocalMaterialBackdrop` (buttons, floating bars, FAB, toolbar).
 * The backdrop must record what is behind those elements, never the elements themselves.
 */
@Composable
fun rememberMaterialBackdropProvider(backdrop: Backdrop?): MaterialBackdropProvider? {
    if(!supportsCouiMaterial)return null
    val active = LocalCouiBlurEnabled.current && backdrop != null && isRuntimeShaderSupported()
    return remember(backdrop, active) {
        if (active && backdrop != null) {
            MaterialBackdropProvider { spec, shape ->
                Modifier.couiViewBlur(backdrop = backdrop, style = spec.toViewBlurStyle(), shape = shape)
            }
        } else {
            null
        }
    }
}

/**
 * Bridges a backdrop to coui-ui's `LocalPopupMaterialBlur` (dropdowns, list popups, context menus)
 * and `LocalPanelMaterialBlur` (every Overlay dialog and bottom sheet, the library's own included).
 */
@Composable
fun rememberPopupMaterialBlur(backdrop: Backdrop?): MaterialBlurProvider? {
    if(!supportsCouiMaterial)return null
    val active = LocalCouiBlurEnabled.current && backdrop != null && isRuntimeShaderSupported()
    return remember(backdrop, active) {
        if (active && backdrop != null) {
            MaterialBlurProvider { spec, shape ->
                Modifier.couiMaterialBlur(backdrop = backdrop, style = spec.toMaterialBlurStyle(), shape = shape)
            }
        } else {
            null
        }
    }
}

internal fun enabledForMaterial(hardware:Boolean,allowed:Boolean,systemOff:Boolean,shaders:Boolean)=hardware&&allowed&&!systemOff&&shaders
private fun blurDisabled(c:Context)=try{Settings.Global.getInt(c.contentResolver,"disable_window_blurs",0)!=0}catch(_:SecurityException){true}

internal fun MaterialBackdropSpec.toViewBlurStyle(): ViewBlurStyle = ViewBlurStyle(
    blurRadiusPx = blurRadiusPx,
    layer1 = layer1,
    mode1 = mode1,
    layer2 = layer2,
    mode2 = mode2,
)

internal fun MaterialBlurSpec.toMaterialBlurStyle(): MaterialBlurStyle = MaterialBlurStyle(
    blurRadiusPx = blurRadiusPx,
    mixColor = mixColor,
    blendColor = blendColor,
    blendMode = when (blendMode) {
        MaterialBlurBlendMode.Overlay -> MaterialBlendMode.Overlay
        MaterialBlurBlendMode.ColorDodge -> MaterialBlendMode.ColorDodge
        MaterialBlurBlendMode.GlowOverlay -> MaterialBlendMode.GlowOverlay
        MaterialBlurBlendMode.GlowColorDodge -> MaterialBlendMode.GlowColorDodge
    },
)
