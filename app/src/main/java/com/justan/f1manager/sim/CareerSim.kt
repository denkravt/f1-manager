package com.justan.f1manager.sim

import com.justan.f1manager.data.CareerState
import com.justan.f1manager.data.Circuit
import com.justan.f1manager.data.GameData
import com.justan.f1manager.data.LogisticsOrder
import com.justan.f1manager.data.RoundRecord
import com.justan.f1manager.data.Upgrade
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

data class TimeEntry(val driverId: String, val time: Double)

data class RaceAi(val driverId: String, val lapTimes: List<Double>, val dnf: Boolean) {
    val total: Double? get() = if (dnf) null else lapTimes.sum()
    val best: Double get() = lapTimes.minOrNull() ?: -1.0
}

data class RaceOutcome(
    val driverId: String,
    val total: Double?,
    val bestLap: Double,
    val dnf: Boolean,
    val lapsDone: Int,
    val penalty: Double = 0.0
)

object CareerSim {

    /** Ideal flying lap time of the reference (base) car at this circuit. */
    fun refLap(circuit: Circuit): Double {
        val t = TrackCache.get(circuit)
        return ReferenceDriver.flyingLapTime(t, CarPerf.BASE)
    }

    /** Team development gain in seconds per lap before a given round. */
    fun teamGain(state: CareerState, teamId: String, roundIdx: Int): Double {
        if (teamId == state.teamId) return state.playerUpgradeGain()
        val team = GameData.teamById[teamId] ?: return 0.0
        return GameData.npcGainBefore(team, roundIdx)
    }

    fun fatiguePenalty(state: CareerState): Double {
        val f = state.fatigue
        return if (f <= 3) 0.0 else minOf(0.15, (f - 3) * 0.025)
    }

    /** Ideal flying lap time for the player's car at the current round. */
    fun playerTargetLap(circuit: Circuit, roundIdx: Int, state: CareerState): Double {
        val team = GameData.teamById[state.teamId]!!
        return refLap(circuit) + team.paceDelta - state.playerUpgradeGain() + fatiguePenalty(state)
    }

    /** Car physics envelope calibrated so a perfect lap equals the player's target lap. */
    fun playerPerf(circuit: Circuit, roundIdx: Int, state: CareerState): CarPerf {
        val track = TrackCache.get(circuit)
        val target = playerTargetLap(circuit, roundIdx, state)
        return ReferenceDriver.solveCarForLap(track, buildUpgradePerf(state.upgrades), target)
    }

    fun playerPerfFor(circuit: Circuit, targetLap: Double, upgrades: Collection<String>): CarPerf {
        val track = TrackCache.get(circuit)
        return ReferenceDriver.solveCarForLap(track, buildUpgradePerf(upgrades), targetLap)
    }

    // ------------------------------------------------------------- random helpers
    fun gauss(rng: Random): Double {
        var u = 0.0
        var v = 0.0
        while (u <= 1e-9) u = rng.nextDouble()
        v = rng.nextDouble()
        return sqrt(-2.0 * ln(u)) * kotlin.math.cos(2.0 * Math.PI * v)
    }

    private fun seedFor(roundIdx: Int, driverId: String, salt: Int): Long {
        return 7919L * (roundIdx + 1) + 104729L * (salt + 1) + driverId.hashCode().toLong()
    }

    /** Base expected session pace for an NPC driver (before session-specific offsets and noise). */
    fun npcBaseLap(circuit: Circuit, roundIdx: Int, state: CareerState, driverId: String): Double {
        val teamId = GameData.driverTeam(driverId, state.teamId)
        val team = GameData.teamById[teamId]!!
        return refLap(circuit) + team.paceDelta - teamGain(state, teamId, roundIdx) + GameData.driverDelta(driverId)
    }

    // ------------------------------------------------------------- practice
    fun buildPracticeOpponents(circuit: Circuit, roundIdx: Int, state: CareerState): List<TimeEntry> {
        val out = ArrayList<TimeEntry>()
        for (id in GameData.activeDriverIds(state.teamId, state.teammateId)) {
            if (id == GameData.PLAYER_ID) continue
            val rng = Random(seedFor(roundIdx, id, 1))
            val base = npcBaseLap(circuit, roundIdx, state, id) + 0.55
            var best = Double.MAX_VALUE
            repeat(5) {
                val t = base + gauss(rng) * 0.32
                if (t < best) best = t
            }
            out.add(TimeEntry(id, best))
        }
        return out.sortedBy { it.time }
    }

