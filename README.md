# Snow Run Mobile V0.26

One native Android app controls two Roblox activities. **Snow Run** aims for points across consecutive runs. **Rocket Race** aims for successful ×12 reward cycles per hour. Switching tabs stops the old session, cancels any pending exit and requires another START. The two tabs share one Accessibility service, screen capture worker, gesture dispatcher and permission disclosure.

## On the phone

1. Open Snow Run Mobile **before enabling Android Accessibility**. Read the disclosure and select **I understand and agree** only if you trust this build and accept screen access and touch control. Without consent the service disables itself.
2. Tap **Open Accessibility settings**. On a Samsung Galaxy, open **Installed apps → Snow Run Mobile controls**. Use the top service switch and review Android’s confirmation. The shortcut is optional. Other devices may call the section **Downloaded apps**.
3. Return to Snow Run. Check for **Accessibility connected**, turn on the floating macro and select a tab. Snow Run keeps your Smart, Circle or Hybrid settings. For Rocket Race, see the steps below.
4. Open Roblox in landscape. For Snow Run, stand near the entrance and tap the floating START control. STOP ends the session. A finite touch already in progress may finish. Turning the macro off hides the overlay and keeps Accessibility enabled. Leaving Roblox, locking the phone or losing permission stops the session. A new START is required.
5. **Show recent scores** displays the latest 20 results and any archived mode summaries. Tap a row to enter a correction. Uninstalling or clearing app data removes local history.
6. To withdraw consent, use **Review or revoke consent**. The app turns off the floating macro and opens Android Accessibility settings so you can also check the system switch.

### If the Accessibility switch turns off

The ordinary **App permissions** page can be empty. Android manages Accessibility services separately. On a phone using Serbian, **Dozvole za aplikacije** is the ordinary permissions page. In **Pristupačnost**, use **Snow Run Mobile controls**. The main switch reads **Isključeno** when off. **Dozvoli** confirms the system prompt. **Prečica** controls a separate shortcut.

If the switch immediately turns off, check that the disclosure was accepted in Snow Run first. On older builds the checkbox was at the bottom of the main screen. After agreeing, enable the service again. Since version 0.21, the app displays the disclosure first and reports whether the service is connected. If the switch stays on but START is missing, verify the floating macro is on, the screen is unlocked and Roblox is in the foreground.

If Android explicitly reports a restricted setting or an administrator policy, follow the device’s guidance. Keep security protections enabled. The ordinary full-control prompt alone does not establish a policy block. For further diagnosis note the Android and One UI versions, what happens immediately after confirmation and the exact message in Snow Run.

## Rocket Race

1. Select **Rocket Race** in the app. Use the existing Accessibility permission and floating control. Open Roblox in landscape with the English HUD and the standard touch joystick.
2. Open the **Rocket Race** menu shown in the recording. Tap the floating **START**. The app checks both the menu title and the green **Start Race!** button. It waits during loading and the preflight countdown.
3. Keep the game in the foreground. The controller checks the right-side progress bar and updates its joystick vector from each new image. The detected ring radius and displacement, recent movement and processing time guide corrections. It releases a lost target and predicts hazard movement. With low health or a confirmed ×12 it gives hazards extra clearance.
4. The ×5, ×8 and ×12 stars are checked against the lime fill from the bottom of the bar. A printed label cannot arm the exit. At least two fresh, high-confidence observations spanning 200 ms must confirm ×12. Set **×12 Leave Delay** in Rocket Race from 0.0 to 5.0 seconds in 0.1-second steps. The default is 5.0 seconds. Zero requests End Race on the confirmation frame. During a positive delay the controller prioritizes survival and stops chasing rings. Further ×12 frames cannot restart the timer. Changing the slider saves immediately and adjusts any pending deadline relative to the original confirmation. The monotonic deadline requests End Race using a recent verified button. An obscured HUD or late Android callback can delay dispatch until a fresh frame is available.
5. The app checks the **End Rocket Race?** title and the green **Yes** button after its own exit request. It watches the result and automatic reward reveal without tapping items. With **Automatic restart** on by default, it looks for the next menu. At the recorded spawn it can pull back briefly after the reward reveal, using the backpack, red pad and yellow firework as landmarks. It limits those attempts to avoid walking away. If the camera or spawn has changed, bring up the menu again.
6. **STOP**, switching tabs, turning off **Enable floating macro** or leaving Roblox cancels pending work. A stroke already sent to Android finishes on its own. Rocket flight strokes last at most 269 ms and the short lobby pull lasts 310 ms. No gesture is held indefinitely. With automatic restart off the session stops after the result and reward sequence.

