package com.coloros.mcs

import android.content.Context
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
import org.robolectric.util.ReflectionHelpers
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real settings entry and native overlay, with fake network and verified publication. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w450dp-h800dp-notnight")
class CouiUpdateDialogJourneyTest {
    @get:Rule val compose=createEmptyComposeRule()

    @Test fun candidateUsesNativeBottomDialogAndPreservesActions(){
        val app=ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        app.getSharedPreferences("release_updates",0).edit().clear().commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        val backend=ReleaseUpdateDialogTest.Fixture()
        val executor=ReleaseUpdateDialogTest.ManualExecutor()
        var published=0
        val coordinator=ReleaseUpdateCoordinator(backend,{_,file,update,cancel->
            assertTrue(file.isFile);assertEquals(ReleaseUpdateDialogTest.CANDIDATE,update)
            assertFalse(cancel.cancelled());published++
            "OPush-1.0.15.apk"
        },executor)
        val launch=app.packageManager.getLaunchIntentForPackage(app.packageName)!!
        ActivityScenario.launch<ReleaseActivity>(launch).use { scenario ->
            lateinit var updates:ReleaseUpdateDialog
            scenario.onActivity { a->
                updates=ReflectionHelpers.getField(ReleaseUpdateDialogTest.settings(a),"updateDialog")
                ReflectionHelpers.setField(updates,"coordinator",coordinator)
                check(ConsoleSemantics.click(a.window.decorView,"设置"))
            }
            fun work(){scenario.onActivity{executor.runNext();updates.refresh()}}
            fun checkUpdate(){compose.onNodeWithText("检查更新").performClick()}
            fun absent(){compose.onNodeWithTag("coui-update-content").assertDoesNotExist()}
            fun phase(value:ReleaseUpdateCoordinator.Phase)=assertEquals(value,coordinator.snapshot().phase())
            fun native(){
                compose.onNodeWithTag("coui-update-content").assertExists()
                scenario.onActivity{assertNull(ReleaseUpdateDialogTest.modal(updates));assertEquals(2,updates.savedUiMode())}
            }
            absent()
            checkUpdate()
            phase(ReleaseUpdateCoordinator.Phase.CHECKING)
            absent()
            checkUpdate()
            assertEquals(1,executor.jobs.size)
            work()
            native()
            compose.onNodeWithText("发现新版本").assertExists()
            compose.onNodeWithText("v1.0.15 · 10 B").assertExists()
            compose.onNodeWithText("修复推送连接。").assertExists()
            val root=compose.onAllNodes(isRoot()).fetchSemanticsNodes().map{it.boundsInRoot}.maxBy{it.width*it.height}
            val content=compose.onNodeWithTag("coui-update-content").fetchSemanticsNode().boundsInRoot
            assertTrue("Compact dialog content should be placed in the bottom half",content.center.y > root.center.y)
            assertTrue("Phone dialog should be nearly full width: panel="+content.width+" root="+root.width,content.width>=root.width*.90f && content.width<=root.width-24f)
            val header=compose.onNodeWithTag("coui-update-header").fetchSemanticsNode().boundsInRoot
            val notes=compose.onNodeWithTag("coui-update-notes").fetchSemanticsNode().boundsInRoot
            val primary=compose.onNodeWithTag("coui-update-primary").fetchSemanticsNode().boundsInRoot
            val skip=compose.onNodeWithText("跳过此版本").fetchSemanticsNode().boundsInRoot
            val later=compose.onNodeWithText("稍后再说").fetchSemanticsNode().boundsInRoot
            assertTrue(header.bottom<notes.top)
            assertTrue("Header must be inset from panel rounded edge",header.left-content.left>=23f && header.top-content.top>=19f)
            assertEquals("Main action aligns with inset content",header.left,primary.left,2f)
            assertEquals(header.right,primary.right,2f)
            assertTrue("Primary button is full-width, above both equally ranked actions",
                primary.width>skip.width*1.7f && primary.width>later.width*1.7f &&
                primary.bottom<=skip.top && primary.bottom<=later.top)
            assertEquals(skip.center.y,later.center.y,2f)
            compose.onNodeWithText("跳过此版本").performClick()
            absent()
            assertEquals("1.0.15",app.getSharedPreferences("release_updates",0).getString("skipped_version",""))
            checkUpdate();work();native()
            compose.onNodeWithText("稍后再说").performClick()
            absent()
            checkUpdate();work();native()
            compose.onNodeWithText("下载更新").performClick()
            phase(ReleaseUpdateCoordinator.Phase.DOWNLOADING)
            compose.onNodeWithText("正在下载").assertIsNotEnabled()
            compose.onNodeWithTag("coui-update-progress").assertExists()
            compose.onNodeWithContentDescription("下载进度 0%").assertExists()
            compose.onNodeWithText("关闭窗口").performClick()
            absent()
            phase(ReleaseUpdateCoordinator.Phase.DOWNLOADING)
            checkUpdate();native()
            assertEquals(1,executor.jobs.size)
            compose.onNodeWithText("取消下载").performClick()
            phase(ReleaseUpdateCoordinator.Phase.CANCELLING)
            compose.onNodeWithText("取消下载").assertIsNotEnabled()
            work()
            phase(ReleaseUpdateCoordinator.Phase.CANCELLED)
            assertEquals(0,published)
            compose.onNodeWithText("下载更新").performClick()
            work()
            native()
            compose.onNodeWithText("下载完成").assertExists()
            compose.onNodeWithText("校验通过，已保存到 下载/OPush/OPush-1.0.15.apk").assertExists()
            assertEquals(1,published)
            compose.onNodeWithText("重新检查").performClick()
            absent();phase(ReleaseUpdateCoordinator.Phase.CHECKING)
            backend.result=ReleaseUpdate.CheckResult("1.0.13",null)
            work();absent()
            phase(ReleaseUpdateCoordinator.Phase.CURRENT)

            // The live v1.0.15 release has lengthy multiline notes. Ensure the notes
            // themselves scroll and the action bar remains outside the clipped viewport.
            val candidate=ReleaseUpdateDialogTest.CANDIDATE
            backend.result=ReleaseUpdate.CheckResult(candidate.version(),ReleaseUpdate.Update(
                candidate.version(),candidate.size(),candidate.releaseUrl(),candidate.assetUrl(),
                candidate.sha256(),(1..30).joinToString("\n"){"- 长更新日志第 "+it+" 条，验证长文本可滚动。"}))
            checkUpdate();work();native()
            compose.onNodeWithTag("coui-update-notes").assert(hasScrollAction())
            compose.onNodeWithText("长更新日志第 30 条，验证长文本可滚动。").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("下载更新").assertIsDisplayed()
            compose.onNodeWithText("稍后再说").assertIsDisplayed().performClick()
            absent()
        }
    }

