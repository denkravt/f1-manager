package com.justan.f1manager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.justan.f1manager.data.CareerState
import com.justan.f1manager.data.GameData
import com.justan.f1manager.data.LogisticsOrder
import com.justan.f1manager.data.Upgrade
import com.justan.f1manager.data.UpgradeCat
import com.justan.f1manager.sim.CareerSim
import com.justan.f1manager.sim.HotLapSession
import com.justan.f1manager.sim.SessionMode

@Composable
fun MainScreen(c: GameController) {
    val state = c.career ?: return
    val refresh = c.refreshTick
    Column(
        Modifier.fillMaxSize().background(Cream).statusBarsPadding().navigationBarsPadding()
    ) {
        Box(Modifier.weight(1f)) {
            when (c.tab) {
                0 -> HomeTab(c, state)
                1 -> UpgradesTab(c, state)
                2 -> LogisticsTab(c, state)
                else -> StandingsTab(state)
            }
        }
        BottomNav(c)
    }
}

@Composable
private fun BottomNav(c: GameController) {
    Column {
        DividerLine()
        Row(
            Modifier.fillMaxWidth().background(CardBg).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            val items = listOf("⌂" to "Home", "◆" to "Upgrades", "✈" to "Logistics", "★" to "Standings")
            items.forEachIndexed { i, (icon, label) ->
                val active = c.tab == i
                Column(
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { c.tab = i }.padding(horizontal = 18.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(icon, fontSize = 20.sp, color = if (active) Forest else InkSoft, fontWeight = FontWeight.Bold)
                    Text(label, fontSize = 10.sp, color = if (active) Forest else InkSoft, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
private fun CareerHeader(c: GameController, s: CareerState, title: String, subtitle: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(6.dp).height(40.dp).clip(RoundedCornerShape(3.dp)).background(Color(s.team.color)))
        HSpace(12.dp)
        Column(Modifier.weight(1f)) {
            SerifTitle(title, size = 21)
            Text(subtitle, fontSize = 12.sp, color = InkSoft)
        }
        Box(
            Modifier.clip(RoundedCornerShape(10.dp)).background(CreamDark).clickable { c.showControlsSettings = true }.padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Label("⚙", color = Ink, size = 12)
        }
        HSpace(6.dp)
        Box(
            Modifier.clip(RoundedCornerShape(10.dp)).background(CreamDark).clickable { c.back() }.padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Label("Menu", color = Ink, size = 10)
        }
    }
}

// ====================================================================== HOME

@Composable
private fun HomeTab(c: GameController, s: CareerState) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
    ) {
        if (s.seasonOver) {
            CareerHeader(c, s, s.team.name, "${s.seasonYear} season · complete")
            SeasonSummaryCard(c, s)
            Spacer(Modifier.height(24.dp))
            return@Column
        }
        val round = GameData.rounds[s.round]
        val circuit = round.circuit
        CareerHeader(c, s, s.team.name, "Round ${round.number} of 23 · ${s.seasonYear} · with ${s.teammate.name}")

        // Next Grand Prix
        SoftCard(Modifier.fillMaxWidth(), padding = 18.dp) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Next Grand Prix", color = Forest)
                    Spacer(Modifier.weight(1f))
                    if (circuit.sprint) Tag("Sprint weekend") else Tag("Round ${round.number}", color = InkSoft)
                }
                VSpace(6.dp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(circuit.flag, fontSize = 34.sp)
                    HSpace(12.dp)
                    Column {
                        SerifTitle(circuit.gpName, size = 24)
                        Text("${circuit.circuitName} · ${circuit.city} · ${round.dateLabel}", fontSize = 12.sp, color = InkSoft)
                    }
                }
                VSpace(12.dp)
                StatRow {
                    StatCell("Circuit length", "%.3f km".format(circuit.lengthKm))
                    StatCell("Laps in game", "5")
                    StatCell("Your grid", if (s.qualiDone) "P${s.gridPos}" else "—")
                }
                VSpace(14.dp)
                NextStepBlock(c, s)
                VSpace(10.dp)
                Text(
                    "View full 2026 calendar →",
                    fontSize = 12.sp, color = Forest, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { c.openCalendar() }.padding(vertical = 2.dp)
                )
            }
        }

        SectionHeader("Finances")
        FinancesCard(s)

        SectionHeader("Race weekend")
        WeekendCard(c, s)

        SectionHeader("Championship")
        val standings = CareerSim.driverStandings(s)
        SoftCard(Modifier.fillMaxWidth(), onClick = { c.tab = 3 }, padding = 12.dp) {
            Column {
                val yourPos = standings.indexOfFirst { it.first == GameData.PLAYER_ID } + 1
                val yourPts = s.driverPoints[GameData.PLAYER_ID] ?: 0
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label("Drivers' championship", color = Ink)
                    Spacer(Modifier.weight(1f))
                    Mono("You: P$yourPos · $yourPts pts", size = 12, color = Forest, weight = FontWeight.Bold)
                }
                VSpace(4.dp)
                standings.take(3).forEachIndexed { i, (id, pts) ->
                    StandingsRow(i + 1, id, pts, s.teamId, compact = true)
                }
            }
        }

        if (s.news.isNotEmpty()) {
            SectionHeader("Paddock wire")
            SoftCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                Column {
                    s.news.take(5).forEachIndexed { i, n ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            Dot(Forest, 6.dp, Modifier.padding(top = 5.dp))
                            HSpace(8.dp)
                            Text(n, fontSize = 12.sp, color = Ink, lineHeight = 17.sp)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SeasonSummaryCard(c: GameController, s: CareerState) {
    val driverChamp = CareerSim.driverStandings(s).firstOrNull()
    val teamChamp = CareerSim.teamStandings(s).firstOrNull()
    val yourPos = CareerSim.driverStandings(s).indexOfFirst { it.first == GameData.PLAYER_ID } + 1
    SoftCard(Modifier.fillMaxWidth(), padding = 18.dp) {
        Column {
            Label("Season complete", color = Forest)
            VSpace(6.dp)
            SerifTitle("${s.seasonYear} World Championship", size = 26)
            VSpace(12.dp)
            if (driverChamp != null) {
                DriverLine(driverChamp.first, driverChamp.second, s.teamId)
            }
            if (teamChamp != null) {
                VSpace(8.dp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(Color(GameData.teamById[teamChamp.first]!!.color)))
                    HSpace(10.dp)
                    Column(Modifier.weight(1f)) {
                        Text(GameData.teamById[teamChamp.first]!!.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Ink)
                        Text("Constructors' champion", fontSize = 11.sp, color = InkSoft)
                    }
                    Mono("${teamChamp.second} pts", size = 13, weight = FontWeight.Bold)
                }
            }
            VSpace(14.dp)
            DividerLine()
            VSpace(12.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label("Your season")
                    Text("P$yourPos in the drivers' standings · ${s.driverPoints[GameData.PLAYER_ID] ?: 0} pts", fontSize = 13.sp, color = Ink)
                }
                Mono("${s.results.size} races", size = 12, color = InkSoft)
            }
            VSpace(16.dp)
            PrimaryButton("Start ${s.seasonYear + 1} season", modifier = Modifier.fillMaxWidth()) { c.startNextSeason() }
            VSpace(6.dp)
            Text("New season resets upgrades, budgets and standings. You stay with ${s.team.name}.", fontSize = 11.sp, color = InkSoft)
        }
    }
}

@Composable
private fun NextStepBlock(c: GameController, s: CareerState) {
    val order = s.orderFor(s.round)
    Column(Modifier.fillMaxWidth()) {
        Label("Your next step", color = Ink, size = 10)
        VSpace(6.dp)
        when {
            order == null -> {
                Text(
                    "Set the team's transport and travel for ${GameData.rounds[s.round].circuit.city}, then the weekend opens up.",
                    fontSize = 12.sp, color = InkSoft, lineHeight = 17.sp
                )
                VSpace(8.dp)
                PrimaryButton("Arrange logistics →", modifier = Modifier.fillMaxWidth()) { c.tab = 2 }
            }
            !s.qualiDone && !s.practiceDone -> {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Start practice", modifier = Modifier.weight(1f)) {
                        c.startCareerSession(SessionMode.PRACTICE)
                    }
                    GhostButton("Skip to qualifying", modifier = Modifier.weight(1f), height = 52.dp) {
                        c.startCareerSession(SessionMode.QUALIFYING)
                    }
                }
                VSpace(4.dp)
                Text(
                    "Practice is optional (3 hot laps, 1 dev point per lap). Qualifying is next either way.",
                    fontSize = 11.sp, color = InkSoft
                )
            }
            !s.qualiDone -> {
                Text(
                    "Practice done (best ${HotLapSession.formatLap(s.practiceBest)}, +${s.practiceLapsDone} pts). Best of 3 hot laps sets your grid.",
                    fontSize = 12.sp, color = InkSoft, lineHeight = 17.sp
                )
                VSpace(8.dp)
                PrimaryButton("Start qualifying", modifier = Modifier.fillMaxWidth()) {
                    c.startCareerSession(SessionMode.QUALIFYING)
                }
            }
            else -> {
                Text(
                    "You start P${s.gridPos}. Three laps, points for the top 10.",
                    fontSize = 12.sp, color = InkSoft
                )
                VSpace(8.dp)
                PrimaryButton("Start race", modifier = Modifier.fillMaxWidth()) {
                    c.startCareerSession(SessionMode.RACE)
                }
            }
        }
    }
}

