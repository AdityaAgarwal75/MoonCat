package dev.mooncat.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.graphics.Color;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.VideoView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Open a video or HTTPS stream from a source the viewer is authorized to use. */
public final class PersonalVideoActivity extends Activity {
    private static final int PICK_VIDEO = 81, PICK_CAPTIONS = 82;
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private List<CaptionSearch.Cue> captions = Collections.emptyList();
    private VideoView video;
    private TextView status;
    private boolean haveMedia;
    private boolean prepared;
    private int captionGeneration;
    private int sourceGeneration;
    private List<Uri> remaining = Collections.emptyList();

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(16), dp(18), dp(20));
        page.setBackgroundColor(Color.rgb(8, 12, 28));
        scroll.setFillViewport(true);
        scroll.addView(page);
        setContentView(scroll);
        TextView title = new TextView(this);
        String titleLabel = getIntent().getStringExtra("title");
        title.setText(titleLabel == null || titleLabel.isEmpty() ? "Watch on this phone" : titleLabel);
        title.setTextSize(24);
        title.setTextColor(Color.WHITE);
        page.addView(title);
        status = new TextView(this);
        status.setTextColor(Color.rgb(205, 200, 232));
        status.setText("Choose a video file or open a direct HTTPS media URL.");
        page.addView(status);
        video = new VideoView(this);
        video.setMediaController(new MediaController(this));
        page.addView(video, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220)));
        video.setOnErrorListener((player, what, extra) -> {
            prepared = false;
            if (!remaining.isEmpty()) playNext(); else status.setText("This video could not play. Check the link or choose another file.");
            return true;
        });
        video.setOnPreparedListener(player -> {
            prepared = true;
            status.setText("Playing");
        });
        page.addView(button("Open video file", () -> pick(PICK_VIDEO, "video/*")));
        page.addView(button("Open HTTPS video", this::openUrlDialog));
        page.addView(button("Load captions (SRT or VTT)", () -> pick(PICK_CAPTIONS, "*/*")));
        page.addView(button("Find a word in captions", this::searchCaptions));
        String movie = getIntent().getStringExtra("videoId");
        if (movie != null) {
            String kind = getIntent().getStringExtra("kind");
            page.addView(button("Continue on linked TV", () -> {
                String[] id = movie.split(":");
                Intent handoff = new Intent(this, PhoneLinkActivity.class)
                    .putExtra("imdb", id[0]).putExtra("kind", kind).putExtra("title", titleLabel)
                    .putExtra("positionMs", prepared ? video.getCurrentPosition() : 0);
                if (id.length == 3) {
                    handoff.putExtra("seasonPrefill", id[1]).putExtra("episodePrefill", id[2]);
                }
                startActivity(handoff);
            }));
            if (saved == null) findSources(kind, movie);
        }
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private Button button(String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setGravity(Gravity.CENTER);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void pick(int request, String mime) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType(mime);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(intent, request);
        } catch (android.content.ActivityNotFoundException absent) {
            status.setText("No file picker is available on this phone.");
        }
    }

    private void openUrlDialog() {
        EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://…");
        new AlertDialog.Builder(this).setTitle("Open a direct video URL").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Play", (dialog, which) -> {
                Uri uri = Uri.parse(input.getText().toString().trim());
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                        || uri.getHost().isEmpty() || uri.getUserInfo() != null) {
                    status.setText("Enter a valid HTTPS video URL without a username or password.");
                    return;
                }
                openChosen(uri);
            }).show();
    }

    private void findSources(String kind, String id) {
        String manifest = PhoneSourceProvider.configured(this);
        int generation = ++sourceGeneration;
        status.setText("Looking for a phone-playable source…");
        reader.execute(() -> {
            try {
                List<Uri> found = PhoneSourceProvider.resolve(manifest, kind, id);
                runOnUiThread(() -> {
                    if (isDestroyed() || generation != sourceGeneration) return;
                    remaining = new java.util.ArrayList<>(found);
                    if (remaining.isEmpty()) status.setText("The provider returned no direct phone-playable sources.");
                    else playNext();
                });
            } catch (Exception unavailable) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && generation == sourceGeneration) status.setText("Could not load phone sources from the configured provider.");
                });
            }
        });
    }

    private void playNext() {
        load(remaining.remove(0));
    }

    private void openChosen(Uri uri) {
        ++sourceGeneration;
        remaining = Collections.emptyList();
        load(uri);
    }

    private void load(Uri uri) {
        ++captionGeneration;
        captions = Collections.emptyList();
        prepared = false;
        haveMedia = true;
        status.setText("Opening video…");
        video.setVideoURI(uri);
        video.start();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) return;
        if (request == PICK_VIDEO) openChosen(uri);
        else if (request == PICK_CAPTIONS) {
            if (!haveMedia) {
                status.setText("Open a video before loading its caption file.");
                return;
            }
            final int generation = ++captionGeneration;
            captions = Collections.emptyList();
            status.setText("Reading captions…");
            reader.execute(() -> {
                try (InputStream source = getContentResolver().openInputStream(uri)) {
                    if (source == null) throw new IOException("No captions");
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = source.read(buffer)) != -1) {
                        if (bytes.size() + count > CaptionSearch.MAX_BYTES) throw new IOException("Caption file too large");
                        bytes.write(buffer, 0, count);
                    }
                    final List<CaptionSearch.Cue> parsed = CaptionSearch.parse(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                    runOnUiThread(() -> {
                        if (isDestroyed() || generation != captionGeneration) return;
                        captions = parsed;
                        status.setText(parsed.isEmpty() ? "No timed captions found." : parsed.size() + " caption cues ready to search.");
                    });
                } catch (IOException | RuntimeException ignored) {
                    runOnUiThread(() -> {
                        if (!isDestroyed() && generation == captionGeneration) status.setText("Could not read the caption file (up to 2 MB).");
                    });
                }
            });
        }
    }

    private void searchCaptions() {
        if (!prepared || captions.isEmpty()) {
            status.setText("Open a video and load its timed caption file first.");
            return;
        }
        EditText input = new EditText(this);
        new AlertDialog.Builder(this).setTitle("Find in captions").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Find", (dialog, which) -> {
                List<CaptionSearch.Cue> matches = CaptionSearch.find(captions, input.getText().toString());
                if (matches.isEmpty()) {
                    status.setText("No matching caption cues.");
                    return;
                }
                String[] rows = new String[matches.size()];
                for (int i = 0; i < rows.length; i++) {
                    CaptionSearch.Cue cue = matches.get(i);
                    int seconds = cue.startMs / 1000;
                    String line = cue.text.length() > 150 ? cue.text.substring(0, 150) + "…" : cue.text;
                    rows[i] = String.format(Locale.ROOT, "%d:%02d  %s", seconds / 60, seconds % 60, line);
                }
                new AlertDialog.Builder(this).setTitle("Jump to a caption")
                    .setItems(rows, (result, index) -> {
                        if (!prepared) return;
                        video.seekTo(matches.get(index).startMs);
                        video.start();
                    }).setNegativeButton("Close", null).show();
            }).show();
    }

    @Override protected void onPause() {
        if (video != null) video.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        reader.shutdownNow();
        if (video != null) video.stopPlayback();
        super.onDestroy();
    }
}