### Rocket Race controls

- Drag anywhere on the panel to move it. Tap the status area to start or stop. Tap **−** to minimize. The rocket bubble snaps to the nearest edge and shows a green dot while running or gray while stopped. Drag the bubble to move it. Tap it to restore the previous panel position.
- In the Rocket Race tab, use **Enable notification controls** and allow notifications. On Android 13 and later the app can request notification permission. If the channel is blocked, enable **Rocket Race controls** in Android notification settings. The notification requires the existing Accessibility service, consent, Rocket Race selection and master macro switch.
- Tap **Hide** or turn off **Show floating controls** in the Rocket Race tab to remove the panel and bubble. Expand the notification to see **Show floating controls** or **Hide floating controls** and **START** or **STOP**. If Android blocks the notification, hidden mode is unavailable so a stop control remains accessible. The master **Enable floating macro** switch still stops automation.
- Keep Roblox in the foreground. With Roblox behind the notification shade, close the shade after using an action. No new game touches are authorized while System UI owns focus. A START requested from the shade expires after 10 seconds. An open notification shade can delay a tap. The exit clock continues running.
- The delay, visibility and independent panel and bubble positions are saved locally. Positions scale to the available landscape area, avoiding system bars and cutouts. Restoring preferences does not start gameplay. The recovery rules below apply only to an interrupted active session.
- Android 14 and later use a screenshot of the Roblox window where full-screen window coordinates match. Android 11–13 and window-capture fallback mask the control rectangle during analysis. If it would cover a critical HUD region, the panel temporarily moves clear while running. The saved position is unchanged. For a completely unobstructed view use **Hide**.

### V0.26 recovery and long sessions

Keep Roblox visible, the screen awake and the phone unlocked. Connect power and check the phone's battery and temperature during a supervised trial. In HyperOS, check Snow Run Mobile's app battery settings if Android restricts it. Enable both **Rocket Race controls** and **Rocket Race needs attention** in Android notifications. If these are blocked, the phone may suppress the control notification or a recovery warning.

**If the rocket bubble disappears**, expand the notification. If necessary use STOP, then open Snow Run Mobile and check the Accessibility status. When it stays enabled but disconnected, go to **Accessibility → Installed apps → Snow Run Mobile controls** and turn the service off and back on. Return to the app, confirm **Accessibility connected**, open Roblox and use START. The app cannot enable the service for you.

During an active Rocket session, a foreground service monitors the existing Accessibility service and keeps the STOP notification available. It uses Android's special-use foreground service type on API 34 and higher. It never captures frames or issues input. Android can deny a foreground start, block notifications, stop processes or decline to reconnect Accessibility. The app reports these conditions when it can. It never overrides Android's permission settings.

- An unexpected disconnect with **Automatic restart** enabled permits a 60-second wait for Android to rebind. The app checks consent, the selected macro, the master switch and Android's enabled-service list. Roblox must be back in the foreground on two checks at least 450 ms apart. The new engine needs fresh evidence before acting. Rebind attempts are limited to three in ten minutes.
- STOP, switching macros and disabling the master switch or consent cancel automatic recovery. There is no boot startup. A system restart of the foreground monitor can request one handoff after a confirmed Android low-memory kill only on the same boot, with an open session checkpoint less than a minute old and a ten-minute cooldown. A crash or unexplained process exit requires a new START.
- Start, loading, countdown, flight, ×12, End Race, Yes, result and lobby return have separate deadlines. New milestones and meaningful bar growth extend the relevant deadlines. A repeated button or alternating loading screens cannot keep a failed entry alive forever. The watchdog retries with waits of 1, 3.5, 10 and 25 seconds. It recalibrates the viewport, resets steering and rechecks the HUD. A missing ×12 star never authorizes an exit.
- Screenshot and gesture errors have independent retry budgets. A failed window capture can fall back to masked display capture. Lost overlay windows and missing scheduling callbacks are checked independently. The monitor never starts a second capture worker to bypass a frozen one.
- Ordinary network waits use the loading and recovery paths. The English **Disconnected** dialog requires both **Leave** and **Reconnect** in the expected layout and two matching observations. Reconnect is attempted up to three times. The app does not guess coordinates, open server listings, relaunch Roblox, enter credentials or handle every disconnection dialog. If a changed UI or spawn cannot be recognized, check Roblox manually.

