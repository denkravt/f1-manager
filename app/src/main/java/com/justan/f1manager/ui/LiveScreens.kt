package com.justan.f1manager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.justan.f1manager.data.GameData
import com.justan.f1manager.sim.HotLapSession
import com.justan.f1manager.sim.SessionMode
import java.time.LocalDate

@Composable
fun LiveRoundsScreen(c: GameController) {
    val team = GameData.teamById[c.liveTeamId] ?: GameData.teams[0]
    val today = remember { LocalDate.now() }
    val todayDoy = today.dayOfYear
    var activeRound = -1
    var nextRound = -1
    if (today.year == 2026) {
        GameData.rounds.forEach { r ->
            val doy = GameData.dayOfYear(r.month, r.day)
            if (activeRound < 0 && kotlin.math.abs(doy - todayDoy) <= 3) activeRound = r.index
            if (nextRound < 0 && doy >= todayDoy) nextRound = r.index
        }
    }
    Column(Modifier.fillMaxSize().background(Cream).statusBarsPadding().navigationBarsPadding()) {
        TopBar(
            title = "2026 Live Season",
            subtitle = "Real calendar · one-off events",
            onBack = { c.back() },
            trailing = {
                GhostButton("⚙ Controls") { c.showControlsSettings = true }
            }
        )
        // team selector
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(Color(team.color)))
            HSpace(8.dp)
            Column(Modifier.weight(1f)) {
                Label("Your car", size = 9)
                Text(team.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Ink)
            }
            GhostButton("Change") {
                c.teamSelectReturnRound = -1
                c.openLiveTeamSelect(-1)
            }
        }
        // status banner
        SoftCard(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            padding = 14.dp
        ) {
            Column {
                if (today.year == 2026 && activeRound >= 0) {
                    val r = GameData.rounds[activeRound]
                    Label("Race week live now", color = Forest)
                    VSpace(4.dp)
                    Text("${r.circuit.flag} ${r.circuit.gpName} · ${r.dateLabel}", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink)
                    Text("Practice, qualifying and race are open as one-off events this weekend.", fontSize = 12.sp, color = InkSoft)
                } else if (today.year == 2026 && nextRound >= 0) {
                    val r = GameData.rounds[nextRound]
                    Label("Next on the calendar", color = Forest)
                    VSpace(4.dp)
                    Text("${r.circuit.flag} ${r.circuit.gpName} · ${r.dateLabel}", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink)
                    Text("Until then, every round below is playable as a one-off event.", fontSize = 12.sp, color = InkSoft)
                } else {
                    Label("Season archive", color = Forest)
                    VSpace(4.dp)
                    Text("All 23 rounds of 2026 are ready to replay.", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink)
                    Text("One-off practice, qualifying and race events on every circuit.", fontSize = 12.sp, color = InkSoft)
                }
            }
        }
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(GameData.rounds) { r ->
                val isActive = r.index == activeRound || (activeRound < 0 && r.index == nextRound)
                val best = c.liveBests[r.index]
                SoftCard(
                    Modifier.fillMaxWidth(),
                    onClick = { c.screen = Screen.LiveRound(r.index) },
                    border = if (isActive) Forest else Hairline,
                    background = if (isActive) Forest.copy(alpha = 0.06f) else CardBg,
                    padding = 12.dp
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.circuit.flag, fontSize = 24.sp)
                        HSpace(10.dp)
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Mono("%02d".format(r.number), size = 11, color = InkSoft)
                                HSpace(6.dp)
                                Text(r.circuit.gpName, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Ink)
                                if (isActive) { HSpace(6.dp); Tag("Live", color = Forest) }
                            }
                            Text("${r.circuit.circuitName} · ${r.dateLabel}", fontSize = 11.sp, color = InkSoft)
                            if (best != null) {
                                val parts = ArrayList<String>()
                                if (best.practiceBest > 0) parts.add("P ${HotLapSession.formatLap(best.practiceBest)}")
                                if (best.qualiBest > 0) parts.add("Q P${best.qualiPos}")
                                if (best.racePos > 0) parts.add("R P${best.racePos}")
                                if (parts.isNotEmpty()) {
                                    Text(parts.joinToString(" · "), fontSize = 11.sp, color = Forest, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                        Text("›", fontSize = 22.sp, color = InkSoft)
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
fun LiveRoundScreen(c: GameController, roundIdx: Int) {
    val round = GameData.rounds.getOrNull(roundIdx) ?: return
    val circuit = round.circuit
    val team = GameData.teamById[c.liveTeamId] ?: GameData.teams[0]
    val best = c.liveBests[roundIdx]

    Column(
        Modifier.fillMaxSize().background(Cream).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
    ) {
        TopBar(
            title = circuit.gpName,
            subtitle = "${circuit.circuitName} · ${round.dateLabel}",
            onBack = { c.back() },
            trailing = {
                GhostButton("⚙") { c.showControlsSettings = true }
            }
        )
        SoftCard(Modifier.fillMaxWidth(), padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(Color(team.color)))
                HSpace(8.dp)
                Column(Modifier.weight(1f)) {
                    Label("One-off events", size = 9)
                    Text("Driving for ${team.name}", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Ink)
                }
                GhostButton("Change car") { c.openLiveTeamSelect(roundIdx) }
            }
        }
        VSpace(12.dp)
        LiveEventCard(
            title = "Practice",
            subtitle = "3 flying hot laps",
            status = if (best != null && best.practiceBest > 0) "Best lap ${HotLapSession.formatLap(best.practiceBest)}" else "No lap set yet",
            button = "Start practice",
            tag = "3 hot laps",
            primary = true
        ) { c.startLiveSession(SessionMode.PRACTICE, roundIdx) }
        VSpace(12.dp)
        LiveEventCard(
            title = "Qualifying",
            subtitle = "Best of 3 hot laps",
            status = if (best != null && best.qualiBest > 0) "${HotLapSession.formatLap(best.qualiBest)} · P${best.qualiPos} on the grid" else "No time set yet",
            button = "Start qualifying",
            tag = "3 attempts",
            primary = false
        ) { c.startLiveSession(SessionMode.QUALIFYING, roundIdx) }
        VSpace(12.dp)
        LiveEventCard(
            title = "Race",
            subtitle = "3 laps · grid from your qualifying (or auto-quali)",
            status = if (best != null && best.racePos > 0) "Finished P${best.racePos}" + (if (best.raceBestLap > 0) " · best ${HotLapSession.formatLap(best.raceBestLap)}" else "") else "Not raced yet",
            button = "Start race",
            tag = "3 laps",
            primary = true
        ) { c.startLiveSession(SessionMode.RACE, roundIdx) }
        VSpace(14.dp)
        Text(
            "Live Season events are standalone: no development points, cost cap or championship. Your best results are saved per round.",
            fontSize = 12.sp, color = InkSoft, lineHeight = 17.sp
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun LiveEventCard(
    title: String, subtitle: String, status: String, button: String, tag: String, primary: Boolean, onClick: () -> Unit
) {
    SoftCard(Modifier.fillMaxWidth(), padding = 16.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Ink)
                    Text(subtitle, fontSize = 12.sp, color = InkSoft)
                }
                Tag(tag, color = if (primary) Forest else InkSoft)
            }
            VSpace(8.dp)
            Text(status, fontSize = 13.sp, color = Ink, fontWeight = FontWeight.Medium)
            VSpace(10.dp)
            if (primary) {
                PrimaryButton(button, modifier = Modifier.fillMaxWidth(), onClick = onClick)
            } else {
                GhostButton(button, modifier = Modifier.fillMaxWidth(), onClick = onClick)
            }
        }
    }
}
