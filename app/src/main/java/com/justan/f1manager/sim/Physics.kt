package com.justan.f1manager.sim

import com.justan.f1manager.data.GameData
import com.justan.f1manager.data.UpgradeCat
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Car performance envelope. All values in SI units (m/s, m/s^2).
 * Fitted to Lap Rat's gameplay telemetry:
 *  - launch ~14 m/s^2, then power-limited: ~11.5 m/s^2 at 180 kph, ~6.5 at 245 kph, ~2.2 at 290 kph,
 *    terminal ~344 kph on long straights (power ~675 W/kg vs aero drag c_d ~0.00078 v^2)
 *  - downforce rises with v^2 (AERO_K): brakes and cornering grip grow together - ~1.6g and
 *    ~17 m/s^2 braking at 100 kph, ~4.6g and ~50 m/s^2 at 320 kph
 *  - lifting off decelerates: aero drag plus gear-scaled engine braking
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
 * 4-wheel + rigid-body single-track vehicle dynamics modelled directly on Lap Rat:
 *  - Longitudinal & lateral weight transfer across LF, RF, LR, RR with tyre load sensitivity
 *  - Per-axle friction circle: trail-braking trades front braking for turn-in grip, while RWD
 *    throttle trades rear cornering grip for drive (causing rear step-out when greedy or overspeeding)
 *  - Pacejka-style slip-angle curve with peak (~7.5 deg) and post-peak kinetic falloff: once rear
 *    slip exceeds the F1 steering rack's ~26 deg counter-steer lock, rotational inertia carries
 *    the car into a genuine spin
 *  - Downforce-scaled brake lock threshold: high-speed aero lets you brake harder initially, then
 *    requires bleeding off brake pressure as speed & downforce drop or as you turn into the apex
 *  - Per-wheel surface grip (asphalt -> kerb -> tarmac verge -> deep runoff) and per-wheel grip
 *    utilization [tyreLoad] (0 = LF, 1 = RF, 2 = LR, 3 = RR) driving HUD chips and asphalt skids
 */
class CarSim(val track: Track, val perf: CarPerf) {
    val geom: TrackGeometry get() = track.geom

    var s: Double = 0.0          // arc length along the racing line (m)
    var v: Double = 0.0          // speed (m/s)
    var lat: Double = 0.0        // lateral offset from the racing line (m, + = right)
    var latVel: Double = 0.0     // lateral speed relative to the racing line (m/s)
    var locked: Boolean = false  // front wheels currently locked
    var sliding: Boolean = false // tyres past their limit: car is sliding wide / drifting
    var wheelspin: Boolean = false // rear traction exceeded by drive + cornering demand
    var spinning: Boolean = false  // full spin past opposite-lock recovery
    var yaw: Double = 0.0        // body slip angle: nose vs travel direction (rad, + = nose right of velocity)
    var yawVel: Double = 0.0     // true world yaw rate of the car nose (rad/s, + = clockwise/right)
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
    /** Current lateral acceleration (m/s^2, + turning right). */
    var latAccelValue: Double = 0.0

    /** Front wheel steering angle relative to car nose (rad, + = right). */
    var steer: Double = 0.0

    /** Direction the car's CG is travelling vs the racing-line tangent (rad, + = right). */
    var gamma: Double = 0.0

    /** 8-speed gearbox state with upshift/downshift hysteresis (matches Lap Rat shift points). */
    var gear: Int = 1
        private set
    var rpmFrac: Float = 0f
        private set

    /**
     * Per-wheel smoothed grip utilization (0 = LF, 1 = RF, 2 = LR, 3 = RR).
     * ~0.0..0.55 = green, ~0.55..0.80 = yellow, ~0.80..0.98 = orange, >= 1.0 = red / laying rubber.
     */
    val tyreGrip: FloatArray = FloatArray(4)

    /** Instantaneous per-wheel slip intensity above the skid threshold (0..1) for asphalt skid marks. */
    val tyreSkid: FloatArray = FloatArray(4)

    /** Disable visual per-wheel HUD/skid telemetry during headless pace calibration for ~2.5x speed. */
    var telemetryEnabled: Boolean = true

    private var rPath: Double = 0.0
    private var axFilt: Double = 0.0
    private var ayFilt: Double = 0.0
    private var wsSustained: Double = 0.0

    /** World heading of the car's nose (rad, clockwise-positive). */
    fun noseHeading(): Double = geom.lineHeadingAt(s) + gamma + yaw

    /** Lateral distance from road centreline (positive = right). */
    fun centerLateral(): Double = geom.lineOffAt(s) + lat

    fun isOffTrack(): Boolean = abs(centerLateral()) > geom.halfWidth

    fun reset() {
        s = 0.0; v = 0.0; lat = 0.0; latVel = 0.0
        gamma = 0.0; rPath = 0.0; steer = 0.0
        axFilt = 0.0; ayFilt = 0.0; wsSustained = 0.0
        locked = false; sliding = false; wheelspin = false; spinning = false
        yaw = 0.0; yawVel = 0.0
        accelValue = 0.0; latAccelValue = 0.0
        gear = 1; rpmFrac = 0f
        tyreGrip.fill(0f); tyreSkid.fill(0f)
        flatspot = false; offTrack = false
        lapCrossed = false; pendingLockEvent = false; pendingOffEvent = false
        pendingCrash = false; pendingSpinEvent = false; pendingOffTrackNow = false
    }

