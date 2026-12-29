package com.coloros.mcs;

import android.content.Context;
import android.os.SystemClock;
import java.net.HttpURLConnection;
import java.net.Socket;

/** Shared connection: Activity experiments and the persistent foreground service use the same ACK path. */
final class CnSessionConnection {
    record MessageFailure(int sequence, int cursor, String reason, String app, String fingerprint,
            int channel, int type, int bytes, boolean aligned) {}
    record Outcome(boolean retryable, int pingResponses, String cancelReason,
            MessageFailure messageFailure) {}

    static final class Control {
        private Socket socket;
        private HttpURLConnection discovery;
        private String reason = "none";
        private volatile boolean pingRequested;
        void requestPing() { pingRequested = true; }
        boolean takePing() { boolean value = pingRequested; pingRequested = false; return value; }

        synchronized void check() throws java.io.InterruptedIOException {
            if (cancelled() || Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
        }
        synchronized void attach(Socket value) throws java.io.IOException {
            socket = value;
            if (cancelled()) { value.close(); check(); }
        }
        synchronized void attach(HttpURLConnection value) throws java.io.IOException {
            discovery = value;
            if (cancelled()) { value.disconnect(); check(); }
        }
        synchronized void clearDiscovery() { discovery = null; }
        synchronized void cancel(String cause) {
            if (!cause.equals("USER_STOP") && !cause.equals("NETWORK_CHANGED")
                    && !cause.equals("DEVICE_IDLE") && !cause.equals("SERVICE_DESTROYED"))
                throw new IllegalArgumentException();
            if (reason.equals("none")) reason = cause;
            if (socket != null) try { socket.close(); } catch (java.io.IOException ignored) {}
            if (discovery != null) discovery.disconnect();
        }
        synchronized boolean cancelled() { return !reason.equals("none"); }
        synchronized String reason() { return reason; }
        synchronized void detach() { socket = null; discovery = null; }
    }

