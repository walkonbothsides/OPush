package com.coloros.mcs;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CnLongRouteTest {
    private String route(String ip, String port) {
        return "{\"long.push.heytapmobi.com\":[{\"ip\":\"" + ip + "\",\"port\":" + port + "}]}";
    }

    @Test public void acceptsOnlyFirstPublicLiteralAndObservedPort() throws Exception {
        var target = HttpDnsRoutes.cnLongEndpoint(route("111.206.137.167", "443"));
        assertEquals("111.206.137.167", target.getAddress().getHostAddress());
        assertEquals(443, target.getPort());
        assertEquals(8080, HttpDnsRoutes.cnLongEndpoint(route("111.206.137.167", "8080")).getPort());
        for (String ip : new String[]{"127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.1.1",
                "169.254.169.254", "0.0.0.0", "100.64.0.1", "224.0.0.1", "255.255.255.255",
                "192.0.0.1", "192.0.2.1", "192.88.99.1", "198.18.0.1", "198.51.100.1",
                "203.0.113.1", "::1", "localhost", "111.206.137.0167", "256.1.1.1"})
            assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.cnLongEndpoint(route(ip, "443")));
        for (String port : new String[]{"0", "80", "\"443\"", "443.0"})
            assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.cnLongEndpoint(route("111.206.137.167", port)));
    }

    @Test public void rejectsEmptyRoutesAndNeverFallsBackFromRejectedFirstEntry() {
        assertThrows(Exception.class, () -> HttpDnsRoutes.cnLongEndpoint("{}"));
        assertThrows(IllegalArgumentException.class,
                () -> HttpDnsRoutes.cnLongEndpoint("{\"long.push.heytapmobi.com\":[]}"));
        String two = "{\"long.push.heytapmobi.com\":[{\"ip\":\"127.0.0.1\",\"port\":443},"
                + "{\"ip\":\"111.206.137.167\",\"port\":443}]}";
        assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.cnLongEndpoint(two));
    }

    @Test public void selectsFirstAdvertisedRequestedPortWithoutAddressFallback() throws Exception {
        String routes = "{\"long.push.heytapmobi.com\":[{\"ip\":\"111.206.137.167\",\"port\":443},"
                + "{\"ip\":\"106.38.225.144\",\"port\":8080}]}";
        var target = HttpDnsRoutes.cnLongEndpointAtPort(routes, 8080);
        assertEquals(8080, target.getPort());
        assertEquals("106.38.225.144", target.getAddress().getHostAddress());
        String invalid = routes.replace("\"106.38.225.144\"", "\"127.0.0.1\"")
                .replace("}]}", "},{\"ip\":\"106.38.225.144\",\"port\":8080}]}");
        assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.cnLongEndpointAtPort(invalid, 8080));
        assertThrows(IllegalArgumentException.class,
                () -> HttpDnsRoutes.cnLongEndpointAtPort(route("111.206.137.167", "443"), 8080));
        assertThrows(IllegalArgumentException.class, () -> HttpDnsRoutes.cnLongEndpointAtPort(routes, 80));
        assertThrows(IllegalArgumentException.class,
                () -> HttpDnsRoutes.cnLongEndpointAtPort(route("111.206.137.167", "\"8080\""), 8080));
    }
}