    /** Seed steady-state yaw/steering equilibrium when spawning mid-corner on a flying lap run-up. */
    fun primeForFlyingStart() {
        val k0 = geom.lineCurvAt(s)
        rPath = k0 * v
        yawVel = rPath
        ayFilt = v * rPath
        val gripBase = perf.grip * track.gripScale + CarPerf.DOWNFORCE_GRIP * v * v
        val rearNorm = (WR_STATIC * v * v * k0 / max(WR_STATIC * gripBase, 1.0)).coerceIn(-0.90, 0.90)
        val frontNorm = (WF_STATIC * v * v * k0 / max(WF_STATIC * gripBase, 1.0)).coerceIn(-0.90, 0.90)
        yaw = alphaForNormalizedForce(rearNorm, PEAK_ALPHA_REAR) - (B_REAR * k0).coerceIn(-0.30, 0.30)
        val frontVel = atan2(-v * sin(yaw) + A_FRONT * yawVel, max(v * cos(yaw), 3.0))
        steer = (frontVel + alphaForNormalizedForce(frontNorm, PEAK_ALPHA_FRONT)).coerceIn(-STEER_LOCK, STEER_LOCK)
        updateGearbox()
    }

    /** Advance physics by dt seconds (internally sub-stepped at <= 5 ms for 200 Hz tyre stability). */
    fun step(input: Double, dt: Double) {
        lapCrossed = false
        pendingLockEvent = false
        pendingOffEvent = false
        pendingCrash = false
        pendingSpinEvent = false

        if (dt <= 0.0) return
        val steps = max(1, ceil(dt / 0.005).toInt())
        val h = dt / steps
        val clamped = input.coerceIn(-1.0, 1.0)
        repeat(steps) {
            stepSub(clamped, h)
            if (pendingCrash) return
        }
        updateGearbox()
    }

