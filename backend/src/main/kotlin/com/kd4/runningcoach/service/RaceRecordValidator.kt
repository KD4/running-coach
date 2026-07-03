package com.kd4.runningcoach.service

/** 최근 레이스 기록의 종목별 현실 범위 검증 */
object RaceRecordValidator {

    private val RANGES = mapOf(
        "5K" to (12 * 60..60 * 60),
        "10K" to (25 * 60..120 * 60),
        "HALF" to (55 * 60..210 * 60),
        "MARATHON" to (120 * 60..480 * 60),
    )

    /** event/time 중 하나라도 null이면 검증 생략 (기록 미입력 허용) */
    fun validate(event: String?, timeSeconds: Int?) {
        if (event == null || timeSeconds == null) return
        val range = RANGES[event]
            ?: throw IllegalArgumentException("Invalid recentRaceEvent: $event")
        require(timeSeconds in range) {
            "recentRaceTimeSeconds out of range for $event: $timeSeconds"
        }
    }
}
