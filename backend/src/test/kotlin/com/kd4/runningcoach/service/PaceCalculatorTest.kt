package com.kd4.runningcoach.service

import com.kd4.runningcoach.service.PaceCalculator.Level
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import java.time.LocalDate
import kotlin.test.assertEquals

class PaceCalculatorTest {

    private val calc = PaceCalculator()

    // ──────────────────────────────────────────────
    //  레이스 거리 매핑
    // ──────────────────────────────────────────────

    @Nested
    inner class RaceDistanceKm {
        @Test
        fun `10K는 10km`() = assertEquals(10.0, calc.raceDistanceKm("10K"))

        @Test
        fun `HALF는 21_0975km`() = assertEquals(21.0975, calc.raceDistanceKm("HALF"))

        @Test
        fun `MARATHON은 42_195km`() = assertEquals(42.195, calc.raceDistanceKm("MARATHON"))

        @Test
        fun `알 수 없는 종목은 마라톤 거리`() = assertEquals(42.195, calc.raceDistanceKm("UNKNOWN"))

        @Test
        fun `5K는 5km`() = assertEquals(5.0, calc.raceDistanceKm("5K"))
    }

    // ──────────────────────────────────────────────
    //  레벨 판별
    // ──────────────────────────────────────────────

    @Nested
    inner class DetermineLevel {
        @Test
        fun `9분 페이스 이상은 BEGINNER`() {
            assertEquals(Level.BEGINNER, calc.determineLevel(540))
            assertEquals(Level.BEGINNER, calc.determineLevel(600))
        }

        @Test
        fun `6분30초 미만은 ADVANCED`() {
            assertEquals(Level.ADVANCED, calc.determineLevel(389))
            assertEquals(Level.ADVANCED, calc.determineLevel(300))
        }

        @Test
        fun `그 사이는 INTERMEDIATE`() {
            assertEquals(Level.INTERMEDIATE, calc.determineLevel(390))
            assertEquals(Level.INTERMEDIATE, calc.determineLevel(450))
            assertEquals(Level.INTERMEDIATE, calc.determineLevel(539))
        }
    }

    // ──────────────────────────────────────────────
    //  formatPace
    // ──────────────────────────────────────────────

    @Nested
    inner class FormatPace {
        @Test
        fun `341초 = 5분41초`() = assertEquals("5:41", PaceCalculator.formatPace(341))

        @Test
        fun `300초 = 5분00초`() = assertEquals("5:00", PaceCalculator.formatPace(300))

        @Test
        fun `600초 = 10분00초`() = assertEquals("10:00", PaceCalculator.formatPace(600))

        @Test
        fun `65초 = 1분05초`() = assertEquals("1:05", PaceCalculator.formatPace(65))
    }

    // ──────────────────────────────────────────────
    //  IntervalSpec
    // ──────────────────────────────────────────────

    @Nested
    inner class IntervalSpecTest {

        @Test
        fun `totalKm = 워밍업2km + 인터벌구간 + 쿨다운1km`() {
            val spec = PaceCalculator.IntervalSpec(400, 8, 200)
            assertEquals(7.6, spec.totalKm())
        }

        @Test
        fun `1000m x 5회 400m 회복`() {
            val spec = PaceCalculator.IntervalSpec(1000, 5, 400)
            assertEquals(9.6, spec.totalKm())
        }

        @Test
        fun `description 포맷`() {
            val spec = PaceCalculator.IntervalSpec(800, 6, 400)
            assertEquals("800m × 6개, 세트 간 400m 회복 조깅", spec.description())
        }
    }

    // ──────────────────────────────────────────────
    //  determinePlanType — 통합 플랜 선택
    // ──────────────────────────────────────────────

