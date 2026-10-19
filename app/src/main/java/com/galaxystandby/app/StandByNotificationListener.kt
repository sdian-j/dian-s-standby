package com.galaxystandby.app

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * GalaxyStandBy 미디어 세션 접근용 NotificationListenerService.
 *
 * Android 시스템 보안 정책상 MediaSessionManager.getActiveSessions(ComponentName)을
 * 호출하려면 BIND_NOTIFICATION_LISTENER_SERVICE 권한을 가진 NotificationListenerService가
 * 반드시 선언되어 있어야 하며, 사용자가 "알림 접근 허용"을 승인해야 합니다.
 *
 * [개인정보 보호 원칙 준수]
 * 음악 제어 목적 외의 어떠한 알림 내용(텍스트, 메신저, 발신자 등)도 수집, 저장, 전송하지 않습니다.
 */
class StandByNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        MusicManager.notifyListenerConnected(this)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        MusicManager.notifyListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // 의도적으로 구현하지 않음: 알림 데이터 수집 금지 원칙 준수
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // 의도적으로 구현하지 않음
    }

    companion object {
        fun getComponentName(context: Context): ComponentName {
            return ComponentName(context, StandByNotificationListener::class.java)
        }
    }
}
