package com.galaxystandby.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 기기 재부팅 완료 시 호출되는 브로드캐스트 리시버
 *
 * 이전 부팅 세션에서 비정상적으로 종료되었을 수 있는 GalaxyStandBy 소유의
 * AutomaticZenRule(DND)을 안전하게 해제(initAndSanitize)합니다.
 * 타 앱, 시스템 DND, 사용자 수면 모드 및 기상 알람은 일체 변경하지 않습니다.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        Log.i("StandByBoot", "BOOT_COMPLETED received. Sanitizing Focus DND rules.")
        try {
            FocusManager.initAndSanitize(context.applicationContext)
            Log.i("StandByBoot", "Successfully sanitized Focus DND rules on boot.")
        } catch (e: Exception) {
            Log.e("StandByBoot", "Error during boot sanitization: ${e.message}", e)
        }
    }
}
