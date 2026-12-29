package com.coloros.mcs;

import android.app.Notification;
import android.content.Context;
import java.net.ProtocolException;
import java.security.MessageDigest;
import java.util.Arrays;

/** Validated message routing with durable progress and explicit Android ownership. */
final class CnNotificationReceipt {
    static final String STATE = "cn_notification_receipt";
    static final String CHANNEL = NotificationPublisher.PUSH_CHANNEL_PREFIX;

    /** A decoded message was rejected locally; sequence and fingerprint identify it for isolation. */
    static final class Rejected extends ProtocolException {
        final int sequence, cursor;
        final String app, fingerprint;

        Rejected(String reason, int sequence, int cursor, String app, String fingerprint) {
            super(reason);
            this.sequence = sequence;
            this.cursor = cursor;
            this.app = app;
            this.fingerprint = fingerprint;
        }
    }

    final int cursor, skipped;
    final boolean posted, duplicate, dataDispatched;
    final String ownerPackage, deliveryMode;
    final boolean postedByProvider, postedByNotifyMe;

    private CnNotificationReceipt(int cursor, int skipped, boolean posted, boolean duplicate,
            String ownerPackage, String deliveryMode, boolean postedByProvider, boolean postedByNotifyMe, boolean dataDispatched) {
        this.cursor = cursor; this.skipped = skipped;
        this.posted = posted; this.duplicate = duplicate;
        this.ownerPackage = ownerPackage; this.deliveryMode = deliveryMode;
        this.postedByProvider = postedByProvider; this.postedByNotifyMe = postedByNotifyMe;
        this.dataDispatched = dataDispatched;
    }

    static CnNotificationReceipt receive(Context context, byte[] key, byte[] encrypted, int cursor)
            throws Exception {
        if (!"release".equals(BuildConfig.BUILD_TYPE)) SdkRegistrationResearch.verifiedClient(context);
        byte[] plaintext = SessionCrypto.decrypt(key, key, encrypted);
        try { return receivePlaintext(context, plaintext, cursor); }
        finally { Arrays.fill(plaintext, (byte) 0); }
    }

    /** Internal decoded path; the network entry above verifies the installed client first. */
    static synchronized CnNotificationReceipt receivePlaintext(Context context, byte[] plaintext, int cursor)
            throws Exception {
        return receivePlaintext(context, plaintext, cursor, NotificationForwarding::afterPosted);
    }

