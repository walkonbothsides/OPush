package com.coloros.mcs;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;

public final class NotificationClickRelayActivity extends Activity {
    static final String EXTRA_UID = "com.coloros.mcs.extra.CLICK_UID";
    static final String EXTRA_SIGNER = "com.coloros.mcs.extra.CLICK_SIGNER";
    static final String EXTRA_MINI = "com.coloros.mcs.extra.CLICK_MINI";
    private static final java.util.concurrent.ExecutorService WORKER =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    static final String EXTRA_TARGET = "com.coloros.mcs.extra.CLICK_TARGET";
    static final String EXTRA_TARGET_INTENT = "com.coloros.mcs.extra.CLICK_TARGET_INTENT";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent target;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                target = getIntent().getParcelableExtra(EXTRA_TARGET_INTENT, Intent.class);
            } else {
                android.os.Parcelable value = getIntent().getParcelableExtra(EXTRA_TARGET_INTENT);
                target = value instanceof Intent ? (Intent) value : null;
            }
        } catch (RuntimeException invalid) {
            finish();
            return;
        }
        int uid = getIntent().getIntExtra(EXTRA_UID, -1);
        String app = target == null || target.getComponent() == null ? null : target.getComponent().getPackageName();
        if (!getIntent().hasExtra(EXTRA_UID)) {
            launch(target);
            return;
        }
        String signer = getIntent().getStringExtra(EXTRA_SIGNER);
        if (uid < 0 || app == null || signer == null) {
            finish();
            return;
        }
        String mini = getIntent().getStringExtra(EXTRA_MINI);
        WORKER.execute(() -> {
            try {
                if (NotificationThaw.enable(getApplicationContext(), app, mini, uid, signer)) {
                    runOnUiThread(() -> launch(target));
                    return;
                }
            } catch (Exception failure) {
                ServiceEventLog.record(this, "NOTIFICATION_THAW_FAILED");
            }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                android.widget.Toast.makeText(this, R.string.thaw_failed, android.widget.Toast.LENGTH_LONG).show();
                finish();
            });
        });
    }

    private void launch(Intent target) {
        if (isDestroyed() || isFinishing()) return;
        try {
            if (target != null) startActivity(target);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            ServiceEventLog.record(this, "NOTIFICATION_CLICK_UNAVAILABLE");
        } finally {
            finish();
            overridePendingTransition(0, 0);
        }
    }
}
