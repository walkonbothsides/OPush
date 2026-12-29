package com.coloros.mcs;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.Process;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import rikka.shizuku.Shizuku;

final class NotificationThaw {
    static boolean enabled(Context context) {
        return context.getSharedPreferences("notification_click", 0).getBoolean("thaw", false);
    }

    static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences("notification_click", 0).edit().putBoolean("thaw", enabled).apply();
    }

    static boolean disabled(Context context, String app) {
        try {
            int state = context.getPackageManager().getApplicationEnabledSetting(app);
            return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                    || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED;
        } catch (IllegalArgumentException | SecurityException missing) {
            return false;
        }
    }

    static boolean authorized() {
        try {
            return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static boolean matches(Context context, String app, int uid, String signer) throws Exception {
        return context.getPackageManager().getPackageUid(app, 0) == uid
                && SdkRequest.signer(context, app).equals(signer);
    }

    static boolean enable(Context context, String app, String mini, int uid, String signer) throws Exception {
        if (!matches(context, app, uid, signer)
                || !ClientRegistrationStore.verifyInstalled(context, app, mini)) return false;
        if (!disabled(context, app)) return true;
        if (!enabled(context)) return false;
        int user = Process.myUid() / 100000;
        if (uid / 100000 != user) return false;
        if (!authorized()) return EnableAppService.run(app, user, true) && matches(context, app, uid, signer);
        var service = new CompletableFuture<IEnableApp>();
        var connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                service.complete(IEnableApp.Stub.asInterface(binder));
            }

            @Override public void onServiceDisconnected(ComponentName name) {
                service.cancel(false);
            }
        };
        var args = new Shizuku.UserServiceArgs(new ComponentName(context, EnableAppService.class))
                .daemon(false).processNameSuffix("enable").version(BuildConfig.VERSION_CODE);
        Shizuku.bindUserService(args, connection);
        try {
            var remote = service.get(5, TimeUnit.SECONDS);
            return enabled(context) && remote.enable(app, user) && matches(context, app, uid, signer);
        } finally {
            Shizuku.unbindUserService(args, connection, true);
        }
    }
}
