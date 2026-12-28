package com.coloros.mcs;

import static org.junit.Assert.*;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import java.net.ProtocolException;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadows.ShadowNotificationManager;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = NotificationPublisherTest.Platform.class)
public class NotificationPublisherTest {
    private static final String TARGET = "synthetic.client", CHANNEL = "synthetic_push";
    private static boolean delegated, revoke;
    private static int delegatedCalls, cancelledCalls;
    private static Notification lastTargetNotification;
    private static final List<NotificationChannel> targetChannels = new ArrayList<>();
    private Context context;

    @Before public void prepare() {
        delegated = revoke = false;
        delegatedCalls = cancelledCalls = 0;
        lastTargetNotification = null;
        targetChannels.clear();
        context = RuntimeEnvironment.getApplication();
        // Positive local publication cases run as an explicitly authorized test user.
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        PackageInfo target = new PackageInfo();
        target.packageName = TARGET;
        target.applicationInfo = new ApplicationInfo();
        target.applicationInfo.packageName = TARGET;
        target.applicationInfo.uid = 12345;
        target.applicationInfo.targetSdkVersion = 32;
        target.requestedPermissions = new String[]{android.Manifest.permission.POST_NOTIFICATIONS};
        target.requestedPermissionsFlags = new int[]{PackageInfo.REQUESTED_PERMISSION_GRANTED};
        Shadows.shadowOf(context.getPackageManager()).installPackage(target);
    }

    @Test public void ordinaryAppFallsBackAndRecordsRealOwner() throws Exception {
        var result = post();
        assertEquals(context.getPackageName(), result.ownerPackage());
        assertEquals("local", result.mode());
        var active = context.getSystemService(NotificationManager.class).getActiveNotifications();
        assertEquals(1, active.length);
        assertEquals(context.getPackageName(), active[0].getPackageName());
    }

    @Test public void realDelegateWinsOverLocalFallback() throws Exception {
        delegated = true;
        targetChannels.add(channel(CHANNEL));
        var result = post();
        assertEquals("system_delegate", result.mode());
        assertEquals(TARGET, result.ownerPackage());
        assertEquals(1, delegatedCalls);
        assertEquals(CHANNEL, lastTargetNotification.getChannelId());
        ApplicationInfo builderApp = lastTargetNotification.extras.getParcelable("android.appInfo");
        assertEquals(TARGET, builderApp.packageName);
        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
        assertNull(context.getSystemService(NotificationManager.class).getNotificationChannel(CHANNEL));
        var diagnostic = context.getSharedPreferences(NotificationPublisher.DIAGNOSTIC_STATE, 0);
        assertEquals("DELEGATE_NOTIFY", diagnostic.getString("stage", ""));
        assertTrue(diagnostic.getBoolean("delegate_query", false));
        assertTrue(diagnostic.getBoolean("target_channel_exists", false));
        assertTrue(diagnostic.getBoolean("notify_started", false));
        assertEquals("delegate", diagnostic.getString("notify_result", ""));
        assertEquals("none", diagnostic.getString("exception_class", ""));
    }

    @Test public void singleExistingTargetChannelCanBeUsedWithoutCreatingOne() throws Exception {
        delegated = true;
        targetChannels.add(channel("existing"));
        assertEquals("system_delegate", post().mode());
        assertEquals("existing", lastTargetNotification.getChannelId());
        assertEquals(1, targetChannels.size());
    }

