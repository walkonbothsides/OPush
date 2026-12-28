package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.ComponentName;
import android.os.Bundle;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class RegistrationCallbackFrameTest {
    public static String syntheticEncrypt(String value, boolean aes) { return (aes ? "aes:" : "legacy:") + value; }
    public static String failedEncrypt(String value, boolean aes) { return ""; }

    private Bundle request() {
        Bundle value = new Bundle();
        value.putInt("type", 12289); value.putInt("userIdentifier", 0);
        value.putString("appPackage", SdkRegistrationResearch.CLIENT);
        value.putString("appKey", "synthetic-key"); value.putString("appSecret", "synthetic-secret");
        value.putString("sdkVersion", "3.7.1"); value.putString("extra", "{}");
        value.putString("unrelated", "private-field-sentinel");
        return value;
    }

    @Test public void pinsRecipientAndEncryptsEveryProtocolField() throws Exception {
        Bundle request = request();
        for (boolean aes : new boolean[]{false, true}) {
            var intent = RegistrationCallbackFrame.encode(request, "synthetic-real-response-id",
                    RegistrationCallbackFrameTest::syntheticEncrypt, aes);
            String prefix = aes ? "aes:" : "legacy:";
            assertEquals(RegistrationCallbackFrame.ACTION, intent.getAction());
            assertEquals(new ComponentName(SdkRegistrationResearch.CLIENT, RegistrationCallbackFrame.SERVICE), intent.getComponent());
            assertEquals(7, intent.getExtras().size());
            assertEquals(prefix + "4105", intent.getStringExtra("type"));
            assertEquals(prefix + "12289", intent.getStringExtra("command"));
            assertEquals(prefix + "0", intent.getStringExtra("code"));
            assertEquals(prefix + "synthetic-real-response-id", intent.getStringExtra("content"));
            assertEquals(prefix + "synthetic-key", intent.getStringExtra("appKey"));
            assertEquals(prefix + "synthetic-secret", intent.getStringExtra("appSecret"));
            assertEquals(prefix + SdkRegistrationResearch.CLIENT, intent.getStringExtra("appPackage"));
            assertFalse(intent.hasExtra("unrelated"));
        }
        assertEquals("synthetic-secret", request.getString("appSecret"));
    }

    @Test public void rejectsBadIdsTargetsAndFailedEncryption() throws Exception {
        RegistrationCallbackFrame.Encryptor encrypt = RegistrationCallbackFrameTest::syntheticEncrypt;
        for (String id : new String[]{null, "", "null", " synthetic", "synthetic\n", "x".repeat(8193)})
            assertThrows(IllegalArgumentException.class, () -> RegistrationCallbackFrame.encode(request(), id, encrypt, true));
        Bundle generic = request(); generic.putString("appPackage", "com.example.demo");
        assertEquals("com.example.demo", RegistrationCallbackFrame.encode(generic, "synthetic", encrypt, true)
                .getComponent().getPackageName());
        assertThrows(IllegalStateException.class, () -> RegistrationCallbackFrame.encode(request(), "synthetic",
                RegistrationCallbackFrameTest::failedEncrypt, true));
    }
}
