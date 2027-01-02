package com.justan.f1manager.sim

import com.justan.f1manager.data.Circuit
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** Detected corner along a circuit, shared between physics diagnostics and HUD. */
data class TrackCorner(
    val num: Int,
    val entryS: Double,
    val apexS: Double,
    val exitS: Double,
    val dir: Int,
    val startIdx: Int,
    val lenIdx: Int
)

/** Trackside 300 / 200 / 100 m distance marker anchored to a braking corner's apex. */
data class BrakingBoardSpec(
    val cornerNum: Int,
    val distMeters: Int,
    val s: Double,
    val apexS: Double
)

/**
 * Sampled centerline + racing line of a circuit. Pure Kotlin (no Android deps) so the
 * physics and calibration can be unit tested on the JVM.
 */
class TrackGeometry(val def: Circuit) {
    val n: Int = 1400
    val halfWidth: Double = 7.4      // metres from centreline to white line (14.8 m track)
    val runoff: Double = 9.0         // metres of grass/gravel before the barrier
    val totalLen: Double = def.lengthKm * 1000.0
    val ds: Double = totalLen / n
    val x: DoubleArray
    val y: DoubleArray
    val heading: DoubleArray
    val curv: DoubleArray
    val lineOff: DoubleArray
    val lineCurv: DoubleArray
    val lineHeading: DoubleArray
    val corners: List<TrackCorner>

    init {
        // 1. dense closed polyline: real circuit outline when available, else Catmull-Rom through control points
        val denseX = ArrayList<Double>()
        val denseY = ArrayList<Double>()
        val outline = CIRCUIT_OUTLINES[def.id]
        if (outline != null) {
            val raw = outline.trim().split(' ')
            var px = DoubleArray(raw.size) { val c = raw[it].split(','); c[0].toDouble() }
            var py = DoubleArray(raw.size) { val c = raw[it].split(','); c[1].toDouble() }
            // closed Chaikin corner cutting: turns the surveyed polyline into smooth, drivable corners
            repeat(2) {
                val nx = DoubleArray(px.size * 2)
                val ny = DoubleArray(py.size * 2)
                for (i in px.indices) {
                    val j = (i + 1) % px.size
                    nx[2 * i] = 0.75 * px[i] + 0.25 * px[j]
                    ny[2 * i] = 0.75 * py[i] + 0.25 * py[j]
                    nx[2 * i + 1] = 0.25 * px[i] + 0.75 * px[j]
                    ny[2 * i + 1] = 0.25 * py[i] + 0.75 * py[j]
                }
                px = nx
                py = ny
            }
            for (i in px.indices) {
                denseX.add(px[i])
                denseY.add(py[i])
            }
        } else {
            val pts = def.points
            val m = pts.size
            val sub = 40
            for (i in 0 until m) {
                val p0 = pts[(i - 1 + m) % m]
                val p1 = pts[i]
                val p2 = pts[(i + 1) % m]
                val p3 = pts[(i + 2) % m]
                for (s in 0 until sub) {
                    val t = s.toDouble() / sub
                    val t2 = t * t
                    val t3 = t2 * t
                    val cx = 0.5 * (2 * p1.first + (-p0.first + p2.first) * t +
                            (2 * p0.first - 5 * p1.first + 4 * p2.first - p3.first) * t2 +
                            (-p0.first + 3 * p1.first - 3 * p2.first + p3.first) * t3)
                    val cy = 0.5 * (2 * p1.second + (-p0.second + p2.second) * t +
                            (2 * p0.second - 5 * p1.second + 4 * p2.second - p3.second) * t2 +
                            (-p0.second + 3 * p1.second - 3 * p2.second + p3.second) * t3)
                    denseX.add(cx)
                    denseY.add(cy)
                }
            }
        }
        val dn = denseX.size
        // 2. cumulative length, scale to the real circuit length
        val cum = DoubleArray(dn + 1)
        for (i in 0 until dn) {
            val j = (i + 1) % dn
            val dx = denseX[j] - denseX[i]
            val dy = denseY[j] - denseY[i]
            cum[i + 1] = cum[i] + sqrt(dx * dx + dy * dy)
        }
        val rawLen = cum[dn]
        val scale = totalLen / rawLen
        // 3. uniform arc-length resample
        x = DoubleArray(n)
        y = DoubleArray(n)
        var seg = 0
        for (i in 0 until n) {
            val target = rawLen * i / n
            while (seg < dn - 1 && cum[seg + 1] < target) seg++
            val segLen = cum[seg + 1] - cum[seg]
            val f = if (segLen > 1e-9) (target - cum[seg]) / segLen else 0.0
            val j = (seg + 1) % dn
            x[i] = (denseX[seg] + (denseX[j] - denseX[seg]) * f) * scale
            y[i] = (denseY[seg] + (denseY[j] - denseY[seg]) * f) * scale
        }
        // 3b. low-pass the surveyed outline: removes polyline facets / survey noise that otherwise
        //     appear as camera rotation jitter and a twitchy racing line
        run {
            val sx = smooth(x, 3)
            val sy = smooth(y, 3)
            for (i in 0 until n) { x[i] = sx[i]; y[i] = sy[i] }
        }
        // 4. heading (vector-smoothed)
        val rawHead = DoubleArray(n) { i ->
            atan2(y[(i + 1) % n] - y[(i - 1 + n) % n], x[(i + 1) % n] - x[(i - 1 + n) % n])
        }
        heading = smoothAngles(rawHead, 2)
        // 5. signed curvature (positive = turning right on screen), smoothed over ~50 m
        val rawCurv = DoubleArray(n) { i ->
            angleDiff(heading[(i + 1) % n], heading[(i - 1 + n) % n]) / (2 * ds)
        }
        curv = smooth(rawCurv, 5)
        // 6. outside-apex-outside racing line: sets up wide on corner approach/exit and clips the
        //    inside apex, while keeping surveyed corner radii intact and ~4.2 m of track-limits margin
        val rawApex = smooth(DoubleArray(n) { i -> (curv[i] * 580.0).coerceIn(-3.3, 3.3) }, 26)
        val surround = smooth(rawApex, 68)
        val combinedOff = DoubleArray(n) { i ->
            (1.10 * rawApex[i] - 0.24 * surround[i]).coerceIn(-3.2, 3.2)
        }
        lineOff = smooth(combinedOff, 12)
        // 7. heading and curvature of the racing line
        val nxArr = DoubleArray(n) { i -> -sin(heading[i]) }
        val nyArr = DoubleArray(n) { i -> cos(heading[i]) }
        val lx = DoubleArray(n) { i -> x[i] + nxArr[i] * lineOff[i] }
        val ly = DoubleArray(n) { i -> y[i] + nyArr[i] * lineOff[i] }
        val rawLineHead = DoubleArray(n) { i ->
            val a = (i - 1 + n) % n
            val b = (i + 1) % n
            atan2(ly[b] - ly[a], lx[b] - lx[a])
        }
        lineHeading = smoothAngles(rawLineHead, 2)
        val rawLineCurv = DoubleArray(n) { i ->
            val a = (i - 1 + n) % n
            val b = (i + 1) % n
            angleDiff(lineHeading[b], lineHeading[a]) / (2 * ds)
        }
        lineCurv = smooth(rawLineCurv, 3)
        corners = buildCorners()
    }