    static synchronized CnNotificationReceipt receivePlaintext(Context context, byte[] plaintext, int cursor,
            NotificationForwarding.Sink forwarding) throws Exception {
        synchronized (NotificationLedger.LOCK) {
        int rejectedSequence = -1;
        String rejectedApp = "";
        String rejectedFingerprint = "";
        try (var envelope = McsPushEnvelope.decode(plaintext)) {
            if (cursor < -1) throw new ProtocolException("NOTIFICATION_EMPTY_OR_CURSOR");
            var state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
            cursor = Math.max(cursor, state.getInt("cursor", -1));
            if (envelope.messages.isEmpty()) {
                ServiceEventLog.recordEnvelopeSkipped(context, envelope.skippedItems > 0
                        ? envelope.skippedVariants : java.util.Set.of("EMPTY"));
                return new CnNotificationReceipt(cursor, Math.max(1, envelope.skippedItems),
                        false, false, "none", "none", false, false, false);
            }
            if (envelope.skippedItems > 0)
                ServiceEventLog.recordEnvelopeSkipped(context, envelope.skippedVariants);
            var ordered = new java.util.TreeMap<Integer, McsPushEnvelope.Push>();
            int previous = -1;
            boolean duplicate = false, reordered = false;
            for (int index = 0; index < envelope.messages.size(); index++) {
                var push = envelope.messages.get(index);
                rejectedSequence = push.sequence;
                if (push.sequence == Integer.MAX_VALUE)
                    throw new ProtocolException("NOTIFICATION_SEQUENCE_RANGE");
                var existing = ordered.putIfAbsent(push.sequence, push);
                if (existing != null) {
                    boolean same = existing.hasSupportMcsVersion == push.hasSupportMcsVersion
                            && existing.supportMcsVersion == push.supportMcsVersion
                            && fingerprint(existing).equals(fingerprint(push));
                    if (!same || !duplicate)
                        ServiceEventLog.recordBatchOrder(context, envelope.messages.size(), index,
                                previous, push.sequence, cursor, same ? "DUPLICATE" : "CONFLICT");
                    if (!same) throw new ProtocolException("NOTIFICATION_BATCH_CONFLICT");
                    duplicate = true;
                } else if (push.sequence < previous && !reordered) {
                    ServiceEventLog.recordBatchOrder(context, envelope.messages.size(), index,
                            previous, push.sequence, cursor, "OUT_OF_ORDER");
                    reordered = true;
                }
                previous = push.sequence;
            }
            int skipSequence = state.getInt("skip_sequence", -1);
            String skipFingerprint = state.getString("skip_fingerprint", "");
            String skipReason = state.getString("skip_reason", "");
            if (skipSequence >= 0 && (skipSequence <= cursor || ordered.firstKey() > skipSequence)) {
                commit(state, state.edit().remove("skip_sequence")
                        .remove("skip_fingerprint").remove("skip_reason"));
                skipSequence = -1;
                skipFingerprint = "";
            }
            var skipped = new java.util.HashSet<Integer>();
            var consumed = new java.util.HashMap<Integer, String>();
            int pendingSequence = state.getInt("pending_route_sequence", -1);
            boolean releaseMissing = false;
            // Validate the whole batch before posting any item or advancing durable progress.
            for (var push : ordered.values()) {
                rejectedSequence = push.sequence;
                rejectedApp = "";
                rejectedFingerprint = fingerprint(push);
                if (push.sequence < cursor) continue;
                if (push.sequence == cursor) {
                    String expected = state.getInt("fingerprint_version", 1) == 2 ? fingerprint(push)
                            : McsSessionMaterial.hex(MessageDigest.getInstance("SHA-256").digest(plaintext), false);
                    if (!expected.equals(state.getString("fingerprint", "")))
                        throw new ProtocolException("NOTIFICATION_CURSOR_CONFLICT");
                    continue;
                }
                if (pendingSequence > cursor && push.sequence > pendingSequence
                        && state.getInt("manual_release_sequence", -1) == pendingSequence) {
                    releaseMissing = true;
                    pendingSequence = -1;
                } else if (pendingSequence > cursor) {
                    if (push.sequence != pendingSequence) throw new ProtocolException("MESSAGE_PENDING_GAP");
                    if (!rejectedFingerprint.equals(state.getString("pending_route_fingerprint", "")))
                        throw new ProtocolException("MESSAGE_PENDING_CONFLICT");
                    pendingSequence = -1;
                }
                String consume = consumeReason(push);
                if (!consume.isEmpty()) {
                    if (push.sequence == state.getInt("pending_route_sequence", -1))
                        throw new ProtocolException("MESSAGE_PENDING_CONFLICT");
                    skipped.add(push.sequence);
                    consumed.put(push.sequence, consume);
                    continue;
                }
                try (var message = Decoded.read(context, push)) {
                    rejectedApp = message.app();
                    if (!message.targetMissing && message.data != null && push.sequence > cursor) {
                        boolean display = push.sequence == state.getInt("pending_route_sequence", -1)
                                ? "notification".equals(state.getString("pending_route", ""))
                                : McsMessageRouting.notification(context, message.data,
                                        McsMessageRouting.foreground(context, message.app()));
                        if (!display) SdkDataCallback.target(context, message.app());
                    }
                } catch (ProtocolException invalid) {
                    if (push.sequence != skipSequence || !rejectedFingerprint.equals(skipFingerprint)
                            || !isolatable(invalid.getMessage())
                            || !invalid.getMessage().equals(skipReason)
                            || push.sequence == state.getInt("pending_route_sequence", -1)) throw invalid;
                    skipped.add(push.sequence);
                }
            }
            boolean posted = false, dataDispatched = false;
            boolean postedByProvider = false, postedByNotifyMe = false;
            String ownerPackage = "none", deliveryMode = "none";
            for (var push : ordered.values()) {
                rejectedSequence = push.sequence;
                rejectedApp = "";
                rejectedFingerprint = fingerprint(push);
                if (skipped.contains(push.sequence) && push.sequence > cursor) {
                    var edit = state.edit().putInt("cursor", push.sequence)
                            .putString("fingerprint", rejectedFingerprint)
                            .putInt("fingerprint_version", 2);
                    if (push.sequence == skipSequence)
                        edit.remove("skip_sequence").remove("skip_fingerprint").remove("skip_reason");
                    if (releaseMissing) clearPending(edit);
                    commit(state, edit);
                    cursor = push.sequence;
                    String reason = consumed.get(push.sequence);
                    if (reason != null)
                        ServiceEventLog.recordPushSkipped(context, push.sequence, push.type, reason);
                    else ServiceEventLog.recordMessageIsolated(context, push.sequence, skipReason);
                    continue;
                }
                if (push.sequence <= cursor) {
                    duplicate = true;
                    continue;
                }
                NotificationPublisher.Result publication;
                boolean allowed = false;
                try (var message = Decoded.read(context, push)) {
                    String app = message.app(), mini = message.mini();
                    rejectedApp = app;
                    if (message.revoke != null) {
                        int cancelled = NotificationLedger.cancelRevoke(context, message.revoke);
                        var edit = state.edit().putInt("cursor", push.sequence)
                                .putString("fingerprint", fingerprint(push))
                                .putInt("fingerprint_version", 2);
                        clearPending(edit);
                        commit(state, edit);
                        ServiceEventLog.recordPushRevoke(context, app, push.sequence,
                                message.revoke.revokeType, message.revoke.level,
                                message.revoke.notifyId, cancelled);
                        cursor = push.sequence;
                        continue;
                    }
                    if (message.targetMissing) {
                        ClientRegistrationStore.markTargetMissing(context, app, mini);
                        var edit = state.edit().putInt("cursor", push.sequence)
                                .putString("fingerprint", fingerprint(push))
                                .putInt("fingerprint_version", 2);
                        clearPending(edit);
                        commit(state, edit);
                        ServiceEventLog.recordTargetUnavailable(context, app, push.sequence);
                        cursor = push.sequence;
                        continue;
                    }
                    String route = message.data == null ? "notification" : McsMessageRouting.notification(context,
                            message.data, McsMessageRouting.foreground(context, app)) ? "notification" : "data";
                    int pending = releaseMissing ? -1 : state.getInt("pending_route_sequence", -1);
                    if (pending > cursor) {
                        if (pending != push.sequence) throw new ProtocolException("MESSAGE_PENDING_GAP");
                        route = state.getString("pending_route", "");
                        if (!java.util.Set.of("notification", "data").contains(route)
                                || route.equals("notification") && message.notification() == null)
                            throw new ProtocolException("MESSAGE_PENDING_ROUTE");
                    }
                    var notification = message.notification();
                    boolean display = route.equals("notification");
                    boolean distinct = display ? notification.distinctByContent : message.data.distinctByContent;
                    boolean filter = display && notification.filterMessagesContent;
                    String text = display ? notification.title + notification.content
                            : new String(message.data.content, java.nio.charset.StandardCharsets.UTF_8);
                    String contentKey = MessageContentDedup.key(app, mini, text);
                    distinct &= !text.isEmpty();
                    if (filter && contentKey.isEmpty()) contentKey = SdkRequest.hash(app + "\u0000" + mini + "\u0000");
                    var dedup = new MessageContentDedup(state);
                    boolean repeated = dedup.duplicate(contentKey, distinct, filter) || dedup.identifiers(app, mini, push);
                    duplicate |= repeated;
                    String tag = display ? notification.notificationTag() : "";
                    int id = display ? notification.notificationId(push.sequence) : 0;
                    String dataBody = message.data != null && ServiceEventLog.messageBodyEnabled(context)
                            ? new String(message.data.content, java.nio.charset.StandardCharsets.UTF_8) : "";
                    String registrationId = "";
                    try { registrationId = ClientRegistrationStore.registrationId(context, app, mini); }
                    catch (Exception ignored) { }
                    ServiceEventLog.recordPushReceived(context, new ServiceEventLog.ReceivedPush(
                            push.sequence, push.type, push.messageId, push.taskId, app, mini, route,
                            push.content.length,
                            message.data == null ? 0 : message.data.messageType,
                            display ? id : 0,
                            notification == null ? "" : notification.wireFields,
                            notification == null ? ""
                                    : PushNotificationClassification.from(notification).channelName,
                            notification == null ? ""
                                    : PushNotificationClassification.requestedChannel(notification),
                            notification == null ? 0 : notification.title.length(),
                            notification == null
                                    ? (message.data == null ? 0 : message.data.content.length)
                                    : notification.content.length(),
                            notification != null && !notification.logoUrl.isEmpty(),
                            notification != null && !notification.optionIconUrl.isEmpty(),
                            registrationId,
                            PushInputs.deviceId(context),
                            notification == null ? "" : notification.title,
                            notification == null ? dataBody : notification.content));
                    publication = new NotificationPublisher.Result("none", repeated ? "duplicate" : "suppressed");
                    NotificationImage.Result image = null;
                    NotificationImage.Result smallImage = null;
                    NotificationLedger.Dismissal dismissal = null;
                    if (!repeated) {
                        if (message.data != null && pending <= cursor) {
                            // Pin the branch before delivery; a retry must not transfer display ownership.
                            commit(state, state.edit().putInt("pending_route_sequence", push.sequence)
                                    .remove("manual_release_sequence")
                                    .putLong("pending_route_at", System.currentTimeMillis())
                                    .putString("pending_route_fingerprint", fingerprint(push)).putString("pending_route", route));
                        }
                        if (display) {
                            allowed = ClientPushPolicy.allows(context, app, mini, java.util.Calendar.getInstance());
                            if (allowed) {
                                ServiceEventLog.recordNotification(context, app, mini, id,
                                        PushNotificationClassification.requestedChannel(notification),
                                        PushNotificationClassification.from(notification).channelName, "pending");
                                var images = NotificationImage.pair(notification.logoUrl, notification.optionIconUrl);
                                image = images.large();
                                smallImage = images.small();
                                dismissal = NotificationLedger.dismissal(context, app, tag, id);
                                try {
                                    publication = post(context, notification, tag, id, image, smallImage,
                                            new NotificationClickContext(push.sequence, push.messageId), false, dismissal);
                                } catch (ProtocolException failure) {
                                    String reason = failure.getMessage();
                                    if (!(failure instanceof NotificationPublisher.Disabled)
                                            && !"NOTIFICATION_PERMISSION_REQUIRED".equals(reason)
                                            && !"NOTIFICATION_TARGET_MISSING".equals(reason)
                                            && !"NOTIFICATION_SLOT_PUBLISHER_UNAVAILABLE".equals(reason)) throw failure;
                                    allowed = false;
                                    ServiceEventLog.recordNotificationSuppressed(context, app, push.sequence, failure);
                                }
                            }
                        } else {
                            SdkDataCallback.deliver(context, push, message.data);
                            dataDispatched = true;
                            publication = new NotificationPublisher.Result("none", "sdk_data");
                        }
                    }
                    // Stable slots replace interrupted posts. Content hashes and the cursor commit before ACK.
                    var edit = state.edit().putInt("cursor", push.sequence).putString("fingerprint", fingerprint(push))
                            .putInt("fingerprint_version", 2)
                            .putString("notification_owner_package", publication.ownerPackage())
                            .putString("notification_delivery_mode", publication.mode());
                    clearPending(edit);
                    if (push.sequence == skipSequence)
                        edit.remove("skip_sequence").remove("skip_fingerprint").remove("skip_reason");
                    dedup.remember(contentKey, distinct && !repeated, filter && !repeated, edit);
                    if (!repeated) dedup.rememberIdentifiers(app, mini, push, edit);
                    if (image != null) edit.putBoolean("notification_has_logo", !notification.logoUrl.isEmpty())
                            .putString("notification_image_status", image.status())
                            .putString("notification_image_scope", notification.notificationTag())
                            .putString("notification_wire_fields", notification.wireFields)
                            .putBoolean("notification_has_option_icon", !notification.optionIconUrl.isEmpty())
                            .putString("notification_option_icon_status", smallImage.status())
                            .putString("notification_option_fields", notification.optionFields)
                            .putString("notification_option_image_types", notification.optionImageTypes);
                    if (allowed) NotificationLedger.append(context, edit, NotificationLedger.entry(app, mini, push.messageId,
                            tag, id, publication, dismissal));
                    commit(state, edit);
                    if (allowed && display && !repeated) {
                        try { forwarding.posted(context, app, notification.title, notification.content); }
                        catch (RuntimeException ignored) { /* Never block the original receipt on forwarding. */ }
                    }
                    ServiceEventLog.recordNotification(context, app, mini, id,
                            display ? PushNotificationClassification.requestedChannel(notification) : "data",
                            display ? PushNotificationClassification.from(notification).channelName : "数据消息",
                            publication.mode(), display ? notification.title : "",
                            display ? notification.content : "");
                    cursor = push.sequence;
                    posted |= allowed;
                    postedByProvider |= allowed && context.getPackageName().equals(publication.ownerPackage());
                    postedByNotifyMe |= allowed && SdkRegistrationResearch.CLIENT.equals(publication.ownerPackage());
                    ownerPackage = NotificationPublisher.merge(ownerPackage, publication.ownerPackage());
                    deliveryMode = NotificationPublisher.merge(deliveryMode, publication.mode());
                }
            }
            return new CnNotificationReceipt(cursor, envelope.skippedItems + skipped.size(),
                    posted, duplicate, ownerPackage, deliveryMode,
                    postedByProvider, postedByNotifyMe, dataDispatched);
        } catch (ProtocolException rejected) {
            if (rejected instanceof Rejected already) throw already;
            ServiceEventLog.recordPushRejected(context, rejectedApp, rejectedSequence, cursor,
                    rejected.getMessage());
            throw new Rejected(rejected.getMessage(), rejectedSequence, cursor,
                    rejectedApp, rejectedFingerprint);
        }
        }
    }

