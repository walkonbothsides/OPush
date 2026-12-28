package com.coloros.mcs

import android.os.Build
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import com.coloros.mcs.coloros.toMaterialBlurStyle
import com.coloros.mcs.coloros.toViewBlurStyle
import com.coloros.mcs.coloros.enabledForMaterial
import io.github.suqi8.coui.kmp.effect.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class PlatformMaterialContractTest{
    @Test @Config(sdk=[33]) fun clearFallbackWhenOldSoftwareDisabledOrUnsupported(){
        assertFalse(enabledForMaterial(false,true,false,true))
        assertFalse(enabledForMaterial(true,false,false,true))
        assertFalse(enabledForMaterial(true,true,true,true))
        assertFalse(enabledForMaterial(true,true,false,false))
        assertTrue(enabledForMaterial(true,true,false,true))
    }
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk=[35])
    fun actualShaderAndSurfaceFiltersBuildForAllContractBlendModes(){
        assertEquals(35,Build.VERSION.SDK_INT)
        assertTrue(io.github.suqi8.coui.kmp.blur.isRuntimeShaderSupported())
        val view=MaterialBackdropSpec(42f,Color(0x55008877),BlendMode.Overlay,Color(0x11000000),BlendMode.SrcOver)
        assertEquals(view.blurRadiusPx,view.toViewBlurStyle().blurRadiusPx,0f);assertEquals(view.layer1,view.toViewBlurStyle().layer1)
        MaterialBlurBlendMode.values().forEach{mode->
            val spec=MaterialBlurSpec(34f,Color(0x66003388),Color(0x55112233),mode)
            val mapped=spec.toMaterialBlurStyle();assertEquals(spec.blurRadiusPx,mapped.blurRadiusPx,0f);assertEquals(mode.name,mapped.blendMode.name);assertEquals(spec.mixColor,mapped.mixColor)
        }
    }
}
