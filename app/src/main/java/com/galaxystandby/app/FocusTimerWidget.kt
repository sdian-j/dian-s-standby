package com.galaxystandby.app

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlin.math.roundToInt

/**
 * GalaxyStandBy 집중 모드 및 타이머 위젯
 *
 * - 15/30/45분 및 사용자 지정 시간
 * - 시작 / 일시정지 / 재개 / 취소
 * - 독립 소리/진동 완료 알림
 * - StandBy 전용 AutomaticZenRule DND 연동
 */
@Composable
fun FocusTimerWidget(
    settings: StandBySettings,
    isPortrait: Boolean,
    onOpenSettings: () -> Unit,
    onUpdateSettings: (StandBySettings) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val focusState by FocusManager.state.collectAsState()
    val dndSelected by FocusManager.dndSelected.collectAsState()

    // DND 및 정확한 알람 권한 상태 동기화
    var hasDndPermission by remember { mutableStateOf(FocusManager.isNotificationPolicyAccessGranted(context)) }
    var hasExactAlarmPermission by remember { mutableStateOf(FocusManager.canScheduleExactAlarms(context)) }

    // 옵션 상태 (DND는 현재 앱 세션 내 FocusManager.dndSelected 기반, 소리·진동은 StandBySettings 저장값 직접 연동)
    val isDndEnabled = dndSelected && hasDndPermission && hasExactAlarmPermission
    val alertSound = settings.focusAlertSound
    val alertVibrate = settings.focusAlertVibrate

    var showCustomDialog by remember { mutableStateOf(false) }
    var showDndPermissionDialog by remember { mutableStateOf(false) }
    var pendingDndEnableAfterPermission by remember { mutableStateOf(false) }
    var launchedSettingStep by remember { mutableStateOf(0) } // 0: 없음, 1: 방해금지 설정 이동, 2: 정확한알람 설정 이동

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val newDndPerm = FocusManager.isNotificationPolicyAccessGranted(context)
                val newExactPerm = FocusManager.canScheduleExactAlarms(context)
                hasDndPermission = newDndPerm
                hasExactAlarmPermission = newExactPerm

                // 진행 중/일시정지 중인 타이머의 권한 철회 여부 재점검 (진행 중 타이머에 임의 DND 활성화 금지 포함)
                FocusManager.onPermissionsRevalidated(context)

                if (pendingDndEnableAfterPermission) {
                    if (focusState.status == FocusTimerStatus.IDLE) {
                        if (newDndPerm && newExactPerm) {
                            FocusManager.setDndSelected(true)
                            pendingDndEnableAfterPermission = false
                            launchedSettingStep = 0
                            Toast.makeText(context, "권한이 확인되어 방해 금지 옵션이 선택되었습니다.", Toast.LENGTH_SHORT).show()
                        } else if (launchedSettingStep == 1 && newDndPerm && !newExactPerm) {
                            // 방해 금지 권한 허용 후 복귀 -> 이어서 정확한 알람 권한 안내 다이얼로그 표시
                            launchedSettingStep = 0
                            showDndPermissionDialog = true
                        } else {
                            // 권한 허용 없이 복귀(거부)한 경우
                            FocusManager.setDndSelected(false)
                            pendingDndEnableAfterPermission = false
                            launchedSettingStep = 0
                            Toast.makeText(
                                context,
                                "권한이 허용되지 않아 방해 금지는 제외하고 일반 타이머를 사용합니다.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        // 진행 중인 타이머에는 임의로 DND를 활성화하지 않음
                        pendingDndEnableAfterPermission = false
                        launchedSettingStep = 0
                    }
                } else if (dndSelected && (!newDndPerm || !newExactPerm)) {
                    // 기존에 켜져 있었으나 권한이 철회된 경우 스위치 자동 해제
                    FocusManager.setDndSelected(false)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = if (isPortrait) 16.dp else 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // 상단 헤더: 타이틀 + DND 상태 뱃지
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.SelfImprovement,
                    contentDescription = null,
                    tint = settings.activePrimaryColor,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "집중 모드",
                    color = Color.White,
                    fontFamily = settings.fontStyle.fontFamily,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // DND 활성화 표시 뱃지
            if (focusState.isDndActive) {
                Surface(
                    color = settings.activePrimaryColor.copy(alpha = 0.2f),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, settings.activePrimaryColor.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.DoNotDisturbOn,
                            contentDescription = null,
                            tint = settings.activePrimaryColor,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "방해 금지 중",
                            color = settings.activePrimaryColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // 중앙: 상태별 메인 뷰
        when (focusState.status) {
            FocusTimerStatus.IDLE -> {
                IdleTimerView(
                    settings = settings,
                    focusState = focusState,
                    isPortrait = isPortrait,
                    hasDndPermission = hasDndPermission,
                    isDndEnabled = isDndEnabled,
                    alertSound = alertSound,
                    alertVibrate = alertVibrate,
                    onSelectPreset = { FocusManager.selectDuration(it) },
                    onOpenCustomDialog = { showCustomDialog = true },
                    onToggleDnd = { enabled ->
                        if (enabled) {
                            val curDnd = FocusManager.isNotificationPolicyAccessGranted(context)
                            val curExact = FocusManager.canScheduleExactAlarms(context)
                            hasDndPermission = curDnd
                            hasExactAlarmPermission = curExact
                            if (!curDnd || !curExact) {
                                FocusManager.setDndSelected(false)
                                showDndPermissionDialog = true
                            } else {
                                FocusManager.setDndSelected(true)
                            }
                        } else {
                            FocusManager.setDndSelected(false)
                            pendingDndEnableAfterPermission = false
                            launchedSettingStep = 0
                        }
                    },
                    onToggleSound = { onUpdateSettings(settings.copy(focusAlertSound = it)) },
                    onToggleVibrate = { onUpdateSettings(settings.copy(focusAlertVibrate = it)) },
                    onStart = {
                        val result = FocusManager.start(
                            context = context,
                            enableDnd = isDndEnabled,
                            alertSound = alertSound,
                            alertVibrate = alertVibrate
                        )
                        when (result) {
                            is AlarmScheduleResult.ExactSuccess -> {
                                // 정밀 알람 예약 성공
                            }
                            is AlarmScheduleResult.InexactFallbackSuccess -> {
                                if (isDndEnabled) {
                                    Toast.makeText(
                                        context,
                                        "정밀 알람 권한이 없어 안전을 위해 방해 금지는 제외하고 일반 타이머로 시작합니다.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                            is AlarmScheduleResult.Failure -> {
                                Toast.makeText(
                                    context,
                                    "⚠️ 백그라운드 알람 예약에 실패했습니다: ${result.reason}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                )
            }

            FocusTimerStatus.RUNNING, FocusTimerStatus.PAUSED -> {
                ActiveTimerView(
                    settings = settings,
                    focusState = focusState,
                    isPortrait = isPortrait,
                    onPause = { FocusManager.pause(context) },
                    onResume = {
                        val result = FocusManager.resume(context)
                        if (result is AlarmScheduleResult.Failure) {
                            Toast.makeText(context, "⚠️ 알람 재개 실패: ${result.reason}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onCancel = { FocusManager.cancel(context) }
                )
            }

            FocusTimerStatus.COMPLETED -> {
                CompletedTimerView(
                    settings = settings,
                    onAcknowledge = { FocusManager.acknowledgeCompletion(context) }
                )
            }
        }

        // 하단 여백 유지용 미니 Spacer
        Spacer(modifier = Modifier.height(2.dp))
    }

    // 사용자 지정 시간 입력 다이얼로그
    if (showCustomDialog) {
        CustomDurationDialog(
            currentMinutes = focusState.selectedMinutes,
            onConfirm = { mins ->
                FocusManager.selectDuration(mins)
                showCustomDialog = false
            },
            onDismiss = { showCustomDialog = false }
        )
    }

    // 방해 금지 및 정확한 알람 권한 안내 다이얼로그
    if (showDndPermissionDialog) {
        DndPermissionGuideDialog(
            accentColor = settings.activePrimaryColor,
            hasDndPermission = hasDndPermission,
            hasExactAlarmPermission = hasExactAlarmPermission,
            onConfirm = {
                showDndPermissionDialog = false
                pendingDndEnableAfterPermission = true
                if (!hasDndPermission) {
                    launchedSettingStep = 1
                    FocusManager.openNotificationPolicySettings(context)
                } else if (!hasExactAlarmPermission) {
                    launchedSettingStep = 2
                    FocusManager.openExactAlarmSettings(context)
                }
            },
            onDismiss = {
                showDndPermissionDialog = false
                pendingDndEnableAfterPermission = false
                launchedSettingStep = 0
                FocusManager.setDndSelected(false)
                Toast.makeText(
                    context,
                    "방해 금지는 제외하고 일반 집중 타이머를 사용합니다.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }
}

/**
 * 대기 상태 뷰: 시간 프리셋 선택, DND 및 소리/진동 옵션, 시작 버튼
 */
@Composable
private fun IdleTimerView(
    settings: StandBySettings,
    focusState: FocusState,
    isPortrait: Boolean,
    hasDndPermission: Boolean,
    isDndEnabled: Boolean,
    alertSound: Boolean,
    alertVibrate: Boolean,
    onSelectPreset: (Int) -> Unit,
    onOpenCustomDialog: () -> Unit,
    onToggleDnd: (Boolean) -> Unit,
    onToggleSound: (Boolean) -> Unit,
    onToggleVibrate: (Boolean) -> Unit,
    onStart: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 대형 시간 표시
        Text(
            text = formatTime(focusState.remainingMs),
            color = Color.White,
            fontFamily = settings.fontStyle.fontFamily,
            fontSize = if (isPortrait) 54.sp else 46.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp
        )

        // 프리셋 버튼 목록 (15분 / 30분 / 45분 / 직접입력)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val presets = listOf(15, 30, 45)
            presets.forEach { mins ->
                val isSelected = (focusState.selectedMinutes == mins)
                Surface(
                    color = if (isSelected) settings.activePrimaryColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f),
                    shape = RoundedCornerShape(12.dp),
                    border = if (isSelected) androidx.compose.foundation.BorderStroke(1.dp, settings.activePrimaryColor) else null,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectPreset(mins) }
                ) {
                    Text(
                        text = "${mins}분",
                        color = if (isSelected) settings.activePrimaryColor else Color.White,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                }
            }

            // 직접입력 버튼
            val isCustom = !presets.contains(focusState.selectedMinutes)
            Surface(
                color = if (isCustom) settings.activePrimaryColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(12.dp),
                border = if (isCustom) androidx.compose.foundation.BorderStroke(1.dp, settings.activePrimaryColor) else null,
                modifier = Modifier
                    .weight(1.2f)
                    .clickable { onOpenCustomDialog() }
            ) {
                Text(
                    text = if (isCustom) "${focusState.selectedMinutes}분 (직접)" else "직접 입력",
                    color = if (isCustom) settings.activePrimaryColor else Color.White,
                    fontSize = 12.sp,
                    fontWeight = if (isCustom) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 10.dp)
                )
            }
        }

        // 옵션 바: DND 연동 스위치 및 알림(소리/진동) 칩
        Surface(
            color = Color.White.copy(alpha = 0.05f),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 방해 금지 연동 토글
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { onToggleDnd(!isDndEnabled) }
                ) {
                    Icon(
                        imageVector = if (isDndEnabled) Icons.Default.DoNotDisturbOn else Icons.Default.DoNotDisturbOff,
                        contentDescription = null,
                        tint = if (isDndEnabled) settings.activePrimaryColor else Color.White.copy(alpha = 0.4f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "방해 금지",
                        color = if (isDndEnabled) Color.White else Color.White.copy(alpha = 0.6f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // 종료 알림 옵션 (소리 / 진동 독립 토글)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // 소리 칩
                    Surface(
                        color = if (alertSound) settings.activePrimaryColor.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onToggleSound(!alertSound) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (alertSound) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                contentDescription = null,
                                tint = if (alertSound) settings.activePrimaryColor else Color.White.copy(alpha = 0.4f),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "소리",
                                color = if (alertSound) settings.activePrimaryColor else Color.White.copy(alpha = 0.5f),
                                fontSize = 11.sp
                            )
                        }
                    }

                    // 진동 칩
                    Surface(
                        color = if (alertVibrate) settings.activePrimaryColor.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onToggleVibrate(!alertVibrate) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (alertVibrate) Icons.Default.Vibration else Icons.Default.Smartphone,
                                contentDescription = null,
                                tint = if (alertVibrate) settings.activePrimaryColor else Color.White.copy(alpha = 0.4f),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "진동",
                                color = if (alertVibrate) settings.activePrimaryColor else Color.White.copy(alpha = 0.5f),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }

        // 시작 버튼
        Button(
            onClick = onStart,
            colors = ButtonDefaults.buttonColors(containerColor = settings.activePrimaryColor),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = Color.Black,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "${focusState.selectedMinutes}분 집중 시작",
                color = Color.Black,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/**
 * 활성/일시정지 상태 타이머 뷰 (원형 게이지 + 일시정지/재개/취소 버튼)
 */
@Composable
private fun ActiveTimerView(
    settings: StandBySettings,
    focusState: FocusState,
    isPortrait: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    val isRunning = (focusState.status == FocusTimerStatus.RUNNING)
    val progress = if (focusState.totalDurationMs > 0) {
        (focusState.remainingMs.toFloat() / focusState.totalDurationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 남은 시간 텍스트 및 상태 안내
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = formatTime(focusState.remainingMs),
                color = if (isRunning) Color.White else Color.White.copy(alpha = 0.6f),
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = if (isPortrait) 62.sp else 52.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            val statusText = when {
                !isRunning -> "일시정지됨 (방해 금지 일시 해제)"
                focusState.alarmScheduleMode == AlarmScheduleMode.FAILED -> "집중 진행 중 · ⚠️ 알람 예약 실패"
                focusState.alarmScheduleMode == AlarmScheduleMode.INEXACT_FALLBACK && !focusState.isDndActive -> "집중 진행 중 (일반 백그라운드)"
                else -> "집중 진행 중"
            }
            Text(
                text = statusText,
                color = if (isRunning) settings.activePrimaryColor else Color(0xFFFF9F0A),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }

        // 진행률 바
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth(0.85f)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = settings.activePrimaryColor,
            trackColor = Color.White.copy(alpha = 0.12f)
        )

        // 제어 버튼 (일시정지/재개 + 취소)
        Row(
            modifier = Modifier.fillMaxWidth(0.85f),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 취소 버튼
            OutlinedButton(
                onClick = onCancel,
                shape = RoundedCornerShape(14.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
            ) {
                Icon(imageVector = Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("취소", fontSize = 14.sp)
            }

            // 일시정지 / 재개 버튼
            Button(
                onClick = { if (isRunning) onPause() else onResume() },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRunning) Color(0xFF2C2C2E) else settings.activePrimaryColor
                ),
                modifier = Modifier
                    .weight(1.3f)
                    .height(46.dp)
            ) {
                Icon(
                    imageVector = if (isRunning) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = if (isRunning) Color.White else Color.Black,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isRunning) "일시정지" else "계속하기",
                    color = if (isRunning) Color.White else Color.Black,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

/**
 * 완료 상태 뷰: 축하 메시지 및 확인/리셋 버튼
 */
@Composable
private fun CompletedTimerView(
    settings: StandBySettings,
    onAcknowledge: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(settings.activePrimaryColor.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = settings.activePrimaryColor,
                modifier = Modifier.size(42.dp)
            )
        }

        Text(
            text = "집중 완료!",
            color = Color.White,
            fontFamily = settings.fontStyle.fontFamily,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = "목표한 집중 시간을 달성했습니다.\n잠시 휴식을 취해보세요.",
            color = Color.White.copy(alpha = 0.7f),
            fontFamily = settings.fontStyle.fontFamily,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            lineHeight = 18.sp
        )

        Spacer(modifier = Modifier.height(4.dp))

        Button(
            onClick = onAcknowledge,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = settings.activePrimaryColor),
            modifier = Modifier
                .fillMaxWidth(0.7f)
                .height(46.dp)
        ) {
            Text("확인 및 초기화", color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * 사용자 지정 시간 입력 모달 다이얼로그
 */
@Composable
private fun CustomDurationDialog(
    currentMinutes: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var textValue by remember { mutableStateOf(currentMinutes.toString()) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = Color(0xFF1C1C1E),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "직접 시간 입력",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "집중할 시간(1분 ~ 180분)을 입력하세요.",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 12.sp
                )

                OutlinedTextField(
                    value = textValue,
                    onValueChange = { input ->
                        if (input.all { it.isDigit() } && input.length <= 3) {
                            textValue = input
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color(0xFFFF9F0A),
                        unfocusedBorderColor = Color.White.copy(alpha = 0.3f)
                    ),
                    modifier = Modifier.fillMaxWidth(0.6f)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("취소", color = Color.White.copy(alpha = 0.7f))
                    }

                    Button(
                        onClick = {
                            val mins = textValue.toIntOrNull()?.coerceIn(1, 180) ?: 30
                            onConfirm(mins)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF9F0A)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("설정", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/**
 * 방해 금지 및 정확한 알람 예약 권한 안내 모달 다이얼로그
 */
@Composable
private fun DndPermissionGuideDialog(
    accentColor: Color,
    hasDndPermission: Boolean,
    hasExactAlarmPermission: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = Color(0xFF1C1C1E),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "방해 금지 연동을 위한 권한 안내",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "집중 시간 동안 방해 금지를 안전하게 켜고, 설정한 종료 시각에 정확히 자동 해제하기 위해 아래 권한이 필요합니다.",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 17.sp
                )

                // 권한 항목 리스트
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PermissionItemRow(
                        title = "1. 방해 금지 제어 권한",
                        desc = "StandBy 전용 집중 규칙 활성화 및 해제",
                        isGranted = hasDndPermission,
                        accentColor = accentColor
                    )
                    PermissionItemRow(
                        title = "2. 정확한 알람 예약 권한",
                        desc = "종료 시각 정각에 방해 금지 자동 해제 보장",
                        isGranted = hasExactAlarmPermission,
                        accentColor = accentColor
                    )
                }

                Text(
                    text = "※ 권한을 허용하지 않더라도 방해 금지를 제외한 일반 집중 타이머는 정상적으로 사용할 수 있습니다.\n※ 강제 종료(Force Stop) 시에는 시스템 방해 금지가 유지될 수 있으므로 타이머 화면에서 종료해 주세요.",
                    color = Color.White.copy(alpha = 0.5f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("거부", color = Color.White.copy(alpha = 0.7f))
                    }

                    Button(
                        onClick = onConfirm,
                        colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1.3f)
                    ) {
                        Text(
                            text = if (!hasDndPermission) "방해 금지 권한 설정" else "정확한 알람 권한 설정",
                            color = Color.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionItemRow(
    title: String,
    desc: String,
    isGranted: Boolean,
    accentColor: Color
) {
    Surface(
        color = Color.White.copy(alpha = 0.06f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = desc,
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 11.sp
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                color = if (isGranted) Color(0xFF30D158).copy(alpha = 0.2f) else accentColor.copy(alpha = 0.2f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = if (isGranted) "허용됨 ✓" else "설정 필요",
                    color = if (isGranted) Color(0xFF30D158) else accentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

/**
 * 밀리초를 MM:SS 형식으로 포맷팅
 */
private fun formatTime(millis: Long): String {
    val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format("%02d:%02d", minutes, seconds)
}
