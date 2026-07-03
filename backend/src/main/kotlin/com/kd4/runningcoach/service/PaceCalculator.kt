package com.kd4.runningcoach.service

import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@Component
class PaceCalculator {

    enum class Level { BEGINNER, INTERMEDIATE, ADVANCED }

    data class PlanSelection(
        val totalWeeks: Int,
        val currentWeek: Int,
    )

    data class VdotPaces(
        val ePaceSec: Int,   // Easy
        val arPaceSec: Int,  // Aerobic Run (MP + 50)
        val mPaceSec: Int,   // Marathon
        val tPaceSec: Int,   // Threshold
        val iPaceSec: Int,   // Interval
        val rPaceSec: Int,   // Repetition
    )

    data class IntervalSpec(
        val intervalDistanceM: Int,
        val reps: Int,
        val recoveryDistanceM: Int,
    ) {
        fun totalKm(): Double {
            val workM = intervalDistanceM * reps + recoveryDistanceM * (reps - 1)
            return 2.0 + workM / 1000.0 + 1.0
        }

        fun description(): String =
            "${intervalDistanceM}m × ${reps}개, 세트 간 ${recoveryDistanceM}m 회복 조깅"
    }

    data class WeeklyPlan(
        val weekNumber: Int,
        val vdotPaces: VdotPaces,
        val level: Level,
        val longRunKm: Double,
        val easyRunKm: Double,
        val tempoRunKm: Double,
        val paceRunKm: Double,
        val arRunKm: Double,
        val intervalSpec: IntervalSpec?,
        val intervalTotalKm: Double,
        val repetitionSpec: IntervalSpec?,
        val repetitionTotalKm: Double,
        val phase: String,
        val volumeMultiplier: Double,
    )

    /**
     * 대회까지 남은 주수에 따라 통합 플랜의 totalWeeks와 currentWeek을 결정한다.
     *
     * - 18주 이하: 순수 18주 메인 플랜 (currentWeek = 18 - weeksToRace + 1)
     * - 19주+: 5주 순환 사이클 + 18주 메인 플랜 통합
     *   cycleWeeks = ceil((weeksToRace - 18) / 5) * 5  (5주 단위 올림)
     *   totalWeeks = cycleWeeks + 18
     *   currentWeek = totalWeeks - weeksToRace + 1
     *
     * 5주 단위 올림 덕분에 totalWeeks가 5주간 안정적으로 유지된다.
     * 예) 대회 25주 전: cycleWeeks=10, totalWeeks=28, currentWeek=4
     */
    fun determinePlanType(targetDate: LocalDate, today: LocalDate): PlanSelection {
        val weeksToRace = ChronoUnit.WEEKS.between(today, targetDate).toInt().coerceAtLeast(0)

        return if (weeksToRace <= 18) {
            PlanSelection(
                totalWeeks = 18,
                currentWeek = (18 - weeksToRace + 1).coerceIn(1, 18),
            )
        } else {
            val excess = weeksToRace - 18
            val cycleWeeks = ((excess + 4) / 5) * 5  // 5주 단위 올림
            val totalWeeks = cycleWeeks + 18
            PlanSelection(
                totalWeeks = totalWeeks,
                currentWeek = (totalWeeks - weeksToRace + 1).coerceIn(1, totalWeeks),
            )
        }
    }

    fun raceDistanceKm(goalEvent: String): Double = when (goalEvent) {
        "5K" -> 5.0
        "10K" -> 10.0
        "HALF" -> 21.0975
        "MARATHON" -> 42.195
        else -> 42.195
    }

    fun determineLevel(racePaceSec: Int): Level = when {
        racePaceSec >= 540 -> Level.BEGINNER
        racePaceSec < 390 -> Level.ADVANCED
        else -> Level.INTERMEDIATE
    }

    /**
     * 통합 플랜 페이즈 결정:
     * - totalWeeks > 18: 처음 (totalWeeks-18)주는 5주 순환 사이클, 나머지 18주는 메인 플랜
     * - totalWeeks == 18: 순수 18주 메인 플랜
     *
     * 사이클: CYCLE_SPEED → CYCLE_THRESHOLD → CYCLE_VO2MAX → CYCLE_RACE_PACE → CYCLE_RECOVERY (5주 반복)
     * 메인: BASE(1-6) → DEVELOP(7-12) → PEAK(13-16) → TAPER(17-18)
     */
    fun determinePhase(week: Int, totalWeeks: Int): String {
        val cycleWeeks = (totalWeeks - 18).coerceAtLeast(0)

        if (week <= cycleWeeks) {
            val cyclePos = ((week - 1) % 5) + 1
            return when (cyclePos) {
                1 -> "CYCLE_SPEED"
                2 -> "CYCLE_THRESHOLD"
                3 -> "CYCLE_VO2MAX"
                4 -> "CYCLE_RACE_PACE"
                5 -> "CYCLE_RECOVERY"
                else -> "CYCLE_RECOVERY"
            }
        }

        val mainWeek = week - cycleWeeks
        return when {
            mainWeek <= 3 -> "BASE_FOUNDATION"
            mainWeek <= 6 -> "BASE_SPEED"
            mainWeek <= 12 -> "DEVELOP"
            mainWeek <= 16 -> "PEAK"
            else -> "TAPER"  // 17-18
        }
    }

    companion object {
        fun formatPace(totalSeconds: Int): String {
            val m = totalSeconds / 60
            val s = totalSeconds % 60
            return "%d:%02d".format(m, s)
        }
    }
}
