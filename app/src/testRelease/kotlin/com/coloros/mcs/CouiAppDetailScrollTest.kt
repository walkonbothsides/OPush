package com.coloros.mcs

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.provider.Settings
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w400dp-h620dp-notnight")
class CouiAppDetailScrollTest {
    @get:Rule val ui=createEmptyComposeRule()

    @Test fun smallSlowDragsKeepPartialHeaderCollapseAndExposeBottomAction(){
        val app=ApplicationProvider.getApplicationContext<Context>()
        val pkg="synthetic.detail.scroll"
        val id="synthetic-registration-id-0123456789-ABCDEFG"
        val pm=Shadows.shadowOf(app.packageManager)
        pm.installPackage(PackageInfo().apply{
            packageName=pkg
            applicationInfo=ApplicationInfo().also{it.packageName=pkg;it.nonLocalizedLabel="滚动测试应用"}
        })
        ClientRegistrationStore.state(app,pkg,"").edit().putString("client_package",pkg)
            .putString("mini_program","").putString("result","APP_REGISTRATION_ACCEPTED")
            .putString("registration_id",id).putString("signer","synthetic").commit()
        pm.addResolveInfoForIntent(Intent(RegistrationCallbackFrame.ACTION),ResolveInfo().apply{
            serviceInfo=ServiceInfo().also{it.packageName=pkg;it.name=pkg+".PushService"}
        })
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        ActivityScenario.launch<ReleaseActivity>(app.packageManager.getLaunchIntentForPackage(app.packageName)!!).use{s->
            ui.waitForIdle()
            var density=1f
            s.onActivity{a->density=a.resources.displayMetrics.density;check(ConsoleSemantics.click(a.window.decorView,"应用"))}
            ui.waitUntil(5000){ui.onAllNodesWithText("滚动测试应用").fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithText("滚动测试应用").performClick()
            val list=ui.onNodeWithTag("coui-app-detail-scroll")
            list.assertIsDisplayed()
            fun firstLabelY()=ui.onNodeWithText("滚动测试应用").fetchSemanticsNode().boundsInRoot.top
            fun shortDrag(){
                // Slow partial collapse: well below half of the 107dp expanded secondary bar.
                list.performTouchInput{swipe(start=center,end=center.copy(y=center.y-30f*density),durationMillis=900)}
                ui.waitForIdle()
            }
            val startY=firstLabelY()
            shortDrag()
            assertTrue("A partial upward drag must not snap the content back under the expanded header",
                firstLabelY()<startY-4f*density)
            // Continue with small gestures rather than a programmatic scroll-to-node: the old
            // snap-to-expanded behavior would discard each partial collapse as soon as released.
            repeat(5){shortDrag()}
            val identifier=ui.onNodeWithText(id)
            identifier.assertExists()
            ui.onNodeWithText("接收入口：",substring=true).assertDoesNotExist()
            ui.onNodeWithText("注册回调：",substring=true).assertDoesNotExist()
            val button=ui.onNodeWithText("请求重新注册")
            button.assertIsDisplayed()
            button.performTouchInput{click(center)}
            ui.onNodeWithText("请求重新注册？").assertExists()
            ui.onNodeWithText("取消").performClick()
        }
    }
}
