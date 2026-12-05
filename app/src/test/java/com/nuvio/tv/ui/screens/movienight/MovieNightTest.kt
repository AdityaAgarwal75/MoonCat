package com.nuvio.tv.ui.screens.movienight

import org.junit.Assert.*
import org.junit.Test

class MovieNightTest {
    private val movie = NightTitle("a", "a", "Film", "movie", 60, null)
    @Test fun timedPicksUseRemainingMinutesAndExcludeUnknowns() {
        val resumed = movie.copy(video = "b", minutes = 12, positionMs = 40_000L)
        val choices = listOf(movie, resumed, movie.copy(minutes = null), movie.copy(minutes = 100))
        assertEquals(listOf(resumed), timedPicks(choices, 45))
        assertEquals(listOf(resumed, movie), timedPicks(choices, 60))
    }
    @Test fun ballotsHandleVetoesAndTies() {
        assertEquals(emptyList<Int>(), voteWinners(2, listOf(0, 0, 0, 0)))
        assertEquals(listOf(0, 1), voteWinners(2, listOf(2, 1, 0, 1)))
        assertEquals(listOf(1), voteWinners(3, listOf(0, 2, 1, 0, 1, 0)))
        assertEquals(emptyList<Int>(), voteWinners(2, listOf(2)))
    }
    @Test fun companionsExplainTheStrongestConnection() {
        val pair = movie.copy(directors = listOf("A Director"), genres = listOf("Drama"))
        assertEquals("Directed by A Director", connection(pair, pair.copy(directors = listOf("a director"))))
        assertNull(connection(movie, movie))
    }
}
