package com.justan.f1manager.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.justan.f1manager.data.CareerState
import com.justan.f1manager.data.Circuit
import com.justan.f1manager.data.GameData
import com.justan.f1manager.data.GameStore
import com.justan.f1manager.data.LiveBest
import com.justan.f1manager.data.RoundRecord
import com.justan.f1manager.data.SaveManager
import com.justan.f1manager.sim.CareerSim
import com.justan.f1manager.sim.CarPerf
import com.justan.f1manager.sim.HotLapSession
import com.justan.f1manager.sim.LapRecord
import com.justan.f1manager.sim.RaceAi
import com.justan.f1manager.sim.SessionMode
import com.justan.f1manager.sim.TimeEntry
import com.justan.f1manager.sim.Track
import com.justan.f1manager.sim.TrackCache
import kotlin.math.max
import kotlin.math.min

enum class TeamSelectMode { CAREER, LIVE }

sealed class Screen {
    object Title : Screen()
    object TeamSelect : Screen()
    object Main : Screen()
    object Calendar : Screen()
    object LiveRounds : Screen()
    data class LiveRound(val roundIdx: Int) : Screen()
    data class Play(val spec: SessionSpec) : Screen()
    data class Result(val data: SessionResultData, val spec: SessionSpec) : Screen()
}

data class SessionSpec(
    val mode: SessionMode,
    val live: Boolean,
    val roundIdx: Int,
    val circuit: Circuit,
    val teamId: String,
    val teammateId: String,
    val track: Track,
    val perf: CarPerf,
    val targetLap: Double,
    val practiceOpponents: List<TimeEntry>,
    val qualiOpponents: List<TimeEntry>,
    val raceOpponents: List<RaceAi>,
    val grid: List<String>,
    val playerGridPos: Int
)

data class ResultRow(
    val pos: Int,
    val driverId: String,
    val teamId: String,
    val primary: String,
    val secondary: String,
    val isPlayer: Boolean
)

data class SessionResultData(
    val live: Boolean,
    val mode: SessionMode,
    val roundIdx: Int,
    val circuit: Circuit,
    val rows: List<ResultRow>,
    val playerPos: Int,
    val devPointsEarned: Int,
    val pointsGained: Int,
    val overtakes: Int,
    val gridPos: Int,
    val bestLap: Double,
    val crashed: Boolean,
    val offTracks: Int,
    val lockups: Int,
    val totalTime: Double,
    val laps: List<LapRecord>,
    val fastestId: String,
    val headline: String,
    val subline: String,
    val liveImproved: Boolean = false,
    val racePenalty: Double = 0.0,
    val crashCostM: Double = 0.0
)

class GameController(private val save: GameStore) {
    constructor(context: Context) : this(SaveManager(context.applicationContext))

    var screen by mutableStateOf<Screen>(Screen.Title)
    var tab by mutableStateOf(0) // 0 home, 1 upgrades, 2 logistics, 3 standings
    var career by mutableStateOf<CareerState?>(save.loadCareer())
    var teamSelectMode by mutableStateOf(TeamSelectMode.CAREER)
    var teamSelectReturnRound by mutableStateOf(0)
    var liveTeamId by mutableStateOf(save.loadLiveTeam())
    var liveBests by mutableStateOf(save.loadLiveBests())
    var refreshTick by mutableStateOf(0)
    var showInfo by mutableStateOf(false)
    var infoTab by mutableStateOf(0)
    var sliderHoldMode by mutableStateOf(save.loadSliderHoldMode())
        private set
    var showControlsSettings by mutableStateOf(false)

    fun updateSliderHoldMode(hold: Boolean) {
        sliderHoldMode = hold
        save.saveSliderHoldMode(hold)
    }

    // ------------------------------------------------------------- persistence
    fun persistCareer() {
        career?.let { save.saveCareer(it) }
    }

    private fun persistLive() {
        save.saveLiveBests(liveBests)
        save.saveLiveTeam(liveTeamId)
    }

    // ------------------------------------------------------------- navigation
    fun newCareer() {
        career = null
        teamSelectMode = TeamSelectMode.CAREER
        screen = Screen.TeamSelect
    }

