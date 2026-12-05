package com.nuvio.tv.ui.screens.movienight

import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.ui.screens.player.IntermissionDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MovieNightRemoteTest {
    @get:Rule val ui = createComposeRule()
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val films = listOf(
        NightTitle("one", "one", "Short film", "movie", 43, null, directors = listOf("Kim")),
        NightTitle("two", "two", "Long film", "movie", 97, null, directors = listOf("Kim")),
        NightTitle("three", "three", "Unknown runtime", "movie", null, null)
    )
    private var played: NightTitle? = null
    private var paired: String? = null
    private var completed by mutableStateOf(false)

    private fun open() {
        instrument.targetContext.getSharedPreferences("movie-night-9191", 0).edit().clear().commit()
        ui.setContent {
            NuvioTheme {
                MovieNightContent(9191, films, { played = it }, { paired = it }, completed, { completed = false }) { null }
            }
        }
    }

    @Test fun remoteOpensTimedPicksAndPlaysOnlyAFittingFilm() {
        open()
        ui.onNodeWithText("Finish by…").assertIsFocused()
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        ui.onNodeWithText("Up to 45 minutes").assertExists()
        ui.onNodeWithText("Long film", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Short film", substring = true).performClick()
        ui.runOnIdle { assertEquals("one", played?.video) }
    }

    @Test fun tiedGroupBallotUsesOneFinalVotePerPerson() {
        open()
        ui.onNodeWithText("Pass the Remote").performClick()
        ui.onNodeWithText("2 people").performClick()
        repeat(6) { ui.onNodeWithText("Yes").performClick() }
        ui.onNodeWithText("Final vote · Person 1", substring = true).assertExists()
        repeat(2) { ui.onNodeWithText("Short film").performClick() }
        ui.onNodeWithText("Your group pick").assertExists()
        ui.onNodeWithText("Short film").performClick()
        ui.runOnIdle { assertEquals("one", played?.id) }
    }

    @Test fun firstFilmFinishesAndSecondCanBeSavedThenPlayed() {
        open()
        ui.onNodeWithText("Double Feature").performClick()
        ui.onNodeWithText("Short film").performClick()
        ui.onNodeWithText("Add a 10-minute break").performClick()
        ui.onNodeWithText("Long film · Directed by Kim · 150 min total").performClick()
        ui.runOnIdle { assertEquals("one", paired); assertEquals("one", played?.id); completed = true }
        ui.onNodeWithText("Save for tomorrow").performClick()
        ui.onNodeWithText("Saved second film · Long film").performClick()
        ui.onNodeWithText("Start second film").performClick()
        ui.runOnIdle { assertEquals("two", played?.id) }
    }

    @Test fun leavingIntermissionWithBackDoesNotResume() {
        var resumed = false
        var dismissed = false
        ui.setContent { NuvioTheme { IntermissionDialog({ dismissed = true }, { resumed = true }) } }
        ui.onNodeWithText("5 min").performClick()
        ui.onNodeWithText("Resume film").assertExists()
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        ui.runOnIdle { assertTrue(dismissed); assertFalse(resumed) }
    }
}