    private fun stepSub(input: Double, dt: Double) {
        val throttle = input.coerceIn(0.0, 1.0)
        val brake = (-input).coerceIn(0.0, 1.0)

        // Downforce-scaled brake lock threshold: high-speed aero supports harder initial braking
        // (~86% at 320 kph), tapering to ~79% as speed & downforce bleed off so you must trail-brake
        val speedFrac = (v / perf.topSpeed).coerceIn(0.0, 1.0)
        val lockThresh = BRAKE_LOCK_THRESHOLD + 0.07 * speedFrac * speedFrac
        val wasLocked = locked
        val lockedNow = if (locked) (brake > 0.68 && v > 12.0) else (brake > lockThresh && v > 14.0)
        if (lockedNow && !wasLocked) {
            pendingLockEvent = true
            flatspot = true
        }
        locked = lockedNow

        // ---- 4-wheel vertical load transfer & per-wheel surface grip -----------------------------
        val cLat = centerLateral()
        val carRelRoad = (geom.lineHeadingAt(s) - geom.headingAt(s)) + gamma + yaw
        val halfT = (0.5 * TRACK_WIDTH) * cos(carRelRoad)
        val surfL = surfaceGripAt(cLat - halfT)
        val surfR = surfaceGripAt(cLat + halfT)

        val gEff = CarPerf.G0 + 0.0038 * v * v
        val dLat = ((CG_HEIGHT / TRACK_WIDTH) * (ayFilt / gEff)).coerceIn(-0.28, 0.28)
        val wf = WF_STATIC
        val wr = WR_STATIC
        val latShift = (dLat / 0.48).coerceIn(-0.60, 0.60)

        val wLF = (0.5 * wf * (1.0 + latShift)).coerceAtLeast(0.04)
        val wRF = (0.5 * wf * (1.0 - latShift)).coerceAtLeast(0.04)
        val wLR = (0.5 * wr * (1.0 + latShift)).coerceAtLeast(0.04)
        val wRR = (0.5 * wr * (1.0 - latShift)).coerceAtLeast(0.04)

        val gripBase = (perf.grip * track.gripScale + CarPerf.DOWNFORCE_GRIP * v * v) * (if (flatspot) 0.97 else 1.0)
        // subtle tyre load sensitivity ((w/w0)^-0.04 polynomial avoids 4 libm pow() calls per 5 ms step)
        val capLF = gripBase * wLF * loadSens04(wLF / (0.5 * WF_STATIC)) * surfL
        val capRF = gripBase * wRF * loadSens04(wRF / (0.5 * WF_STATIC)) * surfR
        val capLR = gripBase * wLR * loadSens04(wLR / (0.5 * WR_STATIC)) * surfL
        val capRR = gripBase * wRR * loadSens04(wRR / (0.5 * WR_STATIC)) * surfR

        val frontPeak = (capLF + capRF).coerceAtLeast(0.5)
        val rearPeak = (capLR + capRR).coerceAtLeast(0.5)

        // ---- axle friction circles (RWD drive on rear, braking biased 64/36 front/rear) ----------
        val kHere = geom.lineCurvAt(s)
        val lowGear = (1.0 - v / (perf.topSpeed * 0.85)).coerceIn(0.0, 1.0)
        val cornerActive = abs(kHere) > 0.0025 || abs(yaw) > 0.035 || abs(gamma) > 0.035

        val driveDemand = if (v < perf.topSpeed) throttle * perf.accelAt(v) else 0.0
        val rearLatDemandEst = wr * min(max(abs(v * rPath), abs(kHere * v * v)), gripBase * 1.30)
        val rearDriveRatio = driveDemand / rearPeak
        val rearLatRatio = rearLatDemandEst / rearPeak
        val rearCombined = sqrt(rearDriveRatio * rearDriveRatio + rearLatRatio * rearLatRatio)

        // Rear breakaway comes from EITHER greedy low-gear throttle while cornering OR staying on
        // throttle when already over the corner's lateral grip limit (like T11 in LapRatSample)
        val latLoadGate = ((rearLatRatio - 0.12) / 0.22).coerceIn(0.0, 1.0)
        val cornerGate = max(latLoadGate, ((abs(yaw) - 0.05) / 0.08).coerceIn(0.0, 1.0))
        val torqueSpin = if (cornerActive) {
            ((throttle - 0.81) / 0.19).coerceIn(0.0, 1.0) * (lowGear * 1.9).coerceIn(0.0, 1.0) * cornerGate
        } else 0.0
        val circleSpin = if (cornerActive && throttle > 0.25) {
            ((rearCombined - 0.98) / 0.26).coerceIn(0.0, 1.0) * throttle
        } else 0.0
        val ws = max(torqueSpin, circleSpin).coerceIn(0.0, 1.0)
        wheelspin = ws > 0.10 && cornerActive
        wsSustained = if (ws > 0.12 && cornerActive) {
            (wsSustained + dt * (1.08 * ws)).coerceAtMost(1.0)
        } else {
            (wsSustained - dt * 4.8).coerceAtLeast(0.0)
        }

        // Heavy braking (>78%) while turning unloads the rear into trail-brake oversteer
        val brakeOver = ((brake - 0.78) / 0.22).coerceIn(0.0, 1.0) * (if (cornerActive && v > 15.0) 1.0 else 0.0)
        val abuse = max(ws, brakeOver * 0.7)

        val uxFront = if (locked) 1.0 else (brake / lockThresh).coerceIn(0.0, 0.99)
        val frontLatCap = if (locked) {
            0.0 // locked front tyres slide purely along the travel vector with zero lateral steering bite
        } else {
            // Forward weight transfer onto the front tyres offsets friction-circle loss during light/medium
            // trail-braking (+3% bite around 30% brake, ~90% at threshold), collapsing on wheel lock-up
            val trailFactor = (1.0 + 0.05 * sin(Math.PI * uxFront) - 0.14 * uxFront * uxFront).coerceIn(0.75, 1.04)
            frontPeak * trailFactor
        }

        val uxRear = (rearDriveRatio * 0.55 + 0.22 * brake).coerceIn(0.0, 0.90)
        // First ~0.4s of wheelspin trims rear grip moderately into a catchable fishtail; holding
        // throttle past ~0.45s overheats the rear contact patch and breaks it loose into a spin
        val thermalBreak = ((wsSustained - 0.46) / 0.48).coerceIn(0.0, 1.0)
        val rearSpinLoss = (0.42 * ws + 0.50 * thermalBreak).coerceAtMost(0.92)
        val rearLatFactor = sqrt((1.0 - 0.28 * uxRear * uxRear).coerceAtLeast(0.45)) *
                (1.0 - rearSpinLoss) * (1.0 - 0.42 * brakeOver) * (if (spinning) 0.55 else 1.0)
        val rearLatCap = rearPeak * rearLatFactor.coerceIn(0.05, 1.0)

        // ---- auto-steer controller (inverse-Pacejka tyre demand + automatic opposite lock) -------
        val lookahead = (4.5 + 0.18 * v).coerceIn(4.5, 20.0)
        val kNear = geom.lineCurvAt(s + 0.04 * v)
        val kFar = geom.lineCurvAt(s + 0.11 * v)
        val kAhead = 0.74 * kNear + 0.26 * kFar
        // clamp lateral error so rejoining from a wide exit or off-track merges back gently (~10-12 deg)
        val latClamped = lat.coerceIn(-4.2, 4.2)
        val kCmd = kAhead - 1.35 * latClamped / (lookahead * lookahead) - 2.55 * gamma / lookahead

        val vx = v * cos(yaw)
        val vy = -v * sin(yaw) // yaw > 0 => nose right of velocity => velocity slides left in body frame
        val vxSafe = max(abs(vx), 3.0)
        val frontVelAngle = atan2(vy + A_FRONT * yawVel, vxSafe)

        val rearForceNorm = (wr * v * v * kCmd) / max(rearLatCap, 1.0)
        val yawSteady = alphaForNormalizedForce(rearForceNorm.coerceIn(-0.92, 0.92), PEAK_ALPHA_REAR) -
                (B_REAR * kCmd).coerceIn(-0.32, 0.32)
        val yawOver = yaw - yawSteady
        val isOversteer = abs(yaw) > 0.11 && yaw * yawOver > 0.0 && abs(yawOver) > 0.03

        val steerRaw = if (locked) {
            steer // locked front wheels cannot steer the car
        } else if (v < 4.5) {
            atan(WHEELBASE * kCmd)
        } else if (spinning) {
            frontVelAngle.coerceIn(-STEER_LOCK, STEER_LOCK)
        } else {
            // Exact front wheel angle to generate wf * v^2 * kCmd on the front tyres (capped at
            // Pacejka peak slip so overspeeding washes wide, and unwinding into opposite lock
            // whenever rear slip exceeds steady-state cornering so lifting catches a fishtail!)
            val frontForceNorm = (wf * v * v * kCmd) / max(frontLatCap, 1.0)
            val alphaDes = alphaForNormalizedForce(frontForceNorm.coerceIn(-0.98, 0.98), PEAK_ALPHA_FRONT)
            val counterGain = if (abuse > 0.12) 0.16 else 0.62
            val counterSteer = if (isOversteer) {
                -counterGain * (yawOver - 0.03 * sign(yawOver)) - 0.14 * (yawVel - rPath)
            } else 0.0
            frontVelAngle + alphaDes + counterSteer
        }
        val steerTarget = steerRaw.coerceIn(-STEER_LOCK, STEER_LOCK)
        val maxSteerStep = STEER_RATE * dt
        steer += (steerTarget - steer).coerceIn(-maxSteerStep, maxSteerStep)

        // ---- rigid-body bicycle forces & Pacejka slip angles -------------------------------------
        val ayActual: Double
        if (v < 4.5) {
            // low-speed standing launch (<16 kph): kinematic Ackermann roll-out with continuous handover
            val rKin = v * sin(steer) / max(WHEELBASE * cos(steer), 1.5)
            yawVel += (rKin - yawVel) * min(1.0, dt * 30.0)
            rPath = rKin
            yaw *= (1.0 - min(1.0, dt * 14.0))
            ayActual = v * rPath
        } else if (locked) {
            // Locked front wheels: zero front lateral bite; rear tyres keep the car tracking straight
            // along its momentum vector (classic Lap Rat straight-line lock-up plow!)
            val alphaR = -atan2(vy - B_REAR * yawVel, vxSafe)
            val fyR = (rearPeak * 0.65) * pacejka(alphaR, PEAK_ALPHA_REAR, 0.72)
            ayActual = fyR * cos(yaw)
            rPath = ayActual / max(v, 3.0)
            val yawAcc = (-B_REAR * fyR - (4.0 + 0.06 * v) * (yawVel - rPath)) / IZ_NORM
            yawVel = (yawVel + yawAcc * dt).coerceIn(-7.5, 7.5)
            yaw += (yawVel - rPath) * dt
            yaw *= (1.0 - min(1.0, dt * 8.0))
        } else {
            val alphaF = steer - frontVelAngle
            val alphaR = -atan2(vy - B_REAR * yawVel, vxSafe)

            val rearMinTail = (0.76 - 0.14 * ws - 0.34 * thermalBreak).coerceIn(0.28, 0.78)
            val fyF = frontLatCap * pacejka(alphaF, PEAK_ALPHA_FRONT, 0.76)
            val fyR = rearLatCap * pacejka(alphaR, PEAK_ALPHA_REAR, rearMinTail)

            // Yaw moment about CG: wider rear tyres (PEAK_ALPHA_REAR < PEAK_ALPHA_FRONT) give
            // positive directional stability (b*Cr > a*Cf) at 300+ kph until rear grip is broken
            val yawMoment = A_FRONT * fyF * cos(steer) - B_REAR * fyR
            val recoveryDamp = if (abuse < 0.08 && !spinning && isOversteer) 4.5 else 0.0
            val slipRate = yawVel - rPath
            val yawDamp = (3.4 + 0.055 * v + recoveryDamp) * slipRate
            var yawAcc = (yawMoment - yawDamp) / IZ_NORM

            // Short stab (<0.4s) builds a ~14-22 deg catchable fishtail capped below spin;
            // refusing to lift past ~0.45s triggers thermalBreak and overwhelms opposite lock into a spin
            if (abuse > 0.08 && (abs(yawOver) > 0.015 || abs(kHere) > 0.004)) {
                val dir = if (abs(yawOver) > 0.03) sign(yawOver) else sign(if (abs(yaw) > 0.02) yaw else kHere)
                val fishtailRoom = ((0.42 - abs(yaw)) / 0.24).coerceIn(0.0, 1.0)
                val spinTorque = abuse * (0.40 * gripBase) * fishtailRoom +
                        thermalBreak * (0.98 * gripBase)
                yawAcc += (dir * spinTorque) / IZ_NORM
            }
            yawVel = (yawVel + yawAcc * dt).coerceIn(-7.5, 7.5)

            val fLatPath = (fyF * cos(steer) + fyR) * cos(yaw)
            ayActual = fLatPath
            rPath = ayActual / max(v, 3.0)

            yaw += (yawVel - rPath) * dt
        }

        val fwd0 = v * cos(gamma)
        gamma += (rPath - kHere * max(fwd0, 0.0)) * dt
        while (gamma > Math.PI) gamma -= 2 * Math.PI
        while (gamma < -Math.PI) gamma += 2 * Math.PI

        // Allow realistic spin rotation (up to ~175 deg like LapRatSample's T11 spin); damp once stopped
        if (yaw > 2.95) { yaw = 2.95; if (yawVel > 0.0) yawVel *= 0.4 }
        if (yaw < -2.95) { yaw = -2.95; if (yawVel < 0.0) yawVel *= 0.4 }

        if (!spinning && abs(yaw) > SPIN_YAW_THRESHOLD) {
            spinning = true
            pendingSpinEvent = true
        }
        if (spinning && v < 8.5) {
            spinning = false
        }
        // Once a race spin has scrubbed down to low speed off-throttle, help gather the car back straight
        if (!spinning && v < 12.0 && abs(yaw) > 0.35 && throttle < 0.35) {
            yaw *= (1.0 - min(1.0, dt * 3.5))
            yawVel *= (1.0 - min(1.0, dt * 5.0))
        }

        sliding = (locked && v > 8.0) || abs(yaw) > 0.11 || (wheelspin && abs(yaw) > 0.05)

        // ---- longitudinal dynamics ---------------------------------------------------------------
        var accel = 0.0
        if (throttle > 0.0 && v < perf.topSpeed) {
            // spinning rears convert part of engine power into smoke rather than forward drive
            val driveEff = (1.0 - 0.34 * ws) * cos(yaw).coerceAtLeast(0.15)
            accel += throttle * perf.accelAt(v) * driveEff
        }
        if (brake > 0.0) {
            // locked fronts still decelerate strongly via kinetic friction, ~28% down from threshold peak
            accel -= brake * perf.brakeAt(v) * (if (locked) 0.70 else 1.0)
        }
        // Aero drag + gear-dependent engine braking
        accel -= perf.dragAt(v)
        accel -= (1.0 - throttle) * perf.engineBrakeAt(v)

        // Real cornering / sideways tyre scrub drag: sin(|yaw|) projects lateral tyre force against v
        val absYaw = abs(yaw)
        if (absYaw > 0.05) {
            val scrubG = min(abs(ayActual), gripBase * 0.75) * sin(absYaw.coerceAtMost(1.57))
            accel -= scrubG * 0.52 + (absYaw - 0.05) * 1.8
        }
        if (locked) accel -= 1.2
        if (spinning && v > 6.0) accel -= 3.2

        // Progressive off-track drag: painted verge / tarmac runoff slows gently (like T10 in
        // LapRatSample), ramping up deeper into the gravel toward the barrier
        val overEdge = abs(cLat) - geom.halfWidth
        if (overEdge > 0.0) {
            val offFrac = (overEdge / geom.runoff).coerceIn(0.0, 1.0)
            accel -= (1.35 + 7.2 * offFrac * offFrac) + (0.0007 + 0.0024 * offFrac) * v * v
        }

        accelValue = if (v <= 0.0 && accel <= 0.0) 0.0 else accel
        latAccelValue = ayActual

        val filtK = min(1.0, dt * 28.0)
        axFilt += (accelValue - axFilt) * filtK
        ayFilt += (ayActual - ayFilt) * filtK

        v = (v + accel * dt).coerceIn(0.0, perf.topSpeed)

        // ---- update per-wheel grip utilization (HUD LF/RF/LR/RR chips & world skid intensity) ----
        if (telemetryEnabled) {
            val dLongVis = ((CG_HEIGHT / WHEELBASE) * (-axFilt / gEff)).coerceIn(-0.18, 0.22)
            val wfVis = (WF_STATIC + dLongVis).coerceIn(0.28, 0.68)
            val wrVis = 1.0 - wfVis
            val wLFVis = (0.5 * wfVis * (1.0 + latShift)).coerceAtLeast(0.04)
            val wRFVis = (0.5 * wfVis * (1.0 - latShift)).coerceAtLeast(0.04)
            val wLRVis = (0.5 * wrVis * (1.0 + latShift)).coerceAtLeast(0.04)
            val wRRVis = (0.5 * wrVis * (1.0 - latShift)).coerceAtLeast(0.04)
            updateWheelTelemetry(
                dt = dt,
                brake = brake,
                lockThresh = lockThresh,
                ws = ws,
                ay = ayActual,
                driveDemand = driveDemand,
                wLF = wLFVis, wRF = wRFVis, wLR = wLRVis, wRR = wRRVis,
                wf = wfVis, wr = wrVis,
                capLF = gripBase * wLFVis * loadSens08(wLFVis / (0.5 * WF_STATIC)) * surfL,
                capRF = gripBase * wRFVis * loadSens08(wRFVis / (0.5 * WF_STATIC)) * surfR,
                capLR = gripBase * wLRVis * loadSens08(wLRVis / (0.5 * WR_STATIC)) * surfL,
                capRR = gripBase * wRRVis * loadSens08(wRRVis / (0.5 * WR_STATIC)) * surfR
            )
        }

        // ---- integrate position along and across the racing line ---------------------------------
        val fwd = v * cos(gamma)
        latVel = v * sin(gamma)
        lat += latVel * dt

        val nowOff = isOffTrack()
        if (nowOff && !offTrack) pendingOffEvent = true
        offTrack = nowOff
        pendingOffTrackNow = nowOff
        if (abs(centerLateral()) > geom.halfWidth + geom.runoff && v > 1.5) {
            pendingCrash = true
        }

        val ns = s + fwd * dt
        if (ns >= geom.totalLen) {
            s = ns - geom.totalLen
            lapCrossed = true
        } else if (ns < 0.0) {
            s = ns + geom.totalLen
        } else {
            s = ns
        }
    }