@Composable
private fun FinancesCard(s: CareerState) {
    SoftCard(Modifier.fillMaxWidth(), padding = 16.dp) {
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                Label("Cost cap 2026")
                Spacer(Modifier.weight(1f))
                Mono("${money(s.costCapSpent)} / ${money(GameData.COST_CAP_M)}", size = 13, weight = FontWeight.Bold)
            }
            VSpace(6.dp)
            Meter(
                (s.costCapSpent / GameData.COST_CAP_M).toFloat(),
                color = if (s.costCapSpent / GameData.COST_CAP_M > 0.97) Wine else Forest
            )
            VSpace(8.dp)
            StatRow {
                StatCell("Spent", money(s.costCapSpent))
                StatCell("Ops reserved", money(s.remainingOpsCost()))
                StatCell("Dev room", money(s.devBudgetAvailable()), valueColor = if (s.devBudgetAvailable() <= 0) Wine else Forest)
            }
            if (s.crashDamageSpent > 0.0) {
                VSpace(6.dp)
                Text(
                    "Includes ${money(s.crashDamageSpent)} in crash repair parts charged to the cost cap",
                    fontSize = 11.sp, color = Wine, fontWeight = FontWeight.SemiBold
                )
            }
            VSpace(12.dp)
            Row(verticalAlignment = Alignment.Bottom) {
                Label("Logistics · outside cap")
                Spacer(Modifier.weight(1f))
                Mono("${money(s.logisticsSpent)} / ${money(s.logisticsBudget())}", size = 13, weight = FontWeight.Bold)
            }
            VSpace(6.dp)
            Meter((s.logisticsSpent / s.logisticsBudget()).toFloat(), color = Amber)
            VSpace(8.dp)
            StatRow {
                StatCell("Logistics left", money(s.logisticsRemaining()), valueColor = if (s.logisticsRemaining() < 0) Wine else Ink)
                StatCell("Staff fatigue", "${s.fatigue}", valueColor = fatigueColor(s.fatigue))
                StatCell("Pace effect", if (CareerSim.fatiguePenalty(s) == 0.0) "None" else "+%.3fs".format(CareerSim.fatiguePenalty(s)))
            }
        }
    }
}