    private fun buildCorners(): List<TrackCorner> {
        val dirArr = IntArray(n) {
            val c = curv[it]
            if (abs(c) > 0.0050) sign(c).toInt() else 0
        }
        val gap = 8
        val raw = ArrayList<IntArray>()
        var k = 0
        while (k < n) {
            val d0 = dirArr[k]
            if (d0 == 0) { k++; continue }
            var end = k
            var j = k + 1
            while (j < n) {
                if (dirArr[j] == d0) { end = j; j++; continue }
                if (dirArr[j] != 0) break // opposite-direction chicane turn: split cleanly
                var look = j
                while (look < n && look - j <= gap && dirArr[look] == 0) look++
                if (look < n && look - j <= gap && dirArr[look] == d0) { j = look; continue }
                break
            }
            raw.add(intArrayOf(k, end, d0))
            k = end + 1
        }
        if (raw.size >= 2) {
            val first = raw.first()
            val last = raw.last()
            if (first[2] == last[2] && last[1] >= n - 1 - gap && first[0] <= gap) {
                first[0] = first[0] - n
                raw.removeAt(raw.size - 1)
            }
        }
        val out = ArrayList<TrackCorner>()
        for (r in raw) {
            val startIdx = r[0]
            val endIdx = r[1]
            val len = endIdx - startIdx + 1
            if (len < 4) continue
            var sum = 0.0
            var peakK = -1.0
            var peakT = len / 2
            for (t in 0 until len) {
                val idx = ((startIdx + t) % n + n) % n
                if (t % 2 == 0) sum += curv[idx]
                val ak = abs(curv[idx])
                if (ak > peakK) { peakK = ak; peakT = t }
            }
            val totalAngleRad = abs(sum) * 2.0 * ds
            if (totalAngleRad < 0.16 && peakK < 0.0085) continue
            // Anchor apexS to the first prominent curvature peak (>= 78% of max curvature) so long
            // multi-apex / 180-deg sweepers anchor braking boards to turn-in/first apex rather than exit
            var apexT = peakT
            for (t in 0 until peakT) {
                val idx = ((startIdx + t) % n + n) % n
                val nextIdx = ((startIdx + t + 1) % n + n) % n
                val ak = abs(curv[idx])
                if (ak >= 0.78 * peakK && ak >= abs(curv[nextIdx])) {
                    apexT = t
                    break
                }
            }
            val apexIdx = ((startIdx + apexT) % n + n) % n
            val entryS = (((startIdx % n) + n) % n) * ds
            val exitS = entryS + (len - 1) * ds
            val apexS = apexIdx * ds
            out.add(TrackCorner(0, entryS, apexS, exitS, r[2], startIdx, len))
        }
        out.sortBy { it.entryS }
        return out.mapIndexed { i, c -> c.copy(num = i + 1) }
    }

