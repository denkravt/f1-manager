package com.justan.f1manager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import com.justan.f1manager.data.GameData
import com.justan.f1manager.sim.CareerSim
import com.justan.f1manager.sim.ReferenceDriver
import com.justan.f1manager.sim.TrackCache
import com.justan.f1manager.ui.CalendarScreen
import com.justan.f1manager.ui.ControlsSettingsDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.justan.f1manager.ui.F1ManagerTheme
import com.justan.f1manager.ui.GameController
import com.justan.f1manager.ui.LiveRoundScreen
import com.justan.f1manager.ui.LiveRoundsScreen
import com.justan.f1manager.ui.MainScreen
import com.justan.f1manager.ui.PlayScreen
import com.justan.f1manager.ui.ResultScreen
import com.justan.f1manager.ui.Screen
import com.justan.f1manager.ui.TeamSelectScreen
import com.justan.f1manager.ui.TitleScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val controller = remember { GameController(applicationContext) }
            F1ManagerTheme {
                val activity = this@MainActivity
                BackHandler {
                    if (controller.screen == Screen.Title) activity.finish() else controller.back()
                }
                App(controller)
            }
        }
    }
}

@Composable
private fun App(c: GameController) {
    val s = c.screen
    // Pre-warm the active round's circuit calibration & reference pace off the UI thread while
    // browsing the hub so tapping Start Practice / Qualifying / Race opens gameplay immediately.
    val career = c.career
    val warmRound = when (s) {
        is Screen.LiveRound -> s.roundIdx
        Screen.Main -> career?.round ?: -1
        else -> -1
    }
    val warmKey = "$warmRound|${s is Screen.LiveRound}|${c.liveTeamId}|${career?.teamId}|${career?.upgrades?.size ?: 0}|${career?.fatigue ?: 0}"
    LaunchedEffect(warmKey) {
        if (warmRound in GameData.rounds.indices) {
            val circuit = GameData.rounds[warmRound].circuit
            val isLive = s is Screen.LiveRound
            val liveTeam = c.liveTeamId
            withContext(Dispatchers.Default) {
                if (isLive) {
                    val team = GameData.teamById[liveTeam] ?: GameData.teams[0]
                    val track = TrackCache.get(circuit)
                    val target = CareerSim.refLap(circuit) + team.paceDelta
                    val perf = CareerSim.playerPerfFor(circuit, target, emptyList())
                    ReferenceDriver.standingCumTimes(track, perf)
                    TrackCache.standingLoss(circuit)
                } else {
                    CareerSim.prewarmRound(circuit, warmRound, career)
                }
            }
        }
    }

    when (s) {
        Screen.Title -> TitleScreen(c)
        Screen.TeamSelect -> TeamSelectScreen(c)
        Screen.Main -> MainScreen(c)
        Screen.Calendar -> CalendarScreen(c)
        Screen.LiveRounds -> LiveRoundsScreen(c)
        is Screen.LiveRound -> LiveRoundScreen(c, s.roundIdx)
        is Screen.Play -> key(s.spec) {
            PlayScreen(
                spec = s.spec,
                sliderHoldMode = c.sliderHoldMode,
                onSliderHoldModeChange = { c.updateSliderHoldMode(it) },
                onFinish = { session -> c.finishSession(s.spec, session) },
                onSkipToRace = { session -> c.finishQualifyingAndStartRace(s.spec, session) },
                onAbort = { c.abortSession(s.spec) }
            )
        }
        is Screen.Result -> ResultScreen(c, s.data, s.spec)
    }
    if (c.showControlsSettings && s !is Screen.Play) {
        ControlsSettingsDialog(
            sliderHoldMode = c.sliderHoldMode,
            onSelectHoldMode = { c.updateSliderHoldMode(it) },
            onDismiss = { c.showControlsSettings = false }
        )
    }
}
