package com.kd4.runningcoach.service

import java.time.DayOfWeek

internal fun toDayOfWeek(day: String): DayOfWeek = when (day.uppercase()) {
    "MON" -> DayOfWeek.MONDAY
    "TUE" -> DayOfWeek.TUESDAY
    "WED" -> DayOfWeek.WEDNESDAY
    "THU" -> DayOfWeek.THURSDAY
    "FRI" -> DayOfWeek.FRIDAY
    "SAT" -> DayOfWeek.SATURDAY
    "SUN" -> DayOfWeek.SUNDAY
    else -> throw IllegalArgumentException("Invalid day: $day")
}
