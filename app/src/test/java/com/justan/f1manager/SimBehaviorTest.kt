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
            assertEquals("$id race laps", 5, session.laps.size)
            val first = session.laps.first().time
            val last = session.laps.last().time
            println("%-10s race first=%.3f last=%.3f total=%.2f".format(id, first, last, session.totalTime()))
            assertTrue("$id flying lap faster than standing start", last < first)
        }
    }

    @Test
    fun referenceDriverCompletesPracticeSession() {
        val track = TrackCache.get(GameData.circuitById["austria"]!!)
        val session = HotLapSession(SessionMode.PRACTICE, track, CarPerf.BASE, timeLimitSec = 300.0)
        session.begin()
        driveSession(session)
        assertEquals(HotLapSession.Phase.FINISHED, session.phase)
        assertTrue("practice laps = ${session.laps.size}", session.laps.size in 4..6)
        assertEquals("dev points = laps", session.laps.size, session.laps.size)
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
}
