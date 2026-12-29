package org.example.mcsrealsdkprobe;

import android.app.Activity;
import android.content.ComponentName;
import android.os.Bundle;
import android.widget.TextView;

/** Debug-only alternative to the host am instrumentation client. */
public final class SmokeLauncherActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Bundle arguments = new Bundle();
        arguments.putBoolean("binderOnly", "binder".equals(getIntent().getStringExtra("sdkTransport")));
        boolean started = startInstrumentation(new ComponentName(
                "org.example.mcsrealsdkprobe.test",
                "org.example.mcsrealsdkprobe.SdkSmokeInstrumentation"), null, arguments);
        TextView text = new TextView(this);
        text.setText(started ? "Starting local SDK transport experiment"
                : "Test instrumentation APK missing or unavailable");
        setContentView(text);
    }
}
