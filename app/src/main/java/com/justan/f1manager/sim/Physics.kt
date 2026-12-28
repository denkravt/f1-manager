package com.justan.f1manager.sim

import com.justan.f1manager.data.GameData
import com.justan.f1manager.data.UpgradeCat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign

/** Car performance envelope. All values in SI units (m/s, m/s^2). */
data class CarPerf(
    val topSpeed: Double,
    val accel: Double,
    val brake: Double,
    val grip: Double
) {
    fun scaled(f: Double): CarPerf = CarPerf(topSpeed * f, accel * f, brake * f, grip * f)

    companion object {
        // Reference (ideal, aero-neutral) 2026 car
        val BASE = CarPerf(topSpeed = 92.0, accel = 24.0, brake = 42.0, grip = 37.0)
    }
}

/** Builds the player's car envelope from purchased upgrades (category flavour applied before lap-time calibration). */
fun buildUpgradePerf(bought: Collection<String>): CarPerf {
    var top = CarPerf.BASE.topSpeed
    var acc = CarPerf.BASE.accel
    var brk = CarPerf.BASE.brake
    var grp = CarPerf.BASE.grip
    for (id in bought) {
        val u = GameData.upgradeById[id] ?: continue
        when (u.cat) {
            UpgradeCat.AERO -> grp *= 1.006
            UpgradeCat.POWER -> { top *= 1.0035; acc *= 1.005 }
            UpgradeCat.EFFICIENCY -> { brk *= 1.007; grp *= 1.0015 }
        }
    }
    return CarPerf(top, acc, brk, grp)
}

/**
 * Core lap physics, closely modelled on Lap Rat:
 *  - the car steers itself along the racing line
 *  - one input axis: positive = throttle, negative = brake
 *  - carrying too much speed into a corner pushes the car wide (off the ideal line)
 *  - braking harder than 80% locks the wheels, hurting braking and steering
 *  - leaving the racing surface slows you down; hitting the barrier is a crash
 */
class CarSim(val track: Track, val perf: CarPerf) {
    val geom: TrackGeometry get() = track.geom

    var s: Double = 0.0          // arc length along the centreline (m)
    var v: Double = 0.0          // speed (m/s)
    var lat: Double = 0.0        // lateral offset from the racing line (m, + = right)
    var latVel: Double = 0.0
    var locked: Boolean = false  // wheels currently locked
    var sliding: Boolean = false // tyres past their limit: car is sliding wide / drifting
    var wheelspin: Boolean = false // too much throttle for the available traction
    var spinning: Boolean = false  // big spin: car rotated past recovery until it slows down
    var yaw: Double = 0.0        // body rotation vs travel direction (rad, + = clockwise / right)
    var yawVel: Double = 0.0
    var flatspot: Boolean = false
    var offTrack: Boolean = false
    var lapCrossed: Boolean = false
    var pendingLockEvent: Boolean = false
    var pendingOffEvent: Boolean = false
    var pendingCrash: Boolean = false
    var pendingSpinEvent: Boolean = false
    var pendingOffTrackNow: Boolean = false

    /** Lateral distance from centreline (positive = right). */
    fun centerLateral(): Double = geom.lineOffAt(s) + lat

    fun isOffTrack(): Boolean = abs(centerLateral()) > geom.halfWidth

    fun reset() {
        s = 0.0; v = 0.0; lat = 0.0; latVel = 0.0
        locked = false; sliding = false; wheelspin = false; spinning = false
        yaw = 0.0; yawVel = 0.0
        flatspot = false; offTrack = false
        lapCrossed = false; pendingLockEvent = false; pendingOffEvent = false
        pendingCrash = false; pendingSpinEvent = false
    }