private fun fatigueColor(f: Int): Color = if (f <= 3) Forest else if (f <= 7) Amber else Wine

@Composable
private fun WeekendCard(c: GameController, s: CareerState) {
    val order = s.orderFor(s.round)
    SoftCard(Modifier.fillMaxWidth(), padding = 16.dp) {
        Column {
            if (order == null) {
                Text("Arrange freight, flights and hotels before the weekend starts.", fontSize = 13.sp, color = InkSoft)
                VSpace(12.dp)
                PrimaryButton("Arrange logistics →", modifier = Modifier.fillMaxWidth()) { c.tab = 2 }
            } else {
                Text(
                    "${GameData.freightOptions.first { it.id == order.freightId }.name} · ${CareerSim.travelOption(order.travelId).name} · ${CareerSim.hotelOption(order.hotelId).name}",
                    fontSize = 12.sp, color = InkSoft
                )
                VSpace(8.dp)
                SessionRow(
                    title = "Practice",
                    subtitle = "Optional · 3 hot laps · 1 dev pt per lap",
                    status = if (s.practiceDone) "Best ${HotLapSession.formatLap(s.practiceBest)} · ${s.practiceLapsDone} laps · +${s.practiceLapsDone} pts" else "Not run",
                    buttonText = if (s.practiceDone) "Done ✓" else "Start",
                    enabled = !s.practiceDone,
                    primary = !s.practiceDone,
                    onClick = { c.startCareerSession(SessionMode.PRACTICE) }
                )
                DividerLine()
                SessionRow(
                    title = "Qualifying",
                    subtitle = "Best of 3 hot laps · 1 dev pt per lap",
                    status = if (s.qualiDone) "P${s.gridPos} · ${if (s.qualiBest > 0) HotLapSession.formatLap(s.qualiBest) else "no time"}" else "Not run",
                    buttonText = if (s.qualiDone) "Done ✓" else "Start",
                    enabled = !s.qualiDone,
                    primary = !s.qualiDone,
                    onClick = { c.startCareerSession(SessionMode.QUALIFYING) }
                )
                DividerLine()
                SessionRow(
                    title = "Race",
                    subtitle = "3 laps · 1 dev pt per lap · top 10 score",
                    status = when {
                        s.raceDone -> "Finished P${s.gridPos}"
                        s.qualiDone -> "Grid P${s.gridPos} · ready"
                        else -> "Complete qualifying first"
                    },
                    buttonText = if (s.raceDone) "Done ✓" else "Start race",
                    enabled = s.qualiDone && !s.raceDone,
                    primary = true,
                    onClick = { c.startCareerSession(SessionMode.RACE) }
                )
                if (s.practiceDone || s.qualiDone) {
                    VSpace(6.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(Amber, 7.dp)
                        HSpace(6.dp)
                        Text("Weekend underway — logistics order is locked.", fontSize = 11.sp, color = InkSoft)
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionRow(
    title: String,
    subtitle: String,
    status: String,
    buttonText: String,
    enabled: Boolean,
    primary: Boolean,
    onClick: () -> Unit
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
            Text(subtitle, fontSize = 11.sp, color = InkSoft)
            VSpace(3.dp)
            Text(status, fontSize = 12.sp, color = if (status.startsWith("Best") || status.startsWith("P")) Forest else InkSoft, fontWeight = FontWeight.Medium)
        }
        HSpace(8.dp)
        if (primary && enabled) {
            PrimaryButton(buttonText, modifier = Modifier.width(104.dp), onClick = onClick)
        } else {
            GhostButton(buttonText, modifier = Modifier.width(104.dp), enabled = enabled, onClick = onClick)
        }
    }
}

// ====================================================================== UPGRADES

@Composable
private fun UpgradesTab(c: GameController, s: CareerState) {
    var cat by remember { mutableStateOf(UpgradeCat.AERO) }
    var msg by remember { mutableStateOf<String?>(null) }
    var version by remember { mutableIntStateOf(0) }
    // read version so mutations re-render
    val unused = version

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        CareerHeader(c, s, "Car development", "Spend dev points and cost-cap room on upgrades")
        SoftCard(Modifier.fillMaxWidth(), padding = 16.dp) {
            Column {
                StatRow {
                    StatCell("Dev points", "${s.devPoints}", valueColor = Forest)
                    StatCell("Dev budget room", money(s.devBudgetAvailable()), valueColor = if (s.devBudgetAvailable() <= 0) Wine else Forest)
                    StatCell("Installed", "${s.upgrades.size}/24")
                }
                VSpace(12.dp)
                val rating = CareerSim.carRating(s)
                RatingBar("Power", rating.first, "⚡")
                RatingBar("Aerodynamics", rating.second, "◈")
                RatingBar("Efficiency", rating.third, "◎")
                VSpace(8.dp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Season gain so far", size = 10)
                    Spacer(Modifier.weight(1f))
                    Mono(
                        if (s.playerUpgradeGain() > 0) "−%.3fs/lap".format(s.playerUpgradeGain()) else "0.000s/lap",
                        size = 13, color = Forest, weight = FontWeight.Bold
                    )
                }
                if (s.crashDamageSpent > 0.0) {
                    VSpace(6.dp)
                    Text(
                        "Crash repairs so far: ${money(s.crashDamageSpent)} deducted from upgrade room",
                        fontSize = 11.sp, color = Wine
                    )
                }
            }
        }
        VSpace(12.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UpgradeCat.values().forEach { k ->
                val active = cat == k
                val shape = RoundedCornerShape(14.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(if (active) Forest else CardBg)
                        .border(1.dp, if (active) Forest else Hairline, shape)
                        .clickable { cat = k; msg = null }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        k.short,
                        color = if (active) Color(0xFFFFFBF2) else Ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        if (msg != null) {
            VSpace(8.dp)
            Text(msg!!, fontSize = 12.sp, color = if (msg!!.startsWith("Installed")) Forest else Wine, fontWeight = FontWeight.Medium)
        }
        VSpace(6.dp)
        GameData.upgrades.filter { it.cat == cat }.forEach { u ->
            val installed = s.upgrades.contains(u.id)
            val err = if (installed) null else CareerSim.canBuyUpgrade(s, u)
            SoftCard(Modifier.fillMaxWidth().padding(vertical = 5.dp), padding = 14.dp) {
                Column {
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(Forest.copy(alpha = 0.10f)),
                            contentAlignment = Alignment.Center
                        ) { Text(cat.icon, fontSize = 19.sp, color = Forest) }
                        HSpace(12.dp)
                        Column(Modifier.weight(1f)) {
                            Text(u.name, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Ink)
                            Text(u.desc, fontSize = 12.sp, color = InkSoft, lineHeight = 16.sp)
                        }
                    }
                    VSpace(10.dp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Tag(u.gainLabel, color = Forest)
                        HSpace(6.dp)
                        Mono("${u.pts} pts · ${money(u.costM)}", size = 11, color = InkSoft)
                        Spacer(Modifier.weight(1f))
                        when {
                            installed -> Tag("Installed ✓", color = Forest)
                            else -> PrimaryButton(
                                "Install",
                                modifier = Modifier.width(96.dp),
                                enabled = err == null,
                                onClick = {
                                    val e = CareerSim.buyUpgrade(s, u)
                                    if (e == null) {
                                        c.persistCareer(); version++; msg = "Installed ${u.name} · −%.3fs/lap".format(u.gainSec)
                                    } else msg = e
                                }
                            )
                        }
                    }
                    if (err != null && !installed) {
                        VSpace(4.dp)
                        Text(err, fontSize = 11.sp, color = Wine)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun RatingBar(label: String, value: Int, icon: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(icon, fontSize = 12.sp, color = Forest, modifier = Modifier.width(20.dp))
        Text(label, fontSize = 12.sp, color = Ink, modifier = Modifier.width(96.dp))
        Box(Modifier.weight(1f)) { Meter(value / 100f, color = Forest) }
        HSpace(8.dp)
        Mono("$value", size = 11, color = InkSoft, modifier = Modifier.width(24.dp))
    }
}

// ====================================================================== LOGISTICS

@Composable
private fun LogisticsTab(c: GameController, s: CareerState) {
    if (s.seasonOver || s.round >= GameData.rounds.size) {
        Column(Modifier.fillMaxSize()) {
            CareerHeader(c, s, "Logistics", "Season complete")
            EmptyHint("No more races this season. Start a new season from the Home tab.", Modifier.fillMaxWidth())
        }
        return
    }
    val roundIdx = s.round
    val round = GameData.rounds[roundIdx]
    val circuit = round.circuit
    val existing = s.orderFor(roundIdx)
    val locked = s.practiceDone || s.qualiDone || s.raceDone
    val freightAvail = GameData.freightOptionsFor(roundIdx)
    var freightId by remember(roundIdx) {
        mutableStateOf(existing?.freightId ?: (freightAvail.firstOrNull { it.second == null }?.first?.id ?: "air"))
    }
    var travelId by remember(roundIdx) { mutableStateOf(existing?.travelId ?: "premium") }
    var hotelId by remember(roundIdx) { mutableStateOf(existing?.hotelId ?: "4star") }
    var message by remember(roundIdx) { mutableStateOf<String?>(null) }
    var editing by remember(roundIdx) { mutableStateOf(existing == null) }
    var version by remember { mutableIntStateOf(0) }
    val unused = version

    val total = CareerSim.orderCost(roundIdx, freightId, travelId, hotelId)
    val oldCost = existing?.costM ?: 0.0
    val remainingAfter = s.logisticsRemaining() + oldCost - total
    val showSummary = existing != null && !locked && !editing

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            CareerHeader(
                c, s, "Logistics",
                "Round ${round.number} · ${circuit.gpName} · ${round.dateLabel}"
            )
            SoftCard(Modifier.fillMaxWidth(), padding = 16.dp) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(circuit.flag, fontSize = 26.sp)
                        HSpace(10.dp)
                        Column(Modifier.weight(1f)) {
                            Text("Base → ${circuit.city}", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Ink)
                            Text(
                                (if (circuit.flyaway) "Flyaway round" else "European round") +
                                        " · ${GameData.gapDaysBefore(roundIdx)} days since the previous race",
                                fontSize = 12.sp, color = InkSoft
                            )
                        }
                    }
                    VSpace(12.dp)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Label("Logistics spent · season")
                        Spacer(Modifier.weight(1f))
                        Mono("${money(s.logisticsSpent)} / ${money(s.logisticsBudget())}", size = 12, weight = FontWeight.Bold)
                    }
                    VSpace(6.dp)
                    Meter((s.logisticsSpent / s.logisticsBudget()).toFloat(), color = Amber)
                    VSpace(6.dp)
                    Text(
                        "Outside the cost cap, like the real travel & hospitality exemption. Remaining ${money(s.logisticsRemaining())}.",
                        fontSize = 11.sp, color = InkSoft
                    )
                    if (locked) {
                        VSpace(8.dp)
                        Tag("Weekend underway · order locked", color = Wine)
                    }
                }
            }

            if (showSummary) {
                ConfirmedOrderCard(existing!!)
            } else {
            SectionHeader("Freight · the cars and garage")
            freightAvail.forEach { (f, reason) ->
                val selected = freightId == f.id
                val cost = GameData.freightCostFor(roundIdx, f.id)
                LogiOption(
                    icon = f.icon, title = f.name, desc = f.desc, cost = money(cost),
                    selected = selected, enabled = !locked && reason == null,
                    badge = reason
                ) { freightId = f.id; message = null }
            }

            SectionHeader("Staff travel")
            GameData.travelOptions.forEach { t ->
                val selected = travelId == t.id
                LogiOption(
                    icon = t.icon, title = t.name, desc = t.desc, cost = money(t.costM),
                    selected = selected, enabled = !locked,
                    badge = when { t.fatigue > 0 -> "Fatigue +${t.fatigue}"; t.fatigue < 0 -> "Fatigue ${t.fatigue}"; else -> "Neutral" },
                    badgeColor = when { t.fatigue > 0 -> Amber; t.fatigue < 0 -> Forest; else -> InkSoft }
                ) { travelId = t.id; message = null }
            }

            SectionHeader("Hotel")
            GameData.hotelOptions.forEach { h ->
                val selected = hotelId == h.id
                LogiOption(
                    icon = h.icon, title = h.name, desc = h.desc, cost = money(h.costM),
                    selected = selected, enabled = !locked,
                    badge = when { h.fatigue > 0 -> "Fatigue +${h.fatigue}"; h.fatigue < 0 -> "Fatigue ${h.fatigue}"; else -> "Neutral" },
                    badgeColor = when { h.fatigue > 0 -> Amber; h.fatigue < 0 -> Forest; else -> InkSoft }
                ) { hotelId = h.id; message = null }
            }

            // projected fatigue
            val delta = CareerSim.travelOption(travelId).fatigue + CareerSim.hotelOption(hotelId).fatigue
            val projected = if (existing == null) {
                (kotlin.math.floor(s.fatigue * 0.5).toInt() + delta).coerceIn(-4, 12)
            } else {
                val oldDelta = CareerSim.travelOption(existing.travelId).fatigue + CareerSim.hotelOption(existing.hotelId).fatigue
                (s.fatigue - oldDelta + delta).coerceIn(-4, 12)
            }
            val projectedPenalty = if (projected <= 3) 0.0 else minOf(0.15, (projected - 3) * 0.025)
            VSpace(14.dp)
            SoftCard(Modifier.fillMaxWidth(), padding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label("Projected staff fatigue")
                        Text("${if (projected < 0) "" else ""}$projected · pace effect ${if (projectedPenalty == 0.0) "none" else "+%.3fs/lap".format(projectedPenalty)}", fontSize = 13.sp, color = Ink)
                    }
                    Text(
                        when { projected <= 1 -> "Fresh"; projected <= 3 -> "OK"; projected <= 7 -> "Tired"; else -> "Exhausted" },
                        fontWeight = FontWeight.Bold, fontSize = 14.sp, color = fatigueColor(projected)
                    )
                }
            }
            if (message != null) {
                VSpace(10.dp)
                Text(message!!, fontSize = 12.sp, color = if (message!!.contains("confirmed")) Forest else Wine, fontWeight = FontWeight.Medium)
            }
            } // end editing branch
            Spacer(Modifier.height(16.dp))
        }
        // sticky footer
        Column(Modifier.background(CardBg).padding(horizontal = 16.dp, vertical = 12.dp)) {
            DividerLine()
            VSpace(10.dp)
            when {
                showSummary -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Label("Logistics confirmed", color = Forest)
                            Mono("Order ${money(existing!!.costM)} · season left ${money(s.logisticsRemaining())}", size = 12, weight = FontWeight.Bold)
                        }
                        HSpace(10.dp)
                        Text(
                            "Change order",
                            fontSize = 12.sp, color = Forest, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { editing = true; message = null }.padding(horizontal = 4.dp, vertical = 8.dp)
                        )
                    }
                    VSpace(8.dp)
                    PrimaryButton("Go to race weekend →", modifier = Modifier.fillMaxWidth()) { c.tab = 0 }
                }
                locked -> {
                    Text("Weekend underway — the order is locked in.", fontSize = 12.sp, color = InkSoft)
                    VSpace(8.dp)
                    PrimaryButton("Go to race weekend →", modifier = Modifier.fillMaxWidth()) { c.tab = 0 }
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Label("This weekend's logistics")
                            Mono("${money(total)} · ${if (remainingAfter >= 0) "left ${money(remainingAfter)}" else "over by ${money(-remainingAfter)}"}", size = 12, color = if (remainingAfter >= 0) Ink else Wine, weight = FontWeight.Bold)
                        }
                        HSpace(10.dp)
                        PrimaryButton(
                            if (existing == null) "Confirm order" else "Update order",
                            modifier = Modifier.width(150.dp),
                            enabled = remainingAfter >= -1e-6,
                            onClick = {
                                val err = CareerSim.confirmLogistics(s, roundIdx, freightId, travelId, hotelId)
                                if (err == null) {
                                    c.persistCareer(); version++; editing = false; message = "Logistics confirmed ✓"
                                } else {
                                    message = err
                                }
                            }
                        )
                    }
                    if (existing != null) {
                        VSpace(4.dp)
                        Text(
                            "Cancel",
                            fontSize = 12.sp, color = InkSoft, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { editing = false; message = null }.padding(vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfirmedOrderCard(order: LogisticsOrder) {
    val freight = GameData.freightOptions.first { it.id == order.freightId }
    val travel = CareerSim.travelOption(order.travelId)
    val hotel = CareerSim.hotelOption(order.hotelId)
    val round = GameData.rounds.getOrNull(order.round)
    SoftCard(Modifier.fillMaxWidth(), padding = 16.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tag("Confirmed ✓", color = Forest)
                Spacer(Modifier.weight(1f))
                Mono(money(order.costM), size = 15, weight = FontWeight.Bold)
            }
            VSpace(10.dp)
            OrderLine(freight.icon, "Freight", freight.name, money(GameData.freightCostFor(order.round, order.freightId)))
            OrderLine(travel.icon, "Staff travel", travel.name, money(travel.costM))
            OrderLine(hotel.icon, "Hotel", hotel.name, money(hotel.costM))
            VSpace(8.dp)
            DividerLine()
            VSpace(10.dp)
            Text(
                "Order confirmed" + (if (round != null) " for the ${round.circuit.gpName}" else "") +
                        ". Next: run the race weekend — practice is optional, qualifying sets your grid, then the race. You can still change it until the weekend starts.",
                fontSize = 12.sp, color = InkSoft, lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun OrderLine(icon: String, label: String, value: String, cost: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(CreamDark),
            contentAlignment = Alignment.Center
        ) { Text(icon, fontSize = 16.sp) }
        HSpace(10.dp)
        Column(Modifier.weight(1f)) {
            Label(label, size = 9)
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        }
        Mono(cost, size = 12, color = InkSoft)
    }
}

@Composable
private fun LogiOption(
    icon: String, title: String, desc: String, cost: String,
    selected: Boolean, enabled: Boolean, badge: String? = null,
    badgeColor: Color = InkSoft, onClick: () -> Unit
) {
    val border = if (selected) Forest else Hairline
    val bg = if (selected) Forest.copy(alpha = 0.06f) else CardBg
    SoftCard(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        onClick = { if (enabled) onClick() },
        background = bg, border = border, padding = 12.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(CreamDark),
                contentAlignment = Alignment.Center
            ) {
                Text(icon, fontSize = 20.sp, color = if (enabled) Ink else InkSoft.copy(alpha = 0.45f))
            }
            HSpace(12.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = if (enabled) Ink else InkSoft)
                    if (badge != null) {
                        HSpace(8.dp)
                        Tag(badge, color = badgeColor)
                    }
                }
                Text(desc, fontSize = 12.sp, color = InkSoft, lineHeight = 16.sp)
            }
            HSpace(8.dp)
            Column(horizontalAlignment = Alignment.End) {
                Mono(cost, size = 14, color = if (selected) Forest else Ink, weight = FontWeight.Bold)
                VSpace(3.dp)
                Box(
                    Modifier.size(20.dp).clip(CircleShape)
                        .background(if (selected) Forest else Color.Transparent)
                        .then(Modifier.border(2.dp, if (selected) Forest else Hairline, CircleShape)),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) Text("✓", color = Color(0xFFFFFBF2), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ====================================================================== STANDINGS

@Composable
private fun StandingsTab(s: CareerState) {
    var mode by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SerifTitle("Championship", size = 24)
                Text("${s.seasonYear} season · after ${s.results.size} of 23 rounds", fontSize = 12.sp, color = InkSoft)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Drivers", mode == 0) { mode = 0 }
            Chip("Constructors", mode == 1) { mode = 1 }
        }
        VSpace(10.dp)
        if (mode == 0) {
            CareerSim.driverStandings(s).forEachIndexed { i, (id, pts) -> StandingsRow(i + 1, id, pts, s.teamId) }
        } else {
            CareerSim.teamStandings(s).forEachIndexed { i, (teamId, pts) ->
                val team = GameData.teamById[teamId]!!
                val isPlayerTeam = teamId == s.teamId
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(if (isPlayerTeam) Forest.copy(alpha = 0.07f) else Color.Transparent)
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Mono("%2d".format(i + 1), size = 13, color = InkSoft, modifier = Modifier.width(28.dp))
                    TeamBar(Color(team.color), height = 24.dp)
                    HSpace(10.dp)
                    Column(Modifier.weight(1f)) {
                        Text(team.name, fontWeight = if (isPlayerTeam) FontWeight.Bold else FontWeight.Medium, fontSize = 14.sp, color = Ink)
                        Text("${team.short} · ${team.powerUnit}", fontSize = 11.sp, color = InkSoft)
                    }
                    Mono("$pts", size = 15, color = Ink, weight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun StandingsRow(pos: Int, driverId: String, pts: Int, playerTeamId: String, compact: Boolean = false) {
    val teamId = GameData.driverTeam(driverId, playerTeamId)
    val team = GameData.teamById[teamId]!!
    val isPlayer = driverId == GameData.PLAYER_ID
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (isPlayer) Forest.copy(alpha = 0.08f) else Color.Transparent)
            .padding(horizontal = 8.dp, vertical = if (compact) 6.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Mono("%2d".format(pos), size = 13, color = InkSoft, modifier = Modifier.width(28.dp))
        TeamBar(Color(team.color), height = if (compact) 18.dp else 24.dp)
        HSpace(10.dp)
        Column(Modifier.weight(1f)) {
            Text(
                if (isPlayer) "You · ${team.short}" else GameData.driverName(driverId),
                fontWeight = if (isPlayer) FontWeight.Bold else FontWeight.Medium, fontSize = 14.sp, color = Ink
            )
            if (!compact) {
                Text(
                    GameData.driverCode(driverId) + " · " + team.name,
                    fontSize = 11.sp, color = InkSoft
                )
            }
        }
        Mono("$pts", size = 15, color = Ink, weight = FontWeight.Bold)
    }
}

@Composable
private fun DriverLine(driverId: String, pts: Int, playerTeamId: String) {
    val team = GameData.teamById[GameData.driverTeam(driverId, playerTeamId)]!!
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).background(Color(team.color)))
        HSpace(10.dp)
        Column(Modifier.weight(1f)) {
            Text(GameData.driverName(driverId) + " · World Champion", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Ink)
            Text(team.name, fontSize = 11.sp, color = InkSoft)
        }
        Mono("$pts pts", size = 13, weight = FontWeight.Bold)
    }
}
