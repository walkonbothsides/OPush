package com.coloros.mcs;

import static org.junit.Assert.*;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import java.net.ProtocolException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CnNotificationReceiptTest {
    @Test @Config(sdk = 35)
    public void deniedTargetPermissionSuppressesDisplayAndAdvancesCursor() throws Exception {
        Context context = readyContext();
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        ProtocolException failure = assertThrows(ProtocolException.class,
                () -> CnNotificationReceipt.post(context, "synthetic", "synthetic"));
        assertEquals("NOTIFICATIONS_DISABLED", failure.getMessage());
        var receipt = CnNotificationReceipt.receivePlaintext(context, push(10, "1", SdkRegistrationResearch.CLIENT), -1);
        assertFalse(receipt.posted);
        assertTrue(ServiceEventLog.read(context).contains("目标应用通知已关闭"));
        assertEquals(10, receipt.cursor);
        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test public void unpinnedRecipientCannotRenderOrCommitCursor() {
        Context context = RuntimeEnvironment.getApplication();
        assertThrows(Exception.class, () -> CnNotificationReceipt.receive(context,
                new byte[16], new byte[16], -1));
        assertTrue(context.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().isEmpty());
        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test public void basicRendererPostsUnderResearchPackageWithImmutableClientLaunch() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        var pm = Shadows.shadowOf(context.getPackageManager());
        var client = new android.content.pm.PackageInfo(); client.packageName = SdkRegistrationResearch.CLIENT;
        client.applicationInfo = new android.content.pm.ApplicationInfo();
        client.applicationInfo.packageName = SdkRegistrationResearch.CLIENT; client.applicationInfo.enabled = true;
        client.setLongVersionCode(86);
        pm.installPackage(client);
        var activity = pm.addActivityIfNotPresent(new ComponentName(SdkRegistrationResearch.CLIENT,
                SdkRegistrationResearch.CLIENT + ".MainActivity"));
        activity.exported = true; activity.enabled = true; activity.applicationInfo.enabled = true;
        var info = new ResolveInfo();
        info.activityInfo = activity; info.isDefault = true;
        pm.addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(SdkRegistrationResearch.CLIENT), info);
        CnNotificationReceipt.post(context, "synthetic title", "synthetic content");
        var posted = context.getSystemService(NotificationManager.class).getActiveNotifications();
        assertEquals(1, posted.length);
        assertEquals(context.getPackageName(), posted[0].getPackageName());
        assertEquals(CnNotificationReceipt.CHANNEL, posted[0].getNotification().getChannelId());
        assertNotNull(posted[0].getNotification().contentIntent);
        Intent launch = Shadows.shadowOf(posted[0].getNotification().contentIntent).getSavedIntent();
        assertEquals(SdkRegistrationResearch.CLIENT, launch.getComponent().getPackageName());
        assertFalse(launch.hasExtra("android-support-nav:controller:deepLinkIds"));
        assertTrue(context.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().isEmpty());
    }

    @Test public void missingPackageCannotPost() {
        Context context = RuntimeEnvironment.getApplication();
        assertThrows(ProtocolException.class, () -> CnNotificationReceipt.post(context, "synthetic", "synthetic"));
        assertTrue(context.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().isEmpty());
    }

    private Context readyContext() throws Exception {
        return readyContext(true);
    }

    private Context readyContext(boolean launcher) throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        var pm = Shadows.shadowOf(context.getPackageManager());
        var client = new android.content.pm.PackageInfo(); client.packageName = SdkRegistrationResearch.CLIENT;
        client.applicationInfo = new android.content.pm.ApplicationInfo();
        client.applicationInfo.packageName = SdkRegistrationResearch.CLIENT; client.applicationInfo.enabled = true;
        client.setLongVersionCode(86);
        pm.installPackage(client);
        context.getSharedPreferences("app_registration_state", 0).edit()
                .putString("registration_id", "synthetic-own-registration").commit();
        if (!launcher) return context;
        var activity = pm.addActivityIfNotPresent(new ComponentName(SdkRegistrationResearch.CLIENT,
                SdkRegistrationResearch.CLIENT + ".MainActivity"));
        activity.exported = true; activity.enabled = true; activity.applicationInfo.enabled = true;
        var info = new ResolveInfo(); info.activityInfo = activity; info.isDefault = true;
        pm.addResolveInfoForIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(SdkRegistrationResearch.CLIENT), info);
        return context;
    }

    @Test public void missingLauncherStillPostsAndProcessesNextMessage() throws Exception {
        Context context = readyContext(false);
        var manager = context.getSystemService(NotificationManager.class);
        for (int sequence : new int[]{326, 327}) {
            var receipt = CnNotificationReceipt.receivePlaintext(context,
                    push(sequence, "1", SdkRegistrationResearch.CLIENT), sequence - 1);
            assertTrue(receipt.posted);
            assertEquals(sequence, receipt.cursor);
        }
        assertEquals(2, manager.getActiveNotifications().length);
        for (var item : manager.getActiveNotifications()) assertNull(item.getNotification().contentIntent);
    }

    @Test public void unsupportedClientUpdateCannotPostOrCommitCursor() throws Exception {
        Context context = readyContext();
        var client = context.getPackageManager().getPackageInfo(SdkRegistrationResearch.CLIENT, 0);
        client.setLongVersionCode(87);
        Shadows.shadowOf(context.getPackageManager()).installPackage(client);
        ProtocolException failure = assertThrows(ProtocolException.class,
                () -> CnNotificationReceipt.receivePlaintext(context,
                        push(10, "1", SdkRegistrationResearch.CLIENT), -1));
        assertEquals("NOTIFICATION_CLIENT_VERSION", failure.getMessage());
        assertTrue(context.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().isEmpty());
        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test public void batchPostsDistinctNotificationsAndReplayKeepsDurableCursor() throws Exception {
        Context context = readyContext();
        byte[] batch = join(push(10, "1", SdkRegistrationResearch.CLIENT), push(11, "1", SdkRegistrationResearch.CLIENT));
        var first = CnNotificationReceipt.receivePlaintext(context, batch, -1);
        assertTrue(first.posted); assertFalse(first.duplicate); assertEquals(11, first.cursor);
        assertEquals(context.getPackageName(), first.ownerPackage);
        assertEquals("local", first.deliveryMode);
        assertTrue(first.postedByProvider); assertFalse(first.postedByNotifyMe);
        var manager = context.getSystemService(NotificationManager.class);
        assertEquals(2, manager.getActiveNotifications().length);
        assertNotEquals(manager.getActiveNotifications()[0].getId(), manager.getActiveNotifications()[1].getId());
        var state = context.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        var saved = state.getAll();
        assertEquals(context.getPackageName(), saved.get("notification_owner_package"));
        assertEquals("local", saved.get("notification_delivery_mode"));
        var replay = CnNotificationReceipt.receivePlaintext(context, batch, -1);
        assertFalse(replay.posted); assertTrue(replay.duplicate); assertEquals(11, replay.cursor);
        assertEquals("none", replay.ownerPackage);
        assertEquals(saved, state.getAll());
        assertEquals(2, manager.getActiveNotifications().length);
        assertFalse(saved.toString().contains("synthetic-title"));
        assertFalse(saved.toString().contains("synthetic-content"));
    }

    @Test public void pausedAndDisabledRecipientsPersistProgressWithoutPostingThenResume() throws Exception {
        Context c = readyContext();
        var policy = ClientRegistrationStore.state(c, SdkRegistrationResearch.CLIENT);
        policy.edit().putBoolean("paused", true).commit();
        var receipt = CnNotificationReceipt.receivePlaintext(c, push(10, "1", SdkRegistrationResearch.CLIENT), -1);
        assertEquals(10, receipt.cursor); assertFalse(receipt.posted);
        assertEquals(10, c.getSharedPreferences(CnNotificationReceipt.STATE, 0).getInt("cursor", -1));
        assertArrayEquals(McsDownlinkCodec.pubAck(1, 10), McsDownlinkCodec.pubAck(1, receipt.cursor));
        policy.edit().putBoolean("paused", false).putInt("notification_switch", 2).commit();
        receipt = CnNotificationReceipt.receivePlaintext(c, push(11, "1", SdkRegistrationResearch.CLIENT), 10);
        assertEquals(11, receipt.cursor); assertFalse(receipt.posted);
        assertEquals(0, c.getSystemService(NotificationManager.class).getActiveNotifications().length);
        policy.edit().putInt("notification_switch", 1).commit();
        receipt = CnNotificationReceipt.receivePlaintext(c, push(12, "1", SdkRegistrationResearch.CLIENT), 11);
        assertTrue(receipt.posted); assertEquals(12, receipt.cursor);
        assertEquals(1, c.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test public void partiallyHandledBatchResumesWithoutReplacingEarlierNotifications() throws Exception {
        Context context = readyContext();
        byte[] first = push(10, "1", SdkRegistrationResearch.CLIENT);
        CnNotificationReceipt.receivePlaintext(context, first, -1);
        var resumed = CnNotificationReceipt.receivePlaintext(context,
                join(first, push(11, "1", SdkRegistrationResearch.CLIENT)), 10);
        assertTrue(resumed.posted); assertTrue(resumed.duplicate); assertEquals(11, resumed.cursor);
        assertEquals(2, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test public void downlinkClickFieldsReachDetailAndEarlierNotificationKeepsItsOwnExtras() throws Exception {
        Context c = readyContext();
        String app = SdkRegistrationResearch.CLIENT;
        var detail = Shadows.shadowOf(c.getPackageManager()).addActivityIfNotPresent(new ComponentName(app, app + ".Detail"));
        detail.exported = true; detail.enabled = true; detail.applicationInfo.enabled = true;
        byte[] first = clickPush(20, app, "first"), second = clickPush(21, app, "second");
        var receipt = CnNotificationReceipt.receivePlaintext(c, join(first, second), -1);
        assertEquals(21, receipt.cursor);
        var notifications = c.getSystemService(NotificationManager.class).getActiveNotifications();
        assertEquals(2, notifications.length);
        for (var item : notifications) {
            Intent intent = Shadows.shadowOf(item.getNotification().contentIntent).getSavedIntent();
            assertEquals(new ComponentName(app, app + ".Detail"), intent.getComponent());
            assertEquals(item.getId() == 20 + 4096 ? "first" : "second", intent.getStringExtra("item"));
            assertEquals(NotificationPublisher.localPushChannel(app, "synthetic_messages"), item.getNotification().getChannelId());
            assertEquals("普通通知", c.getSystemService(NotificationManager.class)
                    .getNotificationChannel(item.getNotification().getChannelId()).getName());
            assertEquals("OPPO Push", item.getNotification().category);
        }
        assertNotEquals(notifications[0].getNotification().contentIntent, notifications[1].getNotification().contentIntent);
        var state = c.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().toString();
        assertFalse(state.contains(".Detail")); assertFalse(state.contains("\"item\""));
    }

    @Test public void commercialAndClassifiedNotificationsHaveIndependentNamedChannelsAndSameSourceCategory() throws Exception {
        Context c = readyContext();
        try (var normal = new McsNotificationMessage(); var marketing = new McsNotificationMessage(); var chat = new McsNotificationMessage()) {
            normal.appPackage = marketing.appPackage = chat.appPackage = SdkRegistrationResearch.CLIENT;
            normal.title = marketing.title = chat.title = "synthetic";
            marketing.isCommercial = true; chat.secondClassify = "IM";
            CnNotificationReceipt.post(c, normal, "classification-normal");
            CnNotificationReceipt.post(c, marketing, "classification-marketing");
            CnNotificationReceipt.post(c, chat, "classification-im");
            var manager = c.getSystemService(NotificationManager.class);
            var kinds = new java.util.HashSet<String>();
            for (var item : manager.getActiveNotifications()) {
                assertEquals("OPPO Push", item.getNotification().category);
                kinds.add(manager.getNotificationChannel(item.getNotification().getChannelId()).getName().toString());
            }
            assertEquals(java.util.Set.of("普通通知", "营销通知", "即时聊天及音视频通话"), kinds);
            NotificationPublisher.renameOwnedPushChannels(c);
            assertEquals("营销通知", manager.getNotificationChannel(PushNotificationClassification.MARKETING.channelId(normal.appPackage)).getName());
            assertTrue(c.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().isEmpty());
        }
    }

    private static byte[] clickPush(int sequence, String app, String item) {
        byte[] notification = join(text(1, app), text(2, "synthetic-app"), text(3, "synthetic-title"),
                text(4, "synthetic-content"), text(5, ""), number(6, 4), text(7, app + ".Detail"),
                text(9, "{\"item\":\"" + item + "\"}"), number(10, 0), text(13, ""), number(23, 1),
                text(30, "synthetic_messages"));
        return field(1, field(3, join(number(1, sequence), text(2, "synthetic-id-" + sequence),
                text(4, "1"), field(5, notification))));
    }

    @Test public void invalidBatchMemberCannotPostEarlierMemberOrAdvanceCursor() throws Exception {
        Context context = readyContext();
        byte[] first = push(10, "1", SdkRegistrationResearch.CLIENT);
        for (byte[] invalid : new byte[][]{
                push(11, "1", "untrusted.synthetic"), push(11, "4", SdkRegistrationResearch.CLIENT),
                push(Integer.MAX_VALUE, "1", SdkRegistrationResearch.CLIENT)}) {
            assertThrows(ProtocolException.class,
                    () -> CnNotificationReceipt.receivePlaintext(context, join(first, invalid), -1));
            assertTrue(context.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll().isEmpty());
            assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
        }
    }

    @Test public void stalledCursorRecoversWithReorderedAndRepeatedMessages() throws Exception {
        Context context = readyContext();
        var state = context.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        state.edit().putInt("cursor", 325).commit();
        byte[] first = push(327, "1", SdkRegistrationResearch.CLIENT);
        byte[] second = push(328, "1", SdkRegistrationResearch.CLIENT);
        var batch = join(second, first, first);
        var receipt = CnNotificationReceipt.receivePlaintext(context, batch, -1);
        assertEquals(328, receipt.cursor);
        assertTrue(receipt.duplicate);
        assertEquals(2, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
        assertFalse(CnNotificationReceipt.receivePlaintext(context, batch, -1).posted);
        assertEquals(328, state.getInt("cursor", -1));
    }

    @Test public void conflictingBatchCannotBeSkippedOrPartiallyPosted() throws Exception {
        Context context = readyContext();
        byte[] first = push(327, "1", SdkRegistrationResearch.CLIENT);
        byte[] other = push(327, "4", SdkRegistrationResearch.CLIENT);
        try (var envelope = McsPushEnvelope.decode(first)) {
            CnNotificationReceipt.requestSkip(context, 327,
                    CnNotificationReceipt.fingerprint(envelope.messages.get(0)), "NOTIFICATION_DUPLICATE");
        }
        var batch = join(push(326, "1", SdkRegistrationResearch.CLIENT), first, other);
        var failure = assertThrows(CnNotificationReceipt.Rejected.class,
                () -> CnNotificationReceipt.receivePlaintext(context, batch, 325));
        assertEquals("NOTIFICATION_BATCH_CONFLICT", failure.getMessage());
        assertEquals(325, failure.cursor);
        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
        assertFalse(context.getSharedPreferences(CnNotificationReceipt.STATE, 0).contains("cursor"));
    }

    @Test public void legacySingleMessageFingerprintSurvivesUpgradeAndConflictsStop() throws Exception {
        Context context = readyContext();
        byte[] fixture = push(10, "1", SdkRegistrationResearch.CLIENT);
        var state = context.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        state.edit().putInt("cursor", 10).putString("fingerprint", McsSessionMaterial.hex(
                java.security.MessageDigest.getInstance("SHA-256").digest(fixture), false)).commit();
        var duplicate = CnNotificationReceipt.receivePlaintext(context, fixture, 10);
        assertTrue(duplicate.duplicate); assertFalse(duplicate.posted);
        state.edit().putString("fingerprint", "synthetic-conflict").commit();
        assertThrows(ProtocolException.class, () -> CnNotificationReceipt.receivePlaintext(context, fixture, 10));
        assertEquals(10, state.getInt("cursor", -1));
        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test public void requestedSkipConsumesOnlyTheMatchingMessage() throws Exception {
        Context context = readyContext();
        byte[] message = McsMessageDeliveryTest.push(10, "1", text(1, SdkRegistrationResearch.CLIENT));
        var rejected = assertThrows(CnNotificationReceipt.Rejected.class,
                () -> CnNotificationReceipt.receivePlaintext(context, message, -1));
        assertEquals("NOTIFICATION_REQUIRED_FIELD", rejected.getMessage());
        try (var envelope = McsPushEnvelope.decode(message)) {
            String fingerprint = CnNotificationReceipt.fingerprint(envelope.messages.get(0));
            assertTrue(CnNotificationReceipt.requestSkip(context, 10, fingerprint, rejected.getMessage()));
            assertFalse(CnNotificationReceipt.requestSkip(context, 10, fingerprint, rejected.getMessage()));
        }
        var receipt = CnNotificationReceipt.receivePlaintext(context, message, -1);
        assertFalse(receipt.posted);
        assertEquals(10, receipt.cursor);
        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
        var state = context.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        assertEquals(10, state.getInt("cursor", -1));
        assertFalse(state.contains("skip_sequence"));
        assertFalse(state.contains("skip_fingerprint"));
        var replay = CnNotificationReceipt.receivePlaintext(context,
                join(message, push(11, "1", SdkRegistrationResearch.CLIENT)), -1);
        assertTrue(replay.posted);
        assertEquals(11, replay.cursor);
    }

    @Test public void skipDoesNotDropDifferentMessageContent() throws Exception {
        Context context = readyContext();
        assertTrue(CnNotificationReceipt.requestSkip(context, 10, "synthetic-other-fingerprint",
                "NOTIFICATION_REQUIRED_FIELD"));
        var receipt = CnNotificationReceipt.receivePlaintext(context,
                push(10, "1", SdkRegistrationResearch.CLIENT), -1);
        assertTrue(receipt.posted);
        assertEquals(10, receipt.cursor);
        assertEquals(1, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test public void correctedMessageIsDeliveredEvenWithMatchingOldIsolationRecord() throws Exception {
        Context context = readyContext();
        byte[] message = push(327, "1", SdkRegistrationResearch.CLIENT);
        try (var envelope = McsPushEnvelope.decode(message)) {
            assertTrue(CnNotificationReceipt.requestSkip(context, 327,
                    CnNotificationReceipt.fingerprint(envelope.messages.get(0)), "NOTIFICATION_REQUIRED_FIELD"));
        }
        var receipt = CnNotificationReceipt.receivePlaintext(context, message, 325);
        assertTrue(receipt.posted);
        assertEquals(327, receipt.cursor);
        assertFalse(context.getSharedPreferences(CnNotificationReceipt.STATE, 0).contains("skip_sequence"));
    }

    @Test public void queueResetMovesPastBlockedCursorAndDropsSkipState() throws Exception {
        Context context = readyContext();
        var state = context.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        state.edit().putInt("cursor", 73).putString("fingerprint", "stale-fingerprint")
                .putInt("fingerprint_version", 2).putInt("pending_route_sequence", 74).commit();
        assertTrue(CnNotificationReceipt.requestSkip(context, 75, "stale-fingerprint", "NOTIFICATION_DUPLICATE"));
        assertEquals(74, CnNotificationReceipt.resetQueue(context, 74));
        assertEquals(74, state.getInt("cursor", -1));
        assertEquals(2, state.getInt("fingerprint_version", 0));
        assertFalse(state.contains("fingerprint"));
        assertFalse(state.contains("skip_sequence"));
        assertFalse(state.contains("pending_route_sequence"));
        var receipt = CnNotificationReceipt.receivePlaintext(context,
                push(75, "1", SdkRegistrationResearch.CLIENT), 74);
        assertTrue(receipt.posted);
        assertEquals(75, receipt.cursor);
    }

    private static byte[] push(int sequence, String type, String recipient) {
        byte[] notification = join(text(1, recipient), text(2, "synthetic-app"), text(3, "synthetic-title"),
                text(4, "synthetic-content"), text(5, ""), number(6, 0), number(10, 0),
                text(13, ""), number(23, 1));
        return field(1, field(3, join(number(1, sequence), text(2, "synthetic-id-" + sequence),
                text(4, type), field(5, notification))));
    }
    private static byte[] text(int n, String value) {
        return field(n, value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    private static byte[] field(int n, byte[] value) { return join(varint((n << 3) | 2), varint(value.length), value); }
    private static byte[] number(int n, long value) { return join(varint(n << 3), varint(value)); }
    private static byte[] varint(long value) {
        var out = new java.io.ByteArrayOutputStream();
        do { int b = (int) (value & 127); value >>>= 7; out.write(value == 0 ? b : b | 128); } while (value != 0);
        return out.toByteArray();
    }
    private static byte[] join(byte[]... parts) {
        var out = new java.io.ByteArrayOutputStream();
        for (byte[] part : parts) out.writeBytes(part);
        return out.toByteArray();
    }
}
