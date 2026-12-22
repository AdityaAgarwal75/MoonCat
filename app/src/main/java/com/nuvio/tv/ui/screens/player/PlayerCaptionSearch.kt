package com.nuvio.tv.ui.screens.player

import android.app.AlertDialog
import android.content.Context
import android.widget.EditText
import android.widget.Toast
import com.nuvio.tv.R
import java.util.Locale
import java.util.regex.Pattern

internal fun matchPlayerCaptions(cues: List<SubtitleSyncCue>, raw: String): List<SubtitleSyncCue> {
    val query = raw.trim()
    if (query.isBlank() || query.length > 120) return emptyList()
    val term = Pattern.compile(
        "(?<![\\p{L}\\p{N}\\p{M}])" + Pattern.quote(query) + "(?![\\p{L}\\p{N}\\p{M}])",
        Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
    )
    return cues.asSequence().filter { term.matcher(it.text).find() }.take(60).toList()
}

/** Search only subtitles already loaded into the current player; never upload playback audio. */
internal fun showPlayerCaptionSearch(context: Context, viewModel: PlayerViewModel) {
    if (viewModel.loadedCaptionCueSnapshot().isEmpty()) {
        Toast.makeText(context, R.string.player_caption_search_empty, Toast.LENGTH_SHORT).show()
        return
    }
    val input = EditText(context).apply { isSingleLine = true }
    AlertDialog.Builder(context)
        .setTitle(R.string.player_find_in_captions)
        .setView(input)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.player_caption_search_find) { _, _ ->
            val hits = matchPlayerCaptions(viewModel.loadedCaptionCueSnapshot(), input.text.toString())
            if (hits.isEmpty()) {
                Toast.makeText(context, R.string.player_caption_search_no_matches, Toast.LENGTH_SHORT).show()
            } else {
                val streamUrl = viewModel.controller.getCurrentStreamUrl()
                val rows = hits.map { cue ->
                    val seconds = cue.startTimeMs / 1000L
                    String.format(Locale.ROOT, "%d:%02d  %s", seconds / 60L, seconds % 60L, cue.text.take(150))
                }.toTypedArray()
                AlertDialog.Builder(context)
                    .setTitle(R.string.player_caption_search_jump)
                    .setItems(rows) { _, index ->
                        if (viewModel.controller.getCurrentStreamUrl() == streamUrl) {
                            viewModel.onEvent(PlayerEvent.OnSeekTo(hits[index].startTimeMs))
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
        .show()
}
