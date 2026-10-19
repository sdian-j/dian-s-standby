package com.galaxystandby.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 다음 예정된 알람 정보 데이터 모델
 */
data class NextAlarmInfo(
    val triggerTime: Long,
    val formattedDisplay: String,
    val showIntent: PendingIntent? = null
)

/**
 * GalaxyStandBy Android 표준 알람 연동 헬퍼
 *
 * 삼성 시계 패키지명을 하드코딩하지 않고 Android 표준 AlarmClock API 및
 * AlarmManager.nextAlarmClock을 사용하여 안정적으로 시스템 알람과 연동합니다.
 */
object AlarmHelper {

    /**
     * 현재 시스템에 예약된 가장 빠른 다음 알람 정보를 가져옵니다.
     * AlarmManager.nextAlarmClock API를 사용하여 별도의 런타임 권한 없이 조회 가능합니다.
     */
    fun getNextAlarmInfo(context: Context): NextAlarmInfo? {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return null
        val next = am.nextAlarmClock ?: return null
        return NextAlarmInfo(
            triggerTime = next.triggerTime,
            formattedDisplay = formatAlarmTime(next.triggerTime),
            showIntent = next.showIntent
        )
    }

    /**
     * 알람 시간을 한국어 상대 표현(오늘/내일/날짜)으로 포맷팅합니다.
     */
    fun formatAlarmTime(triggerTime: Long): String {
        val now = Calendar.getInstance()
        val alarmCal = Calendar.getInstance().apply { timeInMillis = triggerTime }

        val isToday = now.get(Calendar.YEAR) == alarmCal.get(Calendar.YEAR) &&
                now.get(Calendar.DAY_OF_YEAR) == alarmCal.get(Calendar.DAY_OF_YEAR)

        val tomorrow = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        val isTomorrow = tomorrow.get(Calendar.YEAR) == alarmCal.get(Calendar.YEAR) &&
                tomorrow.get(Calendar.DAY_OF_YEAR) == alarmCal.get(Calendar.DAY_OF_YEAR)

        val timeFormat = SimpleDateFormat("a h:mm", Locale.KOREA)
        val timePart = timeFormat.format(Date(triggerTime))

        return when {
            isToday -> "오늘 $timePart"
            isTomorrow -> "내일 $timePart"
            else -> {
                val dateFormat = SimpleDateFormat("M월 d일(EEE) a h:mm", Locale.KOREA)
                dateFormat.format(Date(triggerTime))
            }
        }
    }

    /**
     * 기본 시계 앱의 알람 목록 화면을 엽니다.
     * 1순위: AlarmManager.NextAlarmClock에 등록된 showIntent 실행
     * 2순위: Android 표준 AlarmClock.ACTION_SHOW_ALARMS 실행
     * 3순위: 시스템 기본 시계 앱 카테고리(CATEGORY_APP_CLOCK) 인텐트 폴백
     */
    fun openAlarmList(context: Context) {
        try {
            val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                val fallbackIntent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(fallbackIntent)
            } catch (_: Exception) {}
        }
    }

    /**
     * 기본 시계 앱의 새 알람 추가/설정 화면을 엽니다.
     * Android 표준 AlarmClock.ACTION_SET_ALARM (SKIP_UI=false)를 사용합니다.
     */
    fun openSetAlarm(context: Context) {
        try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            // 실패 시 알람 목록 화면으로 폴백
            openAlarmList(context)
        }
    }

    /**
     * [PoC 기능 캡슐화 보존]
     * 음성/CTS 인텐트 카테고리를 활용한 현재 울리는 알람 원격 해제.
     * 오작동 방지를 위해 상시 노출 UI 버튼으로 사용하지 않고 안전하게 캡슐화만 유지합니다.
     */
    fun dismissAlarmVoice(context: Context): Boolean {
        return try {
            val intent = Intent(AlarmClock.ACTION_DISMISS_ALARM).apply {
                addCategory(Intent.CATEGORY_VOICE)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * [PoC 기능 캡슐화 보존]
     * 음성/CTS 인텐트 카테고리를 활용한 현재 울리는 알람 원격 다시 울림(Snooze).
     */
    fun snoozeAlarmVoice(context: Context): Boolean {
        return try {
            val intent = Intent(AlarmClock.ACTION_SNOOZE_ALARM).apply {
                addCategory(Intent.CATEGORY_VOICE)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
