# Galaxy S25 전용 스탠바이 네이티브 앱 (`GalaxyStandBy` v1.1)

아이폰의 스탠바이(StandBy) 모드를 모티브로 하여, **갤럭시 S25**에서 충전 시 **가로 2분할(좌·우 독립 세로 스와이프 및 스크롤)** 화면으로 **시계 + Google 캘린더(오늘·내일) + Google Tasks(할 일 조회, 완료 토글, 완료 숨김)**를 안정적으로 동기화하고 화면 전환 및 커스터마이징을 지원하는 Android 네이티브(Kotlin / Jetpack Compose) 앱입니다.

---

## 1. 주요 기능 및 최신 변경 내역 (v1.1)

| 구분 | 기능 / 수정 항목 | 상세 내용 |
| :--- | :--- | :--- |
| **Google Tasks 연동** | **완료 토글 및 완료 항목 숨김** | Android `HttpURLConnection`에 맞춘 `POST` + `X-HTTP-Method-Override: PATCH` 적용. 완료된 태스크 숨김 필터링 지원 및 오류 시 즉각 롤백/에러 배너 표시. |
| **화면 전환 지원** | **가로/세로 센서 반응** | 단말기 거치 방향(가로·세로)에 따라 시계 및 일정 패널이 유연하게 레이아웃을 자동 조정하도록 개선. |
| **Google Calendar** | **오늘·내일 일정 범위 최적화** | UTC 자정 기준 종일 일정(`ALL_DAY = 1`) 대조 로직 수정 및 오늘/내일 일정 구분 카드 UI 적용. |
| **안정적인 서명 체계** | **로컬 고정 서명키 체계** | 매번 서명이 달라져 Google OAuth가 풀리던 문제를 방지하기 위해 로컬 고정 서명키(`personal-standby.jks`) 도입. |
| **삼성 루틴 호환** | **충전 감지 자동 실행** | 충전 연결 시 자동 실행(`DESK_DOCK`), 화면 켜짐 유지(`FLAG_KEEP_SCREEN_ON`), 충전 분리 시 자동 종료. |

---

## 2. Antigravity(AGY) 로컬 개발 및 빌드 환경

본 프로젝트는 Antigravity(AGY) 및 Windows 11 로컬 환경에서 직접 빌드하고 ADB로 갤럭시 S25에 즉시 배포할 수 있도록 구성되어 있습니다.

### 개발 환경 사양
- **OS**: Windows 11
- **JDK**: Microsoft OpenJDK 17 LTS (`JAVA_HOME` 연동)
- **Android SDK**: `compileSdk = 34`, `targetSdk = 34`, `minSdk = 28`
- **Gradle**: Gradle 8.7 (Gradle Wrapper 내장)
- **Kotlin**: 1.9.24 / Compose Compiler: 1.5.14
- **서명 관리**: `keystore.properties` 및 `app/personal-standby.jks` (Git 커밋 제외)

### 로컬 빌드 및 실기기 배포 명령어

```powershell
# 1. 디버그 APK 로컬 빌드
.\gradlew.bat assembleDebug

# 2. 갤럭시 S25 실기기에 무중단 덮어쓰기 설치 (데이터/로그인 유지)
adb install -r app\build\outputs\apk\debug\app-debug.apk

# 3. 앱 실행
adb shell am start -n com.galaxystandby.app/.MainActivity

# 4. 실시간 로그 모니터링
adb logcat -s StandBy GoogleWorkspace
```

---

## 3. Google Cloud Console OAuth 설정 (최초 1회)

Google Tasks API를 정상 호출하려면 본인의 Google Cloud 프로젝트에 Android OAuth 2.0 클라이언트 ID가 등록되어 있어야 합니다.

1. [Google Cloud Console](https://console.cloud.google.com/) 접속 후 프로젝트 선택
2. **API 및 서비스 > 라이브러리**에서 **`Google Tasks API`** 사용 설정
3. **API 및 서비스 > 사용자 인증 정보** > **`+ 사용자 인증 정보 만들기`** > **`OAuth 클라이언트 ID`**
   - **애플리케이션 유형**: `Android`
   - **패키지 이름**: `com.galaxystandby.app`
   - **SHA-1 인증서 지문**: 로컬 서명키 지문 입력
4. **OAuth 동의 화면 > 테스트 사용자**에 실제 단말기에서 사용할 Google 계정 이메일 추가

> [!NOTE]
> 서명키 지문은 다음 명령어로 언제든 확인할 수 있습니다:
> ```powershell
> keytool -list -v -keystore app/personal-standby.jks -alias standbykey
> ```

---

## 4. 갤럭시 S25 '모드 및 루틴' 자동 실행 설정

충전기에 거치했을 때 자동으로 가로 스탠바이 화면이 켜지도록 설정합니다:

1. 갤럭시 S25 **설정 > 모드 및 루틴 > 루틴** 탭에서 **`+`** 버튼 클릭
2. **언제 실행할까요?(조건)**: `충전 중` (유선/무선 모두 또는 무선 충전 선택)
3. **무엇을 할까요?(동작)**: `애플리케이션` > `앱 열기 또는 앱 동작 바로 실행` > **`Galaxy StandBy`** 선택 후 저장
4. **화면 잠금 정책**:
   - 앱 내부에 `showWhenLocked="true"`, `turnScreenOn="true"`가 적용되어 있어, 최초 1회 권한 승인 및 로그인 후에는 **화면이 잠긴 상태에서도 충전기 연결 시 스탠바이 화면이 즉시 표시**됩니다.
   - 충전기를 분리하면 앱이 자동으로 닫힙니다.

---

## 5. 보안 가드레일 (Security & Privacy)

- `keystore.properties`, `*.jks`, `local.properties` 등의 민감한 서명키 및 환경 설정 파일은 `.gitignore`에 등록되어 GitHub 저장소에 절대 커밋되거나 공개되지 않습니다.
- Google OAuth 인증 토큰은 기기 내 보안 저장소(`DataStore`)를 통해 안전하게 유지됩니다.
