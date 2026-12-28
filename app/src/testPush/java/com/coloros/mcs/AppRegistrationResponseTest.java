package com.coloros.mcs;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class AppRegistrationResponseTest {
    @Test public void requiresExplicitAppSuccessAndSeparatesDeviceId() throws Exception {
        assertTrue(AppRegistrationResponse.parse(200, "{\"code\":0,\"data\":{\"registrationId\":\"synthetic-reg\"}}").accepted);
        for (String data : new String[]{"{\"deviceId\":\"synthetic-device\"}", "{}", "null",
                "{\"registrationId\":123}", "{\"registrationId\":null}"}) {
            assertFalse(AppRegistrationResponse.parse(200, "{\"code\":0,\"data\":" + data + "}").accepted);
        }
    }

    @Test public void rejectsHttpErrorsMissingCoercedOrFailedStatus() throws Exception {
        for (String code : new String[]{"\"0\"", "0.0", "null", "true", "1"})
            assertFalse(AppRegistrationResponse.parse(200, "{\"code\":" + code + ",\"data\":{\"registrationId\":\"synthetic\"}}").accepted);
        String noCode = "{\"data\":{\"registrationId\":\"synthetic\"}}";
        assertFalse(AppRegistrationResponse.parse(200, noCode).accepted);
        assertFalse(AppRegistrationResponse.parse(403, "{\"code\":0,\"data\":{\"registrationId\":\"synthetic\"}}").accepted);
    }

    @Test public void rejectsEmptyWhitespaceControlAndOversizedIdentifiers() throws Exception {
        for (String id : new String[]{"", "null", " ", " synthetic", "synthetic\n", "x".repeat(8193)}) {
            org.json.JSONObject response = new org.json.JSONObject().put("code", 0)
                    .put("data", new org.json.JSONObject().put("registrationId", id));
            assertFalse(AppRegistrationResponse.parse(200, response.toString()).accepted);
        }
    }
}
