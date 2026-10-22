package com.galaxystandby.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

data class DeviceCalendarInfo(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val color: Int?,
    val isVisible: Boolean
)

data class CalendarEventItem(
    val id: Long,
    val calendarId: Long = 0L,
    val title: String,
    val startTimeMillis: Long,
    val endTimeMillis: Long,
    val isAllDay: Boolean,
    val isTomorrow: Boolean,
    val location: String?,
    val calendarColor: Int?
)

data class GoogleTaskItem(
    val id: String,
    val title: String,
    val notes: String?,
    val due: String?,
    val isCompleted: Boolean,
    val taskListId: String = "@default"
)

enum class StandByFontStyle(val label: String, val fontFamily: FontFamily) {
    DEFAULT_SANS("기본 고딕 (Sans)", FontFamily.SansSerif),
    ROUNDED_MODERN("모던 라운드 (Monospace)", FontFamily.Monospace),
    CLASSIC_SERIF("클래식 명조 (Serif)", FontFamily.Serif),
    CURSIVE_ACCENT("포인트 (Cursive)", FontFamily.Cursive)
}

enum class StandByColorPreset(val label: String, val primaryColor: Color, val secondaryColor: Color) {
    IOS_NIGHT_RED("나이트 레드 (야간 눈부심 방지)", Color(0xFFFF3B30), Color(0xFFFF6961)),
    STANDBY_AMBER("스탠바이 앰버", Color(0xFFFF9F0A), Color(0xFFFFD60A)),
    PURE_WHITE("퓨어 화이트", Color(0xFFFFFFFF), Color(0xFFAEAEB2)),
    CYBER_CYAN("네온 시안", Color(0xFF32ADE6), Color(0xFF64D2FF)),
    MINT_GREEN("민트 그린", Color(0xFF30D158), Color(0xFF63E6E2)),
    LAVENDER_PURPLE("라벤더 퍼플", Color(0xFFBF5AF2), Color(0xFFDA8FFF))
}

enum class PhotoScaleType(val label: String) {
    CROP("화면 채우기 (Crop)"),
    FIT("전체 맞추기 (Fit)")
}

enum class StandByViewMode(val label: String) {
    DUAL_SPLIT("2분할 (시계 + 캘린더)"),
    FULL_PHOTO("전체화면 사진 액자")
}

enum class RightPanePage {
    CALENDAR,
    GOOGLE_TASKS,
    COMBINED_SUMMARY,
    MUSIC,
    PHOTO_FRAME
}

enum class FocusTimerStatus {
    IDLE,
    RUNNING,
    PAUSED,
    COMPLETED
}

enum class AlarmScheduleMode {
    NONE,
    EXACT,
    INEXACT_FALLBACK,
    FAILED
}

data class FocusState(
    val status: FocusTimerStatus = FocusTimerStatus.IDLE,
    val selectedMinutes: Int = 30,
    val totalDurationMs: Long = 30 * 60 * 1000L,
    val remainingMs: Long = 30 * 60 * 1000L,
    val isDndActive: Boolean = false,
    val alarmScheduleMode: AlarmScheduleMode = AlarmScheduleMode.NONE,
    val alarmScheduleErrorMessage: String? = null
)

data class StandBySettings(
    val fontStyle: StandByFontStyle = StandByFontStyle.DEFAULT_SANS,
    val colorPreset: StandByColorPreset = StandByColorPreset.STANDBY_AMBER,
    val customHue: Float? = null,
    val clockFontSizeScale: Float = 1.0f,
    val showSeconds: Boolean = true,
    val use24HourFormat: Boolean = false,
    val nightDimLevel: Float = 0.85f,
    val autoCloseOnUnplug: Boolean = true,
    val burnInProtection: Boolean = true,
    val selectedCalendarIds: Set<Long>? = null,
    val showCalendar: Boolean = true,
    val showGoogleTasks: Boolean = true,
    val showMusicWidget: Boolean = true,
    val showFocusTimer: Boolean = true,
    val focusAlertSound: Boolean = true,
    val focusAlertVibrate: Boolean = true,
    val focusEnableDnd: Boolean = false,
    val viewMode: StandByViewMode = StandByViewMode.DUAL_SPLIT,
    val photoUris: List<String> = emptyList(),
    val photoIntervalSeconds: Int = 10,
    val photoScaleType: PhotoScaleType = PhotoScaleType.CROP,
    val showClockOnPhoto: Boolean = true
) {
    val activePrimaryColor: Color
        get() = customHue?.let { Color.hsv(it, 0.78f, 1.0f) } ?: colorPreset.primaryColor

    val activeSecondaryColor: Color
        get() = customHue?.let { Color.hsv(it, 0.45f, 0.90f) } ?: colorPreset.secondaryColor

    val activeRightPanePages: List<RightPanePage>
        get() = buildList {
            if (showCalendar) add(RightPanePage.CALENDAR)
            if (showGoogleTasks) add(RightPanePage.GOOGLE_TASKS)
            if (showCalendar && showGoogleTasks) add(RightPanePage.COMBINED_SUMMARY)
            if (showMusicWidget) add(RightPanePage.MUSIC)
            add(RightPanePage.PHOTO_FRAME)
        }
}
