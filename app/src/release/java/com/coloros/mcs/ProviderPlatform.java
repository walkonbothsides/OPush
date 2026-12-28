package com.coloros.mcs;

import android.content.Context;
import android.os.Bundle;

final class ProviderPlatform {
    static void start(Context c) { ReleaseServiceController.start(c); }
    static void register(Context c, Bundle b, int caller) { GenericAppRegistration.registerAndCallback(c, b, caller); }
    static void unregister(Context c, Bundle b) { GenericAppRegistration.unregisterAndCallback(c, b); }
    static void onRegistered(Context c, String app) { RootNotificationDelegation.onRegistered(c, app); }
    static void ping(Context c) { CnSessionService.requestPing(c); }
    static void prepareNotificationChannel(Context c, String app, String channel, PushNotificationClassification kind) {
        RootNotificationDelegation.onChannelNeeded(c, app, channel, kind);
    }
}
