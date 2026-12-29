package org.example.mcsrealsdkprobe;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

/**
 * Exercise a real, developer-supplied Heytap SDK without changing its code.
 * NEVER prints appSecret, registration IDs, or full callback payloads.
 * Does not receive cloud pushes; the service module has no cloud engine.
 */
public final class RealSdkProbeActivity extends Activity {
    private static final String SDK = "com.heytap.msp.push.HeytapPushManager";
    private static final String CALLBACK = "com.heytap.msp.push.callback.ICallBackResultService";
    private TextView output;
    private EditText appKey;
    private EditText appSecret;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SdkAdapter adapter;
    private Object callbackRef;
    private String logText = "";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ScrollView scroll = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(24, 26, 24, 26);
        scroll.addView(layout);
        TextView intro = new TextView(this);
        intro.setText("REAL Heytap SDK probe\n"
                + "This APK contains your supplied official SDK, but the MCS service is a stub. "
                + "It cannot obtain a real RegistrationID.\n"
                + "Run each SDK build separately and compare behaviour.\n");
        layout.addView(intro);
        output = new TextView(this);
        layout.addView(output);
        appKey = new EditText(this);
        appKey.setSingleLine(true);
        appKey.setSaveEnabled(false);
        appKey.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        appKey.setHint("Test App Key (optional until register)");
        layout.addView(appKey);
        appSecret = new EditText(this);
        appSecret.setSingleLine(true);
        appSecret.setSaveEnabled(false);
        appSecret.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        appSecret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        appSecret.setHint("Test App Secret (never logged)");
        layout.addView(appSecret);
        button(layout, "1. Inspect actual SDK & service selection", this::inspect);
        button(layout, "2. Call SDK isSupportPush", this::support);
        button(layout, "3. Call SDK register with test app credentials", this::register);
        button(layout, "Clear report", () -> { logText = ""; display(); });
        setContentView(scroll);
        inspect();
    }

    private void button(LinearLayout layout, String caption, Runnable r) {
        Button b = new Button(this);
        b.setText(caption);
        b.setOnClickListener(v -> r.run());
        layout.addView(b);
    }

    private void line(String s) {
        logText += s + "\n";
        display();
    }

    private void display() { output.setText(logText); }

    private String cause(Throwable t) {
        if (t instanceof InvocationTargetException && t.getCause() != null) t = t.getCause();
        // SDK exceptions can embed credentials or response payloads.
        return t.getClass().getSimpleName();
    }

    private void loadAndInit() throws Exception {
        if (adapter == null) adapter = new SdkAdapter(Class.forName(SDK), Context.class, this);
    }

    private Object optionalMethod(String method) {
        try {
            Object value = adapter.query(method);
            if ("getMcsPackageName".equals(method)) {
                return "com.coloros.mcs".equals(value) || "com.heytap.mcs".equals(value)
                        ? value : "none / unexpected package (hidden)";
            }
            return "com.coloros.mcssdk.action.RECEIVE_SDK_MESSAGE".equals(value)
                    || "com.mcs.action.RECEIVE_SDK_MESSAGE".equals(value)
                    ? value : "none / unexpected action (hidden)";
        } catch (Exception e) {
            return "unavailable / error: " + cause(e);
        }
    }

    private void inspect() {
        try {
            loadAndInit();
            line("SDK version: " + adapter.version() + " / " + adapter.family());
            line("Selected MCS package: " + optionalMethod("getMcsPackageName"));
            line("Selected MCS action: " + optionalMethod("getReceiveSdkAction"));
            line("Remember: SDK class loaded != cloud push available.");
        } catch (Exception | LinkageError e) {
            line("SDK inspect FAILED: " + cause(e));
        }
    }

    private void support() {
        try {
            loadAndInit();
            Object supported = adapter.query("isSupportPush");
            line("REAL SDK isSupportPush: " + Boolean.TRUE.equals(supported));
        } catch (Exception | LinkageError e) {
            line("REAL SDK support FAILED: " + cause(e));
        }
    }

    private void register() {
        String key = appKey.getText().toString();
        String secret = appSecret.getText().toString();
        if (key.isEmpty() || secret.isEmpty()) {
            line("Register skipped: use credentials for your own registered test application.");
            return;
        }
        try {
            loadAndInit();
            Class<?> callback = Class.forName(CALLBACK);
            callbackRef = Proxy.newProxyInstance(callback.getClassLoader(), new Class<?>[]{callback},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if (name.equals("toString")) return "HeytapProbeCallback";
                        if (name.equals("hashCode")) return System.identityHashCode(proxy);
                        if (name.equals("equals")) return args != null && args.length == 1 && proxy == args[0];
                        int status = (args != null && args.length > 0 && args[0] instanceof Integer)
                                ? (Integer) args[0] : -999;
                        main.post(() -> line("SDK callback: " + name + ", code=" + status
                                + " (response body/RegID deliberately hidden)"));
                        return null;
                    });
            line("API path: " + adapter.register(callbackRef, callback, key, secret));
            line("Called real SDK register(): only local IPC expected, no cloud engine. "
                    + "Check MCS Compatibility Probe for type 12289.");
        } catch (Exception | LinkageError e) {
            line("REAL SDK register FAILED: " + cause(e));
        } finally {
            appKey.setText("");
            appSecret.setText("");
        }
    }
}
