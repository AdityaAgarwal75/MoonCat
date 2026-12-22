package dev.mooncat.mobile;

import android.net.Uri;
import java.io.IOException;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Collections;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Sends the existing authenticated MoonCat title command only to the pinned, QR-selected TV. */
final class PhoneTvLink {
    private static final String HEX = "0123456789abcdef";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> FIELDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList("host", "port", "key", "pin")));
    private final String host, key;
    private final byte[] pin;

    private PhoneTvLink(String host, String key, byte[] pin) {
        this.host = host;
        this.key = key;
        this.pin = pin;
    }

    static PhoneTvLink fromQr(String value) {
        if (value == null || value.length() > 256) throw new IllegalArgumentException("Invalid pairing code");
        Uri uri = Uri.parse(value.trim());
        if (!"mooncat".equals(uri.getScheme()) || !"pair".equals(uri.getEncodedAuthority())
                || uri.getFragment() != null || (uri.getPath() != null && !uri.getPath().isEmpty())
                || !FIELDS.equals(uri.getQueryParameterNames())) throw new IllegalArgumentException("Invalid pairing code");
        for (String field : FIELDS) {
            if (uri.getQueryParameters(field).size() != 1) throw new IllegalArgumentException("Invalid pairing code");
        }
        String host = uri.getQueryParameter("host");
        String key = uri.getQueryParameter("key");
        String pin = uri.getQueryParameter("pin");
        if (!privateIpv4(host) || !"57342".equals(uri.getQueryParameter("port"))
                || key == null || !key.matches("[a-f0-9]{64}") || pin == null || !pin.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Use a fresh secure pairing code from the TV");
        }
        byte[] digest = new byte[32];
        for (int i = 0; i < digest.length; i++) digest[i] = (byte) Integer.parseInt(pin.substring(2 * i, 2 * i + 2), 16);
        return new PhoneTvLink(host, key, digest);
    }

    static boolean privateIpv4(String host) {
        if (host == null || !host.matches("(?:0|[1-9]\\d{0,2})(?:\\.(?:0|[1-9]\\d{0,2})){3}")) return false;
        String[] cells = host.split("\\.");
        for (String cell : cells) if (Integer.parseInt(cell) > 255) return false;
        int first = Integer.parseInt(cells[0]), second = Integer.parseInt(cells[1]);
        return first == 10 || (first == 172 && second >= 16 && second <= 31) || (first == 192 && second == 168);
    }

    int pair() throws GeneralSecurityException, IOException { return send("/pair", "{}"); }
    int play(String body) throws GeneralSecurityException, IOException { return send("/play", body); }

    private int send(String path, String body) throws GeneralSecurityException, IOException {
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        if (payload.length > 4096) throw new IOException("Command too long");
        String time = Long.toString(System.currentTimeMillis() / 1000);
        byte[] nonceBytes = new byte[16];
        RANDOM.nextBytes(nonceBytes);
        String nonce = hex(nonceBytes);
        String signature = signature(key, path, time, nonce, body);
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, new TrustManager[]{new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
                throw new CertificateException("Unexpected client certificate");
            }
            @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("Missing TV identity");
                chain[0].checkValidity();
                try {
                    byte[] actual = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                    if (!MessageDigest.isEqual(pin, actual)) throw new CertificateException("TV identity does not match QR");
                } catch (GeneralSecurityException exception) {
                    throw new CertificateException("TV identity could not be verified", exception);
                }
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, null);
        HttpsURLConnection connection = (HttpsURLConnection) new URL("https", host, 57342, path).openConnection(Proxy.NO_PROXY);
        try {
            connection.setSSLSocketFactory(tls.getSocketFactory());
            // The specific private address and certificate are both authenticated by the QR pin.
            connection.setHostnameVerifier((name, session) -> host.equals(name));
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(2400);
            connection.setReadTimeout(3200);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(payload.length);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("X-MoonCat-Time", time);
            connection.setRequestProperty("X-MoonCat-Nonce", nonce);
            connection.setRequestProperty("X-MoonCat-Signature", signature);
            try (java.io.OutputStream out = connection.getOutputStream()) { out.write(payload); }
            return connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
    }

    static String signature(String key, String path, String time, String nonce, String body)
            throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return hex(mac.doFinal(("POST\n" + path + "\n" + time + "\n" + nonce + "\n" + body).getBytes(StandardCharsets.UTF_8)));
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(HEX.charAt((b & 255) >> 4)).append(HEX.charAt(b & 15));
        return out.toString();
    }
}
