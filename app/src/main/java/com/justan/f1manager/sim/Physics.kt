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
import kotlin.math.tanh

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

    /** Clean-air terminal top speed (m/s) accounting for the circuit's wing downforce/drag package. */
    fun effectiveTopSpeed(downforce: Double = 0.0): Double =
        topSpeed * (1.0 - 0.036 * downforce.coerceIn(0.0, 1.0))

    /** Throttle acceleration (m/s^2) at speed v: traction-limited low down, power-limited above ~50 m/s. */
    fun accelAt(v: Double, downforce: Double = 0.0): Double {
        val powerLimited = accel * 49.0 / max(v, 4.0)
        val tractionLimited = accel * (1.0 + 0.5 * aeroK(downforce) * v * v)
        return min(powerLimited, tractionLimited)
    }

    /** Brake deceleration (m/s^2) at speed v: downforce-scaled (higher wing angle adds aero stopping load). */
    fun brakeAt(v: Double, downforce: Double = 0.0): Double =
        brake * (0.60 + 0.60 * aeroK(downforce) * v * v)

    /** Aero drag + rolling resistance (m/s^2): low-DF baseline 0.00078 v^2, scaling up with wing angle. */
    fun dragAt(v: Double, downforce: Double = 0.0): Double =
        0.20 + (0.00078 + 0.00010 * downforce.coerceIn(0.0, 1.0)) * v * v

    /** Engine braking when off the throttle (m/s^2): strong in low gears, nearly gone in 8th. */
    fun engineBrakeAt(v: Double): Double {
        val lowGear = (1.0 - v / (topSpeed * 0.86)).coerceIn(0.0, 1.0)
        return 0.30 + 2.0 * lowGear
    }

    /**
     * Aerodynamic lateral downforce (m/s^2): low-downforce tracks (df = 0.0, Monza) keep our light,
     * slippery baseline; high-downforce packages (df -> 1.0, Suzuka / Zandvoort / Singapore / Hungary /
     * Monaco) generate up to +78% more aero downforce through medium & fast corners!
     */
    fun aeroGripAt(v: Double, downforce: Double = 0.0): Double {
        val v2 = v * v
        return (aeroLatA(downforce) * v2) / (1.0 + aeroLatB(downforce) * v2)
    }

    fun gripAt(v: Double, trackGripScale: Double, downforce: Double = 0.0): Double =
        grip * trackGripScale + aeroGripAt(v, downforce)

    companion object {
        /** Downforce: braking grip is multiplied by (1 + aeroK(df) * v^2). */
        const val AERO_K = 0.00027
        const val AERO_LAT_A = 0.00345
        const val AERO_LAT_B = 0.000072

        fun aeroK(downforce: Double): Double = AERO_K * (1.0 + 0.38 * downforce.coerceIn(0.0, 1.0))
        fun aeroLatA(downforce: Double): Double = AERO_LAT_A * (1.0 + 0.78 * downforce.coerceIn(0.0, 1.0))
        fun aeroLatB(downforce: Double): Double = AERO_LAT_B * (1.0 - 0.22 * downforce.coerceIn(0.0, 1.0))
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
    var locked: Boolean = false  // front wheels in full straight-line brake lock
    var rearLocked: Boolean = false // rear wheels in combined trail-brake lock / slip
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

    /** Aerodynamic wake tow (0..1) from an active car 2..62 m ahead: cuts drag up to 30% & raises top speed. */
    var slipstream: Double = 0.0

    /** Lateral passing offset (m, relative to racing line) commanded by race auto-steer when overtaking a car ahead. */
    var targetLatOffset: Double = 0.0

    /** Reflex collision-avoidance urgency (0..1) when closing rapidly on a slower car ahead. */
    var evasiveUrgency: Double = 0.0

    /** Brief tactile rumble intensity (0..1) from wheel-to-wheel car contact. */
    var contactRumble: Float = 0f

    /** Disable visual per-wheel HUD/skid telemetry during headless pace calibration for ~2.5x speed. */
    var telemetryEnabled: Boolean = true

    /** Instantaneous front-tyre slip ratio (|alphaF| / PEAK_ALPHA_FRONT); > 1.0 means front understeer scrub. */
    var frontSlipRatio: Double = 0.0
        private set

    /** Continuous front & rear brake/trail-brake lock saturation (0..1) from per-axle friction circles. */
    var frontLockFrac: Double = 0.0
        private set
    var rearLockFrac: Double = 0.0
        private set

    private var rPath: Double = 0.0
    private var axFilt: Double = 0.0
    private var ayFilt: Double = 0.0
    private var wsSustained: Double = 0.0
    private var throttleSettled: Double = 0.0
    private var activeWheelspin: Double = 0.0

    /** World heading of the car's nose (rad, clockwise-positive). */
    fun noseHeading(): Double = geom.lineHeadingAt(s) + gamma + yaw

    /** Lateral distance from road centreline (positive = right). */
    fun centerLateral(): Double = geom.lineOffAt(s) + lat

    fun isOffTrack(): Boolean = abs(centerLateral()) > geom.halfWidth

    fun reset() {
        s = 0.0; v = 0.0; lat = 0.0; latVel = 0.0
        gamma = 0.0; rPath = 0.0; steer = 0.0
        axFilt = 0.0; ayFilt = 0.0; wsSustained = 0.0; throttleSettled = 0.0; activeWheelspin = 0.0
        locked = false; rearLocked = false; sliding = false; wheelspin = false; spinning = false
        yaw = 0.0; yawVel = 0.0
        accelValue = 0.0; latAccelValue = 0.0
        gear = 1; rpmFrac = 0f
        slipstream = 0.0; targetLatOffset = 0.0; evasiveUrgency = 0.0; contactRumble = 0f
        frontSlipRatio = 0.0; frontLockFrac = 0.0; rearLockFrac = 0.0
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
        val gripBase = perf.gripAt(v, track.gripScale, track.downforce)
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
        val df = track.downforce
        val baseTopSpeed = perf.effectiveTopSpeed(df)
        // Wing aerodynamic load factor (0 below 80 kph hairpins -> 1 by 210 kph medium/fast corners)
        val aeroLoadFrac = ((v - 22.0) / 36.0).coerceIn(0.0, 1.0)

        // Downforce-scaled brake lock threshold: high-downforce wings add extra vertical load under
        // high-speed braking (up to ~93% before locking), tapering down at low speed
        val speedFrac = (v / baseTopSpeed).coerceIn(0.0, 1.0)
        val lockThresh = BRAKE_LOCK_THRESHOLD + (0.10 + 0.045 * df) * speedFrac * speedFrac
        val wasLocked = locked
        val lockedNow = if (locked) (brake > 0.75 && v > 12.0) else (brake > lockThresh && v > 14.0)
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
        // Braking pitches up to +10.5% load forward onto the front axle (unloading the rear axle to ~43%!)
        val dLong = ((CG_HEIGHT / WHEELBASE) * (-axFilt / gEff)).coerceIn(-0.055, 0.105)
        val wf = (WF_STATIC + dLong).coerceIn(0.39, 0.58)
        val wr = 1.0 - wf
        val latShift = (dLat / 0.48).coerceIn(-0.60, 0.60)

        val wLF = (0.5 * wf * (1.0 + latShift)).coerceAtLeast(0.04)
        val wRF = (0.5 * wf * (1.0 - latShift)).coerceAtLeast(0.04)
        val wLR = (0.5 * wr * (1.0 + latShift)).coerceAtLeast(0.04)
        val wRR = (0.5 * wr * (1.0 - latShift)).coerceAtLeast(0.04)

        if (contactRumble > 0f) {
            contactRumble = (contactRumble - (dt * 2.6).toFloat()).coerceAtLeast(0f)
        }
        // Venturi ground-effect floor vortex stalls under large sideways drift angles (> ~5.5 deg),
        // dropping aero cornering grip up to 24% so drifting never cheats a tighter cornering radius!
        val floorStall = 1.0 - (0.24 - 0.06 * df) * ((abs(yaw) - 0.095) / 0.22).coerceIn(0.0, 1.0)
        val gripBase = perf.gripAt(v, track.gripScale, df) * floorStall * (if (flatspot) 0.97 else 1.0)
        // subtle tyre load sensitivity ((w/w0)^-0.04 polynomial avoids 4 libm pow() calls per 5 ms step)
        val capLF = gripBase * wLF * loadSens04(wLF / (0.5 * WF_STATIC)) * surfL
        val capRF = gripBase * wRF * loadSens04(wRF / (0.5 * WF_STATIC)) * surfR
        val capLR = gripBase * wLR * loadSens04(wLR / (0.5 * WR_STATIC)) * surfL
        val capRR = gripBase * wRR * loadSens04(wRR / (0.5 * WR_STATIC)) * surfR

        val frontPeak = (capLF + capRF).coerceAtLeast(0.5)
        val rearPeak = (capLR + capRR).coerceAtLeast(0.5)

        // ---- axle friction circles & progressive corner-exit throttle traction -------------------
        val kHere = geom.lineCurvAt(s)
        val cornerActive = abs(kHere) > 0.0018 || abs(yaw) > 0.032 || abs(gamma) > 0.032 || abs(steer) > 0.024

        // Track abrupt throttle stabs vs smooth progressive squeezing (MGU-K + turbo torque transient
        // shocks rear contact-patch stiction before rearward weight transfer settles!)
        if (throttle < throttleSettled) {
            throttleSettled += (throttle - throttleSettled) * min(1.0, dt * 16.0)
        } else {
            throttleSettled += (throttle - throttleSettled) * min(1.0, dt * 3.8)
        }
        val throttleSurge = (throttle - throttleSettled).coerceAtLeast(0.0)

        // 1st-4th gear high wheel-torque multiplier (0..176 kph, tapering away in 5th-8th as aero plants the rear)
        val gearTorqueZone = ((49.0 - v) / 33.0).coerceIn(0.0, 1.0)
        val driveDemand = if (v < baseTopSpeed) throttle * perf.accelAt(v, df) else 0.0
        val rearLatDemandEst = WR_STATIC * min(max(abs(v * rPath), abs(kHere * v * v)), gripBase * 1.30)
        val rearDriveRatio = (driveDemand * (1.12 + 0.28 * gearTorqueZone)) / rearPeak
        val rearLatRatio = rearLatDemandEst / rearPeak
        val rearCombined = sqrt(rearDriveRatio * rearDriveRatio + rearLatRatio * rearLatRatio)

        // Anchor corner-exit traction headroom on ACTUAL lateral tyre load (rearLatRatio):
        // flat-out gentle kinks (like Monaco's pit straight, rearLatRatio < 0.22) stay 100% hooked up,
        // while every loaded slow & medium corner exit requires progressively easing onto throttle —
        // with high-downforce rear wings planting the rear tyres better once aero load builds (>80 kph)!
        val cornerLoad = max(
            ((rearLatRatio - 0.22) / 0.50).coerceIn(0.0, 1.05),
            ((abs(yaw) - 0.09) / 0.12).coerceIn(0.0, 1.0)
        )

        val straightCleanCap = 0.80 + 0.20 * (v / 24.0).coerceIn(0.0, 1.0)
        val cornerThrottleCut = cornerLoad * (0.20 + 0.25 * gearTorqueZone)
        val surgePenalty = throttleSurge * (0.09 * gearTorqueZone + 0.09 * cornerLoad.coerceAtMost(1.0))
        val aeroExitPlant = 0.09 * df * aeroLoadFrac
        val cleanThrottleCap = (straightCleanCap - cornerThrottleCut - surgePenalty + aeroExitPlant).coerceIn(0.46, 0.99)

        val excessThrottleWs = if (throttle > cleanThrottleCap && v < baseTopSpeed * 0.90) {
            ((throttle - cleanThrottleCap) / (1.0 - cleanThrottleCap).coerceAtLeast(0.13)).coerceIn(0.0, 1.0)
        } else 0.0
        val circleSpin = if (cornerLoad > 0.05 && throttle > 0.30) {
            ((rearCombined - 0.90) / 0.24).coerceIn(0.0, 1.0) * throttle
        } else 0.0
        val rawWs = max(excessThrottleWs, circleSpin).coerceIn(0.0, 1.0)

        val inTurnOrExit = v > 11.5 && cornerLoad > 0.06
        val ws = if (inTurnOrExit) rawWs else 0.0
        val straightWs = if (!inTurnOrExit && v < 28.0) (rawWs * 0.75).coerceIn(0.0, 1.0) else 0.0
        activeWheelspin = max(ws, straightWs)
        wheelspin = (ws > 0.08 && cornerActive) || straightWs > 0.15
        wsSustained = if (ws > 0.12 && inTurnOrExit) {
            (wsSustained + dt * ((0.76 + 0.38 * gearTorqueZone) * ws)).coerceAtMost(1.0)
        } else {
            (wsSustained - dt * 7.5).coerceAtLeast(0.0)
        }

        // Heavy braking (>82%) or deep combined friction-circle saturation under heavy trail-braking
        // triggers front/rear trail-brake slip without robbing normal turn-in braking!
        // Skip combined-brake sqrt() entirely when not braking (>75% of substeps -> faster calibration!)
        if (brake > 0.30 && v > 11.0) {
            val fBrakeNow = brake * perf.brakeAt(v, df)
            val fxFrontBrk = 0.64 * fBrakeNow
            val fxRearBrk = 0.36 * fBrakeNow + (1.0 - throttle) * perf.engineBrakeAt(v) * 0.85
            val latDemandNow = min(max(abs(v * rPath), abs(kHere * v * v)), gripBase * 1.25)
            val frontBrkComb = sqrt(fxFrontBrk * fxFrontBrk + (WF_STATIC * latDemandNow) * (WF_STATIC * latDemandNow)) / max(frontPeak, 1.0)
            val rearBrkComb = sqrt(fxRearBrk * fxRearBrk + (WR_STATIC * latDemandNow) * (WR_STATIC * latDemandNow)) / max(rearPeak, 1.0)

            frontLockFrac = when {
                locked -> 1.0
                brake > 0.34 && cornerActive -> ((frontBrkComb - 1.00) / 0.28).coerceIn(0.0, 1.0)
                else -> 0.0
            }
            val combR = if (brake > 0.32 && cornerActive) ((rearBrkComb - 1.06) / 0.32).coerceIn(0.0, 1.0) else 0.0
            val straightR = ((brake - (lockThresh + 0.05)) / 0.14).coerceIn(0.0, 1.0)
            rearLockFrac = max(combR, straightR)
            rearLocked = rearLockFrac > 0.15
        } else {
            frontLockFrac = if (locked) 1.0 else 0.0
            rearLockFrac = 0.0
            rearLocked = false
        }

        val brakeOver = ((brake - 0.82) / 0.18).coerceIn(0.0, 1.0) * (if (cornerActive && v > 15.0) 1.0 else 0.0)
        val abuse = max(ws, brakeOver * 0.7)

        val uxFront = if (locked) 1.0 else (brake / lockThresh).coerceIn(0.0, 0.99)
        val frontLatCap = if (locked) {
            0.0 // full >80-89% emergency brake lock plows purely along the travel vector
        } else {
            // Light/medium trail-braking (+7% bite around 30-50% brake) loads the front contact patch
            // to help the car turn in cleanly; heavy trail-brake saturation only trims 10%
            val trailFactor = (1.0 + 0.08 * sin(Math.PI * uxFront) - 0.11 * uxFront * uxFront).coerceIn(0.82, 1.08)
            val trailLockTrim = 1.0 - 0.10 * frontLockFrac
            val powerPush = if (cornerActive && throttle > 0.56) {
                1.0 - 0.12 * ((throttle - 0.56) / 0.44).coerceIn(0.0, 1.0) * rearLatRatio.coerceIn(0.25, 1.15)
            } else 1.0
            frontPeak * trailFactor * trailLockTrim * powerPush
        }

        val uxRear = (rearDriveRatio * 0.55 + 0.22 * brake).coerceIn(0.0, 0.90)
        // First ~0.4s of wheelspin trims rear grip moderately into a catchable fishtail; holding
        // throttle past ~0.45s overheats the rear contact patch and breaks it loose into a spin
        val thermalBreak = ((wsSustained - 0.46) / 0.48).coerceIn(0.0, 1.0)
        val rearSpinLoss = ((0.48 * ws + 0.48 * thermalBreak) * (1.0 - 0.18 * df * aeroLoadFrac)).coerceAtMost(0.92)
        val rearTrailLockLoss = 0.18 * rearLockFrac
        val rearLatFactor = sqrt((1.0 - 0.28 * uxRear * uxRear).coerceAtLeast(0.45)) *
                (1.0 - rearSpinLoss) * (1.0 - rearTrailLockLoss) * (1.0 - 0.34 * brakeOver) * (if (spinning) 0.55 else 1.0)
        val rearLatCap = rearPeak * rearLatFactor.coerceIn(0.05, 1.0)

        // ---- auto-steer controller (guide near racing line, full tyre grip to stay on track!) -----
        val lookahead = (4.2 + 0.18 * v).coerceIn(4.2, 20.0)
        val kNear = geom.lineCurvAt(s + 0.025 * v)
        val kFar = geom.lineCurvAt(s + 0.074 * v)
        val kAhead = 0.78 * kNear + 0.22 * kFar
        val absKAhead = abs(kAhead)

        // Ideal cornering speed squared for local curvature: when coasting/throttling near the cyan
        // racing line, excess speed opens your arc off the guide; when braking or approaching the outer
        // 2.9 m of asphalt (edgeGuard), 100% of physical tyre grip is unlocked to make the corner!
        val gm = perf.grip * track.gripScale
        val aLat = CarPerf.aeroLatA(df)
        val bLat = CarPerf.aeroLatB(df)
        val vIdeal2 = if (absKAhead <= 1e-4) {
            baseTopSpeed * baseTopSpeed * 2.0
        } else {
            val cIdeal = ReferenceDriver.cornerGripMargin(df) + 0.085
            val qa = absKAhead * bLat
            val qb = absKAhead - cIdeal * (gm * bLat + aLat)
            val disc = (qb * qb + 4.0 * qa * cIdeal * gm).coerceAtLeast(0.0)
            ((-qb + sqrt(disc)) / (2.0 * qa)).coerceAtLeast(16.0)
        }
        val v2 = v * v
        val overSpeed2 = v2 / max(vIdeal2, 1.0)

        val surfAvg = 0.5 * (surfL + surfR)
        // Racing line stays within +-3.2 m of centerline (halfWidth = 7.4 m). edgeGuard ramps 0 -> 1
        // across |cLat| = 4.5 -> 6.9 m whenever displaced outside the line or on the outside of a turn.
        val movingToOuterEdge = cLat * lat > 0.0 || cLat * kAhead < 0.0 || abs(cLat) > geom.halfWidth - 1.2
        val edgeGuard = if (movingToOuterEdge) {
            ((abs(cLat) - (geom.halfWidth - 2.9)) / 2.4).coerceIn(0.0, 1.0)
        } else 0.0
        val offUrgency = ((abs(cLat) - (geom.halfWidth - 0.35)) / 1.3).coerceIn(0.0, 1.0)
        val urgency = max(edgeGuard * 0.85, offUrgency)

        val evasive = evasiveUrgency.coerceIn(0.0, 1.0)
        val overtaking = abs(targetLatOffset) > 0.22 && urgency < 0.45
        val baseMerge = (0.072 - 0.00018 * v).coerceIn(0.046, 0.068)
        val passMerge = if (overtaking) max(baseMerge, 0.145) else baseMerge
        val onTrackMerge = passMerge + (0.29 - passMerge) * evasive
        val maxMergeAngle = onTrackMerge + (0.36 - onTrackMerge) * urgency
        val latGain = (if (overtaking) 0.95 else 0.56) + 0.48 * evasive + 1.00 * urgency
        val rawGammaDes = -latGain * (lat - targetLatOffset) / lookahead
        val gammaDes = maxMergeAngle * tanh(rawGammaDes / maxMergeAngle)
        val passAy = if (overtaking) max(14.5, 0.58 * gripBase * surfAvg) else 10.6
        val evasiveAy = passAy + (0.88 * gripBase * surfAvg - passAy).coerceAtLeast(0.0) * evasive
        val maxRejoinAy = evasiveAy + (0.90 * gripBase * surfAvg - evasiveAy).coerceAtLeast(0.0) * urgency
        val maxKRejoin = maxRejoinAy / max(v2, 20.0)
        var kRejoin = (((gammaDes - gamma) * (2.15 + 0.75 * evasive + 1.10 * urgency)) / lookahead).coerceIn(-maxKRejoin, maxKRejoin)
        if (absKAhead > 0.0012 && kRejoin * kAhead > 0.0 && urgency < 0.98) {
            val excess = (overSpeed2 - 1.01).coerceAtLeast(0.0)
            val powerPushOut = if (throttle > 0.58) ((throttle - 0.58) / 0.42) * 0.78 else 0.0
            val onTrackAllow = (1.0 - 3.2 * excess - powerPushOut + 0.85 * brake).coerceIn(0.0, 1.0)
            val passAllow = if (overtaking) 0.86 else 0.0
            val inwardAllow = max(max(onTrackAllow, urgency), max(passAllow, evasive))
            kRejoin *= inwardAllow
        }
        val kCmd = kAhead + kRejoin

        // Coasting/throttling near the cyan line gently opens the arc (0.62 slope); braking into a
        // corner, approaching the track edge, or swerving to avoid a car unlocks 100% physical tyre grip!
        val fullGripUnlock = max(max((brake * 1.35).coerceIn(0.0, 0.38), edgeGuard * 0.38), evasive * 0.38)
        val vSteer2 = if (v2 <= vIdeal2) {
            v2
        } else {
            vIdeal2 + (0.62 + fullGripUnlock).coerceAtMost(1.0) * (v2 - vIdeal2)
        }
        val kEff = kCmd * (vSteer2 / max(v2, 1.0))

        val vx = v * cos(yaw)
        val vy = -v * sin(yaw) // yaw > 0 => nose right of velocity => velocity slides left in body frame
        val vxSafe = max(abs(vx), 3.0)
        val frontVelAngle = atan2(vy + A_FRONT * yawVel, vxSafe)

        val rearForceNorm = (WR_STATIC * vSteer2 * kCmd) / max(rearLatCap, 1.0)
        val yawSteady = alphaForNormalizedForce(rearForceNorm.coerceIn(-0.92, 0.92), PEAK_ALPHA_REAR) -
                (B_REAR * kEff).coerceIn(-0.32, 0.32)
        val yawOver = yaw - yawSteady
        val isOversteer = abs(yaw) > 0.08 && yaw * yawOver > 0.0 && abs(yawOver) > 0.03

        val steerRaw = if (locked) {
            steer // locked front wheels cannot steer the car
        } else if (v < 4.5 && abs(yaw) < 0.8) {
            atan(WHEELBASE * kCmd)
        } else if (spinning || abs(yaw) > 1.15) {
            frontVelAngle.coerceIn(-STEER_LOCK, STEER_LOCK)
        } else {
            val cornerBlend = ((rearLatRatio - 0.10) / 0.20).coerceIn(0.0, 1.0) * (1.0 - edgeGuard * 0.75)
            val wfRef = wf + (WF_STATIC * 0.985 - wf) * cornerBlend
            val frontNeutralCap = (gripBase * wfRef * 0.5 * (surfL + surfR)).coerceAtLeast(1.0)
            val frontDemandNorm = (WF_STATIC * vSteer2 * kCmd) / frontNeutralCap
            val trueFrontNorm = (WF_STATIC * v2 * kCmd) / max(frontLatCap, 1.0)
            val overFront = (abs(trueFrontNorm) - 1.04).coerceAtLeast(0.0)
            val alphaDes = alphaForNormalizedForce(frontDemandNorm.coerceIn(-0.98, 0.98), PEAK_ALPHA_FRONT) +
                    sign(kCmd) * PEAK_ALPHA_FRONT * (1.55 * overFront).coerceAtMost(1.80)
            val counterGain = if (abuse > 0.12) 0.18 else 0.54
            val counterSteer = if (isOversteer) {
                -counterGain * (yawOver - 0.025 * sign(yawOver)) - 0.11 * (yawVel - rPath)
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
            frontSlipRatio = 0.0
            val rKin = v * sin(steer) / max(WHEELBASE * cos(steer), 1.5)
            yawVel += (rKin - yawVel) * min(1.0, dt * 30.0)
            rPath = rKin
            yaw *= (1.0 - min(1.0, dt * 14.0))
            ayActual = v * rPath
        } else if (locked) {
            // Locked front wheels: zero front lateral bite; rear tyres keep the car tracking straight
            // along its momentum vector (classic Lap Rat straight-line lock-up plow!)
            frontSlipRatio = 1.6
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
            frontSlipRatio = abs(alphaF) / PEAK_ALPHA_FRONT

            // High-downforce wings keep both axles more planted past peak slip Angle (less grip dropoff!)
            val rearMinTail = (0.76 + 0.08 * df * aeroLoadFrac - 0.14 * ws - 0.34 * thermalBreak).coerceIn(0.28, 0.84)
            val frontMinTail = 0.46 + 0.16 * df * aeroLoadFrac
            val fyF = frontLatCap * pacejka(alphaF, PEAK_ALPHA_FRONT, minTail = frontMinTail, falloffSpan = 1.15 + 0.25 * df * aeroLoadFrac)
            val fyR = rearLatCap * pacejka(alphaR, PEAK_ALPHA_REAR, minTail = rearMinTail, falloffSpan = 2.3)

            // Crisp turn-in damping into corners, plus directional near-critical return damping
            // whenever an oversteer slide is unwinding back toward steady-state (no snap-back whip!)
            val yawMoment = A_FRONT * fyF * cos(steer) - B_REAR * fyR
            val slipRate = yawVel - rPath
            val unwindFrac = if (slipRate * yawOver < 0.0) {
                ((abs(yawOver) - 0.02) / 0.07).coerceIn(0.0, 1.0)
            } else 0.0
            val dampCoeff = (0.95 + 0.023 * v) + unwindFrac * (1.70 + 0.024 * v)
            val yawDamp = dampCoeff * slipRate
            var yawAcc = (yawMoment - yawDamp) / IZ_NORM

            // Short stab (<0.4s) builds a ~14-22 deg catchable fishtail capped below spin;
            // refusing to lift past ~0.45s triggers thermalBreak and overwhelms opposite lock into a spin
            if (abuse > 0.08 && (abs(yawOver) > 0.015 || abs(kHere) > 0.0020 || abs(steer) > 0.025)) {
                val dir = when {
                    abs(yawOver) > 0.03 -> sign(yawOver)
                    abs(yaw) > 0.02 -> sign(yaw)
                    abs(kHere) > 0.0010 -> sign(kHere)
                    else -> sign(steer)
                }
                val fishtailRoom = ((0.42 - abs(yaw)) / 0.24).coerceIn(0.0, 1.0)
                val spinTorque = abuse * (0.44 * gripBase) * fishtailRoom +
                        thermalBreak * (0.98 * gripBase)
                yawAcc += (dir * spinTorque) / IZ_NORM
            } else if (rearLockFrac > 0.14 && abs(kHere) > 0.004) {
                // Controlled rear trail-brake rotation (~4-9 deg tail step-out that points the nose
                // toward the apex when braking deep into a corner, like T10 at 00:53.3 in LapRatFullLap!)
                val rotRoom = ((0.18 - abs(yaw)) / 0.14).coerceIn(0.0, 1.0)
                yawAcc += (sign(kHere) * rearLockFrac * (0.20 * gripBase) * rotRoom) / IZ_NORM
            }
            yawVel = (yawVel + yawAcc * dt).coerceIn(-7.5, 7.5)

            val fLatPath = (fyF * cos(steer) + fyR) * cos(yaw)
            ayActual = fLatPath
            rPath = ayActual / max(v, 3.0)

            yaw += (yawVel - rPath) * dt
        }

        // Exact Frenet-Serret curvilinear arc rate: outer corner radius is (1 - kHere * lat) * R,
        // preventing tight slow corners from swinging an off-line car around a fake radial spoke!
        val frenetScale = (1.0 - kHere * lat).coerceIn(0.48, 1.85)
        val fwd0 = v * cos(gamma)
        gamma += (rPath - kHere * (max(fwd0, 0.0) / frenetScale)) * dt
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

        val understeering = (frontSlipRatio > 1.06 || frontLockFrac > 0.20) && v > 8.0
        sliding = (locked && v > 8.0) || rearLocked || understeering || abs(yaw) > 0.11 || (wheelspin && abs(yaw) > 0.05)

        // ---- longitudinal dynamics (with aerodynamic slipstream tow & real corner-slide scrub!) --
        val absYaw = abs(yaw)
        val slideYaw = max(abs(yawOver) - 0.024, absYaw - 0.085).coerceAtLeast(0.0)
        val underScrub = if (!locked && v > 6.0) (frontSlipRatio - 1.03).coerceAtLeast(0.0) else 0.0
        val trailLockSlide = max(frontLockFrac, rearLockFrac * 0.85)
        val slideSeverity = max(slideYaw / 0.14, max(underScrub / 0.50, trailLockSlide)).coerceIn(0.0, 1.5)

        val tow = slipstream.coerceIn(0.0, 1.0)
        val effTopSpeed = baseTopSpeed * (1.0 + 0.058 * tow)
        var accel = 0.0
        if (throttle > 0.0 && v < effTopSpeed) {
            // True Coulomb/Pacejka longitudinal traction: peak drive occurs right at cleanThrottleCap!
            // Pushing throttle past cleanThrottleCap breaks static grip into kinetic wheelspin, dropping
            // transmitted drive BELOW cleanThrottleCap so progressively easing onto throttle is always faster!
            val effectiveThrottle = if (throttle <= cleanThrottleCap || activeWheelspin <= 0.01) {
                throttle
            } else {
                (cleanThrottleCap * (1.0 - 0.36 * activeWheelspin)).coerceAtLeast(0.18)
            }
            val slideTractionLoss = 0.78 * slideSeverity.coerceAtMost(1.0)
            val driveEff = (1.0 - slideTractionLoss) * cos(yaw).coerceAtLeast(0.12)
            accel += effectiveThrottle * perf.accelAt(v, df) * driveEff
        }
        if (brake > 0.0) {
            // locked fronts still decelerate strongly via kinetic friction, ~28% down from threshold peak
            accel -= brake * perf.brakeAt(v, df) * (if (locked) 0.70 else 1.0)
        }
        // Aero drag (cut by up to 30% in the low-pressure slipstream wake) + engine braking
        accel -= perf.dragAt(v, df) * (1.0 - 0.30 * tow)
        accel -= (1.0 - throttle) * perf.engineBrakeAt(v)

        // Newtonian induced lateral-force drag + sliding rubber hysteresis + crossflow aero drag:
        // drifting or plowing wide through a corner genuinely bleeds speed so clean grip is always faster!
        if (slideYaw > 0.0) {
            val latLoad = max(abs(ayActual), 9.0)
            accel -= latLoad * sin(slideYaw.coerceAtMost(1.25)) * 1.25 + slideYaw * (10.5 + 0.0020 * v * v)
        } else if (absYaw > 0.055) {
            val scrubG = min(abs(ayActual), gripBase * 0.75) * sin(absYaw.coerceAtMost(1.57))
            accel -= scrubG * 0.45 + (absYaw - 0.055) * 1.4
        }
        if (underScrub > 0.0) {
            val uClamped = underScrub.coerceAtMost(1.45)
            val latLoad = max(abs(ayActual), 10.0)
            accel -= uClamped * (4.8 + 0.24 * latLoad)
        }
        if (trailLockSlide > 0.10 && !locked && v > 8.0) {
            accel -= (trailLockSlide - 0.10) * 3.0
        }
        if (locked) accel -= 1.2
        if (spinning && v > 6.0) accel -= 3.6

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

        // Preserve slipstream slingshot overspeed after pulling into clean air so drag bleeds it off naturally
        val hardCap = if (tow > 0.005 || v > baseTopSpeed) baseTopSpeed * 1.068 else baseTopSpeed
        v = (v + accel * dt).coerceIn(0.0, hardCap)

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
                ws = activeWheelspin,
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

        val ns = s + (fwd / frenetScale) * dt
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
        val fBrakeTotal = brake * perf.brakeAt(v, track.downforce)
        val fxFront = 0.64 * fBrakeTotal
        val fxRearBrake = 0.36 * fBrakeTotal + (if (brake > 0.08) (1.0 - (if (driveDemand > 0.0) 1.0 else 0.0)) * perf.engineBrakeAt(v) * 0.85 else 0.0)

        val fyFrontAxle = wf * abs(ay)
        val fyRearAxle = wr * abs(ay)

        val lfShare = wLF / max(wf, 0.08)
        val rfShare = wRF / max(wf, 0.08)
        val lrShare = wLR / max(wr, 0.08)
        val rrShare = wRR / max(wr, 0.08)

        // Reflect both front understeer slip AND front trail-brake lock saturation on LF/RF
        val underSlipLF = if (frontSlipRatio > 0.94) frontSlipRatio * (0.45 + 1.05 * lfShare) else 0.0
        val underSlipRF = if (frontSlipRatio > 0.94) frontSlipRatio * (0.45 + 1.05 * rfShare) else 0.0
        val frontLockVis = if (frontLockFrac > 0.05) 0.98 + 0.44 * frontLockFrac else 0.0
        val uLF = if (locked) 1.32 else {
            val fx = fxFront * (0.20 * 0.5 + 0.80 * lfShare)
            val fy = fyFrontAxle * lfShare
            max(max(sqrt(fx * fx + fy * fy) / max(capLF, 1.0), underSlipLF), frontLockVis * (0.85 + 0.40 * lfShare))
        }
        val uRF = if (locked) 1.32 else {
            val fx = fxFront * (0.20 * 0.5 + 0.80 * rfShare)
            val fy = fyFrontAxle * rfShare
            max(max(sqrt(fx * fx + fy * fy) / max(capRF, 1.0), underSlipRF), frontLockVis * (0.85 + 0.40 * rfShare))
        }
        val slipBoost = if (spinning) 1.38 else (1.0 + 0.62 * ws + 0.85 * (abs(yaw) - 0.10).coerceAtLeast(0.0))
        val wsVis = if (ws > 0.12) 0.84 + 0.56 * ws else 0.0
        val rearLockVis = if (rearLockFrac > 0.06) 0.95 + 0.36 * rearLockFrac else 0.0
        // F1 electronic differential biases drive & rear trail-brake load across LR/RR
        val uLR = run {
            val fx = (driveDemand * 1.16 + fxRearBrake) * (0.18 * 0.5 + 0.82 * lrShare)
            val fy = fyRearAxle * lrShare
            max(max((sqrt(fx * fx + fy * fy) / max(capLR, 1.0)) * slipBoost, wsVis * (0.86 + 0.28 * (1.0 - lrShare))), rearLockVis * (0.68 + 0.64 * lrShare))
        }
        val uRR = run {
            val fx = (driveDemand * 1.16 + fxRearBrake) * (0.18 * 0.5 + 0.82 * rrShare)
            val fy = fyRearAxle * rrShare
            max(max((sqrt(fx * fx + fy * fy) / max(capRR, 1.0)) * slipBoost, wsVis * (0.86 + 0.28 * (1.0 - rrShare))), rearLockVis * (0.68 + 0.64 * rrShare))
        }

        val raw = doubleArrayOf(uLF, uRF, uLR, uRR)
        val kAttack = min(1.0, dt * 42.0).toFloat()
        val kDecay = min(1.0, dt * 18.0).toFloat()
        for (i in 0..3) {
            val target = raw[i].coerceIn(0.0, 1.45).toFloat()
            val kSmooth = if (target > tyreGrip[i]) kAttack else kDecay
            tyreGrip[i] += (target - tyreGrip[i]) * kSmooth
            // 1-to-1 Lap Rat invariant: a wheel lays a crisp dark rubber track on the asphalt
            // at the exact same threshold (~0.96) where its HUD tyre chip turns deep crimson red!
            val skidRaw = if (v < 6.0) 0f else ((raw[i].toFloat() - 0.95f) / 0.24f).coerceIn(0f, 1f)
            val lockBoost = when {
                i < 2 && locked && v > 8.0 -> 0.98f
                i < 2 && frontLockFrac > 0.18 && v > 9.0 -> (0.45f + 0.55f * frontLockFrac.toFloat())
                i >= 2 && rearLockFrac > 0.18 && v > 9.0 -> (0.45f + 0.55f * rearLockFrac.toFloat())
                else -> 0f
            }
            tyreSkid[i] = max(skidRaw, lockBoost).coerceIn(0f, 1f)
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

    private fun pacejka(alpha: Double, peakAlpha: Double, minTail: Double, falloffSpan: Double = 2.3): Double {
        val x = abs(alpha) / peakAlpha
        val mag = if (x <= 1.0) {
            sin(0.5 * Math.PI * x)
        } else {
            val over = ((x - 1.0) / falloffSpan).coerceIn(0.0, 1.0)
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
        /** Steering rack rate limit (rad/s) — crisp corner turn-in with damped counter-steer unwind. */
        const val STEER_RATE = 9.0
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

enum class EventKind { LOCKUP, OFF_TRACK, PENALTY, LAP, CONTACT, CRASH, SPIN, FINISH }

/** Recorded trajectory of a completed player lap for 120 Hz ghost-car replay & live delta comparison. */
class GhostLap(
    val geom: TrackGeometry,
    val lapTime: Double,
    val times: DoubleArray,
    val unwrappedS: DoubleArray,
    val lats: DoubleArray,
    val headings: DoubleArray,
    val endSpeed: Double
) {
    data class Pose(val s: Double, val lat: Double, val heading: Double)

    val totalLen: Double get() = geom.totalLen

    /** Interpolated ghost (s, lat, noseHeading) at elapsed time [lapSec] into the lap. */
    fun poseAt(lapSec: Double): Pose {
        val m = times.size
        if (m == 0) return Pose(0.0, 0.0, 0.0)
        if (lapSec <= 0.0 || m == 1) {
            val s0 = ((unwrappedS[0] % totalLen) + totalLen) % totalLen
            return Pose(s0, lats[0], headings[0])
        }
        if (lapSec >= lapTime) {
            val dtAfter = lapSec - lapTime
            val sWrap = ((totalLen + endSpeed * dtAfter) % totalLen + totalLen) % totalLen
            val decay = kotlin.math.exp(-dtAfter * 1.5)
            var endHeadOff = headings[m - 1] - geom.lineHeadingAt(0.0)
            while (endHeadOff > Math.PI) endHeadOff -= 2.0 * Math.PI
            while (endHeadOff < -Math.PI) endHeadOff += 2.0 * Math.PI
            return Pose(sWrap, lats[m - 1] * decay, geom.lineHeadingAt(sWrap) + endHeadOff * decay)
        }
        var lo = 0
        var hi = m - 1
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] <= lapSec) lo = mid else hi = mid
        }
        val span = (times[lo + 1] - times[lo]).coerceAtLeast(1e-6)
        val frac = ((lapSec - times[lo]) / span).coerceIn(0.0, 1.0)
        val uS = unwrappedS[lo] + (unwrappedS[lo + 1] - unwrappedS[lo]) * frac
        val sWrap = ((uS % totalLen) + totalLen) % totalLen
        val lat = lats[lo] + (lats[lo + 1] - lats[lo]) * frac
        var dh = headings[lo + 1] - headings[lo]
        while (dh > Math.PI) dh -= 2.0 * Math.PI
        while (dh < -Math.PI) dh += 2.0 * Math.PI
        return Pose(sWrap, lat, headings[lo] + dh * frac)
    }

    /** Elapsed time at which this recorded lap reached arc-length [s] (0..totalLen). */
    fun timeAtS(s: Double): Double {
        val m = unwrappedS.size
        if (m == 0) return 0.0
        val target = ((s % totalLen) + totalLen) % totalLen
        if (target <= unwrappedS[0]) return times[0]
        if (target >= unwrappedS[m - 1]) return times[m - 1]
        var lo = 0
        var hi = m - 1
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (unwrappedS[mid] <= target) lo = mid else hi = mid
        }
        val spanS = (unwrappedS[lo + 1] - unwrappedS[lo]).coerceAtLeast(1e-6)
        val frac = ((target - unwrappedS[lo]) / spanS).coerceIn(0.0, 1.0)
        return times[lo] + (times[lo + 1] - times[lo]) * frac
    }
}

/**
 * One driving session: practice (3 continuous flying hot laps; spins advance to the next remaining fresh lap),
 * qualifying (best of 3 separate flying hot laps, any track-limits breach or spin voids the lap)
 * or race (3 consecutive laps from a standing start).
 */
class HotLapSession(
    val mode: SessionMode,
    val track: Track,
    val perf: CarPerf,
    val attempts: Int = GameData.QUALI_ATTEMPTS,
    val totalLaps: Int = if (mode == SessionMode.PRACTICE) GameData.PRACTICE_LAPS else GameData.RACE_LAPS,
    val raceOpponents: List<RaceAi> = emptyList(),
    val gridOrder: List<String> = emptyList(),
    val playerGridPos: Int = 0,
    val playerTeamId: String = ""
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
    var totalCrashes: Int = 0      // total barrier impacts across the session (incl. multi-attempt quali)
    var crashDamageCostM: Double = 0.0 // FIA operational cost-cap chassis/aero/suspension repair bill ($M)
    var voidHeadline: String? = null // Lap Rat style failure headline, e.g. "Spun at T11"
    var voidReason: String? = null   // diagnostic detail, e.g. "You carried 7 kph more than target into T11 and lost grip."
    var lastLap: LapRecord? = null

    /** Most recently completed player lap attempt in this session (replaces Pace Car ghost after >= 1 completed lap). */
    var previousLapGhost: GhostLap? = null
        private set

    private var recTimes = DoubleArray(2560)
    private var recUnwrappedS = DoubleArray(2560)
    private var recLats = DoubleArray(2560)
    private var recHeadings = DoubleArray(2560)
    private var recCount = 0
    private var recUnwrappedCursor = 0.0
    private var recPrevS = 0.0
    private var recLastSampleClock = -1.0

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

    /** Live physics-driven rival car agent for 22-car races with bidirectional slipstream. */
    class LiveRivalCar(
        val ai: RaceAi,
        val code: String,
        val teamId: String,
        val gridPos: Int,
        val gridLongOff: Double,
        val gridSideLat: Double,
        val perf: CarPerf,
        val profile: DoubleArray,
        val reactionDelay: Double,
        val dnfStopDist: Double
    ) {
        var totalDist: Double = gridLongOff
        var prevTotalDist: Double = gridLongOff
        var s: Double = 0.0
        var v: Double = 0.0
        var centerLat: Double = gridSideLat
        var prevCenterLat: Double = gridSideLat
        var latVel: Double = 0.0
        var heading: Double = 0.0
        var prevHeading: Double = 0.0
        var steer: Double = 0.0
        var lastAcc: Double = 0.0
        var slipstream: Double = 0.0
        var passSide: Int = 0
        var lapsCompleted: Int = 0
        var lastCrossTime: Double = 0.0
        val recordedLaps: MutableList<Double> = ArrayList(6)
        var retired: Boolean = false
        var crashedOut: Boolean = false
        var finished: Boolean = false
    }

    val liveRivals: MutableList<LiveRivalCar> = mutableListOf()
    private val rivalOrder = IntArray(32)
    private var playerPassSide: Int = 0
    private var playerContactCooldown: Double = 0.0
    private var rivalCrashToastCooldown: Double = 0.0

    val isQualifying: Boolean get() = mode == SessionMode.QUALIFYING
    val progress: Double get() = when (mode) {
        SessionMode.PRACTICE -> (attemptIndex + (lapClock / 80.0).coerceIn(0.0, 0.99)).coerceAtMost(totalLaps.toDouble()) / totalLaps
        SessionMode.QUALIFYING -> (attemptIndex + currentLap.coerceAtMost(1)) * 1.0 / attempts
        SessionMode.RACE -> (laps.size + lapClock / 80.0) / totalLaps
    }

    private fun appendGhostSample(t: Double, uS: Double, lat: Double, head: Double) {
        if (recCount >= recTimes.size) {
            val nextCap = recTimes.size * 2
            recTimes = recTimes.copyOf(nextCap)
            recUnwrappedS = recUnwrappedS.copyOf(nextCap)
            recLats = recLats.copyOf(nextCap)
            recHeadings = recHeadings.copyOf(nextCap)
        }
        recTimes[recCount] = t
        recUnwrappedS[recCount] = uS
        recLats[recCount] = lat
        recHeadings[recCount] = head
        recCount++
        recLastSampleClock = t
    }

    private fun resetLapGhostRecorder(seedStartSample: Boolean) {
        recCount = 0
        recLastSampleClock = -1.0
        val startS = if (sim.s < track.geom.totalLen * 0.5) sim.s.coerceAtLeast(0.0) else 0.0
        recUnwrappedCursor = startS
        recPrevS = sim.s
        if (seedStartSample && mode != SessionMode.RACE) {
            appendGhostSample(0.0, startS, sim.lat, sim.noseHeading())
        }
    }

    private fun finalizeGhostLap(rawLapTime: Double): GhostLap {
        val totalLen = track.geom.totalLen
        if (recCount == 0) {
            appendGhostSample(0.0, 0.0, sim.lat, sim.noseHeading())
        }
        if (rawLapTime > recTimes[recCount - 1] + 1e-5) {
            appendGhostSample(rawLapTime, totalLen, sim.lat, sim.noseHeading())
        } else {
            recTimes[recCount - 1] = rawLapTime
            recUnwrappedS[recCount - 1] = totalLen
            recLats[recCount - 1] = sim.lat
            recHeadings[recCount - 1] = sim.noseHeading()
        }
        return GhostLap(
            geom = track.geom,
            lapTime = rawLapTime,
            times = recTimes.copyOf(recCount),
            unwrappedS = recUnwrappedS.copyOf(recCount),
            lats = recLats.copyOf(recCount),
            headings = recHeadings.copyOf(recCount),
            endSpeed = sim.v
        )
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
        totalCrashes = 0
        crashDamageCostM = 0.0
        previousLapGhost = null
        playerPassSide = 0
        playerContactCooldown = 0.0
        rivalCrashToastCooldown = 0.0
        resetLapGhostRecorder(seedStartSample = false)
        when (mode) {
            SessionMode.QUALIFYING -> beginAttempt()
            else -> {
                sim.reset()
                resetSpinTracker()
                started = false; elapsed = 0.0; lapClock = 0.0
                attemptIndex = 0
                currentLap = 0
                offCount = 0; totalOffTracks = 0; totalLockups = 0
                penaltiesSec = 0.0; racePenaltySec = 0.0
                lapTopSpeed = 0.0; lapLockups = 0; lapOffs = 0
                crashed = false; voidHeadline = null; voidReason = null
                pendingPracticeOffToast = false
                phase = Phase.RUNNING
                if (mode == SessionMode.PRACTICE) startFlyingApproach()
                if (mode == SessionMode.RACE) initLiveRivals()
            }
        }
    }

    /** Start (or restart) a qualifying or practice flying hot-lap attempt. */
    fun beginAttempt() {
        sim.reset()
        resetSpinTracker()
        resetLapGhostRecorder(seedStartSample = false)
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
        resetLapGhostRecorder(seedStartSample = true)
        sim.pendingCrash = false
        sim.pendingOffEvent = false
        sim.pendingLockEvent = false
        sim.pendingSpinEvent = false
    }

    /** Call after a qualifying or practice attempt has been recorded (or failed) to move on. */
    fun nextAttempt() {
        if (mode == SessionMode.PRACTICE) {
            if (attemptIndex + 1 >= totalLaps) {
                attemptIndex = totalLaps
                phase = Phase.FINISHED
                events.add(SessionEvent(EventKind.FINISH, "Practice complete"))
            } else {
                phase = Phase.BETWEEN_ATTEMPTS
            }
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

    /** From BETWEEN_ATTEMPTS: continue to the next remaining practice flying lap, or advance qualifying attempt. */
    fun startNextAttempt() {
        if (mode == SessionMode.PRACTICE) {
            if (attemptIndex + 1 >= totalLaps) {
                attemptIndex = totalLaps
                phase = Phase.FINISHED
            } else {
                attemptIndex++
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

    private fun initLiveRivals() {
        liveRivals.clear()
        if (mode != SessionMode.RACE || raceOpponents.isEmpty()) return
        val g = track.geom
        val totalLen = g.totalLen
        val refSec = if (track.refLapSec > 0.0) track.refLapSec else track.def.targetPoleSec
        val pGrid = if (playerGridPos in 1..22) playerGridPos
        else (gridOrder.indexOf(GameData.PLAYER_ID) + 1).takeIf { it > 0 } ?: 12

        val gridIndexMap = HashMap<String, Int>(gridOrder.size + 4)
        for (i in gridOrder.indices) gridIndexMap[gridOrder[i]] = i + 1
        var nextFallback = 1
        val used = HashSet<Int>(gridIndexMap.values).also { it.add(pGrid) }

        for (ai in raceOpponents) {
            val rGrid = gridIndexMap[ai.driverId] ?: run {
                while (nextFallback in used) nextFallback++
                used.add(nextFallback)
                nextFallback
            }
            val gridLongOff = CareerSim.gridSlotLongOffset(pGrid, rGrid)
            val gridSideLat = CareerSim.gridSlotCenterLat(rGrid)

            // Calibrate each rival's physics CarPerf to their team/driver race pace (including the +1.0s
            // AI handicap) while keeping authentic F1 straight-line top speed (~340-346 kph clean air)!
            val targetFlying = when {
                ai.lapTimes.size >= 2 -> ai.lapTimes.drop(1).average()
                ai.lapTimes.size == 1 -> (ai.lapTimes[0] - 2.6).coerceAtLeast(refSec * 0.96)
                else -> refSec + CareerSim.AI_LAP_HANDICAP_SEC + 0.85
            }
            val ratio = (refSec / targetFlying).coerceIn(0.86, 1.06)
            val f = ratio.pow(2.15)
            val rivalPerf = CarPerf(
                topSpeed = CarPerf.BASE.topSpeed * ratio.pow(0.28),
                accel = CarPerf.BASE.accel * f,
                brake = CarPerf.BASE.brake * f,
                grip = CarPerf.BASE.grip * f
            )
            val prof = ReferenceDriver.speedProfile(track, rivalPerf)

            val hash01 = ((abs(ai.driverId.hashCode() * 31 + 17)) % 100) / 100.0
            val reactionDelay = 0.03 + 0.10 * hash01
            val dnfFrac = 0.22 + 0.58 * hash01
            val dnfStopDist = if (ai.dnf) {
                ai.lapTimes.size * totalLen + dnfFrac * totalLen +
                        (if (ai.lapTimes.isEmpty()) gridLongOff * (1.0 - dnfFrac) else 0.0)
            } else Double.MAX_VALUE

            val sInit = ((gridLongOff % totalLen) + totalLen) % totalLen
            val hInit = g.headingAt(sInit)
            val driver = GameData.driverById[ai.driverId]
            val tId = GameData.driverTeam(ai.driverId, playerTeamId.ifEmpty { "mercedes" })

            liveRivals.add(
                LiveRivalCar(
                    ai = ai,
                    code = driver?.code ?: ai.driverId.take(3).uppercase(),
                    teamId = tId,
                    gridPos = rGrid,
                    gridLongOff = gridLongOff,
                    gridSideLat = gridSideLat,
                    perf = rivalPerf,
                    profile = prof,
                    reactionDelay = reactionDelay,
                    dnfStopDist = dnfStopDist
                ).also { rc ->
                    rc.s = sInit
                    rc.heading = hInit
                    rc.prevHeading = hInit
                }
            )
        }
    }

    private fun updateAllSlipstreams() {
        if (mode != SessionMode.RACE || liveRivals.isEmpty() || !started) {
            sim.slipstream = 0.0
            for (r in liveRivals) r.slipstream = 0.0
            return
        }
        val totalLen = track.geom.totalLen
        val pDist = laps.size * totalLen + sim.s
        val pLat = sim.centerLateral()
        val pV = sim.v
        val pAcc = sim.accelValue
        val pActive = !crashed && phase == Phase.RUNNING

        // 1. Player drafting behind any active rival car ahead
        var bestPlayerTow = 0.0
        if (pActive && pV >= 26.0) {
            for (r in liveRivals) {
                if (r.retired) continue
                val w = wakeTow(pDist, pLat, pV, r.totalDist, r.centerLat, r.v)
                if (w > bestPlayerTow) bestPlayerTow = w
            }
        }
        sim.slipstream = bestPlayerTow

        // 2. Each rival drafting behind the player OR any other active rival ahead!
        for (i in liveRivals.indices) {
            val r = liveRivals[i]
            if (r.retired || r.v < 26.0) {
                r.slipstream = 0.0
                continue
            }
            var bestTow = if (pActive) wakeTow(r.totalDist, r.centerLat, r.v, pDist, pLat, pV) else 0.0
            for (j in liveRivals.indices) {
                if (i == j) continue
                val lead = liveRivals[j]
                if (lead.retired) continue
                val w = wakeTow(r.totalDist, r.centerLat, r.v, lead.totalDist, lead.centerLat, lead.v)
                if (w > bestTow) bestTow = w
            }
            r.slipstream = bestTow
        }
    }

    /** Check whether a 2-wide battle already blocks the road within [2..20 m] ahead of [myDist]. */
    private fun hasTwoWideAhead(
        myDist: Double,
        excludeRivalIdx: Int,
        includePlayer: Boolean,
        pDist: Double,
        pLat: Double
    ): Boolean {
        val count = liveRivals.size
        // Collect up to 8 nearby active cars ahead within [-1.5..20.5 m]
        var nNear = 0
        val nearDist = DoubleArray(8)
        val nearLat = DoubleArray(8)
        if (includePlayer) {
            val gp = pDist - myDist
            if (gp in -1.5..20.5) {
                nearDist[0] = pDist; nearLat[0] = pLat; nNear = 1
            }
        }
        for (idx in 0 until count) {
            if (idx == excludeRivalIdx || nNear >= 8) continue
            val o = liveRivals[idx]
            if (o.retired) continue
            val g = o.totalDist - myDist
            if (g in -1.5..20.5) {
                nearDist[nNear] = o.totalDist
                nearLat[nNear] = o.centerLat
                nNear++
            }
        }
        for (a in 0 until nNear) {
            for (b in a + 1 until nNear) {
                if (abs(nearDist[a] - nearDist[b]) < 8.5 && abs(nearLat[a] - nearLat[b]) > 1.55) {
                    return true
                }
            }
        }
        return false
    }

    /** Check whether [candLat] is free of any other active car within longitudinal window [minGap..maxGap]. */
    private fun isPassingLaneClear(
        myDist: Double,
        candLat: Double,
        maxLat: Double,
        excludeRivalIdx: Int,
        includePlayer: Boolean,
        pDist: Double,
        pLat: Double,
        minGap: Double = -5.8,
        maxGap: Double = 17.5
    ): Boolean {
        if (abs(candLat) > maxLat - 0.08) return false
        if (includePlayer) {
            val gp = pDist - myDist
            if (gp in minGap..maxGap && abs(pLat - candLat) < 2.22) return false
        }
        for (idx in liveRivals.indices) {
            if (idx == excludeRivalIdx) continue
            val o = liveRivals[idx]
            if (o.retired) continue
            val g = o.totalDist - myDist
            if (g in minGap..maxGap && abs(o.centerLat - candLat) < 2.22) return false
        }
        return true
    }

    /**
     * Find the best open escape lane across [-evasiveMaxLat..+evasiveMaxLat] when rapidly closing
     * on a slower/braking obstacle ahead so the car takes realistic avoiding action.
     */
    private fun findBestEscapeLane(
        pDist: Double,
        pLat: Double,
        obstacleLat: Double,
        obstacleGap: Double,
        evasiveMaxLat: Double,
        kTurn: Double
    ): Double? {
        val windowMax = min(obstacleGap + 6.5, 20.0)
        val insideDir = if (abs(kTurn) > 0.0015) (if (kTurn > 0.0) 1.0 else -1.0) else (if (obstacleLat >= 0.0) -1.0 else 1.0)
        val candidates = doubleArrayOf(
            (obstacleLat + insideDir * PASS_LANE_OFFSET_M).coerceIn(-evasiveMaxLat, evasiveMaxLat),
            (obstacleLat - insideDir * PASS_LANE_OFFSET_M).coerceIn(-evasiveMaxLat, evasiveMaxLat),
            (obstacleLat + insideDir * 3.6).coerceIn(-evasiveMaxLat, evasiveMaxLat),
            (obstacleLat - insideDir * 3.6).coerceIn(-evasiveMaxLat, evasiveMaxLat),
            -evasiveMaxLat + 0.25,
            evasiveMaxLat - 0.25,
            0.0
        )
        var bestCand: Double? = null
        var bestScore = -1e9
        for (cand in candidates) {
            if (abs(cand) > evasiveMaxLat) continue
            var minLatClear = Double.MAX_VALUE
            for (r in liveRivals) {
                if (r.retired && !r.crashedOut && abs(r.centerLat) > track.geom.halfWidth + 1.4) continue
                val g = r.totalDist - pDist
                if (g in -4.8..windowMax) {
                    val latSep = abs(r.centerLat - cand)
                    if (latSep < minLatClear) minLatClear = latSep
                }
            }
            if (minLatClear >= 2.02) {
                val moveCost = abs(cand - pLat) * 0.35
                val edgeMargin = (evasiveMaxLat - abs(cand)).coerceAtLeast(0.0) * 0.22
                val insideBonus = if ((cand - obstacleLat) * insideDir > 0.5) 0.35 else 0.0
                val score = minLatClear.coerceAtMost(3.4) - moveCost + edgeMargin + insideBonus
                if (score > bestScore) {
                    bestScore = score
                    bestCand = cand
                }
            }
        }
        return bestCand
    }

    /**
     * Real-F1 race positioning & collision-avoidance steering for the player's 1-slider car:
     * 1. Too far behind (> 28 m in turns, > 52 m on straights): stay on the optimal racing line.
     * 2. Pure straightaway drafting (14..52 m behind, corner > 1.55 s away, TTC >= 1.55 s): tuck
     *    right behind the car ahead to maximize the slipstream tow.
     * 3. Emergency avoiding action (closing rapidly with TTC < 1.55 s): jink decisively into the
     *    clearest open lane across the asphalt using full front-tyre grip.
     * 4. Approaching or inside a turn within <= 28 m (or <= 14 m on a straight): step out onto an
     *    open INSIDE dive line or OUTSIDE cornering arc so an overtake is always set up cleanly!
     */
    private fun updatePlayerOvertakeLane(dt: Double) {
        if (mode != SessionMode.RACE || liveRivals.isEmpty() || !started || elapsed < 0.8) {
            sim.targetLatOffset = 0.0
            sim.evasiveUrgency = 0.0
            playerPassSide = 0
            return
        }
        val g = track.geom
        val totalLen = g.totalLen
        val maxLat = g.halfWidth - 1.15
        val evasiveMaxLat = g.halfWidth - 0.90
        val pDist = laps.size * totalLen + sim.s
        val lineLat = g.lineOffAt(sim.s)
        val pLat = lineLat + sim.lat

        val s1 = (sim.s + max(24.0, 0.75 * sim.v)) % totalLen
        val s2 = (sim.s + max(52.0, 1.55 * sim.v)) % totalLen
        val k0 = g.lineCurvAt(sim.s)
        val k1 = g.lineCurvAt(s1)
        val k2 = g.lineCurvAt(s2)
        val kTurn = when {
            abs(k1) >= abs(k0) && abs(k1) >= abs(k2) -> k1
            abs(k2) >= abs(k0) -> k2
            else -> k0
        }
        val profNow = g.interp(refSpeedProfile, sim.s)
        val profAhead = min(g.interp(refSpeedProfile, s1), g.interp(refSpeedProfile, s2))
        val df = track.downforce
        val playerCleanTop = perf.effectiveTopSpeed(df)
        val approachingOrInTurn = abs(kTurn) > 0.0030 || profNow < playerCleanTop - 5.0 || profAhead < playerCleanTop - 8.0

        // 1. If already overlapping alongside a rival (-4.8..5.2 m), hold our parallel racing room cleanly
        var alongsideRival: LiveRivalCar? = null
        var bestAlongsideGap = Double.MAX_VALUE
        for (r in liveRivals) {
            if (r.retired && !r.crashedOut) continue
            val gap = r.totalDist - pDist
            if (gap in -4.8..5.2 && abs(r.centerLat - pLat) < 3.65 && abs(gap) < bestAlongsideGap) {
                bestAlongsideGap = abs(gap)
                alongsideRival = r
            }
        }

        var desiredOffset = 0.0
        var evasiveFrac = 0.0

        if (alongsideRival != null && abs(pLat - alongsideRival.centerLat) >= 1.55) {
            val side = when {
                playerPassSide != 0 && (pLat - alongsideRival.centerLat) * playerPassSide > -0.2 -> playerPassSide
                pLat >= alongsideRival.centerLat -> 1
                else -> -1
            }
            playerPassSide = side
            val holdCenter = (alongsideRival.centerLat + side * PASS_LANE_OFFSET_M).coerceIn(-maxLat, maxLat)
            desiredOffset = holdCenter - lineLat
        } else {
            // 2. Check for imminent high-closing-speed obstacle directly in our current path -> Avoiding Action!
            var pathThreat: LiveRivalCar? = null
            var pathThreatGap = Double.MAX_VALUE
            var leadCar: LiveRivalCar? = null
            var leadGap = Double.MAX_VALUE

            for (r in liveRivals) {
                if (r.retired && !r.crashedOut && abs(r.centerLat) > g.halfWidth + 1.4) continue
                val gap = r.totalDist - pDist
                if (gap in 0.2..44.0 && abs(r.centerLat - pLat) < 2.18 && gap < pathThreatGap) {
                    pathThreatGap = gap
                    pathThreat = r
                }
                if (!r.retired && gap in 0.2..54.0 && abs(r.centerLat - lineLat) < 3.6 && gap < leadGap) {
                    leadGap = gap
                    leadCar = r
                }
            }

            if (pathThreat != null) {
                val closing = sim.v - pathThreat.v
                val netGap = (pathThreatGap - CAR_HITBOX_LONG_M).coerceAtLeast(0.20)
                val ttc = if (closing > 0.4) netGap / closing else Double.MAX_VALUE
                if ((closing >= 3.6 && ttc < 1.55) || (closing >= 1.8 && pathThreatGap < 10.5)) {
                    val escapeLat = findBestEscapeLane(pDist, pLat, pathThreat.centerLat, pathThreatGap, evasiveMaxLat, kTurn)
                    if (escapeLat != null) {
                        evasiveFrac = ((1.60 - ttc.coerceAtMost(1.50)) / 1.00).coerceIn(0.30, 1.0)
                        playerPassSide = if (escapeLat >= pathThreat.centerLat) 1 else -1
                        desiredOffset = escapeLat - lineLat
                    }
                }
            }

            // 3. Normal racecraft when no emergency avoidance is active
            if (evasiveFrac <= 0.0 && leadCar != null) {
                val twoWide = hasTwoWideAhead(pDist, excludeRivalIdx = -1, includePlayer = false, pDist = pDist, pLat = pLat)
                if (!approachingOrInTurn && leadGap > 14.0) {
                    // Pure straight & > 14 m back: sit directly in the car ahead's slipstream wake!
                    playerPassSide = 0
                    if (leadGap <= 52.0 && abs(leadCar.centerLat - lineLat) < 2.3) {
                        val draftBlend = ((52.0 - leadGap) / 14.0).coerceIn(0.0, 1.0)
                        desiredOffset = (leadCar.centerLat - lineLat) * 0.88 * draftBlend
                    }
                } else if (leadGap <= (if (approachingOrInTurn) 28.0 else 14.0) && !twoWide) {
                    // Approaching/inside a turn within 28 m (or < 14 m on a straight): position on the
                    // INSIDE dive line or OUTSIDE sweep arc rather than sitting blind behind their gearbox!
                    val insideDir = if (abs(kTurn) > 0.0015) (if (kTurn > 0.0) 1 else -1)
                    else (if (leadCar.centerLat >= 0.0) -1 else 1)

                    val candIn = leadCar.centerLat + insideDir * PASS_LANE_OFFSET_M
                    val candOut = leadCar.centerLat - insideDir * PASS_LANE_OFFSET_M
                    val checkMax = min(leadGap + 5.5, 19.5)
                    val inClear = isPassingLaneClear(pDist, candIn, maxLat, -1, false, pDist, pLat, minGap = -5.4, maxGap = checkMax)
                    val outClear = isPassingLaneClear(pDist, candOut, maxLat, -1, false, pDist, pLat, minGap = -5.4, maxGap = checkMax)

                    val chosenSide = when {
                        // Hold committed inside/outside line through the corner once established
                        playerPassSide == insideDir && inClear -> insideDir
                        playerPassSide == -insideDir && outClear -> -insideDir
                        inClear && outClear -> {
                            val insideRoom = maxLat - insideDir * leadCar.centerLat
                            val outsideRoom = maxLat + insideDir * leadCar.centerLat
                            val alreadyOutsideBias = if ((pLat - leadCar.centerLat) * (-insideDir) > 1.15) 1.35 else 0.0
                            val brakingDiveBonus = if (profAhead < profNow - 4.0 && insideRoom >= 2.75) 0.95 else 0.25
                            val tightInsidePenalty = if (insideRoom < 2.80) 1.40 else 0.0
                            val scoreIn = insideRoom * 0.45 + brakingDiveBonus - tightInsidePenalty
                            val scoreOut = outsideRoom * 0.45 + alreadyOutsideBias
                            if (scoreIn >= scoreOut) insideDir else -insideDir
                        }
                        inClear -> insideDir
                        outClear -> -insideDir
                        else -> 0
                    }
                    playerPassSide = chosenSide
                    if (chosenSide != 0) {
                        val passCenter = (leadCar.centerLat + chosenSide * PASS_LANE_OFFSET_M).coerceIn(-maxLat, maxLat)
                        val horizon = if (approachingOrInTurn) 28.5 else 14.5
                        val blend = ((horizon - leadGap) / (if (approachingOrInTurn) 7.5 else 4.5)).coerceIn(0.0, 1.0)
                        desiredOffset = (passCenter - lineLat) * blend
                    }
                } else {
                    playerPassSide = 0
                }
            } else if (evasiveFrac <= 0.0) {
                playerPassSide = 0
            }
        }

        sim.evasiveUrgency = evasiveFrac
        val slewRate = if (evasiveFrac > 0.0) (4.5 + 8.5 * evasiveFrac) else 4.2
        val maxSlew = slewRate * dt
        sim.targetLatOffset += (desiredOffset - sim.targetLatOffset).coerceIn(-maxSlew, maxSlew)
    }

    private fun stepLiveRivals(dt: Double) {
        if (liveRivals.isEmpty()) return
        val g = track.geom
        val totalLen = g.totalLen
        val maxLat = g.halfWidth - 1.15
        val pDist = laps.size * totalLen + sim.s
        val pLat = sim.centerLateral()
        val pV = sim.v
        val pAcc = sim.accelValue
        val pActive = !crashed && phase == Phase.RUNNING
        val raceTimeAfter = elapsed + dt

        // Sort rival indices front-to-back (descending totalDist) so trailing cars react cleanly
        // to the exact lanes & speeds of cars ahead — preventing 3/4-wide bunching!
        val nRivals = liveRivals.size
        for (k in 0 until nRivals) rivalOrder[k] = k
        for (a in 1 until nRivals) {
            val key = rivalOrder[a]
            val keyDist = liveRivals[key].totalDist
            var b = a - 1
            while (b >= 0 && liveRivals[rivalOrder[b]].totalDist < keyDist) {
                rivalOrder[b + 1] = rivalOrder[b]
                b--
            }
            rivalOrder[b + 1] = key
        }

        for (ord in 0 until nRivals) {
            val i = rivalOrder[ord]
            val r = liveRivals[i]
            r.prevTotalDist = r.totalDist
            r.prevCenterLat = r.centerLat
            r.prevHeading = r.heading

            if (r.retired) {
                r.v = 0.0
                r.lastAcc = 0.0
                r.steer = 0.0
                continue
            }
            if (r.v < 0.1 && raceTimeAfter < r.reactionDelay) {
                continue
            }

            val pullingOff = r.ai.dnf && r.totalDist >= r.dnfStopDist - 42.0
            val travel = (r.totalDist - r.gridLongOff).coerceAtLeast(0.0)
            val m = (travel / 75.0).coerceIn(0.0, 1.0)
            val mSmooth = m * m * (3.0 - 2.0 * m)
            val lineLat = g.lineOffAt(r.s)
            val kHere = g.lineCurvAt(r.s)
            val absK = abs(kHere)
            val kAhead = g.lineCurvAt(r.s + 0.55 * r.v)
            val df = track.downforce
            val rCleanTop = r.perf.effectiveTopSpeed(df)
            val baseTarget = if (r.finished) rCleanTop * 0.78 else g.interp(r.profile, r.s)
            val inCornerZone = absK > 0.0040 || abs(kAhead) > 0.0052 || baseTarget < rCleanTop - 7.5

            // ---- 1. Real-F1 lateral lane selection (single-file trains & max 2-wide overtaking!) --
            var targetLat = r.gridSideLat * (1.0 - mSmooth) + lineLat * mSmooth
            var hasClearPassLane = false
            var inLaneLeadGap = Double.MAX_VALUE
            var inLaneLeadV = Double.MAX_VALUE
            var inLaneLeadAcc = 0.0
            var forceYieldBehindTwoWide = false

            if (pullingOff) {
                val pullFrac = ((r.totalDist - (r.dnfStopDist - 42.0)) / 42.0).coerceIn(0.0, 1.0)
                val parkSide = if (lineLat >= 0.0) 1.0 else -1.0
                val parkLat = parkSide * (g.halfWidth + 2.35)
                targetLat += (parkLat - targetLat) * (pullFrac * pullFrac * (3.0 - 2.0 * pullFrac))
                r.passSide = 0
            } else if (travel > 12.0) {
                // Check if two cars strictly ahead of r (by >= 0.25 m, within 20 m) are ALREADY 2-wide:
                // if so, a 3rd trailing car MUST yield & tuck behind rather than forming 3-wide or 4-wide!
                var nStrictlyAhead = 0
                val aheadD = DoubleArray(8)
                val aheadL = DoubleArray(8)
                val aheadV = DoubleArray(8)
                val aheadA = DoubleArray(8)
                if (pActive && pDist - r.totalDist in 0.25..20.5) {
                    aheadD[0] = pDist; aheadL[0] = pLat; aheadV[0] = pV; aheadA[0] = pAcc; nStrictlyAhead = 1
                }
                for (j in 0 until nRivals) {
                    if (j == i || nStrictlyAhead >= 8) continue
                    val o = liveRivals[j]
                    if (o.retired) continue
                    val gAhead = o.totalDist - r.totalDist
                    if (gAhead in 0.25..20.5) {
                        aheadD[nStrictlyAhead] = o.totalDist
                        aheadL[nStrictlyAhead] = o.centerLat
                        aheadV[nStrictlyAhead] = o.v
                        aheadA[nStrictlyAhead] = o.lastAcc
                        nStrictlyAhead++
                    }
                }
                var twoWideStrictlyAhead = false
                var wallMinGap = Double.MAX_VALUE
                var wallMinV = Double.MAX_VALUE
                var wallMinAcc = 0.0
                for (a in 0 until nStrictlyAhead) {
                    for (b in a + 1 until nStrictlyAhead) {
                        if (abs(aheadD[a] - aheadD[b]) < 8.5 && abs(aheadL[a] - aheadL[b]) > 1.55) {
                            twoWideStrictlyAhead = true
                            val gPair = min(aheadD[a], aheadD[b]) - r.totalDist
                            if (gPair < wallMinGap) {
                                wallMinGap = gPair
                                wallMinV = min(aheadV[a], aheadV[b])
                                wallMinAcc = min(aheadA[a], aheadA[b])
                            }
                        }
                    }
                }

                // (a) Check if ALREADY side-by-side (-4.8..5.0 m) with another car (and NOT 3rd car behind a 2-wide pair!)
                var sideOtherLat = Double.NaN
                var sideBestGap = Double.MAX_VALUE
                if (!twoWideStrictlyAhead) {
                    fun checkAlongside(oDist: Double, oLat: Double) {
                        val gap = oDist - r.totalDist
                        if (gap in -4.8..5.0 && abs(oLat - r.centerLat) < 3.6 && abs(gap) < sideBestGap) {
                            sideBestGap = abs(gap)
                            sideOtherLat = oLat
                        }
                    }
                    if (pActive) checkAlongside(pDist, pLat)
                    for (j in 0 until nRivals) {
                        if (j == i) continue
                        val o = liveRivals[j]
                        if (!o.retired) checkAlongside(o.totalDist, o.centerLat)
                    }
                } else {
                    forceYieldBehindTwoWide = true
                }

                val twoWideAhead = twoWideStrictlyAhead || hasTwoWideAhead(r.totalDist, i, pActive, pDist, pLat)

                if (!sideOtherLat.isNaN()) {
                    val side = when {
                        r.passSide != 0 && (r.centerLat - sideOtherLat) * r.passSide > -0.3 -> r.passSide
                        abs(r.centerLat - sideOtherLat) > 0.20 -> if (r.centerLat > sideOtherLat) 1 else -1
                        else -> if (r.gridPos % 2 == 1) -1 else 1
                    }
                    r.passSide = side
                    targetLat = (sideOtherLat + side * PASS_LANE_OFFSET_M).coerceIn(-maxLat, maxLat)
                    hasClearPassLane = true
                } else {
                    // (b) Find nearest car ahead blocking our racing line within 18 m
                    var blockerGap = Double.MAX_VALUE
                    var blockerLat = 0.0
                    var blockerV = 0.0
                    var hasBlocker = false

                    fun considerAhead(oDist: Double, oLat: Double, oV: Double) {
                        val gap = oDist - r.totalDist
                        if (gap in 0.0..28.0) {
                            if (gap <= 16.5 && (abs(oLat - lineLat) < 2.25 || abs(oLat - r.centerLat) < 2.15) && gap < blockerGap) {
                                blockerGap = gap
                                blockerLat = oLat
                                blockerV = oV
                                hasBlocker = true
                            }
                        }
                    }
                    if (pActive) considerAhead(pDist, pLat, pV)
                    for (j in 0 until nRivals) {
                        if (j == i) continue
                        val o = liveRivals[j]
                        if (!o.retired) considerAhead(o.totalDist, o.centerLat, o.v)
                    }

                    val minSpeedAdv = if (inCornerZone) 2.2 else 0.45
                    val canAttemptPass = hasBlocker && !twoWideAhead &&
                            (r.v > blockerV + minSpeedAdv || (r.passSide != 0 && blockerGap < 12.5)) &&
                            (!inCornerZone || blockerGap < 10.5) && absK < 0.0082

                    if (canAttemptPass) {
                        val preferred = when {
                            r.passSide != 0 -> r.passSide
                            abs(kAhead) > 0.0020 -> if (kAhead > 0.0) 1 else -1
                            blockerLat > 0.45 -> -1
                            blockerLat < -0.45 -> 1
                            else -> if (r.gridPos % 2 == 1) -1 else 1
                        }
                        val cand1 = blockerLat + preferred * PASS_LANE_OFFSET_M
                        val cand2 = blockerLat - preferred * PASS_LANE_OFFSET_M
                        val chosen = when {
                            isPassingLaneClear(r.totalDist, cand1, maxLat, i, pActive, pDist, pLat) -> preferred
                            isPassingLaneClear(r.totalDist, cand2, maxLat, i, pActive, pDist, pLat) -> -preferred
                            else -> 0
                        }
                        r.passSide = chosen
                        if (chosen != 0) {
                            val passLane = (blockerLat + chosen * PASS_LANE_OFFSET_M).coerceIn(-maxLat, maxLat)
                            val env = ((16.8 - blockerGap) / 5.8).coerceIn(0.0, 1.0)
                            val envSmooth = env * env * (3.0 - 2.0 * env)
                            targetLat += (passLane - targetLat) * envSmooth
                            hasClearPassLane = abs(r.centerLat - blockerLat) >= 1.95
                        }
                    } else {
                        r.passSide = 0
                        // Tuck smoothly into slipstream / single-file queue behind the car ahead on straights
                        if (hasBlocker && !inCornerZone && !twoWideAhead && blockerGap > 7.5) {
                            targetLat += (blockerLat - targetLat) * 0.65
                        }
                    }
                }

                // Re-evaluate nearest car directly in front of our committed lane for kinematic spacing
                inLaneLeadGap = Double.MAX_VALUE
                inLaneLeadV = Double.MAX_VALUE
                inLaneLeadAcc = 0.0
                if (forceYieldBehindTwoWide && wallMinGap < Double.MAX_VALUE) {
                    inLaneLeadGap = wallMinGap
                    inLaneLeadV = wallMinV
                    inLaneLeadAcc = wallMinAcc
                }
                fun checkCommittedLane(oDist: Double, oLat: Double, oV: Double, oAcc: Double) {
                    val gap = oDist - r.totalDist
                    val blocksChosenPath = if (r.passSide != 0 && !forceYieldBehindTwoWide) {
                        abs(oLat - targetLat) < 1.88 || (gap < 6.2 && abs(oLat - r.centerLat) < 1.85)
                    } else {
                        abs(oLat - r.centerLat) < 1.98 || abs(oLat - targetLat) < 1.92
                    }
                    if (gap in 0.1..28.0 && blocksChosenPath && gap < inLaneLeadGap) {
                        inLaneLeadGap = gap
                        inLaneLeadV = oV
                        inLaneLeadAcc = oAcc
                    }
                }
                if (pActive) checkCommittedLane(pDist, pLat, pV, pAcc)
                for (j in 0 until nRivals) {
                    if (j == i) continue
                    val o = liveRivals[j]
                    if (!o.retired) checkCommittedLane(o.totalDist, o.centerLat, o.v, o.lastAcc)
                }
            }

            // Off-line dirty-air / marbles cornering penalty when compromised off the ideal line
            val offLineDist = abs(r.centerLat - lineLat)
            val cornerCompromise = if (inCornerZone && offLineDist > 1.25 && !pullingOff) {
                1.0 - (0.032 * ((offLineDist - 1.25) / 1.5).coerceIn(0.0, 1.0))
            } else 1.0

            val tow = if (pullingOff || r.finished) 0.0 else r.slipstream.coerceIn(0.0, 1.0)
            val effTop = rCleanTop * (1.0 + 0.058 * tow)
            val onStraight = absK < 0.0028 && baseTarget >= rCleanTop - 0.35 && !r.finished
            val targetV = when {
                pullingOff -> 8.0
                onStraight -> effTop
                else -> baseTarget * cornerCompromise
            }

            val ctrl = when {
                pullingOff -> -0.45
                onStraight && r.v < effTop -> 1.0
                else -> ReferenceDriver.controlTarget(track, targetV, r.s, r.v, r.perf)
            }
            val throttle = ctrl.coerceIn(0.0, 1.0)
            val brake = (-ctrl).coerceIn(0.0, 1.0)

            var acc = 0.0
            if (throttle > 0.0 && r.v < effTop) {
                acc += throttle * r.perf.accelAt(r.v, df)
            }
            if (brake > 0.0) {
                acc -= brake * r.perf.brakeAt(r.v, df)
            }
            acc -= r.perf.dragAt(r.v, df) * (1.0 - 0.30 * tow)
            acc -= (1.0 - throttle) * r.perf.engineBrakeAt(r.v)

            // ---- 2. Exact two-body kinematic F1 following (a_trail <= a_lead - closing^2 / 2*cushion):
            //         zero false braking on straights, instant smooth brake-matching in braking zones! --
            val followRange = if (inCornerZone || forceYieldBehindTwoWide) 28.0 else 17.5
            if (!pullingOff && travel > 10.0 && (!hasClearPassLane || forceYieldBehindTwoWide) && inLaneLeadGap < followRange) {
                val maxBrakeDecel = r.perf.brakeAt(r.v) + r.perf.dragAt(r.v)
                val targetGap = if (forceYieldBehindTwoWide) 7.2 else 6.4
                val closing = r.v - inLaneLeadV
                // Smoothly match lead car's braking deceleration when following within 22 m
                val leadBrkMatch = if (inLaneLeadAcc < -1.0) {
                    val prox = ((22.0 - inLaneLeadGap) / 11.0).coerceIn(0.0, 1.0)
                    inLaneLeadAcc * prox
                } else 0.0
                val kinDecel = if (closing > 0.05) {
                    val cushion = (inLaneLeadGap - targetGap).coerceAtLeast(0.40)
                    (closing * closing) / (2.0 * cushion)
                } else 0.0
                if (leadBrkMatch < -0.5 || kinDecel > 0.6) {
                    val followAcc = leadBrkMatch - kinDecel * 1.15
                    acc = min(acc, followAcc).coerceAtLeast(-maxBrakeDecel)
                }
                if (inLaneLeadGap < targetGap + 0.6) {
                    val gapErr = (targetGap + 0.6) - inLaneLeadGap
                    val trim = gapErr * 5.0 + closing.coerceAtLeast(-1.0) * 3.5
                    if (trim > 0.0) {
                        acc = min(acc, leadBrkMatch + 0.4 - trim).coerceAtLeast(-maxBrakeDecel)
                    }
                }
            }

            val hardCap = if (tow > 0.005 || r.v > rCleanTop) rCleanTop * 1.068 else rCleanTop
            val vNext = (r.v + acc * dt).coerceIn(0.0, hardCap)
            r.lastAcc = (vNext - r.v) / dt
            val dsStep = 0.5 * (r.v + vNext) * dt
            r.v = vNext
            r.totalDist += dsStep

            if (r.ai.dnf && r.totalDist >= r.dnfStopDist) {
                r.totalDist = r.dnfStopDist
                r.v = 0.0
                r.retired = true
            }

            r.s = ((r.totalDist % totalLen) + totalLen) % totalLen

            // Record exact finish-line crossings on Laps 1..totalLaps
            val targetCrossDist = (r.lapsCompleted + 1) * totalLen
            if (!r.retired && r.lapsCompleted < totalLaps && r.totalDist >= targetCrossDist) {
                val overM = r.totalDist - targetCrossDist
                val tCross = (raceTimeAfter - overM / max(r.v, 5.0)).coerceAtLeast(r.lastCrossTime + 10.0)
                r.recordedLaps.add(tCross - r.lastCrossTime)
                r.lastCrossTime = tCross
                r.lapsCompleted++
                if (r.lapsCompleted >= totalLaps) {
                    r.finished = true
                }
            }

            val maxLatSpeed = (1.3 + 0.082 * r.v).coerceAtMost(4.1)
            val desiredLatVel = ((targetLat - r.centerLat) * 4.6).coerceIn(-maxLatSpeed, maxLatSpeed)
            r.latVel += (desiredLatVel - r.latVel) * min(1.0, dt * 11.5)
            r.centerLat += r.latVel * dt
            if (!pullingOff && !r.retired) {
                r.centerLat = r.centerLat.coerceIn(-maxLat, maxLat)
            }

            val roadH = g.headingAt(r.s)
            val lineH = g.lineHeadingAt(r.s)
            var dh = lineH - roadH
            while (dh > Math.PI) dh -= 2.0 * Math.PI
            while (dh < -Math.PI) dh += 2.0 * Math.PI
            val laneAngle = if (r.v > 4.0) atan2(r.latVel, max(r.v, 8.0)).coerceIn(-0.16, 0.16) else 0.0
            r.heading = roadH + dh * mSmooth + laneAngle
            r.steer = if (r.v < 2.0) 0.0 else atan(CarSim.WHEELBASE * kHere).coerceIn(-0.42, 0.42)
        }
    }

    /**
     * Physical car-to-car contact & crash resolution across all 22 cars (4.75 m x 1.90 m chassis):
     * - Heavy collisions (high closing speed rear-end / divebomb / T-bone) cause terminal race crashes (DNF).
     * - Wheel-to-wheel rubs & light taps apply rigid-body separation, momentum transfer, speed scrub, and rumble.
     * - Pairwise rival separation guarantees cars never sit on top of each other.
     */
    private fun resolveCarCollisions(dt: Double) {
        if (mode != SessionMode.RACE || liveRivals.isEmpty() || !started || elapsed < 0.25) return
        if (playerContactCooldown > 0.0) playerContactCooldown = (playerContactCooldown - dt).coerceAtLeast(0.0)
        if (rivalCrashToastCooldown > 0.0) rivalCrashToastCooldown = (rivalCrashToastCooldown - dt).coerceAtLeast(0.0)

        val g = track.geom
        val totalLen = g.totalLen
        val maxLat = g.halfWidth - 1.05
        var pDist = laps.size * totalLen + sim.s
        var pLat = sim.centerLateral()

        // 1. Player <-> Rival contact & crash physics
        if (!crashed && phase == Phase.RUNNING) {
            for (r in liveRivals) {
                // Mechanical retirees parked off-track in runoff are clear; cars on-track can be hit!
                if (r.retired && !r.crashedOut && abs(r.centerLat) > g.halfWidth + 1.4) continue
                val dLong = r.totalDist - pDist
                val dLat = r.centerLat - pLat
                if (abs(dLong) >= CAR_HITBOX_LONG_M || abs(dLat) >= CAR_HITBOX_LAT_M) continue

                val longClosing = if (dLong >= 0.0) (sim.v - r.v) else (r.v - sim.v)
                val pLatVelWorld = sim.v * sin(sim.gamma)
                val latClosing = if (dLat >= 0.0) (pLatVelWorld - r.latVel) else (r.latVel - pLatVelWorld)
                val impactSpeed = max(longClosing, 0.0) + 0.85 * max(latClosing, 0.0)
                val deepOverlap = abs(dLong) < 3.05 && abs(dLat) < 1.22 && impactSpeed >= 14.5

                if (impactSpeed >= PLAYER_CRASH_CLOSING_MPS || deepOverlap) {
                    crashed = true
                    val billM = recordCrashDamage()
                    if (impactSpeed >= RIVAL_TAKEOUT_CLOSING_MPS) {
                        r.retired = true
                        r.crashedOut = true
                        r.v = 0.0
                    }
                    val c = g.activeOrRecentCorner(sim.s)
                    val where = if (c != null) " at T${c.num}" else ""
                    voidHeadline = "Collided with ${r.code}$where"
                    voidReason = "Heavy car-to-car contact broke the suspension and ended your race."
                    events.add(SessionEvent(EventKind.CRASH, "Collided with ${r.code} (-\$${"%.2f".format(billM)}M repairs)"))
                    phase = Phase.FINISHED
                    events.add(SessionEvent(EventKind.FINISH, "DNF"))
                    return
                }

                // Wheel-to-wheel rub or light nose-to-diffuser tap: smooth spring-damper pushback + speed scrub
                val penLong = (CAR_HITBOX_LONG_M - abs(dLong)) / CAR_HITBOX_LONG_M
                val penLat = (CAR_HITBOX_LAT_M - abs(dLat)) / CAR_HITBOX_LAT_M
                if (penLat <= penLong) {
                    val pushDir = if (abs(dLat) > 0.02) sign(dLat) else (if (pLat <= 0.0) 1.0 else -1.0)
                    val sep = min((CAR_HITBOX_LAT_M + 0.06 - abs(dLat)).coerceAtLeast(0.0), 8.5 * dt)
                    sim.lat -= 0.45 * sep * pushDir
                    if (!r.retired) {
                        r.centerLat = (r.centerLat + 0.55 * sep * pushDir).coerceIn(-maxLat, maxLat)
                        r.latVel += pushDir * (14.0 * dt)
                        r.v = (r.v - 8.0 * dt).coerceAtLeast(0.0)
                    }
                    sim.yawVel = (sim.yawVel - pushDir * (4.5 * dt)).coerceIn(-4.0, 4.0)
                    sim.v = (sim.v - 12.0 * dt).coerceAtLeast(0.0)
                } else {
                    if (dLong >= 0.0) {
                        // Player tapped rival from behind: smooth elastic bumper transfer
                        val backOff = min((CAR_HITBOX_LONG_M + 0.08 - dLong).coerceAtLeast(0.0), 12.0 * dt)
                        sim.s = ((sim.s - backOff * 0.65) % totalLen + totalLen) % totalLen
                        if (!r.retired) {
                            r.totalDist += backOff * 0.35
                            r.s = ((r.totalDist % totalLen) + totalLen) % totalLen
                            r.v = (r.v + 12.0 * dt).coerceAtMost(r.perf.topSpeed * 1.05)
                        }
                        if (sim.v > r.v - 0.6) {
                            sim.v = (sim.v - max(sim.v - r.v + 0.8, 1.5) * min(1.0, dt * 18.0)).coerceAtLeast(0.0)
                        }
                    } else {
                        // Rival tapped player from behind: smooth monotonic deceleration
                        val backOff = min((CAR_HITBOX_LONG_M + 0.08 - (-dLong)).coerceAtLeast(0.0), 12.0 * dt)
                        if (!r.retired) {
                            val rStep = (r.totalDist - r.prevTotalDist).coerceAtLeast(0.0)
                            val appliedBack = min(backOff * 0.75, rStep * 0.55)
                            r.totalDist -= appliedBack
                            r.s = ((r.totalDist % totalLen) + totalLen) % totalLen
                            if (r.v > sim.v - 0.6) {
                                r.v = (r.v - max(r.v - sim.v + 0.8, 1.5) * min(1.0, dt * 18.0)).coerceAtLeast(0.0)
                            }
                        }
                        sim.v = (sim.v + 8.0 * dt).coerceAtMost(perf.topSpeed * 1.05)
                    }
                }
                pDist = laps.size * totalLen + sim.s
                pLat = sim.centerLateral()
                sim.contactRumble = 0.85f
                if (playerContactCooldown <= 0.0) {
                    playerContactCooldown = 1.1
                    events.add(SessionEvent(EventKind.CONTACT, "Contact with ${r.code}!"))
                }
            }
        }

        // 2. Rival <-> Rival collision & strict non-overlap pass (re-sorted on post-step totalDist)
        val nRivals = liveRivals.size
        for (k in 0 until nRivals) rivalOrder[k] = k
        for (x in 1 until nRivals) {
            val key = rivalOrder[x]
            val keyD = liveRivals[key].totalDist
            var y = x - 1
            while (y >= 0 && liveRivals[rivalOrder[y]].totalDist < keyD) {
                rivalOrder[y + 1] = rivalOrder[y]
                y--
            }
            rivalOrder[y + 1] = key
        }
        for (a in 0 until nRivals) {
            val rLead = liveRivals[rivalOrder[a]]
            if (rLead.retired && !rLead.crashedOut) continue
            for (b in a + 1 until nRivals) {
                val rTrail = liveRivals[rivalOrder[b]]
                if (rTrail.retired) continue
                val dLong = rLead.totalDist - rTrail.totalDist
                if (dLong > CAR_HITBOX_LONG_M + 0.5) break
                val dLat = rLead.centerLat - rTrail.centerLat
                if (abs(dLong) >= CAR_HITBOX_LONG_M || abs(dLat) >= CAR_HITBOX_LAT_M) continue

                val longClosing = rTrail.v - rLead.v
                val latClosing = if (dLat >= 0.0) (rTrail.latVel - rLead.latVel) else (rLead.latVel - rTrail.latVel)
                val impactSpeed = max(longClosing, 0.0) + 0.80 * max(latClosing, 0.0)

                if (impactSpeed >= RIVAL_RIVAL_CRASH_MPS) {
                    val parkSide = if (rTrail.centerLat >= 0.0) 1.0 else -1.0
                    rTrail.retired = true; rTrail.crashedOut = true; rTrail.v = 0.0
                    rTrail.centerLat = (parkSide * (g.halfWidth + 1.8))
                    if (!rLead.retired) {
                        rLead.retired = true; rLead.crashedOut = true; rLead.v = 0.0
                        rLead.centerLat = (-parkSide * (g.halfWidth + 1.8))
                    }
                    if (rivalCrashToastCooldown <= 0.0) {
                        rivalCrashToastCooldown = 3.0
                        events.add(SessionEvent(EventKind.CRASH, "${rLead.code} & ${rTrail.code} crashed!"))
                    }
                    continue
                }

                val penLong = (CAR_HITBOX_LONG_M - abs(dLong)) / CAR_HITBOX_LONG_M
                val penLat = (CAR_HITBOX_LAT_M - abs(dLat)) / CAR_HITBOX_LAT_M
                if (penLat <= penLong) {
                    val pushDir = if (abs(dLat) > 0.02) sign(dLat) else (if (rTrail.gridPos % 2 == 0) 1.0 else -1.0)
                    val sep = (CAR_HITBOX_LAT_M + 0.08 - abs(dLat)).coerceAtLeast(0.0)
                    if (!rLead.retired) {
                        rLead.centerLat = (rLead.centerLat + 0.50 * sep * pushDir).coerceIn(-maxLat, maxLat)
                        rTrail.centerLat = (rTrail.centerLat - 0.50 * sep * pushDir).coerceIn(-maxLat, maxLat)
                    } else {
                        rTrail.centerLat = (rTrail.centerLat - sep * pushDir).coerceIn(-maxLat, maxLat)
                    }
                } else {
                    val overlap = (CAR_HITBOX_LONG_M + 0.10 - dLong).coerceAtLeast(0.0)
                    val trailStep = (rTrail.totalDist - rTrail.prevTotalDist).coerceAtLeast(0.0)
                    val maxBack = (trailStep * 0.65).coerceAtLeast(0.0)
                    val backApplied = min(overlap, maxBack)
                    rTrail.totalDist -= backApplied
                    rTrail.s = ((rTrail.totalDist % totalLen) + totalLen) % totalLen
                    val rem = overlap - backApplied
                    if (rem > 0.0 && !rLead.retired) {
                        rLead.totalDist += rem
                        rLead.s = ((rLead.totalDist % totalLen) + totalLen) % totalLen
                    }
                    rTrail.v = min(rTrail.v, (rLead.v - 0.6).coerceAtLeast(0.0))
                }
            }
        }
    }

    /** Frame-interpolated rival poses locked to the exact same [alpha] as the player's viewS/viewLat. */
    fun interpolatedRivalPoses(alpha: Double): List<RivalTrackPose> {
        if (liveRivals.isEmpty()) return emptyList()
        val g = track.geom
        val totalLen = g.totalLen
        val a = alpha.coerceIn(0.0, 1.0)
        val out = ArrayList<RivalTrackPose>(liveRivals.size)
        for (r in liveRivals) {
            val dInterp = r.prevTotalDist + (r.totalDist - r.prevTotalDist) * a
            val sInterp = ((dInterp % totalLen) + totalLen) % totalLen
            val latInterp = r.prevCenterLat + (r.centerLat - r.prevCenterLat) * a
            var dHead = r.heading - r.prevHeading
            while (dHead > Math.PI) dHead -= 2.0 * Math.PI
            while (dHead < -Math.PI) dHead += 2.0 * Math.PI
            val headInterp = r.prevHeading + dHead * a
            val (wx, wy) = g.centerPoint(sInterp, latInterp)
            out.add(
                RivalTrackPose(
                    driverId = r.ai.driverId,
                    code = r.code,
                    teamId = r.teamId,
                    gridPos = r.gridPos,
                    totalDist = dInterp,
                    s = sInterp,
                    centerLat = latInterp,
                    worldX = wx,
                    worldY = wy,
                    heading = headInterp,
                    steer = r.steer,
                    retired = r.retired,
                    finished = r.finished
                )
            )
        }
        return out
    }

    /**
     * Final [RaceAi] list incorporating actual on-track slipstream battles & lap crossings so
     * [ResultScreen] matches who physically beat whom across the chequered flag!
     */
    fun resolvedRaceOpponents(fallback: List<RaceAi> = raceOpponents): List<RaceAi> {
        if (liveRivals.isEmpty()) return fallback
        val totalLen = track.geom.totalLen
        val refSec = if (track.refLapSec > 0.0) track.refLapSec else track.def.targetPoleSec
        return liveRivals.map { r ->
            if (r.ai.dnf || r.crashedOut) {
                RaceAi(r.ai.driverId, r.recordedLaps.toList(), dnf = true)
            } else if (r.recordedLaps.size >= totalLaps) {
                RaceAi(r.ai.driverId, r.recordedLaps.take(totalLaps), dnf = false)
            } else {
                val lapsOut = ArrayList<Double>(r.recordedLaps)
                val baseLap = if (r.ai.lapTimes.size >= 2) r.ai.lapTimes.drop(1).average() else (refSec + 0.5)
                // Estimate current in-progress lap from exact remaining distance on track at finish
                val nextCross = (lapsOut.size + 1) * totalLen
                val remDist = (nextCross - r.totalDist).coerceAtLeast(0.0)
                val avgLapSpeed = (totalLen / baseLap).coerceAtLeast(35.0)
                val effSpeed = if (remDist < 320.0) max(r.v, avgLapSpeed * 0.75) else avgLapSpeed
                val currentLapTime = ((elapsed - r.lastCrossTime) + remDist / effSpeed).coerceAtLeast(baseLap * 0.85)
                lapsOut.add(currentLapTime)
                while (lapsOut.size < totalLaps) {
                    val idx = lapsOut.size
                    lapsOut.add(r.ai.lapTimes.getOrElse(idx) { baseLap + 0.04 * idx })
                }
                RaceAi(r.ai.driverId, lapsOut, dnf = false)
            }
        }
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

    private fun recordCrashDamage(): Double {
        // FIA operational cost cap covers chassis, wings, floor/diffuser, suspension & gearbox repairs
        // (Power Units sit under the separate PU cap): ~$0.45M low-speed brush up to ~$1.65M heavy shunt
        val impactFrac = (sim.v / perf.topSpeed).coerceIn(0.0, 1.0)
        val billM = ((0.45 + 1.20 * impactFrac * impactFrac) * 20.0).roundToInt() / 20.0
        totalCrashes++
        crashDamageCostM = ((crashDamageCostM + billM) * 100.0).roundToInt() / 100.0
        return billM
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
        updateAllSlipstreams()
        updatePlayerOvertakeLane(dt)
        sim.step(inp, dt)
        stepLiveRivals(dt)
        resolveCarCollisions(dt)
        if (crashed && phase == Phase.FINISHED) return
        elapsed += dt
        lapClock += dt
        val sp = sim.v * 3.6
        if (sp > lapTopSpeed) lapTopSpeed = sp

        if (mode != SessionMode.RACE && !sim.lapCrossed) {
            val totalLen = track.geom.totalLen
            var ds = sim.s - recPrevS
            if (ds < -totalLen * 0.5) ds += totalLen
            if (ds > totalLen * 0.5) ds -= totalLen
            recUnwrappedCursor = (recUnwrappedCursor + ds).coerceIn(recUnwrappedCursor, totalLen - 0.01)
            recPrevS = sim.s
            if (recCount == 0 || lapClock - recLastSampleClock >= 0.04) {
                appendGhostSample(lapClock, recUnwrappedCursor, sim.lat, sim.noseHeading())
            }
        }

        // If a hot-lap spin is already underway in Practice or Qualifying, let the visual spin
        // play out for ~1.05 s (or until speed scrubs below ~43 kph, just like LapRatSample at 1:06.8)
        // before freezing onto the "Spun at T#" diagnostic card.
        if (hotLapSpinTimer >= 0.0) {
            hotLapSpinTimer += dt
            if (hotLapSpinTimer >= 1.05 || sim.v < 12.0 || sim.pendingCrash) {
                if (sim.pendingCrash) {
                    crashed = true
                    recordCrashDamage()
                }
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
                    if (sim.pendingCrash) {
                        crashed = true
                        recordCrashDamage()
                    }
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
            val billM = recordCrashDamage()
            events.add(SessionEvent(EventKind.CRASH, "Crash! Into the wall (-\$${"%.2f".format(billM)}M repairs)"))
            val c = track.geom.activeOrRecentCorner(sim.s)
            val head = if (c != null) "Crashed at T${c.num}" else "Crashed into the barrier"
            when (mode) {
                SessionMode.QUALIFYING -> {
                    finishQualifyingAttempt(void = true, headline = head, voidText = "You hit the barrier. This attempt will not set a time.")
                }
                SessionMode.PRACTICE -> {
                    failPracticeLap(headline = head, detail = "You hit the barrier. This lap will not set a time.")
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
    }

    private fun onLapCompleted() {
        val raw = lapClock
        val rec = LapRecord(
            time = raw, rawTime = raw, penalty = 0.0,
            topSpeedKmh = lapTopSpeed, lockups = lapLockups, offTracks = lapOffs,
            valid = !crashed
        )
        if (mode != SessionMode.RACE && !crashed) {
            previousLapGhost = finalizeGhostLap(raw)
        }
        laps.add(rec)
        lastLap = rec
        events.add(SessionEvent(EventKind.LAP, formatLap(rec.time)))
        lapClock = 0.0
        lapTopSpeed = 0.0
        lapLockups = 0
        lapOffs = 0
        resetSpinTracker()
        resetLapGhostRecorder(seedStartSample = true)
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
                attemptIndex++
                if (attemptIndex >= totalLaps || laps.size >= totalLaps) {
                    phase = Phase.FINISHED
                    events.add(SessionEvent(EventKind.FINISH, "Practice complete"))
                }
            }
        }
    }

    private fun failPracticeLap(headline: String, detail: String) {
        voidHeadline = headline
        voidReason = detail
        resetLapGhostRecorder(seedStartSample = false)
        if (attemptIndex + 1 >= totalLaps) {
            attemptIndex = totalLaps
            phase = Phase.FINISHED
            events.add(SessionEvent(EventKind.FINISH, "Practice complete"))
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
        /** Wheel-to-wheel passing lane separation (m): 1.90 m F1 width + 0.75 m racing room. */
        const val PASS_LANE_OFFSET_M = 2.65
        /** Physical car-to-car bounding envelope (m) for 4.75 m x 1.90 m 2026 F1 chassis. */
        const val CAR_HITBOX_LONG_M = 4.48
        const val CAR_HITBOX_LAT_M = 1.82
        /** Closing speed thresholds (m/s, ~66+ kph differential) for terminal suspension/wing-breaking crashes. */
        const val PLAYER_CRASH_CLOSING_MPS = 18.5
        const val RIVAL_TAKEOUT_CLOSING_MPS = 21.0
        const val RIVAL_RIVAL_CRASH_MPS = 19.5

        fun formatLap(t: Double): String {
            if (t < 0) return "--:--.---"
            val m = (t / 60).toInt()
            val s = t - m * 60
            return "%d:%06.3f".format(m, s)
        }

        fun formatGap(t: Double): String = String.format("+%.3f", t)

        /** Aerodynamic slipstream tow factor (0..1) behind a lead car's low-pressure wake (1.6..62 m). */
        fun wakeTow(
            trailerDist: Double,
            trailerLat: Double,
            trailerV: Double,
            leaderDist: Double,
            leaderLat: Double,
            leaderV: Double
        ): Double {
            if (trailerV < 26.0 || leaderV < 22.0) return 0.0
            val gap = leaderDist - trailerDist
            if (gap <= 1.6 || gap >= 62.0) return 0.0
            val longFactor = when {
                gap < 5.5 -> ((gap - 1.6) / 3.9).coerceIn(0.0, 1.0)
                gap <= 20.0 -> 1.0
                else -> {
                    val u = ((62.0 - gap) / 42.0).coerceIn(0.0, 1.0)
                    u * sqrt(u)
                }
            }
            val wakeHalfW = 1.75 + 0.025 * gap
            val latDiff = abs(trailerLat - leaderLat)
            val latFactor = ((wakeHalfW + 0.90 - latDiff) / 1.40).coerceIn(0.0, 1.0)
            if (latFactor <= 0.0) return 0.0
            val speedFactor = ((trailerV - 26.0) / 28.0).coerceIn(0.0, 1.0)
            return (longFactor * latFactor * speedFactor).coerceIn(0.0, 1.0)
        }
    }
}
