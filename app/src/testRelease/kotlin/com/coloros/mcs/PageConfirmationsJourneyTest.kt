package com.coloros.mcs

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import java.util.concurrent.atomic.AtomicInteger

/** Real COUI scaffold overlay, no private notifications, no network and no service side effects. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w450dp-h800dp-notnight")
class PageConfirmationsJourneyTest {
    @get:Rule val compose=createEmptyComposeRule()
    @Test fun cancelAndDuplicateTapNeverCommitAndTheNextIndependentPromptCanConfirm(){
        val app=ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        val calls=AtomicInteger()
        ActivityScenario.launch<ReleaseActivity>(app.packageManager.getLaunchIntentForPackage(app.packageName)!!).use{s->
            s.onActivity {a->check(ConsoleSemantics.click(a.window.decorView,"设置"))}
            compose.onNodeWithText("通用").assertExists()
            fun ask(){s.onActivity {a->a.confirmAction("测试确认","仅使用合成数据","继续"){calls.incrementAndGet()}}}
            ask()
            compose.onNodeWithText("测试确认").assertIsDisplayed()
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithText("测试确认").assertDoesNotExist()
            assertEquals(0,calls.get())
            ask(); ask()
            compose.onAllNodesWithText("测试确认").assertCountEquals(1)
            compose.onNodeWithText("继续").performClick()
            compose.onNodeWithText("测试确认").assertDoesNotExist()
            assertEquals(1,calls.get())
            compose.onNodeWithText("通用").assertExists()
        }
    }
}
