package com.justan.f1manager.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.justan.f1manager.data.GameData

@Composable
fun TitleScreen(c: GameController) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Cream)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
    ) {
        Spacer(Modifier.height(40.dp))
        Label("JUSTAN · 2026 SEASON", color = Forest)
        Spacer(Modifier.height(8.dp))
        SerifTitle("F1\nManager", size = 56)
        Spacer(Modifier.height(10.dp))
        Text(
            "Run the 2026 season at your own pace. One slider, one racing line, 23 Grands Prix.",
            fontSize = 14.sp, color = InkSoft, lineHeight = 20.sp
        )
        Spacer(Modifier.height(18.dp))
        // 2026 team colour stripe
        Row(
            modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))
        ) {
            GameData.teams.forEach { t ->
                Box(Modifier.weight(1f).fillMaxHeight().background(Color(t.color)))
            }
        }
        Spacer(Modifier.height(26.dp))

        val career = c.career
        if (career != null) {
            PrimaryButton(
                text = if (career.seasonOver) "Continue · ${career.team.short} · season complete"
                else "Continue · ${career.team.short} · Round ${career.round + 1}/23",
                modifier = Modifier.fillMaxWidth()
            ) { c.continueCareer() }
            Spacer(Modifier.height(10.dp))
            GhostButton("New career", modifier = Modifier.fillMaxWidth()) { c.newCareer() }
        } else {
            PrimaryButton("Start career", modifier = Modifier.fillMaxWidth()) { c.newCareer() }
        }
        Spacer(Modifier.height(10.dp))
        GhostButton("2026 Live Season · one-off events", modifier = Modifier.fillMaxWidth()) { c.openLiveRounds() }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostButton("How to play", modifier = Modifier.weight(1f)) { c.infoTab = 0; c.showInfo = true }
            GhostButton("Model & sources", modifier = Modifier.weight(1f)) { c.infoTab = 1; c.showInfo = true }
        }
        Spacer(Modifier.height(10.dp))
        GhostButton(
            "⚙ Slider: " + if (c.sliderHoldMode) "Stay at set speed" else "Jump back to 0",
            modifier = Modifier.fillMaxWidth()
        ) { c.showControlsSettings = true }
        Spacer(Modifier.height(26.dp))
        // season facts
        SoftCard(Modifier.fillMaxWidth(), padding = 14.dp) {
            Column {
                Label("Inside the 2026 season", color = Forest)
                VSpace(10.dp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Fact("11", "teams")
                    Fact("22", "drivers")
                    Fact("23", "rounds")
                    Fact("24", "upgrades")
                    Fact("$215M", "cost cap")
                }
                VSpace(10.dp)
                Text(
                    "Pick any seat, sign a teammate, set the logistics, bank development points one lap at a time and spend them under the real 2026 cost cap.",
                    fontSize = 12.sp, color = InkSoft, lineHeight = 17.sp
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "Fan-made game. Not affiliated with Formula 1, the FIA or any team. 2026 grid, calendar and financial rules researched from public sources.",
            fontSize = 11.sp, color = InkSoft, lineHeight = 15.sp
        )
        Spacer(Modifier.height(24.dp))
    }
    if (c.showInfo) InfoDialog(c)
}

@Composable
private fun Fact(value: String, label: String) {
    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        Mono(value, size = 16, color = Ink, weight = androidx.compose.ui.text.font.FontWeight.Bold)
        Text(label.uppercase(), fontSize = 9.sp, color = InkSoft, letterSpacing = 0.8.sp)
    }
}

@Composable
private fun InfoDialog(c: GameController) {
    var tab by remember { mutableIntStateOf(c.infoTab) }
    Dialog(onDismissRequest = { c.showInfo = false }) {
        Surface(shape = RoundedCornerShape(22.dp), color = CardBg) {
            Column(Modifier.padding(20.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("How to play", tab == 0) { tab = 0 }
                    Chip("Model & sources", tab == 1) { tab = 1 }
                }
                Spacer(Modifier.height(14.dp))
                Column(
                    Modifier.fillMaxWidth().height(430.dp).verticalScroll(rememberScrollState())
                ) {
                    if (tab == 0) HowToContent() else ModelContent()
                }
                Spacer(Modifier.height(14.dp))
                PrimaryButton("Close", modifier = Modifier.fillMaxWidth()) { c.showInfo = false }
            }
        }
    }
}

@Composable
private fun Para(title: String, body: String) {
    Text(title, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Ink)
    Spacer(Modifier.height(3.dp))
    Text(body, fontSize = 13.sp, color = InkSoft, lineHeight = 19.sp)
    Spacer(Modifier.height(13.dp))
}

