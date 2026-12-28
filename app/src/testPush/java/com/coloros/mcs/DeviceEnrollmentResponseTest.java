package com.coloros.mcs;

import static org.junit.Assert.*;
import org.json.JSONException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class DeviceEnrollmentResponseTest {
    private static final String VALID = "{\"code\":0,\"data\":{\"deviceId\":\"synthetic-device\"}}";

    @Test public void requiresSuccessfulHttpAndExplicitStatus() throws Exception {
        assertTrue(DeviceEnrollmentResponse.parse(200, VALID).accepted);
        assertFalse(DeviceEnrollmentResponse.parse(403, VALID).accepted);
        assertFalse(DeviceEnrollmentResponse.parse(200, VALID.replace("\"code\":0,", "")).accepted);
        assertFalse(DeviceEnrollmentResponse.parse(200, VALID.replace("\"code\":0", "\"code\":1")).accepted);
    }

    @Test public void rejectsNonIntegerOrCoercedStatus() throws Exception {
        for (String value : new String[]{"0.5", "0.0", "\"0\"", "null", "true"}) {
            assertFalse(DeviceEnrollmentResponse.parse(200, VALID.replace("\"code\":0", "\"code\":" + value)).accepted);
        }
    }

    @Test public void requiresNonemptyStringDeviceId() throws Exception {
        for (String value : new String[]{"null", "\"\"", "\"null\"", "123", "{}"}) {
            assertFalse(DeviceEnrollmentResponse.parse(200, "{\"code\":0,\"data\":{\"deviceId\":" + value + "}}").accepted);
        }
        assertFalse(DeviceEnrollmentResponse.parse(200, "{\"code\":0,\"data\":null}").accepted);
    }

    @Test public void malformedResponseFailsParsing() {
        assertThrows(JSONException.class, () -> DeviceEnrollmentResponse.parse(200, "{"));
    }

    @Test public void emitsOnlyFixedErrorCategories() throws Exception {
        DeviceEnrollmentResponse result = DeviceEnrollmentResponse.parse(200,
                "{\"code\":50,\"msg\":\"SIGNATURE failed for synthetic-token\"}");
        assertEquals("SIGNATURE", result.errorHints);
        assertFalse(result.accepted);
        assertEquals("SIGNATURE,PARAMETERS,VERSION", DeviceEnrollmentResponse.parse(200,
                "{\"code\":50,\"message\":\"参数异常、签名错误、版本不支持\"}").errorHints);
    }

    @Test public void unknownErrorTextIsNeverEchoedOrAccepted() throws Exception {
        assertEquals("UNCLASSIFIED", DeviceEnrollmentResponse.parse(200,
                "{\"code\":50,\"msg\":\"synthetic-token\"}").errorHints);
        assertEquals("UNCLASSIFIED", DeviceEnrollmentResponse.parse(200,
                "{\"code\":50,\"msg\":{\"sign\":\"synthetic-token\"}}").errorHints);
    }
}
