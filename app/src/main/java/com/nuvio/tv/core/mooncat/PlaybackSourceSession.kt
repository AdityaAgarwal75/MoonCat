package com.nuvio.tv.core.mooncat

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.core.player.playbackRequestKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withTimeoutOrNull

/** Race bounded HTTP samples and torrent preloads; discovery can continue while probing. */
class PlaybackSourceSession(
    private val languageGraceMs: Long = 300L,
    private val torrentReadyTimeoutMs: Long = 7_000L
) {
    data class Snapshot(val candidates: List<Stream> = emptyList(), val complete: Boolean = false)

    data class Selection(val stream: Stream?, val candidates: List<Stream>, val complete: Boolean)

    /** Own discovery and probes together, so episode handoff cannot cancel one
     * provider on the first filename match or leak its collector into the next episode.
     */
    suspend fun discoverAndSelect(
        discovery: Flow<List<Stream>>,
        language: String,
        timeoutMs: Long = 10_000L,
        verifyReadiness: Boolean = true,
        probeDirect: suspend (List<Stream>) -> Stream?,
        prepareTorrent: suspend (List<Stream>) -> Stream?
    ): Selection = coroutineScope {
        val snapshots = MutableStateFlow(Snapshot())
        val discoveryJob = launch {
            try {
                discovery.collect { snapshots.value = Snapshot(it) }
            } finally {
                snapshots.value = snapshots.value.copy(complete = true)
            }
        }
        try {
            val result = withTimeoutOrNull(timeoutMs) {
                val winner = if (verifyReadiness) select(snapshots, language, probeDirect, prepareTorrent)
                    else selectMetadata(snapshots, language, preserveOrder = true)
                Selection(winner, snapshots.value.candidates, snapshots.value.complete)
            }
            // A bounded torrent sample can time out before metadata arrives.
            // Permit native startup, whose startup watchdog now also covers zero frames.
            // Never retry an HTTP endpoint already rejected by its probe.
            result ?: Selection(deadlineFallback(snapshots.value.candidates, language),
                snapshots.value.candidates, snapshots.value.complete)
        } finally {
            discoveryJob.cancelAndJoin()
        }
    }

    /** Only unverified torrent metadata may use native startup after a deadline.
     * Rejected HTTP URLs return to the picker instead of being retried blindly.
     */
    internal fun deadlineFallback(candidates: List<Stream>, language: String): Stream? =
        MoonCatSourcePolicy.readinessOrder(candidates, language).firstOrNull { it.isTorrent() }

    suspend fun selectWithinBudget(
        snapshots: StateFlow<Snapshot>,
        language: String,
        timeoutMs: Long,
        probeDirect: suspend (List<Stream>) -> Stream?,
        prepareTorrent: suspend (List<Stream>) -> Stream?
    ): Stream? = withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
        select(snapshots, language, probeDirect, prepareTorrent)
    } ?: deadlineFallback(snapshots.value.candidates, language)

    companion object {
        // Migrate the old instant/unlimited UI choices to finite, useful budgets.
        // A hung provider must never keep autoplay open indefinitely.
        fun searchBudgetMs(seconds: Int): Long = seconds.coerceIn(1, 30).toLong() * 1_000L
    }

    /** Briefly collect competing provider results; never run bandwidth/preload races here.
     * Selection uses the latest snapshot so a later popular source beats an early weak one.
     */
    suspend fun selectMetadata(snapshots: StateFlow<Snapshot>, language: String, preserveOrder: Boolean = false): Stream? {
        val first = snapshots.first { it.candidates.isNotEmpty() || it.complete }
        if (first.candidates.isEmpty()) return null
        if (!first.complete) {
            withTimeoutOrNull(languageGraceMs) { snapshots.first { it.complete } }
        }
        return withContext(Dispatchers.Default) {
            val candidates = snapshots.value.candidates
            (if (preserveOrder) candidates else MoonCatSourcePolicy.instantOrder(candidates, language)).firstOrNull()
        }
    }

    suspend fun select(
        snapshots: StateFlow<Snapshot>,
        language: String,
        probeDirect: suspend (List<Stream>) -> Stream?,
        prepareTorrent: suspend (List<Stream>) -> Stream?
    ): Stream? = coroutineScope {
        val first = snapshots.first { it.candidates.isNotEmpty() || it.complete }
        if (first.candidates.isEmpty()) return@coroutineScope null
        if (!first.complete) {
            withTimeoutOrNull(languageGraceMs) { snapshots.first { it.complete } }
        }
        val attempted = mutableSetOf<String>()
        var torrentFallback: Stream? = null
        while (true) {
            val snapshot = snapshots.first { state ->
                state.complete || state.candidates.any { it.playbackRequestKey() !in attempted }
            }
            val candidates = probeBatch(snapshot.candidates.filter { it.playbackRequestKey() !in attempted }, language)
            // These routes must be resolved by the normal player, not an HTTP sample.
            candidates.firstOrNull { it.serverTarget != null || it.isYouTube() ||
                (it.isDirectDebrid() && it.getStreamUrl() == null) }?.let { return@coroutineScope it }
            if (candidates.isEmpty()) return@coroutineScope torrentFallback
            val direct = candidates.filterNot { it.isTorrent() }.filter { it.getStreamUrl() != null }
            val torrentCandidates = candidates.filter { it.isTorrent() }
            // Let three providers compete even if the first supplies most of the shortlist.
            val torrents = (torrentCandidates.distinctBy { it.addonName.trim().lowercase() }.take(3) + torrentCandidates)
                .distinctBy { it.playbackRequestKey() }.take(MoonCatTorrentRace.MAX_CANDIDATES)
            val ignored = candidates.filterNot { it in direct || it.isTorrent() }
            attempted.addAll((direct + torrents + ignored).map { it.playbackRequestKey() })
            val results = Channel<Stream?>(2)
            val jobs = listOfNotNull(
                direct.takeIf { it.isNotEmpty() }?.let { sources -> launch {
                    val result = try { withTimeoutOrNull(5_000L) { probeDirect(sources) } }
                        catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    results.send(result)
                } },
                torrents.takeIf { it.isNotEmpty() }?.let { sources -> launch {
                    val result = try { withTimeoutOrNull(torrentReadyTimeoutMs) { prepareTorrent(sources) } }
                        catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    results.send(result)
                } }
            )
            try {
                var remaining = jobs.size
                while (remaining > 0) {
                    remaining--
                    val ready = results.receive() ?: continue
                    if (remaining == 0 || MoonCatSourcePolicy.qualityTier(ready) == 0) return@coroutineScope ready
                    // Both transports are already running. Give a near-ready 1080p stream
                    // a brief chance without waiting for a stalled competing transport.
                    val alternate = withTimeoutOrNull(250L) { results.receive() }
                    return@coroutineScope if (alternate != null &&
                        MoonCatSourcePolicy.qualityTier(alternate) == 0 &&
                        MoonCatSourcePolicy.languageTier(alternate, language) <= MoonCatSourcePolicy.languageTier(ready, language)
                    ) alternate else ready
                }
            } finally {
                jobs.forEach { it.cancel() }
                results.close()
            }
            // If no preload is ready, let the normal player start the best HD torrent.
            // Manual selection already uses this same playback path. Metadata can take
            // longer than the bounded race, and the player has its own failure recovery.
            if (torrentFallback == null) torrentFallback = torrents.firstOrNull()
            val latest = snapshots.value
            if (latest.candidates.none { it.playbackRequestKey() !in attempted }) {
                if (latest.complete) return@coroutineScope torrentFallback
            }
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    /** Reserve slots for both transports and language fallbacks before filling the batch.
     * Ten dead Hindi files must not crowd a healthy English source out of the race.
     */
    internal fun probeBatch(streams: List<Stream>, language: String, limit: Int = 8): List<Stream> {
        val ranked = MoonCatSourcePolicy.readinessOrder(streams, language)
            .distinctBy { it.playbackRequestKey() }
        val batch = linkedMapOf<String, Stream>()
        for (torrent in listOf(false, true)) {
            for (preferred in listOf(true, false)) {
                ranked.firstOrNull { it.isTorrent() == torrent &&
                    (MoonCatSourcePolicy.languageTier(it, language) == 0) == preferred }
                    ?.let { batch[it.playbackRequestKey()] = it }
            }
        }
        // Reserve providers BEFORE filling the fixed batch. Reserving them after
        // truncation silently excluded TorrentsDB behind many Torrentio releases.
        ranked.distinctBy { it.addonName.trim().lowercase() }.take(3).forEach {
            batch[it.playbackRequestKey()] = it
        }
        for (torrent in listOf(false, true)) {
            ranked.firstOrNull { it.isTorrent() == torrent &&
                MoonCatSourcePolicy.languageTier(it, language) == 0 &&
                MoonCatSourcePolicy.qualityTier(it) == 0 }
                ?.let { batch[it.playbackRequestKey()] = it }
        }
        ranked.forEach { if (batch.size < limit) batch[it.playbackRequestKey()] = it }
        return batch.values.take(limit)

    }

}
