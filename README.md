# F1 Manager — 2026 Season

An offline Android racing-management game built around the real 2026 Formula 1 season. You drive every lap yourself with a single throttle/brake slider, then run the team side — logistics, development upgrades and a real $215M cost cap — at your own pace.

![Title](docs/title.png)
![Gameplay](docs/gameplay.png)
![Cornering at T10](docs/corner.png)

## What's in the game

- **2026 grid** — all 11 teams and 22 drivers from the 2026 Formula One World Championship (Cadillac, Audi works team, Alpine-Mercedes and the rest). Pick any seat and pick which of that team's two drivers is your teammate.
- **Two modes**
  - **Career** — 23-round season. Practice, qualify and race each Grand Prix whenever you like. Nothing is gated by the real-world calendar. Season rollover into 2027 keeps your team.
  - **2026 Live Season** — one-off practice, qualifying and race events at each real 2026 Grand Prix weekend, with per-round personal bests saved.
- **Weekend format** (same mechanics in both modes)
  - **Practice** — optional 5:00 of flying hot laps. Track limits are not policed. 1 development point per completed lap.
  - **Qualifying** — best of 3 separate flying hot laps (you cross the line at speed, not from a standstill). Any track-limits breach voids the lap. 1 development point per completed lap; your best valid time sets the grid.
  - **Race** — 5 laps from a standing start on your qualifying position. 1 development point per completed lap, top-10 championship points (25-18-15-12-10-8-6-4-2-1), automatic overtakes when your cumulative time closes on the car ahead. Every third off-track adds a 3.0 s penalty to your final race time — a rival who finished within 3 s of you will beat you in the classification.
- **Driving (Lap Rat-style)** — real circuit maps, heading-up top-down camera, one thumb.
  - 3-2-1 countdown, then slide up anywhere on the screen to accelerate, slide down to brake, release to coast. The car steers itself along the racing line; you only control speed.
  - The map is drawn from real circuit outlines: asphalt, red/white kerbs at every corner, painted run-off, barrier, chequered start line, 300/200/100 braking boards, a cyan racing line and block scenery.
  - HUD like Lap Rat: circuit panel with next-corner glyph + distance and live minimap (top left/right), gear + speed + lap timer + vs-Pace-car delta card with LF/RF/LR/RR tyre chips (bottom left), vertical THR/BRK slider (right), 2× speed toggle and restart-attempt button.
  - Sector popups (S1/S2/S3 with delta vs the pace car), lap popups, lock-up, track-limits ×1/×2 toasts and penalty toast.
  - **Steering is a tyre force, not a rail**: the car has a real nose heading and travel direction. The auto-steer asks for the racing line's curvature; the front tyres turn the nose only as far as their grip allows, and the rear tyres make the travel direction follow the nose only up to theirs. The car visibly turns into corners and angles into slides; when grip runs out it goes where physics takes it, not where the line is.
  - **Lock-up (Lap Rat style)**: braking harder than 80% locks the fronts — they cannot steer at all, so the car slides straight forward and runs wide no matter what the racing line does; ease back below 68% and the tyres bite, steering returns and it turns into the corner. Locked wheels also stop worse and flat-spot.
  - **Wheelspin, fishtail, spin**: aggressive throttle (over ~82% at low/medium speed) lights up the rears. Through a corner the rear steps out and the car fishtails — the nose turns into the corner while the tail slides wide; keep it buried and the slide builds to a spin (SPIN! toast, car rotates on the spot as it slides off). Let off the throttle and the rear regrips, the auto-steer stops fighting and the car straightens itself out — catching a slide is a lift, not a brake stab. Braking hard while turning can also unload the rear into brake oversteer. Slide friction scrubs speed; the HUD shows SLIDE / WHEELSPIN / SPIN! and the rear wheel chips go amber/red.
  - Carry too much speed into a corner and the front tyres saturate — the car washes wide off the racing line until you slow below the limit.
  - Motion feel: fixed-step physics is interpolated to the frame rate (no stepping/judder), track outline, heading and racing line are low-pass filtered (no camera jitter in curves), the camera zooms out with speed, shakes on kerbs/lock-ups/slides, brake discs glow, speed streaks run past at the edges, and a procedural audio synth gives engine pitch/gear changes, tyre squeal, kerb buzz and spin noise (♪ button mutes).
  - The track is 14.8 m wide with 9 m run-off and 1.4 m kerbs, camera zoomed to show the road at ~26–30% of screen width, so the lane, white line, kerbs and your position in the road are easy to read.
  - Track limits: in qualifying a single off-track voids the lap; in the race every third off-track adds 3.0 s to your final race time (shown in the result and classification); practice is not policed. Hitting the barrier is a crash — a DNF in the race, a void lap in qualifying.
  - "vs Pace car" is a live comparison against the perfect lap for your current car: your projected lap is ranked against seven pace-car benchmarks (so you start ~8th and climb to 1st when you are ahead of target pace). In the race, the card switches to your live race position.