    private fun smooth(src: DoubleArray, half: Int): DoubleArray {
        val out = DoubleArray(n)
        val win = half * 2 + 1
        for (i in 0 until n) {
            var sum = 0.0
            for (k in -half..half) sum += src[(i + k + n * 2) % n]
            out[i] = sum / win
        }
        return out
    }

    private fun smoothAngles(src: DoubleArray, half: Int): DoubleArray {
        val out = DoubleArray(n)
        for (i in 0 until n) {
            var c = 0.0
            var s = 0.0
            for (k in -half..half) {
                val a = src[(i + k + n * 2) % n]
                c += cos(a)
                s += sin(a)
            }
            out[i] = atan2(s, c)
        }
        return out
    }

    private fun angleDiff(a: Double, b: Double): Double {
        var d = a - b
        while (d > Math.PI) d -= 2 * Math.PI
        while (d < -Math.PI) d += 2 * Math.PI
        return d
    }

    fun idxAt(s: Double): Int {
        var ss = s % totalLen
        if (ss < 0) ss += totalLen
        return (ss / ds).toInt().coerceIn(0, n - 1)
    }

    fun interp(arr: DoubleArray, s: Double): Double {
        var ss = s % totalLen
        if (ss < 0) ss += totalLen
        val f = ss / ds
        val i = f.toInt().coerceIn(0, n - 1)
        val j = (i + 1) % n
        val t = f - i
        return arr[i] + (arr[j] - arr[i]) * t
    }

    fun lineCurvAt(s: Double): Double = interp(lineCurv, s)
    fun lineOffAt(s: Double): Double = interp(lineOff, s)
    fun headingAt(s: Double): Double {
        var ss = s % totalLen
        if (ss < 0) ss += totalLen
        val f = ss / ds
        val i = f.toInt().coerceIn(0, n - 1)
        val j = (i + 1) % n
        val t = f - i
        return heading[i] + angleDiff(heading[j], heading[i]) * t
    }

    /** Direction of travel along the racing line (world heading, clockwise-positive). */
    fun lineHeadingAt(s: Double): Double {
        var ss = s % totalLen
        if (ss < 0) ss += totalLen
        val f = ss / ds
        val i = f.toInt().coerceIn(0, n - 1)
        val j = (i + 1) % n
        val t = f - i
        return lineHeading[i] + angleDiff(lineHeading[j], lineHeading[i]) * t
    }

    /** Corner the car is currently inside or just exited/approaching (for spin & HUD attribution). */
    fun activeOrRecentCorner(s: Double, lookback: Double = 75.0, lookahead: Double = 45.0): TrackCorner? {
        if (corners.isEmpty()) return null
        var ss = s % totalLen
        if (ss < 0) ss += totalLen
        for (c in corners) {
            val inside = if (c.exitS <= totalLen) (ss >= c.entryS && ss <= c.exitS)
            else (ss >= c.entryS || ss <= c.exitS - totalLen)
            if (inside) return c
        }
        var bestRecent: TrackCorner? = null
        var bestSince = Double.MAX_VALUE
        for (c in corners) {
            val exitWrap = c.exitS % totalLen
            var sinceExit = ss - exitWrap
            if (sinceExit < 0) sinceExit += totalLen
            if (sinceExit <= lookback && sinceExit < bestSince) {
                bestSince = sinceExit
                bestRecent = c
            }
        }
        if (bestRecent != null) return bestRecent
        var bestAhead: TrackCorner? = null
        var bestTo = Double.MAX_VALUE
        for (c in corners) {
            var toEntry = c.entryS - ss
            if (toEntry < 0) toEntry += totalLen
            if (toEntry <= lookahead && toEntry < bestTo) {
                bestTo = toEntry
                bestAhead = c
            }
        }
        return bestAhead ?: corners.minByOrNull {
            val d1 = abs(ss - it.apexS)
            min(d1, totalLen - d1)
        }
    }

    /** World position for a lateral offset relative to the centerline (positive = right). */
    fun centerPoint(s: Double, lateral: Double): Pair<Double, Double> {
        var ss = s % totalLen
        if (ss < 0) ss += totalLen
        val f = ss / ds
        val i = f.toInt().coerceIn(0, n - 1)
        val j = (i + 1) % n
        val t = f - i
        val px = x[i] + (x[j] - x[i]) * t
        val py = y[i] + (y[j] - y[i]) * t
        val h = heading[i] + angleDiff(heading[j], heading[i]) * t
        return px - sin(h) * lateral to py + cos(h) * lateral
    }

    /** World position of the car given track position s and lateral deviation from the racing line. */
    fun carPoint(s: Double, lat: Double): Pair<Double, Double> = centerPoint(s, lineOffAt(s) + lat)
}

