package com.kd4.runningcoach.service

import com.kd4.runningcoach.config.AuthInterceptor
import com.kd4.runningcoach.dto.NotificationSettingRequest
import com.kd4.runningcoach.dto.NotificationSettingResponse
import com.kd4.runningcoach.dto.OnboardingRequest
import com.kd4.runningcoach.dto.ProfileResponse
import com.kd4.runningcoach.dto.ProfileUpdateRequest
import com.kd4.runningcoach.entity.AuthProvider
import com.kd4.runningcoach.entity.UserProfile
import com.kd4.runningcoach.repository.UserProfileRepository
import com.kd4.runningcoach.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UserService(
    private val userRepository: UserRepository,
    private val userProfileRepository: UserProfileRepository,
    private val scheduleService: ScheduleService,
    private val authInterceptor: AuthInterceptor,
) {

    private val log = LoggerFactory.getLogger(UserService::class.java)

    fun onboarding(userId: Long, request: OnboardingRequest): ProfileResponse {
        val user = userRepository.findById(userId).orElseThrow { RuntimeException("User not found") }

        val existing = userProfileRepository.findByUserId(userId)
        if (existing != null) throw RuntimeException("Profile already exists")

        RaceRecordValidator.validate(request.recentRaceEvent, request.recentRaceTimeSeconds)

        val profile = userProfileRepository.save(
            UserProfile(
                user = user,
                goalEvent = request.goalEvent,
                goalTimeSeconds = request.goalTimeSeconds,
                targetDate = request.targetDate,
                trainingDays = request.trainingDays.joinToString(","),
                longRunDay = request.longRunDay,
                bodyWeight = request.bodyWeight,
                targetWeight = request.targetWeight,
                trainingStyle = request.trainingStyle,
                recentRaceEvent = request.recentRaceEvent,
                recentRaceTimeSeconds = request.recentRaceTimeSeconds,
            )
        )
        return profile.toResponse()
    }

    fun getProfile(userId: Long): ProfileResponse {
        val profile = userProfileRepository.findByUserId(userId) ?: throw RuntimeException("Profile not found")
        return profile.toResponse()
    }

    fun updateProfile(userId: Long, request: ProfileUpdateRequest): ProfileResponse {
        val profile = userProfileRepository.findByUserId(userId) ?: throw RuntimeException("Profile not found")

        request.goalEvent?.let { profile.goalEvent = it }
        request.goalTimeSeconds?.let { profile.goalTimeSeconds = it }
        request.targetDate?.let { profile.targetDate = it }
        request.trainingDays?.let { profile.trainingDays = it.joinToString(",") }
        request.longRunDay?.let { profile.longRunDay = it }
        request.bodyWeight?.let { profile.bodyWeight = it }
        RaceRecordValidator.validate(request.recentRaceEvent, request.recentRaceTimeSeconds)
        request.trainingStyle?.let { profile.trainingStyle = it }
        // 최근 기록은 targetWeight처럼 무조건 덮어쓴다 (의도된 동작):
        // 위저드가 항상 전체 페이로드를 보내며, "최근 기록이 없어요" 선택 시 null로 기록을 지워야 한다
        profile.recentRaceEvent = request.recentRaceEvent
        profile.recentRaceTimeSeconds = request.recentRaceTimeSeconds
        profile.targetWeight = request.targetWeight

        userProfileRepository.save(profile)
        scheduleService.evictUser(userId)
        return profile.toResponse()
    }

    fun getNotificationSetting(userId: Long): NotificationSettingResponse {
        val profile = userProfileRepository.findByUserId(userId) ?: throw RuntimeException("Profile not found")
        return NotificationSettingResponse(
            enabled = profile.notificationEnabled,
            hour = profile.notificationHour,
        )
    }

    @Transactional
    fun updateNotificationSetting(userId: Long, request: NotificationSettingRequest): NotificationSettingResponse {
        val profile = userProfileRepository.findByUserId(userId) ?: throw RuntimeException("Profile not found")
        profile.notificationEnabled = request.enabled
        profile.notificationHour = request.hour
        userProfileRepository.save(profile)
        return NotificationSettingResponse(
            enabled = profile.notificationEnabled,
            hour = profile.notificationHour,
        )
    }

    @Transactional
    fun deleteUserByProviderUserId(provider: AuthProvider, providerUserId: String) {
        val user = userRepository.findByProviderAndProviderUserId(provider, providerUserId)
        if (user == null) {
            log.info("[UserService] User not found for provider={}, providerUserId={} (already deleted?)", provider, providerUserId)
            return
        }
        user.sessionToken?.let { authInterceptor.evictToken(it) }
        userProfileRepository.deleteByUserId(user.id)
        userRepository.delete(user)
        log.info("[UserService] Deleted user id={}, provider={}, providerUserId={}", user.id, provider, providerUserId)
    }

    @Transactional
    fun deleteUser(userId: Long) {
        val user = userRepository.findById(userId).orElseThrow { RuntimeException("User not found") }
        user.sessionToken?.let { authInterceptor.evictToken(it) }
        userProfileRepository.deleteByUserId(user.id)
        userRepository.delete(user)
        log.info("[UserService] Deleted user id={}", user.id)
    }

    private fun UserProfile.toResponse() = ProfileResponse(
        goalEvent = goalEvent,
        goalTimeSeconds = goalTimeSeconds,
        targetDate = targetDate,
        trainingDays = trainingDays.split(","),
        longRunDay = longRunDay,
        bodyWeight = bodyWeight,
        targetWeight = targetWeight,
        trainingStyle = trainingStyle ?: "DANIELS",
        recentRaceEvent = recentRaceEvent,
        recentRaceTimeSeconds = recentRaceTimeSeconds,
    )
}