    private static boolean isolatable(String reason) {
        return reason != null && (reason.startsWith("PUSH_PROTO_") || switch (reason) {
            case "NOTIFICATION_DUPLICATE", "NOTIFICATION_REQUIRED_FIELD", "DATA_PROTO_DUPLICATE",
                    "DATA_PROTO_REQUIRED_FIELD", "DATA_PROTO_TYPE", "REVOKE_PROTO_DUPLICATE",
                    "DATA_EXTENSION_UNSUPPORTED", "NOTIFICATION_ROUTING_UNSUPPORTED",
                    "DATA_ROUTING_UNSUPPORTED", "DATA_CALLBACK_SERVICE_UNAVAILABLE" -> true;
            default -> false;
        });
    }

    private static void clearPending(android.content.SharedPreferences.Editor edit) {
        edit.remove("pending_route_sequence").remove("pending_route_at").remove("manual_release_sequence")
                .remove("pending_route_fingerprint").remove("pending_route");
    }

    static synchronized boolean allowMissingAfterReset(Context context, int blockedCursor, int rejected) {
        var state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
        int pending = state.getInt("pending_route_sequence", -1);
        if (blockedCursor != state.getInt("cursor", -1) || pending <= blockedCursor || rejected <= pending
                || state.getString("pending_route_fingerprint", "").isEmpty()
                || !java.util.Set.of("notification", "data").contains(state.getString("pending_route", "")))
            return false;
        commit(state, state.edit().putInt("manual_release_sequence", pending));
        return true;
    }

