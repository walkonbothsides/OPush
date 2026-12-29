package org.example.mcsclientprobe;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.Build;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** Test harness only; it does not include the Heytap SDK or perform cloud registration. */
public final class ClientProbeActivity extends Activity {
    private static final String PKG = "com.coloros.mcs";
    private static final String OLD_ACTION = "com.coloros.mcssdk.action.RECEIVE_SDK_MESSAGE";
    private static final String NEW_ACTION = "com.mcs.action.RECEIVE_SDK_MESSAGE";
    private TextView output;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 36, 28, 28);
        output = new TextView(this);
        root.addView(output);
        addButton(root, "Check SDK-like package discovery", this::discover);
        addButton(root, "Send old-action startService request", this::startOldAction);
        addButton(root, "Bind and call MCS transaction 1", this::bindOldAction);
        setContentView(root);
        discover();
    }

    private void addButton(LinearLayout root, String title, Runnable action) {
        Button b = new Button(this);
        b.setText(title);
        b.setOnClickListener(v -> action.run());
        root.addView(b);
    }

    private Intent oldIntent() {
        return new Intent(OLD_ACTION).setPackage(PKG)
                .putExtra("type", 12306)
                .putExtra("appPackage", getPackageName());
    }

    private void discover() {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(PKG, PackageManager.GET_META_DATA);
            android.content.pm.PackageInfo packageInfo = pm.getPackageInfo(PKG, 0);
            long version = Build.VERSION.SDK_INT >= 28 ? packageInfo.getLongVersionCode()
                    : packageInfo.versionCode;
            boolean system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean meta = info.metaData != null && info.metaData.getBoolean("supportOpenPush");
            List<android.content.pm.ResolveInfo> oldServices =
                    pm.queryIntentServices(new Intent(OLD_ACTION).setPackage(PKG), 0);
            List<android.content.pm.ResolveInfo> newServices =
                    pm.queryIntentServices(new Intent(NEW_ACTION).setPackage(PKG), 0);
            output.setText("Found: " + PKG + "\nversionCode: " + version
                    + "\nsupportOpenPush: " + meta + "\nsystem: " + system
                    + "\nold-action services: " + oldServices.size()
                    + "\nnew-action services: " + newServices.size()
                    + "\n\nSource-level legacy gate: "
                    + DiscoveryAssessment.assess(true, version, meta, false, system, info.uid)
                    + "\nReal SDK route selection: UNVERIFIED"
                    + "\nCloud/registration: NOT IMPLEMENTED");
        } catch (Exception e) {
            output.setText("Discovery failed: " + e.getClass().getSimpleName()
                    + ": " + e.getMessage());
        }
    }

    private void startOldAction() {
        try {
            ComponentName component = startService(oldIntent());
            output.setText("startService returned: " + component
                    + "\nRead MCS Compatibility Probe's IPC diagnostics to confirm receipt.");
        } catch (RuntimeException e) {
            output.setText("startService FAILED: " + e);
        }
    }

    private void bindOldAction() {
        try {
            boolean bound = bindService(oldIntent(), new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                    Parcel data = Parcel.obtain();
                    Parcel reply = Parcel.obtain();
                    try {
                        data.writeInterfaceToken("com.mcs.aidl.IMcsSdkService");
                        Bundle request = new Bundle();
                        request.putInt("type", 12306);
                        data.writeInt(1);
                        request.writeToParcel(data, 0);
                        boolean handled = binder.transact(1, data, reply, 0);
                        reply.readException();
                        output.setText("Binder IPC reached service: " + handled
                                + " (unexpected success: no engine exists)");
                    } catch (UnsupportedOperationException e) {
                        output.setText("Binder rejection received: "
                                + ("MCS_ENGINE_MISSING:1001 MCS cloud registration is not implemented in this PoC"
                                .equals(e.getMessage()) ? "expected missing-engine error 1001"
                                : "unexpected error (details hidden)"));
                    } catch (RemoteException | RuntimeException e) {
                        output.setText("Binder IPC failed: " + e);
                    } finally {
                        reply.recycle();
                        data.recycle();
                        unbindService(this);
                    }
                }
                @Override public void onServiceDisconnected(ComponentName name) {
                    output.setText("Binder disconnected: " + name);
                }
            }, BIND_AUTO_CREATE);
            if (!bound) output.setText("bindService returned false; service not resolved");
        } catch (RuntimeException e) {
            output.setText("bindService FAILED: " + e);
        }
    }
}
