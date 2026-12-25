package com.coloros.mcs;

import static org.junit.Assert.*;
import org.json.JSONException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 32)
public class HttpDnsRoutesTest {
    private String response(String host, String port) {
        return "{\"short-push.heytapmobile.com\":[{\"ip\":\"" + host + "\",\"port\":" + port + "}]}";
    }

    @Test public void resolvesRoutingKeyAndUpgradesObservedShortPortToTls() throws Exception {
        assertEquals("https://push-short-us.heytapmobile.com/api/push/device/register/v2",
                HttpDnsRoutes.deviceEndpoint(response(HttpDnsRoutes.US_BACKEND, "80")).toString());
    }

    @Test public void rejectsArbitraryHostsUrlsAndPorts() {
        for (String host : new String[]{"127.0.0.1", "44.193.194.191", "untrusted.example",
                "push-short-us.heytapmobile.com.evil.example", "https://push-short-us.heytapmobile.com"}) {
            assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.deviceEndpoint(response(host, "80")));
        }
        for (String port : new String[]{"\"80\"", "80.0", "true", "0", "443"}) {
            assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.deviceEndpoint(response(HttpDnsRoutes.US_BACKEND, port)));
        }
    }

    @Test public void failsClosedWithoutObservedRoute() {
        assertThrows(JSONException.class, () -> HttpDnsRoutes.deviceEndpoint("{}"));
        assertThrows(JSONException.class, () -> HttpDnsRoutes.deviceEndpoint("{"));
        assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.deviceEndpoint("{\"short-push.heytapmobile.com\":[]}"));
    }

    @Test public void resolvesStrictOverseasBackendForDiscoveryRegion() throws Exception {
        var target = HttpDnsRoutes.deviceTarget(ServiceRegion.resolve("US"),
                response(HttpDnsRoutes.US_BACKEND, "80"));
        assertEquals("https://push-short-us.heytapmobile.com/api/push/device/register/v2",
                target.endpoint().toString());
        assertEquals(HttpDnsRoutes.US_KEY, target.hostHeader());
        assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.deviceTarget(
                ServiceRegion.resolve("US"), response("untrusted.example", "80")));
    }

    @Test public void resolvesObservedIntlOverseasBackendForOtherRegion() throws Exception {
        var target = HttpDnsRoutes.deviceTarget(ServiceRegion.resolve("OTHER"),
                response(HttpDnsRoutes.INTL_BACKEND, "80"));
        assertEquals("https://shortintl.push.heytapmobile.com/api/push/device/register/v2",
                target.endpoint().toString());
        assertEquals(HttpDnsRoutes.US_KEY, target.hostHeader());
        for (String host : new String[]{"shortintl.push.heytapmobile.com.evil.example",
                "https://shortintl.push.heytapmobile.com", "shortintl.push.heytapmobi.com"}) {
            assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.deviceTarget(
                    ServiceRegion.resolve("OTHER"), response(host, "80")));
        }
        for (String port : new String[]{"\"80\"", "80.0", "true", "0", "443"}) {
            assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.deviceTarget(
                    ServiceRegion.resolve("OTHER"), response(HttpDnsRoutes.INTL_BACKEND, port)));
        }
    }

    @Test public void overseasLongRouteUsesRegionKeyAndPublicLiteralValidation() throws Exception {
        String routes = "{\"long-push.heytapmobile.com\":[{\"ip\":\"44.193.194.191\","
                + "\"port\":443}]}";
        var target = HttpDnsRoutes.longEndpointAtPort(routes, ServiceRegion.resolve("US"), 443);
        assertEquals("44.193.194.191", target.getAddress().getHostAddress());
        assertEquals(443, target.getPort());
        assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.longEndpointAtPort(
                routes.replace("44.193.194.191", "127.0.0.1"),
                ServiceRegion.resolve("US"), 443));
    }

    private String cnResponse(String host, String port) {
        return response(host, port).replace(HttpDnsRoutes.US_KEY, HttpDnsRoutes.CN_KEY);
    }

    @Test public void usesCanonicalCnTlsHostForAnyPublicPort80Route() throws Exception {
        for (String address : new String[]{"106.38.225.144", "44.193.194.191", "117.133.184.209"})
            assertEquals("https://short.push.heytapmobi.com/api/push/device/register/v2",
                    HttpDnsRoutes.cnDeviceEndpoint(cnResponse(address, "80")).toString());
    }

    @Test public void acceptsOneValidCnRouteEvenWhenOtherEntriesAreMalformed() throws Exception {
        String routes = "{\"" + HttpDnsRoutes.CN_KEY + "\":[{\"ip\":\"127.0.0.1\",\"port\":80},"
                + "{\"ip\":\"::1\",\"port\":80},{\"ip\":\"44.193.194.191\",\"port\":80}]}";
        assertEquals("https://short.push.heytapmobi.com/api/push/device/register/v2",
                HttpDnsRoutes.cnDeviceEndpoint(routes).toString());
    }

    @Test public void rejectsCnWrongKeyMalformedPortsAndOversizedLists() {
        assertThrows(JSONException.class, () -> HttpDnsRoutes.cnDeviceEndpoint(
                response("106.38.225.144", "80")));
        for (String address : new String[]{"127.0.0.1", "10.0.0.1", "::1", "host.example"})
            assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.cnDeviceEndpoint(
                    cnResponse(address, "80")));
        for (String port : new String[]{"\"80\"", "80.0", "true", "443"})
            assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.cnDeviceEndpoint(
                    cnResponse("106.38.225.144", port)));
        String entry = "{\"ip\":\"106.38.225.144\",\"port\":80}";
        String oversized = "{\"" + HttpDnsRoutes.CN_KEY + "\":[" + entry + ("," + entry).repeat(64) + "]}";
        assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.cnDeviceEndpoint(
                oversized));
    }
}
