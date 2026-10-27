package com.galaxystandby.app

import android.Manifest
import android.accounts.Account
import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TaskAlt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : ComponentActivity() {

    private lateinit var repository: GoogleWorkspaceRepository
    private var settingsState = mutableStateOf(StandBySettings())
    private var hasCompletedInitialSetupState = mutableStateOf(true)

    // 충전 케이블 분리 시 자동 종료를 위한 브로드캐스트 리시버 (갤럭시 모드 및 루틴 보조)
    private val powerDisconnectReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_POWER_DISCONNECTED) {
                if (settingsState.value.autoCloseOnUnplug) {
                    finishAndRemoveTask()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MusicManager.init(applicationContext)
        FocusManager.initAndSanitize(applicationContext, isRecreation = savedInstanceState != null)
        repository = GoogleWorkspaceRepository(applicationContext)
        loadSavedSettings()

        // 1. 화면 항상 켜짐 유지 (AOD/스탠바이 모드 필수) 및 잠금화면 위 표시
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        // 2. 상·하단 시스템 바(상태 표시줄, 내비게이션 바) 숨김 (풀스크린 몰입 모드)
        hideSystemBars()

        // 3. 충전 해제 감지 리시버 등록
        registerReceiver(powerDisconnectReceiver, IntentFilter(Intent.ACTION_POWER_DISCONNECTED))

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Color.Black, surface = Color.Black)) {
                StandByRootScreen(
                    repository = repository,
                    settings = settingsState.value,
                    hasCompletedInitialSetup = hasCompletedInitialSetupState.value,
                    onUpdateSettings = { updated ->
                        settingsState.value = updated
                        saveSettings(updated)
                    },
                    onCompleteInitialSetup = { updated ->
                        settingsState.value = updated
                        hasCompletedInitialSetupState.value = true
                        saveSettings(updated, markInitialSetupCompleted = true)
                    }
                )
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        MusicManager.refreshActiveSessions()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).let { controller ->
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun loadSavedSettings() {
        val prefs = getSharedPreferences("galaxy_standby_prefs", Context.MODE_PRIVATE)

        // 기본 설정값을 저장하기 전에 기존 설치 사용자 여부를 먼저 판정하여 초기 설정 강제 재표시를 방지합니다.
        val explicitSetupCompleted = prefs.getBoolean("has_completed_initial_setup", false)
        val isExistingUser = if (explicitSetupCompleted) {
            true
        } else {
            val knownSettingKeys = listOf(
                "font_style", "color_preset", "custom_hue", "clock_scale",
                "show_seconds", "use_24h", "night_dim", "auto_close_unplug",
                "burn_in_protection", "selected_calendar_ids", "show_calendar",
                "show_google_tasks", "show_music_widget", "show_focus_timer",
                "view_mode", "photo_uris"
            )
            val hasSavedMainSettings = knownSettingKeys.any { prefs.contains(it) }
            val hasSavedPhotoPermissions = try {
                contentResolver.persistedUriPermissions.isNotEmpty()
            } catch (_: Exception) {
                false
            }
            val hasGrantedCalendarPermission = ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_CALENDAR
            ) == PackageManager.PERMISSION_GRANTED
            val hasSignedInGoogleAccount = GoogleSignIn.getLastSignedInAccount(this)?.account != null

            hasSavedMainSettings || hasSavedPhotoPermissions || hasGrantedCalendarPermission || hasSignedInGoogleAccount
        }

        if (isExistingUser && !explicitSetupCompleted) {
            prefs.edit().putBoolean("has_completed_initial_setup", true).apply()
        }
        hasCompletedInitialSetupState.value = isExistingUser

        val fontName = prefs.getString("font_style", StandByFontStyle.DEFAULT_SANS.name)
        val colorName = prefs.getString("color_preset", StandByColorPreset.STANDBY_AMBER.name)
        val customHue = if (prefs.contains("custom_hue")) prefs.getFloat("custom_hue", 30f) else null
        val hasCustomCalSelection = prefs.contains("selected_calendar_ids")
        val calIds = if (hasCustomCalSelection) {
            val calIdStrings = prefs.getStringSet("selected_calendar_ids", emptySet()) ?: emptySet()
            calIdStrings.mapNotNull { it.toLongOrNull() }.toSet()
        } else {
            null
        }

        val showCalendar = prefs.getBoolean("show_calendar", true)
        val showMusicWidget = prefs.getBoolean("show_music_widget", true)
        val showFocusTimer = prefs.getBoolean("show_focus_timer", true)
        val focusAlertSound = prefs.getBoolean("focus_alert_sound", true)
        val focusAlertVibrate = prefs.getBoolean("focus_alert_vibrate", true)
        val focusEnableDnd = false
        val viewModeName = prefs.getString("view_mode", StandByViewMode.DUAL_SPLIT.name)
        val photoUrisRaw = prefs.getString("photo_uris", "") ?: ""
        val photoUris = if (photoUrisRaw.isNotBlank()) photoUrisRaw.split("\n").filter { it.isNotBlank() } else emptyList()
        val photoInterval = prefs.getInt("photo_interval", 10)
        val photoScaleName = prefs.getString("photo_scale", PhotoScaleType.CROP.name)
        val showClockOnPhoto = prefs.getBoolean("show_clock_on_photo", true)

        settingsState.value = StandBySettings(
            fontStyle = StandByFontStyle.entries.find { it.name == fontName } ?: StandByFontStyle.DEFAULT_SANS,
            colorPreset = StandByColorPreset.entries.find { it.name == colorName } ?: StandByColorPreset.STANDBY_AMBER,
            customHue = customHue,
            clockFontSizeScale = prefs.getFloat("clock_scale", 1.0f),
            showSeconds = prefs.getBoolean("show_seconds", true),
            use24HourFormat = prefs.getBoolean("use_24h", false),
            nightDimLevel = prefs.getFloat("night_dim", 0.85f),
            autoCloseOnUnplug = prefs.getBoolean("auto_close_unplug", true),
            burnInProtection = prefs.getBoolean("burn_in_protection", true),
            selectedCalendarIds = calIds,
            showCalendar = showCalendar,
            showGoogleTasks = prefs.getBoolean("show_google_tasks", true),
            showMusicWidget = showMusicWidget,
            showFocusTimer = showFocusTimer,
            focusAlertSound = focusAlertSound,
            focusAlertVibrate = focusAlertVibrate,
            focusEnableDnd = focusEnableDnd,
            viewMode = StandByViewMode.entries.find { it.name == viewModeName } ?: StandByViewMode.DUAL_SPLIT,
            photoUris = photoUris,
            photoIntervalSeconds = photoInterval,
            photoScaleType = PhotoScaleType.entries.find { it.name == photoScaleName } ?: PhotoScaleType.CROP,
            showClockOnPhoto = showClockOnPhoto
        )
    }

    private fun saveSettings(s: StandBySettings, markInitialSetupCompleted: Boolean = false) {
        val prefs = getSharedPreferences("galaxy_standby_prefs", Context.MODE_PRIVATE).edit()
        if (markInitialSetupCompleted) {
            prefs.putBoolean("has_completed_initial_setup", true)
        }
        prefs.putString("font_style", s.fontStyle.name)
        prefs.putString("color_preset", s.colorPreset.name)
        if (s.customHue != null) {
            prefs.putFloat("custom_hue", s.customHue)
        } else {
            prefs.remove("custom_hue")
        }
        prefs.putFloat("clock_scale", s.clockFontSizeScale)
        prefs.putBoolean("show_seconds", s.showSeconds)
        prefs.putBoolean("use_24h", s.use24HourFormat)
        prefs.putFloat("night_dim", s.nightDimLevel)
        prefs.putBoolean("auto_close_unplug", s.autoCloseOnUnplug)
        prefs.putBoolean("burn_in_protection", s.burnInProtection)
        if (s.selectedCalendarIds != null) {
            prefs.putStringSet("selected_calendar_ids", s.selectedCalendarIds.map { it.toString() }.toSet())
        } else {
            prefs.remove("selected_calendar_ids")
        }
        prefs.putBoolean("show_calendar", s.showCalendar)
        prefs.putBoolean("show_google_tasks", s.showGoogleTasks)
        prefs.putBoolean("show_music_widget", s.showMusicWidget)
        prefs.putBoolean("show_focus_timer", s.showFocusTimer)
        prefs.putBoolean("focus_alert_sound", s.focusAlertSound)
        prefs.putBoolean("focus_alert_vibrate", s.focusAlertVibrate)
        prefs.putBoolean("focus_enable_dnd", false)
        prefs.putString("view_mode", s.viewMode.name)
        prefs.putString("photo_uris", s.photoUris.joinToString("\n"))
        prefs.putInt("photo_interval", s.photoIntervalSeconds)
        prefs.putString("photo_scale", s.photoScaleType.name)
        prefs.putBoolean("show_clock_on_photo", s.showClockOnPhoto)
        prefs.apply()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            FocusManager.onActivityDestroyed(applicationContext, isChangingConfigurations)
        } catch (_: Exception) {}
        try {
            unregisterReceiver(powerDisconnectReceiver)
        } catch (_: Exception) {}
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StandByRootScreen(
    repository: GoogleWorkspaceRepository,
    settings: StandBySettings,
    hasCompletedInitialSetup: Boolean,
    onUpdateSettings: (StandBySettings) -> Unit,
    onCompleteInitialSetup: (StandBySettings) -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
    val scope = rememberCoroutineScope()

    val gso = remember {
        GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope("https://www.googleapis.com/auth/tasks"))
            .build()
    }
    val googleSignInClient = remember { GoogleSignIn.getClient(context, gso) }

    // 실시간 시계 상태 (1초 주기 갱신)
    var currentTimeMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            currentTimeMillis = System.currentTimeMillis()
            delay(1000L)
        }
    }

    // OLED 번인 방지 픽셀 시프트 (1분마다 반경 4px 내에서 미세 원형 이동)
    val minuteTick = (currentTimeMillis / 60_000L).toInt()
    val burnInOffset = remember(minuteTick, settings.burnInProtection) {
        if (!settings.burnInProtection) IntOffset.Zero
        else {
            val angle = (minuteTick % 12) * (Math.PI / 6.0)
            IntOffset(
                x = (cos(angle) * 4.0).roundToInt(),
                y = (sin(angle) * 4.0).roundToInt()
            )
        }
    }

    // 캘린더 권한 상태
    var hasCalendarPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    // Google 계정 로그인 상태 (Google Tasks 연동용)
    var googleAccount by remember {
        mutableStateOf<Account?>(GoogleSignIn.getLastSignedInAccount(context)?.account)
    }

    // 동기화된 데이터 상태 (완료된 할 일은 항상 제외)
    var calendarEvents by remember { mutableStateOf<List<CalendarEventItem>>(emptyList()) }
    var googleTasks by remember { mutableStateOf<List<GoogleTaskItem>>(emptyList()) }
    var tasksError by remember { mutableStateOf<String?>(null) }
    var pendingConsentIntent by remember { mutableStateOf<Intent?>(null) }
    var isSyncing by remember { mutableStateOf(false) }

    // 설정 모달, 캘린더 선택 모달 및 최초 연동 선택 모달 상태
    var showSettingsModal by remember { mutableStateOf(false) }
    var showCalendarPickerModal by remember { mutableStateOf(false) }
    var showInitialSetupModal by remember(hasCompletedInitialSetup) { mutableStateOf(!hasCompletedInitialSetup) }
    var isInitialSetupReopenedFromSettings by remember { mutableStateOf(false) }
    var pendingGoogleSignInAfterCalendarPermission by remember { mutableStateOf(false) }
    var pendingOpenCalendarPickerAfterPermission by remember { mutableStateOf(false) }

    // Google 계정 연결 해제 함수 (P1-1: signOut 실행 및 메모리 상태 초기화, 재연결 허용)
    fun disconnectGoogleAccount() {
        googleSignInClient.signOut().addOnCompleteListener { task ->
            if (task.isSuccessful) {
                googleAccount = null
                googleTasks = emptyList()
                tasksError = null
                pendingConsentIntent = null
                Toast.makeText(context, "Google 계정 연결이 해제되었습니다.", Toast.LENGTH_SHORT).show()
            } else {
                android.util.Log.w("StandByTasks", "Google sign-out failed", task.exception)
                tasksError = "Google 계정 연결 해제에 실패했습니다. 다시 시도해 주세요."
                Toast.makeText(context, "Google 계정 연결 해제에 실패했습니다.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 데이터 동기화 함수 (선택 기능 OFF 상태일 때는 불필요한 조회·네트워크 호출 완전 차단 및 잔존 메모리 초기화)
    fun refreshAllData(
        activeShowCalendar: Boolean = settings.showCalendar,
        activeShowTasks: Boolean = settings.showGoogleTasks
    ) {
        scope.launch {
            if (!activeShowCalendar && !activeShowTasks) {
                calendarEvents = emptyList()
                googleTasks = emptyList()
                tasksError = null
                pendingConsentIntent = null
                isSyncing = false
                return@launch
            }
            isSyncing = true
            if (activeShowCalendar && hasCalendarPermission) {
                calendarEvents = repository.fetchUpcomingCalendarEvents(settings.selectedCalendarIds)
            } else {
                calendarEvents = emptyList()
            }
            if (activeShowTasks) {
                val targetAccount = googleAccount
                if (targetAccount != null) {
                    val result = repository.fetchGoogleTasks(targetAccount)
                    // 레이스 컨디션 방지: 응답 완료 시점에 동일한 계정으로 로그인되어 있고 Tasks가 활성화되어 있는지 검증
                    if (googleAccount == targetAccount && settings.showGoogleTasks) {
                        result.onSuccess { fetched ->
                            // 미완료 할 일만 화면에 유지
                            googleTasks = fetched.filter { !it.isCompleted }
                            tasksError = null
                            pendingConsentIntent = null
                        }.onFailure { err ->
                            android.util.Log.w("StandByTasks", "Google Tasks fetch error", err)
                            if (err is UserRecoverableAuthException && err.intent != null) {
                                pendingConsentIntent = err.intent
                                tasksError = "Google Tasks 접근 권한 승인이 필요합니다. 여기를 터치해 권한을 허용해 주세요."
                            } else {
                                tasksError = "할 일 목록을 불러오지 못했습니다. 네트워크 상태를 확인하거나 잠시 후 다시 시도해 주세요."
                            }
                        }
                    }
                } else {
                    googleTasks = emptyList()
                    tasksError = null
                    pendingConsentIntent = null
                }
            } else {
                // Tasks 패널 OFF 상태: 메모리 할 일 및 오류 상태 초기화 (Google 계정 로그인은 유지)
                googleTasks = emptyList()
                tasksError = null
                pendingConsentIntent = null
            }
            isSyncing = false
        }
    }

    // ON_RESUME 시 캘린더 권한 변경 감지 (권한 철회 시 이전 일정 데이터 즉시 숨김)
    val rootLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(rootLifecycleOwner, settings.showCalendar) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val grantedNow = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_CALENDAR
                ) == PackageManager.PERMISSION_GRANTED
                val wasGranted = hasCalendarPermission
                hasCalendarPermission = grantedNow
                if (!grantedNow) {
                    calendarEvents = emptyList()
                } else if (!wasGranted && settings.showCalendar) {
                    refreshAllData(activeShowCalendar = true)
                }
            }
        }
        rootLifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            rootLifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Google OAuth 권한 추가 승인 런처
    val consentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        pendingConsentIntent = null
        refreshAllData()
    }

    // Google 로그인 런처
    val googleSignInLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        try {
            val task = GoogleSignIn.getSignedInAccountFromIntent(activityResult.data)
            val signedInAccount = task.getResult(ApiException::class.java)
            googleAccount = signedInAccount.account
            tasksError = null
            refreshAllData(activeShowTasks = true)
        } catch (e: ApiException) {
            android.util.Log.w("StandByTasks", "Google sign-in failed: statusCode=${e.statusCode}", e)
            val fallbackAccount = GoogleSignIn.getLastSignedInAccount(context)?.account
            if (fallbackAccount != null) {
                googleAccount = fallbackAccount
                refreshAllData(activeShowTasks = true)
            } else {
                tasksError = "Google 계정 연결이 완료되지 않았습니다. 다시 시도하거나 연결 없이 다른 기능을 계속 사용할 수 있습니다."
            }
        }
    }

    // 캘린더 권한 런처
    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCalendarPermission = granted
        if (!granted) {
            calendarEvents = emptyList()
        } else {
            refreshAllData(activeShowCalendar = true)
            if (pendingOpenCalendarPickerAfterPermission && !pendingGoogleSignInAfterCalendarPermission) {
                showCalendarPickerModal = true
            }
        }
        pendingOpenCalendarPickerAfterPermission = false
        if (pendingGoogleSignInAfterCalendarPermission) {
            pendingGoogleSignInAfterCalendarPermission = false
            if (googleAccount == null) {
                googleSignInLauncher.launch(googleSignInClient.signInIntent)
            }
        }
    }

    // Android Photo Picker 런처 (최대 50장)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(50)
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {}
            }
            val uriStrings = uris.map { it.toString() }
            onUpdateSettings(settings.copy(photoUris = uriStrings))
        }
    }

    // Google Tasks 패널 활성화/비활성화 시 처리 (패널 OFF 시 메모리 정리 및 로그인 상태 보존, 패널 ON 시 재조회)
    LaunchedEffect(settings.showGoogleTasks) {
        if (settings.showGoogleTasks) {
            if (googleAccount == null) {
                val cachedAccount = GoogleSignIn.getLastSignedInAccount(context)?.account
                if (cachedAccount != null) {
                    googleAccount = cachedAccount
                } else {
                    googleSignInClient.silentSignIn().addOnSuccessListener { account ->
                        if (account.account != null) {
                            googleAccount = account.account
                        }
                    }
                }
            } else {
                // 이미 계정이 연결되어 있는 상태에서 패널을 다시 켠 경우 최신 데이터 즉시 재조회
                refreshAllData(activeShowTasks = true)
            }
        } else {
            // 패널 OFF: 화면 위젯 숨김에 맞춰 메모리 할 일 목록 및 오류 상태 초기화 (Google 계정 로그인은 유지)
            googleTasks = emptyList()
            tasksError = null
            pendingConsentIntent = null
        }
    }

    // 주기적 동기화 (캘린더·Tasks가 모두 OFF이면 불필요한 주기적 갱신을 중단하고, 다시 ON 되면 즉시 동기화 재개)
    LaunchedEffect(
        settings.showCalendar,
        hasCalendarPermission,
        settings.selectedCalendarIds,
        settings.showGoogleTasks,
        googleAccount
    ) {
        if (!settings.showCalendar) {
            calendarEvents = emptyList()
        }
        if (!settings.showCalendar && !settings.showGoogleTasks) {
            isSyncing = false
            return@LaunchedEffect
        }
        while (true) {
            refreshAllData()
            delay(5 * 60 * 1000L)
        }
    }

    // 무한 순환 스와이프를 위한 가상 페이지 상수 (가상 중앙에서 시작하여 양방향 끝없이 순환)
    val virtualLoopTotal = 100_000

    val focusCount = if (settings.showFocusTimer) 1 else 0
    val leftActualCount = 3 + focusCount + 1
    val leftInitialPage = (virtualLoopTotal / 2) - ((virtualLoopTotal / 2) % leftActualCount)
    val leftPagerState = key(leftActualCount) {
        rememberPagerState(initialPage = leftInitialPage, pageCount = { virtualLoopTotal })
    }

    val rightPages = remember(
        settings.showCalendar,
        settings.showGoogleTasks,
        settings.showMusicWidget
    ) {
        settings.activeRightPanePages
    }
    val rightActualCount = rightPages.size.coerceAtLeast(1)
    val rightInitialPage = (virtualLoopTotal / 2) - ((virtualLoopTotal / 2) % rightActualCount)
    val rightPagerState = key(rightPages) {
        rememberPagerState(initialPage = rightInitialPage, pageCount = { virtualLoopTotal })
    }

    // 시계/상태 영역 컴포저블
    val clockAndStatusPane: @Composable (Modifier) -> Unit = { paneModifier ->
        Box(
            modifier = paneModifier.combinedClickable(
                onClick = {},
                onLongClick = { showSettingsModal = true }
            )
        ) {
            VerticalPager(
                state = leftPagerState,
                modifier = Modifier.fillMaxSize()
            ) { virtualPage ->
                val page = ((virtualPage % leftActualCount) + leftActualCount) % leftActualCount
                if (page == leftActualCount - 1) {
                    // 마지막 페이지는 항상 사진 액자 위젯
                    PhotoFrameWidget(
                        photoUris = settings.photoUris,
                        intervalSeconds = settings.photoIntervalSeconds,
                        scaleType = settings.photoScaleType,
                        showClock = settings.showClockOnPhoto,
                        currentTimeMillis = currentTimeMillis,
                        settings = settings,
                        isFullScreen = false,
                        onOpenPhotoPicker = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onOpenSettings = { showSettingsModal = true }
                    )
                } else if (settings.showFocusTimer && page == leftActualCount - 2) {
                    // 사진 액자 바로 앞 페이지는 집중 모드 타이머
                    FocusTimerWidget(
                        settings = settings,
                        isPortrait = isPortrait,
                        onOpenSettings = { showSettingsModal = true },
                        onUpdateSettings = onUpdateSettings,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    when (page) {
                        0 -> LeftClockMainPage(
                            currentTimeMillis = currentTimeMillis,
                            settings = settings,
                            isPortrait = isPortrait,
                            onOpenSettings = { showSettingsModal = true }
                        )
                        1 -> LeftBatteryAndAlarmPage(
                            currentTimeMillis = currentTimeMillis,
                            settings = settings,
                            isPortrait = isPortrait
                        )
                        2 -> LeftMiniMonthCalendarPage(
                            currentTimeMillis = currentTimeMillis,
                            events = calendarEvents,
                            settings = settings
                        )
                    }
                }
            }

            val currentLeftLogicalPage = ((leftPagerState.currentPage % leftActualCount) + leftActualCount) % leftActualCount
            VerticalPageIndicator(
                pageCount = leftActualCount,
                currentPage = currentLeftLogicalPage,
                activeColor = settings.activePrimaryColor,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 4.dp)
            )
        }
    }

    // 캘린더/할 일 영역 컴포저블 (활성 페이지 목록에 따른 동적 무한 Pager 구성)
    val googleWorkspacePane: @Composable (Modifier) -> Unit = { paneModifier ->
        Box(modifier = paneModifier) {
            key(rightPages) {
                VerticalPager(
                    state = rightPagerState,
                    userScrollEnabled = rightActualCount > 1,
                    modifier = Modifier.fillMaxSize()
                ) { virtualPage ->
                    val pageIndex = ((virtualPage % rightActualCount) + rightActualCount) % rightActualCount
                    when (rightPages[pageIndex]) {
                        RightPanePage.CALENDAR -> RightGoogleCalendarPage(
                            events = calendarEvents,
                            hasPermission = hasCalendarPermission,
                            settings = settings,
                            isSyncing = isSyncing,
                            reserveTopEndSpace = !isPortrait,
                            onRequestPermission = {
                                calendarPermissionLauncher.launch(Manifest.permission.READ_CALENDAR)
                            },
                            onOpenCalendarPicker = {
                                showCalendarPickerModal = true
                            },
                            onHideCalendarPanel = {
                                onUpdateSettings(settings.copy(showCalendar = false))
                            },
                            onRefresh = { refreshAllData() }
                        )
                        RightPanePage.GOOGLE_TASKS -> RightGoogleTasksPage(
                            tasks = googleTasks,
                            googleAccount = googleAccount,
                            errorMessage = tasksError,
                            settings = settings,
                            reserveTopEndSpace = !isPortrait,
                            onConnectGoogleTasks = {
                                googleSignInLauncher.launch(googleSignInClient.signInIntent)
                            },
                            onHideTasksPanel = {
                                onUpdateSettings(settings.copy(showGoogleTasks = false))
                            },
                            onErrorBannerClick = {
                                val consent = pendingConsentIntent
                                if (consent != null) {
                                    consentLauncher.launch(consent)
                                } else {
                                    tasksError = null
                                    refreshAllData()
                                }
                            },
                            onToggleTask = { task ->
                                val acct = googleAccount ?: return@RightGoogleTasksPage
                                val previousTasks = googleTasks
                                scope.launch {
                                    // 1. 완료 체크 시 화면 목록에서 즉시 숨김 처리
                                    googleTasks = previousTasks.filter { it.id != task.id }
                                    tasksError = null

                                    // 2. Google Tasks API 완료 처리 호출
                                    val result = repository.toggleGoogleTaskStatus(acct, task)
                                    result.onSuccess {
                                        refreshAllData()
                                    }.onFailure { err ->
                                        android.util.Log.w("StandByTasks", "Google Tasks toggle error", err)
                                        // 3. 실패 시 원래 목록으로 즉시 복구하고 오류 배너 표시
                                        googleTasks = previousTasks
                                        if (err is UserRecoverableAuthException && err.intent != null) {
                                            pendingConsentIntent = err.intent
                                            tasksError = "권한 승인이 필요합니다. 이 알림을 터치해 Google Tasks 권한을 허용해 주세요."
                                        } else {
                                            tasksError = "할 일 완료 처리에 실패하여 원래 상태로 복구되었습니다. 잠시 후 다시 시도해 주세요."
                                        }
                                    }
                                }
                            },
                            onRefresh = { refreshAllData() }
                        )
                        RightPanePage.COMBINED_SUMMARY -> RightCombinedSummaryPage(
                            events = calendarEvents,
                            tasks = googleTasks,
                            settings = settings,
                            reserveTopEndSpace = !isPortrait
                        )
                        RightPanePage.MUSIC -> MusicWidget(
                            settings = settings,
                            isPortrait = isPortrait,
                            modifier = Modifier.fillMaxSize()
                        )
                        RightPanePage.PHOTO_FRAME -> PhotoFrameWidget(
                            photoUris = settings.photoUris,
                            intervalSeconds = settings.photoIntervalSeconds,
                            scaleType = settings.photoScaleType,
                            showClock = settings.showClockOnPhoto,
                            currentTimeMillis = currentTimeMillis,
                            settings = settings,
                            isFullScreen = false,
                            onOpenPhotoPicker = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            onOpenSettings = { showSettingsModal = true }
                        )
                    }
                }
            }

            if (rightActualCount > 1) {
                val currentRightLogicalPage = ((rightPagerState.currentPage % rightActualCount) + rightActualCount) % rightActualCount
                VerticalPageIndicator(
                    pageCount = rightActualCount,
                    currentPage = currentRightLogicalPage,
                    activeColor = settings.activePrimaryColor,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 2.dp)
                )
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .alpha(settings.nightDimLevel)
            .padding(
                horizontal = if (settings.viewMode == StandByViewMode.FULL_PHOTO) 0.dp else if (isPortrait) 22.dp else 28.dp,
                vertical = if (settings.viewMode == StandByViewMode.FULL_PHOTO) 0.dp else if (isPortrait) 24.dp else 18.dp
            )
            .offset { burnInOffset }
    ) {
        if (settings.viewMode == StandByViewMode.FULL_PHOTO) {
            // ================= [전체화면 사진 액자 모드] =================
            PhotoFrameWidget(
                photoUris = settings.photoUris,
                intervalSeconds = settings.photoIntervalSeconds,
                scaleType = settings.photoScaleType,
                showClock = settings.showClockOnPhoto,
                currentTimeMillis = currentTimeMillis,
                settings = settings,
                isFullScreen = true,
                onOpenPhotoPicker = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onOpenSettings = { showSettingsModal = true },
                modifier = Modifier.fillMaxSize()
            )
        } else if (isPortrait) {
            // ================= [세로 모드: 상·하 2분할 레이아웃] =================
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                clockAndStatusPane(
                    Modifier
                        .weight(0.42f)
                        .fillMaxWidth()
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.12f))
                )

                googleWorkspacePane(
                    Modifier
                        .weight(0.58f)
                        .fillMaxWidth()
                )
            }
        } else {
            // ================= [가로 모드: 좌·우 2분할 레이아웃] =================
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                clockAndStatusPane(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight(0.82f)
                        .background(Color.White.copy(alpha = 0.12f))
                )

                googleWorkspacePane(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
        }

        // 우측 상단 미니 설정 & 동기화 아이콘
        Row(
            modifier = Modifier.align(Alignment.TopEnd),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { refreshAllData() },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "동기화 새로고침",
                    tint = Color.White.copy(alpha = 0.4f),
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = { showSettingsModal = true },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "폰트 및 색상 설정",
                    tint = Color.White.copy(alpha = 0.4f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // 폰트·색상 커스터마이징 모달 시트
        AnimatedVisibility(
            visible = showSettingsModal,
            modifier = Modifier.align(Alignment.Center)
        ) {
            CustomizationDialog(
                settings = settings,
                isPortrait = isPortrait,
                googleAccount = googleAccount,
                onDisconnectGoogleAccount = { disconnectGoogleAccount() },
                onUpdateSettings = onUpdateSettings,
                onOpenCalendarPicker = {
                    showSettingsModal = false
                    showCalendarPickerModal = true
                },
                onOpenInitialSetup = {
                    showSettingsModal = false
                    isInitialSetupReopenedFromSettings = true
                    showInitialSetupModal = true
                },
                onOpenPhotoPicker = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onDismiss = { showSettingsModal = false }
            )
        }

        // 표시할 캘린더 선택 모달 다이얼로그
        AnimatedVisibility(
            visible = showCalendarPickerModal,
            modifier = Modifier.align(Alignment.Center)
        ) {
            CalendarSelectionDialog(
                settings = settings,
                repository = repository,
                hasPermission = hasCalendarPermission,
                isPortrait = isPortrait,
                onRequestPermission = {
                    calendarPermissionLauncher.launch(Manifest.permission.READ_CALENDAR)
                },
                onUpdateSettings = { updated ->
                    onUpdateSettings(updated)
                    refreshAllData(activeShowCalendar = updated.showCalendar, activeShowTasks = updated.showGoogleTasks)
                },
                onDismiss = { showCalendarPickerModal = false }
            )
        }

        // 최초 실행 및 재설정용 선택형 서비스 연동 안내 모달 다이얼로그
        AnimatedVisibility(
            visible = showInitialSetupModal,
            modifier = Modifier.align(Alignment.Center)
        ) {
            InitialSetupDialog(
                settings = settings,
                isPortrait = isPortrait,
                isReopenedFromSettings = isInitialSetupReopenedFromSettings,
                hasCalendarPermission = hasCalendarPermission,
                googleAccount = googleAccount,
                onApplySelection = { useCalendar, useGoogleTasks ->
                    val updated = settings.copy(
                        showCalendar = useCalendar,
                        showGoogleTasks = useGoogleTasks
                    )
                    onCompleteInitialSetup(updated)
                    showInitialSetupModal = false
                    isInitialSetupReopenedFromSettings = false

                    val needCalPermission = useCalendar && !hasCalendarPermission
                    val needTasksSignIn = useGoogleTasks && googleAccount == null

                    if (needCalPermission) {
                        pendingOpenCalendarPickerAfterPermission = true
                        pendingGoogleSignInAfterCalendarPermission = needTasksSignIn
                        calendarPermissionLauncher.launch(Manifest.permission.READ_CALENDAR)
                    } else if (needTasksSignIn) {
                        googleSignInLauncher.launch(googleSignInClient.signInIntent)
                    } else {
                        refreshAllData(activeShowCalendar = useCalendar, activeShowTasks = useGoogleTasks)
                    }
                },
                onDismissCancel = {
                    // 재설정 화면을 취소하면 기존 선택값을 그대로 유지하고, 최초 실행에서 닫으면 현재 설정 기준으로 완료 처리
                    if (!isInitialSetupReopenedFromSettings) {
                        onCompleteInitialSetup(settings)
                    }
                    showInitialSetupModal = false
                    isInitialSetupReopenedFromSettings = false
                }
            )
        }
    }
}

@Composable
fun LeftClockMainPage(
    currentTimeMillis: Long,
    settings: StandBySettings,
    isPortrait: Boolean,
    onOpenSettings: () -> Unit
) {
    val timePattern = if (settings.use24HourFormat) "HH:mm" else "hh:mm"
    val timeText = remember(currentTimeMillis, settings.use24HourFormat) {
        SimpleDateFormat(timePattern, Locale.KOREA).format(Date(currentTimeMillis))
    }
    val secondsText = remember(currentTimeMillis) {
        SimpleDateFormat(":ss", Locale.KOREA).format(Date(currentTimeMillis))
    }
    val amPmText = remember(currentTimeMillis) {
        SimpleDateFormat("a", Locale.KOREA).format(Date(currentTimeMillis))
    }
    val dateText = remember(currentTimeMillis) {
        SimpleDateFormat("M월 d일 EEEE", Locale.KOREA).format(Date(currentTimeMillis))
    }

    val baseClockSp = if (isPortrait) 84f else 92f
    val baseSecSp = if (isPortrait) 28f else 30f

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(end = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = if (isPortrait) Alignment.CenterHorizontally else Alignment.Start
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = dateText,
                color = settings.activeSecondaryColor,
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = (20f * settings.clockFontSizeScale).sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            if (!settings.use24HourFormat) {
                Surface(
                    color = settings.activePrimaryColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = amPmText,
                        color = settings.activePrimaryColor,
                        fontFamily = settings.fontStyle.fontFamily,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text = timeText,
                color = settings.activePrimaryColor,
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = (baseClockSp * settings.clockFontSizeScale).sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-2).sp,
                maxLines = 1,
                softWrap = false
            )
            if (settings.showSeconds) {
                Text(
                    text = secondsText,
                    color = settings.activeSecondaryColor.copy(alpha = 0.75f),
                    fontFamily = settings.fontStyle.fontFamily,
                    fontSize = (baseSecSp * settings.clockFontSizeScale).sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(bottom = 14.dp, start = 4.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "위·아래로 스와이프하여 배터리/달력 보기 · 길게 눌러 스타일 변경",
            color = Color.White.copy(alpha = 0.28f),
            fontFamily = settings.fontStyle.fontFamily,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickable { onOpenSettings() }
        )
    }
}

@Composable
fun LeftBatteryAndAlarmPage(
    currentTimeMillis: Long,
    settings: StandBySettings,
    isPortrait: Boolean
) {
    val context = LocalContext.current
    val batteryStatus = remember(currentTimeMillis / 10_000L) {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val plugLabel = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "무선 충전 중"
            BatteryManager.BATTERY_PLUGGED_AC -> "초고속/유선 충전 중"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB 충전 중"
            else -> "배터리 사용 중"
        }
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        Triple(pct, plugLabel, tempTenths / 10.0f)
    }

    // 시스템 시계 다음 알람 상태 관리
    var nextAlarmInfo by remember { mutableStateOf(AlarmHelper.getNextAlarmInfo(context)) }

    // 1. ACTION_NEXT_ALARM_CLOCK_CHANGED 브로드캐스트 수신 시 실시간 갱신
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                nextAlarmInfo = AlarmHelper.getNextAlarmInfo(context)
            }
        }
        val filter = IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {}
        }
    }

    // 2. 알람 화면 종료 후 StandBy로 복귀 시(ON_RESUME) 최신 알람 상태 갱신
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                nextAlarmInfo = AlarmHelper.getNextAlarmInfo(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // 3. 1분 주기 갱신
    LaunchedEffect(currentTimeMillis / 60_000L) {
        nextAlarmInfo = AlarmHelper.getNextAlarmInfo(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(end = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = if (isPortrait) Alignment.CenterHorizontally else Alignment.Start
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.BatteryChargingFull,
                contentDescription = null,
                tint = settings.activePrimaryColor,
                modifier = Modifier.size(36.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "${batteryStatus.first}%",
                color = settings.activePrimaryColor,
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = if (isPortrait) 56.sp else 68.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Text(
            text = "${batteryStatus.second} · 기기 온도 ${batteryStatus.third}°C",
            color = settings.activeSecondaryColor,
            fontFamily = settings.fontStyle.fontFamily,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 알람 카드: 탭 시 기본 시계 알람 목록 실행, 우측 (+) 버튼으로 새 알람 추가
        Surface(
            color = Color.White.copy(alpha = 0.08f),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth(if (isPortrait) 0.95f else 0.9f)
                .clickable {
                    AlarmHelper.openAlarmList(context)
                }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Alarm,
                        contentDescription = "알람",
                        tint = if (nextAlarmInfo != null) settings.activePrimaryColor else Color.White.copy(alpha = 0.4f),
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "다음 알람",
                                color = Color.White.copy(alpha = 0.5f),
                                fontFamily = settings.fontStyle.fontFamily,
                                fontSize = 12.sp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "· 탭하여 목록",
                                color = Color.White.copy(alpha = 0.35f),
                                fontFamily = settings.fontStyle.fontFamily,
                                fontSize = 11.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = nextAlarmInfo?.formattedDisplay ?: "예정된 알람 없음",
                            color = if (nextAlarmInfo != null) Color.White else Color.White.copy(alpha = 0.6f),
                            fontFamily = settings.fontStyle.fontFamily,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                IconButton(
                    onClick = { AlarmHelper.openSetAlarm(context) },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "알람 추가",
                        tint = settings.activePrimaryColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun LeftMiniMonthCalendarPage(
    currentTimeMillis: Long,
    events: List<CalendarEventItem>,
    settings: StandBySettings
) {
    val cal = remember(currentTimeMillis / 60_000L) {
        Calendar.getInstance().apply { timeInMillis = currentTimeMillis }
    }
    val todayDay = cal.get(Calendar.DAY_OF_MONTH)
    val monthHeader = remember(currentTimeMillis / 60_000L) {
        SimpleDateFormat("yyyy년 M월", Locale.KOREA).format(Date(currentTimeMillis))
    }

    val firstDayOffset = remember(currentTimeMillis / 60_000L) {
        val temp = (cal.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
        temp.get(Calendar.DAY_OF_WEEK) - 1
    }
    val maxDays = cal.getActualMaximum(Calendar.DAY_OF_MONTH)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(end = 16.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = monthHeader,
            color = settings.activePrimaryColor,
            fontFamily = settings.fontStyle.fontFamily,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))

        val dayLabels = listOf("일", "월", "화", "수", "목", "금", "토")
        Row(modifier = Modifier.fillMaxWidth()) {
            dayLabels.forEach { label ->
                Text(
                    text = label,
                    color = settings.activeSecondaryColor.copy(alpha = 0.7f),
                    fontFamily = settings.fontStyle.fontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))

        val totalCells = firstDayOffset + maxDays
        val rows = (totalCells + 6) / 7
        for (r in 0 until rows) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
            ) {
                for (c in 0 until 7) {
                    val cellIndex = r * 7 + c
                    val dayNum = cellIndex - firstDayOffset + 1
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (dayNum in 1..maxDays) {
                            val isToday = (dayNum == todayDay)
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isToday) settings.activePrimaryColor else Color.Transparent
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = dayNum.toString(),
                                    color = if (isToday) Color.Black else Color.White.copy(alpha = 0.85f),
                                    fontFamily = settings.fontStyle.fontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RightGoogleCalendarPage(
    events: List<CalendarEventItem>,
    hasPermission: Boolean,
    settings: StandBySettings,
    isSyncing: Boolean,
    reserveTopEndSpace: Boolean,
    onRequestPermission: () -> Unit,
    onOpenCalendarPicker: () -> Unit,
    onHideCalendarPanel: () -> Unit,
    onRefresh: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(end = 14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = if (reserveTopEndSpace) 72.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CalendarToday,
                    contentDescription = null,
                    tint = settings.activePrimaryColor,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "캘린더 일정 (오늘·내일)",
                    color = settings.activePrimaryColor,
                    fontFamily = settings.fontStyle.fontFamily,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = if (isSyncing) "동기화 중..." else "${events.size}건",
                    color = settings.activeSecondaryColor.copy(alpha = 0.7f),
                    fontFamily = settings.fontStyle.fontFamily,
                    fontSize = 13.sp
                )
                if (hasPermission) {
                    IconButton(
                        onClick = onOpenCalendarPicker,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FilterList,
                            contentDescription = "캘린더 필터",
                            tint = if (settings.selectedCalendarIds != null) settings.activePrimaryColor else Color.White.copy(alpha = 0.5f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (!hasPermission) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    color = Color.White.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onRequestPermission() }
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = "캘린더 일정을 연동할 수 있습니다",
                            color = settings.activePrimaryColor,
                            fontFamily = settings.fontStyle.fontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "여기를 터치해 권한을 허용하면 Android 기기에 등록되어 접근 가능한 공용 캘린더(Google, 삼성, 아웃룩 등) 일정을 불러옵니다.",
                            color = Color.White.copy(alpha = 0.85f),
                            fontFamily = settings.fontStyle.fontFamily,
                            fontSize = 13.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "※ 권한을 허용하지 않아도 시계, 배터리, 음악, 집중 타이머 등 기본 기능은 제한 없이 정상 동작합니다.",
                            color = Color.White.copy(alpha = 0.45f),
                            fontFamily = settings.fontStyle.fontFamily,
                            fontSize = 11.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    TextButton(onClick = onHideCalendarPanel) {
                        Text(
                            text = "캘린더 일정 패널 숨기기 (사용 안 함)",
                            color = Color.White.copy(alpha = 0.5f),
                            fontFamily = settings.fontStyle.fontFamily,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        } else if (events.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.CenterStart
            ) {
                Column {
                    val emptyTitle = when {
                        settings.selectedCalendarIds == null -> "오늘과 내일 예정된 일정이 없습니다"
                        settings.selectedCalendarIds.isEmpty() -> "선택된 캘린더가 없어 일정을 표시하지 않습니다"
                        else -> "선택된 캘린더에 오늘·내일 일정이 없습니다"
                    }
                    Text(
                        text = emptyTitle,
                        color = Color.White.copy(alpha = 0.75f),
                        fontFamily = settings.fontStyle.fontFamily,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    if (settings.selectedCalendarIds != null) {
                        Text(
                            text = "표시할 캘린더를 변경하거나 복원하려면 터치하세요.",
                            color = settings.activePrimaryColor,
                            fontFamily = settings.fontStyle.fontFamily,
                            fontSize = 13.sp,
                            modifier = Modifier.clickable { onOpenCalendarPicker() }
                        )
                    } else {
                        Text(
                            text = if (settings.showGoogleTasks) "위로 스와이프하여 Google Tasks 할 일 목록을 확인하세요." else "새로운 일정이 등록되면 자동으로 여기에 표시됩니다.",
                            color = Color.White.copy(alpha = 0.4f),
                            fontFamily = settings.fontStyle.fontFamily,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(events, key = { "${it.id}_${it.startTimeMillis}_${it.isTomorrow}" }) { event ->
                    CalendarEventCard(event = event, settings = settings)
                }
            }
        }
    }
}

@Composable
fun CalendarEventCard(
    event: CalendarEventItem,
    settings: StandBySettings
) {
    val timeFormatter = remember { SimpleDateFormat("a h:mm", Locale.KOREA) }
    val dayPrefix = if (event.isTomorrow) "내일" else "오늘"
    val timeLabel = if (event.isAllDay) {
        "$dayPrefix · 하루 종일"
    } else {
        "$dayPrefix · ${timeFormatter.format(Date(event.startTimeMillis))} - ${timeFormatter.format(Date(event.endTimeMillis))}"
    }

    Surface(
        color = Color.White.copy(alpha = 0.07f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(38.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (event.isTomorrow) settings.activeSecondaryColor else settings.activePrimaryColor)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = event.title,
                    color = Color.White,
                    fontFamily = settings.fontStyle.fontFamily,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = timeLabel,
                        color = settings.activeSecondaryColor,
                        fontFamily = settings.fontStyle.fontFamily,
                        fontSize = 13.sp
                    )
                    if (!event.location.isNullOrBlank()) {
                        Text(
                            text = "· ${event.location}",
                            color = Color.White.copy(alpha = 0.55f),
                            fontFamily = settings.fontStyle.fontFamily,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun RightGoogleTasksPage(
    tasks: List<GoogleTaskItem>,
    googleAccount: Account?,
    errorMessage: String?,
    settings: StandBySettings,
    reserveTopEndSpace: Boolean,
    onConnectGoogleTasks: () -> Unit,
    onHideTasksPanel: () -> Unit,
    onErrorBannerClick: () -> Unit,
    onToggleTask: (GoogleTaskItem) -> Unit,
    onRefresh: () -> Unit
) {
    // 완료된 할 일은 화면에 표시하지 않음
    val pendingTasks = remember(tasks) { tasks.filter { !it.isCompleted } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(end = 14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = if (reserveTopEndSpace) 72.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.TaskAlt,
                    contentDescription = null,
                    tint = settings.activePrimaryColor,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Google Tasks 할 일",
                    color = settings.activePrimaryColor,
                    fontFamily = settings.fontStyle.fontFamily,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = if (googleAccount == null) "선택 기능" else "${pendingTasks.size}개 남음",
                color = settings.activeSecondaryColor.copy(alpha = 0.7f),
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = 13.sp
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (!errorMessage.isNullOrBlank()) {
            Surface(
                color = Color(0xFFFF3B30).copy(alpha = 0.18f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clickable { onErrorBannerClick() }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = Color(0xFFFF6961),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = errorMessage,
                        color = Color(0xFFFFB4AB),
                        fontFamily = settings.fontStyle.fontFamily,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (googleAccount == null) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    color = Color.White.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onConnectGoogleTasks() }
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = "Google 계정 연결하기 (Google Tasks 동기화)",
                            color = settings.activePrimaryColor,
                            fontFamily = settings.fontStyle.fontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "잠금 해제 상태에서 터치하여 Google 계정을 선택하면 미완료 할 일 목록을 불러오고 완료 처리할 수 있습니다.",
                            color = Color.White.copy(alpha = 0.72f),
                            fontFamily = settings.fontStyle.fontFamily,
                            fontSize = 13.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    TextButton(onClick = onHideTasksPanel) {
                        Text(
                            text = "Google Tasks 패널 숨기기 (연결하지 않고 사용)",
                            color = Color.White.copy(alpha = 0.5f),
                            fontFamily = settings.fontStyle.fontFamily,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        } else if (pendingTasks.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.CenterStart
            ) {
                Column {
                    Text(
                        text = if (errorMessage != null) "할 일 목록을 불러오지 못했습니다" else "남은 할 일이 없습니다 🎉",
                        color = Color.White.copy(alpha = 0.75f),
                        fontFamily = settings.fontStyle.fontFamily,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "계정: ${googleAccount.name} (터치하여 새로고침)",
                        color = settings.activeSecondaryColor.copy(alpha = 0.6f),
                        fontFamily = settings.fontStyle.fontFamily,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable { onRefresh() }
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(pendingTasks, key = { it.id }) { task ->
                    Surface(
                        color = Color.White.copy(alpha = 0.07f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleTask(task) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = settings.activePrimaryColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = task.title,
                                    color = Color.White,
                                    fontFamily = settings.fontStyle.fontFamily,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!task.notes.isNullOrBlank()) {
                                    Text(
                                        text = task.notes,
                                        color = Color.White.copy(alpha = 0.45f),
                                        fontFamily = settings.fontStyle.fontFamily,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RightCombinedSummaryPage(
    events: List<CalendarEventItem>,
    tasks: List<GoogleTaskItem>,
    settings: StandBySettings,
    reserveTopEndSpace: Boolean
) {
    val pendingTasks = remember(tasks) { tasks.filter { !it.isCompleted } }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(end = 14.dp)
    ) {
        Text(
            text = "오늘·내일 브리핑 (일정 + 할 일)",
            color = settings.activePrimaryColor,
            fontFamily = settings.fontStyle.fontFamily,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(end = if (reserveTopEndSpace) 72.dp else 0.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            item {
                Text(
                    text = "주요 일정 (${events.size})",
                    color = settings.activeSecondaryColor,
                    fontFamily = settings.fontStyle.fontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (events.isEmpty()) {
                item {
                    Text(
                        text = "예정된 일정 없음",
                        color = Color.White.copy(alpha = 0.45f),
                        fontFamily = settings.fontStyle.fontFamily,
                        fontSize = 14.sp
                    )
                }
            } else {
                items(events.take(3)) { ev ->
                    CalendarEventCard(event = ev, settings = settings)
                }
            }

            item {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "미완료 할 일 (${pendingTasks.size})",
                    color = settings.activeSecondaryColor,
                    fontFamily = settings.fontStyle.fontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (pendingTasks.isEmpty()) {
                item {
                    Text(
                        text = "남은 할 일 없음",
                        color = Color.White.copy(alpha = 0.45f),
                        fontFamily = settings.fontStyle.fontFamily,
                        fontSize = 14.sp
                    )
                }
            } else {
                items(pendingTasks.take(5)) { t ->
                    Text(
                        text = "• ${t.title}",
                        color = Color.White.copy(alpha = 0.9f),
                        fontFamily = settings.fontStyle.fontFamily,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun VerticalPageIndicator(
    pageCount: Int,
    currentPage: Int,
    activeColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        repeat(pageCount) { index ->
            val isSelected = (index == currentPage)
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(if (isSelected) 16.dp else 6.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) activeColor else Color.White.copy(alpha = 0.22f)
                    )
            )
        }
    }
}

@Composable
fun CustomizationDialog(
    settings: StandBySettings,
    isPortrait: Boolean,
    googleAccount: Account? = null,
    onDisconnectGoogleAccount: () -> Unit = {},
    onUpdateSettings: (StandBySettings) -> Unit,
    onOpenCalendarPicker: () -> Unit,
    onOpenInitialSetup: () -> Unit,
    onOpenPhotoPicker: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        color = Color(0xFF141416),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth(if (isPortrait) 0.96f else 0.86f)
            .fillMaxHeight(0.90f)
            .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(22.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "스탠바이 설정",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "닫기", tint = Color.White)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Text("테마 색상 프리셋", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StandByColorPreset.entries.forEach { preset ->
                            val selected = (settings.customHue == null && settings.colorPreset == preset)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clickable {
                                    onUpdateSettings(settings.copy(colorPreset = preset, customHue = null))
                                }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(preset.primaryColor)
                                        .border(
                                            width = if (selected) 3.dp else 1.dp,
                                            color = if (selected) Color.White else Color.Transparent,
                                            shape = CircleShape
                                        )
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = preset.label.substringBefore(" "),
                                    color = if (selected) Color.White else Color.White.copy(alpha = 0.55f),
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                item {
                    Text(
                        text = "자유 색상 조절 슬라이더 (커스텀 컬러)",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = settings.customHue ?: 35f,
                        onValueChange = { hue ->
                            onUpdateSettings(settings.copy(customHue = hue))
                        },
                        valueRange = 0f..360f,
                        colors = SliderDefaults.colors(
                            thumbColor = settings.activePrimaryColor,
                            activeTrackColor = settings.activePrimaryColor
                        )
                    )
                }

                item {
                    Text("폰트 스타일", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StandByFontStyle.entries.forEach { font ->
                            val selected = (settings.fontStyle == font)
                            Surface(
                                color = if (selected) settings.activePrimaryColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onUpdateSettings(settings.copy(fontStyle = font)) }
                            ) {
                                Text(
                                    text = font.label.substringBefore(" "),
                                    color = if (selected) settings.activePrimaryColor else Color.White,
                                    fontFamily = font.fontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp)
                                )
                            }
                        }
                    }
                }

                item {
                    Text("캘린더 및 할 일 연동 (선택 기능)", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("캘린더 일정 패널 표시", color = Color.White, fontSize = 14.sp)
                                Text("Android 기기에 등록된 공용 캘린더 일정 표시", color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp)
                            }
                            Switch(
                                checked = settings.showCalendar,
                                onCheckedChange = { onUpdateSettings(settings.copy(showCalendar = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = settings.activePrimaryColor,
                                    checkedTrackColor = settings.activePrimaryColor.copy(alpha = 0.5f)
                                )
                            )
                        }

                        Surface(
                            color = Color.White.copy(alpha = 0.06f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenCalendarPicker() }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "표시할 캘린더 선택",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    val countText = when {
                                        !settings.showCalendar -> "패널 숨김 상태 (선택 설정 보존됨)"
                                        settings.selectedCalendarIds == null -> "모든 캘린더 표시 중 (기본값)"
                                        settings.selectedCalendarIds.isEmpty() -> "선택된 캘린더 없음 (일정 숨김)"
                                        else -> "${settings.selectedCalendarIds.size}개 캘린더 선택됨"
                                    }
                                    Text(
                                        text = countText,
                                        color = settings.activePrimaryColor,
                                        fontSize = 12.sp
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.5f)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Google Tasks 패널 표시", color = Color.White, fontSize = 14.sp)
                                Text("비활성화 시 Tasks 및 브리핑 페이지 숨김", color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp)
                            }
                            Switch(
                                checked = settings.showGoogleTasks,
                                onCheckedChange = { onUpdateSettings(settings.copy(showGoogleTasks = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = settings.activePrimaryColor,
                                    checkedTrackColor = settings.activePrimaryColor.copy(alpha = 0.5f)
                                )
                            )
                        }

                        // Google 계정 연결 해제 (P1-1: 계정이 연결된 경우에만 노출)
                        if (googleAccount != null) {
                            Surface(
                                color = Color.White.copy(alpha = 0.06f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onDisconnectGoogleAccount() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Google 계정 연결 해제",
                                            color = Color(0xFFFF8A80),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = "연결된 계정: ${googleAccount.name}",
                                            color = Color.White.copy(alpha = 0.55f),
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = "연결 해제",
                                        color = Color(0xFFFF8A80),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Surface(
                            color = Color.White.copy(alpha = 0.06f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenInitialSetup() }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "초기 연동 설정 다시 열기",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "캘린더 및 Google Tasks 사용 여부를 한 화면에서 다시 선택합니다",
                                        color = Color.White.copy(alpha = 0.55f),
                                        fontSize = 11.sp
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.5f)
                                )
                            }
                        }
                    }
                }

                item {
                    Text("집중 모드 및 타이머", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        color = Color.White.copy(alpha = 0.05f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("집중 모드 패널 표시", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text("좌측 패널에 뽀모도로 집중 타이머 위젯 추가", color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp)
                                }
                                Switch(
                                    checked = settings.showFocusTimer,
                                    onCheckedChange = { onUpdateSettings(settings.copy(showFocusTimer = it)) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = settings.activePrimaryColor,
                                        checkedTrackColor = settings.activePrimaryColor.copy(alpha = 0.5f)
                                    )
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("타이머 완료 소리 알림", color = Color.White, fontSize = 13.sp)
                                Switch(
                                    checked = settings.focusAlertSound,
                                    onCheckedChange = { onUpdateSettings(settings.copy(focusAlertSound = it)) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = settings.activePrimaryColor,
                                        checkedTrackColor = settings.activePrimaryColor.copy(alpha = 0.5f)
                                    )
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("타이머 완료 진동 알림", color = Color.White, fontSize = 13.sp)
                                Switch(
                                    checked = settings.focusAlertVibrate,
                                    onCheckedChange = { onUpdateSettings(settings.copy(focusAlertVibrate = it)) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = settings.activePrimaryColor,
                                        checkedTrackColor = settings.activePrimaryColor.copy(alpha = 0.5f)
                                    )
                                )
                            }
                        }
                    }
                }

                item {
                    Text("음악 제어 및 미디어", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        color = Color.White.copy(alpha = 0.05f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("음악 제어 위젯 사용", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("우측 패널에 음악 플레이어 및 볼륨 제어 위젯 추가", color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp)
                            }
                            Switch(
                                checked = settings.showMusicWidget,
                                onCheckedChange = { onUpdateSettings(settings.copy(showMusicWidget = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = settings.activePrimaryColor,
                                    checkedTrackColor = settings.activePrimaryColor.copy(alpha = 0.5f)
                                )
                            )
                        }
                    }
                }

                item {
                    Text("사진 액자 및 슬라이드쇼", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        // 1. 화면 표시 모드
                        Column {
                            Text("화면 표시 모드", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StandByViewMode.entries.forEach { mode ->
                                    val isSel = (settings.viewMode == mode)
                                    Surface(
                                        color = if (isSel) settings.activePrimaryColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { onUpdateSettings(settings.copy(viewMode = mode)) }
                                    ) {
                                        Text(
                                            text = mode.label,
                                            color = if (isSel) settings.activePrimaryColor else Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        // 2. 앨범 사진 선택 및 관리
                        Surface(
                            color = Color.White.copy(alpha = 0.06f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("액자 사진 앨범", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    val photoCountText = if (settings.photoUris.isEmpty()) "등록된 사진 없음" else "${settings.photoUris.size}장 등록됨"
                                    Text(photoCountText, color = settings.activePrimaryColor, fontSize = 12.sp)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (settings.photoUris.isNotEmpty()) {
                                        TextButton(onClick = { onUpdateSettings(settings.copy(photoUris = emptyList())) }) {
                                            Text("비우기", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                                        }
                                    }
                                    Button(
                                        onClick = onOpenPhotoPicker,
                                        colors = ButtonDefaults.buttonColors(containerColor = settings.activePrimaryColor)
                                    ) {
                                        Text("사진 선택", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        // 3. 슬라이드쇼 간격 (5초, 10초, 30초, 1분, 수동)
                        Column {
                            Text("사진 전환 간격", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                            Spacer(modifier = Modifier.height(6.dp))
                            val intervals = listOf(
                                5 to "5초",
                                10 to "10초",
                                30 to "30초",
                                60 to "1분",
                                0 to "수동"
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                intervals.forEach { (sec, label) ->
                                    val isSel = (settings.photoIntervalSeconds == sec)
                                    Surface(
                                        color = if (isSel) settings.activePrimaryColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { onUpdateSettings(settings.copy(photoIntervalSeconds = sec)) }
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (isSel) settings.activePrimaryColor else Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(vertical = 8.dp),
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        // 4. 화면 맞춤 방식 (Crop vs Fit)
                        Column {
                            Text("화면 맞춤 방식", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PhotoScaleType.entries.forEach { scale ->
                                    val isSel = (settings.photoScaleType == scale)
                                    Surface(
                                        color = if (isSel) settings.activePrimaryColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { onUpdateSettings(settings.copy(photoScaleType = scale)) }
                                    ) {
                                        Text(
                                            text = scale.label,
                                            color = if (isSel) settings.activePrimaryColor else Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        // 5. 사진 위 미니 시계 오버레이 토글
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("사진 위 시계 표시", color = Color.White, fontSize = 14.sp)
                                Text("액자 모서리에 시계·날짜 오버레이 표시", color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp)
                            }
                            Switch(
                                checked = settings.showClockOnPhoto,
                                onCheckedChange = { onUpdateSettings(settings.copy(showClockOnPhoto = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = settings.activePrimaryColor,
                                    checkedTrackColor = settings.activePrimaryColor.copy(alpha = 0.5f)
                                )
                            )
                        }
                    }
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "시계 글자 크기 배율 (${(settings.clockFontSizeScale * 100).roundToInt()}%)",
                                color = Color.White.copy(alpha = 0.8f),
                                fontSize = 13.sp
                            )
                            Slider(
                                value = settings.clockFontSizeScale,
                                onValueChange = { onUpdateSettings(settings.copy(clockFontSizeScale = it)) },
                                valueRange = 0.75f..1.25f
                            )
                        }
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "화면 텍스트 밝기 (${(settings.nightDimLevel * 100).roundToInt()}%)",
                                color = Color.White.copy(alpha = 0.8f),
                                fontSize = 13.sp
                            )
                            Slider(
                                value = settings.nightDimLevel,
                                onValueChange = { onUpdateSettings(settings.copy(nightDimLevel = it)) },
                                valueRange = 0.20f..1.0f
                            )
                        }
                    }
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilterChip(
                                selected = settings.showSeconds,
                                onClick = { onUpdateSettings(settings.copy(showSeconds = !settings.showSeconds)) },
                                label = { Text("초(:ss) 표시") }
                            )
                            FilterChip(
                                selected = settings.use24HourFormat,
                                onClick = { onUpdateSettings(settings.copy(use24HourFormat = !settings.use24HourFormat)) },
                                label = { Text("24시간제 표시") }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilterChip(
                                selected = settings.autoCloseOnUnplug,
                                onClick = { onUpdateSettings(settings.copy(autoCloseOnUnplug = !settings.autoCloseOnUnplug)) },
                                label = { Text("충전 해제 시 자동 닫기") }
                            )
                            FilterChip(
                                selected = settings.burnInProtection,
                                onClick = { onUpdateSettings(settings.copy(burnInProtection = !settings.burnInProtection)) },
                                label = { Text("OLED 번인 보호 이동") }
                            )
                        }
                    }
                }

                item {
                    val context = LocalContext.current
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        color = Color.White.copy(alpha = 0.05f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                try {
                                    val privacyIntent = Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://sdian.dev/ko/privacy/galaxy-standby/")
                                    ).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(privacyIntent)
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "개인정보처리방침",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "sdian.dev/ko/privacy/galaxy-standby/ · Dian Labs",
                                    color = Color.White.copy(alpha = 0.5f),
                                    fontSize = 11.sp
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = "개인정보처리방침 열기",
                                tint = Color.White.copy(alpha = 0.5f)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
fun CalendarSelectionDialog(
    settings: StandBySettings,
    repository: GoogleWorkspaceRepository,
    hasPermission: Boolean,
    isPortrait: Boolean,
    onRequestPermission: () -> Unit,
    onUpdateSettings: (StandBySettings) -> Unit,
    onDismiss: () -> Unit
) {
    var availableCalendars by remember { mutableStateOf<List<DeviceCalendarInfo>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var currentSelection by remember(settings.selectedCalendarIds) {
        mutableStateOf<Set<Long>?>(settings.selectedCalendarIds)
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            isLoading = true
            availableCalendars = repository.fetchAvailableCalendars()
            isLoading = false
        } else {
            isLoading = false
        }
    }

    Surface(
        color = Color(0xFF141416),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth(if (isPortrait) 0.96f else 0.86f)
            .fillMaxHeight(0.85f)
            .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(22.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "표시할 캘린더 선택",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "닫기", tint = Color.White)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (!hasPermission) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "캘린더 접근 권한이 필요합니다",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "기기에 등록된 캘린더를 확인하려면 권한을 허용해 주세요.",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onRequestPermission,
                        colors = ButtonDefaults.buttonColors(containerColor = settings.activePrimaryColor)
                    ) {
                        Text("권한 허용하기", color = Color.Black)
                    }
                }
            } else if (isLoading) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = settings.activePrimaryColor)
                }
            } else if (availableCalendars.isEmpty()) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        text = "기기에 등록된 캘린더가 없습니다.",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 14.sp
                    )
                }
            } else {
                val selection = currentSelection
                val statusText = when {
                    selection == null -> "모든 캘린더 표시 중 (기본값)"
                    selection.isEmpty() -> "선택된 캘린더 없음 (일정 숨김)"
                    else -> "${selection.size}개 선택됨"
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = statusText,
                        color = settings.activePrimaryColor,
                        fontSize = 12.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(
                            onClick = {
                                currentSelection = availableCalendars.map { it.id }.toSet()
                            }
                        ) {
                            Text("모두 선택", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = {
                                currentSelection = emptySet()
                            }
                        ) {
                            Text("전체 해제", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                        }
                        if (currentSelection != null) {
                            TextButton(
                                onClick = {
                                    currentSelection = null
                                }
                            ) {
                                Text("기본값", color = settings.activePrimaryColor, fontSize = 12.sp)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val grouped = availableCalendars.groupBy { it.accountName }
                    grouped.forEach { (accountName, cals) ->
                        item {
                            Text(
                                text = if (accountName.isBlank()) "기기 로컬" else accountName,
                                color = Color.White.copy(alpha = 0.5f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                            )
                        }
                        items(cals, key = { it.id }) { cal ->
                            val isChecked = currentSelection?.contains(cal.id) ?: true
                            Surface(
                                color = Color.White.copy(alpha = 0.05f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val currentSet = currentSelection ?: availableCalendars.map { it.id }.toSet()
                                        currentSelection = if (currentSet.contains(cal.id)) {
                                            currentSet - cal.id
                                        } else {
                                            currentSet + cal.id
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(cal.color?.let { Color(it) } ?: settings.activePrimaryColor)
                                        )
                                        Text(
                                            text = cal.displayName,
                                            color = Color.White,
                                            fontSize = 14.sp
                                        )
                                    }
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            val currentSet = currentSelection ?: availableCalendars.map { it.id }.toSet()
                                            currentSelection = if (checked == true) {
                                                currentSet + cal.id
                                            } else {
                                                currentSet - cal.id
                                            }
                                        },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = settings.activePrimaryColor,
                                            checkmarkColor = Color.Black
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Button(
                    onClick = {
                        onUpdateSettings(settings.copy(selectedCalendarIds = currentSelection))
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = settings.activePrimaryColor)
                ) {
                    Text("적용", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun InitialSetupDialog(
    settings: StandBySettings,
    isPortrait: Boolean,
    isReopenedFromSettings: Boolean,
    hasCalendarPermission: Boolean,
    googleAccount: Account?,
    onApplySelection: (useCalendar: Boolean, useGoogleTasks: Boolean) -> Unit,
    onDismissCancel: () -> Unit
) {
    var selectedUseCalendar by remember(settings.showCalendar, isReopenedFromSettings) {
        mutableStateOf(settings.showCalendar)
    }
    var selectedUseGoogleTasks by remember(settings.showGoogleTasks, isReopenedFromSettings) {
        mutableStateOf(settings.showGoogleTasks)
    }

    Surface(
        color = Color(0xFF141416),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth(if (isPortrait) 0.96f else 0.84f)
            .fillMaxHeight(if (isPortrait) 0.84f else 0.88f)
            .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(22.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isReopenedFromSettings) "선택형 서비스 연동 설정" else "GalaxyStandBy 초기 연동 설정",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "시계·배터리·사진 액자·음악·집중 타이머는 연동 없이 바로 사용할 수 있습니다.",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 12.sp
                    )
                }
                if (isReopenedFromSettings) {
                    IconButton(onClick = onDismissCancel) {
                        Icon(Icons.Default.Close, contentDescription = "취소", tint = Color.White)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. 캘린더 선택 카드
                item {
                    Surface(
                        color = Color.White.copy(alpha = 0.06f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CalendarToday,
                                    contentDescription = null,
                                    tint = settings.activePrimaryColor,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "캘린더 일정 표시 (선택)",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Android 기기에 등록되어 접근 가능한 공용 캘린더(Google, 삼성, 아웃룩 등)의 오늘·내일 일정을 스탠바이 화면에 표시합니다.",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 12.sp
                            )
                            if (hasCalendarPermission) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "현재 상태: 캘린더 읽기 권한 허용됨",
                                    color = settings.activePrimaryColor,
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    color = if (selectedUseCalendar) settings.activePrimaryColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .border(
                                            width = 1.dp,
                                            color = if (selectedUseCalendar) settings.activePrimaryColor else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable { selectedUseCalendar = true }
                                ) {
                                    Text(
                                        text = "캘린더 사용",
                                        color = if (selectedUseCalendar) settings.activePrimaryColor else Color.White.copy(alpha = 0.8f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 10.dp)
                                    )
                                }
                                Surface(
                                    color = if (!selectedUseCalendar) settings.activePrimaryColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .border(
                                            width = 1.dp,
                                            color = if (!selectedUseCalendar) settings.activePrimaryColor else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable { selectedUseCalendar = false }
                                ) {
                                    Text(
                                        text = "건너뛰기",
                                        color = if (!selectedUseCalendar) settings.activePrimaryColor else Color.White.copy(alpha = 0.8f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. Google Tasks 선택 카드
                item {
                    Surface(
                        color = Color.White.copy(alpha = 0.06f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.TaskAlt,
                                    contentDescription = null,
                                    tint = settings.activePrimaryColor,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Google Tasks를 연결하시겠습니까? (선택)",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Google Tasks의 할 일을 스탠바이 화면에서 확인하고 완료할 수 있습니다. 연결하지 않아도 다른 기능은 정상적으로 사용할 수 있습니다.",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 12.sp
                            )
                            if (googleAccount != null) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "현재 연결된 계정: ${googleAccount.name}",
                                    color = settings.activePrimaryColor,
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    color = if (selectedUseGoogleTasks) settings.activePrimaryColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .border(
                                            width = 1.dp,
                                            color = if (selectedUseGoogleTasks) settings.activePrimaryColor else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable { selectedUseGoogleTasks = true }
                                ) {
                                    Text(
                                        text = "Google Tasks 연결",
                                        color = if (selectedUseGoogleTasks) settings.activePrimaryColor else Color.White.copy(alpha = 0.8f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 10.dp)
                                    )
                                }
                                Surface(
                                    color = if (!selectedUseGoogleTasks) settings.activePrimaryColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .border(
                                            width = 1.dp,
                                            color = if (!selectedUseGoogleTasks) settings.activePrimaryColor else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable { selectedUseGoogleTasks = false }
                                ) {
                                    Text(
                                        text = "연결하지 않고 사용",
                                        color = if (!selectedUseGoogleTasks) settings.activePrimaryColor else Color.White.copy(alpha = 0.8f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isReopenedFromSettings) {
                    TextButton(onClick = onDismissCancel) {
                        Text("취소 (기존 설정 유지)", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
                    }
                } else {
                    TextButton(
                        onClick = {
                            onApplySelection(false, false)
                        }
                    ) {
                        Text("모두 건너뛰고 시작", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
                    }
                }

                Button(
                    onClick = {
                        onApplySelection(selectedUseCalendar, selectedUseGoogleTasks)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = settings.activePrimaryColor)
                ) {
                    Text(
                        text = if (isReopenedFromSettings) "선택 적용" else "설정 완료 및 시작",
                        color = Color.Black,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}