class Track(
    val geom: TrackGeometry,
    val gripScale: Double,
    val refLapSec: Double = -1.0,
    val downforceOverride: Double = Double.NaN
) {
    val def: Circuit get() = geom.def
    val downforce: Double get() = (if (downforceOverride.isNaN()) geom.def.downforce else downforceOverride).coerceIn(0.0, 1.0)
}

object TrackCache {
    private val cache = HashMap<String, Track>()
    private val lossCache = HashMap<String, Double>()

    @Synchronized
    fun get(circuit: Circuit): Track {
        return cache.getOrPut(circuit.id) { calibrate(circuit) }
    }

    @Synchronized
    fun standingLoss(circuit: Circuit): Double {
        return lossCache.getOrPut(circuit.id) { ReferenceDriver.standingLoss(get(circuit)) }
    }

    /** Find the circuit grip multiplier so a flying reference lap equals the circuit's target pole time. */
    private fun calibrate(circuit: Circuit): Track {
        val geom = TrackGeometry(circuit)
        // 1. Sub-millisecond analytical speed-profile seed narrows gripScale bracket by ~10x
        var alo = 0.12
        var ahi = 6.50
        repeat(18) {
            val amid = 0.5 * (alo + ahi)
            val tEst = ReferenceDriver.flyingProfileTime(Track(geom, amid), CarPerf.BASE)
            if (tEst > circuit.targetPoleSec) alo = amid else ahi = amid
        }
        val gSeed = 0.5 * (alo + ahi)

        // 2. Tight full-physics bracket + 9 bisections (hits targetPoleSec to <0.02 s in half the steps)
        var lo = (gSeed * 0.88).coerceAtLeast(0.12)
        var hi = (gSeed * 1.32).coerceAtMost(6.50)
        var lapHi = ReferenceDriver.flyingLapTime(Track(geom, hi), CarPerf.BASE)
        var expand = 0
        while ((lapHi < 0 || lapHi > circuit.targetPoleSec) && hi < 6.49 && expand < 4) {
            lo = hi
            hi = (hi * 1.45).coerceAtMost(6.50)
            lapHi = ReferenceDriver.flyingLapTime(Track(geom, hi), CarPerf.BASE)
            expand++
        }
        val lapLo = ReferenceDriver.flyingLapTime(Track(geom, lo), CarPerf.BASE)
        if (lapLo > 0 && lapLo < circuit.targetPoleSec) {
            lo = 0.12
        }
        repeat(9) {
            val mid = 0.5 * (lo + hi)
            val t = Track(geom, mid)
            val lap = ReferenceDriver.flyingLapTime(t, CarPerf.BASE)
            if (lap < 0 || lap > circuit.targetPoleSec) {
                lo = mid
            } else {
                hi = mid
            }
        }
        val finalGrip = 0.5 * (lo + hi)
        val finalLap = ReferenceDriver.flyingLapTime(Track(geom, finalGrip), CarPerf.BASE)
        return Track(geom, finalGrip, finalLap)
    }

    /** For tests: clear cached tracks. */
    @Synchronized
    fun clear() {
        cache.clear()
        lossCache.clear()
        ReferenceDriver.clearCaches()
    }
}

/** Optimal reference driver: follows the speed profile computed from grip and braking limits. */
object ReferenceDriver {
    /**
     * Low-downforce tracks (df = 0.0, Monza) keep our light 0.835 margin where pushing past the limit
     * breaks grip easily; high-downforce wing packages (df -> 1.0) expand planted physical cornering
     * grip headroom above reference pace so the car carries more speed without losing grip!
     */
    fun cornerGripMargin(downforce: Double): Double =
        0.835 - 0.085 * downforce.coerceIn(0.0, 1.0)

    fun speedProfile(track: Track, perf: CarPerf): DoubleArray {
        val g = track.geom
        val df = track.downforce
        val topV = perf.effectiveTopSpeed(df)
        val grip = perf.grip * track.gripScale
        val c = cornerGripMargin(df)
        val a = CarPerf.aeroLatA(df)
        val b = CarPerf.aeroLatB(df)
        val profile = DoubleArray(g.n)
        for (i in 0 until g.n) {
            val k = abs(g.lineCurv[i])
            // Closed-form solution to: k * v^2 = c * (grip + (a * v^2) / (1 + b * v^2))
            val vc = if (k <= 1e-5) {
                topV
            } else {
                val qa = k * b
                val qb = k - c * (grip * b + a)
                val disc = (qb * qb + 4.0 * qa * c * grip).coerceAtLeast(0.0)
                val v2 = (-qb + sqrt(disc)) / (2.0 * qa)
                if (v2.isFinite() && v2 > 0.0) sqrt(v2) else topV
            }
            profile[i] = min(vc, topV)
        }
        // braking is speed dependent (stronger at high speed & high downforce)
        val bf = 0.68
        repeat(2) {
            for (pass in 0 until g.n) {
                val i = g.n - 1 - pass
                val next = profile[(i + 1) % g.n]
                val kHere = abs(g.lineCurv[i])
                val gripHere = perf.gripAt(next, track.gripScale, df)
                val latFrac = (next * next * kHere / max(gripHere, 1.0)).coerceIn(0.0, 0.95)
                val bfEff = bf * sqrt((1.0 - 0.50 * latFrac * latFrac).coerceAtLeast(0.42))
                var allow = sqrt(next * next + 2 * bfEff * perf.brakeAt(next, df) * g.ds)
                repeat(3) { allow = sqrt(next * next + 2 * bfEff * perf.brakeAt(0.5 * (allow + next), df) * g.ds) }
                if (allow > topV) allow = topV
                if (allow < profile[i]) profile[i] = allow
            }
        }
        return profile
    }

