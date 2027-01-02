package com.justan.f1manager.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.justan.f1manager.data.GameData
import com.justan.f1manager.sim.CareerSim
import com.justan.f1manager.sim.EventKind
import com.justan.f1manager.sim.HotLapSession
import com.justan.f1manager.sim.ReferenceDriver
import com.justan.f1manager.sim.RivalTrackPose
import com.justan.f1manager.sim.SessionMode
import com.justan.f1manager.sim.Track
import com.justan.f1manager.sim.TrackCorner
import com.justan.f1manager.sim.TrackGeometry
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.tan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val FIXED_DT = 0.01
private const val COUNTDOWN_START = 2.4f
private const val CAR_RENDER_LEN_M = 4.75f
private const val CAR_RENDER_ASPECT = 0.40f
private const val CAR_REAR_AXLE_FRAC = 0.285f

// Lap Rat-flavoured map palette, warmed slightly to sit next to the game's cream UI
private val MapBg = Color(0xFFD6D2C9)
private val MapVerge = Color(0xFFC5C1B8)
private val MapRunoff = Color(0xFFA9A59D)
private val MapAsphalt = Color(0xFF7D7E7B)
private val MapWhite = Color(0xFFF7F4EC)
private val MapDark = Color(0xFF23272A)
private val MapKerbRed = Color(0xFFC33F36)
private val MapPaintRed = Color(0xFFA83A31)
private val MapPaintBlue = Color(0xFF27456F)
private val MapLine = Color(0xFF2FB1AE)
private val MapBarrier = Color(0xFFB0413A)
private val MapNavy = Color(0xFF1E2A3A)
private val MapNavy2 = Color(0xFF2C3A4B)

private val HudBg = Color(0xF7FCFAF5)
private val HudInk = Color(0xFF1B211C)
private val HudSoft = Color(0xFF6B7268)
private val HudGreen = Color(0xFF2E7D4F)
private val HudRed = Color(0xFFC1432F)
private val HudAmber = Color(0xFFC9952F)
private val HudBlue = Color(0xFF2F6FB0)

// Lap Rat-style THR/BRK slider palette
private val SliderEdge = Color(0xFFD8D2C4)
private val SliderTrack = Color(0xFFF0EBDF)
private val SliderGreen = Color(0xFF5F7F5A)
private val SliderRed = Color(0xFFCC420E)
private val SliderBar = Color(0xFF1C211E)
private val SliderKnob = Color(0xFFFAF7F0)
private val SliderInk = Color(0xFF2C332E)

private class InputController {
    var target: Float = 0f
    var value: Float = 0f
    var dragging: Boolean = false

    fun update(dt: Float) {
        val k = (dt * if (dragging) 24f else 15f).coerceIn(0f, 1f)
        value += (target - value) * k
        if (!dragging && abs(target) < 0.004f && abs(value) < 0.004f) value = 0f
    }

    fun onRelease(holdMode: Boolean) {
        dragging = false
        if (!holdMode) {
            target = 0f
        } else if (abs(target) < 0.045f) {
            // Releasing right on the center neutral line snaps cleanly to 0% coast
            target = 0f
            value = 0f
        } else {
            value = target
        }
    }

    /**
     * Touchscreen brake-pedal curve: 0..78% downward slider travel delivers full 1:1 stopping power
     * (so 40-50% braking slows the car crisply for chicanes!), 78..93% holds peak unlocked threshold
     * braking, and only burying the bottom 7% into BRK crosses into full wheel lockup.
     */
    fun physicsInput(): Double {
        val v = value.coerceIn(-1f, 1f)
        if (v >= 0f) return v.toDouble()
        val b = -v
        val mapped = when {
            b <= 0.78f -> b
            b <= 0.93f -> 0.78f + ((b - 0.78f) / 0.15f) * 0.025f
            else -> 0.805f + ((b - 0.93f) / 0.07f) * 0.195f
        }
        return -mapped.coerceIn(0f, 1f).toDouble()
    }
}

private data class Seg(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val color: Color, val w: Float)

private class Board(
    val x: Float,
    val y: Float,
    val tx: Float,
    val ty: Float,
    val label: String,
    val distMeters: Int,
    val cornerNum: Int,
    val s: Double
)

/** Pre-allocated ring buffer of persistent world-space per-wheel asphalt skid marks (LF, RF, LR, RR). */
private class SkidTrail(private val cap: Int = 1600) {
    val x1 = FloatArray(cap)
    val y1 = FloatArray(cap)
    val x2 = FloatArray(cap)
    val y2 = FloatArray(cap)
    val alpha = FloatArray(cap)
    var head = 0
    var count = 0

    private val prevX = FloatArray(4)
    private val prevY = FloatArray(4)
    private val active = BooleanArray(4)

    fun clear() {
        head = 0; count = 0
        active.fill(false)
    }

    fun record(carX: Double, carY: Double, noseHead: Double, skid: FloatArray) {
        val ux = cos(noseHead)
        val uy = sin(noseHead)
        val rx = -uy
        val ry = ux
        for (w in 0..3) {
            val intensity = skid[w]
            val fwdOff = if (w < 2) 1.28 else -1.35
            val sideOff = when (w) {
                0 -> -0.75
                1 -> 0.75
                2 -> -0.73
                else -> 0.73
            }
            val wx = (carX + ux * fwdOff + rx * sideOff).toFloat()
            val wy = (carY + uy * fwdOff + ry * sideOff).toFloat()
            if (intensity <= 0.06f) {
                active[w] = false
                continue
            }
            if (!active[w]) {
                prevX[w] = wx; prevY[w] = wy; active[w] = true
                continue
            }
            val dx = wx - prevX[w]
            val dy = wy - prevY[w]
            val d2 = dx * dx + dy * dy
            if (d2 > 49f) {
                // teleport / lap reset safety
                prevX[w] = wx; prevY[w] = wy
                continue
            }
            if (d2 >= 0.08f) {
                val idx = head
                x1[idx] = prevX[w]; y1[idx] = prevY[w]
                x2[idx] = wx; y2[idx] = wy
                alpha[idx] = (0.36f + 0.44f * intensity).coerceIn(0.32f, 0.80f)
                head = (head + 1) % cap
                if (count < cap) count++
                prevX[w] = wx; prevY[w] = wy
            }
        }
    }
}

private class TrackWorld(
    val center: Path,
    val line: Path,
    val curbs: List<Seg>,
    val paint: List<Pair<Path, Color>>,
    val buildings: List<Pair<Path, Color>>,
    val checker: List<Pair<Path, Color>>,
    val gridBoxes: List<Path>,
    val boards: List<Board>,
    val corners: List<TrackCorner>,
    val brakingCorners: List<TrackCorner>,
    val refStand: DoubleArray,
    val refFly: DoubleArray,
    val paceFly: DoubleArray,
    val mini: Path,
    val midX: Double,
    val midY: Double,
    val span: Double,
    val ds: Double,
    val n: Int,
    val totalLen: Double
) {
    fun refAt(flying: Boolean, s: Double): Double {
        val arr = if (flying) refFly else refStand
        var ss = s % totalLen
        if (ss < 0) ss += totalLen
        val f = (ss / ds).coerceIn(0.0, n.toDouble())
        val i = f.toInt().coerceAtMost(n - 1)
        val t = f - i
        return arr[i] + (arr[i + 1] - arr[i]) * t
    }

    /** Cumulative elapsed seconds of the AMG GT Pace Car at track arc-length [s]. */
    fun paceRefAt(s: Double): Double {
        var ss = s % totalLen
        if (ss < 0) ss += totalLen
        val f = (ss / ds).coerceIn(0.0, n.toDouble())
        val i = f.toInt().coerceAtMost(n - 1)
        val t = f - i
        return paceFly[i] + (paceFly[i + 1] - paceFly[i]) * t
    }

    /** Inverse lookup: exact track arc-length s of the AMG GT Pace Car at lap elapsed time [lapSec]. */
    fun paceSAt(lapSec: Double): Double {
        val arr = paceFly
        val lapTotal = arr[n].coerceAtLeast(1.0)
        val tMod = ((lapSec % lapTotal) + lapTotal) % lapTotal
        var lo = 0
        var hi = n
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] <= tMod) lo = mid else hi = mid
        }
        val spanT = (arr[lo + 1] - arr[lo]).coerceAtLeast(1e-6)
        val frac = ((tMod - arr[lo]) / spanT).coerceIn(0.0, 1.0)
        return ((lo + frac) * ds) % totalLen
    }

    fun miniPoint(x: Double, y: Double): Offset =
        Offset((0.5 + (x - midX) / span).toFloat(), (0.5 + (y - midY) / span).toFloat())

    /**
     * Nearest corner apex ahead (matches Lap Rat: distance counts smoothly all the way down to 0 m
     * at the apex — so passing the 300/200/100 boards reads 300/200/100 m — then advances to the next turn).
     */
    fun nextCorner(s: Double): Pair<TrackCorner, Double>? {
        if (corners.isEmpty()) return null
        var ss = s % totalLen
        if (ss < 0) ss += totalLen
        var best: TrackCorner? = null
        var bestD = Double.MAX_VALUE
        for (c in corners) {
            var d = c.apexS - ss
            if (d < -4.0) d += totalLen
            val clamped = d.coerceAtLeast(0.0)
            if (clamped < bestD) { bestD = clamped; best = c }
        }
        return best?.let { it to bestD }
    }

    /** Nearest upcoming corner that actually requires braking (ignores flat-out kinks). */
    fun nextBrakingCorner(s: Double): Pair<TrackCorner, Double>? {
        if (brakingCorners.isEmpty()) return null
        var ss = s % totalLen
        if (ss < 0) ss += totalLen
        var best: TrackCorner? = null
        var bestD = Double.MAX_VALUE
        for (c in brakingCorners) {
            var d = c.apexS - ss
            if (d < -6.0) d += totalLen
            val clamped = d.coerceAtLeast(0.0)
            if (clamped < bestD) { bestD = clamped; best = c }
        }
        return best?.let { it to bestD }
    }

    /** Signed arc-length offset from [fromS] to [toS] wrapped into (-totalLen/2, +totalLen/2]. */
    fun signedDeltaS(fromS: Double, toS: Double): Double {
        var d = (toS - fromS) % totalLen
        if (d > totalLen * 0.5) d -= totalLen
        if (d <= -totalLen * 0.5) d += totalLen
        return d
    }
}

private fun quadPath(p: FloatArray): Path {
    val path = Path()
    path.moveTo(p[0], p[1]); path.lineTo(p[2], p[3]); path.lineTo(p[4], p[5]); path.lineTo(p[6], p[7]); path.close()
    return path
}

