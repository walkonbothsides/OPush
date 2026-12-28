package com.coloros.mcs;

import static org.junit.Assert.*;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class DiscoveryProfileTest {
    private static final String URL = "https://httpdns-push-cn.heytapmobi.com/getdns/v1"
            + "?region_code=CN&region_mark=CN&mcs_version=53604&netType=1&brand=synthetic"
            + "&deviceId=synthetic-private-device&vaid=synthetic-private-vaid";

    @Test public void acceptsAuditedCnHostWithoutExportingIdentityQueryValues() {
        Map<String, String> profile = RuntimeInputsProbeActivity.discoveryProfile(URL);
        assertEquals("httpdns-push-cn.heytapmobi.com", profile.get("httpdns_host"));
        assertEquals("CN", profile.get("httpdns_region_code"));
        assertEquals("false", profile.get("httpdns_vaid_empty"));
        assertFalse(profile.toString().contains("synthetic-private"));
    }

    @Test public void rejectsUntrustedUrlsAndMalformedPublicFields() {
        for (String invalid : new String[]{URL.replace("https:", "http:"),
                URL.replace("heytapmobi.com", "heytapmobi.com.evil.example"),
                URL.replace("https://", "https://user@"),
                URL.replace("/getdns/", ":8443/getdns/"), URL + "#fragment",
                URL.replace("/v1", "/v2"), URL.replace("region_code=CN&", ""),
                URL.replace("brand=synthetic", "brand=%0Asynthetic")}) {
            assertThrows(IllegalStateException.class,
                    () -> RuntimeInputsProbeActivity.discoveryProfile(invalid));
        }
    }
}
