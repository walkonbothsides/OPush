package com.coloros.mcs

import android.content.Context
import android.content.Intent
import android.content.pm.*
import android.provider.Settings
import android.text.method.PasswordTransformationMethod
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.EditText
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
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w400dp-h760dp-notnight")
class ConsoleWorkflowTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val app:Context get()=ApplicationProvider.getApplicationContext()
    private fun start(style:ReleaseAppearance.Style=ReleaseAppearance.Style.CLASSIC):ActivityScenario<ReleaseActivity>{
        ReleaseAppearance.setStyle(app,style)
        app.getSharedPreferences(ReleaseServiceController.STATE,0).edit().putBoolean("enabled",false).commit()
        Settings.Global.putFloat(app.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,0f)
        return ActivityScenario.launch(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
    }
    private fun label(s:String)=ui.onNodeWithText(s)
    private fun nav(scenario:ActivityScenario<ReleaseActivity>,name:String){scenario.onActivity{check(ConsoleSemantics.click(it.window.decorView,name))}}
    private fun editor(v:View,name:String):EditText?{
        if(v is EditText && v.contentDescription?.toString()==name)return v
        if(v is ViewGroup)for(i in 0 until v.childCount)editor(v.getChildAt(i),name)?.let{return it}
        return null
    }
    @Test fun classicSettingsValuesAndVectorChevronsShareACenterAndEndColumn(){
        start(ReleaseAppearance.Style.CLASSIC).use{s->
            nav(s,"设置")
            val titles=listOf("设备与权限","通知转发","通知图标","外观","高级设置","检查更新","关于")
            val arrows=titles.map {
                ui.onNodeWithTag("classic-setting-arrow:$it",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            }
            val right=arrows.first().right
            arrows.forEach {
                assertEquals(right,it.right,1f)
                assertEquals(it.width,it.height,1f)
            }
            for(title in listOf("通知转发","通知图标")){
                val arrow=ui.onNodeWithTag("classic-setting-arrow:$title",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
                val value=ui.onNodeWithTag("classic-setting-value:$title",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
                assertEquals(arrow.center.y,value.center.y,1f)
                assertTrue(value.right<arrow.left)
            }
        }
    }

    @Test fun regionChoicesRequireExplicitSaveAndStayInline() = checkRegion(ReleaseAppearance.Style.CLASSIC)
    @Test fun couiRegionRequiresExplicitSave() = checkRegion(ReleaseAppearance.Style.COUI)
    private fun checkRegion(style:ReleaseAppearance.Style){
        start(style).use{s->
            nav(s,"设置");label("高级设置").performClick()
            label("Zygisk 目标应用").assertIsNotEnabled();label("伪装机型").assertIsNotEnabled()
            ui.onNodeWithText("允许以目标应用的身份推送通知",substring=true).assertExists()
            label("推送区域").performClick();label("欧洲").performClick()
            assertEquals(ServiceRegion.Selection.AUTOMATIC, ServiceRegion.selection(app))
            label("取消").performClick(); label("保存").assertDoesNotExist()
            label("推送区域").performClick();label("欧洲").performClick(); label("保存").performClick()
            ui.waitForIdle();assertEquals(ServiceRegion.Selection.EUROPE,ServiceRegion.selection(app))
            s.onActivity{it.onBackPressed()};label("高级设置").performClick()
            label("推送区域").performClick();ui.onNode(hasText("欧洲") and isSelected()).assertExists()
        }
    }
    @Test fun forwardingRequiresValidSavedTopicAndNeverRestoresUnsavedSecret(){
        start(ReleaseAppearance.Style.COUI).use{s->
            nav(s,"设置");label("通知转发").performClick();ui.onNodeWithTag("forward_master").assertIsNotEnabled()
            ui.onNodeWithTag("coui-forward-channel-icon-current",useUnmergedTree=true).assertExists()
            val info=ui.onNodeWithTag("coui-forward-info",useUnmergedTree=true)
            info.assertExists()
            ui.onNodeWithTag("coui-forward-info-icon",useUnmergedTree=true).assertIsDisplayed()
            val master=ui.onNodeWithTag("forward_master").fetchSemanticsNode().boundsInRoot
            assertTrue(info.fetchSemanticsNode().boundsInRoot.bottom<=master.top)
            ui.onNodeWithTag("coui-forward-ntfy-info",useUnmergedTree=true).assertExists()
            ui.onNodeWithTag("coui-forward-ntfy-info-icon",useUnmergedTree=true).assertExists()
            label("转发渠道").performClick();ui.onAllNodesWithText("ntfy").assertCountEquals(2)
            ui.onNodeWithTag("coui-forward-channel-icon-ntfy",useUnmergedTree=true).assertExists()
            ui.onAllNodesWithText("ntfy").onLast().performClick()
            label("保存配置").performClick();ui.onNodeWithText("请输入有效",substring=true).assertExists()
            s.onActivity{a->
                val root=a.window.decorView
                val server=editor(root,"服务器地址")!!;val topic=editor(root,"Topic")!!;val token=editor(root,"访问令牌（选填）")!!
                assertEquals("https://ntfy.sh",server.text.toString());assertEquals("",topic.text.toString())
                assertTrue(token.transformationMethod is PasswordTransformationMethod);assertFalse(token.isSaveEnabled)
                assertFalse(token.isSaveFromParentEnabled);assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO,token.importantForAutofill)
                assertTrue(token.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING!=0)
                server.setText("https://example.invalid");topic.setText("synthetic-private")
            }
            ui.waitForIdle();label("保存配置").performClick();ui.onNodeWithTag("forward_master").assertIsEnabled()
            assertEquals("synthetic-private",NotificationForwarding.settings(app).topic())
            assertFalse(NotificationForwarding.masterEnabled(app))
            label("自动转发").performClick();assertTrue(NotificationForwarding.masterEnabled(app))
            label("自动转发").performClick();assertFalse(NotificationForwarding.masterEnabled(app))
            lateinit var old:EditText
            s.onActivity{a->old=editor(a.window.decorView,"访问令牌（选填）")!!;old.setText("synthetic-unsaved-secret")}
            s.recreate();label("ntfy 配置").assertExists()
            s.onActivity{a->assertEquals("",old.text.toString());assertEquals("",editor(a.window.decorView,"访问令牌（选填）")!!.text.toString())}
            assertFalse(NotificationForwarding.settings(app).hasToken())
        }
    }
    @Test fun classicTelegramProviderSwitchesFormsAndNeverRestoresUnsavedToken()=checkTelegramProvider(ReleaseAppearance.Style.CLASSIC)
    @Test fun couiTelegramProviderSwitchesFormsAndNeverRestoresUnsavedToken()=checkTelegramProvider(ReleaseAppearance.Style.COUI)
    private fun checkTelegramProvider(style:ReleaseAppearance.Style){
        run {
            app.getSharedPreferences("notification_forwarding",0).edit().clear().commit()
            start(style).use{s->
                ui.waitForIdle();nav(s,"设置");label("通知转发").performClick()
                label("转发渠道").performClick();label("Telegram").performClick()
                label("Telegram 配置").assertExists();label("ntfy 配置").assertDoesNotExist()
                if(style==ReleaseAppearance.Style.COUI)
                    ui.onNodeWithTag("coui-forward-telegram-info-icon",useUnmergedTree=true).assertExists()
                assertEquals(NotificationForwarding.TELEGRAM_ID,NotificationForwarding.selectedChannel(app))
                lateinit var old:EditText
                s.onActivity{a->
                    val chat=editor(a.window.decorView,"Chat ID")!!
                    old=editor(a.window.decorView,"Bot Token")!!
                    assertTrue(old.transformationMethod is PasswordTransformationMethod)
                    assertFalse(old.isSaveEnabled);assertFalse(old.isSaveFromParentEnabled)
                    assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO,old.importantForAutofill)
                    assertTrue(old.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING!=0)
                    chat.setText("-100123456789");old.setText("unsaved-synthetic-token")
                }
                ui.waitForIdle()
                assertFalse(NotificationForwarding.masterEnabled(app))
                label("保存配置").performClick()
                ui.onNodeWithText("请检查 Chat ID",substring=true).assertExists()
                label("转发渠道").performClick();label("ntfy").performClick()
                label("ntfy 配置").assertExists();label("Telegram 配置").assertDoesNotExist()
                s.onActivity{assertEquals("",old.text.toString())}
                label("转发渠道").performClick();label("Telegram").performClick()
                label("Telegram 配置").assertExists()
                ui.waitForIdle()
                s.onActivity{a->assertEquals("",editor(a.window.decorView,"Bot Token")!!.text.toString())}
                assertFalse(NotificationForwarding.telegramSettings(app).hasToken())
                assertFalse(NotificationForwarding.masterEnabled(app))
            }
        }
    }

    @Test fun couiCustomProxyUsesFullWidthNativeEditorAndSavesExplicitly(){
        org.robolectric.util.ReflectionHelpers.setStaticField(NotificationIconCatalog::class.java,"current",null)
        app.getSharedPreferences(NotificationIconCatalog.STATE,0).edit().putLong("last_attempt",System.currentTimeMillis()).putLong("last_success",System.currentTimeMillis()).putString("status","ready").commit()
        start(ReleaseAppearance.Style.COUI).use{s->
            nav(s,"设置");label("通知图标").performClick()
            label("图标库").performClick();label("下载线路").performClick()
            label("自定义").performClick()
            label("代理地址").assertExists()
            val editor=ui.onNode(hasSetTextAction())
            editor.performTextReplacement("http://example.invalid")
            label("保存").performClick()
            ui.onNodeWithText("请输入 HTTPS 代理地址",substring=true).assertExists()
            assertEquals("",NotificationIconCatalog.proxy(app))
            editor.performTextReplacement("https://example.invalid");editor.assertTextContains("https://example.invalid")
            ui.onNodeWithText("请输入 HTTPS 代理地址",substring=true).assertDoesNotExist()
            assertEquals("",NotificationIconCatalog.proxy(app))
            label("保存").performClick()
            ui.waitForIdle()
            assertEquals("https://example.invalid",NotificationIconCatalog.proxy(app))
        }
    }
    @Test fun couiPreviewPickerSearchesInstalledApplications(){
        val pkg="synthetic.coui.preview"
        val pm=Shadows.shadowOf(app.packageManager)
        val ai=ApplicationInfo().apply{packageName=pkg;nonLocalizedLabel="预览测试应用"}
        pm.installPackage(PackageInfo().apply{packageName=pkg;applicationInfo=ai})
        pm.addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            ResolveInfo().apply{activityInfo=ActivityInfo().also{it.packageName=pkg;it.applicationInfo=ai;it.nonLocalizedLabel="预览测试应用"}})
        start(ReleaseAppearance.Style.COUI).use{s->
            nav(s,"设置");label("通知图标").performClick()
            label("预览其他应用").performClick()
            label("选择预览应用").assertExists()
            ui.onNodeWithTag("coui-icon-preview-sheet").assertExists()
            ui.waitUntil(5000){ui.onAllNodesWithText("预览测试应用").fetchSemanticsNodes().isNotEmpty()}
            val header=ui.onNodeWithTag("coui-preview-header").fetchSemanticsNode().boundsInRoot
            val search=ui.onNodeWithTag("coui-preview-search").fetchSemanticsNode().boundsInRoot
            val row=ui.onNodeWithTag("coui-preview-row-"+pkg).fetchSemanticsNode().boundsInRoot
            assertEquals(header.left,search.left,2f)
            assertEquals(header.right,search.right,2f)
            assertEquals(search.left,row.left,2f)
            assertTrue(row.top>=search.bottom)
            val modeBefore=NotificationIconCatalog.mode(app)
            ui.onNodeWithText("ANIP 图标").performClick()
            assertEquals(modeBefore,NotificationIconCatalog.mode(app))
            ui.onNodeWithText("搜索应用名称或包名",useUnmergedTree=true).performClick()
            val editor=ui.onNode(hasSetTextAction())
            editor.performTextInput("unmatched")
            label("没有匹配的应用").assertExists()
            editor.performTextReplacement("synthetic.coui.preview")
            ui.onNode(hasText("预览测试应用") and hasClickAction()).performClick()
            ui.waitForIdle()
            label("选择预览应用").assertExists()
        }
    }
    private fun installSyntheticClient():String {
        val pkg="synthetic.compose.client";val id="synthetic-registration-id-0123456789-ABCDEFG"
        val pm=Shadows.shadowOf(app.packageManager)
        pm.installPackage(PackageInfo().apply{packageName=pkg;applicationInfo=ApplicationInfo().also{it.packageName=pkg;it.nonLocalizedLabel="测试应用"}})
        ClientRegistrationStore.state(app,pkg,"").edit().putString("client_package",pkg).putString("mini_program","")
            .putString("result","APP_REGISTRATION_ACCEPTED").putString("registration_id",id).putString("signer","synthetic").commit()
        pm.addResolveInfoForIntent(Intent(RegistrationCallbackFrame.ACTION),ResolveInfo().apply{serviceInfo=ServiceInfo().also{it.packageName=pkg;it.name=pkg+".PushService"}})
        return id
    }
    @Test fun couiIndependentCardsKeepStatusAndProviderFiltersDuringSearch(){
        val pm=Shadows.shadowOf(app.packageManager)
        fun fixture(pkg:String,label:String,sdk:String,registered:Boolean){
            val ai=ApplicationInfo().apply{packageName=pkg;nonLocalizedLabel=label}
            val services=sdk.split("|").map{className->ServiceInfo().apply{packageName=pkg;name=className;applicationInfo=ai}}.toTypedArray()
            pm.installPackage(PackageInfo().apply{packageName=pkg;applicationInfo=ai;this.services=services})
            pm.addResolveInfoForIntent(Intent(RegistrationCallbackFrame.ACTION),
                ResolveInfo().apply{serviceInfo=ServiceInfo().also{it.packageName=pkg;it.name=pkg+".Callback";it.applicationInfo=ai}})
            if(registered)ClientRegistrationStore.state(app,pkg,"").edit()
                .putString("client_package",pkg).putString("mini_program","").putString("result","APP_REGISTRATION_ACCEPTED")
                .putString("registration_id","synthetic-registration-id-1234567890-XYZ").putString("signer","synthetic").commit()
        }
        fixture("synthetic.coui.tpns.a","已登记测试应用","com.tencent.android.tpush.service.XGPushService|com.umeng.message.UmengService",true)
        fixture("synthetic.coui.tpns.b","未登记测试应用","com.tencent.android.tpush.service.XGPushService",false)
        fixture("synthetic.coui.getui","其他渠道测试应用","com.igexin.sdk.PushService",false)
        start(ReleaseAppearance.Style.COUI).use{s->
            nav(s,"应用")
            ui.waitUntil(5000){listOf("已登记测试应用","未登记测试应用","其他渠道测试应用").all{ui.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()}}
            label("已登记测试应用").assertExists();label("未登记测试应用").assertExists();label("其他渠道测试应用").assertExists()
            label("筛选").assertDoesNotExist()
            val status=ui.onNodeWithTag("coui-filter-status")
            val provider=ui.onNodeWithTag("coui-filter-provider")
            status.assertIsNotSelected();provider.assertIsNotSelected()
            val sb=status.fetchSemanticsNode().boundsInRoot
            val pb=provider.fetchSemanticsNode().boundsInRoot
            assertEquals(sb.center.y,pb.center.y,1f)
            assertTrue(pb.left>sb.right)
            val tag="synthetic.coui.tpns.a"+0.toChar()
            val firstCard=ui.onNodeWithTag("coui-app-card:"+tag,useUnmergedTree=true)
            firstCard.assertExists()
            val cardBounds=firstCard.fetchSemanticsNode().boundsInRoot
            val searchBounds=ui.onNode(hasSetTextAction(),useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            assertEquals("filter and card must share the left inset",sb.left,cardBounds.left,1f)
            assertEquals("search and card must share the left inset",searchBounds.left,cardBounds.left,1f)
            assertEquals("search and card must share the right inset",searchBounds.right,cardBounds.right,1f)
            val icon=ui.onNodeWithTag("coui-app-icon:"+tag,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            assertTrue("48dp icon required",icon.width>=48f&&icon.height>=48f)
            ui.onNodeWithTag("coui-app-status:"+tag,useUnmergedTree=true).assertExists()
            val badge=ui.onNodeWithTag("coui-app-status:"+tag,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            val tpns=ui.onNodeWithTag("coui-app-sdk:"+tag+":TPNS",useUnmergedTree=true)
            val umeng=ui.onNodeWithTag("coui-app-sdk:"+tag+":UMENG",useUnmergedTree=true)
            ui.onNode(hasAnyAncestor(hasTestTag("coui-app-sdk:"+tag+":TPNS")) and hasText("TPNS"),useUnmergedTree=true).assertExists()
            ui.onNode(hasAnyAncestor(hasTestTag("coui-app-sdk:"+tag+":UMENG")) and hasText("友盟"),useUnmergedTree=true).assertExists()
            val tb=tpns.fetchSemanticsNode().boundsInRoot
            val ub=umeng.fetchSemanticsNode().boundsInRoot
            assertTrue("SDK must occupy a separate row below status",tb.top>=badge.bottom-1f)
            assertEquals(tb.center.y,ub.center.y,1f)
            assertEquals("Status and SDK pill heights must match",badge.height,tb.height,1f)
            assertEquals("All SDK pill heights must match",tb.height,ub.height,1f)
            assertTrue("SDK badges must have separate geometry",ub.left>tb.right)
            ui.onNode(hasAnyAncestor(hasTestTag("coui-app-sdk:synthetic.coui.getui"+0.toChar()+":GETUI")) and hasText("个推"),useUnmergedTree=true).assertExists()
            ui.onNodeWithText("TPNS · 友盟").assertDoesNotExist()
            ui.onNodeWithTag("coui-filter-provider").performClick()
            ui.onNodeWithText("TPNS  ",substring=true).performClick()
            ui.onNodeWithTag("coui-filter-provider").assertIsSelected()
            label("其他渠道测试应用").assertDoesNotExist()
            label("已登记测试应用").assertExists();label("未登记测试应用").assertExists()
            ui.onNodeWithTag("coui-filter-status").performClick()
            ui.onNodeWithText("未注册  ",substring=true).performClick()
            ui.onNodeWithTag("coui-filter-status").assertIsSelected()
            label("已登记测试应用").assertDoesNotExist();label("未登记测试应用").assertExists()
            ui.onNodeWithText("应用名称或包名",useUnmergedTree=true).performClick()
            ui.onNode(hasSetTextAction()).performTextInput("synthetic.coui")
            label("未登记测试应用").assertExists()
            label("已登记测试应用").assertDoesNotExist();label("其他渠道测试应用").assertDoesNotExist()
            s.onActivity{it.onBackPressed()}
            ui.onNodeWithTag("coui-filter-provider").assertExists()
            label("未登记测试应用").assertExists();label("其他渠道测试应用").assertDoesNotExist()
        }
    }

    @Test fun colorOsAppSearchIsLinkedAndOpensRealClientDetails(){
        val id=installSyntheticClient()
        start(ReleaseAppearance.Style.COUI).use{s->
            nav(s,"应用");ui.waitUntil(5000){ui.onAllNodesWithText("测试应用").fetchSemanticsNodes().isNotEmpty()};label("筛选").assertDoesNotExist()
            ui.onNodeWithTag("coui-app-sdk:synthetic.compose.client"+0.toChar(),useUnmergedTree=true).assertDoesNotExist()
            label("全部状态").performClick()
            ui.onNodeWithText("未注册  ", substring = true).performClick()
            label("测试应用").assertDoesNotExist()
            label("未注册").performClick()
            ui.onNodeWithText("全部状态  ", substring = true).performClick()
            label("测试应用").assertExists()
            ui.onNodeWithText("应用名称或包名",useUnmergedTree=true).performClick()
            ui.onNode(hasSetTextAction()).performTextInput("no-such-package")
            label("没有匹配的应用").assertExists()
            ui.onNode(hasSetTextAction()).performTextReplacement("synthetic")
            label("测试应用").performClick()
            label("RegistrationID").assertExists();label(id).assertExists()
            s.onActivity{it.onBackPressed()};label("测试应用").assertExists()
        }
    }
    @Test fun clientListSearchOpensAlwaysVisibleRegistrationAndReturnsToSearch(){
        val id=installSyntheticClient()
        start().use{s->
            nav(s,"应用");ui.waitUntil(5000){ui.onAllNodesWithText("测试应用").fetchSemanticsNodes().isNotEmpty()};ui.onNodeWithContentDescription("应用名称或包名").performTextInput("nomatch")
            label("没有匹配的应用").assertExists()
            ui.onNodeWithContentDescription("清空搜索").performClick()
            ui.onNodeWithContentDescription("应用名称或包名").performTextInput("synthetic")
            label("测试应用").performClick();label("RegistrationID").assertExists();label(id).assertExists()
            label("以应用身份推送通知").assertExists();label("暂停推送").assertIsEnabled()
            label("失败时由推送服务发送").assertExists();label("Zygisk 伪装").assertExists()
            s.onActivity{it.onBackPressed()};label("测试应用").assertExists()
            ui.onNodeWithContentDescription("应用名称或包名").assertTextContains("synthetic")
        }
    }
}
