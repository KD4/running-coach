package com.kd4.runningcoach.service

import com.kd4.runningcoach.dto.ProfileData
import org.springframework.stereotype.Component
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Daniels-Gilbert 공식 기반 VDOT 계산 엔진.
 * - VO2(v) = -4.60 + 0.182258v + 0.000104v²  (v: m/min)
 * - %VO2max(t) = 0.8 + 0.1894393e^(-0.012778t) + 0.2989558e^(-0.1932605t)  (t: 분)
 * - VDOT = VO2 / %VO2max
 */
@Component
class VdotEngine {

    data class TrainingPaces(
        val easyFastSec: Int,   // E 페이스 빠른 쪽 (VDOT 74%) — 상한선
        val easySlowSec: Int,   // E 페이스 느린 쪽 (VDOT 62%)
        val mPaceSec: Int,      // 마라톤 등가 레이스 페이스
        val tPaceSec: Int,      // 역치 (VDOT 88%)
        val iPaceSec: Int,      // 인터벌 (VDOT 98%)
        val rPaceSec: Int,      // 레피티션 (VDOT 110%)
    )

    /** 레이스 기록 → VDOT (20~85 clamp) */
    fun vdotFromRace(distanceMeters: Double, timeSeconds: Int): Double =
        rawVdot(distanceMeters, timeSeconds / 60.0).coerceIn(MIN_VDOT, MAX_VDOT)

    /** 같은 VDOT로 해당 거리를 레이스할 때의 예상 기록(초). 이분 탐색 */
    fun equivalentRaceTimeSeconds(vdot: Double, distanceMeters: Double): Int {
        var lo = 4.0    // 분
        var hi = 720.0
        repeat(60) {
            val mid = (lo + hi) / 2
            // 시간이 짧을수록 VDOT가 높으므로, 추정 VDOT가 목표보다 높으면 시간을 늘린다
            if (rawVdot(distanceMeters, mid) > vdot) lo = mid else hi = mid
        }
        return ((lo + hi) / 2 * 60).roundToInt()
    }

    /** 등가 레이스 페이스 (초/km) */
    fun equivalentRacePaceSecPerKm(vdot: Double, distanceMeters: Double): Int {
        val t = equivalentRaceTimeSeconds(vdot, distanceMeters)
        return (t / (distanceMeters / 1000.0)).roundToInt()
    }

    /** 다니엘스 강도별 훈련 페이스 */
    fun trainingPaces(vdot: Double): TrainingPaces = TrainingPaces(
        easyFastSec = paceAtPercent(vdot, 0.74),
        easySlowSec = paceAtPercent(vdot, 0.62),
        mPaceSec = equivalentRacePaceSecPerKm(vdot, 42195.0),
        tPaceSec = paceAtPercent(vdot, 0.88),
        iPaceSec = paceAtPercent(vdot, 0.98),
        rPaceSec = paceAtPercent(vdot, 1.10),
    )

    /** 프로필의 유효 기록(최근 기록, 없으면 목표 시간)으로 VDOT 산출 */
    fun vdotForProfile(data: ProfileData): Double {
        val hasRecord = data.recentRaceEvent != null && data.recentRaceTimeSeconds != null
        val event = if (hasRecord) data.recentRaceEvent!! else data.goalEvent
        val time = if (hasRecord) data.recentRaceTimeSeconds!! else data.goalTimeSeconds
        return vdotFromRace(raceDistanceMeters(event), time)
    }

    private fun rawVdot(distanceMeters: Double, minutes: Double): Double {
        val velocity = distanceMeters / minutes  // m/min
        return vo2AtVelocity(velocity) / fractionOfVo2Max(minutes)
    }

    private fun vo2AtVelocity(v: Double): Double = -4.60 + 0.182258 * v + 0.000104 * v * v

    private fun fractionOfVo2Max(minutes: Double): Double =
        0.8 + 0.1894393 * exp(-0.012778 * minutes) + 0.2989558 * exp(-0.1932605 * minutes)

    /** vo2AtVelocity의 역함수 (근의 공식) → 속도 m/min */
    private fun velocityAtVo2(vo2: Double): Double =
        (-0.182258 + sqrt(0.182258 * 0.182258 + 4 * 0.000104 * (vo2 + 4.60))) / (2 * 0.000104)

    /** VDOT의 percent 강도에 해당하는 페이스 (초/km) */
    private fun paceAtPercent(vdot: Double, percent: Double): Int {
        val v = velocityAtVo2(vdot * percent)
        return (60_000.0 / v).roundToInt()
    }

    companion object {
        const val MIN_VDOT = 20.0
        const val MAX_VDOT = 85.0

        fun raceDistanceMeters(event: String): Double = when (event) {
            "5K" -> 5000.0
            "10K" -> 10000.0
            "HALF" -> 21097.5
            else -> 42195.0
        }
    }
}
