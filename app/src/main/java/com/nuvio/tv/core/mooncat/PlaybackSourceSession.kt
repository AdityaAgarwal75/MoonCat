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
            result ?: Selection(null, snapshots.value.candidates, snapshots.value.complete)
        } finally {
            discoveryJob.cancelAndJoin()
        }
    }

    suspend fun selectWithinBudget(
        snapshots: StateFlow<Snapshot>,
        language: String,
        timeoutMs: Long,
        probeDirect: suspend (List<Stream>) -> Stream?,
        prepareTorrent: suspend (List<Stream>) -> Stream?,
        includeFallback: Boolean = false
    ): Stream? {
        var fallback: Stream? = null
        return withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
            if (includeFallback) selectWithFallback(snapshots, language, probeDirect, prepareTorrent) { fallback = it }
            else select(snapshots, language, probeDirect, prepareTorrent)
        } ?: fallback
    }

    internal fun qualityOf(stream: Stream): Int =
        stream.playbackProbeQualityTier ?: MoonCatSourcePolicy.qualityTier(stream)

    private data class Ready(val stream: Stream, val probed: Boolean)

    /** Keep late providers in play briefly after getting a lower-quality or unprobed result. */
    private suspend fun selectWithFallback(
        snapshots: StateFlow<Snapshot>,
        language: String,
        probeDirect: suspend (List<Stream>) -> Stream?,
        prepareTorrent: suspend (List<Stream>) -> Stream?,
        remember: (Stream) -> Unit
    ): Stream? = coroutineScope {
        val results = Channel<Ready?>(Channel.UNLIMITED)
        fun routed(stream: Stream) = stream.serverTarget != null || stream.isYouTube() ||
            (stream.isDirectDebrid() && stream.getStreamUrl() == null)
        fun eligible(stream: Stream) = MoonCatSourcePolicy.eligibleForPlaybackFallback(stream)
        val jobs = listOf(false, true).map { torrent ->
            launch {
                val attempted = mutableSetOf<String>()
                while (true) {
                    fun available(s: Stream) = eligible(s) && !routed(s) &&
                        s.isTorrent() == torrent && (torrent || s.getStreamUrl() != null) &&
                        s.playbackRequestKey() !in attempted
                    val state = snapshots.first { it.complete || it.candidates.any(::available) }
                    val batch = probeBatch(
                        state.candidates.filter(::available), language,
                        limit = if (torrent) MoonCatTorrentRace.MAX_CANDIDATES else MoonCatSourceRace.MAX_CANDIDATES,
                        includeFallback = true
                    )
                    if (batch.isEmpty()) break
                    attempted.addAll(batch.map { it.playbackRequestKey() })
                    val winner = try {
                        if (torrent) withTimeoutOrNull(torrentReadyTimeoutMs) { prepareTorrent(batch) }
                        else withTimeoutOrNull(3_000L) { probeDirect(batch) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (winner != null) {
                        results.send(Ready(winner, probed = true))
                        // The torrent engine owns one retained preload; probing another
                        // batch would discard it before the player takes ownership.
                        if (torrent || qualityOf(winner) == 0) break
                    }
                }
                results.send(null)
            }
        } + launch {
            val state = snapshots.first { it.complete || it.candidates.any { s -> eligible(s) && routed(s) } }
            if (!state.complete) withTimeoutOrNull(languageGraceMs) { snapshots.first { it.complete } }
            MoonCatSourcePolicy.rank(snapshots.value.candidates.filter { eligible(it) && routed(it) }, language)
                .firstOrNull()?.let { results.send(Ready(it, probed = false)) }
            results.send(null)
        }

        val rank = compareBy<Ready> { !it.probed }
            .thenBy { qualityOf(it.stream) }
        var best: Ready? = null
        var remaining = jobs.size
        fun accept(ready: Ready?) {
            if (ready == null) {
                remaining--
            } else if (best == null || rank.compare(ready, best!!) < 0) {
                best = ready
                remember(ready.stream)
            }
        }
        fun strong() = best?.let { it.probed && qualityOf(it.stream) == 0 } == true
        try {
            while (remaining > 0 && best == null) accept(results.receive())
            if (!strong()) withTimeoutOrNull(750L) {
                while (remaining > 0 && !strong()) accept(results.receive())
            }
            best?.stream
        } finally {
            jobs.forEach { it.cancel() }
        }
    }

    companion object {
        // Migrate the old instant/unlimited UI choices to finite, useful budgets.
        // A hung provider must never keep autoplay open indefinitely.
        fun searchBudgetMs(seconds: Int): Long = seconds.coerceIn(1, 30).toLong() * 1_000L
    }

    /** Briefly collect competing provider results; never run bandwidth/preload races here.
     * Selection uses the latest snapshot so a later popular source beats an early weak one.
     */
    suspend fun selectMetadata(snapshots: StateFlow<Snapshot>, language: String, preserveOrder: Boolean = false): Stream? {
        val first = snapshots.first { it.complete || it.candidates.any(MoonCatSourcePolicy::eligibleForAutoPlay) }
        if (first.candidates.isEmpty()) return null
        if (!first.complete) {
            withTimeoutOrNull(languageGraceMs) { snapshots.first { it.complete } }
        }
        return withContext(Dispatchers.Default) {
            val candidates = snapshots.value.candidates
            (if (preserveOrder) candidates.filter(MoonCatSourcePolicy::eligibleForAutoPlay) else MoonCatSourcePolicy.instantOrder(candidates, language)).firstOrNull()
        }
    }

    suspend fun select(
        snapshots: StateFlow<Snapshot>,
        language: String,
        probeDirect: suspend (List<Stream>) -> Stream?,
        prepareTorrent: suspend (List<Stream>) -> Stream?
    ): Stream? = coroutineScope {
        val results = Channel<Stream?>(2)
        val jobs = listOf(false, true).map { torrent ->
            launch {
                val attempted = mutableSetOf<String>()
                while (true) {
                    fun eligible(stream: Stream) = stream.isTorrent() == torrent && stream.playbackRequestKey() !in attempted
                    var snapshot = snapshots.first { it.complete || it.candidates.any(::eligible) }
                    // Give another index a brief chance to join the first native preload.
                    // Direct probes proceed independently throughout this window.
                    if (torrent && attempted.isEmpty() && !snapshot.complete &&
                        snapshot.candidates.filter(::eligible).distinctBy { it.addonName }.size == 1) {
                        withTimeoutOrNull(120L) {
                            snapshots.first { state -> state.complete ||
                                state.candidates.filter(::eligible).distinctBy { it.addonName }.size > 1 }
                        }
                        snapshot = snapshots.value
                    }
                    val available = snapshot.candidates.filter(::eligible)
                    if (available.isEmpty() && snapshot.complete) break
                    val ranked = probeBatch(available, language)
                    if (ranked.isEmpty()) {
                        attempted.addAll(available.map { it.playbackRequestKey() })
                        continue
                    }
                    val batch = if (torrent) {
                        (ranked.distinctBy { it.addonName.trim().lowercase() } + ranked)
                            .distinctBy { it.playbackRequestKey() }.take(MoonCatTorrentRace.MAX_CANDIDATES)
                    } else ranked
                    attempted.addAll(batch.map { it.playbackRequestKey() })
                    val routed = batch.firstOrNull { it.serverTarget != null || it.isYouTube() ||
                        (it.isDirectDebrid() && it.getStreamUrl() == null) }
                    val winner = routed ?: try {
                        if (torrent) withTimeoutOrNull(torrentReadyTimeoutMs) { prepareTorrent(batch) }
                        else {
                            val urls = batch.filter { it.getStreamUrl() != null }
                            if (urls.isEmpty()) null else withTimeoutOrNull(5_000L) { probeDirect(urls) }
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { null }
                    if (winner != null) {
                        results.send(winner)
                        return@launch
                    }
                }
                results.send(null)
            }
        }
        try {
            val first = results.receive()
            if (first == null) return@coroutineScope results.receive()
            if (MoonCatSourcePolicy.languageTier(first, language) == 0) return@coroutineScope first
            val alternate = withTimeoutOrNull(1_000L) { results.receive() }
            if (alternate != null && MoonCatSourcePolicy.qualityTier(alternate) == 0 &&
                MoonCatSourcePolicy.languageTier(alternate, language) < MoonCatSourcePolicy.languageTier(first, language)
            ) alternate else first
        } finally {
            jobs.forEach { it.cancel() }
        }
    }

    /** Reserve slots for both transports and language fallbacks before filling the batch.
     * Ten dead Hindi files must not crowd a healthy English source out of the race.
     */
    internal fun probeBatch(
        streams: List<Stream>, language: String, limit: Int = 8, includeFallback: Boolean = false
    ): List<Stream> {
        val ordered = if (includeFallback) MoonCatSourcePolicy.rank(
            streams.filter(MoonCatSourcePolicy::eligibleForPlaybackFallback), language
        ) else MoonCatSourcePolicy.readinessOrder(streams, language)
        val ranked = ordered.distinctBy { it.playbackRequestKey() }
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
        ranked.distinctBy { it.addonName.trim().lowercase() }.take(MoonCatTorrentRace.MAX_CANDIDATES).forEach {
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
