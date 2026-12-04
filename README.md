# GalaxyStandBy (`v1.1.0`) — Android Desk Standby Dashboard

> **Dian Labs Open Source Release (MIT License)**  
> Project Showroom: [https://sdian.dev/ko/projects/galaxy-standby/](https://sdian.dev/ko/projects/galaxy-standby/)

갤럭시 스마트폰을 충전 거치대에 올려두면 잠금 화면 위에서 바로 켜져, **시계 · Google 캘린더 · Google Tasks · 디지털 사진 액자 · 실시간 음악 제어 · 뽀모도로 집중 타이머**를 좌·우 독립 2분할 스와이프로 조작할 수 있는 Android 네이티브(Kotlin / Jetpack Compose) 앱입니다.

---

## 1. 주요 기능 (v1.1.0)

| 구분 | 기능 | 상세 내용 |
| :--- | :--- | :--- |
| **좌·우 독립 2분할** | **듀얼 VerticalPager** | 좌측(시계·배터리/온도·달력·집중 모드·액자)과 우측(캘린더·Google Tasks·브리핑·음악·액자)을 각각 독립적으로 스와이프 |
| **Google Workspace** | **캘린더 & Google Tasks** | 오늘·내일 일정 구분 표시, Google Tasks 원탭 완료 처리, 설정 내 계정 연결 해제 및 패널 숨김 시 메모리 정리 |
| **집중 모드 (Deep Work)** | **뽀모도로 타이머 & DND** | 15/30/45분 및 커스텀 타이머, `SCHEDULE_EXACT_ALARM` 정밀 알람, `AutomaticZenRule` 방해금지 연동, 화면 회전 시 상태 보존 (`FocusManager`) |
| **미디어 & 사진 액자** | **MediaSession & Photo Picker** | 재생 중인 음악 앱(Spotify, YouTube Music 등) 제어 + 2×2 앱 런처, 안드로이드 Photo Picker 격리 기반 슬라이드쇼 |
| **디스플레이 보호** | **AMOLED 번인 완화 & 테마** | 주기적 픽셀 시프트, 야간 눈부심 완화 프리셋 6종, 커스텀 색상 슬라이더, 4종 폰트 |
| **Adaptive Icon** | **C-1 Modular Duo-Tiles** | Android API 26+ 전 밀도(`mdpi`~`xxxhdpi`) Adaptive Icon 및 72dp 안전 영역 적용 |

---

## 2. 개발 및 빌드 환경

- **Language / UI**: Kotlin / Jetpack Compose
- **Android SDK**: `compileSdk = 36`, `targetSdk = 36`, `minSdk = 28`
- **Gradle**: Gradle `8.11.1` (Wrapper 포함)
- **Java**: OpenJDK 17 LTS
- **Package ID**: `com.galaxystandby.app`

### 로컬 빌드 및 실행

```powershell
# 1. 디버그 APK 빌드
.\gradlew.bat assembleDebug

# 2. 실기기 또는 에뮬레이터 설치
adb install -r app\build\outputs\apk\debug\app-debug.apk

# 3. 앱 실행
adb shell am start -n com.galaxystandby.app/.MainActivity
```

> [!NOTE]
> `keystore.properties` 및 `*.jks` 서명 파일은 보안상 저장소에 포함되지 않습니다. 로컬에서 Release 빌드를 생성하려면 루트 경로에 본인의 `keystore.properties`를 구성하세요.

---

## 3. Google Cloud OAuth 설정 (Google Tasks 연동 시)

Google Tasks 연동을 직접 테스트하려면 본인의 Google Cloud Console 프로젝트에서 아래 설정이 필요합니다.

1. **Google Tasks API** (`tasks.googleapis.com`) 사용 설정
2. **Android OAuth 2.0 클라이언트 ID** 생성
   - 패키지 이름: `com.galaxystandby.app`
   - SHA-1 인증서 지문: 로컬 디버그/릴리스 키스토어 지문
3. OAuth 동의 화면에 `https://www.googleapis.com/auth/tasks` 범위 및 테스트 사용자 등록

---

## 4. 삼성 '모드 및 루틴' 충전 자동 실행

1. 갤럭시 **설정 > 모드 및 루틴 > 루틴**에서 `+` 추가
2. **조건**: `충전 중`
3. **동작**: `애플리케이션 > 앱 열기` → **`GalaxyStandBy`** 선택
4. 앱 내 `showWhenLocked="true"`, `turnScreenOn="true"`가 적용되어 있어 거치 시 잠금 화면 위에 표시되며, 충전 분리 시 종료됩니다.

---

## 5. 라이선스 및 보안

- 본 프로젝트는 [MIT License](LICENSE)로 공개됩니다.
- 모든 서명 키(`*.jks`, `*.keystore`, `keystore.properties`) 및 개인 환경 파일(`local.properties`)은 `.gitignore`로 차단되어 있으며, Google OAuth 토큰은 기기 내부 저장소에만 보관됩니다.
