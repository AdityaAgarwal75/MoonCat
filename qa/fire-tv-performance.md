# Fire TV release comparison

Use the same test stick, profile, catalogue ordering, network and fixture for every build. Install the signed builds in ascending version order on a test stick beginning at alpha.10. Complete onboarding, put a stable fixture poster on the first Home row, and visit Home once to prime the profile. Include separate fresh-install results. Record the Fire TV model, OS, layout, display refresh rate and network condition.

The self-instrumenting benchmark in the baselineprofile module runs independently of the installed MoonCat app on Android API 28 or later. Build the helper with `bash gradlew :baselineprofile:assembleBenchmarkRelease`, install the resulting test helper APK on the test stick, then run the following against each already-installed build. Supply the accessible title of a real poster in the fixture. If the profile picker appears on launch, supply its label using an additional `-e profile "Profile name"` argument.

```sh
adb shell am instrument -w -e class com.nuvio.tv.baselineprofile.FireTvHomeBenchmark -e measureHome true -e poster "Fixture film" com.nuvio.tv.baselineprofile/androidx.test.runner.AndroidJUnitRunner
```

Retain the full JSON from each run. It includes all twenty cold-start samples, the median time until the fixture poster is visible and focusable, and the 95th percentile from 120 D-pad focus events. Accessibility timestamps measure logical focus. Confirm the visible highlight using a frame trace or high-speed recording during a held D-pad scroll. If focus never moves, the run fails.

For alpha.12 and alpha.13, require a median cold Home time no greater than alpha.10 and at most 80% of alpha.11. Require the 95th percentile for visible focus within 100 ms. Repeat browsing on slow Wi-Fi, with a timed-out catalogue, and with a large watchlist. Open details, change rows, and return. Check the exact focused card before and after refreshing.

Play the same controlled movie and episode on each build. Record Play to first frame, seek recovery, rebuffer count and total time, and process memory before and after repeated navigation. The candidate logs source lookup and selection under `MoonCatTiming`. The player records initialization to first frame and rebuffer events in its playback diagnostics. Preserve the timings separately. Test actual decoding, subtitle restoration after Catch That Line, and remaining paused after the Intermission timer expires.
