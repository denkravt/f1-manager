package com.justan.f1manager.sim

import com.justan.f1manager.data.CareerState
import com.justan.f1manager.data.Circuit
import com.justan.f1manager.data.GameData
import com.justan.f1manager.data.LogisticsOrder
import com.justan.f1manager.data.RoundRecord
import com.justan.f1manager.data.Upgrade
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

data class TimeEntry(val driverId: String, val time: Double)

/** Live on-track world pose of an AI rival car during a 22-car race. */
data class RivalTrackPose(
    val driverId: String,
    val code: String,
    val teamId: String,
    val gridPos: Int,
    val totalDist: Double,
    val s: Double,
    val centerLat: Double,
    val worldX: Double,
    val worldY: Double,
    val heading: Double,
    val steer: Double,
    val retired: Boolean,
    val finished: Boolean
)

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

    /** Global AI lap-time handicap (s/lap) applied across Practice, Qualifying, and Race opponents. */
    const val AI_LAP_HANDICAP_SEC = 1.0

    /**
     * FIA Mercedes-AMG GT Pace Car target lap time: ~3.3-4.4 s slower per lap than the player's F1 target
     * (and strictly slower than every F1 car on the 22-car grid) while staying close enough for readable deltas.
     */
    fun paceCarTargetLap(f1TargetLap: Double): Double {
        val delta = (f1TargetLap * 0.046).coerceIn(3.3, 4.4)
        return f1TargetLap + delta
    }

    /** Ideal flying lap time of the reference (base) car at this circuit (cached on Track). */
    fun refLap(circuit: Circuit): Double {
        val t = TrackCache.get(circuit)
        return if (t.refLapSec > 0.0) t.refLapSec else ReferenceDriver.flyingLapTime(t, CarPerf.BASE)
    }

    /** Background pre-warm so tapping Start Practice / Qualifying / Race transitions with zero lag. */
    fun prewarmRound(circuit: Circuit, roundIdx: Int, state: CareerState?) {
        val track = TrackCache.get(circuit)
        val perf = if (state != null) {
            playerPerf(circuit, roundIdx, state)
        } else {
            val team = GameData.teams.first()
            playerPerfFor(circuit, refLap(circuit) + team.paceDelta, emptyList())
        }
        ReferenceDriver.flyingCumTimes(track, perf)
        ReferenceDriver.standingCumTimes(track, perf)
        TrackCache.standingLoss(circuit)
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
        return refLap(circuit) + AI_LAP_HANDICAP_SEC + team.paceDelta - teamGain(state, teamId, roundIdx) + GameData.driverDelta(driverId)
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

    /** Lateral road-centreline offset (m) for 1-based FIA starting grid slot (staggered 2x11 columns). */
    fun gridSlotCenterLat(gridPos: Int): Double = if (gridPos % 2 == 1) -2.7 else 2.7

    /** Longitudinal arc offset (m) of [slotGridPos] relative to [playerGridPos] at s = 0 (8 m stagger). */
    fun gridSlotLongOffset(playerGridPos: Int, slotGridPos: Int): Double =
        (playerGridPos - slotGridPos) * 8.0

    private fun sAtCumTime(geom: TrackGeometry, cumArr: DoubleArray, tau: Double, standingStart: Boolean): Double {
        val n = geom.n
        val clamped = tau.coerceIn(0.0, 1.0)
        val targetT = clamped * cumArr[n]
        var lo = 0
        var hi = n
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (cumArr[mid] <= targetT) lo = mid else hi = mid
        }
        val dtSeg = (cumArr[lo + 1] - cumArr[lo]).coerceAtLeast(1e-6)
        val u = ((targetT - cumArr[lo]) / dtSeg).coerceIn(0.0, 1.0)

        // C1-continuous monotonic cubic Hermite spline (with v(0)=0 on standing start) so ds/dt is
        // completely smooth across all 1,400 track samples without piecewise-linear speed steps.
        val ds = geom.ds
        fun nodeSpeed(k: Int): Double = when {
            k <= 0 -> if (standingStart) 0.0 else {
                val dtWrap = (cumArr[1] - cumArr[0]) + (cumArr[n] - cumArr[n - 1])
                2.0 * ds / dtWrap.coerceAtLeast(1e-6)
            }
            k >= n -> if (standingStart) {
                ds / (cumArr[n] - cumArr[n - 1]).coerceAtLeast(1e-6)
            } else {
                val dtWrap = (cumArr[1] - cumArr[0]) + (cumArr[n] - cumArr[n - 1])
                2.0 * ds / dtWrap.coerceAtLeast(1e-6)
            }
            else -> {
                val dtTwo = (cumArr[k] - cumArr[k - 1]) + (cumArr[k + 1] - cumArr[k])
                2.0 * ds / dtTwo.coerceAtLeast(1e-6)
            }
        }
        var m0 = (nodeSpeed(lo) * dtSeg / ds).coerceIn(0.0, 3.0)
        var m1 = (nodeSpeed(lo + 1) * dtSeg / ds).coerceIn(0.0, 3.0)
        val mag2 = m0 * m0 + m1 * m1
        if (mag2 > 9.0) {
            val scale = 3.0 / sqrt(mag2)
            m0 *= scale
            m1 *= scale
        }
        val u2 = u * u
        val u3 = u2 * u
        val frac = ((u3 - 2.0 * u2 + u) * m0 + (-2.0 * u3 + 3.0 * u2) + (u3 - u2) * m1).coerceIn(0.0, 1.0)
        return ((lo + frac) * ds).coerceIn(0.0, geom.totalLen)
    }

    /**
     * Computes live on-track world positions for all 21 rival cars in a race:
     *  - At [raceElapsed] == 0 (3-2-1 grid countdown), all cars sit in staggered 2x11 FIA grid slots
     *  - On Lap 1, each rival accelerates off its grid slot along [refStand] to hit its exact Lap 1 time
     *  - On Laps 2..5, rivals follow the circuit's real braking/cornering speed profile [refFly]
     *  - Nearby cars pull smoothly into a parallel wheel-to-wheel lane so overtakes never clip sprites
     *  - DNF cars slow and park off the verge on their retirement lap
     */
    fun computeRivalPoses(
        geom: TrackGeometry,
        refStand: DoubleArray,
        refFly: DoubleArray,
        opponents: List<RaceAi>,
        grid: List<String>,
        playerTeamId: String,
        playerGridPos: Int,
        raceElapsed: Double,
        playerS: Double,
        playerCenterLat: Double
    ): List<RivalTrackPose> {
        if (opponents.isEmpty()) return emptyList()
        val totalLen = geom.totalLen
        val totalLaps = GameData.RACE_LAPS
        val pGrid = if (playerGridPos in 1..22) playerGridPos
        else (grid.indexOf(GameData.PLAYER_ID) + 1).takeIf { it > 0 } ?: 12
        val gridIndexMap = HashMap<String, Int>(grid.size + 4)
        for (i in grid.indices) gridIndexMap[grid[i]] = i + 1
        var nextFallbackSlot = 1
        val usedSlots = HashSet<Int>(gridIndexMap.values).also { it.add(pGrid) }

        class RawRival(
            val ai: RaceAi,
            val rGrid: Int,
            val gridLongOff: Double,
            val gridSideLat: Double,
            var totalDist: Double,
            var sTrack: Double,
            var baseLat: Double,
            var mergeFrac: Double,
            var retired: Boolean,
            var finished: Boolean
        )

        val fallbackLap = refFly[geom.n].coerceAtLeast(50.0)
        val t = raceElapsed.coerceAtLeast(0.0)
        val rawList = ArrayList<RawRival>(opponents.size)

        for (ai in opponents) {
            val rGrid = gridIndexMap[ai.driverId] ?: run {
                while (nextFallbackSlot in usedSlots) nextFallbackSlot++
                usedSlots.add(nextFallbackSlot)
                nextFallbackSlot
            }
            val gridLongOff = gridSlotLongOffset(pGrid, rGrid)
            val gridSideLat = gridSlotCenterLat(rGrid)

            val completedBeforeDnf = ai.lapTimes.size
            val dnfHash = ((abs(ai.driverId.hashCode() * 31 + 17)) % 100) / 100.0
            val dnfFrac = 0.22 + 0.58 * dnfHash
            val dnfStopDist = if (ai.dnf) {
                completedBeforeDnf * totalLen + dnfFrac * totalLen +
                        (if (completedBeforeDnf == 0) gridLongOff * (1.0 - dnfFrac) else 0.0)
            } else Double.MAX_VALUE

            var rawDist: Double
            var finished = false
            if (t <= 0.0) {
                rawDist = gridLongOff
            } else {
                var tAcc = 0.0
                var placed = false
                rawDist = gridLongOff
                for (lap in 0 until totalLaps) {
                    val lapDur = when {
                        lap < ai.lapTimes.size -> ai.lapTimes[lap]
                        ai.lapTimes.isNotEmpty() -> ai.lapTimes.last()
                        else -> fallbackLap + (if (lap == 0) 2.5 else 0.4)
                    }.coerceAtLeast(20.0)
                    if (t < tAcc + lapDur) {
                        val tau = (t - tAcc) / lapDur
                        if (lap == 0) {
                            val s0 = sAtCumTime(geom, refStand, tau, standingStart = true)
                            val u = (s0 / totalLen).coerceIn(0.0, 1.0)
                            rawDist = s0 + gridLongOff * (1.0 - u)
                        } else {
                            rawDist = lap * totalLen + sAtCumTime(geom, refFly, tau, standingStart = false)
                        }
                        placed = true
                        break
                    }
                    tAcc += lapDur
                }
                if (!placed) {
                    finished = !ai.dnf
                    val coolDur = ((ai.lapTimes.lastOrNull() ?: fallbackLap) * 1.22).coerceAtLeast(30.0)
                    val coolTau = ((t - tAcc) / coolDur).coerceIn(0.0, 0.96)
                    rawDist = totalLaps * totalLen + sAtCumTime(geom, refFly, coolTau, standingStart = false)
                }
            }

            var retired = false
            val finalDist: Double
            val pullOff: Double
            if (ai.dnf && rawDist >= dnfStopDist - 36.0) {
                finalDist = min(rawDist, dnfStopDist)
                pullOff = ((rawDist - (dnfStopDist - 36.0)) / 36.0).coerceIn(0.0, 1.0)
                retired = rawDist >= dnfStopDist - 0.5
            } else {
                finalDist = rawDist
                pullOff = 0.0
            }

            val sTrack = ((finalDist % totalLen) + totalLen) % totalLen
            val travel = (finalDist - gridLongOff).coerceAtLeast(0.0)
            val m = (travel / 80.0).coerceIn(0.0, 1.0)
            val mSmooth = m * m * (3.0 - 2.0 * m)
            val lineLat = geom.lineOffAt(sTrack)
            var cLat = gridSideLat * (1.0 - mSmooth) + lineLat * mSmooth
            if (pullOff > 0.0) {
                val parkSide = if (lineLat >= 0.0) 1.0 else -1.0
                val parkLat = parkSide * (geom.halfWidth + 2.35)
                val pSmooth = pullOff * pullOff * (3.0 - 2.0 * pullOff)
                cLat += (parkLat - cLat) * pSmooth
            }

            rawList.add(
                RawRival(
                    ai = ai, rGrid = rGrid, gridLongOff = gridLongOff, gridSideLat = gridSideLat,
                    totalDist = finalDist, sTrack = sTrack, baseLat = cLat,
                    mergeFrac = mSmooth, retired = retired, finished = finished
                )
            )
        }

        // Symmetric, order-invariant rival-vs-rival two-wide spacing (no sudden side swap when passing)
        val maxAsphaltLat = geom.halfWidth - 1.10
        val pairOffsets = DoubleArray(rawList.size)
        if (t > 0.4) {
            for (i in rawList.indices) {
                val a = rawList[i]
                if (a.retired || (a.totalDist - a.gridLongOff) <= 22.0) continue
                for (j in i + 1 until rawList.size) {
                    val b = rawList[j]
                    if (b.retired || (b.totalDist - b.gridLongOff) <= 22.0) continue
                    val gap = abs(a.totalDist - b.totalDist)
                    if (gap < 11.0) {
                        val latGap = abs(a.baseLat - b.baseLat)
                        if (latGap < 2.0) {
                            val env = 0.5 * (1.0 + cos(Math.PI * (gap / 11.0))) * ((2.0 - latGap) / 2.0)
                            // Fixed side assignment by grid slot so overtaking never flips signs at gap = 0
                            val dirA = if (a.rGrid < b.rGrid) -1.0 else 1.0
                            val shift = 1.05 * env
                            pairOffsets[i] += dirA * shift
                            pairOffsets[j] -= dirA * shift
                        }
                    }
                }
            }
        }

        // Branch-free rival-vs-player wheel-to-wheel passing corridor (continuous across all lateral positions)
        val out = ArrayList<RivalTrackPose>(rawList.size)
        for (idx in rawList.indices) {
            val r = rawList[idx]
            var cLat = r.baseLat + pairOffsets[idx].coerceIn(-2.2, 2.2)
            val travel = (r.totalDist - r.gridLongOff).coerceAtLeast(0.0)
            if (!r.retired && travel > 12.0) {
                var dPlayer = (r.sTrack - playerS) % totalLen
                if (dPlayer > totalLen * 0.5) dPlayer -= totalLen
                if (dPlayer <= -totalLen * 0.5) dPlayer += totalLen
                if (abs(dPlayer) < 18.0) {
                    val env = 0.5 * (1.0 + cos(Math.PI * (dPlayer / 18.0)))
                    val leftTarget = (playerCenterLat - 2.55).coerceAtLeast(-maxAsphaltLat)
                    val rightTarget = (playerCenterLat + 2.55).coerceAtMost(maxAsphaltLat)
                    val useRight = when {
                        playerCenterLat > 1.25 -> false
                        playerCenterLat < -1.25 -> true
                        abs(cLat - playerCenterLat) > 0.35 -> cLat > playerCenterLat
                        else -> r.gridSideLat > 0.0
                    }
                    val avoidLat = if (useRight) rightTarget else leftTarget
                    val sep = abs(cLat - playerCenterLat)
                    val needAvoid = ((2.65 - sep) / 1.45).coerceIn(0.0, 1.0)
                    val blend = env * needAvoid
                    cLat += (avoidLat - cLat) * blend
                }
                cLat = cLat.coerceIn(-maxAsphaltLat, maxAsphaltLat)
            }

            val (wx, wy) = geom.centerPoint(r.sTrack, cLat)
            val roadH = geom.headingAt(r.sTrack)
            val lineH = geom.lineHeadingAt(r.sTrack)
            var dh = lineH - roadH
            while (dh > Math.PI) dh -= 2.0 * Math.PI
            while (dh < -Math.PI) dh += 2.0 * Math.PI
            val heading = roadH + dh * r.mergeFrac
            val steer = if (r.retired || t <= 0.0) 0.0 else atan(3.6 * geom.lineCurvAt(r.sTrack)).coerceIn(-0.42, 0.42)
            val driver = GameData.driverById[r.ai.driverId]
            val teamId = GameData.driverTeam(r.ai.driverId, playerTeamId)
            out.add(
                RivalTrackPose(
                    driverId = r.ai.driverId,
                    code = driver?.code ?: r.ai.driverId.take(3).uppercase(),
                    teamId = teamId,
                    gridPos = r.rGrid,
                    totalDist = r.totalDist,
                    s = r.sTrack,
                    centerLat = cLat,
                    worldX = wx,
                    worldY = wy,
                    heading = heading,
                    steer = steer,
                    retired = r.retired,
                    finished = r.finished
                )
            )
        }
        return out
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

    // ------------------------------------------------------------- crash repairs (FIA cost cap)
    /**
     * Charges chassis / aero / suspension crash repair parts to the FIA $215M operational cost cap,
     * directly reducing [CareerState.devBudgetAvailable] for car upgrades (capped at remaining dev
     * room so the team patches with old-spec spares rather than breaching mandatory race ops budget).
     */
    fun applyCrashRepairs(state: CareerState, roundIdx: Int, mode: SessionMode, rawBillM: Double): Double {
        if (rawBillM <= 0.0) return 0.0
        val available = state.devBudgetAvailable().coerceAtLeast(0.0)
        val charged = min(rawBillM, available)
        if (charged <= 1e-6) return 0.0
        state.costCapSpent += charged
        state.crashDamageSpent += charged
        val sessionName = when (mode) {
            SessionMode.PRACTICE -> "practice"
            SessionMode.QUALIFYING -> "qualifying"
            SessionMode.RACE -> "race"
        }
        state.news.add(0, "Round ${roundIdx + 1}: \$${"%.2f".format(charged)}M in $sessionName crash repairs charged to the cost cap.")
        while (state.news.size > 30) state.news.removeAt(state.news.size - 1)
        return charged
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
        state.crashDamageSpent = 0.0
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
        val target = refLap(circuit) + AI_LAP_HANDICAP_SEC + team.paceDelta - GameData.playerUpgradeGain(upgrades)
        val rng = Random(seedFor(roundIdx, "AUTOQ$salt", 9))
        return target + 0.08 + gauss(rng) * 0.15
    }
}