@Composable
private fun HowToContent() {
    Para("The lap", "You drive one hot lap at a time. The car steers itself along the racing line — you only control the speed. Slide up anywhere on the screen to accelerate, slide down to brake. Use the ⚙ Controls setting to choose whether releasing your finger jumps the slider back to 0 (coast) or holds your set throttle/brake position.")
    Para("Speed vs. the corner", "Carry too much speed into a corner and the car runs wide off the ideal line, onto the grass and toward the barrier. Nothing pulls you back. Slow down enough and the car follows the line.")
    Para("Track limits", "Crossing the white line counts as going off track. In qualifying any off-track invalidates that lap. In the race every third off-track adds a 3.0 second penalty to your final race time — it can drop you behind a car that finished within 3 seconds of you. Track limits are not policed in practice. Hitting the barrier is a crash — a DNF in the race and a void lap in qualifying.")
    Para("Brake lock-ups", "Braking harder than 80% (the red part of the pedal) locks the wheels: braking and steering both get worse. Stay in the amber zone for maximum braking.")
    Para("Practice — optional, 3 hot laps", "Three continuous flying hot laps — you cross the line at speed, not from a standstill. If you spin, you can continue on a fresh flying lap for any remaining laps. Track limits are not policed, and every completed lap earns 1 development point.")
    Para("Qualifying — best of 3", "Three separate flying hot laps. Any track-limits breach voids the lap. Your best valid lap sets your grid position. Every completed lap earns 1 development point.")
    Para("Race — 3 laps", "Three consecutive laps from your qualifying position. Every completed lap earns 1 development point. Overtakes are calculated automatically: when your cumulative time closes on the car ahead, you take the place. Points go to the top 10.")
    Para("Career & Live Season", "Career: pick any 2026 team and your teammate, set logistics before every Grand Prix, and spend development points and cost-cap money on upgrades. Play any time — nothing is gated by the real calendar. Live Season: one-off practice, qualifying and race events at the real 2026 Grands Prix on their real dates.")
}

@Composable
private fun ModelContent() {
    Para("2026 grid", "11 teams and 22 drivers from the 2026 Formula One World Championship (Wikipedia): Cadillac joined as the 11th team, Audi entered as a works team, Alpine switched to Mercedes power units. Baseline pace comes from the real 2026 constructors' standings — Mercedes 736 pts, Ferrari 545, Red Bull 485, McLaren 484, Racing Bulls 116, Alpine 89, Haas 32, Audi 29, Williams 17, Aston Martin 7, Cadillac 0 — converted to a per-lap deficit from 0.00s to +1.60s (slightly compressed so a well-developed car can move up the grid).")
    Para("Cost cap", "The 2026 FIA operational cost cap is \$215M (up from \$135M). Excluded, like the real rules: driver salaries, the three highest-paid staff, marketing, travel/hospitality and infrastructure. The separate power-unit cap is \$130M. In-game: operations reserve \$7.2M per race × 23 = \$165.6M, leaving about \$49.4M for development. Logistics and travel sit in their own budget outside the cap. 24 upgrades cost \$40.3M and 279 development points.")
    Para("Upgrades", "Three departments: Power (top speed/acceleration), Aerodynamics (cornering grip) and Efficiency (braking, drag, weight). 24 packages worth 0.035–0.080 s/lap each, 1.185 s/lap in total over a season — the upper end of real development (teams bring roughly 10–25 packages and find 0.5–1.0s a year), because you can bring all 24. Rivals bring 10–24 packages (0.48–1.10s) on a realistic schedule.")
    Para("One point per lap", "Practice laps, qualifying laps and race laps each pay 1 development point. A full season of every session yields 250–330 points — enough for most of the 24 upgrades. Skipping practice leaves you with roughly 15 upgrades. Rival upgrades arrive automatically over the season.")
    Para("Lap times & AI", "Each circuit geometry is calibrated so a perfect lap matches a realistic 2026 pole time. Rival pace = reference lap + team form + driver skill + noise; qualifying is best of 3 simulated laps, the race adds fuel/tyre offsets and occasional reliability DNFs. Live Season races use the same model.")
    Para("Logistics", "Freight: road \$0.18M (Europe only), sea \$0.38M (needs a 21+ day gap), air \$0.95M in Europe / \$1.45M flyaway. Staff travel (economy/premium/business) and hotel (3/4/5-star) cost money and change staff fatigue, worth up to 0.15s/lap. Team budgets are \$30M (top), \$25M (midfield), \$22M (backmarkers) — outside the cost cap, as in the real rules. Rival teams follow the same cost model.")
    Para("Live Season", "All 23 rounds of the real 2026 calendar: Australia, China, Japan, Miami, Canada, Monaco, Barcelona-Catalunya, Austria, Great Britain, Belgium, Hungary, Netherlands, Italy, Madrid, Azerbaijan, Bahrain-in-Malaysia (Sepang), Singapore, USA, Mexico City, São Paulo, Las Vegas, Qatar and Abu Dhabi. Sprint weekends are marked.")
}