    private fun updateWheelTelemetry(
        dt: Double,
        brake: Double,
        lockThresh: Double,
        ws: Double,
        ay: Double,
        driveDemand: Double,
        wLF: Double, wRF: Double, wLR: Double, wRR: Double,
        wf: Double, wr: Double,
        capLF: Double, capRF: Double, capLR: Double, capRR: Double
    ) {
        // Distribute axle lateral & longitudinal forces across left/right wheels by vertical load
        val fBrakeTotal = brake * perf.brakeAt(v)
        val fxFront = 0.64 * fBrakeTotal
        val fxRearBrake = 0.36 * fBrakeTotal

        val fyFrontAxle = wf * abs(ay)
        val fyRearAxle = wr * abs(ay)

        val lfShare = wLF / max(wf, 0.08)
        val rfShare = wRF / max(wf, 0.08)
        val lrShare = wLR / max(wr, 0.08)
        val rrShare = wRR / max(wr, 0.08)

        val uLF = if (locked) 1.25 else {
            val fx = fxFront * (0.20 * 0.5 + 0.80 * lfShare)
            val fy = fyFrontAxle * lfShare
            sqrt(fx * fx + fy * fy) / max(capLF, 1.0)
        }
        val uRF = if (locked) 1.25 else {
            val fx = fxFront * (0.20 * 0.5 + 0.80 * rfShare)
            val fy = fyFrontAxle * rfShare
            sqrt(fx * fx + fy * fy) / max(capRF, 1.0)
        }
        val slipBoost = if (spinning) 1.30 else (1.0 + 0.45 * ws + 0.85 * (abs(yaw) - 0.10).coerceAtLeast(0.0))
        // F1 electronic differential biases drive torque toward the loaded outside rear wheel
        val uLR = run {
            val fx = (driveDemand + fxRearBrake) * (0.15 * 0.5 + 0.85 * lrShare)
            val fy = fyRearAxle * lrShare
            (sqrt(fx * fx + fy * fy) / max(capLR, 1.0)) * slipBoost
        }
        val uRR = run {
            val fx = (driveDemand + fxRearBrake) * (0.15 * 0.5 + 0.85 * rrShare)
            val fy = fyRearAxle * rrShare
            (sqrt(fx * fx + fy * fy) / max(capRR, 1.0)) * slipBoost
        }

        val raw = doubleArrayOf(uLF, uRF, uLR, uRR)
        val kSmooth = min(1.0, dt * 18.0).toFloat()
        for (i in 0..3) {
            val target = raw[i].coerceIn(0.0, 1.45).toFloat()
            tyreGrip[i] += (target - tyreGrip[i]) * kSmooth
            // Individual wheel lays rubber on the asphalt once past ~88% of its friction circle
            val skidRaw = if (v < 6.0) 0f else ((raw[i].toFloat() - 0.88f) / 0.30f).coerceIn(0f, 1f)
            tyreSkid[i] = max(skidRaw, if (i < 2 && locked && v > 8.0) 0.95f else 0f)
        }
    }

