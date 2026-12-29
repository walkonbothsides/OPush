package com.coloros.mcs;

import static org.junit.Assert.*;
import android.app.ActivityManager;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import java.net.ProtocolException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = McsMessageDeliveryTest.IconCatalog.class,
        instrumentedPackages = "com.coloros.mcs.NotificationIconCatalog")
public class McsMessageDeliveryTest {
    private static final String APP = "synthetic.push.client", OTHER = "synthetic.other.client", MINI = "synthetic.mini.client";
    private Context base;
    private DeliveryContext context;

    @Before public void prepare() throws Exception {
        base = RuntimeEnvironment.getApplication();
        // Positive delivery fixtures model the user granting the Android 13 runtime permission.
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        context = new DeliveryContext(base);
        IconCatalog.rule = null;
        install(APP); install(OTHER);
        register(APP, ""); register(OTHER, ""); register(APP, MINI);
        foreground(null);
    }

    @org.robolectric.annotation.Implements(NotificationManager.class)
    public static class Delegate extends org.robolectric.shadows.ShadowNotificationManager {
        static android.app.Notification attempted;
        static boolean reject;
        static boolean disabled;

        @org.robolectric.annotation.Implementation(minSdk = 29)
        protected boolean canNotifyAsPackage(String pkg) { return APP.equals(pkg); }

        @org.robolectric.annotation.Implementation(minSdk = 26)
        protected android.app.NotificationChannel getNotificationChannel(String id) {
            return new android.app.NotificationChannel(id, "Synthetic",
                    disabled ? NotificationManager.IMPORTANCE_NONE : NotificationManager.IMPORTANCE_DEFAULT);
        }

        @org.robolectric.annotation.Implementation(minSdk = 29)
        protected void notifyAsPackage(String pkg, String tag, int id, android.app.Notification item) {
            attempted = item;
            if (reject) throw new SecurityException("synthetic revocation");
        }
    }

    @Test @Config(shadows = Delegate.class)
    public void disabledDelegatedChannelDoesNotBlockAnotherAppInBatch() throws Exception {
        Delegate.disabled = true;
        Delegate.attempted = null;
        byte[] batch = join(push(6, "1", notification(APP, "", "blocked", 44, false, false)),
                push(7, "4", data(OTHER, "", 4, "", null, false)));
        var result = CnNotificationReceipt.receivePlaintext(context, batch, 5);
        assertEquals(7, result.cursor);
        assertFalse(result.posted);
        assertNull(Delegate.attempted);
        assertEquals(0, notifications().length);
        assertEquals(1, context.delivered.size());
        assertEquals(OTHER, context.delivered.get(0).getPackage());
        assertFalse(CnNotificationReceipt.receivePlaintext(context, batch, 5).dataDispatched);
        assertEquals(1, context.delivered.size());
    }