    // ------------------------------------------------------------- qualifying
    fun buildQualiOpponents(circuit: Circuit, roundIdx: Int, state: CareerState, salt: Int = 0): List<TimeEntry> {
        val out = ArrayList<TimeEntry>()
        for (id in GameData.activeDriverIds(state.teamId, state.teammateId)) {
            if (id == GameData.PLAYER_ID) continue
            val rng = Random(seedFor(roundIdx, id, 2 + salt))
            val base = npcBaseLap(circuit, roundIdx, state, id) + 0.05
            var best = Double.MAX_VALUE
            repeat(3) {
                val t = base + gauss(rng) * 0.13
                if (t < best) best = t
            }
            out.add(TimeEntry(id, best))
        }
        return out.sortedBy { it.time }
    }

    /** Full qualifying classification (22 cars). Player with no time starts last. */
    fun qualiClassification(opponents: List<TimeEntry>, playerTime: Double?): List<TimeEntry> {
        val list = ArrayList<TimeEntry>()
        list.addAll(opponents)
        if (playerTime != null && playerTime > 0) list.add(TimeEntry(GameData.PLAYER_ID, playerTime))
        val sorted = list.sortedBy { it.time }
        val withPlayer = ArrayList<TimeEntry>(sorted)
        if (playerTime == null || playerTime <= 0) withPlayer.add(TimeEntry(GameData.PLAYER_ID, 9999.0))
        return withPlayer
    }

    // ------------------------------------------------------------- race
    fun buildRaceOpponents(circuit: Circuit, roundIdx: Int, state: CareerState, salt: Int = 0): List<RaceAi> {
        val out = ArrayList<RaceAi>()
        for (id in GameData.activeDriverIds(state.teamId, state.teammateId)) {
            if (id == GameData.PLAYER_ID) continue
            val rng = Random(seedFor(roundIdx, id, 4 + salt))
            val dnfRoll = rng.nextDouble()
            val dnf = dnfRoll < 0.025
            val retireLap = if (dnf) rng.nextInt(1, GameData.RACE_LAPS + 1) else GameData.RACE_LAPS + 1
            val loss = TrackCache.standingLoss(circuit)
            // npcBaseLap is a flying lap. Flying race pace sits 0.17s behind the player's ideal
            // flying lap (the "human" allowance); lap 1 adds the standing-start launch loss.
            val flyingBase = npcBaseLap(circuit, roundIdx, state, id) + 0.17
            val laps = ArrayList<Double>()
            for (lap in 0 until GameData.RACE_LAPS) {
                if (dnf && lap >= retireLap) break
                val t = flyingBase + (if (lap == 0) loss else 0.0) + 0.04 * lap + gauss(rng) * 0.22
                laps.add(t)
            }
            out.add(RaceAi(id, laps, dnf))
        }
        return out
    }

    /**
     * Combined race classification; finishers first by total time, then DNFs.
     * [playerPenalty] is added to the player's final race time (track-limits penalties), so it can
     * drop the player behind a rival who finished within the penalty margin.
     */
    fun raceClassification(
        opponents: List<RaceAi>,
        playerLaps: List<Double>,
        playerCrashed: Boolean,
        playerPenalty: Double = 0.0
    ): List<RaceOutcome> {
        val list = ArrayList<RaceOutcome>()
        for (ai in opponents) {
            list.add(RaceOutcome(ai.driverId, ai.total, ai.best, ai.dnf, ai.lapTimes.size))
        }
        val playerDnf = playerCrashed || playerLaps.size < GameData.RACE_LAPS
        val playerBest = playerLaps.minOrNull() ?: -1.0
        list.add(RaceOutcome(
            GameData.PLAYER_ID,
            if (playerDnf) null else playerLaps.sum() + playerPenalty,
            playerBest, playerDnf, playerLaps.size,
            if (playerDnf) 0.0 else playerPenalty
        ))
        val finishers = list.filter { it.total != null }.sortedBy { it.total }
        val dnfs = list.filter { it.total == null }.sortedByDescending { it.lapsDone }
        return finishers + dnfs
    }

