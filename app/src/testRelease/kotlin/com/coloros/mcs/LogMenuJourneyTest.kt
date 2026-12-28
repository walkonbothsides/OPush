package com.coloros.mcs

import android.content.Context
import android.content.Intent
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

/** Drives all five real More actions, with only synthetic data and no document selected. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w450dp-h800dp-notnight")
class LogMenuJourneyTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val actions=listOf("日志记录设置","查看原始日志","导出日志（TXT）","导出诊断包","清空日志")
    private fun open(){
        val anchor=ui.onNodeWithContentDescription("更多")
        anchor.performClick()
        actions.forEach { ui.onNodeWithText(it).assertHasClickAction().assertExists() }
        val button=anchor.fetchSemanticsNode().boundsInWindow
        val last=ui.onNodeWithText(actions.last()).fetchSemanticsNode().boundsInWindow
        assertTrue("The popup should open upward from the floating controls: anchor=$button row=$last",
            last.bottom<=button.top+2f)
    }
    private fun choose(name:String){open();ui.onNodeWithText(name).performClick()}
    private fun assertNoDocumentPicker(activity:ReleaseActivity){
        // ActivityScenario/permission prompts may register unrelated launch intents; inspect every
        // observed launch, and reject any actual document picker until explicit consent.
        val shadow=Shadows.shadowOf(activity)
        while(true){
            val started=shadow.nextStartedActivityForResult?:break
            assertNotEquals("Document picker opened before explicit consent",Intent.ACTION_CREATE_DOCUMENT,started.intent.action)
        }
    }
    @Test @Config(qualifiers="zh-rCN-w320dp-h640dp-notnight")
    fun narrowTimelineKeepsShortSourcesInlineAndWrapsLongSources() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val longName = "用于验证应用名称排版的长名称"
        fun bounds(label: String) = ui.onNodeWithText(label, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        for (style in listOf(ReleaseAppearance.Style.CLASSIC, ReleaseAppearance.Style.COUI)) {
            ReleaseAppearance.setStyle(app, style)
            ActivityScenario.launch<ReleaseActivity>(app.packageManager.getLaunchIntentForPackage(app.packageName)!!).use { scenario ->
                scenario.onActivity { activity ->
                    val logs = ConsoleLogs(activity, false, 0, "", 0, 0, mutableSetOf(), {}, {}, {}, { it })
                    logs.update(listOf(
                        ReleaseLogEvent("12-27", "11:01:00", "收到通知", "", "相册", "", 1),
                        ReleaseLogEvent("12-27", "11:00:00", "应用注册成功", "", longName, "", 1)
                    ), emptyList())
                    activity.setContentView(if (style == ReleaseAppearance.Style.CLASSIC) logs.view
                        else consoleView(activity) { logs.ColorOsPage({}, {}) {} })
                }
                val shortTitle = bounds("收到通知")
                val shortSource = bounds("相册")
                assertTrue(shortSource.left >= shortTitle.right && shortSource.center.y < shortTitle.bottom)
                val title = bounds("应用注册成功")
                val source = bounds(longName)
                assertTrue(source.top >= title.bottom)
                assertEquals(title.left, source.left, 1f)
                ui.onNode(hasText("收到通知") and hasClickAction()).performClick()
                ui.onNodeWithTag("log-expanded-detail").assertExists()
                ui.onNodeWithText("复制日志").assertDoesNotExist()
                ui.onNode(hasText("收到通知") and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)).assertExists()
            }
        }
    }

    @Test fun couiLogFilterHasEqualVisibleGapsAboveAndBelow() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app, ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE, 0).edit().putBoolean("enabled", false).commit()
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        ActivityScenario.launch<ReleaseActivity>(app.packageManager.getLaunchIntentForPackage(app.packageName)!!).use { scenario ->
            scenario.onActivity { activity ->
                val logs = ConsoleLogs(activity, false, 0, "", 0, 0, mutableSetOf(), {}, {}, {}, { it })
                logs.update(listOf(
                    ReleaseLogEvent("12-28", "11:01:00", "长连接已建立", "SESSION_CONNECTED", "", "", 1),
                    ReleaseLogEvent("12-28", "11:00:00", "推送处理失败", "PUSH_MESSAGE_RETRY", "", "", 1)
                ), emptyList())
                activity.setContentView(consoleView(activity) { logs.ColorOsPage({}, {}) {} })
            }
            fun bounds(tag: String) = ui.onNodeWithTag(tag, useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            fun assertEqualVisibleGaps() {
                val tabs = bounds("coui-root-log-tabs")
                val filters = bounds("coui-log-filter-row")
                val firstCard = bounds("coui-log-first-card")
                val upper = filters.top - tabs.bottom
                val lower = firstCard.top - filters.bottom
                assertTrue("Filter must have a positive visible gap: $upper", upper > 0f)
                assertEquals("Tab→filter and filter→card gaps", upper, lower, 1f)
            }
            assertEqualVisibleGaps()
            ui.onNodeWithText("推送").performClick()
            ui.onNodeWithText("推送处理失败").assertIsDisplayed()
            assertEqualVisibleGaps()
        }
    }

    @Test @Config(qualifiers="zh-rCN-w390dp-h844dp-night")
    fun dailyCardsRegroupAfterFiltering() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app, ReleaseAppearance.Style.COUI)
        val today = java.time.LocalDate.now()
        fun event(days: Long, title: String, code: String) = ReleaseLogEvent(
            today.minusDays(days).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd", java.util.Locale.ROOT)),
            "10:00:00", title, code, "", title, 1)
        ActivityScenario.launch<ReleaseActivity>(app.packageManager.getLaunchIntentForPackage(app.packageName)!!).use { scenario ->
            scenario.onActivity { activity ->
                val logs = ConsoleLogs(activity, false, 0, "", 0, 0, mutableSetOf(), {}, {}, {}, { it })
                logs.update(listOf(
                    event(0, "长连接已建立", "SESSION_CONNECTED"),
                    event(0, "应用注册失败", "APP_REGISTRATION_FAILED"),
                    event(1, "心跳响应", "SESSION_HEARTBEAT"),
                    event(2, "推送处理失败", "PUSH_MESSAGE_RETRY")
                ), emptyList())
                activity.setContentView(consoleView(activity) { logs.ColorOsPage({}, {}) {} })
            }
            fun date(days: Long) = today.minusDays(days).let { "${it.monthValue}月${it.dayOfMonth}日" }
            ui.onNodeWithText("今天").assertIsDisplayed()
            ui.onNodeWithText("昨天").assertIsDisplayed()
            ui.onNodeWithText(date(0)).assertDoesNotExist()
            ui.onNodeWithText(date(1)).assertDoesNotExist()
            ui.onNodeWithText(date(2)).assertIsDisplayed()
            ui.onNodeWithText("长连接已建立").performClick()
            ui.onNodeWithTag("log-expanded-detail").assertExists()
            ui.onNodeWithText("推送").performClick()
            ui.onNodeWithTag("log-expanded-detail").assertDoesNotExist()
            ui.onNodeWithText("全部").performClick()
            ui.onNodeWithText("昨天").assertIsDisplayed()
            ui.onNodeWithText("异常").performClick()
            ui.onNodeWithText("今天").assertIsDisplayed()
            ui.onNodeWithText("昨天").assertDoesNotExist()
            ui.onNodeWithText(date(1)).assertDoesNotExist()
            ui.onNodeWithText(date(2)).assertIsDisplayed()
            ui.onNodeWithText("应用注册失败").performClick()
            ui.onNodeWithTag("log-expanded-detail").assertExists()
        }
    }

    @Test fun pageThresholdAndDiagnosticHitArea() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        ReleaseAppearance.setStyle(app, ReleaseAppearance.Style.COUI)
        ActivityScenario.launch<ReleaseActivity>(app.packageManager.getLaunchIntentForPackage(app.packageName)!!).use { scenario ->
            lateinit var logs: ConsoleLogs
            val events = List(60) { ReleaseLogEvent("12-27", "11:01:00", "事件$it", "", "", "", 1) }
            val lines = List(4) { ReleaseLogs.DiagnosticLine("诊断项$it", "正常", false, false) }
            val groups = listOf(ReleaseLogs.DiagnosticGroup("连接诊断", "正常", 0, false, false, lines))
            scenario.onActivity { activity ->
                logs = ConsoleLogs(activity, false, 0, "", 0, 0, mutableSetOf(), {}, {}, {}, { it })
                logs.update(events, groups)
                activity.setContentView(consoleView(activity) { logs.ColorOsPage({}, {}) {} })
            }
            val list = ui.onNodeWithTag("log_timeline_list")
            val top = ui.onNodeWithContentDescription("回到顶部")
            val search = ui.onNodeWithContentDescription("搜索日志")
            val anchor = search.fetchSemanticsNode().boundsInRoot.center.x
            top.assertDoesNotExist()
            list.performScrollToIndex(1)
            top.assertDoesNotExist()
            list.performScrollToIndex(30)
            top.assertIsDisplayed()
            assertEquals(anchor, search.fetchSemanticsNode().boundsInRoot.center.x, 1f)
            scenario.onActivity { logs.update(listOf(ReleaseLogEvent("12-27", "11:02:00", "新事件", "", "", "", 1)) + events, groups) }
            top.performClick()
            top.assertDoesNotExist()
            ui.onNodeWithText("新事件").assertIsDisplayed()
            ui.onNodeWithText("诊断信息").performClick()
            val card = ui.onNodeWithTag("log_diagnostic_group:连接诊断").fetchSemanticsNode().boundsInRoot
            val hit = ui.onNode(hasText("连接诊断") and hasClickAction()).fetchSemanticsNode().boundsInRoot
            assertEquals(card.width, hit.width, 1f)
            assertEquals(card.height, hit.height, 1f)
            val header = ui.onNode(hasText("连接诊断") and hasClickAction())
            fun height() = ui.onNodeWithTag("log_diagnostic_group:连接诊断").fetchSemanticsNode().boundsInRoot.height
            ui.mainClock.autoAdvance = false
            try {
                header.performClick()
                ui.mainClock.advanceTimeBy(96)
                val opening = height()
                ui.mainClock.advanceTimeBy(300)
                val expanded = height()
                assertTrue("Opening: ${card.height} < $opening < $expanded", opening > card.height && opening < expanded)
                header.performClick()
                ui.mainClock.advanceTimeBy(96)
                val closing = height()
                assertTrue("Closing: $expanded > $closing > ${card.height}", closing < expanded && closing > card.height)
                ui.mainClock.advanceTimeBy(300)
                assertEquals(card.height, height(), 1f)
            } finally {
                ui.mainClock.autoAdvance = true
            }
        }
    }

    @Test fun anchoredMenuClosesRoutesAndPreservesExportAndClearConsent() {
        val app=ApplicationProvider.getApplicationContext<Context>()
        ReleaseAppearance.setStyle(app,ReleaseAppearance.Style.COUI)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        ServiceEventLog.setMessageBodyEnabled(app,true)
        val mark="UI_SYNTHETIC_LOG_MENU_TEST"
        // Arbitrary event codes are intentionally ignored by ServiceEventLog; use the real
        // synthetic-safe icon-refresh log writer without invoking any actual refresh/network.
        ServiceEventLog.recordIconRefresh(app,mark)
        assertTrue("Synthetic fixture must exist before entering UI",ServiceEventLog.read(app).contains(mark))
        ActivityScenario.launch<ReleaseActivity>(app.packageManager.getLaunchIntentForPackage(app.packageName)!!).use { scenario->
            scenario.onActivity { check(ConsoleSemantics.click(it.window.decorView,"日志")) }
            val events = hasAnyAncestor(hasTestTag("log_timeline_list")) and hasClickAction()
            ui.onAllNodes(events).onFirst().performClick()
            ui.onNodeWithText("复制日志").assertDoesNotExist()
            ui.onNodeWithTag("log-expanded-detail").assertExists()
            ui.onAllNodes(events and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)).onFirst().assertExists()
            ui.onAllNodes(events).onFirst().performClick()
            ui.onNodeWithText("复制日志").assertDoesNotExist()
            ui.onNodeWithTag("log-expanded-detail").assertDoesNotExist()
            val tabs=ui.onNodeWithText("诊断信息").fetchSemanticsNode().boundsInRoot
            val searchButton=ui.onNodeWithContentDescription("搜索日志").fetchSemanticsNode().boundsInRoot
            val moreButton=ui.onNodeWithContentDescription("更多").fetchSemanticsNode().boundsInRoot
            val tools=ui.onNodeWithTag("coui-log-floating-tools").fetchSemanticsNode().boundsInRoot
            val dock=ui.onNodeWithTag("coui-dock-shell").fetchSemanticsNode().boundsInRoot
            assertTrue("Floating controls must be below tabs and above Dock: tools=$tools tabs=$tabs dock=$dock",
                tools.top>tabs.bottom && tools.bottom<=dock.top+2f)
            assertTrue("Menu must be to the right of the search",moreButton.left>=searchButton.right)
            assertEquals(searchButton.center.y,moreButton.center.y,3f)
            ui.onNodeWithTag("coui-log-inline-search").assertDoesNotExist()
            ui.onNodeWithContentDescription("搜索日志").performClick()
            ui.onNodeWithTag("coui-log-floating-tools").assertDoesNotExist()
            val field=ui.onNodeWithTag("coui-log-inline-search").fetchSemanticsNode().boundsInRoot
            assertTrue("Inline search should expand below the tabs",field.top>=tabs.bottom-2f)
            ui.onNode(hasSetTextAction()).performTextInput("no-such-event")
            ui.onNodeWithText("没有匹配的日志").assertExists()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            ui.onNodeWithContentDescription("更多").assertExists()
            ui.onNodeWithTag("coui-log-inline-search").assertDoesNotExist()
            actions.forEach { ui.onNodeWithText(it).assertDoesNotExist() }
            open()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            actions.forEach { ui.onNodeWithText(it).assertDoesNotExist() }

            choose("日志记录设置")
            assertTrue(ui.onAllNodesWithText("日志记录设置").fetchSemanticsNodes().isNotEmpty())
            ui.onNodeWithContentDescription("更多").assertDoesNotExist()
            scenario.onActivity{it.onBackPressedDispatcher.onBackPressed()}

            choose("查看原始日志")
            assertTrue(ui.onAllNodesWithText("原始日志").fetchSemanticsNodes().isNotEmpty())
            scenario.onActivity{it.onBackPressedDispatcher.onBackPressed()}

            // Both export actions retain the existing sensitive-field barrier; don't grant any URI.
            choose("导出日志（TXT）")
            ui.onNodeWithText("日志包含敏感字段").assertExists()
            scenario.onActivity{assertNoDocumentPicker(it)}
            ui.onNodeWithText("取消").performClick()
            scenario.onActivity{assertNoDocumentPicker(it)}

            choose("导出日志（TXT）")
            ui.onNodeWithText("仍然导出").performClick()
            scenario.onActivity{
                val picker=Shadows.shadowOf(it).nextStartedActivityForResult?.intent
                assertNotNull(picker);assertEquals(Intent.ACTION_CREATE_DOCUMENT,picker!!.action)
                assertEquals("text/plain",picker.type)
            }
            choose("导出诊断包")
            ui.onNodeWithText("诊断包包含敏感字段").assertExists()
            ui.onNodeWithText("仍然导出").performClick()
            scenario.onActivity{
                val picker=Shadows.shadowOf(it).nextStartedActivityForResult?.intent
                assertNotNull(picker);assertEquals(Intent.ACTION_CREATE_DOCUMENT,picker!!.action)
                assertEquals("application/zip",picker.type)
            }

            choose("清空日志")
            ui.onNodeWithText("清空全部日志？").assertExists()
            assertTrue(ServiceEventLog.read(app).contains(mark))
            ui.onNodeWithText("取消").performClick()
            assertTrue(ServiceEventLog.read(app).contains(mark))
            choose("清空日志")
            ui.onNodeWithText("清空日志").performClick()
            assertFalse(ServiceEventLog.read(app).contains(mark))
            ui.onNodeWithContentDescription("更多").assertExists()
        }
    }
}
