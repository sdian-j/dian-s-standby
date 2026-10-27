package com.galaxystandby.app

import android.app.AlarmManager
import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.service.notification.Condition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed class AlarmScheduleResult {
    object ExactSuccess : AlarmScheduleResult()
    object InexactFallbackSuccess : AlarmScheduleResult()
    data class Failure(val reason: String, val throwable: Throwable? = null) : AlarmScheduleResult()
}

/**
 * GalaxyStandBy 집중 모드 및 타이머 관리자
 *
 * - Monotonic Clock(SystemClock.elapsedRealtime) 기반 지연 없는 정밀 카운트다운
 * - 독립적인 종료 알림(소리/진동) 제어 (기상 알람/통화 벨소리 볼륨 불변)
 * - Android 표준 AutomaticZenRule 기반 안전한 StandBy 전용 방해 금지(DND) 규칙 수명주기 관리
 * - 앱 종료, 비정상 종료, 재부팅 시 DND 규칙 잔존 방지 가드레일 내장
 */
object FocusManager {

    private const val PREFS_NAME = "galaxy_standby_focus_prefs"
    private const val KEY_ZEN_RULE_ID = "standby_zen_rule_id"
    private const val CONDITION_URI_STRING = "galaxy_standby://focus_timer_rule"

    private val scope = CoroutineScope(Dispatchers.Main)
    private var tickerJob: Job? = null

    // 단조 증가 시계 기반 타이머 타임스탬프
    private var targetEndTimeRealtime: Long = 0L
    private var savedRemainingMs: Long = 0L
    private var totalDurationMs: Long = 30 * 60 * 1000L

    // 현재 설정 옵션 캐시
    private var dndEnabledOption: Boolean = false
    private var wasDndAuthorizedAtStart: Boolean = false
    private var alertSoundOption: Boolean = true
    private var alertVibrateOption: Boolean = true

    private val _dndSelected = MutableStateFlow(false)
    val dndSelected: StateFlow<Boolean> = _dndSelected.asStateFlow()

    private val _state = MutableStateFlow(FocusState())
    val state: StateFlow<FocusState> = _state.asStateFlow()

    /**
     * 타이머 대기(IDLE) 상태에서 사용자의 DND 선택 여부를 현재 앱 실행 세션 동안 유지합니다.
     * (SharedPreferences에 영구 저장하지 않으며, 콜드 스타트 시 항상 false로 시작)
     */
    fun setDndSelected(enabled: Boolean) {
        _dndSelected.value = enabled
        if (_state.value.status == FocusTimerStatus.IDLE) {
            dndEnabledOption = enabled
        }
    }

    /**
     * 앱 시작 시 호출되어 혹시 모를 이전 세션의 잔존 DND 규칙을 안전하게 강제 해제합니다.
     * 단, 동일 프로세스 내에서 이미 실행 중(RUNNING)이거나 일시정지(PAUSED)된 유효한 타이머가 있거나,
     * 구성 변경(Activity 재생성)으로 호출된 경우에는 현재 타이머/세션 상태를 보존합니다.
     */
    fun initAndSanitize(context: Context, isRecreation: Boolean = false) {
        val appContext = context.applicationContext
        val currentStatus = _state.value.status

        if (currentStatus == FocusTimerStatus.RUNNING || currentStatus == FocusTimerStatus.PAUSED) {
            android.util.Log.i("StandByFocus", "initAndSanitize: preserving active timer state ($currentStatus)")
            onPermissionsRevalidated(appContext)
            if (currentStatus == FocusTimerStatus.RUNNING && tickerJob?.isActive != true) {
                startTickerLoop(appContext)
            }
            return
        }

        if (isRecreation) {
            android.util.Log.i("StandByFocus", "initAndSanitize: preserving session state across Activity recreation ($currentStatus)")
            ensureDndDeactivated(appContext)
            return
        }

        tickerJob?.cancel()
        cancelBackgroundAlarm(appContext)
        wasDndAuthorizedAtStart = false
        dndEnabledOption = false
        _dndSelected.value = false
        ensureDndDeactivated(appContext)
        _state.value = FocusState(
            status = FocusTimerStatus.IDLE,
            selectedMinutes = 30,
            totalDurationMs = 30 * 60 * 1000L,
            remainingMs = 30 * 60 * 1000L,
            isDndActive = false,
            alarmScheduleMode = AlarmScheduleMode.NONE,
            alarmScheduleErrorMessage = null
        )
    }

