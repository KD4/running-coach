package com.kd4.runningcoach.service

import com.kd4.runningcoach.dto.ProfileData
import com.kd4.runningcoach.dto.WorkoutDto
import org.springframework.stereotype.Component
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * NSM(Norwegian Singles Method): 정상상태 주간 반복 + 대회 6주 전 종목 특이 변형.
 * - 서브T 페이스: VDOT 등가 레이스 페이스 (3분→15K, 6분→30K, 10분→마라톤)
 * - 훈련 요일 수로 서브T 세션 수 결정: ≤3일 1회 / 4~5일 2회 / 6일+ 3회
 * - 이지런·롱런은 E 페이스 범위 + 최대심박 70% 상한 안내
 */
@Component
class NsmPlanGenerator(
    private val vdotEngine: VdotEngine,
) : PlanGenerator {

    private enum class Session { SUBT_3, SUBT_6, SUBT_10, EASY, LONG, MP_LONG, RACE_PACE }

    private data class SubTSpec(
        val repMinutes: Int,
        val restSeconds: Int,
        val anchorDistanceMeters: Double,  // 페이스 앵커 (등가 레이스 거리)
        val repsByStage: List<Int>,        // [입문, 기본, 적응]
    )

    override fun workoutForDate(data: ProfileData, date: LocalDate, currentWeek: Int, totalWeeks: Int): WorkoutDto? {
        val trainingDows = data.trainingDays.split(",").map { toDayOfWeek(it) }
        if (date.dayOfWeek !in trainingDows) return null
        if (currentWeek < 1 || currentWeek > totalWeeks) return null

        // 훈련일을 요일 순서로 정렬, 롱런은 마지막 (다니엘스와 동일 규칙)
        val longRunDow = toDayOfWeek(data.longRunDay)
        val orderedDays = trainingDows.filter { it != longRunDow }.sortedBy { it.value } + longRunDow
        val position = orderedDays.indexOf(date.dayOfWeek)
        if (position < 0) return null

        val weeksToRace = totalWeeks - currentWeek
        val pattern = weeklyPattern(orderedDays.size, weeksToRace, data.goalEvent)
        if (position >= pattern.size) return null

        val vdot = vdotEngine.vdotForProfile(data)
        val paces = vdotEngine.trainingPaces(vdot)
        val stage = if (weeksToRace <= 1) 0 else stage(currentWeek, totalWeeks)

        return when (val session = pattern[position]) {
            Session.SUBT_3, Session.SUBT_6, Session.SUBT_10 -> subTWorkout(session, stage, vdot, paces)
            Session.EASY -> easyWorkout(paces)
            Session.LONG -> longWorkout(longRunMinutes(orderedDays.size, weeksToRace, data.goalEvent), paces)
            Session.MP_LONG -> mpLongWorkout(weeksToRace, orderedDays.size, paces)
            Session.RACE_PACE -> racePaceWorkout(data.goalEvent, vdot, paces)
        }
    }

    /**
     * 주간 패턴. 요일 수 기준 서브T 배치 (서브T 사이에 이지런을 끼워 간격 확보).
     * 대회 준비 변형:
     * - 테이퍼(weeksToRace ≤ 1): 서브T 6분 1회만 남기고 나머지 이지, 롱런 제거
     * - 마라톤(≤ 6주): 롱런 → M페이스 블록 롱런, 3분 서브T → 이지 (서브T 축소)
     * - 10K/하프(≤ 6주): 10분 서브T(없으면 6분) → 레이스 페이스 반복
     */
    private fun weeklyPattern(dayCount: Int, weeksToRace: Int, goalEvent: String): List<Session> {
        val clamped = dayCount.coerceIn(3, 7)
        val base = when (clamped) {
            3 -> listOf(Session.SUBT_6, Session.EASY, Session.LONG)
            4 -> listOf(Session.SUBT_6, Session.EASY, Session.SUBT_10, Session.LONG)
            5 -> listOf(Session.SUBT_6, Session.EASY, Session.SUBT_10, Session.EASY, Session.LONG)
            6 -> listOf(Session.SUBT_3, Session.EASY, Session.SUBT_6, Session.EASY, Session.SUBT_10, Session.LONG)
            else -> listOf(Session.EASY, Session.SUBT_3, Session.EASY, Session.SUBT_6, Session.EASY, Session.SUBT_10, Session.LONG)
        }
        val adjusted = when {
            weeksToRace <= 1 -> base.map {
                when (it) {
                    Session.SUBT_3, Session.SUBT_10, Session.LONG -> Session.EASY
                    else -> it
                }
            }
            weeksToRace <= 6 && goalEvent == "MARATHON" -> base.map {
                when (it) {
                    Session.SUBT_3 -> Session.EASY
                    Session.LONG -> Session.MP_LONG
                    else -> it
                }
            }
            weeksToRace <= 6 ->
                if (Session.SUBT_10 in base) base.map { if (it == Session.SUBT_10) Session.RACE_PACE else it }
                else base.map { if (it == Session.SUBT_6) Session.RACE_PACE else it }
            else -> base
        }
        if (dayCount > 7) return List(dayCount - 7) { Session.EASY } + adjusted
        return adjusted
    }

    /** 반복 횟수 진행 단계: 0=입문(1~3주차), 1=기본(4~7주차), 2=적응(8주차~). 6주 이하 플랜은 기본부터 */
    private fun stage(currentWeek: Int, totalWeeks: Int): Int = when {
        totalWeeks <= 6 -> 1
        currentWeek <= 3 -> 0
        currentWeek <= 7 -> 1
        else -> 2
    }

    private fun spec(session: Session): SubTSpec = when (session) {
        Session.SUBT_3 -> SubTSpec(3, 60, 15000.0, listOf(6, 8, 10))
        Session.SUBT_6 -> SubTSpec(6, 90, 30000.0, listOf(3, 4, 5))
        else -> SubTSpec(10, 120, 42195.0, listOf(2, 3, 3))
    }

    private fun subTWorkout(session: Session, stage: Int, vdot: Double, paces: VdotEngine.TrainingPaces): WorkoutDto {
        val s = spec(session)
        val reps = s.repsByStage[stage]
        val paceSec = vdotEngine.equivalentRacePaceSecPerKm(vdot, s.anchorDistanceMeters)
        val easyMid = (paces.easyFastSec + paces.easySlowSec) / 2
        val warmCoolKm = 25.0 * 60 / easyMid                       // 워밍업 15분 + 쿨다운 10분
        val workKm = reps * s.repMinutes * 60.0 / paceSec
        val restKm = (reps - 1) * s.restSeconds.toDouble() / paces.easySlowSec
        val restLabel = if (s.restSeconds >= 120) "${s.restSeconds / 60}분" else "${s.restSeconds}초"
        return WorkoutDto(
            workoutType = "SUB_T",
            distanceKm = round1(warmCoolKm + workKm + restKm),
            paceTarget = PaceCalculator.formatPace(paceSec),
            description = "워밍업 15분 + 서브T ${s.repMinutes}분 × ${reps}회 (사이 $restLabel 조깅) + 쿨다운 10분\n" +
                "마지막 반복까지 같은 페이스 유지가 목표예요. 완전히 털렸다면 너무 빠른 거예요.",
        )
    }

    private fun easyWorkout(paces: VdotEngine.TrainingPaces): WorkoutDto {
        val easyMid = (paces.easyFastSec + paces.easySlowSec) / 2
        return WorkoutDto(
            workoutType = "EASY",
            distanceKm = round1(EASY_RUN_MINUTES * 60.0 / easyMid),
            paceTarget = easyRange(paces),
            description = "이지런 ${EASY_RUN_MINUTES}분\n최대심박 70% 이하, 대화 가능한 페이스면 표보다 느려도 좋아요.",
        )
    }

    /** 롱런 시간(분). 기본은 요일 수 기준, 마라톤 준비기(2~6주 전)는 점진 증가 (90→150분) */
    private fun longRunMinutes(dayCount: Int, weeksToRace: Int, goalEvent: String): Int {
        if (goalEvent == "MARATHON" && weeksToRace in 2..6) {
            return (90 + (6 - weeksToRace) * 15).coerceAtMost(150)
        }
        return when {
            dayCount <= 4 -> 70
            dayCount == 5 -> 80
            else -> 90
        }
    }

    private fun longWorkout(minutes: Int, paces: VdotEngine.TrainingPaces): WorkoutDto {
        val easyMid = (paces.easyFastSec + paces.easySlowSec) / 2
        return WorkoutDto(
            workoutType = "LONG",
            distanceKm = round1(minutes * 60.0 / easyMid),
            paceTarget = easyRange(paces),
            description = "이지 롱런 ${minutes}분\n최대심박 70% 이하로 편하게. 끝나고 완전히 털리지 않아야 해요.",
        )
    }

    private fun mpLongWorkout(weeksToRace: Int, dayCount: Int, paces: VdotEngine.TrainingPaces): WorkoutDto {
        val minutes = longRunMinutes(dayCount, weeksToRace, "MARATHON")
        val mpKm = (11 - weeksToRace).coerceIn(5, 9)  // 6주 전 5km → 2주 전 9km
        val easyMid = (paces.easyFastSec + paces.easySlowSec) / 2
        return WorkoutDto(
            workoutType = "LONG",
            distanceKm = round1(minutes * 60.0 / easyMid),
            paceTarget = "${PaceCalculator.formatPace(easyMid)} / M ${PaceCalculator.formatPace(paces.mPaceSec)}",
            description = "롱런 ${minutes}분 중 마라톤 페이스 ${mpKm}km 포함\n보급 연습도 함께 해보세요.",
        )
    }

    private fun racePaceWorkout(goalEvent: String, vdot: Double, paces: VdotEngine.TrainingPaces): WorkoutDto {
        val racePace = vdotEngine.equivalentRacePaceSecPerKm(vdot, VdotEngine.raceDistanceMeters(goalEvent))
        val easyMid = (paces.easyFastSec + paces.easySlowSec) / 2
        val warmCoolKm = 25.0 * 60 / easyMid
        return WorkoutDto(
            workoutType = "PACE_RUN",
            distanceKm = round1(warmCoolKm + 9.0 + 2.0),  // 3km × 3회 + 사이 1km 조깅 × 2회
            paceTarget = PaceCalculator.formatPace(racePace),
            description = "워밍업 15분 + 3km × 3회 @ 레이스 페이스 (사이 1km 이지 조깅) + 쿨다운 10분",
        )
    }

    private fun easyRange(paces: VdotEngine.TrainingPaces): String =
        "${PaceCalculator.formatPace(paces.easyFastSec)}~${PaceCalculator.formatPace(paces.easySlowSec)}"

    private fun round1(v: Double): Double = (v * 10).roundToInt() / 10.0

    companion object {
        private const val EASY_RUN_MINUTES = 45
    }
}
