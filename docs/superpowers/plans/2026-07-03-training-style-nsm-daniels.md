# 훈련 스타일 (NSM / 다니엘스) 선택 기능 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 사용자가 다니엘스/NSM 훈련 방법론을 선택하고, 최근 레이스 기록(5K~마라톤) 기반 VDOT로 훈련 페이스를 산출해 방법론별 스케줄을 제공한다.

**Architecture:** 공용 계산 코어 `VdotEngine`(Daniels-Gilbert 공식) + `PlanGenerator` 인터페이스로 방법론 분리. 기존 `PaceCalculator.generatePlan`/`ScheduleService.getPattern`은 `DanielsPlanGenerator`로 이관, `NsmPlanGenerator` 신규. 스케줄은 기존처럼 요청 시 동적 계산(DB 저장 없음).

**Tech Stack:** Backend Kotlin + Spring Boot + JPA(JUnit5/kotlin.test), Frontend React + TS + `@toss/tds-mobile` (apps-in-toss WebView).

**Spec:** `docs/superpowers/specs/2026-07-03-training-style-nsm-daniels-design.md`

## Global Constraints

- 백엔드 테스트: `cd /Users/kanggwanwoo/running-coach/backend && ./gradlew test`
- 프론트 타입체크: `cd /Users/kanggwanwoo/running-coach/frontend && npx tsc -b` (테스트 프레임워크 없음 — 타입체크가 검증 수단)
- 사용자 노출 문구는 전부 한국어, 해요체 (기존 카피 톤 유지)
- 환경변수/민감정보 하드코딩 금지 (이번 작업엔 해당 없음 — 새 설정값 없음)
- 훈련 스타일 값: `"DANIELS"` / `"NSM"` (String — 기존 `goalEvent`가 String 컬럼인 코드베이스 관례를 따름, Kotlin enum 미사용)
- 종목 값: `"5K"` / `"10K"` / `"HALF"` / `"MARATHON"` (5K는 최근 기록 입력 전용, goalEvent는 기존 3종 유지)
- DB 신규 컬럼은 전부 **nullable** (ddl-auto가 기존 데이터 있는 테이블에 not-null 추가 시 실패 가능). 코드에서 `trainingStyle ?: "DANIELS"` 폴백
- 기존 사용자 무중단: `recentRaceTimeSeconds == null`이면 `goalEvent`/`goalTimeSeconds`를 임시 기록으로 사용
- 커밋 메시지는 저장소 관례대로 짧은 한국어 + 아래 트레일러:
  `Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>`

---

### Task 1: VdotEngine — Daniels-Gilbert 공식 계산 코어

**Files:**
- Create: `backend/src/main/kotlin/com/kd4/runningcoach/service/VdotEngine.kt`
- Test: `backend/src/test/kotlin/com/kd4/runningcoach/service/VdotEngineTest.kt`

**Interfaces:**
- Consumes: 없음 (순수 계산)
- Produces (이후 태스크가 사용):
  - `fun vdotFromRace(distanceMeters: Double, timeSeconds: Int): Double` — 20.0~85.0 clamp
  - `fun equivalentRaceTimeSeconds(vdot: Double, distanceMeters: Double): Int`
  - `fun equivalentRacePaceSecPerKm(vdot: Double, distanceMeters: Double): Int`
  - `fun trainingPaces(vdot: Double): TrainingPaces` — `data class TrainingPaces(easyFastSec: Int, easySlowSec: Int, mPaceSec: Int, tPaceSec: Int, iPaceSec: Int, rPaceSec: Int)`
  - `VdotEngine.raceDistanceMeters(event: String): Double` (companion)

- [ ] **Step 1: 실패하는 테스트 작성**

`backend/src/test/kotlin/com/kd4/runningcoach/service/VdotEngineTest.kt`:

```kotlin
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
```

- [ ] **Step 2: 테스트 실패 확인**

Run: `cd /Users/kanggwanwoo/running-coach/backend && ./gradlew test --tests "com.kd4.runningcoach.service.VdotEngineTest"`
Expected: 컴파일 실패 (`Unresolved reference: VdotEngine`)

- [ ] **Step 3: VdotEngine 구현**

`backend/src/main/kotlin/com/kd4/runningcoach/service/VdotEngine.kt`:

```kotlin
package com.kd4.runningcoach.service

import org.springframework.stereotype.Component
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Daniels-Gilbert 공식 기반 VDOT 계산 엔진.
 * - VO2(v) = -4.60 + 0.182258v + 0.000104v²  (v: m/min)
 * - %VO2max(t) = 0.8 + 0.1894393e^(-0.012778t) + 0.2989558e^(-0.1932605t)  (t: 분)
 * - VDOT = VO2 / %VO2max
 */
@Component
class VdotEngine {

    data class TrainingPaces(
        val easyFastSec: Int,   // E 페이스 빠른 쪽 (VDOT 74%) — 상한선
        val easySlowSec: Int,   // E 페이스 느린 쪽 (VDOT 62%)
        val mPaceSec: Int,      // 마라톤 등가 레이스 페이스
        val tPaceSec: Int,      // 역치 (VDOT 88%)
        val iPaceSec: Int,      // 인터벌 (VDOT 98%)
        val rPaceSec: Int,      // 레피티션 (VDOT 110%)
    )

    /** 레이스 기록 → VDOT (20~85 clamp) */
    fun vdotFromRace(distanceMeters: Double, timeSeconds: Int): Double =
        rawVdot(distanceMeters, timeSeconds / 60.0).coerceIn(MIN_VDOT, MAX_VDOT)

    /** 같은 VDOT로 해당 거리를 레이스할 때의 예상 기록(초). 이분 탐색 */
    fun equivalentRaceTimeSeconds(vdot: Double, distanceMeters: Double): Int {
        var lo = 4.0    // 분
        var hi = 720.0
        repeat(60) {
            val mid = (lo + hi) / 2
            // 시간이 짧을수록 VDOT가 높으므로, 추정 VDOT가 목표보다 높으면 시간을 늘린다
            if (rawVdot(distanceMeters, mid) > vdot) lo = mid else hi = mid
        }
        return ((lo + hi) / 2 * 60).roundToInt()
    }

    /** 등가 레이스 페이스 (초/km) */
    fun equivalentRacePaceSecPerKm(vdot: Double, distanceMeters: Double): Int {
        val t = equivalentRaceTimeSeconds(vdot, distanceMeters)
        return (t / (distanceMeters / 1000.0)).roundToInt()
    }

    /** 다니엘스 강도별 훈련 페이스 */
    fun trainingPaces(vdot: Double): TrainingPaces = TrainingPaces(
        easyFastSec = paceAtPercent(vdot, 0.74),
        easySlowSec = paceAtPercent(vdot, 0.62),
        mPaceSec = equivalentRacePaceSecPerKm(vdot, 42195.0),
        tPaceSec = paceAtPercent(vdot, 0.88),
        iPaceSec = paceAtPercent(vdot, 0.98),
        rPaceSec = paceAtPercent(vdot, 1.10),
    )

    private fun rawVdot(distanceMeters: Double, minutes: Double): Double {
        val velocity = distanceMeters / minutes  // m/min
        return vo2AtVelocity(velocity) / fractionOfVo2Max(minutes)
    }

    private fun vo2AtVelocity(v: Double): Double = -4.60 + 0.182258 * v + 0.000104 * v * v

    private fun fractionOfVo2Max(minutes: Double): Double =
        0.8 + 0.1894393 * exp(-0.012778 * minutes) + 0.2989558 * exp(-0.1932605 * minutes)

    /** vo2AtVelocity의 역함수 (근의 공식) → 속도 m/min */
    private fun velocityAtVo2(vo2: Double): Double =
        (-0.182258 + sqrt(0.182258 * 0.182258 + 4 * 0.000104 * (vo2 + 4.60))) / (2 * 0.000104)

    /** VDOT의 percent 강도에 해당하는 페이스 (초/km) */
    private fun paceAtPercent(vdot: Double, percent: Double): Int {
        val v = velocityAtVo2(vdot * percent)
        return (60_000.0 / v).roundToInt()
    }

    companion object {
        const val MIN_VDOT = 20.0
        const val MAX_VDOT = 85.0

        fun raceDistanceMeters(event: String): Double = when (event) {
            "5K" -> 5000.0
            "10K" -> 10000.0
            "HALF" -> 21097.5
            else -> 42195.0
        }
    }
}
```

