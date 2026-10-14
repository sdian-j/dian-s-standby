# Galaxy S25 전용 스탠바이 네이티브 앱 (`GalaxyStandBy` v1.1)

아이폰의 스탠바이(StandBy) 모드를 모티브로 하여, **갤럭시 S25**에서 충전 시 **가로 2분할(좌·우 독립 세로 스와이프 및 스크롤)** 화면으로 **시계 + Google 캘린더(오늘·내일) + Google Tasks(할 일 30개 조회 및 완료 토글)**만 안정적으로 동기화하고 폰트·색상을 커스터마이징할 수 있도록 설계된 개인용 Android 네이티브 앱 프로젝트입니다.

## 1. v1.1 주요 오류 수정 내역

| 항목 | 수정 대상 파일 | 수정 내용 요약 |
| :--- | :--- | :--- |
| **① Google Tasks 완료 처리 오류 수정** | `GoogleWorkspaceRepository.kt`, `MainActivity.kt` | Android `HttpURLConnection`에서 지원하지 않는 `requestMethod = "PATCH"`를 `POST` + `X-HTTP-Method-Override: PATCH`로 변경하고, 완료 취소(`needsAction`) 시 `"completed": null`을 명시하여 완료/완료 취소가 모두 반영되도록 수정했습니다. 요청 실패 시 화면의 체크 상태를 원래대로 즉시 복구하며 상단 오류 배너를 표시합니다. |
| **② Google OAuth 및 APK 고정 서명** | `.github/workflows/build-apk.yml`, `app/build.gradle.kts`, `.gitignore` | GitHub Actions 빌드마다 서명키(SHA-1)가 바뀌어 OAuth 인증이 풀리는 문제를 방지하기 위해, GitHub Secrets(`SIGNING_KEYSTORE_BASE64`) 기반 고정 서명키 주입 구조를 적용했습니다. 비밀키는 `.gitignore` 및 빌드 후 즉시 삭제 처리로 저장소에 노출되지 않습니다. 또한 토큰 만료(HTTP 401) 시 `GoogleAuthUtil.clearToken()` 후 자동 재시도 및 권한 동의(`UserRecoverableAuthException`) 창 연결을 추가했습니다. |
| **③ Google Calendar 조회 범위 수정** | `GoogleWorkspaceRepository.kt`, `StandByModels.kt`, `MainActivity.kt` | 기존 `add(Calendar.DAY_OF_YEAR, 2)`로 인해 모레 일정까지 포함되던 문제를 `add(Calendar.DAY_OF_YEAR, 1)`(내일 `23:59:59.999`)로 수정했습니다. 또한 UTC 자정 기준으로 저장되는 종일 일정(`ALL_DAY = 1`)을 UTC 날짜(`yyyyMMdd`)로 대조하여 로컬 기준 오늘·내일 종일 일정만 정확히 표시하고, 일정 카드에 `오늘`/`내일` 구분을 추가했습니다. |
| **④ Google Tasks 조회 범위 유지** | `GoogleWorkspaceRepository.kt` | 기본 목록(`@default`)에서 최대 30개(`maxResults=30&showCompleted=true`)를 조회하는 경량 구조를 그대로 유지했습니다. |
| **⑤ 갤럭시 S25 및 삼성 루틴 호환성** | `AndroidManifest.xml`, `MainActivity.kt` | 충전 시 삼성 '모드 및 루틴'이 앱을 여는 구조를 유지하고, 가로 고정(`sensorLandscape`), 화면 켜짐 유지(`FLAG_KEEP_SCREEN_ON`), 충전 해제 시 `finishAndRemoveTask()` 종료를 검증했습니다. |

## 2. 비개발자를 위한 단계별 빌드 · Google OAuth 설정 · 갤럭시 S25 설치 가이드

