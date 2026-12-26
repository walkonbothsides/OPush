package com.coloros.mcs;

import java.net.MalformedURLException;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Minimal observed device-enrollment routes; discovery data is untrusted. */
final class HttpDnsRoutes {
    static final String US_KEY = "short-push.heytapmobile.com";
    static final String US_BACKEND = "push-short-us.heytapmobile.com";
    static final String CN_KEY = "short.push.heytapmobi.com";
    static final String CN_LONG_KEY = "long.push.heytapmobi.com";

    record RouteTarget(URL endpoint, String hostHeader, String fallbackIp) {
        RouteTarget(URL endpoint, String hostHeader) {
            this(endpoint, hostHeader, null);
        }
    }

    static java.net.InetSocketAddress cnLongEndpoint(String response) throws JSONException {
        JSONArray routes = new JSONObject(response).getJSONArray(CN_LONG_KEY);
        if (routes.length() == 0 || routes.length() > 64) throw new IllegalArgumentException("LONG_ROUTE_COUNT");
        return cnLongEndpoint(routes.getJSONObject(0));
    }

    static java.net.InetSocketAddress cnLongEndpointAtPort(String response, int port) throws JSONException {
        if (port != 443 && port != 8080) throw new IllegalArgumentException("LONG_ROUTE_PORT");
        JSONArray routes = new JSONObject(response).getJSONArray(CN_LONG_KEY);
        if (routes.length() == 0 || routes.length() > 64) throw new IllegalArgumentException("LONG_ROUTE_COUNT");
        for (int i = 0; i < routes.length(); i++) {
            JSONObject route = routes.getJSONObject(i);
            if (route.opt("port") instanceof Integer && route.getInt("port") == port)
                return cnLongEndpoint(route);
        }
        throw new IllegalArgumentException("LONG_ROUTE_PORT");
    }

    private static java.net.InetSocketAddress cnLongEndpoint(JSONObject first) throws JSONException {
        if (!(first.opt("ip") instanceof String)) throw new IllegalArgumentException("LONG_ROUTE_ADDRESS");
        if (!(first.opt("port") instanceof Integer)
                || first.getInt("port") != 443 && first.getInt("port") != 8080)
            throw new IllegalArgumentException("LONG_ROUTE_PORT");
        String[] parts = first.getString("ip").split("\\.", -1);
        if (parts.length != 4) throw new IllegalArgumentException("LONG_ROUTE_ADDRESS");
        int[] octets = new int[4];
        byte[] address = new byte[4];
        for (int i = 0; i < 4; i++) {
            if (!parts[i].matches("0|[1-9][0-9]{0,2}")) throw new IllegalArgumentException("LONG_ROUTE_ADDRESS");
            octets[i] = Integer.parseInt(parts[i]);
            if (octets[i] > 255) throw new IllegalArgumentException("LONG_ROUTE_ADDRESS");
            address[i] = (byte) octets[i];
        }
        int a = octets[0], b = octets[1], c = octets[2];
        if (a == 0 || a == 10 || a == 127 || a >= 224 || a == 169 && b == 254
                || a == 172 && b >= 16 && b <= 31 || a == 192 && b == 168
                || a == 100 && b >= 64 && b <= 127
                || a == 192 && b == 0 && (c == 0 || c == 2)
                || a == 192 && b == 88 && c == 99 || a == 198 && (b == 18 || b == 19)
                || a == 198 && b == 51 && c == 100 || a == 203 && b == 0 && c == 113)
            throw new IllegalArgumentException("LONG_ROUTE_ADDRESS");
        try {
            // Literal-only: never resolve a hostname from discovery or try alternative endpoints.
            return new java.net.InetSocketAddress(java.net.InetAddress.getByAddress(address), first.getInt("port"));
        } catch (java.net.UnknownHostException impossible) { throw new IllegalArgumentException(); }
    }

    static String cnDeviceFallbackIp(String response) throws JSONException {
        JSONArray routes = new JSONObject(response).getJSONArray(CN_KEY);
        if (routes.length() == 0 || routes.length() > 64)
            throw new IllegalArgumentException("SHORT_ROUTE_COUNT");
        for (int i = 0; i < routes.length(); i++) {
            JSONObject route = routes.optJSONObject(i);
            if (route == null || !(route.opt("ip") instanceof String address)
                    || !(route.opt("port") instanceof Integer)
                    || route.getInt("port") != 80 || !isPublicIpv4Literal(address))
                continue;
            return address;
        }
        throw new IllegalArgumentException("SHORT_ROUTE_UNAVAILABLE");
    }

    static URL cnDeviceEndpoint(String response) throws JSONException, MalformedURLException {
        cnDeviceFallbackIp(response);
        // The fixed hostname is the transport target; DNS answers remain free to change.
        // System TLS still validates the official certificate and hostname.
        return cnTarget().endpoint();
    }

    private static boolean isPublicIpv4Literal(String address) {
        String[] parts = address.split("\\.", -1);
        if (parts.length != 4) return false;
        int[] octets = new int[4];
        for (int i = 0; i < 4; i++) {
            if (!parts[i].matches("0|[1-9][0-9]{0,2}")) return false;
            octets[i] = Integer.parseInt(parts[i]);
            if (octets[i] > 255) return false;
        }
        int a = octets[0], b = octets[1], c = octets[2];
        return !(a == 0 || a == 10 || a == 127 || a >= 224 || a == 169 && b == 254
                || a == 172 && b >= 16 && b <= 31 || a == 192 && b == 168
                || a == 100 && b >= 64 && b <= 127
                || a == 192 && b == 0 && (c == 0 || c == 2)
                || a == 192 && b == 88 && c == 99 || a == 198 && (b == 18 || b == 19)
                || a == 198 && b == 51 && c == 100 || a == 203 && b == 0 && c == 113);
    }