    static synchronized boolean requestSkip(Context context, int sequence, String fingerprint, String reason) {
        if (sequence < 0 || sequence == Integer.MAX_VALUE || fingerprint == null || fingerprint.isEmpty()
                || !isolatable(reason)) return false;
        var state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
        int cursor = state.getInt("cursor", -1);
        if (sequence <= cursor || state.getInt("pending_route_sequence", -1) == sequence
                || state.getInt("skip_sequence", -1) > cursor) return false;
        commit(state, state.edit()
                .putInt("skip_sequence", sequence)
                .putString("skip_fingerprint", fingerprint)
                .putString("skip_reason", reason));
        return true;
    }

    @android.annotation.SuppressLint("ApplySharedPref")
    static synchronized int resetQueue(Context context, int nextCursor) {
        int cursor = Math.max(-1, nextCursor);
        var state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
        var before = state.getAll();
        var edit = state.edit().clear();
        restoreValue(edit, before, NotificationLedger.KEY);
        restoreValue(edit, before, NotificationLedger.HISTORY_KEY);
        edit.putInt("cursor", cursor).putInt("fingerprint_version", 2);
        if (!edit.commit()) throw new IllegalStateException("MESSAGE_STATE_COMMIT");
        return cursor;
    }

    private static void restoreValue(android.content.SharedPreferences.Editor edit,
            java.util.Map<String, ?> values, String key) {
        Object value = values.get(key);
        if (value instanceof String text) edit.putString(key, text);
        else if (value instanceof Integer number) edit.putInt(key, number);
        else if (value instanceof Long number) edit.putLong(key, number);
        else if (value instanceof Boolean flag) edit.putBoolean(key, flag);
        else if (value instanceof Float number) edit.putFloat(key, number);
        else if (value instanceof java.util.Set<?> set) {
            var copy = new java.util.HashSet<String>();
            for (Object item : set) copy.add((String) item);
            edit.putStringSet(key, copy);
        }
    }