    @Nested
    inner class DeterminePlanTypeTest {

        private val raceDay = LocalDate.of(2026, 6, 1)

        @Test
        fun `대회 3주 전 = 18주 플랜의 Week 16`() {
            val sel = calc.determinePlanType(raceDay, raceDay.minusWeeks(3))
            assertAll(
                { assertEquals(18, sel.totalWeeks) },
                { assertEquals(16, sel.currentWeek) },
            )
        }

        @Test
        fun `대회 10주 전 = 18주 플랜의 Week 9`() {
            val sel = calc.determinePlanType(raceDay, raceDay.minusWeeks(10))
            assertAll(
                { assertEquals(18, sel.totalWeeks) },
                { assertEquals(9, sel.currentWeek) },
            )
        }

        @Test
        fun `대회 18주 전 = 18주 플랜의 Week 1`() {
            val sel = calc.determinePlanType(raceDay, raceDay.minusWeeks(18))
            assertAll(
                { assertEquals(18, sel.totalWeeks) },
                { assertEquals(1, sel.currentWeek) },
            )
        }

        @Test
        fun `대회 1주 전 = 18주 플랜의 Week 18`() {
            val sel = calc.determinePlanType(raceDay, raceDay.minusWeeks(1))
            assertAll(
                { assertEquals(18, sel.totalWeeks) },
                { assertEquals(18, sel.currentWeek) },
            )
        }

        @Test
        fun `12주 → 13주 사이 전환 없이 주차 연속`() {
            val at13 = calc.determinePlanType(raceDay, raceDay.minusWeeks(13))
            val at12 = calc.determinePlanType(raceDay, raceDay.minusWeeks(12))
            assertEquals(at13.currentWeek + 1, at12.currentWeek)
            assertEquals(at13.totalWeeks, at12.totalWeeks)
        }

        // --- 통합 플랜: 19주+ = 5주 사이클 + 18주 메인 ---

        @Test
        fun `대회 19주 전 = 통합 23주 플랜, Week 5 (사이클 마지막)`() {
            val sel = calc.determinePlanType(raceDay, raceDay.minusWeeks(19))
            assertAll(
                { assertEquals(23, sel.totalWeeks) },  // 5주 사이클 + 18주 메인
                { assertEquals(5, sel.currentWeek) },
            )
        }

        @Test
        fun `대회 23주 전 = 통합 23주 플랜, Week 1`() {
            val sel = calc.determinePlanType(raceDay, raceDay.minusWeeks(23))
            assertAll(
                { assertEquals(23, sel.totalWeeks) },
                { assertEquals(1, sel.currentWeek) },
            )
        }

        @Test
        fun `대회 25주 전 = 통합 28주 플랜 (10주 사이클 + 18주 메인)`() {
            val sel = calc.determinePlanType(raceDay, raceDay.minusWeeks(25))
            assertAll(
                { assertEquals(28, sel.totalWeeks) },  // ceil(7/5)*5 = 10 + 18
                { assertEquals(4, sel.currentWeek) },   // 28-25+1 = 4
            )
        }

        @Test
        fun `대회 28주 전 = 통합 28주 플랜, Week 1`() {
            val sel = calc.determinePlanType(raceDay, raceDay.minusWeeks(28))
            assertAll(
                { assertEquals(28, sel.totalWeeks) },
                { assertEquals(1, sel.currentWeek) },
            )
        }

        @Test
        fun `5주 윈도우 내 totalWeeks 안정적`() {
            // 19~23주 전: 모두 totalWeeks = 23
            for (w in 19..23) {
                val sel = calc.determinePlanType(raceDay, raceDay.minusWeeks(w.toLong()))
                assertEquals(23, sel.totalWeeks, "대회 ${w}주 전 totalWeeks")
            }
            // 24~28주 전: 모두 totalWeeks = 28
            for (w in 24..28) {
                val sel = calc.determinePlanType(raceDay, raceDay.minusWeeks(w.toLong()))
                assertEquals(28, sel.totalWeeks, "대회 ${w}주 전 totalWeeks")
            }
        }

        @Test
        fun `사이클 구간 내 currentWeek 연속 증가`() {
            // 23주→22주→...→19주 = Week 1→2→...→5
            for (w in 23 downTo 19) {
                val sel = calc.determinePlanType(raceDay, raceDay.minusWeeks(w.toLong()))
                assertEquals(23 - w + 1, sel.currentWeek, "대회 ${w}주 전 currentWeek")
            }
        }
    }

    // ──────────────────────────────────────────────
    //  determinePhase — 통합 플랜 페이즈 결정
    // ──────────────────────────────────────────────

    @Nested
    inner class DeterminePhaseTest {

        @Test
        fun `18주 플랜 - 페이즈 분배`() {
            assertEquals("BASE_FOUNDATION", calc.determinePhase(1, 18))
            assertEquals("BASE_SPEED", calc.determinePhase(6, 18))
            assertEquals("DEVELOP", calc.determinePhase(7, 18))
            assertEquals("DEVELOP", calc.determinePhase(12, 18))
            assertEquals("PEAK", calc.determinePhase(13, 18))
            assertEquals("PEAK", calc.determinePhase(16, 18))
            assertEquals("TAPER", calc.determinePhase(17, 18))
            assertEquals("TAPER", calc.determinePhase(18, 18))
        }

        @Test
        fun `23주 플랜 - 사이클 5주 + 메인 18주`() {
            // Week 1-5: 사이클
            assertEquals("CYCLE_SPEED", calc.determinePhase(1, 23))
            assertEquals("CYCLE_THRESHOLD", calc.determinePhase(2, 23))
            assertEquals("CYCLE_VO2MAX", calc.determinePhase(3, 23))
            assertEquals("CYCLE_RACE_PACE", calc.determinePhase(4, 23))
            assertEquals("CYCLE_RECOVERY", calc.determinePhase(5, 23))
            // Week 6-23: 메인 (mainWeek 1-18)
            assertEquals("BASE_FOUNDATION", calc.determinePhase(6, 23))       // mainWeek 1
            assertEquals("BASE_SPEED", calc.determinePhase(11, 23))      // mainWeek 6
            assertEquals("DEVELOP", calc.determinePhase(12, 23))   // mainWeek 7
            assertEquals("DEVELOP", calc.determinePhase(17, 23))   // mainWeek 12
            assertEquals("PEAK", calc.determinePhase(18, 23))      // mainWeek 13
            assertEquals("PEAK", calc.determinePhase(21, 23))      // mainWeek 16
            assertEquals("TAPER", calc.determinePhase(22, 23))     // mainWeek 17
            assertEquals("TAPER", calc.determinePhase(23, 23))     // mainWeek 18
        }

        @Test
        fun `28주 플랜 - 사이클 10주 반복 + 메인 18주`() {
            // Week 1-5: 첫 번째 사이클
            assertEquals("CYCLE_SPEED", calc.determinePhase(1, 28))
            assertEquals("CYCLE_RECOVERY", calc.determinePhase(5, 28))
            // Week 6-10: 두 번째 사이클 (반복)
            assertEquals("CYCLE_SPEED", calc.determinePhase(6, 28))
            assertEquals("CYCLE_RECOVERY", calc.determinePhase(10, 28))
            // Week 11-28: 메인 18주
            assertEquals("BASE_FOUNDATION", calc.determinePhase(11, 28))      // mainWeek 1
            assertEquals("TAPER", calc.determinePhase(28, 28))     // mainWeek 18
        }
    }
}