    fun continueCareer() {
        if (career != null) { tab = 0; screen = Screen.Main }
    }

    fun openLiveRounds() { screen = Screen.LiveRounds }

    fun openLiveTeamSelect(roundIdx: Int) {
        teamSelectMode = TeamSelectMode.LIVE
        teamSelectReturnRound = roundIdx
        screen = Screen.TeamSelect
    }

    fun confirmTeamSelection(teamId: String, teammateId: String) {
        when (teamSelectMode) {
            TeamSelectMode.CAREER -> {
                val state = CareerState(teamId, teammateId)
                state.initStandings()
                val team = state.team
                state.news.add(0, "${state.seasonYear} season: you join ${team.name} alongside ${state.teammate.name}.")
                state.news.add(0, "Choose logistics before every Grand Prix. Complete laps to earn development points.")
                career = state
                persistCareer()
                tab = 0
                screen = Screen.Main
            }
            TeamSelectMode.LIVE -> {
                liveTeamId = teamId
                persistLive()
                screen = if (teamSelectReturnRound < 0) Screen.LiveRounds else Screen.LiveRound(teamSelectReturnRound)
            }
        }
    }

    fun openCalendar() { screen = Screen.Calendar }

    fun back() {
        when (val s = screen) {
            is Screen.Play -> { /* session in progress: ignore */ }
            is Screen.Result -> dismissResult(s.spec)
            is Screen.LiveRound -> screen = Screen.LiveRounds
            Screen.TeamSelect -> {
                screen = when {
                    teamSelectMode != TeamSelectMode.LIVE -> Screen.Title
                    teamSelectReturnRound < 0 -> Screen.LiveRounds
                    else -> Screen.LiveRound(teamSelectReturnRound)
                }
            }
            Screen.Main -> { persistCareer(); screen = Screen.Title }
            Screen.Calendar -> screen = Screen.Main
            else -> screen = Screen.Title
        }
    }

    fun abortSession(spec: SessionSpec) {
        screen = if (spec.live) Screen.LiveRound(spec.roundIdx) else Screen.Main
    }

    fun dismissResult(spec: SessionSpec) {
        if (spec.live) {
            screen = Screen.LiveRound(spec.roundIdx)
        } else {
            persistCareer()
            tab = 0
            screen = Screen.Main
        }
    }

    // ------------------------------------------------------------- session setup
    fun startCareerSession(mode: SessionMode): Boolean {
        val state = career ?: return false
        if (state.seasonOver) return false
        val roundIdx = state.round
        if (roundIdx !in GameData.rounds.indices) return false
        if (state.orderFor(roundIdx) == null) return false
        if (mode == SessionMode.RACE && !state.qualiDone) return false
        val circuit = GameData.rounds[roundIdx].circuit
        val target = CareerSim.playerTargetLap(circuit, roundIdx, state)
        val track = TrackCache.get(circuit)
        val perf = CareerSim.playerPerf(circuit, roundIdx, state)
        val spec = SessionSpec(
            mode = mode,
            live = false,
            roundIdx = roundIdx,
            circuit = circuit,
            teamId = state.teamId,
            teammateId = state.teammateId,
            track = track,
            perf = perf,
            targetLap = target,
            practiceOpponents = if (mode == SessionMode.PRACTICE) CareerSim.buildPracticeOpponents(circuit, roundIdx, state) else emptyList(),
            qualiOpponents = if (mode != SessionMode.PRACTICE) CareerSim.buildQualiOpponents(circuit, roundIdx, state) else emptyList(),
            raceOpponents = if (mode == SessionMode.RACE) CareerSim.buildRaceOpponents(circuit, roundIdx, state) else emptyList(),
            grid = if (mode == SessionMode.RACE) state.grid.toList() else emptyList(),
            playerGridPos = if (mode == SessionMode.RACE) state.gridPos else 0
        )
        screen = Screen.Play(spec)
        return true
    }

    private fun liveContext(): CareerState {
        val team = GameData.teamById[liveTeamId] ?: GameData.teams[0]
        val ctx = CareerState(team.id, team.driverIds[1])
        ctx.initStandings()
        return ctx
    }

