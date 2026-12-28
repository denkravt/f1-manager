package com.justan.f1manager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.justan.f1manager.data.Driver
import com.justan.f1manager.data.GameData
import com.justan.f1manager.data.Team

@Composable
fun TeamSelectScreen(c: GameController) {
    var selectedTeamId by remember { mutableStateOf<String?>(null) }
    var selectedDriverId by remember { mutableStateOf<String?>(null) }
    val liveMode = c.teamSelectMode == TeamSelectMode.LIVE
    val selectedTeam = selectedTeamId?.let { GameData.teamById[it] }

    Column(
        Modifier
            .fillMaxSize()
            .background(Cream)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        TopBar(
            title = if (selectedTeam == null) (if (liveMode) "Live Season car" else "Choose your team") else selectedTeam.name,
            subtitle = if (selectedTeam == null) "2026 grid · 11 teams" else if (liveMode) "Pick the car for your one-off events" else "Pick your teammate",
            onBack = {
                if (selectedTeam != null) { selectedTeamId = null; selectedDriverId = null } else c.back()
            }
        )
        if (selectedTeam == null) {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(GameData.teams) { team ->
                    TeamPickCard(team) {
                        if (liveMode) {
                            c.confirmTeamSelection(team.id, team.driverIds[1])
                        } else {
                            selectedTeamId = team.id
                            selectedDriverId = team.driverIds[0]
                        }
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
            ) {
                VSpace(6.dp)
                SoftCard(Modifier.fillMaxWidth(), padding = 18.dp) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(8.dp).height(54.dp).clip(RoundedCornerShape(4.dp)).background(Color(selectedTeam.color)))
                            HSpace(14.dp)
                            Column(Modifier.weight(1f)) {
                                SerifTitle(selectedTeam.name, size = 22)
                                Text("${selectedTeam.short} · ${selectedTeam.powerUnit} power unit", fontSize = 12.sp, color = InkSoft)
                            }
                        }
                        VSpace(14.dp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatChip("2026 points", "${selectedTeam.points2026}")
                            StatChip(
                                "Pace vs. reference",
                                if (selectedTeam.paceDelta == 0.0) "Reference" else "+%.2fs/lap".format(selectedTeam.paceDelta)
                            )
                            StatChip("R&D packages", "${selectedTeam.npcUpgradeCount}")
                        }
                        VSpace(10.dp)
                        Text(
                            "Logistics budget: ${money(GameData.logisticsBudgetM(selectedTeam))} (outside the cost cap) · 2026 constructors' points: ${selectedTeam.points2026}.",
                            fontSize = 12.sp, color = InkSoft, lineHeight = 17.sp
                        )
                    }
                }
                if (liveMode) {
                    VSpace(16.dp)
                    PrimaryButton(
                        "Drive for ${selectedTeam.short} in Live Season",
                        modifier = Modifier.fillMaxWidth()
                    ) { c.confirmTeamSelection(selectedTeam.id, selectedTeam.driverIds[1]) }
                } else {
                    SectionHeader("Choose your teammate")
                    Text(
                        "You take the other seat. Your teammate's pace is real: the better they are, the harder your baseline is to beat.",
                        fontSize = 12.sp, color = InkSoft, lineHeight = 17.sp
                    )
                    VSpace(10.dp)
                    selectedTeam.driverIds.forEach { id ->
                        val d = GameData.driverById[id]!!
                        val active = selectedDriverId == id
                        SoftCard(
                            Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            onClick = { selectedDriverId = id },
                            border = if (active) Forest else Hairline,
                            background = if (active) Forest.copy(alpha = 0.07f) else CardBg
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(46.dp).clip(CircleShape).background(Color(selectedTeam.color).copy(alpha = 0.18f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Mono("${d.number}", size = 17, color = Ink, weight = FontWeight.Bold)
                                }
                                HSpace(12.dp)
                                Column(Modifier.weight(1f)) {
                                    Text(d.name, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
                                    Text("${d.country} · ${d.code}", fontSize = 12.sp, color = InkSoft)
                                    VSpace(6.dp)
                                    val rating = ((0.22 - d.delta) / 0.40 * 100.0).toInt().coerceIn(35, 99)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Label("Race pace", size = 9)
                                        HSpace(8.dp)
                                        Box(Modifier.weight(1f)) { Meter(rating / 100f, color = Forest) }
                                        HSpace(8.dp)
                                        Mono("$rating", size = 11, color = InkSoft)
                                    }
                                }
                                HSpace(8.dp)
                                Box(
                                    Modifier.size(22.dp).clip(CircleShape)
                                        .background(if (active) Forest else Color.Transparent)
                                        .border(2.dp, if (active) Forest else Hairline, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (active) Text("✓", color = Color(0xFFFFFBF2), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    VSpace(6.dp)
                    PrimaryButton(
                        "Sign for ${selectedTeam.name}",
                        modifier = Modifier.fillMaxWidth(),
                        enabled = selectedDriverId != null
                    ) { c.confirmTeamSelection(selectedTeam.id, selectedDriverId!!) }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun TeamPickCard(team: Team, onClick: () -> Unit) {
    SoftCard(Modifier.fillMaxWidth(), onClick = onClick, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TeamBar(Color(team.color), height = 46.dp)
            HSpace(12.dp)
            Column(Modifier.weight(1f)) {
                Text(team.name, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
                Text("${team.short} · ${team.powerUnit}", fontSize = 12.sp, color = InkSoft)
            }
            Column(horizontalAlignment = Alignment.End) {
                Mono("${team.points2026}", size = 15, color = Ink, weight = FontWeight.Bold)
                Label("2026 pts", size = 9)
                Text(
                    if (team.paceDelta == 0.0) "Reference" else "+%.2fs/lap".format(team.paceDelta),
                    fontSize = 11.sp, color = if (team.tier == 0) Forest else InkSoft
                )
            }
        }
    }
}