private fun buildWorld(spec: SessionSpec): TrackWorld {
    val g = spec.track.geom
    val n = g.n
    val totalLen = g.totalLen
    val center = Path()
    val lineP = Path()
    for (k in 0 until n) {
        if (k == 0) center.moveTo(g.x[k].toFloat(), g.y[k].toFloat()) else center.lineTo(g.x[k].toFloat(), g.y[k].toFloat())
        val lx = g.x[k] - sin(g.heading[k]) * g.lineOff[k]
        val ly = g.y[k] + cos(g.heading[k]) * g.lineOff[k]
        if (k == 0) lineP.moveTo(lx.toFloat(), ly.toFloat()) else lineP.lineTo(lx.toFloat(), ly.toFloat())
    }
    center.close(); lineP.close()

    // kerbs at corners
    val curbs = ArrayList<Seg>()
    var k = 0
    while (k < n) {
        if (abs(g.curv[k]) > 0.004) {
            val k2 = (k + 2) % n
            val col = if ((k / 2) % 2 == 0) MapKerbRed else MapWhite
            val edge = g.halfWidth + 0.40
            for (side in doubleArrayOf(-1.0, 1.0)) {
                curbs.add(
                    Seg(
                        (g.x[k] - sin(g.heading[k]) * edge * side).toFloat(),
                        (g.y[k] + cos(g.heading[k]) * edge * side).toFloat(),
                        (g.x[k2] - sin(g.heading[k2]) * edge * side).toFloat(),
                        (g.y[k2] + cos(g.heading[k2]) * edge * side).toFloat(),
                        col, 1.40f
                    )
                )
            }
        }
        k += 2
    }

    // painted run-off on the outside of corners: one continuous strip per corner (red, occasional blue)
    val paintRuns = ArrayList<Pair<Path, Color>>()
    val paintLat = g.halfWidth + (g.runoff + 0.4) * 0.5
    var runStart = -1
    var runIdx = 0
    for (k in 0..n) {
        val active = k < n && abs(g.curv[k]) > 0.0045
        if (active && runStart < 0) runStart = k
        if (!active && runStart >= 0) {
            val s0 = runStart
            val s1 = k - 1
            val side = -sign(g.curv[((s0 + s1) / 2) % n])
            val path = Path()
            var first = true
            for (t in (s0 - 3)..(s1 + 3)) {
                val idx = ((t % n) + n) % n
                val px = (g.x[idx] - sin(g.heading[idx]) * paintLat * side).toFloat()
                val py = (g.y[idx] + cos(g.heading[idx]) * paintLat * side).toFloat()
                if (first) { path.moveTo(px, py); first = false } else path.lineTo(px, py)
            }
            paintRuns.add(path to (if (runIdx % 4 == 3) MapPaintBlue else MapPaintRed))
            runIdx++
            runStart = -1
        }
    }

    // deterministic block scenery off the track
    val rng = Random(spec.circuit.id.hashCode() * 31 + 7)
    val buildings = ArrayList<Pair<Path, Color>>()
    var tries = 0
    while (buildings.size < 30 && tries < 400) {
        tries++
        val si = rng.nextInt(n)
        val side = if (rng.nextBoolean()) 1.0 else -1.0
        val off = g.halfWidth + g.runoff + 14.0 + rng.nextDouble() * 60.0
        val cx = g.x[si] - sin(g.heading[si]) * side * off
        val cy = g.y[si] + cos(g.heading[si]) * side * off
        val w = 9.0 + rng.nextDouble() * 24.0
        val h = 7.0 + rng.nextDouble() * 15.0
        val clear = g.halfWidth + g.runoff + 5.0 + max(w, h) * 0.5
        var ok = true
        var j = 0
        while (j < n && ok) {
            val dx = g.x[j] - cx; val dy = g.y[j] - cy
            if (dx * dx + dy * dy < clear * clear) ok = false
            j += 5
        }
        if (!ok) continue
        val tx = cos(g.heading[si]); val ty = sin(g.heading[si])
        val nx = -ty; val ny = tx
        val hw = w / 2; val hh = h / 2
        buildings.add(
            quadPath(
                floatArrayOf(
                    (cx + tx * hw + nx * hh).toFloat(), (cy + ty * hw + ny * hh).toFloat(),
                    (cx - tx * hw + nx * hh).toFloat(), (cy - ty * hw + ny * hh).toFloat(),
                    (cx - tx * hw - nx * hh).toFloat(), (cy - ty * hw - ny * hh).toFloat(),
                    (cx + tx * hw - nx * hh).toFloat(), (cy + ty * hw - ny * hh).toFloat()
                )
            ) to (if (rng.nextInt(4) == 0) MapNavy2 else MapNavy)
        )
    }

    // start/finish chequer band
    val checker = ArrayList<Pair<Path, Color>>()
    run {
        val h0 = g.heading[0]
        val tx = cos(h0); val ty = sin(h0); val nx = -ty; val ny = tx
        val cols = 14
        val cw = g.halfWidth * 2 / cols
        for (row in -1..0) {
            for (col in 0 until cols) {
                val l0 = -g.halfWidth + col * cw
                val l1 = l0 + cw
                val s0 = row * 0.8
                val s1 = s0 + 0.8
                checker.add(
                    quadPath(
                        floatArrayOf(
                            (g.x[0] + tx * s0 + nx * l0).toFloat(), (g.y[0] + ty * s0 + ny * l0).toFloat(),
                            (g.x[0] + tx * s1 + nx * l0).toFloat(), (g.y[0] + ty * s1 + ny * l0).toFloat(),
                            (g.x[0] + tx * s1 + nx * l1).toFloat(), (g.y[0] + ty * s1 + ny * l1).toFloat(),
                            (g.x[0] + tx * s0 + nx * l1).toFloat(), (g.y[0] + ty * s0 + ny * l1).toFloat()
                        )
                    ) to if ((row + col) % 2 == 0) MapWhite else MapDark
                )
            }
        }
    }

    // painted FIA 2x11 staggered starting grid boxes in Race mode
    val gridBoxes = ArrayList<Path>()
    if (spec.mode == SessionMode.RACE) {
        val pGrid = if (spec.playerGridPos in 1..22) spec.playerGridPos else 12
        val halfBoxW = 1.18
        val frontOff = 2.48
        val wingLen = 2.15
        for (slot in 1..22) {
            val sSlot = ((CareerSim.gridSlotLongOffset(pGrid, slot) % totalLen) + totalLen) % totalLen
            val latSlot = CareerSim.gridSlotCenterLat(slot)
            val sFront = ((sSlot + frontOff) % totalLen + totalLen) % totalLen
            val sBack = ((sFront - wingLen) % totalLen + totalLen) % totalLen
            val (flX, flY) = g.centerPoint(sFront, latSlot - halfBoxW)
            val (frX, frY) = g.centerPoint(sFront, latSlot + halfBoxW)
            val (blX, blY) = g.centerPoint(sBack, latSlot - halfBoxW)
            val (brX, brY) = g.centerPoint(sBack, latSlot + halfBoxW)
            gridBoxes.add(
                Path().apply {
                    moveTo(blX.toFloat(), blY.toFloat())
                    lineTo(flX.toFloat(), flY.toFloat())
                    lineTo(frX.toFloat(), frY.toFloat())
                    lineTo(brX.toFloat(), brY.toFloat())
                }
            )
        }
    }

    val corners = g.corners
    val brakingCorners = ReferenceDriver.brakingCorners(spec.track, spec.perf)

    // Symmetrical left + right 300 / 200 / 100 m braking board gates (like LapRatFullLap 00:40-00:44),
    // giving strong peripheral tunnel-speed cues down straights and unambiguous braking gates!
    val boardSpecs = ReferenceDriver.buildBrakingBoards(spec.track, spec.perf)
    val boards = ArrayList<Board>(boardSpecs.size * 2)
    for (bs in boardSpecs) {
        val (px, py) = g.centerPoint(bs.s, 0.0)
        val h = g.headingAt(bs.s)
        val lat = g.halfWidth + 3.7
        for (side in doubleArrayOf(1.0, -1.0)) {
            boards.add(
                Board(
                    x = (px - sin(h) * (lat * side)).toFloat(),
                    y = (py + cos(h) * (lat * side)).toFloat(),
                    tx = cos(h).toFloat(),
                    ty = sin(h).toFloat(),
                    label = "${bs.distMeters}",
                    distMeters = bs.distMeters,
                    cornerNum = bs.cornerNum,
                    s = bs.s
                )
            )
        }
    }

    // reference pace (standing + flying) scaled so the perfect flying lap equals the player's target
    val stand = ReferenceDriver.standingCumTimes(spec.track, spec.perf)
    val fly = ReferenceDriver.flyingCumTimes(spec.track, spec.perf)
    val kRef = if (fly[n] > 0.5) spec.targetLap / fly[n] else 1.0
    val refStand = DoubleArray(n + 1) { stand[it] * kRef }
    val refFly = DoubleArray(n + 1) { fly[it] * kRef }
    val paceFly = ReferenceDriver.paceCarCumTimes(spec.track, spec.perf, CareerSim.paceCarTargetLap(spec.targetLap))

    val minX = g.x.min(); val maxX = g.x.max(); val minY = g.y.min(); val maxY = g.y.max()
    val span = max(maxX - minX, maxY - minY) * 1.14
    val midX = (minX + maxX) / 2; val midY = (minY + maxY) / 2
    val mini = Path()
    var first = true
    k = 0
    while (k < n) {
        val nxm = (0.5 + (g.x[k] - midX) / span).toFloat() * 100f
        val nym = (0.5 + (g.y[k] - midY) / span).toFloat() * 100f
        if (first) { mini.moveTo(nxm, nym); first = false } else mini.lineTo(nxm, nym)
        k += 3
    }
    mini.close()

    return TrackWorld(
        center, lineP, curbs, paintRuns, buildings, checker, gridBoxes, boards, corners, brakingCorners,
        refStand, refFly, paceFly, mini, midX, midY, span, g.ds, n, totalLen
    )
}

// ------------------------------------------------------------------ small helpers

private fun clockText(t: Double): String {
    val s = t.coerceAtLeast(0.0)
    return "%d:%02d".format((s / 60).toInt(), (s % 60).toInt())
}

private fun fmtLap(t: Double): String {
    val s = t.coerceAtLeast(0.0)
    return "%d:%06.3f".format((s / 60).toInt(), s - (s / 60).toInt() * 60)
}

private fun fmtDelta(d: Double): String = (if (d >= 0) "+" else "−") + "%.3f".format(abs(d))

private fun lerpColor(a: Color, b: Color, t: Float): Color {
    val k = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * k,
        green = a.green + (b.green - a.green) * k,
        blue = a.blue + (b.blue - a.blue) * k,
        alpha = 1f
    )
}

private val TyreColGreen = Color(0xFF3E723C)
private val TyreColYellow = Color(0xFFE0BD2F)
private val TyreColOrange = Color(0xFFE6791D)
private val TyreColRed = Color(0xFFC6351A)

/** Continuous Lap Rat 4-stage thermal/grip color ramp: turns bright orange in loaded corners and crimson red right at skid onset (>=0.96). */
private fun tyreChipColor(gripUsed: Float): Color = when {
    gripUsed <= 0.44f -> TyreColGreen
    gripUsed <= 0.68f -> lerpColor(TyreColGreen, TyreColYellow, (gripUsed - 0.44f) / 0.24f)
    gripUsed <= 0.94f -> lerpColor(TyreColYellow, TyreColOrange, (gripUsed - 0.68f) / 0.26f)
    else -> lerpColor(TyreColOrange, TyreColRed, (gripUsed - 0.94f) / 0.08f)
}

private fun ordinal(n: Int): String = when {
    n % 100 in 11..13 -> "${n}th"
    n % 10 == 1 -> "${n}st"
    n % 10 == 2 -> "${n}nd"
    n % 10 == 3 -> "${n}rd"
    else -> "${n}th"
}

private fun onKerb(g: TrackGeometry, s: Double, lat: Double): Boolean {
    if (abs(g.interp(g.curv, s)) < 0.004) return false
    val cl = abs(g.lineOffAt(s) + lat)
    return cl > g.halfWidth - 0.35 && cl < g.halfWidth + 1.4
}

private val PACE_OFFSETS = doubleArrayOf(0.980, 0.985, 0.989, 0.992, 0.995, 0.997, 0.999)

private fun pacePosition(expectedLap: Double, projected: Double): Int {
    var pos = 1
    for (f in PACE_OFFSETS) if (expectedLap * f < projected) pos++
    return pos
}

private fun HotLapSession.useFlying(): Boolean =
    mode != SessionMode.RACE || laps.isNotEmpty()

private class Popup(val title: String, val time: String, val delta: String?, val good: Boolean, val note: String? = null)
private class Toast(val title: String, val sub: String, val color: Color)

// ------------------------------------------------------------------ screen

