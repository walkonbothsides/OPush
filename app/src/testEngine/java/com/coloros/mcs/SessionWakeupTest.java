package com.coloros.mcs;

import static org.junit.Assert.*;
import android.app.AlarmManager;
import android.os.SystemClock;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPowerManager;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SessionWakeupTest {
    @Test public void ordinaryWakeupUsesTenSecondWindow() {
        var context = RuntimeEnvironment.getApplication();
        var alarms = Shadows.shadowOf(context.getSystemService(AlarmManager.class));
        try (var wakeup = new SessionWakeup(context, null)) {
            wakeup.schedule(SystemClock.elapsedRealtime() + 285_000, false);
            assertEquals(10_000, alarms.peekNextScheduledAlarm().getWindowLengthMs());
        }
        assertNull(alarms.peekNextScheduledAlarm());
    }

    @Test public void rescheduleAndCloseInvalidateOldCallbacks() {
        var context = RuntimeEnvironment.getApplication();
        var alarms = Shadows.shadowOf(context.getSystemService(AlarmManager.class));
        long deadline = SystemClock.elapsedRealtime() + 120_000;
        try (var wakeup = new SessionWakeup(context, null)) {
            wakeup.schedule(deadline);
            var first = alarms.peekNextScheduledAlarm();
            assertEquals(AlarmManager.ELAPSED_REALTIME_WAKEUP, first.getType());
            wakeup.schedule(deadline);
            assertSame(first, alarms.peekNextScheduledAlarm());
            wakeup.schedule(deadline, false);
            first.onAlarmListener.onAlarm();
            assertTrue(ShadowPowerManager.getLatestWakeLock() == null
                    || !ShadowPowerManager.getLatestWakeLock().isHeld());
            assertEquals(10_000, alarms.peekNextScheduledAlarm().getWindowLengthMs());
            wakeup.schedule(deadline + 30_000);
            assertEquals(1, alarms.getScheduledAlarms().size());
            assertEquals(deadline + 30_000, alarms.peekNextScheduledAlarm().getTriggerAtMs());
            first.onAlarmListener.onAlarm();
            assertTrue(ShadowPowerManager.getLatestWakeLock() == null
                    || !ShadowPowerManager.getLatestWakeLock().isHeld());
            wakeup.hold(12_000);
            assertNull(alarms.peekNextScheduledAlarm());
            assertTrue(ShadowPowerManager.getLatestWakeLock().isHeld());
            wakeup.release();
            assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld());
            wakeup.schedule(deadline);
        }
        assertNull(alarms.peekNextScheduledAlarm());
    }
}
