package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk = 33)
public class NotificationClickIntentTest {
    static final String APP = "com.example.client";
    Context c;
    @Before public void setup() {
        c = RuntimeEnvironment.getApplication();
        install(APP); install("com.example.browser");
        route(APP, "Home", new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(APP));
        route(APP, "Detail", new Intent("example.DETAIL").setPackage(APP));
        route(APP, "Detail", new Intent(Intent.ACTION_VIEW, Uri.parse("sample://detail/42")).setPackage(APP));
    }
    void install(String app) {
        var p = new PackageInfo(); p.packageName = app;
        p.signatures = new android.content.pm.Signature[]{new android.content.pm.Signature("abcd")};
        p.applicationInfo = new ApplicationInfo(); p.applicationInfo.packageName = app;
        p.applicationInfo.uid = android.os.Process.myUid() + 1; p.applicationInfo.enabled = true;
        Shadows.shadowOf(c.getPackageManager()).installPackage(p);
    }
    android.content.pm.ActivityInfo route(String app, String name, Intent intent) {
        var pm = Shadows.shadowOf(c.getPackageManager());
        var a = pm.addActivityIfNotPresent(new ComponentName(app, app + "." + name));
        a.exported = true; a.enabled = true; a.applicationInfo.enabled = true;
        var r = new ResolveInfo(); r.activityInfo = a;
        pm.addResolveInfoForIntent(intent, r); return a;
    }
    McsNotificationMessage message(int type) {
        var m = new McsNotificationMessage(); m.appPackage = APP; m.clickActionType = type;
        m.actionParameters = "{\"page\":\"详情 & +\",\"id\":42,\"enabled\":true}"; return m;
    }
    @Test public void actionAndComponentClicksKeepExtrasAndDoNotOpenHome() throws Exception {
        for (int type : new int[]{1, 4}) {
            var m = message(type); m.clickActionActivity = type == 1 ? "example.DETAIL" : APP + ".Detail";
            Intent i = NotificationClickIntent.resolve(c, m);
            assertEquals(new ComponentName(APP, APP + ".Detail"), i.getComponent());
            assertEquals("详情 & +", i.getStringExtra("page"));
            assertEquals("42", i.getStringExtra("id")); assertEquals("true", i.getStringExtra("enabled"));
        }
    }
    @Test public void schemeKeepsUrlAndStringExtrasAndIntentUriCannotEscapeOwnerOrGrantAccess() throws Exception {
        var m = message(5); m.clickActionUrl = "sample://detail/42";
        Intent i = NotificationClickIntent.resolve(c, m);
        assertEquals(Uri.parse("sample://detail/42"), i.getData());
        assertEquals(APP + ".Detail", i.getComponent().getClassName());
        assertEquals("详情 & +", i.getStringExtra("page"));
        m.clickActionUrl = "intent://detail/42#Intent;scheme=sample;package=" + APP
                + ";component=" + APP + "/.Detail;launchFlags=0x000000c3;S.original=value;end";
        i = NotificationClickIntent.resolve(c, m);
        assertEquals(APP + ".Detail", i.getComponent().getClassName());
        assertEquals("value", i.getStringExtra("original"));
        assertNull(i.getSelector()); assertNull(i.getClipData());
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, i.getFlags());
        m.clickActionUrl = "intent://detail/42#Intent;scheme=sample;component=another.app/.Detail;end";
        assertEquals(APP + ".Home", NotificationClickIntent.resolve(c, m).getComponent().getClassName());
    }
    @Test public void webClickEncodesParametersAndPreservesExistingQuery() throws Exception {
        var m = message(2); m.clickActionUrl = "https://example.org/detail?existing=yes";
        Uri expected = Uri.parse(m.clickActionUrl).buildUpon().appendQueryParameter("page", "详情 & +")
                .appendQueryParameter("id", "42").appendQueryParameter("enabled", "true").build();
        route("com.example.browser", "Web", new Intent(Intent.ACTION_VIEW, expected).addCategory(Intent.CATEGORY_BROWSABLE));
        Intent i = NotificationClickIntent.resolve(c, m);
        assertEquals("com.example.browser", i.getComponent().getPackageName());
        assertEquals("详情 & +", i.getData().getQueryParameter("page"));
        assertEquals("yes", i.getData().getQueryParameter("existing"));
    }
    @Test public void differentNotificationsKeepIndependentPendingIntentsEvenForSameActivity() throws Exception {
        var first = message(4); first.clickActionActivity = APP + ".Detail";
        var a = NotificationClickIntent.create(c, first, "Aa");
        var second = message(4); second.clickActionActivity = APP + ".Detail"; second.actionParameters = "{\"id\":43}";
        var b = NotificationClickIntent.create(c, second, "BB"); // Aa/BB have the same Java string hash.
        assertNotEquals(a, b);
        assertEquals("42", Shadows.shadowOf(a).getSavedIntent().getStringExtra("id"));
        assertEquals("43", Shadows.shadowOf(b).getSavedIntent().getStringExtra("id"));
        assertEquals(a, NotificationClickIntent.create(c, first, "Aa"));
    }
    @Test public void preparingReplacementDoesNotMutateClickOnUnreplacedNotification() throws Exception {
        var first = message(4); first.clickActionActivity = APP + ".Detail";
        var old = NotificationClickIntent.create(c, first, "same-slot");
        var next = message(4); next.clickActionActivity = APP + ".Detail"; next.actionParameters = "{\"id\":43}";
        var replacement = NotificationClickIntent.create(c, next, "same-slot");
        assertNotEquals(old, replacement);
        assertEquals("42", Shadows.shadowOf(old).getSavedIntent().getStringExtra("id"));
        assertEquals("43", Shadows.shadowOf(replacement).getSavedIntent().getStringExtra("id"));
    }
    @Test public void disabledAppStaysDisabledUntilClickAndOptOutCancelsThaw() throws Exception {
        var packages = c.getPackageManager();
        packages.setApplicationEnabledSetting(APP, PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, 0);
        assertFalse(NotificationThaw.enabled(c));
        NotificationThaw.setEnabled(c, true);
        var detail = message(4);
        detail.clickActionActivity = APP + ".Detail";
        var pending = NotificationClickIntent.create(c, detail, "frozen", 12);
        assertNotNull(pending);
        Intent carrier = Shadows.shadowOf(pending).getSavedIntent();
        assertEquals(NotificationClickRelayActivity.class.getName(), carrier.getComponent().getClassName());
        Intent target = carrier.getParcelableExtra(NotificationClickRelayActivity.EXTRA_TARGET_INTENT);
        assertEquals(APP + ".Detail", target.getComponent().getClassName());
        assertEquals("42", target.getStringExtra("id"));
        assertTrue(NotificationThaw.disabled(c, APP));
        int uid = carrier.getIntExtra(NotificationClickRelayActivity.EXTRA_UID, -1);
        assertEquals(packages.getPackageUid(APP, 0), uid);
        NotificationThaw.setEnabled(c, false);
        String signer = carrier.getStringExtra(NotificationClickRelayActivity.EXTRA_SIGNER);
        assertEquals(SdkRequest.signer(c, APP), signer);
        assertFalse(NotificationThaw.enable(c, APP, "", uid, signer));
        assertTrue(NotificationThaw.disabled(c, APP));
    }

    @Test public void enabledTargetStillRequiresMatchingUidAndSigner() throws Exception {
        int uid = c.getPackageManager().getPackageUid(APP, 0);
        String signer = SdkRequest.signer(c, APP);
        assertFalse(NotificationThaw.enable(c, APP, "", uid + 1, signer));
        assertFalse(NotificationThaw.enable(c, APP, "", uid, "old-signer"));
        assertTrue(NotificationThaw.enable(c, APP, "", uid, signer));
    }

    @Test public void disabledActivityAndLauncherAliasAreSkippedDuringThaw() throws Exception {
        NotificationThaw.setEnabled(c, true);
        var packages = c.getPackageManager();
        route(APP, "Alternative", new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(APP));
        packages.setApplicationEnabledSetting(APP, PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, 0);
        for (String name : new String[]{"Detail", "Home"}) {
            packages.setComponentEnabledSetting(new ComponentName(APP, APP + "." + name),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        }
        var detail = message(4);
        detail.clickActionActivity = APP + ".Detail";
        assertEquals(APP + ".Alternative", NotificationClickIntent.resolve(c, detail).getComponent().getClassName());
    }

    @Test public void relayCarrierKeepsResolvedTargetAndExtras() throws Exception {
        var m = message(0);
        var direct = NotificationClickIntent.create(c, m, "direct", 11,
                new NotificationClickContext(17, "global-17"));
        var relay = NotificationClickIntent.create(c, m, "relay", 12,
                new NotificationClickContext(17, "global-17"), true);
        Intent carrier = Shadows.shadowOf(relay).getSavedIntent();
        assertEquals(NotificationClickRelayActivity.class.getName(), carrier.getComponent().getClassName());
        Intent target = (Intent) carrier.getParcelableExtra(NotificationClickRelayActivity.EXTRA_TARGET_INTENT);
        assertNotNull(target);
        assertEquals(Shadows.shadowOf(direct).getSavedIntent().getComponent(), target.getComponent());
        assertEquals("详情 & +", target.getStringExtra("page"));
        assertEquals(8196, target.getIntExtra("message", 0));
    }
    @Test public void malformedMissingAndUnexportedTargetsFallBackWithoutUnsafeData() throws Exception {
        var m = message(4); m.clickActionActivity = APP + ".Missing";
        assertEquals(APP + ".Home", NotificationClickIntent.resolve(c, m).getComponent().getClassName());
        assertTrue(ServiceEventLog.read(c).contains("跳转目标不可用，改为打开应用首页"));
        var privateActivity = route(APP, "Private", new Intent("example.PRIVATE").setPackage(APP));
        privateActivity.exported = false; privateActivity.applicationInfo.uid = android.os.Process.myUid() + 1;
        m.clickActionActivity = APP + ".Private";
        assertEquals(APP + ".Home", NotificationClickIntent.resolve(c, m).getComponent().getClassName());
        m.clickActionType = 5; m.clickActionUrl = "content://example/private";
        assertEquals(APP + ".Home", NotificationClickIntent.resolve(c, m).getComponent().getClassName());
        m.clickActionType = 0; m.actionParameters = "not-json";
        Intent fallback = NotificationClickIntent.resolve(c, m);
        assertEquals(APP + ".Home", fallback.getComponent().getClassName());
        assertEquals(8196, fallback.getIntExtra("message", 0));
        m.clickActionType = 3;
        assertNull(NotificationClickIntent.create(c, m, "no-action"));
    }

    @Test public void contentClickCarriesOriginalMessageContextAndEncryptedJump() throws Exception {
        var m = message(0);
        m.notifyId = 2099279119; m.channelId = "base"; m.classifyChannelId = "classify";
        m.serviceChannelId = "service"; m.secondaryActionType = 2;
        m.secondaryActionActivity = APP + ".Secondary";
        m.secondaryActionUrl = "https://example.org/次?a=1&b=+";
        m.secondaryActionParameters = "{\"名称\":\"中文 & +\"}";
        byte[] key = "0123456789abcdef".getBytes(StandardCharsets.UTF_8);
        Intent i = NotificationClickIntent.resolve(c, m, new NotificationClickContext(73, "global-73"),
                () -> key.clone());
        assertEquals(APP + ".Home", i.getComponent().getClassName());
        assertEquals(8196, i.getIntExtra("message", 0));
        assertEquals(73, i.getIntExtra("messageID", -1));
        assertEquals("global-73", i.getStringExtra("uniqueID"));
        assertEquals(APP, i.getStringExtra("appPackage"));
        assertEquals(2099279119, i.getIntExtra("notifyID", -1));
        assertEquals(0, i.getIntExtra("userActionType", -1));
        assertEquals("click", i.getStringExtra("button_form_scene"));
        String json = decrypt(i.getStringExtra("messageJumpContent"), key);
        JSONObject jump = new JSONObject(json);
        assertEquals("service", jump.getString("channelId"));
        assertEquals(2, jump.getInt("secondaryActionType"));
        assertEquals("https://example.org/次?a=1&b=+", jump.getString("secondaryActionUrl"));
        assertEquals("{\"名称\":\"中文 & +\"}", jump.getString("secondaryActionParams"));
        assertEquals("{\"page\":\"详情 & +\",\"id\":42,\"enabled\":true}", jump.getString("actionParams"));
    }

    @Test public void miniProgramContextUsesHostAndMiniPackagesIndependently() throws Exception {
        var m = message(0); m.appPackage = "com.example.mini"; m.hostPackage = APP;
        Intent i = NotificationClickIntent.resolve(c, m, new NotificationClickContext(9, "g"), () -> null);
        assertEquals(APP, i.getStringExtra("appPackage"));
        assertEquals("com.example.mini", i.getStringExtra("miniProgramPkg"));
        assertNull(i.getStringExtra("messageJumpContent"));
        assertTrue(ServiceEventLog.read(c).contains("跳转上下文加密失败"));
    }

    static String decrypt(String value, byte[] key) throws Exception {
        byte[] bytes = new byte[value.length() / 2];
        for (int i = 0; i < bytes.length; i++)
            bytes[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(new byte[16]));
        return new String(cipher.doFinal(bytes), StandardCharsets.UTF_8);
    }
}
