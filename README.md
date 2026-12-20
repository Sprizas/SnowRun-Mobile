# Snow Run Mobile V0.23

An experimental native Android controller for Snowball Run. The objective is to maximize points across consecutive runs. No point threshold stops the controller. Snowball size helps estimate pickup eligibility.

## On the phone

1. Open Snow Run Mobile **before enabling Android Accessibility**. Read the disclosure and select **I understand and agree** only if you trust this build and accept screen access and touch control. Without consent the service disables itself.
2. Tap **Open Accessibility settings**. On a Samsung Galaxy, open **Installed apps → Snow Run Mobile controls**. Use the top service switch and review Android’s confirmation. The shortcut is optional. Other devices may call the section **Downloaded apps**.
3. Return to Snow Run. Check for **Accessibility connected**, turn on the floating macro and choose Smart, Circle or Hybrid. Smart is the default.
4. Open Roblox in landscape. Stand near the Snow Run entrance and tap the floating START control. STOP ends the session. A finite touch already in progress may finish. Turning the macro off hides the overlay and keeps Accessibility enabled. Leaving Roblox, locking the phone or losing permission stops the session. A new START is required.
5. **Show recent scores** displays the latest 20 results and any archived mode summaries. Tap a row to enter a correction. Uninstalling or clearing app data removes local history.
6. To withdraw consent, use **Review or revoke consent**. The app turns off the floating macro and opens Android Accessibility settings so you can also check the system switch.

### If the Accessibility switch turns off

The ordinary **App permissions** page can be empty. Android manages Accessibility services separately. On a phone using Serbian, **Dozvole za aplikacije** is the ordinary permissions page. In **Pristupačnost**, use **Snow Run Mobile controls**. The main switch reads **Isključeno** when off. **Dozvoli** confirms the system prompt. **Prečica** controls a separate shortcut.

If the switch immediately turns off, check that the disclosure was accepted in Snow Run first. On older builds the checkbox was at the bottom of the main screen. After agreeing, enable the service again. Since version 0.21, the app displays the disclosure first and reports whether the service is connected. If the switch stays on but START is missing, verify the floating macro is on, the screen is unlocked and Roblox is in the foreground.

If Android explicitly reports a restricted setting or an administrator policy, follow the device’s guidance. Keep security protections enabled. The ordinary full-control prompt alone does not establish a policy block. For further diagnosis note the Android and One UI versions, what happens immediately after confirmation and the exact message in Snow Run.

## Navigation modes

| Mode | Movement | What to watch |
| --- | --- | --- |
| Smart | V0.17 visual planner with updated terrain, timer and label handling | Chooses a reachable pickup and checks nearby pickups and follow-ups. This is the default comparison mode. |
| Circle | Inward walk, gradual right turn, then repeated left camera movements while walking | The first turn should be about 90 degrees. Camera sensitivity and joystick settings affect the path. |
| Hybrid | Heads for groups of pickups, then blends into broad circles as the ball grows | Check the first 30 seconds, turns during large awards, and the saved score at 0:00. |

Hybrid 0.23 uses visible groups for the opening and points per second to adjust the route. It has no fixed opening turn. Fresh settings are **60% radius, 80% camera strength and reverse drag enabled**. The upgrade retains the existing tuning and scores. The current Hybrid average starts fresh. **Show recent scores** also shows the combined 0.20–0.22 summary, since those builds shared a history key. A previous 0.18 or 0.19 Hybrid selection moves to Hybrid. Only explicitly saved tuning values missing from the current profile are copied. Circle settings stay unchanged. Scores recorded by retired modes keep their original labels in history and are excluded from the three current summaries.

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

The package and service are unchanged. Accessibility can inspect the active window, capture the whole display and dispatch touch gestures. The service checks that Roblox is foreground before capture and dispatch. Captures are processed in memory. The app has no internet or storage permission. No root, ADB, Wi-Fi debugging, remote OCR or connected computer is needed for operation. Roblox still requires its usual game connection. Use only where automation is permitted.

The original prototype was reported as blocked by Google Play Protect. Keep device protections enabled. A valid APK signature verifies package integrity and does not establish safety.

## Build and verification

Use JDK 17, Gradle 8.9, Android SDK 35, Android Gradle Plugin 8.7.3 and the existing Gradle project. Set ANDROID_HOME to the SDK. Minimum Android API is 30. The GitHub workflow still supports manual builds and pushes to main. It verifies the debug signature and publishes SnowRun-Mobile-APK.

```sh
bash checks/run.sh
gradle --no-daemon assembleDebug testDebugUnitTest lintDebug
```

The JVM checks use the production Java decision engine, production HUD reader, synthetic playfields, interface templates and small local HUD fixtures. They run outside the Android app. The synthetic six-digit fixture combines observed glyphs. Recorded frames cover the 323,550 and 1,906,835 finishes, two rainbow score retries and 1:31, 1:36 and 1:40 clocks. The checks include cropped award banners, timed growth traces, simulated timer shifts, saved mode migration and Accessibility setup states. The fixtures are outside the APK. Gradle has no separate Android unit test source set with test cases. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

A debug APK can update a previous installation only when both packages use the same signing key. GitHub-hosted runners may generate a different debug key. Preserve the existing key when updating an installation with local data.

## Evaluating the modes

Use the same phone, camera zoom, joystick settings and account. Alternate the modes and retain failed attempts, unreadable scores and time bonuses. Compare final points, mean, median, worst runs, interrupted runs and the number of unverified scores. Previous recordings can check reader behavior and decision timing. They cannot establish which route will score highest on a new layout. Test simultaneous motion, camera direction, STOP, automatic restarts and battery use on the device.