### Exporting diagnostics

Select **Rocket Race → Export Diagnostic Logs**, choose a location in the Android file picker, and share the saved text file if needed. Export before reinstalling or clearing app data. Logs are local and independent of the optional debug preview. They include times, settings, counts, UI states, capture method, errors, memory samples, retries, successful recovery events and available crash traces. They exclude screen images and game chat. Review the file before sharing because stack traces can contain device or file details.

The log retains up to four 256 KiB segments. Session checkpoints update on transitions and approximately every 15 seconds. After an abrupt termination, recent records may be missing. On the next component start, an unclosed session is marked unknown unless Android provides a matching process exit record. The session summary distinguishes attempts from successful recoveries and shows the most recent error and stop reason. A disconnected flight without a verified result is recorded separately from completed races.

### Tuning and diagnostics

Start both sensitivity sliders at 100%. Lower **Steering sensitivity** for overshoot or raise it for weak corrections. Raise **Ring detection sensitivity** for missed rings, or reduce it if clouds or stars attract steering. Changes apply on the next START. The slider cannot weaken the ×12 check or authorize button presses.

**Debug overlay** shows phase, detected milestone, bar confidence, health, time to exit, selected ring coordinates in the 678 × 305 analysis image, hazard count, joystick vector, processed frames per second and completed ×12 cycles. **View flight diagnostics** shows up to 60 events and the latest annotated flight frame. This opt-in preview can include other visible screen content. It stays in process memory, is replaced on a new debug session and is cleared by disabling debug or revoking consent. No image is written to storage.

### What the counters mean

Rocket Race counters live in their own app-private preferences. Confirmed race endings count once, including early exits. Success requires a verified ×12 before the end. Manual STOP without a result is excluded from completed races. Success rate divides successes by completed races. Hourly rates use cumulative active time, including failed attempts, countdowns, rewards, recovery and restart time. Average flight to ×12 starts with the first observed flight after a start request. Average full cycle measures from a start request to the returning menu or a completed single-race session. Joining mid-flight skips the unavailable timing samples. A reward screen is counted once per race. Item quantities are not reliably visible, so the app reports reward screens per hour. Recovery attempts include retries and renewed searches after timeouts.

### Offline Rocket Race verification

Run `bash checks/run.sh` for the Snow Run, Rocket Race and recovery suites. The recovery suite advances a virtual clock for 24 hours across 240,000 scripted observations. It tests control logic, retry budgets and log rotation without waiting a day. Run `bash checks/run.sh --rocket-soak` for a separate repeated-image test that samples Java heap under a 48 MiB limit. Neither test runs the Android service or measures device power, OS rebind behavior or real gameplay performance.

The Android app needs no Python dependencies. On a development machine the optional replay uses PyAV (FFmpeg) and OpenCV, with JDK 17 and Android SDK 35. The crop below removes the black bands in the supplied 1280 × 720 replacement recording. Omit it for an uncropped landscape video. Set the interval to 0 for every original presentation timestamp.

```sh
bash checks/run.sh --rocket-replay reference.mp4 --crop 0 72 1280 576 --interval 360 > replay.csv
```

The replay uses the production Java detectors, state machine and pilot. The CSV records image timestamps, state, observations, actions, deadlines and simulated alarm dispatch times. A recorded flight cannot respond to a simulated touch. If the recording keeps flying after the computed deadline the controller may request a guarded retry. Live steering, physical tap latency, real rewards per hour, battery consumption and compatibility still need phone testing. The included fixture checks use cropped views from the replacement recording plus synthetic scenes for missing cases such as asteroids. The APK contains only the small matching templates.

## Snow Run navigation modes