    /**
     * Activity 종료 시 호출됩니다.
     * - 구성 변경(isChangingConfigurations == true)에 의한 재생성 시에는 타이머·알람·DND·세션 선택 상태를 그대로 유지합니다.
     * - 실제 Activity 종료(isChangingConfigurations == false) 시에는 코루틴·알람·DND·세션 상태를 일관되게 정리합니다.
     */
    fun onActivityDestroyed(context: Context, isChangingConfigurations: Boolean) {
        if (isChangingConfigurations) {
            android.util.Log.i("StandByFocus", "onActivityDestroyed: configuration change detected, preserving timer & DND state")
            return
        }
        val appContext = context.applicationContext
        android.util.Log.i("StandByFocus", "onActivityDestroyed: activity finishing, cleaning up timer, alarm, and DND")
        tickerJob?.cancel()
        wasDndAuthorizedAtStart = false
        dndEnabledOption = false
        _dndSelected.value = false
        cancelBackgroundAlarm(appContext)
        ensureDndDeactivated(appContext)
        _state.value = FocusState(
            status = FocusTimerStatus.IDLE,
            selectedMinutes = 30,
            totalDurationMs = 30 * 60 * 1000L,
            remainingMs = 30 * 60 * 1000L,
            isDndActive = false,
            alarmScheduleMode = AlarmScheduleMode.NONE,
            alarmScheduleErrorMessage = null
        )
    }

    /**
     * 기본 프리셋 시간(분) 또는 사용자 지정 시간 선택
     */
    fun selectDuration(minutes: Int) {
        if (_state.value.status != FocusTimerStatus.IDLE) return
        val durMs = minutes.coerceIn(1, 180) * 60 * 1000L
        totalDurationMs = durMs
        _state.value = _state.value.copy(
            selectedMinutes = minutes,
            totalDurationMs = durMs,
            remainingMs = durMs
        )
    }

