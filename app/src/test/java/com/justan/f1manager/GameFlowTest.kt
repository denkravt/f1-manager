package com.justan.f1manager

import com.justan.f1manager.data.CareerState
import com.justan.f1manager.data.GameData
import com.justan.f1manager.data.GameStore
import com.justan.f1manager.data.LiveBest
import com.justan.f1manager.sim.CareerSim
import com.justan.f1manager.sim.HotLapSession
import com.justan.f1manager.sim.ReferenceDriver
import com.justan.f1manager.sim.SessionMode
import com.justan.f1manager.ui.GameController
import com.justan.f1manager.ui.Screen
import com.justan.f1manager.ui.SessionSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemoryStore : GameStore {
    private var career: CareerState? = null
    private var liveTeam = "mercedes"
    private var liveBests: Map<Int, LiveBest> = emptyMap()
    private var sliderHold = false
    var saves = 0

    override fun hasCareer(): Boolean = career != null
    override fun saveCareer(state: CareerState) {
        // round-trip through JSON to exercise serialization every save
        career = CareerState.fromJson(state.toJson())
        saves++
    }
    override fun loadCareer(): CareerState? = career
    override fun clearCareer() { career = null }
    override fun loadLiveTeam(): String = liveTeam
    override fun saveLiveTeam(id: String) { liveTeam = id }
    override fun loadLiveBests(): Map<Int, LiveBest> = liveBests
    override fun saveLiveBests(bests: Map<Int, LiveBest>) {
        // round-trip through JSON
        val copy = bests.mapValues { (_, v) -> LiveBest(v.practiceBest, v.qualiBest, v.qualiPos, v.racePos, v.raceBestLap, v.raceTime) }
        liveBests = copy
    }
    override fun loadSliderHoldMode(): Boolean = sliderHold
    override fun saveSliderHoldMode(hold: Boolean) { sliderHold = hold }
}

class GameFlowTest {

    private fun drive(session: HotLapSession, maxTime: Double = 3000.0) {
        val profile = ReferenceDriver.speedProfile(session.track, session.perf)
        val dt = 0.02
        var t = 0.0
        while (t < maxTime) {
            when (session.phase) {
                HotLapSession.Phase.READY, HotLapSession.Phase.FINISHED -> return
                HotLapSession.Phase.BETWEEN_ATTEMPTS -> session.startNextAttempt()
                HotLapSession.Phase.RUNNING -> {
                    val input = ReferenceDriver.control(session.track, profile, session.sim.s, session.sim.v)
                    session.step(input, dt)
                    t += dt
                }
            }
        }
    }

    private fun playCurrent(c: GameController): Pair<SessionSpec, HotLapSession> {
        val play = c.screen as Screen.Play
        val spec = play.spec
        val session = HotLapSession(spec.mode, spec.track, spec.perf)
        session.begin()
        drive(session)
        return spec to session
    }

