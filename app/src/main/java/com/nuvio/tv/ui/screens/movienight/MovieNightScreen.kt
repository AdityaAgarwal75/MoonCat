package com.nuvio.tv.ui.screens.movienight

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.google.gson.Gson
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.util.parseRuntimeMinutes
import com.nuvio.tv.ui.screens.home.HomeViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Date

@Composable
internal fun MovieNightScreen(home: HomeViewModel, play: (NightTitle) -> Unit, startPair: (String) -> Unit,
                             completedFirst: Boolean, clearCompletion: () -> Unit) {
    val profile by home.profileManager.activeProfileId.collectAsStateWithLifecycle()
    key(profile) {
        val state by home.uiState.collectAsStateWithLifecycle()
        val pool = remember(state.catalogRows, state.continueWatchingItems) {
            nightTitles(state.catalogRows.flatMap { it.items }, state.continueWatchingItems)
        }
        MovieNightContent(profile, pool, play, startPair, completedFirst, clearCompletion) { item ->
            val result = withTimeoutOrNull(2200) {
                home.metaRepository.getMetaFromAllAddons(item.type, item.id).first { it !is NetworkResult.Loading }
            }
            if (result is NetworkResult.Success) {
                val meta = result.data
                val runtime = if (item.episode == null) parseRuntimeMinutes(meta.runtime)
                    else meta.videos.firstOrNull { it.id == item.video }?.runtime
                val left = runtime?.let { it - (item.positionMs / 60_000).toInt() }?.takeIf { it > 0 }
                item.copy(minutes = item.minutes ?: left, directors = meta.director,
                    genres = meta.genres.ifEmpty { item.genres }, cast = meta.cast)
            } else null
        }
    }
}