    @Test @Config(sdk=[35],qualifiers="zh-rCN-w320dp-h640dp-notnight")
    fun narrowLargeFontNotesCanScrollWithoutLosingActions(){
        val app=ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        val candidate=ReleaseUpdateDialogTest.CANDIDATE
        val backend=ReleaseUpdateDialogTest.Fixture()
        backend.result=ReleaseUpdate.CheckResult(candidate.version(),ReleaseUpdate.Update(candidate.version(),candidate.size(),
            candidate.releaseUrl(),candidate.assetUrl(),candidate.sha256(),
            (1..25).joinToString("\n"){"- 大字体日志第 "+it+" 条。"}))
        val executor=ReleaseUpdateDialogTest.ManualExecutor()
        val coordinator=ReleaseUpdateCoordinator(backend,{_,_,_,_->error("must not download")},executor)
        val launch=app.packageManager.getLaunchIntentForPackage(app.packageName)!!
        ActivityScenario.launch<ReleaseActivity>(launch).use { scenario ->
            lateinit var updates:ReleaseUpdateDialog
            scenario.onActivity { a->
                val configuration=a.resources.configuration
                configuration.fontScale=1.5f
                @Suppress("DEPRECATION")
                a.resources.updateConfiguration(configuration,a.resources.displayMetrics)
                updates=ReflectionHelpers.getField(ReleaseUpdateDialogTest.settings(a),"updateDialog")
                ReflectionHelpers.setField(updates,"coordinator",coordinator)
                check(ConsoleSemantics.click(a.window.decorView,"设置"))
            }
            compose.waitForIdle()
            scenario.onActivity{updates.request();assertEquals(1,executor.jobs.size);executor.runNext();updates.refresh()}
            compose.onNodeWithTag("coui-update-notes").assert(hasScrollAction())
            compose.onNodeWithText("大字体日志第 25 条。").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("下载更新").assertIsDisplayed()
            compose.onNodeWithText("稍后再说").assertIsDisplayed().performClick()
            compose.onNodeWithTag("coui-update-content").assertDoesNotExist()
        }
    }
}