    fun startLiveSession(mode: SessionMode, roundIdx: Int, qualiTimeOverride: Double = -1.0) {
        val circuit = GameData.rounds[roundIdx].circuit
        val team = GameData.teamById[liveTeamId] ?: GameData.teams[0]
        val ctx = liveContext()
        val track = TrackCache.get(circuit)
        val target = CareerSim.refLap(circuit) + team.paceDelta
        val perf = CareerSim.playerPerfFor(circuit, target, emptyList())

        var grid: List<String> = emptyList()
        var gridPos = 0
        if (mode == SessionMode.RACE) {
            val qOpp = CareerSim.buildQualiOpponents(circuit, roundIdx, ctx)
            val savedBest = if (qualiTimeOverride > 0.0) qualiTimeOverride else (liveBests[roundIdx]?.qualiBest ?: -1.0)
            val pTime = if (savedBest > 0) savedBest else CareerSim.autoQualiTime(circuit, team.id, emptyList(), roundIdx, 0)
            val cls = CareerSim.qualiClassification(qOpp, pTime)
            grid = cls.map { it.driverId }
            gridPos = grid.indexOf(GameData.PLAYER_ID) + 1
        }
        val spec = SessionSpec(
            mode = mode,
            live = true,
            roundIdx = roundIdx,
            circuit = circuit,
            teamId = team.id,
            teammateId = team.driverIds[1],
            track = track,
            perf = perf,
            targetLap = target,
            practiceOpponents = if (mode == SessionMode.PRACTICE) CareerSim.buildPracticeOpponents(circuit, roundIdx, ctx) else emptyList(),
            qualiOpponents = if (mode != SessionMode.PRACTICE) CareerSim.buildQualiOpponents(circuit, roundIdx, ctx) else emptyList(),
            raceOpponents = if (mode == SessionMode.RACE) CareerSim.buildRaceOpponents(circuit, roundIdx, ctx) else emptyList(),
            grid = grid,
            playerGridPos = gridPos
        )
        screen = Screen.Play(spec)
    }

    // ------------------------------------------------------------- session completion
    private fun updateLiveBest(roundIdx: Int, transform: (LiveBest) -> LiveBest): Boolean {
        val old = liveBests[roundIdx] ?: LiveBest()
        val new = transform(old)
        if (new == old) return false
        liveBests = liveBests + (roundIdx to new)
        persistLive()
        return true
    }

