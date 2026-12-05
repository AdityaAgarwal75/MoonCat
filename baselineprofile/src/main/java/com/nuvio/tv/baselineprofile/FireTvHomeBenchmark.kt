package com.nuvio.tv.baselineprofile

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.math.ceil

/** Run against each already-installed release on the SAME stick with a repeatable, named Home poster. */
class FireTvHomeBenchmark {
    @Test fun coldHomeAndRemoteFocus() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Requires a configured Fire TV fixture", args.getString("measureHome") == "true")
        val clickProfile = args.getString("profile")
        val title = requireNotNull(args.getString("poster")) { "Supply the first focusable fixture poster title" }
        val target = args.getString("appPackage") ?: "dev.mooncat.tv.v2"
        require(target.matches(Regex("[A-Za-z0-9_.]+")))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val device = UiDevice.getInstance(instrumentation)
        val launcher = device.executeShellCommand("cmd package resolve-activity --brief -a android.intent.action.MAIN " +
            "-c android.intent.category.LEANBACK_LAUNCHER -p $target").trim().lineSequence().last()
        require(launcher.startsWith("$target/")) { "No TV launch activity for $target" }
        val startup = mutableListOf<Long>()
        val moves = mutableListOf<Long>()
        val description = By.pkg(target).desc(title)
        val text = By.pkg(target).text(title)
        val config = Configurator.getInstance()
        val previousIdleTimeout = config.waitForIdleTimeout
        config.waitForIdleTimeout = 0
        try {
            repeat(20) {
                device.executeShellCommand("am force-stop $target")
                device.pressHome()
                val start = SystemClock.uptimeMillis()
                device.executeShellCommand("am start -n $launcher")
                // UI Automator's default idle wait can obscure short transitions.
                val deadline = start + 30_000
                var ready = false
                var profileSelected = false
                while (!ready && SystemClock.uptimeMillis() < deadline) {
                    if (clickProfile != null && !profileSelected) {
                        val option = device.findObject(By.pkg(target).text(clickProfile))
                        if (option != null) {
                            option.click()
                            profileSelected = true
                        }
                    }
                    var node = device.findObject(description) ?: device.findObject(text)
                    while (node != null) {
                        if ((node.isFocusable || node.isFocused) && node.isClickable && node.isEnabled && !node.visibleBounds.isEmpty) {
                            ready = true
                            break
                        }
                        node = node.parent
                    }
                    if (!ready) SystemClock.sleep(25)
                }
                assertTrue("Fixture poster '$title' never became focusable", ready)
                startup += SystemClock.uptimeMillis() - start
                // Wait for Home to settle independently of its readiness timestamp.
                device.wait(Until.hasObject(By.pkg(target).focused(true)), 5_000)
                repeat(6) { turn ->
                    val key = if (turn < 3) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    val pressed = SystemClock.uptimeMillis()
                    val event = automation.executeAndWaitForEvent({
                        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                            val input = KeyEvent(pressed, SystemClock.uptimeMillis(), action, key, 0, 0, -1, 0, 0, InputDevice.SOURCE_DPAD)
                            check(automation.injectInputEvent(input, true))
                        }
                    }, { event -> event.packageName == target && event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED }, 2_000)
                    moves += event.eventTime - pressed
                    SystemClock.sleep(120)
                }
            }
        } finally {
            config.waitForIdleTimeout = previousIdleTimeout
        }
        val sorted = startup.sorted()
        val report = JSONObject().put("model", android.os.Build.MODEL)
            .put("package", target).put("poster", title)
            .put("coldHomeMs", JSONArray(startup)).put("keyToFocusEventMs", JSONArray(moves))
            .put("medianColdHomeMs", (sorted[9] + sorted[10]) / 2.0)
            .put("p95KeyToFocusEventMs", moves.sorted()[ceil(0.95 * moves.size).toInt() - 1])
        instrumentation.sendStatus(0, android.os.Bundle().apply { putString("mooncatBenchmark", report.toString()) })
    }
}
