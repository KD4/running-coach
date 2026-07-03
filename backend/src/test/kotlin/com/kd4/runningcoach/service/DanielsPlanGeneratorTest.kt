package com.kd4.runningcoach.service

import com.kd4.runningcoach.dto.ProfileData
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DanielsPlanGeneratorTest {

    private val gen = DanielsPlanGenerator(VdotEngine(), PaceCalculator())

    // 10K 45분 기록 러너, 화목토일(일=롱런) 훈련
    private fun profile(goalEvent: String = "HALF") = ProfileData(
        goalEvent = goalEvent,
        goalTimeSeconds = 100 * 60,
        targetDate = LocalDate.of(2026, 12, 20),
        trainingDays = "TUE,THU,SAT,SUN",
        longRunDay = "SUN",
        bodyWeight = 70.0,
        trainingStyle = "DANIELS",
        recentRaceEvent = "10K",
        recentRaceTimeSeconds = 45 * 60,
    )

    // 2026-07-07(화), 07-09(목), 07-11(토), 07-12(일), 07-13(월)

    @Test
    fun `훈련일이 아니면 null`() {
        assertNull(gen.workoutForDate(profile(), LocalDate.of(2026, 7, 13), 5, 18))
    }

    @Test
    fun `롱런 요일은 LONG`() {
        val w = gen.workoutForDate(profile(), LocalDate.of(2026, 7, 12), 5, 18)
        assertNotNull(w)
        assertEquals("LONG", w.workoutType)
    }

    @Test
    fun `훈련일에는 운동이 배정된다`() {
        val w = gen.workoutForDate(profile(), LocalDate.of(2026, 7, 7), 5, 18)
        assertNotNull(w)
        assertTrue(w.distanceKm > 0)
        assertNotNull(w.paceTarget)
    }

    @Test
    fun `페이스는 기록 기반 VDOT로 산출된다 - 기록이 좋을수록 빠른 페이스`() {
        val slow = gen.workoutForDate(profile(), LocalDate.of(2026, 7, 12), 5, 18)!!
        val fastProfile = profile().copy(recentRaceTimeSeconds = 38 * 60)
        val fast = gen.workoutForDate(fastProfile, LocalDate.of(2026, 7, 12), 5, 18)!!
        assertTrue(paceToSec(fast.paceTarget!!) < paceToSec(slow.paceTarget!!))
    }

    @Test
    fun `기록이 없으면 목표 시간 폴백으로 동작한다`() {
        val noRecord = profile().copy(recentRaceEvent = null, recentRaceTimeSeconds = null)
        val w = gen.workoutForDate(noRecord, LocalDate.of(2026, 7, 7), 5, 18)
        assertNotNull(w)
    }

    private fun paceToSec(pace: String): Int {
        val first = pace.split("/", "~").first().trim()
        val (m, s) = first.split(":").map { it.toInt() }
        return m * 60 + s
    }
}