    static RouteTarget deviceTarget(ServiceRegion region, String response)
            throws JSONException, MalformedURLException {
        if (region.family == ServiceRegion.Family.CN) {
            String fallbackIp = cnDeviceFallbackIp(response);
            return new RouteTarget(cnTarget().endpoint(), CN_KEY, fallbackIp);
        }
        JSONArray routes = new JSONObject(response).getJSONArray(region.shortHost);
        if (routes.length() == 0 || routes.length() > 64)
            throw new IllegalArgumentException("SHORT_ROUTE_COUNT");
        for (int i = 0; i < routes.length(); i++) {
            JSONObject route = routes.optJSONObject(i);
            if (route == null || !(route.opt("port") instanceof Integer)
                    || route.getInt("port") != 80) continue;
            Object value = route.opt("ip");
            if (!(value instanceof String backend)
                    || !backend.matches("push-short-[a-z0-9-]{1,63}\\.heytapmobile\\.com"))
                continue;
            return new RouteTarget(new URL("https://" + backend
                    + "/api/push/device/register/v2"), region.shortHost);
        }
        throw new IllegalArgumentException("SHORT_ROUTE_UNAVAILABLE");
    }

    static RouteTarget cnTarget() throws MalformedURLException {
        return new RouteTarget(new URL("https://" + CN_KEY + "/api/push/device/register/v2"), CN_KEY);
    }

    static URL deviceEndpoint(String response) throws JSONException, MalformedURLException {
        JSONArray routes = new JSONObject(response).getJSONArray(US_KEY);
        if (routes.length() > 64) throw new IllegalArgumentException();
        for (int i = 0; i < routes.length(); i++) {
            JSONObject route = routes.optJSONObject(i);
            if (route == null) continue;
            // shortcut: only the verified US route, add regions after their own contract test.
            if (US_BACKEND.equals(route.opt("ip")) && route.opt("port") instanceof Integer
                    && route.getInt("port") == 80) {
                // Original f.j treats short-route port 80 as https://host, not plaintext HTTP.
                return new URL("https://" + US_BACKEND + "/api/push/device/register/v2");
            }
        }
        throw new IllegalArgumentException();
    }

    static java.net.InetSocketAddress longEndpointAtPort(
            String response, ServiceRegion region, int port) throws JSONException {
        if (port != 443 && port != 8080) throw new IllegalArgumentException("LONG_ROUTE_PORT");
        JSONArray routes = new JSONObject(response).getJSONArray(region.longHost);
        if (routes.length() == 0 || routes.length() > 64)
            throw new IllegalArgumentException("LONG_ROUTE_COUNT");
        for (int i = 0; i < routes.length(); i++) {
            JSONObject route = routes.getJSONObject(i);
            if (route.opt("port") instanceof Integer && route.getInt("port") == port)
                return longEndpoint(route);
        }
        throw new IllegalArgumentException("LONG_ROUTE_PORT");
    }

    static java.net.InetSocketAddress longEndpoint(String response, ServiceRegion region)
            throws JSONException {
        JSONArray routes = new JSONObject(response).getJSONArray(region.longHost);
        if (routes.length() == 0 || routes.length() > 64)
            throw new IllegalArgumentException("LONG_ROUTE_COUNT");
        return longEndpoint(routes.getJSONObject(0));
    }

    static java.net.InetSocketAddress longEndpoint(JSONObject route) throws JSONException {
        if (!(route.opt("ip") instanceof String)
                || !(route.opt("port") instanceof Integer)
                || route.getInt("port") != 443 && route.getInt("port") != 8080)
            throw new IllegalArgumentException("LONG_ROUTE_ADDRESS");
        String[] parts = route.getString("ip").split("\\.", -1);
        if (parts.length != 4) throw new IllegalArgumentException("LONG_ROUTE_ADDRESS");
        int[] octets = new int[4];
        byte[] address = new byte[4];
        for (int i = 0; i < 4; i++) {
            if (!parts[i].matches("0|[1-9][0-9]{0,2}"))
                throw new IllegalArgumentException("LONG_ROUTE_ADDRESS");
            octets[i] = Integer.parseInt(parts[i]);
            if (octets[i] > 255) throw new IllegalArgumentException("LONG_ROUTE_ADDRESS");
            address[i] = (byte) octets[i];
        }
        int a = octets[0], b = octets[1], c = octets[2];
        if (a == 0 || a == 10 || a == 127 || a >= 224 || a == 169 && b == 254
                || a == 172 && b >= 16 && b <= 31 || a == 192 && b == 168
                || a == 100 && b >= 64 && b <= 127
                || a == 192 && b == 0 && (c == 0 || c == 2)
                || a == 192 && b == 88 && c == 99 || a == 198 && (b == 18 || b == 19)
                || a == 198 && b == 51 && c == 100 || a == 203 && b == 0 && c == 113)
            throw new IllegalArgumentException("LONG_ROUTE_ADDRESS");
        try {
            return new java.net.InetSocketAddress(java.net.InetAddress.getByAddress(address),
                    route.getInt("port"));
        } catch (java.net.UnknownHostException impossible) {
            throw new IllegalArgumentException();
        }
    }
}
