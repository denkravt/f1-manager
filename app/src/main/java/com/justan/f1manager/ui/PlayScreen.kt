package com.justan.f1manager.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.justan.f1manager.data.GameData
import com.justan.f1manager.sim.CareerSim
import com.justan.f1manager.sim.EventKind
import com.justan.f1manager.sim.HotLapSession
import com.justan.f1manager.sim.SessionMode
import com.justan.f1manager.sim.Track
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

private const val FIXED_DT = 0.01
private val HudBg = Color(0xE60E1410)
private val TrackGrass = Color(0xFF26372B)
private val TrackSand = Color(0xFFBFAE8B)
private val TrackAsphalt = Color(0xFF3B3D3C)
private val TrackEdge = Color(0xFFF1EDE2)
private val TrackLine = Color(0xFFE8B44E)

private class InputController {
    var target: Float = 0f
    var value: Float = 0f
    var dragging: Boolean = false

    fun update(dt: Float) {
        val k = (dt * if (dragging) 24f else 15f).coerceIn(0f, 1f)
        value += (target - value) * k
        if (!dragging && abs(value) < 0.004f) value = 0f
    }
}

private data class CurbSeg(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val color: Color)

private class TrackPaths(
    val center: Path,
    val line: Path,
    val curbs: List<CurbSeg>,
    val startA: Offset,
    val startB: Offset,
    val mini: Path,
    val midX: Double,
    val midY: Double,
    val span: Double
) {
    fun miniPoint(x: Double, y: Double): Offset {
        val nx = 0.5 + (x - midX) / span * 0.84
        val ny = 0.5 + (y - midY) / span * 0.84
        return Offset(nx.toFloat(), ny.toFloat())
    }
}

private fun buildPaths(track: Track): TrackPaths {
    val g = track.geom
    val center = Path()
    val line = Path()
    for (k in 0 until g.n) {
        val lx = g.x[k] - sin(g.heading[k]) * g.lineOff[k]
        val ly = g.y[k] + cos(g.heading[k]) * g.lineOff[k]
        if (k == 0) {
            center.moveTo(g.x[k].toFloat(), g.y[k].toFloat())
            line.moveTo(lx.toFloat(), ly.toFloat())
        } else {
            center.lineTo(g.x[k].toFloat(), g.y[k].toFloat())
            line.lineTo(lx.toFloat(), ly.toFloat())
        }
    }
    center.close()
    line.close()
    val curbs = ArrayList<CurbSeg>()
    val red = Color(0xFFD6473A)
    val white = Color(0xFFF2EFE7)
    val edge = g.halfWidth - 0.35
    var k = 0
    while (k < g.n) {
        if (abs(g.curv[k]) > 0.007) {
            val k2 = (k + 2) % g.n
            val col = if ((k / 2) % 2 == 0) red else white
            for (side in doubleArrayOf(-1.0, 1.0)) {
                val n1x = -sin(g.heading[k]); val n1y = cos(g.heading[k])
                val n2x = -sin(g.heading[k2]); val n2y = cos(g.heading[k2])
                curbs.add(
                    CurbSeg(
                        (g.x[k] + n1x * side * edge).toFloat(), (g.y[k] + n1y * side * edge).toFloat(),
                        (g.x[k2] + n2x * side * edge).toFloat(), (g.y[k2] + n2y * side * edge).toFloat(),
                        col
                    )
                )
            }
        }
        k += 2
    }
    val sa = g.centerPoint(0.0, -g.halfWidth)
    val sb = g.centerPoint(0.0, g.halfWidth)
    val minX = g.x.min(); val maxX = g.x.max(); val minY = g.y.min(); val maxY = g.y.max()
    val midX = (minX + maxX) / 2; val midY = (minY + maxY) / 2
    val span = max(maxX - minX, maxY - minY).coerceAtLeast(1.0)
    val mini = Path()
    var first = true
    k = 0
    while (k < g.n) {
        val nx = 0.5 + (g.x[k] - midX) / span * 0.84
        val ny = 0.5 + (g.y[k] - midY) / span * 0.84
        if (first) { mini.moveTo(nx.toFloat(), ny.toFloat()); first = false } else mini.lineTo(nx.toFloat(), ny.toFloat())
        k += 4
    }
    mini.close()
    return TrackPaths(
        center, line, curbs,
        Offset(sa.first.toFloat(), sa.second.toFloat()),
        Offset(sb.first.toFloat(), sb.second.toFloat()),
        mini, midX, midY, span
    )
}

