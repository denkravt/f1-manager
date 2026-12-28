package com.justan.f1manager.sim

import com.justan.f1manager.data.GameData
import com.justan.f1manager.data.UpgradeCat
import kotlin.math.abs
import kotlin.math.max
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
    var flatspot: Boolean = false
    var offTrack: Boolean = false
    var lapCrossed: Boolean = false
    var pendingLockEvent: Boolean = false
    var pendingOffEvent: Boolean = false
    var pendingCrash: Boolean = false
    var pendingOffTrackNow: Boolean = false

    /** Lateral distance from centreline (positive = right). */
    fun centerLateral(): Double = geom.lineOffAt(s) + lat

    fun isOffTrack(): Boolean = abs(centerLateral()) > geom.halfWidth

    fun reset() {
        s = 0.0; v = 0.0; lat = 0.0; latVel = 0.0
        locked = false; flatspot = false; offTrack = false
        lapCrossed = false; pendingLockEvent = false; pendingOffEvent = false
        pendingCrash = false
    }

    /** Advance physics by dt seconds. input: -1 full brake .. +1 full throttle. */
    fun step(input: Double, dt: Double) {
        lapCrossed = false
        pendingLockEvent = false
        pendingOffEvent = false
        pendingCrash = false

        val throttle = input.coerceIn(0.0, 1.0)
        val brake = (-input).coerceIn(0.0, 1.0)
        val wasLocked = locked
        val lockedNow = brake > BRAKE_LOCK_THRESHOLD && v > 16.0
        if (lockedNow && !wasLocked) {
            pendingLockEvent = true
            flatspot = true
        }
        if (!lockedNow && (brake < 0.55 || v <= 16.0)) locked = false else locked = lockedNow

        val off = isOffTrack()

        // longitudinal
        var accel = 0.0
        if (throttle > 0.0 && v < perf.topSpeed) {
            val r = v / perf.topSpeed
            accel += throttle * perf.accel * (1.0 - 0.58 * r * r)
        }
        if (brake > 0.0) {
            accel -= brake * perf.brake * (if (locked) 0.62 else 1.0)
        }
        // drag + rolling resistance, more on grass
        accel -= 0.5 + 0.00025 * v * v
        if (off) accel -= 6.5 + 0.0020 * v * v
        v = (v + accel * dt).coerceIn(0.0, perf.topSpeed)

        // lateral / cornering
        val kLine = geom.lineCurvAt(s)
        val gripMult = (if (off) 0.45 else 1.0) *
                (if (locked) 0.35 else 1.0) *
                (if (flatspot) 0.97 else 1.0)
        val avail = perf.grip * track.gripScale * gripMult
        val need = v * v * abs(kLine)
        var latAcc = 0.0
        if (need > avail && v > 4.0) {
            // understeer: not enough grip for this speed -> slide away from the corner apex
            latAcc += -sign(kLine) * (need - avail) * 0.45
        }
        if (locked && v > 16.0 && abs(kLine) > 0.0008) {
            latAcc += -sign(kLine) * 4.2
        }
        // self-aligning steering back toward the racing line
        val align = (if (off) 1.3 else 3.4) * (if (locked) 0.25 else 1.0)
        latAcc += -lat * align - latVel * (if (off) 1.6 else 2.6)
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

enum class EventKind { LOCKUP, OFF_TRACK, PENALTY, LAP, CRASH, FINISH }

/**
 * One timed session: practice (5:00 of hot laps), qualifying (best of 3 separate hot laps)
 * or race (5 consecutive laps).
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
    var offCount: Int = 0          // toward the next 3-off-track penalty
    var totalOffTracks: Int = 0
    var totalLockups: Int = 0
    var penaltiesSec: Double = 0.0
    var pendingPenalty: Double = 0.0
    var lapTopSpeed: Double = 0.0
    var lapLockups: Int = 0
    var lapOffs: Int = 0
    var crashed: Boolean = false
    var lastLap: LapRecord? = null
    private var alertLockups: Int = 0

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
                penaltiesSec = 0.0; pendingPenalty = 0.0
                lapTopSpeed = 0.0; lapLockups = 0; lapOffs = 0
                crashed = false
                phase = Phase.RUNNING
            }
        }
    }

    /** Start (or restart) a qualifying hot-lap attempt. */
    fun beginAttempt() {
        sim.reset()
        started = false
        lapClock = 0.0
        offCount = 0
        lapTopSpeed = 0.0
        lapLockups = 0
        lapOffs = 0
        pendingPenalty = 0.0
        crashed = false
        phase = Phase.RUNNING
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
            if (offCount == 0) lapOffs++
            offCount++
            totalOffTracks++
            events.add(SessionEvent(EventKind.OFF_TRACK, "Off track! ${offCount}/3"))
            if (offCount >= GameData.TRACK_LIMIT_OFFS) {
                offCount = 0
                pendingPenalty += GameData.TRACK_LIMIT_PENALTY_SEC
                penaltiesSec += GameData.TRACK_LIMIT_PENALTY_SEC
                events.add(SessionEvent(EventKind.PENALTY, "Track limits: +3.0s"))
            }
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
                    finishQualifyingAttempt(void = true)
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
        val pen = pendingPenalty
        val raw = lapClock
        val rec = LapRecord(
            time = raw + pen, rawTime = raw, penalty = pen,
            topSpeedKmh = lapTopSpeed, lockups = lapLockups, offTracks = lapOffs,
            valid = !crashed
        )
        laps.add(rec)
        lastLap = rec
        events.add(SessionEvent(EventKind.LAP, formatLap(rec.time)))
        pendingPenalty = 0.0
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

    private fun finishQualifyingAttempt(void: Boolean) {
        currentLap = if (void) 0 else 1
        phase = Phase.BETWEEN_ATTEMPTS
        events.add(SessionEvent(EventKind.FINISH, if (void) "Lap void" else "Lap recorded"))
        if (attemptIndex + 1 >= attempts) {
            phase = Phase.FINISHED
        }
    }

    fun bestLap(): LapRecord? = laps.minByOrNull { it.time }

    fun totalTime(): Double = laps.sumOf { it.time }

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