    @Test public void missingServerChannelUsesExactManagedDelegateChannel() throws Exception {
        delegated = true;
        String managed = "cn_downlink_research_synthetic_custom";
        targetChannels.add(channel(managed));
        var result = NotificationPublisher.post(context, TARGET, "server_custom", "Synthetic", "42", 2,
                (renderContext, channel) -> new Notification.Builder(renderContext, channel)
                        .setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle("Synthetic").build(),
                managed);
        assertEquals("system_delegate", result.mode());
        assertEquals(managed, lastTargetNotification.getChannelId());
        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test public void ambiguousTargetCategoriesAreNotSelectedArbitrarily() throws Exception {
        delegated = true;
        targetChannels.add(channel("first")); targetChannels.add(channel("second"));
        assertEquals("local", post().mode());
        assertEquals(0, delegatedCalls);
        assertEquals(1, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }
    @Test public void missingTargetChannelUsesLocalFallback() throws Exception {
        delegated = true;
        var result = post();
        assertEquals("local", result.mode());
        assertEquals(context.getPackageName(), result.ownerPackage());
        assertEquals(0, delegatedCalls);
        assertEquals(1, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }
    @Test public void delegationRevocationUsesLocalFallback() throws Exception {
        delegated = true; revoke = true;
        targetChannels.add(channel(CHANNEL));
        assertEquals("local", post().mode());
        assertEquals(1, delegatedCalls);
        assertEquals(1, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
        var diagnostic = context.getSharedPreferences(NotificationPublisher.DIAGNOSTIC_STATE, 0);
        assertEquals("LOCAL_NOTIFY", diagnostic.getString("stage", ""));
        assertEquals("local", diagnostic.getString("notify_result", ""));
    }
    @Test public void disabledTargetChannelCannotBeBypassedThroughLocalFallback() {
        delegated = true;
        targetChannels.add(new NotificationChannel(CHANNEL, "Synthetic", NotificationManager.IMPORTANCE_NONE));
        assertEquals("NOTIFICATION_CHANNEL_DISABLED", assertThrows(ProtocolException.class, this::post).getMessage());

        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test @Config(sdk = 35) public void deniedTargetStopsAllRoutes() throws Exception {
        var target = context.getPackageManager().getPackageInfo(TARGET, android.content.pm.PackageManager.GET_PERMISSIONS);
        target.requestedPermissionsFlags = new int[]{0};
        Shadows.shadowOf(context.getPackageManager()).installPackage(target);
        delegated = true;

        targetChannels.add(channel(CHANNEL));
        assertEquals("NOTIFICATIONS_DISABLED", assertThrows(ProtocolException.class, this::post).getMessage());
        assertEquals(0, delegatedCalls);

        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test @Config(sdk = 35) public void delegateDoesNotRequireProvidersOwnNotificationPermission() throws Exception {
        delegated = true;
        targetChannels.add(channel(CHANNEL));
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        assertEquals("system_delegate", post().mode());
    }

    @Test @Config(sdk = 35) public void localFallbackStillRequiresProvidersNotificationPermission() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS);
        assertEquals("NOTIFICATION_PERMISSION_REQUIRED", assertThrows(ProtocolException.class, this::post).getMessage());
    }

    @Test public void mixedBatchOwnersAndModesRemainExplicit() {
        assertEquals(TARGET, NotificationPublisher.merge("none", TARGET));
        assertEquals(TARGET, NotificationPublisher.merge(TARGET, "none"));
        assertEquals("mixed", NotificationPublisher.merge(TARGET, context.getPackageName()));
    }

    @Test public void cancellationUsesOnlyTheRecordedSupportedOwner() {
        delegated = true;
        NotificationPublisher.cancel(context, TARGET, "system_delegate", "42", 2);
        assertEquals(1, cancelledCalls);
        delegated = false;
        assertThrows(SecurityException.class, () -> NotificationPublisher.cancel(context, TARGET, "system_delegate", "42", 2));
        delegated = true;
        assertThrows(SecurityException.class, () -> NotificationPublisher.cancel(context, TARGET, "retired_mode", "42", 2));
        assertEquals(1, cancelledCalls);
    }
    private NotificationPublisher.Result exactPost(String requested) throws ProtocolException {
        return NotificationPublisher.post(context, TARGET, requested, NotificationPublisher.PUSH_CHANNEL_NAME, "42", 2,
                (c, channel) -> new Notification.Builder(c, channel).setSmallIcon(android.R.drawable.stat_notify_chat).build(),
                NotificationPublisher.localPushChannel(TARGET, requested));
    }

    @Test public void messageChannelIsUsedExactlyWithoutRenamingClientsExistingCategory() throws Exception {
        delegated = true;
        var custom = new NotificationChannel("messages", "私信", NotificationManager.IMPORTANCE_LOW);
        custom.setSound(null, null); targetChannels.add(custom); targetChannels.add(channel("other"));
        assertEquals("system_delegate", exactPost("messages").mode());
        assertEquals("messages", lastTargetNotification.getChannelId());
        assertEquals("私信", custom.getName()); assertEquals(NotificationManager.IMPORTANCE_LOW, custom.getImportance());
    }

    @Test public void missingExplicitChannelDoesNotFallIntoMiscellaneousOrAnUnrelatedCategory() throws Exception {
        delegated = true;
        targetChannels.add(channel("miscellaneous")); targetChannels.add(channel("only_other"));
        assertEquals("local", exactPost("messages").mode());
        assertEquals(0, delegatedCalls);
        var own = context.getSystemService(NotificationManager.class);
        String local = NotificationPublisher.localPushChannel(TARGET, "messages");
        assertEquals(local, own.getActiveNotifications()[0].getNotification().getChannelId());
        assertEquals("普通通知", own.getNotificationChannel(local).getName());
        assertNotEquals(local, NotificationPublisher.localPushChannel("other.client", "messages"));
        assertNotEquals(local, NotificationPublisher.localPushChannel(TARGET, "other"));
    }

    @Test public void explicitDisabledChannelIsNotBypassedOrReenabled() {
        delegated = true;
        targetChannels.add(new NotificationChannel("messages", "私信", NotificationManager.IMPORTANCE_NONE));
        assertThrows(ProtocolException.class, () -> exactPost("messages"));

        assertEquals(NotificationManager.IMPORTANCE_NONE, targetChannels.get(0).getImportance());
    }

    @Test public void ownedChannelNameMigrationRetainsDisabledAndQuietSettingsAndOtherCategories() throws Exception {
        var nm = context.getSystemService(NotificationManager.class);
        var blocked = new NotificationChannel(NotificationPublisher.defaultPushChannel(TARGET), "Push · client", NotificationManager.IMPORTANCE_NONE);
        blocked.setSound(null, null); blocked.enableVibration(false); nm.createNotificationChannel(blocked);
        var other = new NotificationChannel("service", "连接服务", NotificationManager.IMPORTANCE_LOW); nm.createNotificationChannel(other);
        NotificationPublisher.renameOwnedPushChannels(context);
        var migrated = nm.getNotificationChannel(blocked.getId());
        assertEquals("普通通知", migrated.getName()); assertEquals(0, migrated.getImportance());
        assertNull(migrated.getSound()); assertFalse(migrated.shouldVibrate());
        assertEquals(NotificationPublisher.PUSH_CHANNEL_GROUP_ID, migrated.getGroup());
        assertEquals(NotificationPublisher.PUSH_CHANNEL_GROUP_NAME, nm.getNotificationChannelGroup(migrated.getGroup()).getName());
        assertEquals("连接服务", nm.getNotificationChannel("service").getName());
        assertNull(nm.getNotificationChannel("service").getGroup());
        NotificationPublisher.renameOwnedPushChannels(context);
        assertEquals(2, nm.getNotificationChannels().size());
    }

    @Test public void existingManagedGroupRenamesInPlaceWithoutRecreatingChannels() throws Exception {
        var nm = context.getSystemService(NotificationManager.class);
        nm.createNotificationChannelGroup(new android.app.NotificationChannelGroup("oplus_push", "OPlus Push"));
        var old = new NotificationChannel(NotificationPublisher.defaultPushChannel(TARGET), "普通通知", NotificationManager.IMPORTANCE_NONE);
        old.setGroup("oplus_push");
        old.setSound(null, null);
        nm.createNotificationChannel(old);
        NotificationPublisher.renameOwnedPushChannels(context);
        assertEquals("OPush", nm.getNotificationChannelGroup("oplus_push").getName());
        assertEquals("oplus_push", nm.getNotificationChannel(old.getId()).getGroup());
        assertEquals(NotificationManager.IMPORTANCE_NONE, nm.getNotificationChannel(old.getId()).getImportance());
        assertNull(nm.getNotificationChannel(old.getId()).getSound());
        assertEquals(1, nm.getNotificationChannels().size());
        assertEquals(1, nm.getNotificationChannelGroups().size());
    }

    @Test public void newLocalPushChannelIsInOPushGroup() throws Exception {
        String id = NotificationPublisher.defaultPushChannel(TARGET);
        assertEquals("local", NotificationPublisher.post(context, TARGET, id, "普通通知", "new", 5,
                (render, channel) -> new Notification.Builder(render, channel)
                        .setSmallIcon(android.R.drawable.stat_notify_chat).build()).mode());
        var manager = context.getSystemService(NotificationManager.class);
        assertEquals(NotificationPublisher.PUSH_CHANNEL_GROUP_ID, manager.getNotificationChannel(id).getGroup());
    }

    private NotificationPublisher.Result post() throws ProtocolException {
        return NotificationPublisher.post(context, TARGET, CHANNEL, "Synthetic", "42", 2,
                (renderContext, channel) -> new Notification.Builder(renderContext, channel)
                        .setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle("Synthetic").build());
    }

    private NotificationPublisher.Result replace(NotificationPublisher.Result previous) throws ProtocolException {
        return NotificationPublisher.post(context, TARGET, CHANNEL, "Synthetic", "42", 2,
                (renderContext, channel) -> new Notification.Builder(renderContext, channel)
                        .setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle("Replacement").build(),
                CHANNEL, previous);
    }

    @Test public void occupiedLocalSlotMovesToRealDelegateWithoutLeavingProviderCopy() throws Exception {
        post();
        delegated = true; targetChannels.add(channel(CHANNEL));
        assertEquals("system_delegate", replace(new NotificationPublisher.Result(context.getPackageName(), "local")).mode());
        assertEquals(1, delegatedCalls);
        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test public void revokedDelegateDuringLocalMoveRestoresExactlyOneProviderCopy() throws Exception {
        post();
        delegated = revoke = true; targetChannels.add(channel(CHANNEL));
        assertEquals("local", replace(new NotificationPublisher.Result(context.getPackageName(), "local")).mode());
        var active = context.getSystemService(NotificationManager.class).getActiveNotifications();
        assertEquals(1, active.length);
        assertEquals("Replacement", active[0].getNotification().extras.getString("android.title"));
    }

    @Test public void localMovePreservesBlockedProviderChannel() throws Exception {
        var nm = context.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Blocked", NotificationManager.IMPORTANCE_NONE));
        delegated = true; targetChannels.add(channel(CHANNEL));
        assertThrows(ProtocolException.class, () -> replace(new NotificationPublisher.Result(context.getPackageName(), "local")));
        assertEquals(0, delegatedCalls);
    }

    @Test public void occupiedDelegateSlotDoesNotFallBackAndLeaveTwoCopiesAfterRevocation() throws Exception {
        delegated = true; revoke = true; targetChannels.add(channel(CHANNEL));
        assertThrows(ProtocolException.class, () -> replace(new NotificationPublisher.Result(TARGET, "system_delegate")));
        assertEquals(1, delegatedCalls);
        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }

    @Test public void occupiedUnsupportedSlotFailsClosedWithoutDuplicateOrReassigningOwner() throws Exception {
        delegated = true; targetChannels.add(channel(CHANNEL));
        var prior = new NotificationPublisher.Result(TARGET, "retired_mode");
        assertEquals("NOTIFICATION_SLOT_PUBLISHER_UNAVAILABLE",
                assertThrows(ProtocolException.class, () -> replace(prior)).getMessage());
        assertEquals(0, delegatedCalls);
        assertEquals(0, context.getSystemService(NotificationManager.class).getActiveNotifications().length);
    }
    @Test public void historicalUnsupportedLedgerSlotIsRetainedAndCannotBeReassignedOrCancelled() throws Exception {
        var state = context.getSharedPreferences(NotificationLedger.STATE, 0);
        String tag = "historical";
        var publication = new NotificationPublisher.Result(TARGET, "retired_mode");
        var entry = NotificationLedger.entry(TARGET, "", "old-message", tag, 9, publication);
        var edit = state.edit();
        NotificationLedger.append(context, edit, entry);
        assertTrue(edit.commit());
        String before = state.getString(NotificationLedger.KEY, "");
        assertThrows(SecurityException.class, () -> NotificationLedger.slot(context, TARGET, "", tag, 9));
        assertThrows(SecurityException.class, () -> NotificationLedger.cancel(context, TARGET, "", null));
        assertEquals(before, state.getString(NotificationLedger.KEY, ""));
        assertEquals(0, cancelledCalls);
    }

    @Test public void occupiedDelegateSlotUpdatesThroughExistingDelegate() throws Exception {
        delegated = true; targetChannels.add(channel(CHANNEL));
        assertEquals("system_delegate", replace(new NotificationPublisher.Result(TARGET, "system_delegate")).mode());
        assertEquals(1, delegatedCalls); assertEquals("Replacement", lastTargetNotification.extras.getString("android.title"));
    }

    private static NotificationChannel channel(String id) {
        return new NotificationChannel(id, "Synthetic", NotificationManager.IMPORTANCE_DEFAULT);
    }

    @Implements(NotificationManager.class)
    public static class Platform extends ShadowNotificationManager {
        @RealObject private NotificationManager manager;
        private boolean targetContext() {
            Context owner = ReflectionHelpers.getField(manager, "mContext");
            return TARGET.equals(owner.getPackageName());
        }
        @Implementation(minSdk = 29) protected boolean canNotifyAsPackage(String pkg) { return delegated; }
        @Implementation(minSdk = 30) protected void cancelAsPackage(String pkg, String tag, int id) {
            assertEquals(TARGET, pkg); assertEquals("42", tag); assertEquals(2, id); cancelledCalls++;
        }
        @Implementation(minSdk = 26) protected NotificationChannel getNotificationChannel(String id) {
            if (!targetContext()) return super.getNotificationChannel(id);
            return targetChannels.stream().filter(c -> c.getId().equals(id)).findFirst().orElse(null);
        }
        @Implementation(minSdk = 26) public List<NotificationChannel> getNotificationChannels() {
            return targetContext() ? targetChannels : super.getNotificationChannels();
        }
        @Implementation(minSdk = 29) protected void notifyAsPackage(String pkg, String tag, int id, Notification notification) {
            delegatedCalls++;
            if (revoke) throw new SecurityException("synthetic revocation");
            assertEquals(TARGET, pkg);
            lastTargetNotification = notification;
        }
    }

}
