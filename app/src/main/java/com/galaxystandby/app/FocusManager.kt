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
    private var totalDurationMs: Long = 25 * 60 * 1000L

    // 현재 설정 옵션 캐시
    private var dndEnabledOption: Boolean = false
    private var alertSoundOption: Boolean = true
    private var alertVibrateOption: Boolean = true

    private val _state = MutableStateFlow(FocusState())
    val state: StateFlow<FocusState> = _state.asStateFlow()

    /**
     * 앱 시작 시 호출되어 혹시 모를 이전 세션의 잔존 DND 규칙을 안전하게 강제 해제합니다.
     */
    fun initAndSanitize(context: Context) {
        ensureDndDeactivated(context)
        _state.value = FocusState(
            status = FocusTimerStatus.IDLE,
            selectedMinutes = 25,
            totalDurationMs = 25 * 60 * 1000L,
            remainingMs = 25 * 60 * 1000L,
            isDndActive = false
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
     * 집중 타이머 시작
     */
    fun start(
        context: Context,
        enableDnd: Boolean,
        alertSound: Boolean,
        alertVibrate: Boolean
    ) {
        android.util.Log.i("StandByFocus", "FocusManager.start() called with enableDnd=$enableDnd, alertSound=$alertSound, alertVibrate=$alertVibrate")
        dndEnabledOption = enableDnd
        alertSoundOption = alertSound
        alertVibrateOption = alertVibrate

        val durMs = _state.value.totalDurationMs
        totalDurationMs = durMs
        targetEndTimeRealtime = SystemClock.elapsedRealtime() + durMs

        var dndActive = false
        if (enableDnd && isNotificationPolicyAccessGranted(context)) {
            activateDndRule(context)
            dndActive = true
        }

        _state.value = _state.value.copy(
            status = FocusTimerStatus.RUNNING,
            remainingMs = durMs,
            isDndActive = dndActive
        )

        scheduleBackgroundAlarm(context, targetEndTimeRealtime)
        startTickerLoop(context)
    }

    /**
     * 집중 타이머 일시정지
     * - 일관된 규칙: 일시정지 시 긴급 연락/전화 수신을 위해 DND도 일시 해제합니다.
     */
    fun pause(context: Context) {
        if (_state.value.status != FocusTimerStatus.RUNNING) return
        tickerJob?.cancel()
        cancelBackgroundAlarm(context)

        savedRemainingMs = (targetEndTimeRealtime - SystemClock.elapsedRealtime()).coerceAtLeast(0L)

        if (dndEnabledOption) {
            deactivateDndRule(context)
        }

        _state.value = _state.value.copy(
            status = FocusTimerStatus.PAUSED,
            remainingMs = savedRemainingMs,
            isDndActive = false
        )
    }

    /**
     * 집중 타이머 재개
     */
    fun resume(context: Context) {
        if (_state.value.status != FocusTimerStatus.PAUSED) return
        targetEndTimeRealtime = SystemClock.elapsedRealtime() + savedRemainingMs

        var dndActive = false
        if (dndEnabledOption && isNotificationPolicyAccessGranted(context)) {
            activateDndRule(context)
            dndActive = true
        }

        _state.value = _state.value.copy(
            status = FocusTimerStatus.RUNNING,
            remainingMs = savedRemainingMs,
            isDndActive = dndActive
        )

        scheduleBackgroundAlarm(context, targetEndTimeRealtime)
        startTickerLoop(context)
    }

    /**
     * 집중 타이머 취소 (초기화)
     */
    fun cancel(context: Context) {
        tickerJob?.cancel()
        cancelBackgroundAlarm(context)
        ensureDndDeactivated(context)

        _state.value = _state.value.copy(
            status = FocusTimerStatus.IDLE,
            remainingMs = _state.value.totalDurationMs,
            isDndActive = false
        )
    }

    /**
     * 완료 화면에서 확인 후 초기 대기 상태로 복귀
     */
    fun acknowledgeCompletion(context: Context) {
        ensureDndDeactivated(context)
        _state.value = _state.value.copy(
            status = FocusTimerStatus.IDLE,
            remainingMs = _state.value.totalDurationMs,
            isDndActive = false
        )
    }

    /**
     * 타이머 카운트다운 루프
     */
    private fun startTickerLoop(context: Context) {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                val rem = targetEndTimeRealtime - now
                if (rem <= 0L) {
                    onTimerFinished(context)
                    break
                } else {
                    _state.value = _state.value.copy(remainingMs = rem)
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
     * AlarmManager 백그라운드 완료 예약
     */
    private fun scheduleBackgroundAlarm(context: Context, triggerAtRealtime: Long) {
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

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtRealtime, pi)
            } else {
                am.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtRealtime, pi)
            }
        } catch (_: Exception) {}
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
        } catch (_: Exception) {}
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
        } catch (_: Exception) {}
    }
}