| Mode | Movement | What to watch |
| --- | --- | --- |
| Smart | V0.17 visual planner with updated terrain, timer and label handling | Chooses a reachable pickup and checks nearby pickups and follow-ups. This is the default comparison mode. |
| Circle | Inward walk, gradual right turn, then repeated left camera movements while walking | The first turn should be about 90 degrees. Camera sensitivity and joystick settings affect the path. |
| Hybrid | Heads for groups of pickups, then blends into broad circles as the ball grows | Check the first 30 seconds, turns during large awards, and the saved score at 0:00. |

Hybrid 0.23 uses visible groups for the opening and points per second to adjust the route. It has no fixed opening turn. Fresh settings are **60% radius, 80% camera strength and reverse drag enabled**. The upgrade retains the existing tuning and scores. V0.24 continues the 0.23 Hybrid average. **Show recent scores** also shows the combined 0.20–0.22 summary, since those builds shared a history key. A previous 0.18 or 0.19 Hybrid selection moves to Hybrid. Only explicitly saved tuning values missing from the current profile are copied. Circle settings stay unchanged. Scores recorded by retired modes keep their original labels in history and are excluded from the three current summaries.

Circle defaults to a 70% radius and 100% turn strength. Start with Circle to check turn direction. If the first turn goes left, enable **Reverse camera drag**. Lower strength for an overshoot or raise it for an undershoot. The radius slider adjusts the inward approach and the period of the subsequent turns. It is an estimate based on walking time. The app does not know the player's world coordinates.

## Phone support

The app uses Android 11 or later (API 30+) because it captures the screen through the Accessibility service. Run Roblox full-screen in landscape with an English game interface and standard touch controls. There is no processor-specific native library. OEM restrictions on Accessibility, protected screens, unusual HUD settings, custom thumbsticks and split-screen layouts can affect operation.

At startup the app checks the edges for black bars. Depending on the screen shape it compares the known menu and arena artwork at several scales and offsets. It rechecks on transitions, repeated misses and resolution changes. The joystick and camera use the visible game area. The Start Run tap uses the matched button's position. A shifted score crop is accepted only with a clock match. The title and button still have to pass the start checks.

### When Start Run is visible

**APPROACH** means the macro is looking for the Snow Run panel. The service checks the original templates first. If Roblox renders “Roll the biggest snowball!” at a different scale from the green **Start Run!** button, the detector estimates where the heading is and compares both images at nearby sizes. The full heading and the button must still match. The blue snowflake beside the dice is a lobby landmark for layout calibration and the return after rewards. The macro never taps it.

**ENTER** means the macro requested a tap on the matched button. If the panel remains open, the macro can retry twice. Each retry needs a fresh match. **COUNTDOWN** means the arena was detected. If the macro stops, note the message on the floating button and whether it reached ENTER.

JVM tests exercise rendered interface templates at 1280 × 720, 1920 × 1080, 2160 × 1080, 2340 × 1080, 2400 × 1080, 2520 × 1080, 2712 × 1220 and 3200 × 1440. Physical-device compatibility, battery use and scoring remain unverified.

## Hybrid scoring and steering

