package com.coloros.mcs;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.json.JSONObject;

/** Bounded SDK wire input. A started-service package claim is never a caller UID. */
final class SdkRequest {
    final Bundle fields;
    final String app, mini;
    final int command;

    SdkRequest(Bundle input) throws Exception {
        if (input == null) throw new IllegalArgumentException("REQUEST");
        command = CommandPolicy.parse(input.get("type"));
        app = text(input, "appPackage", 255, false);
        ClientRegistrationStore.key(app);
        Object user = input.get("userIdentifier");
        if (user != null && (!(user instanceof Integer) || (Integer) user != android.os.Process.myUid() / 100000))
            throw new IllegalArgumentException("PROFILE");
        String extra = text(input, "extra", 65536, true);
        JSONObject json = new JSONObject(extra.isEmpty() ? "{}" : extra);
        Object name = json.opt("miniProgramPkg");
        if (name != null && !(name instanceof String)) throw new IllegalArgumentException("MINI");
        mini = json.optString("miniProgramPkg", "");
        if (!mini.isEmpty()) ClientRegistrationStore.key(mini);
        fields = new Bundle();
        fields.putInt("type", command);
        fields.putInt("userIdentifier", android.os.Process.myUid() / 100000);
        fields.putString("appPackage", app);
        fields.putString("extra", json.toString());
        for (String key : new String[]{"appKey", "appSecret", "sdkVersion", "registerID", "params"})
            fields.putString(key, text(input, key, key.equals("params") ? 65536 : 8192, true));
    }

    static String text(Bundle b, String key, int limit, boolean optional) {
        Object value = b.get(key);
        if (value == null && optional) return "";
        if (!(value instanceof String s) || s.length() > limit || (!optional && s.isEmpty())
                || !StandardCharsets.UTF_8.newEncoder().canEncode(s)) throw new IllegalArgumentException("FIELD");
        return s;
    }

    void verifyCaller(Context context, int caller) throws Exception {
        var info = context.getPackageManager().getApplicationInfo(app, 0);
        if (info.uid / 100000 != android.os.Process.myUid() / 100000 || (caller >= 0 && caller != info.uid))
            throw new SecurityException("CALLER");
    }

    String credentialFingerprint() throws Exception {
        if (fields.getString("appKey").isEmpty() || fields.getString("appSecret").isEmpty())
            throw new SecurityException("CREDENTIALS");
        return hash(fields.getString("appKey") + "\u0000" + fields.getString("appSecret"));
    }

    String signer(Context context) throws Exception {
        return signer(context, app);
    }

    static String signer(Context context, String app) throws Exception {
        var info = context.getPackageManager().getPackageInfo(app, PackageManager.GET_SIGNATURES);
        if (info.signatures == null || info.signatures.length == 0) throw new SecurityException("SIGNER");
        java.util.ArrayList<String> values = new java.util.ArrayList<>();
        for (var signature : info.signatures) values.add(hash(signature.toCharsString()));
        java.util.Collections.sort(values);
        return String.join(",", values);
    }

    static String hash(String value) throws Exception {
        return McsSessionMaterial.hex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)), false);
    }
}
