package com.galaxystandby.app

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlin.math.roundToInt

/**
 * GalaxyStandBy 음악 제어 위젯
 *
 * StandBy의 Pager에 유기적으로 결합되어 미디어 세션 제어,
 * 트랙 정보 표시, 볼륨 조절(STREAM_MUSIC), 음악 앱 선택 및 전환을 지원합니다.
 *
 * UI/UX 개선 사항:
 * 1. 상단 전역 헤더(새로고침/설정)와 간섭을 방지하기 위해 위젯 헤더의 실행 버튼을 제거하고,
 *    모든 앱 전환/열기 액션을 카드 내부로 이동.
 * 2. 음악 앱 버튼을 2열 그리드(2x2)의 동일 규격(동일 너비/높이)으로 통일하여 찌그러짐 현상 해소.
 * 3. 재생 중이든 대기 중이든 항상 보이는 [앱 변경] 및 [앱 열기] 흐름 제공.
 */
@Composable
fun MusicWidget(
    settings: StandBySettings,
    isPortrait: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // 알림 접근 권한 및 미디어 세션 상태
    var hasNotificationAccess by remember { mutableStateOf(MusicManager.isNotificationListenerGranted(context)) }
    val playbackState by MusicManager.playbackState.collectAsState()

    // 미디어 오디오 볼륨 상태 (STREAM_MUSIC)
    var currentVolume by remember { mutableIntStateOf(MusicManager.getMediaVolume(context)) }
    val maxVolume = remember { MusicManager.getMaxMediaVolume(context) }

    // 설치된 음악 앱 목록
    var supportedApps by remember { mutableStateOf(MusicManager.getSupportedMusicApps(context)) }

    // 음악 앱 선택 다이얼로그 표시 상태
    var showAppChooserDialog by remember { mutableStateOf(false) }

    // 화면 복귀(ON_RESUME) 시 권한 상태 및 세션/볼륨 재확인
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotificationAccess = MusicManager.isNotificationListenerGranted(context)
                MusicManager.refreshActiveSessions()
                currentVolume = MusicManager.getMediaVolume(context)
                supportedApps = MusicManager.getSupportedMusicApps(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = if (isPortrait) 16.dp else 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 상단 헤더: 위젯 타이틀만 단독 표시 (전역 헤더 아이콘과의 터치 간섭 원천 차단)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = settings.activePrimaryColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "음악 플레이어",
                color = Color.White.copy(alpha = 0.85f),
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // 중앙 콘텐츠 영역: 권한 상태 및 세션 상태에 따른 분기
        when {
            // 1. 알림 접근 권한이 없는 경우: 권한 안내 및 설정 열기
            !hasNotificationAccess -> {
                PermissionRequestCard(
                    settings = settings,
                    supportedApps = supportedApps,
                    selectedPackageName = playbackState.selectedPackageName,
                    onOpenSettings = { MusicManager.openNotificationListenerSettings(context) },
                    onLaunchApp = { pkg ->
                        val app = supportedApps.firstOrNull { it.packageName == pkg }
                        if (MusicManager.launchMusicApp(context, pkg)) {
                            Toast.makeText(context, "${app?.name ?: "앱"}을(를) 실행했습니다.", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "앱이 설치되어 있지 않습니다.", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }

            // 2. 권한은 있으나 현재 재생/선택된 세션이 없는 경우: 대기 상태 및 2열 앱 선택 그리드 제공
            !playbackState.hasActiveSession -> {
                NoActiveSessionCard(
                    settings = settings,
                    playbackState = playbackState,
                    supportedApps = supportedApps,
                    currentVolume = currentVolume,
                    maxVolume = maxVolume,
                    onVolumeChange = { vol ->
                        currentVolume = vol
                        MusicManager.setMediaVolume(context, vol)
                    },
                    onLaunchApp = { pkg ->
                        val app = supportedApps.firstOrNull { it.packageName == pkg }
                        if (MusicManager.launchMusicApp(context, pkg)) {
                            Toast.makeText(context, "${app?.name ?: "앱"}을(를) 실행했습니다. 재생을 시작하면 연동됩니다.", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "앱이 설치되어 있지 않습니다.", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }

            // 3. 활성 미디어 세션이 있는 경우: 앨범 아트, 트랙 정보, 앱 상태/전환 바, 볼륨 및 재생 컨트롤
            else -> {
                ActiveSessionCard(
                    state = playbackState,
                    settings = settings,
                    isPortrait = isPortrait,
                    currentVolume = currentVolume,
                    maxVolume = maxVolume,
                    onVolumeChange = { vol ->
                        currentVolume = vol
                        MusicManager.setMediaVolume(context, vol)
                    },
                    onPlayPause = { MusicManager.togglePlayPause(context) },
                    onPrevious = { MusicManager.skipPrevious(context) },
                    onNext = { MusicManager.skipNext(context) },
                    onOpenAppChooser = { showAppChooserDialog = true }
                )
            }
        }

        // 하단 여백 유지용 미니 Spacer
        Spacer(modifier = Modifier.height(2.dp))
    }

    // 음악 앱 선택 모달 다이얼로그
    if (showAppChooserDialog) {
        MusicAppChooserDialog(
            supportedApps = supportedApps,
            selectedPackageName = playbackState.packageName.ifEmpty { playbackState.selectedPackageName },
            onSelectApp = { pkg ->
                val app = supportedApps.firstOrNull { it.packageName == pkg }
                if (MusicManager.launchMusicApp(context, pkg)) {
                    Toast.makeText(context, "${app?.name ?: "앱"}을(를) 실행했습니다. 재생을 시작하면 연동됩니다.", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "앱이 설치되어 있지 않습니다.", Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { showAppChooserDialog = false }
        )
    }
}

/**
 * 활성 미디어 세션 재생 카드
 */
@Composable
private fun ActiveSessionCard(
    state: MediaPlaybackState,
    settings: StandBySettings,
    isPortrait: Boolean,
    currentVolume: Int,
    maxVolume: Int,
    onVolumeChange: (Int) -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenAppChooser: () -> Unit
) {
    val context = LocalContext.current

    Surface(
        color = Color.White.copy(alpha = 0.08f),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 상단: 앨범 아트 및 곡/아티스트 정보
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 앨범 아트 (세션 제공 Bitmap 또는 기본 아이콘)
                if (state.albumArt != null) {
                    Image(
                        bitmap = state.albumArt.asImageBitmap(),
                        contentDescription = "앨범 아트",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(if (isPortrait) 60.dp else 52.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(if (isPortrait) 60.dp else 52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = settings.activePrimaryColor,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                // 제목 및 아티스트
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.title.ifEmpty { "제목 정보 없음" },
                        color = Color.White,
                        fontFamily = settings.fontStyle.fontFamily,
                        fontSize = if (isPortrait) 16.sp else 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = state.artist.ifEmpty { state.album.ifEmpty { "아티스트 정보 없음" } },
                        color = settings.activeSecondaryColor,
                        fontFamily = settings.fontStyle.fontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 카드 내부 상태 & 앱 제어 바: 현재 앱 표시, [앱 열기], [앱 변경]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 좌측: 현재 재생/일시정지 중인 앱 명칭 표시
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (state.isPlaying) Color(0xFF30D158) else Color(0xFFFF9F0A))
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (state.isPlaying) "재생 중: ${state.appName}" else "일시정지: ${state.appName}",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))

                // 우측 액션: [앱 열기] 및 [앱 변경]
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // [앱 열기] 버튼
                    Surface(
                        color = Color.White.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable {
                            if (state.packageName.isNotEmpty()) {
                                MusicManager.launchMusicApp(context, state.packageName)
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "앱 열기",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.7f),
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }

                    // [앱 변경] 버튼
                    Surface(
                        color = settings.activePrimaryColor.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, settings.activePrimaryColor.copy(alpha = 0.5f)),
                        modifier = Modifier.clickable { onOpenAppChooser() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.SwapHoriz,
                                contentDescription = null,
                                tint = settings.activePrimaryColor,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "앱 변경",
                                color = settings.activePrimaryColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 미디어 볼륨 조절 슬라이더
            MediaVolumeRow(
                settings = settings,
                currentVolume = currentVolume,
                maxVolume = maxVolume,
                onVolumeChange = onVolumeChange
            )

            Spacer(modifier = Modifier.height(6.dp))

            // 하단: 재생 컨트롤 버튼 (이전 / 재생·일시정지 / 다음)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 이전 곡
                IconButton(
                    onClick = onPrevious,
                    enabled = state.canSkipPrevious,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "이전 곡",
                        tint = if (state.canSkipPrevious) Color.White else Color.White.copy(alpha = 0.25f),
                        modifier = Modifier.size(26.dp)
                    )
                }

                Spacer(modifier = Modifier.width(18.dp))

                // 재생 / 일시정지 (원형 강조 버튼)
                Surface(
                    color = settings.activePrimaryColor,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(50.dp)
                        .clickable { onPlayPause() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (state.isPlaying) "일시정지" else "재생",
                            tint = Color.Black,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(18.dp))

                // 다음 곡
                IconButton(
                    onClick = onNext,
                    enabled = state.canSkipNext,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "다음 곡",
                        tint = if (state.canSkipNext) Color.White else Color.White.copy(alpha = 0.25f),
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
    }
}

/**
 * 활성 세션 없음 (대기) 카드:
 * 명확한 안내 문구 및 동일 규격의 2열 그리드 앱 선택 버튼 제공
 */
@Composable
private fun NoActiveSessionCard(
    settings: StandBySettings,
    playbackState: MediaPlaybackState,
    supportedApps: List<MusicAppItem>,
    currentVolume: Int,
    maxVolume: Int,
    onVolumeChange: (Int) -> Unit,
    onLaunchApp: (String) -> Unit
) {
    Surface(
        color = Color.White.copy(alpha = 0.06f),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.35f),
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "재생 중인 음악이 없습니다",
                color = Color.White,
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))

            val guideText = if (playbackState.selectedAppName.isNotEmpty()) {
                "선택된 앱: ${playbackState.selectedAppName} · 앱을 열어 재생을 시작하세요"
            } else {
                "원하는 음악 앱을 선택하여 재생을 시작하세요"
            }

            Text(
                text = guideText,
                color = if (playbackState.selectedAppName.isNotEmpty()) settings.activeSecondaryColor else Color.White.copy(alpha = 0.55f),
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = 11.sp,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(12.dp))

            // 2열 그리드 앱 선택 버튼 (동일 너비/높이 규격)
            MusicAppGrid(
                supportedApps = supportedApps,
                selectedPackageName = playbackState.selectedPackageName,
                onLaunchApp = onLaunchApp
            )

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f), thickness = 1.dp)
            Spacer(modifier = Modifier.height(8.dp))

            // 미디어 볼륨 바
            MediaVolumeRow(
                settings = settings,
                currentVolume = currentVolume,
                maxVolume = maxVolume,
                onVolumeChange = onVolumeChange
            )
        }
    }
}

/**
 * 알림 접근 권한 요청 안내 카드
 */
@Composable
private fun PermissionRequestCard(
    settings: StandBySettings,
    supportedApps: List<MusicAppItem>,
    selectedPackageName: String?,
    onOpenSettings: () -> Unit,
    onLaunchApp: (String) -> Unit
) {
    Surface(
        color = Color.White.copy(alpha = 0.06f),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.Security,
                contentDescription = null,
                tint = settings.activePrimaryColor,
                modifier = Modifier.size(30.dp)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "미디어 제어 알림 접근 권한 필요",
                color = Color.White,
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "곡 정보 표시 및 재생 제어를 위해 '알림 접근 허용'이 필요합니다.\n(알림 텍스트는 수집되거나 저장되지 않습니다)",
                color = Color.White.copy(alpha = 0.6f),
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                lineHeight = 15.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onOpenSettings,
                colors = ButtonDefaults.buttonColors(containerColor = settings.activePrimaryColor),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Text(
                    text = "설정에서 허용하기",
                    color = Color.Black,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f), thickness = 1.dp)
            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "설치된 음악 앱 빠른 실행",
                color = Color.White.copy(alpha = 0.5f),
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(8.dp))

            MusicAppGrid(
                supportedApps = supportedApps,
                selectedPackageName = selectedPackageName,
                onLaunchApp = onLaunchApp
            )
        }
    }
}

/**
 * 음악 앱 선택 모달 다이얼로그 (재생 중에도 안전하게 다른 앱으로 전환 가능)
 */
@Composable
private fun MusicAppChooserDialog(
    supportedApps: List<MusicAppItem>,
    selectedPackageName: String?,
    onSelectApp: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = Color(0xFF1E1E20),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.15f)),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .wrapContentHeight()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 다이얼로그 상단 헤더
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = Color(0xFF30D158),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "음악 앱 선택",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "닫기",
                            tint = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Text(
                    text = "전환할 음악 앱을 선택하세요.\n앱이 실행된 후 음악을 재생하면 자동으로 StandBy와 연동됩니다.",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.fillMaxWidth()
                )

                // 2열 그리드 앱 선택 버튼 (동일 규격)
                MusicAppGrid(
                    supportedApps = supportedApps,
                    selectedPackageName = selectedPackageName,
                    onLaunchApp = { pkg ->
                        onSelectApp(pkg)
                        onDismiss()
                    }
                )

                // 하단 취소 버튼
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                ) {
                    Text("취소", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
                }
            }
        }
    }
}

/**
 * 2열 2행(2x2) 통일 규격의 음악 앱 그리드 컴포넌트
 *
 * Spotify / YouTube Music / Melon / 지니뮤직의 너비와 높이를
 * 동일하게 맞추어 찌그러짐 현상을 완벽히 방지합니다.
 */
@Composable
private fun MusicAppGrid(
    supportedApps: List<MusicAppItem>,
    selectedPackageName: String?,
    onLaunchApp: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 행 1: Spotify (0) & YouTube Music (1)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val app0 = supportedApps.getOrNull(0)
            if (app0 != null) {
                MusicAppButton(
                    app = app0,
                    isSelected = app0.packageName == selectedPackageName,
                    onClick = { onLaunchApp(app0.packageName) },
                    modifier = Modifier.weight(1f)
                )
            }
            val app1 = supportedApps.getOrNull(1)
            if (app1 != null) {
                MusicAppButton(
                    app = app1,
                    isSelected = app1.packageName == selectedPackageName,
                    onClick = { onLaunchApp(app1.packageName) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 행 2: Melon (2) & 지니뮤직 (3)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val app2 = supportedApps.getOrNull(2)
            if (app2 != null) {
                MusicAppButton(
                    app = app2,
                    isSelected = app2.packageName == selectedPackageName,
                    onClick = { onLaunchApp(app2.packageName) },
                    modifier = Modifier.weight(1f)
                )
            }
            val app3 = supportedApps.getOrNull(3)
            if (app3 != null) {
                MusicAppButton(
                    app = app3,
                    isSelected = app3.packageName == selectedPackageName,
                    onClick = { onLaunchApp(app3.packageName) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * 통일 규격 음악 앱 버튼
 *
 * 고정 높이 46dp, weight(1f)로 동일 너비를 보장하며,
 * 상태별 명확한 시각 위계(현재 선택: 초록색 '✓ 선택됨', 설치됨: 중립 회색 '열기', 미설치: 비활성 회색 '미설치')를 제공합니다.
 */
@Composable
private fun MusicAppButton(
    app: MusicAppItem,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isInstalled = app.isInstalled
    val selectedGreen = Color(0xFF30D158)

    val containerColor = when {
        isSelected -> selectedGreen.copy(alpha = 0.16f)
        isInstalled -> Color.White.copy(alpha = 0.07f)
        else -> Color.White.copy(alpha = 0.03f)
    }
    val borderColor = when {
        isSelected -> selectedGreen.copy(alpha = 0.85f)
        isInstalled -> Color.White.copy(alpha = 0.14f)
        else -> Color.White.copy(alpha = 0.04f)
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .height(46.dp)
            .clickable(enabled = isInstalled) { onClick() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // 앱 이름 (1줄 고정, 크기 12sp, 말줄임)
            Text(
                text = app.name,
                color = when {
                    isSelected -> selectedGreen
                    isInstalled -> Color.White
                    else -> Color.White.copy(alpha = 0.35f)
                },
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )

            Spacer(modifier = Modifier.width(6.dp))

            // 상태 배지 (✓ 선택됨 / 열기 / 미설치)
            val statusText = when {
                isSelected -> "✓ 선택됨"
                isInstalled -> "열기"
                else -> "미설치"
            }
            val statusColor = when {
                isSelected -> selectedGreen
                isInstalled -> Color.White.copy(alpha = 0.70f)
                else -> Color.White.copy(alpha = 0.30f)
            }
            val statusBgColor = when {
                isSelected -> selectedGreen.copy(alpha = 0.22f)
                isInstalled -> Color.White.copy(alpha = 0.10f)
                else -> Color.White.copy(alpha = 0.04f)
            }

            Surface(
                color = statusBgColor,
                shape = RoundedCornerShape(6.dp),
                border = if (isSelected) BorderStroke(1.dp, selectedGreen.copy(alpha = 0.5f)) else null
            ) {
                Text(
                    text = statusText,
                    color = statusColor,
                    fontSize = 10.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

/**
 * 미디어 볼륨 슬라이더 행
 */
@Composable
private fun MediaVolumeRow(
    settings: StandBySettings,
    currentVolume: Int,
    maxVolume: Int,
    onVolumeChange: (Int) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = { onVolumeChange((currentVolume - 1).coerceAtLeast(0)) },
            modifier = Modifier.size(28.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.VolumeDown,
                contentDescription = "볼륨 줄이기",
                tint = Color.White.copy(alpha = 0.6f),
                modifier = Modifier.size(18.dp)
            )
        }
        Slider(
            value = currentVolume.toFloat(),
            onValueChange = { onVolumeChange(it.roundToInt()) },
            valueRange = 0f..maxVolume.toFloat(),
            steps = if (maxVolume > 1) maxVolume - 1 else 0,
            colors = SliderDefaults.colors(
                thumbColor = settings.activePrimaryColor,
                activeTrackColor = settings.activePrimaryColor,
                inactiveTrackColor = Color.White.copy(alpha = 0.15f)
            ),
            modifier = Modifier
                .weight(1f)
                .height(24.dp)
                .padding(horizontal = 4.dp)
        )
        IconButton(
            onClick = { onVolumeChange((currentVolume + 1).coerceAtMost(maxVolume)) },
            modifier = Modifier.size(28.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = "볼륨 높이기",
                tint = Color.White.copy(alpha = 0.6f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