    private fun surfaceGripAt(wheelCenterLat: Double): Double {
        val over = abs(wheelCenterLat) - geom.halfWidth
        return when {
            over <= -0.25 -> 1.0
            over <= 1.25 -> 1.0 - 0.09 * ((over + 0.25) / 1.50)          // painted kerb: slight grip drop
            over <= 4.50 -> 0.82 - 0.22 * ((over - 1.25) / 3.25)         // tarmac/verge run-off
            else -> (0.60 - 0.20 * ((over - 4.50) / 4.50)).coerceAtLeast(0.38) // deep run-off
        }
    }

    private fun updateGearbox() {
        val kmh = v * 3.6
        var g = gear.coerceIn(1, 8)
        while (g < 8 && kmh >= UPSHIFT_KMH[g - 1]) g++
        while (g > 1 && kmh < DOWNSHIFT_KMH[g - 2]) g--
        gear = g
        val lo = if (g == 1) 0.0 else DOWNSHIFT_KMH[g - 2] * 0.82
        val hi = if (g == 8) 356.0 else UPSHIFT_KMH[g - 1]
        rpmFrac = ((kmh - lo) / max(hi - lo, 1.0)).coerceIn(0.0, 1.0).toFloat()
    }

    private fun pacejka(alpha: Double, peakAlpha: Double, minTail: Double): Double {
        val x = abs(alpha) / peakAlpha
        val mag = if (x <= 1.0) {
            sin(0.5 * Math.PI * x)
        } else {
            val over = ((x - 1.0) / 2.3).coerceIn(0.0, 1.0)
            1.0 - (1.0 - minTail) * over * over * (3.0 - 2.0 * over)
        }
        return sign(alpha) * mag
    }

