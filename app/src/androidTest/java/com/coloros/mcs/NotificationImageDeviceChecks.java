package com.coloros.mcs;

import android.app.Instrumentation;
import android.app.NotificationManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;

/** Native codecs and real notification publication; no genuine receipt or message replay. */
final class NotificationImageDeviceChecks {
    static void observe(android.content.Context c, Bundle out) throws Exception {
        var state = c.getSharedPreferences(CnNotificationReceipt.STATE, 0);
        var before = state.getAll();
        out.putBoolean("image_diagnostic_present", state.contains("notification_image_status"));
        out.putBoolean("last_posted_has_logo", state.getBoolean("notification_has_logo", false));
        out.putBoolean("last_posted_has_option_icon", state.getBoolean("notification_has_option_icon", false));
        String optionStatus = state.getString("notification_option_icon_status", "not_observed");
        out.putString("last_posted_option_icon_status", java.util.Set.of("absent", "loaded", "invalid_url", "unavailable",
                "timeout", "too_large", "bad_image", "not_observed").contains(optionStatus) ? optionStatus : "unknown");
        String optionFields = state.getString("notification_option_fields", "");
        out.putString("last_posted_option_fields", optionFields.matches("[0-9]+(?:,[0-9]+)*") ? optionFields : "none");
        String imageTypes = state.getString("notification_option_image_types", "");
        out.putString("last_posted_option_image_roles", imageTypes.matches("[0-9]+:[01](?:,[0-9]+:[01])*") ? imageTypes : "none");
        String status = state.getString("notification_image_status", "not_observed");
        out.putString("last_posted_image_status", java.util.Set.of("absent", "loaded", "invalid_url", "unavailable",
                "timeout", "too_large", "bad_image", "not_observed").contains(status) ? status : "unknown");
        out.putBoolean("last_receipt_owner_is_qq", "com.tencent.mobileqq".equals(state.getString("notification_owner_package", "")));
        String mode = state.getString("notification_delivery_mode", "none");
        out.putString("last_receipt_delivery_mode", java.util.Set.of("none", "local", "system_delegate", "mixed").contains(mode) ? mode : "unknown");
        var manager = c.getSystemService(NotificationManager.class);
        out.putBoolean("qq_system_delegate_available", manager.canNotifyAsPackage("com.tencent.mobileqq"));
        var setup = c.getSharedPreferences(RootNotificationDelegation.STATE, 0);
        out.putBoolean("root_delegate_setup_enabled", setup.getBoolean("enabled", false));
        if (manager.canNotifyAsPackage("com.tencent.mobileqq")) {
            var targetManager = c.createPackageContext("com.tencent.mobileqq", 0).getSystemService(NotificationManager.class);
            for (var kind : PushNotificationClassification.values()) {
                var channel = targetManager.getNotificationChannel(kind.channelId("com.tencent.mobileqq"));
                out.putBoolean("qq_channel_" + kind.name() + "_exists", channel != null);
            }
        }
        int localSlots = 0, delegatedSlots = 0;
        var ledger = new org.json.JSONObject(state.getString(NotificationLedger.KEY, "{}"));
        for (var keys = ledger.keys(); keys.hasNext();) {
            var entry = ledger.getJSONObject(keys.next());
            if (!"com.tencent.mobileqq".equals(entry.getString("app"))) continue;
            if ("local".equals(entry.getString("mode"))) localSlots++;
            if ("system_delegate".equals(entry.getString("mode"))) delegatedSlots++;
        }
        out.putInt("qq_ledger_local_slots", localSlots);
        out.putInt("qq_ledger_delegate_slots", delegatedSlots);
        int count = 0; android.service.notification.StatusBarNotification latest = null;
        try (var m = new McsNotificationMessage()) {
            m.appPackage = "com.tencent.mobileqq";
            String tag = m.notificationTag();
            out.putBoolean("image_diagnostic_scope_is_qq", tag.equals(state.getString("notification_image_scope", "")));
            String fields = state.getString("notification_wire_fields", "");
            out.putString("last_posted_wire_fields", fields.matches("[0-9]+(?:,[0-9]+)*") ? fields : "not_observed");
            for (var item : c.getSystemService(NotificationManager.class).getActiveNotifications()) {
                if (!tag.equals(item.getTag())) continue;
                count++;
                if (latest == null || item.getPostTime() > latest.getPostTime()) latest = item;
            }
        }
        out.putInt("framework_qq_active_count", count);
        if (latest != null) {
            out.putBoolean("latest_qq_uses_system_delegate", "com.tencent.mobileqq".equals(latest.getPackageName()));
            out.putString("latest_qq_owner_matches", latest.getPackageName().equals("com.tencent.mobileqq") ? "qq" : "framework");
            String channelId = latest.getNotification().getChannelId();
            out.putBoolean("latest_qq_channel_is_managed", channelId.startsWith(NotificationPublisher.PUSH_CHANNEL_PREFIX));
            out.putString("latest_qq_channel_id", channelId.matches("[A-Za-z0-9_.:-]{1,160}") ? channelId : "invalid");
            try {
                var targetManager = c.createPackageContext("com.tencent.mobileqq", 0)
                        .getSystemService(NotificationManager.class);
                var targetChannel = targetManager.getNotificationChannel(channelId);
                out.putBoolean("latest_qq_target_channel_exists", targetChannel != null);
                out.putString("latest_qq_target_channel_name", targetChannel == null ? "none"
                        : targetChannel.getName().toString().matches("[\\p{L}\\p{N}_. -]{1,80}")
                        ? targetChannel.getName().toString() : "invalid");
            } catch (Exception unavailable) {
                out.putBoolean("latest_qq_target_channel_exists", false);
                out.putString("latest_qq_target_channel_name", "unavailable");
            }
            out.putString("latest_qq_notification_id", Integer.toString(latest.getId()));
            out.putLong("latest_qq_post_time", latest.getPostTime());
            var large = latest.getNotification().getLargeIcon();
            out.putBoolean("latest_qq_has_large_icon", large != null);
            var small = latest.getNotification().getSmallIcon();
            if (small != null && small.loadDrawable(c) instanceof BitmapDrawable drawable) {
                boolean transparent = true;
                for (int x = 0; x < drawable.getBitmap().getWidth(); x++) for (int y = 0; y < drawable.getBitmap().getHeight(); y++)
                    transparent &= Color.alpha(drawable.getBitmap().getPixel(x, y)) == 0;
                out.putBoolean("latest_qq_small_icon_transparent", transparent);
            }
            if (large != null && large.loadDrawable(c) instanceof BitmapDrawable actual) {
                var app = c.getPackageManager().getApplicationIcon("com.tencent.mobileqq");
                var expected = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
                app.setBounds(0, 0, 96, 96); app.draw(new android.graphics.Canvas(expected));
                out.putBoolean("latest_qq_large_icon_equals_app_icon", expected.sameAs(actual.getBitmap()));
                expected.recycle();
            }
        }
        out.putBoolean("receipt_state_unchanged", before.equals(state.getAll()));
    }