    /**
     * 집중 타이머 시작 (알람 예약 결과 반환 및 정확한 알람 미지원 시 DND 자동 활성화 차단)
     */
    fun start(
        context: Context,
        enableDnd: Boolean,
        alertSound: Boolean,
        alertVibrate: Boolean
    ): AlarmScheduleResult {
        val appContext = context.applicationContext
        if (_state.value.status == FocusTimerStatus.RUNNING) {
            android.util.Log.w("StandByFocus", "FocusManager.start() ignored because timer is already RUNNING")
            return when (_state.value.alarmScheduleMode) {
                AlarmScheduleMode.EXACT -> AlarmScheduleResult.ExactSuccess
                AlarmScheduleMode.INEXACT_FALLBACK -> AlarmScheduleResult.InexactFallbackSuccess
                else -> AlarmScheduleResult.ExactSuccess
            }
        }
        android.util.Log.i("StandByFocus", "FocusManager.start() called with enableDnd=$enableDnd, alertSound=$alertSound, alertVibrate=$alertVibrate")
        _dndSelected.value = enableDnd
        dndEnabledOption = enableDnd
        alertSoundOption = alertSound
        alertVibrateOption = alertVibrate

        val durMs = _state.value.totalDurationMs
        totalDurationMs = durMs
        targetEndTimeRealtime = SystemClock.elapsedRealtime() + durMs

        // 1. 백그라운드 알람 예약 먼저 수행하여 정밀/비정밀/실패 상태 판정
        val scheduleResult = scheduleBackgroundAlarm(appContext, targetEndTimeRealtime)

        // 2. DND 안전 정책: 정확한 종료 예약(ExactSuccess)이 성공한 경우에만 DND 활성화 허용!
        // 정확한 알람 권한이 없거나 비정밀 알람(InexactFallback)으로 동작하는 경우에는
        // 타이머 종료 시점 지연으로 인한 DND 장시간 잔존 위험을 막기 위해 DND 자동 활성화를 원천 차단함.
        var dndActive = false
        if (enableDnd && scheduleResult is AlarmScheduleResult.ExactSuccess && isNotificationPolicyAccessGranted(appContext)) {
            activateDndRule(appContext)
            dndActive = true
        } else if (enableDnd && scheduleResult !is AlarmScheduleResult.ExactSuccess) {
            android.util.Log.w("StandByFocus", "Exact alarm not available. DND auto-activation suppressed for safety.")
            ensureDndDeactivated(appContext)
        }
        wasDndAuthorizedAtStart = dndActive

        val scheduleMode = when (scheduleResult) {
            is AlarmScheduleResult.ExactSuccess -> AlarmScheduleMode.EXACT
            is AlarmScheduleResult.InexactFallbackSuccess -> AlarmScheduleMode.INEXACT_FALLBACK
            is AlarmScheduleResult.Failure -> AlarmScheduleMode.FAILED
        }
        val errorMsg = (scheduleResult as? AlarmScheduleResult.Failure)?.reason

        _state.value = _state.value.copy(
            status = FocusTimerStatus.RUNNING,
            remainingMs = durMs,
            isDndActive = dndActive,
            alarmScheduleMode = scheduleMode,
            alarmScheduleErrorMessage = errorMsg
        )

        startTickerLoop(appContext)
        return scheduleResult
    }

    /**
     * 집중 타이머 일시정지
     * - 일관된 규칙: 일시정지 시 긴급 연락/전화 수신을 위해 DND도 일시 해제합니다.
     */
    fun pause(context: Context) {
        if (_state.value.status != FocusTimerStatus.RUNNING) return
        val appContext = context.applicationContext
        tickerJob?.cancel()
        cancelBackgroundAlarm(appContext)

        savedRemainingMs = (targetEndTimeRealtime - SystemClock.elapsedRealtime()).coerceAtLeast(0L)

        if (dndEnabledOption || wasDndAuthorizedAtStart) {
            deactivateDndRule(appContext)
        }

        _state.value = _state.value.copy(
            status = FocusTimerStatus.PAUSED,
            remainingMs = savedRemainingMs,
            isDndActive = false
        )
    }

    /**
     * 집중 타이머 재개 (알람 예약 결과 반환 및 정확한 알람 미지원 시 DND 자동 활성화 차단)
     * - 시작 시점에 DND가 정상 승인되지 않았던 타이머는 중간에 권한을 허용하더라도 임의로 DND를 활성화하지 않음
     */
    fun resume(context: Context): AlarmScheduleResult {
        if (_state.value.status != FocusTimerStatus.PAUSED) return AlarmScheduleResult.ExactSuccess
        val appContext = context.applicationContext
        targetEndTimeRealtime = SystemClock.elapsedRealtime() + savedRemainingMs

        val scheduleResult = scheduleBackgroundAlarm(appContext, targetEndTimeRealtime)

        var dndActive = false
        if (wasDndAuthorizedAtStart && dndEnabledOption && scheduleResult is AlarmScheduleResult.ExactSuccess && isNotificationPolicyAccessGranted(appContext)) {
            activateDndRule(appContext)
            dndActive = true
        } else {
            wasDndAuthorizedAtStart = false
            ensureDndDeactivated(appContext)
        }

        val scheduleMode = when (scheduleResult) {
            is AlarmScheduleResult.ExactSuccess -> AlarmScheduleMode.EXACT
            is AlarmScheduleResult.InexactFallbackSuccess -> AlarmScheduleMode.INEXACT_FALLBACK
            is AlarmScheduleResult.Failure -> AlarmScheduleMode.FAILED
        }
        val errorMsg = (scheduleResult as? AlarmScheduleResult.Failure)?.reason

        _state.value = _state.value.copy(
            status = FocusTimerStatus.RUNNING,
            remainingMs = savedRemainingMs,
            isDndActive = dndActive,
            alarmScheduleMode = scheduleMode,
            alarmScheduleErrorMessage = errorMsg
        )

        startTickerLoop(appContext)
        return scheduleResult
    }

