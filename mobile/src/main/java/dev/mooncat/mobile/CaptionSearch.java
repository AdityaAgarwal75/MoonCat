package dev.mooncat.mobile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A bounded index of SRT/WebVTT cues. No file or query is sent off device. */
final class CaptionSearch {
    static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_CUES = 20_000;
    private static final Pattern TIMING = Pattern.compile(
        "^\\s*((?:\\d{1,3}:)?\\d{2}:\\d{2}[.,]\\d{3})\\s+-->\\s+((?:\\d{1,3}:)?\\d{2}:\\d{2}[.,]\\d{3})(?:\\s+.*)?$");
    private static final Pattern MARKUP = Pattern.compile("<[^>]{1,100}>");

    static final class Cue {
        final int startMs;
        final String text;
        Cue(int startMs, String text) {
            this.startMs = startMs;
            this.text = text;
        }
    }

    private CaptionSearch() {}

    static List<Cue> parse(String data) {
        ArrayList<Cue> cues = new ArrayList<>();
        String[] lines = data.replace("\uFEFF", "").split("\\R");
        for (int i = 0; i < lines.length && cues.size() < MAX_CUES; i++) {
            Matcher time = TIMING.matcher(lines[i]);
            if (!time.matches()) continue;
            int start = millis(time.group(1));
            int end = millis(time.group(2));
            StringBuilder text = new StringBuilder();
            while (i + 1 < lines.length && !lines[i + 1].trim().isEmpty()
                    && !TIMING.matcher(lines[i + 1]).matches()) {
                if (text.length() < 4000) text.append(' ').append(lines[i + 1].trim());
                i++;
            }
            String display = MARKUP.matcher(text).replaceAll("").trim();
            if (start >= 0 && end > start && !display.isEmpty()) {
                cues.add(new Cue(start, display));
            }
        }
        cues.sort((a, b) -> Integer.compare(a.startMs, b.startMs));
        return Collections.unmodifiableList(cues);
    }

    static List<Cue> find(List<Cue> cues, String input) {
        String query = input.trim();
        if (query.isEmpty() || query.length() > 120) return Collections.emptyList();
        Pattern term = Pattern.compile("(?<![\\p{L}\\p{N}\\p{M}])" + Pattern.quote(query)
            + "(?![\\p{L}\\p{N}\\p{M}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        ArrayList<Cue> matches = new ArrayList<>();
        for (Cue cue : cues) {
            if (term.matcher(cue.text).find()) matches.add(cue);
            if (matches.size() == 60) break;
        }
        return matches;
    }

    private static int millis(String stamp) {
        String[] parts = stamp.split("[:,.]");
        int n = parts.length;
        int hours = n == 4 ? Integer.parseInt(parts[0]) : 0;
        int minutes = Integer.parseInt(parts[n - 3]);
        int seconds = Integer.parseInt(parts[n - 2]);
        int fraction = Integer.parseInt(parts[n - 1]);
        long result = ((hours * 60L + minutes) * 60L + seconds) * 1000L + fraction;
        return minutes < 60 && seconds < 60 && result <= Integer.MAX_VALUE ? (int) result : -1;
    }
}
