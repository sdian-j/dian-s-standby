package com.galaxystandby.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 미디어 재생 상태 데이터 모델
 */
data class MediaPlaybackState(
    val hasActiveSession: Boolean = false,
    val isPlaying: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArt: Bitmap? = null,
    val packageName: String = "",
    val appName: String = "",
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val canSkipNext: Boolean = true,
    val canSkipPrevious: Boolean = true,
    val canPlayPause: Boolean = true,
    val selectedPackageName: String = "",
    val selectedAppName: String = ""
)

/**
 * 음악 앱 정보 데이터 모델
 */
data class MusicAppItem(
    val name: String,
    val packageName: String,
    val isInstalled: Boolean
)

/**
 * GalaxyStandBy 음악 제어 및 미디어 세션 관리자
 *
 * Android 표준 MediaSessionManager, MediaController, AudioManager를 사용하여
 * 특정 음악 서비스에 종속되지 않고 공통 미디어 세션을 안전하게 제어합니다.
 */
object MusicManager {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var currentController: MediaController? = null
    private var listenerService: StandByNotificationListener? = null

    // 사용자가 명시적으로 선택한 선호 음악 앱 패키지 및 명칭
    private var preferredPackageName: String? = null
    private var preferredAppName: String? = null

    private val _playbackState = MutableStateFlow(MediaPlaybackState())
    val playbackState: StateFlow<MediaPlaybackState> = _playbackState.asStateFlow()

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            mainHandler.post { updateFromController(currentController) }
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            mainHandler.post { updateFromController(currentController) }
        }

        override fun onSessionDestroyed() {
            mainHandler.post {
                detachCurrentController()
                refreshActiveSessions()
            }
        }
    }

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        mainHandler.post { pickBestController(controllers) }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        try {
            val prefs = context.getSharedPreferences("galaxy_standby_prefs", Context.MODE_PRIVATE)
            preferredPackageName = prefs.getString("music_preferred_package", null)
            preferredAppName = prefs.getString("music_preferred_app_name", null)
            if (preferredPackageName != null && preferredAppName == null) {
                preferredAppName = getAppNameForPackage(preferredPackageName!!)
            }
        } catch (_: Exception) {}
        refreshActiveSessions()
    }

    fun setPreferredApp(packageName: String, appName: String? = null) {
        preferredPackageName = packageName
        preferredAppName = appName ?: getAppNameForPackage(packageName)

        appContext?.let { ctx ->
            try {
                ctx.getSharedPreferences("galaxy_standby_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString("music_preferred_package", packageName)
                    .putString("music_preferred_app_name", preferredAppName)
                    .apply()
            } catch (_: Exception) {}
        }
        refreshActiveSessions()
    }

    fun getPreferredPackage(): String? = preferredPackageName
    fun getPreferredAppName(): String? = preferredAppName

    fun notifyListenerConnected(service: StandByNotificationListener) {
        listenerService = service
        appContext = service.applicationContext
        registerSessionsListener()
        refreshActiveSessions()
    }

    fun notifyListenerDisconnected() {
        listenerService = null
        detachCurrentController()
        _playbackState.value = MediaPlaybackState(
            hasActiveSession = false,
            selectedPackageName = preferredPackageName ?: "",
            selectedAppName = preferredAppName ?: ""
        )
    }

    private fun registerSessionsListener() {
        val context = appContext ?: return
        if (!isNotificationListenerGranted(context)) return

        try {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            val comp = StandByNotificationListener.getComponentName(context)
            msm.removeOnActiveSessionsChangedListener(sessionsChangedListener)
            msm.addOnActiveSessionsChangedListener(sessionsChangedListener, comp, mainHandler)
        } catch (_: Exception) {}
    }

    fun refreshActiveSessions() {
        val context = appContext ?: return
        if (!isNotificationListenerGranted(context)) {
            _playbackState.value = MediaPlaybackState(
                hasActiveSession = false,
                selectedPackageName = preferredPackageName ?: "",
                selectedAppName = preferredAppName ?: ""
            )
            return
        }

        try {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            val comp = StandByNotificationListener.getComponentName(context)
            val controllers = msm.getActiveSessions(comp)
            pickBestController(controllers)
        } catch (_: Exception) {
            _playbackState.value = MediaPlaybackState(
                hasActiveSession = false,
                selectedPackageName = preferredPackageName ?: "",
                selectedAppName = preferredAppName ?: ""
            )
        }
    }

    /**
     * 미디어 세션 선택 원칙 구현:
     * 1. 사용자가 명시적으로 선택한 앱(preferredPackageName)에 활성 세션이 있는 경우 최우선 선택
     * 2. 선택된 앱이 없거나 세션이 없지만, 다른 앱에서 현재 실제로 재생(STATE_PLAYING) 중인 세션이 있는 경우 선택
     * 3. 선택된 앱도 없고 실제로 재생 중인 앱도 없는 경우: 일시정지 상태 세션 또는 첫 번째 유효 세션 선택
     * 4. 사용자가 특정 앱을 명시적으로 선택했으나 해당 앱의 세션이 아직 없고 다른 앱도 재생 중이 아니라면,
     *    엉뚱한 이전 앱 세션을 물고 있지 않고 '활성 세션 없음'으로 처리하여 명확한 시작 안내 제공
     */
    private fun pickBestController(controllers: List<MediaController>?) {
        val validControllers = controllers?.filter {
            // 통화/시스템 세션 제외
            it.packageName != "com.android.server.telecom" &&
            it.packageName != "android"
        } ?: emptyList()

        val preferredPkg = preferredPackageName
        val preferredController = if (preferredPkg != null) {
            validControllers.firstOrNull { it.packageName == preferredPkg }
        } else null

        val playingController = validControllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        }

        val best = when {
            // 1순위: 사용자가 선택한 앱의 세션이 존재하면 최우선
            preferredController != null -> preferredController
            // 2순위: 사용자가 다른 앱을 폰에서 직접 틀어서 실제 재생 중인 경우
            playingController != null -> playingController
            // 3순위: 사용자가 특정 앱을 선택했는데 아직 세션이 없고 다른 앱도 재생 중이 아닌 경우 -> 엉뚱한 세션 배제
            preferredPkg != null -> null
            // 4순위: 선택된 앱이 없을 때 일시정지 세션 또는 첫 번째 세션
            else -> validControllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }
                ?: validControllers.firstOrNull()
        }

        if (best == null) {
            detachCurrentController()
            _playbackState.value = MediaPlaybackState(
                hasActiveSession = false,
                selectedPackageName = preferredPkg ?: "",
                selectedAppName = preferredAppName ?: (if (preferredPkg != null) getAppNameForPackage(preferredPkg) else "")
            )
            return
        }

        if (currentController?.sessionToken != best.sessionToken) {
            detachCurrentController()
            currentController = best
            try {
                best.registerCallback(controllerCallback, mainHandler)
            } catch (_: Exception) {}
        }

        updateFromController(best)
    }

    private fun detachCurrentController() {
        currentController?.let {
            try {
                it.unregisterCallback(controllerCallback)
            } catch (_: Exception) {}
        }
        currentController = null
    }

    private fun updateFromController(controller: MediaController?) {
        if (controller == null) {
            _playbackState.value = MediaPlaybackState(
                hasActiveSession = false,
                selectedPackageName = preferredPackageName ?: "",
                selectedAppName = preferredAppName ?: ""
            )
            return
        }

        val pbState = controller.playbackState
        val isPlaying = pbState?.state == PlaybackState.STATE_PLAYING
        val metadata = controller.metadata

        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""

        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_AUTHOR)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""

        val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""

        val albumArt = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)

        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val position = pbState?.position ?: 0L

        val actions = pbState?.actions ?: 0L
        val canSkipNext = (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L
        val canSkipPrev = (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L

        val appName = getAppNameForPackage(controller.packageName)

        _playbackState.value = MediaPlaybackState(
            hasActiveSession = true,
            isPlaying = isPlaying,
            title = title,
            artist = artist,
            album = album,
            albumArt = albumArt,
            packageName = controller.packageName,
            appName = appName,
            durationMs = duration,
            positionMs = position,
            canSkipNext = canSkipNext,
            canSkipPrevious = canSkipPrev,
            canPlayPause = true,
            selectedPackageName = preferredPackageName ?: controller.packageName,
            selectedAppName = preferredAppName ?: appName
        )
    }

    private fun getAppNameForPackage(packageName: String): String {
        val context = appContext ?: return packageName
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) {
            when (packageName) {
                "com.spotify.music" -> "Spotify"
                "com.google.android.apps.youtube.music" -> "YouTube Music"
                "com.iloen.melon" -> "Melon"
                "com.ktmusic.geniemusic" -> "지니뮤직"
                else -> packageName
            }
        }
    }

    // ==================== 미디어 재생 제어 ====================

    fun togglePlayPause(context: Context) {
        val controller = currentController
        if (controller != null) {
            val state = controller.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING) {
                controller.transportControls.pause()
            } else {
                controller.transportControls.play()
            }
        } else {
            // 활성 컨트롤러가 없으면 전역 미디어 키 이벤트로 폴백
            dispatchMediaKeyEvent(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    fun skipNext(context: Context) {
        val controller = currentController
        if (controller != null) {
            controller.transportControls.skipToNext()
        } else {
            dispatchMediaKeyEvent(context, KeyEvent.KEYCODE_MEDIA_NEXT)
        }
    }

    fun skipPrevious(context: Context) {
        val controller = currentController
        if (controller != null) {
            controller.transportControls.skipToPrevious()
        } else {
            dispatchMediaKeyEvent(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
    }

    private fun dispatchMediaKeyEvent(context: Context, keyCode: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val down = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
        val up = KeyEvent(KeyEvent.ACTION_UP, keyCode)
        am.dispatchMediaKeyEvent(down)
        am.dispatchMediaKeyEvent(up)
    }

    // ==================== 오디오 볼륨 제어 (STREAM_MUSIC 한정) ====================

    fun getMediaVolume(context: Context): Int {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 0
        return am.getStreamVolume(AudioManager.STREAM_MUSIC)
    }

    fun getMaxMediaVolume(context: Context): Int {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 15
        return am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    }

    fun setMediaVolume(context: Context, volume: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val max = getMaxMediaVolume(context)
        val clamped = volume.coerceIn(0, max)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, clamped, 0)
    }

    fun adjustMediaVolume(context: Context, delta: Int) {
        val current = getMediaVolume(context)
        setMediaVolume(context, current + delta)
    }

    // ==================== 음악 앱 실행 및 지원 목록 ====================

    fun launchMusicApp(context: Context, packageName: String): Boolean {
        setPreferredApp(packageName)
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (intent != null) {
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                context.startActivity(intent)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun getSupportedMusicApps(context: Context): List<MusicAppItem> {
        val pm = context.packageManager
        val list = listOf(
            Pair("Spotify", "com.spotify.music"),
            Pair("YouTube Music", "com.google.android.apps.youtube.music"),
            Pair("Melon", "com.iloen.melon"),
            Pair("지니뮤직", "com.ktmusic.geniemusic")
        )

        return list.map { (name, pkg) ->
            val isInstalled = try {
                pm.getPackageInfo(pkg, 0)
                true
            } catch (_: Exception) {
                false
            }
            MusicAppItem(name, pkg, isInstalled)
        }
    }

    // ==================== 알림 접근 권한 확인 및 설정 열기 ====================

    fun isNotificationListenerGranted(context: Context): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?: return false
        val comp = StandByNotificationListener.getComponentName(context).flattenToString()
        return flat.contains(comp) || flat.contains(context.packageName)
    }

    fun openNotificationListenerSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (_: Exception) {}
    }
}