- **Team management**
  - **Cost cap**: $215M for 2026 ($130M power-unit cap), with driver salaries, top-three staff, marketing, travel/hospitality and infrastructure excluded like the real rules.
  - **Logistics** (outside the cost cap): road / sea / air freight, staff travel and hotel tiers before every round. Cheaper options add staff fatigue, worth up to +0.15 s/lap.
  - **Development**: 24 upgrades across Power, Aerodynamics and Efficiency, each costing dev points and cost-cap money, with realistic lap-time gains.
  - Standings, calendar with results, finance breakdowns, paddock news and a saved career that survives restarts.

## The model (researched numbers)

| Item | Value used | Basis |
|---|---|---|
| Grid & calendar | 11 teams, 22 drivers, 23 rounds | 2026 Formula One World Championship (Wikipedia) |
| Baseline pace | Mercedes 0.00 s/lap → Cadillac +1.60 s/lap | Converted from real 2026 constructors' points (Mercedes 736, Ferrari 545, Red Bull 485, McLaren 484, Racing Bulls 116, Alpine 89, Haas 32, Audi 29, Williams 17, Aston Martin 7, Cadillac 0), slightly compressed so development can move a car up the grid |
| Cost cap | $215M operational (+$130M power units) | FIA 2026 financial regulations; excludes driver salaries, top-3 staff, marketing, travel/hospitality, infrastructure |
| Operations | $7.2M per race × 23 = $165.6M | Leaves ~$49.4M of cap room for development |
| Upgrades | 24 packages, 279 dev points, $40.3M, 1.185 s/lap total (0.035–0.080 s/lap each) | Real teams bring roughly 10–25 packages and find 0.5–1.0 s over a season; player can bring all 24 |
| Dev points | 1 per completed lap in every session | ~11 pts/weekend (3–4 practice + 3 quali + 5 race) = ~253–276/season, close to the 279 needed for all 24 upgrades; skipping practice costs about a third of the upgrades |
| Rivals | 10–24 upgrades each (0.48–1.10 s/lap), delivered on a per-round schedule | Top teams develop faster; Cadillac develops hardest from a low base |
| Logistics | Road $0.18M (Europe only), sea $0.38M (needs 21+ day gap), air $0.95M Europe / $1.45M flyaway; travel $0.05–0.17M; hotel $0.06–0.18M | Outside the cost cap, like the real travel exemption; team budgets $30M top / $25M midfield / $22M backmarkers; rivals follow the same policy |
| Lap times | Real circuit outlines (from the surveyed open dataset below) calibrated so a perfect flying lap matches a target 2026 pole time (e.g. Monaco 1:10.6, Monza 1:18.8, Spa 1:40.5) | Real pole times; rival laps = reference + team form + driver skill + noise; qualifying is best of 3 flying laps, race starts from the grid and adds launch loss, tyre degradation and occasional reliability DNFs |

