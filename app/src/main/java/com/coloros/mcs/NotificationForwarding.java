package com.coloros.mcs;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** Opt-in, best-effort forwarding of OPush's own successfully delivered notifications. */
final class NotificationForwarding {
    private static final String PREF = "notification_forwarding";
    static final String NTFY_ID = "ntfy";
    static final String TELEGRAM_ID = "telegram";
    private static final String TELEGRAM_KEY_ALIAS = "opush.telegram.token.v1";
    private static final String KEY_ALIAS = "opush.ntfy.token.v1";
    private static final java.util.concurrent.locks.ReentrantLock CONFIG_LOCK = new java.util.concurrent.locks.ReentrantLock();
    private static final TokenVault VAULT = new KeystoreVault(KEY_ALIAS);
    private static final TokenVault TELEGRAM_VAULT = new KeystoreVault(TELEGRAM_KEY_ALIAS);
    private static Executor channelWorker(String id) {
        return new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32), action -> {
            var thread = new Thread(action, "opush-forwarding-" + id);
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    }

    // Register each provider with its own bounded queue; a slow, broken or full
    // provider must not delay the receipt or another provider.
    private static final java.util.List<Provider> PROVIDERS = java.util.List.of(
            new NtfyProvider(new NotificationForwarding(channelWorker(NTFY_ID),
                    NotificationForwarding::publish, VAULT)),
            new TelegramProvider(new TelegramEngine(channelWorker(TELEGRAM_ID),
                    NotificationForwarding::publishTelegram, TELEGRAM_VAULT)));

    record Channel(String id, String displayName, boolean enabled, boolean configured, String status) {}
    interface Provider {
        String id();
        Channel channel(Context context);
        void enqueue(Context context, String app, String title, String body);
    }
    private record NtfyProvider(NotificationForwarding engine) implements Provider {
        public String id() { return NTFY_ID; }
        public Channel channel(Context context) {
            var settings = settings(context);
            return new Channel(id(), "ntfy", settings.enabled(), settings.configured(),
                    !settings.configured() ? "未配置" : settings.enabled() ? "已开启" : "已关闭");
        }
        public void enqueue(Context context, String app, String title, String body) {
            engine.enqueue(context, app, title, body);
        }
    }

    private record TelegramProvider(TelegramEngine engine) implements Provider {
        public String id() { return TELEGRAM_ID; }
        public Channel channel(Context context) {
            var settings = telegramSettings(context);
            return new Channel(id(), "Telegram", settings.enabled(), settings.configured(),
                    !settings.configured() ? "未配置" : settings.enabled() ? "已开启" : "已关闭");
        }
        public void enqueue(Context context, String app, String title, String body) {
            engine.enqueue(context, app, title, body);
        }
    }

    record TelegramSettings(boolean enabled, String chatId, boolean hasToken,
            boolean configured, String status) {
        @Override public String toString() {
            return "TelegramSettings[enabled=" + enabled + ", configured=" + configured
                    + ", hasToken=" + hasToken + "]";
        }
    }
    private record TelegramConfig(boolean masterEnabled, String selected, String chatId,
            String sealed, long masterRevision, long channelRevision) {
        boolean configured() { return validTelegramChat(chatId) && !sealed.isEmpty(); }
        boolean active() { return masterEnabled && TELEGRAM_ID.equals(selected) && configured(); }
        @Override public String toString() { return "TelegramConfig[active=" + active() + "]"; }
    }
    interface TelegramTransport { boolean send(String token, String chatId, String title, String body)
            throws Exception; }
    record Settings(boolean enabled, String server, String topic, boolean hasToken,
            boolean configured, String status) {
        @Override public String toString() {
            return "Settings[enabled=" + enabled + ", configured=" + configured + ", hasToken=" + hasToken + "]";
        }
    }
    interface Sink { void posted(Context context, String app, String title, String body); }
    interface Transport { boolean send(String server, String topic, String token, String title, String body)
            throws Exception; }
    interface TokenVault {
        String seal(String token) throws Exception;
        String open(String ciphertext) throws Exception;
    }
    private record Config(boolean masterEnabled, String selected, String server,
            String topic, String sealed, long masterRevision, long channelRevision) {
        boolean active() {
            return masterEnabled && NTFY_ID.equals(selected) && validConfiguration(server, topic);
        }
        @Override public String toString() { return "Config[active=" + active() + "]"; }
    }
    interface ConnectionFactory {
        HttpsURLConnection open(java.net.URL url) throws Exception;
    }