    // Sync persistence is intentional: state must survive a process exit before proceeding.
    @android.annotation.SuppressLint("ApplySharedPref")
    static Outcome run(Context context, PreparedSession current,
            String reportName, Control control, boolean sustained) {
        String result = "CN_SESSION_FAILED", stage = "CN_HTTPDNS", failure = "none", routeFailure = "none";
        String controlFailure = "none", receiptFailure = "none";
        int discoveryStatus = 0, code = -1, selectedPort = 0, repeatedConnacks = -1, laterCode = -1, settled = -1;
        boolean connected = false, written = false, pingSent = false, pingReceived = false;
        int pingWrites = 0, pingResponses = 0, controlCount = 0;
        int ignoredChannelPublishes = 0, controlPublishAcks = 0;
        int publishChannel = -1, publishType = -1, publishLength = -1, publishCursor = -1;
        String failedPublish = "";
        boolean publishReceived = false;
        boolean decrypted = false, payloadInspected = false;
        int envelopeMessages = 0, skippedEnvelopeItems = 0, skippedMessages = 0;
        int dataMessages = 0, notificationMessages = 0;
        boolean recipientMatches = false, registrationMatches = false;
        boolean notificationPosted = false, duplicateSuppressed = false, ackWritten = false;
        boolean notificationPostedByProvider = false, notificationPostedByNotifyMe = false;
        String notificationOwner = "none", notificationDeliveryMode = "none";
        boolean sdkDataDispatched = false;
        boolean cursorAdvanced = false, cursorCommitted = false, ackWriteStarted = false;
        int pingResponsesAtPublish = -1;
        int cursorReplies = 0, cursorRequestsWithoutCursor = 0;
        boolean initialCursorKnown = false;
        MessageFailure messageFailure = null;
        String transportFailure = "none";
        long connackAt = -1, lastFrameAt = -1;
        var expired = new java.util.concurrent.atomic.AtomicBoolean();
        var connectivity = context.getSystemService(android.net.ConnectivityManager.class);
        var networkBefore = connectivity.getActiveNetwork();
        var capabilities = connectivity.getNetworkCapabilities(networkBefore);
        boolean wifi = capabilities != null && capabilities.hasTransport(
                android.net.NetworkCapabilities.TRANSPORT_WIFI);
        boolean vpn = capabilities != null && capabilities.hasTransport(
                android.net.NetworkCapabilities.TRANSPORT_VPN);
        boolean validated = capabilities != null && capabilities.hasCapability(
                android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        boolean retryable = false;
        var heartbeat = sustained ? new SmartHeartbeat(context, networkBefore, wifi) : null;
        var power = context.getSystemService(android.os.PowerManager.class);
        boolean intelligent = sustained && heartbeat.enabled();
        long heartbeatInterval = sustained ? heartbeat.interval() : CnSessionConfig.PING_INTERVAL_MS;
        long pingLateness = 0;
        long pingFlushedAt = 0, pingWriteMs = 0;
        String pingKind = "";
        String pingDetail = "";
        long started = SystemClock.elapsedRealtime();
        ServiceRegion region = ServiceRegion.current(context);
        var discovery = new PushDiscovery(context, region);
        try (current; var wakeup = sustained ? new SessionWakeup(context, null) : null) {
            control.check();
            if (sustained) wakeup.hold(10_000);
            if (!BuildConfig.RESEARCH_PROXY_HOST.isEmpty()) throw new IllegalStateException();
            stage = "OWN_CURSOR";
            int cursor = context.getSharedPreferences(CnNotificationReceipt.STATE, Context.MODE_PRIVATE).getInt("cursor", -1);
            if (cursor < -1) throw new IllegalStateException();
            initialCursorKnown = cursor >= 0;
            stage = "CN_HTTPDNS";
            java.util.List<java.net.InetSocketAddress> targets;
            try { targets = discovery.longTargets(control); }
            catch (org.json.JSONException | IllegalArgumentException invalid) {
                stage = "CN_LONG_ROUTE";
                throw invalid;
            } finally { discoveryStatus = discovery.status; }
            selectedPort = targets.get(0).getPort();
            stage = "TCP_CONNECT";
            try (Socket socket = connect(targets, control, Socket::new)) {
                socket.setSoTimeout(8000);
                // A peer sending bytes slowly must not keep this experiment alive indefinitely.
                var expiry = new java.util.Timer(true);
                expiry.schedule(new java.util.TimerTask() {
                    @Override public void run() {
                        expired.set(true);
                        try { socket.close(); } catch (java.io.IOException ignored) {}
                    }
                }, 240000L);
                try {
                connected = true;
                stage = "CONNECT_WRITE";
                written = true; // A failing/partial write also consumes the single attempt.
                socket.getOutputStream().write(current.frame);
                socket.getOutputStream().flush();
                stage = "CONNACK";
                code = McsSessionResponse.connAck(socket.getInputStream());
                if (sustained && code == 0) expiry.cancel();
                if (code == 0) discovery.accepted((java.net.InetSocketAddress) socket.getRemoteSocketAddress());
                else discovery.discardLong();
                long acknowledgedAt = SystemClock.elapsedRealtime();
                connackAt = lastFrameAt = acknowledgedAt - started;
                context.getSharedPreferences(reportName, Context.MODE_PRIVATE).edit()
                        .putString("stage", "CONNACK")
                        .putLong("connected_since_elapsed_ms", code == 0 ? acknowledgedAt : -1L)
                        .putBoolean("initial_cursor_known", initialCursorKnown)
                        .putBoolean("initial_connack_accepted", code == 0).commit();
                if (sustained) CnSessionService.recordConnection(
                        context, reportName, code == 0, System.currentTimeMillis());
                if (code != 0) result = "CN_SESSION_REJECTED";
                else {
                    ServiceEventLog.record(context, "SESSION_CONNECTED");
                    NotificationIconCatalog.start(context);
                    long nextPing = SystemClock.elapsedRealtime() + 1500;
                    long lastActivity = SystemClock.elapsedRealtime();
                    boolean initialPing = true, learnPing = false;
                    long pingDeadline = 0;
                    int pingTarget = CnSessionConfig.PING_ROUNDS;
                    int controlsSincePing = 0;
                    while ((sustained || pingResponses < pingTarget)
                            && (sustained || controlCount < 32)) {
                        control.check();
                        if (controlsSincePing > 32) throw new java.net.ProtocolException("CONTROL_BURST");
                        long now = SystemClock.elapsedRealtime();
                        boolean outstanding = pingWrites != pingResponses;
                        if (sustained && !outstanding && !initialPing) {
                            intelligent = heartbeat.enabled();
                            heartbeatInterval = heartbeat.interval();
                            nextPing = lastActivity + heartbeatInterval;
                        }
                        boolean manualPing = !outstanding && control.takePing();
                        if (sustained && !initialPing && !outstanding && !manualPing && now < nextPing)
                            wakeup.schedule(nextPing, intelligent);
                        if (!outstanding && (now >= nextPing || manualPing)) {
                            if (sustained) wakeup.hold(10_000);
                            stage = "PING_WRITE";
                            pingLateness = manualPing ? 0 : Math.max(0, now - nextPing);
                            learnPing = intelligent && !initialPing && !manualPing && pingLateness < 20_000;
                            pingSent = true;
                            pingWrites++;
                            pingKind = manualPing ? "manual" : initialPing ? "initial" : "periodic";
                            long writeStarted = SystemClock.elapsedRealtime();
                            socket.getOutputStream().write(new byte[]{(byte) 0xc0, 0});
                            socket.getOutputStream().flush();
                            pingFlushedAt = SystemClock.elapsedRealtime();
                            now = pingFlushedAt;
                            pingWriteMs = pingFlushedAt - writeStarted;
                            pingDeadline = pingFlushedAt + 8000;
                            outstanding = true;
                        }
                        long deadline = outstanding ? pingDeadline : nextPing;
                        if (outstanding && now >= deadline) {
                            stage = "PING_RESPONSE";
                            boolean sameNetwork = networkBefore != null
                                    && networkBefore.equals(connectivity.getActiveNetwork());
                            pingDetail = "  ping=" + pingKind + "  intervalMs=" + heartbeatInterval
                                    + "  lateMs=" + pingLateness + "  writeMs=" + pingWriteMs
                                    + "  waitMs=" + (now - pingFlushedAt) + "  sameNet=" + sameNetwork
                                    + "  wifi=" + wifi + "  vpn=" + vpn + "  idle=" + power.isDeviceIdleMode()
                                    + "  smart=" + intelligent;
                            if (learnPing && !control.cancelled() && sameNetwork && now - deadline < 20_000)
                                heartbeat.timeout(System.currentTimeMillis());
                            throw new java.net.SocketTimeoutException();
                        }
                        socket.setSoTimeout((int) Math.max(1, Math.min(1000, deadline - now)));
                        stage = outstanding ? "PING_RESPONSE" : "OBSERVE_IDLE";
                        McsInboundFrame inbound;
                        try {
                            inbound = McsInboundFrame.read(socket.getInputStream(), CnSessionConfig.MAX_PAYLOAD,
                                    () -> socket.setSoTimeout(8000));
                        } catch (java.net.SocketTimeoutException partialFrame) {
                            stage = "FRAME_READ";
                            throw partialFrame;
                        }
                        try (inbound) {
                            if (inbound == null) continue;
                            lastActivity = SystemClock.elapsedRealtime();
                            lastFrameAt = SystemClock.elapsedRealtime() - started;
                            if (inbound.type == 3) {
                                if (McsDownlinkCodec.isCursorRequest(inbound.publish)) {
                                    stage = "CURSOR_REPLY";
                                    byte[] reply = McsDownlinkCodec.cursorReply(inbound.publish, cursor);
                                    if (reply != null) {
                                        socket.getOutputStream().write(reply);
                                        socket.getOutputStream().flush();
                                        cursorReplies++;
                                    } else {
                                        cursorRequestsWithoutCursor++;
                                        if (reserveCursorBootstrap(context, cursor, sustained)) {
                                            // A fresh -1 cursor cannot be ACKed; reconnect once to fetch the queued message.
                                            stage = "CURSOR_BOOTSTRAP_RECONNECT";
                                            result = "CN_SESSION_CURSOR_BOOTSTRAP_RECONNECT";
                                            retryable = true;
                                            return new Outcome(true, pingResponses, "none", null);
                                        }
                                    }
                                    controlCount++;
                                    controlsSincePing++;
                                    continue;
                                }
                                if (inbound.publish.channelId != 1) {
                                    ignoredChannelPublishes++;
                                    controlCount++;
                                    controlsSincePing++;
                                    continue;
                                }
                                if (inbound.publish.messageType == 1) {
                                    stage = "CONTROL_PUBLISH";
                                    if (cursor >= 0) {
                                        socket.getOutputStream().write(McsDownlinkCodec.pubAck(1, cursor));
                                        socket.getOutputStream().flush();
                                        controlPublishAcks++;
                                    }
                                    controlCount++;
                                    controlsSincePing++;
                                    continue;
                                }
                                publishReceived = true;
                                publishChannel = inbound.publish.channelId;
                                publishType = inbound.publish.messageType;
                                publishLength = inbound.publish.payload.length;
                                publishCursor = cursor;
                                result = "CN_SESSION_PUBLISH_OBSERVED";
                                stage = "PUBLISH_DECRYPT";
                                payloadInspected = true;
                                McsDownlinkInspection inspection;
                                try {
                                    inspection = McsDownlinkInspection.inspect(current.key, inbound.publish.payload,
                                            SdkRegistrationResearch.CLIENT,
                                            context.getSharedPreferences("app_registration_state", Context.MODE_PRIVATE)
                                                    .getString("registration_id", ""));
                                } catch (Exception invalid) {
                                    failedPublish = failureFingerprint(publishType, inbound.publish.payload);
                                    throw invalid;
                                }
                                decrypted = true;
                                envelopeMessages = inspection.messages;
                                skippedEnvelopeItems = inspection.skippedVariants;
                                dataMessages = inspection.dataMessages;
                                notificationMessages = inspection.notificationMessages;
                                recipientMatches = inspection.recipientMatches;
                                registrationMatches = inspection.registrationMatches;
                                result = "CN_SESSION_PUBLISH_DECODED";
                                stage = "NOTIFICATION_VALIDATE_RENDER_COMMIT";
                                var receipt = CnNotificationReceipt.receive(context, current.key,
                                        inbound.publish.payload, cursor);
                                skippedMessages += receipt.skipped;
                                notificationPosted |= receipt.posted;
                                sdkDataDispatched |= receipt.dataDispatched;
                                notificationPostedByProvider |= receipt.postedByProvider;
                                notificationPostedByNotifyMe |= receipt.postedByNotifyMe;
                                notificationOwner = NotificationPublisher.merge(notificationOwner, receipt.ownerPackage);
                                notificationDeliveryMode = NotificationPublisher.merge(notificationDeliveryMode, receipt.deliveryMode);
                                duplicateSuppressed |= receipt.duplicate;
                                cursorAdvanced |= receipt.cursor != cursor;
                                if (sustained && receipt.cursor > cursor
                                        && context.getSharedPreferences(CnSessionService.STATE, Context.MODE_PRIVATE)
                                                .contains("message_failure_count"))
                                    CnSessionService.clearMessageFailure(context);
                                cursor = receipt.cursor;
                                cursorCommitted = true;
                                recipientMatches = registrationMatches = true;
                                if (cursor >= 0) {
                                    stage = "PUBLISH_ACK_WRITE";
                                    ackWriteStarted = true;
                                    socket.getOutputStream().write(McsDownlinkCodec.pubAck(publishChannel, cursor));
                                    socket.getOutputStream().flush();
                                    ackWritten = true;
                                    result = receipt.dataDispatched && !receipt.posted ? "CN_SESSION_DATA_ACK_WRITTEN"
                                            : "CN_SESSION_NOTIFICATION_ACK_WRITTEN";
                                } else {
                                    stage = "PUBLISH_ACK_DEFERRED";
                                    result = "CN_SESSION_PUBLISH_WITHOUT_CURSOR";
                                }
                                pingResponsesAtPublish = pingResponses;
                                pingTarget = pingResponses + 1;
                                context.getSharedPreferences(reportName, Context.MODE_PRIVATE).edit()
                                        .putString("stage", stage)
                                        .putBoolean("publish_received", true)
                                        .putBoolean("notification_posted", notificationPosted)
                                        .putBoolean("sdk_data_dispatched", sdkDataDispatched)
                                        .putBoolean("notification_posted_by_research_apk", notificationPostedByProvider)
                                        .putBoolean("notification_posted_by_notifyme", notificationPostedByNotifyMe)
                                        .putBoolean("cursor_committed", true)
                                        .putBoolean("publish_ack_written", true)
                                        .putString("notification_owner_package", notificationOwner)
                                        .putString("notification_delivery_mode", notificationDeliveryMode).commit();
                                continue;
                            }
                            controlCount++;
                            controlsSincePing++;
                            if (inbound.type == 2 && inbound.code != 0)
                                throw new McsSessionResponse.Refused(inbound.code);
                            if (inbound.type == 13) {
                                if (!outstanding) throw new java.net.ProtocolException("UNSOLICITED_PINGRESP");
                                pingResponses++;
                                if (sustained) wakeup.release();
                                initialPing = false;
                                PushMigration.connected(context);
                                ServiceEventLog.record(context, "SESSION_HEARTBEAT");
                                controlsSincePing = 0;
                                pingReceived = true;
                                context.getSharedPreferences(reportName, Context.MODE_PRIVATE).edit()
                                        .putInt("ping_responses", pingResponses)
                                        .putLong("last_ping_response_elapsed_ms", lastActivity)
                                        .putBoolean("cloud_session_accepted", true)
                                        .putBoolean("ping_response_received", true).commit();
                                nextPing = SystemClock.elapsedRealtime() + CnSessionConfig.PING_INTERVAL_MS;
                            }
                        }
                    }
                    if (!sustained && !publishReceived) {
                        if (pingResponses != CnSessionConfig.PING_ROUNDS)
                            throw new java.net.ProtocolException("OBSERVE_CONTROL_LIMIT");
                        result = "CN_SESSION_MULTIPLE_PINGS_CONFIRMED";
                    }
                }
                } finally { expiry.cancel(); }
            }
        } catch (Exception | LinkageError e) {
            if (!control.cancelled() && code < 0 && selectedPort != 0) discovery.discardLong();
            retryable = retryable(e, discoveryStatus, expired.get());
            if (control.cancelled()) {
                result = "CN_SESSION_CANCELLED";
                retryable = false;
                messageFailure = null;
            }
            transportFailure = SessionFailure.category(e);
            Throwable cause = e;
            for (int i = 0; i < 6 && cause.getCause() != null; i++) cause = cause.getCause();
            failure = cause.getClass().getSimpleName();
            if (cause instanceof McsSessionResponse.Refused refusal) laterCode = refusal.code;
            if ("CN_LONG_ROUTE".equals(stage) && java.util.Arrays.asList(
                    "LONG_ROUTE_COUNT", "LONG_ROUTE_PORT", "LONG_ROUTE_ADDRESS").contains(cause.getMessage()))
                routeFailure = cause.getMessage();
            if (cause instanceof java.net.ProtocolException && cause.getMessage() != null
                    && (java.util.Arrays.asList("CONNACK_HEADER_FLAGS", "CONNACK_LENGTH",
                    "CONNACK_CODE", "PINGRESP_HEADER_FLAGS", "PINGRESP_LENGTH",
                    "PING_REPEATED_CONNACK_REFUSED", "PING_CONTROL_LIMIT",
                    "SETTLE_CONNACK_REFUSED", "SETTLE_CONTROL_LIMIT")
                    .contains(cause.getMessage()) || cause.getMessage().matches(
                    "(CONNACK|PINGRESP)_TYPE_([0-9]|1[0-5])")))
                controlFailure = cause.getMessage();
            receiptFailure = protocolFailureCode(e, stage);
            if (!control.cancelled()) {
                if (cause instanceof CnNotificationReceipt.Rejected rejected) {
                    String reason = rejected.getMessage() == null ? "MESSAGE_REJECTED" : rejected.getMessage();
                    messageFailure = new MessageFailure(rejected.sequence, rejected.cursor, reason,
                            rejected.app, rejected.fingerprint, publishChannel, publishType, publishLength,
                            publishLength >= 0 && publishLength % 16 == 0);
                    retryable = true;
                } else if (publishReceived && "PUBLISH_DECRYPT".equals(stage)) {
                    String reason = protocolFailureCode(cause, stage);
                    messageFailure = new MessageFailure(-1, publishCursor, reason, "", failedPublish,
                            publishChannel, publishType, publishLength,
                            publishLength >= 0 && publishLength % 16 == 0);
                    retryable = true;
                }
            }
        } finally {
            control.detach();
            if (!"none".equals(failure)) {
                String detail = publishReceived && "PUBLISH_DECRYPT".equals(stage)
                        ? publishFrameDetail(publishChannel, publishType, publishLength, publishCursor) : pingDetail;
                ServiceEventLog.recordConnectionFailure(context, stage,
                        !"none".equals(controlFailure) ? controlFailure
                                : !"none".equals(routeFailure) ? routeFailure
                                : !"none".equals(receiptFailure) ? receiptFailure
                                : !"UNCLASSIFIED".equals(transportFailure) ? transportFailure : result,
                        failure, discoveryStatus, laterCode >= 0 ? laterCode : code, detail);
            }
            context.getSharedPreferences(reportName, Context.MODE_PRIVATE).edit().clear()
                    .putString("profile", "INDEPENDENT_JCA_RUNTIME_INPUTS")
                    .putString("service_region", region.code)
                    .putBoolean("service_owned", sustained)
                    .putString("cancel_reason", control.reason())
                    .putBoolean("retryable_transport_failure", retryable)
                    .putString("result", result).putString("stage", stage).putString("failure_class", failure)
                    .putString("control_failure", controlFailure)
                    .putString("receipt_failure", receiptFailure)
                    .putString("transport_failure", transportFailure)
                    .putLong("connack_elapsed_ms", connackAt).putLong("last_frame_elapsed_ms", lastFrameAt)
                    .putBoolean("deadline_closed_socket", expired.get())
                    .putBoolean("network_wifi", wifi).putBoolean("network_vpn", vpn)
                    .putBoolean("network_validated", validated)
                    .putBoolean("active_network_unchanged", java.util.Objects.equals(
                            networkBefore, connectivity.getActiveNetwork()))
                    .putInt("repeated_connacks_before_ping_response", repeatedConnacks)
                    .putInt("later_connack_code", laterCode).putBoolean("initial_connack_accepted", code == 0)
                    .putString("route_failure", routeFailure).putInt("selected_port", selectedPort)
                    .putInt("requested_port", CnSessionConfig.REQUESTED_PORT)
                    .putInt("pre_ping_quiet_timeout_ms", 1500).putInt("pre_ping_repeated_connacks", settled)
                    .putInt("discovery_http_status", discoveryStatus).putBoolean("tcp_connected", connected)
                    .putBoolean("connect_write_started", written).putInt("connack_code", code)
                    .putBoolean("cloud_session_accepted", pingReceived)
                    .putBoolean("ping_write_started", pingSent)
                    .putBoolean("ping_response_received", pingReceived)
                    .putInt("ping_writes", pingWrites).putInt("ping_responses", pingResponses)
                    .putInt("ping_interval_ms", (int) heartbeatInterval)
                    .putLong("ping_lateness_ms", pingLateness)
                    .putString("heartbeat_policy", sustained ? (intelligent ? "MCS_WIFI" : "MCS_ORDINARY") : "RESEARCH_FIXED")
                    .putInt("target_ping_rounds", sustained ? 0 : CnSessionConfig.PING_ROUNDS)
                    .putInt("observation_control_frames", controlCount)
                    .putBoolean("publish_received", publishReceived)
                    .putInt("publish_channel_id", publishChannel).putInt("publish_message_type", publishType)
                    .putInt("publish_encrypted_payload_length", publishLength)
                    .putBoolean("publish_decrypted_and_decoded", decrypted)
                    .putInt("envelope_message_count", envelopeMessages)
                    .putInt("skipped_envelope_item_count", skippedEnvelopeItems)
                    .putInt("skipped_message_count", skippedMessages)
                    .putInt("ignored_downlink_channel_count", ignoredChannelPublishes)
                    .putInt("control_publish_ack_count", controlPublishAcks)
                    .putInt("data_message_count", dataMessages)
                    .putInt("notification_message_count", notificationMessages)
                    .putInt("cursor_sync_replies", cursorReplies)
                    .putInt("cursor_requests_without_known_cursor", cursorRequestsWithoutCursor)
                    .putBoolean("initial_cursor_known", initialCursorKnown)
                    .putBoolean("cursor_advanced", cursorAdvanced)
                    .putBoolean("cursor_committed", cursorCommitted)
                    .putBoolean("notification_posted", notificationPosted)
                    .putBoolean("notification_posted_by_research_apk", notificationPostedByProvider)
                    .putString("notification_owner_package", notificationOwner)
                    .putString("notification_delivery_mode", notificationDeliveryMode)
                    .putBoolean("notification_posted_by_notifyme", notificationPostedByNotifyMe)
                    .putBoolean("duplicate_notification_suppressed", duplicateSuppressed)
                    .putBoolean("post_ack_ping_response", ackWritten && pingResponses > pingResponsesAtPublish)
                    .putBoolean("recipient_matches", recipientMatches)
                    .putBoolean("registration_matches", registrationMatches)
                    .putBoolean("publish_ack_write_started", ackWriteStarted)
                    .putBoolean("publish_ack_written", ackWritten).putBoolean("publish_payload_persisted", false)
                    .putLong("duration_ms", SystemClock.elapsedRealtime() - started)
                    .putBoolean("cloud_registration_repeated", false).putBoolean("sdk_callback_sent", sdkDataDispatched)
                    .putBoolean("sdk_data_dispatched", sdkDataDispatched)
                    .putBoolean("test_message_sent_by_session", false)
                    .putBoolean("message_body_read", payloadInspected)
                    .putBoolean("message_body_exported_or_logged", false).commit();
        }
        return new Outcome(retryable, pingResponses, control.reason(), messageFailure);
    }

    static String failureFingerprint(int type, byte[] payload) throws java.security.NoSuchAlgorithmException {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(payload);
        return type + ":" + McsSessionMaterial.hex(digest, false);
    }

    static String protocolFailureCode(Throwable error, String stage) {
        if (error == null || (!"PUBLISH_DECRYPT".equals(stage)
                && !"NOTIFICATION_VALIDATE_RENDER_COMMIT".equals(stage))) return "none";
        Throwable cause = error;
        for (int i = 0; i < 6 && cause.getCause() != null; i++) cause = cause.getCause();
        String message = cause.getMessage();
        if (cause instanceof java.net.ProtocolException && message != null
                && message.matches("[A-Z][A-Z0-9_]{0,63}")) return message;
        return "PUBLISH_DECRYPT".equals(stage) ? "PUBLISH_DECRYPT_FAILED" : "none";
    }

    static String publishFrameDetail(int channel, int type, int bytes, int cursor) {
        return "  channel=" + channel + "  type=" + type + "  bytes=" + Math.max(0, bytes)
                + "  aligned=" + (bytes >= 0 && bytes % 16 == 0) + "  cursor=" + cursor;
    }

    static synchronized boolean reserveCursorBootstrap(Context context, int cursor, boolean sustained) {
        if (!sustained || cursor != -1) return false;
        var state = context.getSharedPreferences(CnSessionService.STATE, Context.MODE_PRIVATE);
        return !state.getBoolean("cursor_bootstrap_reconnect_used", false)
                && state.edit().putBoolean("cursor_bootstrap_reconnect_used", true).commit();
    }

    static Socket connect(java.util.List<java.net.InetSocketAddress> targets, Control control,
            java.util.function.Supplier<Socket> sockets)
            throws java.io.IOException {
        for (int index = 0; index < targets.size(); index++) {
            control.check();
            var socket = sockets.get();
            try {
                control.attach(socket);
                socket.connect(targets.get(index), 10000);
                control.check();
                return socket;
            } catch (java.io.IOException failed) {
                socket.close();
                if (index + 1 == targets.size()) throw failed;
            }
        }
        throw new java.io.IOException("LONG_ROUTE_COUNT");
    }

    static boolean retryable(Throwable error, int httpStatus, boolean leaseExpired) {
        if (error instanceof IllegalStateException && "MESSAGE_STATE_COMMIT".equals(error.getMessage()))
            return true;
        if (error instanceof java.net.ProtocolException) return false;
        if (!(error instanceof java.io.IOException) && !leaseExpired) return false;
        return httpStatus == 0 || httpStatus == 200 || httpStatus == 429 || httpStatus >= 500;
    }
}