    /** Live race position for the player after k completed laps, using cumulative times. */
    fun liveRacePosition(opponents: List<RaceAi>, playerCum: Double, lapsDone: Int): Int {
        var ahead = 0
        for (ai in opponents) {
            if (ai.dnf && ai.lapTimes.size <= lapsDone) continue // retired before/at this point
            var t = 0.0
            var count = 0
            for (lap in 0 until minOf(lapsDone, ai.lapTimes.size)) { t += ai.lapTimes[lap]; count++ }
            // if the rival has completed fewer laps (retired), treat as behind once player passed their distance
            if (count == lapsDone && t < playerCum) ahead++
            else if (count < lapsDone) {
                // retired rival: ahead only if he completed more laps than the player at this point (not possible)
            }
        }
        return ahead + 1
    }

    // ------------------------------------------------------------- standings
    fun applyRaceToStandings(state: CareerState, points: Map<String, Int>) {
        for ((id, pts) in points) {
            if (pts > 0) {
                state.driverPoints[id] = (state.driverPoints[id] ?: 0) + pts
                val teamId = GameData.driverTeam(id, state.teamId)
                state.teamPoints[teamId] = (state.teamPoints[teamId] ?: 0) + pts
            }
        }
    }

    private fun bestFinish(state: CareerState, driverId: String): Int {
        var best = 99
        for (r in state.results) {
            val idx = r.order.indexOf(driverId)
            if (idx >= 0) best = minOf(best, idx + 1)
        }
        return best
    }

    private fun teamBestFinish(state: CareerState, teamId: String): Int {
        var best = 99
        for (id in state.driverPoints.keys) {
            if (GameData.driverTeam(id, state.teamId) == teamId) best = minOf(best, bestFinish(state, id))
        }
        return best
    }

