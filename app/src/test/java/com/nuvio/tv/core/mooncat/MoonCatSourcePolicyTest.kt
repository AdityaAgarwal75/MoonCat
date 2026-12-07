package com.nuvio.tv.core.mooncat

import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.*
import org.junit.Test

internal fun source(name: String, url: String? = null) = Stream(
    name = name, title = null, description = null, url = url, ytId = null,
    infoHash = if (url == null) "abc" else null, fileIdx = null, externalUrl = null,
    behaviorHints = null, addonName = "Torrentio", addonLogo = null
)

class MoonCatSourcePolicyTest {
    @Test fun `fast camera and fast 720p never beat clean full HD for autoplay`() {
        val clean = source("1080p WEB-DL 👤 2")
        val alternatives = listOf("1080p CAMRip", "1080p HDTS", "720p WEB-DL", "2160p BluRay")
            .map { source("$it 👤 5000") }
        assertEquals(listOf(clean), MoonCatSourcePolicy.instantOrder(alternatives + clean, "en"))
        assertTrue(MoonCatSourcePolicy.readinessOrder(alternatives, "en").isEmpty())
    }

    @Test fun `seeder counts and file sizes cannot promote resolution`() {
        val hd = source("Hindi 1080p 900 MB seeds: 50").copy(infoHash = "hd")
        val sd = source("Hindi 480p 1080 MB seeds: 1080").copy(infoHash = "sd", qualityValue = 480)
        val unknown = source("Hindi 720 MB seeds: 1080").copy(infoHash = "unknown")
        assertEquals(2, MoonCatSourcePolicy.qualityTier(sd))
        assertEquals(3, MoonCatSourcePolicy.qualityTier(unknown))
        assertEquals(listOf(hd), MoonCatSourcePolicy.instantOrder(listOf(sd, unknown, hd), "hi"))
    }

    @Test fun `dimension labels retain HD resolution without a p suffix`() {
        assertEquals(0, MoonCatSourcePolicy.qualityTier(source("Hindi 1920x1080")))
        assertEquals(1, MoonCatSourcePolicy.qualityTier(source("Hindi 1280x720")))
    }