- [ ] **Step 4: 테스트 통과 확인**

Run: `cd /Users/kanggwanwoo/running-coach/backend && ./gradlew test --tests "com.kd4.runningcoach.service.VdotEngineTest"`
Expected: PASS (전체 그린). 실패 시 허용 오차 조정 전에 공식 구현부터 재검토할 것 — 앵커값은 다니엘스 책 공표값이다.

- [ ] **Step 5: 커밋**

```bash
cd /Users/kanggwanwoo/running-coach
git add backend/src/main/kotlin/com/kd4/runningcoach/service/VdotEngine.kt backend/src/test/kotlin/com/kd4/runningcoach/service/VdotEngineTest.kt
git commit -m "$(cat <<'EOF'
VDOT 엔진 추가 (Daniels-Gilbert 공식)

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>
EOF
)"
```

---

### Task 2: 입력 모델 확장 — 엔티티/DTO/UserService/검증

**Files:**
- Modify: `backend/src/main/kotlin/com/kd4/runningcoach/entity/UserProfile.kt`
- Modify: `backend/src/main/kotlin/com/kd4/runningcoach/dto/UserDtos.kt`
- Modify: `backend/src/main/kotlin/com/kd4/runningcoach/dto/ScheduleDtos.kt` (ProfileData, Guest 요청 2종)
- Modify: `backend/src/main/kotlin/com/kd4/runningcoach/service/UserService.kt`
- Modify: `backend/src/main/kotlin/com/kd4/runningcoach/service/VdotEngine.kt` (`vdotForProfile` 추가)
- Create: `backend/src/main/kotlin/com/kd4/runningcoach/service/RaceRecordValidator.kt`
- Test: `backend/src/test/kotlin/com/kd4/runningcoach/service/RaceRecordValidatorTest.kt`

**Interfaces:**
- Consumes: `VdotEngine.vdotFromRace`, `VdotEngine.raceDistanceMeters`
- Produces:
  - `ProfileData`에 `trainingStyle: String = "DANIELS"`, `recentRaceEvent: String? = null`, `recentRaceTimeSeconds: Int? = null`
  - `VdotEngine.vdotForProfile(data: ProfileData): Double` — 기록 없으면 목표 시간 폴백
  - `RaceRecordValidator.validate(event: String?, timeSeconds: Int?)` — 범위 밖이면 `IllegalArgumentException`

- [ ] **Step 1: 검증기 실패 테스트 작성**

`backend/src/test/kotlin/com/kd4/runningcoach/service/RaceRecordValidatorTest.kt`:

```kotlin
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
```

- [ ] **Step 2: 테스트 실패 확인**

Run: `cd /Users/kanggwanwoo/running-coach/backend && ./gradlew test --tests "com.kd4.runningcoach.service.RaceRecordValidatorTest"`
Expected: 컴파일 실패 (`Unresolved reference: RaceRecordValidator`)

- [ ] **Step 3: 구현**

`backend/src/main/kotlin/com/kd4/runningcoach/service/RaceRecordValidator.kt`:

```kotlin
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
```

`entity/UserProfile.kt` — `notificationHour` 필드 아래에 추가 (전부 nullable — Global Constraints 참고):

```kotlin
    // 훈련 방법론: "DANIELS" | "NSM". null이면 DANIELS (기존 사용자)
    var trainingStyle: String? = "DANIELS",

    // 최근 레이스 기록 (페이스 산출 기준). null이면 목표 시간 폴백
    var recentRaceEvent: String? = null,

    var recentRaceTimeSeconds: Int? = null,
```

`dto/UserDtos.kt` — 세 DTO 모두에 필드 추가:

```kotlin
data class OnboardingRequest(
    val goalEvent: String,
    val goalTimeSeconds: Int,
    val targetDate: LocalDate,
    val trainingDays: List<String>,
    val longRunDay: String,
    val bodyWeight: Double,
    val targetWeight: Double? = null,
    val trainingStyle: String = "DANIELS",
    val recentRaceEvent: String? = null,
    val recentRaceTimeSeconds: Int? = null,
)

data class ProfileResponse(
    val goalEvent: String,
    val goalTimeSeconds: Int,
    val targetDate: LocalDate,
    val trainingDays: List<String>,
    val longRunDay: String,
    val bodyWeight: Double,
    val targetWeight: Double? = null,
    val trainingStyle: String = "DANIELS",
    val recentRaceEvent: String? = null,
    val recentRaceTimeSeconds: Int? = null,
)

data class ProfileUpdateRequest(
    val goalEvent: String?,
    val goalTimeSeconds: Int?,
    val targetDate: LocalDate?,
    val trainingDays: List<String>?,
    val longRunDay: String?,
    val bodyWeight: Double?,
    val targetWeight: Double? = null,
    val trainingStyle: String? = null,
    val recentRaceEvent: String? = null,
    val recentRaceTimeSeconds: Int? = null,
)
```

`dto/ScheduleDtos.kt` — `ProfileData`와 Guest 요청 2종에 동일 필드 추가. `ProfileData`:

```kotlin
data class ProfileData(
    val goalEvent: String,
    val goalTimeSeconds: Int,
    val targetDate: LocalDate,
    val trainingDays: String,   // comma-separated: "TUE,THU,SAT"
    val longRunDay: String,
    val bodyWeight: Double,
    val targetWeight: Double? = null,
    val trainingStyle: String = "DANIELS",
    val recentRaceEvent: String? = null,
    val recentRaceTimeSeconds: Int? = null,
)
```

`GuestTodayRequest`/`GuestMonthlyRequest` 각각에 아래 3필드를 추가하고 `toProfileData()`에서 그대로 전달:

```kotlin
    val trainingStyle: String = "DANIELS",
    val recentRaceEvent: String? = null,
    val recentRaceTimeSeconds: Int? = null,
```

```kotlin
    // toProfileData() 안에 추가
        trainingStyle = trainingStyle,
        recentRaceEvent = recentRaceEvent,
        recentRaceTimeSeconds = recentRaceTimeSeconds,
```

`service/VdotEngine.kt` — 클래스 안에 추가 (import `com.kd4.runningcoach.dto.ProfileData`):

```kotlin
    /** 프로필의 유효 기록(최근 기록, 없으면 목표 시간)으로 VDOT 산출 */
    fun vdotForProfile(data: ProfileData): Double {
        val hasRecord = data.recentRaceEvent != null && data.recentRaceTimeSeconds != null
        val event = if (hasRecord) data.recentRaceEvent!! else data.goalEvent
        val time = if (hasRecord) data.recentRaceTimeSeconds!! else data.goalTimeSeconds
        return vdotFromRace(raceDistanceMeters(event), time)
    }
```

`service/UserService.kt`:
- `onboarding()`: `UserProfile(...)` 생성 인자에 추가 + 저장 전 검증:

```kotlin
        RaceRecordValidator.validate(request.recentRaceEvent, request.recentRaceTimeSeconds)
```

```kotlin
                trainingStyle = request.trainingStyle,
                recentRaceEvent = request.recentRaceEvent,
                recentRaceTimeSeconds = request.recentRaceTimeSeconds,
```

- `updateProfile()`: `profile.targetWeight = request.targetWeight` 라인 위에 추가:

```kotlin
        RaceRecordValidator.validate(request.recentRaceEvent, request.recentRaceTimeSeconds)
        request.trainingStyle?.let { profile.trainingStyle = it }
        profile.recentRaceEvent = request.recentRaceEvent
        profile.recentRaceTimeSeconds = request.recentRaceTimeSeconds
```

- `toResponse()`에 추가:

```kotlin
        trainingStyle = trainingStyle ?: "DANIELS",
        recentRaceEvent = recentRaceEvent,
        recentRaceTimeSeconds = recentRaceTimeSeconds,
```

- [ ] **Step 4: GlobalExceptionHandler 확인**

`backend/src/main/kotlin/com/kd4/runningcoach/config/GlobalExceptionHandler.kt`를 읽고 `IllegalArgumentException` 핸들러가 없으면 400 응답 핸들러를 기존 스타일에 맞춰 추가한다 (기존 핸들러의 응답 포맷을 그대로 따를 것).

- [ ] **Step 5: 전체 테스트 통과 확인**

Run: `cd /Users/kanggwanwoo/running-coach/backend && ./gradlew test`
Expected: PASS (RaceRecordValidatorTest 포함 전체 그린)