    /** Reference driver's throttle/brake input at the current state. */
    fun control(track: Track, profile: DoubleArray, s: Double, v: Double): Double =
        controlTarget(track, track.geom.interp(profile, s), s, v, CarPerf.BASE)

    /** Reference driver's throttle/brake input using the car's actual perf envelope. */
    fun control(track: Track, perf: CarPerf, profile: DoubleArray, s: Double, v: Double): Double =
        controlTarget(track, track.geom.interp(profile, s), s, v, perf)

    /** Throttle/brake input to hold a target speed at track position s (friction-circle aware). */
    fun controlTarget(track: Track, target: Double, s: Double, v: Double, perf: CarPerf = CarPerf.BASE): Double {
        val k = abs(track.geom.lineCurvAt(s))
        val gripHere = perf.gripAt(v, track.gripScale, track.downforce)
        val latFrac = (v * v * k / max(gripHere, 1.0)).coerceIn(0.0, 1.0)
        // progressive squeeze out of corners: respects the rear friction circle so rears don't light up
        val throttleCap = when {
            latFrac > 0.68 -> 0.50
            latFrac > 0.25 -> 0.50 + 0.28 * (1.0 - (latFrac - 0.25) / 0.43)
            k > 0.0014 -> 0.78 + 0.16 * (1.0 - ((k - 0.0014) / 0.0040).coerceIn(0.0, 1.0))
            else -> 1.0
        }
        return if (v < target - 0.15) {
            ((target - v) * 1.5 + 0.3).coerceIn(0.0, 1.0).coerceAtMost(throttleCap)
        } else {
            -((v - target) * 1.10).coerceIn(0.0, 0.74)
        }
    }

    /**
     * Speed the car should be doing at the start/finish line on a flying lap so that a player who
     * takes over there has time to react and brake for the next corner. Never higher than the ideal
     * profile speed at the line; lower when a slow corner is close after the line.
     */
    fun handoverSpeed(track: Track, perf: CarPerf, reaction: Double = 0.5, brakeFactor: Double = 0.66): Double {
        val g = track.geom
        val prof = speedProfile(track, perf)
        val horizon = 420.0
        fun feasible(v0: Double): Boolean {
            var d = 0.0
            var k = 1
            while (d <= horizon && k <= g.n) {
                d += g.ds
                val lim = prof[k % g.n]
                if (v0 > lim) {
                    val braking = brakeFactor * perf.brakeAt(0.5 * (v0 + lim), track.downforce)
                    val need = v0 * reaction + (v0 * v0 - lim * lim) / (2 * braking)
                    if (need > d) return false
                }
                k++
            }
            return true
        }
        if (feasible(prof[0])) return prof[0]
        var lo = 10.0
        var hi = prof[0]
        repeat(24) {
            val mid = (lo + hi) / 2
            if (feasible(mid)) lo = mid else hi = mid
        }
        return lo
    }

    /** Returns the standing-start lap time, or -1 if the reference driver fails. */
    fun lapTime(track: Track, perf: CarPerf, maxTime: Double = 500.0): Double {
        val times = lapTimes(track, perf, 1, maxTime)
        return times.firstOrNull() ?: -1.0
    }

    private val solvedPerfCache = HashMap<String, CarPerf>()
    private val standingCumCache = HashMap<String, DoubleArray>()
    private val flyingCumCache = HashMap<String, DoubleArray>()
    private val paceCumCache = HashMap<String, DoubleArray>()

    @Synchronized
    fun clearCaches() {
        solvedPerfCache.clear()
        standingCumCache.clear()
        flyingCumCache.clear()
        paceCumCache.clear()
    }

    /** Fast analytical lap-time estimate directly from the speed profile (~0.02 ms, no CarSim stepping). */
    fun flyingProfileTime(track: Track, perf: CarPerf): Double {
        val g = track.geom
        val profile = speedProfile(track, perf)
        var sum = 0.0
        for (i in 0 until g.n) sum += g.ds / max(profile[i], 4.0)
        return sum
    }

    /** Speed of the reference driver on the start/finish line: the flying hot-lap start speed. */
    fun flyingStartSpeed(track: Track, perf: CarPerf): Double = speedProfile(track, perf)[0]