@Composable
fun PlayScreen(
    spec: SessionSpec,
    sliderHoldMode: Boolean = false,
    onSliderHoldModeChange: (Boolean) -> Unit = {},
    onFinish: (HotLapSession) -> Unit,
    onSkipToRace: ((HotLapSession) -> Unit)? = null,
    onAbort: () -> Unit
) {
    val session = remember(spec) {
        HotLapSession(
            mode = spec.mode,
            track = spec.track,
            perf = spec.perf,
            attempts = GameData.QUALI_ATTEMPTS,
            totalLaps = if (spec.mode == SessionMode.PRACTICE) GameData.PRACTICE_LAPS else GameData.RACE_LAPS,
            raceOpponents = spec.raceOpponents,
            gridOrder = spec.grid,
            playerGridPos = spec.playerGridPos,
            playerTeamId = spec.teamId
        ).also { s ->
            s.begin()
            if (spec.mode == SessionMode.RACE) {
                val pGrid = if (spec.playerGridPos in 1..22) spec.playerGridPos else 12
                s.sim.lat = CareerSim.gridSlotCenterLat(pGrid) - spec.track.geom.lineOffAt(0.0)
            }
        }
    }
    val input = remember(spec) { InputController() }
    val world = remember(spec) { buildWorld(spec) }
    val textMeasurer = rememberTextMeasurer()
    val geom = spec.track.geom
    val teamColor = Color(GameData.teamById[spec.teamId]?.color ?: 0xFF1F5A3D)

    var tick by remember { mutableIntStateOf(0) }
    var fastForward by remember { mutableStateOf(false) }
    var showAbort by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(false) }
    val liveHoldMode by rememberUpdatedState(sliderHoldMode)
    var countdown by remember { mutableFloatStateOf(if (spec.mode == SessionMode.RACE) COUNTDOWN_START else 0f) }
    var shakeAmp by remember { mutableFloatStateOf(0f) }
    var gPitchDp by remember { mutableFloatStateOf(0f) }
    var timeSec by remember { mutableFloatStateOf(0f) }
    var zoomFrac by remember { mutableFloatStateOf(0f) }
    var toast by remember { mutableStateOf<Toast?>(null) }
    var toastLeft by remember { mutableFloatStateOf(0f) }
    var sectorPop by remember { mutableStateOf<Popup?>(null) }
    var sectorLeft by remember { mutableFloatStateOf(0f) }
    var lapPop by remember { mutableStateOf<Popup?>(null) }
    var lapLeft by remember { mutableFloatStateOf(0f) }
    var soundOn by remember { mutableStateOf(true) }

    // 64-bit frame-interpolated view state (eliminates fixed-step beat jitter between player & rivals)
    var viewS by remember(spec) { mutableDoubleStateOf(session.sim.s) }
    var viewLat by remember(spec) { mutableDoubleStateOf(session.sim.lat) }
    var viewV by remember(spec) { mutableDoubleStateOf(0.0) }
    var viewHead by remember(spec) { mutableDoubleStateOf(session.sim.noseHeading()) }
    var viewNoseHead by remember(spec) { mutableDoubleStateOf(session.sim.noseHeading()) }
    var viewElapsed by remember(spec) { mutableDoubleStateOf(0.0) }
    var viewAlpha by remember(spec) { mutableDoubleStateOf(1.0) }
    var visibleAheadMeters by remember(spec) { mutableFloatStateOf(95f) }
    val rivalSmoothLat = remember(spec) { HashMap<String, Double>(24) }
    val skidTrail = remember(spec) { SkidTrail() }
    val audio = remember(spec) { DriveAudio() }
    DisposableEffect(spec) {
        audio.start()
        onDispose { audio.stop() }
    }

    fun resetForAttempt() {
        input.value = 0f; input.target = 0f; input.dragging = false
        countdown = if (spec.mode == SessionMode.RACE) COUNTDOWN_START else 0f
        toast = null; toastLeft = 0f
        sectorPop = null; sectorLeft = 0f
        lapPop = null; lapLeft = 0f
        skidTrail.clear()
        rivalSmoothLat.clear()
        viewS = session.sim.s; viewLat = session.sim.lat; viewV = session.sim.v
        viewHead = session.sim.noseHeading()
        viewNoseHead = viewHead
        viewElapsed = session.elapsed
        viewAlpha = 1.0
    }

    LaunchedEffect(session) {
        var last = System.nanoTime()
        var acc = 0.0
        var consumed = 0
        var offShown = 0
        val sim = session.sim
        var prevS = sim.s
        var prevLat = sim.lat
        var prevV = sim.v
        var prevGamma = sim.gamma
        var prevYaw = sim.yaw
        var prevElapsed = session.elapsed
        var lastAttemptIdx = session.attemptIndex
        var lastPhase = session.phase
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000.0).coerceIn(0.0, 0.05)
                last = now
                if (toastLeft > 0f) toastLeft -= dt.toFloat()
                if (sectorLeft > 0f) sectorLeft -= dt.toFloat()
                if (lapLeft > 0f) lapLeft -= dt.toFloat()

                if (session.attemptIndex != lastAttemptIdx || (lastPhase != HotLapSession.Phase.RUNNING && session.phase == HotLapSession.Phase.RUNNING)) {
                    lastAttemptIdx = session.attemptIndex
                    prevS = sim.s; prevLat = sim.lat; prevV = sim.v
                    prevGamma = sim.gamma; prevYaw = sim.yaw; prevElapsed = session.elapsed
                    acc = 0.0
                }
                lastPhase = session.phase

                val flyingMode = spec.mode != SessionMode.RACE
                val blockingCountdown = !flyingMode && countdown > 0f
                val dialogPaused = showAbort || showControls

                if (dialogPaused) {
                    prevS = sim.s; prevLat = sim.lat; prevV = sim.v
                    prevGamma = sim.gamma; prevYaw = sim.yaw; prevElapsed = session.elapsed
                    acc = 0.0
                } else if (session.phase == HotLapSession.Phase.RUNNING) {
                    if (blockingCountdown) {
                        val nextCd = countdown - dt.toFloat()
                        countdown = nextCd
                        // Allow pre-staging throttle/brake freely during the 3-2-1 start countdown!
                        input.update(dt.toFloat())
                        if (nextCd <= 0f) {
                            session.forceStart()
                        }
                        prevS = sim.s; prevLat = sim.lat; prevV = sim.v
                        prevGamma = sim.gamma; prevYaw = sim.yaw; prevElapsed = session.elapsed
                        acc = 0.0
                    } else {
                        input.update(dt.toFloat())
                        val mul = if (fastForward) 2.0 else 1.0
                        acc += dt * mul
                        var guard = 0
                        while (acc >= FIXED_DT && guard < 24 && session.phase == HotLapSession.Phase.RUNNING) {
                            val before = sim.s
                            val lapCountBefore = session.laps.size
                            val wasApproaching = session.approaching
                            // Capture previous physics step state immediately before THIS single step
                            // so alpha = acc / FIXED_DT interpolates strictly over [T - FIXED_DT, T]
                            // across 0-step, 1-step, and 2-step frames alike!
                            prevS = sim.s
                            prevLat = sim.lat
                            prevV = sim.v
                            prevGamma = sim.gamma
                            prevYaw = sim.yaw
                            prevElapsed = session.elapsed

                            session.step(input.physicsInput(), FIXED_DT)

                            if (wasApproaching && !session.approaching) {
                                prevS = sim.s; prevLat = sim.lat; prevV = sim.v
                                prevGamma = sim.gamma; prevYaw = sim.yaw; prevElapsed = session.elapsed
                            }
                            // record world-space per-tyre asphalt skid marks at 100 Hz physics resolution
                            val (wx, wy) = geom.carPoint(sim.s, sim.lat)
                            skidTrail.record(wx, wy, sim.noseHeading(), sim.tyreSkid)
                            if (session.started && session.laps.size == lapCountBefore && session.phase == HotLapSession.Phase.RUNNING) {
                                for (k in 0..1) {
                                    val b = world.totalLen * (k + 1) / 3.0
                                    if (before < b && sim.s >= b) {
                                        val ref = when {
                                            session.previousLapGhost != null -> session.previousLapGhost!!.timeAtS(b)
                                            spec.mode != SessionMode.RACE -> world.paceRefAt(b)
                                            else -> world.refAt(session.useFlying(), b)
                                        }
                                        val d = session.lapClock - ref
                                        sectorPop = Popup("S${k + 1}", fmtLap(session.lapClock), fmtDelta(d), d <= 0.0)
                                        sectorLeft = 2.4f
                                    }
                                }
                            }
                            acc -= FIXED_DT
                            guard++
                        }
                        if (session.phase != HotLapSession.Phase.RUNNING) acc = 0.0
                    }
                } else {
                    input.target = 0f; input.dragging = false
                    input.update(dt.toFloat())
                    acc = 0.0
                }

                // interpolate BOTH the player car AND the race clock between [prev, curr] -> zero beat jitter!
                if (session.phase == HotLapSession.Phase.RUNNING && !blockingCountdown) {
                    val totalLen = geom.totalLen
                    var dsStep = sim.s - prevS
                    if (dsStep < -totalLen / 2) dsStep += totalLen
                    if (dsStep > totalLen / 2) dsStep -= totalLen
                    val alpha = (acc / FIXED_DT).coerceIn(0.0, 1.0)
                    val sDisp = (((prevS + dsStep * alpha) % totalLen) + totalLen) % totalLen
                    val lDisp = prevLat + (sim.lat - prevLat) * alpha
                    val vDisp = prevV + (sim.v - prevV) * alpha
                    var dg = sim.gamma - prevGamma
                    while (dg > Math.PI) dg -= 2 * Math.PI
                    while (dg < -Math.PI) dg += 2 * Math.PI
                    val gDisp = prevGamma + dg * alpha
                    val yDisp = prevYaw + (sim.yaw - prevYaw) * alpha
                    viewS = sDisp; viewLat = lDisp; viewV = vDisp
                    viewElapsed = prevElapsed + (session.elapsed - prevElapsed) * alpha
                    viewAlpha = alpha
                    // Smooth nose-up camera tracking (~15 Hz) filters out harsh angular snap-back
                    // spikes while keeping corner rotation responsive around the rear axle!
                    val travelHead = geom.lineHeadingAt(sDisp) + gDisp
                    val noseHead = travelHead + yDisp
                    viewNoseHead = noseHead
                    var dh = noseHead - viewHead
                    while (dh > Math.PI) dh -= 2 * Math.PI
                    while (dh < -Math.PI) dh += 2 * Math.PI
                    viewHead = viewHead + dh * (1.0 - kotlin.math.exp(-dt * 15.0))
                } else {
                    viewS = sim.s; viewLat = sim.lat; viewV = sim.v
                    viewHead = sim.noseHeading()
                    viewNoseHead = viewHead
                    viewElapsed = session.elapsed
                    viewAlpha = 1.0
                }

                // Tactile rumble strictly on kerbs, lock-ups, heavy scrub, and off-track (smooth on straights!)
                timeSec += dt.toFloat()
                val kerbAudio = onKerb(geom, viewS, viewLat)
                val lockRumble = max(if (sim.locked) 0.75f else 0f, (sim.frontLockFrac.toFloat() * 0.45f + sim.rearLockFrac.toFloat() * 0.40f))
                val wsRumble = if (sim.wheelspin) 0.24f else 0f
                val shakeTarget = lockRumble + wsRumble + sim.contactRumble + (if (sim.offTrack) 0.65f else 0f) + (if (kerbAudio) 0.32f else 0f)
                shakeAmp += (shakeTarget - shakeAmp) * (1f - kotlin.math.exp(-dt.toFloat() * 10f))
                val pitchTarget = (-sim.accelValue.toFloat() * 0.26f).coerceIn(-6f, 10f)
                gPitchDp += (pitchTarget - gPitchDp) * (1f - kotlin.math.exp(-dt.toFloat() * 7f))
                val sf = (viewV.toFloat() / session.perf.effectiveTopSpeed(spec.circuit.downforce).toFloat()).coerceIn(0f, 1f)
                zoomFrac += (sf - zoomFrac) * (1f - kotlin.math.exp(-dt.toFloat() * 4f))

                // audio follows the rendered state (using hysteresis gearbox from CarSim)
                audio.speedFrac = sf
                audio.rpm = sim.rpmFrac
                audio.gear = sim.gear
                audio.throttle = input.value.coerceAtLeast(0f)
                audio.brake = (-input.value).coerceAtLeast(0f)
                audio.locked = sim.locked
                audio.offTrack = sim.offTrack
                audio.kerb = kerbAudio
                val underSqueal = max(
                    ((sim.frontSlipRatio - 0.96) * 0.85).coerceIn(0.0, 1.0),
                    max(max(sim.frontLockFrac, sim.rearLockFrac) * 0.92, if (sim.wheelspin) 0.56 else 0.0)
                )
                audio.slide = max(max(abs(atan2(sim.latVel, max(viewV, 15.0))) * 2.5, abs(sim.yaw) * 0.9), underSqueal).toFloat().coerceIn(0f, 1f)
                audio.running = !dialogPaused && session.phase == HotLapSession.Phase.RUNNING &&
                        ((!blockingCountdown && session.started) || (blockingCountdown && input.value > 0.04f))

                if (session.pendingPracticeOffToast) {
                    session.pendingPracticeOffToast = false
                    toast = Toast("TRACK LIMITS", "NOT ENFORCED · LAP STILL COUNTS", HudAmber)
                    toastLeft = 2.2f
                }

                while (consumed < session.events.size) {
                    val ev = session.events[consumed++]
                    when (ev.kind) {
                        EventKind.OFF_TRACK -> {
                            when (session.mode) {
                                SessionMode.QUALIFYING -> {
                                    toast = Toast("TRACK LIMITS", "LAP INVALIDATED", HudRed)
                                    toastLeft = 2.4f
                                }
                                SessionMode.RACE -> {
                                    offShown = if (session.offCount == 0) 3 else session.offCount
                                    toast = Toast(
                                        "TRACK LIMITS ×$offShown/${GameData.TRACK_LIMIT_OFFS}",
                                        if (offShown >= GameData.TRACK_LIMIT_OFFS) "+3.0s ADDED TO RACE TIME"
                                        else "3RD OFF = +3.0s ON FINAL TIME",
                                        if (offShown >= GameData.TRACK_LIMIT_OFFS) HudRed else HudInk
                                    )
                                    toastLeft = 2.4f
                                }
                                SessionMode.PRACTICE -> { /* track limits are not policed in practice */ }
                            }
                        }
                        EventKind.PENALTY -> {
                            toast = Toast("TRACK LIMITS ×3", "+3.0s PENALTY · FINAL RACE TIME", HudRed)
                            toastLeft = 2.4f
                            offShown = 0
                        }
                        EventKind.LOCKUP -> {
                            toast = Toast("LOCK-UP", "Ease off the brake — wheels locked", HudAmber)
                            toastLeft = 1.4f
                        }
                        EventKind.CONTACT -> {
                            toast = Toast("CONTACT", ev.message, HudAmber)
                            toastLeft = 1.6f
                        }
                        EventKind.CRASH -> {
                            if (session.crashed) {
                                val sub = if (ev.message.startsWith("Collided")) ev.message else "Into the wall"
                                toast = Toast("CRASH", sub, HudRed)
                                toastLeft = 2.2f
                            } else {
                                toast = Toast("INCIDENT AHEAD", ev.message, HudAmber)
                                toastLeft = 2.2f
                            }
                        }
                        EventKind.SPIN -> {
                            if (session.mode == SessionMode.RACE) {
                                toast = Toast("SPIN!", "Lift off throttle to let the tyres regrip", HudAmber)
                                toastLeft = 2.0f
                            }
                        }
                        EventKind.LAP -> {
                            if (session.mode != SessionMode.QUALIFYING) {
                                val rec = session.laps.last()
                                val best = session.laps.minOf { it.time } >= rec.time - 1e-9
                                lapPop = Popup(
                                    "LAP ${session.laps.size}" + (if (best) " · BEST" else ""),
                                    fmtLap(rec.time), null, true,
                                    if (rec.penalty > 0) "+%.1fs track limits".format(rec.penalty) else null
                                )
                                lapLeft = 2.4f
                            }
                        }
                        else -> {}
                    }
                }
                tick++
            }
        }
    }

    val sim = session.sim
    val t = tick
    val running = session.phase == HotLapSession.Phase.RUNNING
    val started = session.started
    val flying = session.useFlying()
    val prevGhost = session.previousLapGhost
    val usingPaceCar = spec.mode != SessionMode.RACE && prevGhost == null
    val expectedLap = when {
        prevGhost != null -> prevGhost.lapTime
        usingPaceCar -> world.paceRefAt(world.totalLen)
        else -> world.refAt(flying, world.totalLen)
    }
    val refAtNow = when {
        prevGhost != null -> prevGhost.timeAtS(sim.s)
        usingPaceCar -> world.paceRefAt(sim.s)
        else -> world.refAt(flying, sim.s)
    }
    val liveDelta = if (running && started) session.lapClock - refAtNow else 0.0
    val projected = expectedLap + liveDelta
    val pacePos = pacePosition(world.refAt(flying, world.totalLen), world.refAt(flying, world.totalLen) + (if (running && started) session.lapClock - world.refAt(flying, sim.s) else 0.0))
    val viewSd = viewS
    val viewLatd = viewLat
    val viewVd = viewV
    val carPt = geom.carPoint(viewSd, viewLatd)
    val carX = carPt.first
    val carY = carPt.second
    val head = viewHead
    val noseHead = viewNoseHead
    val kerbNow = onKerb(geom, viewSd, viewLatd)
    val speedFrac = (viewVd / session.perf.effectiveTopSpeed(spec.circuit.downforce)).coerceIn(0.0, 1.0).toFloat()

    // Live 22-car grid & on-track rivals for Race mode (using frame-interpolated viewElapsed!)
    val rawPlayerLap = if (session.laps.size > 0 && viewSd > world.totalLen * 0.75 && sim.s < world.totalLen * 0.25) {
        session.laps.size - 1
    } else {
        session.laps.size
    }
    val playerTotalDist = rawPlayerLap * world.totalLen + viewSd
    val playerCenterLat = geom.lineOffAt(viewSd) + viewLatd
    val rivalPoses: List<RivalTrackPose> = if (spec.mode == SessionMode.RACE) {
        if (session.liveRivals.isNotEmpty()) {
            // Live physics-stepped rivals with real F1 straightaway speed & bidirectional slipstream,
            // interpolated with the exact same viewAlpha as the player car -> zero relative jitter!
            session.interpolatedRivalPoses(if (started) viewAlpha else 1.0)
        } else {
            CareerSim.computeRivalPoses(
                geom = geom,
                refStand = world.refStand,
                refFly = world.refFly,
                opponents = spec.raceOpponents,
                grid = spec.grid,
                playerTeamId = spec.teamId,
                playerGridPos = spec.playerGridPos,
                raceElapsed = if (started) viewElapsed else 0.0,
                playerS = viewSd,
                playerCenterLat = playerCenterLat
            )
        }
    } else emptyList()

    val livePos = if (spec.mode == SessionMode.RACE) {
        if (!started) {
            if (spec.playerGridPos in 1..22) spec.playerGridPos else 12
        } else if (session.phase == HotLapSession.Phase.FINISHED) {
            CareerSim.liveRacePosition(spec.raceOpponents, session.raceLapsTotal(), session.laps.size)
        } else {
            1 + rivalPoses.count { !it.retired && it.totalDist > playerTotalDist }
        }
    } else pacePos

    // travel direction vs the line (gamma) and nose vs travel (yaw): the car visibly points into a
    // slide and rotates with the tail stepping out
    val underSlide = ((sim.frontSlipRatio - 1.04) * 0.75).coerceIn(0.0, 1.0)
    val slideAmt = max(abs(sim.yaw) * 1.4, max(underSlide, max(sim.frontLockFrac, sim.rearLockFrac))).coerceIn(0.0, 1.0).toFloat()
    val slidingNow = sim.sliding || sim.locked
    // Slider is active throughout RUNNING — including the 3-2-1 start countdown & flying run-up
    val controlsActive = running
    val cdNumber = when {
        !running -> 0
        session.approaching -> {
            // countdown tied to how far the car still is from the start/finish line
            val remain = ((world.totalLen - viewSd) + world.totalLen) % world.totalLen
            val tLeft = remain / max(viewVd, 12.0)
            ceil(max(tLeft, 0.01)).toInt().coerceIn(1, 3)
        }
        spec.mode == SessionMode.RACE && countdown > 0f -> ceil(countdown).toInt().coerceIn(1, 3)
        else -> 0
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MapBg)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(MapBg)

            // faint verge band tint for depth
            drawRect(MapVerge.copy(alpha = 0.35f), topLeft = Offset.Zero, size = Size(w, h))

            // Lap Rat speed portrayal: tight FOV (54 m -> 65 m) + centered 69% car anchor so the
            // car maintains long forward sightlines while staying completely clear of the bottom-left HUD card
            val camScale = w / (54f + 11f * zoomFrac)
            val shake = shakeAmp.dp.toPx()
            val fx = w * 0.50f + sin(timeSec * 34f) * shake
            val fy = h * 0.69f - gPitchDp.dp.toPx() + cos(timeSec * 29f) * shake
            val carLen = max(CAR_RENDER_LEN_M * camScale, 19.dp.toPx())
            val carW = carLen * CAR_RENDER_ASPECT
            val rearOffScreen = carLen * CAR_REAR_AXLE_FRAC
            val rearOffWorld = (rearOffScreen / max(camScale, 1e-3f)).toDouble()
            val rearScreenX = fx
            val rearScreenY = fy + rearOffScreen
            val rearWorldX = carX - cos(noseHead) * rearOffWorld
            val rearWorldY = carY - sin(noseHead) * rearOffWorld

            visibleAheadMeters = (h * 0.69f) / max(camScale, 1f)
            val rotDeg = (-Math.toDegrees(head) - 90.0).toFloat()

            withTransform({
                translate(rearScreenX, rearScreenY)
                rotate(rotDeg, pivot = Offset.Zero)
                scale(camScale, camScale, pivot = Offset.Zero)
                translate(-rearWorldX.toFloat(), -rearWorldY.toFloat())
            }) {
                val hw = geom.halfWidth.toFloat()
                val runoff = geom.runoff.toFloat()
                val corridor = (hw + runoff) * 2f

                // barrier rim + concrete run-off corridor
                drawPath(world.center, MapBarrier, style = Stroke(corridor + 0.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(world.center, MapRunoff, style = Stroke(corridor, cap = StrokeCap.Round, join = StrokeJoin.Round))
                // painted run-off strips at corners
                val paintW = (geom.runoff * 0.92).toFloat()
                for ((path, col) in world.paint) {
                    drawPath(path, col.copy(alpha = 0.94f), style = Stroke(paintW, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                // scenery blocks
                for ((path, col) in world.buildings) drawPath(path, col.copy(alpha = 0.88f))
                // track edge (white line under asphalt)
                drawPath(world.center, MapWhite, style = Stroke(hw * 2f + 0.55f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(world.center, MapAsphalt, style = Stroke(hw * 2f - 0.25f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                // start/finish chequer + FIA starting grid boxes
                for ((path, col) in world.checker) drawPath(path, col)
                for (gb in world.gridBoxes) {
                    drawPath(gb, MapWhite.copy(alpha = 0.78f), style = Stroke(0.22f, cap = StrokeCap.Square, join = StrokeJoin.Miter))
                }
                // kerbs
                for (c in world.curbs) drawLine(c.color, Offset(c.x1, c.y1), Offset(c.x2, c.y2), strokeWidth = c.w, cap = StrokeCap.Butt)
                // racing line (subtle painted guide, not a rail)
                drawPath(world.line, MapLine.copy(alpha = 0.72f), style = Stroke(0.26f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                // persistent world-space per-tyre dark rubber tracks (LF, RF, LR, RR — synchronized 1:1 with red tyre chips!)
                val sc = skidTrail.count
                if (sc > 0) {
                    val cap = skidTrail.x1.size
                    val oldest = (skidTrail.head - sc + cap) % cap
                    for (k in 0 until sc) {
                        val idx = (oldest + k) % cap
                        val ageFade = ((k + 1).toFloat() / sc).coerceIn(0.32f, 1f)
                        drawLine(
                            Color(0xFF1A1D1F).copy(alpha = skidTrail.alpha[idx] * ageFade),
                            Offset(skidTrail.x1[idx], skidTrail.y1[idx]),
                            Offset(skidTrail.x2[idx], skidTrail.y2[idx]),
                            strokeWidth = 0.24f,
                            cap = StrokeCap.Round
                        )
                    }
                }
                // braking boards: strictly the upcoming braking corner's boards on the right-hand
                // side, kept visible until they scroll cleanly off the bottom edge behind the car
                val targetBrakeCorner = world.nextBrakingCorner(viewSd)?.first
                if (targetBrakeCorner != null) {
                    for (b in world.boards) {
                        if (b.cornerNum != targetBrakeCorner.num) continue
                        val signedRel = world.signedDeltaS(viewSd, b.s)
                        if (signedRel in -48.0..380.0) {
                            drawBoard(b)
                        }
                    }
                }
            }

            // 21 rival F1 cars + upright driver code badges rendered directly in camera-relative
            // 64-bit Double deltas (eliminates large-world-coordinate 32-bit Float Canvas jitter!)
            if (rivalPoses.isNotEmpty()) {
                val rotRad = Math.toRadians(rotDeg.toDouble())
                val cosR = cos(rotRad)
                val sinR = sin(rotRad)
                val rivalScreenLen = carLen
                val rivalScreenW = carW
                val tagStyle = TextStyle(fontSize = 8.5.sp, fontWeight = FontWeight.ExtraBold, color = HudInk)
                val placedPills = ArrayList< androidx.compose.ui.geometry.Rect >(12)
                for (rp in rivalPoses) {
                    val dx = rp.worldX - rearWorldX
                    val dy = rp.worldY - rearWorldY
                    val dist2 = dx * dx + dy * dy
                    if (dist2 > 280.0 * 280.0) continue
                    val sx = (rearScreenX + (dx * cosR - dy * sinR) * camScale).toFloat()
                    val sy = (rearScreenY + (dx * sinR + dy * cosR) * camScale).toFloat()
                    if (sx < -rivalScreenLen || sx > w + rivalScreenLen || sy < -rivalScreenLen || sy > h + rivalScreenLen) continue

                    val rCol = Color(GameData.teamById[rp.teamId]?.color ?: 0xFF555555)
                    val bodyCol = if (rp.retired) rCol.copy(alpha = 0.58f) else rCol
                    var relHead = rp.heading - head
                    while (relHead > Math.PI) relHead -= 2.0 * Math.PI
                    while (relHead < -Math.PI) relHead += 2.0 * Math.PI
                    val screenRotDeg = Math.toDegrees(relHead).toFloat()
                    rotate(screenRotDeg, pivot = Offset(sx, sy)) {
                        drawCar(Offset(sx, sy), rivalScreenLen, rivalScreenW, bodyCol, brake = 0f, steer = rp.steer.toFloat())
                    }

                    if (dist2 <= 140.0 * 140.0 && sx in 16f..(w - 16f) && sy in 16f..(h - 16f)) {
                        val label = if (rp.retired) "${rp.code} DNF" else rp.code
                        val layout = textMeasurer.measure(label, style = tagStyle)
                        val padX = 5.dp.toPx()
                        val padY = 1.5.dp.toPx()
                        val dotW = 4.dp.toPx()
                        val pillW = layout.size.width + padX * 2 + dotW + 3.dp.toPx()
                        val pillH = layout.size.height + padY * 2
                        val px = sx - pillW * 0.5f
                        var py = sy - rivalScreenLen * 0.58f - pillH - 3.dp.toPx()
                        var attempts = 0
                        while (attempts < 3) {
                            val cand = androidx.compose.ui.geometry.Rect(px - 2f, py - 1f, px + pillW + 2f, py + pillH + 1f)
                            val hit = placedPills.firstOrNull { it.overlaps(cand) } ?: break
                            py = hit.top - pillH - 2.dp.toPx()
                            attempts++
                        }
                        placedPills.add(androidx.compose.ui.geometry.Rect(px, py, px + pillW, py + pillH))
                        drawRoundRect(
                            HudBg.copy(alpha = 0.90f),
                            topLeft = Offset(px, py),
                            size = Size(pillW, pillH),
                            cornerRadius = CornerRadius(4.dp.toPx())
                        )
                        drawRoundRect(
                            rCol,
                            topLeft = Offset(px + 3.dp.toPx(), py + 2.5.dp.toPx()),
                            size = Size(dotW, pillH - 5.dp.toPx()),
                            cornerRadius = CornerRadius(2.dp.toPx())
                        )
                        drawText(
                            textLayoutResult = layout,
                            topLeft = Offset(px + padX + dotW + 2.dp.toPx(), py + padY)
                        )
                    }
                }
            }

            // On-track reference car during Practice & Qualifying hot laps:
            // Lap 1 = FIA Mercedes-AMG GT Pace Car; once >= 1 lap is completed, switches to your F1 Ghost Car!
            if (spec.mode != SessionMode.RACE && started && running) {
                val rotRad = Math.toRadians(rotDeg.toDouble())
                val cosR = cos(rotRad)
                val sinR = sin(rotRad)
                val ghostClock = (session.lapClock - (session.elapsed - viewElapsed)).coerceAtLeast(0.0)
                val ghostX: Double
                val ghostY: Double
                val ghostHead: Double
                if (prevGhost != null) {
                    val pose = prevGhost.poseAt(ghostClock)
                    val pt = geom.carPoint(pose.s, pose.lat)
                    ghostX = pt.first
                    ghostY = pt.second
                    ghostHead = pose.heading
                } else {
                    val paceS = world.paceSAt(ghostClock)
                    val pt = geom.carPoint(paceS, 0.0)
                    ghostX = pt.first
                    ghostY = pt.second
                    ghostHead = geom.lineHeadingAt(paceS)
                }
                val dx = ghostX - rearWorldX
                val dy = ghostY - rearWorldY
                if (dx * dx + dy * dy <= 280.0 * 280.0) {
                    val gx = (rearScreenX + (dx * cosR - dy * sinR) * camScale).toFloat()
                    val gy = (rearScreenY + (dx * sinR + dy * cosR) * camScale).toFloat()
                    var relH = ghostHead - head
                    while (relH > Math.PI) relH -= 2.0 * Math.PI
                    while (relH < -Math.PI) relH += 2.0 * Math.PI
                    rotate(Math.toDegrees(relH).toFloat(), pivot = Offset(gx, gy)) {
                        if (prevGhost != null) {
                            drawGhostCar(Offset(gx, gy), carLen, carW)
                        } else {
                            drawPaceCarAmgGt(Offset(gx, gy), carLen, carW, timeSec)
                        }
                    }
                }
            }

            // ------- player car: crisp upright Lap Rat nose-up framing (no cartoon puff smoke circles;
            //         sliding is portrayed cleanly via crisp dark world rubber tracks & diagonal road motion!)
            var carRelCam = noseHead - head
            while (carRelCam > Math.PI) carRelCam -= 2.0 * Math.PI
            while (carRelCam < -Math.PI) carRelCam += 2.0 * Math.PI
            val playerRotDeg = Math.toDegrees(carRelCam).toFloat().coerceIn(-28f, 28f)
            rotate(playerRotDeg, pivot = Offset(rearScreenX, rearScreenY)) {
                drawCar(Offset(fx, fy), carLen, carW, teamColor, (-input.value).coerceIn(0f, 1f), steer = sim.steer.toFloat())
            }
            if (sim.offTrack && viewVd > 8.0) {
                for (i in 0 until 4) {
                    val ph = ((t * 0.045f + i * 0.25f) % 1f)
                    val a = (1f - ph) * 0.36f
                    val bx = fx + sin(i * 2.1f + t * 0.2f) * carW * 0.7f
                    val by = fy + carLen * 0.3f + ph * carLen * 1.3f
                    drawCircle(MapRunoff.copy(alpha = a), radius = carW * (0.22f + ph * 0.65f), center = Offset(bx, by))
                }
            }
        }

        // drag anywhere left of the slider = relative throttle/brake (full travel over 15% of screen height)
        Box(
            Modifier.matchParentSize().padding(end = 104.dp).pointerInput(spec) {
                detectDragGestures(
                    onDragStart = { input.dragging = true },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        if (session.phase == HotLapSession.Phase.RUNNING) {
                            input.target = (input.target - dragAmount.y / (size.height * 0.15f)).coerceIn(-1f, 1f)
                        }
                    },
                    onDragEnd = { input.onRelease(liveHoldMode) },
                    onDragCancel = { input.onRelease(liveHoldMode) }
                )
            }
        )

        // ------------------------------------------------------------ HUD
        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {

            // top-left round buttons
            Column(
                Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                RoundBtn("✕") { showAbort = true }
                if (spec.mode != SessionMode.RACE && running) {
                    RoundBtn("↻") {
                        session.beginAttempt()
                        resetForAttempt()
                        tick++
                    }
                }
                RoundBtn("2×", active = fastForward) { fastForward = !fastForward }
                RoundBtn("♪", active = soundOn) { soundOn = !soundOn; audio.enabled = soundOn }
                RoundBtn("⚙", active = sliderHoldMode) { showControls = true }
            }

            // next corner is always relative to the rendered car (so the run-up shows T1 counting down)
            val cornerInfo = world.nextCorner(viewSd)
            TrackPanel(
                spec, world, cornerInfo, carX, carY, teamColor, rivalPoses,
                Modifier.align(Alignment.TopEnd).padding(end = 10.dp, top = 6.dp)
            )

            // Lap Rat top-edge upcoming distance-board preview (^ 300 -> ^ 200 -> ^ 100):
            // warns you before each board enters the top of the viewport at 300+ kph, then hands off
            // to the next board the moment the physical roadside sign scrolls onto the screen.
            val previewBoardLabel = run {
                if (!running || cdNumber > 0) null
                else if (abs(geom.interp(geom.curv, viewSd)) >= 0.0065) null
                else {
                    val target = world.nextBrakingCorner(viewSd)?.first
                    if (target == null) null
                    else {
                        val topEdgeM = visibleAheadMeters.toDouble()
                        var nearestOffscreen: Board? = null
                        var nearestDist = Double.MAX_VALUE
                        for (b in world.boards) {
                            if (b.cornerNum != target.num) continue
                            val rel = world.signedDeltaS(viewSd, b.s)
                            if (rel > topEdgeM + 2.0 && rel <= topEdgeM + 175.0 && rel < nearestDist) {
                                nearestDist = rel
                                nearestOffscreen = b
                            }
                        }
                        nearestOffscreen?.label
                    }
                }
            }
            if (previewBoardLabel != null) {
                Box(
                    Modifier.fillMaxWidth().padding(top = 8.dp, end = 24.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFFFBF9F3))
                            .border(1.4.dp, Color(0xFF23272A), RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    ) {
                        Text(
                            "∧ $previewBoardLabel",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = HudInk,
                            letterSpacing = 0.5.sp
                        )
                    }
                }
            }

            // countdown (race: pre-start 3-2-1; flying laps: 3-2-1 over the run-up to the line)
            if (running && cdNumber > 0) {
                Box(
                    Modifier.align(Alignment.Center).offset(y = (-136).dp)
                        .size(width = 150.dp, height = 132.dp)
                        .clip(RoundedCornerShape(26.dp)).background(HudBg),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "$cdNumber",
                        fontSize = 104.sp, fontWeight = FontWeight.Bold, color = HudInk
                    )
                }
            }

            // onboarding tooltip: stays up until the player launches (also shown under the countdown, like Lap Rat)
            if (running && (!started || (session.laps.isEmpty() && session.lapClock < 0.05))) {
                Column(
                    Modifier.align(Alignment.Center).offset(y = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Column(
                        Modifier.clip(RoundedCornerShape(18.dp)).background(HudBg).padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("◎", color = HudBlue, fontSize = 18.sp)
                            HSpace(8.dp)
                            Text("The car steers itself", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = HudInk)
                        }
                        VSpace(7.dp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("⇅", color = HudBlue, fontSize = 18.sp)
                            HSpace(8.dp)
                            Text("You control the speed", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = HudInk)
                        }
                        VSpace(6.dp)
                        Text(
                            when {
                                cdNumber > 0 -> "Pre-stage throttle on the slider during 3-2-1!"
                                sliderHoldMode -> "Drag up = throttle · down = brake · slider holds position"
                                else -> "Drag up = throttle · down = brake · release = coast"
                            },
                            fontSize = 10.sp, color = HudSoft, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // toasts (track limits, lock-up, crash) — centred over the track, clear of the top-right panel
            if (toastLeft > 0f && toast != null) {
                val alpha = (toastLeft / 0.35f).coerceIn(0f, 1f)
                Box(
                    Modifier.fillMaxWidth().padding(top = 62.dp, end = 136.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        Modifier.widthIn(max = 214.dp)
                            .clip(RoundedCornerShape(16.dp)).background(HudBg.copy(alpha = 0.96f * alpha))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(toast!!.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = HudInk.copy(alpha = alpha), letterSpacing = 0.4.sp, textAlign = TextAlign.Center)
                        Text(toast!!.sub, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = (if (toast!!.color == HudInk) HudAmber else toast!!.color).copy(alpha = alpha), letterSpacing = 0.2.sp, textAlign = TextAlign.Center)
                    }
                }
            }

            // sector popup
            if (sectorLeft > 0f && sectorPop != null) {
                val p = sectorPop!!
                val alpha = (sectorLeft / 0.35f).coerceIn(0f, 1f)
                Box(
                    Modifier.fillMaxWidth().padding(top = 132.dp, end = 136.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        Modifier.clip(RoundedCornerShape(18.dp)).background(HudBg.copy(alpha = 0.96f * alpha))
                            .padding(horizontal = 22.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(p.title, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = HudSoft.copy(alpha = alpha), letterSpacing = 1.sp)
                        Text(p.time, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = HudInk.copy(alpha = alpha))
                        if (p.delta != null) {
                            VSpace(2.dp)
                            Text(
                                p.delta,
                                fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = alpha),
                                modifier = Modifier.clip(RoundedCornerShape(7.dp))
                                    .background((if (p.good) HudGreen else HudRed).copy(alpha = alpha))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            // lap popup
            if (lapLeft > 0f && lapPop != null) {
                val p = lapPop!!
                val alpha = (lapLeft / 0.35f).coerceIn(0f, 1f)
                Box(
                    Modifier.fillMaxWidth().padding(top = 86.dp, end = 136.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        Modifier.clip(RoundedCornerShape(18.dp)).background(HudBg.copy(alpha = 0.96f * alpha))
                            .padding(horizontal = 22.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(p.title, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = HudSoft.copy(alpha = alpha), letterSpacing = 1.sp)
                        Text(p.time, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = HudInk.copy(alpha = alpha))
                        if (p.note != null) Text(p.note, fontSize = 11.sp, color = HudRed.copy(alpha = alpha), fontWeight = FontWeight.Bold)
                    }
                }
            }

            // throttle / brake slider: lower-right, Lap Rat position; the thumb sits exactly under the finger
            ThrottleSlider(
                input.value, controlsActive, sliderHoldMode, input,
                Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 20.dp).width(96.dp).fillMaxHeight(0.42f)
            )

            // bottom-left driver card (compact footprint tucked into the left verge, clear of the car)
            DriverCard(
                spec, session, sim, world, livePos, pacePos, liveDelta, started, input.value, viewVd,
                slideAmt, slidingNow,
                Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 10.dp)
            )

            // ------------------------------------------------------------ overlays
            if (session.phase == HotLapSession.Phase.BETWEEN_ATTEMPTS) {
                val voided = session.crashed || session.voidReason != null
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)), contentAlignment = Alignment.Center) {
                    SoftCard(Modifier.fillMaxWidth().padding(24.dp), padding = 20.dp) {
                        Column {
                            Label(
                                when {
                                    spec.mode == SessionMode.PRACTICE -> "LAP FAILED · PRACTICE ${min(session.attemptIndex + 1, session.totalLaps)} OF ${session.totalLaps}"
                                    voided -> "LAP FAILED · QUALIFYING ${session.attemptIndex + 1} OF ${session.attempts}"
                                    else -> "Qualifying · lap ${session.attemptIndex + 1} of ${session.attempts}"
                                },
                                color = if (voided) HudRed else InkSoft
                            )
                            VSpace(4.dp)
                            val headline = if (voided) {
                                val h = session.voidHeadline ?: "Lap void"
                                if (h.startsWith("Spun")) "↻ $h" else h
                            } else "Lap recorded"
                            SerifTitle(headline, size = 26, color = if (voided && headline.startsWith("↻")) HudRed else Ink)
                            VSpace(6.dp)
                            if (voided) {
                                Text(session.voidReason ?: "This attempt will not set a time.", fontSize = 13.sp, color = InkSoft, lineHeight = 18.sp)
                                if (!spec.live && session.crashDamageCostM > 0.0) {
                                    VSpace(4.dp)
                                    Text(
                                        "Cost-cap repair bill so far: −\$%.2fM".format(session.crashDamageCostM),
                                        fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wine
                                    )
                                }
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
                            if (spec.mode == SessionMode.PRACTICE) {
                                val nextLapNum = min(session.attemptIndex + 2, session.totalLaps)
                                PrimaryButton(
                                    "Continue — lap $nextLapNum of ${session.totalLaps}",
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    session.startNextAttempt()
                                    resetForAttempt()
                                    tick++
                                }
                                VSpace(8.dp)
                                GhostButton("End practice", height = 46.dp, modifier = Modifier.fillMaxWidth()) {
                                    session.abandon()
                                    onFinish(session)
                                }
                            } else {
                                PrimaryButton(
                                    "Start lap ${session.attemptIndex + 2} of ${session.attempts}",
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    session.startNextAttempt()
                                    resetForAttempt()
                                    tick++
                                }
                                if (onSkipToRace != null && session.bestLapTime() > 0.0) {
                                    VSpace(8.dp)
                                    GhostButton(
                                        "Skip to race →",
                                        height = 46.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        onSkipToRace(session)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (session.phase == HotLapSession.Phase.FINISHED) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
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
                                spec.mode == SessionMode.PRACTICE && session.crashed && session.laps.isEmpty() -> "Crashed out"
                                spec.mode == SessionMode.PRACTICE -> "Practice complete"
                                session.crashed && session.laps.isEmpty() -> "Qualifying complete"
                                else -> "Qualifying complete"
                            }
                            SerifTitle(title, size = 28)
                            Text("${spec.circuit.circuitName} · ${spec.circuit.gpName}", fontSize = 12.sp, color = InkSoft)
                            VSpace(12.dp)
                            StatRow {
                                StatCell("Laps", "${session.laps.size}")
                                StatCell("Best lap", if (session.bestLapTime() > 0) HotLapSession.formatLap(session.bestLapTime()) else "—")
                                StatCell("Dev points", "+${session.laps.size}", valueColor = Forest)
                            }
                            if (session.voidReason != null && (spec.mode == SessionMode.QUALIFYING || session.crashed)) {
                                VSpace(8.dp)
                                Text(
                                    (session.voidHeadline?.let { "$it — " } ?: "") + session.voidReason!!,
                                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Wine, lineHeight = 17.sp
                                )
                            }
                            if (spec.mode == SessionMode.RACE && session.racePenaltySec > 0) {
                                VSpace(8.dp)
                                Text(
                                    "+%.1fs track-limits penalty added to your race time".format(session.racePenaltySec),
                                    fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wine
                                )
                            }
                            if (!spec.live && session.crashDamageCostM > 0.0) {
                                VSpace(8.dp)
                                Text(
                                    "−\$%.2fM in crash repair parts charged to your \$215M cost-cap budget".format(session.crashDamageCostM),
                                    fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Wine
                                )
                            }
                            VSpace(10.dp)
                            Text(
                                when {
                                    session.crashed && spec.mode == SessionMode.RACE ->
                                        if (session.voidHeadline?.startsWith("Collided") == true)
                                            "Heavy car-to-car damage ends your race. No laps from this session score championship points."
                                        else
                                            "Wall contact ends your race. No laps from this session score championship points."
                                    spec.mode == SessionMode.QUALIFYING && session.bestLapTime() <= 0 ->
                                        "No valid time. You will start from the back of the grid."
                                    spec.mode == SessionMode.QUALIFYING ->
                                        "Your best lap sets the grid. Every completed lap earns a development point."
                                    spec.mode == SessionMode.PRACTICE ->
                                        "Every completed lap earns a development point."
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

    if (showControls) {
        ControlsSettingsDialog(
            sliderHoldMode = sliderHoldMode,
            onSelectHoldMode = { hold ->
                onSliderHoldModeChange(hold)
                if (!hold && !input.dragging) {
                    input.target = 0f
                    input.value = 0f
                }
            },
            onDismiss = { showControls = false }
        )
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

// ------------------------------------------------------------------ drawing

private fun DrawScope.drawCar(c: Offset, len: Float, w: Float, team: Color, brake: Float = 0f, steer: Float = 0f) {
    val x = c.x
    val y = c.y
    val steerDeg = Math.toDegrees(steer.toDouble()).toFloat().coerceIn(-26f, 26f)
    val carbon = Color(0xFF161918)
    val carbonMid = Color(0xFF282D2B)
    val tyre = Color(0xFF0E100F)

    // FIA rear rain / brake light glow at the diffuser tail
    if (brake > 0.04f) {
        drawCircle(
            Color(0xFFFF3B30).copy(alpha = 0.28f + 0.52f * brake),
            radius = w * (0.22f + 0.16f * brake),
            center = Offset(x, y + len * 0.48f)
        )
    }

    // Soft ground-effect shadow fitted strictly within the 2026 car footprint (±0.48 * w)
    drawOval(
        Color.Black.copy(alpha = 0.22f),
        topLeft = Offset(x - w * 0.47f, y - len * 0.44f),
        size = Size(w * 0.94f, len * 0.93f)
    )

    // ---- carbon Venturi underfloor & rear diffuser tunnel ----
    val floor = Path().apply {
        moveTo(x - w * 0.17f, y - len * 0.16f)
        lineTo(x + w * 0.17f, y - len * 0.16f)
        lineTo(x + w * 0.41f, y - len * 0.08f)
        lineTo(x + w * 0.39f, y + len * 0.18f)
        lineTo(x + w * 0.22f, y + len * 0.25f)
        lineTo(x + w * 0.16f, y + len * 0.45f)
        lineTo(x - w * 0.16f, y + len * 0.45f)
        lineTo(x - w * 0.22f, y + len * 0.25f)
        lineTo(x - w * 0.39f, y + len * 0.18f)
        lineTo(x - w * 0.41f, y - len * 0.08f)
        close()
    }
    drawPath(floor, carbon)
    drawPath(floor, carbonMid, style = Stroke(w * 0.028f))

    // ---- exposed carbon double-wishbone suspension arms (front & rear) ----
    val armStroke = (w * 0.042f).coerceAtLeast(1f)
    // front upper wishbones + pushrods
    drawLine(carbonMid, Offset(x - w * 0.08f, y - len * 0.32f), Offset(x - w * 0.39f, y - len * 0.275f), strokeWidth = armStroke, cap = StrokeCap.Round)
    drawLine(carbonMid, Offset(x - w * 0.10f, y - len * 0.22f), Offset(x - w * 0.39f, y - len * 0.265f), strokeWidth = armStroke, cap = StrokeCap.Round)
    drawLine(carbonMid, Offset(x + w * 0.08f, y - len * 0.32f), Offset(x + w * 0.39f, y - len * 0.275f), strokeWidth = armStroke, cap = StrokeCap.Round)
    drawLine(carbonMid, Offset(x + w * 0.10f, y - len * 0.22f), Offset(x + w * 0.39f, y - len * 0.265f), strokeWidth = armStroke, cap = StrokeCap.Round)
    // rear wishbones + toe links
    drawLine(carbonMid, Offset(x - w * 0.09f, y + len * 0.23f), Offset(x - w * 0.38f, y + len * 0.28f), strokeWidth = armStroke, cap = StrokeCap.Round)
    drawLine(carbonMid, Offset(x - w * 0.07f, y + len * 0.34f), Offset(x - w * 0.38f, y + len * 0.295f), strokeWidth = armStroke, cap = StrokeCap.Round)
    drawLine(carbonMid, Offset(x + w * 0.09f, y + len * 0.23f), Offset(x + w * 0.38f, y + len * 0.28f), strokeWidth = armStroke, cap = StrokeCap.Round)
    drawLine(carbonMid, Offset(x + w * 0.07f, y + len * 0.34f), Offset(x + w * 0.38f, y + len * 0.295f), strokeWidth = armStroke, cap = StrokeCap.Round)

    // ---- swept multi-element 2026 front wing (wider than rear wing, flush within front tyre width) ----
    val frontWing = Path().apply {
        moveTo(x, y - len * 0.495f)
        lineTo(x + w * 0.45f, y - len * 0.450f)
        lineTo(x + w * 0.45f, y - len * 0.392f)
        lineTo(x, y - len * 0.426f)
        lineTo(x - w * 0.45f, y - len * 0.392f)
        lineTo(x - w * 0.45f, y - len * 0.450f)
        close()
    }
    drawPath(frontWing, carbon)
    // secondary team-coloured front wing flap + aero slot line
    val frontFlap = Path().apply {
        moveTo(x, y - len * 0.458f)
        lineTo(x + w * 0.43f, y - len * 0.422f)
        lineTo(x + w * 0.43f, y - len * 0.398f)
        lineTo(x, y - len * 0.430f)
        lineTo(x - w * 0.43f, y - len * 0.398f)
        lineTo(x - w * 0.43f, y - len * 0.422f)
        close()
    }
    drawPath(frontFlap, team.copy(alpha = 0.88f))
    drawLine(Color.White.copy(alpha = 0.65f), Offset(x - w * 0.42f, y - len * 0.422f), Offset(x, y - len * 0.458f), strokeWidth = (w * 0.020f).coerceAtLeast(0.8f))
    drawLine(Color.White.copy(alpha = 0.65f), Offset(x, y - len * 0.458f), Offset(x + w * 0.42f, y - len * 0.422f), strokeWidth = (w * 0.020f).coerceAtLeast(0.8f))
    // sculpted front-wing endplates
    drawRoundRect(carbonMid, topLeft = Offset(x - w * 0.475f, y - len * 0.462f), size = Size(w * 0.048f, len * 0.082f), cornerRadius = CornerRadius(w * 0.02f))
    drawRoundRect(carbonMid, topLeft = Offset(x + w * 0.427f, y - len * 0.462f), size = Size(w * 0.048f, len * 0.082f), cornerRadius = CornerRadius(w * 0.02f))

    // ---- 18-inch Pirelli tyres (outermost car width is strictly ±0.50 * w) ----
    var leftDeg = steerDeg
    var rightDeg = steerDeg
    if (abs(steerDeg) > 0.05f) {
        val wb = 3.6f
        val halfTrack = 0.8f
        val radius = wb / tan(Math.toRadians(abs(steerDeg).toDouble())).toFloat()
        val inner = Math.toDegrees(atan((wb / (radius - halfTrack).coerceAtLeast(0.5f)).toDouble())).toFloat()
        val outer = Math.toDegrees(atan((wb / (radius + halfTrack)).toDouble())).toFloat()
        if (steerDeg > 0f) { leftDeg = inner; rightDeg = outer } else { leftDeg = -inner; rightDeg = -outer }
    }
    // steered front tyres
    rotate(leftDeg, pivot = Offset(x - w * 0.395f, y - len * 0.27f)) {
        drawRoundRect(tyre, topLeft = Offset(x - w * 0.492f, y - len * 0.358f), size = Size(w * 0.195f, len * 0.176f), cornerRadius = CornerRadius(w * 0.055f))
        drawRoundRect(carbonMid, topLeft = Offset(x - w * 0.476f, y - len * 0.332f), size = Size(w * 0.036f, len * 0.124f), cornerRadius = CornerRadius(w * 0.018f))
    }
    rotate(rightDeg, pivot = Offset(x + w * 0.395f, y - len * 0.27f)) {
        drawRoundRect(tyre, topLeft = Offset(x + w * 0.297f, y - len * 0.358f), size = Size(w * 0.195f, len * 0.176f), cornerRadius = CornerRadius(w * 0.055f))
        drawRoundRect(carbonMid, topLeft = Offset(x + w * 0.440f, y - len * 0.332f), size = Size(w * 0.036f, len * 0.124f), cornerRadius = CornerRadius(w * 0.018f))
    }
    // wider rear drive tyres
    drawRoundRect(tyre, topLeft = Offset(x - w * 0.500f, y + len * 0.182f), size = Size(w * 0.230f, len * 0.205f), cornerRadius = CornerRadius(w * 0.062f))
    drawRoundRect(carbonMid, topLeft = Offset(x - w * 0.482f, y + len * 0.214f), size = Size(w * 0.038f, len * 0.140f), cornerRadius = CornerRadius(w * 0.018f))
    drawRoundRect(tyre, topLeft = Offset(x + w * 0.270f, y + len * 0.182f), size = Size(w * 0.230f, len * 0.205f), cornerRadius = CornerRadius(w * 0.062f))
    drawRoundRect(carbonMid, topLeft = Offset(x + w * 0.444f, y + len * 0.214f), size = Size(w * 0.038f, len * 0.140f), cornerRadius = CornerRadius(w * 0.018f))

    // ---- 2026 chassis: slender needle nosecone, high-undercut sidepods & deep coke-bottle taper ----
    val body = Path().apply {
        moveTo(x, y - len * 0.485f)                                             // needle nosecone tip
        quadraticTo(x + w * 0.065f, y - len * 0.44f, x + w * 0.095f, y - len * 0.30f)
        lineTo(x + w * 0.135f, y - len * 0.13f)                                 // front survival cell
        lineTo(x + w * 0.365f, y - len * 0.085f)                                // right sidepod leading inlet
        quadraticTo(x + w * 0.375f, y + len * 0.02f, x + w * 0.295f, y + len * 0.13f)
        quadraticTo(x + w * 0.155f, y + len * 0.24f, x + w * 0.082f, y + len * 0.37f) // coke-bottle pinch
        lineTo(x - w * 0.082f, y + len * 0.37f)
        quadraticTo(x - w * 0.155f, y + len * 0.24f, x - w * 0.295f, y + len * 0.13f)
        quadraticTo(x - w * 0.375f, y + len * 0.02f, x - w * 0.365f, y - len * 0.085f)
        lineTo(x - w * 0.135f, y - len * 0.13f)
        lineTo(x - w * 0.095f, y - len * 0.30f)
        quadraticTo(x - w * 0.065f, y - len * 0.44f, x, y - len * 0.485f)
        close()
    }
    drawPath(body, team)
    drawPath(body, Color.Black.copy(alpha = 0.28f), style = Stroke((w * 0.035f).coerceAtLeast(0.8f)))

    // dark sidepod radiator intake mouths
    drawRoundRect(carbon, topLeft = Offset(x - w * 0.345f, y - len * 0.098f), size = Size(w * 0.18f, len * 0.028f), cornerRadius = CornerRadius(w * 0.014f))
    drawRoundRect(carbon, topLeft = Offset(x + w * 0.165f, y - len * 0.098f), size = Size(w * 0.18f, len * 0.028f), cornerRadius = CornerRadius(w * 0.014f))

    // nosecone accent stripe + dorsal shark-fin spine down the engine cover
    drawRoundRect(Color.White.copy(alpha = 0.78f), topLeft = Offset(x - w * 0.028f, y - len * 0.43f), size = Size(w * 0.056f, len * 0.25f), cornerRadius = CornerRadius(w * 0.028f))
    drawLine(carbon, Offset(x, y + len * 0.06f), Offset(x, y + len * 0.37f), strokeWidth = (w * 0.034f).coerceAtLeast(0.9f), cap = StrokeCap.Round)

    // ---- open cockpit, driver helmet, roll-hoop airbox & 3-point Titanium Halo ----
    drawOval(Color(0xFF0E100F), topLeft = Offset(x - w * 0.118f, y - len * 0.125f), size = Size(w * 0.236f, len * 0.170f))
    // driver helmet + dark visor
    drawOval(Color(0xFFF4F1E8), topLeft = Offset(x - w * 0.072f, y - len * 0.062f), size = Size(w * 0.144f, len * 0.088f))
    drawRoundRect(carbon, topLeft = Offset(x - w * 0.062f, y - len * 0.058f), size = Size(w * 0.124f, len * 0.026f), cornerRadius = CornerRadius(w * 0.013f))
    // overhead roll-hoop airbox scoop
    drawRoundRect(carbon, topLeft = Offset(x - w * 0.052f, y + len * 0.032f), size = Size(w * 0.104f, len * 0.045f), cornerRadius = CornerRadius(w * 0.025f))
    // 3-point Halo hoop + central titanium front pillar
    val haloStroke = (w * 0.038f).coerceAtLeast(1f)
    val halo = Path().apply {
        moveTo(x - w * 0.105f, y + len * 0.015f)
        quadraticTo(x - w * 0.130f, y - len * 0.095f, x, y - len * 0.132f)
        quadraticTo(x + w * 0.130f, y - len * 0.095f, x + w * 0.105f, y + len * 0.015f)
    }
    drawPath(halo, carbonMid, style = Stroke(haloStroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawLine(carbonMid, Offset(x, y - len * 0.132f), Offset(x, y - len * 0.162f), strokeWidth = haloStroke, cap = StrokeCap.Round)

    // ---- modern narrow 2026 rear wing (sits cleanly inside the rear tyres) + FIA tail light ----
    drawRoundRect(carbon, topLeft = Offset(x - w * 0.045f, y + len * 0.34f), size = Size(w * 0.090f, len * 0.065f), cornerRadius = CornerRadius(w * 0.02f))
    drawRoundRect(carbon, topLeft = Offset(x - w * 0.335f, y + len * 0.382f), size = Size(w * 0.670f, len * 0.082f), cornerRadius = CornerRadius(w * 0.025f))
    drawRoundRect(team, topLeft = Offset(x - w * 0.315f, y + len * 0.390f), size = Size(w * 0.630f, len * 0.032f), cornerRadius = CornerRadius(w * 0.014f))
    drawRoundRect(Color(0xFFF4F1E8), topLeft = Offset(x - w * 0.355f, y + len * 0.370f), size = Size(w * 0.042f, len * 0.104f), cornerRadius = CornerRadius(w * 0.015f))
    drawRoundRect(Color(0xFFF4F1E8), topLeft = Offset(x + w * 0.313f, y + len * 0.370f), size = Size(w * 0.042f, len * 0.104f), cornerRadius = CornerRadius(w * 0.015f))
    // FIA central ERS / rain tail light
    val tailAlpha = if (brake > 0.04f) 0.98f else 0.55f
    drawRoundRect(Color(0xFFFF3B30).copy(alpha = tailAlpha), topLeft = Offset(x - w * 0.026f, y + len * 0.456f), size = Size(w * 0.052f, len * 0.030f), cornerRadius = CornerRadius(w * 0.015f))
}

/** Translucent cyan outline Pace / Ghost F1 car (matches LapRatFullLap's on-track reference car). */
private fun DrawScope.drawGhostCar(c: Offset, len: Float, w: Float) {
    val x = c.x
    val y = c.y
    val ghostFill = MapLine.copy(alpha = 0.16f)
    val ghostStroke = MapLine.copy(alpha = 0.78f)
    val st = Stroke(width = (w * 0.045f).coerceAtLeast(1.1f), join = StrokeJoin.Round)

    // 4 tyre outlines
    drawRoundRect(ghostFill, topLeft = Offset(x - w * 0.492f, y - len * 0.358f), size = Size(w * 0.195f, len * 0.176f), cornerRadius = CornerRadius(w * 0.055f))
    drawRoundRect(ghostStroke, topLeft = Offset(x - w * 0.492f, y - len * 0.358f), size = Size(w * 0.195f, len * 0.176f), cornerRadius = CornerRadius(w * 0.055f), style = st)
    drawRoundRect(ghostFill, topLeft = Offset(x + w * 0.297f, y - len * 0.358f), size = Size(w * 0.195f, len * 0.176f), cornerRadius = CornerRadius(w * 0.055f))
    drawRoundRect(ghostStroke, topLeft = Offset(x + w * 0.297f, y - len * 0.358f), size = Size(w * 0.195f, len * 0.176f), cornerRadius = CornerRadius(w * 0.055f), style = st)
    drawRoundRect(ghostFill, topLeft = Offset(x - w * 0.500f, y + len * 0.182f), size = Size(w * 0.230f, len * 0.205f), cornerRadius = CornerRadius(w * 0.062f))
    drawRoundRect(ghostStroke, topLeft = Offset(x - w * 0.500f, y + len * 0.182f), size = Size(w * 0.230f, len * 0.205f), cornerRadius = CornerRadius(w * 0.062f), style = st)
    drawRoundRect(ghostFill, topLeft = Offset(x + w * 0.270f, y + len * 0.182f), size = Size(w * 0.230f, len * 0.205f), cornerRadius = CornerRadius(w * 0.062f))
    drawRoundRect(ghostStroke, topLeft = Offset(x + w * 0.270f, y + len * 0.182f), size = Size(w * 0.230f, len * 0.205f), cornerRadius = CornerRadius(w * 0.062f), style = st)

    // front wing + modern coke-bottle chassis + rear wing outline
    val frontWing = Path().apply {
        moveTo(x, y - len * 0.495f)
        lineTo(x + w * 0.45f, y - len * 0.450f)
        lineTo(x + w * 0.45f, y - len * 0.392f)
        lineTo(x, y - len * 0.426f)
        lineTo(x - w * 0.45f, y - len * 0.392f)
        lineTo(x - w * 0.45f, y - len * 0.450f)
        close()
    }
    drawPath(frontWing, ghostFill)
    drawPath(frontWing, ghostStroke, style = st)

    val body = Path().apply {
        moveTo(x, y - len * 0.485f)
        quadraticTo(x + w * 0.065f, y - len * 0.44f, x + w * 0.095f, y - len * 0.30f)
        lineTo(x + w * 0.135f, y - len * 0.13f)
        lineTo(x + w * 0.365f, y - len * 0.085f)
        quadraticTo(x + w * 0.375f, y + len * 0.02f, x + w * 0.295f, y + len * 0.13f)
        quadraticTo(x + w * 0.155f, y + len * 0.24f, x + w * 0.082f, y + len * 0.37f)
        lineTo(x - w * 0.082f, y + len * 0.37f)
        quadraticTo(x - w * 0.155f, y + len * 0.24f, x - w * 0.295f, y + len * 0.13f)
        quadraticTo(x - w * 0.375f, y + len * 0.02f, x - w * 0.365f, y - len * 0.085f)
        lineTo(x - w * 0.135f, y - len * 0.13f)
        lineTo(x - w * 0.095f, y - len * 0.30f)
        quadraticTo(x - w * 0.065f, y - len * 0.44f, x, y - len * 0.485f)
        close()
    }
    drawPath(body, ghostFill)
    drawPath(body, ghostStroke, style = st)

    drawRoundRect(ghostFill, topLeft = Offset(x - w * 0.335f, y + len * 0.382f), size = Size(w * 0.670f, len * 0.082f), cornerRadius = CornerRadius(w * 0.025f))
    drawRoundRect(ghostStroke, topLeft = Offset(x - w * 0.335f, y + len * 0.382f), size = Size(w * 0.670f, len * 0.082f), cornerRadius = CornerRadius(w * 0.025f), style = st)
}

/**
 * Top-down FIA Mercedes-AMG GT Black Series Pace / Safety Car coupe (~4.65 m x 1.98 m closed-fender GT):
 * rendered semi-translucent on Lap 1 ("vs Pace car") before switching to your F1 Ghost Car on Lap 2+.
 */
private fun DrawScope.drawPaceCarAmgGt(c: Offset, f1Len: Float, f1W: Float, timeSec: Float) {
    val x = c.x
    val y = c.y
    val len = f1Len * 0.86f
    val w = f1W * 0.99f
    val alpha = 0.78f
    val amgRed = Color(0xFFD6282E).copy(alpha = alpha)
    val amgDark = Color(0xFF1A1D1C).copy(alpha = alpha)
    val glass = Color(0xFF111618).copy(alpha = 0.82f)
    val trim = Color(0xFFEAECE9).copy(alpha = 0.72f)
    val strokeW = (w * 0.042f).coerceAtLeast(1.0f)

    // Carbon front splitter & rear diffuser lips
    drawRoundRect(
        amgDark,
        topLeft = Offset(x - w * 0.44f, y - len * 0.495f),
        size = Size(w * 0.88f, len * 0.09f),
        cornerRadius = CornerRadius(w * 0.16f)
    )
    drawRoundRect(
        amgDark,
        topLeft = Offset(x - w * 0.43f, y + len * 0.405f),
        size = Size(w * 0.86f, len * 0.09f),
        cornerRadius = CornerRadius(w * 0.14f)
    )

    // Sculpted closed-wheel widebody AMG GT coupe shell (long bonnet, pinched waist, wide rear haunches)
    val coupe = Path().apply {
        moveTo(x, y - len * 0.482f)
        quadraticTo(x + w * 0.36f, y - len * 0.475f, x + w * 0.46f, y - len * 0.35f)
        lineTo(x + w * 0.47f, y - len * 0.12f)
        quadraticTo(x + w * 0.43f, y + len * 0.04f, x + w * 0.48f, y + len * 0.24f)
        quadraticTo(x + w * 0.47f, y + len * 0.44f, x + w * 0.32f, y + len * 0.475f)
        lineTo(x - w * 0.32f, y + len * 0.475f)
        quadraticTo(x - w * 0.47f, y + len * 0.44f, x - w * 0.48f, y + len * 0.24f)
        quadraticTo(x - w * 0.43f, y + len * 0.04f, x - w * 0.47f, y - len * 0.12f)
        lineTo(x - w * 0.46f, y - len * 0.35f)
        quadraticTo(x - w * 0.36f, y - len * 0.475f, x, y - len * 0.482f)
        close()
    }
    drawPath(coupe, amgRed)
    drawPath(coupe, Color.Black.copy(alpha = 0.36f), style = Stroke(strokeW, join = StrokeJoin.Round))

    // Side mirrors
    drawRoundRect(amgRed, topLeft = Offset(x - w * 0.54f, y - len * 0.085f), size = Size(w * 0.09f, len * 0.045f), cornerRadius = CornerRadius(w * 0.02f))
    drawRoundRect(amgRed, topLeft = Offset(x + w * 0.45f, y - len * 0.085f), size = Size(w * 0.09f, len * 0.045f), cornerRadius = CornerRadius(w * 0.02f))

    // Panamericana nose grille + swept LED headlights
    drawRoundRect(amgDark, topLeft = Offset(x - w * 0.23f, y - len * 0.480f), size = Size(w * 0.46f, len * 0.036f), cornerRadius = CornerRadius(w * 0.04f))
    drawRoundRect(trim, topLeft = Offset(x - w * 0.42f, y - len * 0.430f), size = Size(w * 0.13f, len * 0.050f), cornerRadius = CornerRadius(w * 0.03f))
    drawRoundRect(trim, topLeft = Offset(x + w * 0.29f, y - len * 0.430f), size = Size(w * 0.13f, len * 0.050f), cornerRadius = CornerRadius(w * 0.03f))

    // Twin black AMG Black Series hood extractor vents on the long front V8 bonnet
    drawRoundRect(amgDark, topLeft = Offset(x - w * 0.22f, y - len * 0.33f), size = Size(w * 0.12f, len * 0.14f), cornerRadius = CornerRadius(w * 0.025f))
    drawRoundRect(amgDark, topLeft = Offset(x + w * 0.10f, y - len * 0.33f), size = Size(w * 0.12f, len * 0.14f), cornerRadius = CornerRadius(w * 0.025f))

    // Wraparound smoked windshield + coupe greenhouse + tapered fastback rear glass
    val greenhouse = Path().apply {
        moveTo(x - w * 0.34f, y - len * 0.10f)
        quadraticTo(x, y - len * 0.165f, x + w * 0.34f, y - len * 0.10f)
        lineTo(x + w * 0.28f, y + len * 0.29f)
        quadraticTo(x, y + len * 0.335f, x - w * 0.28f, y + len * 0.29f)
        close()
    }
    drawPath(greenhouse, glass)
    // Painted coupe roof panel inside the greenhouse
    drawRoundRect(
        amgRed,
        topLeft = Offset(x - w * 0.26f, y - len * 0.015f),
        size = Size(w * 0.52f, len * 0.175f),
        cornerRadius = CornerRadius(w * 0.06f)
    )

    // FIA Safety Car roof lightbar (alternating left/right amber strobes + center white beacon)
    val strobePhase = ((timeSec * 5.5f).toInt() and 1) == 0
    val leftAmber = Color(0xFFFFA000).copy(alpha = if (strobePhase) 0.96f else 0.45f)
    val rightAmber = Color(0xFFFFA000).copy(alpha = if (!strobePhase) 0.96f else 0.45f)
    drawRoundRect(amgDark, topLeft = Offset(x - w * 0.30f, y + len * 0.042f), size = Size(w * 0.60f, len * 0.052f), cornerRadius = CornerRadius(w * 0.025f))
    drawRoundRect(leftAmber, topLeft = Offset(x - w * 0.285f, y + len * 0.048f), size = Size(w * 0.21f, len * 0.040f), cornerRadius = CornerRadius(w * 0.02f))
    drawRoundRect(trim, topLeft = Offset(x - w * 0.055f, y + len * 0.048f), size = Size(w * 0.11f, len * 0.040f), cornerRadius = CornerRadius(w * 0.015f))
    drawRoundRect(rightAmber, topLeft = Offset(x + w * 0.075f, y + len * 0.048f), size = Size(w * 0.21f, len * 0.040f), cornerRadius = CornerRadius(w * 0.02f))

    // High-mounted carbon swan-neck GT rear wing + wide LED taillights
    drawRoundRect(amgDark, topLeft = Offset(x - w * 0.43f, y + len * 0.365f), size = Size(w * 0.86f, len * 0.062f), cornerRadius = CornerRadius(w * 0.025f))
    drawRoundRect(Color(0xFFFF3B30).copy(alpha = 0.88f), topLeft = Offset(x - w * 0.41f, y + len * 0.452f), size = Size(w * 0.24f, len * 0.022f), cornerRadius = CornerRadius(w * 0.01f))
    drawRoundRect(Color(0xFFFF3B30).copy(alpha = 0.88f), topLeft = Offset(x + w * 0.17f, y + len * 0.452f), size = Size(w * 0.24f, len * 0.022f), cornerRadius = CornerRadius(w * 0.01f))
}

private fun DrawScope.drawBoard(b: Board) {
    // board local axes: up = travel direction, right = driver's right
    val ux = b.tx; val uy = b.ty
    val rx = -b.ty; val ry = b.tx
    val bw = 6.4f; val bh = 3.2f
    fun pt(dx: Float, dy: Float): Offset =
        Offset(b.x + rx * dx + ux * dy, b.y + ry * dx + uy * dy)

    // board background
    val p = Path().apply {
        val a = pt(-bw / 2, bh / 2); moveTo(a.x, a.y)
        val q = pt(bw / 2, bh / 2); lineTo(q.x, q.y)
        val r = pt(bw / 2, -bh / 2); lineTo(r.x, r.y)
        val s = pt(-bw / 2, -bh / 2); lineTo(s.x, s.y)
        close()
    }
    drawPath(p, Color(0xFFFBF9F3))
    drawPath(p, Color(0xFF2A2E2C), style = Stroke(0.20f))

    // seven-segment digits (big enough to read on a phone at speed)
    val text = b.label
    val n = text.length
    val dw = 0.95f; val dh = 2.05f; val gap = 0.34f; val th = 0.22f
    val totalW = n * dw + (n - 1) * gap
    var x0 = -totalW / 2
    for (ch in text) {
        drawDigit(ch - '0', x0, dw, dh, th, ::pt)
        x0 += dw + gap
    }
}

private val DIGIT_MASK = intArrayOf(63, 6, 91, 79, 102, 109, 125, 7, 127, 111)

private fun DrawScope.drawDigit(d: Int, left: Float, w: Float, h: Float, th: Float, pt: (Float, Float) -> Offset) {
    if (d !in 0..9) return
    val m = DIGIT_MASK[d]
    fun seg(a: Int, x1: Float, y1: Float, x2: Float, y2: Float) {
        if (m and a == 0) return
        val p1 = pt(x1, y1); val p2 = pt(x2, y2)
        drawLine(Color(0xFF16191A), p1, p2, strokeWidth = th, cap = StrokeCap.Square)
    }
    // Segment endpoints meet exactly and the square caps overlap at the corners, so the strokes
    // read as continuous digits even when the board is only ~50 px wide on screen.
    val top = h / 2; val bot = -h / 2; val e = th * 0.5f
    seg(1, left + e, top, left + w - e, top)              // A top
    seg(2, left + w, top, left + w, 0f)                   // B top-right
    seg(4, left + w, 0f, left + w, bot)                   // C bottom-right
    seg(8, left + e, bot, left + w - e, bot)              // D bottom
    seg(16, left, 0f, left, bot)                          // E bottom-left
    seg(32, left, top, left, 0f)                          // F top-left
    seg(64, left + e, 0f, left + w - e, 0f)               // G middle
}

// ------------------------------------------------------------------ HUD components

@Composable
private fun RoundBtn(text: String, active: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(42.dp).clip(CircleShape)
            .background(if (active) Forest else HudBg)
            .border(1.dp, if (active) Forest else Hairline, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = if (text.length <= 1) 18.sp else 14.sp, fontWeight = FontWeight.Bold, color = if (active) Color(0xFFFFFBF2) else HudInk)
    }
}

@Composable
private fun TrackPanel(
    spec: SessionSpec,
    world: TrackWorld,
    cornerInfo: Pair<TrackCorner, Double>?,
    carX: Double,
    carY: Double,
    teamColor: Color,
    rivalPoses: List<RivalTrackPose>,
    modifier: Modifier = Modifier
) {
    val geom = spec.track.geom
    Column(
        modifier.width(126.dp)
            .clip(RoundedCornerShape(16.dp)).background(HudBg)
            .border(1.dp, Hairline, RoundedCornerShape(16.dp))
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        Text(
            spec.circuit.city.uppercase(),
            fontSize = 11.sp, fontWeight = FontWeight.Bold, color = HudInk, letterSpacing = 0.6.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text(
            when (spec.mode) {
                SessionMode.PRACTICE -> "PRACTICE · ${spec.circuit.downforceLabel}"
                SessionMode.QUALIFYING -> "QUALIFYING · ${spec.circuit.downforceLabel}"
                SessionMode.RACE -> "RACE · ${spec.circuit.downforceLabel}"
            },
            fontSize = 8.sp, fontWeight = FontWeight.Bold, color = HudSoft, letterSpacing = 0.4.sp, maxLines = 1
        )
        VSpace(6.dp)
        Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
        VSpace(6.dp)
        if (cornerInfo != null) {
            val (corner, dist) = cornerInfo
            Row(verticalAlignment = Alignment.CenterVertically) {
                CornerGlyph(corner, geom, Modifier.size(width = 42.dp, height = 34.dp))
                HSpace(6.dp)
                Column {
                    Text("T${corner.num}", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = HudInk)
                    Text("${dist.toInt().coerceAtLeast(0)} m", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = HudSoft)
                }
            }
        } else {
            Text("LAP", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = HudInk)
        }
        VSpace(6.dp)
        Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
        VSpace(4.dp)
        Canvas(Modifier.fillMaxWidth().height(72.dp)) {
            val pad = 6f
            val inner = min(size.width, size.height) - pad * 2
            val ox = (size.width - inner) / 2f
            val oy = (size.height - inner) / 2f
            withTransform({ translate(ox, oy); scale(inner / 100f, inner / 100f, pivot = Offset.Zero) }) {
                drawPath(world.mini, HudInk.copy(alpha = 0.72f), style = Stroke(3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                // start line marker
                val startPt = world.miniPoint(geom.x[0], geom.y[0])
                drawCircle(HudSoft.copy(alpha = 0.8f), radius = 3.4f, center = Offset(startPt.x * 100f, startPt.y * 100f))
                // 21 rival cars around the circuit in Race mode
                for (rp in rivalPoses) {
                    val mp = world.miniPoint(rp.worldX, rp.worldY)
                    val rCol = Color(GameData.teamById[rp.teamId]?.color ?: 0xFF666666)
                    drawCircle(
                        if (rp.retired) rCol.copy(alpha = 0.38f) else rCol,
                        radius = 2.7f,
                        center = Offset(mp.x * 100f, mp.y * 100f)
                    )
                }
                // player (drawn on top)
                val p = world.miniPoint(carX, carY)
                drawCircle(Color.Black.copy(alpha = 0.55f), radius = 6.0f, center = Offset(p.x * 100f, p.y * 100f))
                drawCircle(teamColor, radius = 4.2f, center = Offset(p.x * 100f, p.y * 100f))
                drawCircle(Color.White, radius = 1.5f, center = Offset(p.x * 100f, p.y * 100f))
            }
        }
    }
}

@Composable
private fun CornerGlyph(corner: TrackCorner, geom: TrackGeometry, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val n = geom.n
        val count = corner.lenIdx + 12
        val lead = 6
        val pts = ArrayList<Offset>(count)
        for (t in -lead until corner.lenIdx + lead) {
            val idx = ((corner.startIdx + t) % n + n) % n
            pts.add(Offset((geom.x[idx] - geom.x[((corner.startIdx - lead) % n + n) % n]).toFloat(), (geom.y[idx] - geom.y[((corner.startIdx - lead) % n + n) % n]).toFloat()))
        }
        if (pts.size < 2) return@Canvas
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (p in pts) { minX = min(minX, p.x); maxX = max(maxX, p.x); minY = min(minY, p.y); maxY = max(maxY, p.y) }
        val spanX = (maxX - minX).coerceAtLeast(1f); val spanY = (maxY - minY).coerceAtLeast(1f)
        val pad = 4.dp.toPx()
        val availW = size.width - pad * 2; val availH = size.height - pad * 2
        val scale = min(availW / spanX, availH / spanY)
        val ox = pad + (availW - spanX * scale) / 2f
        val oy = pad + (availH - spanY * scale) / 2f
        val path = Path()
        pts.forEachIndexed { i, p ->
            val x = ox + (p.x - minX) * scale
            val y = oy + (p.y - minY) * scale
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, HudInk, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun ThrottleSlider(value: Float, enabled: Boolean, holdMode: Boolean, input: InputController, modifier: Modifier = Modifier) {
    // Touch anywhere on the wide right-hand strip: the thumb jumps straight under the finger and
    // tracks its Y exactly (top = 100% throttle, centre = coast, bottom = 100% brake).
    // Keyed on Unit so holding throttle across countdown -> GO! never drops or restarts the gesture.
    var isEnabled by remember { mutableStateOf(enabled) }
    isEnabled = enabled
    var isHoldMode by remember { mutableStateOf(holdMode) }
    isHoldMode = holdMode
    Box(
        modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (!isEnabled) return@awaitEachGesture
                down.consume()
                input.dragging = true
                fun apply(y: Float) {
                    val pad = 30.dp.toPx()
                    val top = pad
                    val bottom = size.height - pad
                    val mid = (top + bottom) / 2f
                    val half = ((bottom - top) / 2f).coerceAtLeast(1f)
                    val v = ((mid - y) / half).coerceIn(-1f, 1f)
                    input.target = v
                    input.value = v            // no smoothing while the finger is on the slider
                }
                apply(down.position.y)
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    change.consume()
                    apply(change.position.y)
                }
                input.onRelease(isHoldMode)
            }
        }
    ) {
        Box(
            Modifier.align(Alignment.CenterEnd).padding(end = 34.dp).fillMaxHeight().width(48.dp)
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val radius = CornerRadius(w * 0.5f, w * 0.5f)
                // soft shadow + ivory capsule with a hairline edge
                drawRoundRect(
                    Color.Black.copy(alpha = 0.10f),
                    topLeft = Offset(1.5.dp.toPx(), 2.5.dp.toPx()),
                    size = Size(w, h - 2.dp.toPx()), cornerRadius = radius
                )
                drawRoundRect(HudBg, cornerRadius = radius, size = size)
                drawRoundRect(
                    SliderEdge, topLeft = Offset(0.6f, 0.6f), size = Size(w - 1.2f, h - 1.2f),
                    cornerRadius = radius, style = Stroke(1.1.dp.toPx())
                )
                val topPad = 30.dp.toPx()
                val bottomPad = 30.dp.toPx()
                val innerTop = topPad
                val innerBottom = h - bottomPad
                val mid = (innerTop + innerBottom) / 2f
                val half = (innerBottom - innerTop) / 2f
                val trackW = w * 0.56f
                val trackX = (w - trackW) / 2f
                // recessed pale track + subtle center neutral tick line (helpful in Hold mode to tap 0% coast)
                drawRoundRect(
                    SliderTrack, topLeft = Offset(trackX, innerTop), size = Size(trackW, innerBottom - innerTop),
                    cornerRadius = CornerRadius(trackW * 0.26f)
                )
                drawLine(
                    SliderEdge,
                    start = Offset(trackX - 3.dp.toPx(), mid),
                    end = Offset(trackX + trackW + 3.dp.toPx(), mid),
                    strokeWidth = 1.2.dp.toPx()
                )
                val v = value.coerceIn(-1f, 1f)
                // fill from neutral to the thumb: muted green up / vermilion down
                if (v > 0.012f) {
                    val hgt = half * v
                    drawRoundRect(
                        SliderGreen, topLeft = Offset(trackX, mid - hgt), size = Size(trackW, hgt + 1f),
                        cornerRadius = CornerRadius(trackW * 0.26f)
                    )
                } else if (v < -0.012f) {
                    val hgt = -half * v
                    drawRoundRect(
                        SliderRed, topLeft = Offset(trackX, mid), size = Size(trackW, hgt),
                        cornerRadius = CornerRadius(trackW * 0.26f)
                    )
                }
                // thumb: just the dark crossbar sliding along the track (Lap Rat style, no knob)
                val ty = mid - half * v
                val barW = w * 0.82f
                val barH = 6.dp.toPx()
                drawRoundRect(
                    SliderBar, topLeft = Offset((w - barW) / 2f, ty - barH / 2f),
                    size = Size(barW, barH), cornerRadius = CornerRadius(barH / 2f)
                )
            }
            Text(
                "THR", fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = SliderInk,
                letterSpacing = 0.5.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
            )
            Text(
                "BRK", fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = SliderInk,
                letterSpacing = 0.5.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)
            )
        }
    }
}

@Composable
private fun DriverCard(
    spec: SessionSpec,
    session: HotLapSession,
    sim: com.justan.f1manager.sim.CarSim,
    world: TrackWorld,
    livePos: Int,
    pacePos: Int,
    delta: Double,
    started: Boolean,
    inputValue: Float,
    speedV: Double,
    slideAmt: Float,
    sliding: Boolean,
    modifier: Modifier = Modifier
) {
    val modeTag = when (spec.mode) {
        SessionMode.PRACTICE -> "PRAC ${min(session.attemptIndex + 1, session.totalLaps)}/${session.totalLaps}"
        SessionMode.QUALIFYING -> "Q ${session.attemptIndex + 1}/${session.attempts}"
        SessionMode.RACE -> "LAP ${min(session.laps.size + 1, session.totalLaps)}/${session.totalLaps}"
    }
    val gear = sim.gear
    val headline = when {
        spec.mode == SessionMode.RACE -> "P$livePos · Race"
        session.previousLapGhost != null -> "vs Prev lap"
        else -> "vs Pace car"
    }
    val colLF = tyreChipColor(sim.tyreGrip[0])
    val colRF = tyreChipColor(sim.tyreGrip[1])
    val colLR = tyreChipColor(sim.tyreGrip[2])
    val colRR = tyreChipColor(sim.tyreGrip[3])

    Column(
        modifier.width(132.dp)
            .clip(RoundedCornerShape(14.dp)).background(HudBg)
            .border(1.dp, Hairline, RoundedCornerShape(14.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(HudBlue))
            HSpace(4.dp)
            Text(
                headline,
                fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = HudInk,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            HSpace(3.dp)
            Text(modeTag, fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = HudSoft, maxLines = 1)
        }
        VSpace(2.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ordinal(gear), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = HudInk)
            HSpace(3.dp)
            Text("gear", fontSize = 8.sp, color = HudSoft, modifier = Modifier.padding(top = 5.dp))
            Spacer(Modifier.weight(1f))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    WheelChip("LF", colLF); WheelChip("RF", colRF)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    WheelChip("LR", colLR); WheelChip("RR", colRR)
                }
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text("%.0f".format(speedV * 3.6), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = HudInk)
            HSpace(2.dp)
            Column(Modifier.padding(bottom = 3.dp)) {
                Text("kph", fontSize = 8.5.sp, color = HudSoft)
                // live acceleration / braking arrow (real dv/dt, not just the slider position)
                val a = sim.accelValue
                Text(
                    when {
                        a > 0.8 -> "▲"
                        a < -0.8 -> "▼"
                        else -> " "
                    },
                    fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    color = if (a > 0.0) HudGreen else HudRed
                )
            }
            Spacer(Modifier.weight(1f))
            val pct = (kotlin.math.abs(inputValue) * 100).toInt()
            when {
                inputValue < -0.03f -> Text("BRK ${pct}%", fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = HudRed, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
                sim.spinning -> Text("SPIN!", fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = HudRed, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
                sim.wheelspin ->
                    Text("W-SPIN", fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = HudAmber, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
                sliding && slideAmt > 0.18f -> Text("SLIDE", fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = HudAmber, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
                inputValue > 0.03f -> Text("PWR ${pct}%", fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = HudGreen, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
                else -> Text("COAST", fontSize = 7.5.sp, fontWeight = FontWeight.Bold, color = HudSoft, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(fmtLap(if (session.lapClock < 0.0005) 0.0 else session.lapClock), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = HudInk, letterSpacing = 0.2.sp, maxLines = 1)
            if (started && session.phase == HotLapSession.Phase.RUNNING && spec.mode != SessionMode.RACE) {
                HSpace(4.dp)
                Text(
                    fmtDelta(delta),
                    fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp))
                        .background(if (delta <= 0.0) HudGreen else HudRed)
                        .padding(horizontal = 3.5.dp, vertical = 1.dp)
                )
            } else if (started && spec.mode == SessionMode.RACE && sim.slipstream >= 0.14) {
                HSpace(4.dp)
                Text(
                    "TOW",
                    fontSize = 7.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.White,
                    letterSpacing = 0.3.sp, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp))
                        .background(HudBlue)
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
        if (session.bestLapTime() > 0) {
            Text("BEST ${fmtLap(session.bestLapTime())}", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = HudSoft, maxLines = 1)
        } else if (spec.mode == SessionMode.RACE) {
            Text("GRID P${spec.playerGridPos}", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = HudSoft, maxLines = 1)
        }
        // Lap Rat horizontal live delta bar at the bottom of the driver card in Practice & Qualifying
        if (started && session.phase == HotLapSession.Phase.RUNNING && spec.mode != SessionMode.RACE) {
            VSpace(3.dp)
            val barFill = (abs(delta) / 1.6).coerceIn(0.06, 1.0).toFloat()
            val barColor = if (delta <= 0.0) HudGreen else Color(0xFFF0B429)
            Box(
                Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFFE9E4D8))
            ) {
                Box(
                    Modifier.fillMaxWidth(barFill).height(4.dp)
                        .align(if (delta <= 0.0) Alignment.CenterEnd else Alignment.CenterStart)
                        .background(barColor)
                )
            }
        }
    }
}

@Composable
private fun WheelChip(label: String, color: Color) {
    Box(
        Modifier.size(width = 18.dp, height = 13.dp).clip(RoundedCornerShape(3.5.dp)).background(color),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 6.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}