- [ ] **Step 6: 커밋**

```bash
cd /Users/kanggwanwoo/running-coach
git add backend/src
git commit -m "$(cat <<'EOF'
훈련 스타일/최근 기록 입력 모델 추가

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>
EOF
)"
```

---

### Task 3: PlanGenerator 인터페이스 + DanielsPlanGenerator 이관

기존 로직을 **동작 변경 없이** 이관하되, 페이스 산출만 오프셋 근사 → VDOT 공식으로 교체한다.

**Files:**
- Create: `backend/src/main/kotlin/com/kd4/runningcoach/service/PlanGenerator.kt`
- Create: `backend/src/main/kotlin/com/kd4/runningcoach/service/Days.kt`
- Create: `backend/src/main/kotlin/com/kd4/runningcoach/service/DanielsPlanGenerator.kt`
- Modify: `backend/src/main/kotlin/com/kd4/runningcoach/service/PaceCalculator.kt` (generatePlan 계열 삭제)
- Modify: `backend/src/test/kotlin/com/kd4/runningcoach/service/PaceCalculatorTest.kt`
- Test: `backend/src/test/kotlin/com/kd4/runningcoach/service/DanielsPlanGeneratorTest.kt`

**Interfaces:**
- Consumes: `VdotEngine.vdotForProfile`, `VdotEngine.trainingPaces`, `PaceCalculator.determinePhase/determineLevel/VdotPaces/WeeklyPlan/IntervalSpec/Level`
- Produces:
  - `interface PlanGenerator { fun workoutForDate(data: ProfileData, date: LocalDate, currentWeek: Int, totalWeeks: Int): WorkoutDto? }`
  - `internal fun toDayOfWeek(day: String): DayOfWeek` (Days.kt 톱레벨)
  - `DanielsPlanGenerator : PlanGenerator` (@Component)

- [ ] **Step 1: 인터페이스/유틸 생성**

`backend/src/main/kotlin/com/kd4/runningcoach/service/PlanGenerator.kt`:

```kotlin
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
```

`backend/src/main/kotlin/com/kd4/runningcoach/service/Days.kt`:

```kotlin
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
```

- [ ] **Step 2: 실패하는 테스트 작성**

`backend/src/test/kotlin/com/kd4/runningcoach/service/DanielsPlanGeneratorTest.kt`:

```kotlin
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
```

- [ ] **Step 3: 테스트 실패 확인**

Run: `cd /Users/kanggwanwoo/running-coach/backend && ./gradlew test --tests "com.kd4.runningcoach.service.DanielsPlanGeneratorTest"`
Expected: 컴파일 실패 (`Unresolved reference: DanielsPlanGenerator`)

- [ ] **Step 4: DanielsPlanGenerator 구현 (코드 이관)**

`backend/src/main/kotlin/com/kd4/runningcoach/service/DanielsPlanGenerator.kt` 생성:

```kotlin
package com.kd4.runningcoach.service

import com.kd4.runningcoach.dto.ProfileData
import com.kd4.runningcoach.dto.WorkoutDto
import org.springframework.stereotype.Component
import kotlin.math.min
import kotlin.math.roundToInt
import java.time.LocalDate

/**
 * 다니엘스 방법론: 18주 페이즈(BASE→DEVELOP→PEAK→TAPER) + 5주 순환 사이클.
 * 기존 PaceCalculator.generatePlan + ScheduleService.getPattern 이관.
 */
@Component
class DanielsPlanGenerator(
    private val vdotEngine: VdotEngine,
    private val paceCalculator: PaceCalculator,
) : PlanGenerator {

    override fun workoutForDate(data: ProfileData, date: LocalDate, currentWeek: Int, totalWeeks: Int): WorkoutDto? {
        val vdot = vdotEngine.vdotForProfile(data)
        val tp = vdotEngine.trainingPaces(vdot)
        val vdotPaces = PaceCalculator.VdotPaces(
            ePaceSec = (tp.easyFastSec + tp.easySlowSec) / 2,
            arPaceSec = tp.easyFastSec,
            mPaceSec = tp.mPaceSec,
            tPaceSec = tp.tPaceSec,
            iPaceSec = tp.iPaceSec,
            rPaceSec = tp.rPaceSec,
        )
        val plan = generatePlan(vdotPaces, data.goalEvent, totalWeeks)
        return getWorkoutForDate(data, date, currentWeek, totalWeeks, plan)
    }

    fun generatePlan(vdotPaces: PaceCalculator.VdotPaces, goalEvent: String, totalWeeks: Int): List<PaceCalculator.WeeklyPlan> {
        val level = paceCalculator.determineLevel(vdotPaces.mPaceSec)
        return (1..totalWeeks).map { week ->
            generateWeeklyPlan(week, totalWeeks, goalEvent, vdotPaces, level)
        }
    }

    // ── 이하 이관 코드 ──
}
```

이어서 **기계적 이관** (동작 변경 금지):

1. `PaceCalculator.kt`의 다음 멤버를 `DanielsPlanGenerator` 클래스 안으로 **잘라내기** (현재 `PaceCalculator.kt:124-322`):
   `generateWeeklyPlan`, `phaseVolumeMultiplier`, `undulatingVolumeMultiplier`, `getRepetitionSpec`, `getIntervalSpec`, `longRunMaxKm`, `longRunKm`, `easyRunKm`, `tempoRunKm`, `round1`
   - 이관 후 조정: `generateWeeklyPlan` 내부의 `determinePhase(...)` 호출을 `paceCalculator.determinePhase(...)`로 변경. 타입 참조는 `PaceCalculator.WeeklyPlan`, `PaceCalculator.IntervalSpec`, `PaceCalculator.Level`, `PaceCalculator.VdotPaces`로 한정자 붙임 (data class들은 PaceCalculator에 그대로 둔다).
   - `PaceCalculator.calculateVdotPaces()`(90-100행)와 기존 `generatePlan()`(115-122행)은 **삭제** (VdotEngine으로 대체됨).
2. `ScheduleService.kt`의 다음 멤버를 `DanielsPlanGenerator`로 **잘라내기**:
   - `getWorkoutForDate` (현재 `ScheduleService.kt:134-269`) — 단, **레이스 데이 블록(151-158행)과 `date.isAfter(targetDate)` 체크(142행)는 삭제**하고 이관 (Task 5에서 ScheduleService가 담당). 내부의 `paceCalculator.raceDistanceKm` 호출은 레이스 블록 삭제로 사라짐. `vdotPaces` 미사용 변수(148행)도 정리: `plan.firstOrNull() ?: return null`로 단순화.
   - `getPattern` (현재 `ScheduleService.kt:271-461`) — **그대로 verbatim 이관** (수정 금지).
   - `toDayOfWeek`는 이관하지 않고 양쪽 모두 `Days.kt`의 톱레벨 함수를 사용하도록 변경 (ScheduleService의 private `toDayOfWeek` 삭제).
   - 이 시점에서 `ScheduleService`는 컴파일이 깨진다 (calculateToday/calculateMonthly가 삭제된 메서드 참조). **임시로** `ScheduleService`에 `danielsPlanGenerator: DanielsPlanGenerator`를 주입하고 기존 `getWorkoutForDate(...)` 호출부를 다음으로 교체해 컴파일을 살린다 (NSM 분기는 Task 5):

```kotlin
// calculateToday / calculateMonthly 내부: 기존 generatePlan+getWorkoutForDate 조합을 아래로 교체
val workout = workoutForDate(data, date, currentWeek, totalWeeks)
```

```kotlin
    // ScheduleService에 추가 (Task 5에서 NSM 분기 확장)
    private fun workoutForDate(data: ProfileData, date: LocalDate, currentWeek: Int, totalWeeks: Int): WorkoutDto? {
        if (date.isAfter(data.targetDate)) return null
        if (date == data.targetDate) {
            val goalPaceSec = (data.goalTimeSeconds / paceCalculator.raceDistanceKm(data.goalEvent)).roundToInt()
            return WorkoutDto(
                workoutType = "RACE",
                distanceKm = paceCalculator.raceDistanceKm(data.goalEvent),
                paceTarget = PaceCalculator.formatPace(goalPaceSec),
                description = "레이스 데이!",
            )
        }
        return danielsPlanGenerator.workoutForDate(data, date, currentWeek, totalWeeks)
    }
```

   주의: `calculateToday`의 내일 운동 계산(84-89행)도 `workoutForDate(data, date.plusDays(1), tomorrowSelection.currentWeek, tomorrowSelection.totalWeeks)`로 교체. `calculateMonthly`의 per-date `generatePlan` 호출도 제거.
   레이스 데이 페이스는 **목표 시간 기반** (목표 표시용 유지 — 스펙 1장 결정 사항).

