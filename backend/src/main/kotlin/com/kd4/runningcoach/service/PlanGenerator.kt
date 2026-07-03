package com.kd4.runningcoach.service

import com.kd4.runningcoach.dto.ProfileData
import com.kd4.runningcoach.dto.WorkoutDto
import java.time.LocalDate

/**
 * 훈련 방법론별 플랜 생성 전략.
 * 훈련일이 아니면 null을 반환한다.
 * 레이스 당일(RACE)과 대회 이후 처리는 ScheduleService가 담당한다.
 */
interface PlanGenerator {
    fun workoutForDate(data: ProfileData, date: LocalDate, currentWeek: Int, totalWeeks: Int): WorkoutDto?
}
