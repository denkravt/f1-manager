package com.justan.f1manager

import com.justan.f1manager.data.CareerState
import com.justan.f1manager.data.GameData
import com.justan.f1manager.data.RoundRecord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class CareerTest {

    private fun minCostFor(roundIdx: Int): Double {
        val freight = GameData.freightOptionsFor(roundIdx).filter { it.second == null }
            .minOf { GameData.freightCostFor(roundIdx, it.first.id) }
        return freight + 0.05 + 0.06
    }

    private fun chooseLogistics(s: CareerState, roundIdx: Int) {
        val futureReserve = (roundIdx + 1 until GameData.rounds.size).sumOf { minCostFor(it) }
        val allowance = s.logisticsRemaining() - futureReserve
        val avail = GameData.freightOptionsFor(roundIdx).filter { it.second == null }
            .sortedBy { GameData.freightCostFor(roundIdx, it.first.id) }
        for (f in avail) {
            for (t in GameData.travelOptions.reversed()) {
                for (h in GameData.hotelOptions.reversed()) {
                    val cost = CareerSim_orderCost(roundIdx, f.first.id, t.id, h.id)
                    if (cost <= allowance + 1e-9) {
                        val err = com.justan.f1manager.sim.CareerSim.confirmLogistics(s, roundIdx, f.first.id, t.id, h.id)
                        check(err == null) { err!! }
                        return
                    }
                }
            }
        }
        error("cannot afford logistics at round $roundIdx (allowance=$allowance)")
    }

    private fun CareerSim_orderCost(roundIdx: Int, f: String, t: String, h: String): Double =
        com.justan.f1manager.sim.CareerSim.orderCost(roundIdx, f, t, h)

    private fun buyAffordable(s: CareerState) {
        for (u in GameData.upgrades) {
            if (com.justan.f1manager.sim.CareerSim.canBuyUpgrade(s, u) == null) {
                assertNull(com.justan.f1manager.sim.CareerSim.buyUpgrade(s, u))
            }
        }
    }

    private fun simulateSeason(teamId: String, teammateId: String, qualiErr: Double, raceErr: Double, verbose: Boolean): CareerState {
        val s = CareerState(teamId, teammateId)
        s.initStandings()
        val rng = Random(12345)
        for (r in 0 until GameData.rounds.size) {
            chooseLogistics(s, r)
            buyAffordable(s)
            val circuit = GameData.rounds[r].circuit
            val target = com.justan.f1manager.sim.CareerSim.playerTargetLap(circuit, r, s)

            // practice: assume the player completes 4 laps
            s.devPoints += 4

            // qualifying
            val qOpp = com.justan.f1manager.sim.CareerSim.buildQualiOpponents(circuit, r, s)
            val qTime = target + qualiErr + com.justan.f1manager.sim.CareerSim.gauss(rng) * 0.15
            val qCls = com.justan.f1manager.sim.CareerSim.qualiClassification(qOpp, qTime)
            val gridPos = qCls.indexOfFirst { it.driverId == GameData.PLAYER_ID } + 1
            s.grid.clear(); s.grid.addAll(qCls.map { it.driverId })
            s.gridPos = gridPos; s.qualiDone = true; s.qualiBest = qTime; s.devPoints += 3

            // race
            val rOpp = com.justan.f1manager.sim.CareerSim.buildRaceOpponents(circuit, r, s)
            val loss = com.justan.f1manager.sim.TrackCache.standingLoss(circuit)
            val laps = ArrayList<Double>()
            for (lap in 0 until 5) {
                // target is the flying lap; lap 1 adds the standing-start launch loss
                val base = if (lap == 0) target + loss + raceErr else target + raceErr
                laps.add(base + com.justan.f1manager.sim.CareerSim.gauss(rng) * 0.22)
            }
            val outcomes = com.justan.f1manager.sim.CareerSim.raceClassification(rOpp, laps, false)
            val pIdx = outcomes.indexOfFirst { it.driverId == GameData.PLAYER_ID }
            val playerPos = pIdx + 1
            val finishers = outcomes.filter { it.total != null }
            val pointsMap = HashMap<String, Int>()
            for (o in outcomes) {
                if (o.total != null) {
                    val rank = finishers.indexOfFirst { it.driverId == o.driverId } + 1
                    val pts = GameData.pointsFor(rank)
                    if (pts > 0) pointsMap[o.driverId] = pts
                }
            }
            val fastest = outcomes.filter { it.bestLap > 0 }.minByOrNull { it.bestLap }!!.driverId
            val overtakes = maxOf(0, gridPos - playerPos)
            s.devPoints += 5
            val rec = RoundRecord(
                round = r, winnerId = outcomes.first().driverId, playerPos = playerPos, gridPos = gridPos,
                overtakes = overtakes, playerBest = laps.min(), playerTotal = laps.sum(), dnf = false,
                fastestId = fastest, order = outcomes.map { it.driverId }, points = pointsMap
            )
            com.justan.f1manager.sim.CareerSim.finishRaceRound(s, rec)
        }
        if (verbose) {
            println("==== season with $teamId, teammate $teammateId, qualiErr=$qualiErr raceErr=$raceErr ====")
            println("upgrades=${s.upgrades.size} devPoints=${s.devPoints} gain=${"%.3f".format(s.playerUpgradeGain())} costCap=${"%.2f".format(s.costCapSpent)} logistics=${"%.2f".format(s.logisticsSpent)}/${s.logisticsBudget()} fatigue=${s.fatigue}")
            val ds = com.justan.f1manager.sim.CareerSim.driverStandings(s)
            ds.take(10).forEachIndexed { i, p ->
                println("  P${i + 1} ${GameData.driverName(p.first)} (${GameData.driverTeam(p.first, teamId)}) ${p.second}")
            }
            val pPos = ds.indexOfFirst { it.first == GameData.PLAYER_ID } + 1
            println("  YOU: P$pPos with ${s.driverPoints[GameData.PLAYER_ID]} pts")
            val ts = com.justan.f1manager.sim.CareerSim.teamStandings(s)
            ts.forEachIndexed { i, p -> println("  C${i + 1} ${GameData.teamById[p.first]!!.name} ${p.second}") }
            println("  wins: " + s.results.count { it.winnerId == GameData.PLAYER_ID } + " podiums: " + s.results.count { it.playerPos <= 3 } + " points finishes: " + s.results.count { it.playerPos <= 10 })
            println("  positions: " + s.results.joinToString(" ") { "P${it.playerPos}" })
        }
        return s
    }

    @Test
    fun fullSeasonMercedesRunsClean() {
        val s = simulateSeason("mercedes", "russell", 0.20, 0.28, true)
        assertTrue(s.seasonOver)
        assertEquals(23, s.results.size)
        assertEquals(23, s.round)
        assertTrue("cost cap respected: ${s.costCapSpent}", s.costCapSpent <= GameData.COST_CAP_M + 1e-6)
        assertTrue("logistics within budget", s.logisticsSpent <= s.logisticsBudget() + 1e-6)
        val driverSum = s.driverPoints.values.sum()
        val teamSum = s.teamPoints.values.sum()
        assertEquals("driver points total", 101 * 23, driverSum)
        assertEquals("team points total", driverSum, teamSum)
        assertTrue("bought upgrades", s.upgrades.size >= 18)
        assertEquals("22 drivers in standings", 22, s.driverPoints.size)
    }

    @Test
    fun fullSeasonCadillacIsHarder() {
        val s = simulateSeason("cadillac", "perez", 0.25, 0.32, true)
        assertTrue(s.seasonOver)
        val pos = com.justan.f1manager.sim.CareerSim.driverStandings(s).indexOfFirst { it.first == GameData.PLAYER_ID } + 1
        println("Cadillac player finished P$pos")
        assertTrue("Cadillac player should be midfield or lower, got P$pos", pos >= 5)
        assertTrue(s.costCapSpent <= GameData.COST_CAP_M + 1e-6)
    }

    @Test
    fun costCapBlocksOverspend() {
        val s = CareerState("cadillac", "perez")
        s.initStandings()
        s.devPoints = 99999
        var bought = 0
        for (u in GameData.upgrades) {
            val err = com.justan.f1manager.sim.CareerSim.buyUpgrade(s, u)
            if (err == null) bought++
        }
        println("bought $bought upgrades for ${"%.2f".format(s.costCapSpent)} plus ops ${"%.2f".format(s.remainingOpsCost())}")
        assertTrue(s.costCapSpent + s.remainingOpsCost() <= GameData.COST_CAP_M + 1e-6)
        assertTrue("all 24 upgrades fit inside the cap", bought == 24)
        assertTrue("dev budget nearly exhausted", s.devBudgetAvailable() < 15.0)
    }

    @Test
    fun logisticsRulesAndBudget() {
        val s = CareerState("haas", "ocon")
        s.initStandings()
        // round 5 = Monaco, gap from Canada = 14 days -> sea unavailable
        val monacoRound = GameData.rounds.indexOfFirst { it.circuit.id == "monaco" }
        val monoOpts = GameData.freightOptionsFor(monacoRound).associate { it.first.id to it.second }
        assertNotNull("sea disabled for short gap", monoOpts["sea"])
        assertNull("road allowed in Europe", monoOpts["road"])
        val flyOpts = GameData.freightOptionsFor(0).associate { it.first.id to it.second }
        assertNotNull("road disabled for flyaways", flyOpts["road"])
        assertNull("sea allowed before round 1", flyOpts["sea"])

        // choose all-expensive options repeatedly; should hit budget eventually
        val err = com.justan.f1manager.sim.CareerSim.confirmLogistics(s, 0, "air", "business", "5star")
        assertNull(err)
        assertEquals(1.8, s.orders[0]!!.costM, 1e-6)
        assertEquals(1.0, s.logisticsSpent / s.orders[0]!!.costM, 1e-9)
        val err2 = com.justan.f1manager.sim.CareerSim.confirmLogistics(s, 1, "air", "business", "5star")
        assertNull(err2)
        // round 3 (Miami) has a 35-day gap: air -> sea should be allowed and cheaper
        val errAirMiami = com.justan.f1manager.sim.CareerSim.confirmLogistics(s, 3, "air", "business", "5star")
        assertNull(errAirMiami)
        val before = s.logisticsSpent
        val err3 = com.justan.f1manager.sim.CareerSim.confirmLogistics(s, 3, "sea", "premium", "4star")
        assertNull(err3)
        assertTrue(s.logisticsSpent < before)
        // round 1 is China (7-day gap): sea is not available
        assertNotNull(com.justan.f1manager.sim.CareerSim.confirmLogistics(s, 1, "sea", "premium", "4star"))
        // over-budget attempt: pretend spent everything
        s.logisticsSpent = s.logisticsBudget() - 0.1
        val err4 = com.justan.f1manager.sim.CareerSim.confirmLogistics(s, 2, "air", "business", "5star")
        assertNotNull(err4)
    }

    @Test
    fun careerStateJsonRoundTrip() {
        val s = simulateSeason("mclaren", "norris", 0.22, 0.3, false)
        val json = JSONObject(s.toJson().toString())
        val back = CareerState.fromJson(json)
        assertEquals(s.teamId, back.teamId)
        assertEquals(s.teammateId, back.teammateId)
        assertEquals(s.round, back.round)
        assertEquals(s.devPoints, back.devPoints)
        assertEquals(s.costCapSpent, back.costCapSpent, 1e-9)
        assertEquals(s.logisticsSpent, back.logisticsSpent, 1e-9)
        assertEquals(s.upgrades, back.upgrades)
        assertEquals(s.driverPoints, back.driverPoints)
        assertEquals(s.teamPoints, back.teamPoints)
        assertEquals(s.results.size, back.results.size)
        assertEquals(s.orders.size, back.orders.size)
        assertEquals(s.seasonOver, back.seasonOver)
        assertEquals(s.news.size, back.news.size)
        assertEquals(s.results.first().order, back.results.first().order)
        assertEquals(s.results.first().points, back.results.first().points)
    }

    @Test
    fun upgradeTotalsMatchDesign() {
        val pts = GameData.upgrades.sumOf { it.pts }
        val cost = GameData.upgrades.sumOf { it.costM }
        val gain = GameData.upgrades.sumOf { it.gainSec }
        println("upgrades: count=${GameData.upgrades.size} pts=$pts cost=${"%.2f".format(cost)}M gain=${"%.3f".format(gain)}s")
        assertEquals(24, GameData.upgrades.size)
        assertEquals(279, pts)
        assertEquals(40.3, cost, 0.01)
        assertEquals(1.185, gain, 0.002)
        assertTrue("upgrades fit within cap alongside ops",
            cost + GameData.OPS_COST_PER_RACE_M * 23 <= GameData.COST_CAP_M - 5.0)
        // all team budgets allow a plausible season
        for (t in GameData.teams) {
            assertTrue(GameData.logisticsBudgetM(t) >= 21.0)
            assertTrue(GameData.npcUpgradesBefore(t, 23) == t.npcUpgradeCount)
            assertEquals(0, GameData.npcUpgradesBefore(t, 0))
        }
        // 4 laps practice + 3 quali + 5 race = 12 points/weekend -> 276/season (close to 279)
        assertEquals(276, 12 * 23)
        // average amounts of upgrades brought per team in the real 2026 season are modelled as 10..24
        assertTrue(GameData.teams.sumOf { it.npcUpgradeCount } / GameData.teams.size in 12..19)
    }
}