3. `PaceCalculatorTest.kt`에서 `CalculateVdotPaces` `@Nested` 블록과 `calc.generatePlan`/`calc.getIntervalSpec`/`calc.getRepetitionSpec`을 참조하는 테스트를 삭제한다. `raceDistanceKm`/`determineLevel`/`determinePlanType`/`determinePhase` 테스트는 유지.
   - `raceDistanceKm`에 `"5K" -> 5.0` 분기도 추가하고 테스트 1건 추가: `assertEquals(5.0, calc.raceDistanceKm("5K"))`

- [ ] **Step 5: 전체 테스트 통과 확인**

Run: `cd /Users/kanggwanwoo/running-coach/backend && ./gradlew test`
Expected: PASS. `DanielsPlanGeneratorTest` 그린, 기존 `CaloriesCalculationTest`·잔존 `PaceCalculatorTest` 그린.

- [ ] **Step 6: 커밋**

```bash
cd /Users/kanggwanwoo/running-coach
git add backend/src
git commit -m "$(cat <<'EOF'
PlanGenerator 분리 및 다니엘스 플랜 이관 (VDOT 기반 페이스)

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>
EOF
)"
```

---

### Task 4: NsmPlanGenerator — NSM 방법론 구현

스펙 2장의 도메인 규칙 구현. 서브T 페이스 = VDOT 등가 레이스 페이스 (3분→15K, 6분→30K, 10분→마라톤).

**Files:**
- Create: `backend/src/main/kotlin/com/kd4/runningcoach/service/NsmPlanGenerator.kt`
- Test: `backend/src/test/kotlin/com/kd4/runningcoach/service/NsmPlanGeneratorTest.kt`

**Interfaces:**
- Consumes: `PlanGenerator`, `VdotEngine`(vdotForProfile/trainingPaces/equivalentRacePaceSecPerKm/raceDistanceMeters), `toDayOfWeek`, `PaceCalculator.formatPace`
- Produces: `NsmPlanGenerator : PlanGenerator` (@Component). 신규 workoutType `"SUB_T"` (프론트/알림 라벨은 Task 5, 6에서 추가)

- [ ] **Step 1: 실패하는 테스트 작성**

`backend/src/test/kotlin/com/kd4/runningcoach/service/NsmPlanGeneratorTest.kt`:

```kotlin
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
```

- [ ] **Step 2: 테스트 실패 확인**

Run: `cd /Users/kanggwanwoo/running-coach/backend && ./gradlew test --tests "com.kd4.runningcoach.service.NsmPlanGeneratorTest"`
Expected: 컴파일 실패 (`Unresolved reference: NsmPlanGenerator`)

- [ ] **Step 3: NsmPlanGenerator 구현**

`backend/src/main/kotlin/com/kd4/runningcoach/service/NsmPlanGenerator.kt`:

