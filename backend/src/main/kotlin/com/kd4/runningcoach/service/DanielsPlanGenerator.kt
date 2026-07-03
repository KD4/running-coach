package com.kd4.runningcoach.service

import com.kd4.runningcoach.dto.ProfileData
import com.kd4.runningcoach.dto.WorkoutDto
import org.springframework.stereotype.Component
import kotlin.math.min
import kotlin.math.roundToInt
import java.time.LocalDate

/**
 * 다니엘스 방법론: 18주 페이즈(BASE→DEVELOP→PEAK→TAPER) + 5주 순환 사이클.
 * 기존 PaceCalculator.generatePlan + ScheduleService.getPattern 이관.
 */
@Component
class DanielsPlanGenerator(
    private val vdotEngine: VdotEngine,
    private val paceCalculator: PaceCalculator,
) : PlanGenerator {

    override fun workoutForDate(data: ProfileData, date: LocalDate, currentWeek: Int, totalWeeks: Int): WorkoutDto? {
        val vdot = vdotEngine.vdotForProfile(data)
        val tp = vdotEngine.trainingPaces(vdot)
        val vdotPaces = PaceCalculator.VdotPaces(
            ePaceSec = (tp.easyFastSec + tp.easySlowSec) / 2,
            arPaceSec = tp.easyFastSec,
            mPaceSec = tp.mPaceSec,
            tPaceSec = tp.tPaceSec,
            iPaceSec = tp.iPaceSec,
            rPaceSec = tp.rPaceSec,
        )
        val plan = generatePlan(vdotPaces, data.goalEvent, totalWeeks)
        return getWorkoutForDate(data, date, currentWeek, totalWeeks, plan)
    }

    fun generatePlan(vdotPaces: PaceCalculator.VdotPaces, goalEvent: String, totalWeeks: Int): List<PaceCalculator.WeeklyPlan> {
        val level = paceCalculator.determineLevel(vdotPaces.mPaceSec)
        return (1..totalWeeks).map { week ->
            generateWeeklyPlan(week, totalWeeks, goalEvent, vdotPaces, level)
        }
    }

    private fun generateWeeklyPlan(
        week: Int,
        totalWeeks: Int,
        goalEvent: String,
        vdotPaces: PaceCalculator.VdotPaces,
        level: PaceCalculator.Level,
    ): PaceCalculator.WeeklyPlan {
        val cycleWeeks = (totalWeeks - 18).coerceAtLeast(0)
        val isCycleWeek = week <= cycleWeeks
        val mainWeek = if (isCycleWeek) 0 else week - cycleWeeks  // 1..18 for main, 0 for cycle

        val phase = paceCalculator.determinePhase(week, totalWeeks)
        val baseVolume = phaseVolumeMultiplier(phase, if (isCycleWeek) 1 else mainWeek)
        val undulating = if (isCycleWeek) 1.0 else undulatingVolumeMultiplier(mainWeek)
        val volumeMultiplier = baseVolume * undulating

        val levelRatio = when (level) {
            PaceCalculator.Level.BEGINNER -> 0.7
            PaceCalculator.Level.INTERMEDIATE -> 1.0
            PaceCalculator.Level.ADVANCED -> 1.0
        }
        val longRunRatio = when (level) {
            PaceCalculator.Level.BEGINNER -> 0.7
            PaceCalculator.Level.INTERMEDIATE -> 1.0
            PaceCalculator.Level.ADVANCED -> 1.1
        }

        // 사이클 주차: 초반 BASE 수준(week 3)의 거리, 메인 주차: 주차별 점진 증가
        val distanceWeek = if (isCycleWeek) 3 else mainWeek

        val spec = if (level == PaceCalculator.Level.BEGINNER) null
                   else getIntervalSpec(distanceWeek, 18, level)

        // R페이스 스펙: BASE_SPEED, CYCLE_SPEED, CYCLE_VO2MAX에서만
        val repPhases = setOf("BASE_SPEED", "CYCLE_SPEED", "CYCLE_VO2MAX")
        val repSpec = if (phase in repPhases) getRepetitionSpec(if (isCycleWeek) 5 else mainWeek, level) else null

        val baseEasyKm = easyRunKm(goalEvent, distanceWeek)

        return PaceCalculator.WeeklyPlan(
            weekNumber = week,
            vdotPaces = vdotPaces,
            level = level,
            longRunKm = round1(min(longRunKm(goalEvent, distanceWeek, 18) * longRunRatio * volumeMultiplier, longRunMaxKm(goalEvent))),
            easyRunKm = round1(baseEasyKm * levelRatio * volumeMultiplier),
            tempoRunKm = round1(tempoRunKm(goalEvent, distanceWeek) * levelRatio * volumeMultiplier),
            paceRunKm = round1(tempoRunKm(goalEvent, distanceWeek) * levelRatio * volumeMultiplier),
            arRunKm = round1(baseEasyKm * 1.2 * levelRatio * volumeMultiplier),
            intervalSpec = spec,
            intervalTotalKm = if (spec != null) round1(spec.totalKm()) else 0.0,
            repetitionSpec = repSpec,
            repetitionTotalKm = if (repSpec != null) round1(repSpec.totalKm()) else 0.0,
            phase = phase,
            volumeMultiplier = round1(volumeMultiplier),
        )
    }

    private fun phaseVolumeMultiplier(phase: String, mainWeek: Int): Double {
        return when (phase) {
            "BUILD", "BASE" -> 0.8 + (mainWeek - 1) * 0.05
            "BASE_FOUNDATION" -> 0.8 + (mainWeek - 1) * 0.05
            "BASE_SPEED" -> 0.8 + (mainWeek - 1) * 0.05
            "DEVELOP" -> 1.0
            "PEAK" -> 1.1
            "RECOVERY" -> 0.7
            "TAPER" -> 0.5
            "CYCLE_RECOVERY" -> 0.7
            "CYCLE_SPEED", "CYCLE_THRESHOLD", "CYCLE_VO2MAX", "CYCLE_RACE_PACE" -> 0.9
            else -> 1.0
        }
    }

    private fun undulatingVolumeMultiplier(mainWeek: Int): Double {
        return when (mainWeek) {
            4 -> 0.7     // 리커버리 (BASE_SPEED 진입)
            10 -> 0.7    // 리커버리 (DEVELOP 중간)
            16 -> 0.8    // 프리테이퍼 (PEAK 마지막)
            else -> 1.0
        }
    }

    fun getRepetitionSpec(mainWeek: Int, level: PaceCalculator.Level): PaceCalculator.IntervalSpec? {
        if (level == PaceCalculator.Level.BEGINNER) return null

        return when (level) {
            PaceCalculator.Level.INTERMEDIATE -> when {
                mainWeek <= 6 -> PaceCalculator.IntervalSpec(200, 8, 200)
                mainWeek <= 10 -> PaceCalculator.IntervalSpec(200, 10, 200)
                else -> PaceCalculator.IntervalSpec(300, 8, 200)
            }
            PaceCalculator.Level.ADVANCED -> when {
                mainWeek <= 6 -> PaceCalculator.IntervalSpec(200, 10, 200)
                mainWeek <= 10 -> PaceCalculator.IntervalSpec(300, 10, 200)
                else -> PaceCalculator.IntervalSpec(400, 8, 200)
            }
            else -> null
        }
    }

    fun getIntervalSpec(week: Int, totalWeeks: Int, level: PaceCalculator.Level): PaceCalculator.IntervalSpec {
        val isTaper = week > totalWeeks - 2
        if (isTaper) {
            return when (level) {
                PaceCalculator.Level.ADVANCED -> PaceCalculator.IntervalSpec(400, 5, 130)
                else -> PaceCalculator.IntervalSpec(400, 4, 200)
            }
        }

        return when (level) {
            PaceCalculator.Level.INTERMEDIATE -> when {
                week <= 4 -> PaceCalculator.IntervalSpec(400, 8, 200)
                week <= 8 -> PaceCalculator.IntervalSpec(800, 6, 400)
                week <= 12 -> PaceCalculator.IntervalSpec(1000, 5, 400)
                else -> PaceCalculator.IntervalSpec(1600, 4, 600)
            }
            PaceCalculator.Level.ADVANCED -> when {
                week <= 4 -> PaceCalculator.IntervalSpec(800, (8 * 1.2).roundToInt(), 300)
                week <= 8 -> PaceCalculator.IntervalSpec(1000, (6 * 1.2).roundToInt(), 300)
                week <= 12 -> PaceCalculator.IntervalSpec(1600, (5 * 1.2).roundToInt(), 500)
                else -> PaceCalculator.IntervalSpec(1600, (4 * 1.2).roundToInt(), 500)
            }
            else -> PaceCalculator.IntervalSpec(400, 4, 200)
        }
    }

    /** multiplier 적용 후에도 넘지 않을 최종 상한 */
    private fun longRunMaxKm(goalEvent: String): Double = when (goalEvent) {
        "10K" -> 14.0
        "HALF" -> 24.0
        "MARATHON" -> 35.0
        else -> 35.0
    }

    // --- Long Run Distance (taper handled by volumeMultiplier externally) ---
    private fun longRunKm(goalEvent: String, week: Int, totalWeeks: Int): Double {
        val (start, step, cap) = when (goalEvent) {
            "10K" -> Triple(6.0, 0.5, 12.0)
            "HALF" -> Triple(10.0, 1.5, 21.0)
            "MARATHON" -> Triple(16.0, 2.0, 32.0)
            else -> Triple(16.0, 2.0, 32.0)
        }
        return min(start + (week - 1) * step, cap)
    }

    // --- Easy Run Distance ---
    private fun easyRunKm(goalEvent: String, week: Int): Double {
        val (base, step, cap) = when (goalEvent) {
            "10K" -> Triple(4.0, 0.25, 6.0)
            "HALF" -> Triple(5.0, 0.25, 8.0)
            "MARATHON" -> Triple(6.0, 0.25, 10.0)
            else -> Triple(6.0, 0.25, 10.0)
        }
        return min(base + (week - 1) * step, cap)
    }

    // --- Tempo Run Distance (warmup 2km + tempo work + cooldown 1km) ---
    private fun tempoRunKm(goalEvent: String, week: Int): Double {
        val (base, step, cap) = when (goalEvent) {
            "10K" -> Triple(3.0, 0.5, 6.0)
            "HALF" -> Triple(4.0, 0.5, 8.0)
            "MARATHON" -> Triple(5.0, 0.5, 10.0)
            else -> Triple(5.0, 0.5, 10.0)
        }
        val tempoWork = min(base + (week - 1) * step, cap)
        return 2.0 + tempoWork + 1.0
    }

    private fun round1(v: Double): Double = (v * 10).roundToInt() / 10.0

    private fun getWorkoutForDate(
        data: ProfileData,
        date: LocalDate,
        currentWeek: Int,
        totalWeeks: Int,
        plan: List<PaceCalculator.WeeklyPlan>,
    ): WorkoutDto? {
        val trainingDaysList = data.trainingDays.split(",")
        val longRunDow = toDayOfWeek(data.longRunDay)
        val todayDow = date.dayOfWeek
        val trainingDows = trainingDaysList.map { toDayOfWeek(it) }
        plan.firstOrNull() ?: return null

        if (todayDow !in trainingDows) return null
        if (currentWeek < 1 || currentWeek > totalWeeks) return null

        val weekPlan = plan.find { it.weekNumber == currentWeek } ?: return null
        val vp = weekPlan.vdotPaces

        // 훈련일을 요일 순서로 정렬, 롱런은 마지막
        val nonLongDays = trainingDaysList
            .map { toDayOfWeek(it) }
            .filter { it != longRunDow }
            .sortedBy { it.value }
        val orderedDays = nonLongDays + longRunDow

        val position = orderedDays.indexOf(todayDow)
        if (position < 0) return null

        val cycleWeeks = (totalWeeks - 18).coerceAtLeast(0)
        val mainWeek = if (currentWeek <= cycleWeeks) 0 else currentWeek - cycleWeeks

        val pattern = getPattern(orderedDays.size, weekPlan.level, weekPlan.phase, mainWeek)
        if (position >= pattern.size) return null

        val easyDescription = if (weekPlan.phase == "BASE_FOUNDATION") "편한 페이스 조깅 (마무리 100m 스트라이드 4회)" else "편한 페이스 조깅"

        return when (pattern[position]) {
            "EASY" -> WorkoutDto(
                workoutType = "EASY",
                distanceKm = weekPlan.easyRunKm,
                paceTarget = PaceCalculator.formatPace(vp.ePaceSec),
                description = easyDescription,
            )
            "AR" -> WorkoutDto(
                workoutType = "AR",
                distanceKm = weekPlan.arRunKm,
                paceTarget = PaceCalculator.formatPace(vp.arPaceSec),
                description = "에어로빅 런 ${"%.1f".format(weekPlan.arRunKm)}km\n유산소 기초 훈련",
            )
            "ACTIVE_RECOVERY" -> {
                val recoveryKm = (weekPlan.easyRunKm * 0.6 * 10).roundToInt() / 10.0
                WorkoutDto(
                    workoutType = "ACTIVE_RECOVERY",
                    distanceKm = recoveryKm,
                    paceTarget = PaceCalculator.formatPace(vp.ePaceSec),
                    description = "회복 조깅 ${recoveryKm}km - 가볍게 풀어주기",
                )
            }
            "INTERVAL" -> {
                val spec = weekPlan.intervalSpec!!
                WorkoutDto(
                    workoutType = "INTERVAL",
                    distanceKm = weekPlan.intervalTotalKm,
                    paceTarget = PaceCalculator.formatPace(vp.iPaceSec),
                    description = "워밍업 2km + ${spec.description()} + 쿨다운 1km",
                )
            }
            "TEMPO" -> {
                val tempoWork = weekPlan.tempoRunKm - 3.0
                WorkoutDto(
                    workoutType = "TEMPO",
                    distanceKm = weekPlan.tempoRunKm,
                    paceTarget = PaceCalculator.formatPace(vp.tPaceSec),
                    description = "워밍업 2km + 템포 ${"%.1f".format(tempoWork)}km + 쿨다운 1km",
                )
            }
            "REPETITION" -> {
                val repSpec = weekPlan.repetitionSpec!!
                WorkoutDto(
                    workoutType = "REPETITION",
                    distanceKm = weekPlan.repetitionTotalKm,
                    paceTarget = PaceCalculator.formatPace(vp.rPaceSec),
                    description = "워밍업 2km + R페이스 ${repSpec.description()} + 쿨다운 1km",
                )
            }
            "COMPOSITE_IT" -> {
                val spec = weekPlan.intervalSpec!!
                val tempoWork = (weekPlan.tempoRunKm - 3.0).coerceAtLeast(2.0)
                val totalKm = weekPlan.intervalTotalKm + tempoWork
                WorkoutDto(
                    workoutType = "INTERVAL",
                    distanceKm = (totalKm * 10).roundToInt() / 10.0,
                    paceTarget = "${PaceCalculator.formatPace(vp.iPaceSec)} / ${PaceCalculator.formatPace(vp.tPaceSec)}",
                    description = "워밍업 2km + ${spec.description()} + 템포 ${"%.1f".format(tempoWork)}km + 쿨다운 1km",
                )
            }
            "COMPOSITE_TM" -> {
                val tempoWork = ((weekPlan.tempoRunKm - 3.0) * 0.6).coerceAtLeast(2.0)
                val mpWork = ((weekPlan.tempoRunKm - 3.0) * 0.4).coerceAtLeast(2.0)
                val totalKm = 2.0 + tempoWork + mpWork + 1.0
                WorkoutDto(
                    workoutType = "TEMPO",
                    distanceKm = (totalKm * 10).roundToInt() / 10.0,
                    paceTarget = "${PaceCalculator.formatPace(vp.tPaceSec)} / ${PaceCalculator.formatPace(vp.mPaceSec)}",
                    description = "워밍업 2km + 템포 ${"%.1f".format(tempoWork)}km + 마라톤페이스 ${"%.1f".format(mpWork)}km + 쿨다운 1km",
                )
            }
            "PACE_RUN" -> WorkoutDto(
                workoutType = "PACE_RUN",
                distanceKm = weekPlan.paceRunKm,
                paceTarget = PaceCalculator.formatPace(vp.mPaceSec),
                description = "페이스런 ${"%.1f".format(weekPlan.paceRunKm)}km",
            )
            "LONG" -> WorkoutDto(
                workoutType = "LONG",
                distanceKm = weekPlan.longRunKm,
                paceTarget = PaceCalculator.formatPace(vp.ePaceSec),
                description = "롱런 ${weekPlan.longRunKm}km",
            )
            else -> null
        }
    }

    private fun getPattern(dayCount: Int, level: PaceCalculator.Level, phase: String, mainWeek: Int = 0): List<String> {
        val clamped = dayCount.coerceIn(3, 6)

        // 페이즈에 따른 기본 패턴 결정
        val base = when {
            // 테이퍼: 모든 레벨 볼륨 축소, 강도 유지
            phase == "TAPER" -> when (level) {
                PaceCalculator.Level.BEGINNER -> when (clamped) {
                    3 -> listOf("EASY", "EASY", "EASY")
                    4 -> listOf("EASY", "EASY", "EASY", "EASY")
                    5 -> listOf("EASY", "EASY", "EASY", "EASY", "EASY")
                    else -> listOf("EASY", "EASY", "EASY", "EASY", "EASY", "EASY")
                }
                else -> when (clamped) {
                    3 -> listOf("EASY", "TEMPO", "EASY")
                    4 -> listOf("EASY", "TEMPO", "EASY", "EASY")
                    5 -> listOf("EASY", "INTERVAL", "EASY", "TEMPO", "EASY")
                    else -> listOf("EASY", "INTERVAL", "EASY", "TEMPO", "EASY", "EASY")
                }
            }

            // 회복: 볼륨 감소
            phase == "RECOVERY" || phase == "CYCLE_RECOVERY" -> when (clamped) {
                3 -> listOf("EASY", "AR", "EASY")
                4 -> listOf("EASY", "AR", "EASY", "EASY")
                5 -> listOf("EASY", "AR", "EASY", "EASY", "EASY")
                else -> listOf("EASY", "AR", "EASY", "EASY", "EASY", "EASY")
            }

            // Phase I: BASE_FOUNDATION — 이지 중심, 고강도 없음 (모든 레벨 동일)
            phase == "BASE_FOUNDATION" -> when (clamped) {
                3 -> listOf("EASY", "AR", "LONG")
                4 -> listOf("AR", "EASY", "AR", "LONG")
                5 -> listOf("AR", "EASY", "AR", "EASY", "LONG")
                else -> listOf("AR", "EASY", "AR", "EASY", "EASY", "LONG")
            }

            // Phase II: BASE_SPEED — BEGINNER는 FOUNDATION과 동일, INT/ADV는 R페이스 도입
            phase == "BASE_SPEED" -> when (level) {
                PaceCalculator.Level.BEGINNER -> when (clamped) {
                    3 -> listOf("EASY", "AR", "LONG")
                    4 -> listOf("AR", "EASY", "AR", "LONG")
                    5 -> listOf("AR", "EASY", "AR", "EASY", "LONG")
                    else -> listOf("AR", "EASY", "AR", "EASY", "EASY", "LONG")
                }
                else -> when (clamped) {
                    3 -> listOf("AR", "REPETITION", "LONG")
                    4 -> listOf("AR", "REPETITION", "EASY", "LONG")
                    5 -> listOf("AR", "REPETITION", "EASY", "AR", "LONG")
                    else -> listOf("AR", "REPETITION", "EASY", "AR", "EASY", "LONG")
                }
            }

            // 기존 BASE (폴백용)
            phase in listOf("BUILD", "BASE") -> when (level) {
                PaceCalculator.Level.BEGINNER -> when (clamped) {
                    3 -> listOf("EASY", "AR", "LONG")
                    4 -> listOf("AR", "EASY", "AR", "LONG")
                    5 -> listOf("AR", "EASY", "AR", "EASY", "LONG")
                    else -> listOf("AR", "EASY", "AR", "EASY", "EASY", "LONG")
                }
                PaceCalculator.Level.INTERMEDIATE -> when (clamped) {
                    3 -> listOf("AR", "TEMPO", "LONG")
                    4 -> listOf("AR", "TEMPO", "EASY", "LONG")
                    5 -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "LONG")
                    else -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "ACTIVE_RECOVERY", "LONG")
                }
                PaceCalculator.Level.ADVANCED -> when (clamped) {
                    3 -> listOf("INTERVAL", "TEMPO", "LONG")
                    4 -> listOf("INTERVAL", "EASY", "TEMPO", "LONG")
                    5 -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "LONG")
                    else -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "ACTIVE_RECOVERY", "LONG")
                }
            }

            // 5주 사이클: 포커스별 패턴 (4일+ 보조 강도 추가)
            phase == "CYCLE_SPEED" -> when (clamped) {
                3 -> listOf("EASY", "INTERVAL", "LONG")
                4 -> listOf("EASY", "INTERVAL", "TEMPO", "LONG")
                5 -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "LONG")
                else -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "ACTIVE_RECOVERY", "LONG")
            }
            phase == "CYCLE_THRESHOLD" -> when (clamped) {
                3 -> listOf("EASY", "TEMPO", "LONG")
                4 -> listOf("EASY", "TEMPO", "INTERVAL", "LONG")
                5 -> listOf("AR", "TEMPO", "EASY", "INTERVAL", "LONG")
                else -> listOf("AR", "TEMPO", "EASY", "INTERVAL", "ACTIVE_RECOVERY", "LONG")
            }
            phase == "CYCLE_VO2MAX" -> when (clamped) {
                3 -> listOf("EASY", "INTERVAL", "LONG")
                4 -> listOf("EASY", "INTERVAL", "REPETITION", "LONG")
                5 -> listOf("AR", "INTERVAL", "EASY", "REPETITION", "LONG")
                else -> listOf("AR", "INTERVAL", "EASY", "REPETITION", "ACTIVE_RECOVERY", "LONG")
            }
            phase == "CYCLE_RACE_PACE" -> when (clamped) {
                3 -> listOf("EASY", "PACE_RUN", "LONG")
                4 -> listOf("EASY", "PACE_RUN", "TEMPO", "LONG")
                5 -> listOf("AR", "PACE_RUN", "EASY", "TEMPO", "LONG")
                else -> listOf("AR", "PACE_RUN", "EASY", "TEMPO", "ACTIVE_RECOVERY", "LONG")
            }

            // DEVELOP: 홀짝주 교대 (BEGINNER는 교대 없이 TEMPO 유지)
            phase == "DEVELOP" -> when (level) {
                PaceCalculator.Level.BEGINNER -> when (clamped) {
                    3 -> listOf("EASY", "TEMPO", "LONG")
                    4 -> listOf("AR", "EASY", "TEMPO", "LONG")
                    5 -> listOf("AR", "EASY", "TEMPO", "EASY", "LONG")
                    else -> listOf("AR", "EASY", "TEMPO", "EASY", "ACTIVE_RECOVERY", "LONG")
                }
                else -> {
                    val isOddWeek = mainWeek % 2 == 1  // 홀수주: I 메인 + T 보조
                    if (isOddWeek) {
                        when (clamped) {
                            3 -> listOf("INTERVAL", "TEMPO", "LONG")
                            4 -> listOf("AR", "INTERVAL", "TEMPO", "LONG")
                            5 -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "LONG")
                            else -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "ACTIVE_RECOVERY", "LONG")
                        }
                    } else {
                        when (clamped) {
                            3 -> listOf("TEMPO", "INTERVAL", "LONG")
                            4 -> listOf("AR", "TEMPO", "INTERVAL", "LONG")
                            5 -> listOf("AR", "TEMPO", "EASY", "INTERVAL", "LONG")
                            else -> listOf("AR", "TEMPO", "EASY", "INTERVAL", "ACTIVE_RECOVERY", "LONG")
                        }
                    }
                }
            }

            // PEAK: 복합 세션 (BEGINNER는 기존 TEMPO+LONG 유지)
            phase == "PEAK" -> when (level) {
                PaceCalculator.Level.BEGINNER -> when (clamped) {
                    3 -> listOf("EASY", "TEMPO", "LONG")
                    4 -> listOf("AR", "EASY", "TEMPO", "LONG")
                    5 -> listOf("AR", "EASY", "TEMPO", "EASY", "LONG")
                    else -> listOf("AR", "EASY", "TEMPO", "EASY", "ACTIVE_RECOVERY", "LONG")
                }
                else -> when (mainWeek) {
                    // 13주: COMPOSITE_IT (인터벌 + 템포)
                    13 -> when (clamped) {
                        3 -> listOf("COMPOSITE_IT", "EASY", "LONG")
                        4 -> listOf("AR", "COMPOSITE_IT", "EASY", "LONG")
                        5 -> listOf("AR", "COMPOSITE_IT", "EASY", "AR", "LONG")
                        else -> listOf("AR", "COMPOSITE_IT", "EASY", "AR", "ACTIVE_RECOVERY", "LONG")
                    }
                    // 14주: COMPOSITE_TM (템포 + 마라톤페이스)
                    14 -> when (clamped) {
                        3 -> listOf("COMPOSITE_TM", "EASY", "LONG")
                        4 -> listOf("AR", "COMPOSITE_TM", "EASY", "LONG")
                        5 -> listOf("AR", "COMPOSITE_TM", "EASY", "AR", "LONG")
                        else -> listOf("AR", "COMPOSITE_TM", "EASY", "AR", "ACTIVE_RECOVERY", "LONG")
                    }
                    // 15주: COMPOSITE_IT (볼륨 축소 — volumeMultiplier로 처리)
                    15 -> when (clamped) {
                        3 -> listOf("COMPOSITE_IT", "EASY", "LONG")
                        4 -> listOf("AR", "COMPOSITE_IT", "EASY", "LONG")
                        5 -> listOf("AR", "COMPOSITE_IT", "EASY", "AR", "LONG")
                        else -> listOf("AR", "COMPOSITE_IT", "EASY", "AR", "ACTIVE_RECOVERY", "LONG")
                    }
                    // 16주: 프리테이퍼 — 일반 TEMPO 패턴
                    else -> when (clamped) {
                        3 -> listOf("INTERVAL", "TEMPO", "LONG")
                        4 -> listOf("AR", "INTERVAL", "TEMPO", "LONG")
                        5 -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "LONG")
                        else -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "ACTIVE_RECOVERY", "LONG")
                    }
                }
            }

            // 기본 폴백
            else -> when (level) {
                PaceCalculator.Level.BEGINNER -> when (clamped) {
                    3 -> listOf("EASY", "AR", "LONG")
                    4 -> listOf("AR", "EASY", "AR", "LONG")
                    5 -> listOf("AR", "EASY", "AR", "EASY", "LONG")
                    else -> listOf("AR", "EASY", "AR", "EASY", "EASY", "LONG")
                }
                else -> when (clamped) {
                    3 -> listOf("INTERVAL", "TEMPO", "LONG")
                    4 -> listOf("AR", "INTERVAL", "TEMPO", "LONG")
                    5 -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "LONG")
                    else -> listOf("AR", "INTERVAL", "EASY", "TEMPO", "ACTIVE_RECOVERY", "LONG")
                }
            }
        }

        if (dayCount > 6) {
            return List(dayCount - 6) { "EASY" } + base
        }
        return base
    }
}