- **Scoring comes first.** Compare points earned over 2.2–4.2 seconds with recent points per second in the same run. A sustained scoring slowdown can prompt a diversion even while the ball grows. Good scoring can keep the controller on course when the size is unreadable. A missing score is unknown. A score threshold never ends a run.
- **Pickup selection.** When a nearby visual type lines up with a change in scoring rate, give it a small preference or discount. Use separate score intervals, limit the adjustment to 24% in either direction and fade it over 14 seconds. Ignore visible bonus events when making that association. A pickup’s exact payout is unknown.
- **Early collection.** Look for small objects beside the timer as well as below it. Compare groups around each candidate path, counting each grid cell once and discounting distant pickups, unsafe lanes and the text over the player at spawn. Keep steering toward a real object within the winning group. A strong side opening can turn the camera immediately. Later turns generally require a persistent bearing.
- **Circling.** As confirmed size rises from 475 to 900 cm, gradually reduce individual target corrections and increase camera turning per second of walking. These are starting calibration values. A brief gap in the label or the MAX display retains the last confirmed size. The ring radius setting controls the baseline arc. Warm pavement around the fountain and broad ice faces help choose which side to keep inside the circle. Repeated evidence is required to reverse it. These visual cues can fail with different lighting or zoom.
- **Touch input.** During Hybrid play only, pull the stick up to 24% of viewport height while keeping the endpoint inside the screen. Spread camera motion over most of each finite walk. Check the first few turns on the phone. If the ball runs wide, try a small increase in camera strength. Reduce strength for tight circles. A longer drag does not establish a higher in-game speed.
- **Rapid growth.** A jump above 35 cm requires another plausible size reading. Check the change against actual time between images. A short gap under moving stars can preserve the pending reading. Briefly shorten a walking stroke to check again. If a star hides the label on a large ball, a fallback requires a full four-digit number, comma, unit and two matching contrast readings. A score increase alone cannot enlarge the estimated ball.
- **Low-scoring movement.** A plateau or a confirmed point loss can prompt a forward diversion even while scenery is moving. Lead with the joystick and recheck the side target before adding a turn. A broad pale wall on the same flank in successive frames can trigger a moving correction when the route is unproductive. Physical stalls and cliff avoidance take priority. Large pass-through objects do not block lanes.
- **Active streaks.** Rapid scoring damps side trips while preserving the large-ball circle. Growth can support a heading when recent scoring data is sparse. Look for both outlined lines of the Giant Snowman award at the center and sides, exclude matching blue lettering from pickup proposals and use the award as supporting evidence when points or size are increasing. This detects a post-collection banner. The planner cannot identify the reward from an unseen item or guarantee a particular multiplier.
- **Starts and finishes.** Check the entrance sooner after the first backward step with the same button and title requirements. Recognize both 1:30 and 1:40 starts. An apparent bonus immediately extends the route. Two consistent descending timer readings can correct a false extension. In the last two seconds, time the walking strokes around the predicted clock change and account for recent processing delay. If luminance misses a rainbow score, try the brightest color channel and require two matching parses. At zero, a separate contrast pass helps with blue scores. Time a follow-up read from the clock when the last few ticks tightly bracket zero. Uncertain results stay estimates. The service retains the 360 ms minimum capture interval.

## Route planning

- Each frame supplies up to 84 proposals. The planner evaluates chains of up to five distinct pickup cells. It discounts gaps, sharp reversals, risky terrain and repeated views of depleted lanes. It shortens the chain near the end and lengthens it again when the clock gains time.
- The planner estimates object eligibility using apparent size, depth and snowball growth. The eligibility estimate continues to change above 1,000 cm. Oversized objects remain passable. A large object gets extra weight only when it appears to fit.
- Recent point gains, growth and a visible combo banner favor a continuous path. A drop in points per second can prompt a forward diversion. Repeated stationary scenery can trigger a moving escape. A missing score alone does not count as a drop.
- The orbit changes with density and growth. A steady path gets longer bounded strokes. Persistent side targets can add camera motion to the same gesture. Turn strength also uses observed scene changes on strokes without camera motion.
- Visual cues for time and multiplier awards briefly favor similar nearby objects. This is a heuristic. The game clock determines remaining time. No exact combo value or guaranteed bonus item identity is inferred.

## Port and navigation

The supplied AutoHotkey script uses relative screen regions, a backward step, a confirmed start button, a GO cue, held W, arrow-key pulses and reward detection. Its regular movement provides a repeatable comparison across randomized layouts. It assumes a fixed spawn heading, forward speed and keyboard camera rate. It cannot tell when a route stops producing points. Global hotkeys, Windows window activation, scan codes and blind reward clicks are omitted from this native implementation.

- The floating button replaces F1 and F2. A finite joystick stroke replaces S or W. A tap uses the matched button center. Camera drags and movement share one Android gesture with overlapping strokes. Each stroke has an end, so the control loop can recheck the active app and analyze a fresh image. There are small gaps between gestures.
- The AHK defaults give 1.85 seconds of inward walking, a 1.35-second gradual turn and about 19.8 seconds per ideal lap. Circle spreads the initial turn over two strokes and budgets twelve counterturns per lap. The default drag distance is an initial calibration hypothesis. It varies turn spacing as the ball grows. A recovery can change the direction of the arc.
- Oversized items are passable. Large colored components can be excluded from collection proposals without closing the path through them. Broad cliff evidence still changes route cost. Actual stationary scenery and lack of progress can trigger a retreat. Visual classification remains approximate.
- Smart uses growth to protect productive routes. Circle and Hybrid also use recent points per second. Sustained weak scoring can cause a course correction even when many candidates are visible. Hybrid discounts an abrupt reversal while earning points. There is no direct combo multiplier reader or claim about the scoring formula.
- A title and button match authorize Start Run. A partial match uses a separate green fill check. Retries require the menu to remain visible. The service waits at least three seconds after arena detection and checks the central countdown. The End Run template, timer, repeated misses, reward dimming and lobby icon govern transitions. Rewards disappear automatically. No arbitrary screen dismissal taps are sent.
- The visible clock accounts for extra time and adjusts the planning horizon. A stale display starts with a 100-second timeout. New plausible clock readings or scoring progress with a hidden clock can extend it. If both cues disappear for too long, the guard can still end a run. Reaching a score or size does not end a run.

