package dev.mooncat.mobile;

import android.content.Context;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Opt-in, direct-media integration for a provider the viewer is authorized to use. */
final class PhoneSourceProvider {
    private static final String PREFS = "mooncat_mobile_provider";
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final int MAX_SOURCES = 8;

    private PhoneSourceProvider() {}

    static String configured(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("manifest", "");
    }

    static void configure(Context context, String input) {
        String value = input.trim();
        if (!value.isEmpty()) {
            URI uri = safeHttps(value);
            if (uri == null || uri.getQuery() != null || !uri.getPath().endsWith("/manifest.json")) {
                throw new IllegalArgumentException("Use an HTTPS manifest.json URL without credentials or a query.");
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("manifest", value).apply();
    }

    static List<Uri> resolve(String manifest, String type, String videoId) throws IOException, JSONException {
        if (!("movie".equals(type) && videoId.matches("tt[0-9]{5,12}"))
                && !("series".equals(type) && videoId.matches("tt[0-9]{5,12}:[0-9]{1,3}:[0-9]{1,4}"))) {
            throw new IOException("Invalid title");
        }
        URI config = safeHttps(manifest);
        if (config == null || config.getQuery() != null || !config.getPath().endsWith("/manifest.json")) {
            throw new IOException("No source provider configured");
        }
        String endpoint = manifest.substring(0, manifest.length() - "manifest.json".length())
                + "stream/" + type + "/" + videoId + ".json";
        HttpsURLConnection request = (HttpsURLConnection) new URL(endpoint).openConnection();
        request.setConnectTimeout(2500);
        request.setReadTimeout(4000);
        request.setInstanceFollowRedirects(false);
        request.setRequestProperty("Accept", "application/json");
        try {
            if (request.getResponseCode() != 200) throw new IOException("Provider unavailable");
            try (InputStream stream = request.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = stream.read(buffer)) != -1) {
                    if (bytes.size() + count > MAX_RESPONSE_BYTES) throw new IOException("Provider response too large");
                    bytes.write(buffer, 0, count);
                }
                JSONArray values = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8)).optJSONArray("streams");
                List<Uri> fullHd = new ArrayList<>(), others = new ArrayList<>();
                if (values != null) for (int i = 0; i < Math.min(values.length(), 250); i++) {
                    JSONObject item = values.optJSONObject(i);
                    if (item == null || item.has("drm") || item.has("licenseUrl")) continue;
                    JSONObject hints = item.optJSONObject("behaviorHints");
                    if (hints != null && (hints.optBoolean("notWebReady")
                            || hints.has("proxyHeaders"))) continue;
                    URI media = safeHttps(item.optString("url"));
                    if (media == null) continue;
                    String label = (item.optString("name") + " " + item.optString("title")
                            + " " + item.optString("description")).toLowerCase(Locale.ROOT);
                    if (label.matches("(?s).*(\\b(?:2160p|4320p|4k|8k|camrip|telesync)\\b).*")) continue;
                    List<Uri> list = label.contains("1080p") ? fullHd : others;
                    Uri candidate = Uri.parse(media.toASCIIString());
                    if (list.size() < MAX_SOURCES && !list.contains(candidate)) list.add(candidate);
                }
                for (Uri fallback : others) {
                    if (fullHd.size() == MAX_SOURCES) break;
                    if (!fullHd.contains(fallback)) fullHd.add(fallback);
                }
                return fullHd;
            }
        } finally {
            request.disconnect();
        }
    }

    static URI safeHttps(String value) {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getUserInfo() != null
                    || uri.getFragment() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                    || !host.contains(".") || host.matches("[0-9.]+")
                    || host.toLowerCase(Locale.ROOT).matches(".*\\.(?:local|localhost|internal)")) return null;
            return uri;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