private fun clockText(t: Double): String {
    val s = t.coerceAtLeast(0.0)
    return "%d:%02d".format((s / 60).toInt(), (s % 60).toInt())
}

private fun gearFor(v: Double): Int {
    val kmh = v * 3.6
    return when {
        kmh < 75 -> 1
        kmh < 125 -> 2
        kmh < 170 -> 3
        kmh < 210 -> 4
        kmh < 250 -> 5
        kmh < 285 -> 6
        kmh < 310 -> 7
        else -> 8
    }
}

@Composable
fun PlayScreen(
    spec: SessionSpec,
    onFinish: (HotLapSession) -> Unit,
    onAbort: () -> Unit
) {
    val session = remember(spec) {
        HotLapSession(
            mode = spec.mode,
            track = spec.track,
            perf = spec.perf,
            timeLimitSec = GameData.PRACTICE_SECONDS,
            attempts = GameData.QUALI_ATTEMPTS,
            totalLaps = GameData.RACE_LAPS
        ).also { it.begin() }
    }
    val input = remember(spec) { InputController() }
    var tick by remember { mutableIntStateOf(0) }
    var alertText by remember { mutableStateOf("") }
    var alertKind by remember { mutableStateOf(EventKind.LAP) }
    var alertFrames by remember { mutableIntStateOf(0) }
    var showAbort by remember { mutableStateOf(false) }
    val paths = remember(spec) { buildPaths(spec.track) }
    val teamColor = Color(GameData.teamById[spec.teamId]?.color ?: 0xFF1F5A3D)
    val geom = spec.track.geom

    // White status-bar icons while driving on the dark track; restored on exit.
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    androidx.compose.runtime.DisposableEffect(Unit) {
        val window = activity?.window
        if (window != null) {
            val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = false
            onDispose { controller.isAppearanceLightStatusBars = true }
        } else {
            onDispose { }
        }
    }

    LaunchedEffect(session) {
        var last = System.nanoTime()
        var acc = 0.0
        var consumed = 0
        var frames = 0
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000.0).coerceIn(0.0, 0.05)
                last = now
                if (session.phase == HotLapSession.Phase.RUNNING) {
                    input.update(dt.toFloat())
                    acc += dt
                    var guard = 0
                    while (acc >= FIXED_DT && guard < 10 && session.phase == HotLapSession.Phase.RUNNING) {
                        session.step(input.value.toDouble(), FIXED_DT)
                        acc -= FIXED_DT
                        guard++
                    }
                    if (session.phase != HotLapSession.Phase.RUNNING) acc = 0.0
                } else {
                    input.target = 0f
                    input.dragging = false
                    input.update(dt.toFloat())
                }
                while (consumed < session.events.size) {
                    val ev = session.events[consumed++]
                    alertText = ev.message
                    alertKind = ev.kind
                    frames = 120
                }
                if (frames > 0) frames--
                alertFrames = frames
                tick++
            }
        }
    }

    val sim = session.sim
    val t = tick // read to subscribe to frame updates

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TrackGrass)
            .pointerInput(spec) {
                detectDragGestures(
                    onDragStart = { input.dragging = true },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        if (session.phase == HotLapSession.Phase.RUNNING) {
                            // Relative drag: slide up to add throttle, slide down to brake.
                            // Works from wherever the thumb lands, with full travel in both directions.
                            input.target = (input.target - dragAmount.y / (size.height * 0.15f)).coerceIn(-1f, 1f)
                        }
                    },
                    onDragEnd = { input.dragging = false; input.target = 0f },
                    onDragCancel = { input.dragging = false; input.target = 0f }
                )
            }
    ) {
        val carX = geom.carPoint(sim.s, sim.lat).first
        val carY = geom.carPoint(sim.s, sim.lat).second

        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(TrackGrass)
            val head = geom.headingAt(sim.s) + atan2(sim.latVel, max(sim.v, 5.0))
            val camScale = w / 200f
            val fx = w * 0.46f
            val fy = h * 0.63f
            val rotDeg = (-Math.toDegrees(head) - 90.0).toFloat()
            withTransform({
                translate(fx, fy)
                rotate(rotDeg, pivot = Offset.Zero)
                scale(camScale, camScale, pivot = Offset.Zero)
                translate(-carX.toFloat(), -carY.toFloat())
            }) {
                drawPath(
                    paths.center, TrackSand,
                    style = Stroke(width = ((geom.halfWidth + geom.runoff) * 2 + 1.5).toFloat(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    paths.center, TrackEdge,
                    style = Stroke(width = (geom.halfWidth * 2 + 0.7).toFloat(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    paths.center, TrackAsphalt,
                    style = Stroke(width = (geom.halfWidth * 2 - 0.3).toFloat(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                for (c in paths.curbs) drawLine(c.color, Offset(c.x1, c.y1), Offset(c.x2, c.y2), strokeWidth = 1.25f, cap = StrokeCap.Round)
                drawPath(
                    paths.line, TrackLine.copy(alpha = 0.50f),
                    style = Stroke(
                        width = 0.30f, cap = StrokeCap.Round, join = StrokeJoin.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.4f, 3.4f), 0f)
                    )
                )
                drawLine(Color(0xFFF7F4EC), paths.startA, paths.startB, strokeWidth = 1.0f)
            }

            // car, drawn in screen space at the camera focus (kept readable on small screens)
            val carLen = max(5.2f * camScale * 2.3f, 32.dp.toPx())
            val carW = carLen * (2.3f / 5.4f)
            val slipDeg = Math.toDegrees(atan2(sim.latVel, max(sim.v, 5.0))).toFloat()
            rotate(slipDeg, pivot = Offset(fx, fy)) {
                // ground shadow
                drawRoundRect(
                    Color.Black.copy(alpha = 0.30f),
                    topLeft = Offset(fx - carW * 0.58f, fy - carLen * 0.42f),
                    size = Size(carW * 1.16f, carLen * 1.00f),
                    cornerRadius = CornerRadius(carW * 0.4f)
                )
                // rear wing
                drawRoundRect(
                    Color(0xFF141615),
                    topLeft = Offset(fx - carW * 0.66f, fy + carLen * 0.34f),
                    size = Size(carW * 1.32f, carLen * 0.13f),
                    cornerRadius = CornerRadius(carW * 0.08f)
                )
                // front wing
                drawRoundRect(
                    Color(0xFF141615),
                    topLeft = Offset(fx - carW * 0.68f, fy - carLen * 0.50f),
                    size = Size(carW * 1.36f, carLen * 0.11f),
                    cornerRadius = CornerRadius(carW * 0.08f)
                )
                // white wing endplates
                drawRect(Color(0xFFFFFDF8), topLeft = Offset(fx - carW * 0.68f, fy - carLen * 0.50f), size = Size(carW * 0.10f, carLen * 0.11f))
                drawRect(Color(0xFFFFFDF8), topLeft = Offset(fx + carW * 0.58f, fy - carLen * 0.50f), size = Size(carW * 0.10f, carLen * 0.11f))
                // rear tyres
                drawRoundRect(
                    Color(0xFF0E100F),
                    topLeft = Offset(fx - carW * 0.60f, fy + carLen * 0.16f),
                    size = Size(carW * 0.22f, carLen * 0.24f),
                    cornerRadius = CornerRadius(carW * 0.08f)
                )
                drawRoundRect(
                    Color(0xFF0E100F),
                    topLeft = Offset(fx + carW * 0.38f, fy + carLen * 0.16f),
                    size = Size(carW * 0.22f, carLen * 0.24f),
                    cornerRadius = CornerRadius(carW * 0.08f)
                )
                // front tyres
                drawRoundRect(
                    Color(0xFF0E100F),
                    topLeft = Offset(fx - carW * 0.55f, fy - carLen * 0.28f),
                    size = Size(carW * 0.18f, carLen * 0.18f),
                    cornerRadius = CornerRadius(carW * 0.08f)
                )
                drawRoundRect(
                    Color(0xFF0E100F),
                    topLeft = Offset(fx + carW * 0.37f, fy - carLen * 0.28f),
                    size = Size(carW * 0.18f, carLen * 0.18f),
                    cornerRadius = CornerRadius(carW * 0.08f)
                )
                // engine cover / rear body
                drawRoundRect(
                    teamColor,
                    topLeft = Offset(fx - carW * 0.30f, fy + carLen * 0.02f),
                    size = Size(carW * 0.60f, carLen * 0.42f),
                    cornerRadius = CornerRadius(carW * 0.26f)
                )
                // main body tapering to the nose
                drawRoundRect(
                    teamColor,
                    topLeft = Offset(fx - carW * 0.34f, fy - carLen * 0.46f),
                    size = Size(carW * 0.68f, carLen * 0.66f),
                    cornerRadius = CornerRadius(carW * 0.30f)
                )
                // nose cone stripe
                drawRoundRect(
                    Color(0xFFFFFDF8).copy(alpha = 0.9f),
                    topLeft = Offset(fx - carW * 0.06f, fy - carLen * 0.46f),
                    size = Size(carW * 0.12f, carLen * 0.22f),
                    cornerRadius = CornerRadius(carW * 0.05f)
                )
                // halo + cockpit
                drawOval(
                    Color(0xFF101211),
                    topLeft = Offset(fx - carW * 0.18f, fy - carLen * 0.16f),
                    size = Size(carW * 0.36f, carLen * 0.24f)
                )
                drawRoundRect(
                    Color(0xFF2C2F2D),
                    topLeft = Offset(fx - carW * 0.20f, fy - carLen * 0.21f),
                    size = Size(carW * 0.40f, carLen * 0.05f),
                    cornerRadius = CornerRadius(carW * 0.03f)
                )
            }
        }

        // ------------------------------------------------------------ HUD
        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            val modeLabel = when (spec.mode) {
                SessionMode.PRACTICE -> "Practice"
                SessionMode.QUALIFYING -> "Qualifying"
                SessionMode.RACE -> "Race"
            }
            // top-left: session status
            Column(
                Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 8.dp)
                    .clip(RoundedCornerShape(16.dp)).background(HudBg)
                    .padding(horizontal = 14.dp, vertical = 9.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(modeLabel, color = Color(0xFFF4EFE4).copy(alpha = 0.65f), size = 10)
                    if (spec.live) {
                        HSpace(6.dp)
                        Text("LIVE", color = Amber, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
                when (spec.mode) {
                    SessionMode.PRACTICE -> {
                        Mono(clockText(session.timeLeft), size = 26, color = Color(0xFFF4EFE4), weight = FontWeight.Bold)
                        Text("LAP ${session.laps.size + 1} · +${session.laps.size} PTS", fontSize = 10.sp, color = Color(0xFFF4EFE4).copy(alpha = 0.65f))
                    }
                    SessionMode.QUALIFYING -> {
                        Mono("LAP ${session.attemptIndex + 1}/${session.attempts}", size = 26, color = Color(0xFFF4EFE4), weight = FontWeight.Bold)
                        Text(
                            if (session.bestLapTime() > 0) "BEST ${HotLapSession.formatLap(session.bestLapTime())}" else "3 HOT LAPS",
                            fontSize = 10.sp, color = Color(0xFFF4EFE4).copy(alpha = 0.65f)
                        )
                    }
                    SessionMode.RACE -> {
                        val livePos = if (session.laps.isEmpty()) spec.playerGridPos
                        else CareerSim.liveRacePosition(spec.raceOpponents, session.totalTime(), session.laps.size)
                        Mono(
                            if (session.laps.size >= session.totalLaps) "FINISH" else "LAP ${session.laps.size + 1}/${session.totalLaps}",
                            size = 26, color = Color(0xFFF4EFE4), weight = FontWeight.Bold
                        )
                        Text("P$livePos · GRID P${spec.playerGridPos}", fontSize = 11.sp, color = Amber, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // top-right: timing
            Column(
                Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = 8.dp)
                    .clip(RoundedCornerShape(16.dp)).background(HudBg)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalAlignment = Alignment.End
            ) {
                Label("Lap time", color = Color(0xFFF4EFE4).copy(alpha = 0.65f), size = 9)
                Mono(HotLapSession.formatLap(session.lapClock), size = 23, color = Color(0xFFF4EFE4), weight = FontWeight.Bold)
                Text("TARGET ${HotLapSession.formatLap(spec.targetLap)}", fontSize = 10.sp, color = Color(0xFFF4EFE4).copy(alpha = 0.65f))
                Text(
                    "BEST " + if (session.bestLapTime() > 0) HotLapSession.formatLap(session.bestLapTime()) else "--:--.---",
                    fontSize = 10.sp, color = Amber, fontWeight = FontWeight.Bold
                )
            }

            // minimap
            Canvas(
                Modifier.align(Alignment.TopEnd).padding(end = 14.dp, top = 152.dp).size(92.dp)
            ) {
                drawRoundRect(Color(0xCC0E1410), cornerRadius = CornerRadius(24f, 24f), size = size)
                val pad = 10f
                val inner = size.width - pad * 2f
                withTransform({
                    translate(pad, pad)
                    scale(inner, inner, pivot = Offset.Zero)
                }) {
                    drawPath(
                        paths.mini, Color(0xFFF4EFE4).copy(alpha = 0.8f),
                        style = Stroke(width = 0.028f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
                val p = paths.miniPoint(carX, carY)
                val cp = Offset(pad + p.x * inner, pad + p.y * inner)
                drawCircle(Color.Black.copy(alpha = 0.5f), radius = 6.5f, center = cp)
                drawCircle(teamColor, radius = 5f, center = cp)
                drawCircle(Color.White, radius = 1.6f, center = cp)
            }

            // alerts
            if (alertFrames > 0 && alertText.isNotEmpty()) {
                val color = when (alertKind) {
                    EventKind.LOCKUP -> Amber
                    EventKind.OFF_TRACK, EventKind.PENALTY, EventKind.CRASH -> Wine
                    EventKind.LAP -> Forest
                    EventKind.FINISH -> Forest
                }
                Box(
                    Modifier.align(Alignment.TopCenter).padding(top = 118.dp)
                        .clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.92f))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(alertText, color = Color(0xFFFFFBF2), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }

            // speed + gear
            Column(
                Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 14.dp)
                    .clip(RoundedCornerShape(18.dp)).background(HudBg)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Mono("%.0f".format(sim.v * 3.6), size = 42, color = Color(0xFFF4EFE4), weight = FontWeight.Bold)
                    HSpace(6.dp)
                    Text("KM/H", fontSize = 11.sp, color = Color(0xFFF4EFE4).copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 8.dp))
                }
                Text("GEAR ${gearFor(sim.v)}", fontSize = 11.sp, color = Amber, fontWeight = FontWeight.Bold)
                if (session.totalOffTracks > 0 || session.totalLockups > 0) {
                    Text("OFF ${session.totalOffTracks} · LOCKS ${session.totalLockups}", fontSize = 10.sp, color = Color(0xFFF4EFE4).copy(alpha = 0.65f))
                }
            }

            // throttle / brake gauge
            Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 46.dp).width(56.dp).height(240.dp)
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    drawRoundRect(Color(0xCC0E1410), cornerRadius = CornerRadius(w / 2f, w / 2f), size = size)
                    val inset = w * 0.55f
                    val top = inset
                    val bottom = h - inset
                    val mid = (top + bottom) / 2f
                    val half = (bottom - top) / 2f
                    drawRoundRect(
                        Color(0xFF2E7D52), topLeft = Offset(w * 0.32f, top),
                        size = Size(w * 0.36f, mid - top - 3f), cornerRadius = CornerRadius(w * 0.18f)
                    )
                    val redStart = mid + half * 0.8f
                    drawRoundRect(
                        Color(0xFFD9A441), topLeft = Offset(w * 0.32f, mid + 3f),
                        size = Size(w * 0.36f, redStart - mid - 4f), cornerRadius = CornerRadius(w * 0.18f)
                    )
                    drawRoundRect(
                        Color(0xFFB23A2B), topLeft = Offset(w * 0.32f, redStart + 1f),
                        size = Size(w * 0.36f, bottom - redStart - 1f), cornerRadius = CornerRadius(w * 0.18f)
                    )
                    drawLine(Color(0xFFF4EFE4).copy(alpha = 0.55f), Offset(w * 0.2f, mid), Offset(w * 0.8f, mid), strokeWidth = 2f)
                    drawLine(Color(0xFFF4EFE4).copy(alpha = 0.9f), Offset(w * 0.16f, redStart), Offset(w * 0.84f, redStart), strokeWidth = 2.5f)
                    // up / down arrows
                    val ax = w / 2f
                    drawPath(
                        Path().apply { moveTo(ax, top - w * 0.38f); lineTo(ax - w * 0.16f, top - w * 0.14f); lineTo(ax + w * 0.16f, top - w * 0.14f); close() },
                        Color(0xFF6FCF97)
                    )
                    drawPath(
                        Path().apply { moveTo(ax, bottom + w * 0.38f); lineTo(ax - w * 0.16f, bottom + w * 0.14f); lineTo(ax + w * 0.16f, bottom + w * 0.14f); close() },
                        Color(0xFFE57373)
                    )
                    val v = input.value.coerceIn(-1f, 1f)
                    val thumbY = mid - v * half
                    drawCircle(Color(0xFFFFFBF2), radius = w * 0.30f, center = Offset(w / 2f, thumbY))
                    drawCircle(Color(0xFF1F2A22), radius = w * 0.19f, center = Offset(w / 2f, thumbY))
                }
            }

            // abort button
            if (session.phase == HotLapSession.Phase.RUNNING) {
                Text(
                    "ABORT", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF4EFE4).copy(alpha = 0.85f),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(8.dp)).background(HudBg)
                        .clickable { showAbort = true }.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            // launch prompt
            if (session.phase == HotLapSession.Phase.RUNNING && !session.started) {
                Column(
                    Modifier.align(Alignment.Center).padding(bottom = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        Modifier.clip(RoundedCornerShape(14.dp)).background(HudBg).padding(horizontal = 18.dp, vertical = 10.dp)
                    ) {
                        Text("SLIDE UP TO LAUNCH", color = Color(0xFFF4EFE4), fontWeight = FontWeight.Bold, fontSize = 16.sp, letterSpacing = 1.sp)
                    }
                    VSpace(8.dp)
                    Text(
                        "Slide up = throttle · slide down = brake · release = coast",
                        color = Color(0xFFF4EFE4).copy(alpha = 0.85f), fontSize = 12.sp, textAlign = TextAlign.Center
                    )
                }
            }

            // ------------------------------------------------------------ overlays
            if (session.phase == HotLapSession.Phase.BETWEEN_ATTEMPTS) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                    SoftCard(Modifier.fillMaxWidth().padding(24.dp), padding = 20.dp) {
                        Column {
                            Label("Qualifying · lap ${session.attemptIndex + 1} of ${session.attempts}")
                            VSpace(4.dp)
                            SerifTitle(if (session.crashed) "Lap void" else "Lap recorded", size = 28)
                            VSpace(6.dp)
                            if (session.crashed) {
                                Text("You hit the wall. This attempt will not set a time.", fontSize = 13.sp, color = InkSoft)
                            } else {
                                session.laps.lastOrNull()?.let { lr ->
                                    Mono(HotLapSession.formatLap(lr.time), size = 26, color = Forest, weight = FontWeight.Bold)
                                    if (lr.penalty > 0) Text("Includes +%.1fs track-limits penalty".format(lr.penalty), fontSize = 12.sp, color = Wine)
                                }
                            }
                            VSpace(6.dp)
                            Text(
                                "Best so far: " + if (session.bestLapTime() > 0) HotLapSession.formatLap(session.bestLapTime()) else "—",
                                fontSize = 12.sp, color = InkSoft
                            )
                            VSpace(14.dp)
                            PrimaryButton(
                                "Start lap ${session.attemptIndex + 2} of ${session.attempts}",
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                input.value = 0f; input.target = 0f
                                session.startNextAttempt()
                                tick++
                            }
                        }
                    }
                }
            }

            if (session.phase == HotLapSession.Phase.FINISHED) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    SoftCard(Modifier.fillMaxWidth().padding(24.dp), padding = 20.dp) {
                        Column {
                            Label(
                                if (spec.live) "Live Season · one-off" else "Round ${spec.roundIdx + 1} · ${spec.circuit.gpName}",
                                color = Forest
                            )
                            VSpace(4.dp)
                            val title = when {
                                spec.mode == SessionMode.RACE && session.crashed -> "Crashed out — DNF"
                                spec.mode == SessionMode.RACE -> "Race complete"
                                spec.mode == SessionMode.PRACTICE && session.crashed -> "Crashed out"
                                spec.mode == SessionMode.PRACTICE -> "Chequered flag"
                                session.crashed && session.laps.isEmpty() -> "Qualifying complete"
                                else -> "Qualifying complete"
                            }
                            SerifTitle(title, size = 28)
                            Text("${spec.circuit.circuitName} · ${spec.circuit.gpName}", fontSize = 12.sp, color = InkSoft)
                            VSpace(12.dp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StatChip("Laps", "${session.laps.size}", valueColor = Ink)
                                StatChip("Best lap", if (session.bestLapTime() > 0) HotLapSession.formatLap(session.bestLapTime()) else "—")
                                StatChip("Dev points", "+${session.laps.size}", valueColor = Forest)
                            }
                            VSpace(10.dp)
                            Text(
                                when {
                                    session.crashed && spec.mode == SessionMode.RACE ->
                                        "Wall contact ends your race. No laps from this session score championship points."
                                    spec.mode == SessionMode.QUALIFYING && session.bestLapTime() <= 0 ->
                                        "No valid time. You will start from the back of the grid."
                                    spec.mode == SessionMode.QUALIFYING ->
                                        "Your best lap sets the grid. Every completed lap earns a development point."
                                    spec.mode == SessionMode.PRACTICE ->
                                        "Every completed lap earns a development point. The session clock does not wait."
                                    else ->
                                        "Every completed lap earns a development point. Overtakes are added automatically when you close the gap."
                                },
                                fontSize = 12.sp, color = InkSoft, lineHeight = 17.sp
                            )
                            VSpace(14.dp)
                            PrimaryButton("Continue", modifier = Modifier.fillMaxWidth()) { onFinish(session) }
                        }
                    }
                }
            }
        }
    }

    if (showAbort) {
        AlertDialog(
            onDismissRequest = { showAbort = false },
            title = { Text("Abort session?") },
            text = { Text("No laps, times or development points from this session will be saved.") },
            confirmButton = {
                TextButton(onClick = { showAbort = false; onAbort() }) { Text("Abort", color = Wine) }
            },
            dismissButton = {
                TextButton(onClick = { showAbort = false }) { Text("Keep driving") }
            }
        )
    }
}