    /** Advance physics by dt seconds. input: -1 full brake .. +1 full throttle. */
    fun step(input: Double, dt: Double) {
        lapCrossed = false
        pendingLockEvent = false
        pendingOffEvent = false
        pendingCrash = false
        pendingSpinEvent = false

        val throttle = input.coerceIn(0.0, 1.0)
        val brake = (-input).coerceIn(0.0, 1.0)
        val wasLocked = locked
        // hysteresis: lock above 80% brake, only release below 68% (stops lock-state flicker)
        val lockedNow = if (locked) (brake > 0.68 && v > 14.0) else (brake > BRAKE_LOCK_THRESHOLD && v > 16.0)
        if (lockedNow && !wasLocked) {
            pendingLockEvent = true
            flatspot = true
        }
        locked = lockedNow

        val off = isOffTrack()

        // cornering demand first, so sliding wide also scrubs speed
        val kLine = geom.lineCurvAt(s)
        val steer = (abs(kLine) / 0.010).coerceIn(0.0, 1.0)
        val lowGear = (1.0 - v / (perf.topSpeed * 0.86)).coerceIn(0.0, 1.0)

        // ---- traction / oversteer ----------------------------------------------------------
        // Too much throttle lights up the rears; while steering that rotates the car (power
        // oversteer). Braking hard while turning unloads the rear and spins it (brake oversteer).
        var yawTorque = 0.0
        wheelspin = throttle > 0.88 && lowGear > 0.04 && v < perf.topSpeed * 0.80
        val thrOver = ((throttle - 0.86) / 0.14).coerceIn(0.0, 1.0)
        if (thrOver > 0.0 && steer > 0.04 && v > 2.0 && !off) {
            yawTorque += sign(kLine) * thrOver * lowGear * (0.25 + steer) * 7.5
        }
        val brkOver = ((brake - 0.78) / 0.22).coerceIn(0.0, 1.0)
        if (brkOver > 0.0 && steer > 0.04 && v > 14.0 && !off) {
            yawTorque += sign(kLine) * brkOver * (0.2 + steer) * (if (locked) 9.0 else 4.5)
        }
        val tractionLoss = wheelspin || brkOver > 0.25
        yawVel += (yawTorque - yaw * (if (tractionLoss) 2.0 else 5.5) - yawVel * 2.6) * dt
        if (yawVel > 5.0) yawVel = 5.0
        if (yawVel < -5.0) yawVel = -5.0
        yaw += yawVel * dt
        if (yaw > 3.05) { yaw = 3.05; yawVel = 0.0 }
        if (yaw < -3.05) { yaw = -3.05; yawVel = 0.0 }
        if (!spinning && abs(yaw) > 1.40) {
            spinning = true
            pendingSpinEvent = true
        }
        if (spinning && v < 9.0) spinning = false
        val yawLoss = (abs(yaw) / 1.6).coerceIn(0.0, 1.0)
        val cornering = steer > 0.03 || abs(latVel) > 1.0

        val gripMult = (if (off) 0.34 else 1.0) *
                (if (locked) 0.26 else 1.0) *
                (if (flatspot) 0.96 else 1.0) *
                (1.0 - 0.42 * yawLoss) *
                (if (spinning) 0.55 else 1.0)
        val avail = perf.grip * track.gripScale * gripMult
        val need = v * v * abs(kLine)
        var latAcc = 0.0
        var excess = 0.0
        if (need > avail && v > 4.0 && !off) {
            // understeer: too fast for the corner -> the car washes wide; the self-steer
            // cannot keep it on the racing line once the tyres are past their limit
            excess = need - avail
            latAcc += -sign(kLine) * (excess * 1.5 + 1.4)
        }
        if (locked && v > 16.0 && abs(kLine) > 0.0008) {
            latAcc += -sign(kLine) * 6.0
        }
        // once the body is rotated (oversteer / spin) the car keeps sliding outward
        if (abs(yaw) > 0.12) {
            latAcc += -sign(yaw) * (abs(yaw) - 0.12) * 2.6 * (if (sign(yaw) == sign(kLine)) 1.0 else 0.5)
        }
        val slidingNow = excess > 0.0 || (locked && v > 8.0) || abs(yaw) > 0.25
        sliding = slidingNow
        // self-aligning steering: weak while the tyres are sliding so the car drifts wide and
        // carries its momentum; it only bites again once you have slowed below the limit
        val align = if (off) 0.55 else if (slidingNow) 0.62 else 1.55
        val damp = if (off) 1.2 else if (slidingNow) 1.1 else 2.3
        latAcc += -lat * align * (if (locked) 0.35 else 1.0) - latVel * damp

        // longitudinal
        var accel = 0.0
        if (throttle > 0.0 && v < perf.topSpeed) {
            val r = v / perf.topSpeed
            accel += throttle * perf.accel * (1.0 - 0.58 * r * r)
        }
        if (brake > 0.0) {
            accel -= brake * perf.brake * (if (locked) 0.55 else 1.0)
        }
        // drag + rolling resistance, more on grass
        accel -= 0.5 + 0.00025 * v * v
        if (excess > 0.0) accel -= excess * 0.26      // tyre scrub while sliding wide
        if (abs(latVel) > 0.4) accel -= abs(latVel) * 1.1   // slide friction bleeding speed
        if (abs(yaw) > 0.3) accel -= abs(yaw) * 1.6          // sideways tyres drag hard
        if (spinning) accel -= 5.0
        if (locked) accel -= 1.5                       // flat-spotted tyres drag
        if (off) accel -= 8.5 + 0.0030 * v * v
        if (wheelspin && accel > 0.0) accel *= 0.72    // spinning rears, less drive
        v = (v + accel * dt).coerceIn(0.0, perf.topSpeed)

        // lateral
        latVel += latAcc * dt
        lat += latVel * dt

        // off-track transitions + barrier
        val nowOff = isOffTrack()
        if (nowOff && !offTrack) pendingOffEvent = true
        offTrack = nowOff
        pendingOffTrackNow = nowOff
        if (abs(centerLateral()) > geom.halfWidth + geom.runoff && v > 1.5) {
            pendingCrash = true
        }

        // move along the track
        val ns = s + v * dt
        if (ns >= geom.totalLen) {
            s = ns - geom.totalLen
            lapCrossed = true
        } else {
            s = ns
        }
    }

