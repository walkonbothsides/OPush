package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/** Local Parcel/manifest contract tests. These do NOT establish remote or official SDK IPC. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class McsEntryServiceTest {
    private McsEntryService service;
    private IBinder binder;

    @Before public void setup() {
        service = Robolectric.buildService(McsEntryService.class).create().get();
        ServiceEventLog.clear(service);
        binder = service.onBind(new Intent());
    }

    private void transact(int code, Parcel data, Parcel reply) throws Throwable {
        data.setDataPosition(0);
        Method method = binder.getClass().getDeclaredMethod("onTransact",
                int.class, Parcel.class, Parcel.class, int.class);
        method.setAccessible(true);
        try { method.invoke(binder, code, data, reply, 0); }
        catch (InvocationTargetException e) { throw e.getCause(); }
    }

    @Test public void descriptorAndRegistrationParcelMatchAidlishContract() throws Throwable {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            transact(IBinder.INTERFACE_TRANSACTION, data, reply);
            reply.setDataPosition(0);
            assertEquals("com.mcs.aidl.IMcsSdkService", reply.readString());
            data.writeInterfaceToken("com.mcs.aidl.IMcsSdkService");
            data.writeInt(1);
            Bundle bundle = new Bundle();
            bundle.putInt("type", 12289);
            bundle.putString("appPackage", "untrusted.claim");
            bundle.putString("appSecret", "unit-test-sensitive-sentinel");
            bundle.writeToParcel(data, 0);
            try {
                transact(1, data, reply);
            } catch (UnsupportedOperationException e) {
                fail("Registration must reach the app registration bridge: " + e.getMessage());
            }
            assertEquals(12289, service.getSharedPreferences("poc_state", 0).getInt("command", -1));
            assertEquals(5, service.getSharedPreferences("poc_state", 0).getAll().size());
            assertFalse(ProbeState.summary(service).contains("sentinel"));
            assertFalse(ProbeState.summary(service).contains("untrusted.claim"));
        } finally { data.recycle(); reply.recycle(); }
    }

    @Test public void nullAndInvalidBundlesDoNotRecordRequest() throws Throwable {
        for (boolean present : new boolean[]{false, true}) {
            Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                data.writeInterfaceToken("com.mcs.aidl.IMcsSdkService");
                data.writeInt(present ? 1 : 0);
                if (present) {
                    Bundle b = new Bundle();
                    b.putString("type", "12289");
                    b.writeToParcel(data, 0);
                }
                try { transact(1, data, reply); fail("Invalid command"); }
                catch (IllegalArgumentException expected) { }
            } finally { data.recycle(); reply.recycle(); }
        }
        assertTrue(service.getSharedPreferences("poc_state", 0).getAll().isEmpty());
    }

    @Test public void wrongDescriptorIsRejectedBeforeRecording() throws Throwable {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("wrong.descriptor");
            try { transact(1, data, reply); fail("Wrong interface"); }
            catch (SecurityException expected) { }
            assertTrue(service.getSharedPreferences("poc_state", 0).getAll().isEmpty());
        } finally { data.recycle(); reply.recycle(); }
    }

    @Test public void malformedStartedRequestsDoNotCrashOrReplaceValidDiagnostic() {
        service.onStartCommand(new Intent().putExtra("type", 12289)
                .putExtra("appPackage", "untrusted.claim"), 0, 1);
        assertEquals(-1, service.getSharedPreferences("poc_state", 0).getInt("caller_uid", 42));
        assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(null, 0, 2));
        service.onStartCommand(new Intent().putExtra("type", "12289"), 0, 3);
        assertEquals(12289, service.getSharedPreferences("poc_state", 0).getInt("command", -1));
    }

    @Test public void startedRegistrationUsesRegistrationOnlyCompatibilityPath() {
        McsEntryService local = Robolectric.buildService(McsEntryService.class).create().get();
        Intent request = new Intent("com.coloros.mcssdk.action.RECEIVE_SDK_MESSAGE")
                .putExtra("type", 12289).putExtra("appPackage", "synthetic.victim")
                .putExtra("appKey", "synthetic-key").putExtra("appSecret", "synthetic-secret")
                .putExtra("callerUid", 12345).putExtra("callingPackage", "synthetic.victim");
        assertEquals(android.app.Service.START_NOT_STICKY, local.onStartCommand(request, 0, 11));
        assertTrue(Shadows.shadowOf(local).isStoppedBySelf());
        assertTrue(ServiceEventLog.read(local).contains("收到注册请求  event=SDK_REGISTRATION_STARTED"));
        assertEquals("startService", local.getSharedPreferences("poc_state", 0)
                .getString("transport", ""));
        assertEquals(android.app.Service.START_NOT_STICKY,
                local.onStartCommand(new Intent().putExtra("type", 12291), 0, 12));
    }

    @Test public void startedServiceCompatibilityIsLimitedToRegistration() {
        assertTrue(SdkCommandDispatcher.acceptsStartedServiceRegistration(12289));
        for (int command : new int[]{12290, 12291, 12299, 12300, 12306, 12307, 12317, 12319})
            assertFalse(SdkCommandDispatcher.acceptsStartedServiceRegistration(command));
    }

    @Test public void startedMutatingCommandsCannotImpersonateClientEvenWithSdkCredentials() {
        McsEntryService local = Robolectric.buildService(McsEntryService.class).create().get();
        for (int command : new int[]{12290, 12299, 12300, 12307, 12317, 12319}) {
            Intent claimed = new Intent("com.mcs.action.RECEIVE_SDK_MESSAGE")
                    .putExtra("type", command).putExtra("appPackage", "synthetic.victim")
                    .putExtra("appKey", "synthetic-key").putExtra("appSecret", "synthetic-secret")
                    .putExtra("registerID", "synthetic-registration")
                    .putExtra("callingUid", 12345);
            assertEquals(android.app.Service.START_NOT_STICKY,
                    local.onStartCommand(claimed, 0, command));
            assertTrue(Shadows.shadowOf(local).isStoppedBySelf());
        }
        assertTrue(local.getSharedPreferences("sdk_command_result", 0).getAll().isEmpty());
        assertTrue(local.getSharedPreferences("sdk_enrollment_result", 0).getAll().isEmpty());
    }

    @Test public void statisticBatchIsAcceptedWithoutRetainingItsContents() {
        McsEntryService local = Robolectric.buildService(McsEntryService.class).create().get();
        ServiceEventLog.clear(local);
        java.util.ArrayList<String> list = new java.util.ArrayList<>();
        list.add("private-token-sentinel");
        assertEquals(android.app.Service.START_NOT_STICKY, local.onStartCommand(
                new Intent().putExtra("type", 12291).putExtra("count", 1)
                        .putStringArrayListExtra("list", list), 0, 21));
        assertTrue(Shadows.shadowOf(local).isStoppedBySelf());
        assertEquals(12291, local.getSharedPreferences("poc_state", 0).getInt("command", -1));
        assertTrue(ServiceEventLog.read(local).contains("统计"));
        assertFalse(ServiceEventLog.read(local).contains("sentinel"));
    }

    @Test public void malformedStatisticBatchDoesNotCrashOrRunRegistration() {
        McsEntryService local = Robolectric.buildService(McsEntryService.class).create().get();
        ServiceEventLog.clear(local);
        assertEquals(android.app.Service.START_NOT_STICKY, local.onStartCommand(
                new Intent().putExtra("type", 12291).putExtra("count", 0), 0, 22));
        assertTrue(Shadows.shadowOf(local).isStoppedBySelf());
        assertEquals(12291, local.getSharedPreferences("poc_state", 0).getInt("command", -1));
        assertFalse(ServiceEventLog.read(local).contains("统计"));
    }
    @Test public void sdkActiveActionUsesItsActualStringContractWithoutRegistrationExtras() {
        service.onStartCommand(new Intent("com.heytap.mcs.action.active").putExtra("commandType", "acceleratePing"), 0, 30);
        assertEquals(12321, service.getSharedPreferences("poc_state", 0).getInt("command", -1));
        assertTrue(Shadows.shadowOf(service).isStoppedBySelf());
        assertTrue(service.getSharedPreferences("sdk_enrollment_result", 0).getAll().isEmpty());
    }

    @Test public void manifestExposesOnlyUnprivilegedProbeWithBothActions() throws Exception {
        PackageManager pm = service.getPackageManager();
        if (service.getPackageName().endsWith(".enrollmentresearch")) {
            assertThrows(PackageManager.NameNotFoundException.class,
                    () -> pm.getServiceInfo(new ComponentName(service, McsEntryService.class), 0));
            assertEquals(0, pm.queryIntentServices(new Intent("com.coloros.mcssdk.action.RECEIVE_SDK_MESSAGE")
                    .setPackage(service.getPackageName()), 0).size());
            return;
        }
        ServiceInfo info = pm.getServiceInfo(new ComponentName(service, McsEntryService.class), 0);
        assertTrue(info.exported);
        assertNull(info.permission);
        assertEquals("com.coloros.mcs", service.getPackageName());
        assertEquals(BuildConfig.VERSION_CODE, pm.getPackageInfo(service.getPackageName(), 0).getLongVersionCode());
        assertTrue(pm.getApplicationInfo(service.getPackageName(), PackageManager.GET_META_DATA)
                .metaData.getBoolean("supportOpenPush"));
        for (String action : new String[]{"com.coloros.mcssdk.action.RECEIVE_SDK_MESSAGE",
                "com.mcs.action.RECEIVE_SDK_MESSAGE"}) {
            assertEquals(1, pm.queryIntentServices(new Intent(action)
                    .setPackage(service.getPackageName()), 0).size());
        }
    }
}
