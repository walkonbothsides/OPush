package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.Signature;
import android.os.Bundle;
import java.util.Calendar;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk = 33)
public class SdkCommandsTest {
    Context c; static final String APP = "com.example.client";
    @Before public void setup() throws Exception {
        c = RuntimeEnvironment.getApplication();
        PackageInfo info = new PackageInfo(); info.packageName = APP; info.signatures = new Signature[]{new Signature("abcd")};
        info.applicationInfo = new ApplicationInfo(); info.applicationInfo.packageName = APP;
        info.applicationInfo.uid = android.os.Process.myUid();
        Shadows.shadowOf(c.getPackageManager()).installPackage(info);
        pin(""); pin("com.example.mini");
    }
    Bundle request(int command, String mini) throws Exception {
        Bundle b = new Bundle(); b.putInt("type", command); b.putString("appPackage", APP);
        b.putString("appKey", "synthetic-key"); b.putString("appSecret", "synthetic-secret");
        b.putString("sdkVersion", "3.7.0"); b.putString("registerID", "synthetic-id" );
        b.putString("extra", new JSONObject().put("miniProgramPkg", mini).toString()); return b;
    }
    void pin(String mini) throws Exception {
        var r = new SdkRequest(request(12289, mini));
        ClientRegistrationStore.state(c, APP, mini).edit().putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "synthetic-id").putString("credential_fingerprint", r.credentialFingerprint())
                .putString("signer", r.signer(c)).commit();
    }
    @Test public void pauseSwitchAndSettingsRemainIsolatedAndSurviveReregistrationMerge() throws Exception {
        var mini = ClientRegistrationStore.state(c, APP, "com.example.mini");
        SdkCommandDispatcher.handle(c, request(12299, "com.example.mini"), android.os.Process.myUid());
        assertTrue(mini.getBoolean("paused", false));
        assertFalse(ClientRegistrationStore.state(c, APP).getBoolean("paused", false));
        assertFalse(ClientPushPolicy.allows(c, APP, "com.example.mini", Calendar.getInstance()));
        SdkCommandDispatcher.handle(c, request(12300, "com.example.mini"), android.os.Process.myUid());
        assertTrue(ClientPushPolicy.allows(c, APP, "com.example.mini", Calendar.getInstance()));
        SdkCommandDispatcher.handle(c, request(12317, "com.example.mini"), android.os.Process.myUid());
        assertEquals(2, mini.getInt("notification_switch", 0));
        SdkCommandDispatcher.handle(c, request(12316, "com.example.mini"), android.os.Process.myUid());
        assertEquals(1, mini.getInt("notification_switch", 0));
        Bundle type = request(12307, ""); type.putString("params", "5");
        SdkCommandDispatcher.handle(c, type, android.os.Process.myUid());
        assertEquals(5, ClientRegistrationStore.state(c, APP).getInt("notification_type", 0));
        SdkCommandDispatcher.handle(c, request(12308, ""), android.os.Process.myUid());
        assertFalse(ClientRegistrationStore.state(c, APP).contains("notification_type"));
    }
    @Test public void credentialsCallerAndMalformedInputsCannotMutateAnotherPartition() throws Exception {
        Bundle bad = request(12299, ""); bad.putString("appSecret", "other");
        SdkCommandDispatcher.handle(c, bad, -1);
        SdkCommandDispatcher.handle(c, request(12299, ""), android.os.Process.myUid() + 1);
        bad.putString("type", "12299"); SdkCommandDispatcher.handle(c, bad, -1);
        assertFalse(ClientRegistrationStore.state(c, APP).getBoolean("paused", false));
        assertFalse(ClientRegistrationStore.state(c, APP).getAll().toString().contains("synthetic-secret"));
    }
    @Test public void weeklyWindowValidatesAndUsesMondayOneInclusiveMinutes() throws Exception {
        String time = "{\"weekDays\":\"1&3&\",\"startHour\":10,\"startMin\":0,\"endHour\":11,\"endMin\":30}";
        ClientPushPolicy.validateTime(time);
        ClientRegistrationStore.state(c, APP).edit().putString("push_time", time).commit();
        Calendar now = Calendar.getInstance(); now.set(2026, Calendar.OCTOBER, 19, 10, 0);
        assertTrue(ClientPushPolicy.allows(c, APP, "", now));
        now.set(Calendar.HOUR_OF_DAY, 12); assertFalse(ClientPushPolicy.allows(c, APP, "", now));
        assertThrows(Exception.class, () -> ClientPushPolicy.validateTime(time.replace("1&3&", "9&")));
        assertThrows(Exception.class, () -> ClientPushPolicy.validateTime(time.replace("11", "9")));
    }
    @Test public void miniRemovalRetainsHostAndNeverResurrectsLegacyState() throws Exception {
        ClientRegistrationStore.remove(c, APP, "com.example.mini");
        assertFalse(ClientRegistrationStore.accepted(c, APP, "com.example.mini"));
        assertTrue(ClientRegistrationStore.accepted(c, APP));
        ClientRegistrationStore.remove(c, APP, "");
        assertFalse(ClientRegistrationStore.accepted(c, APP));
    }
    @Test public void interruptedUnregistrationRetainsCleanupAuthorizationWithoutAcceptingOldRegistration() throws Exception {
        var state = ClientRegistrationStore.state(c, APP);
        state.edit().putBoolean("cloud_unregistration_confirmed", true).commit();
        assertFalse(ClientRegistrationStore.accepted(c, APP));
        ClientRegistrationStore.authorize(c, new SdkRequest(request(12290, "")), -1);
        assertThrows(IllegalStateException.class, () -> ClientRegistrationStore.authorize(c, new SdkRequest(request(12306, "")), -1));
        assertFalse(ClientPushPolicy.allows(c, APP, "", Calendar.getInstance()));
        ClientRegistrationStore.remove(c, APP, "");
        ClientRegistrationStore.authorize(c, new SdkRequest(request(12290, "")), -1);
        assertFalse(ClientRegistrationStore.accepted(c, APP));
    }
    @Test public void callbackEncryptsCommandAndKeepsMiniRoutingOutsideCipher() throws Exception {
        Bundle b = request(12306, "com.example.mini");
        for (boolean aes : new boolean[]{false, true}) {
            var i = RegistrationCallbackFrame.encodeCommand(null, b, 12306, 0, "0",
                    (v, a) -> (a ? "AES:" : "DES:") + v, aes);
            assertEquals((aes ? "AES:" : "DES:") + "12306", i.getStringExtra("command"));
            assertEquals("com.example.mini", i.getStringExtra("miniProgramPkg"));
        }
    }
    @Test public void ledgerCancellationUsesMessageAndOwnerAndLeavesOtherAppNotifications() throws Exception {
        var nm = c.getSystemService(android.app.NotificationManager.class);
        nm.createNotificationChannel(new android.app.NotificationChannel("test", "test", 3));
        for (String app : new String[]{APP, "com.example.other"}) {
            nm.notify(app, 9, new android.app.Notification.Builder(c, "test").setSmallIcon(1).build());
            var edit = c.getSharedPreferences(NotificationLedger.STATE, 0).edit();
            NotificationLedger.append(c, edit, NotificationLedger.entry(app, "", "message", app, 9,
                    new NotificationPublisher.Result(c.getPackageName(), "local"))); edit.commit();
        }
        NotificationLedger.cancel(c, APP, "", new org.json.JSONArray("[{\"EXTRA_MESSAGE_ID\":\"message\",\"EXTRA_NOTIFY_ID\":9}]"));
        assertEquals(1, nm.getActiveNotifications().length);
        assertEquals("com.example.other", nm.getActiveNotifications()[0].getTag());
        assertTrue(NotificationLedger.notifiedScopes(c).contains(APP + "\u0000"));
    }
}
