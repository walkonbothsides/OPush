package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Parcel;
import java.lang.reflect.InvocationTargetException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class RegistrationRequestBridgeTest {
    @Test public void signaturePermissionAndRuntimeCallerCheckProtectPendingPayload() throws Exception {
        var service = Robolectric.buildService(RegistrationRequestBridge.class).create().get();
        var pm = service.getPackageManager();
        String permission = pm.getServiceInfo(new ComponentName(service, RegistrationRequestBridge.class), 0).permission;
        assertEquals("com.coloros.mcs.permission.REGISTRATION_RESEARCH", permission);
        assertEquals(android.content.pm.PermissionInfo.PROTECTION_SIGNATURE,
                pm.getPermissionInfo(permission, 0).protectionLevel & android.content.pm.PermissionInfo.PROTECTION_MASK_BASE);
        Bundle staged = new Bundle(); staged.putString("secret", "synthetic-private");
        SdkRegistrationResearch.stage(staged);
        var binder = service.onBind(new Intent());
        var method = binder.getClass().getDeclaredMethod("onTransact", int.class, Parcel.class, Parcel.class, int.class);
        method.setAccessible(true);
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            org.robolectric.shadows.ShadowBinder.setCallingUid(23456);
            data.writeInterfaceToken(RegistrationRequestBridge.DESCRIPTOR); data.setDataPosition(0);
            InvocationTargetException error = assertThrows(InvocationTargetException.class,
                    () -> method.invoke(binder, 1, data, reply, 0));
            assertTrue(error.getCause() instanceof SecurityException);
            assertEquals("synthetic-private", SdkRegistrationResearch.take().getString("secret"));
        } finally {
            org.robolectric.shadows.ShadowBinder.setCallingUid(android.os.Process.myUid());
            data.recycle(); reply.recycle();
        }
    }

    @Test public void ownUidCanConsumeRequestInsideSingleRuntimeApk() throws Exception {
        var service = Robolectric.buildService(RegistrationRequestBridge.class).create().get();
        org.robolectric.shadows.ShadowBinder.setCallingUid(android.os.Process.myUid());
        Bundle staged = new Bundle(); staged.putString("secret", "synthetic-private");
        SdkRegistrationResearch.stage(staged);
        var binder = service.onBind(new Intent());
        var method = binder.getClass().getDeclaredMethod("onTransact", int.class, Parcel.class, Parcel.class, int.class);
        method.setAccessible(true);
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(RegistrationRequestBridge.DESCRIPTOR); data.setDataPosition(0);
            assertEquals(true, method.invoke(binder, 1, data, reply, 0));
            reply.setDataPosition(0); reply.readException();
            assertEquals("synthetic-private", reply.readBundle().getString("secret"));
            assertNull(SdkRegistrationResearch.take());
        } finally { data.recycle(); reply.recycle(); }
    }
}
