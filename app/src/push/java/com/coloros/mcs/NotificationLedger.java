package com.coloros.mcs;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

/** Kept in the same preferences commit as receipt progress. No notification body is stored. */
final class NotificationLedger {
    static final String STATE = "cn_notification_receipt", KEY = "managed_notifications";
    static final String HISTORY_KEY = "notified_client_scopes";
    static final String DELIVERY_TIMES_KEY = "notification_delivery_times";
    static final long DELIVERY_WINDOW_MS = 24L * 60 * 60 * 1000;
    private static final int DELIVERY_HISTORY_LIMIT = 4096;
    private static final int SLOT_HISTORY_WARNING = 4096;
    static final Object LOCK = new Object();
    static final String DISMISSED = "com.coloros.mcs.NOTIFICATION_DISMISSED";
    private static final java.util.concurrent.ThreadPoolExecutor DISMISSALS = new java.util.concurrent.ThreadPoolExecutor(
            0, 1, 30, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(128),
            task -> { Thread thread = new Thread(task, "notification-ledger-dismissal"); thread.setDaemon(true); return thread; },
            new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy());

    record Dismissal(String slot, String token, android.app.PendingIntent intent) {}
    static JSONObject entry(String app, String mini, String messageId, String tag, int id,
            NotificationPublisher.Result publication) throws Exception {
        return entry(app, mini, messageId, tag, id, publication, null);
    }

    static JSONObject entry(String app, String mini, String messageId, String tag, int id,
            NotificationPublisher.Result publication, Dismissal dismissal) throws Exception {
        JSONObject entry = new JSONObject().put("app", app).put("mini", mini).put("message", SdkRequest.hash(messageId))
                .put("tag", tag).put("id", id).put("owner", publication.ownerPackage()).put("mode", publication.mode());
        if (dismissal != null) entry.put("dismissal", dismissal.token());
        return entry;
    }

    private static String slotKey(String app, String tag, int id) throws Exception {
        return SdkRequest.hash(app + "\u0000" + tag + "\u0000" + id);
    }

    /** Unique one-shot callback for this publication, not just this reusable Android slot. */
    static Dismissal dismissal(Context context, String app, String tag, int id) {
        if (tag == null) return null;
        try {
            String slot = slotKey(app, tag, id);
            String token = java.util.UUID.randomUUID().toString();
            var callback = new android.content.Intent(context, NotificationDismissalReceiver.class)
                    .setAction(DISMISSED)
                    .setData(android.net.Uri.parse("opush-notification://dismiss/" + slot + "/" + token))
                    .putExtra("slot", slot).putExtra("token", token);
            return new Dismissal(slot, token, android.app.PendingIntent.getBroadcast(context, 0, callback,
                    android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_ONE_SHOT));
        } catch (Exception | LinkageError unavailable) {
            // Optional retention assistance must never prevent notification delivery.
            return null;
        }
    }

    static void enqueueDismissal(Context context, android.content.Intent intent) {
        if (intent == null || !DISMISSED.equals(intent.getAction())) return;
        String slot = intent.getStringExtra("slot"), token = intent.getStringExtra("token");
        if (!validDismissal(slot, token)) return;
        Context app = context.getApplicationContext();
        if (app == null) app = context;
        Context target = app;
        // Never block the broadcast/main thread on an in-flight receive batch. If this best-effort
        // job is lost during process death or overload, the old mapping remains available for revoke.
        DISMISSALS.execute(() -> {
            try { dismiss(target, slot, token); }
            catch (Exception ignored) { /* Conservatively retain unconfirmed ownership. */ }
        });
    }