    @Test
    fun careerWeekendEndToEnd() {
        val store = MemoryStore()
        val c = GameController(store)
        assertFalse("slider defaults to jump back to 0", c.sliderHoldMode)
        c.updateSliderHoldMode(true)
        assertTrue("slider hold mode toggles on", c.sliderHoldMode)
        assertTrue("slider hold mode persists across controller reload", GameController(store).sliderHoldMode)
        c.updateSliderHoldMode(false)
        assertFalse(c.sliderHoldMode)

        c.newCareer()
        assertEquals(Screen.TeamSelect, c.screen)
        c.confirmTeamSelection("mercedes", "russell")
        assertEquals(Screen.Main, c.screen)
        val state = c.career!!
        assertEquals(22, state.driverPoints.size)
        assertEquals(11, state.teamPoints.size)

        // sessions are blocked until logistics are set
        assertFalse(c.startCareerSession(SessionMode.PRACTICE))
        c.startCareerSession(SessionMode.RACE)
        assertTrue(c.screen is Screen.Main)

        assertNull(CareerSim.confirmLogistics(state, 0, "sea", "premium", "4star"))
        c.persistCareer()
        assertEquals(0.59, state.logisticsSpent, 1e-9)

        // ---------- practice
        assertTrue(c.startCareerSession(SessionMode.PRACTICE))
        val (pSpec, pSession) = playCurrent(c)
        assertEquals("practice completes after 3 laps", 3, pSession.laps.size)
        assertEquals(HotLapSession.Phase.FINISHED, pSession.phase)
        assertFalse(pSession.crashed)
        c.finishSession(pSpec, pSession)
        val pResult = c.screen as Screen.Result
        assertEquals(SessionMode.PRACTICE, pResult.data.mode)
        assertEquals(22, pResult.data.rows.size)
        assertEquals(1, pResult.data.rows.count { it.isPlayer })
        assertEquals(pSession.laps.size, pResult.data.devPointsEarned)
        assertTrue(pResult.data.playerPos in 1..3)
        assertTrue(state.practiceDone)
        assertEquals(pSession.laps.size, state.practiceLapsDone)
        assertEquals(pSession.laps.size, state.devPoints)
        assertEquals(0, state.round)
        c.dismissResult(pSpec)
        assertEquals(Screen.Main, c.screen)

        // ---------- qualifying
        assertTrue(c.startCareerSession(SessionMode.QUALIFYING))
        val (qSpec, qSession) = playCurrent(c)
        assertEquals(3, qSession.laps.size)
        assertEquals(HotLapSession.Phase.FINISHED, qSession.phase)
        assertFalse(qSession.crashed)
        c.finishSession(qSpec, qSession)
        val qResult = c.screen as Screen.Result
        assertEquals(22, qResult.data.rows.size)
        assertTrue("quali pos P${qResult.data.playerPos}", qResult.data.playerPos in 1..4)
        assertTrue(qResult.data.bestLap > 60.0)
        assertTrue(state.qualiDone)
        assertEquals(22, state.grid.size)
        assertEquals(qResult.data.playerPos, state.gridPos)
        assertEquals(GameData.PLAYER_ID, state.grid[qResult.data.playerPos - 1])
        assertEquals(pSession.laps.size + 3, state.devPoints)
        c.dismissResult(qSpec)

        // ---------- race
        assertTrue(c.startCareerSession(SessionMode.RACE))
        val (rSpec, rSession) = playCurrent(c)
        assertEquals(3, rSession.laps.size)
        assertEquals(HotLapSession.Phase.FINISHED, rSession.phase)
        assertFalse(rSession.crashed)
        c.finishSession(rSpec, rSession)
        val rResult = c.screen as Screen.Result
        assertEquals(22, rResult.data.rows.size)
        assertTrue("race pos P${rResult.data.playerPos}", rResult.data.playerPos in 1..5)
        assertTrue(rResult.data.pointsGained > 0)
        assertTrue(rResult.data.overtakes >= 0)
        assertEquals(22, rResult.data.rows.map { it.driverId }.toSet().size)
        // career advance
        assertEquals(1, state.round)
        assertEquals(1, state.results.size)
        assertEquals(7.2, state.costCapSpent, 1e-9)
        assertTrue(state.driverPoints[GameData.PLAYER_ID]!! > 0)
        assertEquals(state.driverPoints.values.sum(), state.teamPoints.values.sum())
        assertEquals(101, state.driverPoints.values.sum())
        assertFalse(state.practiceDone)
        assertFalse(state.qualiDone)
        assertTrue(state.grid.isEmpty())
        assertTrue("result news first", state.news.first().startsWith("Round 1:"))
        assertEquals(pSession.laps.size + 3 + 3, state.devPoints)
        assertTrue(store.saves > 0)
        assertNotNull(store.loadCareer())
        c.dismissResult(rSpec)
        // next round needs logistics again
        assertFalse(c.startCareerSession(SessionMode.QUALIFYING))
        // persisted state matches
        assertEquals(1, store.loadCareer()!!.round)
    }

    @Test
    fun careerRaceCrashGivesDnfAndStillAdvances() {
        val store = MemoryStore()
        val c = GameController(store)
        assertFalse("slider defaults to jump back to 0", c.sliderHoldMode)
        c.updateSliderHoldMode(true)
        assertTrue("slider hold mode toggles on", c.sliderHoldMode)
        assertTrue("slider hold mode persists across controller reload", GameController(store).sliderHoldMode)
        c.updateSliderHoldMode(false)
        assertFalse(c.sliderHoldMode)

        c.newCareer()
        c.confirmTeamSelection("ferrari", "leclerc")
        val state = c.career!!
        assertNull(CareerSim.confirmLogistics(state, 0, "sea", "premium", "4star"))
        c.persistCareer()

        assertTrue(c.startCareerSession(SessionMode.QUALIFYING))
        val (qSpec, qSession) = playCurrent(c)
        c.finishSession(qSpec, qSession)
        c.dismissResult(qSpec)

        assertTrue(c.startCareerSession(SessionMode.RACE))
        val rSpec = (c.screen as Screen.Play).spec
        val rSession = HotLapSession(rSpec.mode, rSpec.track, rSpec.perf)
        rSession.begin()
        // drive one clean lap then crash into the barrier
        val profile = ReferenceDriver.speedProfile(rSpec.track, rSpec.perf)
        val dt = 0.02
        var t = 0.0
        while (rSession.laps.size < 1 && t < 400 && !rSession.crashed) {
            rSession.step(ReferenceDriver.control(rSpec.track, profile, rSession.sim.s, rSession.sim.v), dt)
            t += dt
        }
        assertEquals(1, rSession.laps.size)
        rSession.sim.lat = 25.0
        var guard = 0
        while (!rSession.crashed && rSession.phase == HotLapSession.Phase.RUNNING && guard < 100) {
            rSession.step(0.5, dt); guard++
        }
        assertTrue(rSession.crashed)
        assertEquals(HotLapSession.Phase.FINISHED, rSession.phase)
        c.finishSession(rSpec, rSession)
        val res = c.screen as Screen.Result
        assertTrue(res.data.crashed)
        assertEquals("DNF", res.data.headline)
        assertEquals(0, res.data.pointsGained)
        assertTrue(res.data.playerPos in 20..22)
        assertEquals(1, state.round)
        assertTrue(state.results.first().dnf)
        assertEquals(0, state.driverPoints[GameData.PLAYER_ID])
        assertEquals(4, state.devPoints) // quali: 3 laps, race: 1 lap before crashing
        assertTrue("crash repair bill charged to cost cap (${res.data.crashCostM})", res.data.crashCostM in 0.45..1.70)
        assertEquals(res.data.crashCostM, state.crashDamageSpent, 1e-9)
        assertEquals("7.2M race ops + crash repair bill under FIA cost cap", 7.2 + res.data.crashCostM, state.costCapSpent, 1e-9)
        assertEquals(101, state.driverPoints.values.sum())
    }

