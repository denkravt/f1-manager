package com.justan.f1manager.sim

import com.justan.f1manager.data.GameData
import com.justan.f1manager.data.UpgradeCat
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tan

/**
 * Car performance envelope. All values in SI units (m/s, m/s^2).
 * Real F1 physics, numbers fitted to Lap Rat's gameplay clips (speed readouts OCR'd from the clips):
 *  - launch ~14 m/s^2, then power-limited: ~11.7 m/s^2 at 180 kph, ~6 at 250 kph, ~2 at 300 kph,
 *    terminal ~344 kph (power ~675 W/kg vs aero drag c_d ~0.00078 v^2)
 *  - downforce rises with v^2 (AERO_K): brakes and cornering grip grow together - ~1.6g and
 *    ~17 m/s^2 braking at 100 kph, ~4.6g and ~50 m/s^2 at 320 kph
 *  - lifting off decelerates: aero drag plus engine braking that fades with gear
 */
data class CarPerf(
    val topSpeed: Double,
    val accel: Double,
    val brake: Double,
    val grip: Double
) {
    // scaling engine power by f raises terminal speed only as f^(1/3) (drag grows with v^2)
    fun scaled(f: Double): CarPerf = CarPerf(topSpeed * f.pow(1.0 / 3.0), accel * f, brake * f, grip * f)

    /** Throttle acceleration (m/s^2) at speed v: traction-limited low down, power-limited above ~50 m/s. */
    fun accelAt(v: Double): Double {
        val powerLimited = accel * 49.0 / max(v, 4.0)
        val tractionLimited = accel * (1.0 + 0.5 * AERO_K * v * v)
        return min(powerLimited, tractionLimited)
    }

    /** Brake deceleration (m/s^2) at speed v: downforce-scaled (see AERO_K). */
    fun brakeAt(v: Double): Double = brake * (0.60 + 0.60 * AERO_K * v * v)

    /** Aero drag + rolling resistance (m/s^2): c_d * v^2, ~6.5 m/s^2 at 320 kph. */
    fun dragAt(v: Double): Double = 0.20 + 0.00078 * v * v

    /** Engine braking when off the throttle (m/s^2): strong in low gears, nearly gone in 8th. */
    fun engineBrakeAt(v: Double): Double {
        val lowGear = (1.0 - v / (topSpeed * 0.86)).coerceIn(0.0, 1.0)
        return 0.30 + 2.0 * lowGear
    }

    companion object {
        /** Downforce: braking grip is multiplied by (1 + AERO_K * v^2). */
        const val AERO_K = 0.00027
        /** Lateral downforce: additive cornering grip (m/s^2) per (m/s)^2 of speed^2 (fixed by aero). */
        const val DOWNFORCE_GRIP = 0.00424
        /** Gravity. */
        const val G0 = 9.81
        // Reference (ideal, aero-neutral) 2026 car: ~345 kph top speed
        val BASE = CarPerf(topSpeed = 96.0, accel = 14.47, brake = 26.0, grip = 37.0)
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
 * Core lap physics, modelled on Lap Rat's feel:
 *  - steering is automatic, but it is a real tyre force: the nose turns only as fast as the front
 *    tyres allow (pure-pursuit aim at the racing line ahead), and the travel direction follows
 *    the nose only as fast as the rear tyres allow
 *  - one input axis: positive = throttle, negative = brake
 *  - braking over 80% locks the fronts: no steering, the car plows straight until you ease off
 *  - too much throttle lights the rears: the back steps out (fishtail), more = spin; lifting works
 *  - carrying too much speed pushes the car wide; hitting the barrier is a crash
 */
class CarSim(val track: Track, val perf: CarPerf) {
    val geom: TrackGeometry get() = track.geom

    var s: Double = 0.0          // arc length along the racing line (m)
    var v: Double = 0.0          // speed (m/s)
    var lat: Double = 0.0        // lateral offset from the racing line (m, + = right)
    var latVel: Double = 0.0     // lateral speed relative to the racing line (m/s)
    var locked: Boolean = false  // wheels currently locked
    var sliding: Boolean = false // tyres past their limit: car is sliding wide / drifting
    var wheelspin: Boolean = false // too much throttle for the available traction
    var spinning: Boolean = false  // big spin: car rotated past recovery until it slows down
    var yaw: Double = 0.0        // slip angle: nose vs travel direction (rad, + = clockwise / right)
    var yawVel: Double = 0.0     // yaw rate of the nose (rad/s)
    var flatspot: Boolean = false
    var offTrack: Boolean = false
    var lapCrossed: Boolean = false
    var pendingLockEvent: Boolean = false
    var pendingOffEvent: Boolean = false
    var pendingCrash: Boolean = false
    var pendingSpinEvent: Boolean = false
    var pendingOffTrackNow: Boolean = false
    /** Current longitudinal acceleration (m/s^2, + accelerating, - braking) for HUD feedback. */
    var accelValue: Double = 0.0

    /** Front wheel steering angle (rad, + = right). The nose is turned by these wheels. */
    var steer: Double = 0.0

    /** Direction the car is actually travelling vs the racing-line tangent (rad, + = right). */
    var gamma: Double = 0.0
    private var rPath: Double = 0.0   // turn rate of the travel direction (rad/s)
    private var spinRate: Double = 0.0 // extra yaw rate while the rear is sliding (rad/s)

    /** Lateral distance from centreline (positive = right). */
    fun centerLateral(): Double = geom.lineOffAt(s) + lat

    fun isOffTrack(): Boolean = abs(centerLateral()) > geom.halfWidth

    fun reset() {
        s = 0.0; v = 0.0; lat = 0.0; latVel = 0.0; gamma = 0.0; rPath = 0.0; spinRate = 0.0; steer = 0.0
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
        // hysteresis: lock above 80% brake, only release below 68%; below 16 m/s the wheels can't lock
        val lockedNow = if (locked) (brake > 0.68 && v > 14.0) else (brake > BRAKE_LOCK_THRESHOLD && v > 16.0)
        if (lockedNow && !wasLocked) {
            pendingLockEvent = true
            flatspot = true
        }
        locked = lockedNow

        val off = isOffTrack()
        // lateral capacity: calibrated mechanical grip + physical downforce (~+27 m/s^2 at 290 kph)
        val gripAll = (perf.grip * track.gripScale + CarPerf.DOWNFORCE_GRIP * v * v) * (if (off) 0.34 else 1.0) * (if (flatspot) 0.97 else 1.0)
        val lowGear = (1.0 - v / (perf.topSpeed * 0.86)).coerceIn(0.0, 1.0)

        // ---- traction: wheelspin and brake-while-turning take grip off the rear axle --------------
        // (straight-line full throttle simply accelerates - wheelspin only lights up when the
        //  tyres are also being asked to turn, like Lap Rat)
        val kHere = geom.lineCurvAt(s)
        val turning = abs(yaw) > 0.04 || abs(kHere) > 0.002
        val cornering = abs(yaw) > 0.03 || abs(kHere) > 0.004 || abs(gamma) > 0.03
        val wsRaw = ((throttle - 0.82) / 0.18).coerceIn(0.0, 1.0) * (lowGear * 2.0).coerceIn(0.0, 1.0)
        val ws = if (cornering) wsRaw else 0.0
        wheelspin = ws > 0.10
        val brakeOver = ((brake - 0.70) / 0.30).coerceIn(0.0, 1.0) * (if (turning && v > 14.0 && !off) 1.0 else 0.0)

        // path tracking: feed-forward the line's own curvature just ahead, plus a damped lateral /
        // heading correction back to the line. The correction is only a *demand* - the tyres decide
        // how much of it actually happens (locked fronts: none, sliding rears: the slide wins).
        val lookahead = (5.0 + 0.20 * v).coerceIn(5.0, 20.0)
        val kAhead = geom.lineCurvAt(s + 0.05 * v)
        // the car's normal slip angle for this corner; if it is already sliding beyond that the
        // auto-steer eases off / counter-steers (like a driver catching a slide) as far as front grip allows
        val yawTarget = abs(kAhead * v * v / TYRE_CHASE)
        var kCmd = kAhead - 0.6 * lat / (lookahead * lookahead) - 2.2 * gamma / lookahead
        // if the car is sliding well past its normal slip angle, stop steering for the apex: the
        // front goes quiet so the slide develops; ease off, the rear regrips and the line-following
        // straightens the car again. Only a big slide gets active opposite lock.
        val yawExcess = abs(yaw) - maxOf(0.10, 1.8 * yawTarget)
        if (yawExcess > 0.0) {
            kCmd = 0.15 * kAhead - sign(yaw) * 0.6 * (abs(yaw) - 0.45).coerceAtLeast(0.0)
        }
        val kLook = kAhead

        val frontFactor = if (locked) 0.045 else (1.0 - 0.16 * brake) * (1.0 - 0.30 * ws)
        val frontCap = (gripAll * frontFactor).coerceAtLeast(0.0)

        // rear axle: what the travel direction can be turned with (friction ellipse: drive/brake use)
        var rearFactor = if (locked) 0.55 else (1.0 - 0.78 * ws) * (1.0 - 0.55 * brakeOver)
        if (abs(yaw) > 0.12) rearFactor *= 1.0 - 0.50 * ((abs(yaw) - 0.12) / 0.42).coerceIn(0.0, 1.0)
        if (spinning) rearFactor *= 0.70
        val rearCap = gripAll * rearFactor.coerceIn(0.08, 1.0)

        val vSafe = max(v, 3.0)
        // steering: the front wheels are turned toward the demand (rate-limited, like hands on a
        // wheel), and the nose yaws because those wheels point that way (Ackermann), capped by grip
        val steerTarget = atan(WHEELBASE * kCmd).coerceIn(-STEER_LOCK, STEER_LOCK)
        val maxTurn = STEER_RATE * dt
        steer += (steerTarget - steer).coerceIn(-maxTurn, maxTurn)
        val rDes = (v * tan(steer) / WHEELBASE).coerceIn(-frontCap / vSafe, frontCap / vSafe)
        yawVel += (rDes - yawVel) * min(1.0, dt * 60.0)

        // travel direction chases where the nose points, capped by the rear tyres' grip
        val rPathDes = (TYRE_CHASE * yaw).coerceIn(-rearCap, rearCap) / vSafe
        rPath += (rPathDes - rPath) * min(1.0, dt * 80.0)

        // a sliding rear keeps rotating the car the way it is already sliding (fishtail -> spin):
        // only drive/traction abuse (wheelspin, brake-while-turning) keeps the rear "let go" -
        // ease off and the boost dies (rearGripLoss -> 0), counter-steer bites and the car gathers
        // itself up again
        val rearGripLoss = if (locked) 0.45 else (0.78 * ws + 0.55 * brakeOver).coerceAtMost(0.88)
        val spinBoost = if (abs(yaw) > 0.06 && (!off || spinning)) {
            sign(yaw) * (abs(yaw) - 0.06) * 11.0 * rearGripLoss
        } else 0.0
        spinRate += (spinBoost - spinRate) * min(1.0, dt * 14.0)
        if (abs(yaw) > 0.06) yawVel += spinRate
        if (yawVel > 7.0) yawVel = 7.0
        if (yawVel < -7.0) yawVel = -7.0

        // integrate the angles in the (rotating) racing-line frame
        val fwd0 = v * cos(gamma)
        yaw += (yawVel - rPath) * dt
        gamma += (rPath - kHere * max(fwd0, 0.0)) * dt
        while (gamma > Math.PI) gamma -= 2 * Math.PI
        while (gamma < -Math.PI) gamma += 2 * Math.PI
        if (yaw > 3.05) { yaw = 3.05; if (yawVel > 0.0) yawVel = 0.0 }
        if (yaw < -3.05) { yaw = -3.05; if (yawVel < 0.0) yawVel = 0.0 }
        if (!spinning && abs(yaw) > 1.20) {
            spinning = true
            pendingSpinEvent = true
        }
        if (spinning && v < 9.0) spinning = false

        sliding = (locked && v > 8.0) || abs(yaw) > 0.10 || (wheelspin && abs(yaw) > 0.05)

        // ---- longitudinal (Lap Rat curves: see CarPerf.accelAt / brakeAt / dragAt) ----------------
        var accel = 0.0
        if (throttle > 0.0 && v < perf.topSpeed) {
            accel += throttle * perf.accelAt(v)
        }
        if (brake > 0.0) {
            // locked fronts still slow the car hard (it's the steering that's gone), slightly
            // worse than threshold braking (unlocked 80% brake)
            accel -= brake * perf.brakeAt(v) * (if (locked) 0.68 else 1.0)
        }
        // coasting: aero drag + engine braking (lifting off the throttle slows the car right away,
        // more so in the lower gears); more drag on grass
        accel -= perf.dragAt(v)
        accel -= (1.0 - throttle) * perf.engineBrakeAt(v)
        if (abs(yaw) > 0.12) accel -= (abs(yaw) - 0.12) * 2.2   // sideways tyres drag hard
        if (locked) accel -= 1.5                                 // flat-spotted tyres
        if (off) accel -= 8.5 + 0.0030 * v * v
        if (wheelspin && accel > 0.0) accel *= 0.72              // spinning rears, less drive
        if (spinning) accel -= 2.0
        accelValue = if (v <= 0.0) 0.0 else accel
        v = (v + accel * dt).coerceIn(0.0, perf.topSpeed)

        // ---- move: travel direction is gamma, slip angle is yaw -------------------------------------
        val fwd = v * cos(gamma)
        latVel = v * sin(gamma)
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
        val ns = s + fwd * dt
        if (ns >= geom.totalLen) {
            s = ns - geom.totalLen
            lapCrossed = true
        } else {
            s = ns
        }
    }

    companion object {
        const val BRAKE_LOCK_THRESHOLD = 0.80
        /** F1 car wheelbase (m) - converts steering angle to curvature. */
        const val WHEELBASE = 3.6
        /** Max front-wheel steering lock (rad, ~24 deg). */
        const val STEER_LOCK = 0.42
        /** How fast the front wheels can be turned (rad/s). */
        const val STEER_RATE = 14.0
        /** Lateral-grip-to-slip-angle gain of the rear axle (m/s^2 per rad). */
        const val TYRE_CHASE = 900.0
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
        // walk back along the profile for ~2.6 s (never slower than ~55% of the handover speed so
        // a slow final corner doesn't stretch the countdown out), giving a short predictable run-up
        var acc = 0.0
        var steps = 0
        var idx = n - 1
        val floor = cap * 0.55
        while (acc < 2.6 && steps < n / 3) {
            val vv = min(prof[idx], cap).coerceAtLeast(floor).coerceAtLeast(10.0)
            acc += g.ds / vv
            steps++
            idx = (idx - 1 + n) % n
        }
        val startS = ((n - steps) % n) * g.ds
        sim.reset()
        sim.s = startS
        sim.v = min(prof[g.idxAt(startS)], cap).coerceAtLeast(floor).coerceAtMost(cap)
        approachDuration = acc
        approachElapsed = 0.0
        approachTimeLeft = approachDuration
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
        sim.gamma *= 0.2
        sim.steer = 0.0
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
            val target = min(max(track.geom.interp(prof, sim.s), approachCap * 0.55), approachCap)
            // auto-driver holds the run-up profile (full-ish throttle under the wheelspin threshold)
            val auto = if (sim.v < target - 0.10) {
                ((target - sim.v) * 1.4 + 0.5).coerceIn(0.0, 1.0).coerceAtMost(0.81)
            } else {
                -((sim.v - target) * 0.9).coerceIn(0.0, 0.74)
            }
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