```kotlin
package com.kd4.runningcoach.service

import com.kd4.runningcoach.dto.ProfileData
import com.kd4.runningcoach.dto.WorkoutDto
import org.springframework.stereotype.Component
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * NSM(Norwegian Singles Method): 정상상태 주간 반복 + 대회 6주 전 종목 특이 변형.
 * - 서브T 페이스: VDOT 등가 레이스 페이스 (3분→15K, 6분→30K, 10분→마라톤)
 * - 훈련 요일 수로 서브T 세션 수 결정: ≤3일 1회 / 4~5일 2회 / 6일+ 3회
 * - 이지런·롱런은 E 페이스 범위 + 최대심박 70% 상한 안내
 */
@Component
class NsmPlanGenerator(
    private val vdotEngine: VdotEngine,
) : PlanGenerator {

    private enum class Session { SUBT_3, SUBT_6, SUBT_10, EASY, LONG, MP_LONG, RACE_PACE }

    private data class SubTSpec(
        val repMinutes: Int,
        val restSeconds: Int,
        val anchorDistanceMeters: Double,  // 페이스 앵커 (등가 레이스 거리)
        val repsByStage: List<Int>,        // [입문, 기본, 적응]
    )

    override fun workoutForDate(data: ProfileData, date: LocalDate, currentWeek: Int, totalWeeks: Int): WorkoutDto? {
        val trainingDows = data.trainingDays.split(",").map { toDayOfWeek(it) }
        if (date.dayOfWeek !in trainingDows) return null
        if (currentWeek < 1 || currentWeek > totalWeeks) return null

        // 훈련일을 요일 순서로 정렬, 롱런은 마지막 (다니엘스와 동일 규칙)
        val longRunDow = toDayOfWeek(data.longRunDay)
        val orderedDays = trainingDows.filter { it != longRunDow }.sortedBy { it.value } + longRunDow
        val position = orderedDays.indexOf(date.dayOfWeek)
        if (position < 0) return null

        val weeksToRace = totalWeeks - currentWeek
        val pattern = weeklyPattern(orderedDays.size, weeksToRace, data.goalEvent)
        if (position >= pattern.size) return null

        val vdot = vdotEngine.vdotForProfile(data)
        val paces = vdotEngine.trainingPaces(vdot)
        val stage = if (weeksToRace <= 1) 0 else stage(currentWeek, totalWeeks)

        return when (val session = pattern[position]) {
            Session.SUBT_3, Session.SUBT_6, Session.SUBT_10 -> subTWorkout(session, stage, vdot, paces)
            Session.EASY -> easyWorkout(paces)
            Session.LONG -> longWorkout(longRunMinutes(orderedDays.size, weeksToRace, data.goalEvent), paces)
            Session.MP_LONG -> mpLongWorkout(weeksToRace, orderedDays.size, paces)
            Session.RACE_PACE -> racePaceWorkout(data.goalEvent, vdot, paces)
        }
    }

    /**
     * 주간 패턴. 요일 수 기준 서브T 배치 (서브T 사이에 이지런을 끼워 간격 확보).
     * 대회 준비 변형:
     * - 테이퍼(weeksToRace ≤ 1): 서브T 6분 1회만 남기고 나머지 이지, 롱런 제거
     * - 마라톤(≤ 6주): 롱런 → M페이스 블록 롱런, 3분 서브T → 이지 (서브T 축소)
     * - 10K/하프(≤ 6주): 10분 서브T(없으면 6분) → 레이스 페이스 반복
     */
    private fun weeklyPattern(dayCount: Int, weeksToRace: Int, goalEvent: String): List<Session> {
        val clamped = dayCount.coerceIn(3, 7)
        val base = when (clamped) {
            3 -> listOf(Session.SUBT_6, Session.EASY, Session.LONG)
            4 -> listOf(Session.SUBT_6, Session.EASY, Session.SUBT_10, Session.LONG)
            5 -> listOf(Session.SUBT_6, Session.EASY, Session.SUBT_10, Session.EASY, Session.LONG)
            6 -> listOf(Session.SUBT_3, Session.EASY, Session.SUBT_6, Session.EASY, Session.SUBT_10, Session.LONG)
            else -> listOf(Session.EASY, Session.SUBT_3, Session.EASY, Session.SUBT_6, Session.EASY, Session.SUBT_10, Session.LONG)
        }
        val adjusted = when {
            weeksToRace <= 1 -> base.map {
                when (it) {
                    Session.SUBT_3, Session.SUBT_10, Session.LONG -> Session.EASY
                    else -> it
                }
            }
            weeksToRace <= 6 && goalEvent == "MARATHON" -> base.map {
                when (it) {
                    Session.SUBT_3 -> Session.EASY
                    Session.LONG -> Session.MP_LONG
                    else -> it
                }
            }
            weeksToRace <= 6 ->
                if (Session.SUBT_10 in base) base.map { if (it == Session.SUBT_10) Session.RACE_PACE else it }
                else base.map { if (it == Session.SUBT_6) Session.RACE_PACE else it }
            else -> base
        }
        if (dayCount > 7) return List(dayCount - 7) { Session.EASY } + adjusted
        return adjusted
    }

    /** 반복 횟수 진행 단계: 0=입문(1~3주차), 1=기본(4~7주차), 2=적응(8주차~). 6주 이하 플랜은 기본부터 */
    private fun stage(currentWeek: Int, totalWeeks: Int): Int = when {
        totalWeeks <= 6 -> 1
        currentWeek <= 3 -> 0
        currentWeek <= 7 -> 1
        else -> 2
    }

    private fun spec(session: Session): SubTSpec = when (session) {
        Session.SUBT_3 -> SubTSpec(3, 60, 15000.0, listOf(6, 8, 10))
        Session.SUBT_6 -> SubTSpec(6, 90, 30000.0, listOf(3, 4, 5))
        else -> SubTSpec(10, 120, 42195.0, listOf(2, 3, 3))
    }

    private fun subTWorkout(session: Session, stage: Int, vdot: Double, paces: VdotEngine.TrainingPaces): WorkoutDto {
        val s = spec(session)
        val reps = s.repsByStage[stage]
        val paceSec = vdotEngine.equivalentRacePaceSecPerKm(vdot, s.anchorDistanceMeters)
        val easyMid = (paces.easyFastSec + paces.easySlowSec) / 2
        val warmCoolKm = 25.0 * 60 / easyMid                       // 워밍업 15분 + 쿨다운 10분
        val workKm = reps * s.repMinutes * 60.0 / paceSec
        val restKm = (reps - 1) * s.restSeconds.toDouble() / paces.easySlowSec
        val restLabel = if (s.restSeconds >= 120) "${s.restSeconds / 60}분" else "${s.restSeconds}초"
        return WorkoutDto(
            workoutType = "SUB_T",
            distanceKm = round1(warmCoolKm + workKm + restKm),
            paceTarget = PaceCalculator.formatPace(paceSec),
            description = "워밍업 15분 + 서브T ${s.repMinutes}분 × ${reps}회 (사이 $restLabel 조깅) + 쿨다운 10분\n" +
                "마지막 반복까지 같은 페이스 유지가 목표예요. 완전히 털렸다면 너무 빠른 거예요.",
        )
    }

    private fun easyWorkout(paces: VdotEngine.TrainingPaces): WorkoutDto {
        val easyMid = (paces.easyFastSec + paces.easySlowSec) / 2
        return WorkoutDto(
            workoutType = "EASY",
            distanceKm = round1(EASY_RUN_MINUTES * 60.0 / easyMid),
            paceTarget = easyRange(paces),
            description = "이지런 ${EASY_RUN_MINUTES}분\n최대심박 70% 이하, 대화 가능한 페이스면 표보다 느려도 좋아요.",
        )
    }

    /** 롱런 시간(분). 기본은 요일 수 기준, 마라톤 준비기(2~6주 전)는 점진 증가 (90→150분) */
    private fun longRunMinutes(dayCount: Int, weeksToRace: Int, goalEvent: String): Int {
        if (goalEvent == "MARATHON" && weeksToRace in 2..6) {
            return (90 + (6 - weeksToRace) * 15).coerceAtMost(150)
        }
        return when {
            dayCount <= 4 -> 70
            dayCount == 5 -> 80
            else -> 90
        }
    }

    private fun longWorkout(minutes: Int, paces: VdotEngine.TrainingPaces): WorkoutDto {
        val easyMid = (paces.easyFastSec + paces.easySlowSec) / 2
        return WorkoutDto(
            workoutType = "LONG",
            distanceKm = round1(minutes * 60.0 / easyMid),
            paceTarget = easyRange(paces),
            description = "이지 롱런 ${minutes}분\n최대심박 70% 이하로 편하게. 끝나고 완전히 털리지 않아야 해요.",
        )
    }

    private fun mpLongWorkout(weeksToRace: Int, dayCount: Int, paces: VdotEngine.TrainingPaces): WorkoutDto {
        val minutes = longRunMinutes(dayCount, weeksToRace, "MARATHON")
        val mpKm = (11 - weeksToRace).coerceIn(5, 9)  // 6주 전 5km → 2주 전 9km
        val easyMid = (paces.easyFastSec + paces.easySlowSec) / 2
        return WorkoutDto(
            workoutType = "LONG",
            distanceKm = round1(minutes * 60.0 / easyMid),
            paceTarget = "${PaceCalculator.formatPace(easyMid)} / M ${PaceCalculator.formatPace(paces.mPaceSec)}",
            description = "롱런 ${minutes}분 중 마라톤 페이스 ${mpKm}km 포함\n보급 연습도 함께 해보세요.",
        )
    }

    private fun racePaceWorkout(goalEvent: String, vdot: Double, paces: VdotEngine.TrainingPaces): WorkoutDto {
        val racePace = vdotEngine.equivalentRacePaceSecPerKm(vdot, VdotEngine.raceDistanceMeters(goalEvent))
        val easyMid = (paces.easyFastSec + paces.easySlowSec) / 2
        val warmCoolKm = 25.0 * 60 / easyMid
        return WorkoutDto(
            workoutType = "PACE_RUN",
            distanceKm = round1(warmCoolKm + 9.0 + 2.0),  // 3km × 3회 + 사이 1km 조깅 × 2회
            paceTarget = PaceCalculator.formatPace(racePace),
            description = "워밍업 15분 + 3km × 3회 @ 레이스 페이스 (사이 1km 이지 조깅) + 쿨다운 10분",
        )
    }

    private fun easyRange(paces: VdotEngine.TrainingPaces): String =
        "${PaceCalculator.formatPace(paces.easyFastSec)}~${PaceCalculator.formatPace(paces.easySlowSec)}"

    private fun round1(v: Double): Double = (v * 10).roundToInt() / 10.0

    companion object {
        private const val EASY_RUN_MINUTES = 45
    }
}
```

- [ ] **Step 4: 테스트 통과 확인**

Run: `cd /Users/kanggwanwoo/running-coach/backend && ./gradlew test --tests "com.kd4.runningcoach.service.NsmPlanGeneratorTest"`
Expected: PASS (전체 그린)

- [ ] **Step 5: 커밋**

```bash
cd /Users/kanggwanwoo/running-coach
git add backend/src
git commit -m "$(cat <<'EOF'
NSM 플랜 제너레이터 추가

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>
EOF
)"
```

---

### Task 5: ScheduleService 방법론 분기 + 알림 라벨

**Files:**
- Modify: `backend/src/main/kotlin/com/kd4/runningcoach/service/ScheduleService.kt`
- Modify: `backend/src/main/kotlin/com/kd4/runningcoach/scheduler/NotificationScheduler.kt`

**Interfaces:**
- Consumes: `DanielsPlanGenerator`, `NsmPlanGenerator`, `ProfileData.trainingStyle`
- Produces: `trainingStyle == "NSM"`이면 NSM 제너레이터로 라우팅되는 today/monthly API (계약 변경 없음)

- [ ] **Step 1: ScheduleService에 NSM 분기 추가**

Task 3에서 만든 `workoutForDate`를 분기 버전으로 교체:

```kotlin
    private fun generatorFor(data: ProfileData): PlanGenerator =
        if (data.trainingStyle == "NSM") nsmPlanGenerator else danielsPlanGenerator
```

- 생성자에 `nsmPlanGenerator: NsmPlanGenerator` 주입 추가.
- `workoutForDate` 마지막 줄 `danielsPlanGenerator.workoutForDate(...)` → `generatorFor(data).workoutForDate(...)`.
- `getProfileData()`에 신규 필드 매핑 추가:

```kotlin
            trainingStyle = p.trainingStyle ?: "DANIELS",
            recentRaceEvent = p.recentRaceEvent,
            recentRaceTimeSeconds = p.recentRaceTimeSeconds,
```

- `calculateCalories`의 `intensityBonus` when에 `"SUB_T" -> trainingBurn` 분기를 명시적으로 추가 (else로도 커버되지만 명시).

- [ ] **Step 2: NotificationScheduler 라벨 추가**

`WORKOUT_TYPE_KO` 맵에 추가:

```kotlin
            "SUB_T" to "서브T 훈련",
```

- [ ] **Step 3: 전체 테스트 통과 확인**

Run: `cd /Users/kanggwanwoo/running-coach/backend && ./gradlew test`
Expected: PASS (전체 그린)

- [ ] **Step 4: 수동 스모크 (선택, 로컬 DB 가능 시)**

게스트 엔드포인트로 NSM 분기 확인:

```bash
curl -s -X POST http://localhost:8080/api/guest/schedule/today \
  -H "Content-Type: application/json" \
  -d '{"goalEvent":"HALF","goalTimeSeconds":6000,"targetDate":"2026-11-15","trainingDays":["TUE","THU","SAT","SUN"],"longRunDay":"SUN","bodyWeight":70,"trainingStyle":"NSM","recentRaceEvent":"10K","recentRaceTimeSeconds":2700}'
```

Expected: 훈련일이면 `workoutType`이 `SUB_T`/`EASY`/`LONG` 중 하나. 서버 미기동 환경이면 생략.

- [ ] **Step 5: 커밋**

```bash
cd /Users/kanggwanwoo/running-coach
git add backend/src
git commit -m "$(cat <<'EOF'
스케줄 서비스 훈련 스타일 분기 및 서브T 알림 라벨

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>
EOF
)"
```

---

### Task 6: 프론트 타입/API/상수 확장

**Files:**
- Modify: `frontend/src/components/wizard/types.ts`
- Modify: `frontend/src/api/user.ts`
- Modify: `frontend/src/contexts/AuthContext.tsx` (GuestProfile 인터페이스만)
- Modify: `frontend/src/constants/workout.ts`

**Interfaces:**
- Consumes: 백엔드 API 신규 필드 (Task 2, 5)
- Produces (Task 7, 8이 사용):
  - `WizardFormData`에 `trainingStyle: string`, `hasRecentRecord: boolean`, `recentRaceEvent: string`, `recentRaceHours/Minutes/Seconds: string`
  - `RECORD_EVENTS` (5K 포함 4종), `TRAINING_STYLES` (라벨/설명), `WORKOUT_LABELS/COLORS/SHORT`의 `SUB_T` 엔트리

- [ ] **Step 1: types.ts 확장**

`WizardFormData`에 추가:

```ts
  trainingStyle: string;        // 'DANIELS' | 'NSM'
  hasRecentRecord: boolean;
  recentRaceEvent: string;      // '5K' | '10K' | 'HALF' | 'MARATHON'
  recentRaceHours: string;
  recentRaceMinutes: string;
  recentRaceSeconds: string;
```

`getDefaultFormData()` 반환 객체에 추가:

```ts
    trainingStyle: 'DANIELS',
    hasRecentRecord: false,
    recentRaceEvent: '10K',
    recentRaceHours: '0',
    recentRaceMinutes: '50',
    recentRaceSeconds: '0',
```

- [ ] **Step 2: user.ts 확장**

`OnboardingRequest`/`ProfileResponse`/`ProfileUpdateRequest` 세 인터페이스 모두에 추가:

```ts
  trainingStyle?: string;
  recentRaceEvent?: string | null;
  recentRaceTimeSeconds?: number | null;
```

- [ ] **Step 3: AuthContext GuestProfile 확장**

`GuestProfile` 인터페이스에 추가 (다른 코드 변경 없음 — localStorage 직렬화는 자동으로 따라옴):

```ts
  trainingStyle?: string;
  recentRaceEvent?: string | null;
  recentRaceTimeSeconds?: number | null;
```

- [ ] **Step 4: constants/workout.ts 확장**

```ts
// WORKOUT_LABELS에 추가
  SUB_T: '서브T',
// WORKOUT_COLORS에 추가 (기존 색과 겹치지 않는 인디고)
  SUB_T: '#5C6BC0',
// WORKOUT_SHORT에 추가
  SUB_T: '서브T',
```

파일 하단에 신규 상수 추가:

```ts
// 최근 기록 입력용 종목 (5K 포함 — 목표 종목 EVENTS와 별개)
export const RECORD_EVENTS = [
  { value: '5K', label: '5K' },
  { value: '10K', label: '10K' },
  { value: 'HALF', label: '하프 마라톤' },
  { value: 'MARATHON', label: '풀 마라톤' },
] as const;

export const TRAINING_STYLES = [
  {
    value: 'DANIELS',
    title: '다니엘스',
    description: '대회일 기준 18주 주기화 훈련. 인터벌·템포 등 다양한 훈련으로 단계적으로 강도를 올려요.',
  },
  {
    value: 'NSM',
    title: 'NSM (노르웨이 싱글)',
    description: '역치 바로 아래 강도의 서브T 반복 + 아주 편한 이지런. 몰아붙이지 않고 꾸준히 쌓는 요즘 대세 훈련법이에요.',
  },
] as const;

export const TRAINING_STYLE_LABELS: Record<string, string> = {
  DANIELS: '다니엘스',
  NSM: 'NSM',
};
```

- [ ] **Step 5: 타입체크**

Run: `cd /Users/kanggwanwoo/running-coach/frontend && npx tsc -b`
Expected: 에러 없음 (신규 필드는 전부 optional 또는 기본값 제공이라 기존 코드 안 깨짐. `getDefaultFormData` 사용처는 자동 포함)

- [ ] **Step 6: 커밋**

```bash
cd /Users/kanggwanwoo/running-coach
git add frontend/src
git commit -m "$(cat <<'EOF'
프론트 훈련 스타일/최근 기록 타입 및 상수 추가

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>
EOF
)"
```

---

### Task 7: 위저드 6스텝 확장 + 제출 매핑

스텝 순서: ① 훈련 스타일 → ② 목표 종목 → ③ 대회 날짜+목표 기록 → ④ 최근 기록 → ⑤ 훈련 요일 → ⑥ 체중.

**Files:**
- Create: `frontend/src/components/wizard/StepTrainingStyle.tsx`
- Create: `frontend/src/components/wizard/StepRecentRecord.tsx`
- Modify: `frontend/src/components/wizard/ProfileWizard.tsx`
- Modify: `frontend/src/pages/Onboarding.tsx` (`handleComplete` 매핑)
- Modify: `frontend/src/pages/Profile.tsx` (`handleWizardComplete`, `profileToWizardData`, `guestToProfileResponse` 매핑)

**Interfaces:**
- Consumes: Task 6의 `WizardFormData` 신규 필드, `TRAINING_STYLES`, `RECORD_EVENTS`
- Produces: 온보딩/프로필 수정 제출 시 `trainingStyle`, `recentRaceEvent`, `recentRaceTimeSeconds`가 API로 전달됨

- [ ] **Step 1: StepTrainingStyle 컴포넌트 생성**

`frontend/src/components/wizard/StepTrainingStyle.tsx` (StepGoalEvent의 ListRow 선택 패턴을 따르되 2줄 텍스트):

```tsx
import { List, ListRow, Checkbox } from '@toss/tds-mobile';
import { adaptive } from '@toss/tds-colors';
import { TRAINING_STYLES } from '../../constants/workout';
import type { StepProps } from './types';

export default function StepTrainingStyle({ formData, updateFormData }: StepProps) {
  return (
    <List>
      {TRAINING_STYLES.map((style) => (
        <ListRow
          key={style.value}
          role="checkbox"
          aria-checked={formData.trainingStyle === style.value}
          onClick={() => updateFormData({ trainingStyle: style.value })}
          contents={
            <ListRow.Texts
              type="2RowTypeA"
              top={style.title}
              topProps={{ color: adaptive.grey800 }}
              bottom={style.description}
              bottomProps={{ color: adaptive.grey600 }}
            />
          }
          right={<Checkbox.Line size={24} checked={formData.trainingStyle === style.value} />}
          verticalPadding="large"
        />
      ))}
    </List>
  );
}
```

- [ ] **Step 2: StepRecentRecord 컴포넌트 생성**

`frontend/src/components/wizard/StepRecentRecord.tsx`:

```tsx
import { List, ListRow, Checkbox, Spacing, TextField, Paragraph } from '@toss/tds-mobile';
import { adaptive } from '@toss/tds-colors';
import { css } from '@emotion/react';
import { spacing } from '../../styles/tokens';
import { timeInputsRowStyle, timeFieldStyle, timeInputWidthStyle, timeLabelStyle } from '../../styles/common';
import { RECORD_EVENTS } from '../../constants/workout';
import type { StepProps } from './types';

export default function StepRecentRecord({ formData, updateFormData }: StepProps) {
  const hasRecord = formData.hasRecentRecord;

  return (
    <div css={containerStyle}>
      {/* 종목 선택 — 탭하면 기록 있음으로 전환 */}
      <List>
        {RECORD_EVENTS.map((ev) => (
          <ListRow
            key={ev.value}
            role="checkbox"
            aria-checked={hasRecord && formData.recentRaceEvent === ev.value}
            onClick={() => updateFormData({ recentRaceEvent: ev.value, hasRecentRecord: true })}
            contents={
              <ListRow.Texts
                type="1RowTypeA"
                top={ev.label}
                topProps={{ color: adaptive.grey700 }}
              />
            }
            right={<Checkbox.Line size={24} checked={hasRecord && formData.recentRaceEvent === ev.value} />}
            verticalPadding="large"
          />
        ))}
      </List>

      {hasRecord && (
        <div css={sectionStyle}>
          <Spacing size={spacing.lg} />
          <Paragraph typography="st7" color="secondary">완주 기록</Paragraph>
          <Spacing size={spacing.sm} />
          <div css={timeInputsRowStyle}>
            <div css={timeFieldStyle}>
              <TextField
                variant="box"
                type="number"
                value={formData.recentRaceHours}
                onChange={(e) => updateFormData({ recentRaceHours: e.target.value })}
                css={timeInputWidthStyle}
              />
              <span css={timeLabelStyle}>시간</span>
            </div>
            <div css={timeFieldStyle}>
              <TextField
                variant="box"
                type="number"
                value={formData.recentRaceMinutes}
                onChange={(e) => updateFormData({ recentRaceMinutes: e.target.value })}
                css={timeInputWidthStyle}
              />
              <span css={timeLabelStyle}>분</span>
            </div>
            <div css={timeFieldStyle}>
              <TextField
                variant="box"
                type="number"
                value={formData.recentRaceSeconds}
                onChange={(e) => updateFormData({ recentRaceSeconds: e.target.value })}
                css={timeInputWidthStyle}
              />
              <span css={timeLabelStyle}>초</span>
            </div>
          </div>
        </div>
      )}

      <Spacing size={spacing.lg} />
      <ListRow
        role="checkbox"
        aria-checked={!hasRecord}
        onClick={() => updateFormData({ hasRecentRecord: !hasRecord })}
        contents={
          <ListRow.Texts
            type="1RowTypeA"
            top="최근 기록이 없어요"
            topProps={{ color: adaptive.grey600 }}
          />
        }
        right={<Checkbox.Line size={24} checked={!hasRecord} />}
        verticalPadding="large"
      />
      {!hasRecord && (
        <div css={noticeStyle}>
          <Paragraph typography="st7" color="secondary">
            목표 기록을 기준으로 훈련 페이스를 계산해요. 최근 기록을 입력하면 지금 실력에 맞는 더 정확한 페이스를 받을 수 있어요.
          </Paragraph>
        </div>
      )}
    </div>
  );
}

const containerStyle = css`
  padding-top: ${spacing.sm}px;
`;

const sectionStyle = css`
  padding: 0 ${spacing.md}px;
`;

const noticeStyle = css`
  padding: ${spacing.sm}px ${spacing.md}px 0;
`;
```

- [ ] **Step 3: ProfileWizard 6스텝으로 확장**

`ProfileWizard.tsx` 수정:

```tsx
// import 추가
import StepTrainingStyle from './StepTrainingStyle';
import StepRecentRecord from './StepRecentRecord';
```

```tsx
const TOTAL_STEPS = 6;

const STEP_CONFIG = [
  { title: '훈련 스타일을 선택해주세요', subtitle: '언제든 설정에서 바꿀 수 있어요.' },
  { title: '목표 레이스 종류를 선택해주세요', subtitle: '가장 가까운 레이스를 선택하시면 됩니다.' },
  { title: '대회 날짜와 목표 기록을 입력해주세요' },
  { title: '최근 레이스 기록을 알려주세요', subtitle: '지금 실력에 맞는 훈련 페이스를 계산해요.' },
  { title: '훈련 요일을 선택해주세요', subtitle: '최소 3일 이상 선택해주세요.' },
  { title: '체중을 입력해주세요', subtitle: '맞춤 칼로리 계산에 사용됩니다.' },
];

function validateStep(step: number, formData: WizardFormData): string | null {
  switch (step) {
    case 0:
      return null; // trainingStyle 항상 기본값 있음
    case 1:
      return null; // goalEvent 항상 기본값 있음
    case 2:
      if (!formData.targetDate) return '대회 날짜를 선택해주세요.';
      return null;
    case 3: {
      if (!formData.hasRecentRecord) return null;
      const total =
        Number(formData.recentRaceHours) * 3600 +
        Number(formData.recentRaceMinutes) * 60 +
        Number(formData.recentRaceSeconds);
      if (!total || total <= 0)
        return '최근 기록을 입력하거나 "최근 기록이 없어요"를 선택해주세요.';
      return null;
    }
    case 4:
      if (formData.trainingDays.length < 3) return '최소 3일 이상의 훈련일을 선택해주세요.';
      if (!formData.longRunDay || !formData.trainingDays.includes(formData.longRunDay))
        return '롱런 요일을 선택해주세요.';
      return null;
    case 5:
      if (!formData.bodyWeight || Number(formData.bodyWeight) <= 0)
        return '현재 체중을 입력해주세요.';
      return null;
    default:
      return null;
  }
}
```

렌더링 부분 교체:

```tsx
        <div css={stepContentStyle}>
          {currentStep === 0 && <StepTrainingStyle {...stepProps} />}
          {currentStep === 1 && <StepGoalEvent {...stepProps} />}
          {currentStep === 2 && <StepDateAndTime {...stepProps} />}
          {currentStep === 3 && <StepRecentRecord {...stepProps} />}
          {currentStep === 4 && <StepTrainingDays {...stepProps} />}
          {currentStep === 5 && <StepWeight {...stepProps} />}
        </div>
```

- [ ] **Step 4: Onboarding.tsx 제출 매핑**

`handleComplete`의 `profileData` 객체에 추가:

```ts
      trainingStyle: data.trainingStyle,
      recentRaceEvent: data.hasRecentRecord ? data.recentRaceEvent : null,
      recentRaceTimeSeconds: data.hasRecentRecord
        ? Number(data.recentRaceHours) * 3600 +
          Number(data.recentRaceMinutes) * 60 +
          Number(data.recentRaceSeconds)
        : null,
```

- [ ] **Step 5: Profile.tsx 매핑 3곳**

`handleWizardComplete`의 `profileData`에 Step 4와 동일한 3필드 추가.

`profileToWizardData`에 추가 (기존 사용자는 기록 없음 → `hasRecentRecord: false`):

```ts
    trainingStyle: p.trainingStyle ?? 'DANIELS',
    hasRecentRecord: p.recentRaceTimeSeconds != null,
    recentRaceEvent: p.recentRaceEvent ?? '10K',
    recentRaceHours: p.recentRaceTimeSeconds != null ? String(formatTime(p.recentRaceTimeSeconds).h) : '0',
    recentRaceMinutes: p.recentRaceTimeSeconds != null ? String(formatTime(p.recentRaceTimeSeconds).m) : '50',
    recentRaceSeconds: p.recentRaceTimeSeconds != null ? String(formatTime(p.recentRaceTimeSeconds).s) : '0',
```

`guestToProfileResponse`에 추가:

```ts
    trainingStyle: g.trainingStyle ?? 'DANIELS',
    recentRaceEvent: g.recentRaceEvent ?? null,
    recentRaceTimeSeconds: g.recentRaceTimeSeconds ?? null,
```

- [ ] **Step 6: 타입체크**

Run: `cd /Users/kanggwanwoo/running-coach/frontend && npx tsc -b`
Expected: 에러 없음

- [ ] **Step 7: 커밋**

```bash
cd /Users/kanggwanwoo/running-coach
git add frontend/src
git commit -m "$(cat <<'EOF'
위저드에 훈련 스타일/최근 기록 스텝 추가

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>
EOF
)"
```

---

### Task 8: 설정 화면 — 프로필 표시 / 기록 입력 유도 배너 / 방법론별 FAQ

**Files:**
- Modify: `frontend/src/pages/Profile.tsx`

**Interfaces:**
- Consumes: `ProfileResponse.trainingStyle/recentRaceEvent/recentRaceTimeSeconds`, `TRAINING_STYLE_LABELS`, `RECORD_EVENTS`
- Produces: 없음 (말단 UI)

- [ ] **Step 1: import 및 프로필 요약 행 추가**

