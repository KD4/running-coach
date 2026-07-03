package com.kd4.runningcoach.service

import com.github.benmanes.caffeine.cache.Caffeine
import com.kd4.runningcoach.dto.*
import com.kd4.runningcoach.repository.UserProfileRepository
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class UserCacheEntry(
    val today: ConcurrentHashMap<LocalDate, TodayResponse> = ConcurrentHashMap(),
    val monthly: ConcurrentHashMap<String, MonthlyScheduleResponse> = ConcurrentHashMap(),
)

@Service
class ScheduleService(
    private val userProfileRepository: UserProfileRepository,
    private val paceCalculator: PaceCalculator,
    private val danielsPlanGenerator: DanielsPlanGenerator,
    private val nsmPlanGenerator: NsmPlanGenerator,
) {

    private val userCache = Caffeine.newBuilder()
        .expireAfterAccess(2, TimeUnit.HOURS)
        .maximumSize(500)
        .build<Long, UserCacheEntry>()

    // --- 로그인 유저용 ---
    fun getToday(userId: Long, date: LocalDate = LocalDate.now(ZoneId.of("Asia/Seoul"))): TodayResponse {
        val entry = userCache.get(userId) { UserCacheEntry() }!!
        return entry.today.getOrPut(date) {
            calculateToday(getProfileData(userId), date)
        }
    }

    fun getMonthlySchedule(userId: Long, year: Int, month: Int): MonthlyScheduleResponse {
        val entry = userCache.get(userId) { UserCacheEntry() }!!
        val key = "$year-$month"
        return entry.monthly.getOrPut(key) {
            calculateMonthly(getProfileData(userId), year, month)
        }
    }

    fun evictUser(userId: Long) {
        userCache.invalidate(userId)
    }

    // --- 게스트용 ---
    fun getTodayGuest(data: ProfileData, date: LocalDate = LocalDate.now(ZoneId.of("Asia/Seoul"))): TodayResponse {
        return calculateToday(data, date)
    }

    fun getMonthlyGuest(data: ProfileData, year: Int, month: Int): MonthlyScheduleResponse {
        return calculateMonthly(data, year, month)
    }

    // === 핵심 계산 로직 (ProfileData 기반) ===

    private fun calculateToday(data: ProfileData, date: LocalDate): TodayResponse {
        if (date.isAfter(data.targetDate)) {
            return TodayResponse(
                date = date,
                weekNumber = 0,
                totalWeeks = 0,
                workout = null,
                calories = calculateCalories(data.bodyWeight, 0.0, null, 0.0, null, data.targetWeight, data.targetDate, date),
                isRestDay = true,
            )
        }

        val planSelection = paceCalculator.determinePlanType(data.targetDate, date)
        val totalWeeks = planSelection.totalWeeks
        val currentWeek = planSelection.currentWeek

        val workout = workoutForDate(data, date, currentWeek, totalWeeks)

        val distanceToday = workout?.distanceKm ?: 0.0
        val workoutTypeToday = workout?.workoutType
        val tomorrowSelection = paceCalculator.determinePlanType(data.targetDate, date.plusDays(1))
        val tomorrowWorkout = workoutForDate(data, date.plusDays(1), tomorrowSelection.currentWeek, tomorrowSelection.totalWeeks)
        val distanceTomorrow = tomorrowWorkout?.distanceKm ?: 0.0
        val workoutTypeTomorrow = tomorrowWorkout?.workoutType

        val calories = calculateCalories(
            data.bodyWeight, distanceToday, workoutTypeToday,
            distanceTomorrow, workoutTypeTomorrow,
            data.targetWeight, data.targetDate, date
        )

        return TodayResponse(
            date = date,
            weekNumber = currentWeek.coerceIn(1, totalWeeks),
            totalWeeks = totalWeeks,
            workout = workout,
            calories = calories,
            isRestDay = workout == null || workout.workoutType == "REST",
        )
    }

    private fun calculateMonthly(data: ProfileData, year: Int, month: Int): MonthlyScheduleResponse {
        val trainingDaysOfWeek = data.trainingDays.split(",").map { toDayOfWeek(it) }

        val startDate = LocalDate.of(year, month, 1)
        val endDate = startDate.withDayOfMonth(startDate.lengthOfMonth())

        val days = mutableListOf<ScheduleDayDto>()
        var current = startDate
        while (!current.isAfter(endDate)) {
            val planSelection = paceCalculator.determinePlanType(data.targetDate, current)
            val isTrainingDay = current.dayOfWeek in trainingDaysOfWeek
            val workout = workoutForDate(data, current, planSelection.currentWeek, planSelection.totalWeeks)

            days.add(ScheduleDayDto(
                date = current,
                weekNumber = planSelection.currentWeek.coerceIn(1, planSelection.totalWeeks),
                workout = workout,
                isRestDay = !isTrainingDay || workout?.workoutType == "REST",
                isTrainingDay = isTrainingDay,
            ))
            current = current.plusDays(1)
        }

        return MonthlyScheduleResponse(year = year, month = month, days = days)
    }

    /** 레이스 당일(RACE)과 대회 이후 처리를 담당하고, 그 외엔 훈련 스타일에 맞는 제너레이터로 위임한다. */
    private fun workoutForDate(data: ProfileData, date: LocalDate, currentWeek: Int, totalWeeks: Int): WorkoutDto? {
        if (date.isAfter(data.targetDate)) return null
        if (date == data.targetDate) {
            val goalPaceSec = (data.goalTimeSeconds / paceCalculator.raceDistanceKm(data.goalEvent)).roundToInt()
            return WorkoutDto(
                workoutType = "RACE",
                distanceKm = paceCalculator.raceDistanceKm(data.goalEvent),
                paceTarget = PaceCalculator.formatPace(goalPaceSec),
                description = "레이스 데이!",
            )
        }
        return generatorFor(data).workoutForDate(data, date, currentWeek, totalWeeks)
    }

    private fun generatorFor(data: ProfileData): PlanGenerator =
        if (data.trainingStyle == "NSM") nsmPlanGenerator else danielsPlanGenerator

    private fun calculateCalories(
        bodyWeight: Double,
        distanceToday: Double,
        workoutTypeToday: String?,
        distanceTomorrow: Double,
        workoutTypeTomorrow: String?,
        targetWeight: Double?,
        targetDate: LocalDate,
        today: LocalDate,
    ): CaloriesDto {
        val bmr = (bodyWeight * 24).toInt()
        val trainingBurn = (distanceToday * bodyWeight * 1.0).toInt()
        val typeToday = workoutTypeToday ?: "REST"

        val intensityBonus = when (typeToday) {
            "REST" -> 0
            "ACTIVE_RECOVERY" -> trainingBurn
            "EASY", "AR" -> trainingBurn
            "TEMPO", "PACE_RUN" -> trainingBurn
            "INTERVAL" -> trainingBurn
            "SUB_T" -> trainingBurn
            "LONG" -> trainingBurn
            "RACE" -> trainingBurn
            else -> trainingBurn
        }

        val typeTomorrow = workoutTypeTomorrow ?: "REST"
        val isHighIntensityTomorrow = typeTomorrow in listOf("INTERVAL", "LONG")
        val carbLoadingRecommended = isHighIntensityTomorrow

        val tomorrowPrep = if (isHighIntensityTomorrow) {
            (distanceTomorrow * bodyWeight * 0.3 + 200).toInt()
        } else 0

        val weightToLose: Double
        val dietDaysRemaining: Int
        val dailyDeficit: Int

        if (targetWeight == null || bodyWeight <= targetWeight) {
            dailyDeficit = 0
            weightToLose = 0.0
            dietDaysRemaining = 0
        } else {
            val dietEndDate = targetDate.minusDays(7)
            val days = ChronoUnit.DAYS.between(today, dietEndDate).toInt().coerceAtLeast(0)
            weightToLose = bodyWeight - targetWeight
            dietDaysRemaining = days

            // 롱런 전날에만 적자 면제
            val isBeforeLongRun = typeTomorrow == "LONG"
            dailyDeficit = if (isBeforeLongRun) 0 else 500
        }

        // BMR를 최저선으로 보장
        val totalRecommended = maxOf(bmr, bmr + intensityBonus + tomorrowPrep - dailyDeficit)

        return CaloriesDto(
            bmr = bmr,
            trainingBurn = trainingBurn,
            intensityBonus = intensityBonus,
            tomorrowPrep = tomorrowPrep,
            dailyDeficit = dailyDeficit,
            totalRecommended = totalRecommended,
            targetWeight = targetWeight,
            weightToLose = weightToLose,
            dietDaysRemaining = dietDaysRemaining,
            tomorrowWorkoutType = workoutTypeTomorrow,
            carbLoadingRecommended = carbLoadingRecommended,
        )
    }

    private fun getProfileData(userId: Long): ProfileData {
        val p = userProfileRepository.findByUserId(userId) ?: throw RuntimeException("Profile not found")
        return ProfileData(
            goalEvent = p.goalEvent,
            goalTimeSeconds = p.goalTimeSeconds,
            targetDate = p.targetDate,
            trainingDays = p.trainingDays,
            longRunDay = p.longRunDay,
            bodyWeight = p.bodyWeight,
            targetWeight = p.targetWeight,
            trainingStyle = p.trainingStyle ?: "DANIELS",
            recentRaceEvent = p.recentRaceEvent,
            recentRaceTimeSeconds = p.recentRaceTimeSeconds,
        )
    }
}
