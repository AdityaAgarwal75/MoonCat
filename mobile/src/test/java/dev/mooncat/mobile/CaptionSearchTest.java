package dev.mooncat.mobile;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class CaptionSearchTest {
    @Test public void timedMatchesFindWordsNotSubstringsAndRetainSeekTime() {
        var cues = CaptionSearch.parse(
            "WEBVTT\n\n00:00:01.250 --> 00:00:04.000\n<i>Testing MoonCat</i>\n\n" +
            "2\n00:00:05,500 --> 00:00:06,750\nMoonlight and हिन्दी\n\n" +
            "3\n00:00:03,001 --> 00:00:03,250\nMoon again");
        assertEquals(3, cues.size());
        assertEquals(1250, cues.get(0).startMs);
        assertEquals("Testing MoonCat", cues.get(0).text);
        assertEquals(1, CaptionSearch.find(cues, "moon").size());
        assertEquals(3001, CaptionSearch.find(cues, "MOON").get(0).startMs);
        assertEquals(1, CaptionSearch.find(cues, "हिन्दी").size());
        assertTrue(CaptionSearch.find(cues, "[.*").isEmpty());
    }

    @Test public void invalidOrUnanchoredLinesAreNotSearchResults() {
        assertTrue(CaptionSearch.parse("00:69:04.000 --> 00:53:05.050\nwrong minute").isEmpty());
        assertTrue(CaptionSearch.parse("00:01.250 --> 00:01.010\nnegative cue").isEmpty());
        assertTrue(CaptionSearch.parse("Untimed transcript").isEmpty());
    }
}
