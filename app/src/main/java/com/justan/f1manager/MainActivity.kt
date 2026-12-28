package com.justan.f1manager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.justan.f1manager.ui.CalendarScreen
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
    when (val s = c.screen) {
        Screen.Title -> TitleScreen(c)
        Screen.TeamSelect -> TeamSelectScreen(c)
        Screen.Main -> MainScreen(c)
        Screen.Calendar -> CalendarScreen(c)
        Screen.LiveRounds -> LiveRoundsScreen(c)
        is Screen.LiveRound -> LiveRoundScreen(c, s.roundIdx)
        is Screen.Play -> PlayScreen(
            spec = s.spec,
            onFinish = { session -> c.finishSession(s.spec, session) },
            onAbort = { c.abortSession(s.spec) }
        )
        is Screen.Result -> ResultScreen(c, s.data, s.spec)
    }
}