    @Test fun `instant order favours highest availability over the old three gigabyte preference`() {
        val small = source("Hindi 1080p WEB-DL 900 MB 👤 800").copy(infoHash = "small")
        val middle = source("Hindi 1080p WEB-DL 2 GB 👤 20").copy(infoHash = "middle")
        val ideal = source("Hindi 1080p WEB-DL 3.2 GB 👤 100").copy(infoHash = "ideal")
        val idealPopular = source("Hindi 1080p WEB-DL 3.4 GB 👤 500").copy(infoHash = "ideal-popular")
        val large = source("Hindi 1080p WEB-DL 3.8 GB 👤 1000").copy(infoHash = "large")
        val english = source("English 1080p WEB-DL 2 GB").copy(infoHash = "english")
        val fourK = source("Hindi 2160p 2 GB").copy(infoHash = "fourk")
        assertEquals(listOf(large, small, idealPopular, ideal, middle, english), MoonCatSourcePolicy.instantOrder(
            listOf(english, large, ideal, fourK, small, idealPopular, middle), "hi"))
    }
    @Test fun `5376 seed source wins even when another file has ideal size and cleaner release`() {
        val popular = source("Torrentio 1080p").copy(title = "Movie English 1.3 GB 👤 5,376", infoHash = "popular")
        val oldFavourite = source("English 1080p WEB-DL 3.2 GB 👤 200").copy(infoHash = "old")
        assertEquals(popular, MoonCatSourcePolicy.instantOrder(listOf(oldFavourite, popular), "en").first())
    }
    @Test fun `counts in names titles and descriptions accept addon formats without using years or sizes`() {
        assertEquals(5376, MoonCatSourcePolicy.advertisedSeeders(source("1080p 👤 5376")))
        assertEquals(5376, MoonCatSourcePolicy.advertisedSeeders(source("Torrentio").copy(title = "👤️ 5,376")))
        assertEquals(5400, MoonCatSourcePolicy.advertisedSeeders(source("Torrentio").copy(description = "Seeders: 5.4K")))
        assertEquals(5376, MoonCatSourcePolicy.advertisedSeeders(source("5376 seeds")))
        assertEquals(0, MoonCatSourcePolicy.advertisedSeeders(source("Film 2026 1080p 3.2 GB")))
        assertEquals(0, MoonCatSourcePolicy.advertisedSeeders(source("seeds: unknown")))
    }
    @Test fun `high availability cannot bypass resolution size release and audio preferences`() {
        val valid = source("Hindi 1080p 1.2 GB 👤 5")
        val unsafe = listOf(source("Hindi 2160p 3 GB 👤 9999"), source("Hindi 1080p 8 GB 👤 9999"),
            source("Hindi 1080p CAM 2 GB 👤 9999"), source("English 1080p 2 GB 👤 9999"))
        assertEquals(listOf(valid, unsafe.last()), MoonCatSourcePolicy.instantOrder(unsafe + valid, "hi"))
    }
    @Test fun `other known sizes remain fallbacks before unknown sizes`() {
        val unknown = source("Hindi 1080p 3.9 GB 👤 500").copy(infoHash = "unknown")
        val clean = source("Hindi 1080p WEB-DL 1.4 GB 👤 50").copy(infoHash = "clean")
        val direct = source("Hindi 1080p WEB-DL", "https://media.example/video")
        assertEquals(listOf(unknown, clean, direct), MoonCatSourcePolicy.instantOrder(
            listOf(unknown, clean, direct), "hi"))
    }
    @Test fun `readiness order prioritizes well seeded candidates`() {
        val highResolution = source("English 720p 👤 126 2 GB")
        val wellSeeded = source("English 1080p 👤 656 1.3 GB").copy(infoHash = "second")
        assertEquals(wellSeeded, MoonCatSourcePolicy.readinessOrder(listOf(highResolution, wellSeeded), "en").first())
    }
    @Test fun `display limit accepts five GB and excludes files above six gigabytes`() {
        assertTrue(MoonCatSourcePolicy.withinUserSizeLimit(source("Film 1080p 450 MB")))
        assertTrue(MoonCatSourcePolicy.withinUserSizeLimit(source("Film 1080p 4 GB")))
        assertTrue(MoonCatSourcePolicy.withinUserSizeLimit(source("Film 1080p 5 GB")))
        assertFalse(MoonCatSourcePolicy.withinUserSizeLimit(source("Film 1080p 8 GB")))
        assertTrue(MoonCatSourcePolicy.withinUserSizeLimit(source("Film size unknown")))
        assertFalse(MoonCatSourcePolicy.visibleSource(source("Film 2160p 2 GB")))
        assertFalse(MoonCatSourcePolicy.visibleSource(source("Film UHD 2 GB")))
        assertTrue(MoonCatSourcePolicy.visibleSource(source("Film 1080p 1.3 GB")))
        assertTrue(MoonCatSourcePolicy.visibleSource(source("Film 1080p 900 MB")))
        assertTrue(MoonCatSourcePolicy.visibleSource(source("Film 720p 450 MB")))
        assertTrue(MoonCatSourcePolicy.visibleSource(source("Film 480p 250 MB")))
        assertTrue(MoonCatSourcePolicy.visibleSource(source("Film 1080p 6 GB")))
        assertFalse(MoonCatSourcePolicy.visibleSource(source("Film 1080p 6.1 GB")))
        assertTrue(MoonCatSourcePolicy.visibleSource(source("Film 1080p CAM 450 MB")))
        assertTrue(MoonCatSourcePolicy.visibleSource(source("Film 1440p 2 GB")))
        assertTrue(MoonCatSourcePolicy.visibleSource(source("Film 1080p size unknown")))
        assertFalse(MoonCatSourcePolicy.visibleSource(source("Film 8K 3 GB")))
    }
    @Test fun `episode numbers and sizes do not masquerade as 4k resolution`() {
        assertTrue(MoonCatSourcePolicy.suitable(source("Serial Episode 2160 Hindi 480p 2160 MB")))
        assertFalse(MoonCatSourcePolicy.suitable(source("Film 3840x2160 Hindi")))
    }
    @Test fun `older serial SD sources remain manual choices`() {
        val hd = source("720p Hindi")
        val sd = source("480p Hindi 250 MB")
        assertTrue(MoonCatSourcePolicy.suitable(sd))
        assertTrue(MoonCatSourcePolicy.playbackCandidates(listOf(sd, hd)).isEmpty())
    }
    @Test fun `external provider pages remain manual choices and never autoplay`() {
        val link = source("Official provider").copy(infoHash = null, externalUrl = "https://provider.example/show")
        assertTrue(MoonCatSourcePolicy.suitable(link))
        assertTrue(MoonCatSourcePolicy.playbackCandidates(listOf(link)).isEmpty())
    }
    @Test fun `availability beats transport without overriding Hindi preference`() {
        val hindiHttp = source("1080p Hindi WEB-DL", "https://cdn.example/movie")
        val hindiTorrent = source("1080p Hindi WEB-DL 👤 999")
        val englishHttp = source("1080p English WEB-DL", "https://cdn.example/english")
        assertEquals(listOf(hindiTorrent, hindiHttp, englishHttp), MoonCatSourcePolicy.rank(
            listOf(englishHttp, hindiTorrent, hindiHttp), "hi"))
    }
    @Test fun `probe slots include free HTTP Hindi torrents and English fallbacks`() {
        val http = source("1080p Hindi", "https://cdn.example/movie")
        val torrent = source("1080p Hindi").copy(infoHash = "hindi")
        val english = source("1080p English").copy(infoHash = "english")
        val streams = listOf(torrent, english, http)
        assertEquals(listOf(http), MoonCatSourcePolicy.probePool(streams, 0, "hi"))
        assertEquals(listOf(torrent), MoonCatSourcePolicy.probePool(streams, 2, "hi"))
        assertEquals(listOf(english), MoonCatSourcePolicy.probePool(streams, 6, "hi"))
    }
    @Test fun `unlabelled source cannot bypass the structured resolution cap`() {
        assertFalse(MoonCatSourcePolicy.suitable(source("Video").copy(qualityValue = 2160)))
        listOf("UHD Hindi", "Ultra HD English", "3840x2160 Hindi", "4-K", "4320p", "8K")
            .forEach { assertFalse(it, MoonCatSourcePolicy.suitable(source(it))) }
        assertTrue(MoonCatSourcePolicy.suitable(source("1440p")))
    }

