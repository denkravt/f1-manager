package com.justan.f1manager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.justan.f1manager.sim.HotLapSession
import com.justan.f1manager.sim.SessionMode

@Composable
fun ResultScreen(c: GameController, data: SessionResultData, spec: SessionSpec) {
    val teamColor = Color(GameDataColor(spec.teamId))
    val modeLabel = when (data.mode) {
        SessionMode.PRACTICE -> "Practice"
        SessionMode.QUALIFYING -> "Qualifying"
        SessionMode.RACE -> "Race"
    }
    val classTitle = when (data.mode) {
        SessionMode.PRACTICE -> "Practice times"
        SessionMode.QUALIFYING -> "Qualifying classification"
        SessionMode.RACE -> "Race classification"
    }
    Column(
        Modifier.fillMaxSize().background(Cream).statusBarsPadding().navigationBarsPadding()
    ) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
        ) {
            VSpace(10.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(RoundedCornerShape(4.dp)).background(teamColor).padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text(
                        (if (data.live) "LIVE · " else "") + modeLabel.uppercase(),
                        fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White, letterSpacing = 1.sp
                    )
                }
                HSpace(8.dp)
                Text("${data.circuit.flag} ${data.circuit.gpName}", fontSize = 12.sp, color = InkSoft)
                Spacer(Modifier.weight(1f))
                if (data.live && data.liveImproved) Tag("New best ✓", color = Forest)
            }
            VSpace(10.dp)
            SerifTitle(data.headline, size = 32)
            Text(data.subline, fontSize = 13.sp, color = InkSoft, lineHeight = 18.sp)
            VSpace(14.dp)

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (data.live) {
                    StatChip("Laps driven", "${data.laps.size}")
                } else {
                    StatChip("Dev points", "+${data.devPointsEarned}", valueColor = Forest)
                }
                if (data.mode == SessionMode.RACE) {
                    if (!data.live) StatChip("Championship pts", "+${data.pointsGained}", valueColor = if (data.pointsGained > 0) Forest else Ink)
                    StatChip("Overtakes", "${data.overtakes}")
                    StatChip("Grid", "P${data.gridPos}")
                    if (data.racePenalty > 0) StatChip("Time penalty", "+%.1fs".format(data.racePenalty), valueColor = Wine)
                }
                if (data.mode == SessionMode.QUALIFYING) StatChip("Grid slot", "P${data.playerPos}")
                StatChip("Best lap", if (data.bestLap > 0) HotLapSession.formatLap(data.bestLap) else "—")
                StatChip("Off-tracks", "${data.offTracks}", valueColor = if (data.offTracks >= 3) Wine else Ink)
                StatChip("Lock-ups", "${data.lockups}")
                if (!data.live && data.crashCostM > 0.0) {
                    StatChip("Crash repairs", "−\$%.2fM".format(data.crashCostM), valueColor = Wine)
                }
            }
            if (data.crashed || data.crashCostM > 0.0) {
                VSpace(10.dp)
                val dmgNote = if (!data.live && data.crashCostM > 0.0) " · −\$%.2fM cost-cap repairs".format(data.crashCostM) else ""
                Tag(
                    (if (data.mode == SessionMode.RACE && data.crashed) "Crashed out — DNF"
                    else if (data.crashed) "Crashed — session ended early"
                    else "Crash damage repaired") + dmgNote,
                    color = Wine
                )
            }

            SectionHeader(classTitle)
            SoftCard(Modifier.fillMaxWidth(), padding = 8.dp) {
                Column {
                    data.rows.forEachIndexed { index, row ->
                        if (index > 0) DividerLine(Modifier.padding(horizontal = 6.dp))
                        ResultRowView(row)
                    }
                }
            }

            if (data.laps.isNotEmpty()) {
                SectionHeader(if (data.mode == SessionMode.RACE) "Your race laps" else "Your laps")
                SoftCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                    Column {
                        data.laps.forEachIndexed { i, lap ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Label(if (data.mode == SessionMode.RACE) "Lap ${i + 1}" else "Lap ${i + 1}", size = 10)
                                Spacer(Modifier.weight(1f))
                                if (lap.penalty > 0) {
                                    Text("+%.1fs penalty".format(lap.penalty), fontSize = 11.sp, color = Wine)
                                    HSpace(8.dp)
                                }
                                if (lap.lockups > 0) {
                                    Text("${lap.lockups} lock-up" + (if (lap.lockups > 1) "s" else ""), fontSize = 11.sp, color = Amber)
                                    HSpace(8.dp)
                                }
                                Mono(HotLapSession.formatLap(lap.time), size = 13, weight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        DividerLine()
        Column(Modifier.background(CardBg).padding(16.dp)) {
            PrimaryButton("Continue", modifier = Modifier.fillMaxWidth()) { c.dismissResult(spec) }
        }
    }
}

private fun GameDataColor(teamId: String): Long =
    com.justan.f1manager.data.GameData.teamById[teamId]?.color ?: 0xFF1F5A3D

@Composable
private fun ResultRowView(row: ResultRow) {
    val team = com.justan.f1manager.data.GameData.teamById[row.teamId]
    val color = Color(team?.color ?: 0xFF1F5A3D)
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (row.isPlayer) Forest.copy(alpha = 0.10f) else Color.Transparent)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Mono("%2d".format(row.pos), size = 12, color = InkSoft, modifier = Modifier.width(28.dp))
        TeamBar(color, height = 22.dp)
        HSpace(8.dp)
        Text(
            com.justan.f1manager.data.GameData.driverCode(row.driverId),
            fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 13.sp,
            color = if (row.isPlayer) Forest else Ink, modifier = Modifier.width(42.dp)
        )
        Text(
            com.justan.f1manager.data.GameData.driverName(row.driverId),
            fontSize = 13.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        HSpace(6.dp)
        Column(horizontalAlignment = Alignment.End) {
            Mono(row.primary, size = 13, weight = FontWeight.Bold, color = if (row.isPlayer) Forest else Ink)
            Text(row.secondary, fontSize = 10.sp, color = InkSoft)
        }
    }
}
