package com.nuvio.tv.core.mooncat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackSourceSessionTest {
    @Test fun `late Full HD from another provider beats a healthy lower-quality result`() = runTest {
        val low = source("720p Hindi", "https://cdn.example/720")
        val high = source("1080p Hindi", "https://other.example/1080")
        val state = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(low)))
        val result = async {
            PlaybackSourceSession().selectWithinBudget(state, "hi", 2_000L,
                probeDirect = { it.single() }, prepareTorrent = { null }, includeFallback = true)
        }
        runCurrent()
        assertFalse(result.isCompleted)
        advanceTimeBy(150)
        state.value = PlaybackSourceSession.Snapshot(listOf(low, high), complete = true)
        assertEquals(high, result.await())
    }

    @Test fun `downloadable fallback starts before an unfinished provider can force manual selection`() = runTest {
        val low = source("720p English", "https://cdn.example/720")
        val dead = source("1080p Hindi").copy(infoHash = "slow")
        val result = PlaybackSourceSession().selectWithinBudget(
            MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(dead, low))),
            "hi", 200L, probeDirect = { low }, prepareTorrent = { awaitCancellation() },
            includeFallback = true
        )
        assertEquals(low, result)
    }

    @Test fun `an unprobed route cannot preempt a ready direct provider`() = runTest {
        val route = source("1080p Hindi").copy(ytId = "video-id")
        val direct = source("1080p Hindi", "https://cdn.example/1080")
        val state = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(route, direct), true))
        val result = PlaybackSourceSession().selectWithinBudget(state, "hi", 2_000L,
            probeDirect = { delay(50); direct }, prepareTorrent = { null }, includeFallback = true)
        assertEquals(direct, result)
    }

    @Test fun `deadline never promotes an unverified torrent`() = runTest {
        val dead = source("1080p Hindi seeds: 0").copy(infoHash = "dead")
        val healthy = source("1080p Hindi seeds: 100").copy(infoHash = "healthy")
        val result = PlaybackSourceSession().discoverAndSelect(
            discovery = kotlinx.coroutines.flow.flow {
                emit(listOf(dead, healthy))
                awaitCancellation()
            },
            language = "hi", timeoutMs = 500L,
            probeDirect = { null }, prepareTorrent = { awaitCancellation() }
        )
        assertNull(result.stream)
    }

    @Test fun `wait briefly for a ready Hindi stream before starting English`() = runTest {
        val english = source("1080p English", "https://cdn.example/film")
        val hindi = source("1080p Hindi").copy(infoHash = "dub")
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(english, hindi), true))
        val session = PlaybackSourceSession()
        assertEquals(hindi, session.select(states, "hi", { english }, { delay(600); hindi }))
        assertEquals(english, session.select(states, "hi", { english }, { delay(1500); hindi }))
    }

    @Test fun `direct and torrent probes race and slower work is cancelled`() = runTest {
        val http = source("1080p Hindi", "https://cdn.example/video")
        val torrent = source("1080p Hindi").copy(infoHash = "torrent")
        var cancelled = false
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(http, torrent), true))
        val winner = PlaybackSourceSession().select(states, "hi", {
            try { awaitCancellation() } finally { cancelled = true }
        }, { delay(100); torrent })
        assertEquals(torrent, winner)
        assertTrue(cancelled)
    }

    @Test fun `near ready full HD wins over a lower resolution sample`() = runTest {
        val hd = source("720p Hindi", "https://cdn.example/video")
        val fullHd = source("1080p Hindi").copy(infoHash = "full-hd")
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(hd, fullHd), true))
        assertEquals(fullHd, PlaybackSourceSession().select(states, "hi", { hd }, { delay(100); fullHd }))
    }

    @Test fun `failed probes return to the picker`() = runTest {
        val torrent = source("1080p Hindi").copy(infoHash = "fallback-hash")
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(torrent), true))
        assertNull(PlaybackSourceSession().select(states, "hi", { null }, { null }))
    }

    @Test fun `nearby torrent providers share the first native preload`() = runTest {
        val slow = source("1080p Hindi").copy(infoHash = "slow")
        val hd = source("1080p Hindi").copy(infoHash = "hd", addonName = "Comet")
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(slow)))
        val choice = async { PlaybackSourceSession().select(states, "hi", { null }, { batch ->
            assertTrue(slow in batch && hd in batch)
            hd
        }) }
        advanceTimeBy(60)
        states.value = PlaybackSourceSession.Snapshot(listOf(slow, hd), true)
        assertEquals(hd, choice.await())
        assertEquals(60L, testScheduler.currentTime)
    }

    @Test fun `a late direct source starts while an earlier torrent is still connecting`() = runTest {
        val torrent = source("1080p Hindi").copy(infoHash = "slow")
        val http = source("1080p Hindi", "https://cdn.example/ready")
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(torrent)))
        var stopped = false
        val winner = async {
            PlaybackSourceSession().select(states, "hi", { it.single() }, {
                try { awaitCancellation() } finally { stopped = true }
            })
        }
        advanceTimeBy(180)
        states.value = PlaybackSourceSession.Snapshot(listOf(torrent, http), complete = true)
        assertEquals(http, winner.await())
        assertEquals(180L, testScheduler.currentTime)
        assertTrue(stopped)
    }

    @Test fun `a failed torrent probe does not hide a later playable provider`() = runTest {
        val torrent = source("1080p Hindi seeds: 1").copy(infoHash = "slow")
        val http = source("1080p Hindi", "https://cdn.example/ready")
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(torrent)))
        val winner = async {
            PlaybackSourceSession().select(states, "hi", { it.single() }, { delay(500); null })
        }
        advanceTimeBy(400)
        states.value = PlaybackSourceSession.Snapshot(listOf(torrent, http), complete = true)
        assertEquals(http, winner.await())
    }

    @Test fun `new results arriving during a failed probe are tested`() = runTest {
        val bad = source("1080p Hindi", "https://cdn.example/bad")
        val good = source("1080p Hindi", "https://cdn.example/good")
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(bad)))
        val choice = async { PlaybackSourceSession().select(states, "hi", { batch ->
            if (bad in batch) { delay(500); null } else good
        }, { null }) }
        runCurrent()
        advanceTimeBy(400)
        states.value = PlaybackSourceSession.Snapshot(listOf(bad, good), true)
        advanceTimeBy(400)
        runCurrent()
        assertEquals(good, choice.await())
    }

    @Test fun `completed empty search does not wait`() = runTest {
        assertNull(PlaybackSourceSession().select(
            MutableStateFlow(PlaybackSourceSession.Snapshot(complete = true)), "hi", { null }, { null }))
    }
    @Test fun `probe batch reserves other transport and fallback language and deduplicates`() {
        val preferred = (1..10).map { source("1080p Hindi $it").copy(infoHash = "hash$it") }
        val english = source("1080p English").copy(infoHash = "english")
        val http = source("1080p Hindi", "https://cdn.example/video")
        val batch = PlaybackSourceSession().probeBatch(preferred + preferred + english + http, "hi")
        assertEquals(8, batch.size)
        assertTrue(english in batch)
        assertTrue(http in batch)
        assertEquals(batch.size, batch.distinct().size)
    }

    @Test fun `YouTube route is handed to the player instead of silently discarded`() = runTest {
        val youtube = source("1080p Hindi").copy(ytId = "video-id")
        assertEquals(youtube, PlaybackSourceSession().select(
            MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(youtube), true)), "hi",
            { error("must use player resolver") }, { error("not a torrent") }))
    }

    @Test fun `only a ready torrent can win`() = runTest {
        val dead = source("1080p Hindi seeds: 0").copy(infoHash = "dead")
        val healthy = source("1080p Hindi seeds: 100").copy(infoHash = "healthy")
        assertEquals(healthy, PlaybackSourceSession().select(
            MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(dead, healthy), true)), "hi", { null }, { it.firstOrNull() }))
    }

    @Test fun `discovery shortlist retains fallback beyond thirty two preferred results`() {
        val preferred = (1..40).map { source("1080p Hindi $it").copy(infoHash = "hash$it") }
        val english = source("1080p English").copy(infoHash = "english")
        val hd = source("1080p Hindi seeds: 100").copy(infoHash = "hd")
        val batch = PlaybackSourceSession().probeBatch(preferred + english + hd, "hi", limit = 32)
        assertEquals(32, batch.size)
        assertTrue(english in batch)
        assertTrue(hd in batch)
    }

    @Test fun `metadata autoplay collects a slower provider within the short window`() = runTest {
        val english = source("1080p English", "https://cdn.example/en")
        val hindi = source("1080p Hindi", "https://cdn.example/hi")
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(english)))
        val choice = async { PlaybackSourceSession().selectMetadata(states, "hi") }
        runCurrent()
        assertFalse(choice.isCompleted)
        advanceTimeBy(200)
        states.value = PlaybackSourceSession.Snapshot(listOf(english, hindi), true)
        runCurrent()
        assertEquals(hindi, choice.await())
    }

    @Test fun `metadata fallback is bounded when no dub is advertised`() = runTest {
        val english = source("1080p English", "https://cdn.example/en")
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(english)))
        val choice = async { PlaybackSourceSession().selectMetadata(states, "hi") }
        runCurrent()
        advanceTimeBy(300)
        runCurrent()
        assertEquals(english, choice.await())
    }

    @Test fun `completed discovery never adds a grace delay`() = runTest {
        val hindi = source("1080p Hindi", "https://cdn.example/hi")
        val before = testScheduler.currentTime
        assertEquals(hindi, PlaybackSourceSession().selectMetadata(
            MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(hindi), true)), "hi"))
        assertEquals(before, testScheduler.currentTime)
        assertNull(PlaybackSourceSession().selectMetadata(
            MutableStateFlow(PlaybackSourceSession.Snapshot(complete = true)), "hi"))
    }

    @Test fun `later popular source replaces early weak source before metadata commits`() = runTest {
        val weak = source("Hindi 1080p 3.2 GB 👤 10").copy(infoHash = "weak")
        val popular = source("Hindi 1080p 1.3 GB 👤 5376").copy(infoHash = "popular")
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(weak)))
        val choice = async { PlaybackSourceSession().selectMetadata(states, "hi") }
        runCurrent()
        advanceTimeBy(200)
        states.value = PlaybackSourceSession.Snapshot(listOf(weak, popular))
        advanceTimeBy(100)
        runCurrent()
        assertEquals(popular, choice.await())
        assertEquals(300L, testScheduler.currentTime)
    }

    @Test fun `completed search can retract all candidates during the grace window`() = runTest {
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(source("Hindi 1080p", "https://a"))))
        val choice = async { PlaybackSourceSession().selectMetadata(states, "hi") }
        runCurrent()
        states.value = PlaybackSourceSession.Snapshot(complete = true)
        runCurrent()
        assertNull(choice.await())
    }

    @Test fun `second provider gets a probe slot behind many higher ranked results`() {
        val torrentio = (1..20).map { source("Hindi 1080p seeds: 1000").copy(infoHash = "first$it") }
        val other = source("Hindi 1080p seeds: 5").copy(infoHash = "second", addonName = "TorrentsDB")
        assertTrue(other in PlaybackSourceSession().probeBatch(torrentio + other, "hi"))
    }

    @Test fun `failed first provider waits for pending discovery before metadata fallback`() = runTest {
        val bad = source("Hindi 1080p seeds: 100").copy(infoHash = "bad")
        val good = source("Hindi 1080p seeds: 20").copy(infoHash = "good", addonName = "TorrentsDB")
        val states = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(bad)))
        val choice = async { PlaybackSourceSession().select(states, "hi", { null }, { batch ->
            delay(100)
            good.takeIf { it in batch }
        }) }
        advanceTimeBy(600)
        assertFalse("must keep discovery alive after the first failed probe", choice.isCompleted)
        states.value = PlaybackSourceSession.Snapshot(listOf(bad, good), true)
        assertEquals(good, choice.await())
    }

    @Test fun `episode discovery verifies matching release and retains only target episode candidates`() = runTest {
        val matching = source("Hindi 1080p seeds: 100").copy(infoHash = "bad")
        val fallback = source("Hindi 1080p seeds: 10").copy(infoHash = "good", addonName = "TorrentsDB")
        val selection = PlaybackSourceSession().discoverAndSelect(
            discovery = kotlinx.coroutines.flow.flow {
                emit(listOf(matching))
                delay(500)
                emit(listOf(matching, fallback))
            },
            language = "hi",
            probeDirect = { null },
            prepareTorrent = { batch -> fallback.takeIf { it in batch } }
        )
        assertEquals(fallback, selection.stream)
        assertEquals(listOf(matching, fallback), selection.candidates)
    }

    @Test fun `episode discovery deadline cancels pending provider and returns latest candidates`() = runTest {
        val candidate = source("Hindi 1080p seeds: 10")
        var discoveryCancelled = false
        var probeCancelled = false
        val selection = PlaybackSourceSession().discoverAndSelect(
            discovery = kotlinx.coroutines.flow.flow {
                try { emit(listOf(candidate)); awaitCancellation() }
                finally { discoveryCancelled = true }
            }, language = "hi", timeoutMs = 1_000L,
            probeDirect = { null }, prepareTorrent = {
                try { awaitCancellation() } finally { probeCancelled = true }
            }
        )
        assertNull(selection.stream)
        assertEquals(listOf(candidate), selection.candidates)
        assertEquals(1_000L, testScheduler.currentTime)
        assertTrue(discoveryCancelled)
        assertTrue(probeCancelled)
    }

}