    /**
     * 설정 화면 복귀(ON_RESUME) 또는 카운트다운 중 권한 상태 재점검
     * - 권한 철회 시: OS에 의해 취소된 정밀 알람을 비정밀 폴백 알람으로 즉시 재예약하고, StandBy DND를 안전하게 해제
     * - 권한 신규 허용 시: 이미 진행/일시정지 중인 타이머에는 DND를 임의로 활성화하지 않음
     */
    fun onPermissionsRevalidated(context: Context) {
        val appContext = context.applicationContext
        val hasExact = canScheduleExactAlarms(appContext)
        val hasDnd = isNotificationPolicyAccessGranted(appContext)
        if (!hasExact || !hasDnd) {
            _dndSelected.value = false
        }

        val currentStatus = _state.value.status
        if (currentStatus != FocusTimerStatus.RUNNING && currentStatus != FocusTimerStatus.PAUSED) return

        if (!hasExact || !hasDnd) {
            if (_state.value.isDndActive || wasDndAuthorizedAtStart) {
                android.util.Log.w(
                    "StandByFocus",
                    "Permission revoked during active/paused timer (hasExact=$hasExact, hasDnd=$hasDnd). Deactivating DND immediately."
                )
                wasDndAuthorizedAtStart = false
                ensureDndDeactivated(appContext)
            }

            if (currentStatus == FocusTimerStatus.RUNNING && _state.value.alarmScheduleMode == AlarmScheduleMode.EXACT && !hasExact) {
                val fallbackResult = scheduleBackgroundAlarm(appContext, targetEndTimeRealtime)
                val newMode = when (fallbackResult) {
                    is AlarmScheduleResult.ExactSuccess -> AlarmScheduleMode.EXACT
                    is AlarmScheduleResult.InexactFallbackSuccess -> AlarmScheduleMode.INEXACT_FALLBACK
                    is AlarmScheduleResult.Failure -> AlarmScheduleMode.FAILED
                }
                _state.value = _state.value.copy(
                    isDndActive = false,
                    alarmScheduleMode = newMode
                )
            } else if (_state.value.isDndActive) {
                _state.value = _state.value.copy(isDndActive = false)
            }
        }
    }

    /**
     * 집중 타이머 취소 (초기화)
     */
    fun cancel(context: Context) {
        val appContext = context.applicationContext
        tickerJob?.cancel()
        wasDndAuthorizedAtStart = false
        cancelBackgroundAlarm(appContext)
        ensureDndDeactivated(appContext)

        _state.value = _state.value.copy(
            status = FocusTimerStatus.IDLE,
            remainingMs = _state.value.totalDurationMs,
            isDndActive = false,
            alarmScheduleMode = AlarmScheduleMode.NONE,
            alarmScheduleErrorMessage = null
        )
    }

    /**
     * 완료 화면에서 확인 후 초기 대기 상태로 복귀
     */
    fun acknowledgeCompletion(context: Context) {
        val appContext = context.applicationContext
        wasDndAuthorizedAtStart = false
        ensureDndDeactivated(appContext)
        _state.value = _state.value.copy(
            status = FocusTimerStatus.IDLE,
            remainingMs = _state.value.totalDurationMs,
            isDndActive = false,
            alarmScheduleMode = AlarmScheduleMode.NONE,
            alarmScheduleErrorMessage = null
        )
    }

