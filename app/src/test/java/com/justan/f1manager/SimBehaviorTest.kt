package com.justan.f1manager

import com.justan.f1manager.data.GameData
import com.justan.f1manager.sim.CareerSim
import com.justan.f1manager.sim.CarPerf
import com.justan.f1manager.sim.CarSim
import com.justan.f1manager.sim.EventKind
import com.justan.f1manager.sim.HotLapSession
import com.justan.f1manager.sim.RaceAi
import com.justan.f1manager.sim.ReferenceDriver
import com.justan.f1manager.sim.SessionMode
import com.justan.f1manager.sim.Track
import com.justan.f1manager.sim.TrackCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SimBehaviorTest {

    private fun driveSession(session: HotLapSession, maxTime: Double = 4000.0): Double {
        val profile = ReferenceDriver.speedProfile(session.track, session.perf)
        var t = 0.0
        val dt = 0.02
        while (t < maxTime) {
            when (session.phase) {
                HotLapSession.Phase.READY -> return t
                HotLapSession.Phase.BETWEEN_ATTEMPTS -> session.startNextAttempt()
                HotLapSession.Phase.FINISHED -> return t
                HotLapSession.Phase.RUNNING -> {
                    val input = ReferenceDriver.control(session.track, profile, session.sim.s, session.sim.v)
                    session.step(input, dt)
                    t += dt
                }
            }
        }
        return t
    }

    @Test
    fun referenceDriverHitsTargetOnEveryCircuit() {
        for (c in GameData.circuits) {
            val track = TrackCache.get(c)
            val session = HotLapSession(SessionMode.QUALIFYING, track, CarPerf.BASE)
            session.begin()
            driveSession(session)
            assertEquals("quali attempts for ${c.id}", 3, session.laps.size)
            val best = session.bestLapTime()
            val diff = best - c.targetPoleSec
            val startKmh = session.sim.v * 3.6
            println("%-12s quali best=%.3f target=%.2f diff=%+.3f start=%.0fkph".format(c.id, best, c.targetPoleSec, diff, startKmh))
            assertTrue("${c.id} best lap off target by $diff", abs(diff) < 0.8)
            assertEquals("no penalties on reference lap ${c.id}", 0.0, session.penaltiesSec, 1e-6)
        }
    }

    @Test
    fun hotLapsStartFlyingAndRaceStartsFromTheGrid() {
        val track = TrackCache.get(GameData.circuitById["italy"]!!)
        val q = HotLapSession(SessionMode.QUALIFYING, track, CarPerf.BASE)
        q.begin()
        assertTrue("qualifying opens with an auto-driven run-up", q.approaching)
        assertFalse("lap clock waits for the line", q.started)
        assertTrue("already at speed on the run-up (v=${q.sim.v})", q.sim.v > 30.0)
        assertTrue("run-up starts behind the line", q.sim.s > track.geom.totalLen * 0.85)
        var t = 0.0
        while (q.approaching && t < 12.0) { q.step(0.0, 0.02); t += 0.02 }
        assertFalse("run-up hands over at the line", q.approaching)
        assertTrue("lap clock starts at the line", q.started)
        assertEquals("clock starts from zero at the line", 0.0, q.lapClock, 1e-9)
        assertTrue("handover speed flying (v=${q.sim.v})", q.sim.v > 20.0)

        val p = HotLapSession(SessionMode.PRACTICE, track, CarPerf.BASE)
        p.begin()
        assertTrue("practice opens with a run-up", p.approaching)
        assertTrue("practice run-up at speed (v=${p.sim.v})", p.sim.v > 30.0)
        assertFalse(p.started)

        val r = HotLapSession(SessionMode.RACE, track, CarPerf.BASE)
        r.begin()
        assertEquals("race starts from a standstill", 0.0, r.sim.v, 1e-9)
        assertFalse("race clock waits for the launch", r.started)
    }

    @Test
    fun referenceDriverCompletesFiveLapRace() {
        for (id in listOf("australia", "monaco", "belgium", "italy")) {
            val track = TrackCache.get(GameData.circuitById[id]!!)
            val session = HotLapSession(SessionMode.RACE, track, CarPerf.BASE)
            session.begin()
            driveSession(session)
            assertTrue("$id race finished", session.phase == HotLapSession.Phase.FINISHED)
            assertFalse("$id race not crashed", session.crashed)
            assertEquals("$id race laps", GameData.RACE_LAPS, session.laps.size)
            val first = session.laps.first().time
            val last = session.laps.last().time
            println("%-10s race first=%.3f last=%.3f total=%.2f".format(id, first, last, session.totalTime()))
            assertTrue("$id flying lap faster than standing start", last < first)
        }
    }

    @Test
    fun referenceDriverCompletesPracticeSession() {
        val track = TrackCache.get(GameData.circuitById["austria"]!!)
        val session = HotLapSession(SessionMode.PRACTICE, track, CarPerf.BASE)
        session.begin()
        driveSession(session)
        assertEquals(HotLapSession.Phase.FINISHED, session.phase)
        assertEquals("practice completes after 3 laps", 3, session.laps.size)
    }

    @Test
    fun lockupBrakesWorseThanThreshold() {
        val geom = TrackCache.get(GameData.circuitById["austria"]!!).geom
        val track = Track(geom, 1.0)
        // find a straight-ish sample
        var straight = 0
        for (i in 0 until geom.n) if (abs(geom.lineCurv[i]) < 0.002) { straight = i; break }
        val sStraight = straight * geom.ds
        val a = CarSim(track, CarPerf.BASE); a.s = sStraight; a.v = 80.0
        val b = CarSim(track, CarPerf.BASE); b.s = sStraight; b.v = 80.0
        var locksA = 0
        var locksB = 0
        repeat(25) {
            a.step(-0.75, 0.02); b.step(-0.95, 0.02)
            if (a.pendingLockEvent) locksA++
            if (b.pendingLockEvent) locksB++
        }
        println("brake 0.75 -> v=${"%.1f".format(a.v)}; brake 0.95 (locked) -> v=${"%.1f".format(b.v)}")
        assertEquals(0, locksA)
        assertTrue("braking over 80% locks up", locksB >= 1)
        // Lap Rat's lock-up is mainly about steering; it still brakes hard, just a little worse
        assertTrue("locked brakes stop worse (a=${"%.1f".format(a.v)} b=${"%.1f".format(b.v)})", b.v > a.v + 0.8)
    }

    @Test
    fun lockupInCornerSlidesWide() {
        val track = TrackCache.get(GameData.circuitById["monaco"]!!)
        val geom = track.geom
        var cornerIdx = 0
        var bestK = 0.0
        for (i in 0 until geom.n) if (abs(geom.lineCurv[i]) > bestK) { bestK = abs(geom.lineCurv[i]); cornerIdx = i }
        val sCorner = (cornerIdx - 10) * geom.ds // a little before the tightest point
        val clean = CarSim(track, CarPerf.BASE); clean.s = sCorner; clean.v = 65.0
        val locked = CarSim(track, CarPerf.BASE); locked.s = sCorner; locked.v = 65.0
        repeat(30) { clean.step(-0.70, 0.02); locked.step(-0.95, 0.02) }
        println("clean lat=${"%.2f".format(clean.lat)} locked lat=${"%.2f".format(locked.lat)} crashed=${locked.pendingCrash}")
        assertTrue("locked car slides further off line", abs(locked.lat) > abs(clean.lat) + 0.2)
    }

    @Test
    fun practiceHasNoTrackLimits() {
        val track = TrackCache.get(GameData.circuitById["monaco"]!!)
        val session = HotLapSession(SessionMode.PRACTICE, track, CarPerf.BASE)
        session.begin()
        session.step(0.5, 0.001)
        repeat(4) {
            session.sim.lat = 9.0
            session.step(0.0, 0.001)
            session.sim.lat = 0.0
            session.step(0.0, 0.001)
        }
        assertEquals("practice does not count track limits", 0, session.totalOffTracks)
        assertEquals(0, session.offCount)
        assertEquals(0.0, session.penaltiesSec, 1e-9)
        assertEquals(0.0, session.racePenaltySec, 1e-9)
        assertFalse(session.events.any { it.kind == EventKind.OFF_TRACK || it.kind == EventKind.PENALTY })
        assertEquals(HotLapSession.Phase.RUNNING, session.phase)
    }

    @Test
    fun raceThreeOffTracksAddThreeSecondsToTheFinalResult() {
        val track = TrackCache.get(GameData.circuitById["monaco"]!!)
        val session = HotLapSession(SessionMode.RACE, track, CarPerf.BASE)
        session.begin()
        session.step(0.5, 0.001) // launch
        repeat(3) { n ->
            session.sim.lat = 9.0
            session.step(0.0, 0.001)
            session.sim.lat = 0.0
            session.step(0.0, 0.001)
            if (n < 2) {
                assertEquals(0.0, session.racePenaltySec, 1e-9)
                assertEquals(n + 1, session.offCount)
            }
        }
        assertEquals(0, session.offCount)
        assertEquals(3, session.totalOffTracks)
        assertEquals("3 offs = 3s to the final race time", 3.0, session.racePenaltySec, 1e-9)
        assertEquals(3.0, session.penaltiesSec, 1e-9)
        assertTrue(session.events.any { it.kind == EventKind.PENALTY })
        assertEquals("total time includes the penalty", session.raceLapsTotal() + 3.0, session.totalTime(), 1e-9)
        // another 3 offs add another 3s
        repeat(3) {
            session.sim.lat = 9.0
            session.step(0.0, 0.001)
            session.sim.lat = 0.0
            session.step(0.0, 0.001)
        }
        assertEquals(6.0, session.racePenaltySec, 1e-9)
    }

    @Test
    fun qualifyingOffTrackVoidsTheLap() {
        val track = TrackCache.get(GameData.circuitById["monaco"]!!)
        val session = HotLapSession(SessionMode.QUALIFYING, track, CarPerf.BASE)
        session.begin()
        while (session.approaching) session.step(0.0, 0.02)   // auto run-up to the line
        session.step(0.5, 0.001)
        session.sim.lat = 12.0
        session.step(0.0, 0.001)
        assertEquals("one off-track invalidates the qualifying lap", HotLapSession.Phase.BETWEEN_ATTEMPTS, session.phase)
        assertFalse(session.crashed)
        assertEquals(0, session.laps.size)
        assertTrue(session.voidReason != null)
        assertEquals(1, session.totalOffTracks)
        assertTrue(session.events.any { it.kind == EventKind.OFF_TRACK })
        // the next attempt starts fresh and flying
        session.startNextAttempt()
        assertEquals(1, session.attemptIndex)
        assertEquals(HotLapSession.Phase.RUNNING, session.phase)
        assertEquals(0, session.lapOffs)
        assertTrue(session.sim.v > 30.0)
        assertTrue(session.voidReason == null)
    }

    @Test
    fun racePenaltyDropsPlayerBehindARivalWithinThreeSeconds() {
        val rival = RaceAi("russell", List(5) { 80.6 }, false) // 403.0
        val playerLaps = List(5) { 80.4 }                        // 402.0, 1.0s ahead of the rival
        val clean = CareerSim.raceClassification(listOf(rival), playerLaps, false)
        assertEquals(GameData.PLAYER_ID, clean.first().driverId)
        val penalised = CareerSim.raceClassification(listOf(rival), playerLaps, false, playerPenalty = 3.0)
        assertEquals("rival within 3s finishes ahead after the penalty", "russell", penalised.first().driverId)
        val pOut = penalised.first { it.driverId == GameData.PLAYER_ID }
        assertEquals(2, penalised.indexOfFirst { it.driverId == GameData.PLAYER_ID } + 1)
        assertEquals(405.0, pOut.total!!, 1e-9)
        assertEquals(3.0, pOut.penalty, 1e-9)
        assertEquals("rival more than 3s behind stays behind", GameData.PLAYER_ID,
            CareerSim.raceClassification(listOf(RaceAi("russell", List(5) { 81.4 }, false)), playerLaps, false, 3.0).first().driverId)
    }

    @Test
    fun flatOutIntoMonacoWallIsDnf() {
        val track = TrackCache.get(GameData.circuitById["monaco"]!!)
        val session = HotLapSession(SessionMode.RACE, track, CarPerf.BASE)
        session.begin()
        var t = 0.0
        while (session.phase == HotLapSession.Phase.RUNNING && t < 180.0) {
            session.step(1.0, 0.02); t += 0.02
        }
        println("flatout: crashed=${session.crashed} t=$t laps=${session.laps.size} offs=${session.totalOffTracks}")
        assertTrue(session.crashed)
        assertEquals(HotLapSession.Phase.FINISHED, session.phase)
        assertEquals(0, session.laps.size)
    }

    @Test
    fun flyingLapRunUpAdjustsHandoverSpeedForTheCornerAhead() {
        // China: the line is right before a slow T1, so the handover cap must bite hard
        val china = TrackCache.get(GameData.circuitById["china"]!!)
        val ideal = ReferenceDriver.flyingStartSpeed(china, CarPerf.BASE)
        val safe = ReferenceDriver.handoverSpeed(china, CarPerf.BASE)
        println("china ideal line speed=${"%.0f".format(ideal * 3.6)} kph safe handover=${"%.0f".format(safe * 3.6)} kph")
        assertTrue("china handover (${"%.0f".format(safe * 3.6)}) capped well below ideal (${"%.0f".format(ideal * 3.6)})", safe < ideal - 8.0)

        val s = HotLapSession(SessionMode.QUALIFYING, china, CarPerf.BASE)
        s.begin()
        assertTrue(s.approaching)
        assertFalse(s.started)
        assertTrue("run-up starts behind the line", s.sim.s > china.geom.totalLen - 700.0)
        var t = 0.0
        while (s.approaching && t < 12.0) { s.step(0.0, 0.02); t += 0.02 }
        assertFalse(s.approaching)
        assertTrue(s.started)
        assertEquals(0.0, s.lapClock, 1e-9)
        assertTrue("handover speed (${"%.0f".format(s.sim.v * 3.6)}) respects the safe cap", s.sim.v <= safe + 1.5)
        // on a circuit whose line is followed by a long straight the cap doesn't bite
        val monza = TrackCache.get(GameData.circuitById["italy"]!!)
        assertEquals(
            "monza line speed uncapped",
            ReferenceDriver.flyingStartSpeed(monza, CarPerf.BASE),
            ReferenceDriver.handoverSpeed(monza, CarPerf.BASE), 1e-6
        )
    }

    @Test
    fun flatOutQualifyingLapIsVoidedAndNextAttemptStillRuns() {
        val track = TrackCache.get(GameData.circuitById["monaco"]!!)
        val session = HotLapSession(SessionMode.QUALIFYING, track, CarPerf.BASE)
        session.begin()
        var t = 0.0
        while (session.phase == HotLapSession.Phase.RUNNING && t < 200.0) {
            session.step(1.0, 0.02); t += 0.02
        }
        assertEquals(HotLapSession.Phase.BETWEEN_ATTEMPTS, session.phase)
        assertEquals("a messy lap cannot set a time", 0, session.laps.size)
        assertTrue("void reason recorded", session.voidReason != null)
        session.startNextAttempt()
        assertEquals(1, session.attemptIndex)
        assertEquals(HotLapSession.Phase.RUNNING, session.phase)
        assertFalse(session.crashed)
        assertTrue("next attempt starts flying", session.sim.v > 30.0)
    }

    // ---- driving feel: real lock-up, wheelspin, fishtail and spin (Lap Rat mechanics) -------------

    /** Drive the reference line until the first corner exit where the reference driver feeds throttle. */
    private fun driveToCornerExit(sim: CarSim, track: Track): Boolean {
        val profile = ReferenceDriver.speedProfile(track, sim.perf)
        val g = track.geom
        var t = 0.0
        while (t < 120.0) {
            val inp = ReferenceDriver.control(track, profile, sim.s, sim.v)
            val inCorner = abs(g.lineCurvAt(sim.s)) > 0.012 && sim.v in 22.0..62.0
            if (inCorner && abs(sim.yaw) > 0.02 && inp > 0.45 && sim.yaw * g.lineCurvAt(sim.s) > 0) return true
            sim.step(inp, 0.01); t += 0.01
            if (sim.pendingCrash || sim.lapCrossed) return false
        }
        return false
    }

    @Test
    fun lockupPlowsStraightUntilEased() {
        val track = TrackCache.get(GameData.circuitById["italy"]!!)
        val locked = CarSim(track, CarPerf.BASE)
        // arrive at T1 at speed, hit the brakes way over the lock threshold
        locked.s = 400.0; locked.v = 85.0
        var t = 0.0
        var maxLat = 0.0
        while (t < 1.2 && !locked.pendingCrash && locked.v > 20.0) {
            locked.step(-0.95, 0.01); t += 0.01
            maxLat = maxOf(maxLat, abs(locked.lat))
        }
        assertTrue("brakes locked while held", locked.locked || locked.pendingCrash)
        assertTrue("locked fronts cannot steer (yaw=${"%.3f".format(locked.yaw)})", abs(locked.yaw) < 0.02)
        assertTrue("a locked car plows off the line (lat=${"%.2f".format(maxLat)})", maxLat > 1.2 || locked.pendingCrash)
        // ease below the release threshold: steering comes back and the nose turns
        if (!locked.pendingCrash) {
            locked.lat = 1.5; locked.gamma = 0.0; locked.yaw = 0.0
            var turned = 0.0
            repeat(40) { locked.step(-0.55, 0.01); turned = maxOf(turned, abs(locked.yaw)) }
            assertFalse("easing below 68% unlocks the wheels", locked.locked)
            assertTrue("easing off restores steering (yaw=${"%.3f".format(turned)})", turned > 0.02)
        }
    }

    @Test
    fun wheelspinFishtailsAndLiftingOffCatchesIt() {
        val track = TrackCache.get(GameData.circuitById["barcelona"]!!)
        val sim = CarSim(track, CarPerf.BASE)
        sim.v = ReferenceDriver.speedProfile(track, CarPerf.BASE)[0]
        assertTrue("reached a corner exit", driveToCornerExit(sim, track))
        var maxYaw = 0.0
        var sawWheelspin = false
        var spun = false
        var t = 0.0
        while (t < 0.35) {
            sim.step(1.0, 0.01); t += 0.01
            maxYaw = maxOf(maxYaw, abs(sim.yaw))
            if (sim.wheelspin) sawWheelspin = true
            if (sim.pendingSpinEvent) spun = true
        }
        assertTrue("full throttle lights up the rears", sawWheelspin)
        assertTrue("the rear steps out (yaw=${"%.2f".format(maxYaw)})", maxYaw > 0.12)
        assertTrue("a short stab is a fishtail, not a spin", !spun)
        // lift off and brake: the rear regrips and the car straightens out
        val yawAtLift = abs(sim.yaw)
        t = 0.0
        while (t < 0.9 && !sim.pendingCrash) {
            sim.step(-0.30, 0.01); t += 0.01
            if (sim.pendingSpinEvent) spun = true
        }
        assertFalse("catching it with a lift does not spin", spun)
        assertTrue("yaw decays after lifting (${"%.2f".format(yawAtLift)} -> ${"%.2f".format(abs(sim.yaw))})", abs(sim.yaw) < yawAtLift * 0.75)
    }

    @Test
    fun aggressiveThrottleThroughCornerSpins() {
        val track = TrackCache.get(GameData.circuitById["barcelona"]!!)
        val sim = CarSim(track, CarPerf.BASE)
        sim.v = ReferenceDriver.speedProfile(track, CarPerf.BASE)[0]
        assertTrue("reached a corner exit", driveToCornerExit(sim, track))
        var spun = false
        var maxYaw = 0.0
        var t = 0.0
        while (t < 1.6 && !sim.pendingCrash) {
            sim.step(1.0, 0.01); t += 0.01
            maxYaw = maxOf(maxYaw, abs(sim.yaw))
            if (sim.pendingSpinEvent) spun = true
        }
        assertTrue("holding full throttle through the corner spins the car (maxYaw=${"%.2f".format(maxYaw)})", spun && sim.spinning)
    }

    @Test
    fun steeringFollowsTheRacingLineThroughATransition() {
        // the reference driver should hold the line within ~1 m through corners, nose pointing in
        val track = TrackCache.get(GameData.circuitById["barcelona"]!!)
        val perf = CarPerf.BASE
        val profile = ReferenceDriver.speedProfile(track, perf)
        val sim = CarSim(track, perf)
        sim.v = profile[0]
        var maxLat = 0.0; var maxGamma = 0.0; var yawed = 0.0
        var t = 0.0
        while (t < 200.0 && !sim.lapCrossed && !sim.pendingCrash) {
            sim.step(ReferenceDriver.control(track, profile, sim.s, sim.v), 0.02); t += 0.02
            maxLat = maxOf(maxLat, abs(sim.lat))
            maxGamma = maxOf(maxGamma, abs(sim.gamma))
            yawed = maxOf(yawed, abs(sim.yaw))
        }
        assertTrue("completed a lap", sim.lapCrossed)
        assertTrue("held the racing line within 1.2 m (maxLat=${"%.2f".format(maxLat)})", maxLat < 1.2)
        assertTrue("did not drift sideways (maxGamma=${"%.2f".format(maxGamma)})", maxGamma < 0.15)
        assertTrue("nose turns into the corner (yaw=${"%.3f".format(yawed)})", yawed > 0.02)
    }

    // ---- longitudinal dynamics: fitted to Lap Rat's gameplay clips -------------------------------

    private fun straightStart(track: Track, need: Int = 80): Double {
        val g = track.geom
        for (i in 0 until g.n) {
            var ok = true
            for (k in 0 until need) if (abs(g.curv[(i + k) % g.n]) > 0.0015) { ok = false; break }
            if (ok) return i * g.ds
        }
        return 0.0
    }

    @Test
    fun speedDynamicsMatchLapRat() {
        val track = TrackCache.get(GameData.circuitById["italy"]!!)
        val perf = CarPerf.BASE
        val s0 = straightStart(track)
        // top speed ~345 kph and no throttle authority left there
        assertTrue("top speed ${"%.0f".format(perf.topSpeed * 3.6)} kph", perf.topSpeed * 3.6 in 335.0..355.0)
        assertTrue("top speed is terminal at the limiter", perf.accelAt(perf.topSpeed) <= perf.dragAt(perf.topSpeed) + 0.15)

        // lifting off the throttle slows the car right away: aero drag dominates at speed (~6.5 m/s^2
        // at 320 kph) and engine braking is strong in low gears (~2.9 m/s^2 total at 150 kph in 4th)
        val coast = CarSim(track, perf); coast.s = s0; coast.v = 89.0
        repeat(100) { coast.step(0.0, 0.01) }
        val coastTop = 89.0 - coast.v
        assertTrue("coast decel at 320 kph (${"%.2f".format(coastTop)} m/s2)", coastTop in 5.5..7.5)
        val coastMid = CarSim(track, perf); coastMid.s = s0; coastMid.v = 42.0
        repeat(100) { coastMid.step(0.0, 0.01) }
        val coast150 = 42.0 - coastMid.v
        assertTrue("coast decel at 150 kph (${"%.2f".format(coast150)} m/s2)", coast150 in 2.0..3.2)
        assertTrue("lifting still slows in low gears", coast150 in 2.2..3.4)
        // a tiny whiff of throttle should no longer hold speed on its own at 150 kph
        val whiff = CarSim(track, perf); whiff.s = s0; whiff.v = 42.0
        repeat(100) { whiff.step(0.05, 0.01) }
        assertTrue("5% throttle does not hold speed at 150 kph", whiff.v < 42.0 - 1.0)

        // full throttle on a straight: no wheelspin, punchy mid-range (Lap Rat ~11 m/s^2 at 180 kph)
        val acc = CarSim(track, perf); acc.s = s0; acc.v = 48.0
        var a150 = 0.0
        var sawWs = false
        repeat(100) {
            acc.step(1.0, 0.01)
            if (abs(acc.v * 3.6 - 180.0) < 6.0 && a150 == 0.0) a150 = acc.accelValue
            if (acc.wheelspin) sawWs = true
        }
        assertFalse("straight-line full throttle must not flag wheelspin", sawWs)
        assertTrue("accel around 180 kph is 9.5-13 m/s2 (got ${"%.1f".format(a150)})", a150 in 9.5..13.0)

        // braking at 300 kph is downforce-heavy: 40+ m/s^2 unlocked, still 28+ while locked
        val clean = CarSim(track, perf); clean.s = s0; clean.v = 83.0
        val locked = CarSim(track, perf); locked.s = s0; locked.v = 83.0
        clean.step(-0.78, 0.01)
        locked.step(-1.0, 0.01)
        val cleanBrake = -clean.accelValue
        val lockBrake = -locked.accelValue
        assertTrue("threshold braking at 300 kph (${"%.1f".format(cleanBrake)} m/s2)", cleanBrake > 32.0)
        assertTrue("locked braking at 300 kph still strong (${"%.1f".format(lockBrake)} m/s2)", lockBrake > 26.0)
        assertTrue("locked brakes worse than threshold", cleanBrake > lockBrake + 1.5)
        assertTrue("braking is far stronger than acceleration", cleanBrake > a150 * 2.4)
    }

    @Test
    fun downforceSupportsHighSpeedBrakingAndRequiresTrailOffAsSpeedDrops() {
        val track = TrackCache.get(GameData.circuitById["italy"]!!)
        val s0 = straightStart(track)
        val hi = CarSim(track, CarPerf.BASE); hi.s = s0; hi.v = 88.0 // ~317 kph
        val lo = CarSim(track, CarPerf.BASE); lo.s = s0; lo.v = 26.0 // ~94 kph
        repeat(15) {
            hi.step(-0.82, 0.01)
            lo.step(-0.82, 0.01)
        }
        assertFalse("82% brake stays unlocked at 315+ kph thanks to aero downforce", hi.locked)
        assertTrue("holding 82% brake at low speed without bleeding off locks the fronts", lo.locked)
    }

    @Test
    fun fourWheelWeightTransferLoadsOutsideFrontAndRearIndividually() {
        val track = TrackCache.get(GameData.circuitById["barcelona"]!!)
        val sim = CarSim(track, CarPerf.BASE)
        sim.v = ReferenceDriver.speedProfile(track, CarPerf.BASE)[0]
        assertTrue("reached a corner", driveToCornerExit(sim, track))
        val k = track.geom.lineCurvAt(sim.s)
        repeat(20) { sim.step(0.65, 0.01) }
        // LF=0, RF=1, LR=2, RR=3: turning right (k > 0) loads outside LEFT wheels more than inside RIGHT
        if (k > 0) {
            assertTrue("right turn loads LF > RF (${sim.tyreGrip[0]} vs ${sim.tyreGrip[1]})", sim.tyreGrip[0] > sim.tyreGrip[1])
            assertTrue("right turn loads LR > RR (${sim.tyreGrip[2]} vs ${sim.tyreGrip[3]})", sim.tyreGrip[2] > sim.tyreGrip[3])
        } else {
            assertTrue("left turn loads RF > LF (${sim.tyreGrip[1]} vs ${sim.tyreGrip[0]})", sim.tyreGrip[1] > sim.tyreGrip[0])
            assertTrue("left turn loads RR > LR (${sim.tyreGrip[3]} vs ${sim.tyreGrip[2]})", sim.tyreGrip[3] > sim.tyreGrip[2])
        }
        assertTrue("RWD corner-exit throttle works rear axle harder than front",
            (sim.tyreGrip[2] + sim.tyreGrip[3]) > (sim.tyreGrip[0] + sim.tyreGrip[1]))
    }

    @Test
    fun gearboxHysteresisPreventsGearHunting() {
        val track = TrackCache.get(GameData.circuitById["italy"]!!)
        val sim = CarSim(track, CarPerf.BASE)
        sim.s = straightStart(track)
        sim.v = 115.0 / 3.6
        sim.step(0.5, 0.01)
        assertEquals("115 kph going up is still 3rd gear", 3, sim.gear)
        sim.v = 121.0 / 3.6
        sim.step(0.5, 0.01)
        assertEquals("121 kph upshifts to 4th gear", 4, sim.gear)
        // coast slightly down to 116 kph (like T2 in LapRatSample): must hold 4th without hunting
        sim.v = 116.0 / 3.6
        sim.step(0.0, 0.01)
        assertEquals("116 kph coming down holds 4th gear via hysteresis", 4, sim.gear)
    }

    @Test
    fun minimumCurvatureRacingLineUsesOutsideApexOutside() {
        val track = TrackCache.get(GameData.circuitById["italy"]!!)
        val g = track.geom
        var sawInsideApex = false
        var sawOutsideApproach = false
        for (i in 0 until g.n) {
            if (abs(g.curv[i]) > 0.010 && g.lineOff[i] * kotlin.math.sign(g.curv[i]) > 1.5) sawInsideApex = true
            if (abs(g.curv[i]) < 0.0015 && abs(g.lineOff[i]) > 0.6) sawOutsideApproach = true
        }
        assertTrue("racing line clips inside apexes", sawInsideApex)
        assertTrue("racing line swings wide on corner approaches/exits", sawOutsideApproach)
    }

    @Test
    fun hotLapSpinVoidsWithCornerDiagnosticWhileRaceSpinAllowsRecovery() {
        val track = TrackCache.get(GameData.circuitById["barcelona"]!!)
        val q = HotLapSession(SessionMode.QUALIFYING, track, CarPerf.BASE)
        q.begin()
        while (q.approaching) q.step(0.0, 0.02)
        // drive cleanly to the first corner, then carry excess speed & pin throttle to provoke a spin
        val prof = ReferenceDriver.speedProfile(track, CarPerf.BASE)
        var t = 0.0
        while (t < 40.0 && q.phase == HotLapSession.Phase.RUNNING) {
            val k = abs(track.geom.lineCurvAt(q.sim.s))
            val inp = if (k > 0.011 && q.sim.v < 65.0) 1.0 else ReferenceDriver.control(track, prof, q.sim.s, q.sim.v)
            q.step(inp, 0.01)
            t += 0.01
        }
        assertEquals("qualifying spin/breach pauses between attempts", HotLapSession.Phase.BETWEEN_ATTEMPTS, q.phase)
        assertNotNull("diagnostic headline recorded", q.voidHeadline)
        assertNotNull("diagnostic reason recorded", q.voidReason)
        println("Qualifying failure diagnostic: ${q.voidHeadline} — ${q.voidReason}")

        // Verify direct spin in Qualifying produces "Spun at T#" and Race mode stays RUNNING on spin
        val p = HotLapSession(SessionMode.PRACTICE, track, CarPerf.BASE)
        p.begin()
        while (p.approaching) p.step(0.0, 0.02)
        assertTrue(driveToCornerExit(p.sim, track))
        t = 0.0
        while (t < 3.0 && p.phase == HotLapSession.Phase.RUNNING) {
            p.step(1.0, 0.01); t += 0.01
        }
        if (!p.crashed) {
            assertEquals("practice spin enters retry screen without ending session", HotLapSession.Phase.BETWEEN_ATTEMPTS, p.phase)
            assertTrue("spin headline names corner (got ${p.voidHeadline})", p.voidHeadline?.startsWith("Spun at T") == true)
            p.startNextAttempt()
            assertEquals("practice Try again resumes running", HotLapSession.Phase.RUNNING, p.phase)
        }

        val r = HotLapSession(SessionMode.RACE, track, CarPerf.BASE)
        r.begin()
        r.step(1.0, 0.02) // launch
        r.sim.v = prof[0]
        assertTrue(driveToCornerExit(r.sim, track))
        // keep car near centre of track and spin it; race should stay RUNNING unless barrier hit
        var sawRaceSpin = false
        t = 0.0
        while (t < 2.0 && !r.crashed) {
            r.sim.lat = r.sim.lat.coerceIn(-4.0, 4.0)
            r.step(1.0, 0.01); t += 0.01
            if (r.events.any { it.kind == EventKind.SPIN }) { sawRaceSpin = true; break }
        }
        assertTrue("race records spin event", sawRaceSpin)
        assertEquals("race does not end on spin", HotLapSession.Phase.RUNNING, r.phase)
    }

    @Test
    fun sessionStartupAndPrewarmEliminateFreeze() {
        TrackCache.clear()
        val circuit = GameData.circuitById["monza"] ?: GameData.circuitById["italy"]!!
        val state = com.justan.f1manager.data.CareerState("mclaren", "piastri").also { it.initStandings() }
        CareerSim.confirmLogistics(state, 0, "air", "economy", "3star")

        // Background pre-warm (what MainActivity runs while viewing the hub)
        val tCold0 = System.nanoTime()
        CareerSim.prewarmRound(circuit, 0, state)
        val coldMs = (System.nanoTime() - tCold0) / 1_000_000.0

        // Once pre-warmed, Practice / Qualifying / Race setup + standingCumTimes is instantaneous
        val tWarm0 = System.nanoTime()
        val track = TrackCache.get(circuit)
        val perf = CareerSim.playerPerf(circuit, 0, state)
        val prac = CareerSim.buildPracticeOpponents(circuit, 0, state)
        val quali = CareerSim.buildQualiOpponents(circuit, 0, state)
        val race = CareerSim.buildRaceOpponents(circuit, 0, state)
        val stand = ReferenceDriver.standingCumTimes(track, perf)
        val warmMs = (System.nanoTime() - tWarm0) / 1_000_000.0

        println("session setup: coldPrewarm=${"%.1f".format(coldMs)}ms warmStart=${"%.2f".format(warmMs)}ms")
        assertEquals(21, prac.size)
        assertEquals(21, quali.size)
        assertEquals(21, race.size)
        assertTrue(stand.last() > 50.0)
        assertTrue("cold prewarm fast (${coldMs}ms)", coldMs < 2200.0)
        assertTrue("warm session start instantaneous (${warmMs}ms)", warmMs < 40.0)
    }

    @Test
    fun brakingDistanceBoardsAreConsistentApexAnchoredAndNonOverlappingOnEveryCircuit() {
        for (c in GameData.circuits) {
            val track = TrackCache.get(c)
            val g = track.geom
            val totalLen = g.totalLen
            val bCorners = ReferenceDriver.brakingCorners(track, CarPerf.BASE)
            val boards = ReferenceDriver.buildBrakingBoards(track, CarPerf.BASE)
            assertTrue("${c.id} has braking corners", bCorners.isNotEmpty())
            assertTrue("${c.id} has braking boards", boards.isNotEmpty())

            val brakeCornerNums = bCorners.map { it.num }.toSet()
            for (b in boards) {
                assertTrue("${c.id} board belongs to a real braking corner (not a flat-out kink)", b.cornerNum in brakeCornerNums)
                val distToApex = ((b.apexS - b.s) % totalLen + totalLen) % totalLen
                assertEquals("${c.id} T${b.cornerNum} ${b.distMeters}m board exact distance to apex", b.distMeters.toDouble(), distToApex, 0.05)
            }

            // For each braking corner, its boards must sit strictly after the previous braking corner's apex
            // and descend monotonically (300 -> 200 -> 100) with zero cross-corner interleaving
            for (i in bCorners.indices) {
                val curr = bCorners[i]
                val prev = bCorners[(i - 1 + bCorners.size) % bCorners.size]
                val gap = if (bCorners.size > 1) ((curr.apexS - prev.apexS) % totalLen + totalLen) % totalLen else totalLen
                val cBoards = boards.filter { it.cornerNum == curr.num }
                var lastDist = Int.MAX_VALUE
                for (b in cBoards) {
                    assertTrue("${c.id} T${curr.num} boards strictly descending", b.distMeters < lastDist)
                    lastDist = b.distMeters
                    val afterPrevApex = ((b.s - prev.apexS) % totalLen + totalLen) % totalLen
                    assertTrue(
                        "${c.id} T${curr.num} ${b.distMeters}m board never sits behind previous braking apex (afterPrev=$afterPrevApex gap=$gap)",
                        bCorners.size == 1 || (afterPrevApex > 25.0 && afterPrevApex < gap)
                    )
                }
            }
        }
        // China T1 sits ~80-130m after s=0, so its 200m/300m boards must wrap before s=0 instead of being dropped
        val china = TrackCache.get(GameData.circuitById["china"]!!)
        val chinaT1 = ReferenceDriver.brakingCorners(china, CarPerf.BASE).first()
        val chinaT1Boards = ReferenceDriver.buildBrakingBoards(china, CarPerf.BASE).filter { it.cornerNum == chinaT1.num }
        assertTrue("China T1 keeps wrapped 200/300m boards across start/finish line (got ${chinaT1Boards.map { it.distMeters }})", chinaT1Boards.size >= 2)
    }

    @Test
    fun raceGridPlacesAllTwentyOneRivalsInStaggeredFormationAndDrivesFullRace() {
        val circuit = GameData.circuitById["italy"]!!
        val track = TrackCache.get(circuit)
        val g = track.geom
        val state = com.justan.f1manager.data.CareerState("mclaren", "piastri").also { it.initStandings() }
        val qualiOpp = CareerSim.buildQualiOpponents(circuit, 0, state)
        val cls = CareerSim.qualiClassification(qualiOpp, circuit.targetPoleSec + 0.35)
        val grid = cls.map { it.driverId }
        val pGrid = grid.indexOf(GameData.PLAYER_ID) + 1
        val raceOpp = CareerSim.buildRaceOpponents(circuit, 0, state)
        val refStand = ReferenceDriver.standingCumTimes(track, CarPerf.BASE)
        val refFly = ReferenceDriver.flyingCumTimes(track, CarPerf.BASE)

        // At t = 0 (3-2-1 countdown), all 21 rivals stand in distinct staggered 2x11 grid slots
        val gridPoses = CareerSim.computeRivalPoses(
            geom = g, refStand = refStand, refFly = refFly,
            opponents = raceOpp, grid = grid, playerTeamId = "mclaren",
            playerGridPos = pGrid, raceElapsed = 0.0,
            playerS = 0.0, playerCenterLat = CareerSim.gridSlotCenterLat(pGrid)
        )
        assertEquals("all 21 rival cars present on race grid", 21, gridPoses.size)
        assertEquals("every rival has a unique grid slot", 21, gridPoses.map { it.gridPos }.toSet().size)
        assertFalse("player's grid slot is reserved for player", gridPoses.any { it.gridPos == pGrid })
        val aheadOnGrid = gridPoses.count { it.totalDist > 0.0 }
        assertEquals("cars ahead on grid match playerGridPos - 1", pGrid - 1, aheadOnGrid)
        for (rp in gridPoses) {
            val expectedLat = if (rp.gridPos % 2 == 1) -2.7 else 2.7
            assertEquals("staggered left/right FIA grid column", expectedLat, rp.centerLat, 1e-6)
        }

        // Mid-race (t = 135 s, Lap 2): active rivals advance smoothly along the circuit and step aside when side-by-side
        val midPoses = CareerSim.computeRivalPoses(
            geom = g, refStand = refStand, refFly = refFly,
            opponents = raceOpp, grid = grid, playerTeamId = "mclaren",
            playerGridPos = pGrid, raceElapsed = 135.0,
            playerS = 1200.0, playerCenterLat = g.lineOffAt(1200.0)
        )
        assertTrue("active rivals have completed Lap 1 by 135 s at Monza", midPoses.count { !it.retired && it.totalDist > g.totalLen * 1.4 } >= 18)

        // Force a side-by-side encounter with the lead rival: rival must leave >= 2.0 m lateral clearance
        val leader = midPoses.first { !it.retired }
        val passPoses = CareerSim.computeRivalPoses(
            geom = g, refStand = refStand, refFly = refFly,
            opponents = raceOpp, grid = grid, playerTeamId = "mclaren",
            playerGridPos = pGrid, raceElapsed = 135.0,
            playerS = leader.s, playerCenterLat = g.lineOffAt(leader.s)
        )
        val leaderDuringPass = passPoses.first { it.driverId == leader.driverId }
        assertTrue(
            "rival pulls into parallel lane during wheel-to-wheel overtake (lat diff=${abs(leaderDuringPass.centerLat - g.lineOffAt(leader.s))})",
            abs(leaderDuringPass.centerLat - g.lineOffAt(leader.s)) >= 1.8
        )

        // Verify 120 Hz fixed-step interpolation on live rivals produces silky-smooth relative motion with ZERO back-and-forth jitter
        val liveRace = HotLapSession(
            mode = SessionMode.RACE,
            track = track,
            perf = CarPerf.BASE,
            raceOpponents = raceOpp,
            gridOrder = grid,
            playerGridPos = pGrid,
            playerTeamId = "mclaren"
        )
        liveRace.begin()
        liveRace.forceStart()
        // Advance 25 seconds into Lap 1 at FIXED_DT = 0.01 (exact PlayScreen physics rate) so the 22-car pack is at high speed
        val prof = ReferenceDriver.speedProfile(track, CarPerf.BASE)
        val fixedDt = 0.01
        var prevPlayerDist = 0.0
        repeat(2500) {
            prevPlayerDist = liveRace.laps.size * g.totalLen + liveRace.sim.s
            liveRace.step(ReferenceDriver.control(track, prof, liveRace.sim.s, liveRace.sim.v), fixedDt)
        }

        var acc = 0.0
        val frameDt = 1.0 / 120.0 // 120 Hz display vs 100 Hz FIXED_DT (classic beat-frequency stress test!)
        val targetId = raceOpp.first { !it.dnf }.driverId
        var lastRivalDist = Double.NaN
        var lastRelGap = Double.NaN
        var lastGapVel = Double.NaN
        repeat(180) {
            acc += frameDt
            while (acc >= fixedDt) {
                prevPlayerDist = liveRace.laps.size * g.totalLen + liveRace.sim.s
                liveRace.step(ReferenceDriver.control(track, prof, liveRace.sim.s, liveRace.sim.v), fixedDt)
                acc -= fixedDt
            }
            val alpha = (acc / fixedDt).coerceIn(0.0, 1.0)
            val currPlayerDist = liveRace.laps.size * g.totalLen + liveRace.sim.s
            val viewPlayerDist = prevPlayerDist + (currPlayerDist - prevPlayerDist) * alpha
            val poses = liveRace.interpolatedRivalPoses(alpha)
            val rp = poses.first { it.driverId == targetId }
            val relGap = rp.totalDist - viewPlayerDist
            if (!lastRivalDist.isNaN()) {
                val dRival = rp.totalDist - lastRivalDist
                assertTrue("rival moves strictly forward every 120 Hz frame (dRival=$dRival)", dRival > 0.05)
                val gapVel = relGap - lastRelGap
                if (!lastGapVel.isNaN()) {
                    assertTrue(
                        "relative gap has zero frame-to-frame back-and-forth jitter (jerk=${abs(gapVel - lastGapVel)})",
                        abs(gapVel - lastGapVel) < 0.02
                    )
                }
                lastGapVel = gapVel
            }
            lastRivalDist = rp.totalDist
            lastRelGap = relGap
        }
    }

    @Test
    fun bidirectionalSlipstreamPreventsLeaderPullingAwayAndBoostsTrailingTopSpeed() {
        val circuit = GameData.circuitById["italy"]!!
        val track = TrackCache.get(circuit)
        val totalLen = track.geom.totalLen

        // 1. Player leading in clean air vs identical-perf Rival 22 m behind in the player's slipstream:
        //    the trailing rival must accelerate FASTER and close the gap down Monza's main straight!
        val rivalAi = RaceAi("verstappen", List(5) { circuit.targetPoleSec }, dnf = false)
        val leadSession = HotLapSession(
            mode = SessionMode.RACE,
            track = track,
            perf = CarPerf.BASE,
            raceOpponents = listOf(rivalAi),
            gridOrder = listOf(GameData.PLAYER_ID, "verstappen"),
            playerGridPos = 1,
            playerTeamId = "mercedes"
        )
        leadSession.begin()
        leadSession.forceStart()
        leadSession.elapsed = 85.0
        leadSession.laps.add(com.justan.f1manager.sim.LapRecord(80.0, 80.0, 0.0, 345.0, 0, 0))
        val rival = leadSession.liveRivals.first()
        leadSession.sim.s = 52.0
        leadSession.sim.v = 84.0 // ~302 kph
        leadSession.sim.lat = 0.0
        rival.totalDist = totalLen + 30.0
        rival.s = 30.0
        rival.v = 84.0 // identical ~302 kph
        rival.centerLat = track.geom.lineOffAt(30.0)

        val initialGap = (totalLen + leadSession.sim.s) - rival.totalDist
        repeat(200) { leadSession.step(1.0, 0.01) } // 2.0 seconds flat-out down Monza's 580 m main straight
        val finalGap = (leadSession.laps.size * totalLen + leadSession.sim.s) - rival.totalDist

        println("slipstream chase: leaderV=${"%.1f".format(leadSession.sim.v * 3.6)}kph trailerV=${"%.1f".format(rival.v * 3.6)}kph gap ${"%.2f".format(initialGap)}m -> ${"%.2f".format(finalGap)}m")
        assertTrue("leader in clean air has zero slipstream", leadSession.sim.slipstream < 0.01)
        assertTrue("trailing rival reaches higher straight-line speed than clean-air leader (${rival.v * 3.6} vs ${leadSession.sim.v * 3.6})", rival.v > leadSession.sim.v + 1.5)
        assertTrue("leader cannot pull away — trailing rival closes the gap ($initialGap -> $finalGap)", finalGap < initialGap - 2.5)

        // 2. Reverse roles on Monza's main straight (Lap 2, 400+ m of straight ahead): Rival leading
        //    in clean air at 340 kph, Player 24 m behind in rival's slipstream -> Player pulls past 352+ kph!
        val chaseSession = HotLapSession(
            mode = SessionMode.RACE,
            track = track,
            perf = CarPerf.BASE,
            raceOpponents = listOf(rivalAi),
            gridOrder = listOf("verstappen", GameData.PLAYER_ID),
            playerGridPos = 2,
            playerTeamId = "mercedes"
        )
        chaseSession.begin()
        chaseSession.forceStart()
        chaseSession.elapsed = 85.0
        chaseSession.laps.add(com.justan.f1manager.sim.LapRecord(80.0, 80.0, 0.0, 345.0, 0, 0))
        val leadRival = chaseSession.liveRivals.first()
        leadRival.totalDist = totalLen + 54.0
        leadRival.s = 54.0
        leadRival.v = 94.5
        leadRival.centerLat = track.geom.lineOffAt(54.0)
        chaseSession.sim.s = 30.0
        chaseSession.sim.v = 94.5
        chaseSession.sim.lat = 0.0

        repeat(200) { chaseSession.step(1.0, 0.01) }
        println("player towing: slipstream=${"%.2f".format(chaseSession.sim.slipstream)} playerV=${"%.1f".format(chaseSession.sim.v * 3.6)}kph cleanTop=${"%.1f".format(CarPerf.BASE.topSpeed * 3.6)}kph")
        assertTrue("player drafting rival exceeds clean-air top speed (${chaseSession.sim.v * 3.6} kph)", chaseSession.sim.v > CarPerf.BASE.topSpeed + 1.8)
    }

    @Test
    fun cornerPrecisionRequiresModulationAndLineRejoinGlidesGradually() {
        val barca = TrackCache.get(GameData.circuitById["barcelona"]!!)
        val prof = ReferenceDriver.speedProfile(barca, CarPerf.BASE)
        val g = barca.geom

        // 1. Medium and fast corners require real lifting / braking instead of flat-out 345 kph everywhere
        var cornerSamples = 0
        var modulatedSamples = 0
        for (i in 0 until g.n) {
            if (abs(g.curv[i]) > 0.0045) {
                cornerSamples++
                if (prof[i] < CarPerf.BASE.topSpeed - 4.0) modulatedSamples++
            }
        }
        val modulatedFrac = modulatedSamples.toDouble() / maxOf(cornerSamples, 1)
        assertTrue(
            "most corners require lifting/braking below top speed (frac=${"%.2f".format(modulatedFrac)})",
            modulatedFrac > 0.80
        )

        // 2. Pinning 100% throttle into a corner washes wide / breaks traction vs modulated reference control
        val corner = g.corners.first { c ->
            val apexSpeed = g.interp(prof, c.apexS)
            apexSpeed in 32.0..68.0
        }
        val startS = ((corner.entryS - 55.0) % g.totalLen + g.totalLen) % g.totalLen
        val startV = g.interp(prof, startS)

        val modulated = CarSim(barca, CarPerf.BASE).apply {
            s = startS; v = startV; primeForFlyingStart()
        }
        val pinned = CarSim(barca, CarPerf.BASE).apply {
            s = startS; v = startV; primeForFlyingStart()
        }
        var maxModLat = 0.0
        var maxPinnedLat = 0.0
        var pinnedLostControl = false
        repeat(220) {
            modulated.step(ReferenceDriver.control(barca, prof, modulated.s, modulated.v), 0.01)
            maxModLat = maxOf(maxModLat, abs(modulated.lat))
            if (!pinned.pendingCrash) {
                pinned.step(1.0, 0.01)
                maxPinnedLat = maxOf(maxPinnedLat, abs(pinned.lat))
                if (pinned.offTrack || pinned.spinning || pinned.pendingCrash) pinnedLostControl = true
            }
        }
        assertTrue(
            "modulated throttle holds the racing line cleanly (maxModLat=${"%.2f".format(maxModLat)})",
            maxModLat < 1.25
        )
        assertTrue(
            "pinning 100% throttle into a corner washes wide or loses grip (pinnedLat=${"%.2f".format(maxPinnedLat)} vs modLat=${"%.2f".format(maxModLat)})",
            pinnedLostControl || maxPinnedLat > maxModLat + 1.2
        )

        // 3. Running 3.0 m wide on-track merges back smoothly within ~95-130 m on a straight (~3.4-4.0 deg)
        val monza = TrackCache.get(GameData.circuitById["italy"]!!)
        val s0 = straightStart(monza, need = 160)
        val rejoin = CarSim(monza, CarPerf.BASE).apply {
            s = s0
            v = 50.0 // 180 kph corner-exit speed
            lat = 3.0
            gamma = 0.0
        }
        var distTravelled = 0.0
        var latAt35m = Double.NaN
        var maxMergeAngle = 0.0
        var minLat = 3.0
        while (distTravelled < 130.0 && !rejoin.pendingCrash) {
            val prevS = rejoin.s
            rejoin.step(0.60, 0.01)
            var ds = rejoin.s - prevS
            if (ds < 0) ds += monza.geom.totalLen
            distTravelled += ds
            maxMergeAngle = maxOf(maxMergeAngle, abs(rejoin.gamma))
            minLat = minOf(minLat, rejoin.lat)
            if (latAt35m.isNaN() && distTravelled >= 35.0) latAt35m = rejoin.lat
        }
        println("line guide rejoin: lat@35m=${"%.2f".format(latAt35m)}m finalLat@130m=${"%.2f".format(rejoin.lat)}m maxMergeDeg=${"%.2f".format(Math.toDegrees(maxMergeAngle))}")
        assertTrue("does not snap back magnetically at 35 m (lat@35m=${"%.2f".format(latAt35m)})", latAt35m > 1.20)
        assertTrue("rejoin merge angle stays smooth (<4.8 deg, got ${"%.2f".format(Math.toDegrees(maxMergeAngle))})", maxMergeAngle in 0.035..0.085)
        assertTrue("makes it cleanly back onto the racing line within 130 m on a straight (finalLat=${"%.2f".format(rejoin.lat)})", abs(rejoin.lat) < 0.38)
        assertTrue("critically damped rejoin does not overshoot past the line (minLat=${"%.2f".format(minLat)})", minLat > -0.15)
    }

    @Test
    fun racingLineActsAsAGuideSoAnyOverspeedRunsProgressivelyWide() {
        val spain = TrackCache.get(GameData.circuitById["spain"]!!)
        val prof = ReferenceDriver.speedProfile(spain, CarPerf.BASE)
        val g = spain.geom
        val corner = g.corners.first { c ->
            val vApex = g.interp(prof, c.apexS)
            vApex in 26.0..58.0 && (c.exitS - c.entryS) >= 45.0
        }
        val entryS = corner.entryS
        val idealEntryV = g.interp(prof, entryS)

        // 1. Slow speed (85% of ideal) and Perfect speed (100% of ideal) stay right on the cyan racing line
        val slow = CarSim(spain, CarPerf.BASE).apply { s = entryS; v = idealEntryV * 0.85; primeForFlyingStart() }
        val ideal = CarSim(spain, CarPerf.BASE).apply { s = entryS; v = idealEntryV; primeForFlyingStart() }
        // 2. Mildly too fast (+11% speed, coasting — no spin/lockup!) must deviate noticeably wide of the cyan line
        val mildFast = CarSim(spain, CarPerf.BASE).apply { s = entryS; v = idealEntryV * 1.11; primeForFlyingStart() }
        // 3. Much too fast (+24% speed, coasting) must open onto an even wider arc!
        val veryFast = CarSim(spain, CarPerf.BASE).apply { s = entryS; v = idealEntryV * 1.24; primeForFlyingStart() }

        var maxSlowOut = 0.0
        var maxIdealOut = 0.0
        var maxMildOut = 0.0
        var maxVeryOut = 0.0

        repeat(150) {
            slow.step(ReferenceDriver.controlTarget(spain, g.interp(prof, slow.s) * 0.85, slow.s, slow.v), 0.01)
            ideal.step(ReferenceDriver.control(spain, prof, ideal.s, ideal.v), 0.01)
            if (!mildFast.pendingCrash) mildFast.step(0.0, 0.01)
            if (!veryFast.pendingCrash) veryFast.step(0.0, 0.01)

            maxSlowOut = maxOf(maxSlowOut, -slow.lat * corner.dir)
            maxIdealOut = maxOf(maxIdealOut, -ideal.lat * corner.dir)
            maxMildOut = maxOf(maxMildOut, -mildFast.lat * corner.dir)
            maxVeryOut = maxOf(maxVeryOut, -veryFast.lat * corner.dir)
        }
        println("guide vs speed (Madrid T${corner.num}): slowOut=${"%.2f".format(maxSlowOut)}m idealOut=${"%.2f".format(maxIdealOut)}m +11%Out=${"%.2f".format(maxMildOut)}m +24%Out=${"%.2f".format(maxVeryOut)}m")
        assertTrue("going slower than ideal stays on the racing line (slowOut=${"%.2f".format(maxSlowOut)})", maxSlowOut < 0.85)
        assertTrue("going the ideal speed stays on the racing line (idealOut=${"%.2f".format(maxIdealOut)})", maxIdealOut < 1.05)
        assertTrue(
            "going mildly faster (+11%) than ideal deviates wide off the racing line (+11%Out=${"%.2f".format(maxMildOut)} vs ideal=${"%.2f".format(maxIdealOut)})",
            maxMildOut > maxIdealOut + 0.95
        )
        assertTrue(
            "going much faster (+24%) opens the arc even wider (+24%Out=${"%.2f".format(maxVeryOut)} vs +11%Out=${"%.2f".format(maxMildOut)})",
            veryFast.pendingCrash || maxVeryOut > maxMildOut + 1.0
        )
    }

    @Test
    fun overspeedingSlowHairpinScrubsFrontTyresAndPlowsWide() {
        val monaco = TrackCache.get(GameData.circuitById["monaco"]!!)
        val prof = ReferenceDriver.speedProfile(monaco, CarPerf.BASE)
        val g = monaco.geom
        val slowCorner = g.corners.minByOrNull { g.interp(prof, it.apexS) }!!
        val apexKmh = g.interp(prof, slowCorner.apexS) * 3.6
        println("monaco slowest corner T${slowCorner.num}: apexTarget=${"%.1f".format(apexKmh)} kph")
        assertTrue("slow hairpin apex speed is realistic (<95 kph, got ${"%.1f".format(apexKmh)})", apexKmh < 95.0)

        val entryS = ((slowCorner.apexS - 18.0) % g.totalLen + g.totalLen) % g.totalLen
        val optV = g.interp(prof, entryS)

        val clean = CarSim(monaco, CarPerf.BASE).apply {
            s = entryS; v = optV; primeForFlyingStart()
        }
        // Enter the slow hairpin +28 kph (+7.8 m/s) too fast while coasting (0% brake, 0% throttle):
        // front wheels steer hard toward the apex, saturate past peak slip, and plow wide to the outside!
        val tooFast = CarSim(monaco, CarPerf.BASE).apply {
            s = entryS; v = optV + 7.8; primeForFlyingStart()
        }

        var maxCleanOutside = 0.0
        var maxFastOutside = 0.0
        var maxFrontSlip = 0.0
        var maxFrontChip = 0f
        var maxFrontSkid = 0f
        var fastOffOrCrashed = false

        repeat(150) {
            clean.step(ReferenceDriver.control(monaco, prof, clean.s, clean.v), 0.01)
            // +dir is turning right (+lat = inside, -lat = outside); -dir is turning left (+lat = outside)
            val cleanOutside = -clean.lat * slowCorner.dir
            maxCleanOutside = maxOf(maxCleanOutside, cleanOutside)

            if (!tooFast.pendingCrash) {
                tooFast.step(0.0, 0.01)
                val fastOutside = -tooFast.lat * slowCorner.dir
                maxFastOutside = maxOf(maxFastOutside, fastOutside)
                maxFrontSlip = maxOf(maxFrontSlip, tooFast.frontSlipRatio)
                maxFrontChip = maxOf(maxFrontChip, tooFast.tyreGrip[0], tooFast.tyreGrip[1])
                maxFrontSkid = maxOf(maxFrontSkid, tooFast.tyreSkid[0], tooFast.tyreSkid[1])
                if (tooFast.offTrack || tooFast.pendingCrash) fastOffOrCrashed = true
            }
        }
        println("slow hairpin overspeed: cleanOutside=${"%.2f".format(maxCleanOutside)}m fastOutside=${"%.2f".format(maxFastOutside)}m frontSlip=${"%.2f".format(maxFrontSlip)} chip=${"%.2f".format(maxFrontChip)} skid=${"%.2f".format(maxFrontSkid)}")
        assertTrue("front tyres push well past peak slip into understeer scrub (slipRatio=${"%.2f".format(maxFrontSlip)})", maxFrontSlip > 1.15)
        assertTrue("outside front tyre chip lights up red under slow-corner overspeed (chip=$maxFrontChip)", maxFrontChip >= 0.98f)
        assertTrue("scrubbing front tyre lays understeer rubber on asphalt (skid=$maxFrontSkid)", maxFrontSkid > 0.20f)
        assertTrue(
            "taking a slow corner too fast plows wide to the outside instead of staying pinned to the line (fastOutside=${"%.2f".format(maxFastOutside)} vs clean=${"%.2f".format(maxCleanOutside)})",
            fastOffOrCrashed || (maxFastOutside > 1.8 && maxFastOutside > maxCleanOutside + 1.4)
        )
    }

    @Test
    fun trailBrakingIntoCornerTriggersFrontAndRearAxleLockupSlip() {
        val barca = TrackCache.get(GameData.circuitById["barcelona"]!!)
        val prof = ReferenceDriver.speedProfile(barca, CarPerf.BASE)
        val g = barca.geom
        val corner = g.corners.first { c ->
            val vApex = g.interp(prof, c.apexS)
            vApex in 26.0..48.0
        }

        // 1. Moderate trail-braking (48% brake entering slightly above apex speed) does NOT lock up and turns cleanly!
        val modTrail = CarSim(barca, CarPerf.BASE).apply {
            s = corner.apexS
            v = g.interp(prof, corner.apexS) * 1.05
            primeForFlyingStart()
        }
        repeat(30) { modTrail.step(-0.48, 0.01) }
        assertFalse("moderate 48% trail-braking does not lock front wheels", modTrail.locked)
        assertTrue("moderate 48% trail-braking makes the turn cleanly (lat=${"%.2f".format(modTrail.lat)})", abs(modTrail.lat) < 1.2)

        // 2. Heavy 72% straight-line brake stays unlocked (below ~80% threshold)
        val sStraight = straightStart(barca, need = 100)
        val straightBrk = CarSim(barca, CarPerf.BASE).apply { s = sStraight; v = 52.0 }
        repeat(35) { straightBrk.step(-0.72, 0.01) }
        assertFalse("72% straight-line brake does not lock fronts", straightBrk.locked)
        assertFalse("72% straight-line brake does not lock rears", straightBrk.rearLocked)

        // 3. Overspeeding (+18%) into the apex while slamming 72% brake saturates BOTH front and rear
        //    combined friction circles without locking on a flat straight!
        val trailBrk = CarSim(barca, CarPerf.BASE).apply {
            s = corner.apexS
            v = g.interp(prof, corner.apexS) * 1.18
            primeForFlyingStart()
        }
        var maxFrontLock = 0.0
        var maxRearLock = 0.0
        var sawRearLocked = false
        var maxFrontChip = 0f
        var maxRearChip = 0f
        var maxFrontSkid = 0f
        var maxRearSkid = 0f

        repeat(45) {
            trailBrk.step(-0.72, 0.01)
            maxFrontLock = maxOf(maxFrontLock, trailBrk.frontLockFrac)
            maxRearLock = maxOf(maxRearLock, trailBrk.rearLockFrac)
            if (trailBrk.rearLocked) sawRearLocked = true
            maxFrontChip = maxOf(maxFrontChip, trailBrk.tyreGrip[0], trailBrk.tyreGrip[1])
            maxRearChip = maxOf(maxRearChip, trailBrk.tyreGrip[2], trailBrk.tyreGrip[3])
            maxFrontSkid = maxOf(maxFrontSkid, trailBrk.tyreSkid[0], trailBrk.tyreSkid[1])
            maxRearSkid = maxOf(maxRearSkid, trailBrk.tyreSkid[2], trailBrk.tyreSkid[3])
        }
        println("trail-brake 2-axle lock: frontLock=${"%.2f".format(maxFrontLock)} rearLock=${"%.2f".format(maxRearLock)} frontChip=${"%.2f".format(maxFrontChip)} rearChip=${"%.2f".format(maxRearChip)} frontSkid=${"%.2f".format(maxFrontSkid)} rearSkid=${"%.2f".format(maxRearSkid)}")
        assertTrue("overspeed + 72% trail-brake saturates front trail-brake lock (got $maxFrontLock)", maxFrontLock > 0.15)
        assertTrue("forward weight transfer + 72% trail-brake saturates unloaded rear lock (got $maxRearLock)", sawRearLocked && maxRearLock > 0.15)
        assertTrue("front tyre chips turn crimson red and lay front rubber tracks", maxFrontChip >= 0.96f && maxFrontSkid > 0.30f)
        assertTrue("rear tyre chips turn crimson red and lay rear rubber tracks", maxRearChip >= 0.96f && maxRearSkid > 0.30f)
    }

    @Test
    fun offTrackRejoinsDirectlyPaceCarAcceleratesRealisticallyAndSlidesSnapBack() {
        // 1. Off-track car steers directly back onto the asphalt (does not keep driving parallel in runoff!)
        val monza = TrackCache.get(GameData.circuitById["italy"]!!)
        val s0 = straightStart(monza, need = 120)
        val offCar = CarSim(monza, CarPerf.BASE).apply {
            s = s0
            v = 40.0 // 144 kph in runoff
            lat = (monza.geom.halfWidth + 2.6) - monza.geom.lineOffAt(s0)
            gamma = 0.0
        }
        assertTrue("starts 2.6 m off-track", offCar.isOffTrack())
        var distOff = 0.0
        var maxReturnDeg = 0.0
        while (offCar.isOffTrack() && distOff < 80.0 && !offCar.pendingCrash) {
            val prevS = offCar.s
            offCar.step(0.65, 0.01) // even while on throttle!
            var ds = offCar.s - prevS
            if (ds < 0) ds += monza.geom.totalLen
            distOff += ds
            maxReturnDeg = maxOf(maxReturnDeg, Math.toDegrees(abs(offCar.gamma)))
        }
        println("off-track recovery: backOnTrack=${!offCar.isOffTrack()} dist=${"%.1f".format(distOff)}m peakAngle=${"%.1f".format(maxReturnDeg)}deg")
        assertFalse("car steers directly back onto the track instead of staying off-track", offCar.isOffTrack())
        assertTrue("rejoins the asphalt directly within 48 m (took ${"%.1f".format(distOff)}m)", distOff < 48.0)
        assertTrue("steers back at a direct >8 deg angle (got ${"%.1f".format(maxReturnDeg)}deg)", maxReturnDeg > 8.0)

        // 2. Pace Car flyingCumTimes obeys real F1 corner-exit acceleration (never teleports 75 -> 345 kph in 5 m!)
        val monaco = TrackCache.get(GameData.circuitById["monaco"]!!)
        val prof = ReferenceDriver.speedProfile(monaco, CarPerf.BASE)
        val flyCum = ReferenceDriver.flyingCumTimes(monaco, CarPerf.BASE)
        val slowHairpin = monaco.geom.corners.minByOrNull { monaco.geom.interp(prof, it.apexS) }!!
        val apexIdx = monaco.geom.idxAt(slowHairpin.apexS)
        val exitIdx = (apexIdx + 4) // ~20 m past apex
        if (exitIdx < monaco.geom.n) {
            val dtExit = (flyCum[exitIdx] - flyCum[apexIdx]).coerceAtLeast(1e-4)
            val avgExitKmh = (4 * monaco.geom.ds / dtExit) * 3.6
            println("Pace Car exit 20m past Monaco hairpin: avgSpeed=${"%.1f".format(avgExitKmh)} kph")
            assertTrue("Pace Car accelerates realistically out of hairpin (<145 kph avg over first 20 m, got ${"%.1f".format(avgExitKmh)})", avgExitKmh < 145.0)
        }

        // 3. Rear slide straightens smoothly (~0.18-0.55 s) without violent opposite-side snap-back whiplash!
        val barca = TrackCache.get(GameData.circuitById["barcelona"]!!)
        val slideSim = CarSim(barca, CarPerf.BASE).apply {
            v = ReferenceDriver.speedProfile(barca, CarPerf.BASE)[0]
        }
        assertTrue("reached corner exit", driveToCornerExit(slideSim, barca))
        repeat(32) { slideSim.step(1.0, 0.01) } // 0.32 s full-throttle stab builds rear slide
        val yaw0 = slideSim.yaw
        val sign0 = kotlin.math.sign(yaw0)
        assertTrue("built meaningful slide (yaw0=${"%.2f".format(yaw0)})", abs(yaw0) > 0.12)

        var recoveryTime = -1.0
        var minSameSign = Double.MAX_VALUE
        var maxYawRateDeg = 0.0
        var prevYaw = yaw0
        for (step in 1..65) {
            slideSim.step(0.0, 0.01) // lift off throttle: slicks regrip smoothly without tank-slapper whiplash
            if (recoveryTime < 0.0 && abs(slideSim.yaw) < abs(yaw0) * 0.35) {
                recoveryTime = step * 0.01
            }
            minSameSign = minOf(minSameSign, slideSim.yaw * sign0)
            maxYawRateDeg = maxOf(maxYawRateDeg, Math.toDegrees(abs(slideSim.yaw - prevYaw) / 0.01))
            prevYaw = slideSim.yaw
        }
        println("slide smooth recovery: yaw0=${"%.3f".format(yaw0)} recoveryTime=${"%.2f".format(recoveryTime)}s minSameSign=${"%.3f".format(minSameSign)} maxRate=${"%.1f".format(maxYawRateDeg)}deg/s finalYaw=${"%.3f".format(slideSim.yaw)}")
        assertTrue("slide straightens promptly within 0.58 s (got ${recoveryTime}s)", recoveryTime in 0.10..0.58)
        assertTrue("no violent opposite-side snap-back overshoot (minSameSign=${"%.3f".format(minSameSign)})", minSameSign > -abs(yaw0) * 0.16)
        assertTrue("yaw recovery rate is smooth without violent screen whip (<165 deg/s, got ${"%.1f".format(maxYawRateDeg)})", maxYawRateDeg < 165.0)
    }

    @Test
    fun singaporeQualifyingChicaneTurnsCleanlyWithoutTrackLimits() {
        val singapore = TrackCache.get(GameData.circuitById["singapore"]!!)
        val prof = ReferenceDriver.speedProfile(singapore, CarPerf.BASE)
        val g = singapore.geom

        val session = HotLapSession(SessionMode.QUALIFYING, singapore, CarPerf.BASE)
        session.begin()
        var maxCenterLat = 0.0
        // Drive the flying run-up + first 650 m (through T1 -> T2 -> T3 chicane complex) using a
        // slightly conservative human-style moderate brake (~48-62%) rather than machine-perfect inputs
        var steps = 0
        var smoothHumanInput = 0.25
        while (steps < 2200 && session.phase == HotLapSession.Phase.RUNNING &&
            (session.approaching || session.sim.s < 650.0 || session.sim.s > g.totalLen - 300.0)
        ) {
            val targetV = g.interp(prof, session.sim.s)
            val desiredInput = when {
                session.sim.v > targetV + 3.5 -> -0.60
                session.sim.v > targetV + 0.8 -> -0.46
                session.sim.v < targetV - 2.0 -> 0.85
                else -> 0.25
            }
            // Smooth finger slider transition (brakes promptly, eases onto throttle progressively out of T2/T3)
            val maxStep = if (desiredInput < smoothHumanInput) 0.12 else 0.022
            smoothHumanInput += (desiredInput - smoothHumanInput).coerceIn(-maxStep, maxStep)
            session.step(smoothHumanInput, 0.01)
            if (!session.approaching) {
                maxCenterLat = maxOf(maxCenterLat, abs(session.sim.centerLateral()))
            }
            steps++
        }
        println("Singapore Q T1-T3 chicane: steps=$steps s=${"%.1f".format(session.sim.s)}m maxCenterLat=${"%.2f".format(maxCenterLat)}m/${g.halfWidth}m phase=${session.phase}")
        assertEquals("Singapore Qualifying T1-T3 chicane stays valid without Track Limits", HotLapSession.Phase.RUNNING, session.phase)
        assertEquals("zero off-track violations", 0, session.totalOffTracks)
        assertTrue("car turns cleanly with comfortable margin inside 7.4m white lines (got ${"%.2f".format(maxCenterLat)}m)", maxCenterLat < g.halfWidth - 0.35)
    }

    @Test
    fun ghostCarSwitchesFromPaceCarToPreviousCompletedLapAttempt() {
        val austria = TrackCache.get(GameData.circuitById["austria"]!!)
        val prof = ReferenceDriver.speedProfile(austria, CarPerf.BASE)
        val g = austria.geom

        // 1. Practice (3 laps): Lap 1 uses Pace Car (previousLapGhost == null), Lap 2 uses Lap 1's
        //    recorded attempt, Lap 3 switches to Lap 2's recorded attempt, then session finishes at 3 laps.
        val prac = HotLapSession(SessionMode.PRACTICE, austria, CarPerf.BASE)
        prac.begin()
        assertEquals("practice defaults to 3 laps", 3, prac.totalLaps)
        assertNull("before completing a lap, ghost defaults to Pace Car", prac.previousLapGhost)

        // Drive Lap 1 at full reference pace
        while (prac.laps.size < 1 && prac.phase == HotLapSession.Phase.RUNNING) {
            prac.step(ReferenceDriver.control(austria, prof, prac.sim.s, prac.sim.v), 0.02)
        }
        assertEquals(1, prac.laps.size)
        val ghostAfterLap1 = prac.previousLapGhost
        assertNotNull("after Lap 1 completes, ghost switches to Lap 1 attempt", ghostAfterLap1)
        assertEquals(prac.laps[0].time, ghostAfterLap1!!.lapTime, 1e-6)
        val midPose1 = ghostAfterLap1.poseAt(ghostAfterLap1.lapTime * 0.5)
        assertTrue("mid-lap ghost s is halfway around circuit (s=${"%.1f".format(midPose1.s)})", midPose1.s in (g.totalLen * 0.25)..(g.totalLen * 0.78))
        assertEquals("timeAtS round-trips mid-lap s", ghostAfterLap1.lapTime * 0.5, ghostAfterLap1.timeAtS(midPose1.s), 0.15)

        // Drive Lap 2 slightly slower (92% target speed) -> Lap 3 ghost must switch to Lap 2's slower attempt!
        while (prac.laps.size < 2 && prac.phase == HotLapSession.Phase.RUNNING) {
            val target = g.interp(prof, prac.sim.s) * 0.92
            prac.step(ReferenceDriver.controlTarget(austria, target, prac.sim.s, prac.sim.v), 0.02)
        }
        assertEquals(2, prac.laps.size)
        val ghostAfterLap2 = prac.previousLapGhost
        assertNotNull(ghostAfterLap2)
        assertTrue("Lap 2 was slower than Lap 1", prac.laps[1].time > prac.laps[0].time + 1.5)
        assertEquals("ghost updates to most recent completed lap attempt (Lap 2)", prac.laps[1].time, ghostAfterLap2!!.lapTime, 1e-6)

        // Complete Lap 3 -> Practice finishes cleanly at 3 laps
        while (prac.phase == HotLapSession.Phase.RUNNING) {
            prac.step(ReferenceDriver.control(austria, prof, prac.sim.s, prac.sim.v), 0.02)
        }
        assertEquals("Practice finishes after 3 completed laps", HotLapSession.Phase.FINISHED, prac.phase)
        assertEquals(3, prac.laps.size)

        // 2. Qualifying (3 attempts): Attempt 1 = Pace Car; completing Attempt 1 switches Attempt 2
        //    to Attempt 1's ghost; voiding Attempt 2 mid-lap preserves Attempt 1's completed ghost for Attempt 3!
        val quali = HotLapSession(SessionMode.QUALIFYING, austria, CarPerf.BASE)
        quali.begin()
        assertNull("Qualifying Attempt 1 uses Pace Car", quali.previousLapGhost)
        while (quali.phase == HotLapSession.Phase.RUNNING) {
            quali.step(ReferenceDriver.control(austria, prof, quali.sim.s, quali.sim.v), 0.02)
        }
        assertEquals(HotLapSession.Phase.BETWEEN_ATTEMPTS, quali.phase)
        val qualiLap1Ghost = quali.previousLapGhost
        assertNotNull("Qualifying Attempt 1 recorded as ghost", qualiLap1Ghost)
        assertEquals(quali.laps[0].time, qualiLap1Ghost!!.lapTime, 1e-6)

        quali.startNextAttempt() // Attempt 2
        assertEquals("Attempt 2 retains Attempt 1 ghost", qualiLap1Ghost.lapTime, quali.previousLapGhost!!.lapTime, 1e-9)
        while (quali.approaching) quali.step(0.0, 0.02)
        // Force an off-track void on Attempt 2
        quali.sim.lat = g.halfWidth + 2.5
        quali.step(0.0, 0.02)
        assertEquals(HotLapSession.Phase.BETWEEN_ATTEMPTS, quali.phase)
        quali.startNextAttempt() // Attempt 3
        assertEquals("Voided Attempt 2 keeps Attempt 1's completed lap ghost for Attempt 3", qualiLap1Ghost.lapTime, quali.previousLapGhost!!.lapTime, 1e-9)
    }

    @Test
    fun rivalsFollowSingleFileOrMaxTwoWideWithoutOverlappingAndCarsCanCollide() {
        val lusail = TrackCache.get(GameData.circuitById["qatar"]!!)
        val basePole = lusail.def.targetPoleSec

        // 1. Tight 5-car front-pack battle at Lusail (ANT, RUS, PIA, LEC, HAM within 0.12 s/lap pace):
        //    cars must queue in slipstream trains & battle max 2-wide — NEVER overlapping or going 3/4-wide!
        val packDrivers = listOf("antonelli", "piastri", "leclerc", "hamilton", "russell")
        val packAi = packDrivers.mapIndexed { idx, id ->
            // Slightly faster trailing cars so they actively close in the slipstream and attempt passes!
            val pace = basePole + 0.35 - idx * 0.06
            RaceAi(id, List(5) { if (it == 0) pace + 2.8 else pace }, dnf = false)
        }
        val grid = packDrivers + listOf(GameData.PLAYER_ID)
        val packRace = HotLapSession(
            mode = SessionMode.RACE,
            track = lusail,
            perf = CarPerf.BASE,
            raceOpponents = packAi,
            gridOrder = grid,
            playerGridPos = 6,
            playerTeamId = "williams"
        )
        packRace.begin()
        packRace.forceStart()
        // Keep player cruising safely 180 m behind so the 5 AI cars battle uninterrupted for 55 seconds (through Lusail T1..T10)
        packRace.sim.s = lusail.geom.totalLen - 180.0
        packRace.sim.v = 20.0

        var overlapViolations = 0
        var maxSimultaneousWide = 1
        repeat(5500) { step ->
            // Keep player well clear behind the 5-car AI pack
            packRace.step(0.15, 0.01)
            if (step > 250) { // after standing-start rollout
                val active = packRace.liveRivals.filter { !it.retired }
                for (a in active.indices) {
                    var abreastCount = 1
                    for (b in active.indices) {
                        if (a == b) continue
                        val dLong = abs(active[a].totalDist - active[b].totalDist)
                        val dLat = abs(active[a].centerLat - active[b].centerLat)
                        if (dLong < 4.30 && dLat < 1.72) {
                            overlapViolations++
                        }
                        if (dLong < 4.20) {
                            abreastCount++
                        }
                    }
                    if (abreastCount > maxSimultaneousWide) maxSimultaneousWide = abreastCount
                }
            }
        }
        println("Lusail 5-car pack battle: overlapViolations=$overlapViolations maxWide=$maxSimultaneousWide")
        assertEquals("cars never sit on top of each other (0 physical overlaps)", 0, overlapViolations)
        assertTrue("cars never go 3-wide or 4-wide (maxWide=$maxSimultaneousWide)", maxSimultaneousWide <= 2)

        // 2. Car-to-car crash: slamming into a braking rival at high closing speed triggers a real DNF crash & repair bill!
        val crashSession = HotLapSession(
            mode = SessionMode.RACE,
            track = lusail,
            perf = CarPerf.BASE,
            raceOpponents = listOf(RaceAi("verstappen", List(5) { basePole + 0.5 }, dnf = false)),
            gridOrder = listOf("verstappen", GameData.PLAYER_ID),
            playerGridPos = 2,
            playerTeamId = "mercedes"
        )
        crashSession.begin()
        crashSession.forceStart()
        crashSession.elapsed = 12.0
        val targetRival = crashSession.liveRivals.first()
        val sImpact = 220.0
        val lineAtImpact = lusail.geom.lineOffAt(sImpact)
        targetRival.totalDist = sImpact + 7.0
        targetRival.s = sImpact + 7.0
        targetRival.centerLat = lineAtImpact
        targetRival.v = 34.0 // rival slowed to ~122 kph for corner
        crashSession.sim.s = sImpact
        crashSession.sim.lat = 0.0
        crashSession.sim.v = 68.0 // player torpedoing at ~245 kph without braking!

        repeat(40) {
            if (crashSession.phase == HotLapSession.Phase.RUNNING) {
                crashSession.step(1.0, 0.01)
            }
        }
        println("Car-to-car crash: crashed=${crashSession.crashed} phase=${crashSession.phase} headline=${crashSession.voidHeadline} repairM=${"%.2f".format(crashSession.crashDamageCostM)} rivalRetired=${targetRival.retired}")
        assertTrue("high-speed car-to-car impact crashes the player out", crashSession.crashed)
        assertEquals(HotLapSession.Phase.FINISHED, crashSession.phase)
        assertTrue("headline names collided driver (got ${crashSession.voidHeadline})", crashSession.voidHeadline?.startsWith("Collided with VER") == true)
        assertTrue("charges FIA cost-cap crash repair bill", crashSession.crashDamageCostM > 0.25)
    }

    @Test
    fun slidingOrDriftingThroughCornerScrubsSpeedAndIsSlowerThanCleanGrip() {
        val barca = TrackCache.get(GameData.circuitById["barcelona"]!!)
        val prof = ReferenceDriver.speedProfile(barca, CarPerf.BASE)
        val g = barca.geom
        val corner = g.corners.first { c ->
            val vApex = g.interp(prof, c.apexS)
            vApex in 30.0..52.0 && (c.exitS - c.entryS) >= 40.0
        }

        // 1. Sideways oversteer drift on corner exit loses speed & forward drive compared to clean grip!
        val cleanExit = CarSim(barca, CarPerf.BASE).apply {
            s = corner.apexS; v = g.interp(prof, corner.apexS); primeForFlyingStart()
        }
        val driftExit = CarSim(barca, CarPerf.BASE).apply {
            s = corner.apexS; v = g.interp(prof, corner.apexS); primeForFlyingStart()
            yaw = 0.28 * corner.dir // ~16 deg sideways drift into the corner
        }
        repeat(45) {
            cleanExit.step(0.76, 0.01) // clean modulated corner-exit drive
            driftExit.step(1.00, 0.01) // pinning 100% throttle while drifting sideways!
        }
        println("corner exit clean vs drift: cleanV=${"%.1f".format(cleanExit.v * 3.6)}kph driftV=${"%.1f".format(driftExit.v * 3.6)}kph")
        assertTrue(
            "drifting through a corner loses speed instead of ending up faster than clean grip (clean=${"%.1f".format(cleanExit.v * 3.6)} vs drift=${"%.1f".format(driftExit.v * 3.6)} kph)",
            cleanExit.v > driftExit.v + 2.2
        )

        // 2. Entering a corner +18% too hot and trying to drift/power wide through it bleeds speed
        //    AND takes strictly longer to reach 90 m past corner exit than braking cleanly!
        val approachS = ((corner.entryS - 65.0) % g.totalLen + g.totalLen) % g.totalLen
        val finishTargetDist = ((corner.exitS - approachS + g.totalLen) % g.totalLen) + 90.0

        fun timeThroughCorner(overdriveDrift: Boolean): Pair<Double, Double> {
            val car = CarSim(barca, CarPerf.BASE).apply {
                s = approachS; v = g.interp(prof, approachS); primeForFlyingStart()
            }
            var dist = 0.0
            var elapsed = 0.0
            while (dist < finishTargetDist && elapsed < 12.0 && !car.pendingCrash) {
                val prevS = car.s
                val inp = if (!overdriveDrift) {
                    ReferenceDriver.control(barca, prof, car.s, car.v)
                } else {
                    // Brake too little (+16% overspeed) and mash full throttle early to drift wide
                    val target = g.interp(prof, car.s) * 1.16
                    if (car.v > target + 1.5) -0.45 else 1.0
                }
                car.step(inp, 0.01)
                var ds = car.s - prevS
                if (ds < 0) ds += g.totalLen
                dist += ds
                elapsed += 0.01
            }
            val effectiveTime = if (car.pendingCrash || dist < finishTargetDist) 99.0 else elapsed
            return effectiveTime to car.v
        }

        val (cleanTime, cleanEndV) = timeThroughCorner(overdriveDrift = false)
        val (driftTime, driftEndV) = timeThroughCorner(overdriveDrift = true)
        println("sector time clean vs drift: clean=${"%.3f".format(cleanTime)}s (${"%.1f".format(cleanEndV * 3.6)}kph) drift=${"%.3f".format(driftTime)}s (${"%.1f".format(driftEndV * 3.6)}kph)")
        assertTrue(
            "clean cornering is strictly faster through the corner + exit straight than drifting/overdriving (clean=${"%.3f".format(cleanTime)}s vs drift=${"%.3f".format(driftTime)}s)",
            cleanTime < driftTime - 0.08
        )
    }

    @Test
    fun cornerExitRequiresProgressiveThrottleEasingRatherThanImmediateFullThrottle() {
        val barca = TrackCache.get(GameData.circuitById["barcelona"]!!)
        val prof = ReferenceDriver.speedProfile(barca, CarPerf.BASE)
        val g = barca.geom

        // Drive cleanly to a loaded corner exit (identical starting state for both drivers!)
        val probe = CarSim(barca, CarPerf.BASE).apply { v = prof[0] }
        assertTrue("reached loaded corner exit", driveToCornerExit(probe, barca))
        val exitStartS = probe.s
        val exitStartV = probe.v

        val slammed = CarSim(barca, CarPerf.BASE).apply {
            s = exitStartS; v = exitStartV; primeForFlyingStart()
        }
        val eased = CarSim(barca, CarPerf.BASE).apply {
            s = exitStartS; v = exitStartV; primeForFlyingStart()
        }

        var slamWheelspinSteps = 0
        var slamMaxRearChip = 0f
        var slamMaxYaw = 0.0
        var slamDist = 0.0
        var easedDist = 0.0

        for (step in 0 until 85) { // 0.85 s corner-exit acceleration phase
            val tSec = step * 0.01
            val prevSlamS = slammed.s
            if (!slammed.pendingCrash) {
                slammed.step(1.0, 0.01) // stabbing straight to 100% throttle out of the corner!
                if (slammed.wheelspin) slamWheelspinSteps++
                slamMaxRearChip = maxOf(slamMaxRearChip, slammed.tyreGrip[2], slammed.tyreGrip[3])
                slamMaxYaw = maxOf(slamMaxYaw, abs(slammed.yaw))
                var ds = slammed.s - prevSlamS
                if (ds < 0) ds += g.totalLen
                slamDist += ds
            }

            // Smoothly ease onto the throttle (52% -> 100% over ~0.75 s as lateral load unwinds)
            val prevEaseS = eased.s
            val progressiveThrottle = (0.52 + 0.48 * (tSec / 0.75)).coerceIn(0.52, 1.0)
            eased.step(progressiveThrottle, 0.01)
            var dsE = eased.s - prevEaseS
            if (dsE < 0) dsE += g.totalLen
            easedDist += dsE
        }

        println(
            "corner-exit throttle slam vs progressive ease (s0=${"%.1f".format(exitStartS)}m, v0=${"%.1f".format(exitStartV * 3.6)}kph): " +
                "slamWsSteps=$slamWheelspinSteps rearChip=${"%.2f".format(slamMaxRearChip)} slamMaxYaw=${"%.2f".format(slamMaxYaw)} " +
                "slamV=${"%.1f".format(slammed.v * 3.6)}kph (${"%.1f".format(slamDist)}m) vs easedV=${"%.1f".format(eased.v * 3.6)}kph (${"%.1f".format(easedDist)}m)"
        )
        assertTrue("slamming 100% throttle right out of a corner triggers sustained rear wheelspin (steps=$slamWheelspinSteps)", slamWheelspinSteps >= 15)
        assertTrue("rear tyre chips light up red under greedy exit wheelspin (chip=$slamMaxRearChip)", slamMaxRearChip >= 0.95f)
        assertTrue("greedy early full throttle steps the rear out (yaw=${"%.2f".format(slamMaxYaw)})", slamMaxYaw > 0.11)
        assertFalse("progressively easing onto the throttle does not spin", eased.spinning)
        assertTrue(
            "easing onto throttle exits faster than mashing 100% throttle into wheelspin (eased=${"%.1f".format(eased.v * 3.6)} vs slam=${"%.1f".format(slammed.v * 3.6)} kph)",
            eased.v > slammed.v + 1.5 && easedDist > slamDist + 0.3
        )
    }

    @Test
    fun raceOvertakingAvoidsFastClosingObstaclesDraftsOnStraightsAndPositionsInsideOrOutsideForTurns() {
        val monza = TrackCache.get(GameData.circuitById["italy"]!!)
        val g = monza.geom
        val basePole = monza.def.targetPoleSec

        // 1. Emergency avoiding action: coming up fast (+115 kph differential, 26 m back -> TTC ~0.70 s)
        //    on a slow car on a straight causes the player car to swerve around it instead of rear-ending it!
        val slowRivalAi = RaceAi("stroll", List(5) { basePole + 1.2 }, dnf = false)
        val avoidRace = HotLapSession(
            mode = SessionMode.RACE,
            track = monza,
            perf = CarPerf.BASE,
            raceOpponents = listOf(slowRivalAi),
            gridOrder = listOf("stroll", GameData.PLAYER_ID),
            playerGridPos = 2,
            playerTeamId = "mercedes"
        )
        avoidRace.begin()
        avoidRace.forceStart()
        avoidRace.elapsed = 15.0
        val sStraight = straightStart(monza, need = 140)
        val slowRival = avoidRace.liveRivals.first()
        slowRival.totalDist = sStraight + 26.0
        slowRival.s = sStraight + 26.0
        slowRival.centerLat = g.lineOffAt(sStraight + 26.0)
        slowRival.v = 38.0 // ~137 kph slow car ahead
        avoidRace.sim.s = sStraight
        avoidRace.sim.lat = 0.0
        avoidRace.sim.v = 72.0 // ~259 kph closing rapidly!

        var maxAvoidSep = 0.0
        repeat(110) {
            // Keep rival cruising slow in the middle lane so the player must evade around it
            slowRival.v = 38.0
            avoidRace.step(0.85, 0.01)
            maxAvoidSep = maxOf(maxAvoidSep, abs(avoidRace.sim.centerLateral() - slowRival.centerLat))
        }
        val passedCleanly = (avoidRace.laps.size * g.totalLen + avoidRace.sim.s) > slowRival.totalDist + 3.0
        println("fast-closing avoidance: crashed=${avoidRace.crashed} passed=$passedCleanly maxLatSep=${"%.2f".format(maxAvoidSep)}m")
        assertFalse("player takes avoiding action instead of crashing when room exists", avoidRace.crashed)
        assertTrue("swerves cleanly >2.0 m laterally around the slow car (sep=${"%.2f".format(maxAvoidSep)}m)", maxAvoidSep > 2.0)
        assertTrue("completes the pass past the slow car", passedCleanly)

        // 2. Approaching a turn within move range (~19 m behind at matching speed): positions on the
        //    INSIDE when the rival sets up wide on entry, or AROUND THE OUTSIDE when the rival defends the inside!
        val corner = g.corners.first { c ->
            val vApex = g.interp(ReferenceDriver.speedProfile(monza, CarPerf.BASE), c.apexS)
            vApex in 24.0..52.0 && c.entryS > 120.0
        }
        val prof = ReferenceDriver.speedProfile(monza, CarPerf.BASE)
        val approachS = (corner.entryS - 45.0).coerceAtLeast(10.0)
        val insideDir = corner.dir // +1 right turn (+lat inside), -1 left turn (-lat inside)

        fun testTurnPositioning(rivalDefendingInside: Boolean): Double {
            val s = HotLapSession(
                mode = SessionMode.RACE,
                track = monza,
                perf = CarPerf.BASE,
                raceOpponents = listOf(RaceAi("norris", List(5) { basePole + 0.3 }, dnf = false)),
                gridOrder = listOf("norris", GameData.PLAYER_ID),
                playerGridPos = 2,
                playerTeamId = "mercedes"
            )
            s.begin()
            s.forceStart()
            s.elapsed = 20.0
            val r = s.liveRivals.first()
            val vApp = g.interp(prof, approachS) * 0.88
            val rivalLat = if (rivalDefendingInside) insideDir * 4.2 else -insideDir * 2.4
            r.totalDist = approachS + 18.0
            r.s = approachS + 18.0
            r.centerLat = rivalLat
            r.v = vApp
            s.sim.s = approachS
            s.sim.v = vApp
            s.sim.lat = rivalLat - g.lineOffAt(approachS) // start directly behind the rival!
            s.sim.primeForFlyingStart()
            repeat(55) {
                r.centerLat = rivalLat
                s.step(0.35, 0.01)
            }
            return s.sim.centerLateral() - r.centerLat
        }

        val relWhenRivalWide = testTurnPositioning(rivalDefendingInside = false)
        val relWhenRivalInside = testTurnPositioning(rivalDefendingInside = true)
        println("turn overtake positioning (dir=$insideDir): vsWideEntry=${"%.2f".format(relWhenRivalWide)}m vsInsideDefense=${"%.2f".format(relWhenRivalInside)}m")
        assertTrue(
            "positions down the INSIDE of the turn when rival is wide on entry (rel=${"%.2f".format(relWhenRivalWide)})",
            relWhenRivalWide * insideDir > 1.05
        )
        assertTrue(
            "positions AROUND THE OUTSIDE of the turn when rival defends the inside (rel=${"%.2f".format(relWhenRivalInside)})",
            relWhenRivalInside * (-insideDir) > 1.05
        )
    }

    @Test
    fun aiLapTimesAndLiveRivalsAreOneSecondSlowerThanIdealReference() {
        val circuit = GameData.circuitById["austria"]!!
        val track = TrackCache.get(circuit)
        val state = com.justan.f1manager.data.CareerState("mercedes", "russell").also { it.initStandings() }

        val playerIdeal = CareerSim.playerTargetLap(circuit, 0, state)
        val npcRussellBase = CareerSim.npcBaseLap(circuit, 0, state, "russell")
        val russellDelta = GameData.driverDelta("russell")
        assertEquals(
            "NPC base lap includes +1.0s AI handicap over player ideal car pace",
            playerIdeal + CareerSim.AI_LAP_HANDICAP_SEC + russellDelta,
            npcRussellBase,
            1e-6
        )

        val qualiPoleAi = CareerSim.buildQualiOpponents(circuit, 0, state).first()
        val pracBestAi = CareerSim.buildPracticeOpponents(circuit, 0, state).first()
        val raceAiList = CareerSim.buildRaceOpponents(circuit, 0, state)
        val russellRaceAi = raceAiList.first { it.driverId == "russell" }
        println("AI pace (+1.0s handicap) at Austria: playerIdeal=${"%.2f".format(playerIdeal)}s qualiLeader=${"%.2f".format(qualiPoleAi.time)}s pracLeader=${"%.2f".format(pracBestAi.time)}s")
        assertTrue("AI qualifying pole sits ~0.7-1.3s slower than player ideal pole", qualiPoleAi.time > playerIdeal + 0.65)
        assertTrue("AI practice leader sits ~0.8-1.6s slower than player ideal pole", pracBestAi.time > playerIdeal + 0.75)

        // Verify on-track LiveRivalCar physics also runs ~1.0s/lap slower on flying laps!
        val raceSession = HotLapSession(
            mode = SessionMode.RACE,
            track = track,
            perf = CarPerf.BASE,
            totalLaps = 2,
            raceOpponents = listOf(russellRaceAi.copy(dnf = false)),
            gridOrder = listOf("russell", GameData.PLAYER_ID),
            playerGridPos = 2,
            playerTeamId = "mercedes"
        )
        raceSession.begin()
        raceSession.forceStart()
        val liveRussell = raceSession.liveRivals.first()
        var steps = 0
        while (liveRussell.lapsCompleted < 2 && steps < 18000) {
            // Keep player parked out of slipstream range so liveRussell runs clean solo race pace
            raceSession.sim.v = 0.0
            raceSession.step(0.0, 0.01)
            steps++
        }
        assertEquals(2, liveRussell.recordedLaps.size)
        val liveFlyingLap = liveRussell.recordedLaps[1]
        println("LiveRivalCar solo flying lap=${"%.2f".format(liveFlyingLap)}s vs playerIdeal=${"%.2f".format(playerIdeal)}s")
        assertTrue(
            "on-track LiveRivalCar flying lap is ~1.0s+ slower than player ideal (${"%.2f".format(liveFlyingLap)} vs ${"%.2f".format(playerIdeal)})",
            liveFlyingLap > playerIdeal + 0.70
        )
    }

    @Test
    fun variableCircuitDownforceBoostsHighDownforceCorneringGripWhileKeepingLowDownforceBaseline() {
        // 1. Real F1 downforce taxonomy across the 23-circuit calendar
        val monzaDef = GameData.circuitById["italy"]!!
        val vegasDef = GameData.circuitById["vegas"]!!
        val bakuDef = GameData.circuitById["azerbaijan"]!!
        val suzukaDef = GameData.circuitById["japan"]!!
        val singaporeDef = GameData.circuitById["singapore"]!!
        val hungaryDef = GameData.circuitById["hungary"]!!
        val monacoDef = GameData.circuitById["monaco"]!!

        assertEquals("Monza uses 0.00 low-downforce baseline", 0.0, monzaDef.downforce, 1e-9)
        assertEquals("LOW DF", monzaDef.downforceLabel)
        assertTrue("Vegas & Baku are low-downforce packages", vegasDef.downforce < 0.20 && bakuDef.downforce < 0.20)
        assertTrue("Suzuka is high downforce", suzukaDef.downforce >= 0.75 && suzukaDef.downforceLabel == "HIGH DF")
        assertTrue("Singapore, Hungary & Monaco are max downforce",
            singaporeDef.downforce >= 0.92 && hungaryDef.downforce >= 0.94 && monacoDef.downforce == 1.0 && monacoDef.downforceLabel == "MAX DF"
        )

        // 2. Low-downforce baseline (0.0) leaves existing low-DF car physics untouched, while High-DF
        //    generates >70% more aero downforce at cornering speeds and trades ~12 kph of straightaway top speed!
        val aeroLow180 = CarPerf.BASE.aeroGripAt(50.0, downforce = 0.0)
        val aeroHigh180 = CarPerf.BASE.aeroGripAt(50.0, downforce = 1.0)
        assertEquals("low-DF top speed stays at 345.6 kph baseline", 96.0, CarPerf.BASE.effectiveTopSpeed(0.0), 1e-9)
        assertTrue("high-DF generates >75% more aero downforce at 180 kph (${"%.2f".format(aeroHigh180)} vs ${"%.2f".format(aeroLow180)} m/s^2)",
            aeroHigh180 > aeroLow180 * 1.75
        )
        assertTrue("low-DF achieves higher straightaway terminal speed than max-DF (${"%.1f".format(CarPerf.BASE.effectiveTopSpeed(0.0) * 3.6)} vs ${"%.1f".format(CarPerf.BASE.effectiveTopSpeed(1.0) * 3.6)} kph)",
            CarPerf.BASE.effectiveTopSpeed(0.0) > CarPerf.BASE.effectiveTopSpeed(1.0) + 3.0
        )

        // 3. Back-to-back cornering comparison on the EXACT same fast corner geometry & tyre gripScale:
        //    High-DF setup allows carrying high cornering speed with much less lateral wash-out and faster cornering!
        val suzuka = TrackCache.get(suzukaDef)
        val lowDfSetup = Track(suzuka.geom, suzuka.gripScale, downforceOverride = 0.0)
        val highDfSetup = Track(suzuka.geom, suzuka.gripScale, downforceOverride = 0.96)
        val lowProf = ReferenceDriver.speedProfile(lowDfSetup, CarPerf.BASE)
        val g = suzuka.geom
        val fastCorner = g.corners.first { c ->
            val vApex = g.interp(lowProf, c.apexS)
            vApex in 36.0..66.0 && (c.exitS - c.entryS) >= 45.0
        }

        // Enter the fast corner +14% above the low-DF ideal speed on BOTH setups!
        val entryS = fastCorner.entryS
        val hotEntryV = g.interp(lowProf, entryS) * 1.14
        val lowCar = CarSim(lowDfSetup, CarPerf.BASE).apply { s = entryS; v = hotEntryV; primeForFlyingStart() }
        val highCar = CarSim(highDfSetup, CarPerf.BASE).apply { s = entryS; v = hotEntryV; primeForFlyingStart() }

        var maxLowWide = 0.0
        var maxHighWide = 0.0
        repeat(120) {
            if (!lowCar.pendingCrash) lowCar.step(0.55, 0.01)
            if (!highCar.pendingCrash) highCar.step(0.55, 0.01)
            maxLowWide = maxOf(maxLowWide, -lowCar.lat * fastCorner.dir)
            maxHighWide = maxOf(maxHighWide, -highCar.lat * fastCorner.dir)
        }
        println(
            "Low-DF vs High-DF cornering (Suzuka T${fastCorner.num} @ ${"%.1f".format(hotEntryV * 3.6)}kph): " +
                "lowWide=${"%.2f".format(maxLowWide)}m (${"%.1f".format(lowCar.v * 3.6)}kph) vs " +
                "highWide=${"%.2f".format(maxHighWide)}m (${"%.1f".format(highCar.v * 3.6)}kph)"
        )
        assertTrue(
            "high-downforce setup holds the corner with much less grip loss / wide drift than low-downforce (highWide=${"%.2f".format(maxHighWide)}m vs lowWide=${"%.2f".format(maxLowWide)}m)",
            lowCar.pendingCrash || maxHighWide < maxLowWide - 1.1
        )
        assertTrue(
            "high-downforce setup carries higher corner-exit speed without scrubbing off grip (highV=${"%.1f".format(highCar.v * 3.6)} vs lowV=${"%.1f".format(lowCar.v * 3.6)} kph)",
            lowCar.pendingCrash || highCar.v > lowCar.v + 0.8
        )
    }

    @Test
    fun practiceSpinAdvancesToNextFreshFlyingLapAndAmgGtPaceCarNeverBeatsF1Cars() {
        assertEquals("Practice format is 3 hot laps", 3, GameData.PRACTICE_LAPS)
        assertEquals("Race distance is 3 laps", 3, GameData.RACE_LAPS)

        // 1. Practice spin continuation: spinning on Lap 1 offers continuation onto fresh flying Lap 2 of 3
        //    (attemptIndex advances 0 -> 1), and spinning on Lap 3 of 3 finishes Practice with no 4th lap!
        val barca = TrackCache.get(GameData.circuitById["barcelona"]!!)
        val p = HotLapSession(SessionMode.PRACTICE, barca, CarPerf.BASE)
        p.begin()
        assertEquals(0, p.attemptIndex)
        while (p.approaching) p.step(0.0, 0.02)
        assertTrue(driveToCornerExit(p.sim, barca))
        var t = 0.0
        while (t < 3.0 && p.phase == HotLapSession.Phase.RUNNING) {
            p.step(1.0, 0.01)
            t += 0.01
        }
        assertEquals("Spinning on Practice Lap 1 pauses with 2 laps left", HotLapSession.Phase.BETWEEN_ATTEMPTS, p.phase)
        assertEquals("Failed lap was Practice Lap 1 (index 0)", 0, p.attemptIndex)

        // Continue practice -> advances to Lap 2 of 3 on a fresh flying run-up!
        p.startNextAttempt()
        assertEquals(HotLapSession.Phase.RUNNING, p.phase)
        assertEquals("Continuing advances to Practice Lap 2 of 3 (index 1)", 1, p.attemptIndex)
        assertTrue("Starts on a fresh flying run-up", p.approaching)

        // Complete Lap 2 cleanly -> seamlessly advances to Lap 3 of 3 (index 2) without stopping
        val prof = ReferenceDriver.speedProfile(barca, CarPerf.BASE)
        while (p.laps.size < 1 && p.phase == HotLapSession.Phase.RUNNING) {
            val inp = if (p.approaching) 0.0 else ReferenceDriver.control(barca, prof, p.sim.s, p.sim.v)
            p.step(inp, 0.02)
        }
        assertEquals("Lap 2 completed cleanly", 1, p.laps.size)
        assertEquals("Now running continuous Lap 3 of 3 (index 2)", 2, p.attemptIndex)
        assertEquals(HotLapSession.Phase.RUNNING, p.phase)

        // Spin on Lap 3 of 3 (no laps remaining!) -> finishes Practice directly instead of offering a 4th lap
        assertTrue(driveToCornerExit(p.sim, barca))
        t = 0.0
        while (t < 3.0 && p.phase == HotLapSession.Phase.RUNNING) {
            p.step(1.0, 0.01)
            t += 0.01
        }
        assertEquals("Spinning on final Practice Lap 3 ends Practice with no laps left", HotLapSession.Phase.FINISHED, p.phase)
        assertEquals(1, p.laps.size)

        // 2. AMG GT Pace Car never sets lap times faster than an F1 car across every circuit!
        val backmarkerState = com.justan.f1manager.data.CareerState("cadillac", "bottas").also { it.initStandings() }
        for ((roundIdx, circuit) in GameData.circuits.withIndex()) {
            val track = TrackCache.get(circuit)
            val playerBackmarkerTarget = CareerSim.playerTargetLap(circuit, roundIdx, backmarkerState)
            val paceLap = CareerSim.paceCarTargetLap(playerBackmarkerTarget)
            val paceCum = ReferenceDriver.paceCarCumTimes(track, CarPerf.BASE, paceLap)
            val slowestAiQuali = CareerSim.buildQualiOpponents(circuit, roundIdx, backmarkerState)
                .filter { it.time < 9000.0 }
                .maxOf { it.time }

            assertEquals("paceCarCumTimes matches target pace lap on ${circuit.id}", paceLap, paceCum[track.geom.n], 1e-3)
            assertTrue(
                "AMG GT Pace Car on ${circuit.id} (${"%.2f".format(paceLap)}s) is 3.3-4.4s slower than player F1 target (${"%.2f".format(playerBackmarkerTarget)}s)",
                paceLap - playerBackmarkerTarget in 3.29..4.41
            )
            assertTrue(
                "AMG GT Pace Car on ${circuit.id} (${"%.2f".format(paceLap)}s) is slower than every F1 car on the grid (slowest AI=${"%.2f".format(slowestAiQuali)}s)",
                paceLap > slowestAiQuali + 0.3
            )
        }
    }
}