    // Sync persistence is intentional: state must survive a process exit before proceeding.
    @android.annotation.SuppressLint("ApplySharedPref")
    private static void commit(android.content.SharedPreferences state, android.content.SharedPreferences.Editor edit) {
        var before = state.getAll();
        if (edit.commit()) return;
        // Android can update its in-memory preferences even when disk commit fails.
        var restore = state.edit().clear();
        for (var field : before.entrySet()) {
            String name = field.getKey(); Object value = field.getValue();
            if (value instanceof String s) restore.putString(name, s);
            else if (value instanceof Integer n) restore.putInt(name, n);
            else if (value instanceof Long n) restore.putLong(name, n);
            else if (value instanceof Boolean b) restore.putBoolean(name, b);
            else if (value instanceof Float n) restore.putFloat(name, n);
            else if (value instanceof java.util.Set<?> set) {
                var copy = new java.util.HashSet<String>();
                for (Object item : set) copy.add((String) item);
                restore.putStringSet(name, copy);
            }
        }
        restore.commit();
        throw new IllegalStateException("MESSAGE_STATE_COMMIT");
    }

    private static final class Decoded implements AutoCloseable {
        McsNotificationMessage ordinary;
        McsDataMessage data;
        McsRevokeMessage revoke;
        boolean targetMissing;
        String app() {
            return revoke != null ? revoke.targetPackage()
                    : data == null ? ordinary.targetPackage() : data.targetPackage();
        }
        String mini() {
            return revoke != null ? revoke.miniPackage()
                    : data == null ? ordinary.miniPackage() : data.miniPackage();
        }
        McsNotificationMessage notification() {
            return revoke != null ? null : data == null ? ordinary : data.notification;
        }
        static Decoded read(Context c, McsPushEnvelope.Push push) throws Exception {
            var result = new Decoded();
            try {
                if ("1".equals(push.type)) result.ordinary = McsNotificationMessage.decode(push.content);
                else if ("6".equals(push.type)) result.revoke = McsRevokeMessage.decode(push.content);
                else if ("4".equals(push.type) || "21".equals(push.type)) {
                    result.data = McsDataMessage.decode(push.content);
                    if (result.data.specialPayload || result.data.keepAliveTtl > 0)
                        throw new ProtocolException("DATA_EXTENSION_UNSUPPORTED");
                } else throw new ProtocolException("NOTIFICATION_UNSUPPORTED_TYPE_" + typeCode(push.type));
                String app = result.app(), mini = result.mini();
                if (result.revoke != null) {
                    if (app.isEmpty()) throw new ProtocolException("REVOKE_TARGET");
                    return result;
                }
                var client = ClientRegistrationStore.state(c, app, mini);
                if (client.getBoolean("unregistered", false) || client.getBoolean("cloud_unregistration_confirmed", false))
                    throw new ProtocolException("NOTIFICATION_RECIPIENT_STATE");
                String registration;
                try { registration = ClientRegistrationStore.registrationId(c, app, mini); }
                catch (Exception missing) {
                    if (!SdkRegistrationResearch.CLIENT.equals(app) || !mini.isEmpty())
                        throw new ProtocolException("NOTIFICATION_RECIPIENT_STATE");
                    registration = c.getSharedPreferences("app_registration_state", 0).getString("registration_id", "");
                }
                if (result.data == null) result.ordinary.requireRecipient(result.ordinary.appPackage, registration);
                else {
                    var data = result.data;
                    if (registration.isEmpty() || (data.verifyRegistrationId || !data.registrationId.isEmpty())
                            && !registration.equals(data.registrationId)) throw new ProtocolException("DATA_RECIPIENT");
                    if (data.notification != null) {
                        if (!app.equals(data.notification.targetPackage()) || !mini.equals(data.notification.miniPackage()))
                            throw new ProtocolException("DATA_NOTIFICATION_RECIPIENT");
                        data.notification.requireRecipient(data.notification.appPackage, registration);
                    }
                }
                result.targetMissing = !ClientRegistrationStore.verifyInstalled(c, app, mini);
                if (!result.targetMissing) ClientRegistrationStore.clearTargetMissing(c, app, mini);
                return result;
            } catch (Exception failure) { result.close(); throw failure; }
        }
        @Override public void close() {
            if (ordinary != null) ordinary.close();
            if (data != null) data.close();
            if (revoke != null) revoke.close();
        }
    }