    /** Optimal flying lap time (car already at speed on the line), or -1 if the reference driver fails. */
    fun flyingLapTime(track: Track, perf: CarPerf, maxTime: Double = 500.0): Double {
        val profile = speedProfile(track, perf)
        val sim = CarSim(track, perf)
        sim.telemetryEnabled = false
        sim.v = profile[0]
        val dt = 0.02
        var t = 0.0
        while (t < maxTime) {
            val input = control(track, perf, profile, sim.s, sim.v)
            sim.step(input, dt)
            t += dt
            if (sim.pendingCrash) return -1.0
            if (sim.lapCrossed) return t - sim.s / max(sim.v, 1.0)
        }
        return -1.0
    }

    /** Timed laps from a standing start: returns up to [laps] lap times (flying after the first). */
    fun lapTimes(track: Track, perf: CarPerf, laps: Int = 2, maxTime: Double = 800.0): List<Double> {
        val sim = CarSim(track, perf)
        sim.telemetryEnabled = false
        val profile = speedProfile(track, perf)
        val dt = 0.02
        var t = 0.0
        var launched = false
        var warmup = 0.0
        val out = ArrayList<Double>()
        var lastCross = 0.0
        while (t < maxTime) {
            val input = control(track, perf, profile, sim.s, sim.v)
            sim.step(input, dt)
            t += dt
            if (sim.v > 0.5) launched = true
            if (sim.v < 0.05) { warmup += dt; if (warmup > 3.0) return out } else warmup = 0.0
            if (sim.pendingCrash) return out
            if (launched && sim.lapCrossed) {
                out.add(t - lastCross)
                lastCross = t
                if (out.size >= laps) return out
            }
        }
        return out
    }

    /**
     * Cumulative time by sample index for a real physics-stepped flying lap (size n+1, seconds).
     * Steps an actual [CarSim] starting at [handoverSpeed] so the on-track Pace Car ghost and live
     * delta obey real F1 engine acceleration, gear shifts, traction limits, and aero drag!
     */
    fun flyingCumTimes(track: Track, perf: CarPerf, maxTime: Double = 500.0): DoubleArray {
        val key = "${track.def.id}|${"%.4f".format(track.gripScale)}|${"%.4f".format(perf.topSpeed)}|${"%.4f".format(perf.accel)}|${"%.4f".format(perf.brake)}|${"%.4f".format(perf.grip)}"
        synchronized(this) {
            flyingCumCache[key]?.let { return it }
        }
        val g = track.geom
        val n = g.n
        val out = DoubleArray(n + 1)
        val profile = speedProfile(track, perf)
        val sim = CarSim(track, perf)
        sim.telemetryEnabled = false
        sim.v = handoverSpeed(track, perf)
        sim.primeForFlyingStart()
        val dt = 0.01
        var t = 0.0
        var idx = 1
        var ok = false
        while (t < maxTime && idx <= n) {
            val input = control(track, perf, profile, sim.s, sim.v)
            sim.step(input, dt)
            t += dt
            if (sim.pendingCrash) break
            if (sim.lapCrossed) {
                val tCross = t - sim.s / max(sim.v, 1.0)
                while (idx <= n) { out[idx] = tCross; idx++ }
                ok = true
                break
            }
            while (idx <= n - 1 && sim.s >= idx * g.ds) {
                out[idx] = t - (sim.s - idx * g.ds) / max(sim.v, 1.0)
                idx++
            }
        }
        if (!ok) {
            // analytical fallback with forward-acceleration limiting
            val df = track.downforce
            val topV = perf.effectiveTopSpeed(df)
            val vFwd = profile.copyOf()
            repeat(2) {
                for (i in 0 until n) {
                    val nxt = (i + 1) % n
                    val vCur = vFwd[i]
                    val netAcc = (perf.accelAt(vCur, df) - perf.dragAt(vCur, df)).coerceAtLeast(0.5)
                    val vAllow = sqrt(vCur * vCur + 2.0 * netAcc * g.ds).coerceAtMost(topV)
                    if (vAllow < vFwd[nxt]) vFwd[nxt] = vAllow
                }
            }
            for (i in 0 until n) out[i + 1] = out[i] + g.ds / max(vFwd[i], 4.0)
        }
        synchronized(this) {
            flyingCumCache[key] = out
        }
        return out
    }