    @Test fun `playback candidates keep original language fallbacks after Hindi and English`() {
        val hi = source("720p Hindi")
        val en = source("1080p English")
        val unknown = source("1080p")
        assertEquals(listOf(en, unknown, source("1080p French")), MoonCatSourcePolicy.playbackCandidates(
            listOf(en, unknown, source("1080p French"), hi)))
    }

    @Test fun `availability outranks release branding at equal resolution`() {
        val clean = source("1080p WEB-DL Hindi 👤 100")
        val unknown = source("1080p Hindi 👤 900")
        assertEquals(unknown, MoonCatSourcePolicy.rank(listOf(unknown, clean)).first())
    }
    @Test fun `provider branding does not misclassify an explicitly1080 release as4k`() {
        assertTrue(MoonCatSourcePolicy.suitable(source("4KHDHub 1080p Hindi WEB-DL 3 GB")))
        assertTrue(MoonCatSourcePolicy.suitable(source("1080p UHD BluRay Hindi 3 GB")))
        assertFalse(MoonCatSourcePolicy.suitable(source("4KHDHub 2160p Hindi 3 GB")))
    }

    @Test fun `4k is blocked but camera releases remain selectable`() {
        listOf("Film 2160p 3 GB", "Film 4K 2 GB")
            .forEach { assertFalse(it, MoonCatSourcePolicy.suitable(source(it))) }
        listOf("Film 1080p CAM", "Film 1080p TeleSync", "Film 720p PreDVD")
            .forEach { assertTrue(it, MoonCatSourcePolicy.suitable(source(it))) }
        assertTrue(MoonCatSourcePolicy.suitable(source("Film Hindi English Japanese 1080p 2.5 GB")))
    }
    @Test fun `ranking prefers1080 then720 without removing multi audio releases`() {
        val ranked = MoonCatSourcePolicy.rank(listOf(source("Unknown"), source("720p"), source("1080p multi audio")))
        assertEquals(listOf("1080p multi audio", "720p", "Unknown"), ranked.map { it.name })
    }
    @Test fun `episode size limit applies even without parsed client metadata`() {
        assertFalse(MoonCatSourcePolicy.suitable(source("1080p 5 GB"), 4_000_000_000L))
        assertTrue(MoonCatSourcePolicy.suitable(source("1080p 3 GB"), 4_000_000_000L))
    }
    @Test fun `Hindi preference prioritizes Hindi over English1080 and rejects known wrong audio`() {
        val hindi = source("Hindi 720p")
        val english = source("English 1080p")
        val unknown = source("1080p unlabelled")
        assertEquals(listOf(hindi), MoonCatSourcePolicy.forPreferredLanguage(listOf(english, unknown, hindi), "hi"))
        assertEquals(listOf(english), MoonCatSourcePolicy.forPreferredLanguage(listOf(english, unknown), "hi"))
        assertEquals(listOf(english), MoonCatSourcePolicy.forPreferredLanguage(listOf(english), "hi"))
    }
    @Test fun `audio inspection obeys the six GB and 4K limit`() {
        val largeDub = source("Hindi 1080p REMUX 18 GB", "https://cdn.example/large.mkv")
        assertFalse(MoonCatSourcePolicy.suitable(largeDub))
        assertFalse(MoonCatSourcePolicy.canInspectAudio(largeDub))
        assertTrue(MoonCatSourcePolicy.audioInspectionCandidates(listOf(largeDub), "hi").isEmpty())
        assertFalse(MoonCatSourcePolicy.canInspectAudio(source("Hindi 2160p 4K")))
        assertFalse(MoonCatSourcePolicy.canInspectAudio(source("Hindi 8K 4320p"), allow4k = true))
        assertFalse(MoonCatSourcePolicy.canInspectAudio(source("Hindi 4K 2160p"), allow4k = true))
        assertTrue(MoonCatSourcePolicy.canInspectAudio(source("Hindi HDCAM 1080p 5 GB")))
    }

