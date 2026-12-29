package com.justan.f1manager.sim

import com.justan.f1manager.data.Circuit
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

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
        curv = smooth(rawCurv, 6)
        // 6. racing line: move toward the inside of each corner, generously smoothed so it flows
        val rawOff = DoubleArray(n) { i ->
            (curv[i] * 560.0).coerceIn(-3.2, 3.2)
        }
        lineOff = smooth(rawOff, 28)
        // 7. curvature of the racing line
        val lx = DoubleArray(n)
        val ly = DoubleArray(n)
        for (i in 0 until n) {
            val nx = -sin(heading[i])
            val ny = cos(heading[i])
            lx[i] = x[i] + nx * lineOff[i]
            ly[i] = y[i] + ny * lineOff[i]
        }
        lineHeading = DoubleArray(n)
        for (i in 0 until n) {
            val a = (i - 1 + n) % n
            val b = (i + 1) % n
            lineHeading[i] = atan2(ly[b] - ly[a], lx[b] - lx[a])
        }
        val rawLineCurv = DoubleArray(n)
        for (i in 0 until n) {
            val a = (i - 1 + n) % n
            val b = (i + 1) % n
            rawLineCurv[i] = angleDiff(lineHeading[b], lineHeading[a]) / (2 * ds)
        }
        lineCurv = smooth(rawLineCurv, 3)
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
        val i = idxAt(s)
        return heading[i]
    }

    /** Direction of travel along the racing line (world heading, clockwise-positive). */
    fun lineHeadingAt(s: Double): Double {
        val i = idxAt(s)
        return lineHeading[i]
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

class Track(val geom: TrackGeometry, val gripScale: Double) {
    val def: Circuit get() = geom.def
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
        var lo = 0.30
        var hi = 3.60
        var best = Track(geom, 1.0)
        repeat(20) {
            val mid = (lo + hi) / 2
            val t = Track(geom, mid)
            val lap = ReferenceDriver.flyingLapTime(t, CarPerf.BASE)
            best = t
            if (lap < 0) {
                lo = mid
            } else if (lap > circuit.targetPoleSec) {
                lo = mid
            } else {
                hi = mid
            }
        }
        return Track(geom, (lo + hi) / 2)
    }

    /** For tests: clear cached tracks. */
    fun clear() { cache.clear() }
}

/** Optimal reference driver: follows the speed profile computed from grip and braking limits. */
object ReferenceDriver {
    fun speedProfile(track: Track, perf: CarPerf): DoubleArray {
        val g = track.geom
        val grip = perf.grip * track.gripScale
        val profile = DoubleArray(g.n)
        for (i in 0 until g.n) {
            val k = abs(g.lineCurv[i])
            // v^2 k = 0.94 * (grip + DOWNFORCE_GRIP v^2): downforce raises cornering speed with v^2
            val denom = k - 0.94 * CarPerf.DOWNFORCE_GRIP
            val vc = when {
                k <= 1e-5 -> perf.topSpeed
                denom <= 1e-7 -> perf.topSpeed
                else -> sqrt(0.94 * grip / denom)
            }
            profile[i] = min(vc, perf.topSpeed)
        }
        // braking is speed dependent (stronger at high speed), so solve the braking distance
        // with the brake curve evaluated at the average speed of each step
        val bf = 0.74
        repeat(2) {
            for (pass in 0 until g.n) {
                val i = g.n - 1 - pass
                val next = profile[(i + 1) % g.n]
                var allow = sqrt(next * next + 2 * bf * perf.brakeAt(next) * g.ds)
                repeat(3) { allow = sqrt(next * next + 2 * bf * perf.brakeAt(0.5 * (allow + next)) * g.ds) }
                if (allow > perf.topSpeed) allow = perf.topSpeed
                if (allow < profile[i]) profile[i] = allow
            }
        }
        return profile
    }

    /** Reference driver's throttle/brake input at the current state. */
    fun control(track: Track, profile: DoubleArray, s: Double, v: Double): Double =
        controlTarget(track, track.geom.interp(profile, s), s, v)

    /** Throttle/brake input to hold a target speed at track position s. */
    fun controlTarget(track: Track, target: Double, s: Double, v: Double): Double {
        val steer = (abs(track.geom.lineCurvAt(s)) / 0.010).coerceIn(0.0, 1.0)
        val throttleCap = if (steer > 0.04) 0.80 else 1.0   // smooth driver: no wheelspin out of corners
        return if (v < target - 0.15) {
            ((target - v) * 1.5 + 0.3).coerceIn(0.0, 1.0).coerceAtMost(throttleCap)
        } else {
            -((v - target) * 0.9).coerceIn(0.0, 0.74)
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
                    val braking = brakeFactor * perf.brakeAt(0.5 * (v0 + lim))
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

    /** Speed of the reference driver on the start/finish line: the flying hot-lap start speed. */
    fun flyingStartSpeed(track: Track, perf: CarPerf): Double = speedProfile(track, perf)[0]

    /** Optimal flying lap time (car already at speed on the line), or -1 if the reference driver fails. */
    fun flyingLapTime(track: Track, perf: CarPerf, maxTime: Double = 500.0): Double {
        val profile = speedProfile(track, perf)
        val sim = CarSim(track, perf)
        sim.v = profile[0]
        val dt = 0.02
        var t = 0.0
        while (t < maxTime) {
            val input = control(track, profile, sim.s, sim.v)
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
        val profile = speedProfile(track, perf)
        val dt = 0.02
        var t = 0.0
        var launched = false
        var warmup = 0.0
        val out = ArrayList<Double>()
        var lastCross = 0.0
        while (t < maxTime) {
            val input = control(track, profile, sim.s, sim.v)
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

    /** Cumulative time by sample index for a flying lap at the reference driver's speed profile (size n+1, seconds). */
    fun flyingCumTimes(track: Track, perf: CarPerf): DoubleArray {
        val g = track.geom
        val profile = speedProfile(track, perf)
        val out = DoubleArray(g.n + 1)
        for (i in 0 until g.n) {
            out[i + 1] = out[i] + g.ds / max(profile[i], 4.0)
        }
        return out
    }

    /** Cumulative time by sample index for a standing-start lap driven by the reference driver (size n+1). */
    fun standingCumTimes(track: Track, perf: CarPerf, maxTime: Double = 600.0): DoubleArray {
        val g = track.geom
        val n = g.n
        val out = DoubleArray(n + 1)
        val profile = speedProfile(track, perf)
        val sim = CarSim(track, perf)
        val dt = 0.01
        var t = 0.0
        var idx = 1
        var ok = false
        while (t < maxTime && idx <= n) {
            val input = control(track, profile, sim.s, sim.v)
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
        return out
    }

    /** Seconds lost on a standing-start lap compared with a flying lap (launch + acceleration). */
    fun standingLoss(track: Track): Double {
        val times = lapTimes(track, CarPerf.BASE, 2)
        return if (times.size >= 2) (times[0] - times[1]).coerceAtLeast(0.0) else 1.5
    }

    /** Binary search a uniform car scale so the reference driver's flying lap hits targetLap. */
    fun solveCarForLap(track: Track, basePerf: CarPerf, targetLap: Double): CarPerf {
        var lo = 0.70
        var hi = 1.30
        repeat(15) {
            val mid = (lo + hi) / 2
            val lap = flyingLapTime(track, basePerf.scaled(mid))
            if (lap < 0 || lap > targetLap) lo = mid else hi = mid
        }
        return basePerf.scaled((lo + hi) / 2)
    }
}