    companion object {
        const val BRAKE_LOCK_THRESHOLD = 0.80
    }
}

enum class SessionMode { PRACTICE, QUALIFYING, RACE }

data class LapRecord(
    val time: Double,          // includes penalties
    val rawTime: Double,
    val penalty: Double,
    val topSpeedKmh: Double,
    val lockups: Int,
    val offTracks: Int,
    val valid: Boolean = true
)

data class SessionEvent(val kind: EventKind, val message: String)

enum class EventKind { LOCKUP, OFF_TRACK, PENALTY, LAP, CRASH, SPIN, FINISH }

/**
 * One timed session: practice (5:00 of flying hot laps), qualifying (best of 3 separate flying
 * hot laps, any track-limits breach voids the lap) or race (5 consecutive laps from a standing start).
 */
class HotLapSession(
    val mode: SessionMode,
    val track: Track,
    val perf: CarPerf,
    val timeLimitSec: Double = GameData.PRACTICE_SECONDS,
    val attempts: Int = GameData.QUALI_ATTEMPTS,
    val totalLaps: Int = GameData.RACE_LAPS
) {
    var sim = CarSim(track, perf)
        private set

    var phase: Phase = Phase.READY
        private set

    enum class Phase { READY, RUNNING, BETWEEN_ATTEMPTS, FINISHED }

    var started: Boolean = false
        private set
    var elapsed: Double = 0.0      // practice countdown / total session clock
    var lapClock: Double = 0.0
    var attemptIndex: Int = 0      // qualifying: 0-based current attempt
    var currentLap: Int = 0        // completed laps in this run
    var laps: MutableList<LapRecord> = mutableListOf()
    var events: MutableList<SessionEvent> = mutableListOf()
    var offCount: Int = 0          // race: offs toward the next 3-off-track time penalty
    var totalOffTracks: Int = 0
    var totalLockups: Int = 0
    var penaltiesSec: Double = 0.0 // total penalty seconds accrued in the session
    var racePenaltySec: Double = 0.0 // race: added to the final race time, never to a single lap
    var lapTopSpeed: Double = 0.0
    var lapLockups: Int = 0
    var lapOffs: Int = 0
    var crashed: Boolean = false
    var voidReason: String? = null // qualifying: why the current attempt was voided
    var lastLap: LapRecord? = null
    private var alertLockups: Int = 0

    /** Flying laps begin with an auto-driven run-up to the line (Lap Rat style countdown). */
    var approaching: Boolean = false
        private set
    var approachTimeLeft: Double = 0.0
        private set
    private var approachDuration: Double = 0.0
    private var approachElapsed: Double = 0.0
    private var approachCap: Double = 0.0
    private var approachProfile: DoubleArray? = null

    val isQualifying: Boolean get() = mode == SessionMode.QUALIFYING
    val timeLeft: Double get() = (timeLimitSec - elapsed).coerceAtLeast(0.0)
    val progress: Double get() = when (mode) {
        SessionMode.PRACTICE -> elapsed / timeLimitSec
        SessionMode.QUALIFYING -> (attemptIndex + currentLap.coerceAtMost(1)) * 1.0 / attempts
        SessionMode.RACE -> (laps.size + lapClock / 80.0) / totalLaps
    }

    fun begin() {
        when (mode) {
            SessionMode.QUALIFYING -> beginAttempt()
            else -> {
                sim.reset()
                started = false; elapsed = 0.0; lapClock = 0.0
                currentLap = 0
                offCount = 0; totalOffTracks = 0; totalLockups = 0
                penaltiesSec = 0.0; racePenaltySec = 0.0
                lapTopSpeed = 0.0; lapLockups = 0; lapOffs = 0
                crashed = false; voidReason = null
                phase = Phase.RUNNING
                if (mode == SessionMode.PRACTICE) startFlyingApproach()
            }
        }
    }

    /** Start (or restart) a qualifying hot-lap attempt. */
    fun beginAttempt() {
        sim.reset()
        started = false
        approaching = false
        lapClock = 0.0
        offCount = 0
        lapTopSpeed = 0.0
        lapLockups = 0
        lapOffs = 0
        crashed = false
        voidReason = null
        phase = Phase.RUNNING
        if (isQualifying) startFlyingApproach()
    }

    /**
     * Practice / qualifying laps start with an auto-driven run-up: the car is already on track a
     * few seconds before the start/finish line, following the reference line at a speed capped so
     * the player can still brake for the next corner when control is handed over at the line.
     */
    private fun startFlyingApproach() {
        val g = track.geom
        val n = g.n
        val prof = ReferenceDriver.speedProfile(track, perf)
        val cap = ReferenceDriver.handoverSpeed(track, perf)
        approachProfile = prof
        approachCap = cap
        // walk backwards from the line along the capped profile until we have ~3 s of countdown
        var acc = 0.0
        var steps = 0
        var idx = n - 1
        while (acc < 3.0 && steps < n / 3) {
            val vv = min(prof[idx], cap).coerceAtLeast(14.0)
            acc += g.ds / vv
            steps++
            idx = (idx - 1 + n) % n
        }
        val startS = (n - steps % n) * g.ds % g.totalLen
        sim.reset()
        sim.s = startS
        sim.v = min(prof[g.idxAt(startS)], cap).coerceAtLeast(14.0)
        approachDuration = acc
        approachElapsed = 0.0
        approachTimeLeft = acc
        approaching = true
        started = false
        lapClock = 0.0
    }

    /** Hand over control the moment the car crosses the start/finish line. */
    private fun finishApproach() {
        approaching = false
        approachTimeLeft = 0.0
        started = true
        lapClock = 0.0
        sim.pendingCrash = false
        sim.pendingOffEvent = false
        sim.pendingLockEvent = false
        sim.pendingSpinEvent = false
        sim.lat *= 0.5
        sim.latVel = 0.0
    }

    /** Call after a qualifying attempt has been recorded (or crashed) to move on. */
    fun nextAttempt() {
        if (attemptIndex + 1 >= attempts) {
            phase = Phase.FINISHED
            events.add(SessionEvent(EventKind.FINISH, "Qualifying complete"))
        } else {
            attemptIndex++
            phase = Phase.BETWEEN_ATTEMPTS
        }
    }

    /** From BETWEEN_ATTEMPTS: increment the attempt counter and start the next hot lap. */
    fun startNextAttempt() {
        if (attemptIndex + 1 >= attempts) {
            phase = Phase.FINISHED
        } else {
            attemptIndex++
            beginAttempt()
        }
    }

    fun abandon() { phase = Phase.FINISHED }

    fun step(input: Double, dt: Double) {
        if (phase != Phase.RUNNING) return
        if (approaching) {
            // auto-driver brings the car up to the line; player input is ignored until handover
            val prof = approachProfile ?: return
            val target = min(track.geom.interp(prof, sim.s), approachCap)
            val auto = ReferenceDriver.controlTarget(track, target, sim.s, sim.v)
            sim.step(auto, dt)
            approachElapsed += dt
            approachTimeLeft = (approachDuration - approachElapsed).coerceAtLeast(0.0)
            if (sim.pendingCrash) {
                // safety net: should never happen on the capped profile
                sim.reset(); sim.s = track.geom.totalLen - 20.0
            }
            if (sim.lapCrossed) finishApproach()
            return
        }
        val inp = input.coerceIn(-1.0, 1.0)
        if (!started) {
            if (inp > 0.05) {
                started = true
            } else {
                return
            }
        }
        sim.step(inp, dt)
        elapsed += dt
        lapClock += dt
        val sp = sim.v * 3.6
        if (sp > lapTopSpeed) lapTopSpeed = sp

        if (sim.pendingOffEvent) {
            when (mode) {
                SessionMode.PRACTICE -> {
                    // Track limits are not policed in practice: running wide just costs you time
                }
                SessionMode.QUALIFYING -> {
                    // Any track-limits breach deletes the lap
                    lapOffs++
                    totalOffTracks++
                    events.add(SessionEvent(EventKind.OFF_TRACK, "Track limits — lap invalidated"))
                    finishQualifyingAttempt(void = true, voidText = "Track limits — the lap time is deleted.")
                    return
                }
                SessionMode.RACE -> {
                    lapOffs++
                    offCount++
                    totalOffTracks++
                    events.add(SessionEvent(EventKind.OFF_TRACK, "Track limits $offCount/${GameData.TRACK_LIMIT_OFFS}"))
                    if (offCount >= GameData.TRACK_LIMIT_OFFS) {
                        offCount = 0
                        racePenaltySec += GameData.TRACK_LIMIT_PENALTY_SEC
                        penaltiesSec += GameData.TRACK_LIMIT_PENALTY_SEC
                        events.add(SessionEvent(EventKind.PENALTY, "Track limits: +%.1fs to race time".format(GameData.TRACK_LIMIT_PENALTY_SEC)))
                    }
                }
            }
        }
        if (sim.pendingSpinEvent) {
            events.add(SessionEvent(EventKind.SPIN, "Spin! Ease off to recover"))
        }
        if (sim.pendingLockEvent) {
            totalLockups++
            lapLockups++
            events.add(SessionEvent(EventKind.LOCKUP, "Lock-up! Ease off the brake"))
        }
        if (sim.pendingCrash) {
            crashed = true
            events.add(SessionEvent(EventKind.CRASH, "Crash! Into the wall"))
            when (mode) {
                SessionMode.QUALIFYING -> {
                    // void attempt
                    finishQualifyingAttempt(void = true, voidText = "You hit the wall. This attempt will not set a time.")
                }
                else -> {
                    phase = Phase.FINISHED
                    events.add(SessionEvent(EventKind.FINISH, "DNF"))
                }
            }
            return
        }
        if (sim.lapCrossed) onLapCompleted()

        when (mode) {
            SessionMode.PRACTICE -> {
                if (elapsed >= timeLimitSec) {
                    phase = Phase.FINISHED
                    events.add(SessionEvent(EventKind.FINISH, "Chequered flag"))
                }
            }
            SessionMode.RACE -> { /* handled in onLapCompleted */ }
            SessionMode.QUALIFYING -> { /* handled in onLapCompleted */ }
        }
    }

    private fun onLapCompleted() {
        val raw = lapClock
        val rec = LapRecord(
            time = raw, rawTime = raw, penalty = 0.0,
            topSpeedKmh = lapTopSpeed, lockups = lapLockups, offTracks = lapOffs,
            valid = !crashed
        )
        laps.add(rec)
        lastLap = rec
        events.add(SessionEvent(EventKind.LAP, formatLap(rec.time)))
        lapClock = 0.0
        lapTopSpeed = 0.0
        lapLockups = 0
        lapOffs = 0
        // tyres pick up a little rubber after a flat-spot at the next lap; keep flatspot as flavour
        when (mode) {
            SessionMode.QUALIFYING -> finishQualifyingAttempt(void = false)
            SessionMode.RACE -> {
                currentLap = laps.size
                if (laps.size >= totalLaps) {
                    phase = Phase.FINISHED
                    events.add(SessionEvent(EventKind.FINISH, "Race complete"))
                }
            }
            SessionMode.PRACTICE -> {
                currentLap = laps.size
                sim.flatspot = false
            }
        }
    }

    private fun finishQualifyingAttempt(void: Boolean, voidText: String? = null) {
        currentLap = if (void) 0 else 1
        voidReason = if (void) voidText else null
        phase = Phase.BETWEEN_ATTEMPTS
        events.add(SessionEvent(EventKind.FINISH, if (void) "Lap void" else "Lap recorded"))
        if (attemptIndex + 1 >= attempts) {
            phase = Phase.FINISHED
        }
    }

    fun bestLap(): LapRecord? = laps.filter { it.valid }.minByOrNull { it.time }

    /** Race laps only, without the end-of-race penalties. */
    fun raceLapsTotal(): Double = laps.sumOf { it.time }

    /** Session total: lap times plus any race time penalty added to the final result. */
    fun totalTime(): Double = raceLapsTotal() + racePenaltySec

    fun bestLapTime(): Double = bestLap()?.time ?: -1.0

    companion object {
        fun formatLap(t: Double): String {
            if (t < 0) return "--:--.---"
            val m = (t / 60).toInt()
            val s = t - m * 60
            return "%d:%06.3f".format(m, s)
        }

        fun formatGap(t: Double): String = String.format("+%.3f", t)
    }
}