    private fun alphaForNormalizedForce(u: Double, peakAlpha: Double): Double =
        (2.0 / Math.PI) * asin(u.coerceIn(-0.98, 0.98)) * peakAlpha

    /** Fast 2nd-order Taylor evaluation of ratio^(-0.04) around ratio = 1.0 (accurate to <0.2%). */
    private fun loadSens04(ratio: Double): Double {
        val d = (ratio - 1.0).coerceIn(-0.75, 0.95)
        return 1.0 - 0.04 * d + 0.0208 * d * d
    }

    /** Fast 2nd-order Taylor evaluation of ratio^(-0.08) around ratio = 1.0 (accurate to <0.4%). */
    private fun loadSens08(ratio: Double): Double {
        val d = (ratio - 1.0).coerceIn(-0.75, 0.95)
        return 1.0 - 0.08 * d + 0.0432 * d * d
    }

    companion object {
        const val BRAKE_LOCK_THRESHOLD = 0.79
        /** F1 car wheelbase (m) = A_FRONT + B_REAR. */
        const val WHEELBASE = 3.6
        /** CG to front axle (m) -> ~46.7% front static weight distribution. */
        const val A_FRONT = 1.92
        /** CG to rear axle (m) -> ~53.3% rear static weight distribution. */
        const val B_REAR = 1.68
        const val WF_STATIC = B_REAR / WHEELBASE
        const val WR_STATIC = A_FRONT / WHEELBASE
        /** Track width between tyre centres (m) and CG height (m) for load transfer. */
        const val TRACK_WIDTH = 1.64
        const val CG_HEIGHT = 0.31
        /** True F1 normalized yaw moment of inertia Iz / m (~1160 kg*m^2 / 800 kg = 1.45 m^2). */
        const val IZ_NORM = 1.45
        /** Max front-wheel steering lock (rad, ~39 deg Monaco hairpin rack clearance). */
        const val STEER_LOCK = 0.68
        /** Steering rack rate limit (rad/s). */
        const val STEER_RATE = 17.0
        /** Front vs wider rear tyre peak slip angles (b*Cr > a*Cf positive understeer gradient). */
        const val PEAK_ALPHA_FRONT = 0.150
        const val PEAK_ALPHA_REAR = 0.115
        /** Body slip angle past which opposite lock can no longer save a spin (~58 deg). */
        const val SPIN_YAW_THRESHOLD = 1.02

        // Shift speeds matched directly to LapRatSample (with ~7 kph hysteresis to eliminate gear hunting)
        private val UPSHIFT_KMH = doubleArrayOf(80.0, 99.0, 119.0, 146.0, 178.0, 222.0, 276.0)
        private val DOWNSHIFT_KMH = doubleArrayOf(73.0, 92.0, 111.0, 137.0, 168.0, 211.0, 265.0)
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
 * hot laps, any track-limits breach or spin voids the lap) or race (5 consecutive laps from a standing start).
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
    var voidHeadline: String? = null // Lap Rat style failure headline, e.g. "Spun at T11"
    var voidReason: String? = null   // diagnostic detail, e.g. "You carried 7 kph more than target into T11 and lost grip."
    var lastLap: LapRecord? = null

    /** Practice-only: inform HUD of non-enforced track limits (like LapRatSample) without counting penalties. */
    var pendingPracticeOffToast: Boolean = false

    /** Flying laps begin with an auto-driven run-up to the line (Lap Rat style countdown). */
    var approaching: Boolean = false
        private set
    var approachTimeLeft: Double = 0.0
        private set
    private var approachDuration: Double = 0.0
    private var approachElapsed: Double = 0.0
    private var approachCap: Double = 0.0
    private var approachProfile: DoubleArray? = null