    @Test @Config(shadows = Delegate.class)
    public void onlyLocalFallbackShowsTheSourceApplicationAsSubtext() throws Exception {
        Delegate.disabled = false;
        Delegate.reject = false;
        Delegate.attempted = null;
        receive(1, "1", notification(APP, "", "delegated", 44, false, false));
        assertNotNull(Delegate.attempted);
        assertNull(Delegate.attempted.extras.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT));
        assertEquals(0, notifications().length);
        Delegate.reject = true;
        Delegate.attempted = null;
        receive(2, "1", notification(APP, "", "fallback", 45, false, false));
        assertNotNull(Delegate.attempted);
        assertNull(Delegate.attempted.extras.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT));
        assertEquals(1, notifications().length);
        assertEquals(APP, notifications()[0].getNotification().extras.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT));
    }

    private void install(String app) {
        var pm = Shadows.shadowOf(base.getPackageManager());
        PackageInfo info = new PackageInfo(); info.packageName = app; info.versionCode = 100;
        info.applicationInfo = new ApplicationInfo(); info.applicationInfo.packageName = app; info.applicationInfo.enabled = true;
        info.requestedPermissions = new String[]{android.Manifest.permission.POST_NOTIFICATIONS};
        info.requestedPermissionsFlags = new int[]{PackageInfo.REQUESTED_PERMISSION_GRANTED};
        pm.installPackage(info);
        var activity = pm.addActivityIfNotPresent(new ComponentName(app, app + ".Detail"));
        activity.exported = activity.enabled = activity.applicationInfo.enabled = true;
        ServiceInfo service = new ServiceInfo(); service.packageName = app; service.name = app + ".PushService";
        service.applicationInfo = info.applicationInfo; service.exported = service.enabled = true;
        ResolveInfo resolved = new ResolveInfo(); resolved.serviceInfo = service;
        pm.addResolveInfoForIntent(new Intent(RegistrationCallbackFrame.ACTION).setPackage(app), resolved);
    }
    private void register(String app, String mini) throws Exception {
        ClientRegistrationStore.state(base, app, mini).edit().putString("registration_id", "synthetic-registration")
                .putString("result", "APP_REGISTRATION_ACCEPTED").commit();
    }
    private void foreground(String app) {
        var processes = new ArrayList<ActivityManager.RunningAppProcessInfo>();
        if (app != null) {
            var process = new ActivityManager.RunningAppProcessInfo(app, 321, new String[]{app});
            process.importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND; processes.add(process);
        }
        Shadows.shadowOf(base.getSystemService(ActivityManager.class)).setProcesses(processes);
    }
    private String condition() throws Exception {
        return condition(1, 1);
    }
    private String condition(int appMin, int mcsMin) throws Exception {
        return new JSONObject().put("app_version", new JSONObject().put(APP, new JSONObject().put("app_version_code", appMin)))
                .put("mcs_version", new JSONObject().put(base.getPackageName(), new JSONObject().put("app_version_code", mcsMin))).toString();
    }

    @Test public void forwardingSinkReceivesOnlyDurablyCommittedFreshNotification() throws Exception {
        var forwarded = new ArrayList<String>();
        NotificationForwarding.Sink sink = (c, app, title, body) -> {
            assertEquals(1, c.getSharedPreferences(CnNotificationReceipt.STATE, 0).getInt("cursor", -1));
            forwarded.add(app + ":" + body);
        };
        byte[] batch = push(1, "1", notification(APP, "", "synthetic forward", 44, false, false));
        assertTrue(CnNotificationReceipt.receivePlaintext(context, batch, -1, sink).posted);
        assertEquals(List.of(APP + ":synthetic forward"), forwarded);
        assertFalse(CnNotificationReceipt.receivePlaintext(context, batch, -1, sink).posted);
        assertEquals(1, forwarded.size());
        assertFalse(CnNotificationReceipt.receivePlaintext(context,
                push(2, "4", data(OTHER, "", 4, "", null, false)), 1, sink).posted);
        assertFalse(CnNotificationReceipt.receivePlaintext(context,
                push(3, "6", revoke(APP, "", 44, "", 1)), 2, sink).posted);
        assertEquals(1, forwarded.size());
        var result = CnNotificationReceipt.receivePlaintext(context,
                push(4, "1", notification(APP, "", "synthetic failure", 45, false, false)), 3,
                (c, app, title, body) -> { throw new IllegalStateException("synthetic forwarding failure"); });
        assertTrue(result.posted);
        assertEquals(4, result.cursor);
    }

    @Test public void ordinaryPushRemainsNotificationEvenWhenAppIsForeground() throws Exception {
        foreground(APP);
        var result = receive(1, "1", notification(APP, "", "正文", 0, false, false));
        assertTrue(result.posted); assertEquals(0, context.delivered.size());
        assertEquals(4097, notifications()[0].getId());
    }

    @Test public void ordinaryPushDoesNotRequireTargetProcess() throws Exception {
        foreground(null);
        var result = receive(1, "1", notification(APP, "", "退到后台", 0, false, false));
        assertTrue(result.posted);
        assertEquals(1, result.cursor);
        assertFalse(ClientRegistrationStore.state(base, APP).getBoolean("target_missing", false));
    }

    @Test public void unavailableClickDoesNotBlockAnotherClientInSameBatch() throws Exception {
        var missing = join(text(1, APP), text(2, "synthetic-app"), text(3, "title"), text(4, "body"),
                text(5, ""), number(6, 4), text(7, APP + ".Missing"), number(10, 0), text(13, ""), number(23, 1));
        var other = notification(OTHER, "", "second", 4423, false, false);
        var batch = join(push(327, "1", other), push(326, "1", missing), push(327, "1", other));
        var receipt = CnNotificationReceipt.receivePlaintext(context, batch, 325);
        assertEquals(327, receipt.cursor);
        assertEquals(2, notifications().length);
        String log = ServiceEventLog.read(base);
        assertTrue(log.contains("NOTIFICATION_CLICK_UNAVAILABLE"));
        assertTrue(log.contains("reason=OUT_OF_ORDER  batchSize=3  batchIndex=1  previousSequence=327  seq=326"));
        assertTrue(log.contains("reason=DUPLICATE  batchSize=3  batchIndex=2  previousSequence=326  seq=327"));
        for (var item : notifications()) {
            if (item.getId() == 4423) assertNotNull(item.getNotification().contentIntent);
            else assertNull(item.getNotification().contentIntent);
        }
        assertFalse(CnNotificationReceipt.receivePlaintext(context, batch, 325).posted);
    }

    @Test public void unsafeFailuresAndPendingDeliveryCannotBeIsolated() throws Exception {
        var state = context.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        for (String reason : new String[]{"NOTIFICATION_BATCH_CONFLICT", "NOTIFICATION_CURSOR_CONFLICT",
                "NOTIFICATION_RECIPIENT", "DATA_RECIPIENT", "MESSAGE_PENDING_GAP", "MESSAGE_STATE_COMMIT"}) {
            assertFalse(CnNotificationReceipt.requestSkip(context, 327, "synthetic", reason));
        }
        state.edit().putInt("cursor", 325).putInt("pending_route_sequence", 326).commit();
        assertFalse(CnNotificationReceipt.requestSkip(context, 326, "synthetic", "NOTIFICATION_DUPLICATE"));
        var failure = assertThrows(CnNotificationReceipt.Rejected.class,
                () -> receive(327, "999", new byte[]{1}));
        assertEquals("MESSAGE_PENDING_GAP", failure.getMessage());
        assertEquals(325, state.getInt("cursor", -1));
        assertEquals(326, state.getInt("pending_route_sequence", -1));
        assertFalse(state.contains("skip_sequence"));
    }

    @Test public void sameSequenceWithDifferentVersionRequirementsCannotBeMerged() throws Exception {
        var payload = notification(APP, "", "version", 123, false, false);
        var batch = join(push(327, "1", payload), push(327, "1", payload, BuildConfig.VERSION_CODE + 1));
        var failure = assertThrows(CnNotificationReceipt.Rejected.class,
                () -> CnNotificationReceipt.receivePlaintext(context, batch, 325));
        assertEquals("NOTIFICATION_BATCH_CONFLICT", failure.getMessage());
        assertEquals(0, notifications().length);
    }

    @Test public void isolationSurvivesFailedCursorCommitAndReplayedBatch() throws Exception {
        var bad = push(327, "1", text(1, APP));
        var good = push(328, "1", notification(OTHER, "", "valid", 23, false, false));
        var batch = join(good, bad, bad);
        var state = base.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        state.edit().putInt("cursor", 325).commit();
        var rejected = assertThrows(CnNotificationReceipt.Rejected.class,
                () -> CnNotificationReceipt.receivePlaintext(context, batch, -1));
        assertTrue(CnNotificationReceipt.requestSkip(context, rejected.sequence,
                rejected.fingerprint, rejected.getMessage()));
        context.failCursorCommit = true;
        assertThrows(IllegalStateException.class,
                () -> CnNotificationReceipt.receivePlaintext(context, batch, -1));
        assertEquals(325, state.getInt("cursor", -1));
        assertEquals(327, state.getInt("skip_sequence", -1));
        assertEquals(0, notifications().length);
        var receipt = CnNotificationReceipt.receivePlaintext(new DeliveryContext(base), batch, -1);
        assertEquals(328, receipt.cursor);
        assertEquals(1, receipt.skipped);
        assertFalse(state.contains("skip_sequence"));
        assertEquals(1, notifications().length);
        assertFalse(CnNotificationReceipt.receivePlaintext(context, batch, -1).posted);
    }

    @Test public void suppliedLogoBecomesLargeIconAndOriginalSmallIconIsPreservedByDefault() throws Exception {
        Shadows.shadowOf(base.getPackageManager()).setApplicationIcon(APP, new android.graphics.drawable.ColorDrawable(android.graphics.Color.BLUE));
        try (var message = McsNotificationMessage.decode(notification(APP, "", "带头像", 451, false, false))) {
            var avatar = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888);
            avatar.eraseColor(android.graphics.Color.MAGENTA);
            CnNotificationReceipt.post(context, message, message.notificationTag(), 451,
                    new NotificationImage.Result(avatar, "loaded"));
            var posted = notifications()[0].getNotification();
            var big = (android.graphics.drawable.BitmapDrawable) posted.getLargeIcon().loadDrawable(base);
            assertEquals(32, big.getBitmap().getWidth());
            assertEquals(android.graphics.Color.MAGENTA, big.getBitmap().getPixel(0, 0));
            assertEquals(android.R.drawable.stat_notify_chat, posted.icon);
            assertNotNull(posted.contentIntent); assertEquals("带头像", posted.extras.getString("android.text"));
            assertTrue(base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().isEmpty());
        }
    }

    @Test public void invalidOptionalLogoStillPostsAndCommitsCursorBeforeAckWithoutSavingUrl() throws Exception {
        Shadows.shadowOf(base.getPackageManager()).setApplicationIcon(APP, new android.graphics.drawable.ColorDrawable(android.graphics.Color.BLUE));
        String invalid = "file:///private/synthetic-avatar";
        byte[] payload = join(notification(APP, "", "合成", 452, false, false), text(14, invalid));
        var result = receive(1, "1", payload);
        assertTrue(result.posted); assertEquals(1, result.cursor);
        assertNull(notifications()[0].getNotification().getLargeIcon());
        assertEquals(android.R.drawable.stat_notify_chat,
                notifications()[0].getNotification().getSmallIcon().getResId());
        var state = base.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        assertEquals(1, state.getInt("cursor", -1));
        assertTrue(state.getBoolean("notification_has_logo", false));
        assertEquals("invalid_url", state.getString("notification_image_status", ""));
        assertEquals("opush:" + SdkRequest.hash(APP + "\u0000"), state.getString("notification_image_scope", ""));
        assertTrue(state.getString("notification_wire_fields", "").matches("[0-9]+(?:,[0-9]+)*"));
        assertFalse(state.getAll().toString().contains(invalid));
        var duplicate = receive(1, "1", payload); assertTrue(duplicate.duplicate); assertFalse(duplicate.posted);
        assertEquals(1, notifications().length);
        assertArrayEquals(McsDownlinkCodec.pubAck(1, 1), McsDownlinkCodec.pubAck(1, result.cursor));
    }

    @Test public void optionIconOverridesSmallIconButOnlyServerLogoBecomesLargeIcon() throws Exception {
        try (var message = McsNotificationMessage.decode(notification(APP, "", "扩展图标", 453, false, false))) {
            var avatar = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888);
            avatar.eraseColor(android.graphics.Color.MAGENTA);
            CnNotificationReceipt.post(context, message, message.notificationTag(), 453,
                    new NotificationImage.Result(null, "absent"), new NotificationImage.Result(avatar, "loaded"));
            var posted = notifications()[0].getNotification();
            assertNull(posted.getLargeIcon());
            assertEquals(android.graphics.Color.MAGENTA, ((android.graphics.drawable.BitmapDrawable)
                    posted.getSmallIcon().loadDrawable(base)).getBitmap().getPixel(0, 0));
            var logo = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888);
            logo.eraseColor(android.graphics.Color.BLUE);
            CnNotificationReceipt.post(context, message, message.notificationTag(), 453,
                    new NotificationImage.Result(logo, "loaded"), new NotificationImage.Result(avatar, "loaded"));
            assertEquals(android.graphics.Color.BLUE, ((android.graphics.drawable.BitmapDrawable)notifications()[0]
                    .getNotification().getLargeIcon().loadDrawable(base)).getBitmap().getPixel(0, 0));
            assertEquals(1, notifications().length);
        }
        receive(1, "1", join(notification(APP, "", "合成", 454, false, false), field(65, text(1, "file:///private/icon"))));
        var state = base.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        assertTrue(state.getBoolean("notification_has_option_icon", false));
        assertEquals("invalid_url", state.getString("notification_option_icon_status", ""));
        assertFalse(state.getAll().toString().contains("file:///private/icon"));
    }

    @org.robolectric.annotation.Implements(value = NotificationIconCatalog.class, isInAndroidSdk = false)
    public static class IconCatalog {
        static NotificationIconCatalog.Icon rule;
        @org.robolectric.annotation.Implementation
        protected static NotificationIconCatalog.Icon find(String app) {
            return APP.equals(app) ? rule : null;
        }
    }

    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void customSmallIconIsVisibleAndStableAcrossTypesWhileAvatarIsPreserved() throws Exception {
        var bitmap = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888);
        bitmap.setPixel(8, 8, android.graphics.Color.WHITE);
        IconCatalog.rule = new NotificationIconCatalog.Icon(bitmap, android.graphics.Color.RED);
        NotificationIconCatalog.setMode(base, NotificationIconCatalog.Mode.ANIP);
        NotificationIconCatalog.setColorizeEnabled(base, true);
        receive(1, "1", notification(APP, "", "adapted", 44, false, false));
        var first = notifications()[0].getNotification();
        assertEquals(android.graphics.Color.RED, first.color);
        assertNull(first.getLargeIcon());
        var small = ((android.graphics.drawable.BitmapDrawable) first.getSmallIcon().loadDrawable(base)).getBitmap();
        assertTrue(NotificationGlyph.mask(small));
        receive(2, "4", data(APP, "", 1, condition(), notification(APP, "", "other type", 44, false, false), false));
        var second = notifications()[0].getNotification();
        assertNull(second.getLargeIcon());
        assertTrue(small.sameAs(((android.graphics.drawable.BitmapDrawable) second.getSmallIcon().loadDrawable(base)).getBitmap()));
        try (var message = McsNotificationMessage.decode(notification(APP, "", "avatar", 44, false, false))) {
            var avatar = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888);
            avatar.eraseColor(android.graphics.Color.MAGENTA);
            CnNotificationReceipt.post(context, message, message.notificationTag(), 44,
                    new NotificationImage.Result(avatar, "loaded"), new NotificationImage.Result(avatar, "loaded"));
            var posted = notifications()[0].getNotification();
            assertEquals(android.graphics.Color.MAGENTA, ((android.graphics.drawable.BitmapDrawable)
                    posted.getLargeIcon().loadDrawable(base)).getBitmap().getPixel(0, 0));
            assertTrue(small.sameAs(((android.graphics.drawable.BitmapDrawable) posted.getSmallIcon().loadDrawable(base)).getBitmap()));
        }
    }

    @Test public void noMatchingColorNeverInventsAnAccentAndDisabledReplacementKeepsOriginal() throws Exception {
        NotificationIconCatalog.setMode(base, NotificationIconCatalog.Mode.ANIP);
        NotificationIconCatalog.setColorizeEnabled(base, true);
        receive(1, "1", notification(APP, "", "unmatched", 44, false, false));
        assertEquals(0, notifications()[0].getNotification().color);
        var bitmap = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888);
        bitmap.setPixel(8, 8, android.graphics.Color.WHITE);
        IconCatalog.rule = new NotificationIconCatalog.Icon(bitmap, null);
        receive(2, "1", notification(APP, "", "no color", 44, false, false));
        assertEquals(0, notifications()[0].getNotification().color);
        IconCatalog.rule = new NotificationIconCatalog.Icon(bitmap, android.graphics.Color.RED);
        NotificationIconCatalog.setColorizeEnabled(base, false);
        receive(3, "1", notification(APP, "", "color off", 44, false, false));
        assertEquals(android.app.Notification.COLOR_DEFAULT, notifications()[0].getNotification().color);
        assertNull(notifications()[0].getNotification().getLargeIcon());
        NotificationIconCatalog.setMode(base, NotificationIconCatalog.Mode.ORIGINAL);
        NotificationIconCatalog.setColorizeEnabled(base, true);
        receive(4, "1", notification(APP, "", "replacement off", 44, false, false));
        var original = notifications()[0].getNotification();
        assertNull(original.getLargeIcon()); assertEquals(0, original.color);
        assertEquals(android.R.drawable.stat_notify_chat, original.getSmallIcon().getResId());
    }

    @Test public void api26VersionBranchCanCheckConversionAndPublishOrdinaryNotification() throws Exception {
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build.VERSION.class, "SDK_INT", 26);
        assertTrue(receive(1, "4", data(APP, "", 1, condition(), notification(APP, "", "兼容", 42, false, false), false)).posted);
        assertEquals(0, context.delivered.size()); assertEquals(1, notifications().length);
    }

    @Test public void dataWireExtrasUseSdkEncryptionSelectionAndOriginalFieldNames() throws Exception {
        try (var envelope = McsPushEnvelope.decode(push(17, "4", data(APP, MINI, 4, "", null, false)))) {
            var push = envelope.messages.get(0);
            try (var data = McsDataMessage.decode(push.content)) {
                for (boolean aes : new boolean[]{false, true}) {
                    String prefix = aes ? "AES:" : "DES:";
                    var encoded = SdkDataCallback.encode(SdkDataCallback.target(base, APP), push, data,
                            (value, actual) -> { assertEquals(aes, actual); return prefix + value; }, aes);
                    assertEquals(new ComponentName(APP, APP + ".PushService"), encoded.getComponent());
                    assertEquals(prefix + "4103", encoded.getStringExtra("type"));
                    assertEquals(prefix + "4103", encoded.getStringExtra("message"));
                    assertEquals(prefix + "17", encoded.getStringExtra("messageID"));
                    assertEquals(prefix + "message-17", encoded.getStringExtra("globalID"));
                    assertEquals(prefix + APP, encoded.getStringExtra("appPackage"));
                    assertEquals(prefix + MINI, encoded.getStringExtra("miniProgramPkg"));
                    assertEquals(prefix + "12", encoded.getStringExtra("notifyID"));
                    assertEquals(prefix + "合成数据 &=?", encoded.getStringExtra("content"));
                    assertEquals(prefix + "description", encoded.getStringExtra("description"));
                    assertFalse(encoded.hasExtra("appSecret"));
                }
            }
        }
        var info = base.getPackageManager().getPackageInfo(APP, 0);
        info.applicationInfo.metaData = new android.os.Bundle();
        info.applicationInfo.metaData.putInt("sdkVersion", 2209);
        Shadows.shadowOf(base.getPackageManager()).installPackage(info);
        assertFalse(SdkCallbackCrypto.usesAes(base, APP));
        info.applicationInfo.metaData.putInt("sdkVersion", 2210);
        Shadows.shadowOf(base.getPackageManager()).installPackage(info);
        assertTrue(SdkCallbackCrypto.usesAes(base, APP));
    }

    @Test public void disabledCallbackIsRejectedBeforeAnyBatchMemberPostsOrAdvancesCursor() throws Exception {
        var service = base.getPackageManager().queryIntentServices(new Intent(RegistrationCallbackFrame.ACTION).setPackage(APP), 0).get(0).serviceInfo;
        service.exported = false;
        var resolved = new ResolveInfo(); resolved.serviceInfo = service;
        Shadows.shadowOf(base.getPackageManager()).setResolveInfosForIntent(new Intent(RegistrationCallbackFrame.ACTION).setPackage(APP), List.of(resolved));
        byte[] batch = join(push(1, "1", notification(APP, "", "first", 0, false, false)),
                push(2, "4", data(APP, "", 4, "", null, false)));
        var rejected = assertThrows(CnNotificationReceipt.Rejected.class,
                () -> CnNotificationReceipt.receivePlaintext(context, batch, -1));
        assertEquals(0, notifications().length); assertEquals(0, context.delivered.size());
        assertTrue(base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().isEmpty());
        assertEquals("DATA_CALLBACK_SERVICE_UNAVAILABLE", rejected.getMessage());
        assertTrue(CnNotificationReceipt.requestSkip(context, 2, rejected.fingerprint, rejected.getMessage()));
        var result = CnNotificationReceipt.receivePlaintext(context, batch, -1);
        assertEquals(2, result.cursor);
        assertEquals(1, result.skipped);
        assertEquals(1, notifications().length);
        assertTrue(context.delivered.isEmpty());
    }

    @Test public void missingTargetIsConsumedWithoutBlockingFollowingMessage() throws Exception {
        String missing = "synthetic.missing.client";
        ClientRegistrationStore.state(base, missing).edit()
                .putString("client_package", missing)
                .putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "synthetic-registration")
                .putString("signer", "pinned-signer").commit();
        byte[] batch = join(push(1, "1", notification(missing, "", "gone", 0, false, false)),
                push(2, "1", notification(APP, "", "alive", 0, false, false)));

        var result = CnNotificationReceipt.receivePlaintext(context, batch, -1);

        assertEquals(2, result.cursor);
        assertTrue(result.posted);
        assertEquals(1, notifications().length);
        assertEquals("alive", notifications()[0].getNotification().extras.getString("android.text"));
        assertTrue(ClientRegistrationStore.state(base, missing).getBoolean("target_missing", false));
        assertTrue(ClientRegistrationStore.state(base, missing).contains("target_missing_at"));
        assertEquals(2, base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getInt("cursor", -1));
        String log = ServiceEventLog.read(base);
        assertTrue(log.contains("PUSH_TARGET_UNAVAILABLE"));
        assertTrue(log.contains("app=" + missing));
        assertTrue(log.contains("seq=1"));
    }

    @Test public void repeatedMessagesForMissingTargetContinueAdvancingCursor() throws Exception {
        String missing = "synthetic.missing.client";
        ClientRegistrationStore.state(base, missing).edit()
                .putString("client_package", missing)
                .putString("result", "APP_REGISTRATION_ACCEPTED")
                .putString("registration_id", "synthetic-registration")
                .putString("signer", "pinned-signer").commit();
        var first = CnNotificationReceipt.receivePlaintext(context,
                push(3, "1", notification(missing, "", "gone-3", 0, false, false)), -1);
        var second = CnNotificationReceipt.receivePlaintext(context,
                push(4, "1", notification(missing, "", "gone-4", 0, false, false)), 3);

        assertEquals(3, first.cursor);
        assertFalse(first.posted);
        assertEquals(4, second.cursor);
        assertFalse(second.posted);
        assertEquals(0, notifications().length);
        assertEquals(4, base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getInt("cursor", -1));
    }

    @Test public void deliverableMessageClearsStaleTargetMissingMark() throws Exception {
        ClientRegistrationStore.state(base, APP).edit()
                .putBoolean("target_missing", true)
                .putLong("target_missing_at", 123).commit();

        var result = receive(1, "1", notification(APP, "", "back", 0, false, false));

        assertTrue(result.posted);
        assertFalse(ClientRegistrationStore.state(base, APP).getBoolean("target_missing", false));
        assertFalse(ClientRegistrationStore.state(base, APP).contains("target_missing_at"));
    }

    @Test public void dataDefaultAndExplicitDataNeverAlsoDisplayEmbeddedNotification() throws Exception {
        int sequence = 0;
        for (int type : new int[]{-1, 4, 7, 11, 12}) {
            sequence++;
            var result = receive(sequence, "4", data(APP, "", type, condition(), notification(APP, "", "embedded", 7, false, false), false));
            assertFalse(result.posted); assertEquals(sequence, result.cursor);
        }
        assertEquals(5, context.delivered.size()); assertEquals(0, notifications().length);
        assertEquals("sdk_data", base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getString("notification_delivery_mode", ""));
    }

    @Test public void dataOrNotificationUsesKnownForegroundAndKeepsDataOnUnknown() throws Exception {
        for (int i = 1; i <= 3; i++) {
            foreground(i == 1 ? APP : i == 2 ? null : OTHER);
            var result = receive(i, "4", data(APP, "", 10, condition(), notification(APP, "", "embedded", 8, false, false), false));
            assertEquals(i == 3, result.posted);
        }
        assertEquals(2, context.delivered.size()); assertEquals(1, notifications().length);
    }

    @Test public void notificationCandidateRequiresVersionsAndExplicitSwitchWhenRequested() throws Exception {
        byte[] nested = join(notification(APP, "", "candidate", 9, false, false), number(49, 1));
        ClientRegistrationStore.state(base, APP).edit().putInt("notification_switch", 1).commit();
        String[] invalidConditions = {"", "{}", "not-json", condition(101, 1), condition(1, 999999999)};
        for (String invalid : invalidConditions)
            receive(context.delivered.size() + 1, "4", data(APP, "", 1, invalid, nested, false));
        ClientRegistrationStore.state(base, APP).edit().putInt("notification_switch", 0).commit();
        receive(6, "4", data(APP, "", 1, condition(), nested, false));
        assertEquals(6, context.delivered.size()); assertEquals(0, notifications().length);
        ClientRegistrationStore.state(base, APP).edit().putInt("notification_switch", 1).commit();
        assertTrue(receive(7, "4", data(APP, "", 1, condition(), nested, false)).posted);
        ClientRegistrationStore.state(base, APP).edit().putInt("notification_switch", 2).commit();
        assertFalse(receive(8, "4", data(APP, "", 1, condition(), nested, false)).posted);
        assertEquals(6, context.delivered.size()); assertEquals(1, notifications().length);
        assertEquals(8, base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getInt("cursor", -1));
    }

    @Test public void confirmedGapRecoveryDoesNotAcknowledgeLaterMessageInAdvance() throws Exception {
        foreground(APP);
        context.failStart = true;
        assertThrows(SecurityException.class, () -> receive(2, "4", data(APP, "", 10, condition(),
                notification(APP, "", "candidate", 9, false, false), false)));
        context.failStart = false;
        var state = base.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        assertFalse(CnNotificationReceipt.allowMissingAfterReset(context, -1, 1));
        assertFalse(CnNotificationReceipt.allowMissingAfterReset(context, 0, 3));
        assertTrue(CnNotificationReceipt.allowMissingAfterReset(context, -1, 3));
        assertEquals(-1, state.getInt("cursor", -1));
        assertThrows(CnNotificationReceipt.Rejected.class, () -> receive(2, "1",
                notification(APP, "", "conflict", 11, false, false)));
        assertEquals(2, state.getInt("pending_route_sequence", -1));
        assertTrue(receive(4, "1", notification(APP, "", "later", 12, false, false)).posted);
        assertEquals(4, state.getInt("cursor", -1));
        assertFalse(state.contains("manual_release_sequence"));
        assertFalse(state.contains("pending_route_sequence"));
    }

    @Test public void interruptedDataDeliveryBlocksSupportedNotificationUntilReplay() throws Exception {
        foreground(APP);
        context.failStart = true;
        byte[] first = push(1, "4", data(APP, "", 10, condition(),
                notification(APP, "", "candidate", 9, false, false), false));
        assertThrows(SecurityException.class, () -> CnNotificationReceipt.receivePlaintext(context, first, -1));
        var state = base.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        assertTrue(state.getLong("pending_route_at", 0L) > 0);
        context.failStart = false;
        byte[] later = push(3, "1", notification(APP, "", "later", 12, false, false));
        var failure = assertThrows(CnNotificationReceipt.Rejected.class,
                () -> CnNotificationReceipt.receivePlaintext(context, later, -1));
        assertEquals("MESSAGE_PENDING_GAP", failure.getMessage());
        assertEquals(3, failure.sequence);
        assertEquals(1, state.getInt("pending_route_sequence", -1));
        assertTrue(CnNotificationReceipt.allowMissingAfterReset(context, -1, 3));
        assertEquals(1, CnNotificationReceipt.receivePlaintext(context, first, -1).cursor);
        assertFalse(state.contains("manual_release_sequence"));
        assertFalse(state.contains("pending_route_at"));
        assertTrue(CnNotificationReceipt.receivePlaintext(context, later, 1).posted);
        assertEquals(3, state.getInt("cursor", -1));
    }

    @Test public void failedDataDeliveryPinsBranchAcrossForegroundChangeAndReplay() throws Exception {
        foreground(APP); context.failStart = true;
        byte[] wire = push(1, "4", data(APP, "", 10, condition(), notification(APP, "", "candidate", 9, false, false), false));
        assertThrows(SecurityException.class, () -> CnNotificationReceipt.receivePlaintext(context, wire, -1));
        var state = base.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        assertEquals(-1, state.getInt("cursor", -1)); assertEquals("data", state.getString("pending_route", ""));
        foreground(OTHER); context.failStart = false;
        var result = CnNotificationReceipt.receivePlaintext(context, wire, -1);
        assertFalse(result.posted); assertEquals(1, result.cursor); assertEquals(0, notifications().length);
        assertFalse(state.contains("pending_route"));
        int calls = context.delivered.size();
        assertTrue(CnNotificationReceipt.receivePlaintext(context, wire, -1).duplicate);
        assertEquals(calls, context.delivered.size());
    }

    @Test public void conflictingRetryAndUnsupportedOrCrossClientPayloadsNeverAdvance() throws Exception {
        context.failStart = true;
        assertThrows(SecurityException.class, () -> receive(1, "4", data(APP, "", 4, "", null, false)));
        assertThrows(ProtocolException.class, () -> receive(1, "4", data(APP, "", 10, "", null, false)));
        context.failStart = false;
        for (byte[] invalid : new byte[][]{
                push(2, "4", join(data(APP, "", 11, "", null, false), field(22, new byte[0]))),
                push(2, "4", join(data(APP, "", 4, "", null, false), number(24, 30))),
                push(2, "4", data(APP, "", 1, condition(), notification(OTHER, "", "bad", 0, false, false), false)),
                push(2, "4", join(data(APP, "", 4, "", null, false), number(16, 1), text(17, "wrong")))}) {
            assertThrows(ProtocolException.class, () -> CnNotificationReceipt.receivePlaintext(context, invalid, -1));
            assertEquals(-1, base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getInt("cursor", -1));
        }
        assertEquals(0, notifications().length);
    }

    @Test public void rejectedMessageLogsExactProtocolReasonSequenceAndCursor() throws Exception {
        assertTrue(receive(1, "1", notification(APP, "", "first", 0, false, false)).posted);
        byte[] changedReplay = push(1, "1", notification(APP, "", "changed", 0, false, false));

        ProtocolException rejected = assertThrows(ProtocolException.class,
                () -> CnNotificationReceipt.receivePlaintext(context, changedReplay, 1));

        assertEquals("NOTIFICATION_CURSOR_CONFLICT", rejected.getMessage());
        String log = ServiceEventLog.read(base);
        assertTrue(log.contains("PUSH_MESSAGE_REJECTED"));
        assertTrue(log.contains("NOTIFICATION_CURSOR_CONFLICT"));
        assertTrue(log.contains("reason=NOTIFICATION_CURSOR_CONFLICT"));
        assertTrue(log.contains("app=" + APP));
        assertTrue(log.contains("seq=1"));
        assertTrue(log.contains("cursor=1"));
        assertEquals(1, notifications().length);
    }

    @Test public void unsupportedPushTypeIsConsumedAndFollowingMessageStillDelivers() throws Exception {
        var skipped = receive(7, "5", notification(APP, "", "unsupported", 0, false, false));
        assertFalse(skipped.posted);
        assertEquals(7, skipped.cursor);
        assertEquals(1, skipped.skipped);
        assertEquals(0, notifications().length);

        var delivered = receive(8, "1", notification(APP, "", "after unsupported", 0, false, false));
        assertTrue(delivered.posted);
        assertEquals(8, delivered.cursor);
        assertEquals(8, base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getInt("cursor", -1));
        String log = ServiceEventLog.read(base);
        assertTrue(log.contains("PUSH_MESSAGE_SKIPPED"));
        assertTrue(log.contains("reason=UNSUPPORTED_TYPE_5"));
        assertTrue(log.contains("seq=7"));
    }

    @Test public void type21DataMessageIsDeliveredLikeType4() throws Exception {
        var result = receive(1, "21", data(APP, "", 4, "", null, false));
        assertTrue(result.dataDispatched);
        assertFalse(result.posted);
        assertEquals(1, result.cursor);
        assertEquals(1, context.delivered.size());
    }

    @Test public void messageRequiringNewerMcsVersionIsConsumedWithoutPosting() throws Exception {
        byte[] tooNew = push(1, "1", notification(APP, "", "too new", 0, false, false), 53605);
        var skipped = CnNotificationReceipt.receivePlaintext(context, tooNew, -1);
        assertFalse(skipped.posted);
        assertEquals(1, skipped.cursor);
        assertEquals(1, skipped.skipped);
        assertEquals(0, notifications().length);

        assertTrue(receive(2, "1", notification(APP, "", "current version", 0, false, false)).posted);
        String log = ServiceEventLog.read(base);
        assertTrue(log.contains("PUSH_MESSAGE_SKIPPED"));
        assertTrue(log.contains("reason=VERSION_NOT_SUPPORTED"));
    }

    @Test public void unsupportedEnvelopeVariantDoesNotBlockSameBatch() throws Exception {
        var onlyVariant = CnNotificationReceipt.receivePlaintext(context,
                field(1, field(4, new byte[0])), -1);
        assertFalse(onlyVariant.posted);
        assertEquals(-1, onlyVariant.cursor);
        assertEquals(1, onlyVariant.skipped);
        assertTrue(base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().isEmpty());
        assertTrue(ServiceEventLog.read(base).contains("PUSH_ENVELOPE_SKIPPED"));

        byte[] batch = join(push(1, "1", notification(APP, "", "known", 0, false, false)),
                field(1, field(1, new byte[0])));
        var result = CnNotificationReceipt.receivePlaintext(context, batch, -1);
        assertTrue(result.posted);
        assertEquals(1, result.cursor);
        assertEquals(1, result.skipped);
        assertEquals(1, notifications().length);
    }

    @Test public void emptyEnvelopeIsConsumedWithoutChangingCursor() throws Exception {
        var result = CnNotificationReceipt.receivePlaintext(context, new byte[0], -1);
        assertFalse(result.posted);
        assertEquals(-1, result.cursor);
        assertEquals(1, result.skipped);
        assertTrue(base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().isEmpty());
        assertTrue(ServiceEventLog.read(base).contains("variants=EMPTY"));
    }

    @Test public void serverContentFlagsSuppressDuplicatesDurablyAndRemainClientScoped() throws Exception {
        byte[] ordinary = notification(APP, "", "相同正文", 0, false, false);
        receive(1, "1", ordinary); receive(2, "1", ordinary);
        assertEquals(2, notifications().length);
        byte[] distinct = notification(APP, "", "去重正文", 0, true, false);
        receive(3, "1", distinct);
        assertTrue(receive(4, "1", distinct).duplicate);
        receive(5, "1", notification(OTHER, "", "去重正文", 0, true, false));
        receive(6, "1", notification(APP, MINI, "去重正文", 0, true, false));
        assertEquals(5, notifications().length);
        receive(7, "1", notification(APP, "", "同应用过滤", 0, false, true));
        assertTrue(receive(8, "1", notification(APP, "", "同应用过滤", 0, false, true)).duplicate);
        assertEquals(6, notifications().length);
        var saved = base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().toString();
        assertFalse(saved.contains("去重正文")); assertFalse(saved.contains("同应用过滤"));
        assertEquals(8, base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getInt("cursor", -1));
    }

    @Test public void dataContentDedupDoesNotDropUnflaggedData() throws Exception {
        receive(1, "4", data(APP, "", 4, "", null, true));
        assertTrue(receive(2, "4", data(APP, "", 4, "", null, true)).duplicate);
        receive(3, "4", data(APP, "", 4, "", null, false));
        assertEquals(2, context.delivered.size()); assertEquals(0, notifications().length);
    }

    @Test public void emptyNotificationContentOnlyFiltersWhenSameAppFlagRequestsIt() throws Exception {
        byte[] empty = join(text(1, APP), text(2, "synthetic-app"), text(3, ""), text(4, ""), text(5, ""),
                number(6, 3), number(10, 0), text(13, ""), number(19, 1), number(23, 1));
        assertTrue(receive(1, "1", empty).posted); assertTrue(receive(2, "1", empty).posted);
        byte[] filtered = join(empty, number(74, 1));
        assertTrue(receive(3, "1", filtered).posted); assertTrue(receive(4, "1", filtered).duplicate);
        assertEquals(3, notifications().length);
    }

    @Test public void globalAndTaskDuplicatesWithNewSequenceAreScopedAndStillAdvance() throws Exception {
        byte[] notification = notification(APP, "", "body", 0, false, false);
        CnNotificationReceipt.receivePlaintext(context, field(1, field(3, join(number(1, 1), text(2, "global"), text(3, "task"),
                text(4, "1"), field(5, notification)))), -1);
        assertTrue(CnNotificationReceipt.receivePlaintext(context, field(1, field(3, join(number(1, 2), text(2, "global"),
                text(4, "1"), field(5, notification)))), -1).duplicate);
        assertTrue(CnNotificationReceipt.receivePlaintext(context, field(1, field(3, join(number(1, 3), text(2, "different"), text(3, "task"),
                text(4, "1"), field(5, notification)))), -1).duplicate);
        assertEquals(1, notifications().length); assertEquals(3, base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getInt("cursor", -1));
        assertTrue(receive(4, "1", notification(OTHER, "", "body", 0, false, false)).posted);
    }

    @Test public void contentCacheIsBoundedAndEmptyDataContentNeverAddsContentKey() throws Exception {
        var state = base.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        var dedup = new MessageContentDedup(state);
        for (int i = 0; i < 105; i++) {
            var edit = state.edit(); dedup.remember(MessageContentDedup.key(APP, "", "body-" + i), true, true, edit);
            assertTrue(edit.commit());
        }
        assertEquals(51, new JSONArray(state.getString("content_dedup_v1", "")).length());
        assertEquals(101, new JSONArray(state.getString("same_app_content_dedup_v1", "")).length());
        dedup = new MessageContentDedup(state);
        assertFalse(dedup.duplicate(MessageContentDedup.key(APP, "", "body-0"), true, true));
        assertTrue(dedup.duplicate(MessageContentDedup.key(APP, "", "body-104"), true, true));
        assertEquals("", MessageContentDedup.key(APP, "", ""));
    }

    @Test public void notifyIdReplacesContentAndClickAndOldMessageCannotCancelReplacement() throws Exception {
        receive(1, "1", notification(APP, "", "first", 42, false, false));
        var old = notifications()[0];
        receive(2, "1", notification(APP, "", "second", 42, false, false));
        assertEquals(1, notifications().length); var current = notifications()[0];
        assertEquals(42, current.getId()); assertEquals(old.getTag(), current.getTag());
        assertEquals("second", current.getNotification().extras.getString("android.text"));
        assertEquals("second", Shadows.shadowOf(current.getNotification().contentIntent).getSavedIntent().getStringExtra("item"));
        NotificationLedger.cancel(base, APP, "", selection("message-1", 42));
        assertEquals(1, notifications().length);
        NotificationLedger.cancel(base, APP, "", selection("message-2", 42));
        assertEquals(0, notifications().length);
    }

    @Test public void ledgerAboveSoftLimitStillPostsAndCommitsCursorWithoutDroppingUnknownOwners() throws Exception {
        var state = base.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        var legacy = new org.json.JSONObject();
        for (int i = 0; i < 4096; i++) legacy.put("legacy-" + i, new org.json.JSONObject()
                .put("app", OTHER).put("mini", "").put("mode", "system_delegate")
                .put("owner", OTHER).put("tag", "legacy-" + i).put("id", i));
        assertTrue(state.edit().putString(NotificationLedger.KEY, legacy.toString()).commit());
        assertTrue(receive(1, "1", notification(APP, "", "above-soft-limit", 42, false, false)).posted);
        assertEquals(1, state.getInt("cursor", -1));
        var recorded = new org.json.JSONObject(state.getString(NotificationLedger.KEY, "{}"));
        assertEquals(4097, recorded.length());
        assertTrue(recorded.has("legacy-0"));
        assertTrue(recorded.has("legacy-4095"));
        assertNotNull(NotificationLedger.slot(base, APP, "", notifications()[0].getTag(), 42));
    }

    @Test public void confirmedDismissalRemovesOnlyMatchingPublicationAndKeepsCursorAndStatistics() throws Exception {
        receive(1, "1", notification(APP, "", "first", 42, false, false));
        var old = notifications()[0];
        assertNotNull(old.getNotification().deleteIntent);
        var oldDelete = Shadows.shadowOf(old.getNotification().deleteIntent).getSavedIntent();
        receive(2, "1", notification(APP, "", "replacement", 42, false, false));
        var current = notifications()[0];
        assertNotNull(current.getNotification().deleteIntent);
        var currentDelete = Shadows.shadowOf(current.getNotification().deleteIntent).getSavedIntent();
        assertEquals(oldDelete.getStringExtra("slot"), currentDelete.getStringExtra("slot"));
        assertNotEquals(oldDelete.getStringExtra("token"), currentDelete.getStringExtra("token"));
        assertNotEquals(old.getNotification().deleteIntent, current.getNotification().deleteIntent);
        assertTrue(oldDelete.getComponent().getClassName().endsWith("NotificationDismissalReceiver"));
        NotificationLedger.dismiss(base, oldDelete.getStringExtra("slot"), oldDelete.getStringExtra("token"));
        assertNotNull(NotificationLedger.slot(base, APP, "", current.getTag(), 42));
        base.getSystemService(android.app.NotificationManager.class).cancel(current.getTag(), 42);
        NotificationLedger.dismiss(base, currentDelete.getStringExtra("slot"), currentDelete.getStringExtra("token"));
        assertNull(NotificationLedger.slot(base, APP, "", current.getTag(), 42));
        var state = base.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        assertEquals(2, state.getInt("cursor", -1));
        assertEquals(2, NotificationLedger.recentDeliveryCount(base, System.currentTimeMillis()));
        assertTrue(NotificationLedger.notifiedScopes(base).contains(APP + "\u0000"));
    }

    @Test public void revokeByNotifyIdCancelsManagedNotificationAndAdvancesCursor() throws Exception {
        receive(1, "1", notification(APP, "", "revoke-by-id", 42, false, false));
        assertEquals(1, notifications().length);
        var result = receive(2, "6", revoke(APP, "", 42, "", 1));
        assertFalse(result.posted);
        assertEquals(2, result.cursor);
        assertEquals(0, notifications().length);
        assertEquals(2, base.getSharedPreferences(CnNotificationReceipt.STATE, 0).getInt("cursor", -1));
        String log = ServiceEventLog.read(base);
        assertTrue(log.contains("PUSH_REVOKE_RECEIVED"));
        assertTrue(log.contains("app=" + APP));
        assertTrue(log.contains("seq=2"));
        assertTrue(log.contains("revokeType=1"));
        assertTrue(log.contains("level=2"));
        assertTrue(log.contains("cancelled=1"));
    }

    @Test public void revokeByMessageIdCancelsManagedNotification() throws Exception {
        receive(1, "1", notification(APP, "", "revoke-by-message", 43, false, false));
        var result = receive(2, "6", revoke(APP, "", 0, "message-1", 1));
        assertEquals(2, result.cursor);
        assertEquals(0, notifications().length);
    }

    @Test public void visibleNotificationsAreOnlyCancelledByLevelTwoRevoke() throws Exception {
        receive(1, "1", notification(APP, "", "keep-visible", 44, false, false));
        var result = receive(2, "6", revoke(APP, "", 44, "", 1, 1));
        assertEquals(2, result.cursor);
        assertEquals(1, notifications().length);
    }

    @Test public void packageRevokeCancelsNormalAndMiniProgramNotifications() throws Exception {
        receive(1, "1", notification(APP, "", "normal", 45, false, false));
        receive(2, "1", notification(APP, MINI, "mini", 46, false, false));
        var result = receive(3, "6", revoke(APP, "", 0, "", 3));
        assertEquals(3, result.cursor);
        assertEquals(0, notifications().length);
    }

    @Test public void explicitIdAlsoCoversTheSameResolvedAutoIdInBothDirections() throws Exception {
        receive(1, "1", notification(APP, "", "auto", 0, false, false));
        receive(2, "1", notification(APP, "", "explicit", 4097, false, false));
        assertEquals(1, notifications().length);
        assertEquals("explicit", notifications()[0].getNotification().extras.getString("android.text"));
        receive(3, "1", notification(APP, "", "explicit2", 4100, false, false));
        receive(4, "1", notification(APP, "", "auto2", 0, false, false));
        assertEquals(2, notifications().length);
        NotificationLedger.cancel(base, APP, "", selection("message-3", 4100));
        assertEquals(2, notifications().length);
        NotificationLedger.cancel(base, APP, "", selection("message-4", 4100));
        assertEquals(1, notifications().length);
    }

    @Test public void explicitSlotsAreSeparatedByClientMiniAndIdAndDefaultsDoNotOverwrite() throws Exception {
        receive(1, "1", notification(APP, "", "first", 42, false, false));
        receive(2, "1", notification(OTHER, "", "other", 42, false, false));
        receive(3, "1", notification(APP, MINI, "mini", 42, false, false));
        receive(4, "1", notification(APP, "", "slot2", 43, false, false));
        receive(5, "1", notification(APP, "", "auto1", 0, false, false));
        receive(6, "1", notification(APP, "", "auto2", 0, false, false));
        assertEquals(6, notifications().length);
        NotificationLedger.cancel(base, APP, MINI, null); assertEquals(5, notifications().length);
        NotificationLedger.cancel(base, APP, "", null); assertEquals(1, notifications().length);
        assertEquals("other", notifications()[0].getNotification().extras.getString("android.text"));
    }

    @Test public void interruptedPostRetriesSameSlotAndDoesNotPrematurelyRememberContent() throws Exception {
        context.failCursorCommit = true;
        byte[] payload = notification(APP, "", "retry", 77, true, false);
        assertThrows(IllegalStateException.class, () -> receive(1, "1", payload));
        assertEquals(1, notifications().length);
        var state = base.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        assertEquals(-1, state.getInt("cursor", -1)); assertFalse(state.contains("content_dedup_v1"));
        assertTrue(receive(1, "1", payload).posted); assertEquals(1, notifications().length);
        assertTrue(receive(2, "1", payload).duplicate); assertEquals(2, state.getInt("cursor", -1));
    }

    @Test public void deliveredPushWritesMetadataAndHidesSensitiveValuesByDefault() throws Exception {
        ServiceEventLog.clear(base);
        base.getSharedPreferences("enrollment_state", 0).edit()
                .putString("device_id", "synthetic-device-secret").commit();
        receive(1, "1", notification(APP, "", "正文敏感值", 42, false, false));
        String log = ServiceEventLog.read(base);
        assertTrue(log.contains("收到推送"));
        assertTrue(log.contains("seq=1"));
        assertTrue(log.contains("type=1"));
        assertTrue(log.contains("app=" + APP));
        assertTrue(log.contains("route=notification"));
        assertTrue(log.contains("notifyId=42"));
        assertTrue(log.contains("titleLen=4"));
        assertTrue(log.contains("bodyLen=5"));
        assertTrue(log.contains("images=-"));
        assertTrue(log.contains("收到通知 " + APP));
        assertFalse(log.contains("正文敏感值"));
        assertFalse(log.contains("合成标题"));
        assertFalse(log.contains("synthetic-registration"));
        assertFalse(log.contains("synthetic-device-secret"));
        assertFalse(log.contains("message-1"));
    }

    @Test public void deliveredPushLogOptionsAddBodyRegistrationAndDeviceOnlyWhenEnabled() throws Exception {
        ServiceEventLog.clear(base);
        base.getSharedPreferences("enrollment_state", 0).edit()
                .putString("device_id", "synthetic-device-secret").commit();
        ServiceEventLog.setMessageBodyEnabled(base, true);
        ServiceEventLog.setRegistrationIdEnabled(base, true);
        ServiceEventLog.setDeviceIdEnabled(base, true);
        receive(1, "1", notification(APP, MINI, "正文可见", 43, false, false));
        String detailed = ServiceEventLog.read(base);
        assertTrue(detailed.contains("title=\"合成标题\""));
        assertTrue(detailed.contains("body=\"正文可见\""));
        assertTrue(detailed.contains("registrationId=synthetic-registration"));
        assertTrue(detailed.contains("deviceId=synthetic-device-secret"));
        assertTrue(detailed.contains("app=" + APP + " / " + MINI));
        ServiceEventLog.clear(base);
        ServiceEventLog.setMessageBodyEnabled(base, false);
        ServiceEventLog.setRegistrationIdEnabled(base, false);
        ServiceEventLog.setDeviceIdEnabled(base, false);
        receive(2, "4", data(APP, "", 4, "", null, false));
        String dataLog = ServiceEventLog.read(base);
        assertTrue(dataLog.contains("route=data"));
        assertTrue(dataLog.contains("dataType=4"));
        assertFalse(dataLog.contains("synthetic-registration"));
        assertFalse(dataLog.contains("synthetic-device-secret"));
        assertFalse(dataLog.contains("合成数据"));
    }

    private CnNotificationReceipt receive(int sequence, String type, byte[] payload) throws Exception {
        return CnNotificationReceipt.receivePlaintext(context, push(sequence, type, payload), -1);
    }
    private android.service.notification.StatusBarNotification[] notifications() {
        return base.getSystemService(NotificationManager.class).getActiveNotifications();
    }
    private static JSONArray selection(String message, int id) throws Exception {
        return new JSONArray().put(new JSONObject().put("EXTRA_MESSAGE_ID", message).put("EXTRA_NOTIFY_ID", id));
    }
    static byte[] notification(String app, String mini, String body, int id, boolean distinct, boolean filter) {
        return join(text(1, mini.isEmpty() ? app : mini), text(2, "synthetic-app"), text(3, "合成标题"), text(4, body),
                text(5, ""), number(6, 4), text(7, app + ".Detail"), text(9, "{\"item\":\"" + body + "\"}"), number(10, 0),
                text(13, ""), number(19, distinct ? 1 : 0), number(23, 1), text(24, mini.isEmpty() ? "" : app),
                number(42, id), number(74, filter ? 1 : 0));
    }
    static byte[] data(String app, String mini, int type, String condition, byte[] embedded, boolean distinct) {
        return join(text(1, mini.isEmpty() ? app : mini), text(2, "synthetic-app"), text(3, "合成数据 &=?"), text(4, "description"),
                number(8, distinct ? 1 : 0), text(13, mini.isEmpty() ? "" : app), number(18, 12),
                type == -1 ? new byte[0] : number(19, type), text(20, condition), embedded == null ? new byte[0] : field(21, embedded));
    }
    static byte[] revoke(String app, String mini, int notifyId, String revokeMessageId, int type) {
        return revoke(app, mini, notifyId, revokeMessageId, type, 2);
    }
    static byte[] revoke(String app, String mini, int notifyId, String revokeMessageId, int type, int level) {
        return join(number(1, type), revokeMessageId.isEmpty() ? new byte[0] : text(2, revokeMessageId),
                text(4, mini.isEmpty() ? app : mini), number(8, notifyId),
                text(10, mini.isEmpty() ? "" : app), number(6, level));
    }
    static byte[] push(int sequence, String type, byte[] payload) {
        return field(1, field(3, join(number(1, sequence), text(2, "message-" + sequence), text(3, ""), text(4, type), field(5, payload))));
    }
    static byte[] push(int sequence, String type, byte[] payload, long supportMcsVersion) {
        return field(1, field(3, join(number(1, sequence), text(2, "message-" + sequence), text(3, ""),
                text(4, type), field(5, payload), number(9, supportMcsVersion))));
    }
    static byte[] text(int n, String value) { return field(n, value.getBytes(StandardCharsets.UTF_8)); }
    static byte[] field(int n, byte[] value) { return join(varint((n << 3) | 2), varint(value.length), value); }
    static byte[] number(int n, long value) { return join(varint(n << 3), varint(value)); }
    static byte[] varint(long value) {
        var out = new java.io.ByteArrayOutputStream();
        do { int b = (int) (value & 127); value >>>= 7; out.write(value == 0 ? b : b | 128); } while (value != 0);
        return out.toByteArray();
    }
    static byte[] join(byte[]... parts) {
        var out = new java.io.ByteArrayOutputStream(); for (byte[] part : parts) out.writeBytes(part); return out.toByteArray();
    }

    private static final class DeliveryContext extends ContextWrapper {
        final List<Intent> delivered = new ArrayList<>();
        boolean failStart, failCursorCommit;
        DeliveryContext(Context base) { super(base); }
        @Override public ComponentName startService(Intent intent) {
            delivered.add(new Intent(intent));
            if (failStart) throw new SecurityException("synthetic-denial");
            return intent.getComponent();
        }
        @Override public android.content.SharedPreferences getSharedPreferences(String name, int mode) {
            var actual = super.getSharedPreferences(name, mode);
            if (!name.equals(CnNotificationReceipt.STATE)) return actual;
            return (android.content.SharedPreferences) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{android.content.SharedPreferences.class}, (proxy, method, args) -> {
                if (!method.getName().equals("edit")) return method.invoke(actual, args);
                var editor = actual.edit(); boolean[] cursor = {false};
                return java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[]{android.content.SharedPreferences.Editor.class}, (p, m, a) -> {
                    if (m.getName().equals("putInt") && a[0].equals("cursor")) cursor[0] = true;
                    if (m.getName().equals("commit") && cursor[0] && failCursorCommit) {
                        failCursorCommit = false; m.invoke(editor, a); return false;
                    }
                    Object value = m.invoke(editor, a); return value == editor ? p : value;
                });
            });
        }
    }
}
