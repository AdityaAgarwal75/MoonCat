package dev.mooncat.mobile;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.graphics.Color;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** Phone UI for an explicit same-network TV connection. Pairing credentials live in memory only. */
public final class PhoneLinkActivity extends Activity {
    private static volatile PhoneTvLink connection;
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private TextView status;
    private boolean busy;
    private EditText code;
    private LinearLayout page;
    private String imdb, title, type;
    private int positionMs;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Intent intent = getIntent();
        imdb = intent.getStringExtra("imdb");
        title = intent.getStringExtra("title");
        type = intent.getStringExtra("kind");
        positionMs = Math.max(0, Math.min(86_400_000, intent.getIntExtra("positionMs", 0)));
        ScrollView scroll = new ScrollView(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(18), dp(20), dp(20));
        page.setBackgroundColor(Color.rgb(8, 12, 28));
        scroll.setFillViewport(true);
        scroll.addView(page);
        setContentView(scroll);

        boolean watchHere = intent.getBooleanExtra("watchHere", false);
        TextView header = text(watchHere ? "Watch on this phone" : "MoonCat on your TV", 24);
        page.addView(header);
        status = text(watchHere ? "Uses this phone's configured playback provider."
            : connection == null ? "Not linked" : "Linked for this phone session", 16);
        page.addView(status);
        if (!watchHere) {
        page.addView(text("Keep both devices on the same private Wi-Fi. In MoonCat TV settings, open Phone pairing. Scan the QR with your phone camera and open MoonCat, or paste the QR text below.", 16));

        code = new EditText(this);
        code.setSingleLine(true);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        code.setSaveEnabled(false);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            code.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        code.setHint("Paste the TV pairing code");
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getDataString() != null
                && intent.getDataString().length() <= 256) code.setText(intent.getDataString());
        page.addView(code, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(button("Confirm link to TV", this::pair));
        page.addView(button("Forget this TV", () -> {
            if (busy) return;
            connection = null;
            code.setText("");
            status.setText("Forgot the TV on this phone. You can also revoke it in TV settings.");
        }));

        }
        if (imdb != null && imdb.matches("tt[0-9]{5,12}") && ("movie".equals(type) || "series".equals(type))
                && title != null && title.length() <= 180 && !title.trim().isEmpty()
                && title.codePoints().noneMatch(Character::isISOControl)) {
            page.addView(text(title, 20));
            if ("movie".equals(type)) {
                page.addView(button(watchHere ? "Play on phone" : "Play on TV",
                    () -> { if (watchHere) watch(null, null); else play(null, null); }));
            } else {
                EditText season = number("Season number");
                EditText episode = number("Episode number");
                season.setText(intent.getStringExtra("seasonPrefill"));
                episode.setText(intent.getStringExtra("episodePrefill"));
                page.addView(season);
                page.addView(episode);
                page.addView(button(watchHere ? "Play episode on phone" : "Play episode on TV", () -> {
                    try {
                        int s = Integer.parseInt(season.getText().toString());
                        int e = Integer.parseInt(episode.getText().toString());
                        if (s < 0 || s > 999 || e < 0 || e > 9999) throw new NumberFormatException();
                        if (watchHere) watch(s, e); else play(s, e);
                    } catch (NumberFormatException invalid) {
                        status.setText("Enter a valid season and episode number.");
                    }
                }));
            }
        }
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView text(String label, int size) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(size);
        view.setTextColor(Color.WHITE);
        view.setPadding(0, dp(5), 0, dp(9));
        return view;
    }
    private Button button(String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setOnClickListener(view -> action.run());
        return button;
    }
    private EditText number(String label) {
        EditText input = new EditText(this);
        input.setHint(label);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        return input;
    }

    private void pair() {
        if (busy) return;
        final PhoneTvLink pending;
        try {
            pending = PhoneTvLink.fromQr(code.getText().toString());
        } catch (IllegalArgumentException invalid) {
            status.setText("Invalid or older QR code. Open Phone pairing on the updated MoonCat TV.");
            return;
        }
        code.setText("");
        busy = true;
        status.setText("Linking securely…");
        network.execute(() -> {
            try {
                int reply = pending.pair();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    if (reply == 200) connection = pending;
                    busy = false;
                    status.setText(reply == 200 ? "Linked for this phone session" :
                        "TV refused pairing. Reopen Phone pairing and scan its current QR.");
                });
            } catch (Exception unavailable) {
                finishRequest("Could not securely connect. Check Wi-Fi and scan a fresh TV QR.");
            }
        });
    }

    private void watch(Integer season, Integer episode) {
        String manifest = PhoneSourceProvider.configured(this);
        if (manifest.isEmpty()) {
            status.setText("Set an authorized HTTPS provider from Home → Playback provider first.");
            return;
        }
        String id = season != null && episode != null ? imdb + ":" + season + ":" + episode : imdb;
        startActivity(new Intent(this, PersonalVideoActivity.class)
            .putExtra("videoId", id).putExtra("kind", type).putExtra("title", title));
    }

    private void play(Integer season, Integer episode) {
        if (busy) return;
        final PhoneTvLink current = connection;
        if (current == null) {
            status.setText("Link the TV before sending a title.");
            return;
        }
        busy = true;
        status.setText("Sending title to MoonCat TV…");
        network.execute(() -> {
            try {
                JSONObject command = new JSONObject().put("contentId", imdb).put("type", type)
                    .put("title", title.trim()).put("positionMs", positionMs);
                String videoId = imdb;
                if (season != null && episode != null) {
                    command.put("season", season).put("episode", episode);
                    videoId = imdb + ":" + season + ":" + episode;
                }
                command.put("videoId", videoId);
                int reply = current.play(command.toString());
                String message = reply == 202 ? "TV accepted the title. It will look for an available source."
                    : reply == 401 ? "The TV no longer trusts this phone. Pair again on the TV."
                    : "The TV did not accept the title. Check that MoonCat is open on your TV.";
                finishRequest(message);
            } catch (Exception unavailable) {
                finishRequest("Could not reach the paired TV. Check MoonCat and your private Wi-Fi.");
            }
        });
    }

    private void finishRequest(String message) {
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            busy = false;
            status.setText(message);
        });
    }

    @Override protected void onDestroy() {
        network.shutdownNow();
        super.onDestroy();
    }
}
