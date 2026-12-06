package com.nuvio.tv.core.mooncat

import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import android.os.SystemClock
import android.view.SurfaceView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class FirstFrameRaceTest {
    @Test fun lateHttpSourceRendersWhileTorrentIsStalled() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val direct = Stream("1080p English", null, null, "http://127.0.0.1:8914/film.mp4", null,
            null, null, null, null, "Fixture HTTP", null)
        val torrent = direct.copy(url = null, infoHash = "1".repeat(40), addonName = "Fixture torrent")
        val start = SystemClock.elapsedRealtime()
        var cancelled = false
        val result = PlaybackSourceSession().discoverAndSelect(
            discovery = flow {
                emit(listOf(torrent))
                delay(150)
                emit(listOf(torrent, direct))
            }, language = "en", probeDirect = { MoonCatSourceRace.choose(it, "en") },
            prepareTorrent = { try { awaitCancellation() } finally { cancelled = true } }
        )
        assertEquals(direct, result.stream)
        assertTrue(cancelled)
        val selected = SystemClock.elapsedRealtime()
        val frame = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val activity = ActivityScenario.launch(ComponentActivity::class.java)
        lateinit var player: ExoPlayer
        try {
            activity.onActivity { host ->
                val surface = SurfaceView(host)
                host.setContentView(surface)
                player = ExoPlayer.Builder(instrument.targetContext).build()
                player.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { frame.countDown() }
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_ENDED) ended.countDown()
                    }
                })
                player.setVideoSurfaceView(surface)
                player.setMediaItem(MediaItem.fromUri(requireNotNull(result.stream?.url)))
                player.prepare()
                player.play()
            }
            assertTrue("First frame", frame.await(15, TimeUnit.SECONDS))
            println("Fixture lookup to selection ${selected - start} ms; lookup to frame ${SystemClock.elapsedRealtime() - start} ms")
            assertTrue("Playback reaches end", ended.await(15, TimeUnit.SECONDS))
        } finally {
            instrument.runOnMainSync { player.release() }
            activity.close()
        }
    }
}
