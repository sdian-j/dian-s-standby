package com.galaxystandby.app

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoFrameWidget(
    photoUris: List<String>,
    intervalSeconds: Int,
    scaleType: PhotoScaleType,
    showClock: Boolean,
    currentTimeMillis: Long,
    settings: StandBySettings,
    isFullScreen: Boolean = false,
    onOpenPhotoPicker: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var currentIndex by remember(photoUris) { mutableIntStateOf(0) }
    var isImageError by remember { mutableStateOf(false) }

    // 유효한 인덱스 유지
    val currentPhotoUri = remember(photoUris, currentIndex) {
        if (photoUris.isNotEmpty()) {
            val safeIdx = currentIndex.coerceIn(0, photoUris.lastIndex)
            photoUris[safeIdx]
        } else null
    }

    // 자동 슬라이드쇼 타이머 (intervalSeconds > 0 && 2장 이상일 때 동작)
    LaunchedEffect(photoUris, intervalSeconds, currentIndex) {
        if (photoUris.size > 1 && intervalSeconds > 0) {
            delay(intervalSeconds * 1000L)
            currentIndex = (currentIndex + 1) % photoUris.size
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(if (isFullScreen) 0.dp else 24.dp))
            .background(Color.Black)
            .border(
                width = if (isFullScreen) 0.dp else 1.dp,
                color = Color.White.copy(alpha = 0.1f),
                shape = RoundedCornerShape(if (isFullScreen) 0.dp else 24.dp)
            )
            .pointerInput(photoUris) {
                detectTapGestures(
                    onTap = { offset ->
                        if (photoUris.size > 1) {
                            if (offset.x < size.width * 0.35f) {
                                // 좌측 35% 터치: 이전 사진
                                currentIndex = if (currentIndex - 1 < 0) photoUris.lastIndex else currentIndex - 1
                            } else {
                                // 중앙~우측 65% 터치: 다음 사진
                                currentIndex = (currentIndex + 1) % photoUris.size
                            }
                        }
                    },
                    onLongPress = {
                        onOpenSettings()
                    }
                )
            }
    ) {
        if (currentPhotoUri == null) {
            // 사진이 등록되지 않은 상태의 안내 뷰
            EmptyPhotoFrameFallback(
                settings = settings,
                isFullScreen = isFullScreen,
                onOpenPhotoPicker = onOpenPhotoPicker
            )
        } else {
            // Coil 비동기 이미지 렌더링
            AnimatedContent(
                targetState = currentPhotoUri,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "PhotoTransition"
            ) { targetUri ->
                val contentScale = if (scaleType == PhotoScaleType.CROP) ContentScale.Crop else ContentScale.Fit
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(targetUri)
                        .crossfade(300)
                        .build(),
                    contentDescription = "StandBy Photo",
                    contentScale = contentScale,
                    modifier = Modifier.fillMaxSize(),
                    onError = {
                        isImageError = true
                    },
                    onSuccess = {
                        isImageError = false
                    }
                )
            }

            // 사진이 삭제되었거나 권한 상실 시 배너
            if (isImageError) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.75f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.BrokenImage,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "이미지를 불러올 수 없습니다",
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 13.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = onOpenPhotoPicker,
                            colors = ButtonDefaults.buttonColors(containerColor = settings.activePrimaryColor)
                        ) {
                            Text("사진 다시 선택", color = Color.Black, fontSize = 12.sp)
                        }
                    }
                }
            }

            // 사진 장수 인디케이터 (상단 좌측)
            if (photoUris.size > 1) {
                Surface(
                    color = Color.Black.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .padding(12.dp)
                        .align(Alignment.TopStart)
                ) {
                    Text(
                        text = "${currentIndex + 1} / ${photoUris.size}",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // 미니멀 시계/날짜 오버레이 (옵션 활성화 시)
            if (showClock) {
                PhotoClockOverlay(
                    currentTimeMillis = currentTimeMillis,
                    settings = settings,
                    isFullScreen = isFullScreen,
                    modifier = Modifier
                        .align(if (isFullScreen) Alignment.BottomStart else Alignment.BottomEnd)
                        .padding(if (isFullScreen) 28.dp else 16.dp)
                )
            }
        }
    }
}

@Composable
private fun PhotoClockOverlay(
    currentTimeMillis: Long,
    settings: StandBySettings,
    isFullScreen: Boolean,
    modifier: Modifier = Modifier
) {
    val date = remember(currentTimeMillis) { Date(currentTimeMillis) }
    val timePattern = if (settings.use24HourFormat) "HH:mm" else "hh:mm"
    val timeString = remember(currentTimeMillis, settings.use24HourFormat) {
        SimpleDateFormat(timePattern, Locale.getDefault()).format(date)
    }
    val dateString = remember(currentTimeMillis) {
        SimpleDateFormat("M월 d일 EEE", Locale.KOREAN).format(date)
    }

    Surface(
        color = Color.Black.copy(alpha = 0.55f),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalAlignment = if (isFullScreen) Alignment.Start else Alignment.End
        ) {
            Text(
                text = timeString,
                color = settings.activePrimaryColor,
                fontFamily = settings.fontStyle.fontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = if (isFullScreen) 36.sp else 22.sp,
                letterSpacing = (-0.5).sp
            )
            Text(
                text = dateString,
                color = Color.White.copy(alpha = 0.85f),
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = if (isFullScreen) 14.sp else 11.sp
            )
        }
    }
}

@Composable
private fun EmptyPhotoFrameFallback(
    settings: StandBySettings,
    isFullScreen: Boolean,
    onOpenPhotoPicker: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AddPhotoAlternate,
                    contentDescription = null,
                    tint = settings.activePrimaryColor,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "액자에 표시할 사진이 없습니다",
                color = Color.White,
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = if (isFullScreen) 17.sp else 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "갤러리에서 추억이 담긴 사진을 골라보세요.",
                color = Color.White.copy(alpha = 0.6f),
                fontFamily = settings.fontStyle.fontFamily,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = onOpenPhotoPicker,
                colors = ButtonDefaults.buttonColors(containerColor = settings.activePrimaryColor)
            ) {
                Icon(
                    imageVector = Icons.Default.PhotoLibrary,
                    contentDescription = null,
                    tint = Color.Black,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = "사진 선택하기",
                    color = Color.Black,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
        }
    }
}
