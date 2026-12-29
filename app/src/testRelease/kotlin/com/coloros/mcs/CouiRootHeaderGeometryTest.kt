package com.coloros.mcs

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.coloros.mcs.coloros.rootExpandedHeaderHeight
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w411dp-h900dp-notnight")
class CouiRootHeaderGeometryTest {
    @get:Rule val compose=createEmptyComposeRule()

    @Test fun rootHeaderUsesSafeViewportOnlyAndReservesSpaceForLargeText(){
        assertEquals(116.dp,rootExpandedHeaderHeight(800.dp,40.dp))
        assertEquals(116.dp,rootExpandedHeaderHeight(900.dp,40.dp))
        assertEquals(116.dp,rootExpandedHeaderHeight(680.dp,40.dp))
        assertEquals(108.dp,rootExpandedHeaderHeight(600.dp,40.dp))
        assertEquals(100.dp,rootExpandedHeaderHeight(480.dp,40.dp))
        assertEquals(130.dp,rootExpandedHeaderHeight(480.dp,80.dp))
        assertEquals(130.dp,rootExpandedHeaderHeight(900.dp,80.dp))
    }

    @Test fun tallPortraitRootTitlesStayAtSameTopBand(){
        checkRootGeometry()
    }

    @Test @Config(qualifiers="zh-rCN-w450dp-h800dp-notnight")
    fun referencePortraitRootTitlesStayAtSameTopBand(){
        checkRootGeometry()
    }

    @Test @Config(qualifiers="zh-rCN-w320dp-h568dp-notnight")
    fun shortPortraitRootTitlesStayAtSameTopBand(){
        checkRootGeometry()
    }

    private fun checkRootGeometry(){
        val app=ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        val launch=app.packageManager.getLaunchIntentForPackage(app.packageName)!!
        ActivityScenario.launch<ReleaseActivity>(launch).use { s->
            var density=1f
            s.onActivity { density=it.resources.displayMetrics.density }
            fun titleTop(tab:String?,title:String):Float {
                compose.waitForIdle()
                if(tab!=null)s.onActivity { a->check(ConsoleSemantics.click(a.window.decorView,tab)) }
                compose.waitForIdle()
                val top=compose.onAllNodesWithText(title,useUnmergedTree=true).fetchSemanticsNodes()
                    .filter{it.boundsInRoot.height>=20f*density}
                    .minOf{it.boundsInRoot.top}
                return top/density
            }
            // The Activity keeps a hidden Classic shell while COUI is active. In this test
            // both text nodes exist; the actual expanded 40sp brand is the larger one.
            compose.waitForIdle()
            val status=compose.onAllNodesWithText("OPush",useUnmergedTree=true).fetchSemanticsNodes()
                .maxBy{it.boundsInRoot.height}.boundsInRoot.top/density
            val apps=titleTop("应用","应用")
            val logs=titleTop("日志","日志")
            val settings=titleTop("设置","设置")
            // The status brand uses a hand-coloured wordmark while the other pages have the native
            // caption, so their font metrics may differ. They must still occupy one title band.
            assertTrue("status title has excessive top padding: $status",status in 0f..100f)
            assertTrue("apps title has excessive top padding: $apps",apps in 0f..100f)
            assertEquals("Apps and Logs title top",apps,logs,1f)
            assertEquals("Apps and Settings title top",apps,settings,1f)
            assertEquals("Status and Apps title band",status,apps,12f)
        }
    }
}
