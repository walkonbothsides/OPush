package com.coloros.mcs;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.Collections;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

final class PushHttp {
    static void configure(HttpURLConnection connection) {
        connection.setConnectTimeout(15000); connection.setReadTimeout(20000);
        connection.setInstanceFollowRedirects(false);
    }

    static HttpURLConnection postForm(
            URL endpoint,
            String hostHeader,
            String fallbackIp,
            byte[] body,
            GenericAppRegistration.ConnectionFactory opener,
            Runnable onWriteStarted) throws Exception {
        boolean[] writeStarted = {false};
        try {
            return sendPostForm(endpoint, hostHeader, null, body, opener, () -> {
                writeStarted[0] = true;
                if (onWriteStarted != null) onWriteStarted.run();
            });
        } catch (UnknownHostException primaryError) {
            if (writeStarted[0] || fallbackIp == null || fallbackIp.isEmpty()
                    || fallbackIp.equals(endpoint.getHost())
                    || !"https".equalsIgnoreCase(endpoint.getProtocol())) {
                throw primaryError;
            }
            URL ipEndpoint = new URL("https", fallbackIp, endpoint.getPort(), endpoint.getFile());
            return sendPostForm(ipEndpoint, hostHeader, endpoint.getHost(), body, opener, onWriteStarted);
        }
    }

    private static HttpURLConnection sendPostForm(
            URL endpoint,
            String hostHeader,
            String tlsHost,
            byte[] body,
            GenericAppRegistration.ConnectionFactory opener,
            Runnable onWriteStarted) throws Exception {
        HttpURLConnection connection = opener.open(endpoint);
        boolean keepOpen = false;
        try {
            configure(connection);
            if (tlsHost != null && connection instanceof HttpsURLConnection https) {
                configurePinnedTls(https, tlsHost);
            }
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Host", hostHeader);
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                if (onWriteStarted != null) onWriteStarted.run();
                output.write(body);
            }
            keepOpen = true;
            return connection;
        } finally {
            if (!keepOpen) connection.disconnect();
        }
    }

    private static void configurePinnedTls(HttpsURLConnection https, String tlsHost) {
        SSLSocketFactory base = HttpsURLConnection.getDefaultSSLSocketFactory();
        https.setSSLSocketFactory(new SniPinnedSocketFactory(base, tlsHost));
        HostnameVerifier defaultVerifier = HttpsURLConnection.getDefaultHostnameVerifier();
        https.setHostnameVerifier((ignoredHost, session) -> defaultVerifier.verify(tlsHost, session));
    }

    private static final class SniPinnedSocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;
        private final String tlsHost;

        SniPinnedSocketFactory(SSLSocketFactory delegate, String tlsHost) {
            this.delegate = delegate;
            this.tlsHost = tlsHost;
        }

        private Socket applySni(Socket socket) {
            if (socket instanceof SSLSocket ssl) {
                // 不设 endpointIdentificationAlgorithm("HTTPS")：Android 内置 OkHttp 会在 createSocket
                // 返回后调用 setHostname(fallbackIp) 覆盖 peerHost，导致 Conscrypt 误拿 IP 去校验 SAN；
                // 域名校验仍由 HttpsURLConnection 的 HostnameVerifier 对 tlsHost 严格执行。
                SSLParameters params = ssl.getSSLParameters();
                params.setServerNames(Collections.singletonList(new SNIHostName(tlsHost)));
                ssl.setSSLParameters(params);
            }
            return socket;
        }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }

        @Override
        public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            // s 已连向 fallbackIp，传入 tlsHost 不会再触发 DNS 解析
            return applySni(delegate.createSocket(s, tlsHost, port, autoClose));
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            return applySni(delegate.createSocket(host, port));
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort)
                throws IOException {
            return applySni(delegate.createSocket(host, port, localHost, localPort));
        }

        @Override
        public Socket createSocket(InetAddress host, int port) throws IOException {
            return applySni(delegate.createSocket(host, port));
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort)
                throws IOException {
            return applySni(delegate.createSocket(address, port, localAddress, localPort));
        }
    }

    static String read(InputStream input) throws java.io.IOException {
        try (input; var bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int n; (n = input.read(buffer)) != -1;) {
                if (bytes.size() + n > 1048576) throw new java.io.IOException("RESPONSE_SIZE");
                bytes.write(buffer, 0, n);
            }
            return bytes.toString(java.nio.charset.StandardCharsets.UTF_8.name());
        }
    }
}
