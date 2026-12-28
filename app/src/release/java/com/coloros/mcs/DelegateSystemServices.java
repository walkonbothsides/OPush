package com.coloros.mcs;

import android.app.NotificationChannel;
import android.app.NotificationChannelGroup;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.IBinder;
import java.util.List;

@android.annotation.SuppressLint("PrivateApi")
final class DelegateSystemServices implements NotificationDelegateCommand.Services {
    private final String target;
    private final int uid;
    private final int userId;
    private final Object packages;
    private final Object notifications;
    private final Class<?> notificationApi;

    DelegateSystemServices(String target, int uid) throws ReflectiveOperationException {
        this(target, uid, service("package", "android.content.pm.IPackageManager"),
                service("notification", "android.app.INotificationManager"));
    }

    DelegateSystemServices(String target, int uid, Object packages, Object notifications)
            throws ClassNotFoundException {
        this.target = target;
        this.uid = uid;
        userId = uid / 100000;
        this.packages = packages;
        notificationApi = Class.forName("android.app.INotificationManager");
        this.notifications = notifications;
    }

    private static Object service(String name, String api) throws ReflectiveOperationException {
        Object binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, name);
        if (binder == null) throw new IllegalStateException(name);
        return Class.forName(api + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    @Override public PackageInfo targetInfo() throws ReflectiveOperationException {
        Class<?> api = Class.forName("android.content.pm.IPackageManager");
        int flags = PackageManager.GET_SIGNING_CERTIFICATES;
        try {
            return (PackageInfo) api.getMethod("getPackageInfo", String.class, long.class, int.class)
                    .invoke(packages, target, (long) flags, userId);
        } catch (NoSuchMethodException olderApi) {
            return (PackageInfo) api.getMethod("getPackageInfo", String.class, int.class, int.class)
                    .invoke(packages, target, flags, userId);
        }
    }

    @Override public String getNotificationDelegate() throws ReflectiveOperationException {
        return (String) notificationApi.getMethod("getNotificationDelegate", String.class)
                .invoke(notifications, target);
    }

    @Override public void setNotificationDelegate(String delegate) throws ReflectiveOperationException {
        notificationApi.getMethod("setNotificationDelegate", String.class, String.class)
                .invoke(notifications, target, delegate);
    }

    @Override public boolean areNotificationsEnabled() throws ReflectiveOperationException {
        return (boolean) notificationApi.getMethod("areNotificationsEnabledForPackage", String.class, int.class)
                .invoke(notifications, target, uid);
    }

    @Override public List<NotificationChannel> getNotificationChannels() throws ReflectiveOperationException {
        Object slice = notificationApi.getMethod("getNotificationChannels", String.class, String.class, int.class)
                .invoke(notifications, target, target, userId);
        List<?> values = (List<?>) slice.getClass().getMethod("getList").invoke(slice);
        var channels = new java.util.ArrayList<NotificationChannel>(values.size());
        for (Object value : values) channels.add(NotificationChannel.class.cast(value));
        return channels;
    }

    @Override public NotificationChannel getNotificationChannel(String id) throws ReflectiveOperationException {
        return (NotificationChannel) notificationApi.getMethod("getNotificationChannel",
                String.class, int.class, String.class, String.class).invoke(notifications, target, userId, target, id);
    }

    @Override public void createNotificationChannelGroup(NotificationChannelGroup group)
            throws ReflectiveOperationException {
        create("createNotificationChannelGroups", group);
    }

    @Override public void createNotificationChannel(NotificationChannel channel) throws ReflectiveOperationException {
        create("createNotificationChannels", channel);
    }

    private void create(String method, Object entry) throws ReflectiveOperationException {
        Class<?> slice = Class.forName("android.content.pm.ParceledListSlice");
        Object entries = slice.getConstructor(List.class).newInstance(List.of(entry));
        notificationApi.getMethod(method, String.class, slice).invoke(notifications, target, entries);
    }
}