    /**
     * Cumulative flying-lap time table (size n+1) for the FIA Mercedes-AMG GT Black Series Pace Car:
     * closed-wheel twin-turbo V8 GT coupe (~315 kph straight-line ceiling, lower aero cornering downforce
     * than an F1 floor, realistic corner-exit traction) calibrated to [targetPaceLap] (~3.3-4.4 s slower
     * than an F1 car so it never outpaces an F1 car).
     */
    fun paceCarCumTimes(track: Track, f1Perf: CarPerf, targetPaceLap: Double): DoubleArray {
        val key = "${track.def.id}|${"%.4f".format(track.gripScale)}|${"%.4f".format(f1Perf.grip)}|${"%.3f".format(targetPaceLap)}"
        synchronized(this) {
            paceCumCache[key]?.let { return it }
        }
        val g = track.geom
        val n = g.n
        // Closed-wheel GT coupe aero: fraction of F1 ground-effect downforce + ~315 kph V8 top speed
        val gtDf = (track.downforce * 0.35).coerceIn(0.0, 0.35)
        val topV = min(f1Perf.effectiveTopSpeed(track.downforce) * 0.915, 87.5)
        val gtGrip = f1Perf.grip * track.gripScale * 0.85
        val a = CarPerf.aeroLatA(gtDf) * 0.65
        val b = CarPerf.aeroLatB(gtDf)
        val c = 0.82
        val vProf = DoubleArray(n)
        for (i in 0 until n) {
            val k = abs(g.lineCurv[i])
            val vc = if (k <= 1e-5) {
                topV
            } else {
                val qa = k * b
                val qb = k - c * (gtGrip * b + a)
                val disc = (qb * qb + 4.0 * qa * c * gtGrip).coerceAtLeast(0.0)
                val v2 = (-qb + sqrt(disc)) / (2.0 * qa)
                if (v2.isFinite() && v2 > 0.0) sqrt(v2) else topV
            }
            vProf[i] = min(vc, topV)
        }
        // Backward braking envelope
        val bf = 0.64
        repeat(2) {
            for (pass in 0 until n) {
                val i = n - 1 - pass
                val next = vProf[(i + 1) % n]
                val brk = f1Perf.brakeAt(next, gtDf) * 0.86
                val allow = sqrt(next * next + 2.0 * bf * brk * g.ds).coerceAtMost(topV)
                if (allow < vProf[i]) vProf[i] = allow
            }
        }
        // Forward V8 acceleration envelope out of slow corners (no unrealistic teleporting!)
        repeat(2) {
            for (i in 0 until n) {
                val nxt = (i + 1) % n
                val vCur = vProf[i]
                val netAcc = (f1Perf.accelAt(vCur, gtDf) * 0.90 - f1Perf.dragAt(vCur, gtDf)).coerceAtLeast(0.5)
                val vAllow = sqrt(vCur * vCur + 2.0 * netAcc * g.ds).coerceAtMost(topV)
                if (vAllow < vProf[nxt]) vProf[nxt] = vAllow
            }
        }
        val raw = DoubleArray(n + 1)
        for (i in 0 until n) {
            val vMid = 0.5 * (vProf[i] + vProf[(i + 1) % n])
            raw[i + 1] = raw[i] + g.ds / max(vMid, 4.0)
        }
        val scale = if (raw[n] > 0.5) targetPaceLap / raw[n] else 1.0
        val out = DoubleArray(n + 1) { raw[it] * scale }
        synchronized(this) {
            paceCumCache[key] = out
        }
        return out
    }

    /** Cumulative time by sample index for a standing-start lap driven by the reference driver (size n+1). */
    fun standingCumTimes(track: Track, perf: CarPerf, maxTime: Double = 600.0): DoubleArray {
        val key = "${track.def.id}|${"%.4f".format(track.gripScale)}|${"%.4f".format(perf.topSpeed)}|${"%.4f".format(perf.accel)}|${"%.4f".format(perf.brake)}|${"%.4f".format(perf.grip)}"
        synchronized(this) {
            standingCumCache[key]?.let { return it }
        }
        val g = track.geom
        val n = g.n
        val out = DoubleArray(n + 1)
        val profile = speedProfile(track, perf)
        val sim = CarSim(track, perf)
        sim.telemetryEnabled = false
        val dt = 0.02
        var t = 0.0
        var idx = 1
        var ok = false
        while (t < maxTime && idx <= n) {
            val input = control(track, perf, profile, sim.s, sim.v)
            sim.step(input, dt)
            t += dt
            if (sim.pendingCrash) break
            if (sim.lapCrossed) {
                val tCross = t - sim.s / max(sim.v, 1.0)
                while (idx <= n) { out[idx] = tCross; idx++ }
                ok = true
                break
            }
            while (idx <= n - 1 && sim.s >= idx * g.ds) {
                out[idx] = t - (sim.s - idx * g.ds) / max(sim.v, 1.0)
                idx++
            }
        }
        if (!ok) {
            // fall back to flying times plus a typical launch penalty
            val fly = flyingCumTimes(track, perf)
            val loss = standingLoss(track)
            for (i in 0..n) out[i] = fly[i] + loss * i / n
        }
        synchronized(this) {
            standingCumCache[key] = out
        }
        return out
    }

    /** Seconds lost on a standing-start lap compared with a flying lap (launch + acceleration). */
    fun standingLoss(track: Track): Double {
        val times = lapTimes(track, CarPerf.BASE, 2)
        return if (times.size >= 2) (times[0] - times[1]).coerceAtLeast(0.0) else 1.5
    }