    @Test fun `known size above six GB is blocked but 6 GB exactly is allowed`() {
        assertTrue(MoonCatSourcePolicy.visibleSource(source("1080p 6 GB")))
        assertFalse(MoonCatSourcePolicy.visibleSource(source("1080p 6.01 GB")))
        assertFalse(MoonCatSourcePolicy.visibleSource(source("720p 7 GiB")))
    }
    @Test fun `CAM with many peers does not outrank clean release at same resolution`() {
        val cam = source("Hindi CAM 1080p seeds: 9999").copy(infoHash = "cam")
        val web = source("Hindi WEB-DL 1080p seeds: 100").copy(infoHash = "web")
        assertEquals(web, MoonCatSourcePolicy.rank(listOf(cam, web), "hi").first())
    }
    @Test fun `decimal and binary size units differ`() {
        assertEquals(7_000_000_000L, MoonCatSourcePolicy.sizeBytes(source("7 GB")))
        assertEquals(7_516_192_768L, MoonCatSourcePolicy.sizeBytes(source("7 GiB")))
        assertEquals(700_000_000L, MoonCatSourcePolicy.sizeBytes(source("700 MB")))
    }
    @Test fun `subtitle labels cannot establish Hindi dubbed audio`() {
        assertFalse(MoonCatSourcePolicy.advertisesAudio(source("English 1080p | Subtitles: Hindi"), "hi"))
        assertFalse(MoonCatSourcePolicy.advertisesAudio(source("Japanese 1080p Hindi Subs"), "hi"))
        assertTrue(MoonCatSourcePolicy.advertisesAudio(source("Film.1080p.HIN-ENG.WEB-DL"), "hi"))
        assertTrue(MoonCatSourcePolicy.advertisesAudio(source("Film [HI + EN] BluRay"), "en"))
    }
    @Test fun `CAM TS and PreDVD releases remain available under six GB`() {
        listOf("HD-CAM 1080p 5 GB", "HDTS Hindi 4 GB", "HDTC 5 GB", "HQCAM 1080p", "HQ-TS Hindi", "TSRip", "PDVDRip", "TS 1080p", "TC Hindi", "PreDVD 1080p").forEach {
            assertTrue(it, MoonCatSourcePolicy.suitable(source(it)))
        }
        assertTrue(MoonCatSourcePolicy.suitable(source("BluRay 1080p Hindi English 5 GB")))
        assertTrue(MoonCatSourcePolicy.suitable(source("WEBRip 1080p 2 GB")))
    }
    @Test fun `English dub beats Japanese original when Hindi is absent`() {
        val en = source("English 720p"); val ja = source("Japanese 1080p")
        assertEquals(listOf(en), MoonCatSourcePolicy.forPreferredLanguage(listOf(ja,en), "hi"))
    }
    @Test fun `torrent availability breaks ties within a quality tier`() {
        val low = source("1080p Hindi 👤 2"); val high = source("1080p Hindi 👤 240")
        assertEquals(high, MoonCatSourcePolicy.rank(listOf(low, high)).first())
    }
    @Test fun `cached camera files are rejected even when language and size match`() {
        assertFalse(MoonCatSourcePolicy.reusableRelease("1080p", "Movie.HDCAM.Hindi.mkv", 5_000_000_000L, "hi", 7_000_000_000L))
        assertFalse(MoonCatSourcePolicy.reusableRelease("1080p", "Movie.Japanese.WEB-DL.mkv", null, "hi", 7_000_000_000L))
        assertTrue(MoonCatSourcePolicy.reusableRelease("1080p", "Movie.HIN.ENG.WEB-DL.mkv", 2_000_000_000L, "hi", 7_000_000_000L))
    }
    @Test fun `catalogue preferences never exclude playable audio languages`() {
        assertTrue(MoonCatSourcePolicy.suitable(source("Tamil Telugu 1080p")))
        assertTrue(MoonCatSourcePolicy.suitable(source("Japanese 1080p")))
        assertTrue(MoonCatSourcePolicy.suitable(source("Tamil Hindi English 1080p")))
        assertTrue(MoonCatSourcePolicy.suitable(source("1080p")))
    }
    @Test fun `legacy 4k setting cannot override the hard ban`() {
        val uhd = source("English 2160p WEB-DL 5 GB", "https://example.com/4k")
        assertFalse(MoonCatSourcePolicy.suitable(uhd))
        assertFalse(MoonCatSourcePolicy.suitable(uhd, allow4k = true))
        assertFalse(MoonCatSourcePolicy.suitable(uhd.copy(url = null, infoHash = "abc"), allow4k = true))
        assertFalse(MoonCatSourcePolicy.suitable(source("English 8K", "https://example.com/8k"), allow4k = true))
        assertFalse(MoonCatSourcePolicy.suitable(source("English 4K REMUX", "https://example.com/remux"), allow4k = true))
    }

    @Test fun `autoplay skips a dead full HD swarm and a lower resolution source`() {
        val dead = source("Hindi 1080p seeds: 0").copy(infoHash = "dead")
        val live = source("Hindi 720p seeds: 250").copy(infoHash = "live")
        assertTrue(MoonCatSourcePolicy.instantOrder(listOf(dead, live), "hi").isEmpty())
    }

    @Test fun `unknown availability is preferable to an explicitly dead swarm`() {
        val dead = source("Hindi 1080p seeds: 0").copy(infoHash = "dead")
        val unknown = source("Hindi 1080p").copy(infoHash = "unknown")
        assertEquals(unknown, MoonCatSourcePolicy.instantOrder(listOf(dead, unknown), "hi").first())
    }

    @Test fun `full HD beats a larger lower resolution swarm`() {
        val weak = source("Hindi 1080p seeds: 2").copy(infoHash = "weak")
        val live = source("Hindi 720p seeds: 500").copy(infoHash = "live")
        assertEquals(weak, MoonCatSourcePolicy.instantOrder(listOf(weak, live), "hi").first())
    }

}