## Score history and privacy

Android SQLite stores completion time, elapsed time, mode, points and reading source in app-private storage. The summary includes all saved runs for each mode and counts how many have a usable result. Median, average, lowest and best include settled readings at 0:00 and manual corrections. Earlier or uncertain samples are estimates and are excluded. Missing readings stay unknown. A cancelled session can end before a result is available.

The score and clock reader uses local templates in `app/src/main/assets/hud.txt`. The first 11 lines are normalized 8 by 10 digit and S patterns. The next 101 lines are binary 48 by 18 clock masks, one per second from 0:00 to 1:40. The first 91 masks came from the V0.17 recording. The last ten use majority samples from the V0.22 gameplay recording. The last 11 lines contain normalized digit and prefix templates derived from the V0.18 Smart and Circle videos for dark red score gradients. The fallback checks digit spacing, contrast and the full prefix. It rejects ambiguous readings and tries again on a later frame. Effects, display scaling and game UI changes can cause errors. Score digits can keep changing after the clock reaches zero. Check the history against the visible HUD during initial testing.

The package and Accessibility service identities are unchanged. Rocket Race also uses a non-exported foreground service during active sessions. Accessibility can inspect the active window, capture the whole display and dispatch touch gestures. The service checks that Roblox is foreground before capture and dispatch. Captures are processed in memory. The app has no internet or storage permission. No root, ADB, Wi-Fi debugging, remote OCR or connected computer is needed for operation. Roblox still requires its usual game connection. Use only where automation is permitted.

The original prototype was reported as blocked by Google Play Protect. Keep device protections enabled. A valid APK signature verifies package integrity and does not establish safety.

## Build and verification

Use JDK 17, Gradle 8.9, Android SDK 35, Android Gradle Plugin 8.7.3 and the existing Gradle project. Set ANDROID_HOME to the SDK. Minimum Android API is 30. The GitHub workflow supports manual builds and pushes to main. It runs the JVM check suites, verifies the debug signature and publishes SnowRun-Mobile-APK.

```sh
bash checks/run.sh
gradle --no-daemon assembleDebug testDebugUnitTest lintDebug
```

The JVM checks use the production Java decision engine, production HUD reader, synthetic playfields, interface templates and small local HUD fixtures. They run outside the Android app. The synthetic six-digit fixture combines observed glyphs. Recorded frames cover the 323,550 and 1,906,835 finishes, two rainbow score retries and 1:31, 1:36 and 1:40 clocks. The checks include cropped award banners, timed growth traces, simulated timer shifts, saved mode migration and Accessibility setup states. The fixtures are outside the APK. Rocket checks exercise all 51 delays, repeated confirmations, live edits, stop and restart, notification command routing, saved-position geometry, and legacy masks over recorded HUD fixtures. They do not operate Android's actual notification shade, storage, display, or touchscreen. Gradle has no separate Android unit test source set with test cases. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

A debug APK can update a previous installation only when both packages use the same signing key. GitHub-hosted runners may generate a different debug key. Preserve the existing key when updating an installation with local data.

## Evaluating the modes

Use the same phone, camera zoom, joystick settings and account. Alternate the modes and retain failed attempts, unreadable scores and time bonuses. Compare final points, mean, median, worst runs, interrupted runs and the number of unverified scores. Previous recordings can check reader behavior and decision timing. They cannot establish which route will score highest on a new layout. Test simultaneous motion, camera direction, STOP, automatic restarts and battery use on the device.
