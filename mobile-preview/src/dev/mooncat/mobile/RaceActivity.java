package dev.mooncat.mobile;

import android.content.Intent;
import android.os.SystemClock;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class RaceActivity extends MainActivity {
    private final ExecutorService coordinator = Executors.newSingleThreadExecutor();
    private final ExecutorService probes = Executors.newFixedThreadPool(3);
    private int generation;
    private boolean foreground;

    @Override protected void onResume() { super.onResume(); foreground = true; }
    @Override protected void onPause() { foreground = false; generation++; super.onPause(); }
    @Override protected void onDestroy() { coordinator.shutdownNow(); probes.shutdownNow(); super.onDestroy(); }

    @Override public void startActivityForResult(Intent intent, int request) {
        String raw = intent.getStringExtra("configuration");
        if (request != 30 || raw == null) { super.startActivityForResult(intent, request); return; }
        try {
            JSONObject config = new JSONObject(raw);
            if (!config.optBoolean("autoProbe")) { super.startActivityForResult(intent, request); return; }
            int id = ++generation;
            coordinator.execute(() -> {
                try { reorder(config); intent.putExtra("configuration", config.toString()); }
                catch (Exception ignored) { /* Keep the original ordered fallback list. */ }
                runOnUiThread(() -> {
                    if (id == generation && foreground && !isFinishing() && !isDestroyed())
                        super.startActivityForResult(intent, request);
                });
            });
        } catch (JSONException e) { super.startActivityForResult(intent, request); }
    }

    private void reorder(JSONObject config) throws Exception {
        JSONArray list = config.getJSONArray("streams");
        CompletionService<Integer> ready = new ExecutorCompletionService<>(probes);
        List<Future<Integer>> jobs = new ArrayList<>();
        for (int i = 0; i < list.length() && jobs.size() < 3; i++) {
            JSONObject stream = list.getJSONObject(i);
            final int index = i;
            if (stream.optString("url").startsWith("https://"))
                jobs.add(ready.submit(() -> sample(stream) ? index : -1));
        }
        long deadline = SystemClock.elapsedRealtime() + 1400;
        int best = -1;
        try {
            for (int count = 0; count < jobs.size(); count++) {
                Future<Integer> result = ready.poll(Math.max(0, deadline - SystemClock.elapsedRealtime()), TimeUnit.MILLISECONDS);
                if (result == null) break;
                int index = result.get();
                if (index < 0) continue;
                if (best < 0 || compare(list.getJSONObject(index),list.getJSONObject(best)) < 0) best = index;
                deadline = Math.min(deadline,SystemClock.elapsedRealtime()+250);
            }
        } finally { for (Future<?> job : jobs) job.cancel(true); }
        if (best <= 0) return;
        JSONArray reordered = new JSONArray().put(list.get(best));
        for (int i=0; i<list.length(); i++) if (i != best) reordered.put(list.get(i));
        config.put("streams",reordered);
    }

    private static int compare(JSONObject a, JSONObject b) {
        int language = Integer.compare(a.optInt("language",2),b.optInt("language",2));
        return language != 0 ? language : Integer.compare(a.optInt("resolution",2),b.optInt("resolution",2));
    }

    private static boolean sample(JSONObject stream) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(stream.getString("url"));
            if (!url.getProtocol().equals("https") || url.getUserInfo()!=null) return false;
            connection = (HttpURLConnection)url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(850);
            connection.setReadTimeout(850);
            JSONObject headers = stream.optJSONObject("headers");
            if (headers != null) for (Iterator<String> i=headers.keys(); i.hasNext();) {
                String key=i.next(), value=headers.getString(key);
                if (key.matches("(?i)accept|authorization|origin|referer|user-agent|x-[a-z0-9-]+") && !value.contains("\r") && !value.contains("\n"))
                    connection.setRequestProperty(key,value);
            }
            connection.setRequestProperty("Range","bytes=0-8191");
            int status = connection.getResponseCode();
            if (status != 200 && status != 206) return false;
            try (InputStream in=connection.getInputStream()) {
                byte[] prefix=new byte[512]; int size=0;
                while(size<prefix.length && !Thread.currentThread().isInterrupted()) {
                    int read=in.read(prefix,size,prefix.length-size);
                    if(read<=0) break;
                    size+=read;
                }
                if(size<8) return false;
                String magic=new String(prefix,0,size,java.nio.charset.StandardCharsets.ISO_8859_1);
                return magic.startsWith("#EXTM3U") || magic.startsWith("ftyp",4) ||
                    (prefix[0]==0x1a && prefix[1]==0x45 && (prefix[2]&255)==0xdf && (prefix[3]&255)==0xa3) ||
                    (size>188 && prefix[0]==0x47 && prefix[188]==0x47);
            }
        } catch (Exception ignored) { return false; }
        finally { if(connection!=null) connection.disconnect(); }
    }
}
