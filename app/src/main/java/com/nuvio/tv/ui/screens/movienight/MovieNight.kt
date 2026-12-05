package com.nuvio.tv.ui.screens.movienight

import androidx.annotation.Keep
import com.nuvio.tv.core.util.parseRuntimeMinutes
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.screens.home.ContinueWatchingItem

@Keep
internal data class NightTitle(
    val id: String,
    val video: String,
    val name: String,
    val type: String,
    val minutes: Int?,
    val poster: String?,
    val directors: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val cast: List<String> = emptyList(),
    val season: Int? = null,
    val episode: Int? = null,
    val positionMs: Long = 0L
) {
    val label get() = if (season != null && episode != null) "$name · S${season} E${episode}" else name
}

internal fun nightTitles(catalogue: List<MetaPreview>, history: List<ContinueWatchingItem>): List<NightTitle> {
    val movies = catalogue.asSequence().filter { it.apiType == "movie" && !it.id.startsWith("__placeholder_") }
        .map { NightTitle(it.id, it.id, it.name, it.apiType, parseRuntimeMinutes(it.runtime), it.poster,
            it.director, it.genres) }
    val recent = history.mapNotNull { item ->
        when (item) {
            is ContinueWatchingItem.InProgress -> item.progress.takeUnless { it.isCompleted() }?.let { p ->
                val left = (p.duration - p.position).takeIf { p.duration > 0 && it > 0 }
                NightTitle(p.contentId, p.videoId, p.name, p.contentType, left?.let { ((it + 59_999) / 60_000).toInt() },
                    p.poster, genres = item.genres, season = p.season, episode = p.episode, positionMs = p.position)
            }
            is ContinueWatchingItem.NextUp -> item.info.takeIf { it.hasAired }?.let { n ->
                NightTitle(n.contentId, n.videoId, n.name, n.contentType, null, n.poster,
                    genres = n.genres, season = n.season, episode = n.episode)
            }
        }
    }
    return (recent.asSequence() + movies).distinctBy { it.video }.take(180).toList()
}

internal fun timedPicks(titles: List<NightTitle>, minutes: Int) =
    titles.filter { it.minutes != null && it.minutes in 1..minutes }
        .sortedWith(compareByDescending<NightTitle> { it.positionMs > 0 }.thenByDescending { it.minutes }).take(3)

internal fun connection(first: NightTitle, second: NightTitle): String? {
    fun common(a: List<String>, b: List<String>) = a.firstOrNull { name -> name.isNotBlank() && b.any { name.equals(it, true) } }
    return common(first.directors, second.directors)?.let { "Directed by $it" }
        ?: common(first.cast.take(3), second.cast.take(3))?.let { "Starring $it" }
        ?: common(first.genres, second.genres)?.let { "Both are ${it.lowercase()} films" }
}

/** Each voter scores every poster once, in poster order. A zero from everyone removes a title. */
internal fun voteWinners(count: Int, votes: List<Int>): List<Int> {
    if (count <= 0 || votes.isEmpty() || votes.size % count != 0) return emptyList()
    val totals = IntArray(count)
    votes.forEachIndexed { index, vote -> totals[index % count] += vote }
    val best = totals.maxOrNull() ?: 0
    return totals.indices.filter { best > 0 && totals[it] == best }
}
