package com.coloros.mcs;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SmartHeartbeatTest {
    private android.content.Context context;
    private android.net.Network network;

    @org.junit.Before public void prepare() {
        context = org.robolectric.RuntimeEnvironment.getApplication();
        context.getSharedPreferences(SmartHeartbeat.STATE, 0).edit().clear().commit();
        android.provider.Settings.Global.putInt(context.getContentResolver(), "boot_count", 1);
        network = org.robolectric.shadows.ShadowNetwork.newInstance(42);
    }

    @Test public void wifiLearnsWithoutConfigurationAcrossScreenChanges() {
        var power = context.getSystemService(android.os.PowerManager.class);
        var policy = new SmartHeartbeat(context, network, true);
        assertTrue(policy.enabled());
        assertEquals(300_000, policy.interval());
        org.robolectric.Shadows.shadowOf(power).setIsInteractive(false);
        assertTrue(policy.enabled());
        policy.timeout(1);
        assertEquals(290_000, new SmartHeartbeat(context, network, true).interval());
    }

    @Test public void wifiStepsDownOnlyOnTimeoutAndKeepsItsFloorAcrossReconnects() {
        for (int count = 0; count < 18; count++) {
            var policy = new SmartHeartbeat(context, network, true);
            assertEquals(Math.max(150_000, 300_000 - count * 10_000), policy.interval());
            policy.timeout(count);
        }
        assertEquals(150_000, new SmartHeartbeat(context, network, true).interval());
    }

    @Test public void ordinaryHeartbeatDoesNotConsumeOrOverwriteWifiLearning() {
        new SmartHeartbeat(context, network, true).timeout(1);
        var ordinary = new SmartHeartbeat(context, network, false);
        ordinary.timeout(2);
        assertEquals(285_000, ordinary.interval());
        assertEquals(290_000, new SmartHeartbeat(context, network, true).interval());
    }

    @Test public void historyDoesNotMixNetworksOrBoots() {
        new SmartHeartbeat(context, network, true).timeout(1);
        var other = org.robolectric.shadows.ShadowNetwork.newInstance(43);
        assertEquals(300_000, new SmartHeartbeat(context, other, true).interval());
        android.provider.Settings.Global.putInt(context.getContentResolver(), "boot_count", 2);
        assertEquals(300_000, new SmartHeartbeat(context, network, true).interval());
    }

    @Test public void historyIsBoundedAndInvalidRecordsAreIgnored() {
        var preferences = context.getSharedPreferences(SmartHeartbeat.STATE, 0);
        for (int index = 1; index <= 25; index++) {
            var other = org.robolectric.shadows.ShadowNetwork.newInstance(index);
            new SmartHeartbeat(context, other, true).timeout(index);
        }
        assertEquals(20, preferences.getAll().size());
        for (String invalid : new String[]{"invalid", "{\"interval\":120000}", "{\"interval\":275000}"}) {
            preferences.edit().putString("1:" + network.getNetworkHandle(), invalid).commit();
            assertEquals(300_000, new SmartHeartbeat(context, network, true).interval());
        }
    }
}
