package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import android.os.Bundle;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SdkRegistrationResearchTest {
    @Test public void profilesAndNavigationRemainVersionBounded() {
        assertEquals("y8.d", SdkRegistrationResearch.clientProfile(84)[2]);
        assertEquals("z8.d", SdkRegistrationResearch.clientProfile(86)[2]);
        assertEquals("v8.a", SdkRegistrationResearch.clientProfile(86)[3]);
        for (long version : new long[]{0, 83, 85, 87, Long.MAX_VALUE})
            assertThrows(IllegalStateException.class, () -> SdkRegistrationResearch.clientProfile(version));
        android.content.Intent old = new android.content.Intent();
        SdkRegistrationResearch.configureLauncher(old, 84);
        assertArrayEquals(new int[]{0, 2131296697},
                old.getIntArrayExtra("android-support-nav:controller:deepLinkIds"));
        android.content.Intent current = new android.content.Intent();
        SdkRegistrationResearch.configureLauncher(current, 86);
        assertFalse(current.hasExtra("android-support-nav:controller:deepLinkIds"));
    }

    private Bundle fixture() {
        Bundle input = new Bundle();
        input.putInt("type", 12289); input.putInt("userIdentifier", 0);
        input.putString("appPackage", SdkRegistrationResearch.CLIENT);
        input.putString("appKey", "synthetic-key"); input.putString("appSecret", "synthetic-private-secret");
        input.putString("extra", "{\"versionCode\":84}"); input.putString("sdkVersion", "3.7.1");
        input.putString("params", null); // Real registration has no command payload.
        input.putString("unrelatedPrivateField", "unrelated-private-value");
        return input;
    }

    @Test public void copiesOnlyBoundedExpectedFieldsWithoutMutatingIncomingBundle() {
        Bundle input = fixture(), checked = SdkRegistrationResearch.checkedRequest(input);
        assertFalse(checked.containsKey("unrelatedPrivateField"));
        assertFalse(checked.containsKey("params"));
        assertEquals(7, checked.size());
        checked.clear();
        assertEquals("synthetic-private-secret", input.getString("appSecret"));
    }

    @Test public void rejectsWrongCommandsTargetsProfilesTypesAndOversizedFields() {
        for (String field : new String[]{"type", "appPackage", "appKey", "appSecret", "extra", "sdkVersion"}) {
            Bundle missing = fixture(); missing.remove(field);
            assertThrows(IllegalArgumentException.class, () -> SdkRegistrationResearch.checkedRequest(missing));
        }
        Bundle wrongType = fixture(); wrongType.putString("type", "12289");
        assertThrows(IllegalArgumentException.class, () -> SdkRegistrationResearch.checkedRequest(wrongType));
        Bundle target = fixture(); target.putString("appPackage", "com.example.demo");
        assertEquals("com.example.demo", SdkRegistrationResearch.checkedRequest(target).getString("appPackage"));
        Bundle malformedTarget = fixture(); malformedTarget.putString("appPackage", "not-a-package");
        assertThrows(IllegalArgumentException.class, () -> SdkRegistrationResearch.checkedRequest(malformedTarget));
        Bundle large = fixture(); large.putString("appSecret", "x".repeat(4097));
        assertThrows(IllegalArgumentException.class, () -> SdkRegistrationResearch.checkedRequest(large));
        Bundle profile = fixture(); profile.putInt("userIdentifier", 10);
        assertThrows(IllegalArgumentException.class, () -> SdkRegistrationResearch.checkedRequest(profile));
        Bundle malformed = fixture(); malformed.putString("extra", "[]");
        assertThrows(IllegalArgumentException.class, () -> SdkRegistrationResearch.checkedRequest(malformed));
    }

    @Test public void acceptsLegacyRegistrationWithoutUserIdentifier() {
        Bundle legacy = fixture();
        legacy.remove("userIdentifier");
        assertEquals(SdkRegistrationResearch.CLIENT,
                SdkRegistrationResearch.checkedRequest(legacy).getString("appPackage"));
    }

    @Test public void rejectedRequestsPersistNoCredentialsOrAuthenticatedSenderClaim() {
        Context context = RuntimeEnvironment.getApplication();
        SdkRegistrationResearch.offer(context, fixture()); // Pinned client is not installed in this test.
        android.content.SharedPreferences report = context.getSharedPreferences("sdk_registration_research", 0);
        assertEquals("REQUEST_REJECTED", report.getString("result", ""));
        assertFalse(report.getBoolean("started_sender_authenticated", true));
        assertFalse(report.getBoolean("network_request_sent", true));
        String saved = report.getAll().toString();
        assertFalse(saved.contains("synthetic-key"));
        assertFalse(saved.contains("synthetic-private-secret"));
        assertFalse(saved.contains("unrelated-private-value"));
        assertNull(SdkRegistrationResearch.take());
    }

    @Test public void stagedCredentialsExpireAndAreConsumedOnlyOnce() {
        SdkRegistrationResearch.stage(SdkRegistrationResearch.checkedRequest(fixture()));
        assertNotNull(SdkRegistrationResearch.take());
        assertNull(SdkRegistrationResearch.take());
        SdkRegistrationResearch.stage(SdkRegistrationResearch.checkedRequest(fixture()));
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofSeconds(121));
        assertNull(SdkRegistrationResearch.take());
    }
}