    /**
     * 타이머 카운트다운 루프
     */
    private fun startTickerLoop(context: Context) {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            var tickCount = 0
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                val rem = targetEndTimeRealtime - now
                if (rem <= 0L) {
                    onTimerFinished(context)
                    break
                } else {
                    _state.value = _state.value.copy(remainingMs = rem)
                    tickCount++
                    if (tickCount % 10 == 0) {
                        onPermissionsRevalidated(context)
                    }
                    delay(300L)
                }
            }
        }
    }

    /**
     * 타이머 정상 완료 처리
     */
    private fun onTimerFinished(context: Context) {
        tickerJob?.cancel()
        wasDndAuthorizedAtStart = false
        cancelBackgroundAlarm(context)
        ensureDndDeactivated(context)

        _state.value = _state.value.copy(
            status = FocusTimerStatus.COMPLETED,
            remainingMs = 0L,
            isDndActive = false
        )

        playCompletionAlert(context, alertSoundOption, alertVibrateOption)
    }

    /**
     * 백그라운드 리시버에서 호출되는 완료 처리
     */
    fun onAlarmTriggered(context: Context) {
        tickerJob?.cancel()
        wasDndAuthorizedAtStart = false
        ensureDndDeactivated(context)

        _state.value = _state.value.copy(
            status = FocusTimerStatus.COMPLETED,
            remainingMs = 0L,
            isDndActive = false
        )

        playCompletionAlert(context, alertSoundOption, alertVibrateOption)
    }

    /**
     * 완료 알림 (소리 / 진동) 독립 실행
     * - 알람 볼륨이나 벨소리 볼륨을 일체 변경하지 않음
     */
    fun playCompletionAlert(context: Context, sound: Boolean, vibrate: Boolean) {
        // 1. 소리 재생
        if (sound) {
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                val ringtone = RingtoneManager.getRingtone(context.applicationContext, uri)
                if (ringtone != null) {
                    ringtone.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    ringtone.play()
                }
            } catch (_: Exception) {}
        }

        // 2. 진동 재생
        if (vibrate) {
            try {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    vm?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }

                if (vibrator != null && vibrator.hasVibrator()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        // 3회 깔끔한 완료 진동 패턴 (대기 0, 울림 300ms, 쉼 150ms, 울림 300ms, 쉼 150ms, 울림 450ms)
                        val pattern = longArrayOf(0, 300, 150, 300, 150, 450)
                        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(longArrayOf(0, 300, 150, 300, 150, 450), -1)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    /**
     * Android 12+ (API 31+) 시스템의 정확한 알람 예약 권한 보유 여부 확인
     */
    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
            return try {
                am.canScheduleExactAlarms()
            } catch (e: Exception) {
                android.util.Log.w("StandByFocus", "Error checking canScheduleExactAlarms", e)
                false
            }
        }
        return true
    }

    /**
     * AlarmManager 백그라운드 완료 예약 (결과 반환 및 3중 안전 가드레일)
     * - 정확한 알람 가능: setExactAndAllowWhileIdle
     * - 불가 시: setAndAllowWhileIdle 비정밀 Doze 기상 알람으로 안전 폴백
     * - 예외 은폐 제거: 실패 원인을 상세 로깅 및 Failure 반환
     */
    private fun scheduleBackgroundAlarm(context: Context, triggerAtRealtime: Long): AlarmScheduleResult {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (am == null) {
            android.util.Log.e("StandByFocus", "AlarmManager service unavailable")
            return AlarmScheduleResult.Failure("AlarmManager 서비스를 사용할 수 없습니다.")
        }

        val intent = Intent(context, FocusTimerReceiver::class.java).apply {
            action = FocusTimerReceiver.ACTION_FOCUS_TIMER_FINISHED
        }
        val pi = PendingIntent.getBroadcast(
            context,
            FocusTimerReceiver.NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val canExact = canScheduleExactAlarms(context)
        android.util.Log.i("StandByFocus", "scheduleBackgroundAlarm: canExact=$canExact, triggerAtRealtime=$triggerAtRealtime")

        if (canExact) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtRealtime, pi)
                } else {
                    am.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtRealtime, pi)
                }
                android.util.Log.i("StandByFocus", "Exact alarm scheduled successfully via setExactAndAllowWhileIdle")
                return AlarmScheduleResult.ExactSuccess
            } catch (e: SecurityException) {
                android.util.Log.w("StandByFocus", "SecurityException on setExactAndAllowWhileIdle: ${e.message}. Falling back to inexact alarm.", e)
            } catch (e: Exception) {
                android.util.Log.e("StandByFocus", "Unexpected exception on setExactAndAllowWhileIdle", e)
                return AlarmScheduleResult.Failure("정확한 알람 예약 중 오류 발생: ${e.message}", e)
            }
        } else {
            android.util.Log.w("StandByFocus", "canScheduleExactAlarms() returned false. Falling back to setAndAllowWhileIdle.")
        }

        // Exact alarm 권한이 없거나 SecurityException 발생 시: setAndAllowWhileIdle(비정밀 Doze 기상 알람)으로 안전 폴백
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtRealtime, pi)
                android.util.Log.i("StandByFocus", "Inexact fallback alarm scheduled successfully via setAndAllowWhileIdle")
                AlarmScheduleResult.InexactFallbackSuccess
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtRealtime, pi)
                AlarmScheduleResult.InexactFallbackSuccess
            }
        } catch (e: Exception) {
            android.util.Log.e("StandByFocus", "Failed to schedule even inexact fallback alarm", e)
            AlarmScheduleResult.Failure("백그라운드 알람 예약 실패: ${e.message}", e)
        }
    }

    private fun cancelBackgroundAlarm(context: Context) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, FocusTimerReceiver::class.java).apply {
                action = FocusTimerReceiver.ACTION_FOCUS_TIMER_FINISHED
            }
            val pi = PendingIntent.getBroadcast(
                context,
                FocusTimerReceiver.NOTIFICATION_ID,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.cancel(pi)
            android.util.Log.i("StandByFocus", "Background alarm canceled successfully")
        } catch (e: Exception) {
            android.util.Log.w("StandByFocus", "Exception while canceling background alarm", e)
        }
    }

    // =========================================================================
    // DND (Do Not Disturb) AutomaticZenRule 관리 로직
    // =========================================================================

    /**
     * 사용자가 Notification Policy Access 권한을 허용했는지 확인
     */
    fun isNotificationPolicyAccessGranted(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.isNotificationPolicyAccessGranted
    }

    /**
     * DND 접근 권한 설정 시스템 화면 열기
     */
    fun openNotificationPolicySettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (_: Exception) {}
    }

    /**
     * Android 12+ (API 31+) 정확한 알람 예약 권한(SCHEDULE_EXACT_ALARM) 시스템 설정 화면 열기
     */
    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:${context.packageName}")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
                return
            } catch (e: Exception) {
                android.util.Log.w("StandByFocus", "Fallback to general ACTION_REQUEST_SCHEDULE_EXACT_ALARM", e)
                try {
                    val fallbackIntent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    context.startActivity(fallbackIntent)
                    return
                } catch (_: Exception) {}
            }
        }
        try {
            val appDetailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(appDetailsIntent)
        } catch (_: Exception) {}
    }

    /**
     * StandBy 전용 AutomaticZenRule을 획득하거나 생성
     */
    private fun getOrCreateZenRuleId(context: Context, nm: NotificationManager): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedId = prefs.getString(KEY_ZEN_RULE_ID, null)
        if (!savedId.isNullOrBlank()) {
            val existing = try { nm.getAutomaticZenRule(savedId) } catch (_: Exception) { null }
            if (existing != null) return savedId
        }

        return try {
            val conditionUri = Uri.parse(CONDITION_URI_STRING)
            val configActivity = ComponentName(context, MainActivity::class.java)

            val zenRule = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                AutomaticZenRule(
                    "Galaxy StandBy 집중 모드",
                    null,
                    configActivity,
                    conditionUri,
                    null,
                    NotificationManager.INTERRUPTION_FILTER_PRIORITY,
                    true
                )
            } else {
                @Suppress("DEPRECATION")
                AutomaticZenRule(
                    "Galaxy StandBy 집중 모드",
                    configActivity,
                    conditionUri,
                    NotificationManager.INTERRUPTION_FILTER_PRIORITY,
                    true
                )
            }

            val newId = nm.addAutomaticZenRule(zenRule)
            android.util.Log.i("StandByFocus", "Successfully added AutomaticZenRule! id=$newId")
            if (!newId.isNullOrBlank()) {
                prefs.edit().putString(KEY_ZEN_RULE_ID, newId).apply()
            }
            newId
        } catch (e: Exception) {
            android.util.Log.e("StandByFocus", "Error creating AutomaticZenRule: " + e.message, e)
            null
        }
    }

    /**
     * StandBy 집중 DND 활성화 (Condition STATE_TRUE)
     */
    private fun activateDndRule(context: Context) {
        val hasPolicy = isNotificationPolicyAccessGranted(context)
        android.util.Log.i("StandByFocus", "activateDndRule called. hasPolicy=$hasPolicy")
        if (!hasPolicy) return
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val ruleId = getOrCreateZenRuleId(context, nm)
            android.util.Log.i("StandByFocus", "ruleId=$ruleId")
            if (ruleId == null) return
            val conditionUri = Uri.parse(CONDITION_URI_STRING)

            nm.setAutomaticZenRuleState(
                ruleId,
                Condition(conditionUri, "집중 모드 실행 중", Condition.STATE_TRUE)
            )
            android.util.Log.i("StandByFocus", "setAutomaticZenRuleState STATE_TRUE success!")
        } catch (e: Exception) {
            android.util.Log.e("StandByFocus", "Error activating ZenRule: " + e.message, e)
        }
    }

    /**
     * StandBy 집중 DND 비활성화 (Condition STATE_FALSE)
     */
    private fun deactivateDndRule(context: Context) {
        if (!isNotificationPolicyAccessGranted(context)) return
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val ruleId = prefs.getString(KEY_ZEN_RULE_ID, null) ?: return
            val conditionUri = Uri.parse(CONDITION_URI_STRING)

            nm.setAutomaticZenRuleState(
                ruleId,
                Condition(conditionUri, "집중 모드 종료", Condition.STATE_FALSE)
            )
        } catch (_: Exception) {}
    }

    /**
     * 안전 보장 가드레일:
     * DND 상태를 확실하게 FALSE로 만들고, 규칙 자체도 비활성화합니다.
     */
    fun ensureDndDeactivated(context: Context) {
        if (!isNotificationPolicyAccessGranted(context)) return
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val ruleId = prefs.getString(KEY_ZEN_RULE_ID, null)

            val conditionUri = Uri.parse(CONDITION_URI_STRING)

            // 1. 저장된 ruleId가 있다면 상태 해제
            if (!ruleId.isNullOrBlank()) {
                nm.setAutomaticZenRuleState(
                    ruleId,
                    Condition(conditionUri, "집중 모드 해제", Condition.STATE_FALSE)
                )
            }

            // 2. StandBy가 생성한 모든 자동 규칙들을 검사하여 해제
            val rules = try { nm.automaticZenRules } catch (_: Exception) { emptyMap() }
            for ((id, rule) in rules) {
                if (rule.name == "Galaxy StandBy 집중 모드" || rule.conditionId.toString() == CONDITION_URI_STRING) {
                    nm.setAutomaticZenRuleState(
                        id,
                        Condition(rule.conditionId, "집중 모드 해제", Condition.STATE_FALSE)
                    )
                }
            }
            android.util.Log.i("StandByFocus", "ensureDndDeactivated: StandBy ZenRule sanitized to STATE_FALSE")
        } catch (_: Exception) {}
    }
}