    static void logCheck(android.content.Context c, Bundle out) {
        String log = ServiceEventLog.read(c);
        String[] lines = log.split("\n");
        int notificationLines = 0;
        String latest = "";
        for (String line : lines) {
            if (!line.contains("收到通知 ")) continue;
            notificationLines++;
            if (line.contains("收到通知 com.tencent.mobileqq")) latest = line;
        }
        out.putInt("notification_log_line_count", notificationLines);
        out.putBoolean("notification_log_present", !latest.isEmpty());
        out.putString("notification_log_metadata", latest.isEmpty() ? "none"
                : latest.matches(".*收到通知 com\\.tencent\\.mobileqq  id=[0-9]+  类型=[^ ]+  频道=[A-Za-z0-9_.:@?]+  发布=[A-Za-z0-9_.-]+")
                ? "valid" : "invalid");
    }

    static void run(Instrumentation test, Bundle out) throws Exception {
        var c = test.getTargetContext();
        var receipt = c.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll();
        var modeBefore = NotificationIconCatalog.mode(c);
        final int id = 1961920;
        final String tag = "opush:synthetic:notification-image:v1";
        var manager = c.getSystemService(NotificationManager.class);
        for (var existing : manager.getActiveNotifications())
            if (tag.equals(existing.getTag()) && id == existing.getId()) throw new IllegalStateException("SYNTHETIC_SLOT_PRESENT");
        NotificationPublisher.Result publication = null;
        android.app.PendingIntent pending = null;
        NotificationIconCatalog.setMode(c, NotificationIconCatalog.Mode.ORIGINAL);
        try (var message = new McsNotificationMessage()) {
            Bitmap source = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888);
            source.eraseColor(Color.MAGENTA);
            NotificationImage.Result image = null;
            for (Bitmap.CompressFormat format : new Bitmap.CompressFormat[]{Bitmap.CompressFormat.PNG,
                    Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.WEBP}) {
                var bytes = new ByteArrayOutputStream();
                if (!source.compress(format, 100, bytes)) throw new IllegalStateException("ENCODE");
                byte[] data = bytes.toByteArray();
                image = NotificationImage.load("https://images.example/synthetic-avatar", url -> new HttpURLConnection(url) {
                    @Override public int getResponseCode() { return 200; }
                    @Override public long getContentLengthLong() { return data.length; }
                    @Override public java.io.InputStream getInputStream() { return new ByteArrayInputStream(data); }
                    @Override public void disconnect() {}
                    @Override public boolean usingProxy() { return false; }
                    @Override public void connect() {}
                });
                if (!"loaded".equals(image.status()) || image.bitmap().getWidth() > 256 || image.bitmap().getHeight() > 256)
                    throw new IllegalStateException("NATIVE_IMAGE_DECODE");
            }
            source.recycle();
            out.putBoolean("native_png_jpeg_webp_and_downsample", true);
            var network = NotificationImage.load("https://www.gstatic.com/webp/gallery/1.sm.webp");
            out.putString("public_https_sample", network.status());
            message.appPackage = "com.heytap.push.demo";
            message.clickActionType = 4;
            message.clickActionActivity = message.appPackage + ".component.activity.InternalActivity";
            message.title = "Framework 图片合成验收"; message.content = "合成图片，不含业务消息";
            pending = NotificationClickIntent.create(c, message, tag, id);
            publication = CnNotificationReceipt.post(c, message, tag, id, image);
            var posted = await(c, tag, id, message.content);
            var large = (BitmapDrawable) posted.getLargeIcon().loadDrawable(c);
            if (large.getBitmap().getWidth() > 256 || large.getBitmap().getHeight() > 256)
                throw new IllegalStateException("LARGE_ICON_SIZE");
            int color = large.getBitmap().getPixel(0, 0);
            if (Color.red(color) < 240 || Color.blue(color) < 240 || Color.green(color) > 20)
                throw new IllegalStateException("AVATAR_CHANGED");
            if (posted.getSmallIcon() == null || posted.contentIntent == null) throw new IllegalStateException("IDENTITY_OR_CLICK");
            out.putString("publication_mode", publication.mode());
            out.putBoolean("large_icon_uses_supplied_image_small_icon_and_click_retained", true);
            var optionBitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
            optionBitmap.eraseColor(Color.MAGENTA);
            message.content = "扩展图标合成验收";
            CnNotificationReceipt.post(c, message, tag, id, new NotificationImage.Result(null, "absent"),
                    NotificationImage.small(new NotificationImage.Result(optionBitmap, "loaded")));
            var optionPost = await(c, tag, id, message.content);
            var optionDrawable = (BitmapDrawable) optionPost.getSmallIcon().loadDrawable(c);
            if (optionDrawable.getBitmap().getPixel(0, 0) != Color.MAGENTA)
                throw new IllegalStateException("OPTION_ICON_NOT_APPLIED");
            if (optionPost.getLargeIcon() != null) throw new IllegalStateException("UNREQUESTED_LARGE_ICON");
            out.putBoolean("option_icon_overrides_small_without_creating_large_icon", true);
            var fallback = NotificationImage.load("file:///private/synthetic-avatar");
            message.content = "合成图片失败回退";
            CnNotificationReceipt.post(c, message, tag, id, fallback);
            var fallbackPost = await(c, tag, id, message.content);
            if (fallbackPost.getLargeIcon() != null || fallbackPost.getSmallIcon() == null)
                throw new IllegalStateException("ORIGINAL_ICON_FALLBACK");
            out.putBoolean("failed_image_replaces_same_slot_with_original_small_icon", true);
        } finally {
            NotificationIconCatalog.setMode(c, modeBefore);
            if (publication != null) NotificationPublisher.cancel(c, publication.ownerPackage(), publication.mode(), tag, id);
            if (pending != null) pending.cancel();
        }
        boolean unchanged = receipt.equals(c.getSharedPreferences(CnNotificationReceipt.STATE, 0).getAll());
        out.putBoolean("receipt_state_unchanged", unchanged);
        out.putBoolean("no_cloud_registration_or_test_send", true);
        if (!unchanged) throw new IllegalStateException("RECEIPT_CHANGED");
    }

    private static android.app.Notification await(android.content.Context c, String tag, int id, String content) throws Exception {
        var manager = c.getSystemService(NotificationManager.class);
        long until = android.os.SystemClock.elapsedRealtime() + 5000;
        while (android.os.SystemClock.elapsedRealtime() < until) {
            for (var item : manager.getActiveNotifications()) {
                if (!tag.equals(item.getTag()) || id != item.getId()) continue;
                if (content.contentEquals(item.getNotification().extras.getCharSequence(android.app.Notification.EXTRA_TEXT, "")))
                    return item.getNotification();
            }
            Thread.sleep(50);
        }
        throw new IllegalStateException("LARGE_ICON_NOT_UPDATED");
    }
}
