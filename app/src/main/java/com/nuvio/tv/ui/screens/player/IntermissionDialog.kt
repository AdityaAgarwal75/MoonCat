package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.nuvio.tv.R
import kotlinx.coroutines.delay

@Composable
internal fun IntermissionDialog(onBack: () -> Unit, onResume: () -> Unit) {
    var deadline by rememberSaveable { mutableLongStateOf(0L) }
    var seconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(deadline) {
        if (deadline > 0) do {
            seconds = ((deadline - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0L)
            if (seconds > 0) delay(1000)
        } while (seconds > 0)
    }
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focus = remember(deadline) { FocusRequester() }
        LaunchedEffect(focus) { withFrameNanos { }; focus.requestFocus() }
        Column(Modifier.fillMaxSize().background(Color(0xff100f15)), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.mooncat_sleepy_icon), null, Modifier.size(96.dp))
            Spacer(Modifier.height(12.dp))
            Text(when { deadline == 0L -> "MoonCat Intermission"; seconds == 0L -> "Ready to resume"
                else -> "%d:%02d".format(seconds / 60, seconds % 60) }, color = Color.White)
            Spacer(Modifier.height(16.dp))
            if (deadline == 0L) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(5, 10, 15).forEachIndexed { i, minutes ->
                    Button(onClick = { deadline = SystemClock.elapsedRealtime() + minutes * 60_000L },
                        modifier = if (i == 0) Modifier.focusRequester(focus) else Modifier) { Text("$minutes min") }
                }
            } else Button(onClick = onResume, modifier = Modifier.focusRequester(focus)) { Text("Resume film") }
        }
    }
}