### 1단계: GitHub에 프로젝트 올리고 첫 APK 빌드 및 고정 서명키 등록하기
1. [GitHub](https://github.com/)에서 본인 계정에 새 비공개(Private) 또는 공개 저장소를 만듭니다.
2. 압축 해제한 `GalaxyStandBy` 폴더 안의 파일들을 해당 저장소에 업로드(Push)합니다.
3. 저장소 상단 메뉴의 **Actions** 탭을 클릭하면 `Build Galaxy StandBy APK` 워크플로우가 자동 실행됩니다.
4. 첫 빌드가 완료되면 해당 워크플로우 실행 결과 화면(**Summary**)을 아래로 스크롤합니다:
   * 화면에 출력된 **`SIGNING_KEYSTORE_BASE64` Secret 값(긴 텍스트)**을 복사합니다.
   * 저장소 상단 **Settings > Secrets and variables > Actions > New repository secret** 버튼을 누릅니다.
   * **Name**에 `SIGNING_KEYSTORE_BASE64`를 입력하고, **Secret** 칸에 복사한 값을 붙여넣어 저장합니다.
   * *(이 과정을 한 번만 해두면 앞으로 몇 번을 다시 빌드해도 항상 동일한 서명키와 동일한 **SHA-1 인증서 지문**으로 APK가 만들어져 휴대폰에서 기존 앱을 삭제하지 않고 덮어쓰기 업데이트가 가능하며 Google OAuth도 풀리지 않습니다.)*
5. 같은 Summary 화면에 표시된 **`SHA-1 인증서 지문`**(예: `AA:BB:CC:...`)을 복사해 둡니다.

### 2단계: Google Cloud Console에서 Google Tasks OAuth 등록하기 (최초 1회)
1. [Google Cloud Console](https://console.cloud.google.com/)에 접속하여 본인의 Google 계정으로 로그인합니다.
2. 상단 프로젝트 선택 창에서 **새 프로젝트**를 만들고(예: `GalaxyStandBy`), 해당 프로젝트를 선택합니다.
3. 좌측 메뉴 **API 및 서비스 > 라이브러리**로 이동하여 **`Google Tasks API`**를 검색한 뒤 **사용(Enable)** 버튼을 누릅니다.
4. 좌측 메뉴 **API 및 서비스 > OAuth 동의 화면**으로 이동합니다:
   * User Type을 **외부(External)**(또는 Google Workspace 조직 내부용이면 **내부(Internal)**)로 선택하고 앱 이름(`GalaxyStandBy`)과 본인 이메일을 입력합니다.
   * **범위(Scopes)** 단계에서 `.../auth/tasks` (Google Tasks 조회 및 관리) 권한을 추가합니다.
   * **테스트 사용자(Test users)** 단계에서 **본인이 갤럭시 S25에서 사용하는 Google 계정 이메일**을 추가합니다. (외부 앱을 정식 출시하지 않고 본인만 쓸 때 필수입니다.)
5. 좌측 메뉴 **API 및 서비스 > 사용자 인증 정보**로 이동하여 상단 **`+ 사용자 인증 정보 만들기` > `OAuth 클라이언트 ID`**를 클릭합니다:
   * **애플리케이션 유형**: `Android` 선택
   * **패키지 이름**: `com.galaxystandby.app` 입력
   * **SHA-1 인증서 지문**: 1단계의 GitHub Actions Summary 화면에서 복사한 **SHA-1 지문**을 붙여넣고 **만들기**를 클릭합니다.

### 3단계: 갤럭시 S25에 APK 설치 및 최초 권한 승인
1. GitHub 저장소 **Actions** 탭의 최신 빌드 화면 하단 **Artifacts**에서 `GalaxyStandBy-S25-APK`를 다운로드하고 압축을 풀어 `app-debug.apk`를 갤럭시 S25에 설치합니다.
   * 설치 시 Android Play 프로텍트나 '출처를 알 수 없는 앱 설치' 안내가 나오면 **무시하고 설치 / 허용**을 선택합니다.
2. **중요 (최초 1회 잠금 해제 상태에서 실행)**:
   * 갤럭시 S25의 **잠금을 해제한 상태**에서 설치된 **Galaxy StandBy** 앱을 직접 한 번 실행합니다.
   * **캘린더 권한 허용** 팝업이 뜨면 **허용**을 누릅니다. (오늘·내일 일정이 즉시 표시됩니다.)
   * 우측 패널을 위로 스와이프하여 **2페이지(Google Tasks 할 일)**로 이동한 뒤 **Google 계정 연결하기**를 터치하고 본인의 Google 계정을 선택해 권한을 승인합니다.

### 4단계: 갤럭시 S25 '모드 및 루틴' 설정 및 잠금화면 정책 안내
1. 갤럭시 S25 **설정 > 모드 및 루틴 > 루틴** 탭에서 **`+`** 버튼을 눌러 새 루틴을 만듭니다:
   * **언제 실행할까요?(조건)**: `충전 중` (유선/무선 모두 또는 무선 충전만 선택 가능)
   * **무엇을 할까요?(동작)**: `애플리케이션` > `앱 열기 또는 앱 동작 바로 실행` > **`Galaxy StandBy`** 선택 후 저장
2. **잠금화면 및 Android 보안 정책에 따른 실제 동작 범위 안내**:
   * **잠금 상태에서 가능한 동작**: 앱에 `showWhenLocked="true"` 및 `turnScreenOn="true"`, `FLAG_KEEP_SCREEN_ON`이 설정되어 있으므로, 최초 1회 권한 및 Google 계정 연결을 마친 뒤에는 **화면이 잠겨 있는 상태에서 충전기를 꽂아도 잠금화면 위로 가로 스탠바이 화면이 켜지며**, 시계 표시·Google 캘린더 조회·Google Tasks 조회 및 완료 체크가 모두 정상 동작합니다. 또한 충전기를 뽑으면 앱이 자동으로 닫힙니다.
   * **잠금 상태에서 제한되는 동작**: Android 및 삼성 One UI 보안 정책상 **최초 캘린더 권한 허용 팝업**과 **최초 Google 계정 로그인/OAuth 동의 창**은 잠금화면 위에서 열리지 않고 잠금 해제(지문/패턴)를 요구합니다. 따라서 3단계처럼 반드시 **최초 1회는 휴대폰 잠금을 푼 상태에서 앱을 열어 연동**해 두셔야 합니다.
