package com.justan.f1manager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.justan.f1manager.data.GameData

@Composable
fun CalendarScreen(c: GameController) {
    val state = c.career
    Column(
        Modifier.fillMaxSize().background(Cream).statusBarsPadding().navigationBarsPadding()
    ) {
        TopBar(
            title = "2026 Calendar",
            subtitle = "${state?.results?.size ?: 0} of 23 rounds completed",
            onBack = { c.back() }
        )
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(GameData.rounds) { round ->
                val res = state?.results?.firstOrNull { it.round == round.index }
                val c2 = round.circuit
                SoftCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c2.flag, fontSize = 26.sp)
                        HSpace(10.dp)
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Mono("%02d".format(round.number), size = 11, color = InkSoft)
                                HSpace(6.dp)
                                Text(c2.gpName, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Ink)
                            }
                            Text("${c2.circuitName} · ${c2.city} · ${round.dateLabel}", fontSize = 11.sp, color = InkSoft)
                        }
                        if (c2.sprint) {
                            Tag("Sprint", color = Amber)
                            HSpace(8.dp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            if (res != null) {
                                Text(
                                    if (res.dnf) "DNF" else "P${res.playerPos}",
                                    fontWeight = FontWeight.Bold, fontSize = 14.sp,
                                    color = if (res.playerPos <= 3 && !res.dnf) Forest else Ink
                                )
                                Text("${GameData.driverCode(res.winnerId)} won", fontSize = 10.sp, color = InkSoft)
                            } else {
                                Text("—", fontSize = 16.sp, color = Hairline)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