    private static boolean validDismissal(String slot, String token) {
        return slot != null && slot.matches("[0-9a-f]{64}") && token != null
                && token.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    static void dismiss(Context context, String slot, String token) throws Exception {
        if (!validDismissal(slot, token)) return;
        synchronized (LOCK) {
            var state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
            String original = state.getString(KEY, "{}");
            var entries = new JSONObject(original);
            JSONObject entry = entries.optJSONObject(slot);
            // A late user dismissal must not remove a newer notification reusing this tag/id.
            if (entry == null || !token.equals(entry.optString("dismissal"))) return;
            entries.remove(slot);
            // Commit only the index; receipt cursor, deduplication, and delivery history stay intact.
            if (!state.edit().putString(KEY, entries.toString()).commit())
                state.edit().putString(KEY, original).commit();
        }
    }

    static void append(Context c, SharedPreferences.Editor edit, JSONObject entry) throws Exception {
        JSONObject entries = new JSONObject(c.getSharedPreferences(STATE, 0).getString(KEY, "{}"));
        int before = entries.length();
        entries.put(slotKey(entry.getString("app"), entry.getString("tag"), entry.getInt("id")), entry);
        // A diagnostic capacity threshold must not abort delivery after a notification has been posted.
        // Without a confirmed removal, keep ownership/revoke mappings.
        if (before <= SLOT_HISTORY_WARNING && entries.length() > SLOT_HISTORY_WARNING)
            android.util.Log.w("OPushLedger", "Notification slot history exceeded expected size; preserving ownership");
        edit.putString(KEY, entries.toString());
        long now = System.currentTimeMillis();
        JSONArray deliveries = deliveryTimes(c);
        JSONArray retained = new JSONArray();
        long cutoff = now - DELIVERY_WINDOW_MS;
        int first = Math.max(0, deliveries.length() - (DELIVERY_HISTORY_LIMIT - 1));
        for (int i = first; i < deliveries.length(); i++) {
            long deliveredAt = deliveries.optLong(i, Long.MIN_VALUE);
            if (deliveredAt >= cutoff && deliveredAt <= now) retained.put(deliveredAt);
        }
        retained.put(now);
        edit.putString(DELIVERY_TIMES_KEY, retained.toString());
        var scopes = notifiedScopes(c);
        scopes.add(entry.getString("app") + "\u0000" + entry.getString("mini"));
        edit.putString(HISTORY_KEY, new JSONArray(scopes).toString());
    }
    static int recentDeliveryCount(Context c, long now) {
        long cutoff = now - DELIVERY_WINDOW_MS;
        int count = 0;
        var deliveries = deliveryTimes(c);
        for (int i = 0; i < deliveries.length(); i++) {
            long deliveredAt = deliveries.optLong(i, Long.MIN_VALUE);
            if (deliveredAt >= cutoff && deliveredAt <= now) count++;
        }
        return count;
    }
    private static JSONArray deliveryTimes(Context c) {
        try {
            return new JSONArray(c.getSharedPreferences(STATE, 0)
                    .getString(DELIVERY_TIMES_KEY, "[]"));
        } catch (Exception invalid) {
            return new JSONArray();
        }
    }
    static java.util.Set<String> notifiedScopes(Context c) {
        var scopes = new java.util.HashSet<String>();
        var state = c.getSharedPreferences(STATE, 0);
        try {
            var history = new JSONArray(state.getString(HISTORY_KEY, "[]"));
            for (int i = 0; i < history.length(); i++)
                if (history.opt(i) instanceof String scope) scopes.add(scope);
        } catch (Exception invalid) { /* Keep the existing ledger available for migration. */ }
        try {
            var entries = new JSONObject(state.getString(KEY, "{}"));
            var keys = entries.keys();
            while (keys.hasNext()) {
                var entry = entries.optJSONObject(keys.next());
                if (entry != null && entry.opt("app") instanceof String app
                        && entry.opt("mini") instanceof String mini
                        && java.util.Set.of("local", "system_delegate").contains(entry.optString("mode")))
                    scopes.add(app + "\u0000" + mini);
            }
        } catch (Exception invalid) { /* A missing/corrupt ledger is not evidence of delivery. */ }
        return scopes;
    }
    static NotificationPublisher.Result slot(Context c, String app, String mini, String tag, int id) throws Exception {
        JSONObject entries = new JSONObject(c.getSharedPreferences(STATE, 0).getString(KEY, "{}"));
        JSONObject entry = entries.optJSONObject(slotKey(app, tag, id));
        if (entry == null) return null;
        String owner = entry.getString("owner"), mode = entry.getString("mode");
        if (!app.equals(entry.getString("app")) || !mini.equals(entry.getString("mini"))
                || !tag.equals(entry.getString("tag")) || id != entry.getInt("id")
                || !("local".equals(mode) && c.getPackageName().equals(owner)
                || "system_delegate".equals(mode) && app.equals(owner)))
            throw new SecurityException("NOTIFICATION_SLOT_OWNER");
        return new NotificationPublisher.Result(owner, mode);
    }
    static void cancel(Context c, String app, String mini, JSONArray selection) throws Exception {
        java.util.List<String> liquid = new java.util.ArrayList<>();
        synchronized (LOCK) {
            if (selection != null && selection.length() > 128) throw new IllegalArgumentException("SELECTION");
            var state = c.getSharedPreferences(STATE, 0);
            JSONObject entries = new JSONObject(state.getString(KEY, "{}"));
            java.util.List<String> remove = new java.util.ArrayList<>();
            var keys = entries.keys();
            while (keys.hasNext()) {
                String key = keys.next(); JSONObject entry = entries.getJSONObject(key);
                if (!app.equals(entry.getString("app")) || (!mini.isEmpty() && !mini.equals(entry.getString("mini")))) continue;
                boolean selected = selection == null;
                if (selection != null) for (int i = 0; i < selection.length(); i++) {
                    JSONObject item = selection.getJSONObject(i);
                    int id = item.getInt("EXTRA_NOTIFY_ID");
                    selected |= SdkRequest.hash(item.getString("EXTRA_MESSAGE_ID")).equals(entry.getString("message"))
                            && (id == -1 || id == entry.getInt("id"));
                }
                if (selected) {
                    NotificationPublisher.cancel(c, entry.getString("owner"), entry.getString("mode"),
                            entry.optString("tag", null), entry.getInt("id"));
                    remove.add(key);
                    if (entry.optString("tag").startsWith("liquid:")) liquid.add(entry.getString("tag").substring(7));
                }
            }
            for (String key : remove) entries.remove(key);
            if (!state.edit().putString(KEY, entries.toString())
                    .putString(HISTORY_KEY, new JSONArray(notifiedScopes(c)).toString()).commit())
                throw new IllegalStateException("LEDGER_COMMIT");
        }
        for (String key : liquid) LiquidTasks.cancelled(c, key);
    }

    /** Applies a type=6 revoke to notifications owned by the requested scope. */
    static int cancelRevoke(Context c, McsRevokeMessage revoke) throws Exception {
        if (revoke == null || revoke.targetPackage().isEmpty()) return 0;
        if (revoke.level != 2) return 0;
        String app = revoke.targetPackage(), mini = revoke.miniPackage();
        java.util.List<String> liquid = new java.util.ArrayList<>();
        int cancelled = 0;
        synchronized (LOCK) {
            var state = c.getSharedPreferences(STATE, 0);
            JSONObject entries = new JSONObject(state.getString(KEY, "{}"));
            java.util.List<String> remove = new java.util.ArrayList<>();
            var keys = entries.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject entry = entries.optJSONObject(key);
                if (entry == null || !app.equals(entry.optString("app"))
                        || revoke.revokeType != 3 && !mini.equals(entry.optString("mini")))
                    continue;
                boolean selected = revoke.revokeType == 3;
                if (!selected && revoke.notifyId != 0)
                    selected = revoke.notifyId == entry.optInt("id", Integer.MIN_VALUE);
                if (!selected && !revoke.revokeMessageId.isEmpty())
                    selected = SdkRequest.hash(revoke.revokeMessageId)
                            .equals(entry.optString("message"));
                if (!selected) continue;
                NotificationPublisher.cancel(c, entry.getString("owner"), entry.getString("mode"),
                        entry.optString("tag", null), entry.getInt("id"));
                remove.add(key);
                cancelled++;
                if (entry.optString("tag").startsWith("liquid:"))
                    liquid.add(entry.getString("tag").substring(7));
            }
            for (String key : remove) entries.remove(key);
            if (!state.edit().putString(KEY, entries.toString()).commit())
                throw new IllegalStateException("LEDGER_COMMIT");
        }
        for (String key : liquid) LiquidTasks.cancelled(c, key);
        return cancelled;
    }
}