    fun driverStandings(state: CareerState): List<Pair<String, Int>> =
        state.driverPoints.entries.map { it.key to it.value }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }
                .thenBy { bestFinish(state, it.first) }
                .thenBy { GameData.driverName(it.first) })

    fun teamStandings(state: CareerState): List<Pair<String, Int>> =
        state.teamPoints.entries.map { it.key to it.value }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }
                .thenBy { teamBestFinish(state, it.first) }
                .thenBy { GameData.teamById[it.first]?.name ?: it.first })

    fun driverPosition(state: CareerState, id: String): Int =
        driverStandings(state).indexOfFirst { it.first == id } + 1

    // ------------------------------------------------------------- logistics
    fun travelOption(id: String) = GameData.travelOptions.first { it.id == id }
    fun hotelOption(id: String) = GameData.hotelOptions.first { it.id == id }
    fun freightName(id: String) = GameData.freightOptions.first { it.id == id }.name

    fun orderCost(roundIdx: Int, freightId: String, travelId: String, hotelId: String): Double =
        GameData.freightCostFor(roundIdx, freightId) + travelOption(travelId).costM + hotelOption(hotelId).costM

    /** Confirm/replace the logistics order for a round. Returns null on success or an error message. */
    fun confirmLogistics(state: CareerState, roundIdx: Int, freightId: String, travelId: String, hotelId: String): String? {
        val availMap = GameData.freightOptionsFor(roundIdx).associate { it.first.id to it.second }
        if (availMap[freightId] != null) return availMap[freightId]
        val cost = orderCost(roundIdx, freightId, travelId, hotelId)
        val old = state.orders[roundIdx]
        val newTotal = state.logisticsSpent - (old?.costM ?: 0.0) + cost
        if (newTotal > state.logisticsBudget() + 1e-6) {
            return "Over logistics budget by $${"%.2f".format(newTotal - state.logisticsBudget())}M"
        }
        state.logisticsSpent = newTotal
        state.orders[roundIdx] = LogisticsOrder(roundIdx, freightId, travelId, hotelId, cost)
        // fatigue update: only meaningful before the weekend starts; apply relative to previous order
        if (old == null) {
            val prev = state.fatigue
            val delta = travelOption(travelId).fatigue + hotelOption(hotelId).fatigue
            val carried = floor(prev * 0.5).toInt()
            state.fatigue = (carried + delta).coerceIn(-4, 12)
        } else {
            // recalc from the same previous base is not stored; adjust relative delta
            val oldDelta = travelOption(old.travelId).fatigue + hotelOption(old.hotelId).fatigue
            val newDelta = travelOption(travelId).fatigue + hotelOption(hotelId).fatigue
            state.fatigue = (state.fatigue - oldDelta + newDelta).coerceIn(-4, 12)
        }
        return null
    }

    // ------------------------------------------------------------- upgrades
    fun canBuyUpgrade(state: CareerState, u: Upgrade): String? {
        if (state.upgrades.contains(u.id)) return "Installed"
        if (state.devPoints < u.pts) return "Need ${u.pts - state.devPoints} more dev points"
        if (state.devBudgetAvailable() + 1e-6 < u.costM) return "Not enough cost-cap room"
        return null
    }

    fun buyUpgrade(state: CareerState, u: Upgrade): String? {
        val err = canBuyUpgrade(state, u)
        if (err != null) return err
        state.devPoints -= u.pts
        state.costCapSpent += u.costM
        state.upgrades.add(u.id)
        state.news.add(0, "Round ${state.round + 1}: ${state.team.short} installs ${u.name} (${u.gainLabel}).")
        if (state.news.size > 30) state.news.removeAt(state.news.size - 1)
        return null
    }

    fun carRating(state: CareerState): Triple<Int, Int, Int> {
        // 0..100 bars per category
        val base = 55.0
        fun count(cat: com.justan.f1manager.data.UpgradeCat) = state.upgrades.count { GameData.upgradeById[it]?.cat == cat }
        return Triple(
            (base + count(com.justan.f1manager.data.UpgradeCat.POWER) * 5.5).toInt().coerceAtMost(99),
            (base + count(com.justan.f1manager.data.UpgradeCat.AERO) * 5.5).toInt().coerceAtMost(99),
            (base + count(com.justan.f1manager.data.UpgradeCat.EFFICIENCY) * 5.5).toInt().coerceAtMost(99)
        )
    }

    // ------------------------------------------------------------- round completion
    fun finishRaceRound(state: CareerState, record: RoundRecord) {
        state.results.add(record)
        applyRaceToStandings(state, record.points)
        state.costCapSpent += GameData.OPS_COST_PER_RACE_M
        val finishedRound = state.round
        state.round = finishedRound + 1
        state.resetWeekend()

        val winnerName = GameData.driverName(record.winnerId)
        val pPos = if (record.dnf) "DNF" else "P${record.playerPos}"
        state.news.add(0, "Round ${finishedRound + 1}: $winnerName wins. You finished $pPos" +
                (if (record.overtakes > 0) " (+${record.overtakes} overtakes)" else "") + ".")
        if (state.round >= GameData.rounds.size) {
            state.seasonOver = true
            val champ = driverStandings(state).firstOrNull()
            if (champ != null) {
                val teamChamp = teamStandings(state).firstOrNull()
                state.news.add(0, "Season complete! ${GameData.driverName(champ.first)} is champion" +
                        (if (teamChamp != null) " · ${GameData.teamById[teamChamp.first]?.name} win the constructors' title." else "."))
            }
        } else {
            // NPC upgrade arrivals for the upcoming round (kept below the race result in the feed)
            val upgradeLines = ArrayList<String>()
            for (t in GameData.teams) {
                if (t.id == state.teamId) continue
                val before = GameData.npcUpgradesBefore(t, state.round - 1)
                val now = GameData.npcUpgradesBefore(t, state.round)
                if (now > before) {
                    upgradeLines.add("${t.name} brings an upgrade package to Round ${state.round + 1}.")
                }
            }
            if (upgradeLines.isNotEmpty()) state.news.addAll(1, upgradeLines)
        }
        while (state.news.size > 30) state.news.removeAt(state.news.size - 1)
    }

    fun startNextSeason(state: CareerState) {
        state.seasonYear += 1
        state.round = 0
        state.devPoints = 0
        state.costCapSpent = 0.0
        state.logisticsSpent = 0.0
        state.upgrades.clear()
        state.results.clear()
        state.orders.clear()
        state.fatigue = 0
        state.seasonOver = false
        state.resetWeekend()
        state.news.clear()
        state.initStandings()
        state.news.add(0, "${state.seasonYear} season begins. Cost cap \$${"%.0f".format(GameData.COST_CAP_M)}M. Good luck.")
    }

    /** Simulates the player's race pace for live-mode auto qualifying. */
    fun autoQualiTime(circuit: Circuit, teamId: String, upgrades: Collection<String>, roundIdx: Int, salt: Int): Double {
        val team = GameData.teamById[teamId]!!
        val target = refLap(circuit) + team.paceDelta - GameData.playerUpgradeGain(upgrades)
        val rng = Random(seedFor(roundIdx, "AUTOQ$salt", 9))
        return target + 0.08 + gauss(rng) * 0.15
    }
}
