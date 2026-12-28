package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.app.NotificationManager;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk = 33)
public class LiquidContractTest {
    @Test public void dismissedTaskStaysAbsentFromQueryAfterRepeatedClientUpdates() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        String app = "com.example.liquid", trace = "synthetic-dismissed";
        var info = new android.content.pm.PackageInfo(); info.packageName = app;
        info.applicationInfo = new android.content.pm.ApplicationInfo(); info.applicationInfo.packageName = app;
        info.signatures = new android.content.pm.Signature[]{new android.content.pm.Signature("abcd")};
        org.robolectric.Shadows.shadowOf(c.getPackageManager()).installPackage(info);
        String key = SdkRequest.hash(app + "\u0000" + trace);
        var task = new org.json.JSONObject().put("app", app).put("trace", trace)
                .put("signer", LiquidTasks.identity(c, app)).put("active", true).put("dismissed", true).put("nonce", "test");
        c.getSharedPreferences(LiquidTasks.STATE, 0).edit()
                .putString("tasks", new org.json.JSONObject().put(key, task).toString()).commit();
        assertTrue(LiquidTasks.query(c, app).isEmpty());
        LiquidTasks.update(c, app, 2, app, trace, 1, "合成进度", null, null, 40, null);
        assertTrue(LiquidTasks.query(c, app).isEmpty());
        var saved = new org.json.JSONObject(c.getSharedPreferences(LiquidTasks.STATE, 0).getString("tasks", "{}"));
        assertFalse(saved.getJSONObject(key).getBoolean("active"));
        assertEquals(0, c.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }
    @Test public void parcelActionPreservesChineseAndSpecialCharacters() {
        Parcel p = Parcel.obtain();
        try {
            p.writeInt(1); p.writeInt(4); p.writeString("com.example.Main"); p.writeString("sample://路径?x=a%26b");
            p.writeString("{\"a\":\"中文 & +\"}"); p.writeString("com.example.app"); p.setDataPosition(0);
            var action = LiquidTasks.Action.read(p);
            assertEquals(4, action.type()); assertEquals("{\"a\":\"中文 & +\"}", action.params());
            assertEquals(0, p.dataAvail());
        } finally { p.recycle(); }
    }
    @Test public void legacyRendererUsesStableOngoingProgressAndTerminalRemovesOngoing() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        org.json.JSONObject task = new org.json.JSONObject().put("status", 1).put("percent", 25).put("active", true).put("nonce", "synthetic");
        var active = LiquidTasks.build(c, c, "test", "key", task, "测试", "合成进度");
        assertTrue((active.flags & android.app.Notification.FLAG_ONGOING_EVENT) != 0);
        assertNotNull(active.contentIntent); assertNotNull(active.deleteIntent);
        assertEquals(25, active.extras.getInt(android.app.Notification.EXTRA_PROGRESS));
        task.put("status", 8).put("active", false);
        var done = LiquidTasks.build(c, c, "test", "key", task, "测试", "已完成");
        assertEquals(0, done.flags & android.app.Notification.FLAG_ONGOING_EVENT);
    }
    @Test public void binderRejectsSpoofedOwnerAndKeepsDescriptor() throws Exception {
        LiquidService service = Robolectric.buildService(LiquidService.class).create().get();
        IBinder binder = service.onBind(new Intent());
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            binder.transact(IBinder.INTERFACE_TRANSACTION, d, r, 0); r.setDataPosition(0);
            assertEquals(LiquidService.DESCRIPTOR, r.readString());
        } finally { d.recycle(); r.recycle(); }
        d = Parcel.obtain(); r = Parcel.obtain();
        try {
            d.writeInterfaceToken(LiquidService.DESCRIPTOR); d.writeString("com.not.installed");
            binder.transact(2, d, r, 0); r.setDataPosition(0);
            Parcel reply = r; assertThrows(Exception.class, reply::readException);
        } finally { d.recycle(); r.recycle(); }
    }
}
