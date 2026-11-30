package com.nuvio.tv.core.mooncat

import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SourceSearchBudgetTest {
    @Test fun `readiness can use a configured budget beyond the old four second cap`() = runTest {
        val good = source("1080p Hindi", "https://cdn.example/ready")
        val state = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(good), true))
        val result = PlaybackSourceSession().selectWithinBudget(state, "hi", 10_000L,
            { delay(4_800L); good }, { null })
        assertEquals(good, result)
    }

    @Test fun `budget expiration never retries a rejected HTTP source`() = runTest {
        val rejected = source("1080p Hindi", "https://cdn.example/rejected")
        val state = MutableStateFlow(PlaybackSourceSession.Snapshot(listOf(rejected)))
        assertNull(PlaybackSourceSession().selectWithinBudget(state, "hi", 1_000L,
            { null }, { null }))
    }

    @Test fun `source search budgets are finite and preserve normal settings`() {
        assertEquals(1_000L, PlaybackSourceSession.searchBudgetMs(0))
        assertEquals(3_000L, PlaybackSourceSession.searchBudgetMs(3))
        assertEquals(10_000L, PlaybackSourceSession.searchBudgetMs(10))
        assertEquals(30_000L, PlaybackSourceSession.searchBudgetMs(30))
        assertEquals(30_000L, PlaybackSourceSession.searchBudgetMs(Int.MAX_VALUE))
        assertEquals(1_000L, PlaybackSourceSession.searchBudgetMs(-1))
    }


}