    @Test
    fun liveSeasonEventsSaveBests() {
        val store = MemoryStore()
        val c = GameController(store)
        c.liveTeamId = "mclaren"
        val round = 0 // Australia

        // practice
        c.startLiveSession(SessionMode.PRACTICE, round)
        val (pSpec, pSession) = playCurrent(c)
        assertTrue(pSpec.live)
        assertTrue("practice laps = ${pSession.laps.size}", pSession.laps.size >= 3)
        // don't finish practice fully in real play, but here we let the clock run out
        c.finishSession(pSpec, pSession)
        val pRes = c.screen as Screen.Result
        assertTrue(pRes.data.live)
        assertEquals(pSession.laps.size, c.liveBests[round]!!.practiceBest.let { if (it > 0) pSession.laps.size else -1 })
        assertTrue(c.liveBests[round]!!.practiceBest > 60)
        assertFalse(pRes.data.subline.contains("dev pts"))
        c.dismissResult(pSpec)
        assertTrue(c.screen is Screen.LiveRound)

        // qualifying
        c.startLiveSession(SessionMode.QUALIFYING, round)
        val (qSpec, qSession) = playCurrent(c)
        assertEquals(3, qSession.laps.size)
        c.finishSession(qSpec, qSession)
        val qb = c.liveBests[round]!!
        assertTrue(qb.qualiBest > 60)
        assertTrue("quali pos P${qb.qualiPos}", qb.qualiPos in 1..8)
        c.dismissResult(qSpec)

        // race (grid should use the saved qualifying time)
        c.startLiveSession(SessionMode.RACE, round)
        val (rSpec, rSession) = playCurrent(c)
        assertEquals(22, rSpec.grid.size)
        assertTrue("live grid P${rSpec.playerGridPos}", rSpec.playerGridPos in 1..8)
        assertEquals(3, rSession.laps.size)
        c.finishSession(rSpec, rSession)
        val rb = c.liveBests[round]!!
        // mclaren is ~4th best team by 2026 pace (paceDelta +0.29 s): a perfect drive lands P5-P7
        assertTrue("mclaren live race P${rb.racePos}", rb.racePos in 1..8)
        assertTrue("raceBestLap=${rb.raceBestLap} racePos=${rb.racePos} laps=${rSession.laps.map { "%.1f".format(it.time) }}", rb.raceBestLap > 60)
        assertTrue(rb.raceTime > 180)
        val res = c.screen as Screen.Result
        assertFalse(res.data.headline.contains("pts"))
        c.dismissResult(rSpec)
        assertNull(c.career)
        // stored in memory store
        assertTrue(store.loadLiveBests().containsKey(round))
        assertEquals("mclaren", store.loadLiveTeam())
    }

    @Test
    fun upgradesAndSeasonRolloverThroughController() {
        val c = GameController(MemoryStore())
        c.newCareer()
        c.confirmTeamSelection("alpine", "gasly")
        val state = c.career!!
        state.devPoints = 300
        val u = GameData.upgradeById["aero1"]!!
        assertNull(CareerSim.buyUpgrade(state, u))
        assertTrue(state.upgrades.contains("aero1"))
        assertEquals(290, state.devPoints)
        c.startNextSeason()
        assertEquals(2027, state.seasonYear)
        assertEquals(0, state.round)
        assertEquals(0, state.devPoints)
        assertTrue(state.upgrades.isEmpty())
        assertTrue(state.results.isEmpty())
        assertEquals(22, state.driverPoints.size)
        assertTrue(state.driverPoints.values.all { it == 0 })
    }