    static String fingerprint(McsPushEnvelope.Push push) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(push.sequence).array());
        for (String value : new String[]{push.messageId, push.taskId, push.type}) {
            byte[] bytes = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
            digest.update(bytes);
            Arrays.fill(bytes, (byte) 0);
        }
        digest.update(push.content);
        return McsSessionMaterial.hex(digest.digest(), false);
    }

    private static String consumeReason(McsPushEnvelope.Push push) {
        if (push.hasSupportMcsVersion && push.supportMcsVersion > BuildConfig.MCS_VERSION_CODE)
            return "VERSION_NOT_SUPPORTED";
        if (!java.util.Set.of("1", "4", "6", "21").contains(push.type))
            return "UNSUPPORTED_TYPE_" + typeCode(push.type);
        return "";
    }

    private static String typeCode(String type) {
        return type != null && type.matches("[0-9]{1,3}") ? type : "UNKNOWN";
    }

    static void post(Context context, String appPackage, String title, String content) throws ProtocolException {
        try (var message = new McsNotificationMessage()) {
            message.appPackage = appPackage; message.title = title; message.content = content;
            post(context, message, null);
        }
    }

    /** Compatibility overload retained for existing research fixtures. */
    static void post(Context context, String title, String content) throws ProtocolException {
        post(context, SdkRegistrationResearch.CLIENT, title, content);
    }

    static NotificationPublisher.Result post(Context context, McsNotificationMessage message, String tag)
            throws ProtocolException {
        return post(context, message, tag, 2);
    }

    static NotificationPublisher.Result post(Context context, McsNotificationMessage message, String tag, int id)
            throws ProtocolException {
        var images = NotificationImage.pair(message.logoUrl, message.optionIconUrl);
        return post(context, message, tag, id, images.large(), images.small());
    }

    static NotificationPublisher.Result post(Context context, McsNotificationMessage message, String tag, int id,
            NotificationImage.Result image) throws ProtocolException {
        return post(context, message, tag, id, image, new NotificationImage.Result(null, "absent"));
    }

    static NotificationPublisher.Result post(Context context, McsNotificationMessage message, String tag, int id,
            NotificationImage.Result image, NotificationImage.Result smallImage) throws ProtocolException {
        return post(context, message, tag, id, image, smallImage, null);
    }

    static NotificationPublisher.Result post(Context context, McsNotificationMessage message, String tag, int id,
            NotificationImage.Result image, NotificationImage.Result smallImage,
            NotificationClickContext click) throws ProtocolException {
        return post(context, message, tag, id, image, smallImage, click, false);
    }

    static NotificationPublisher.Result post(Context context, McsNotificationMessage message, String tag, int id,
            NotificationImage.Result image, NotificationImage.Result smallImage,
            NotificationClickContext click, boolean relay) throws ProtocolException {
        return post(context, message, tag, id, image, smallImage, click, relay, null);
    }

    private static NotificationPublisher.Result post(Context context, McsNotificationMessage message, String tag, int id,
            NotificationImage.Result image, NotificationImage.Result smallImage,
            NotificationClickContext click, boolean relay, NotificationLedger.Dismissal dismissal) throws ProtocolException {
        String appPackage = message.targetPackage(), title = message.title, content = message.content;
        android.content.pm.ApplicationInfo target;
        try {
            target = context.getPackageManager().getApplicationInfo(appPackage, 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            throw new ProtocolException("NOTIFICATION_TARGET_MISSING");
        }
        var classification = PushNotificationClassification.from(message);
        String channel = PushNotificationClassification.requestedChannel(message);
        String requested = !message.serviceChannelId.isEmpty() ? message.serviceChannelId
                : !message.classifyChannelId.isEmpty() ? message.classifyChannelId : message.channelId;
        boolean defaultChannel = requested.isEmpty() || requested.equals("Heytap PUSH") || requested.equals("OPPO PUSH") || requested.equals("OPPO Push");
        String localChannel = defaultChannel ? classification.channelId(appPackage)
                : classification.scope(NotificationPublisher.localPushChannel(appPackage, requested));
        // Custom wire channels use their exact managed local ID; preselecting a classification only prepares a different channel.
        ProviderPlatform.prepareNotificationChannel(context, appPackage,
                defaultChannel ? classification.channelId(appPackage) : localChannel,
                defaultChannel ? classification : PushNotificationClassification.NORMAL);
        var pending = NotificationClickIntent.create(context, message, tag, id, click, relay);
        final var glyph = NotificationGlyph.resolve(context, appPackage);
        final boolean replacedIcon = glyph.bitmap() != null;
        final android.graphics.drawable.Icon smallIcon = replacedIcon
                ? android.graphics.drawable.Icon.createWithBitmap(glyph.bitmap())
                : smallImage.bitmap() != null
                ? android.graphics.drawable.Icon.createWithBitmap(smallImage.bitmap())
                : NotificationGlyph.original(context, appPackage);
        ServiceEventLog.recordNotificationIcon(context, appPackage, glyph.source(), glyph.color());
        NotificationPublisher.Result previous;
        try { previous = tag == null ? null : NotificationLedger.slot(context, appPackage, message.miniPackage(), tag, id); }
        catch (Exception invalid) { throw new ProtocolException("NOTIFICATION_SLOT_STATE"); }
        var result = NotificationPublisher.post(context, appPackage, channel, classification.channelName, tag, id,
                (renderContext, selectedChannel) -> {
            Notification.Builder builder = new Notification.Builder(renderContext, selectedChannel);
            if (!appPackage.equals(renderContext.getPackageName())) {
                builder.setSubText(context.getPackageManager().getApplicationLabel(target));
            }
            builder.setSmallIcon(smallIcon);
            if (dismissal != null) builder.setDeleteIntent(dismissal.intent());
            if (image.bitmap() != null) builder.setLargeIcon(image.bitmap());
            if (glyph.color() != null) builder.setColor(glyph.color());
            return builder.setCategory(NotificationPublisher.PUSH_CATEGORY).setContentTitle(title).setContentText(content)
                    .setStyle(new Notification.BigTextStyle().bigText(content))
                    .setContentIntent(pending).setAutoCancel(true).build();
        }, localChannel, previous);
        NotificationIconPreview.rememberAsync(context, appPackage, smallImage);
        return result;
    }
}
