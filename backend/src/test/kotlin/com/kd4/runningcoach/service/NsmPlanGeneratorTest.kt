package com.kd4.runningcoach.service

import com.kd4.runningcoach.dto.ProfileData
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NsmPlanGeneratorTest {

    private val gen = NsmPlanGenerator(VdotEngine())

    // 10K 45분 기록 러너
    private fun profile(
        days: String = "TUE,THU,SAT,SUN",
        longRun: String = "SUN",
        goalEvent: String = "HALF",
    ) = ProfileData(
        goalEvent = goalEvent,
        goalTimeSeconds = 100 * 60,
        targetDate = LocalDate.of(2026, 12, 20),
        trainingDays = days,
        longRunDay = longRun,
        bodyWeight = 70.0,
        trainingStyle = "NSM",
        recentRaceEvent = "10K",
        recentRaceTimeSeconds = 45 * 60,
    )

    // 2026-07-06(월) 07(화) 08(수) 09(목) 10(금) 11(토) 12(일)
    private val tue = LocalDate.of(2026, 7, 7)
    private val thu = LocalDate.of(2026, 7, 9)
    private val sat = LocalDate.of(2026, 7, 11)
    private val sun = LocalDate.of(2026, 7, 12)

    @Test
    fun `훈련일이 아니면 null`() =
        assertNull(gen.workoutForDate(profile(), LocalDate.of(2026, 7, 6), 5, 18))

    @Test
    fun `주4일 - 화요일은 6분 서브T`() {
        val w = gen.workoutForDate(profile(), tue, 5, 18)!!
        assertEquals("SUB_T", w.workoutType)
        assertTrue(w.description!!.contains("6분"), w.description)
    }

    @Test
    fun `주4일 - 목요일은 이지런, 토요일은 10분 서브T, 일요일은 롱런`() {
        assertEquals("EASY", gen.workoutForDate(profile(), thu, 5, 18)!!.workoutType)
        val satW = gen.workoutForDate(profile(), sat, 5, 18)!!
        assertEquals("SUB_T", satW.workoutType)
        assertTrue(satW.description!!.contains("10분"), satW.description)
        assertEquals("LONG", gen.workoutForDate(profile(), sun, 5, 18)!!.workoutType)
    }

    @Test
    fun `주6일이면 서브T 3회 (3분+6분+10분)`() {
        val p = profile(days = "MON,TUE,WED,THU,SAT,SUN", longRun = "SUN")
        val week = listOf(
            LocalDate.of(2026, 7, 6), tue, LocalDate.of(2026, 7, 8), thu, sat, sun,
        ).map { gen.workoutForDate(p, it, 5, 18)!! }
        assertEquals(3, week.count { it.workoutType == "SUB_T" })
        assertTrue(week.any { it.description!!.contains("3분") })
        assertTrue(week.any { it.description!!.contains("6분") })
        assertTrue(week.any { it.description!!.contains("10분") })
    }

    @Test
    fun `반복 횟수 진행 - 6분 세션 입문 3회, 적응 5회`() {
        assertTrue(gen.workoutForDate(profile(), tue, 2, 18)!!.description!!.contains("3회"))
        assertTrue(gen.workoutForDate(profile(), tue, 10, 18)!!.description!!.contains("5회"))
    }

    @Test
    fun `대회까지 6주 이하 플랜은 기본 단계(4회)부터 시작`() {
        // totalWeeks=5, currentWeek=1 → weeksToRace=4 (하프 준비기지만 화요일 6분 세션은 유지됨)
        assertTrue(gen.workoutForDate(profile(), tue, 1, 5)!!.description!!.contains("4회"))
    }

    @Test
    fun `서브T 페이스는 현재 기록 기반 - 10K 45분이면 6분 세션 4분44초~5분00초`() {
        val w = gen.workoutForDate(profile(), tue, 5, 18)!!
        val sec = paceToSec(w.paceTarget!!)
        assertTrue(sec in 284..300, "actual: $sec (${w.paceTarget})")
    }

    @Test
    fun `마라톤 6주 전부터 롱런에 M페이스 블록`() {
        val p = profile(goalEvent = "MARATHON")
        val w = gen.workoutForDate(p, sun, 12, 18)!!  // weeksToRace = 6
        assertEquals("LONG", w.workoutType)
        assertTrue(w.description!!.contains("마라톤 페이스"), w.description)
    }

    @Test
    fun `하프 준비기(6주 전~)에는 10분 서브T 자리가 레이스 페이스 반복으로`() {
        val w = gen.workoutForDate(profile(), sat, 14, 18)!!  // weeksToRace = 4
        assertEquals("PACE_RUN", w.workoutType)
    }

    @Test
    fun `테이퍼(마지막 2주) - 서브T는 6분 입문 볼륨 1회만, 롱런 없음`() {
        val tueW = gen.workoutForDate(profile(), tue, 17, 18)!!  // weeksToRace = 1
        assertEquals("SUB_T", tueW.workoutType)
        assertTrue(tueW.description!!.contains("3회"), tueW.description)
        assertEquals("EASY", gen.workoutForDate(profile(), sat, 17, 18)!!.workoutType)
        assertEquals("EASY", gen.workoutForDate(profile(), sun, 17, 18)!!.workoutType)
    }

    @Test
    fun `이지런은 페이스 범위와 심박 안내를 포함`() {
        val w = gen.workoutForDate(profile(), thu, 5, 18)!!
        assertTrue(w.paceTarget!!.contains("~"), w.paceTarget)
        assertTrue(w.description!!.contains("최대심박 70%"), w.description)
    }

    @Test
    fun `기록이 없으면 목표 시간 폴백`() {
        val p = profile().copy(recentRaceEvent = null, recentRaceTimeSeconds = null)
        assertNotNull(gen.workoutForDate(p, tue, 5, 18))
    }

    private fun paceToSec(pace: String): Int {
        val first = pace.split("/", "~").first().trim()
        val (m, s) = first.split(":").map { it.toInt() }
        return m * 60 + s
    }
}
