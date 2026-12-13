# P2 — compile/targetSdk 37 상향과 Android 16·17 동작 변경 대응

작성 2026-10-23 · 기준: [m4-m5-plan](m4-m5-plan.md) P2 행·"P2 조사 체크리스트", 공식 문서(developer.android.com, 2026-10-22 확인)
· 판정: **영향 없음**(코드·설정 변경 불필요) / **수정**(이번에 바꿈) / **시험**(기기에서 확인해야 닫힘). 에뮬레이터 결과는 실기기 결과가 아니다.

## 1. 결정

| 항목 | 이전 | 이후 | 이유 |
|---|---|---|---|
| compileSdk / targetSdk | 35 / 35 | **37 / 37** (`android-37.0` 플랫폼) | 계획의 "최신 안정". Play 요구는 2026-08-31부터 신규·업데이트 **36 이상**([target-sdk](https://developer.android.com/google/play/requirements/target-sdk)), 37은 그보다 한 단계 앞섬 |
| shared·storage·conformance compileSdk, shared 계측 APK `testOptions.targetSdk` | 35 | 37 | 앱과 같은 SDK로 컴파일·계측 |
| AGP | 8.11.1 | **9.1.1** | API 37.0은 AGP 9.1.1 이상 필요([AGP 호환표](https://developer.android.com/build/releases/about-agp)). 9.1 계열 최소 |
| Gradle wrapper | 8.14 | **9.3.1**(-all, SHA-256 고정) | AGP 9.1의 최소 Gradle |
| `gradle.properties` | — | `android.builtInKotlin=false`, `android.newDsl=false` (**P11에서 삭제**, 6절) | AGP 9 기본값이면 KMP 모듈의 `com.android.library`+`androidTarget()`와 앱의 `org.jetbrains.kotlin.android`가 막힌다([AGP 9.0](https://developer.android.com/build/releases/agp-9-0-0-release-notes)). 모듈 구조와 `:shared:testDebugUnitTest` 등 검증 태스크 이름을 그대로 두는 최소 경로 |
| Kotlin / Compose MP / activity / WorkManager / Robolectric | 2.2.20 / 1.9.1 / 1.10.1 / 2.10.5 / 4.16.1 | **변경 없음**(Kotlin·Compose MP는 P11에서 상향, 6절) | **KGP 2.2.20은 공식 호환 범위(Gradle 8.14, AGP 8.11.1까지) 밖이며 빌드·테스트만 통과**([KGP 호환표](https://kotlinlang.org/docs/gradle-configure-project.html#apply-the-plugin)). KGP 상향은 P11(KMP 플러그인 이전)에 묶는다. **Compose MP 1.9.1과 AGP 9의 호환은 확인 필요**(이번 빌드는 통과). activity·WorkManager·Robolectric은 37 컴파일·테스트에 필요 없었음. 서버 runtime(`kotlin-stdlib-2.2.20`, jar 85개)도 그대로 |

**임시 플래그 수명 — 백로그 P11**(→ **2026-10-23 P11로 해소**, 아래 6절. 이 문단은 P2 당시 기록): `android.newDsl=false`·`android.builtInKotlin=false`는 AGP 10에서 제거된다(지금도 설정 시 경고).
**AGP 10 상향 또는 compileSdk 38 상향 전, 늦어도 M4 종료 전**에 P11로 KMP 모듈을 `com.android.kotlin.multiplatform.library`로, 앱을 built-in Kotlin으로 옮기고 두 줄을 지운다.
P11에서 KGP도 AGP 9 공식 호환 버전으로 올리고 Compose MP 호환을 확인한다. 이때 `:shared:testDebugUnitTest` 같은 태스크 이름이 바뀌므로 **AGENTS.md 검증 명령도 함께 바뀐다**.
AGP 9의 `com.android.build.gradle.LibraryExtension` 사용 경고 3건(shared·storage·conformance)과 KGP 2.2.20의 `archives` 구성 경고(Gradle 10에서 오류 예정)도 P11에서 정리한다.
AGP 9의 다른 기본값 변경(`targetSdk` 기본=compileSdk, 고유 namespace, 테스트 대상 빌드 타입만 단위 테스트 등)은 현재 설정에서 영향이 없었다.

## 2. 체크리스트(m4-m5-plan P2)

| # | 항목 | 근거 | 판정 | 대응·시험 |
|---|---|---|---|---|
| 1 | edge-to-edge 강제·opt-out 제거(36) | [16 대상 #edge-to-edge](https://developer.android.com/about/versions/16/behavior-changes-16#edge-to-edge) | 영향 없음 | `windowOptOutEdgeToEdgeEnforcement`를 쓴 적 없음. targetSdk 35부터 이미 강제였고 `MainActivity`·`AlarmActivity`는 `safeDrawingPadding()` 적용. 전 화면 인셋은 P5 범위 |
| 2 | 예측형 뒤로 기본 활성, `onBackPressed`·`KEYCODE_BACK` 미전달(36) | [16 대상 #predictive-back](https://developer.android.com/about/versions/16/behavior-changes-16#predictive-back), [16 전체 #three-button-predictive-back](https://developer.android.com/about/versions/16/behavior-changes-all#three-button-predictive-back) | **수정 + 시험** | `AlarmActivity`는 이미 `OnBackPressedCallback(true)`(androidx activity가 API33+에서 `OnBackInvokedCallback`으로 연결)라 Back은 계속 소비된다. `onBackPressed`/`onKeyDown(BACK)` 재정의는 앱 어디에도 없음. **`<application android:enableOnBackInvokedCallback="true">`** 추가로 API33~35도 같은 경로. `ManifestContractTest`에 단언, 계측 `EngineDeviceTest.backKeyKeepsTheRingingScreenAndTheRing`(실제 울림 중 Back 주입 → 화면·울림 유지 → 해제 시 종료) 추가 — **에뮬레이터 API35·36 통과**(키 이벤트 Back은 계측, 제스처 가장자리 Back은 `gesture_back_ringing`; API37 미실행, 5절). 볼륨 키: 아직 처리 코드 없음. 바뀐 것은 Back뿐이고 볼륨 키는 그대로 `onKeyDown`/`dispatchKeyEvent`로 오므로 A5 구현과 충돌 없음 |
| 3 | 대화면(sw600dp+) 방향·크기·비율 제한 무시(36, 37은 opt-out도 없음) | [16 대상 #adaptive-layouts](https://developer.android.com/about/versions/16/behavior-changes-16#adaptive-layouts), [17 대상 #large-screen-ignore-constraints](https://developer.android.com/about/versions/17/behavior-changes-17#large-screen-ignore-constraints) | **수정(소) + 시험** | `screenOrientation`·`resizeableActivity`·비율 제한·`PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY` 모두 미사용. 울림 화면은 세로 고정이 아니라서 가로·분할 화면에서 동시 울림 2개면 두 번째 버튼이 화면 밖으로 밀렸다 → `verticalScroll` 추가(내용이 짧으면 기존처럼 가운데). 회전 재생성: 울림 상태는 프로세스의 `RingingRegistry`라 유지. 다이얼(A3)·시안 울림(A5)은 완료 조건에 가로·분할 화면 포함 필요. 시험: `landscape_two_rings`(폰 가로, 스크롤 필요)·`landscape_two_rings_sw600`(sw600dp, 스크롤 없이 들어감) API35·36 통과, API37 미실행(5절) |
| 4 | JobScheduler/WorkManager 실행 할당량(16, 전체 앱) | [16 전체 #job-quota-opt](https://developer.android.com/about/versions/16/behavior-changes-all#job-quota-opt), [FGS 변경](https://developer.android.com/develop/background-work/services/fgs/changes) | 영향 없음 | `ReconcileWorker`(15분 주기)는 자가 복구 보조 경로이고 정시 울림은 `setAlarmClock`. 할당량으로 늦어져도 다음 대사 시점(포그라운드·부팅·트리거)이 따로 있다. abandoned job 사유 변경은 WorkManager 비대상 |
| 5 | 오디오 포커스·백그라운드 오디오 제한(17 신규) | [17 대상 #bg-audio](https://developer.android.com/about/versions/17/behavior-changes-17#bg-audio), [17 전체 #bg-audio](https://developer.android.com/about/versions/17/behavior-changes-all#bg-audio), [bg-audio 상세](https://developer.android.com/about/versions/17/changes/bg-audio) | **시험**(코드는 주석만) | 전체 앱: 보이는 Activity 또는 `shortService`가 아닌 FGS 필요 → 울림 FGS(`systemExempted\|mediaPlayback`) 충족. targetSdk 37: 백그라운드 FGS는 while-in-use 필요, **단 정확 알람 권한 보유 + `USAGE_ALARM` 스트림이면 면제**. 알람 트리거로 시작한 FGS는 WIU가 없을 가능성이 높아 이 면제에 기댄다. 플레이어와 포커스 요청 모두 `ALARM_ATTRIBUTES`(USAGE_ALARM), API33+는 `USE_EXACT_ALARM`(회수 불가) → 조건 충족. 볼륨 변경 API는 쓰지 않음. 위반 시 재생은 **조용히 무음**, 포커스는 `AUDIOFOCUS_REQUEST_FAILED`라서 현재 로그(`AUDIO_FOCUS_DENIED` 후 `AUDIO_STARTED`)로는 구분이 안 된다 → API37 에뮬레이터에서 `dumpsys audio`의 player 상태·`AudioHardening` 행으로 확인(`sound_background_hardening`) + 면제 제거 대조군(`cmd audio set-enable-hardening enable`, `hardening_enforced_control`) — **API37은 이 VM에서 실행 불가(5절), 열림**. 에뮬레이터 결과(5절): **API35(Android 15)는 targetSdk ≥ 35면 이미 백그라운드 포커스가 거부**된다(AOSP `HardeningEnforcer`, P2 이전 targetSdk 35 대조군도 같음). 엔진은 3초 재시도 뒤 포커스 없이 재생하므로 소리는 나지만, 약 3초 늦게 시작하고 다른 미디어를 멈추거나 줄이지 못한다(M2 redroid "같은 분 2개"의 포커스 거부와 같은 원인). API36은 첫 시도에 허가, 하드닝은 기록만("would be ignored/muted", level: full → 17·target 37에서는 면제에 기댐). 후속(A5·V단계): Android 15 동작을 받아들일지, 울림 UI가 보일 때 포커스를 다시 요청할지 결정. 실제 소리는 S24+(One UI 9) V단계 |
| 6 | FGS 타입·`systemExempted`·`mediaPlayback` 조건, FSI(`canUseFullScreenIntent`) | [FGS 타입](https://developer.android.com/develop/background-work/services/fgs/service-types), [FGS 변경](https://developer.android.com/develop/background-work/services/fgs/changes), 16·17 behavior changes 4개 문서 | 영향 없음 + 시험 | 16·17 문서에 FGS 타입·FSI 변경 없음. `systemExempted` 자격(정확 알람 권한)·`mediaPlayback`의 BOOT_COMPLETED 금지(15)는 그대로이고 Boot Receiver는 예약만 함. FSI는 14의 `canUseFullScreenIntent` 진단을 이미 사용. 시험: FGS 0x400/0x402·화면 꺼짐/PIN 잠금 FSI가 API35·36에서 통과, API37 미실행(5절) |
| 7 | 정확 알람(`USE_EXACT_ALARM`/`SCHEDULE_EXACT_ALARM`) 정책 | [알람 가이드](https://developer.android.com/develop/background-work/services/alarms), [17 릴리스 노트](https://developer.android.com/about/versions/17/release-notes) | 영향 없음 | 16·17 동작 변경 없음. 17의 `setExactAndAllowWhileIdle(OnAlarmListener)` 신규 API는 프로세스 생존이 전제라 알람 시계 경로(`setAlarmClock`+PendingIntent)와 무관. Play 정책상 알람 시계 앱의 `USE_EXACT_ALARM` 사용은 그대로 해당(제출 시 재확인) |
| 8 | 로컬 네트워크 접근 권한(17 대상 시 강제) | [17 대상 #local-network-protection-permission](https://developer.android.com/about/versions/17/behavior-changes-17#local-network-protection-permission), [권한 안내](https://developer.android.com/privacy-and-security/local-network-permission), [로컬 네트워크 정의](https://developer.android.com/privacy-and-security/local-network-definition) | 영향 없음(현재) + 결정 | 앱에 HTTP 클라이언트가 아직 없음(P9). 정의상 로컬 = Wi-Fi·Ethernet 같은 broadcast 인터페이스의 RFC1918·CGNAT(100.64/10)·link-local·멀티캐스트이며 **VPN·셀룰러는 제외** → Tailscale(100.x, VPN 인터페이스) 경유 oracle-test3 접속과 공개 HTTPS(`larmu.app`)는 해당 없음. Wi-Fi LAN 개발 서버나 에뮬레이터 호스트 별칭 `10.0.2.2`(RFC1918)는 권한 없이 막힐 수 있다 → `ACCESS_LOCAL_NETWORK`는 선언하지 않고, P9/I1 개발 접속은 Tailscale 또는 HTTPS로 한다(필요하면 그때 재판정) |
| 9 | Safer Intents·intent redirection 보호(16), IntentSender BAL 강화(17 대상) | [16 대상 #safer-intents](https://developer.android.com/about/versions/16/behavior-changes-16#safer-intents), [16 전체 #intent-redirect-attacks](https://developer.android.com/about/versions/16/behavior-changes-all#intent-redirect-attacks), [17 대상 #activity-security](https://developer.android.com/about/versions/17/behavior-changes-17#activity-security) | 영향 없음 | extra에서 꺼낸 Intent를 실행하는 코드 없음. PendingIntent는 전부 명시적 + `FLAG_IMMUTABLE`. `ActivityOptions` BAL 모드 미사용. `intentMatchingFlags`는 opt-in이라 채택하지 않음(debug `EngineProbeReceiver`는 필터 없는 명시적 `-n` 브로드캐스트) |
| 10 | `elegantTextHeight` 무시 등 텍스트 레이아웃 | [16 대상 #elegant-text-height](https://developer.android.com/about/versions/16/behavior-changes-16#elegant-text-height) | 영향 없음 | 속성 미사용. 영향 문자(아랍·태국·타밀 등)는 ko/en 범위 밖. fontScale 2.0 잘림 검사는 P5 Compose UI 테스트 |
| 11 | One UI 9(S24+, Android 17) OEM 추가 제한 | — | 시험(V단계) | 이번 작업에서 실기기 미사용(지시) |
| 12 | Direct Boot(`directBootAware`, `LOCKED_BOOT_COMPLETED`, DE 저장소) | 16·17 behavior changes 4개 문서(관련 항목 없음) | 영향 없음 + 회귀 시험 | 동작 변경 없음. 엔진 컴포넌트·울림 Activity의 `directBootAware`와 DE 사본 경로는 그대로(`ManifestContractTest`). targetSdk 상향 뒤 잠금 재부팅 → 첫 해제 전 울림 → 해제 후 병합을 `direct_boot`로 회귀 시험 — **미완**: API35는 재부팅 중 VM 메모리 가드로 중단, API36은 첫 해제 전 DE 울림·잠금 위 울림 UI까지 확인 뒤 중단, API37 미실행(5절) |
| 13 | 알림 권한(`POST_NOTIFICATIONS`, 13 도입) | 16·17 behavior changes 4개 문서(관련 항목 없음) | 영향 없음 | 런타임 요청·거부 시 FGS 동작(M2 `notifications_denied` 통과)과 준비 상태 진단이 그대로. 17의 알림 관련 변경은 커스텀 뷰 크기 제한뿐(3절) |

## 3. 그 밖의 16·17 변경

| 변경 | 근거 | 판정 | 메모 |
|---|---|---|---|
| 16KB 페이지 호환 모드(16 전체) | [#16-kb-compatibility-mode](https://developer.android.com/about/versions/16/behavior-changes-all#16-kb-compatibility-mode) | 영향 없음 | APK의 유일한 네이티브 라이브러리 `libandroidx.graphics.path.so`(4 ABI): `zipalign -c -P 16` 통과, arm64·x86_64 LOAD 정렬 16384 |
| ordered broadcast 우선순위 범위(16 전체) | [#ordered-broadcast-priority](https://developer.android.com/about/versions/16/behavior-changes-all#ordered-broadcast-priority) | 영향 없음 | `priority` 미사용 |
| `announceForAccessibility` 폐기(16 전체) | [#disruptive-a11y](https://developer.android.com/about/versions/16/behavior-changes-all#disruptive-a11y) | 영향 없음 | 미사용. M4 화면은 `liveRegion`/`paneTitle` 사용 |
| 자동 테마 아이콘(16 QPR2) | [#themed-app-icons](https://developer.android.com/about/versions/16/behavior-changes-all#themed-app-icons) | 영향 없음(현재) | 런처 아이콘 작업(P5) 때 monochrome 레이어 제공 |
| `scheduleAtFixedRate` 누락 실행 1회(16 대상) | [#schedule-at-fixed-rate](https://developer.android.com/about/versions/16/behavior-changes-16#schedule-at-fixed-rate) | 영향 없음 | `ScheduledExecutorService` 미사용(Handler 지연 호출) |
| 위젯 RemoteViews 비트맵 메모리 한도(17 대상) | [#memory-limit-widget](https://developer.android.com/about/versions/17/behavior-changes-17#memory-limit-widget) | 영향 없음(현재) | 위젯 구현 시 `1.5 × 화면 폭 × 높이 × 4` 바이트 이하 |
| 커스텀 알림 뷰 크기 제한(17) | [17 릴리스 노트](https://developer.android.com/about/versions/17/release-notes) | 영향 없음 | 표준 템플릿만 사용(`RemoteViews` 없음) |
| lock-free `MessageQueue`, `static final` 반사 쓰기 금지(17 대상) | [#lock-free-messagequeue](https://developer.android.com/about/versions/17/behavior-changes-17#lock-free-messagequeue), [#static-final-fields](https://developer.android.com/about/versions/17/behavior-changes-17#static-final-fields) | 영향 없음 | 앱 코드에 반사·JNI 없음. Robolectric 시험은 `@Config(sdk=[35]/[29])` 고정 |
| ECH·CT 기본 활성(17 대상), `usesCleartextTraffic` 폐기 예정(17 전체) | [#ech-by-default](https://developer.android.com/about/versions/17/behavior-changes-17#ech-by-default), [#ct-default](https://developer.android.com/about/versions/17/behavior-changes-17#ct-default), [#uses-clear-traffic-deprecation](https://developer.android.com/about/versions/17/behavior-changes-all#uses-clear-traffic-deprecation) | 영향 없음(현재) | P9: 공개 CA(CT 기록) 인증서의 HTTPS만, 평문이 필요하면 network security config로. I1에서 실제 접속 시험 |
| 암시적 URI 권한 부여 중단(18 예고) | [#restrict-implicit-uri-grants](https://developer.android.com/about/versions/17/behavior-changes-all#restrict-implicit-uri-grants) | 영향 없음(현재) | A6 초대 공유는 텍스트, A8 내보내기 파일 공유 시 `FLAG_GRANT_READ_URI_PERMISSION` 명시 |
| 앱 메모리 한도·IME 회전·keystore 한도·교차 프로필 loopback(17 전체), SMS OTP·CP2·블루투스·건강 권한·MediaStore·`setContentCaptureEnabled` | 17 전체·대상, 16 대상 | 영향 없음 | 해당 API 미사용 |

## 4. 바뀐 파일

- 빌드: `gradle/wrapper/*`·`gradlew(.bat)`(9.3.1), `gradle/libs.versions.toml`(AGP 9.1.1), `gradle.properties`(opt-out 2개), `androidApp`·`shared`·`shared/storage`·`shared/conformance`의 `build.gradle.kts`(SDK 37).
- 앱: `AndroidManifest.xml`(`enableOnBackInvokedCallback`), `AlarmActivity.kt`(스크롤, 주석), `AlarmRingingService.kt`(USAGE_ALARM 면제 주석).
- 시험: `ManifestContractTest.kt`(뒤로 opt-in 단언), `EngineDeviceTest.kt`(계측 Back 시험 1개 추가 → 3개), `docs/spikes/scripts/p2_probe.py`(m2_probe 재사용 + 아래 케이스).
  - `sound_background_hardening`, `hardening_enforced_control`(API37+, 끝나면 `cmd audio set-enable-hardening disable`로 되돌림 — `disable`은 제한 전부 해제라 공장 기본값과 다르므로 이 케이스는 항상 마지막, 에뮬레이터는 시험 후 삭제)
  - `landscape_two_rings`(폰 가로), `landscape_two_rings_sw600`(`wm density`로 sw600dp 이상 + 가로, 끝나면 `wm density reset`)
  - `gesture_back_ringing`(제스처 내비로 바꾸고 왼쪽 가장자리 `input swipe` Back → 울림 화면·울림 유지, 끝나면 원래 내비 오버레이로 복원)

## 5. 검증

**로컬(LXC, 2026-10-23)** — 모두 실패·skip 0.

| 명령 | 결과 |
|---|---|
| `:androidApp:testDebugUnitTest :androidApp:assembleDebug` | 단위 49 통과, `checkDebugApkBoundary` 통과. `aapt`: `app.larmu.debug`, compileSdk 37, targetSdkVersion 37, minSdk 29 |
| `:androidApp:assembleDebugAndroidTest :shared:assembleDebugAndroidTest`(P2 당시 기록 — P11 뒤 `:shared:assembleAndroidDeviceTest`, 6절) | 성공(계측 APK 둘 다 targetSdk 37) |
| `:shared:jvmTest :shared:testDebugUnitTest :shared:storage:jvmTest :server:test`(P2 당시 기록 — P11 뒤 `:shared:testAndroidHostTest`, 6절) | 26 · 25 · 37 · 135 |
| `:shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false`(`--rerun`) | 26 · 135 |
| `docker build -f deploy/server.Dockerfile`(임시 태그, 확인 후 삭제) | 162초, 컨테이너 안 Gradle 9.3.1 BUILD SUCCESSFUL, `/app/lib` 85 jar(기존 `:local`과 같은 수, `kotlin-stdlib-2.2.20`), 메인 클래스 `app.larmu.server.ApplicationKt` |
| `pnpm -C web build`, `docker compose … config --quiet` | 생략(이번 변경과 무관: web·compose 파일 미변경) |

**에뮬레이터(10.0.11.3, 공식 google_apis x86_64, 2026-10-23)** — 증거 `docs/spikes/evidence/p2-emulator-api{35,36,37}-2026-10-23-*`.
APK는 master로 임시 worktree에서 빌드: `5350e19`(P11 뒤, API35 run1~3) / `fd9174b`(P5 포함, 나머지). 대조군은 같은 소스의 targetSdk 35 빌드(`*/targetsdk35/`).
redroid는 시험 중 멈췄다가 다시 띄웠고 기준 상태(Asia/Seoul·auto_time_zone=1·deviceidle 비활성·Awake·우리 패키지 0)를 확인했다. 시스템 이미지는 쓴 뒤 지웠다(36·37). 시계는 바꾸지 않았다.

| 항목 | API35 (Android 15, tzdata 2024a) | API36 (Android 16, 2025a) | API37 |
|---|---|---|---|
| `instrumented`(shared 28 · `EngineDeviceTest` 3, Back 포함) | ✅ run1, run4(`fd9174b`) | ✅ b1 | 미실행 |
| `sound_background_hardening` | ✅ run2 — 포커스 30회 거부(`AS.HardeningEnforcer` "Focus request DENIED … procState:4") 뒤 포커스 없이 재생, USAGE_ALARM 플레이어 `started`. **targetSdk 35 대조군도 같음** | ✅ b2 — 포커스 첫 시도 허가·재생. 하드닝은 기록만("focus request would be ignored"·"background playback would be muted", level: full). 대조군 같음 | 미실행 |
| `screen_off_fsi` | ✅ run1 | ✅ b3 | 미실행 |
| `lock_screen_fsi`(PIN) | ✅ run2 | ✅ b2 | 미실행 |
| `direct_boot` | ✗ 미완 — run3·run4 재부팅 중 메모리 가드 중단 | △ 부분 — b4: `LOCKED_BOOT_COMPLETED` DE 대사 → 첫 해제 전 DE 트리거 울림(75ms, FGS 0x400) → 잠금 위 울림 UI(`locked:true`)까지 확인, 7초 뒤 가드 중단. 잠금 화면 해제 행동·DE 저널·해제 후 병합은 미확인 | 미실행 |
| `landscape_two_rings` / `_sw600` | ✅ / ✅ run1 | ✅ / ✅ b3 | 미실행 |
| `gesture_back_ringing` | ✅ run1 | ✅ b3 | 미실행 |

- **메모리 가드 중단**: VM(7.2GB)에는 사용자 데스크톱 세션(ChatGPT·Claude·Chrome, 약 1.8GB RSS, 스왑 3.8GB 중 2.8~3.0GB 사용)이 있어 에뮬레이터 시작 전 가용 메모리가 4.7~5.1GB다.
  에뮬레이터(API35는 게스트 2560MB 강제, M0 기록)가 약 3.3GB를 써서(API36도 가용 저점 1.69~1.96GB로 비슷) 가용량이 하한 1.5GiB 근처에 머문다. 긴 실행(run1, 13분째 `lock_screen_fsi` 시작 시)과 게스트 재부팅(`direct_boot`)에서 가드가 중단시켰다.
  케이스를 컨테이너 여러 개로 나눠 재부팅 없는 항목은 끝냈다. `EMU_GPU=guest`도 효과가 없었다(run4). 가드는 낮추지 않았다.
- **API37 실행 불가**: 에뮬레이터가 게스트 RAM을 4096MB로 강제한다("Increasing RAM size to 4096MB", 권장 호스트 RAM 16GB). 컨테이너 상한 4GB와 VM 가용 5.2GB로는 첫 부팅 중 가드에 걸린다(b1, 2분).
- **판정 기준 변경 2건**(첫 실행 뒤, 근거 포함):
  (1) `sound_background_hardening`의 "포커스 허가"는 API37 전용으로 바꿨다. AOSP 15·16 `HardeningEnforcer.blockFocusMethod`는 `targetSdk < VANILLA_ICE_CREAM`일 때만 면제하므로 P2 이전 targetSdk 35 빌드도 거부 대상이다(대조군으로 확인). API35·36에서는 포커스 결과를 기록만 하고, 재생 여부를 판정한다.
  (2) `screen_off_fsi`의 "해제 후 잠금 유지"는 PIN 잠금일 때만 적용한다. API36 이미지는 PIN이 없어도 화면 꺼짐 때 스와이프 키가드를 띄우고, 울림 UI가 끝난 뒤 키가드가 다시 나타나지 않았다(b1 실패). 보안 잠금이 아니므로 우회할 대상이 없다. PIN 잠금은 `lock_screen_fsi`에서 API35·36 모두 해제 후에도 잠겨 있었다.
- **프로브 수정**: `pm list packages -U app.larmu.debug`가 `app.larmu.debug.test`(다른 uid)도 나열해 dumpsys 플레이어를 못 찾던 버그(run1 실패 원인 중 하나)를 정확한 패키지 매칭으로 고쳤다.
  실행 스크립트에는 `PROBE`·`EXTRA_*`(대조군)·`KEEP_SYSIMG`·`DL_TMPFS`·`EMU_GPU` 매개변수를 더했다. API37 압축 파일(2.0GiB)이 tmpfs 2g를 넘지 않게 하려는 것도 포함된다.
- **P5 추가 항목(잠금 해제 전 Compose MP 공유 문자열 읽기)**: 확인 불가 — `AlarmActivity`는 Android `R.string`만 쓴다. shared/ui 코드 `enableLarmuEdgeToEdge`는 API36 b4에서 첫 해제 전에 실행됐다(`ALARM_UI locked:true` 로그 앞).

**사용자 결정(2026-10-23)**: P2·P11은 로컬·에뮬레이터 API35/36으로 완료하고, `direct_boot`(전 API)·API37 전 항목은 실기기 V단계(S24+ Android 17·IMUZ K11 Android 15, m4-m5-plan 4.2 D11)로 옮긴다.
**사용자 결정(2026-10-23)**: Android 15+ 백그라운드 FGS 오디오 포커스 거부(targetSdk ≥ 35, 소리는 약 3초 뒤 포커스 없이 재생)는 A5에서 울림 화면이 보일 때 포커스를 다시 요청해 고친다(`AudioPolicy` 주석 정정, 코드는 A5).

**남은 것**(위 결정 전 기록): 세 API의 `direct_boot`과 API37의 모든 항목. 둘 중 하나가 필요하다.
① VM 메모리 확보(데스크톱 앱 종료 등)나 가드 조정. 단 API37은 게스트 4GB라 7.2GB VM으로는 어렵다.
② V단계 실기기(S24+ Android 17·IMUZ K11 Android 15). 재현:
```bash
VM=<ssh 래퍼> PROBE=p2_probe.py EMU_RAM_MB=2048 KEEP_SYSIMG=1 [EXTRA_APKS=<targetSdk35 APK 디렉터리> EXTRA_CASES=sound_background_hardening EXTRA_NAME=targetsdk35] \
  sh docs/spikes/scripts/m2_emulator_run.sh <api> <zip> <sha1> <out> <apk-dir> <cases>   # 36: x86_64-36_r07.zip c6bf44bd…, 37: x86_64-37.0_r08.zip a266cfbcf4d6…
```
실행 중인 runner 스크립트는 고치지 않는다(sh가 파일을 이어 읽는다). 복사본으로 실행한다.

**실기기** — 사용하지 않음(지시).

## 6. P11 — Android 빌드 플러그인 정리(2026-10-23)

[m4-m5-plan](m4-m5-plan.md) P11. P2의 임시 플래그 두 개를 없애고 KGP를 공식 호환 범위로 올렸다. 소스 코드는 바꾸지 않았다(빌드 스크립트·버전·문서만).

| 항목 | 이전 | 이후 | 근거 |
|---|---|---|---|
| KGP(Kotlin, 서버 포함) | 2.2.20 | **2.4.20** | [KGP 호환표](https://kotlinlang.org/docs/gradle-configure-project.html#apply-the-plugin)(2026-10-23 확인): 2.4.20–2.4.21 = Gradle 7.6.3–9.7.0·AGP 8.5.2–**9.3.1**, 2.4.0–2.4.10 = AGP **9.1.0**까지, 2.3.x = AGP 9.0.0까지. AGP 9.1.1·Gradle 9.3.1을 둘 다 범위에 넣는 최소 버전이 2.4.20. AGP 9.1.1 쪽 최소 KGP는 2.2.10([AGP 9.1 릴리스 노트](https://developer.android.com/build/releases/agp-9-1-0-release-notes)) |
| `:shared`·`:shared:storage`·`:shared:conformance` | `com.android.library` + `androidTarget()` | **`com.android.kotlin.multiplatform.library`** + `kotlin { android { … } }` | [KMP Android 라이브러리 플러그인](https://developer.android.com/kotlin/multiplatform/plugin)(AGP 9에서 `com.android.library`+KMP는 built-in Kotlin과 같이 못 쓴다, [built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin)). 서버 전용 빌드(`-PenableAndroid=false`, Android SDK 없음)를 위해 조건부 `apply`는 그대로 두고, DSL은 `kotlin.extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android")`로 쓴다 |
| `:shared` 테스트 | `androidUnitTest`(자동), `androidInstrumentedTest` + `instrumentedTestVariant.sourceSetTree = test`, `testOptions.targetSdk = 37` | `withHostTest {}`, `withDeviceTestBuilder { sourceSetTreeName = "test" }`(commonTest가 계측에도 들어감), `instrumentationRunner`·`targetSdk { release(37) }`는 device test 블록 | 새 플러그인은 테스트가 기본 꺼짐(opt-in). 소스셋 이름 `androidDeviceTest`/`androidHostTest`(이 모듈들에는 해당 디렉터리가 없어 옮길 파일 없음) |
| androidApp | `org.jetbrains.kotlin.android` | **AGP built-in Kotlin**(플러그인 삭제) | kapt·`android.kotlinOptions`·`kotlin.sourceSets` 미사용이라 플러그인 줄 삭제만 필요. `kotlin { jvmToolchain(17) }`, Compose 컴파일러·serialization 플러그인은 그대로 |
| `gradle.properties` | `android.builtInKotlin=false`, `android.newDsl=false` | **삭제** | AGP 9 기본값(둘 다 true)으로 돌아감 |
| 루트·카탈로그 플러그인 | `kotlin-android`, `android-library` | 삭제, `android-kotlin-multiplatform-library` 추가 | 더 쓰는 곳 없음 |
| Compose MP(Gradle 플러그인) | 1.9.1 | **1.9.3** | Compose MP는 Kotlin 최소 2.1.0만 요구하고 Compose 컴파일러는 KGP와 같은 버전([Compose MP 호환](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html)). Gradle 플러그인의 **AGP 9.0 지원은 1.9.3에 명시**([CHANGELOG 1.9.3](https://github.com/JetBrains/compose-multiplatform/blob/master/CHANGELOG.md), PR #5391) → 1.9 계열 최소. 앱이 쓰는 `compose.material3`는 1.9.1·1.9.3 모두 `org.jetbrains.compose.material3:material3:1.9.0`이라 APK의 Compose 라이브러리는 같다(runtime·ui·foundation 1.9.3, material3 1.4.0). **확인 필요(낮음)**: 1.9.3 × AGP 9.1.1 × KGP 2.4.20 조합을 명시한 공식 문서는 없다(1.9.3은 "AGP 9.0.0 지원", 호환 페이지는 최소 Kotlin과 "최신 Compose MP는 최신 Kotlin과 호환"만). 이 저장소가 쓰는 범위(앱의 `compose.material3` 접근자, Compose 컴파일러는 KGP 2.4.20 플러그인)에서 빌드·단위 테스트 통과만 확인했다 → P5에서 Compose MP를 올릴 때 다시 판정 |
| SQLDelight | 2.1.0 | **2.3.2** | **AGP 9 new DSL 완전 호환(#6140)·built-in Kotlin 호환 수정(#6139)이 2.3.2**([CHANGELOG](https://github.com/sqldelight/sqldelight/blob/master/CHANGELOG.md); 2.2.0·2.3.0·2.3.1은 실패 릴리스). android-driver minSdk 23(앱 29). 생성 코드 차이 1건: `IS NOT NULL` 조건 열을 non-null로 추론 → `LocalLedger.kt` `selectRevocationErrors`의 `last_error!!`가 "불필요한 `!!`" 경고(동작 같음, 코드 미변경). **런타임 변경(리뷰 지적, 2026-10-23 확인)**: android-driver가 끌어오는 `androidx.sqlite`·`sqlite-framework`가 **2.5.1 → 2.6.2**(APK `META-INF` 버전 파일로 확인). 2.6.2의 `androidx.sqlite.driver` 패키지는 `AndroidSQLiteStatement`가 빠지고 `SupportSQLite{Driver,Connection,Statement}`가 들어왔다. SQLDelight `AndroidSqliteDriver` 자체는 2.1.0·2.3.2 모두 `SupportSQLiteOpenHelper` + `FrameworkSQLiteOpenHelperFactory`(→ `FrameworkSQLite*`) 구조로 같다(클래스 javap 비교). WorkManager의 Room 2.6.1도 같은 androidx.sqlite 2.6.2 위에서 돈다. **로컬 테스트의 SQLDelight는 JDBC(`sqlite-driver`)라 ART의 android-driver·androidx.sqlite 2.6.2 경로는 미검증**(Robolectric의 WorkManager 시험은 JVM이라 ART 증거가 아님) → 아래 완료 조건 |
| Ktor 3.3.0 / Exposed 0.61.0 / serialization 1.9.0 / coroutines 1.10.2 / datetime 0.6.2 / activity / WorkManager / Robolectric | — | **변경 없음** | Kotlin 2.4 컴파일러가 이전 라이브러리를 그대로 읽고 테스트 통과. 서버 runtime은 `kotlin-stdlib-2.4.20`. `kotlin-reflect`는 Ktor 3.3.0이 2.2.10을 가져오는데(2.2.10도 2.4 메타데이터를 읽는 것은 따로 확인), **리뷰 반영으로 서버에 `constraints { implementation(libs.kotlin.reflect) }`(카탈로그 `kotlin-reflect`, version.ref `kotlin`)를 두어 2.4.20으로 맞췄다** |

**태스크 이름 변경**(AGENTS.md·README(지금 worklog.md) 빌드 명령·CI 갱신)

| 용도 | 이전 | 이후 |
|---|---|---|
| shared Android 단위(호스트 JVM) | `:shared:testDebugUnitTest` | **`:shared:testAndroidHostTest`** |
| shared 계측 APK | `:shared:assembleDebugAndroidTest` → `…/apk/androidTest/debug/shared-debug-androidTest.apk` | **`:shared:assembleAndroidDeviceTest`** → `shared/build/outputs/apk/androidTest/shared-androidTest.apk` |
| androidApp | `testDebugUnitTest`·`assembleDebug`·`checkDebugApkBoundary`·`assembleDebugAndroidTest` | 변경 없음 |

계측 APK 패키지(`app.larmu.shared.test`, `app.larmu.debug.test`)와 러너(`androidx.test.runner.AndroidJUnitRunner`)는 같아서 `p2_probe.py`/`m2_probe.py`는 그대로 쓴다(`/tmp/p2-apk/shared-test.apk`만 위 새 경로에서 복사).

**경고**: P2의 `LibraryExtension` 경고 3건·KGP `archives` 구성 경고·두 플래그 경고는 `--warning-mode=all`에서 0건.
남은 것은 Kotlin 컴파일러 경고 7건(불필요한 `!!`·캐스트, 미사용 식: storage 1·storage 테스트 2·서버 테스트 4, 그중 storage 1건은 위 SQLDelight 추론 변화)과 기존 Android API deprecation 경고뿐이다. 동작과 무관하고, s1c 병합을 쉽게 하려고 소스를 고치지 않았다.

**검증(로컬 LXC, 2026-10-23)** — 모두 실패·skip 0. 두 플래그 없이 실행.

| 명령 | 결과 |
|---|---|
| `:shared:jvmTest :shared:testAndroidHostTest :shared:storage:jvmTest :server:test`(테스트마다 `--rerun`, `--warning-mode=all`) | 26 · 25 · 37 · 135 — P2와 같다 |
| conformance(위 실행의 테스트 출력) | shared JVM·Android host·서버 JVM 모두 **17 suite·453 cases·1,612 checks·실패 0**, suite별 cases/checks도 세 대상이 같다(P11 전 기준선과 같음) |
| `:shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false`(`--rerun`) | 26 · 135 |
| `:androidApp:testDebugUnitTest :androidApp:assembleDebug` | 단위 49, `checkDebugApkBoundary` 통과. `aapt`: `app.larmu.debug`, compileSdk 37, targetSdk 37, minSdk 29 |
| `:androidApp:assembleDebugAndroidTest :shared:assembleAndroidDeviceTest` | 성공. 둘 다 targetSdk 37·minSdk 29·`AndroidJUnitRunner`, shared 계측 APK에 commonTest 6클래스(`ConformanceTest` 포함)와 fixture 포함. **기기 실행은 안 함**(P2 회귀와 함께 대기) |
| 경계 검사 변조 시험 | androidApp에 `implementation(project(":shared:conformance"))` → `checkDebugApkBoundary` **실패**(`test-only conformance runner packaged`), 서버에 같은 줄 → `BoundaryTest.runtimeClasspathHasNoTestOrClientModules` **실패**(`[conformance-jvm.jar]`). 둘 다 되돌린 뒤 위 통과 결과를 얻음 |
| `docker build -f deploy/server.Dockerfile -t lets-alarm-server:p11tmp .` | 167초, 컨테이너 안 Gradle BUILD SUCCESSFUL, `/app/lib` 85 jar — 기존 `:local`과 차이는 `kotlin-stdlib-2.2.20` → `2.4.20` 한 줄, 메인 클래스 `app.larmu.server.ApplicationKt`. 임시 태그 삭제 |
| 리뷰 반영 후(`kotlin-reflect` constraint): `:shared:jvmTest :server:test -PenableAndroid=false -PenableIos=false`(`--rerun`) | 26 · 135, conformance 17·453·1,612. `dependencyInsight`: `kotlin-reflect:2.4.20`(By constraint; Ktor 2.2.10·Exposed 2.0.0 요청을 올림), installDist lib 85 jar |
| 리뷰 반영 후 `docker build`(임시 태그 `p11tmp`) | 164초 성공, `/app/lib` 85 jar — `:local`과 차이는 `kotlin-reflect-2.2.10`·`kotlin-stdlib-2.2.20` → 둘 다 `2.4.20`, 메인 클래스 같음. 임시 태그 삭제 |
| `pnpm -C web build`, `docker compose … config --quiet` | 통과(이번 변경과 무관, AGENTS.md 검증 전체로 실행) |

iOS(`-PenableIos=true`)는 Mac 전용이라 실행하지 않았다(KMP iOS 타깃 선언은 바꾸지 않음).

**CI**: `ci.yaml`의 SDK 설치 줄을 `platforms;android-37.0`·`build-tools;36.0.0`(AGP 9.1.1 기본 build-tools)으로 바꿨다(P2 이후 35로 남아 있었음, 리뷰 지적).
원격 저장소·push가 없어 **원격 CI는 실행하지 않았다**. 로컬 빌드는 같은 SDK 패키지(`platforms/android-37.0`, `build-tools/36.0.0`)를 쓴다.

**P11 완료 조건(Review alt2 조건부 승인, 2026-10-23)**: 위 로컬 검증 + P2 에뮬레이터 회귀(5절, API 35·36·37)의 **`instrumented`(`EngineDeviceTest`와 shared 계측 APK)·`direct_boot` 통과**.
P11 뒤에 빌드한 APK(새 플러그인의 shared 계측 APK, SQLDelight android-driver 2.3.2·androidx.sqlite 2.6.2)로 실행해 ART의 저장소·DE 경로를 확인한다. 그 전까지 P11은 **로컬 완료·기기 검증 대기**다.
**P11 기기 검증 결과(2026-10-23, 5절)**: P11 뒤 빌드의 `instrumented`는 API35(run1·run4)·API36(b1)에서 통과했다(shared 계측 APK 28·`EngineDeviceTest` 3, ART에서 SQLDelight android-driver 2.3.2). `direct_boot`은 미완이다. API35는 재부팅 중 VM 메모리 가드로 중단됐고, API36은 첫 해제 전 DE 대사·울림까지 확인한 뒤 중단됐으며, API37은 이 VM에서 실행할 수 없다. 따라서 **완료 조건 미충족**이다.

**바뀐 파일**: `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `shared`·`shared/storage`·`shared/conformance`·`androidApp`·`server`(리뷰 반영, reflect constraint)의 `build.gradle.kts`, `.github/workflows/ci.yaml`, `AGENTS.md`, README(지금 worklog.md)(빌드 명령·결정 기록), 이 문서, m4-m5-plan P11 상태.
