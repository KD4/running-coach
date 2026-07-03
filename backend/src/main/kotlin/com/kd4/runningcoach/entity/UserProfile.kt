package com.kd4.runningcoach.entity

import jakarta.persistence.*
import java.time.LocalDate

@Entity
@Table(name = "user_profiles")
class UserProfile(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    val user: User,

    @Column(nullable = false)
    var goalEvent: String,

    @Column(nullable = false)
    var goalTimeSeconds: Int,

    @Column(nullable = false)
    var targetDate: LocalDate,

    @Column(nullable = false)
    var trainingDays: String,

    @Column(nullable = false)
    var longRunDay: String,

    @Column(nullable = false)
    var bodyWeight: Double,

    var targetWeight: Double? = null,

    @Column(nullable = false)
    var notificationEnabled: Boolean = true,

    @Column(nullable = false)
    var notificationHour: Int = 8,

    // 훈련 방법론: "DANIELS" | "NSM". null이면 DANIELS (기존 사용자)
    var trainingStyle: String? = "DANIELS",

    // 최근 레이스 기록 (페이스 산출 기준). null이면 목표 시간 폴백
    var recentRaceEvent: String? = null,

    var recentRaceTimeSeconds: Int? = null,
)
