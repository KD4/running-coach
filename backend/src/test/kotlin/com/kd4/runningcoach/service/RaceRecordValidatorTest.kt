package com.kd4.runningcoach.service

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class RaceRecordValidatorTest {

    @Test
    fun `null이면 통과 - 기록 미입력 허용`() {
        RaceRecordValidator.validate(null, null)
        RaceRecordValidator.validate("10K", null)
        RaceRecordValidator.validate(null, 2700)
    }

    @Test
    fun `종목별 현실 범위는 통과`() {
        RaceRecordValidator.validate("5K", 20 * 60)
        RaceRecordValidator.validate("10K", 45 * 60)
        RaceRecordValidator.validate("HALF", 100 * 60)
        RaceRecordValidator.validate("MARATHON", 4 * 3600)
    }

    @Test
    fun `범위 밖이면 IllegalArgumentException`() {
        assertThrows<IllegalArgumentException> { RaceRecordValidator.validate("5K", 11 * 60) }       // 너무 빠름
        assertThrows<IllegalArgumentException> { RaceRecordValidator.validate("5K", 61 * 60) }       // 너무 느림
        assertThrows<IllegalArgumentException> { RaceRecordValidator.validate("MARATHON", 3600) }    // 1시간 마라톤
    }

    @Test
    fun `알 수 없는 종목이면 IllegalArgumentException`() {
        assertThrows<IllegalArgumentException> { RaceRecordValidator.validate("100M", 10) }
    }
}
