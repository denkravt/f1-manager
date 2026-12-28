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
  - **Practice** — optional 5:00 of hot laps. 1 development point per completed lap.
  - **Qualifying** — best of 3 separate hot laps. 1 development point per completed lap; your best time sets the grid.
  - **Race** — 5 laps from your qualifying position. 1 development point per completed lap, top-10 championship points (25-18-15-12-10-8-6-4-2-1), automatic overtakes when your cumulative time closes on the car ahead.
- **Driving (Lap Rat-style)** — real circuit maps, heading-up top-down camera, one thumb.
  - 3-2-1 countdown, then slide up anywhere on the screen to accelerate, slide down to brake, release to coast. The car steers itself along the racing line; you only control speed.
  - The map is drawn from real circuit outlines: asphalt, red/white kerbs at every corner, painted run-off, barrier, chequered start line, 300/200/100 braking boards, a cyan racing line and block scenery.
  - HUD like Lap Rat: circuit panel with next-corner glyph + distance and live minimap (top left/right), gear + speed + lap timer + vs-Pace-car delta card with LF/RF/LR/RR tyre chips (bottom left), vertical THR/BRK slider (right), 2× speed toggle and restart-attempt button.
  - Sector popups (S1/S2/S3 with delta vs the pace car), lap popups, lock-up, track-limits ×1/×2 toasts and penalty toast.
  - Carry too much speed into a corner and the car runs wide off the racing line; brake harder than 80% and the wheels lock (less braking, less steering).
  - **Drift, slide and spin mechanics**: flooring the throttle at low speed spins up the rear tyres (wheelspin, less drive, rear smoke); doing it while turning rotates the car into a power-oversteer slide. Braking harder than 78% mid-corner locks the rears and spins the car — past ~80° of yaw you are in a full spin until you slow right down. Lift off to let the tyres bite again; slide friction scrubs speed. The car body visibly yaws with the slide, the HUD shows SLIDE / WHEELSPIN / SPIN! and the rear wheel chips go amber/red.
  - Motion feel: fixed-step physics is interpolated to the frame rate (no stepping/judder), track outline, heading and racing line are low-pass filtered (no camera jitter in curves), the camera zooms out with speed, shakes on kerbs/lock-ups/slides, brake discs glow, speed streaks run past at the edges, and a procedural audio synth gives engine pitch/gear changes, tyre squeal, kerb buzz and spin noise (♪ button mutes).
  - The track is 14.8 m wide with 9 m run-off and 1.4 m kerbs, camera zoomed to show the road at ~26–30% of screen width, so the lane, white line, kerbs and your position in the road are easy to read.
  - Three off-track excursions = +3.0 s track-limits penalty. Hitting the barrier is a crash — a DNF in the race, a void lap in qualifying.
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
| Dev points | 1 per completed lap in every session | ~12 pts/weekend (4 practice + 3 quali + 5 race) = ~276/season, close to the 279 needed for all 24 upgrades; skipping practice costs about a third of the upgrades |
| Rivals | 10–24 upgrades each (0.48–1.10 s/lap), delivered on a per-round schedule | Top teams develop faster; Cadillac develops hardest from a low base |
| Logistics | Road $0.18M (Europe only), sea $0.38M (needs 21+ day gap), air $0.95M Europe / $1.45M flyaway; travel $0.05–0.17M; hotel $0.06–0.18M | Outside the cost cap, like the real travel exemption; team budgets $30M top / $25M midfield / $22M backmarkers; rivals follow the same policy |
| Lap times | Real circuit outlines (from the surveyed open dataset below) calibrated so a perfect standing lap matches a target 2026 pole time (e.g. Monaco 1:10.6, Monza 1:18.8, Spa 1:40.5) | Real pole times; rival laps = reference + team form + driver skill + noise; qualifying is best of 3, race adds launch loss, tyre degradation and occasional reliability DNFs |

Sources: Wikipedia "2026 Formula One World Championship" and FIA 2026 cost-cap reporting. Circuit outlines: [bacinger/f1-circuits](https://github.com/bacinger/f1-circuits) (MIT) — baked into `sim/CircuitOutlines.kt` by `tools/gen_outlines.py`. Gameplay mechanics are modelled on **Lap Rat** (Pitlandia / Magic Spark Builders) — slider throttle/brake, self-steering car on a racing line, lock-ups, track limits and crash DNF. The logistics screen takes UI cues from **Pocket Pilots** (NimbleBit).

This is a fan-made game, not affiliated with Formula 1, the FIA or any team. Circuit shapes are real outlines adapted for play; kerbs, run-off paint, scenery and braking boards are generated procedurally, so surroundings are not a survey-accurate map.

## Build & run

Requirements: JDK 17 and Android SDK (compileSdk 36). Everything else comes from the Gradle wrapper.

```bash
./gradlew assembleDebug            # APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest        # JVM tests: calibration, physics rules, season balance, full game flow
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

A pre-built debug APK is checked in at the repo root: `F1Manager-v1.2.0-debug.apk`.

## Changelog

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
