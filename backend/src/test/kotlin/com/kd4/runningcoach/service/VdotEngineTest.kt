package com.kd4.runningcoach.service

import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VdotEngineTest {

    private val engine = VdotEngine()

    // 다니엘스 책 공표값 기준 회귀 앵커 (VDOT 50: 5K 19:57, 10K 41:21, HM 1:31:35, M 3:10:49)
    @Nested
    inner class VdotFromRace {
        @Test
        fun `5K 19분57초는 VDOT 50 부근`() =
            assertEquals(50.0, engine.vdotFromRace(5000.0, 19 * 60 + 57), 0.7)

        @Test
        fun `10K 41분21초는 VDOT 50 부근`() =
            assertEquals(50.0, engine.vdotFromRace(10000.0, 41 * 60 + 21), 0.7)

        @Test
        fun `10K 45분은 VDOT 45 부근`() =
            assertEquals(45.3, engine.vdotFromRace(10000.0, 45 * 60), 1.0)

        @Test
        fun `극단값은 20~85로 clamp`() {
            assertEquals(85.0, engine.vdotFromRace(5000.0, 600))   // 5K 10분 (비현실)
            assertEquals(20.0, engine.vdotFromRace(5000.0, 7200))  // 5K 2시간
        }
    }

    @Nested
    inner class EquivalentRace {
        @Test
        fun `VDOT 50의 하프 등가 기록은 1시간31분35초 부근`() {
            val t = engine.equivalentRaceTimeSeconds(50.0, 21097.5)
            assertTrue(t in (5495 - 90)..(5495 + 90), "actual: $t")
        }

        @Test
        fun `등가 기록 왕복 일관성 - 10K 45분`() {
            val vdot = engine.vdotFromRace(10000.0, 2700)
            val t = engine.equivalentRaceTimeSeconds(vdot, 10000.0)
            assertTrue(t in 2690..2710, "actual: $t")
        }

        @Test
        fun `거리가 길수록 등가 페이스는 느리다`() {
            val p15 = engine.equivalentRacePaceSecPerKm(45.0, 15000.0)
            val p30 = engine.equivalentRacePaceSecPerKm(45.0, 30000.0)
            val pM = engine.equivalentRacePaceSecPerKm(45.0, 42195.0)
            assertTrue(p15 < p30 && p30 < pM, "15K=$p15, 30K=$p30, M=$pM")
        }
    }

    @Nested
    inner class TrainingPacesTest {
        // 책 VDOT 50: T 4:15/km(255초), I ~3:54/km(234초), M 4:31/km(271초)
        private val p = engine.trainingPaces(50.0)

        @Test
        fun `T 페이스는 4분15초 부근`() = assertTrue(p.tPaceSec in 250..261, "T: ${p.tPaceSec}")

        @Test
        fun `I 페이스는 3분54초 부근`() = assertTrue(p.iPaceSec in 228..240, "I: ${p.iPaceSec}")

        @Test
        fun `M 페이스는 4분31초 부근`() = assertTrue(p.mPaceSec in 265..278, "M: ${p.mPaceSec}")

        @Test
        fun `강도 순서 - R I T M E빠른쪽 E느린쪽`() {
            assertTrue(p.rPaceSec < p.iPaceSec)
            assertTrue(p.iPaceSec < p.tPaceSec)
            assertTrue(p.tPaceSec < p.mPaceSec)
            assertTrue(p.mPaceSec < p.easyFastSec)
            assertTrue(p.easyFastSec < p.easySlowSec)
        }
    }

    @Test
    fun `종목별 거리 매핑`() {
        assertEquals(5000.0, VdotEngine.raceDistanceMeters("5K"))
        assertEquals(10000.0, VdotEngine.raceDistanceMeters("10K"))
        assertEquals(21097.5, VdotEngine.raceDistanceMeters("HALF"))
        assertEquals(42195.0, VdotEngine.raceDistanceMeters("MARATHON"))
    }
}
