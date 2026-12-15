# Snow Run Mobile V0.18

An experimental native Android controller for Snowball Run. The objective is to maximize points across consecutive runs. No point threshold stops the controller. Snowball size helps estimate pickup eligibility.

## On the phone

1. Open Snow Run Mobile and review the Accessibility disclosure. Enable the service and the floating macro. Choose a mode before pressing START.
2. Open Roblox in landscape. Stand near the Snow Run entrance and tap the floating START control. The selected mode appears on the button. The initial setting is Smart.
3. STOP ends the session. A finite touch already in progress may finish. Turning the macro off hides the overlay and keeps Accessibility enabled. Leaving Roblox, locking the phone or losing permission stops the session. A new START is required.
4. Return to the app to compare scores. **Show recent scores** displays the latest 20 results. Tap a row to enter a correction. Uninstalling or clearing app data removes local history.

| Mode | Movement | What to watch |
| --- | --- | --- |
| Smart | V0.17 visual planner with updated terrain, timer and label handling | Chooses a reachable pickup and checks nearby pickups and follow-ups. This is the default comparison mode. |
| Circle | Inward walk, gradual right turn, then repeated left camera movements while walking | The first turn should be about 90 degrees. Camera sensitivity and joystick settings affect the path. |
| Hybrid | Uses the same arc as Circle and steers toward clusters when the visual evidence is strong | Check whether detours sustain scoring or take the ball away from the useful ring. |

Circle and Hybrid default to a 70% radius and 100% turn strength. Start with Circle to check turn direction. If the first turn goes left, enable **Reverse camera drag**. Lower strength for an overshoot or raise it for an undershoot. The radius slider adjusts the inward approach and the period of the subsequent turns. It is an estimate based on walking time. The app does not know the player's world coordinates.

## Port and navigation

The supplied AutoHotkey script uses relative screen regions, a backward step, a confirmed start button, a GO cue, held W, arrow-key pulses and reward detection. Its regular movement provides a repeatable comparison across randomized layouts. It assumes a fixed spawn heading, forward speed and keyboard camera rate. It cannot tell when a route stops producing points. Global hotkeys, Windows window activation, scan codes and blind reward clicks are omitted from this native implementation.

- The floating button replaces F1 and F2. A finite joystick stroke replaces S or W. A tap uses the matched button center. Camera drags and movement share one Android gesture with overlapping strokes. Each stroke has an end, so the control loop can recheck the active app and analyze a fresh image. There are small gaps between gestures.
- The AHK defaults give 1.85 seconds of inward walking, a 1.35-second gradual turn and about 19.8 seconds per ideal lap. The native controller spreads the initial turn over two strokes and budgets twelve counterturns per lap. The default drag distance is an initial calibration hypothesis. It varies turn spacing as the ball grows. A recovery can change the direction of the arc.
- Oversized items are passable. Large colored components can be excluded from collection proposals without closing the path through them. Broad cliff evidence still changes route cost. Actual stationary scenery and lack of progress can trigger a retreat. Visual classification remains approximate.
- Smart uses growth to protect productive routes. Circle and Hybrid also use recent points per second. Sustained weak scoring can cause a course correction even when many candidates are visible. Hybrid discounts an abrupt reversal while earning points. There is no direct combo multiplier reader or claim about the scoring formula.
- A title and button match authorize Start Run. A partial match uses a separate green fill check. Retries require the menu to remain visible. The service waits at least three seconds after arena detection and checks the central countdown. The End Run template, timer, repeated misses, reward dimming and lobby icon govern transitions. Rewards disappear automatically. No arbitrary screen dismissal taps are sent.
- The visible clock accounts for extra time and adjusts the planning horizon. A stale display starts with a 100-second timeout. New plausible clock readings or scoring progress with a hidden clock can extend it. If both cues disappear for too long, the guard can still end a run. Reaching a score or size does not end a run.

## Score history and privacy

Android SQLite stores completion time, elapsed time, mode, points and reading source in app-private storage. The summary includes all saved runs for each mode and counts how many have a usable result. Average and best include settled readings at 0:00 and manual corrections. Earlier or uncertain samples are estimates and are excluded. Missing readings stay unknown. A cancelled session can end before a result is available.

The score and clock reader uses local templates in `app/src/main/assets/hud.txt`. The first 11 lines are normalized 8 by 10 digit and S patterns. The next 91 lines are binary 48 by 18 clock masks. They were derived from the supplied V0.17 recording. Effects, display scaling and game UI changes can cause errors. Score digits can keep changing after the clock reaches zero. Check the history against the visible HUD during initial testing.

The package and service are unchanged. Accessibility can inspect the active window, capture the whole display and dispatch touch gestures. The service checks that Roblox is foreground before capture and dispatch. Captures are processed in memory. The app has no internet or storage permission. No root, ADB, Wi-Fi debugging, remote OCR or connected computer is needed for operation. Roblox still requires its usual game connection. Use only where automation is permitted.

The original prototype was reported as blocked by Google Play Protect. Keep device protections enabled. A valid APK signature verifies package integrity and does not establish safety.

## Build and verification

Use JDK 17, Gradle 8.9, Android SDK 35, Android Gradle Plugin 8.7.3 and the existing Gradle project. Set ANDROID_HOME to the SDK. Minimum Android API is 30. The GitHub workflow still supports manual builds and pushes to main. It verifies the debug signature and publishes SnowRun-Mobile-APK.

```sh
bash checks/run.sh
gradle --no-daemon assembleDebug testDebugUnitTest lintDebug
```

The JVM checks use the production Java decision engine, production HUD reader, synthetic playfields, interface templates and small local HUD fixtures. They run outside the Android app. The six-digit fixture combines observed glyphs to test parsing beyond 200,000. It is not a recorded game score. Gradle has no separate Android unit test source set with test cases. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

A debug APK can update a previous installation only when both packages use the same signing key. GitHub-hosted runners may generate a different debug key. Preserve the existing key when updating an installation with local data.

## Evaluating the modes

Use the same phone, camera zoom, joystick settings and account. Alternate the modes and retain failed attempts, unreadable scores and time bonuses. Compare final points, mean, median, worst runs, interrupted runs and the number of unverified scores. Previous recordings can check reader behavior and decision timing. They cannot establish which route will score highest on a new layout. Test simultaneous motion, camera direction, STOP, automatic restarts and battery use on the device.
