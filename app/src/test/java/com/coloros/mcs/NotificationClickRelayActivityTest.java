package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Intent;
import android.os.Bundle;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {33, 35})
public class NotificationClickRelayActivityTest {
    @Test public void forwardsTargetAndExtrasAndAlwaysFinishes() {
        var context = RuntimeEnvironment.getApplication();
        Intent target = new Intent("synthetic.notification.CLICK")
                .setPackage("synthetic.client").putExtra("sentinel", "synthetic-value");
        Intent relay = new Intent(context, NotificationClickRelayActivity.class)
                .putExtra(NotificationClickRelayActivity.EXTRA_TARGET_INTENT, target);
        var controller = Robolectric.buildActivity(NotificationClickRelayActivity.class, relay).create();
        try {
            var activity = controller.get();
            var forwarded = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(forwarded);
            assertTrue(target.filterEquals(forwarded));
            assertEquals("synthetic-value", forwarded.getStringExtra("sentinel"));
            assertTrue(activity.isFinishing());
        } finally { controller.destroy(); }
    }

    @Test public void missingOrWrongParcelableDoesNotLaunchAnything() {
        var context = RuntimeEnvironment.getApplication();
        for (boolean wrongType : new boolean[]{false, true}) {
            var relay = new Intent(context, NotificationClickRelayActivity.class);
            if (wrongType) relay.putExtra(NotificationClickRelayActivity.EXTRA_TARGET_INTENT, new Bundle());
            var controller = Robolectric.buildActivity(NotificationClickRelayActivity.class, relay).create();
            try {
                assertNull(Shadows.shadowOf(controller.get()).getNextStartedActivity());
                assertTrue(controller.get().isFinishing());
            } finally { controller.destroy(); }
        }
    }
}