    private final Executor worker;
    private final Transport transport;
    private final TokenVault vault;

    NotificationForwarding(Executor worker, Transport transport, TokenVault vault) {
        this.worker = worker;
        this.transport = transport;
        this.vault = vault;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    private static Config config(Context context) {
        var values = new java.util.HashMap<String, Object>(prefs(context).getAll());
        String server = (String) values.getOrDefault("server", "");
        String topic = (String) values.getOrDefault("topic", "");
        boolean master = Boolean.TRUE.equals(values.get("enabled"));
        String selected = (String) values.getOrDefault("selected_channel", NTFY_ID);
        if (!values.containsKey("selected_channel")) {
            // v20 used one switch; v21 required both switches. Never start
            // forwarding a legacy configuration whose channel was disabled.
            master = master && Boolean.TRUE.equals(values.getOrDefault("ntfy_enabled", master))
                    && validConfiguration(server, topic);
        }
        return new Config(master, selected, server, topic, (String) values.getOrDefault("token", ""),
                (Long) values.getOrDefault("revision", 0L),
                (Long) values.getOrDefault("ntfy_revision", 0L));
    }

    static Settings settings(Context context) {
        var c = config(context);
        String status = switch (prefs(context).getString("status", "")) {
            case "SENT" -> "已转发";
            case "FAILED" -> "转发失败";
            case "QUEUE_FULL" -> "队列已满";
            default -> "尚未转发";
        };
        return new Settings(c.active(), c.server(), c.topic(), !c.sealed().isEmpty(),
                validConfiguration(c.server(), c.topic()), status);
    }

    private static TelegramConfig telegramConfig(Context context) {
        var values = new java.util.HashMap<String, Object>(prefs(context).getAll());
        boolean master = Boolean.TRUE.equals(values.get("enabled"));
        if (!values.containsKey("selected_channel")) {
            master = master && Boolean.TRUE.equals(values.getOrDefault("ntfy_enabled", master))
                    && validConfiguration((String) values.getOrDefault("server", ""),
                            (String) values.getOrDefault("topic", ""));
        }
        return new TelegramConfig(master,
                (String) values.getOrDefault("selected_channel", NTFY_ID),
                (String) values.getOrDefault("telegram_chat", ""),
                (String) values.getOrDefault("telegram_token", ""),
                (Long) values.getOrDefault("revision", 0L),
                (Long) values.getOrDefault("telegram_revision", 0L));
    }

    static TelegramSettings telegramSettings(Context context) {
        var c = telegramConfig(context);
        String status = switch (prefs(context).getString("telegram_status", "")) {
            case "SENT" -> "已转发";
            case "FAILED" -> "转发失败";
            case "QUEUE_FULL" -> "队列已满";
            default -> "尚未转发";
        };
        return new TelegramSettings(c.active(), c.chatId(), !c.sealed().isEmpty(), c.configured(), status);
    }

    static boolean validTelegramChat(String raw) {
        if (raw == null) return false;
        if (raw.matches("@[A-Za-z0-9_]{5,32}")) return true;
        if (!raw.matches("-?[1-9][0-9]{0,18}")) return false;
        try {
            long value = Long.parseLong(raw);
            return value >= -4503599627370495L && value <= 4503599627370495L;
        } catch (NumberFormatException invalid) { return false; }
    }

    static boolean validTelegramToken(String token) {
        // Token is a URL path component of the fixed Bot API origin; never accept delimiters.
        return token != null && token.matches("[0-9]{1,20}:[A-Za-z0-9_-]{20,512}");
    }

    static void saveTelegram(Context context, String chat, String token, boolean clearToken) {
        saveTelegram(context, chat, token, clearToken, TELEGRAM_VAULT);
    }

    static void saveTelegram(Context context, String chat, String token, boolean clearToken,
            TokenVault vault) {
        chat = chat == null ? "" : chat.trim();
        token = token == null ? "" : token.trim();
        if (!validTelegramChat(chat))
            throw new IllegalArgumentException("请输入有效的 Chat ID 或 @频道用户名");
        if (!token.isEmpty() && !validTelegramToken(token))
            throw new IllegalArgumentException("Bot Token 格式不正确");
        CONFIG_LOCK.lock();
        try {
            var previous = telegramConfig(context);
            String sealed = clearToken ? "" : previous.sealed();
            if (!clearToken && !token.isEmpty()) {
                try { sealed = vault.seal(token); }
                catch (Exception failure) { throw new IllegalStateException("无法安全保存 Bot Token"); }
            }
            if (!clearToken && sealed.isEmpty()) throw new IllegalArgumentException("请填写 Bot Token");
            // A token is valid at the same fixed HTTPS API origin only. Changing a chat always
            // disables a selected Telegram provider, requiring the user to explicitly enable it.
            boolean selected = TELEGRAM_ID.equals(previous.selected());
            long revision = previous.masterRevision() + (selected ? 1 : 0);
            if (!prefs(context).edit().putString("selected_channel", previous.selected()).remove("ntfy_enabled")
                    .putBoolean("enabled", !selected && previous.masterEnabled()).putLong("revision", revision)
                    .putString("telegram_chat", chat).putString("telegram_token", sealed)
                    .remove("telegram_status").putLong("telegram_revision", previous.channelRevision() + 1).commit()) {
                prefs(context).edit().putBoolean("enabled", !selected && previous.masterEnabled())
                        .putString("selected_channel", previous.selected()).putLong("revision", revision)
                        .putString("telegram_chat", previous.chatId()).putString("telegram_token", previous.sealed())
                        .putLong("telegram_revision", previous.channelRevision() + 2).commit();
                throw new IllegalStateException("无法保存 Telegram 配置");
            }
        } finally { CONFIG_LOCK.unlock(); }
    }
    static String selectedChannel(Context context) {
        return config(context).selected();
    }

    private static Provider provider(String id, java.util.List<Provider> providers) {
        for (var provider : providers) if (provider.id().equals(id)) return provider;
        return null;
    }

    static boolean masterEnabled(Context context) {
        var c = config(context);
        var selected = provider(c.selected(), PROVIDERS);
        return c.masterEnabled() && selected != null && selected.channel(context).configured();
    }

    // Shared generation: a change of selection or global switch invalidates
    // pending sends for every provider, even if its own settings are unchanged.
    static long masterRevision(Context context) {
        return prefs(context).getLong("revision", 0L);
    }

    static java.util.List<Channel> channels(Context context) {
        var result = new java.util.ArrayList<Channel>();
        for (var provider : PROVIDERS) result.add(provider.channel(context));
        return java.util.List.copyOf(result);
    }

    static String status(Context context) {
        var selected = provider(selectedChannel(context), PROVIDERS);
        if (selected == null || !selected.channel(context).configured()) return "未配置";
        return masterEnabled(context) ? "已开启" : "已关闭";
    }

    static void selectChannel(Context context, String id) {
        selectChannel(context, id, PROVIDERS);
    }

    static void selectChannel(Context context, String id, java.util.List<Provider> providers) {
        if (provider(id, providers) == null) throw new IllegalArgumentException("未知通知转发渠道");
        CONFIG_LOCK.lock();
        try {
            var previous = config(context);
            boolean changed = !id.equals(previous.selected());
            if (!changed && prefs(context).contains("selected_channel")) return;
            if (!prefs(context).edit().putString("selected_channel", id).remove("ntfy_enabled")
                    .putBoolean("enabled", !changed && previous.masterEnabled())
                    .putLong("revision", previous.masterRevision() + (changed ? 1 : 0)).commit()) {
                prefs(context).edit().putString("selected_channel", previous.selected())
                        .putBoolean("enabled", false).putLong("revision", previous.masterRevision() + 2).commit();
                throw new IllegalStateException("无法保存转发渠道");
            }
        } finally { CONFIG_LOCK.unlock(); }
    }

    private static String canonicalServer(String raw) {
        try {
            var uri = new URI(raw.trim());
            int port = uri.getPort();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || (port != -1 && (port < 1 || port > 65535))
                    || !(uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath())))
                throw new IllegalArgumentException();
            return new URI("https", null, uri.getHost().toLowerCase(Locale.ROOT),
                    port == 443 ? -1 : port, "/", null, null).toASCIIString();
        } catch (Exception invalid) {
            throw new IllegalArgumentException("请输入 HTTPS 服务器根地址");
        }
    }

    static boolean validConfiguration(String server, String topic) {
        try {
            canonicalServer(server);
            return topic != null && topic.matches("[-_A-Za-z0-9]{1,64}");
        } catch (RuntimeException invalid) { return false; }
    }

    static void save(Context context, String server, String topic, String token, boolean clearToken) {
        save(context, server, topic, token, clearToken, VAULT);
    }

    static void save(Context context, String server, String topic, String token, boolean clearToken,
            TokenVault vault) {
        server = canonicalServer(server);
        topic = topic == null ? "" : topic.trim();
        if (!validConfiguration(server, topic)) throw new IllegalArgumentException("Topic 格式不正确");
        token = token == null ? "" : token.trim();
        if (!token.isEmpty() && !token.matches("[!-~]{1,512}"))
            throw new IllegalArgumentException("访问令牌格式不正确");
        CONFIG_LOCK.lock();
        try {
            var previous = config(context);
            String sealed = previous.server().equals(server) && !clearToken ? previous.sealed() : "";
            if (!clearToken && !token.isEmpty()) {
                try { sealed = vault.seal(token); }
                catch (Exception failure) { throw new IllegalStateException("无法安全保存访问令牌"); }
            }
            boolean selected = NTFY_ID.equals(previous.selected());
            long revision = previous.masterRevision() + (selected ? 1 : 0);
            if (!prefs(context).edit().putString("selected_channel", previous.selected()).remove("ntfy_enabled")
                    .putBoolean("enabled", !selected && previous.masterEnabled())
                    .putLong("revision", revision).putString("server", server)
                    .putString("topic", topic).putString("token", sealed).remove("status")
                    .putLong("ntfy_revision", previous.channelRevision() + 1).commit()) {
                // SharedPreferences may change memory even if its disk write fails.
                prefs(context).edit().putBoolean("enabled", !selected && previous.masterEnabled())
                        .putString("selected_channel", previous.selected()).putLong("revision", revision)
                        .putString("server", previous.server()).putString("topic", previous.topic())
                        .putString("token", previous.sealed())
                        .putLong("ntfy_revision", previous.channelRevision() + 2).commit();
                throw new IllegalStateException("无法保存通知转发设置");
            }
        } finally { CONFIG_LOCK.unlock(); }
    }

    static void setMasterEnabled(Context context, boolean enabled) {
        setMasterEnabled(context, enabled, PROVIDERS);
    }

    static void setMasterEnabled(Context context, boolean enabled, java.util.List<Provider> providers) {
        CONFIG_LOCK.lock();
        try {
            var previous = config(context);
            var selected = provider(previous.selected(), providers);
            if (enabled && (selected == null || !selected.channel(context).configured()))
                throw new IllegalArgumentException("请先保存当前渠道配置");
            if (!prefs(context).edit().putBoolean("enabled", enabled)
                    .putString("selected_channel", previous.selected()).remove("ntfy_enabled")
                    .putLong("revision", previous.masterRevision() + 1).commit()) {
                prefs(context).edit().putBoolean("enabled", false)
                        .putLong("revision", previous.masterRevision() + 2).commit();
                throw new IllegalStateException("无法保存通知转发状态");
            }
        } finally { CONFIG_LOCK.unlock(); }
    }

    // Compatibility for the original one-switch entry point.
    static void setEnabled(Context context, boolean enabled) { setMasterEnabled(context, enabled); }

    static void afterPosted(Context context, String app, String title, String body) {
        if ("release".equals(BuildConfig.BUILD_TYPE)) dispatch(context, app, title, body, PROVIDERS);
    }

    static void dispatch(Context context, String app, String title, String body,
            java.util.List<Provider> providers) {
        try {
            if (app == null || app.isEmpty() || app.equals(context.getPackageName())) return;
            var c = config(context);
            if (!c.masterEnabled()) return;
            var selected = provider(c.selected(), providers);
            if (selected != null && selected.channel(context).configured())
                selected.enqueue(context, app, title, body);
        } catch (RuntimeException ignored) {
            // The selected provider's failure neither affects receipt nor falls
            // back to another, potentially unrelated destination.
        }
    }

    void enqueue(Context context, String app, String title, String body) {
        try {
            if (app == null || app.isEmpty() || app.equals(context.getPackageName())
                    || "io.heckel.ntfy".equalsIgnoreCase(app)) return;
            var c = config(context);
            if (!c.active()) return;
            var application = context.getApplicationContext();
            String safeTitle = utf8(title, 256);
            String safeBody = utf8(body, 4096);
            try {
                worker.execute(() -> send(application, c, app, safeTitle, safeBody));
            } catch (RuntimeException rejected) {
                status(application, c, "QUEUE_FULL");
            }
        } catch (RuntimeException ignored) {
            // Forwarding must not affect successful delivery or its protocol ACK.
        }
    }

    private void send(Context context, Config expected, String app, String title, String body) {
        try {
            if (!current(context, expected)) return;
            String token = expected.sealed().isEmpty() ? "" : vault.open(expected.sealed());
            String label = app;
            try {
                var pm = context.getPackageManager();
                label = pm.getApplicationLabel(pm.getApplicationInfo(app, 0)).toString();
            } catch (Exception ignored) {}
            String prefix = utf8(label, 100);
            String finalTitle = utf8(title.isEmpty() ? prefix : "[" + prefix + "] " + title, 256);
            if (!current(context, expected)) return;
            boolean success = transport.send(expected.server(), expected.topic(), token, finalTitle, body);
            status(context, expected, success ? "SENT" : "FAILED");
        } catch (Exception failure) {
            status(context, expected, "FAILED");
        }
    }

    private static boolean current(Context context, Config expected) {
        var c = config(context);
        return c.active() && c.masterRevision() == expected.masterRevision()
                && c.channelRevision() == expected.channelRevision();
    }

    private static void status(Context context, Config expected, String status) {
        // Queue rejection runs on the receipt thread. A slow settings/token save
        // must never delay that receipt just to update best-effort status.
        if (!CONFIG_LOCK.tryLock()) return;
        try {
            if (current(context, expected)) prefs(context).edit().putString("status", status).apply();
        } catch (RuntimeException ignored) {
        } finally { CONFIG_LOCK.unlock(); }
    }

    static String utf8(String value, int limit) {
        if (value == null) return "";
        var out = new StringBuilder();
        int used = 0;
        for (int i = 0; i < value.length();) {
            int cp = value.codePointAt(i);
            int count = cp <= 0x7f ? 1 : cp <= 0x7ff ? 2 : cp <= 0xffff ? 3 : 4;
            if (used + count > limit) break;
            out.appendCodePoint(cp);
            used += count;
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    private static boolean publish(String server, String topic, String token, String title, String body)
            throws Exception {
        return publish(server, topic, token, title, body, url -> (HttpsURLConnection) url.openConnection());
    }

    static boolean publish(String server, String topic, String token, String title, String body,
            ConnectionFactory factory) throws Exception {
        byte[] payload = new JSONObject().put("topic", topic).put("title", title)
                .put("message", body).toString().getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection connection = factory.open(new URI(canonicalServer(server)).toURL());
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestMethod("POST");
            connection.setUseCaches(false);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (!token.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setFixedLengthStreamingMode(payload.length);
            try (var stream = connection.getOutputStream()) { stream.write(payload); }
            int result = connection.getResponseCode();
            return result >= 200 && result < 300;
        } finally { connection.disconnect(); }
    }

    static final class TelegramEngine {
        private final Executor worker;
        private final TelegramTransport transport;
        private final TokenVault vault;

        TelegramEngine(Executor worker, TelegramTransport transport, TokenVault vault) {
            this.worker = worker;
            this.transport = transport;
            this.vault = vault;
        }

        void enqueue(Context context, String app, String title, String body) {
            try {
                if (app == null || app.isEmpty() || app.equals(context.getPackageName())) return;
                // A notification produced by the Telegram destination itself must not create a loop.
                String pkg = app.toLowerCase(Locale.ROOT);
                if (pkg.equals("org.telegram.messenger") || pkg.startsWith("org.telegram.messenger.")
                        || pkg.equals("org.thunderdog.challegram")) return;
                var c = telegramConfig(context);
                if (!c.active()) return;
                var application = context.getApplicationContext();
                String safeTitle = utf8(title, 256);
                String safeBody = limitTelegramText(body, 4096);
                try { worker.execute(() -> send(application, c, app, safeTitle, safeBody)); }
                catch (RuntimeException rejected) { telegramStatus(application, c, "QUEUE_FULL"); }
            } catch (RuntimeException ignored) {}
        }

        private void send(Context context, TelegramConfig expected, String app, String title, String body) {
            try {
                if (!telegramCurrent(context, expected)) return;
                String token = vault.open(expected.sealed());
                if (!validTelegramToken(token)) { telegramStatus(context, expected, "FAILED"); return; }
                String label = app;
                try {
                    var pm = context.getPackageManager();
                    label = pm.getApplicationLabel(pm.getApplicationInfo(app, 0)).toString();
                } catch (Exception ignored) {}
                String prefix = utf8(label, 100);
                String finalTitle = utf8(title.isEmpty() ? prefix : "[" + prefix + "] " + title, 256);
                if (!telegramCurrent(context, expected)) return;
                boolean success = transport.send(token, expected.chatId(), finalTitle, body);
                telegramStatus(context, expected, success ? "SENT" : "FAILED");
            } catch (Exception failure) { telegramStatus(context, expected, "FAILED"); }
        }
    }

    private static boolean telegramCurrent(Context context, TelegramConfig expected) {
        var c = telegramConfig(context);
        return c.active() && c.masterRevision() == expected.masterRevision()
                && c.channelRevision() == expected.channelRevision();
    }

    private static void telegramStatus(Context context, TelegramConfig expected, String status) {
        if (!CONFIG_LOCK.tryLock()) return;
        try {
            if (telegramCurrent(context, expected))
                prefs(context).edit().putString("telegram_status", status).apply();
        } catch (RuntimeException ignored) {
        } finally { CONFIG_LOCK.unlock(); }
    }

    static String limitTelegramText(String value, int limit) {
        if (value == null || limit <= 0) return "";
        if (value.length() <= limit) return value;
        int end = limit;
        if (Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return value.substring(0, end);
    }

    private static boolean publishTelegram(String token, String chat, String title, String body)
            throws Exception {
        return publishTelegram(token, chat, title, body, url -> (HttpsURLConnection) url.openConnection());
    }

    static boolean publishTelegram(String token, String chat, String title, String body,
            ConnectionFactory factory) throws Exception {
        if (!validTelegramToken(token) || !validTelegramChat(chat))
            throw new IllegalArgumentException("Telegram 配置不正确");
        String text = limitTelegramText((title == null ? "" : title)
                + (body == null || body.isEmpty() ? "" : "\n" + body), 4096);
        if (text.isBlank()) return false;
        Object chatValue = chat.startsWith("@") ? chat : Long.valueOf(chat);
        byte[] payload = new JSONObject().put("chat_id", chatValue).put("text", text)
                .put("link_preview_options", new JSONObject().put("is_disabled", true))
                .toString().getBytes(StandardCharsets.UTF_8);
        // No URL supplied by the caller, no redirects, no retries and no credential/error logging.
        HttpsURLConnection connection = factory.open(new URI("https", "api.telegram.org",
                "/bot" + token + "/sendMessage", null).toURL());
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestMethod("POST");
            connection.setUseCaches(false);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setFixedLengthStreamingMode(payload.length);
            try (var stream = connection.getOutputStream()) { stream.write(payload); }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) return false;
            // Telegram also requires JSON ok=true. Never retain or log the echoed message.
            try (var stream = connection.getInputStream()) {
                var response = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int read; (read = stream.read(buffer)) != -1;) {
                    if (response.size() + read > 65536) return false;
                    response.write(buffer, 0, read);
                }
                try { return Boolean.TRUE.equals(new JSONObject(response.toString(StandardCharsets.UTF_8.name())).opt("ok")); }
                catch (org.json.JSONException invalid) { return false; }
            }
        } finally { connection.disconnect(); }
    }
    private static final class KeystoreVault implements TokenVault {
        private final String alias;
        KeystoreVault(String alias) { this.alias = alias; }
        private SecretKey key(boolean create) throws Exception {
            var store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            var key = store.getKey(alias, null);
            if (key instanceof SecretKey secret) return secret;
            if (!create) throw new IllegalStateException();
            var generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(alias,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build());
            return generator.generateKey();
        }

        public String seal(String token) throws Exception {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(true));
            return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(cipher.doFinal(token.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        }

        public String open(String ciphertext) throws Exception {
            String[] parts = ciphertext.split(":", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(false),
                    new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        }
    }
}