Sources: Wikipedia "2026 Formula One World Championship" and FIA 2026 cost-cap reporting. Circuit outlines: [bacinger/f1-circuits](https://github.com/bacinger/f1-circuits) (MIT) — baked into `sim/CircuitOutlines.kt` by `tools/gen_outlines.py`. Gameplay mechanics are modelled on **Lap Rat** (Pitlandia / Magic Spark Builders) — slider throttle/brake, self-steering car on a racing line, lock-ups, track limits and crash DNF. The logistics screen takes UI cues from **Pocket Pilots** (NimbleBit).

This is a fan-made game, not affiliated with Formula 1, the FIA or any team. Circuit shapes are real outlines adapted for play; kerbs, run-off paint, scenery and braking boards are generated procedurally, so surroundings are not a survey-accurate map.

## Build & run

Requirements: JDK 17 and Android SDK (compileSdk 36). Everything else comes from the Gradle wrapper.

```bash
./gradlew assembleDebug            # APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest        # JVM tests: calibration, physics rules, season balance, full game flow
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

A pre-built debug APK is checked in at the repo root: `F1Manager-v1.7.0-debug.apk`.

## Changelog

- **1.7.0** — Engine braking: lifting off the throttle now slows the car straight away instead of letting it hold speed. Coasting decel = aero drag + engine braking that scales with gear: ~2.4 m/s² at 150 kph in 4th (~9 kph/s), ~3.0 m/s² at 80 kph, and ~1.2 m/s² at 320 kph in 8th. Partial throttle now behaves naturally too — 5% power at 150 kph coasts down instead of holding speed; you have to be meaningfully on the throttle to keep it lit. Reference driver / calibration re-solved (all 23 pole targets still hit, 28 tests pass).
- **1.6.0** — Speed feel and longitudinal physics matched to Lap Rat's gameplay clips (speed-vs-time curves OCR'd from the reference videos). Top speed ~345 kph (96 m/s); acceleration ≈ 12 m/s² at 160–200 kph tapering to nothing at the limiter; braking is downforce-heavy like Lap Rat — ~47 m/s² at 320 kph down to ~25 m/s² at 110 kph (locked wheels still brake hard, you just lose steering); coasting barely slows the car (~0.5 m/s² at 320 kph, was 4× heavier); full throttle on a straight no longer triggers wheelspin (it only lights up when the tyres are also being asked to turn, like Lap Rat). 8-speed gear spacing remapped (78/112/146/180/212/244/276 kph shifts). Feedback: speed digits enlarged to 38 sp with a live ▲/▼ accel arrow derived from real dv/dt, gear readout larger; engine synth now sweeps rpm across every gear (audible upshift drops) with wind noise rising with speed and louder output; camera pulls back more with speed (6.7 → 4.9 dp/m) and the speed streaks are stronger; qualifying/practice approach shortened to ~2.6 s behind the line. Verified: 28 tests incl. new `speedDynamicsMatchLapRat` (top speed, coast decel, mid-range accel, 300 kph brake ≥ 32 m/s², locked 26+); emulator: Monza handover at 341 kph / 8th; 100% brake from 341 → 156 kph in 3 s with red ▼ and LF/RF red on the HUD; throttle back on shows green ▲.
- **1.5.0** — Vehicle dynamics rebuilt so the car turns because the tyres let it, not because a spring drags it to the racing line. The car now has a real heading and travel direction: the front tyres turn the nose (up to their grip limit), the rear tyres make the travel direction follow the nose (up to theirs), and the HUD car rotates with the true nose angle. Consequences, all mirrored from Lap Rat: **brake lock-up** (over 80% brake) kills front grip, so the car plows straight and cannot be steered until you ease back below 68% and it turns in again; **wheelspin** (aggressive throttle above ~82% at low/medium speed while turning) lets the rear step out — the tail slides into a fishtail, more throttle turns it into a spin (SPIN toast at 69° slip, lap goes with it), and easing off the throttle regrips the rear so the car gathers itself up; lugging too much speed into a corner saturates the front and washes wide; the auto-steer now eases/counter-steers when the slip angle is already past the corner's normal slip instead of fighting the slide. Reference driver still hits every 2026 pole target (calibration re-solves per circuit; 23/23 within ±0.06 s). New tests: lock-up plows/eases, wheelspin fishtails & lift catches, held throttle spins, reference holds the line within 1.2 m.
- **1.4.0** — Flying laps (practice + qualifying) now have a Lap Rat-style running start: the car is already on track a few seconds before the start/finish line, auto-driven along the reference line under a 3-2-1 countdown, and control is handed over at the line with the lap clock starting from zero. The handover speed is capped by the next corner (reaction time + safe braking): e.g. China now arrives at the line at ~270 kph instead of 327 kph because T1 is just 62 m later; circuits with a long straight first (Monza) are unchanged. Braking/crash view jitter fixed: camera no longer mixes slide angle into its heading, rumble is low-frequency and smoothed (no per-frame shake), zoom is smoothed, and lock-up state has hysteresis (locks above 80% brake, releases below 68%) so the wheels/chips/toast don't flicker on the threshold.
- **1.3.1** — THR/BRK slider rebuilt to match Lap Rat: moved from screen-centre to the lower right (48 dp wide, 42 % of screen height, inset from the right edge like the reference), pale capsule with recessed track, THR/BRK caps, muted green / vermilion fill from neutral to the thumb, and the pale knob-on-dark-bar handle. The slider is now direct (absolute): the thumb jumps straight under your finger and follows it 1:1 — top = full throttle, centre = coast, bottom = full brake, release springs back to neutral. Dragging on the left part of the screen still works as relative throttle/brake.
- **1.3.0** — Qualifying and practice hot laps now start flying (the car crosses the line at speed instead of from a standstill), and the reference/calibration model was recalibrated so a perfect flying lap equals the 2026 pole time. Track limits rewritten: in qualifying any off-track voids the lap on the spot; in the race every three off-tracks adds +3.0 s to the final race time, applied in the classification so a rival within 3 s beats you (result shows the penalty chip and "+3.0s pen"); practice has no track limits. Race starts still come from the grid.
- **1.2.0** — Mechanics and feel overhaul after play-testing. Understeer is now real (flat-out cornering crashes instead of sticking); added power oversteer / wheelspin, brake-while-turning spin, visible car yaw and drift/slide smoke and skid marks; wider track (14.8 m) with wider kerbs and a closer camera so you can read your road position; smoothed outline/heading/racing line and frame-interpolated scrolling to kill curve jitter; speed-based zoom, speed streaks, kerb/lock/slide shake, brake-disc glow and brake/throttle % readouts; procedural engine/tyre/kerb audio with a mute button.
- **1.1.0** — Gameplay rebuilt to match Lap Rat: real circuit outlines for all 23 rounds, heading-up rotating top-down camera with the car fixed centre-screen, red/white kerbs, painted run-off strips, barriers, chequered start line, 300/200/100 braking boards, block scenery, cyan racing line; new HUD (circuit panel with corner glyph + distance + minimap, gear/speed/timer/tyre-chip driver card with "vs Pace car" delta, THR/BRK capsule slider, 2× speed, restart attempt, countdown and onboarding tooltip); sector/lap popups and track-limits / lock-up / penalty toasts based on a standing and flying reference profile for the player's actual car.
- **1.0.1** — Most-wanted next action on the home Next Grand Prix card (arrange logistics / start practice / skip to qualifying / start qualifying / start race). Logistics now shows a confirmed-order summary with a clear "Go to race weekend →" button and a "Change order" option instead of leaving you on an "Update order" form. Equal-width KPI tiles and upgrade category tabs so the third tile and "Efficiency" label no longer squish or wrap.
- **1.0.0** — First release: 2026 grid and calendar, career and Live Season modes, Lap Rat-style hot-lap driving, logistics, upgrades and $215M cost cap.

## Project layout

- `app/src/main/java/com/justan/f1manager/data/` — 2026 teams, drivers, circuits, calendar, upgrades, logistics catalogue, career state + JSON, SharedPreferences store
- `app/src/main/java/com/justan/f1manager/sim/` — pure-Kotlin simulation: track geometry (real circuit outlines + calibration), car physics (lock-ups, off-track, crashes), hot-lap sessions, reference pace profile, rival pace/qualifying/race model, career engine
- `app/src/main/java/com/justan/f1manager/ui/` — Compose screens: title, team/teammate select, career hub, upgrades, logistics, standings, calendar, live season, Lap Rat-style gameplay Canvas, results
- `app/src/test/java/com/justan/f1manager/` — unit tests (all 23 circuits hit target lap times, reference driver completes 5-lap races, lock-up/penalty/DNF rules, full-season balance for top/midfield/backmarker teams, complete career/Live Season flows through the controller, save round-trip)
- `tools/gen_outlines.py` + `tools/f1-circuits.geojson` — bakes the circuit outlines into `sim/CircuitOutlines.kt` (re-run after editing the mapping)