    /** Binary search a uniform car scale so the reference driver's flying lap hits targetLap. */
    fun solveCarForLap(track: Track, basePerf: CarPerf, targetLap: Double): CarPerf {
        val key = "${track.def.id}|${"%.4f".format(track.gripScale)}|${"%.4f".format(basePerf.topSpeed)}|${"%.4f".format(basePerf.accel)}|${"%.4f".format(basePerf.brake)}|${"%.4f".format(basePerf.grip)}|${"%.4f".format(targetLap)}"
        synchronized(this) {
            solvedPerfCache[key]?.let { return it }
        }
        val baseProf = flyingProfileTime(track, CarPerf.BASE)
        val ratio = if (track.refLapSec > 0.0 && baseProf > 1.0) track.refLapSec / baseProf else 1.04
        var alo = 0.70
        var ahi = 1.30
        repeat(16) {
            val amid = 0.5 * (alo + ahi)
            val est = flyingProfileTime(track, basePerf.scaled(amid)) * ratio
            if (est > targetLap) alo = amid else ahi = amid
        }
        val fSeed = 0.5 * (alo + ahi)

        var lo = (fSeed - 0.045).coerceAtLeast(0.70)
        var hi = (fSeed + 0.045).coerceAtMost(1.30)
        val lapHi = flyingLapTime(track, basePerf.scaled(hi))
        if (lapHi < 0 || lapHi > targetLap) hi = 1.30
        val lapLo = flyingLapTime(track, basePerf.scaled(lo))
        if (lapLo > 0 && lapLo < targetLap) lo = 0.70

        repeat(6) {
            val mid = 0.5 * (lo + hi)
            val lap = flyingLapTime(track, basePerf.scaled(mid))
            if (lap < 0 || lap > targetLap) lo = mid else hi = mid
        }
        val solved = basePerf.scaled(0.5 * (lo + hi))
        synchronized(this) {
            solvedPerfCache[key] = solved
        }
        return solved
    }

    /**
     * Subset of [TrackGeometry.corners] that actually require braking / speed reduction (filters out
     * flat-out kinks so they never get misleading 300/200/100 braking boards or hide real braking zones).
     */
    fun brakingCorners(track: Track, perf: CarPerf = CarPerf.BASE): List<TrackCorner> {
        val g = track.geom
        val corners = g.corners
        if (corners.isEmpty()) return emptyList()
        val prof = speedProfile(track, perf)
        val totalLen = g.totalLen
        val out = ArrayList<TrackCorner>()
        for (idx in corners.indices) {
            val c = corners[idx]
            val prev = corners[(idx - 1 + corners.size) % corners.size]
            val gapFromPrevApex = if (corners.size > 1) {
                ((c.apexS - prev.apexS) % totalLen + totalLen) % totalLen
            } else totalLen
            val lookback = min(220.0, (gapFromPrevApex - 12.0).coerceAtLeast(30.0))

            var vApproach = 0.0
            var d = 0.0
            while (d <= lookback) {
                val vHere = g.interp(prof, c.apexS - d)
                if (vHere > vApproach) vApproach = vHere
                d += g.ds
            }
            var vMin = Double.MAX_VALUE
            for (t in 0 until c.lenIdx) {
                val sampleIdx = ((c.startIdx + t) % g.n + g.n) % g.n
                if (prof[sampleIdx] < vMin) vMin = prof[sampleIdx]
            }
            vMin = min(vMin, g.interp(prof, c.apexS))
            // Require >= 5.5 m/s (~20 kph) speed drop so flat-out kinks never show braking boards
            if (vApproach - vMin >= 5.5) {
                out.add(c)
            }
        }
        return out
    }

    /**
     * Consistent 300 / 200 / 100 m distance boards measured strictly from each braking corner's
     * [TrackCorner.apexS], wrapping cleanly across s = 0 for Turn 1 and never placing a board
     * inside or behind the previous braking corner.
     */
    fun buildBrakingBoards(track: Track, perf: CarPerf = CarPerf.BASE): List<BrakingBoardSpec> {
        val g = track.geom
        val totalLen = g.totalLen
        val bCorners = brakingCorners(track, perf)
        if (bCorners.isEmpty()) return emptyList()
        val out = ArrayList<BrakingBoardSpec>()
        for (i in bCorners.indices) {
            val c = bCorners[i]
            val prev = bCorners[(i - 1 + bCorners.size) % bCorners.size]
            val apexGap = if (bCorners.size > 1) {
                ((c.apexS - prev.apexS) % totalLen + totalLen) % totalLen
            } else totalLen
            val prevExitWrap = ((prev.exitS % totalLen) + totalLen) % totalLen
            val exitGap = if (bCorners.size > 1) {
                ((c.apexS - prevExitWrap) % totalLen + totalLen) % totalLen
            } else totalLen
            val maxBoardDist = min(apexGap - 32.0, exitGap + 16.0)
            for (dist in intArrayOf(300, 200, 100)) {
                if (dist <= maxBoardDist) {
                    val sBoard = ((c.apexS - dist) % totalLen + totalLen) % totalLen
                    out.add(BrakingBoardSpec(cornerNum = c.num, distMeters = dist, s = sBoard, apexS = c.apexS))
                }
            }
        }
        return out
    }
}
