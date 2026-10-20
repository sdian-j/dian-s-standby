package com.galaxystandby.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

/**
 * 집중 타이머 백그라운드 완료 알림 브로드캐스트 리시버
 *
 * 앱이 백그라운드에 있거나 화면이 꺼진 상태에서 집중 시간이 종료되었을 때
 * 소리/진동 알림을 재생하고, StandBy DND 규칙을 안전하게 해제합니다.
 */
class FocusTimerReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_FOCUS_TIMER_FINISHED = "com.galaxystandby.app.ACTION_FOCUS_TIMER_FINISHED"
        const val CHANNEL_ID = "standby_focus_timer_channel"
        const val NOTIFICATION_ID = 9001
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_FOCUS_TIMER_FINISHED) return

        // 1. FocusManager 완료 상태 처리 (DND 해제 및 소리/진동 실행)
        FocusManager.onAlarmTriggered(context)

        // 2. 시스템 상태바 완료 알림 표시
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "집중 타이머 완료 알림",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "GalaxyStandBy 집중 타이머 종료 알림"
                    enableVibration(false) // 진동은 FocusManager에서 독립 제어
                    setSound(null, null)  // 소리도 FocusManager에서 독립 제어
                }
                nm.createNotificationChannel(channel)
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("🎯 집중 완료!")
                .setContentText("설정한 집중 시간이 종료되었습니다. 수고하셨습니다!")
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()

            nm.notify(NOTIFICATION_ID, notification)
        } catch (_: Exception) {}
    }
}