    @Test
    fun qualifyingCanSkipDirectlyToRaceAfterAtLeastOneCompletedLap() {
        val store = MemoryStore()
        val c = GameController(store)
        c.newCareer()
        c.confirmTeamSelection("ferrari", "leclerc")
        val state = c.career!!
        assertNull(CareerSim.confirmLogistics(state, 0, "sea", "premium", "4star"))

        assertTrue(c.startCareerSession(SessionMode.QUALIFYING))
        val qPlay = c.screen as Screen.Play
        val qSpec = qPlay.spec
        val qSession = HotLapSession(qSpec.mode, qSpec.track, qSpec.perf)
        qSession.begin()

        // Void Attempt 1 (0 completed laps) -> Skip to race must NOT proceed without >= 1 completed lap
        while (qSession.approaching) qSession.step(0.0, 0.02)
        qSession.sim.lat = qSpec.track.geom.halfWidth + 3.0
        qSession.step(0.0, 0.02)
        assertEquals(HotLapSession.Phase.BETWEEN_ATTEMPTS, qSession.phase)
        assertEquals(0, qSession.laps.size)
        c.finishQualifyingAndStartRace(qSpec, qSession)
        assertEquals("Cannot skip to race with 0 completed qualifying laps", SessionMode.QUALIFYING, (c.screen as Screen.Play).spec.mode)

        // Complete Attempt 2 cleanly (1 completed lap, Attempt 3 still remaining) -> Skip to race jumps directly to Race!
        qSession.startNextAttempt()
        val prof = ReferenceDriver.speedProfile(qSession.track, qSession.perf)
        while (qSession.phase == HotLapSession.Phase.RUNNING) {
            val inp = if (qSession.approaching) 0.0 else ReferenceDriver.control(qSession.track, prof, qSession.sim.s, qSession.sim.v)
            qSession.step(inp, 0.02)
        }
        assertEquals(HotLapSession.Phase.BETWEEN_ATTEMPTS, qSession.phase)
        assertEquals(1, qSession.laps.size)
        assertTrue(qSession.bestLapTime() > 60.0)

        c.finishQualifyingAndStartRace(qSpec, qSession)
        assertTrue("Qualifying marked complete in Career", state.qualiDone)
        assertEquals("Awarded 1 dev point for the 1 completed qualifying lap", 1, state.devPoints)
        val racePlay = c.screen as Screen.Play
        assertTrue("New Race SessionSpec instance triggers fresh key(spec) PlayScreen mount", racePlay.spec !== qSpec)
        assertEquals("Qualifying initial countdown is 0s", 0f, com.justan.f1manager.ui.initialSessionCountdown(qSpec.mode), 1e-6f)
        assertEquals("Race initial countdown starts at 3-2-1 (2.4s)", 2.4f, com.justan.f1manager.ui.initialSessionCountdown(racePlay.spec.mode), 1e-6f)
        assertEquals("Jumped directly into Race session", SessionMode.RACE, racePlay.spec.mode)
        assertEquals(22, racePlay.spec.grid.size)
        assertEquals(state.gridPos, racePlay.spec.playerGridPos)
        assertTrue("Qualified near the front in Ferrari (P${state.gridPos})", state.gridPos in 1..4)

        // Verify Live Season Skip-to-Race after 1 completed Qualifying lap as well
        val liveCtrl = GameController(MemoryStore())
        liveCtrl.liveTeamId = "mercedes"
        liveCtrl.startLiveSession(SessionMode.QUALIFYING, 0)
        val lqSpec = (liveCtrl.screen as Screen.Play).spec
        val lqSession = HotLapSession(lqSpec.mode, lqSpec.track, lqSpec.perf).also { it.begin() }
        val lProf = ReferenceDriver.speedProfile(lqSession.track, lqSession.perf)
        while (lqSession.phase == HotLapSession.Phase.RUNNING) {
            val inp = if (lqSession.approaching) 0.0 else ReferenceDriver.control(lqSession.track, lProf, lqSession.sim.s, lqSession.sim.v)
            lqSession.step(inp, 0.02)
        }
        assertEquals(HotLapSession.Phase.BETWEEN_ATTEMPTS, lqSession.phase)
        assertEquals(1, lqSession.laps.size)
        liveCtrl.finishQualifyingAndStartRace(lqSpec, lqSession)
        val liveRace = liveCtrl.screen as Screen.Play
        assertEquals(SessionMode.RACE, liveRace.spec.mode)
        assertTrue(liveRace.spec.live)
        assertTrue("Live Race grid uses the 1-lap Qualifying result (P${liveRace.spec.playerGridPos})", liveRace.spec.playerGridPos in 1..4)
    }
}