    // Corner telemetry memory for Lap Rat spin diagnostics ("Spun at T11 — carried 7 kph more...")
    private val refSpeedProfile: DoubleArray by lazy { ReferenceDriver.speedProfile(track, perf) }
    private var trackedCornerNum: Int = 0
    private var trackedCornerAge: Double = 0.0
    private var trackedExcessKph: Double = 0.0
    private var trackedWheelspin: Boolean = false
    private var trackedLocked: Boolean = false
    private var hotLapSpinTimer: Double = -1.0
    private var pendingSpinTitle: String? = null
    private var pendingSpinDetail: String? = null

    val isQualifying: Boolean get() = mode == SessionMode.QUALIFYING
    val timeLeft: Double get() = (timeLimitSec - elapsed).coerceAtLeast(0.0)
    val progress: Double get() = when (mode) {
        SessionMode.PRACTICE -> elapsed / timeLimitSec
        SessionMode.QUALIFYING -> (attemptIndex + currentLap.coerceAtMost(1)) * 1.0 / attempts
        SessionMode.RACE -> (laps.size + lapClock / 80.0) / totalLaps
    }

    private fun resetSpinTracker() {
        trackedCornerNum = 0
        trackedCornerAge = 0.0
        trackedExcessKph = 0.0
        trackedWheelspin = false
        trackedLocked = false
        hotLapSpinTimer = -1.0
        pendingSpinTitle = null
        pendingSpinDetail = null
    }

    fun begin() {
        when (mode) {
            SessionMode.QUALIFYING -> beginAttempt()
            else -> {
                sim.reset()
                resetSpinTracker()
                started = false; elapsed = 0.0; lapClock = 0.0
                currentLap = 0
                offCount = 0; totalOffTracks = 0; totalLockups = 0
                penaltiesSec = 0.0; racePenaltySec = 0.0
                lapTopSpeed = 0.0; lapLockups = 0; lapOffs = 0
                crashed = false; voidHeadline = null; voidReason = null
                pendingPracticeOffToast = false
                phase = Phase.RUNNING
                if (mode == SessionMode.PRACTICE) startFlyingApproach()
            }
        }
    }

    /** Start (or restart) a qualifying or practice flying hot-lap attempt. */
    fun beginAttempt() {
        sim.reset()
        resetSpinTracker()
        started = false
        approaching = false
        lapClock = 0.0
        offCount = 0
        lapTopSpeed = 0.0
        lapLockups = 0
        lapOffs = 0
        crashed = false
        voidHeadline = null
        voidReason = null
        pendingPracticeOffToast = false
        phase = Phase.RUNNING
        if (mode != SessionMode.RACE) startFlyingApproach()
    }

    /**
     * Practice / qualifying laps start with an auto-driven run-up: the car is already on track a
     * few seconds before the start/finish line, following the reference line at a speed capped so
     * the player can still brake for the next corner when control is handed over at the line.
     */
    private fun startFlyingApproach() {
        val g = track.geom
        val n = g.n
        val prof = refSpeedProfile
        val cap = ReferenceDriver.handoverSpeed(track, perf)
        approachProfile = prof
        approachCap = cap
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
        sim.primeForFlyingStart()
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
        resetSpinTracker()
        sim.pendingCrash = false
        sim.pendingOffEvent = false
        sim.pendingLockEvent = false
        sim.pendingSpinEvent = false
    }

    /** Call after a qualifying attempt has been recorded (or crashed) to move on. */
    fun nextAttempt() {
        if (mode == SessionMode.PRACTICE) {
            if (elapsed >= timeLimitSec) phase = Phase.FINISHED else phase = Phase.BETWEEN_ATTEMPTS
            return
        }
        if (attemptIndex + 1 >= attempts) {
            phase = Phase.FINISHED
            events.add(SessionEvent(EventKind.FINISH, "Qualifying complete"))
        } else {
            attemptIndex++
            phase = Phase.BETWEEN_ATTEMPTS
        }
    }

    /** From BETWEEN_ATTEMPTS: resume practice flying lap, or advance to the next qualifying attempt. */
    fun startNextAttempt() {
        if (mode == SessionMode.PRACTICE) {
            if (elapsed >= timeLimitSec) {
                phase = Phase.FINISHED
            } else {
                beginAttempt()
            }
            return
        }
        if (attemptIndex + 1 >= attempts) {
            phase = Phase.FINISHED
        } else {
            attemptIndex++
            beginAttempt()
        }
    }

    fun abandon() { phase = Phase.FINISHED }

    /** Start the race clock at lights-out (end of 3-2-1 countdown) even before throttle is pressed. */
    fun forceStart() {
        if (phase == Phase.RUNNING) started = true
    }

    private fun updateCornerDiagnostic(dt: Double) {
        if (hotLapSpinTimer >= 0.0) return
        val c = track.geom.activeOrRecentCorner(sim.s, lookback = 30.0, lookahead = 30.0)
        val vRef = track.geom.interp(refSpeedProfile, sim.s)
        val excessKph = (sim.v - vRef) * 3.6
        if (c != null) {
            val distToApex = min(abs(sim.s - c.apexS), track.geom.totalLen - abs(sim.s - c.apexS))
            if (distToApex < 95.0) {
                if (c.num != trackedCornerNum) {
                    trackedCornerNum = c.num
                    trackedExcessKph = excessKph
                    trackedWheelspin = sim.wheelspin
                    trackedLocked = sim.locked
                } else {
                    trackedExcessKph = max(trackedExcessKph, excessKph)
                    if (sim.wheelspin) trackedWheelspin = true
                    if (sim.locked) trackedLocked = true
                }
                trackedCornerAge = 0.0
                return
            }
        }
        trackedCornerAge += dt
        if (trackedCornerAge > 2.2) {
            trackedCornerNum = 0
            trackedExcessKph = 0.0
            trackedWheelspin = false
            trackedLocked = false
        }
    }

