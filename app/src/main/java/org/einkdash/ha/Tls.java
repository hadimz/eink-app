package org.einkdash.ha;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Android 4.2 supports TLS 1.1/1.2 but leaves them switched off; this turns them on.
 * Optionally (user opt-in) trusts any certificate, for a self-signed cert on the local network.
 */
final class Tls {
    private static SSLSocketFactory secure;
    private static SSLSocketFactory trustAll;

    private Tls() {}

    static void configure(HttpsURLConnection c, boolean insecure) {
        SSLSocketFactory f = factory(insecure);
        if (f != null) c.setSSLSocketFactory(f);
        if (insecure) c.setHostnameVerifier(TRUST_ANY_HOST);
    }

    static final HostnameVerifier TRUST_ANY_HOST = new HostnameVerifier() {
        public boolean verify(String hostname, SSLSession session) { return true; }
    };

    /** TLS 1.1/1.2-enabled factory; null if the platform refuses (then use the defaults). */
    static synchronized SSLSocketFactory factory(boolean insecure) {
        try {
            if (insecure) {
                if (trustAll == null) {
                    SSLContext ctx = SSLContext.getInstance("TLS");
                    ctx.init(null, new TrustManager[]{new X509TrustManager() {
                        public void checkClientTrusted(X509Certificate[] chain, String authType) {}
                        public void checkServerTrusted(X509Certificate[] chain, String authType) {}
                        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                    }}, new SecureRandom());
                    trustAll = new ModernTls(ctx.getSocketFactory());
                }
                return trustAll;
            }
            if (secure == null) {
                SSLContext ctx = SSLContext.getInstance("TLS");
                ctx.init(null, null, null);
                secure = new ModernTls(ctx.getSocketFactory());
            }
            return secure;
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    private static final class ModernTls extends SSLSocketFactory {
        private final SSLSocketFactory d;

        ModernTls(SSLSocketFactory delegate) { d = delegate; }

        private static Socket enable(Socket s) {
            if (s instanceof SSLSocket) {
                SSLSocket ssl = (SSLSocket) s;
                List<String> protos = new ArrayList<String>();
                for (String p : ssl.getSupportedProtocols()) {
                    if (p.startsWith("TLS")) protos.add(p);
                }
                if (!protos.isEmpty()) ssl.setEnabledProtocols(protos.toArray(new String[protos.size()]));
            }
            return s;
        }

        @Override public String[] getDefaultCipherSuites() { return d.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return d.getSupportedCipherSuites(); }

        @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return enable(d.createSocket(s, host, port, autoClose));
        }
        @Override public Socket createSocket(String host, int port) throws IOException {
            return enable(d.createSocket(host, port));
        }
        @Override public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            return enable(d.createSocket(host, port, localHost, localPort));
        }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException {
            return enable(d.createSocket(host, port));
        }
        @Override public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            return enable(d.createSocket(address, port, localAddress, localPort));
        }
    }
}
