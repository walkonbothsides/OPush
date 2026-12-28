package com.coloros.mcs;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class NotificationIconProxyTest {
    @Test public void presetsAndCustomPrefixApplyToManifestAndBundleWithoutChangingCacheIdentity() {
        var direct = NotificationIconCatalog.remoteSource("");
        assertNull(direct.getUrlResolver());
        for (String prefix : new String[]{"https://gh-proxy.com", "https://gh-proxy.org", "https://example.com/proxy"}) {
            var source = NotificationIconCatalog.remoteSource(prefix);
            assertEquals(direct.getManifestUrl(), source.getManifestUrl());
            assertEquals(prefix + "/" + direct.getManifestUrl(),
                    source.getUrlResolver().resolve(direct.getManifestUrl(), null, "anip-release.json"));
            String bundle = "https://github.com/BetterAndroid/android-notification-icon-project/releases/download/abcdef0/anip-bundle-abcdef0.zip";
            assertEquals(prefix + "/" + bundle,
                    source.getUrlResolver().resolve(bundle, "abcdef0", "anip-bundle-abcdef0.zip"));
        }
    }

    @Test public void validatesAndNormalizesCustomPrefixes() {
        assertEquals("https://gh-proxy.com", NotificationIconCatalog.normalizeProxy(" gh-proxy.com/ "));
        assertEquals("https://example.com/sub", NotificationIconCatalog.normalizeProxy("https://example.com/sub///"));
        assertEquals("", NotificationIconCatalog.normalizeProxy("  "));
        for (String invalid : new String[]{"http://example.com", "https://user:pass@example.com", "https://example.com/?key=x", "https://example.com/#x", "https://"}) {
            assertThrows(IllegalArgumentException.class, () -> NotificationIconCatalog.normalizeProxy(invalid));
        }
    }

    @Test public void switchingRoutePreservesSuccessAndMakesRetryAvailable() {
        var context = RuntimeEnvironment.getApplication();
        var state = context.getSharedPreferences(NotificationIconCatalog.STATE, 0);
        state.edit().putLong("last_success", 123L).putLong("last_attempt", System.currentTimeMillis()).commit();
        assertTrue(NotificationIconCatalog.setProxy(context, "gh-proxy.org/"));
        assertEquals("https://gh-proxy.org", NotificationIconCatalog.proxy(context));
        assertEquals(123L, state.getLong("last_success", 0));
        assertFalse(state.contains("last_attempt"));
        state.edit().putLong("last_attempt", 456L).commit();
        assertTrue(NotificationIconCatalog.setProxy(context, "https://gh-proxy.org"));
        assertEquals(456L, state.getLong("last_attempt", 0));
    }
}
