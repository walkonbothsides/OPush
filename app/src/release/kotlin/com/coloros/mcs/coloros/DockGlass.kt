// SPDX-License-Identifier: Apache-2.0
// Capsule lens adapted from the COUI example LiquidGlassLens (compose-miuix-ui
// contributors, 2026), itself based on Kyant0/AndroidLiquidGlass (Apache-2.0).
// https://github.com/suqi8/coui/commit/10c1e39d075891d5944e0db9e6d228e1224e3084
package com.coloros.mcs.coloros

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.suqi8.coui.kmp.blur.BackdropEffectScope
import io.github.suqi8.coui.kmp.blur.LayerBackdrop
import io.github.suqi8.coui.kmp.blur.blur
import io.github.suqi8.coui.kmp.blur.drawBackdrop
import io.github.suqi8.coui.kmp.blur.highlight.Highlight
import io.github.suqi8.coui.kmp.blur.runtimeShaderEffect

/** True sampled background, refraction and COUI's glass edge token; not alpha-only glass. */
internal fun Modifier.couiDockGlass(backdrop:LayerBackdrop,isDark:Boolean,tint:Color):Modifier =
    drawBackdrop(
        backdrop=backdrop,
        shape={RoundedCornerShape(percent=50)},
        effects={
            // A stronger base blur than the demo improves label contrast over moving rows.
            blur(20.dp.toPx())
            dockLens(18.dp.toPx(),14.dp.toPx())
        },
        highlight={if(isDark)Highlight.GlassStrokeSmallDark else Highlight.GlassStrokeSmallLight},
        onDrawSurface={drawRect(tint.copy(alpha=if(isDark).38f else .32f))}
    )

private fun BackdropEffectScope.dockLens(height:Float,amount:Float) {
    if(height<=0f || amount<=0f || size.minDimension<=0f)return
    padding=maxOf(padding,amount)
    // The backdrop shader samples the downsampled render layer: all geometric
    // uniforms must be converted to its pixel space (official COUI blur guide).
    val scale=downscaleFactor.coerceAtLeast(1).toFloat()
    val w=size.width/scale
    val h=size.height/scale
    val pad=padding/scale
    runtimeShaderEffect(
        key="OPushDockCapsuleRefraction",
        shaderString=CAPSULE_LENS,
        uniformShaderName="content"
    ){
        setFloatUniform("size",w,h)
        setFloatUniform("paddingPx",pad)
        setFloatUniform("heightPx",height/scale)
        setFloatUniform("amountPx",amount/scale)
    }
}

private const val CAPSULE_LENS = """
uniform shader content;
uniform float2 size;
uniform float paddingPx;
uniform float heightPx;
uniform float amountPx;
half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float radius = min(halfSize.x, halfSize.y);
    float2 p = coord - float2(paddingPx) - halfSize;
    float straight = max(0.0, halfSize.x - radius);
    float2 axis = float2(clamp(p.x, -straight, straight), 0.0);
    float2 delta = p - axis;
    float len = length(delta);
    float sd = len - radius;
    if (-sd >= heightPx || len < 0.001) return content.eval(coord);
    float t = clamp(1.0 + sd / heightPx, 0.0, 1.0);
    float bend = (1.0 - sqrt(max(0.0, 1.0 - t*t))) * amountPx;
    float2 samplePoint = coord - (delta / len) * bend;
    float2 limit = size + float2(2.0 * paddingPx);
    return content.eval(clamp(samplePoint,float2(0.5),max(float2(0.5),limit-float2(0.5))));
}
"""