    fun finishSession(spec: SessionSpec, session: HotLapSession, liveCumAtFinish: Double = -1.0) {
        val state = career
        val best = session.bestLapTime()
        val rows: List<ResultRow>
        var playerPos = 0
        var devPts = session.laps.size
        var pointsGained = 0
        var overtakes = 0
        var fastestId = GameData.PLAYER_ID
        var totalTime = -1.0
        var headline = ""
        var subline = ""
        var liveImproved = false
        var crashCostM = 0.0

        when (spec.mode) {
            SessionMode.PRACTICE -> {
                val opp = spec.practiceOpponents.toMutableList()
                if (best > 0) opp.add(TimeEntry(GameData.PLAYER_ID, best))
                val cls = opp.sortedBy { it.time }
                val top = cls.first().time
                rows = cls.mapIndexed { i, e ->
                    ResultRow(
                        pos = i + 1, driverId = e.driverId,
                        teamId = GameData.driverTeam(e.driverId, spec.teamId),
                        primary = HotLapSession.formatLap(e.time),
                        secondary = if (i == 0) "Fastest" else HotLapSession.formatGap(e.time - top),
                        isPlayer = e.driverId == GameData.PLAYER_ID
                    )
                }
                playerPos = rows.indexOfFirst { it.isPlayer } + 1
                if (state != null && !spec.live) {
                    state.practiceDone = true
                    state.practiceLapsDone = session.laps.size
                    state.practiceBest = best
                    state.devPoints += devPts
                    crashCostM = CareerSim.applyCrashRepairs(state, spec.roundIdx, spec.mode, session.crashDamageCostM)
                    persistCareer()
                } else if (spec.live && best > 0) {
                    liveImproved = updateLiveBest(spec.roundIdx) { old ->
                        if (old.practiceBest < 0 || best < old.practiceBest) old.copy(practiceBest = best) else old
                    }
                }
                headline = "Practice complete"
                subline = if (spec.live) "P$playerPos · best ${HotLapSession.formatLap(best)}"
                else "P$playerPos · best ${HotLapSession.formatLap(best)} · +$devPts dev pts"
            }

            SessionMode.QUALIFYING -> {
                val cls = CareerSim.qualiClassification(spec.qualiOpponents, if (best > 0) best else null)
                val pole = cls.first().time
                rows = cls.mapIndexed { i, e ->
                    val noTime = e.time >= 9000 || e.time <= 0
                    ResultRow(
                        pos = i + 1, driverId = e.driverId,
                        teamId = GameData.driverTeam(e.driverId, spec.teamId),
                        primary = if (noTime) "No time" else HotLapSession.formatLap(e.time),
                        secondary = if (noTime) "—" else if (i == 0) "Pole" else HotLapSession.formatGap(e.time - pole),
                        isPlayer = e.driverId == GameData.PLAYER_ID
                    )
                }
                playerPos = rows.indexOfFirst { it.isPlayer } + 1
                if (state != null && !spec.live) {
                    state.qualiDone = true
                    state.qualiBest = best
                    state.gridPos = playerPos
                    state.grid.clear()
                    state.grid.addAll(cls.map { it.driverId })
                    state.devPoints += devPts
                    crashCostM = CareerSim.applyCrashRepairs(state, spec.roundIdx, spec.mode, session.crashDamageCostM)
                    persistCareer()
                } else if (spec.live && best > 0) {
                    liveImproved = updateLiveBest(spec.roundIdx) { old ->
                        if (old.qualiBest < 0 || best < old.qualiBest) old.copy(qualiBest = best, qualiPos = playerPos) else old
                    }
                }
                headline = if (best > 0) "Qualifying · P$playerPos" else "Qualifying · no time"
                subline = if (best > 0) {
                    "Best ${HotLapSession.formatLap(best)}" + if (spec.live) "" else " · +$devPts dev pts"
                } else if (session.crashed) "Crashed — you start from the back"
                else "No valid lap — you start from the back"
            }

            SessionMode.RACE -> {
                val penalties = session.racePenaltySec
                val raceField = session.resolvedRaceOpponents(spec.raceOpponents)
                val outcomes = CareerSim.raceClassification(raceField, session.laps.map { it.time }, session.crashed, penalties)
                val pIdx = outcomes.indexOfFirst { it.driverId == GameData.PLAYER_ID }
                playerPos = pIdx + 1
                val pOut = outcomes[pIdx]
                val dnf = pOut.dnf
                totalTime = pOut.total ?: -1.0
                val finishers = outcomes.filter { it.total != null }
                val leaderTotal = finishers.firstOrNull()?.total ?: 0.0
                // points only to finishers
                val pointsMap = HashMap<String, Int>()
                val orderIds = ArrayList<String>()
                for ((i, o) in outcomes.withIndex()) {
                    orderIds.add(o.driverId)
                    if (o.total != null) {
                        val rank = finishers.indexOfFirst { it.driverId == o.driverId }
                        val pts = GameData.pointsFor(rank + 1)
                        if (pts > 0) pointsMap[o.driverId] = pts
                    }
                }
                pointsGained = pointsMap[GameData.PLAYER_ID] ?: 0
                val fastestTime = outcomes.filter { it.bestLap > 0 }.minByOrNull { it.bestLap }?.bestLap ?: -1.0
                fastestId = outcomes.firstOrNull { it.bestLap == fastestTime }?.driverId ?: GameData.PLAYER_ID
                overtakes = if (dnf) 0 else max(0, spec.playerGridPos - playerPos)

                rows = outcomes.mapIndexed { i, o ->
                    val primary: String
                    val secondary: String
                    if (o.total != null) {
                        if (i == 0) {
                            primary = HotLapSession.formatLap(o.total)
                            secondary = "Winner"
                        } else {
                            primary = HotLapSession.formatGap(o.total - leaderTotal)
                            secondary = "Best ${HotLapSession.formatLap(o.bestLap)}" +
                                    if (o.penalty > 0) " · +%.1fs pen".format(o.penalty) else ""
                        }
                    } else {
                        primary = "DNF"
                        secondary = "${o.lapsDone} laps"
                    }
                    ResultRow(
                        pos = i + 1, driverId = o.driverId,
                        teamId = GameData.driverTeam(o.driverId, spec.teamId),
                        primary = primary, secondary = secondary,
                        isPlayer = o.driverId == GameData.PLAYER_ID
                    )
                }

                if (state != null && !spec.live) {
                    state.devPoints += session.laps.size
                    crashCostM = CareerSim.applyCrashRepairs(state, spec.roundIdx, spec.mode, session.crashDamageCostM)
                    val record = RoundRecord(
                        round = spec.roundIdx,
                        winnerId = outcomes.first().driverId,
                        playerPos = playerPos,
                        gridPos = spec.playerGridPos,
                        overtakes = overtakes,
                        playerBest = session.bestLapTime(),
                        playerTotal = totalTime,
                        dnf = dnf,
                        fastestId = fastestId,
                        order = orderIds,
                        points = pointsMap
                    )
                    CareerSim.finishRaceRound(state, record)
                    persistCareer()
                } else if (spec.live) {
                    liveImproved = updateLiveBest(spec.roundIdx) { old ->
                        var new = old
                        if (!dnf) {
                            if (new.racePos == 0 || playerPos < new.racePos) new = new.copy(racePos = playerPos, raceTime = totalTime)
                        }
                        val b = session.bestLapTime()
                        if (b > 0 && (new.raceBestLap < 0 || b < new.raceBestLap)) new = new.copy(raceBestLap = b)
                        new
                    }
                }
                val gridDelta = spec.playerGridPos - playerPos
                val deltaText = when {
                    dnf -> "Retired"
                    gridDelta > 0 -> "P$playerPos from P${spec.playerGridPos} · +$gridDelta places"
                    gridDelta < 0 -> "P$playerPos from P${spec.playerGridPos} · ${gridDelta} places"
                    else -> "P$playerPos · held grid position"
                }
                headline = if (dnf) "DNF" else if (spec.live) "P$playerPos" else "P$playerPos · +$pointsGained pts"
                subline = deltaText + if (spec.live) "" else " · +$devPts dev pts"
            }
        }

        val data = SessionResultData(
            live = spec.live, mode = spec.mode, roundIdx = spec.roundIdx, circuit = spec.circuit,
            rows = rows, playerPos = playerPos, devPointsEarned = devPts, pointsGained = pointsGained,
            overtakes = overtakes, gridPos = spec.playerGridPos, bestLap = best, crashed = session.crashed,
            offTracks = session.totalOffTracks, lockups = session.totalLockups, totalTime = totalTime,
            laps = session.laps.toList(), fastestId = fastestId, headline = headline, subline = subline,
            liveImproved = liveImproved,
            racePenalty = if (spec.mode == SessionMode.RACE) session.racePenaltySec else 0.0,
            crashCostM = crashCostM
        )
        screen = Screen.Result(data, spec)
    }

    /**
     * Finalize Qualifying early once the player has completed at least one valid lap, lock in
     * their grid slot & earned development points, and jump straight onto the Race starting grid.
     */
    fun finishQualifyingAndStartRace(spec: SessionSpec, session: HotLapSession) {
        val best = session.bestLapTime()
        if (spec.mode != SessionMode.QUALIFYING || best <= 0.0) return
        session.crashed = false
        session.abandon()
        finishSession(spec, session)
        if (spec.live) {
            startLiveSession(SessionMode.RACE, spec.roundIdx, qualiTimeOverride = best)
        } else {
            startCareerSession(SessionMode.RACE)
        }
    }

    // ------------------------------------------------------------- season rollover
    fun startNextSeason() {
        val state = career ?: return
        CareerSim.startNextSeason(state)
        persistCareer()
        tab = 0
        refreshTick++
    }
}