@Composable
internal fun MovieNightContent(profile: Int, pool: List<NightTitle>, play: (NightTitle) -> Unit,
                              startPair: (String) -> Unit, completedFirst: Boolean, clearCompletion: () -> Unit,
                              details: suspend (NightTitle) -> NightTitle?) {
    val context = LocalContext.current
    val preferences = remember(profile) { context.getSharedPreferences("movie-night-$profile", 0) }
    val gson = remember { Gson() }
    var second by remember { mutableStateOf(runCatching {
        gson.fromJson(preferences.getString("second", null), NightTitle::class.java)
    }.getOrNull()) }
    fun saveSecond(value: NightTitle?) {
        second = value
        preferences.edit().apply { if (value == null) remove("second") else putString("second", gson.toJson(value)) }.apply()
    }
    var page by rememberSaveable { mutableStateOf("menu") }
    var firstId by rememberSaveable { mutableStateOf("") }
    var breakMinutes by rememberSaveable { mutableIntStateOf(0) }
    var limit by rememberSaveable { mutableIntStateOf(45) }
    var until by rememberSaveable { mutableLongStateOf(0L) }
    var voters by rememberSaveable { mutableIntStateOf(2) }
    var ballot by rememberSaveable { mutableStateOf("") }
    var decidingVotes by rememberSaveable { mutableStateOf(arrayListOf<Int>()) }
    var scores by rememberSaveable { mutableStateOf(arrayListOf<Int>()) }
    val cards = remember(ballot) { runCatching { gson.fromJson(ballot, Array<NightTitle>::class.java)?.toList() }.getOrNull().orEmpty() }
    val enriched = remember { mutableStateMapOf<String, NightTitle>() }
    val titles = pool.map { enriched[it.video] ?: it }
    val films = titles.filter { it.type == "movie" }
    val firstFilm = films.firstOrNull { it.id == firstId }
    LaunchedEffect(page, pool) {
        if (page !in listOf("time", "pair", "companions")) return@LaunchedEffect
        for (item in pool.filter { it.minutes == null || (page != "time" && it.directors.isEmpty()) }.take(16)) {
            if (item.video in enriched) continue
            details(item)?.let { enriched[item.video] = it }
        }
    }
    LaunchedEffect(completedFirst) { if (completedFirst) { page = "second"; clearCompletion() } }
    fun back() { page = when (page) { "companions" -> "pair"; "ballot", "result" -> "players"; else -> "menu" } }
    BackHandler(enabled = page != "menu", onBack = ::back)
    val heading = when (page) {
        "time" -> "Finish by…"
        "players", "ballot", "result" -> "Pass the Remote"
        "pair", "companions", "second" -> "Double Feature"
        else -> "Movie Night"
    }
    val focus = remember(page, scores.size, decidingVotes.size) { FocusRequester() }
    LaunchedEffect(focus) { withFrameNanos { }; runCatching { focus.requestFocus() } }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(page) {
        if (page == "time") while (true) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(60_000L - now % 60_000L)
        }
    }
    val timeFormat = remember(context) { DateFormat.getTimeFormat(context) }
    Column(Modifier.fillMaxSize().padding(start = 88.dp, end = 32.dp, top = 28.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(heading, style = MaterialTheme.typography.headlineLarge)
        when (page) {
            "menu" -> {
                NightButton("Finish by…", focus) { page = "time" }
                NightButton("Pass the Remote") { page = "players" }
                NightButton("Double Feature") { page = "pair" }
                second?.let { NightButton("Saved second film · ${it.name}") { page = "second" } }
            }
            "time" -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(45, 90, 120).forEachIndexed { i, minutes ->
                        NightButton("$minutes min", if (i == 0) focus else null) { limit = minutes; until = 0 }
                    }
                    NightButton("Pick end time") {
                        val now = java.util.Calendar.getInstance()
                        android.app.TimePickerDialog(context, { _, hour, minute ->
                            val end = java.util.Calendar.getInstance().apply {
                                set(java.util.Calendar.HOUR_OF_DAY, hour); set(java.util.Calendar.MINUTE, minute)
                                set(java.util.Calendar.SECOND, 0)
                                if (timeInMillis <= System.currentTimeMillis()) add(java.util.Calendar.DATE, 1)
                            }
                            until = end.timeInMillis
                        }, now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE), DateFormat.is24HourFormat(context)).show()
                    }
                }
                val budget = if (until > 0) ((until - now) / 60_000).toInt() else limit
                Text(if (until > 0) "Finish by ${timeFormat.format(Date(until))}" else "Up to $limit minutes")
                val picks = timedPicks(titles, budget)
                if (picks.isEmpty()) Text("No titles with a known runtime fit yet. Try a longer window.")
                picks.forEach { pick -> NightButton("${pick.label} · ends ${timeFormat.format(Date(now + pick.minutes!! * 60_000L))}") { play(pick) } }
            }
            "players" -> {
                Text("Pass one remote around. Everyone rates the same five posters.")
                if (films.isEmpty()) Text("Open a movie catalogue to find films for your ballot.")
                (2..4).forEach { n -> NightButton("$n people", if (n == 2) focus else null, films.isNotEmpty()) {
                    voters = n; scores = arrayListOf(); decidingVotes = arrayListOf(); ballot = gson.toJson(films.shuffled().take(5)); page = "ballot"
                } }
            }
            "ballot" -> cards.getOrNull(scores.size % cards.size.coerceAtLeast(1))?.let { card ->
                Text("Person ${scores.size / cards.size + 1} of $voters · Film ${scores.size % cards.size + 1} of ${cards.size}")
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(card.poster, card.name, Modifier.size(120.dp, 170.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(card.name, style = MaterialTheme.typography.headlineSmall)
                        listOf("Yes" to 2, "Maybe" to 1, "Skip" to 0).forEachIndexed { i, (label, score) ->
                            NightButton(label, if (i == 0) focus else null) {
                                scores = ArrayList(scores + score)
                                if (scores.size == cards.size * voters) page = "result"
                            }
                        }
                    }
                }
            }
            "result" -> {
                val tied = voteWinners(cards.size, scores)
                val runoffComplete = decidingVotes.size >= voters
                val final = if (tied.size <= 1 || !runoffComplete) tied else {
                    val counts = decidingVotes.groupingBy { it }.eachCount()
                    tied.filter { counts[it] == counts.values.maxOrNull() }
                }
                val voting = tied.size > 1 && !runoffComplete
                Text(when {
                    tied.isEmpty() -> "Everyone skipped these films."
                    voting -> "Final vote · Person ${decidingVotes.size + 1} of $voters, choose one."
                    final.size > 1 -> "Still tied. Choose together."
                    else -> "Your group pick"
                })
                final.forEachIndexed { i, index ->
                    NightButton(cards[index].name, if (i == 0) focus else null) {
                        if (voting) decidingVotes = ArrayList(decidingVotes + index) else play(cards[index])
                    }
                }
                NightButton("New ballot", if (final.isEmpty()) focus else null) { page = "players" }
            }
            "pair", "companions" -> {
                val pickingFirst = page == "pair"
                Text(if (pickingFirst) "Choose your first film" else "A companion for ${firstFilm?.name.orEmpty()}")
                if (!pickingFirst) NightButton(if (breakMinutes == 0) "Add a 10-minute break" else "Remove 10-minute break", focus) {
                    breakMinutes = if (breakMinutes == 0) 10 else 0
                }
                val choices = if (pickingFirst) films else films.filter { firstFilm != null && it.id != firstFilm.id && connection(firstFilm, it) != null }
                    .sortedBy { if (firstFilm != null && connection(firstFilm, it)?.startsWith("Both") == true) 1 else 0 }
                if (choices.isEmpty()) Text("No matching films in your loaded catalogues yet.")
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(6.dp)) {
                    items(choices, key = { it.video }) { candidate ->
                        val reason = firstFilm?.let { connection(it, candidate) }.orEmpty()
                        val total = firstFilm?.minutes?.let { a -> candidate.minutes?.let { b -> a + b + breakMinutes } }
                        NightButton(if (pickingFirst) candidate.name else "${candidate.name} · $reason · ${total?.let { "$it min total" } ?: "runtime unknown"}",
                            if (pickingFirst && candidate == choices.first()) focus else null) {
                            if (pickingFirst) { firstId = candidate.id; page = "companions" }
                            else if (firstFilm != null) {
                                saveSecond(candidate); startPair(firstFilm.id); play(firstFilm)
                            }
                        }
                    }
                }
            }
            "second" -> {
                second?.let { film ->
                    Text(film.name, style = MaterialTheme.typography.headlineSmall)
                    NightButton("Start second film", focus) { saveSecond(null); page = "menu"; play(film) }
                    NightButton("Pick another") { page = if (firstFilm == null) "pair" else "companions" }
                    NightButton("Save for tomorrow") { page = "menu" }
                } ?: NightButton("Choose a pair", focus) { page = "pair" }
            }
        }
    }
}

@Composable
private fun NightButton(label: String, focus: FocusRequester? = null, enabled: Boolean = true, click: () -> Unit) {
    Button(onClick = click, enabled = enabled, modifier = if (focus == null) Modifier else Modifier.focusRequester(focus)) {
        Text(label)
    }
}