import에 `RECORD_EVENTS, TRAINING_STYLE_LABELS` 추가 (`../constants/workout`).

프로필 정보 `<List>` 안 "목표 대회" 행 **위에** 훈련 스타일 행 추가:

```tsx
          <ListRow
            contents={<ListRow.Texts type="1RowTypeA" top="훈련 스타일" topProps={{ color: adaptive.grey800 }} />}
            right={<ListRow.Texts type="Right1RowTypeA" top={TRAINING_STYLE_LABELS[profile.trainingStyle ?? 'DANIELS'] ?? '다니엘스'} topProps={{ color: adaptive.grey700 }} />}
            verticalPadding="large"
          />
```

"목표 기록" 행 아래에 최근 기록 행 추가 (기록 있을 때만):

```tsx
          {profile.recentRaceTimeSeconds != null && (
            <ListRow
              contents={<ListRow.Texts type="1RowTypeA" top="최근 기록" topProps={{ color: adaptive.grey800 }} />}
              right={
                <ListRow.Texts
                  type="Right1RowTypeA"
                  top={`${RECORD_EVENTS.find((e) => e.value === profile.recentRaceEvent)?.label ?? ''} ${formatRecordLabel(profile.recentRaceTimeSeconds)}`}
                  topProps={{ color: adaptive.grey700 }}
                />
              }
              verticalPadding="large"
            />
          )}
```

파일 하단 헬퍼 추가 (`formatHourLabel` 근처):

```tsx
function formatRecordLabel(seconds: number): string {
  const t = formatTime(seconds);
  return t.h > 0 ? `${t.h}:${String(t.m).padStart(2, '0')}:${String(t.s).padStart(2, '0')}` : `${t.m}:${String(t.s).padStart(2, '0')}`;
}
```

- [ ] **Step 2: 기록 입력 유도 배너**

`{success && ...}` 블록 아래, 프로필 `<List>` 위에 추가:

```tsx
        {profile.recentRaceTimeSeconds == null && (
          <div css={recordBannerStyle} onClick={() => setEditing(true)}>
            <Paragraph typography="st7" css={css`color: #3182f6; font-weight: 600;`}>
              최근 레이스 기록을 입력하면 페이스가 더 정확해져요 →
            </Paragraph>
          </div>
        )}
```

스타일 추가 (파일 하단 스타일 정의부):

```tsx
const recordBannerStyle = css`
  margin: 8px 20px;
  padding: 12px 16px;
  border-radius: 12px;
  background: rgba(49, 130, 246, 0.08);
  cursor: pointer;
`;
```

- [ ] **Step 3: 방법론별 FAQ 분기**

기존 FAQ `<List>` 내부의 `QaItem` 4개를 조건 분기로 교체:

```tsx
        <List>
          {(profile.trainingStyle === 'NSM' ? NSM_FAQ : DANIELS_FAQ).map((item) => (
            <QaItem key={item.q} q={item.q} a={item.a} />
          ))}
        </List>
```

파일 상단(컴포넌트 밖)에 FAQ 데이터 추가:

```tsx
const DANIELS_FAQ = [
  {
    q: '훈련 스케줄은 어떤 근거로 만들어지나요?',
    a: '최근 레이스 기록으로 현재 실력(VDOT)을 계산하고, 다니엘스 훈련법의 검증된 강도 비율을 적용해요. Easy, Tempo, Interval 등 훈련 구간별 적정 페이스가 자동으로 산출돼요. 기록이 없다면 목표 기록을 기준으로 계산해요.',
  },
  {
    q: '18주 동안 훈련 강도가 어떻게 바뀌나요?',
    a: '기초 → 발전 → 강화 → 테이퍼링 순서로 진행돼요. 매 4주마다 훈련 볼륨을 조정하고, 피크 주차 이후 테이퍼링 기간에는 강도를 유지하면서 볼륨을 줄여 대회 당일 최상의 컨디션을 만들어요.',
  },
  {
    q: '18주가 안 남았는데 괜찮나요?',
    a: '남은 기간에 맞춰 훈련 단계를 자동으로 조정해드려요. 다만 부상 방지와 충분한 테이퍼링을 위해 12주 이상 여유를 두는 걸 권장해요.',
  },
  {
    q: '테이퍼링이 뭔가요?',
    a: '대회 2~3주 전 훈련량을 줄여 몸을 회복시키는 과정이에요. 훈련 강도는 유지하면서 볼륨만 줄여서, 누적된 피로를 풀고 대회 당일 최고의 퍼포먼스를 낼 수 있도록 도와줘요.',
  },
];

const NSM_FAQ = [
  {
    q: 'NSM 훈련이 뭔가요?',
    a: '역치(젖산이 급격히 쌓이기 시작하는 강도)보다 살짝 낮은 서브T 강도를 짧은 휴식과 함께 반복하는 노르웨이식 훈련법이에요. 한 번에 몰아붙이는 대신, 회복 가능한 자극을 꾸준히 쌓아 유산소 능력을 키워요.',
  },
  {
    q: '이지런이 왜 이렇게 느린가요?',
    a: '빠른 날을 살리려면 쉬운 날이 정말 쉬워야 해요. 이지런은 최대심박 70% 이하가 기준이라 페이스표보다 느려도 괜찮아요. 다음 서브T 훈련이 잘 되면 성공한 이지런이에요.',
  },
  {
    q: '훈련 페이스는 어떻게 정해지나요?',
    a: '최근 레이스 기록으로 현재 실력(VDOT)을 계산하고, 3분 반복은 15K, 6분 반복은 30K, 10분 반복은 마라톤 등가 페이스로 잡아요. 기록이 좋아지면 프로필에서 갱신해주세요. 페이스가 자동으로 재보정돼요.',
  },
  {
    q: '대회가 다가오면 어떻게 바뀌나요?',
    a: '대회 6주 전부터 종목에 맞는 훈련이 들어가요. 마라톤은 롱런에 마라톤 페이스 블록이, 10K·하프는 레이스 페이스 반복이 추가되고, 마지막 1~2주는 볼륨을 줄여 대회 당일 컨디션을 끌어올려요.',
  },
];
```

- [ ] **Step 4: 타입체크**

Run: `cd /Users/kanggwanwoo/running-coach/frontend && npx tsc -b`
Expected: 에러 없음

- [ ] **Step 5: 커밋**

```bash
cd /Users/kanggwanwoo/running-coach
git add frontend/src
git commit -m "$(cat <<'EOF'
설정 화면 훈련 스타일 표시, 기록 입력 배너, FAQ 분기

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>
EOF
)"
```

---

### Task 9: 최종 통합 검증

**Files:** 없음 (검증만)

- [ ] **Step 1: 백엔드 전체 테스트**

Run: `cd /Users/kanggwanwoo/running-coach/backend && ./gradlew test`
Expected: 전체 PASS

- [ ] **Step 2: 프론트 타입체크 + 빌드**

Run: `cd /Users/kanggwanwoo/running-coach/frontend && npx tsc -b && npm run build`
Expected: 에러 없음. (`npm run build`가 granite build라 샌드박스 앱 없이 런타임 확인은 불가 — 빌드 성공까지 확인)

- [ ] **Step 3: 스펙 대조 최종 점검**

스펙(`docs/superpowers/specs/2026-07-03-training-style-nsm-daniels-design.md`) 섹션별로 구현 존재 확인:
- 2장 NSM 규칙 → NsmPlanGenerator + 테스트
- 3.1 엔티티 → UserProfile 3필드 (nullable)
- 3.2 서비스 계층 → VdotEngine/PlanGenerator/Daniels/Nsm/ScheduleService
- 3.3 DTO/게스트 → UserDtos/ScheduleDtos/알림 라벨
- 4장 프론트 → 위저드 6스텝/설정 화면/상수
- 5장 검증·마이그레이션 → RaceRecordValidator, null 폴백

미구현 항목 발견 시 해당 태스크로 돌아가 보완 후 재검증.

---

## 참고: 스펙과의 의도적 차이

- 스펙 3.1은 `TrainingStyle`/`RaceEvent`를 enum으로 표기했으나, 기존 코드베이스가 `goalEvent`를 String 컬럼으로 쓰는 관례를 따라 **String으로 구현**한다 (값 집합은 동일).
- NSM 이지런은 시간 기준 45분 고정, 롱런은 요일 수 기준 70/80/90분 — 스펙 2장이 수치를 못 박지 않은 부분의 구체화다.
