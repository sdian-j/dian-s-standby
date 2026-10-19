package com.galaxystandby.app

import android.accounts.Account
import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import com.google.android.gms.auth.GoogleAuthUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 갤럭시 S25에 로그인된 Google 생태계(Google Calendar + Google Tasks) 데이터를 동기화하는 리포지토리.
 *
 * 1. Google Calendar: Android CalendarContract를 통해 기기에 동기화된 Google 캘린더의
 *    오늘·내일(2일) 일정을 로컬 시간대 및 종일 일정(UTC 기준) 오프셋에 맞춰 정확히 읽어옵니다.
 * 2. Google Tasks: Google Sign-In OAuth2 토큰(scope: https://www.googleapis.com/auth/tasks)을 사용해
 *    기본 목록(@default, 최대 30개) 조회 및 완료/완료 취소(POST + X-HTTP-Method-Override: PATCH)를 수행합니다.
 */
class GoogleWorkspaceRepository(private val context: Context) {

    companion object {
        const val TASKS_SCOPE = "oauth2:https://www.googleapis.com/auth/tasks"
    }

    /**
     * 오늘(00:00:00.000)부터 내일(23:59:59.999)까지의 Google Calendar 일정만 조회합니다. (모레 일정 제외)
     * - 일반 일정(ALL_DAY = 0): 기기 로컬 시간대(KST 등) 기준으로 오늘·내일 범위 및 현재 시각 이후 종료 일정 필터링
     * - 종일 일정(ALL_DAY = 1): Android CalendarProvider 규격상 UTC 00:00 기준으로 저장되므로,
     *   UTC 달력 날짜(yyyyMMdd)를 추출해 로컬 기준 오늘·내일 날짜와 정확히 일치하는 종일 일정만 포함
     */
    /**
     * 기기에 등록된 캘린더 목록(Google, 삼성, 디바이스 로컬 등)을 조회합니다.
     */
    suspend fun fetchAvailableCalendars(): List<DeviceCalendarInfo> = withContext(Dispatchers.IO) {
        val calendars = mutableListOf<DeviceCalendarInfo>()
        val uri = CalendarContract.Calendars.CONTENT_URI
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.CALENDAR_COLOR,
            CalendarContract.Calendars.VISIBLE
        )
        val sortOrder = "${CalendarContract.Calendars.ACCOUNT_NAME} ASC, ${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} ASC"

        try {
            context.contentResolver.query(
                uri,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CalendarContract.Calendars._ID)
                val nameIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
                val acctNameIdx = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME)
                val acctTypeIdx = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_TYPE)
                val colorIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_COLOR)
                val visIdx = cursor.getColumnIndex(CalendarContract.Calendars.VISIBLE)

                while (cursor.moveToNext()) {
                    val calId = cursor.getLong(idIdx)
                    val calName = cursor.getString(nameIdx) ?: "(이름 없음)"
                    val acctName = cursor.getString(acctNameIdx) ?: ""
                    val acctType = cursor.getString(acctTypeIdx) ?: ""
                    val calColor = if (!cursor.isNull(colorIdx)) cursor.getInt(colorIdx) else null
                    val isVis = cursor.getInt(visIdx) == 1

                    calendars.add(
                        DeviceCalendarInfo(
                            id = calId,
                            displayName = calName,
                            accountName = acctName,
                            accountType = acctType,
                            color = calColor,
                            isVisible = isVis
                        )
                    )
                }
            }
        } catch (e: SecurityException) {
            // 캘린더 권한 미허용 시 빈 리스트
        } catch (e: Exception) {
            e.printStackTrace()
        }
        calendars
    }

    /**
     * 오늘(00:00:00.000)부터 내일(23:59:59.999)까지의 일정만 조회합니다. (모레 일정 제외)
     * - selectedCalendarIds가 비어있지 않은 경우 지정된 캘린더 ID의 일정만 필터링합니다.
     * - 일반 일정(ALL_DAY = 0): 기기 로컬 시간대(KST 등) 기준으로 오늘·내일 범위 및 현재 시각 이후 종료 일정 필터링
     * - 종일 일정(ALL_DAY = 1): Android CalendarProvider 규격상 UTC 00:00 기준으로 저장되므로,
     *   UTC 달력 날짜(yyyyMMdd)를 추출해 로컬 기준 오늘·내일 날짜와 정확히 일치하는 종일 일정만 포함
     */
    suspend fun fetchUpcomingCalendarEvents(
        selectedCalendarIds: Set<Long>? = null
    ): List<CalendarEventItem> = withContext(Dispatchers.IO) {
        val events = mutableListOf<CalendarEventItem>()
        val nowMillis = System.currentTimeMillis()
        val localTz = TimeZone.getDefault()

        val todayLocalCal = Calendar.getInstance(localTz).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfTodayLocal = todayLocalCal.timeInMillis

        val tomorrowStartLocalCal = (todayLocalCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, 1)
        }
        val startOfTomorrowLocal = tomorrowStartLocalCal.timeInMillis

        // 수정 완료: add(Calendar.DAY_OF_YEAR, 1)로 내일 23:59:59.999까지만 제한 (모레 제외)
        val endOfTomorrowLocal = (tomorrowStartLocalCal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis

        // 로컬 기준 오늘·내일의 날짜 정수값 (예: 20261014, 20261015)
        val localDateFormat = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
            timeZone = localTz
        }
        val todayDateInt = localDateFormat.format(Date(startOfTodayLocal)).toInt()
        val tomorrowDateInt = localDateFormat.format(Date(startOfTomorrowLocal)).toInt()

        // 종일 일정(UTC 00:00 저장)이 로컬 시간대 차이로 누락되지 않도록 쿼리 윈도우에 여유(±14시간) 부여 후 정밀 필터링
        val queryStart = startOfTodayLocal - 14 * 3600 * 1000L
        val queryEnd = endOfTomorrowLocal + 14 * 3600 * 1000L

        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, queryStart)
        ContentUris.appendId(builder, queryEnd)

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DISPLAY_COLOR
        )

        val selection = "${CalendarContract.Instances.VISIBLE} = 1"
        val sortOrder = "${CalendarContract.Instances.BEGIN} ASC"

        val utcDateFormat = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        try {
            context.contentResolver.query(
                builder.build(),
                projection,
                selection,
                null,
                sortOrder
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val calIdIdx = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_ID)
                val titleIdx = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val beginIdx = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val endIdx = cursor.getColumnIndex(CalendarContract.Instances.END)
                val allDayIdx = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                val locIdx = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
                val colorIdx = cursor.getColumnIndex(CalendarContract.Instances.DISPLAY_COLOR)

                while (cursor.moveToNext()) {
                    val eventId = cursor.getLong(idIdx)
                    val calId = cursor.getLong(calIdIdx)

                    // 사용자가 캘린더를 명시적으로 선택/해제한 경우(null이 아님):
                    // - selectedCalendarIds가 비어있으면(전체 해제): 모든 일정 제외 (0개 표시)
                    // - selectedCalendarIds가 비어있지 않으면: 선택된 ID에 포함되지 않은 일정 제외
                    if (selectedCalendarIds != null) {
                        if (selectedCalendarIds.isEmpty() || calId !in selectedCalendarIds) {
                            continue
                        }
                    }

                    val beginMillis = cursor.getLong(beginIdx)
                    val endMillis = cursor.getLong(endIdx)
                    val isAllDay = cursor.getInt(allDayIdx) == 1

                    val isTomorrowEvent: Boolean
                    val normalizedStartMillis: Long

                    if (isAllDay) {
                        // 종일 일정은 UTC 기준으로 시작일(inclusive)과 종료일(exclusive, -1ms) 날짜를 계산
                        val startUtcDateInt = utcDateFormat.format(Date(beginMillis)).toInt()
                        val effectiveEndMillis = if (endMillis > beginMillis) endMillis - 1L else beginMillis
                        val endUtcDateInt = utcDateFormat.format(Date(effectiveEndMillis)).toInt()

                        val coversToday = (todayDateInt in startUtcDateInt..endUtcDateInt)
                        val coversTomorrow = (tomorrowDateInt in startUtcDateInt..endUtcDateInt)

                        if (!coversToday && !coversTomorrow) {
                            // 어제 종료된 종일 일정이나 모레 시작하는 종일 일정은 제외
                            continue
                        }
                        isTomorrowEvent = !coversToday && coversTomorrow
                        normalizedStartMillis = if (coversToday) startOfTodayLocal else startOfTomorrowLocal
                    } else {
                        // 시간 지정 일정: 이미 끝난 일정 제외, 오늘 00:00 ~ 내일 23:59:59.999 범위를 벗어나면 제외
                        if (endMillis <= nowMillis) continue
                        if (beginMillis > endOfTomorrowLocal || endMillis <= startOfTodayLocal) continue

                        isTomorrowEvent = beginMillis >= startOfTomorrowLocal
                        normalizedStartMillis = beginMillis
                    }

                    events.add(
                        CalendarEventItem(
                            id = eventId,
                            calendarId = calId,
                            title = cursor.getString(titleIdx)?.ifBlank { "(제목 없음)" } ?: "(제목 없음)",
                            startTimeMillis = normalizedStartMillis,
                            endTimeMillis = endMillis,
                            isAllDay = isAllDay,
                            isTomorrow = isTomorrowEvent,
                            location = cursor.getString(locIdx)?.takeIf { it.isNotBlank() },
                            calendarColor = if (!cursor.isNull(colorIdx)) cursor.getInt(colorIdx) else null
                        )
                    )
                }
            }
        } catch (e: SecurityException) {
            // 캘린더 권한 미허용 시 빈 리스트 반환
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // 오늘 일정 우선, 그 다음 시작 시각 순으로 정렬
        events.sortedWith(
            compareBy<CalendarEventItem> { it.isTomorrow }
                .thenBy { !it.isAllDay }
                .thenBy { it.startTimeMillis }
        )
    }

    /**
     * OAuth2 액세스 토큰 취득 및 HTTP 401(토큰 만료) 발생 시 캐시 무효화(clearToken) 후 1회 자동 재시도 헬퍼
     */
    private fun executeWithFreshToken(
        account: Account,
        requestBuilder: (token: String) -> HttpURLConnection
    ): HttpURLConnection {
        var token = GoogleAuthUtil.getToken(context, account, TASKS_SCOPE)
        var conn = requestBuilder(token)
        if (conn.responseCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
            conn.disconnect()
            GoogleAuthUtil.clearToken(context, token)
            token = GoogleAuthUtil.getToken(context, account, TASKS_SCOPE)
            conn = requestBuilder(token)
        }
        return conn
    }

    /**
     * Google Tasks REST API v1을 호출하여 사용자의 기본 할 일 목록(@default, 최대 30개)을 가져옵니다.
     */
    suspend fun fetchGoogleTasks(account: Account): Result<List<GoogleTaskItem>> = withContext(Dispatchers.IO) {
        try {
            val endpoint = "https://tasks.googleapis.com/tasks/v1/lists/@default/tasks?showCompleted=false&showHidden=false&maxResults=30"
            val conn = executeWithFreshToken(account) { token ->
                (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Accept", "application/json")
                    connectTimeout = 8000
                    readTimeout = 8000
                }
            }

            val responseCode = conn.responseCode
            if (responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val itemsArray = json.optJSONArray("items")
                val tasks = mutableListOf<GoogleTaskItem>()

                if (itemsArray != null) {
                    for (i in 0 until itemsArray.length()) {
                        val obj = itemsArray.getJSONObject(i)
                        val title = obj.optString("title", "").trim()
                        if (title.isEmpty()) continue
                        val status = obj.optString("status", "needsAction")
                        if (status == "completed") continue
                        tasks.add(
                            GoogleTaskItem(
                                id = obj.getString("id"),
                                title = title,
                                notes = obj.optString("notes", "").takeIf { it.isNotEmpty() },
                                due = obj.optString("due", "").takeIf { it.isNotEmpty() },
                                isCompleted = (status == "completed")
                            )
                        )
                    }
                }
                // 미완료 할 일을 상단에, 완료된 할 일을 하단에 정렬
                Result.success(tasks.sortedBy { it.isCompleted })
            } else {
                val err = conn.errorStream?.bufferedReader().use { it?.readText() } ?: "HTTP $responseCode"
                Result.failure(IllegalStateException("Google Tasks 조회 실패 (HTTP $responseCode): $err"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 스탠바이 화면에서 할 일 체크박스를 터치했을 때 Google Tasks 완료/완료 취소 상태를 실제 서버에 반영합니다.
     * - 수정 사항: Android HttpURLConnection은 setRequestMethod("PATCH")를 지원하지 않으므로
     *   Google REST API 표준 호환 방식인 POST + "X-HTTP-Method-Override: PATCH" 헤더를 사용합니다.
     * - 완료 취소(needsAction) 전환 시 Google Tasks API 규격에 맞춰 "completed": null 을 함께 전송합니다.
     */
    suspend fun toggleGoogleTaskStatus(
        account: Account,
        task: GoogleTaskItem
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val newCompleted = !task.isCompleted
            val endpoint = "https://tasks.googleapis.com/tasks/v1/lists/${task.taskListId}/tasks/${task.id}"

            val payload = JSONObject().apply {
                put("id", task.id)
                if (newCompleted) {
                    put("status", "completed")
                } else {
                    put("status", "needsAction")
                    put("completed", JSONObject.NULL)
                }
            }

            val conn = executeWithFreshToken(account) { token ->
                (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("X-HTTP-Method-Override", "PATCH")
                    connectTimeout = 8000
                    readTimeout = 8000
                    doOutput = true

                    OutputStreamWriter(outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(payload.toString())
                        writer.flush()
                    }
                }
            }

            val responseCode = conn.responseCode
            if (responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
                Result.success(newCompleted)
            } else {
                val errBody = conn.errorStream?.bufferedReader().use { it?.readText() } ?: "HTTP $responseCode"
                Result.failure(IllegalStateException("HTTP $responseCode: $errBody"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