    private fun captureSpinDiagnostic(): Pair<String, String> {
        val cNum = if (trackedCornerNum > 0) trackedCornerNum
        else (track.geom.activeOrRecentCorner(sim.s)?.num ?: 1)
        val headline = "Spun at T$cNum"
        val overKph = trackedExcessKph.roundToInt()
        val detail = when {
            overKph >= 3 -> "You carried $overKph kph more than target into T$cNum and lost grip."
            trackedWheelspin -> "Too much throttle exiting T$cNum overwhelmed rear grip."
            trackedLocked -> "Braking too deep into T$cNum unsettled the car and lost grip."
            else -> "Pushed past the grip limit through T$cNum and lost the rear."
        }
        return headline to detail
    }

    fun step(input: Double, dt: Double) {
        if (phase != Phase.RUNNING) return
        if (approaching) {
            val prof = approachProfile ?: return
            val target = min(max(track.geom.interp(prof, sim.s), approachCap * 0.55), approachCap)
            val auto = ReferenceDriver.controlTarget(track, target, sim.s, sim.v, perf)
            sim.step(auto, dt)
            approachElapsed += dt
            approachTimeLeft = (approachDuration - approachElapsed).coerceAtLeast(0.0)
            if (sim.pendingCrash) {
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

        updateCornerDiagnostic(dt)
        sim.step(inp, dt)
        elapsed += dt
        lapClock += dt
        val sp = sim.v * 3.6
        if (sp > lapTopSpeed) lapTopSpeed = sp

        // If a hot-lap spin is already underway in Practice or Qualifying, let the visual spin
        // play out for ~1.05 s (or until speed scrubs below ~43 kph, just like LapRatSample at 1:06.8)
        // before freezing onto the "Spun at T#" diagnostic card.
        if (hotLapSpinTimer >= 0.0) {
            hotLapSpinTimer += dt
            if (hotLapSpinTimer >= 1.05 || sim.v < 12.0 || sim.pendingCrash) {
                val title = pendingSpinTitle ?: "Spun out"
                val detail = pendingSpinDetail ?: "Lost rear grip."
                hotLapSpinTimer = -1.0
                if (mode == SessionMode.QUALIFYING) {
                    finishQualifyingAttempt(void = true, headline = title, voidText = detail)
                } else if (mode == SessionMode.PRACTICE) {
                    failPracticeLap(headline = title, detail = detail)
                }
                return
            }
            // Ignore secondary track-limits breaches caused by an already-doomed hot-lap spin
            return
        }

        if (sim.pendingSpinEvent) {
            val (title, detail) = captureSpinDiagnostic()
            events.add(SessionEvent(EventKind.SPIN, "$title — $detail"))
            if (mode == SessionMode.QUALIFYING || mode == SessionMode.PRACTICE) {
                hotLapSpinTimer = 0.0
                pendingSpinTitle = title
                pendingSpinDetail = detail
                if (sim.pendingCrash || sim.v < 12.0) {
                    hotLapSpinTimer = -1.0
                    if (mode == SessionMode.QUALIFYING) {
                        finishQualifyingAttempt(void = true, headline = title, voidText = detail)
                    } else {
                        failPracticeLap(headline = title, detail = detail)
                    }
                    return
                }
                return
            }
        }

        if (sim.pendingOffEvent) {
            when (mode) {
                SessionMode.PRACTICE -> {
                    // Track limits are not enforced in practice (no counts, no events, lap still counts),
                    // but flag the UI so it can show Lap Rat's "NOT ENFORCED · LAP STILL COUNTS" banner.
                    pendingPracticeOffToast = true
                }
                SessionMode.QUALIFYING -> {
                    lapOffs++
                    totalOffTracks++
                    events.add(SessionEvent(EventKind.OFF_TRACK, "Track limits — lap invalidated"))
                    val c = track.geom.activeOrRecentCorner(sim.s)
                    val head = if (c != null) "Track limits at T${c.num}" else "Track limits"
                    finishQualifyingAttempt(void = true, headline = head, voidText = "Ran wide beyond track limits — the lap time is deleted.")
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
        if (sim.pendingLockEvent) {
            totalLockups++
            lapLockups++
            events.add(SessionEvent(EventKind.LOCKUP, "Lock-up! Ease off the brake"))
        }
        if (sim.pendingCrash) {
            crashed = true
            events.add(SessionEvent(EventKind.CRASH, "Crash! Into the wall"))
            val c = track.geom.activeOrRecentCorner(sim.s)
            val head = if (c != null) "Crashed at T${c.num}" else "Crashed into the barrier"
            when (mode) {
                SessionMode.QUALIFYING -> {
                    finishQualifyingAttempt(void = true, headline = head, voidText = "You hit the barrier. This attempt will not set a time.")
                }
                else -> {
                    voidHeadline = head
                    voidReason = "Wall contact ended the session."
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
        resetSpinTracker()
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

    private fun failPracticeLap(headline: String, detail: String) {
        voidHeadline = headline
        voidReason = detail
        if (elapsed >= timeLimitSec) {
            phase = Phase.FINISHED
            events.add(SessionEvent(EventKind.FINISH, "Chequered flag"))
        } else {
            phase = Phase.BETWEEN_ATTEMPTS
        }
    }

    private fun finishQualifyingAttempt(void: Boolean, headline: String? = null, voidText: String? = null) {
        currentLap = if (void) 0 else 1
        voidHeadline = if (void) (headline ?: "Lap void") else null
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
