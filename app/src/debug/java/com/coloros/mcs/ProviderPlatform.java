package com.coloros.mcs;

import android.content.Context;
import android.os.Bundle;

/** Research variants retain the memory-only request sink and never silently enroll. */
final class ProviderPlatform {
    static void start(Context c) { }
    static void register(Context c, Bundle b, int caller) { SdkRegistrationResearch.offer(c, b); }
    static void unregister(Context c, Bundle b) { throw new UnsupportedOperationException("RESEARCH_ONLY"); }
    static void onRegistered(Context c, String app) { }
    static void ping(Context c) { }
    static void prepareNotificationChannel(Context c, String app, String channel, PushNotificationClassification kind) { }
}
