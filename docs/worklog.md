# Larmu 작업 기록

작업 기록, 시간순, 결정의 현재 상태는 [docs/adr](adr/README.md). (2026-12-14까지 README.md 본문이던 것을 순서·날짜 그대로 옮겼고 링크만 이 폴더 기준으로 고쳤다.)

앱 이름 Larmu(영문 표기만, 2026-10-21 확정 · 이전 작업명 Let’s alarm). 패키지 `app.larmu`(2026-10-22 rename, 아래 "Larmu rename" 절).

기준 [PRD-SRS 개정 7](PRD-SRS.md). Android + 웹(관리 + 탭이 열려 있을 때만 울리는 보조 알람) MVP, 공통 도메인 shared,
Compose Multiplatform, SQLDelight, 단일 Ktor JVM+Exposed/Flyway/PostgreSQL.
로컬 커밋은 작업 단위로 하고 원격 추가·push는 하지 않는다(2026-10-22 사용자 지시). 기존 프로젝트(teamproject1) 코드는 복사하지 않았다.
oracle-test3(100.89.229.73)는 기존 서비스와 공용 VM이며 우리 앱(`~/letsalarm`, Compose 프로젝트 `letsalarm`)만
배포/변경한다. 기존 컨테이너·포트·방화벽·호스트 패키지 변경과 전역 prune은 하지 않고, sudo·파괴적 작업은 사용자 승인 후에만 한다.

## 구조

- shared: UI/OS 비의존 domain(고정 IANA 계획 seam, 울림/복구 계약 `RingingContract`/`RecoveryPolicy`), commonTest
- shared/fixtures: 모든 플랫폼 공통 JSON 입력 원본(DST gap/overlap·30/45분 오프셋·대사 결정·escaping)
- shared/storage: SQLDelight 로컬 원장(클라이언트 전용, 서버 미의존)
- shared/client: Android·Desktop API 클라이언트(P9, ktor-client + shared, 원장은 `OutboxStore` 포트 뒤로, 서버 미의존)
- androidApp: M2 알람 엔진(`engine/`: 예약·울림 FGS·AlarmActivity·Direct Boot·복구·WorkManager, 아래 M2 절), 최소 Compose UI,
  API 레벨별 FGS/권한 정책(`RingingPolicy`, `RingingCapabilities`), debug 전용 엔진 프로브(`src/debug/.../probe`)·M0 스파이크와
  권한 회수 실험용 flavor 오버레이(`src/scheduleExact`)
- server: M3 단일 Ktor JVM — `/api/v1` 제품 API·인가/동의·원자 스누즈 카운트·SSE, outbox 전달 워커(NOTIFY+SKIP LOCKED/lease→FCM),
  housekeeping(보존·권리 작업·철회 원장), Exposed/Flyway(V2), Firebase Admin(인증/FCM, 키 있을 때만), Testcontainers 통합 테스트
- web: React/TypeScript/Vite 관리 페이지 — 테마·i18n·라우터·레이아웃·공용 컴포넌트(P6), API 클라이언트 `src/api`(P9), 화면은 W 작업에서(API base `/api/v1`). PRD 개정 7로 M5에서 탭이 열려 있을 때만 울리는 보조 알람과 본인 SELF 해제·스누즈를 더한다(그룹 제어 없음)
- shared/engine(M10): 울림 엔진·서버 계약·계정 핵심·메시지 처리와 동기화(Android·Desktop 공용, 아래 M10 절)
- shared/appcore(M10): 엔진 상태 → 공통 화면 모델, 서버·엔진 기반 포트(Android·Desktop 공용)
- desktopApp(M10): Linux Compose Desktop 앱(최선 노력 울림, deb·rpm과 apt·dnf 저장소, AppImage 보조)
- deploy: 로컬 Compose, oracle-test3 런타임 Compose, Caddy, Dockerfile, 백업/런북
- docs/spikes: redroid 스파이크 체크리스트·증거·프로브 스크립트

## 빌드/실행

JDK17, Android SDK35/build-tools35, Node22+ 및 pnpm10.11.0, Docker가 필요하다.
pnpm은 `~/.local/bin/pnpm`(필요 시 `export PATH="$HOME/.local/bin:$PATH"`). `ANDROID_HOME` 또는 local.properties의 sdk.dir.
메모리 때문에 빌드/테스트는 한 번에 하나씩 순차 실행한다.

```bash
./gradlew :shared:jvmTest :shared:testAndroidHostTest :shared:storage:jvmTest :shared:client:jvmTest :server:test
./gradlew :androidApp:testDebugUnitTest :androidApp:assembleDebug
# 단말 계측(에뮬레이터/redroid): :shared:assembleAndroidDeviceTest(commonTest+fixture), :androidApp:assembleDebugAndroidTest
pnpm -C web install --frozen-lockfile && pnpm -C web build && pnpm -C web test
pnpm -C web test:contract   # :server:test(WebContractTest)가 쓴 골든 기준, 골든이 소스보다 오래되면 실패 → 그 테스트를 --rerun
docker compose --env-file deploy/.env.example -f deploy/compose.yaml config --quiet
docker build -f deploy/server.Dockerfile -t lets-alarm-server:local .
# 서버만: -PenableAndroid=false -PenableIos=false, iOS는 Mac에서 -PenableIos=true
# 권한 회수 스파이크 APK: -PspikeSchedulePermission=true :androidApp:assembleDebug
```

서버 로컬 실행은 JDBC_URL/DB_USER/DB_PASSWORD(+선택 APP_MASTER_KEY, AUTH_VERIFIER, PUSH_SENDER)를 외부 환경으로 준 뒤
`./gradlew -PenableAndroid=false :server:run`. `/api/health`는 프로세스 health, `/api/health/ready`는 DB+LISTEN. 제품 API는 `/api/v1/...`,
Caddy는 `/api` prefix를 보존한다. 배포/백업/롤백은 [deploy/README.md](../deploy/README.md), 검증 기록은 [docs/m0-verification.md](m0-verification.md).
**배포 전제(W13·W6)**: 배포 `.env`에 `LARMU_FIREBASE_AUTH_DOMAIN`(웹 빌드의 `VITE_FIREBASE_AUTH_DOMAIN`과 같은 Firebase auth 도메인)이 있어야 한다 —
Caddy CSP의 `frame-src`라 없으면 웹 Google 로그인이 막히므로 compose가 필수값으로 요구한다(`deploy/.env.example`, deploy/README).
**약관과 개인정보처리방침(정식본, 2026-12-03)**: `/privacy`, `/terms`(ko 원본, en 동등 번역)의 본문은 `docs/legal/*.md`가 원본이자 게시본이다(`web/scripts/legal.mjs`가 빌드 때 그린다, 각주의 근거는 게시하지 않음). **법률 자문을 거친 문서가 아니다**(PRD 5.3, [docs/legal/README.md](legal/README.md)). 운영자는 “Larmu”, 문의는 `web/src/operator.json`의 이메일이다(사용자가 공개 게시를 지시함). 보호책임자는 김준형(사용자 결정 2026-12-03). 시행일은 문서마다 `docs/legal/effective.json`(`terms`, `privacy`) 한 곳에 그 판을 내보내는 배포 직전 쓴다(약관 0.2.3 배포일 2026-12-04, 방침은 개정 B를 넣은 판이라 다음 웹 배포일). 비어 있거나 15절이나 부칙의 이전 버전보다 늦지 않으면 배포 빌드(`pnpm -C web build:release`, `LARMU_RELEASE=1`)가 실패한다. 앱은 설정과 계정으로 시작 버튼 아래에서 같은 페이지를 연다(ko는 `/privacy/`, 그 밖은 `/en/…`). 결정 목록은 docs/legal/README.md.
`LARMU_FIREBASE_AUTH_UPSTREAM`(Firebase Hosting 호스트, `/__/auth` 프록시 대상)도 필수값이다. 로그인은 “Google로 계속하기”를 누르면 페이지 전체가 Google로 갔다가 돌아오는 리디렉션이다(운영 2026-12-02~). 브랜치 `web-fedcm`(배포 전)부터는 같은 버튼이 먼저 브라우저의 Google 계정 선택 창(FedCM, Chromium 131+)을 열고, 창이 없거나 닫으면 리디렉션으로 간다. 랜딩 히어로 왼쪽의 Google 로그인 버튼(GIS 개인화 버튼)은 빌드 플래그 `VITE_LANDING_GIS=1`일 때만 들어간다. 켜면 첫 페이지를 열기만 해도 Google에 접속 정보가 가므로 개인정보처리방침이 그것을 적은 뒤에만 켠다. 방침 개정 B를 공지 없이 넣었고(브랜치 `legal-b`, 사용자 결정 2026-12-09, docs/legal/README.md “개정 B”), 그 판을 내보내는 웹 배포부터 배포 빌드가 켠다. 방침 시행일은 그 배포일로, 배포 직전 `docs/legal/effective.json`의 `privacy`와 `PolicyVersions.PRIVACY`를 바꾼다(deploy/README “웹 배포 절차”). 둘 다 웹 빌드에 `VITE_GOOGLE_CLIENT_ID`(Web OAuth 클라이언트 ID)가 있어야 켜진다(deploy/README “로그인 방식 2”). 선택 창이 로그인에 쓰이지 못하면(닫음과 고장은 브라우저가 구별해 주지 않는다) 같은 누름에서 리디렉션하고 7일 동안 선택 창을 쉰다. auth 도메인이 다른 호스트면 팝업을 쓰고, 다시 로그인·재확인은 팝업이다(deploy/README “로그인 방식”). auth 도메인을 `larmu.app`으로 옮기는 순서는 deploy/README “Google 로그인 도메인”에 있다.
웹 브라우저 테스트: `larmu-heavy pnpm -C web test:e2e`(시스템 Chrome, mock API; `LARMU_CADDY=<caddy 2.10.0>`이면 배포 Caddyfile 헤더도). `LARMU_E2E_GPU=1`이면 headless Chrome이 SwiftShader 대신 ANGLE/Vulkan으로 GPU를 써서 그린다(선택, 이 LXC의 Radeon 780M에서 오류 0·속도 차이 없어 기본은 꺼짐).

### 릴리스 APK(직접 전달, 2026-12-01 A안)

```bash
ANDROID_HOME=$HOME/android-sdk larmu-heavy ./gradlew :androidApp:assembleRelease --max-workers=2
# → androidApp/build/outputs/apk/release/androidApp-release.apk (키가 없으면 androidApp-release-unsigned.apk)
apksigner verify --print-certs androidApp/build/outputs/apk/release/androidApp-release.apk   # SHA-256 31:29:69:DD:…:9C:01
```

- 서명 키는 저장소 밖에 둔다. `-PlarmuKeystore=<경로>`(기본 `~/.larmu-secrets/keystore.properties`, 키 `storeFile`·`storePassword`·`keyAlias`·`keyPassword`, 상대 `storeFile`은 그 파일 기준). 파일이 없으면 경고를 내고 서명 없이 빌드한다. `*.jks`·`*.keystore`·`keystore.properties`는 gitignore.
- Google 로그인·FCM은 `androidApp/src/release/google-services.json`(gitignore, `app.larmu` 항목)이 있어야 들어간다. 없으면 `larmu: no app.larmu entry in src/release/google-services.json` 경고와 함께 로그인 없는 APK가 된다. 파일을 넣고 다시 빌드한 뒤 이 경고가 사라졌는지 본다.
- R8(축소·난독화)은 꺼 두었다. Firebase·ktor·kotlinx.serialization·SQLDelight·Compose 리소스의 keep 규칙을 아직 검증하지 않아서다. 시험한 APK와 같은 코드로 나가야 한다. `debuggable=false`, versionCode 7 / 0.2.3(릴리스마다 versionCode를 1씩 올린다. 0.1.0은 3, 0.2.0은 4, 0.2.1은 5, 0.2.2는 6).
- App Links: `web/public/.well-known/assetlinks.json`에 `app.larmu`(릴리스 키)와 `app.larmu.debug`(이 LXC의 debug 키)의 SHA-256을 둔다. 키를 바꾸면 이 파일도 바꾼다. 매니페스트의 자동 확인 경로는 `/invite`(초대 링크)와 `/pair`(PC 로그인 QR을 시스템 카메라로 읽었을 때) 둘이다. 둘 다 같은 호스트라 `assetlinks.json` 하나로 확인된다. 웹 배포본을 옮길 때 `dist/.well-known`(점 디렉터리)이 빠지지 않게 디렉터리째 tar로 옮긴다.

## 결정/한계

- 브랜드 심볼은 Gemini 시안의 **새벽 자명종**으로 적용했다. 앱은 새벽 그라데이션과 밝은 자명종, 웹은 잉크색 자명종과 복숭아색 해를 사용한다.
  Android는 minSdk 29에 맞춰 적응형 런처 아이콘을 제공하고, API 33 이상에서는 시스템 테마 아이콘 레이어도 제공한다.
  웹은 SVG·32px PNG 파비콘과 180px Apple Touch 아이콘을 제공한다. [적용 비교](../design/icon/applied/README.md).
- 패키지 `app.larmu`(debug `app.larmu.debug`, M0~M3는 `dev.letsalarm.android`), minSdk29, compile/targetSdk35는 M0 빌드 기준(제출 시 재확정).
  USE_EXACT_ALARM(API33+)·SCHEDULE_EXACT_ALARM(maxSdk32).
- FGS 타입(PRD 5.2/6.3.4): API34+ 진동 전용 systemExempted, 실제 오디오는 systemExempted|mediaPlayback.
  API29~33은 systemExempted를 전달하지 않는다(진동 NONE, 소리 mediaPlayback). **정확 알람 권한이 없으면 모든 모드에서 FGS를
  시작하지 않고 "제한" 알림으로 기록한다**(redroid: inexact 알람에서 mediaPlayback도 백그라운드 시작 거부, systemExempted는 SecurityException).
  무음 오디오 루프로 우회하지 않는다. 근거·증거는 [스파이크 문서](spikes/m0-android-alarm-spike.md).
- **울림 방식 "소리만"(2026-10-24 사용자 결정, PRD 6.3.4에 없던 모드)**: 기기별 선택이 소리+진동·소리만·진동만 셋이 됐다(시안 `sound.both`·`sound.sound`·`sound.vibrate` 그대로).
  - 값: 엔진 `RingingMode`/원장 `RingingModeSetting`의 `SOUND`(소리+진동, v3 이름 유지)·`SOUND_ONLY`(새 값)·`VIBRATE_ONLY`. 이름은 원장 행·DE 사본(`engine-direct-boot.json`)·
    울림 intent에 그대로 저장되므로 `SOUND`를 바꾸지 않았다. 업데이트 전 행·DE 사본은 다시 쓰지 않아도 같은 뜻으로 읽힌다. 공용 UI는 `RingStyle.SOUND_AND_VIBRATION`·
    `SOUND_ONLY`·`VIBRATION`이고(엔진 `SOUND`와 헷갈리지 않게 리뷰 L1로 이름을 맞춤), 둘 사이는 전수 `when`인 `RingingMode.style()`·`RingStyle.mode()`로만 바꾼다.
  - 기기 로컬 값이라 서버 DB·DTO·REST 응답·웹·fixture에는 없다(PRD 3.1 기기별 소리/진동, `device_alarm_setting`은 서버로 보내지 않음). 그래서 REST 응답 enum 호환
    규칙과 무관하고 Flyway 변경도 없다. 로컬 저장소는 v7(`6.sqm`): SQLite가 CHECK를 그 자리에서 못 바꾸므로 `device_alarm_setting`을 이름 변경→새 DDL→행 그대로 복사→삭제.
  - 엔진: 소리만은 소리+진동과 같은 오디오 경로(USAGE_ALARM 스트림·포커스 재시도·무음/진동 모드에서도 같음)와 같은 FGS 타입(API34+ systemExempted|mediaPlayback,
    API29~33 mediaPlayback)이고, 소리가 들리는 동안 진동기를 부르지 않는다. 울림 채널은 원래 무음·진동 없음이라 그대로다. 동시에 여러 회차가 울리면 출력은 합집합(소리는
    소리 있는 회차가, 진동은 진동 있는 회차가 남아 있는 동안).
  - **소리만인데 들리지 않으면 진동으로 대신한다**(ringmode 리뷰 M1, 오케스트레이터 결정 2026-10-24 — 처음의 "대신하지 않음"을 바꿈, `AudioPolicy.haptics`):
    통화 중(통화에 소리를 넣지 않으므로 짧은 패턴 0.2초/2초), 알람 음량 0, 소리 원본이 모두 실패(`AUDIO_FAILED`)했거나 포커스 재시도가 끝난 뒤에도 재생되지 않을 때는
    알람 진동 패턴. 소리가 다시 들리면(통화 종료 뒤 재생, 음량 올림 — 2초마다 다시 봄) 진동을 멈춘다. 첫 포커스 재시도(최대 3초) 동안은 대신하지 않는다. 바뀔 때마다
    `SOUND_ONLY_VIBRATION`으로 기록한다. 편집기에서 소리만을 고른 채 알람 음량이 0이면 "알람 음량이 0이에요. 소리가 들리지 않는 동안 진동으로 알려요."를 붙인다
    (`edit.soundOnlyMuted*`, 앱이 앞에 올 때 다시 읽음). 방해 금지가 알람을 막는 경우는 대신하지 않고 준비 상태(DND)로 안내한다(AOSP `ZenModeHelper`가 막은 용도의 소리와 진동을 함께 제한해 대신할 수 없음, 오케스트레이터 확인 2026-10-24, 실기기 확인은 m4-m5-plan 4.2 D12).
  - 정확 권한이 없는(또는 FGS가 거부된) 제한 모드 알림은 **울림 방식마다 다른 채널**이다(2026-12-02 S24+ 보고 "울림 방식 진동인데 소리와 진동이 같이 남" 뒤, 이전의 "모드와 관계없이 1회성 소리+진동"을 바꿈): 소리+진동 `alarm_limited_v1`(기존 채널 그대로), 소리만 `alarm_limited_sound_v1`(진동 없음), 진동만 `alarm_limited_vibrate_v1`(소리 없음). 채널의 소리·진동은 알림마다 바꿀 수 없고 만든 뒤에는 앱이 바꾸지 못해 모드마다 채널을 만든다(`RingingNotifications.limitedChannel`). 실제 소리·무진동·대신 진동 확인은 실기기 단계에서 한다.
  - **저장 결과의 1분 시험 울림은 그 알람의 울림 방식대로 울린다**(같은 보고): 이전에는 결과 화면의 시험도 준비 상태의 시험처럼 늘 소리+진동이어서, 진동으로 저장한 뒤 시험하면 소리가 났다. 이제 `EnginePort.startTestRing(alarmId)`가 이 기기에서 그 알람을 울리는 방식(개인·그룹)으로 시험 알람을 만들고, 준비 상태의 시험은 그대로 소리+진동이다. 진동만 시험은 들을 소리가 없으므로 "실제로 소리가 들렸나요?"를 묻지 않고 답 없음으로 닫으며(10분 무응답 안내는 그대로, 기록에 줄 없음), 울림 화면에서 끝내도 앱을 열지 않고 원래 있던 곳으로 돌아간다(토스트만). 진동만 제한 채널도 소리는 없지만 `USAGE_ALARM` 속성을 둔다 — 속성이 없으면 그 진동이 알림 용도로 취급돼 '알림 진동 끔'·알람만 허용하는 방해 금지에서 억눌린다.
  - **울림 화면이 앞에 있는 동안 울림 알림은 헤드업을 띄우지 않는다**(DI-01, 2026-12-02 S24+ 실기기 "헤드업이 울림 화면의 이름·시각을 가림"): 같은 FGS 알림(id 1001)을 `alarm_ringing_shown_v1`(중요도 DEFAULT, 소리·진동 없음) 채널로 다시 게시한다. HIGH 미만이면 SystemUI가 헤드업도 전체 화면 인텐트도 띄우지 않고, 이미 떠 있는 헤드업은 그 갱신에 내려간다(AOSP `HeadsUpCoordinator.onEntryUpdated`·`PeekNotImportantSuppressor`). 알림 창에는 그대로 있다. 화면이 앞을 떠나면(홈, 화면 꺼짐 — 회전 같은 재생성은 제외) `alarm_ringing_v1`로 되돌려 다시 헤드업한다(only-alert-once 없음). 앱 안에서 시작한 울림(`RingingEntry`가 울림 화면을 여는 중)은 첫 게시부터 조용하고, 3초 안에 화면이 오지 않으면 되돌린다(`RingScreenPresence`). 전체 화면 인텐트는 첫 게시 때만 발동하므로(AOSP `onEntryAdded`) 잠금 화면에서 울림 화면이 뜨는 경로는 그대로다. 바뀔 때마다 `RING_NOTICE`, `RING_OUTPUTS`에 `screenShown`·`haptics`를 남긴다. 채널 중요도는 만든 뒤 앱이 바꿀 수 없어 채널을 하나 더 둔다.
  - **알림 버튼은 울림 화면과 같은 말과 같은 행동이다**(DI-02): `끄기`·`N분 뒤 다시`(en `Stop`·`Again in N min`, 계약 `app.ring.stop`·`app.ring.again`과 같은 문구를 엔진 `res/values*`에 둔다). 1분 시험 울림은 화면에 스누즈가 없으므로 알림에도 없다(제한 모드 알림도 같음).
  - **전원 버튼으로 화면이 꺼져도 진동은 계속된다**(DI-09, S24+ Android 17에서 `cancelled_by_screen_off`로 진동만 끊기고 소리는 계속): 시스템은 사용자가 화면을 끌 때 앱의 진동을 용도와 관계없이 취소한다(USAGE_ALARM 포함, 시스템의 터치류만 예외, 공개 API로 피할 방법 없음 — AOSP `VibrationSettings.shouldCancelVibrationOnScreenOff`, `FLAG_BYPASS_INTERRUPTION_POLICY`는 방해 금지용). Android 13+는 화면이 꺼진 뒤 시작한 진동을 살려 두고 10~12L은 SCREEN_OFF를 받는 순간 돌던 진동을 끊으므로, 울림 FGS가 SCREEN_OFF를 받고 400ms 뒤 같은 파형을 다시 건다(`VIBRATION_RESTARTED`). 진동만·소리+진동·소리만의 대신 진동 모두 같다. 실제 진동이 이어지는지는 실기기로 확인한다(redroid는 진동기가 없어 요청까지만 확인).
  - **한계(다운그레이드, 리뷰 L2)**: 업그레이드 방향만 안전하다. 이전 앱으로 내려가면 원장 v7→v6은 SQLiteOpenHelper 기본 onDowngrade가 실패하고, DE 사본의 `"SOUND_ONLY"`는
    이전 앱이 스냅숏 전체를 읽지 못하며(SerializationException), 울림 intent의 `valueOf`는 예외를 낸다. 출시 전이라 기록만 하고, 출시 뒤 값을 더할 때는 모르는 값을 `SOUND`로 읽는 대비를 검토한다.
- API35 백그라운드 알람 직후 오디오 포커스 요청이 일시 실패하므로 진동을 먼저 시작하고 포커스를 짧게 재시도한다(M2 확정).
- 지연 복구: 최초 시각+10분 이내 미처리 회차는 1회 지연 울림, 이후 MISSED, +60분부터 EXPIRED(회차 종료·재울림 없음, shared `RecoveryPolicy`).
  복구 Receiver는 예약만 하고 실제 FGS는 알람 트리거에서 시작한다. AlarmManager 최소 5초 futurity로 지연 울림은 약 5초 뒤 발생한다.
- **M0는 2026-10-15 사용자 결정으로 완료 처리**했다(redroid 스파이크·로컬/배포 검증). 실기기/에뮬레이터 항목
  (Direct Boot·잠금화면·API29~35·실제 소리/진동·OEM)은 M2 완료 조건으로 옮겼다(PRD 10절, 문서와 다른 결정).
  redroid는 상태/프로토콜 회귀용이며 호스트 커널 시계를 공유해 수동 시각 변경(TIME_SET) 시험을 하지 않았다.
  공식 에뮬레이터 컨테이너 사전 증거는 [m0-emulator-container.md](spikes/m0-emulator-container.md).
- 계획/ID·reducer·프로토콜·로컬 원장은 M1(아래 절). 실제 예약/울림/DE/스누즈 엔진은 M2, outbox claim/NOTIFY/delivery는 M3.
- 서버는 shared JVM domain만 사용, SQLDelight/Compose/Android/Firebase 클래스 부재를 테스트로 고정한다.
- 배포 이미지/base는 amd64/arm64 manifest digest 고정. 운영은 Tailscale 내부 HTTP, Caddy만 Tailscale IP:80 publish.
  같은 VM 일일 논리 백업만 있으며 OCI Object Storage PITR/SOPS+age bootstrap/외부 철회 원장은 후속 gate.
- 기본 UI 문자열은 en(`values/`), 한국어는 `values-ko/`(PRD ko/en fallback).
- **2026-10-22 사용자 결정(M4 API 공백 D1~D9·로드맵) → [PRD 개정 6](PRD-SRS.md)**. 근거·서버 항목은 [m4-api-gap 2.2](m4-api-gap.md), 작업 반영은 [m4-m5-plan](m4-m5-plan.md) 5.2, 화면은 [design/final](../design/final/README.md).
  - D1 그룹 소유권 **자동 승계**: Owner가 나가거나 계정을 삭제하면 Admin 가입 순 → Member 가입 순(계정 삭제 진행 중·최근 접속 30일 이상 제외, 30일은 제안값), 대상이 없으면 보관.
    새 Owner에게 알림 + 바로 다른 멤버에게 넘기기. Owner의 직접 넘기기는 고른 멤버에게 즉시(이전 Owner는 Admin). 계정 삭제 흐름에서 그룹마다 승계자를 고를 수 있고 고르지 않으면 자동 규칙.
    사전 동의 스위치·요청-수락·대기 상태는 없다. PRD FR-006의 “동의받은 소유권 이전”을 이 모델(거절 대신 즉시 다시 넘기기 권리)로 바꿨다. 서버는 m4-api-gap G9(교체)·G9b.
  - D2 그룹 색 0~5 서버 저장 · D3 그룹별 표시 이름 없음(그룹 만들기·초대 수락 칸은 계정 표시 이름 편집 + “모든 그룹에 같은 이름”) · D4 비공개 참여자 행은 서버가 보내지 않고 `hiddenCount`만 ·
    D5 409 비교 화면에 “누가 바꿨는지” · D6 participation CAS 보수 유지 · D7 초대 수락 재인증 없음(PRD 7.2를 서버에 맞춤) · D8 내보내기 10~15분 다시 받기는 재인증 ·
    D9 웹은 범위·원격 수신 동의 읽기 전용, 철회(끄기)만 허용하고 켜기는 앱에서만.
  - 로드맵: MVP(M4~M7) 뒤 Desktop(M10, Compose Desktop, Windows·Linux 먼저)을 iOS(M9)보다 먼저, 그동안 iOS 준비(iPhone·Apple 개발자 계정·TestFlight). iOS 화면은 SwiftUI(로직은 KMP 공통),
    macOS 화면 방식(SwiftUI vs Compose Desktop)은 M10 착수 시 결정. 도메인 `larmu.app`(Cloudflare, 사용자 소유), 초대 링크 `https://larmu.app/invite#<token>`(토큰은 fragment).
- **S1-a 서버·P8 구현에서 문서와 다르게(또는 문서가 정하지 않아) 정한 것** — 근거·테스트는 [s1-verification](s1-verification.md) 3·4·6·8절, PRD 개정 6에 반영.
  - 기기 적용 상태(G1)에 `UNKNOWN`(확인 전) 추가: 그 기기의 **현재 세션** 증거가 없을 때(변경을 만든 기기가 아직 ACK 전, 푸시 주소 없음, 변경·재로그인 뒤 스냅숏만 받고 보고 전,
    이벤트가 30일 보존 로그보다 오래됨, 로그아웃한 기기). 재로그인·로그아웃은 세션 epoch를 올려 이전 ACK를 무효로 한다. 클라이언트는 스냅숏 적용 뒤 `AckBatch.alarms`로 보고해 APPLIED로 바꾼다.
    정의를 적용한 기기는 푸시로 받은 것뿐 아니라 스냅숏으로 받은 것·자기가 저장한 것도 `AckBatch.alarms`로 보고한다(s1-verification 3.1 클라이언트 계약).
    UNKNOWN은 미적용으로 세지 않는다(`pendingAlarms`=PENDING+SENT, `failedAlarms`=FAILED). 화면 표시는 시안 상태 모델의 “확인 전”(회색 링).
  - 내보내기(G6·D8): 실패 job은 202가 아니라 **422 `EXPORT_FAILED`**, 상태 전용 `GET /account/export/{jobId}/status`(재인증 없음), 다운로드 응답 헤더 `X-Export-Expires-At`, 다운로드는 10분 재인증 유지.
  - 소유권(D1): 나갈 때 지정한 후계자가 무효면 **422 `SUCCESSOR_NOT_AVAILABLE`**(사용자가 다시 고름), 계정 삭제의 지정은 자동 규칙으로 대체(삭제를 막지 않음).
    미접속 기준은 **정확히 30일도 제외**(`now - 최근 활동 >= 30일`, 최근 활동 = 그 사용자 모든 기기·브라우저 `last_seen_at` 최댓값, 5분 단위 갱신), 서버 설정 `SUCCESSION_INACTIVE_DAYS`(기본 30).
    같은 가입 시각이면 userId가 작은 쪽. 승계 결과는 `GroupDto`·열람·내보내기에 넣지 않고 **Owner 전용 `GET /groups/{id}/succession-preview`**로만 준다((Owner, 그룹)별 24시간 유지·멤버 구성 변화 때만 재계산·사용자당 시간 20회) —
    조회마다 다시 계산하면 Owner가 다른 멤버의 재접속 시각을 추적할 수 있어서다(사유는 말하지 않음). 실제 나가기·삭제는 실시간 규칙이라 미리보기와 어긋날 수 있으므로,
    화면은 나가기·삭제 흐름에서만 미리보기를 부르고 **확인 화면에 보인 사람을 지정(`successorUserId`·`successors`)으로 보낸다**(무효면 나가기 422 → 다시 고르기, 삭제는 자동 규칙).
    `successorConsent` 열·필드는 호환을 위해 남기되 어떤 판정에도 쓰지 않는다(삭제는 출시 전 정리 때).
  - **참여를 끄면 그 알람의 원격 해제·스누즈 수신 동의도 철회**(새 epoch·SELF·대기 명령 취소·철회 원장, 웹 포함). 다시 참여해도 되살아나지 않고 앱 2단계로 다시 받는다.
    웹 세션의 동의 켜기·범위 넓히기는 서버에서도 403 `WEB_GRANT_NOT_SUPPORTED`(D9를 서버가 강제).
  - Flyway **V3 `device_alarm_acks`는 로컬·테스트에만 적용**했다. 운영 배포(= 자동 마이그레이션)는 사용자 승인 후이고, S1-b 묶음(G3·D2·D5·G9b)은 V4로 V3와 함께 승인받는다.
  - storage v4(기기 DB, `3.sqm`): 철회류(`RevocationKind` `DEVICE_RECEIVE_OFF`·`SHARE_OFF`, 동의 철회)는 먼저 보내고 세션 철회는 마지막이며, **끝나지 않은 철회가 하나라도 있으면 세션 철회(로그아웃)는 보내지 않고 기다린다**.
    계정 purge 때 대기 중 철회는 남기고 초안은 지운다(“초안 버리고 로그아웃”일 때만 purge). purge·재로그인 뒤에도 대기 중인 동의 철회·기기 수신 끄기·응답 공개 끄기가 서버 스냅숏보다 우선한다
    (같은 namespace의 끝나지 않은 철회 행으로 다시 세움). 오프라인 재동의는 R0 기준 임시 동의로 저장하고 신규 명령 수신 허용에는 쓰지 않는다(서버 수락 뒤에만). 새 kind는 `OutboxKind`가 아니라
    `RevocationKind`로 분리했고, 업로더가 아직 보낼 줄 모르는 알려진 철회 kind도 행을 지우지 않는다(`OutboxRouting.keepWhenUnmapped`, androidApp `ServerContract` 한 줄 연결).
  - 서버 응답(동기화·재동의 200·409 본문)은 revision이 더 크고 동의 epoch를 낮추지 않을 때만 반영한다(`LocalConsent.isNewer`) — 늦게 온 응답이 철회를 되돌리지 않는다.
  - 409 3-way 비교 필드는 이름·시각·반복(요일+종료일 한 묶음)·시간대·시작일·켜짐 6개(시안은 4개), 양쪽이 다르게 바꾼 필드는 기본 최신. 기본 조합이 규칙상 무효(시작일 > 종료일 등)면
    자동 병합하지 않고 다른 필드 전부를 사용자가 고르게 한다(`needsChoice`, 마지막 쓰기 우선 없음).
- **S1-b 서버(Flyway V4·G3·D2·D5·G9b·G11·G12·G13, master `ad94643`)에서 문서와 다르게(또는 문서가 정하지 않아) 정한 것** — 근거·테스트는 [s1-verification](s1-verification.md) 11절.
  V4도 로컬·테스트에만 적용했고, 운영 적용은 V3와 함께 사용자 승인 후다(11.5, 되돌리기·다시 올릴 때 정리 SQL 포함).
  - D5 마지막 수정자 이름 `updatedByDisplayName`은 **실시간 응답(REST·409 `latestAlarm`·스냅숏)에만** 넣고 동기화 로그(ALARM_UPSERT)에는 넣지 않는다 — 31일 보존 로그에 다른 사람 이름이 남지 않게.
    작성자가 그룹을 떠났거나 계정을 삭제했으면(진행 중 포함) 이름 없이 “언제”만. V4 이전 데이터는 확실한 것만 backfill(개인 = 소유자, revision 1 그룹 알람 = 만든 사람)하고 수정된 그룹 알람은 NULL.
  - G13 명령 보낸 사람 이름은 문서(“visibleActorId 기준, 공개일 때만”)보다 엄격하다: **지금도** 보낸 사람이 응답 공개 중이고 보는 사람·보낸 사람이 둘 다 그 그룹의 현재 멤버이며 계정이 활성일 때만.
    응답 공개 끄기가 지난 기록의 이름에도 적용되고, 다시 켜면 다시 보인다.
  - 내보내기에서 이전 Owner 이름(G9b)·명령 보낸 사람 이름(G13)을 뺀다(사유·명령 종류는 남김). 내보내기는 본인 데이터만.
  - G12 다시 보내기는 **204**, 기기당 10분 3회(429), `Idempotency-Key` 재전송은 재생. 웹 행 422 `WEB_CANNOT_RECEIVE_ALARMS`, 받기 꺼짐 422 `DEVICE_NOT_ALARM_ENABLED`,
    푸시 주소가 없는 기기도 204(힌트는 로그에 남아 다음 동기화 때 본다).
  - G3 기기 이름은 지우는 요청이 없다(`displayName` null = 변경 없음, 재로그인에 이름이 없으면 기존 이름 유지). 웹 행은 로그인 때 이름이 없다(PATCH로 지정 가능).
  - G9b 원인은 현재 Owner에게만. 나가기·계정 삭제에서 **고른 후계자도 `TRANSFER`**다(문서는 사유 3개만 정의, 고른 사람은 가입 순 자동이 아니라 “넘김”). 자동 승계만 `AUTO_LEFT`/`AUTO_DELETED`.
  - **G9b 이름은 D5 원칙의 예외**: `AUTO_LEFT`와 나가며 고른 `TRANSFER`는 이미 그룹을 떠난 이전 Owner의 **현재** 이름을(계정이 활성일 때) 새 Owner에게 보인다 — 시안 문구 `own.newBody`가 이름을 요구해서다.
    화면 문구를 정할 때 이름 없는 문구로 바꿀지 재검토한다(design/final “미결 — 화면 문구 요청”).
  - G11 `/plan`은 31일 창만 두고 항목 상한·`truncated`가 없다(계약에 없음). 상한·cursor는 **S1-c 계약 창**에서 함께 정한다(최악 600알람×31일 = 18,600항목·약 5.6 MiB 측정, s1-verification 11.3).
- **2026-10-22 사용자 결정: 웹 보조 울림(W-D1~W-D10 모두 권장안) → [PRD 개정 7](PRD-SRS.md)**. 근거 [web-ringing-plan](web-ringing-plan.md), 작업 [m4-m5-plan](m4-m5-plan.md) W7~W13·S1-c,
  서버 항목 [m4-api-gap](m4-api-gap.md) 2.2b, 화면 [design/final](../design/final/README.md). 이전의 “웹은 관리 전용·울리지 않음”(PRD 개정 6까지)을 바꾼 결정이다.
  - 웹은 **탭이 열려 있을 때만(백그라운드 탭 포함) 울리는 보조 알람**: 브라우저 알림 + 소리 + 웹 울림 화면. 서비스워커 웹 푸시·서버 정시 푸시 없음, 정시 SLI 제외. 회차는 서버 `GET /ring-plan`이 준다(웹은 계산하지 않음).
  - W-D1 그룹 명령(서버가 유효하다고 본 effect)과 휴대폰 SELF 행동이면 탭도 멈춘다(웹은 적용 ACK 없음) · W-D2 웹 ‘내 기기 모두’(SELF) 해제·스누즈 허용(온라인 전용) ·
    W-D3 웹 GROUP 행동 불허(403, P2 유지) · W-D4 기본 범위 이름 ‘이 브라우저만’(서버 기록 없음) · W-D5 휴대폰과 동시 울림 ·
    W-D6 “이 브라우저에서 울리기”는 브라우저 로컬·기본 꺼짐·켜면 참여 중인 모든 알람·알람별 끄기 · W-D7 5대 제한·적용 상태(G1) 제외(둘 다 개정 8에서 바뀜 — 아래), 기기 목록에 “보조 알람 · 탭이 열려 있을 때만” ·
    W-D8 FR-030 P0(보조): 출시 게이트는 오표시·중복 0·놓친 알람 표시·권한 거부 처리이고 정시성은 아님 · W-D9 모바일 브라우저는 울림 설정 숨김 ·
    W-D10 일정 +약 3주(M5 2~3주 → 4~5주, 버퍼에서), 서버 S1-c(`/ring-plan`·웹 SELF action, Flyway 없음)는 S1-b와 같은 창.
  - D9(웹 원격 동의 켜기 금지·철회만)는 그대로다. 웹 `/sync/acks`는 계속 403. 실제 백그라운드 스로틀링·탭 잠재우기·절전·Firefox/Safari 확인은 사용자 PC 수동(web-ringing-plan 6.1).
  - 리뷰(alt2) 조건부 승인 반영(2026-10-22): **‘이 브라우저만’ 스누즈 횟수는 브라우저 로컬이고 서버 스누즈 횟수와 따로 센다**(오케스트레이터 결정, FR-030에 기록, 대화상자에 “이 브라우저에서 남은 횟수”로 표시).
    회차 원장은 키 `{occurrenceId, cycle(스누즈 차수)}`·상태 `ringing(startedAt)/dismissed/snoozed(until)/stopped/missed`로 정의하고, 울리는 중 리더 탭이 닫히면 `startedAt+10분` 안에서 이어 울리며 스누즈는 `until`에 다음 차수로 다시 울린다.
    리더 생존은 15초 beat로 끊기면 `steal`로 이어받음(끊김 기준은 재확인에서 45초 → 90초, 아래). `/ring-plan` 응답에 `userId`(다른 계정 응답은 버림), 로그아웃·계정 전환은 BroadcastChannel로 모든 탭에 알린다.
    `RingPlanItem.remoteStopped{type, until?}`(철회 뒤 의미는 아래 재확인), 웹 SELF는 시작~만료 회차만·`baseMemberRevision` 필수·탭 간 같은 `actionId`.
    “휴대폰은 따로 울려요”는 그 알람이 적용된 Android 기기가 있을 때만 쓰고, 지연은 “1분 넘게 늦을 수도”로 바꿔 수치는 M6 측정 뒤 확정한다.
  - 리뷰(alt2) 재확인 반영(2026-10-23, [web-ringing-plan](web-ringing-plan.md) 2.4): **리더 펜싱** — 원장 `leaderEpoch`를 `steal` 때 +1, 울림 시작·이어 울림은 IndexedDB readwrite 트랜잭션에서 epoch·상태가 기대값일 때만(CAS).
    이전 리더는 잠금 `request()`의 `AbortError`, `resume`·`visibilitychange` 때 다시 읽은 더 큰 epoch, BroadcastChannel의 더 큰 epoch에 소리·알림을 멈추고 따르는 탭이 된다.
    하트비트는 전용 Worker에서 15초, 끊김 기준은 Chrome intensive throttling(1분 묶음)보다 긴 **90초**(제안값, M5 실측 T12b).
    **서버 상태 대사** — 모든 차수는 시작 직전에 최신 서버 상태를 확인한다: 서버 해제면 `stopped`, 서버 `snoozeUntil > now`면 울리지 않고 `stopped(snooze, until)`, 서버 스누즈는 `until`로 중복 제거,
    우선순위 해제 > 더 늦게 받은 서버 스누즈 `until` > 로컬 스누즈(이 브라우저 해제·‘스누즈 끝내기’는 그 회차의 끝 상태로 유지 — 같은 `until`을 다시 받아도).
    **그룹 effect 철회(오케스트레이터 결정)**: 해제·멈춤은 되돌리지 않고, 이미 받은 스누즈 `until`은 유지해 그 시각에 다시 울린다. Android `MemberReducer.effectRevoked`·`MemberOccurrence`의 적용 결과 유지 의미와 같음을 확인했다.
  - 리뷰(alt2) 재확인 2 승인 뒤 반영(2026-10-23): 리더 잠금을 얻을 때마다(처음·이어받기·`steal`) `leaderEpoch` +1. `freeze` 때 `AudioContext.suspend()`, `resume` 뒤에는 epoch 확인 후에만 소리,
    `pageshow(persisted)`면 따르는 탭으로 시작해 잠금을 다시 요청한다(T12b에 bfcache 복원 추가). 놓침(`missed`)은 끝 상태가 아니다: 놓친 뒤 받은 서버 스누즈는 `until`에 다음 차수를 울리고
    놓친 알람 띠는 남긴다(shared `latestPhase`와 같음). 이 브라우저 해제 토스트에 "이번 알람은 여기서 다시 울리지 않아요"를 붙인다(제안 문구 "이 알람은"은 다음 회차까지로 읽힐 수 있어 바꿈).
  - Android '이 기기만 해제'(M4 A5) 뒤 다른 기기 스누즈의 의미는 웹 '이 브라우저만 해제'와 같게 둔다: 그 회차에서 이 기기는 다시 울리지 않는다. shared 도메인 반영은 A5에서 한다.
  - S1-c 구현(2026-10-23, s1-verification 12절): W-D1의 '서버가 유효하다고 본 effect'는 철회되지 않았고(PENDING/APPLIED) 제어 TTL(≤120초) 안이며 지금의 동의 epoch·멤버십 기간과 같은 그룹 명령이다
    (스냅숏과 같은 기준, 오프라인 Android와 같음 — 오케스트레이터 결정). 한계: TTL이 지난 그룹 해제·스누즈는 웹에 보이지 않는다. 그래서 얼었다가 2분 넘게 지나 돌아온 탭은
    `lateRingUntil`(10분) 안에서 늦게 울릴 수 있고, 그 사이 그룹 스누즈를 놓친 탭은 그 `until`에 울리지 않을 수 있다(휴대폰은 울림). `/ring-plan` 상한 200은 시각 단위(같은 시각은 쪼개지 않음,
    최악 600항목)이고, `truncated`면 즉시 `from = to`로 이어 받아 병합하며 SSE는 첫 페이지 `cursor`부터 이어 받는다. `/plan` 상한은 2,000(선택 필드 `truncated`).
    웹 `actionId`는 (회차, 차수, 행동)마다 하나이고 차수 사이에 재사용하지 않는다.
  - **S1-c에서 문서와 다르게(또는 문서가 정하지 않아) 정한 것**(s1-verification 12.2, 위 항목과 겹치는 것 제외):
    - `/plan`이 잘리면 한 시각을 쪼개지 않는 위치에서 자르고 응답 `to`를 그 시각으로 당긴다(`[from, to)`는 빠짐없음). `truncated`는 기존 DTO에 마지막 선택 필드로만 더했다(오케스트레이터 허용). 사용처는 아직 없다.
    - `/plan` 상한 2,000의 근거: 최악 쪽(80자 한글 제목) 974,876 B로 1 MiB 미만. 31일을 한 번에 받는 범위는 매일 알람 64개까지, 최악 밀도(600개)는 3일씩 11쪽.
    - `baseMemberRevision`이 없으면 400(원래 필수 필드). 값 검사는 reducer 그대로다: 해제는 base가 낡아도 접수, 스누즈는 다르면 409 `MEMBER_REVISION_CONFLICT`+`memberState`.
    - 같은 `actionId` 멱등은 **웹만**, 그 회차의 **마지막** 접수 행동만 기억한다(`member_states.last_action_id`, 호출자 본인 행만). 그 뒤 다른 행동이 있었으면 일반 규칙(해제 → 200, 스누즈 → 낡은 base로 409). Android는 기존 Idempotency-Key receipt 그대로.
    - 웹 action 판정은 서버 시각: 시작 전 422 `NOT_STARTED`(허용 오차 없음, 5분 넘게 앞선 회차는 404), 만료 뒤 422 `OCCURRENCE_CLOSED`, `clientActionAt`이 서버 시각 ±5분 밖이면 422 `CLIENT_TIME_RANGE`.
    - 웹 action은 CSRF·Origin 검사가 플랫폼 거부보다 먼저다: CSRF 없으면 403 `CSRF_REQUIRED`, Origin 없으면 403 `ORIGIN_REQUIRED`, 그다음 GROUP이면 403 `WEB_ACTION_NOT_SUPPORTED`. `/sync/acks`는 CSRF와 무관하게 `WEB_ACTION_NOT_SUPPORTED`.
    - `RingPlanResponse`는 문서 필드 그대로(표시 시간대·로케일 echo 없음), `generatedAt == serverNow`. `/ring-plan`은 웹 전용으로 막지 않았다(Android 세션도 200, 읽기 전용·본인 데이터).
    - 웹 계약 골든(`WebContractTest`)은 이때 없어 shared 계약 테스트로 대신했다 → P9에서 추가(아래 API 클라이언트 항목).
- **2026-10-23 사용자 결정: 유료 플랜·무료 한도·웹 가입 → [PRD 개정 8](PRD-SRS.md)**(서버 S1-d, [s1-verification](s1-verification.md) 14절, Flyway V5는 운영 미적용·승인 대상). 사용량 한도를 플랜에 넣었다.
  무료는 알람 받는 Android 기기 3대(이전 5대)·웹 울림 브라우저 1개·웹 로그인 1개이고, 유료 값·결제 수단은 미정(OQ-14). 이미 3대를 넘는 계정은 자동 축출 없이 유지하고 새 활성화만 422다.
  ‘이 브라우저에서 울리기’ 켜기·끄기는 서버 등록(`PUT /devices/{id}/ringer`, 한도면 422 `RINGER_LIMIT_EXCEEDED` → 그 브라우저 끄고 바꾸기, 등록이 없으면 `/ring-plan` 403 `RINGER_NOT_ENABLED`)이고
  알람별 끄기만 브라우저 로컬이다(W-D6 변경). 웹은 알람 기기 한도·G1 밖이지만 울림 브라우저 한도를 따른다(W-D7 변경). 다른 브라우저에서 웹 로그인하면 로그인 시각이 가장 오래된 웹 세션이 철회되고,
  그 탭은 401 `SESSION_REVOKED`+`REPLACED_BY_NEW_WEB_SESSION`에 사유를 안내한다(FR-031). 웹에서 Google → 가입하고 초대도 웹에서 수락한다(FR-005·FR-026, 개정 9부터 연령 확인 없음).
  - S1-d에서 정한 것(14.4): 그룹 단위 한도는 그룹 현재 Owner의 플랜을 따른다. 네이티브 `/ring-plan`에는 등록 게이트가 없다. 어떤 플랜도 알람 기기 5대를 넘기려면 6.4 FCM 예산을 다시 잰다.
    ~~`SESSION_REVOKED`는 사유가 기록된 철회에만 쓰고 그 밖의 철회는 `UNAUTHENTICATED` 그대로~~ · ~~PITR 복구 뒤 철회 사유가 사라질 수 있다~~ → **S1-d5(14.11)로 대체**.
  - **S1-d5에서 정한 것(14.11, Flyway V6 운영 미적용·승인 대상)**: 의도적으로 끝낸 세션은 앱·웹 모두 401 `SESSION_REVOKED`+사유다
    (`SIGNED_OUT`·`REMOTE_SIGN_OUT`·`DEVICE_REMOVED`·`ACCOUNT_DELETED`·`REPLACED_BY_NEW_WEB_SESSION`, SSE 종료·SESSION_REVOKED 푸시에도 같은 사유).
    같은 설치의 새 로그인(화면 없는 갱신)·만료·모르는 토큰만 갱신 가능한 `UNAUTHENTICATED`다. shared/client `LarmuApi`는 `SESSION_REVOKED`를 갱신하지 않고
    `SessionAuth.sessionRevoked(rejected, reason)`로 알린다(결과는 `ApiResult.Failure.revokedSession`·`revokeReason`). PITR 재적용은 가장 가까운 사유(계정 삭제는 `ACCOUNT_DELETED`)를 붙인다.
    FCM은 FID 모양 주소(22자·c~f)를 `fid`로, I2 이전 등록 토큰을 deprecated `token`으로 보낸다(firebase-admin 9.11.0 그대로). 세션이 끝난 기기의 주소는 그 계정의 SESSION_REVOKED만 나르고(그 밖은 전송 시점 재검사로 버림),
    그 푸시를 보내거나 포기하면 지운다. 같은 설치의 다음 계정이 주소를 올리면 이전 행에서 빠진다.
  - 공용 문구 키 `dev.limitBody`·`dev.notAlarm`·`dev.webNotCounted`·`lim.devTitle`은 숫자 대신 `{n}`(플랜 값)을 쓴다(오케스트레이터 결정, 시안 스냅숏과 계약을 같은 커밋으로).
- **멱등 영수증 비밀 봉인(s1-verification 13, master `571cb2d`, 2026-10-23)**: 응답에 `token`/`…Token` 문자열 필드가 있는 영수증(초대 생성, 탈퇴 요청)은 `APP_MASTER_KEY` 파생 키로 AES-GCM 봉인해 저장한다(AAD=버전·사용자·멱등 키). 같은 키 재전송은 같은 토큰을 돌려주고, 열 수 없으면 410 `IDEMPOTENCY_RECEIPT_UNREADABLE`이다. PRD 8 “초대 토큰 HMAC 저장”과 달리 영수증에는 토큰이 암호문으로 최대 30일 남는다. 기존 평문 행은 Housekeeping이 기동 60초 뒤 봉인한다(Flyway 없음). 봉인 전 이미지로 롤백하려면 서버를 멈춘 뒤 `server unseal-receipts`를 먼저 실행해야 하고, 배포 직전 DB 백업은 필수다.
- **앱 내 연령 확인 없음(PRD 개정 9, 사용자 결정 2026-11-29)**: 앱·웹의 “만 16세 이상” 자기 확인과 문구를 없앴다. 이용 연령은 약관에 명시한다(약관은 출시 전 작성).
  - **서버**: `POST /account/enroll`은 Google 신원만 요구하고 403 `AGE_REQUIRED`는 없다. 새 계정은 연령 값이 없고, Flyway **V8**로 `users.age16_confirmed_at`·`age_policy_version`이 NULL 허용이 됐다(로컬만, 운영 미적용). V7은 s1d9 브랜치에 있다.
  - **이전 앱 호환은 보장하지 않는다(미출시, 오케스트레이터 결정 2026-11-30)**: 이전 앱의 `ProfileDto`는 연령 두 필드가 필수라, 연령 값이 없는 계정(새 계정, 웹 가입)의 프로필을 읽지 못한다. 그래서 **배포 순서로 해결한다**: 이 서버를 배포하기 전에 시험 기기의 앱을 이 변경(`shared` `ProfileDto`의 연령 필드 선택)이 들어간 빌드로 먼저 바꾼다(Android 화면 변경은 없어도 된다). 이전 앱이 보내는 `age16Confirmed=true`·`agePolicyVersion`은 받아 기록한다. 새 계정에도, 연령 값이 아직 없는 기존 계정에도 기록하고, 이미 있는 값은 바꾸지 않는다. 버전 없이 true만 오면 기록하지 않고, 형식이 틀린 버전은 400 `INVALID_POLICY_VERSION`이다. 기존 값은 열람·내보내기에 그대로 나가고 계정 삭제 때 함께 지운다(PRD 5.3). `ProfileDto`·`EnrollRequest`의 연령 필드는 선택이다.
  - **Flyway 순서**: **V8은 s1d9의 V7 뒤**에 적용한다. 병합 순서는 s1d9 → age-gate로 고정하고(오케스트레이터 결정), `outOfOrder`는 쓰지 않는다. V8만 적용된 로컬 DB는 V7이 들어온 코드로 검증에 실패하므로 새로 만든다. 운영에는 둘 다 아직 없다.
  - **V8 롤백 제약**: V8 뒤에 연령이 NULL인 행(새 계정·삭제된 계정)이 생기면, V8 이전 서버 이미지는 그 행을 읽다 실패한다(Exposed non-null 열). 그래서 코드만 되돌리는 롤백은 그대로는 안 되고, 먼저 NULL을 표식 값으로 채운다(SQL은 s1-verification 14.15). 다시 올리면 표식을 NULL로 되돌린다.
  - **웹**: 로그인 화면의 체크박스를 지웠다(초대 페이지의 로그인 포함). 가입 요청에 연령 필드가 없다.
  - **문구 계약**: 16+가 든 공용 키의 문구를 바꿨고 `web.age`는 지웠다. **Android도 연령 시트를 지웠다**(2026-11-30): “계정으로 시작”(첫 시작·함께·편집기·설정·초대)은 바로 Google 로그인으로 가고, 로그인 전 알람이 있으면 옮길 알람을 묻는다. 16세 미만 안내도 없다. `age.*`·`u16.*`는 계약·시안(`sheets.js` `SH.age`·`SH.under16`, i18n)에서 지웠고, 앱은 가입 요청에 연령 필드를 보내지 않으며(`PolicyVersions.AGE` 삭제) 연령 없는 `ProfileDto`를 읽는다.
  - PRD 개정 9가 문서의 기준이다(FR-003·FR-026·5.3·7.1·7.2 등).
- **울림 화면 D와 이번 스누즈 길이(PRD 개정 10, 사용자 결정 2026-12-02)**: 울림 화면은 [design/ring-ux](../design/ring-ux/README.md) 시안 D다(공용 `RingScreen`). 맨 아래 `N분 뒤 다시` 알약의 −/+로 **이번 스누즈만** 1·2·3·4·5·10·15·20·25·30분(`Participation.SNOOZE_STEPS`) 중에서 고른다. 시작값은 알람의 스누즈 설정(5/10/15분)이고 설정은 바뀌지 않으며, 회차 만료(최초+60분) 전에 끝나는 값만 고를 수 있다. 회차당 3회·원격 2회 한도와 원격 스누즈가 받는 사람의 설정을 쓰는 것은 그대로다.
  - **서버**: 본인 스누즈 수락(`ServerMemberReducer.acceptOwn`, shared·서버 같은 코드)이 “`snoozeUntil − clientActionAt` = 설정 분”에서 “단계 값이면서 회차 만료 전”으로 바뀌었다. 요청·응답 모양은 그대로고 DB 변경도 없다.
  - **배포 순서: 서버를 앱보다 먼저**. 이전 서버는 설정과 다른 길이를 422 `INVALID_SNOOZE`로 거절한다. 그러면 이 기기에서는 이미 미뤘는데 서버 기록은 거절로 남아 다른 기기·그룹 현황과 어긋난다. 이전 앱은 늘 설정 분(단계 값에 포함)만 보내므로 새 서버와 맞는다. 웹도 2026-12-03(web-fixes)부터 울림 화면의 −/+로 고른 분을 ‘내 기기 모두’ 스누즈에 보낸다(같은 단계 값).
- **그룹 범위 행동의 5초 보류와 `나만`(PRD 개정 10, 사용자 결정 2026-12-02)**: 울림 화면에서 그룹 범위(동의한 멤버) 행동을 하면 이 기기 소리는 바로 멈추고 행동도 바로 기록된다(journal + outbox 한 트랜잭션). 서버로 보내는 outbox 행만 `next_attempt_at_ms`로 6초 보류한다(`EngineCore.GROUP_HOLD`, 화면은 5초를 센다). 그동안 화면에 `나만 끄기`/`나만 미루기`가 보인다. 누르면 `EngineCore.narrowHeld`가 같은 행동의 outbox 본문과 journal 범위를 함께 SELF로 바꾼다. 한 번도 보낼 차례가 되지 않은 행만 바꾸므로 그룹 전송이 반쯤 취소되는 일은 없고, 정확히 한 번 나간다. 스키마·마이그레이션 변경은 없고 쿼리 3개만 더했다.
  - 보류 중 앱이 죽어도 행과 DE journal의 `sendAtMs`가 남는다. 병합해도 같은 시각까지 보류되고, `ActionSendWorker`가 기한에 맞춰 보낸다. 오프라인이면 연결된 뒤 보내고, 120초 판정은 서버가 행동 시각(누른 순간)으로 한다. Direct Boot(첫 잠금 해제 전)의 본인 행동은 SELF라 보류가 없다.
  - **한계**: 기기는 다른 멤버의 동의를 모른다. 그래서 동의한 멤버가 실제로 없어도 범위가 그룹이면 보류한다(서버가 수를 알려 주려면 API가 필요하다). 알림의 해제·스누즈 버튼은 화면이 없어 보류 없이 설정대로 보낸다. 울림 화면의 `이 기기만 해제`와 `이 기기에서 N개 해제`는 없앴다(`EngineCore.dismissHere`는 남겼다).
- **웹 고침과 일정 삭제, 웹 울림 화면 D(web-fixes, 사용자 결정 2026-12-03)**: 근거는 web-check 브랜치의 `docs/web-check-2026-12-03.md`다.
  - **웹 일정 삭제**: 앱 목록과 같은 의미다. 개인 알람은 묻지 않고 바로 지우고(`DELETE /alarms/{id}?baseRevision`) 토스트에 `실행 취소`를 둔다. 취소는 같은 규칙·이름·소리·스누즈 분으로 **새 알람**을 만든다(앱 `TodayViewModel.undo`와 같음, ID는 새것). 그룹 알람은 소유자·관리자(`canEdit`)만, `da.title`/`da.bodyGroup` 확인 뒤 지우고 되돌리지 않는다(서버 tombstone). 409면 지우지 않고 최신을 보인다(`web.del.changed`). 앱 편집기의 삭제(확인 뒤, 취소 없음)가 아니라 목록 쪽 규칙을 따른 것은 사용자가 실행 취소를 요구했기 때문이다. 실행 취소는 지운 계정에 묶인다(Codex H1): 다른 계정으로 바뀌거나 로그아웃되면 토스트가 사라지고, 누를 때의 생성·참여 요청이 그 계정을 `X-Expected-User`(userId)로 담는다. 서버가 그 요청이 실은 세션과 같은 계정인지 그 자리에서 보고, 다르면 409 `ACCOUNT_MISMATCH`로 아무것도 하지 않는다(CSRF 검사보다 먼저다. 5차부터 웹은 거절된 CSRF 토큰을 다른 세션의 토큰으로 바꿔 다시 보내지 않으므로 이 요청은 한 번만 나간다 — 아래 ‘세션 세대와 요청’). 쿠키는 브라우저 공용이라 다른 탭이 언제든 다른 계정으로 로그인할 수 있어, 클라이언트가 먼저 묻고(`GET /account/profile`) 나중에 쓰는 방식은 그 사이를 막지 못한다(2차 리뷰 반려) — 그래서 확인을 요청 자체로 옮겼다. 목록에는 이 페이지가 쓴 답(저장·삭제·참여)이 그 뒤에 **요청된** 읽기가 올 때까지 위에 남고, 같은 목록·계획 읽기는 한 번에 하나다(진행 중이면 끝난 뒤 한 번 더, Codex M3).
  - **웹 울림 화면 D**: 이름, 큰 한 줄 시각(표시 시간대·시간 형식, 오전/오후는 작게), 날짜, 둥근 `끄기`, `N분 뒤 다시` −/+(1~30분, 회차 만료 전 값만, 이번만)다. 범위는 한 줄 선택(`이 브라우저만` 기본 | `내 기기 모두`, 온라인 전용)이고 두 버튼이 그 범위로 동작한다. 동시 울림은 하나씩, 위에 `이어서 {시각} {이름}`이고 모두 해제는 없앴다(앱과 같음). **`나만` 5초 보류는 웹에 없다**: 웹은 그룹 범위 행동을 보내지 않으므로(PRD FR-030·OQ-13 W-D3, 서버 403 `WEB_ACTION_NOT_SUPPORTED`) 그룹에 닿는 행동이 없고, 앱 규칙(“아무에게도 안 가는 그룹 행동은 보류 없이”)대로 보류하지 않는다. 웹에서 그룹 범위를 열려면 PRD·서버 결정이 먼저다. 맞는 길이 계산은 리더가 잰 서버 시계(`RingView.clockOffsetMs`)로 한다. `이 브라우저만` 스누즈는 리더가 실행 직전 서버 시각으로 회차 만료를 다시 보고, 고른 길이가 만료 뒤에 끝나면 그 아래 가장 긴 단계로 줄여 토스트에 실제 분을 말하고, 맞는 단계가 없으면 `더 미룰 수 없어요`로 거절한다(Codex M4). −/+로 바뀐 분과 새 `이어서` 줄은 polite 라이브 영역으로 읽는다(Codex L6).
  - **로그인 상태 힌트**: 브라우저가 마지막으로 안 세션 상태를 localStorage `larmu.session`(`in:<ms>`/`out:<ms>`, 배운 시각)에 둔다. 토큰이 아니고 계정 정보도 없다. **답으로 읽는 곳은 공개 랜딩 하나다**(Codex H2, 2차 반려 뒤 결정): `out`(하루 안)이면 랜딩은 “로그인돼 있으면 앱으로” 확인(`/account/profile`)을 건너뛴다. 낡은 힌트의 결과는 랜딩이 제자리에 있는 것뿐이고, 앱으로 가면 앱이 쿠키를 직접 묻는다. **앱은 힌트를 답으로 쓰지 않고** 시작·로그인 전·Google에서 돌아온 뒤·세션을 만들기 직전마다 `/sessions/csrf`로 쿠키를 묻는다. 그래서 로그아웃 상태로 앱 주소에 오거나 로그인할 때의 401(web-check bug 10)은 앱 쪽에서 다시 난다(로그인 한 번에 최대 4번, bug 10 이전과 같음). 콘솔 한 줄보다 세션을 놓치지 않는 쪽을 택했다. 앱에서 `in`은 “쿠키를 다시 물어라”는 신호로만 쓴다(아래). `in`은 로그인 응답(`POST /sessions/web` 성공, 쿠키 설정)을 받자마자 쓰고(프로필 조회가 실패해도), 그 밖에는 쿠키에서 세션을 찾았는데 힌트가 `in`이 아닐 때만 쓴다(새 `in`마다 다른 탭이 다시 묻기 때문). `out`은 API 자신의 401(JSON 오류 본문)과 이 브라우저의 로그아웃·세션 끝에서만 쓴다. 그 질문(요청)이 나간 뒤에 쓰인 `in`은 덮지 않고, 그때는 쿠키를 한 번 더 묻는다. 다른 탭이 끝낸 세션을 따라 끝내는 탭은 힌트를 쓰지 않는다(끝낸 탭이 썼다). 랜딩은 열려 있는 동안 다른 탭의 `in`(storage 이벤트)을 들으면 확인 중이어도 바로 다시 묻고, 마지막 질문의 답만 쓴다.
  - **세션 상태는 한 곳에서, 물은 순서 하나로 정한다**(Codex H2, 3차 반려 뒤 구조를 바꿈, `web/src/session/sessionCore.ts`): 쿠키는 HttpOnly이고 탭이 함께 쓰므로 페이지가 아는 것은 서버가 마지막으로 답한 것뿐이다. 전에는 그 읽기를 여러 곳(시작 확인, 프로필, Google로 가기 전 확인, 다른 탭 알림, 로그인 응답)에서 따로 하고 답이 오는 대로 상태를 써서, 늦게 온 답이 더 새 답을 덮었다.
    - **묻는 것은 하나다**(`SessionCore.ask`: `GET /sessions/csrf` → `GET /account/profile`). 물을 때마다 번호가 하나씩 커지고, 답은 자기 번호가 아직 가장 새것일 때만 적용한다. 그 뒤에 다시 물었거나 이 브라우저에서 세션이 끝났으면 버린다. 답이 어떤 순서로 오든 상태는 가장 나중에 물은 것의 답이다. 답을 기다리던 쪽(로그인 버튼, 로그인 직후)도 자기 질문의 답이 아니라 가장 새 답을 받는다.
    - **“로그인됨”과 “누구인지”는 이 답만 정한다.** (5차: 로그인한 화면을 끝내는 것도 쿠키 자신의 “세션 없음”뿐이다. 답이 없는 질문은 아무것도 바꾸지 않는다. 6차: 브라우저가 온라인인데 답이 없으면(시간 초과, 네트워크 오류, 5xx) 보조 연결 띠 “서버에 연결할 수 없어요”(`Bands` kind `unreachable`)가 다음 질문에 답이 올 때까지 보인다. 7차(6차 리뷰): `online` 이벤트는 마운트 때부터 듣고, 그때 띠가 떠 있거나 질문이 아직 나가 있으면(오프라인에서 나간 질문이 시간 초과를 기다리는 중) 바로 다시 묻는다. 띠가 떠 있는 동안 보이는 탭은 로그인 전 화면에서도 30초마다 다시 묻는다(질문이 나가 있거나 오프라인이면 건너뜀). 전에는 리스너를 띠가 뜬 뒤에야 붙여, 시간 초과 전에 연결이 돌아오면 이벤트를 놓치고 로그인 전 화면에선 띠가 계속 남았다.) 다른 탭의 로그인·로그아웃 알림(BroadcastChannel), `larmu.session`이 `in`으로 바뀐 것(storage 이벤트), 이 탭의 로그인·가입·다시 로그인 응답(`POST /sessions/web` 성공), 요청의 401, 이벤트 스트림의 `session-revoked`, 보이는 탭의 1분 확인은 모두 **신호**다. 상태를 바꾸지 않고 다시 묻게만 한다. 로그인 응답의 계정도 쓰지 않는다(그 사이 다른 탭이 다른 계정으로 로그인했으면 쿠키는 그 계정이다). 로그인 응답을 받은 탭은 프로필을 읽기 전에 `in`과 탭 알림을 먼저 낸다(프로필 조회가 실패해도 다른 탭이 안다).
    - **끝**(`SessionCore.end`)은 그 순간 가장 새것이다. 끝을 내는 것은 둘뿐이다: 이 탭에서 사람이 한 일(로그아웃 — 서버 답 뒤, “나중에”, 삭제 뒤 로그아웃)과, 쿠키가 “세션 없음”이라 답한 뒤의 마무리(서버가 말한 사유의 대화상자, 또는 다른 탭이 끝냈다고 알린 것을 그 탭이 말한 사유로 따르기). 끝날 때 답을 기다리던 질문이 있으면 그 답은 버리고 **다시 묻는다**(그 질문을 일으킨 로그인 신호가 아직 답을 받지 못했다). 다시 물은 답이 “세션 있음”이면 랜딩으로 가지 않고 돌아온다(랜딩 이동은 그 답을 최대 3초 기다린다).
    - **“세션 없음”은 그 질문 뒤에 배운 로그인을 이기지 못한다**: 401이 왔는데 `larmu.session`이 그 요청을 보낸 뒤에 쓰인 `in`이면(다른 탭이 로그인했지만 알림은 오지 않은 경우 — 그 탭의 프로필 조회 실패) 로그아웃으로 정하지 않고 쿠키를 한 번 더 묻는다. 로그아웃 상태가 된 뒤에 들은 `in`도 다시 묻게 한다. 새 `in`인지는 시각 비교가 아니라 질문이 나갈 때 알던 `in`과 같은 기록인지로 본다. 이미 알던 `in`은 새 소식이 아니라서(시계가 어긋나 미래 시각으로 적힌 힌트 포함) 재확인이 끝없이 돌지 않고, 쿠키가 다시 “없음”이라 하면 `out`으로 바꾼다.
    - **세션 세대와 요청**(5차 — 4차 리뷰 반려 뒤 오케스트레이터 결정 2026-12-04: 범위를 줄이고 규칙을 단순하고 안전한 쪽으로 고정): 페이지가 일하는 것은 서버의 세션 하나인데, 답이 돌아올 때 쿠키는 다른 세션일 수 있다(로그아웃, 다시 로그인, 다른 계정 — 어느 탭에서든). `SessionCore.generation`은 이 탭이 알아 온 세션을 차례로 센 번호다. 쿠키의 답이 전에 모르던 세션을 보이면 다음 세대다: 없다가 생김, 다른 계정, **같은 계정이라도 CSRF 토큰이 다름**. 이 탭에서 세션이 끝나도(`end`) 다음 세대다. CSRF 토큰은 서버가 세션 ID로 만드는 값(HMAC)이라, HttpOnly 쿠키가 어느 세션인지 페이지가 알 수 있는 하나뿐인 표지다. 세대의 토큰은 그 세대를 시작한 답이 정하고(질문 하나가 `/sessions/csrf` 다음에 `/account/profile`을 읽는다) 그 밖에는 아무것도 바꾸지 않는다. 로그인 응답의 토큰도, 늦게 온 옛 질문의 토큰도 쓰지 않는다. 모든 요청은 나갈 때의 세대 번호와 그 세대의 토큰을 한 번에 읽어 싣는다(`ApiClient`의 `SessionPort.now`).
      - **401 뒤에는 어떤 요청도 다시 보내지 않는다.** 한 세션에 한 요청을 다른 세션에서 실행하지 않는다. 쓰기는 자기 세대의 토큰을 싣고 서버는 쿠키가 그 세션일 때만 그 토큰을 받으므로, 한 세션에서 만든 쓰기가 다른 세션(다른 계정 포함)에서 실행되는 길이 없다. 다시 로그인한 뒤에는 사람이 다시 누른다. 편집기의 입력은 남아 있고 같은 Idempotency-Key로 나간다. 실패한 읽기는 그 자리의 `다시 시도`다. (전에는 같은 계정이 돌아오면 기다리던 요청을 한 번 다시 보냈다 — W1 ‘401 재인증’, P9 ‘웹 계약’의 기록은 이 결정으로 바뀌었다.)
      - **자동 재시도는 하나뿐이다**: 403 `CSRF_REQUIRED`를 받은 쓰기를 같은 키로 한 번. 그것도 쿠키를 새로 물은 뒤에도 그 요청이 나간 세대 그대로일 때만이다(같은 계정, 같은 토큰). 쿠키가 다른 세션이면(다른 계정이든 같은 계정의 새 세션이든) 그 세션의 토큰을 받아 다시 보내지 않고 실패를 돌려준다. 지금 서버는 토큰이 세션마다 고정이라 같은 세션 안에서 토큰이 거절되는 일이 사실상 없다. master에 있던 재시도를 이 조건으로만 남긴 것이다.
      - **요청의 401**은 그 요청이 나간 세대가 지금 세대와 같을 때만 세션을 살피게 한다. 그때는 **항상 쿠키를 새로 묻는다**. 401이 도착한 뒤에 나가는 질문 하나이고(같이 도착한 401들은 함께 쓴다, `SessionCore.fresh`), 이미 나가 있거나 답이 온 질문은 쓰지 않는다. 그 답은 401보다 앞선 것일 수 있다(4차 M: 만료 직전의 성공 확인을 다시 써서 만료 안내가 늦었고, 다시 보낸 요청의 401은 확인 없이 돌려줬다). 따르는 것은 그 답뿐이다. “세션 없음”(API 자신의 401)이면 그 답이 말한 사유의 대화상자나 “다시 로그인”, 세션이 있으면 아무것도 끝나지 않고, 답이 없어도(오프라인, 시간 초과, 프록시 페이지) 아무것도 끝나지 않는다. 요청의 401 본문이 말한 사유는 쓰지 않는다. 지난 세대의 401은 그 요청의 실패일 뿐이고 쿠키도 묻지 않는다(4차 H: A 계정의 쓰기가 받은 늦은 401을, 탭이 B 로그인을 반영한 뒤라 B의 것으로 읽고 B의 CSRF로 다시 보냈다).
      - **이벤트 스트림의 `session-revoked`**도 같은 규칙이다. 스트림을 열 때의 세대를 적어 두고(`RingScheduler.listen`), 지금 세대와 같을 때만 쿠키를 새로 묻는다. 스트림이 말한 사유는 쓰지 않고 쿠키 자신의 401이 말한 사유를 쓴다. 쿠키를 물을 수 없으면 아무것도 끝나지 않는다(전에는 스트림이 말한 사유로 끝냈다).
      - **페이지가 받는 실패**: 세션이 끝났다고 화면이 말하면(대화상자가 떴거나, 이미 다른 계정이라 그 페이지가 없다) 401은 전처럼 `REAUTH`이고 페이지는 따로 말하지 않는다. 화면이 아무 말도 하지 않으면(쿠키에 세션이 있다, 물을 수 없다, 같은 계정의 지난 세대다) 그 401은 `BACKOFF`로 읽힌다(`UNSAID_401`, 상태 401과 서버 코드는 그대로). 페이지가 “저장하지 못했어요”를 보이고 같은 키로 다시 누를 수 있다. 재전송을 없앴으니 아무도 말하지 않는 실패가 생기지 않게 한 것이다.
    - **다른 탭의 로그아웃 알림**은 쿠키를 묻게만 한다(5차, 4차 M: 3초 폴백을 없앴다). 쿠키가 “세션 없음”이라 답하면 그 탭이 말한 사유로 따라 끝낸다(정리는 끝낸 탭이 했으므로 이 페이지의 메모리만 지우고, 힌트도 쓰지 않는다). 세션이 있으면(그 알림보다 새 로그인이 있었다) 머문다. 답이 없으면(오프라인, 걸린 요청) 화면도, 탭이 들고 있던 것(가입하러 가는 중인 초대 토큰, 울림 표시)도 그대로 두고 연결 띠(오프라인, 접속 확인 만료, 서버에 연결할 수 없음)만 보인다. 그 탭이 말한 사유는 쿠키가 답할 때까지 들고 있다가, 다음에 답이 온 질문(다음 요청의 401, 보이는 탭의 1분 확인, 다른 알림)이 “세션 없음”이면 그 사유로 따른다. 전에는 답이 3초 안에 없으면 따라 끝냈는데, 그래서 유효한 세션의 화면을 닫고 초대 토큰을 지웠다. 들고 있는 알림은 **들을 때 이 탭이 있던 세대의 세션**에 대한 것이다(6차, 5차 리뷰 M2): 세대가 바뀌거나, 쿠키가 세션이 있다고 답하거나, 그 뒤 다른 탭이 로그인하면(`signedIn` 알림 — 모든 로그인이 쿠키를 받자마자 보낸다. `larmu.session`의 `in`은 세션을 찾기만 해도 쓰여 새 로그인의 표지로 쓰지 않는다) 버린다. 따를 때도 쿠키 자신의 401이 사유(기기 제거, 교체, 원격 로그아웃, 계정 삭제)를 말하면 그 사유가 먼저다. 전에는 사용자 ID만 보고 들고 있어서, 물을 수 없는 동안 같은 계정의 새 세션이 생겼다가 기기 제거로 끝나도 옛 알림의 문구(일반 로그아웃이면 대화상자 없이 바로 랜딩)를 따랐다.
    - **한계와 비용**: 쿠키에 세션이 있는데 한 요청만 401인 경우(서버 불일치)는 그 요청만 실패하고 다시 로그인을 묻지 않는다. 다시 로그인해도 하던 요청이 저절로 이어지지 않는다: 저장은 다시 누르고, 그때 실패한 목록은 `다시 시도`를 누른다(대화상자 문구 `web.sessionEndedBody` “다시 로그인하면 하던 작업을 이어서 해요”는 그대로 두었다 — 입력은 남아 있다). 같은 계정이 다른 탭에서 다시 로그인한 직후, 이 탭이 그것을 알기 전에 나간 쓰기는 403 `CSRF_REQUIRED`로 한 번 실패한다(master는 새 토큰으로 다시 보냈다). 쿠키를 물을 수 없는 동안에는 이미 끝난 세션의 화면이 남아 있고(요청은 실패한다) 다음 답에서 정리된다. 이벤트 스트림이 저절로 다시 연결돼 더 새 세션의 것이 된 뒤 그 세션이 끝나면, 적어 둔 세대가 옛것이라 그 통지는 지난 소식으로 버려진다. 울림 스케줄러의 다음 읽기(탭이 보이거나 온라인이 될 때, 늦어도 15분)나 보이는 탭의 1분 확인이 401을 받아 정리한다. 요청 수: 401이 오면(같이 온 것은 묶어서) 쿠키 질문 1번, 로그아웃하면 다른 탭마다 1번, 로그인 뒤 `/sessions/csrf` 1번, 다른 탭이 로그인하면 탭마다 1~2번, 보이는 탭의 1분 확인이 프로필 1번에서 질문 1번(요청 2번)으로.
    - **알려진 한계(다중 탭 로그인 경합, 6차 리뷰 — 오케스트레이터 결정 2026-12-04: 기록만 하고 이 경합 리뷰 반복을 멈춤)**: 로그인 응답 처리가 늦은 탭이 다른 탭의 정상 로그아웃 **뒤에** `signedIn` 알림을 보내면, 이 탭이 들고 있던 로그아웃 알림(`told`)이 지워진다(`SessionProvider.tsx` `fromOtherTab`). 그 뒤 쿠키가 사유 없는 401을 답하면 그 탭이 말한 정상 로그아웃(바로 랜딩) 대신 “다시 로그인해 주세요” 대화상자가 뜬다. 영향은 대화상자 한 번이고(“나중에”면 로그아웃), 데이터 위험은 없다.
  - **다른 곳에서 끝난 세션**: 401 `SESSION_REVOKED`의 `DEVICE_REMOVED`·`REMOTE_SIGN_OUT`·`ACCOUNT_DELETED`도 `REPLACED_BY_NEW_WEB_SESSION`처럼 사유 한 줄 대화상자 뒤 랜딩이다(전에는 사유 없는 “다시 로그인” 뒤 목록이 로딩에 멈춤). 로그인한 탭은 다시 보일 때(최소 15초 간격)와 보이는 동안 1분마다 쿠키를 묻는다(위 질문 하나: 끝났으면 사유를, 다른 계정이 됐으면 그 계정을 따른다).
  - **탭 사이 일정 동기화**: 같은 브라우저 탭끼리 `BroadcastChannel('larmu:alarms')`로 “알람이 바뀌었다”만 알리고 다른 탭은 목록·계획을 다시 읽는다(서버 이벤트는 쓴 기기를 빼므로 같은 브라우저의 다른 탭은 몰랐다). 30초 넘게 숨었다 돌아온 탭도 다시 읽는다. 울림 리더도 계획을 다시 읽는다. 울림이 켜진 브라우저는 리더의 서버 이벤트(SSE)가 알린 다른 기기의 변경도 모든 탭이 바로 다시 읽는다.
  - **서버**: 스트림 답(`GET /events`)을 쓰는 중에 클라이언트가 끊으면(탭이 닫힘, 네트워크·프록시 끊김) StatusPages가 debug로만 남긴다(전에는 ERROR “unhandled”). 끊김 판정은 예외의 종류·문구가 아니라 **난 자리**로 한다(Codex M5, 2차 반려 뒤): 스트림은 `respondClientStream`으로 쓰고, 그 writer(`ClientWriter`)의 write/flush가 낸 I/O 오류만 `ClientGoneException`이 되어 debug다. 이 예외는 IOException이라, 끊긴 스트림에 StatusPages가 답하지 못해 Ktor가 엔진으로 넘겨도 엔진 로그(`logFailure`)도 debug로 남긴다(RuntimeException이면 엔진이 ERROR로 다시 남기는 것을 Netty 실연결 테스트로 확인). 그 밖의 실패(DB·파일 I/O, 다른 서비스 호출 — “Connection reset”·“Broken pipe” 같은 문구가 있어도, 스트림 안에서 나도)와 일반 응답 쓰기 실패는 ERROR(비식별화 로그, master `redacted()`)다. 이미 시작된 답(스트림)에는 500을 다시 쓰지 않는다. **한계**: 스트림이 시작된 뒤 난 서버 측 비-I/O 예외는 Ktor 엔진 로거가 메시지를 포함해 ERROR로 한 번 더 남긴다(master부터 있던 비식별화 틈, 이번 범위 밖). 요청 헤더 `X-Expected-User`(위 실행 취소)가 세션 계정과 다르면 409 `ACCOUNT_MISMATCH`(선택 헤더, 없으면 동작 그대로). 마이그레이션 없음, 서버 배포 필요(웹과 함께).
- **PRD 필수 안내 보강과 초대 열기(followup-023, 2026-12-04, 초대 열기는 사용자 결정 2026-12-03)**:
  - **웹 울림 화면**에 보조 알람 안내 한 줄(PRD 11 웹 보조 울림 과신 “울림 화면에 고정”). 상태 줄과 같은 `web.top.on`을 범위 선택 아래에 작게 둔다.
  - **철회된 브라우저(FR-031)**: 다른 브라우저의 로그인으로 끝난 대화상자는 제목(`web.end.replaced`) 아래에 “여기서 다시 로그인하면 그 브라우저가 로그아웃돼요”(`web.end.replacedAgain`)를 보인다(울리던 브라우저면 `web.ring.signedOutNoRing`도). 그 뒤 랜딩 → 로그인 화면은 원래 `web.login.limit`을 보인다. 재로그인 대화상자(그냥 401)도 웹 로그인이므로 버튼 앞에 같은 `web.login.limit`(무료 값)을 둔다. 새 문장 대신 재사용한 것은 로그인 화면과 같은 상황(로그인 직전)이라서다.
  - **`wso.replaced`** 괄호 중첩(“이전 브라우저(Chrome (Windows))”)을 없앴다: ko “이전 브라우저 {name}에서 로그아웃됐어요.”, en “Your previous browser, {name}, was signed out.”, ja 「{name}」. 시안 스냅숏(`design/final/js/i18n.js`)도 같은 커밋에서 고쳤다.
  - **첫 시작의 ‘초대 링크로 열기’를 뺐다.** 붙여넣기 시트는 함께 탭에만 있다(`wl.invite`는 그 버튼·시트 제목으로 남음).
  - **웹 초대 페이지 ‘앱에서 열기’**(Android 브라우저만, UA의 `Android`; 데스크톱·iOS·Chrome 데스크톱 사이트 모드는 숨김): `intent://larmu.app/invite#<token>#Intent;scheme=https;package=app.larmu;S.browser_fallback_url=<Play 주소>;end`(`web/src/groups/openInApp.ts`). 로그인 전후 모두, 웹 ‘가입하기’는 그대로다.
    - **토큰은 fragment로 넘긴다(앱 파서는 그대로).** Android `Intent.parseUri`는 data를 URI의 **마지막** `#`까지로 읽으므로 앱은 App Link와 같은 `https://larmu.app/invite#<token>`을 받고 `InviteRules.token`이 그대로 읽는다(인앱 → Chrome intent에서 쓰는 것과 같은 근거). `?t=` 쿼리로 넓히지 않은 이유: intent를 무시하고 주소를 직접 여는 브라우저가 있으면 쿼리는 요청에 실려 서버 로그에 남지만 fragment는 요청·`Referer`에 실리지 않는다. intent 자체는 네트워크 요청이 아니라 시스템에 넘기는 것이고, 앱이 없을 때의 대체 주소(Play)에는 토큰이 없다. 넣는 토큰은 `INVITE_TOKEN`(영숫자·`_`·`-`)만이라 intent 파서가 읽을 `#`·`;`가 없다.
    - **대체 주소**는 `https://play.google.com/store/apps/details?id=app.larmu`다. 스토어 공개 전(랜딩 `DOWNLOADS.play` 없음)에는 테스터가 아니면 Play의 “찾을 수 없음”이 보인다. debug 빌드(`app.larmu.debug`)는 열지 않는다.
    - **인앱 브라우저**(카톡 등 `inAppBrowser()`가 잡는 웹뷰): 버튼 아래 “안 열리면 다른 브라우저로 열어 주세요.” 한 줄. intent가 막히는지는 실기기(S24+ 카톡) 확인 몫이고, 로그인 전이면 그 아래에 기존 ‘브라우저로 열기’ 안내가 있다.
- **가져오기 전 회차는 계정이 울리지 않는다(S1-d9, 2026-11-29, 실사용 버그)**: 로그인 전 07:00에 울려 휴대폰에서 끈 알람(로컬이라 보고 안 됨)을 07:00:49에 가져오면, 회차 ID를 지키려고 기기의 effectiveAt을 그대로 쓰는 서버는 그 07:00 회차를 응답 없는 회차로 알았다. 그래서 새로 로그인한 웹이 지연 울림했고, 휴대폰도 로그아웃 뒤 재로그인(계정 namespace가 비워짐)하자 스냅숏에서 다시 지연 울림했다. 규칙(shared `RingingContract.ringable` 하나): 알람이 서버에 생긴 시각(`ringableFrom`, 가져오기의 서버 시각) 이전에 계획된 **지난** 회차는 기록(기기 로컬 원장, 또는 서버의 본인 상태)이 없으면 울림·지연 울림·놓침 대상이 아니다. 아직 오지 않은 회차(이 기기 시계로)는 시계가 서버보다 늦어도 빼지 않는다(울림을 빠뜨리지 않음). 서버 `/ring-plan`이 그 회차를 빼고, 정의(`AlarmDefinitionDto.ringableFrom`, 선택 필드)로 스냅숏·알람 목록·ALARM_UPSERT에 보낸다. 서버에서 만든 알람은 effectiveAt = 생성 시각이라 보내지 않는다. 회차 계획은 그대로라 기기는 그 회차를 계속 보고할 수 있다. Android 엔진 적용(`ScheduleTimeline.ringableFrom`을 저장·전달하면 `Reconciler`가 적용)은 Android 담당이다. PRD 7.2 `POST /imports` 행에 규칙을 더했다(개정 번호 그대로).
  - **후속(사용자 결정 2026-11-29)**: 하한은 `RingingContract.boundOf`로 겹친다. 하나는 알람의 `ringableFrom`이고, 하나는 그룹 알람 참여 시각 `optedInAt`이다(V7 `participations.opted_in_at`, 켤 때 기록·끄면 없음·새 가입 기간의 첫 참여도 새로, 기존 행은 null = 제한 없음). 마지막은 **웹 세션이면 이 브라우저의 울림 등록 시각**이다. 서버 `/ring-plan`이 이 하한 이전의 지난 회차를 본인 응답(`own_kind` ≠ NONE)이 없으면 **상한(200)을 세기 전에** 뺀다. 그룹 명령 fan-out이 쓰는 NONE 행은 응답이 아니다. FR-030 대조: 지연 울림은 “탭 잠재우기·종료·절전 뒤 복귀”이므로 **울림 등록된 채** 잠들었다 깬 탭이 대상이다. 새 로그인은 기기 행과 등록이 새로 생기고, 등록을 끄면 그동안 울리지 않는다(“등록이 풀리면 탭은 울림과 회차 목록 요청을 멈춘다”). 그래서 다시 켠 시각을 새 하한으로 둔다. 휴대폰이 이미 울리고 꺼졌지만 보고가 늦은 회차를 새 브라우저가 울리는 일도 대부분 사라진다. 등록된 채 같은 등록 요청을 다시 보내면 시각은 그대로다. PRD FR-030·7.1 Participation·7.2 `/ring-plan`에 같은 내용을 더했다.
- **기기 목록 정리(2026-12-02, devices-cleanup, S24+ 실기기 지적 “같은 폰 하나로 무료 3대가 다 찼다”)**: 문서와 다르게(또는 문서가 정하지 않아) 정한 것:
  - **기기 이름**: 앱이 보내는 이름은 휴대폰 설정의 기기 이름(`Settings.Global.DEVICE_NAME`, Galaxy는 “Galaxy S24+”)이고, 없으면 모델 코드(`Build.MODEL`)다. 서버 G3 규칙(제어·서식 문자 없음, 40 코드 포인트)으로 앱이 미리 다듬어 로그인이 이름 때문에 거절되지 않는다. 로그인할 때 보내고, 백그라운드 세션 갱신은 이름을 보내지 않는다(전에는 90일 갱신마다 웹에서 바꾼 이름을 모델 코드로 덮었다). 이미 등록된 행은 동기화 때 `PATCH displayName`으로 바뀌는데, 서버 이름이 없거나 모델 코드(이전 버전의 자동 이름)거나 이 앱이 마지막으로 보낸 이름일 때만이다. 웹에서 사람이 고른 이름은 그대로 둔다(`DeviceNameSync`). 기기 이름은 본인 기기 목록에만 보인다(G3 그대로).
  - **같은 앱 재설치는 같은 기기(Flyway V11 `install_key_hash`)**: PRD 7.2 “설치 멱등”을 재설치까지 넓혔다. 앱은 앱별 SSAID(`ANDROID_ID`, Android 8부터 서명 키·Android 사용자·기기 단위)와 패키지 이름의 SHA-256(`installKey`, 선택 필드)을 보낸다. 서버는 `HMAC(install-key-v1, userId:installKey)`만 저장해 계정 사이를 잇지 않는다. 새 `installationId`인데 같은 키를 가진 살아 있는 같은 플랫폼 행이 있으면 그 행을 넘겨받는다(installationId 교체, epoch 증가, 수신 상태 유지, 이전 세션 철회, 감사 `REINSTALLED`). 같은 패키지는 Android 사용자당 하나만 설치되므로 그 이전 설치는 이미 없다. 그래서 “자동 축출 없음”에 어긋나지 않는다고 봤다. 공장 초기화, 다른 폰, 업무 프로필, debug와 release는 키가 달라 각각 다른 기기다. 지운(revoked) 행은 넘겨받지 않는다. 키가 없는 이전 앱과 이전 행은 예전처럼 새 행을 만든다. 적용 상태는 epoch 단위라 넘겨받은 행의 예전 ACK가 “적용됨”으로 남지 않는다. Block Store(GMS 필요)와 FID(재설치 때 바뀜)는 쓰지 않았다. `allowBackup=false`라 installationId 자체는 재설치 뒤 복원되지 않는다. **배포 순서**: 서버의 `DeviceRegistration` 파서가 strict라 이 필드를 모르는 서버는 새 앱의 로그인을 400으로 거절한다. 서버(V11)를 먼저 배포한다. 개인정보 고지(Data safety “기기 또는 기타 ID”)에 “재설치 확인용 해시”를 넣어야 한다.
  - **한도에서 로그인하면 바로 알린다**: 전에는 플랜 한도에서 로그인하면 알람을 받지 않는 상태로 조용히 끝났다(기기 화면에 들어가야 이유가 보였다). 이제 로그인 직후 스낵바 “로그인했어요. 알람 받을 기기가 다 차서 이 기기는 아직 알람을 받지 않아요.”와 동작 “기기 정리”(기기 화면으로 이동)를 보여 준다(`SignIn.Done.receiving`, `SignInResult.Done.receiving`).
  - **목록에서 지우기**: 이 기기가 아닌 행은 앱과 웹 모두에서 확인 뒤 지운다(기존 `DELETE /devices/{id}`: 그 기기 로그아웃, 그 앱에는 SESSION_REVOKED DEVICE_REMOVED). 이 기기는 지우지 않고 설정의 로그아웃을 쓴다. 한도가 찼을 때 카드와 422 대화상자는 “안 쓰는 기기를 지우거나 다른 기기의 알람 받기를 꺼 주세요”(`lim.devRemoveBody`)를 보여 준다. 시안 키 `dev.limitTitle`·`dev.limitBody`·`lim.devBody`는 고치지 않고 앱·웹에서 쓰지 않는다.
  - **같은 이름 구분**: 목록에 같은 이름이 둘 이상이면 그 행들만 등록일(`dev.added` “{date} 등록”, `createdAt`)을 보인다. debug 빌드(`versionNameSuffix "-debug"`)에서만 debug 빌드의 행에 “(debug)”를 붙인다. release 사용자에게는 보이지 않는다. “이전 설치” 추정 표시는 하지 않았다. 같은 모델의 다른 폰일 수 있기 때문이다.
  - **앱 기기 화면 문구**: 정상 상태는 표시하지 않는다. 행 아래 줄은 문제(예약 실패 n개, 보내는 중 n개, 아직 보내지 못한 끄기)일 때만 아이콘과 원인 한 줄로 나온다(`ApplyStatusLine(cause=)`). 무료 플랜 줄(`app.plan.free`, 키 삭제)은 없앴다. 개수 “3 / 3”이 한도를 말한다. 마지막 접속은 다른 기기에만 “{ago} 접속”으로 보인다. 도움말은 이 화면에 나오는 두 상태와 90일 규칙만 남겼다. 웹 기기 표의 적용 상태 열은 그대로다.
- **다국어 S1 구조(PRD 개정 12, 사용자 결정 2026-12-02, [i18n-plan](i18n-plan.md) 6절 S1 결과)**: 언어 목록은 `ui-contract/i18n/languages.json` 하나(ko·en shipped, ja·zh-Hans·zh-Hant·es·de·fr draft),
  번역은 `ui-contract/i18n/l10n/<id>.json`(`src`=en 문장 SHA-256 앞 8자, 키 단위 en 폴백). 화면에 보이는 ko/en은 그대로다(문구 생성물 차이는 새 `lang.<id>`·`lang.native.<id>` 12키, `lang.note` 문장, 쓰는 곳이 없어진 웹 키 `web.site.langSwitch` 삭제뿐,
  공개 사이트는 hreflang `x-default`가 `/en/…`으로 바뀐 것뿐). 계획서와 다르게 정한 것:
  - Compose MP 1.9.3 리소스는 언어+지역만 본다(script 한정자 없음, 없는 복수형 범주는 `other`). 원칙은 “틀린 문자 체계를 보이느니 en”이다(리뷰 반려 2026-12-02).
    - 디렉터리: 지역 없는 `values-zh`는 두지 않는다. 간체는 `values-zh-rCN`·`-rSG`, 번체는 `values-zh-rTW`·`-rHK`·`-rMO`다.
    - zh-Hans와 zh-Hant는 반드시 함께 공개한다(`languages.json` 검사와 Gradle 생성기가 강제).
    - 판정: 문자 체계를 알 수 없는 중국어(`zh`, `zh-US`)는 en이다. 지역만 있으면 TW·HK·MO는 번체, CN·SG·MY는 간체다.
    - 앱이 언어를 적용할 때는 그 문자 체계의 디렉터리 지역을 붙인다(`LanguageTags.platformTag`: 번체는 시스템 지역이 TW·HK·MO면 그 지역 아니면 TW, 간체는 SG면 SG 아니면 CN).
      locales_config.xml도 이 태그(`zh-Hant-TW`)로 적는다.
    - 시스템을 따를 때(선택 없음)도 Android 모든 버전에서 Activity가 기본 로캘을 정규화한다(`AppLanguage.tagFor` → `LanguageTags.followSystem`, 내부는 `resourceQualifiers`).
      예: `zh-Hans-HK` → `zh-Hans-CN`, `zh-Hant-US` → `zh-Hant-TW`. Compose 리소스가 기본 로캘을 읽기 때문이다.
  - 언어 목록 표시는 계획의 “자국어 이름 + 보조 줄” 대신 지금 시안 키 방식(`lang.native.<id>` 한 줄, 예: `日本語 (일본어)`)을 언어마다 더했다. ko/en 화면이 바뀌지 않는다.
  - `src` 해시는 en 문장만(ko 변경은 낡음으로 보지 않음). ko 의미를 바꾸면 en도 함께 고친다. `strings.mjs --check`가 마지막 커밋 대비 ko만 바뀐 키를 경고한다.
  - 공개 언어의 낡음 허용은 CLI 플래그 대신 `languages.json`의 `allowStale: true`(커밋에 남음)다. 릴리스에서는 거부한다.
    - Gradle 생성기: 요청 태스크 이름에 release·bundle이 있을 때
    - 릴리스 APK 검사
    - `strings.mjs --check --release`
    - 웹 `LARMU_RELEASE=1 pnpm -C web build`
  - 웹 build는 `gen-strings`가 언어 검사(`checkLanguages`)를 돌려, 공개 언어의 누락·낡음이 있으면 실패한다.
  - draft 언어는 어디에도 실리지 않는다: Compose 리소스는 `-Plarmu.i18n.drafts=true`일 때만, 웹 사전은 `pnpm dev`(`gen-strings --drafts`)에서만, 엔진 `values-<android>`는 draft에 있으면 검사 실패(시스템 언어 사용자에게 바로 보이므로 공개 커밋에서 더한다). APK 검사는 draft 문자열을 `debug && -Plarmu.i18n.drafts=true`일 때만 허용한다.
  - 웹 언어 청크(ko·en 밖)를 못 불러오면 빈 화면 대신 en을 보이고, 1초부터 최대 1분 간격으로(온라인이 되면 바로) 다시 부른다.
  - 웹: 두 언어일 때는 지금 링크·버튼 그대로, 셋 이상이면 사이트는 `<details>` 메뉴, 앱 공개 화면은 `<select>`. 약관·개인정보처리방침은 ko·en만 만들고 다른 언어는 en으로 연결한다. 개발 서버만 `/login?lang=<draft>`를 연다.
  - 서버 `Labels.label`: 단어(월·요일·오전/오후)는 UI 언어로, 형식과 지역은 `formatLocale`로 쓴다. 웹 `intlLocale(lang, formatLocale)`과 같다(ko + en-US → ko-US).
    - UI 언어는 투영 API의 선택 쿼리 `uiLanguage`, 없으면 계정 값이다. 쿼리 `formatLocale`·`uiLanguage`는 길이 2..35와 언어가 있는 BCP 47만 받는다(400 `INVALID_LOCALE`).
    - 12시간제: 로캘의 짧은 시각 패턴에 `a`가 있으면 그 위치, 없으면 ko·ja·zh는 앞(`ah:mm`), 나머지는 뒤(`h:mm a`)다(JDK 17이라 skeleton API 없음).
    - 바뀌는 점: 계정 UI 언어와 형식 로캘의 언어가 다르면 라벨 단어가 UI 언어를 따른다(예: ko 계정 + en-US 형식은 “오후 3:00”).
      같은 계정은 ko/en 그대로다. 웹은 아직 `uiLanguage`를 보내지 않아 계정 언어로 나온다.
  - 글꼴: ja·zh는 본문을 시스템 글꼴로 쓴다(Compose `FontFamily.Default`, 웹 `:lang()`별 시스템 글꼴 목록).
    - 시각 숫자·다이얼·워드마크와 랜딩 큰 숫자만 Pretendard다(`AppTypography.numeralFamily`, 웹 `--w-font-num`, 뒤에 그 언어 글꼴로 폴백).
    - 오전/오후 글자(BigTime, TimeWheels)는 언어 글꼴이다.
    - 웹 `keep-all`은 `:lang(ko)`만.
  - S1에 넣지 않은 계획 항목(오케스트레이터 지시 범위 밖): 의사 언어 `en-XA`, 언어별 스크린숏 시트·잘림 단언, `docs/store/listing.json`.
  - 병합 때 맞출 것: **데스크톱(m10-desktop)** — 데스크톱 `LocaleFormat`의 ko 분기를 `PreviewLocaleFormat.DATE_PATTERNS` 같은 표로, 언어 적용(`Locale.setDefault`)은 `LanguageTags.platformTag`로, 설정 언어 목록은 `AppPrefs.LANGUAGES`(이미 공용), deb `fonts-noto-cjk` Recommends와 AppImage 지원 문서의 “시스템 글꼴” 문구.
    **lang-flicker(병합함, master 6dde94c)** — `ProvideAppLanguage(tag, layoutDirection)`는 기본 로캘이 바뀐 뒤 다시 그린다. 그 위의 `AppLanguage`를 `LanguageTags`로 합쳤다.
    - `set`: 앱 언어 ID만 받아 `applied(id)`로 적용한다. 빈 태그·모르는 태그·공개되지 않은 언어는 시스템 따르기다(`LocaleList.setDefault`가 빈 목록에 예외를 내므로).
    - `system`: 전체 태그를 `resolve`한다.
    - `followConfiguration`·`shown`·`wrap`: 시스템 따르기일 때 목록 첫 언어를 `followed`(`followSystem`)로 고친다. 나머지 언어는 두고, 중복은 뺀다.
    - `shown`은 선택을 `applied` 태그로 돌려준다. 그래서 `ProvideAppLanguage`의 태그가 적용된 기본 로캘과 같다.
- **다국어 S2 일본어 공개(2026-12-02, i18n-ja)**: ja를 shipped로 바꿨다(앱 언어 목록·locales_config·웹 언어 메뉴·공개 사이트 `/ja/`·`/ja/support/`).
  - 번역은 `ui-contract/i18n/l10n/ja.json`(1,619키 전부, 에이전트 번역 뒤 자체 검토)이고, 엔진 알림 문자열은 `values-ja`다.
  - Play 등록 문구는 `docs/store/listing.json` ja-JP에 있다.
  - 약관과 개인정보처리방침은 번역하지 않는다. ja 페이지는 en 정책으로 연결한다(본문은 2026-12-03부터 `docs/legal`, 문구 키 아님).
  - 언어가 셋이 되어 언어 전환은 메뉴다(사이트 `<details>`, 앱 공개 화면 `<select>`).
  - 교차 검토(다른 모델)는 오케스트레이터가 맡는다. 원어민 검토는 출시 후 1~2주 안(사용자 결정)이다.
  - 선행 작업:
    - 의사 언어 `en-XA`(draft 빌드·개발 서버 전용)
    - 언어별 시트와 잘림 단언(앱 `LanguageSheets`, 웹 `e2e/i18n-sheets.spec.ts`, 100%·200% 글자)
    - Play 등록 문구 원본
    - 웹의 투영 `uiLanguage`
  - 시트가 찾은 것:
    - 뒤쪽 버튼이 글자를 한 글자씩 짜부라뜨리는 행(울림 준비, 멤버): `AdaptiveTrailing`으로 공간이 모자라면 버튼을 글자 아래로 내린다.
    - 쉼표 목록 하드코딩: `app.days.join`으로 바꿨다.
  - 이 LXC에는 CJK 글꼴이 없어 Noto Sans JP를 사용자 글꼴(`~/.local/share/fonts/larmu-cjk`)로 두고 시트를 만들었다.
  - 교차 검토 반영(2026-12-02):
    - 가운데 점 `·`를 ko/en 원문까지 모두 없앴다(130키, 시안 스냅숏 i18n.js 128키 포함, 이제 `--check` 오류).
    - 보관을 アーカイブ로 바꾸는 등 번역 21항목을 고쳤다.
    - 릴리스는 drafts와 en-XA를 생성 단계에서 거부하고, 번들 검사도 한다.
    - 사이트 언어 메뉴를 접근 가능하게 했다.
    - 시트는 고정 화면 클리핑과 결합 문자열까지 본다.
  - 재검토 후속: 메뉴 이름 이중 이스케이프를 고쳤다. ja 웹은 구 단위로 줄을 바꾼다(`auto-phrase`). 한 글자 줄이 생기던 8키는 줄였다. 시트는 ja와 zh의 100%에서 한 글자 줄을 실패로 본다.
    - `/ja/`에 Google 공식 ja Play 배지와 ja og 이미지(`e2e/og-image.spec.ts`)를 넣었다.
- **Android 빌드 상향(P2, 2026-10-23)**: Android 빌드는 API 37 때문에 AGP 9.1.1·Gradle 9.3.1로 올렸고, 임시로 `android.builtInKotlin=false`·`android.newDsl=false`를 둔다.
  KGP 2.2.20은 공식 호환 범위 밖이며 P11에서 정리한다(근거·검증 [m4-sdk-changes](m4-sdk-changes.md), 순서는 [m4-m5-plan](m4-m5-plan.md) P11 — P10 전 권장, 늦어도 M4 종료 전).
  P2는 부분 완료: 로컬 검증은 통과, 에뮬레이터 API 35/36/37 회귀는 실험 VM 디스크·redroid 문제로 대기(통과 시 완료).
- **Android 빌드 플러그인 정리(P11, 2026-10-23)**: P2 임시 플래그 두 개를 지웠다. KMP 모듈(`:shared`·`:shared:storage`·`:shared:conformance`)은 `com.android.kotlin.multiplatform.library`,
  androidApp은 AGP built-in Kotlin. KGP는 AGP 9.1.1·Gradle 9.3.1을 공식 범위에 넣는 최소 버전 **2.4.20**(서버 포함), Compose MP Gradle 플러그인 1.9.1 → **1.9.3**(AGP 9 지원 명시, 앱 Compose 라이브러리는 같음),
  SQLDelight 2.1.0 → **2.3.2**(AGP 9 new DSL·built-in Kotlin 호환, androidx.sqlite 2.5.1 → 2.6.2). Ktor·Exposed 등은 그대로, 서버 `kotlin-reflect`는 Kotlin 버전(2.4.20)에 맞춤. 근거 링크·검증은 [m4-sdk-changes](m4-sdk-changes.md) 6절.
  **태스크 이름이 바뀌었다**: `:shared:testDebugUnitTest` → `:shared:testAndroidHostTest`, `:shared:assembleDebugAndroidTest` → `:shared:assembleAndroidDeviceTest`(AGENTS.md·CI 반영). 리뷰(alt2) 조건부 승인: **완료 조건에 P2 에뮬레이터 회귀의 `instrumented`·`direct_boot` 통과를 포함**(로컬 SQLDelight 시험은 JDBC라 ART 경로 미검증) — 기기 검증 대기.
- **UI 계약(P4, 2026-10-23)**: 토큰·문자열 단일 출처는 [`ui-contract/`](../ui-contract/README.md). 문서와 다르거나 문서가 정하지 않아 정한 것:
  **문구 원본은 `ui-contract/i18n/strings.json`**(키 → ko/en 짝, 키당 한 줄·정렬, 968키, 계획서의 836키는 작성 시점 수). 리뷰 승인 뒤 오케스트레이터 결정(2026-10-23)으로 i18n.js에서 옮겼고, `design/final/js/i18n.js`는 시안 스냅샷으로 얼려
  “시안 키가 계약에 있고 값이 같다”만 검사한다(계약 전용 키 허용, 추가 절차는 ui-contract/README). `{app}`은 쓰지 않고 Larmu로 적는다(플랫폼 치환 없음).
  Android 리소스 이름은 `.`·`-` → `_`(`region.ko-KR` → `region_ko_KR`), 기본 `values/`는 en·`values-ko/`는 ko(androidApp과 같음), `{name}` → `%N$s` 번호는 en 문장 첫 등장 순(`LarmuStringArgs`).
  엔진 strings.xml과 이름이 6개 겹쳐 **엔진 쪽 `ready_*`(6)·`scope_*`(2) 이름을 `diag_ready_*`·`ring_scope_*`로 바꿨다**(문구·위치 그대로). 블러 반경은 tokens.css에 없어 `css/app.css` 값을 넣었다.
  웹 CSS는 `.skyhost` 클래스 없이 `[data-sky]`·`[data-theme]`·`[data-noblur='1']` 속성 선택자이고, 스프링은 빌드 때 `--ease-<이름>: linear()`·`--dur-<이름>`으로 만든다(motion.js와 같은 값).
- **공유 UI 모듈(P10, 2026-10-23)**: `shared/ui`(android + desktop JVM, iOS 없음). 플래그 `-PenableDesktop`은 기본값이 enableAndroid를 따르고, 서버 전용 플래그(`-PenableAndroid=false -PenableIos=false`)에서는 모듈이 빠진다(Docker 빌드 영향 없음).
  검증 명령 추가: `./gradlew :shared:ui:desktopTest`(Android SDK 없이: `-PenableAndroid=false -PenableDesktop=true`). 문서와 다르거나 문서가 정하지 않아 정한 것: 의존은 아직 `:shared`만(`:shared:storage`는 쓰는 화면이 생길 때, 그때 settings의 storage include 조건에 desktop 추가 필요),
  androidApp이 지금부터 `:shared:ui`에 의존(APK 경계 검사 대상), 포트는 §1.6 이름만 둔 골격(메서드는 P5·A 작업에서 늘림), 데스크톱 가짜 포트는 desktopMain `PreviewPorts`. 문자열 왕복 테스트는 headless JVM에서 `getSystemResourceEnvironment()`가 AWT DPI를 읽어 실패하므로 컴포지션의 `rememberResourceEnvironment()`를 쓴다.
- **API 클라이언트(P9, 2026-10-23, 리뷰 alt2 승인)**: HTTP 응답 판정의 단일 출처는 shared `protocol/ApiStatus`(OK · REAUTH 401 · BACKOFF 무응답/408/429/5xx ·
  TERMINAL 403/404/410 · REJECTED 그 밖)다. storage `OutboxRouting`, Android/Desktop 클라이언트 `:shared:client`, 웹 `web/src/api`가 같은 규칙을 쓰고, 웹은 서버 테스트가 쓴 `ApiStatus.json` 골든과 대조한다.
  `:shared:client`는 `:shared`·ktor-client만 의존하고(원장은 `OutboxStore` 포트 뒤로) 서버 런타임에는 없다(BoundaryTest). 웹은 fetch·쿠키·메모리 CSRF·zod. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **계정 일치**: outbox 행은 그 계정(`OutboxStore.ownerUserId`)의 세션으로만 보낸다. 다른 계정이 로그인해 있으면 보내지도 기록하지도 않고 pass를 멈추며, 401 재인증이 다른 계정으로 끝나면 재전송하지 않는다(`SESSION_OWNER_CHANGED` —
    서버 영수증이 (user, Idempotency-Key) 단위라 다른 계정에는 새 쓰기가 된다). 철회 응답도 그 계정 것일 때만 받는다. 세션은 토큰·계정을 한 스냅숏(`SessionCredentials`)으로 넘긴다.
  - **프로세스당 하나**: `LarmuApi`·`ReceiveReadFence`·`OutboxSender`는 앱 프로세스마다 하나다. outbox pass는 Mutex로 겹치지 않고, 철회 응답은 열린(PENDING) 행만 반영한다(끝난 행에 다시 온 응답이 새 값을 덮지 않음, `markOutboxDone/Dead`·`fail()`도 PENDING에서만).
  - **기기 수신 값**(`alarmEnabled`, 서버 버전 없음): 같은 프로세스 안에서 수신 쓰기 응답(`finishWrite`)과 기기 읽기(`devices(store)`·`snapshot(store)`, `store` 필수)의 "확인+원장 반영"을 한 Mutex 아래 한 단계로 한다.
    끝난 쓰기보다 먼저 시작한 읽기는 반영하지 않고 다시 읽는다(3회 뒤 `STALE_READ`: BACKOFF·status null이지만 오프라인이 아님). 다른 기기·프로세스의 순서는 보장하지 않는다(수신 revision은 서버 Flyway라 사용자 결정 대기). `alarmDevices()`의 `alarmEnabled`는 표시 전용.
  - **재시도**: 2초부터 지수, 일시 실패 상한 10분·철회 거절 상한 6시간, jitter는 서버 워커와 같은 식(단계 상위 절반, s1-verification 10.6의 "full jitter"와 다름), `Retry-After`는 상한 안에서 따른다. 재로그인·재연결 때 열린 철회를 지금으로 당긴다(`resume()`).
  - **라우트 없는 kind**: `ALARM_WRITE`(편집 흐름 전)와 이 버전이 아는 철회 kind는 남기고, 그 밖의 모르는 kind는 DEAD(`UNKNOWN_KIND`)로 정리한다. `outbox.kind` CHECK 제약 때문에 모르는 kind는 다운그레이드 없이는 생기지 않는다.
  - `truncated`인 `/plan`·`/ring-plan`은 즉시 `from = to`로 이어 받아 합친다(ring-plan은 첫 쪽 `cursor`). ring-plan `userId`가 로그인 계정과 다르면 버린다(REAUTH). base URL은 HTTPS만(테스트·Tailscale 개발은 `allowCleartext`).
  - **웹 계약**: `WebContractTest`가 실제 라우트 응답 골든과 `manifest.json`을 `server/build/web-contract/`(생성물)에 쓰고 `pnpm -C web test:contract`가 zod로 읽는다. 필드 누락·타입 불일치·웹이 모르는 서버 필드, 골든이 shared commonMain·server main·테스트(TestEnv 포함)보다 오래된 경우 실패한다. CI는 같은 job에서 `:server:test` 바로 뒤에 돌린다.
    웹은 재로그인 뒤 옛 CSRF를 버리고 같은 키로 재전송한다. (2026-12-04 web-fixes 5차부터 재전송하지 않는다 — ‘세션 세대와 요청’.)
  - androidApp의 M3 seam(`ServerRoutes`·`ApiTransport`·`ApiOutboxUploader`, 엔진 `OutboxUploader` 포트)은 지웠다(호출처 없음, 철회 400을 TERMINAL로 보던 판정도 함께 사라짐). debug APK는 ktor-client만큼 약 2.7 MB 늘었다(R8 미적용).
- **웹 테마·공용 기반(P6, 2026-10-23)**: `web/src`의 `theme`·`i18n`·`router`·`layout`·`components`·`a11y`(구성은 [m4-m5-plan](m4-m5-plan.md) P6 상태). 화면(W1~W13)은 자리표시뿐이다. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **의존성**: 라우터는 직접 만들었다(페이지 4개 + `?peek=` URL 상태라 History API 저장소로 충분). 추가한 것은 테스트용 `jsdom`·`@testing-library/react`·`@testing-library/dom`(devDependencies, 정확 버전)뿐이다 — 컴포넌트를 role/aria로 찾아 검사하려고. 컴포넌트 테스트 파일은 `// @vitest-environment jsdom`, API 테스트는 node 그대로.
  - **하늘**: 단계는 브라우저 시계(시안 `phaseOf`: 밤 21–4·새벽 4–8·아침 8–17·황혼 17–21, 계정 표시 시간대는 `timeZone`으로 넘길 수 있음), 단계 목록·단계 테마·항상 어둡게 단계는 tokens.json. 전환은 등록 속성 CSS transition(1단계 1100ms, +450/단계 최대 2000, 같은 단계에서 테마만 바뀌면 420, 모션 줄이기 200)이고 시안 `MO.sky`처럼 중간 단계를 거치지는 않는다(시계로는 한 단계씩만 바뀜).
  - **블러 없음**(`data-noblur="1"`): 설정 끄기·`backdrop-filter` 미지원·`prefers-reduced-transparency: reduce` 중 하나. 언어·테마·블러 선택은 이 브라우저 `localStorage`(`larmu.lang`·`larmu.theme`·`larmu.blur`)이고 서버로 보내지 않는다. 언어는 저장값 > `navigator.languages`의 첫 ko/en > en(Android 기본 리소스와 같음).
  - **배너**: 우선순위 모바일 브라우저 > 로그아웃 > (울리기 켜짐 + 알림 차단) > 켜짐 > 꺼짐(시안 `W.banner`), 꺼짐·차단의 버튼은 기기 페이지로 간다. 입력은 `ShellStatusContext`(세션 W1·울리기 설정 W7이 채움, 지금은 로그아웃·꺼짐). 모바일 = UA Client Hints `mobile` 또는 `(pointer: coarse)`(태블릿 포함, W-D9).
  - **좁은 화면**: 768px 이하(1280px 화면의 200% 확대 포함)에서 내비는 배너 아래 줄, 표는 행마다 카드(명시적 table role로 의미 유지), 피크는 전체 화면 모달 시트(inert·Tab 가두기). 769–1099px에서 피크는 오른쪽 **모달 서랍**(리뷰 조건: 비모달로 겹치면 가려진 행·버튼에 포커스가 가서 WCAG 2.2 2.4.11 위반이고, 본문 패딩으로 비키면 769px에서 본문이 약 113px만 남는다), 1100px 이상만 시안대로 표 옆 비모달 열. 높이 560px 이하면 배너·내비 고정을 푼다.
  - **대화상자**: `<body>` 끝 자기 층, 나머지 페이지 `inert`, Tab 순환, Esc·바깥 누름은 `dismissible`일 때만(울림 대화상자는 끔), 닫히면 연 요소로 포커스. 역할 메뉴는 고르면 메뉴를 닫고 버튼에 포커스를 돌린 뒤 콜백(소유자 선택 → 확인 대화상자가 그 버튼으로 돌아옴). 피크 안에서 연 대화상자·메뉴의 Esc는 그 층만 닫는다(포털의 React 이벤트는 컴포넌트 트리로 거슬러 오르므로 피크는 자기 DOM 안의 키만 받는다). 배너 안 유리 버튼은 라이트 테마에서도 보이게 `--line-strong` 테두리(오케스트레이터 결정, 시안 반영 여부는 나중에 확인).
  - **글꼴·리플**: Pretendard Variable을 수정 없이 `web/public/fonts/`에 OFL 전문과 함께 둔다(디자인 사본과 같은 git blob이라 저장소 크기 그대로, 약 2 MB — 부분 집합은 W6). 리플은 시안처럼 누른 점에서 번짐(문서 하나에 위임 리스너, 모션 줄이기면 번짐 없음).
  - **문구 2개**(`web.skipToMain`·`web.placeholder`)는 오케스트레이터 지시로 웹 작업자가 strings.json에 직접 넣었다(ui-contract/README 1항 “Android 단독 쓰기”의 예외). 개발 전용 `/_catalog`(컴포넌트 카탈로그, `?sky=`·`?peek=`·`?dialog`)는 `import.meta.env.DEV`에서만 있고 운영 번들에 없다. 지금 보이는 URL로 다시 이동하면 history에 쌓지 않고 바꾼다. 계약에 없는 키(서버가 새 역할 값을 보낸 동적 키 등)는 예외 대신 키 문자열을 보여 주고 개발 모드에서 한 번 경고한다.
- **웹 v3 밝은 단색과 문구 정리(2026-12-01 사용자 결정, web-simple 브랜치)**: [design/web-v3](../design/web-v3/README.md) 1안과 [design/web-v2/simplify.md](../design/web-v2/simplify.md)를 따랐다. 위 P6의 하늘, 테마, 블러, 리플 항목은 웹에서 더 쓰지 않는다. `ThemeProvider`, `sky.ts`, `ripple.ts`를 지웠고, 남은 `larmu.theme`, `larmu.blur` 값은 읽지 않는다. 웹 역할 토큰은 `web/src/theme/web.css` 하나다. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **토큰 추가**: `--w-accent-hover`, `--w-hover`, `--w-scrim`, `--w-lift`(메뉴, 피크 서랍, 대화상자, 토스트에만 쓰는 그림자)를 더했다. 강조색과 링크는 tokens.json의 다크 `accent`와 라이트 `accent-ink`와 같아야 한다(`webTokens.test.ts`).
  - **랜딩 참여 그림**: v3 문서는 Android 참여 화면을 말하지만 design/final 스냅샷의 Android 그룹 화면에는 가운데점과 알약이 남아 있다. 그래서 같은 참여 스위치가 있는 웹 그룹 알람 탭을 휴대폰 폭(390px)으로 캡처했다. 앱 문구 정리(copy-diet)가 끝나면 Android 캡처로 바꿀 수 있다. 영어 캡처는 개발 목업의 한국어 이름을 영어로 바꿔 찍었다.
  - **로그인 한도 문장**: v3 문구는 “한 곳만”이지만 계약의 `.one` 규칙(ko는 기본형과 같아야 함)과 플랜 값 연결을 지키려고 “무료 웹 로그인은 {n}곳만 가능해요.”로 썼다.
  - **스위치와 그룹 카드**: 토글은 상태가 보이는 둥근 트랙을 유지했다. 그룹 고르기 카드는 12px 상자에 선택 색면이다. 일정 보기 전환(목록, 주간)도 그룹 탭처럼 밑줄 탭이다. 토스트는 진한 본문색 바탕이다.
  - **모션**: 메뉴, 피크, 서랍, 대화상자, 토스트만 120~180ms(`--w-dur-in` 180, `--w-dur-out` 120)로 움직이고 화면이 바뀔 때 본문이 페이드인한다. 모션 감소 설정에서는 이동 거리(`--w-move`)가 0이라 페이드만 남는다.
- **운영 랜딩 = 시제품 3(2026-12-02 사용자 결정, landing-v3 브랜치)**: `/`와 `/en/`을 [claude3](../design/web-v3/landing-motion/claude3/README.md)로 바꿨다. 캡처 목록, 다운로드 링크, 시안과 다른 결정은 [web/src/site/landing/README.md](../web/src/site/landing/README.md). 위 v3 항목과 다르게 정한 것:
  - **하늘과 상단 바**: 랜딩만 하늘을 쓴다. 앱과 정책 페이지는 그대로 밝은 단색이다(`noblur.test.ts`가 `site/landing/`만 뺀다). 어둡게(고정이나 시스템)는 모든 장을 앱 밤 하늘로 그리고, 상단바 달 버튼은 계정 화면과 같은 `larmu.scheme`에 저장한다. **2026-12-09(landing-v4 브랜치)**: 라이트는 히어로부터 푸터까지 아침 하늘(새벽빛 → 이른 아침 → 아침 파랑 → B2 웹 앱 하늘, `scripts/landing-sky.mjs` `MORNING`)이고 휴대폰 화면도 앱 라이트 캡처다. 상단 바, 버튼, 언어 선택(listbox), 질문, 푸터, 포커스 링, 스크롤바는 웹 v4 B2 디자인 시스템 값(`scripts/site-b2.mjs`, `--b2-` 접두사, 정책 페이지 컨트롤도)이다. `ui-contract/tokens.json`은 아직 B2가 아니라서 건드리지 않았고, B2가 들어가면 생성 토큰으로 바꾼다. B2와 다르게 한 것(라이트 포커스 링 색, 컨트롤 44px, 떠 있는 바의 면)과 이유는 [web/src/site/landing/README.md](../web/src/site/landing/README.md) “B2 디자인 시스템”.
  - **라이브러리**: three.js 0.187.0(MIT)과 Lenis 1.3.30(MIT)을 같은 출처 번들로 넣었다. three.js(143.9 KB gzip)와 3D 무대는 페이지가 한가해지거나 첫 스크롤 때 받는다. 모션 줄이기나 WebGL이 없으면 받지 않고 장마다 정지 그림을 보인다.
  - **다운로드 버튼**: 링크가 없는 동안 `href` 없는 `<a>`라 모양은 같고 눌러도 이동하지 않는다. 비활성 표시와 안내 문구는 없다. 주소는 `site-pages.mjs`의 `DOWNLOADS`.
  - **옛 랜딩 그림**: `public/site/`의 sched, schedm, join 그림은 랜딩이 더 쓰지 않지만 `design/web-v3/landing-motion`의 GPT 시안이 참조해서 남겼다. OG 그림(`og-*.jpg`)은 그대로 쓴다.
  - **라이선스 고지(Gemini 리뷰)**: 빌드가 출력에 들어간 패키지의 라이선스 원문을 `third-party-notices.txt`로 쓰고(`scripts/third-party.mjs`), 랜딩과 정책 페이지 바닥글이 링크한다. Google Play 배지는 공식 파일을 자르지 않고 그대로 쓴다.
  - **스크립트 없이**: `@media (scripting: none)`으로 3D 없는 정지 그림 배치와 글래스 상단바를 보인다(CSP 그대로, 따로 받는 파일 없음).
  - **문구**: 옛 랜딩 전용 키 7개(`web.site.hero.body`, `web.site.hero.webAlt`, `web.site.join.alt`, `web.site.join.s1`, `web.site.join.s2`, `web.site.android.title`, `web.site.android.short`)를 지우고 `web.landing.*`를 더했다. 제목, 로그인, 메타, 바닥글 키는 그대로 쓴다.
- **웹 로그인·일정(W1·W2, 2026-10-23)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) W1·W2 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **토큰 저장 0**: Firebase JS SDK(`firebase` 12.19.0 — 2주 된 13.x 대신 안정된 12.x 마지막, 로그인할 때만 받는 별도 청크)는 `inMemoryPersistence`로 쓰고 ID 토큰을 읽은 즉시 로그아웃한다 — 웹이 저장하는 토큰은 0이다(Firebase Auth 사용자·토큰도 남지 않음). 다만 Firebase가 요청 헤더용 heartbeat(날짜·UA, 토큰 아님)를 IndexedDB `firebase-heartbeat-database`에 남길 수 있어 W13에서 로그아웃 때 지운다(리뷰 L1: 처음 적은 “Firebase 상태 없음”은 정확하지 않았다). 세션은 서버 HttpOnly 쿠키, CSRF는 `ApiClient` 메모리. 빌드에는 `VITE_FIREBASE_*` 네 값(공개 웹 설정)만 들어가고, `VITE_API_BASE_URL`은 개발 서버에서만 읽는다(운영 빌드는 항상 `/api/v1`, `.env.local`이 실수로 실리지 않게).
  - **웹 가입**: W1 때는 앱에서 만든 계정만 받았다. 2026-10-23 사용자 결정으로 웹 가입을 허용했다 — 아래 “웹 가입·초대 수락”.
  - **로그인 버튼**: 시안 키 `web.google`은 “(시안)” 표시라 실제 문구를 새로 썼다. 처음엔 `web.googleSignIn`(“Google로 로그인”)이었고, 2026-12-02 리디렉션으로 바꾸며 `web.googleContinue`(“Google로 계속하기”)로 바꿨다. Google 공식 버튼 모양·G 로고는 상표라 넣지 않았다(출시 전 브랜드 지침 확인, W6/I4).
  - **401 재인증**: 팝업은 사용자 클릭이 있어야 하므로 자동으로 열지 않고 대화상자(“다시 로그인해 주세요”)로 묻는다. 같은 계정이면 막힌 요청을 같은 Idempotency-Key로 한 번 다시 보내고(2026-12-04 web-fixes 5차부터는 다시 보내지 않고 사람이 다시 누른다 — ‘세션 세대와 요청’), 다른 계정이면 보내지 않고 화면을 계정 키로 다시 그려(앞 계정 데이터 폐기) 알린다. “나중에”는 로그아웃 상태로. 다른 탭에 알리는 것은 W13.
  - **일정 데이터**: 표의 “다음 울림”과 주간 캘린더는 `/today`가 아니라 G11 `/plan`을 쓴다(`/today`는 참여 중인 알람의 24시간뿐이라 꺼진·참여 안 한 행과 주간 보기를 채울 수 없음). 둘 다 서버 projection이고 웹은 회차를 계산하지 않는다 — 캘린더는 주의 날짜 7개(지역 형식의 주 시작, `Intl` weekInfo)를 정하고 창을 앞뒤 하루씩 넓혀(UTC 자정, 9일) 받은 뒤 서버 `displayLocalDate`로만 배치한다. 서버가 꺼진 알람은 계획하지 않으므로 “꺼진 일정도 보기”는 참여 안 한 그룹 알람만 더한다.
  - **형식**: 서버가 준 시각·날짜만 `Intl`로 표시한다(말은 UI 언어, 날짜 순서·주 시작은 계정 `formatLocale`의 지역, 시각은 `displayZoneId`·`hourCycle`; 예 `en` + `ko-KR` → `en-KR`). 시간대 짧은 이름은 IANA 도시(`Los Angeles`), 긴 이름은 `Intl` longGeneric(`한국 표준시 (Asia/Seoul) · UTC+9`).
  - **적용 상태**: G1 `PENDING`→서버 저장, `SENT`→전달됨, `APPLIED`→적용됨, `FAILED`→실패, `OFF`→꺼짐, `UNKNOWN`→확인 전. 표의 한 줄 요약은 가장 나쁜 기기이고 확인 전을 적용됨보다 위로 둔다(서버가 아는 것보다 많이 말하지 않게). 웹에는 outbox가 없어 “저장 대기”가 없다. 표는 알람마다 `/alarms/{id}/devices`를 4개씩 받는다.
  - **409 비교**: shared `DefinitionMerge`를 TS로 옮기고(필드 6개, 요일+종료일 한 필드, 무효 기본 조합은 선택 요구) 같은 fixture를 vitest가 돌린다. “고른 대로 저장”은 최신 revision 위에(새 키), “다시 편집”·Esc는 시안 결정 H3·shared `DraftPolicy.reedit`대로 **원래 기준(base·baseRevision)과 내 초안을 그대로** 둔다 — 다시 저장하면 옛 revision이라 서버가 다시 409를 주고 비교 화면이 다시 뜨므로, 고르지 않은 값이 저장되는 일은 없다(리뷰 H1로 고침: 처음 구현은 기준을 최신으로 옮겨 겹친 필드를 내 값으로 덮었고, “시안대로 두면 덮는다”는 기록은 사실이 아니었다). 고른 결과가 최신과 같으면 PATCH 없이 “최신 그대로 두기”로 처리한다(L3). 이름 없는 수정자는 “언제”만(D5).
  - **피크 history**(W2 비고): 표에서 열면 push, 열린 채 다른 행은 replace, 닫기는 `history.back()`(그 항목을 지움 → 닫은 뒤 Back이 다시 열지 않음). 주소로 들어온 피크는 replace로 닫는다. 빈 이름은 서버 규칙(1~80자) 때문에 “알람”으로 저장한다.
  - **분 선택은 00~59 전체**(사용자 결정 2026-10-29, 시안·design/final README도 고침): 처음 시안은 Android 다이얼의 5분 스냅만 옮겨 5분 단위였다. 앱은 입력 칸·−/+로 아무 분에나 닿으므로 웹도 1분 단위로 둔다. 두 자리 표시라 select에 “37”을 치면 37분으로 간다(e2e `schedules.spec.ts`).
  - **W2에 없는 것**: 그룹 알람 참여 스위치(W4 — 표·피크는 “참여 중/참여 안 함” 글자만), 기기 “다시 보내기”. 두 메서드는 Kotlin P9 클라이언트(`LarmuApi`)에 있었고 웹 `client.ts`에는 W4(participation PUT)·W5(resync)에 더했다(계약 골든 함께), 범위·원격 받기 행(W4). “이 브라우저에서 울리기”는 계정별 브라우저 로컬(`larmu.ring.off.<userId>`)이고 울리기가 꺼져 있으면 “꺼짐(이 브라우저) · 켜기”(기기 페이지, W7).
  - 개발 전용 mock(`?mock`, `?mock=out`, `?mock=conflict`, `src/dev/mockApi.ts`)으로 서버 없이 띄우고 스크린숏을 찍었다. 운영 번들에는 없다.
  - **리뷰(alt2) 반려 반영**: 재로그인 중 교착(M1) — `/sessions/web`·`/sessions/revoke`의 401은 다시 로그인을 부르지 않고(웹 `client.ts`), 로그인 교환(Google → 세션 → profile) 중의 401도 그 교환의 답으로만 다룬다. `/plan`을 못 받으면 표는 “불러오지 못했어요”(“7일 안에 없음”과 구분, M2). 피크의 `/alarms/{id}/plan`도 표와 같은 view(표시 시간대·로캘·시간제, L2). 각 항목은 실패 테스트로 먼저 재현했다.
- **Compose 테마·공용 컴포넌트(P5, 2026-10-23)**: 구성·검증·APK 크기는 [m4-m5-plan](m4-m5-plan.md) P5 상태, 계약 규칙은 [ui-contract/README](../ui-contract/README.md) 7·8항. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **오버레이는 같은 창**: 시트·대화상자·스낵바를 M3 `ModalBottomSheet`·`Dialog`(별도 창)가 아니라 `LarmuRoot`의 오버레이 층에 그린다. 유리가 화면 내용을 흐려야 하고(별도 창은 그 배경을 받지 못함), 시안 모션(시트 spring(0.52, 0.82)·손잡이 96dp/0.6px/ms·예측형 뒤로 Y+28·.94)과 데스크톱 테스트를 한 경로로 두기 위해서다.
    모달이 열리면 뒤 화면은 inert(의미 트리 제거·포커스 진입 차단·스크림이 터치를 받음), 포커스는 시트 손잡이·대화상자 첫 버튼으로 간다. 오버레이 내용은 `LarmuRoot` 위치의 CompositionLocal을 보므로 `LarmuTheme`·포트는 `LarmuRoot` 위에 둔다.
  - **배경 블러는 직접 구현**(Haze 등 라이브러리 없음): `GraphicsLayer`에 하늘(내용의 유리용)과 하늘+화면(오버레이 유리용)을 기록하고 유리마다 그 부분을 RenderEffect로 흐린다. CSS `blur(L)`의 L은 가우스 σ라 RenderEffect 반경 r = (σ − 0.5) / 0.57735, `saturate()`는 ColorMatrix 체인(API 31+).
    API 29–30·lowRam·절전은 solid 토큰(절전은 실행 중 전환도 따름). 데스크톱은 블러 없음(PreviewPorts, M10에서 결정).
  - **의존성**: `material-ripple` 1.9.3(commonMain, 리플 노드만)과 androidMain `activity-compose`(예측형 뒤로·edge-to-edge) — 둘 다 이미 APK에 있던 라이브러리다. material3는 `:shared:ui`에 넣지 않고 컴포넌트를 직접 만들었다(시안 모양·모션). Compose MP는 1.9.3 그대로.
  - **앱 테마(2026-10-29, S24+ 첫 실행)**: application에 `Theme.Larmu`(플랫폼 `Theme.Material.NoActionBar`, AppCompat 없음) — 액션바 없음, 첫 프레임부터
    투명 상태·내비게이션 바(밝은 아이콘, 대비 스크림 없음, 컷아웃까지), 창 배경과 Android 12+ 시스템 스플래시 배경은 시안 첫 화면 하늘(`sky.dawn.s1` `#0A1130`)이라
    Compose가 그리기 전 흰·회색 깜빡임이 없다. 그 뒤 아이콘 색은 하늘 단계가 정한다(낮은 어두운 아이콘, 나머지는 밝은 아이콘 — `SystemBarsFollowSky`).
    울림 화면 `Theme.Larmu.Ringing`은 같은 테마에 전체 화면. 그 전에는 테마가 없어 기기 기본 테마의 액션바(“Larmu”)와 검은 상태바가 보였다 — 화면 확인이
    데스크톱 스크린샷과 Robolectric·Compose 테스트(창 장식 없는 호스트)로만 되어 실제 MainActivity 창에서 드러나지 않았다.
  - **글꼴**: 시안의 WOFF2는 Android 글꼴 로더가 읽지 못하고, 변환·부분 집합은 OFL Reserved Font Name 문제가 있어 같은 버전(1.309, cmap·글리프 수 동일)의 공식 `PretendardVariable.ttf`(pretendard 1.3.9, npm·GitHub 태그 sha256 `3090ccde…6e22` 일치)를 수정 없이 `composeResources/font/`에 넣었다.
    OFL 원문은 `composeResources/files/licenses/Pretendard-OFL.txt`(APK assets에도 들어감, 오픈소스 고지 화면은 A 작업 — 다른 라이브러리 고지와 함께 릴리스 전 필수).
    **압축하지 않는다**(리뷰 M1, `androidResources.noCompress += "ttf"`): 압축된 asset은 mmap이 안 돼 굵기마다 처음 쓸 때 6.7 MB를 메모리에 풀 수 있어서다. APK·설치 크기 +3.56 MB(release 34,202,587 B), 콜드 스타트·PSS는 기기 확인. 데스크톱 테스트는 글꼴을 비동기로 읽는 `Font(resource)` 대신 바이트로 만든 글꼴을 주입한다(빈 글꼴로 재면 잘림 검사가 거짓 통과).
  - **Java 리소스 사본 제거**: Compose MP 1.9.3 Android는 문자열·바이트를 assets에서 먼저 읽고(없을 때만 클래스로더), 글꼴은 assets에서만 읽는다(`components-resources-android` 바이트코드 확인) → androidApp `packaging.resources.excludes += "composeResources/**"`. `:shared:ui`에는 androidHostTest가 없어 영향이 없다(생기면 클래스로더 사본에 기대지 않게).
  - **하늘·색**: 보간은 CSS와 같은 premultiplied sRGB(Compose `lerp`는 Oklab), 시안 motion.js처럼 방향 없으면 짧은 길(동률은 앞으로), 테마 변경은 바로 420ms, 블러 on/off는 즉시 바뀐다. 스위치 light 꺼짐 손잡이 `#5A6185`는 app.css 리터럴이라 토큰이 아닌 `AppColors.switchKnobOff`에 뒀다.
  - **적용 상태 ‘확인 전’**(UNKNOWN): 시안 규칙대로 호·해·체크 없는 1dp 회색 트랙, 문구 `st.unknown`(ko “확인 전”, en “Not confirmed yet” — 시안 README 규칙 문구)·`st.d.unknown`(en은 새로 씀)을 계약에 추가했다. 스낵바 시간(동작 있음 5.2s·없음 3.4s)은 접근성 서비스가 켜져 있으면 권장 시간으로 늘린다. **동작 있는 스낵바는 10s**(M3 Long, DI-07 2026-12-02 S24+: 200%에서 5.2s 안에 실행 취소를 누르지 못했고, 사라진 직후 같은 자리 탭이 아래 카드 스위치를 꺼 버렸다). 스낵바 자체가 탭을 받아 아래로 넘기지 않고(M3 Surface처럼), **시간이 다 돼** 사라진 뒤 1s 동안만 같은 화면·같은 자리 탭을 흡수한다(유령 탭). 실행 취소를 눌렀거나, 밀어서 닫았거나, 다른 스낵바로 바뀌었거나, 화면이 사라져 취소됐으면 흡수하지 않고, 다른 화면(라우트)이나 다른 위치(탭 바 유무)로 가면 바로 푼다. 옆으로 밀면 닫히고(TalkBack은 닫기 동작), 오늘의 토스트는 떠 있는 것을 기다리지 않고 바로 바꾼다(연속 토글). 연속 삭제 합치기는 그대로.
  - **카탈로그**: debug 소스셋의 `ComponentCatalogActivity`(런처 “Larmu Catalog”)이고 release APK에는 없다(경계 검사). 라벨은 개발용 영문이다 — `Res`는 `:shared:ui` 내부로 두고(화면은 모두 그 모듈) 카탈로그는 공개 API(`LarmuText`·`UiText`)로만 계약 문구를 쓴다.
  - **Direct Boot 문자열**(리뷰 M5): Compose MP는 문자열을 자기 ContentProvider가 저장한 컨텍스트로 읽는데 그 provider가 directBootAware가 아니라 잠금 해제 전에는 공유 UI 문자열이 모두 실패한다.
    androidApp manifest에서 provider를 `directBootAware="true"`로 병합했다(`tools:node="merge"`). provider는 컨텍스트를 저장만 하고 라이브러리는 그 컨텍스트로 APK assets만 연다(1.9.3 바이트코드) — CE 저장소를 건드리지 않는다.
    `LarmuApp`에서 `AndroidContextProvider.ANDROID_CONTEXT`에 기기 보호 컨텍스트를 넣는 방식이 CE 위험은 더 작지만, 그 클래스가 Kotlin `internal`(바이트코드만 public)이라 리플렉션·가시성 억제가 필요하고 업그레이드·R8에서 조용히 깨질 수 있어 고르지 않았다. Compose MP를 올릴 때마다 다시 확인한다(A5 착수 조건).
  - **리뷰 반영(alt2)**: 겹친 모달은 가장 위 모달 아래 오버레이까지 inert(M2), 시트 여백은 키보드∪내비게이션 바이고 스크롤 영역 밖(M3), 닫으면 `returnFocusTo`로 포커스 복귀(L1).
    하늘 전환은 재합성 없이 다시 그리기만 한다(M4): 움직이는 잉크·유리·선은 `LiveColors`(ColorProducer)로 그릴 때 읽고 `LocalAppColors`는 목표 테마다 — 컴포넌트는 움직여야 할 색을 `LiveColors`로 넘긴다. 포트는 remember한 인스턴스 하나를 넘긴다(새 객체는 정적 local을 바꿔 전체를 재합성).
  - **A1 결정(리뷰 L5)**: 내용 층 유리는 하늘만 흐린다(유리는 자기가 든 배경을 기록할 수 없음). 스크롤 내용 위에 뜨는 떠 있는 탭 바·FAB 유리는 `Overlay` 비모달 층(하늘+화면 배경)에 둔다. 시트 유리 배경에는 스크림이 빠지지만 시트 채움 알파가 .90~.94라 차이는 작다.
  - **이관**: R10(앱별 언어, 위 P5 상태), `(s)`·수량 두 개 시안 문구의 복수형, 세그먼트 화살표 키, 기기 확인(m4-m5-plan P5 “기기 확인 항목”, 블러는 API 31+ 저사양 기기 — R7).
- **웹 그룹·참여(W3·W4, 2026-10-23)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) W3·W4 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **참여 쓰기**: 웹 `client.ts`에 `setParticipation`을 더했다(Kotlin `LarmuApi.setParticipation`과 같은 PUT·본문 전체·`baseRevision`). 나가기는 지금 값을 그대로 보내고(서버가 두 원격 동의를 철회), 다시 참여할 때는 동의 없음·범위 SELF로 보낸다 — 서버는 나간 행을 동의 꺼짐으로 보므로 옛 허용을 되풀이하면 웹 허용으로 거절된다(403 `WEB_GRANT_NOT_SUPPORTED`). 409는 서버의 `participation`을 그대로 보여 주고 “다른 곳에서 먼저 바뀌었어요” 안내만 한다(D6, 대신 다시 보내지 않음). 스위치는 서버 응답 뒤에만 바뀐다.
  - **일시정지 알람의 참여**: 알람이 꺼져(일시정지) 있어도 표·피크·그룹 알람 탭의 참여 스위치를 켜고 끌 수 있다(오케스트레이터 결정 2026-10-23 — 나가기는 안전한 쪽이고 참여에 막을 이유가 없음). W4 첫 구현은 꺼진 알람의 스위치를 막았었다.
  - **역할·공개 실패**: 역할 바꾸기·소유권 넘기기가 403(소유자 아님)·404(그 멤버 없음)·422(`GROUP_ARCHIVED` 보관된 그룹)면 이유별 문구(`web.mem.notOwner`·`web.mem.gone`·`web.grp.archivedNoChange`)를 보이고 그룹 상세와 그룹 목록을 다시 불러온다(화면의 로컬 덮어쓰기도 버림). 응답 공개 409도 “다른 곳에서 먼저 바뀌었어요” 뒤 다시 불러온다(새 `shareRevision`).
  - **동의 끄기 문구**: 서버 철회 응답에는 무효가 된 대기 명령 수가 없어서, 앱 문구(`web.revokedToast`의 `{n}건`) 대신 수 없는 웹 문구 `web.revokeDone`을 쓴다.
  - **현황**: 오늘(표시 시간대) 회차를 모두 보이고, 행은 서버가 준 것(내 행 + 공개 멤버)만, 내 행이 비공개면 “나만 보여요”. 스누즈 횟수·명령 보낸 사람은 이 화면 응답에 없어 “스누즈 · 시각 · 본인/그룹 명령 적용”까지만 쓴다.
  - **G9b 안내 문구**: 사유가 `TRANSFER`(직접 넘김·나가며 고름)와 이름 없는 `AUTO_LEFT`에 맞는 시안 문구가 없어 웹 키(`web.own.transferBy`·`transferAnon`·`leftAnon`)를 새로 썼다(Android도 쓰려면 공용 키로 옮긴다). 이미 떠난 이전 소유자의 이름은 서버가 주는 대로 보인다(design Q2 미결, 코드에 TODO). “확인”은 서버 상태가 없어 브라우저 로컬(`larmu.ownerSeen.<userId>.<groupId>` = 그 변경 시각).
  - **초대**: 기본 **7일 + 1회**(오케스트레이터 결정 2026-10-23 — 서버 기본 24시간 대신 시안 문구 “7일 뒤 만료”, `ttlHours: 168`은 서버 최대; 여러 번 쓰는 링크가 새면 위험이 커서 횟수 기본은 1). 사용 횟수는 선택 상자로 1~남은 자리(20 − 멤버 수)에서 고르고, 남은 자리가 0이면 만들기를 숨기고 “자리 없음”을 보인다. 응답이 없던 만들기(네트워크·5xx·429)를 다시 누르면 같은 멱등 키로 보내 링크가 두 개 생기지 않고, 링크가 만들어지거나 확정 거절이면 다음 누름은 새 키다. 토큰은 만든 응답에만 있어 그때 한 번 보이고 목록에는 메타데이터만. 링크는 결정대로 `https://larmu.app/invite#<token>`(개발 서버에서도 같은 주소). 복사 실패면 주소 칸을 선택해 둔다. `index.html`에 `<meta name="referrer" content="no-referrer">`(헤더 `Referrer-Policy`는 W13 Caddy).
  - **초대 수락**: 2026-10-23 사용자 결정으로 웹에서도 받는다 — 아래 “웹 가입·초대 수락”.
  - **승계 미리보기**: W3에는 웹 나가기 흐름이 없어(시안에 웹 화면 없음) `/succession-preview`를 부르지 않는다. W5 계정 삭제에서 소유자만·흐름당 한 번 부른다(사용자당 시간 20회, 아래 W5).
  - **구슬 색**: 시안의 6색을 웹 코드에 두었다. 색 없는 옛 그룹은 그룹 ID 끝 16진수 4자리 mod 6(모든 클라이언트가 같은 규칙을 써야 같은 색) — **M4 Android 그룹 화면 전에 ui-contract로 옮긴다**.
  - **웹 그룹 만들기·나가기**: 지금 범위 아님(시안에 웹 화면 없음, W5 이후 사용자 결정).
  - **복수형**: i18n 로더가 `{n}`이 숫자이고 `.one` 키가 있으면 `Intl.PluralRules`로 고른다(ui-contract/README 8항).

- **웹 기기·계정·데이터(W5, 2026-10-23)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) W5 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **기기 받기 켜기·끄기**(오케스트레이터 결정 2026-10-23): 시안 web-devices대로 웹에서도 다른 기기의 받기를 켜고 끈다(`PATCH alarmEnabled`, 끈 기기는 G4 `DEVICE_DISABLED`로 앎). **D9는 알람별 범위·원격 수신 동의에 대한 결정이고 기기 받기(FR-004·FR-008)에는 적용하지 않는다.** 한도를 넘는 기기를 켜면 422 대화상자(“알람 받을 기기는 {n}대까지예요” — 개정 8부터 플랜 값, 무료 3대·이전 5대, `422 DEVICE_LIMIT_EXCEEDED`, 자동으로 빼지 않음): 목록이 이미 한도면 보내기 전에, 서버가 422로 답해도 같은 대화상자. 끄기는 시안대로 확인 없이 바로(W5 첫 구현의 “끄기만 + 확인 대화상자”는 이 결정으로 바뀜).
  - **기기 이름(G3)**: 모든 내 기기 행에서 바꿀 수 있다(웹 행 포함). 서버 규칙(앞뒤 공백 제거, 1~40 코드포인트, 제어 문자 금지)을 먼저 검사하고 400 `INVALID_DEVICE_NAME`도 같은 안내. 이름이 없으면 플랫폼 이름(“Android 기기”, “웹 브라우저”). `PATCH` 응답에는 G1 개수(`pendingAlarms`·`failedAlarms`)가 없어 목록 값을 유지한다.
  - **다시 보내기(G12)**: 웹 `client.ts`에 `resyncDevice`(Kotlin `LarmuApi.resyncDevice`와 같은 POST·본문 없음·멱등 키, 204). 기기 화면은 받기 켜진 휴대폰 중 실패·대기 알람이 있는 행, 일정 피크 기기 표는 시안대로 `FAILED` 행에만. 응답 없던 누름의 재시도는 같은 키, 429는 “기기마다 10분에 3번”. 골든 `ApiError.resyncWeb`·`ApiError.resyncOff`.
  - **웹 행(W-D7·O1)**: “보조 알람 · 탭이 열려 있을 때만”, 받기 칸 “{n}대에 안 셈”(개정 8부터 플랜 값, 무료 3), 적용 칸 “—”. “이 브라우저”는 지금 세션의 웹 행에만 붙는다. 기기 화면의 “이 브라우저에서 울리기” 패널은 W7.
  - **본인 확인(D8)**: Google 팝업은 로그인과 같은 코드로 열고, 받은 토큰은 `POST /sessions/reauth`로 보낸다. **`/sessions/web`을 다시 부르지 않는다** — 서버는 새 웹 세션에 재인증 시각(`reauth_at`)을 세우지 않고 웹 기기 행만 하나 더 만든다. 그래서 웹 `client.ts`는 401 `REAUTH_REQUIRED`·`REAUTH_STALE`(그리고 삭제 상태 조회)에서 재로그인 대화상자를 띄우지 않고 그 답을 화면에 돌려준다. `/sessions/reauth` 자체는 401 `UNAUTHENTICATED`(세션이 끝남)일 때만 세션 재로그인으로 넘긴다(리뷰 L2; `REAUTH_STALE`·잘못된 토큰은 그 답). 재인증 창(로그인 시각 + 10분)은 메모리에만 두고 30초 앞서 다시 묻는다. 다른 Google 계정이면 403 `REAUTH_SUBJECT_MISMATCH` 안내. 시안의 `reauth.body*`에는 “(시연)”이 들어 있어 웹은 새 키 `web.reauthExport`를 쓴다(삭제는 `web.delBody`).
  - **내보내기**: 본인 확인 → `POST /account/export`(202) → 상태(`/status`, 재인증 불필요)를 3초(20회 뒤 10초) 간격으로 읽고 READY면 파일을 받아 **서버가 보낸 그대로** `larmu-export.json`으로 저장. “다시 받기”는 링크가 살아 있는 15분 안에서, 10분 재인증 창이 지났으면 다시 묻는다(D8). 15분이 지나면 “링크가 만료됐어요” + “다시 인증”(새 작업). 진행 중 작업이 있으면(422 `EXPORT_IN_PROGRESS`) 안내만. 본인 확인 뒤에도 `REAUTH_REQUIRED`가 오면 “본인 확인이 끝나지 않았어요. 다시 확인해 주세요.”와 “다시 시도”(같은 파일을 다시 받기, 리뷰 L3). 파일명 날짜는 W6.
  - **계정 삭제 흐름**: 시안은 계정 화면을 열면 소유 그룹별 선택 상자가 보이지만, 승계 미리보기가 Owner 전용·사용자당 시간 20회라 **“계정 삭제”를 누를 때 흐름을 시작**하고 그때 부른다. 받은 미리보기는 이 페이지에 그룹별로 기억해 취소 뒤 다시 시작해도 다시 부르지 않고, 그 그룹의 멤버 구성(누구·역할)이 바뀌었을 때만 다시 받는다(서버도 그때만 다시 계산, 리뷰 L1). 실패·한도 초과로 받지 못한 미리보기는 기억하지 않는다. 기본 선택은 “자동 · {이름}”(미리보기 결과), 보관이면 “자동 · 받을 사람 없음(보관)”, 미리보기가 실패하면 “자동 · 관리자 → 멤버 가입 순”. 보낼 때는 **화면에 보인 승계자(자동 포함)를 `successors`에 명시**한다(보관·알 수 없음은 보내지 않음 → 서버의 그때 규칙).
  - **승계자 무효**: 서버는 계정 삭제에서 무효한 지정을 자동 규칙으로 대체한다(s1-verification 3절, 삭제를 막지 않게). 웹은 본인 확인 뒤·요청 직전에 그룹 목록과 멤버를 다시 읽어, 보인 사람이 더는 멤버가 아니면 요청하지 않고 “다시 골라 주세요”, 소유 그룹이나 미리보기 결과가 바뀌었으면 다시 확인하게 한다(재인증 창 안이면 두 번째 누름은 팝업 없이). 거절된 요청(응답이 있음) 뒤에도 고른 값은 그대로이고 버튼을 다시 누르면 다시 보낸다. 삭제 진행 중·30일 미접속처럼 웹이 볼 수 없는 무효는 서버 자동 규칙을 따른다.
  - **응답 없는 삭제 요청(리뷰 M1)**: 서버는 삭제를 받는 즉시 그 계정의 세션을 모두 끊으므로, 응답만 잃은 요청을 같은 키로 다시 보내면 영수증 재생 전에 401이 된다. 그래서 응답이 없거나(네트워크·408·5xx) 결과를 모르는 요청이 있으면 “접수됐는지 알 수 없어요” + “다시 시도”(**같은 본문·같은 키**, 미리보기·선택은 그대로)를 보이고, 그동안 오는 401은 세션 재로그인 대상에서 뺀다. 다시 보낸 요청이 202면 접수, `REAUTH_REQUIRED`면 세션이 살아 있으니 본인 확인 뒤 다시 보내고, 그 밖의 401이면 “삭제가 접수됐을 수 있어요” + “로그아웃”(로그인 화면에 “다시 로그인해 보세요. ‘삭제 중이라 로그인할 수 없어요’가 나오면 접수된 것…”). 그 401을 받은 뒤에는 상태 토큰을 얻을 길이 없다(로그인하면 `ACCOUNT_DELETION_PENDING`).
  - **삭제 접수 뒤**: 계정의 모든 세션이 끝나므로 재로그인 대화상자를 띄우지 않고(다른 화면의 401은 “불러오지 못했어요”), 작업 ID와 일회용 상태 토큰은 세션 메모리에만 둔다. 삭제 중인 계정은 로그인할 수 없어(`ACCOUNT_DELETION_PENDING`) 시안 공용 문구 `del.webToo`(“웹에서 로그인해 진행 상태를 볼 수 있어요”)는 사실이 아니므로 웹은 쓰지 않고, 접수 화면에 `web.delStatusHere`(“진행 상태는 이 화면에서만 볼 수 있어요. 화면을 닫거나 로그아웃해도 삭제는 계속 진행돼요.”)를 둔다(오케스트레이터 결정 2026-10-23; `del.webToo` 수정은 Android 몫, m4-m5-plan A8). 4단계는 접수·접근 철회(완료), 서버 데이터 삭제(`SERVER_DATA_DELETED`면 완료, 아니면 “진행 중 · 7일 이내”), 꺼진 기기 정리(“연결되면 진행”, 서버가 추적하지 않음). 상태는 15초 간격 최대 40번. “확인 · 로그아웃”으로 로그인 화면(“계정 삭제를 시작했어요 · 이 브라우저는 로그아웃했어요”).
  - **문의·운영자(D7)**: 운영자 “개인 개발자 운영 · 이름은 출시 전 입력”, 문의 이메일·개인정보 처리방침 “출시 전 입력”(시안 `set.*` 문구). 실제 이름·이메일은 출시 전 사용자 입력.
  - **페이지 청크**: 일정(첫 화면) 밖의 그룹·기기·계정 페이지는 지연 로딩(첫 청크 496 → 484 kB, W5를 넣으면 500 kB 경고를 넘었음). 청크가 늦게 와도 페이지가 붙은 뒤 그 `<h1>`로 초점이 간다(`App.tsx` `Arrived`).
  - **상대 시각**: 1분 미만은 Intl의 “현재 분”/“this minute” 대신 “지금”/“now”.
- **앱 골격(A1, 2026-10-23)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) A1 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **내비게이션은 직접 구현**(계획 §1.6의 JetBrains navigation-compose 대신): 시안의 예측형 뒤로는 손가락 쪽 가장자리(X ±20)·모서리 36·이전 화면 미리보기·가장자리 화살표를 진행률로 그리는데, NavHost는 뒤로 콜백을 스스로 소유해 화면에 가장자리·진행률을 주지 않는다.
    대신 `SeekableTransitionState` 하나로 push/pop/tab 전환과 제스처를 같이 처리한다(공유 요소는 2026-12-01 제거). 스택은 작다(탭 루트 3개 + 몇 화면, 탭 전환은 스택 비움). 항목별 SaveableState·owner는 호스트가 두고(owner는 Activity 범위 ViewModel 안이라 설정 변경에도 유지), 스택은 `rememberSaveable`로 프로세스 종료 뒤 복원한다. 외부 진입(알림·초대 링크)은 A5·A6 착수 조건(m4-m5-plan 5.5 O9: singleTop·`onNewIntent`·`LarmuApp(pendingRoute)`, 복원 스택 위에 적용).
  - **ViewModel**: JetBrains `lifecycle-viewmodel-compose`·`lifecycle-runtime-compose` 2.9.6 — Compose MP 1.9.3이 이미 쓰는 lifecycle 계열이라 새 계열이 아니고, Android에서는 이미 APK에 있는 androidx.lifecycle이다. desktopTest에는 `kotlinx-coroutines-test`(Main 디스패처)만 더했다.
    **ViewModel에는 앱 수명 객체만 넣는다**(엔진 포트, 이후 원장·API 클라이언트). Activity에 묶인 포트(권한·공유·햅틱·연결 콜백)는 화면이 `LocalPlatformPorts`에서 읽는다 — 아니면 설정 변경 뒤 옛 Activity를 붙잡는다. 포트 묶음은 remember한 인스턴스 하나로 넘긴다.
  - **항목별 owner(리뷰 M-a)**: 스택 항목마다 ViewModelStore·SavedStateRegistry·Lifecycle을 가진 `NavEntryOwner`를 둔다(Navigation의 NavBackStackEntry와 같은 역할). 화면 ViewModel은 `createSavedStateHandle()`을 쓸 수 있고, 그 값은 항목의 SaveableState로 저장돼 프로세스 종료 뒤 돌아온다. Lifecycle은 맨 위만 부모(Activity) 상태를 따르고 스택 아래·전환 중·보이지 않는 탭 루트는 CREATED라, `collectAsStateWithLifecycle`·`LifecycleResumeEffect`는 보이는 화면에서만 돈다. 설정 변경으로 Activity가 DESTROYED가 돼도 항목은 CREATED로 남아 새 Activity를 따른다 — DESTROYED는 항목이 스택에서 빠질 때와 저장소가 정리될 때만(재확인 R1). 의존 추가: JetBrains `lifecycle-viewmodel-savedstate` 2.9.6·`savedstate-compose` 1.3.6(Compose MP 1.9.3이 이미 해석하는 계열, Android에서는 APK에 있는 androidx 것).
  - **뒤로 연타(리뷰 L5)**: 제스처 확정은 바로 pop하고 남은 확정 애니메이션은 뒤에서 마저 그린다. 그 사이 온 뒤로도 각각 pop한다(두 번 = 두 화면). 오프라인 사유 스낵바는 같은 문구가 표시·대기 중이면 다시 넣지 않는다(L2).
  - **화면 전환 하나, 공유 요소·개별 진입 모션 없음**(2026-12-01 사용자 결정 “+ 버튼 → 다이얼 애니메이션도 지우고 화면 애니메이션 전환 파편화된 거 전부 통일해. 알람 누르면 무슨 텍스트 올라가는 것도 통일성 없고 다른 것도 다.” — FAB → 다이얼 morph를 두 번 고친 뒤에도 S24+에서 “+” 깜빡임). 시안 모션 표와 다르게 정한 것(design/final README 모션 스펙에도 적음):
    ① **모든 화면 이동(push·pop·탭)이 한 전환**: M3 shared axis X — 두 화면이 X로 24dp를 300ms `(.2,0,0,1)`에 함께 움직이고(들어오는 화면 +24 → 0, 뒤로·왼쪽 탭이면 −24 → 0, 나가는 화면은 반대쪽으로), 나가는 화면은 처음 90ms `(.4,0,1,1)`에 사라지고 들어오는 화면은 나머지 210ms `(.05,.7,.1,1)`에 나타난다(fade through — 투명한 두 화면의 글자가 겹치지 않게). 방향만 다르다: push·오른쪽 탭은 앞으로, pop·왼쪽 탭·다른 탭 루트로 나가기는 뒤로. 토큰은 `Motion.SCREEN_MILLIS`·`SCREEN_OUT_MILLIS`·`SCREEN_SHIFT_DP`(`screenFadeIn`/`screenFadeOut`), 적용은 `LarmuNavHost`의 `screenChange` 한 곳. 전에는 push Y+28 / pop Y−12 / 탭 X±24에 나감 150~190ms·들어옴 nav 스프링 621ms(60~70 지연)로 경로마다 달랐다. 진행 중인 전환을 바로 되돌리면(push 중 뒤로, 떠난 탭 다시 선택) 새 전환이 아니라 지금 자리에서 지난 만큼 거꾸로 재생하고 탭 바·FAB도 돌아오는 화면의 페이드를 그대로 따른다(리뷰 2026-12-01: 새 전환으로 받으면 화면이 몇 프레임 0까지 사라졌다 돌아왔다).
    ② **공유 요소 전부 제거**: 카드·그룹 알람 줄 시각 → 편집기 시각, 함께 구슬 → 그룹 구슬, FAB → 새 알람 다이얼과 그 인프라(`sharedNavBounds`·`sharedNavMorph`·`ShareWay`·`SharedKeys`·`SharedTransitionLayout`·늦은 진입 판정·morph 상수, FAB의 `scaledFrom`)를 지웠다. **FAB는 눌러도 움직이거나 커지거나 돌지 않는다** — 탭 바와 같은 규칙으로 자기 화면과 함께 화면 전환의 페이드로 사라지고 돌아온다(전의 pop 스프링 140ms 지연 등장·`vt-fab-out` 회전 퇴장 없음). 탭 바도 28dp 슬라이드(등장 120ms 지연) 대신 같은 페이드다.
    ③ **화면 안 개별 진입 모션 없음**: 화면은 한 덩어리로 들어온다. 앱에서 화면 진입 때 따로 움직이던 것은 공유 요소였다(시각이 올라가던 것 포함). 결과 화면의 링·체크·문장 차례 등장 같은 시안의 진입 연출은 앱에 구현하지 않았고 넣지 않는다. 그대로 둔 것: 사용자가 조작해 생기는 피드백(스위치·세그먼트·탭 인디케이터·다이얼 끌기·관성·시각 보간·리플·스낵바·적용 상태 아이콘), 시트·대화상자(M3 값), 하늘 전환, 울림 화면 연출, 예측형 뒤로(손가락을 따르는 두 층·확정 160ms·취소 스프링 — 진행 없는 뒤로는 ①의 pop).
    ④ **모션 줄이기**: 모든 화면 전환이 150ms 크로스페이드 하나(전에는 새 화면만 160ms 페이드), 예측형 뒤로를 놓은 뒤도 150ms(전에는 100ms).
    검증: `NavMotionTest`(방향 규칙, push·pop·탭 다섯 경로의 프레임별 위치가 방향만 다르고 같음, fade through, 모션 줄이기 크로스페이드), `ScreenMotionUiTest`(앱 전체에서 편집기·그룹·그룹 알람 편집기·새 알람 편집기의 모든 부분이 한 덩어리로 같은 거리만 움직임, FAB가 위치·크기·회전 그대로 탭 바와 같은 프레임에 사라짐), `TabBarMotionUiTest`·`TabBarUiTest`(FAB와 탭 바의 페이드가 프레임마다 같음). `SharedElementsUiTest`와 공유 요소 테스트는 지웠다.
  - **[2026-12-01 위 ‘화면 전환 하나’로 대체 — 기록용]** **화면 전환은 시안 값 그대로, 한 곳에서**(2026-11-30 사용자 지적 “일관적이지도·어울리지도·시안대로도 아니다”): 화면 전환은 `LarmuNavHost`의 `screenMotion`(시안 표·motion.css·`MO.enter` 값: 나감 push 170 Y−14 / pop 190 Y+22 / 탭 150 X∓18 `(.4,0,1,1)`, 들어옴 nav 스프링 push Y+28·70 지연 / pop Y−12·60 / 탭 X±24·60)이 정하고 `NavMotionTest`가 값·방향을 고정한다. 대조로 바꾼 것: ① **공유 요소가 하나도 연결돼 있지 않았다** — 시안 `shareOf`대로 카드·그룹 알람 줄 시각 ↔ 편집기 시각(`time`), 함께 카드 구슬 ↔ 그룹 구슬(`orb`), 오늘의 FAB ↔ 새 알람 다이얼(`dial`, 오늘에서만)을 shared 스프링(392 ms)으로 잇는다(모션 줄이기면 없음). ② pop은 나가는 화면이 위에 그려졌다 — View Transitions처럼 들어오는 화면이 위. ③ 모션 줄이기의 화면 전환은 새 화면만 160 ms 페이드(전에는 150 ms 교차 페이드). ④ 시트 스크림 260 ms 선형(전에는 들어옴 300·나감 280), 대화상자 스크림은 본문과 따로 200 ms/150 ms 선형. 공유 요소 방침(오케스트레이터 결정 2026-11-30, 시안 충실): FAB → 새 알람 다이얼 morph는 들어갈 때만(탭 루트 세 곳의 FAB 모두), 저장·닫기로 돌아올 때 역방향 morph 없음; 예측형 뒤로 중에는 공유 요소 없이 예측형 뒤로 연출만(시안 main.js가 `back`에 View Transitions를 쓰지 않음); 화면이 데이터를 읽는 동안에도 공유 요소는 첫 프레임부터 한 노드다(리뷰 2차 2026-11-30): 개인·그룹 알람 편집기는 목록의 알람(새 알람은 기본값 07:00)으로, 그룹 화면은 함께 목록의 그룹으로 같은 호출 자리의 시각·다이얼·구슬을 그리고 읽기가 끝나면 내용만 바뀐다 — 전에는 읽는 중 자리 표시와 본문이 다른 분기라 morph 도중 노드가 바뀌어 끊겼고, 늦게 생긴 노드는 그 뒤 pop에서도 영영 잇지 않았다. 그룹 알람 편집기의 다이얼 종류(관리자는 돌리기, 멤버는 보기)는 역할로만 정해 읽기 전후가 같다. 들어오는 전환이 시작된 뒤에야 그려진 요소(늦게 이으면 튐)는 그 진입에서만 빠지고 다음 전환(pop 포함)부터 다시 잇는다. FAB는 떠나는 쪽(`ShareWay.OUT`)으로만, 새 알람 다이얼은 들어오는 쪽(`IN`)으로만 참여해 저장·닫기에서 FAB로 되돌아가는 morph가 두 요소가 그려지는 순서와 상관없이 생기지 않는다. 다이얼이 아닌 곳으로 사라지는 FAB는 회전까지 160 ms(`vt-fab-out`)에 끝나고 사라진다(전에는 회전이 등장 타이밍(140 ms 지연·약 400 ms)을 써서 약 550 ms 동안 투명한 채 남아 눌렸다); 다이얼이 되는 FAB는 맞는 다이얼이 없을 때도 200 ms 선형으로 사라진다(전에는 즉시). 예측형 뒤로를 놓으면 가장자리 화살표가 120 ms 선형으로 사라진다(motion.js `backEnd`). 이 앱 화살표는 데스크톱만 그린다 — Android는 제스처 중 시스템이 제 화살표를 그리므로 앱 것은 그리지 않는다(오케스트레이터 결정 2026-11-30, redroid에서 둘이 겹쳐 보임; `BackPort.drawsBackArrow`). 끄는 동안 떠나는 화면은 제 하늘(그라데이션·글로, 별 없음)과 그림자(0 20 60 .35)를 깐 카드이고 아래 화면은 밝기 .82로 어두워진다(css `.phone.backing .screen`·`.under`, 모션 줄이기도 같음) — 전에는 화면이 투명해 아래 화면 글자가 그대로 비쳐 겹쳤다(redroid 2026-11-30). 편집기의 편집 시각 하늘은 편집기가 스택 맨 위인 동안만이다: 저장·닫기·뒤로로 맨 위가 바뀌는 그때 지금 하늘로 돌아가기 시작한다(전에는 편집기가 다 사라진 뒤에야 돌아가 결과·기록 화면이 편집 시각 하늘로 먼저 떴다). Android 상태·내비게이션 바 아이콘의 밝음/어둠은 하늘 변화의 절반(1단계 550 ms, 모션 줄이기 100 ms)에서 바뀐다 — 시안의 바 잉크가 하늘과 함께 움직이는 것에 가깝고, 처음 프레임에 하던 창 재배치가 다른 시각 알람 편집기로 들어가는 morph를 붙잡지 않는다(redroid: 낮 → 새벽 카드 시각이 처음 ~280 ms 멈춰 있다 끝에서 튀던 것이 ~200 ms 멈춘 뒤 이동으로; 남은 멈춤은 편집기 첫 구성과 밝음/어둠 테마 전환 비용, 같은 하늘이면 없음). 시안과 아직 다른 것(구현 범위 밖, 보고): 결과 화면의 링·체크·문장 연출, 울림 화면의 등장(링·궤도·해 뜸)·해제 빛 번짐·스누즈 가라앉음, 시트→시트 morph(동의 1→2단계 등), 예측형 뒤로 확정 때 이전 화면의 별도 이징(.2,0,0,1). 울림 화면은 별도 Activity라 진입·해제가 시스템 창 전환이다.
  - **Navigator는 불변 값 하나를 한 번에 쓴다**(2026-11-30, 다른 작업 트리의 desktopTest가 39분 교착): 스택 변경이 `Snapshot.withMutableSnapshot`으로 호출한 스레드에서 중첩 스냅숏을 적용해 그 자리에서 스냅숏 관찰자(`snapshotFlow`)를 돌렸고, UI 스레드가 같은 때 알림을 보내면 Compose 내부 락을 반대 순서로 잡았다(테스트 스레드의 뒤로 + AWT). 이제 스택·마지막 변화·이전 탭을 한 상태 값으로 바꿔 한 번 쓰고(원자성 유지), 알림은 스냅숏 관리자가 보낸다. Android에서는 뒤로 콜백·컴포지션이 모두 메인 스레드라 같은 역전은 확인하지 못했다. 데스크톱 테스트는 테스트당 5분(`hangGuard`, 멈춘 스레드 스택 보고)·태스크 30분 제한을 둬 교착이 공용 빌드 잠금을 오래 붙잡지 않게 한다.
  - **화면 전환은 코루틴 하나가 구동한다**(2026-11-29 S24+ 보고: 뒤로 뒤 화면에 갇히거나 하단 바가 사라짐, 본문은 오늘인데 탭 바는 함께): 스택 따라가기·제스처 seek·취소/확정 마무리가 서로 다른 코루틴에서 같은 `SeekableTransitionState`를 움직였고, 전환의 MutatorMutex는 끊긴 쪽 호출자의 코루틴을 취소한다 — push·탭 애니메이션 도중 뒤로 제스처가 오면 스택을 따라가던 효과가 영구히 끝나, 이후 탭·push·뒤로가 스택만 바꾸고 화면은 그대로였다(보이지 않는 스택에 화면이 쌓여 뒤로가 계속 앱에 소비됨). 이제 `LarmuNavHost`의 효과 하나가 `collectLatest`로 지금 할 일(스택 따라가기·seek·마무리)만 하고, 제스처 중 스택이 바뀌면(탭 선택) 취소·확정은 그때의 스택 맨 위로 간다. 회귀 테스트는 매 단계 “보이는 화면 = 선택 탭 = 스택, 뒤로는 갈 곳이 있을 때만 앱의 것”(`NavHostUiTest`, `ShellUiTest`의 디스패처 모사).
  - **예측형 뒤로는 전환이 아니라 두 겹의 층이다**(2026-12-01, S24+ One UI 9·120 Hz 녹화로 반려된 뒤의 재설계. 증거 DI-01~06): 이전 구현은 제스처를 `SeekableTransitionState` 한 타임라인(진행 p → 0.8p)으로 seek하고 확정을 그 꼬리(0.8 → 1)로 재생했다. 그 구조에서 나온 것들 — ① 확정이 남은 끌기(0.8p → 0.8)를 먼저 재생하고 페이드가 마지막 1~2프레임에 몰렸다(가속 이징이 겹쳐 “109 ms 불투명 → 16 ms에 사라짐”). ② `AnimatedContent`는 화면의 z를 **들어올 때 값으로 고정**한다 — 뒤로로 드러난 화면이 −1을 갖고 있어 연속 두 번째 뒤로에서 아래 화면과 동률이 됐고, 동률이면 대상이 나중(위)에 놓여 오늘이 설정 위에 그려졌다. ③ 아래 화면의 어둡기(.82)가 수정자 on/off라 한 프레임에 꺼졌다. ④ 진행 이벤트 없이 놓는 순간에만 오는 뒤로(One Hand Operation+ 핸들)는 타임라인 전체가 160 ms 가속 이징으로 재생돼 끝 한 프레임에만 보였다. 데스크톱 테스트는 끝 상태·“전환 중” 여부만 봤고 프레임마다 무엇이 그려지는지는 보지 않아 통과했다.
    지금: 손가락은 **층 두 개만** 움직인다(`BackGestureState`, 그리기 단계에서 읽는 상태라 프레임마다 재구성 없음) — 떠나는 화면은 카드(scale 1 → .9, X ±20, 모서리 0 → 36, 자기 하늘 배경·그림자), 아래 화면은 불투명 .35 → 1·scale .96 → 1·밝기 .82. 전환(`AnimatedContent`)은 두 화면을 컴포지션에 두는 일만 하고(진입·퇴장 없음, 아래 화면의 z는 제스처마다 더 낮게), 놓으면 **지금 값에서** 따로 재생한다: 확정 160 ms(카드 .86 + 페이드 `(.3,0,.8,.15)`, 아래 화면 제자리·밝기 1 `(.2,0,0,1)`), 취소는 back 스프링 + 아래 화면 160 ms 페이드, 모션 줄이기는 이동 없이 150 ms 페이드(화면 전환의 크로스페이드와 같은 길이, 2026-12-01). 끝나면 전환을 그 화면에 `snapTo`한다(떠난 화면은 이미 안 보임). 제스처는 아래 화면이 컴포지션된 뒤 100 ms에 걸쳐 들어온다(늦게 시작하거나 진행이 튀어도 화면이 튀지 않게).
    **제스처가 보이지 않은 뒤로는 일반 pop**(키·3버튼, 놓을 때만 보고하는 가장자리 핸들): 화면 전환 하나(위 ①)의 뒤로 방향 — 나감 90 ms, 들어옴 나머지 210 ms, X 24dp 300 ms. 아래 화면이 컴포지션되기 전에 놓은 빠른 튕김은 그 컴포지션을 기다렸다가 제자리에서 확정을 재생한다(잘리지 않음).
    **시안 프로토타입과 다르게 정한 것**(design/final README 모션 스펙에도 적음): ⓐ 탭 바·FAB은 앱에서 화면 위의 한 층이라 프로토타입처럼 “아래 화면의 미리보기 안”에 둘 수 없다. 하위 화면 → 탭 루트 뒤로에서는 끄는 동안 그리지 않고(프로토타입에서도 카드에 가려 거의 안 보임) **확정과 함께 제자리에서 페이드인**한다(카드가 사라지는 곡선, 160 ms) — 전에는 화면이 내려앉은 뒤 120 ms 지나 아래에서 올라오고 FAB은 140 ms 뒤에 튀어나와 하단이 비어 보였다. ⓑ 탭 루트 사이 뒤로(함께·기록 → 오늘)에서 프로토타입은 지금 탭 바를 20 %까지 흐리게 해 아래 사본을 비추지만, 앱은 같은 탭 바의 **인디케이터가 손가락을 따라 오늘 쪽으로 간다**(화면과 같은 몫, 끝에서 80 %) — 확정이면 탭 스프링으로 마저 가고 취소면 돌아온다.
  - **[2026-12-01 사용자 결정으로 없어짐 — 기록용]** **FAB → 새 알람 다이얼: 표면만 자란다**(2026-12-01, DI-01 “+가 크게 깜빡임”): View Transition(프로토타입)과 이전 `sharedBounds` 기본값(ScaleToBounds)은 FAB을 한 장의 그림으로 늘려 +가 4.1배까지 커졌고 200 ms 페이드보다 스프링이 빨라 다이얼 시각 위에 큰 +가 몇 프레임 겹쳤다. 이제 FAB 쪽은 morph 경계 크기로 다시 놓인다(RemeasureToBounds): **원(과 그림자)만** 경계를 채우며 200 ms에 사라지고, **+는 자기 크기로 가운데에 있다가 80 ms에 사라진다** — 다이얼 내용이 나타나기 시작(80 ms 지연)하기 전이라 겹치는 프레임이 없다. 다이얼 쪽은 그대로 한 장의 그림으로 경계에 맞춰 커지며 320 ms 페이드인하고 FAB 표면 위에 그린다. 스프링(0.42, 0.9)·시간은 시안 값 그대로.
  - **탭 바·FAB은 호스트가 보이는 화면을 따른다**(2026-12-01): 전에는 스택(`navigator.top`)을 따라 호스트보다 한 프레임 이상 먼저 움직였다(FAB이 다이얼이 생기기 전에 혼자 사라지기 시작). 이제 `NavHostState.top`(호스트가 변화를 집어 든 프레임 = 새 화면이 처음 컴포지션되는 프레임, 뒤로 제스처는 확정 순간)을 읽는다.
  - **일반 전환의 시계는 새 화면이 컴포지션된 다음 프레임부터**(2026-12-01, DI-06 “멈췄다가 급등장”): `SeekableTransitionState.animateTo`는 대상 화면을 컴포지션하기 **전** 프레임 시각부터 시간을 센다 — 편집기 첫 컴포지션(실기기 ~58 ms)만큼이 전환에서 이미 지나가, 처음 그려진 프레임이 그만큼 진행돼 있었다(멈춤 → 점프, 공유 요소도 같이). 이제 쉬고 있던 전환은 `seekTo(0)`으로 새 화면을 시작 상태로 먼저 그리고 그다음 프레임부터 재생한다(한 프레임 늦게 시작하되 건너뛰지 않음). 다른 전환을 끊는 변화와 모션 줄이기는 전처럼 바로 간다.
    프레임 단위 회귀 테스트: `BackGestureUiTest`(화면을 단색으로 두고 프레임마다 픽셀로 불투명도·z순서·밝기), `BackGestureStateTest`(시안 표 값), `TabBarMotionUiTest`(FAB·탭 바가 같은 페이드로 오감, 뒤로 확정과 함께 제자리 등장, 인디케이터 위치). 실기기 120 Hz 재녹화는 별도 확인.
  - **오늘의 울림 준비 카드는 확인할 것이 있을 때만**(사용자 결정 2026-11-29, 시안 반영): 모두 준비되면 숨기고 머리의 방패(문제 있으면 점)가 준비 상태 진입점이다. 1분 시험 울림은 카드 전용이 아니었다 — 카드도 방패도 같은 준비 상태 시트를 열고 그 시트에 시험 버튼이 있으며, 첫 저장 결과 화면에도 있다(바꾼 경로 없음). 설정의 준비 상태 줄은 그대로 “울림 준비 완료”를 보인다.
  - **FAB(새 알람)는 탭 루트 모두**(사용자 결정 2026-11-29, 시안 반영): 오늘·함께·기록 루트에서 보이고 어디서나 새 알람 편집기. 숨김은 하위 화면·키보드·첫 시작의 오늘뿐이다(`showFab` = `showTabBar` — `todayIsToday`가 막던 것은 오늘 탭 루트가 첫 시작일 때로, 그 화면에는 자체 “알람 만들기”가 있어 유지). 탭 바가 보이면 FAB도 보이므로 탭 알약은 FAB 자리(68dp+간격 10dp)를 늘 비워 두고 폭이 바뀌지 않는다(전에는 오늘에만 FAB가 있어 탭을 바꿀 때 폭이 애니메이션 없이 바뀌었다). FAB는 탭 바와 같은 페이드로 자기 화면과 함께 오가며 눌러도 변하지 않는다(2026-12-01 사용자 결정, 위 ‘화면 전환 하나’ ②; 전에는 `pop` 스프링으로 140 ms 늦게 튀어나오고 새 알람 다이얼로 morph했다).
  - **탭 바·FAB은 비모달 오버레이 층**(BAR 20): 스크롤 내용까지 흐리고(P5 리뷰 L5), 시트(40) 아래라 모달이 열리면 함께 막힌다. 공유 요소는 쓰지 않는다(2026-12-01).
  - **뒤로**: 화면 pop → 함께/기록 탭 루트는 오늘로 → 오늘 루트는 앱이 받지 않아 시스템의 홈 애니메이션(시안의 “루트는 홈으로”). 키·버튼 뒤로는 진행률 없이 pop 전환.
  - **포트 추가**: `ConnectivityPort`(검증된 기본 네트워크, `requireOnline`만 막고 엔진은 기다리지 않음)·`AccountPort`(로그인 I1 전에는 로그아웃 고정). 로그인·파일 저장 포트는 I1·A8 전까지 ‘없음’으로 답한다.
  - **준비 상태 점**: 시안처럼 ‘정상’이 아닌 항목을 모두 센다(배터리 최적화 포함, 추천과 문제의 구분은 A2). 테마 기본값은 시스템이 어두우면 ‘항상 어둡게’(ANDROID-CONVENTIONS 16, 설정은 A8).
  - **자리 화면**: 오늘·함께·기록·설정·편집은 머리·앱 바만 실제이고 본문은 `app.placeholder`(“이 화면은 준비 중이에요”) — A2~A8이 바꾼다. M2 진단 화면(준비 상태·1분 시험 알람)은 debug 전용 “Larmu M2”로 옮겼다(P2 프로브는 MainActivity를 띄우기만 해서 영향 없음).

- **오늘·준비 상태·첫 시작·결과(A2, 2026-10-24)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) A2 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **목록은 엔진이 만든다**: `AlarmsPort` — 다음 울림(스누즈 포함)·스누즈 횟수·OS 예약 거절(적용 실패)을 엔진 스레드에서 원장으로 읽어 넘기고, 화면은 정렬(울릴 알람 먼저, 가까운 순)과 표시만 한다. OS가 거절한 회차는 어디서도 울림·예약으로 말하지 않는다(리뷰 M1): 히어로는 적용 실패 배지와 “울리지 않을 수 있어요”, 켜기 토스트·결과 화면은 실패 안내와 준비 상태. 1분 시험 울림 알람은 실제 엔진 경로로 울리지만 사용자 알람이 아니라 목록에서 뺀다(`TestRings`, CE 앱 설정, 계정 이전에서도 빼야 함 — I1).
  - **개인 알람 스위치**: 켜기/끄기는 rule의 enabled를 바꾼 새 schedule version(PRD 7.1). 끄면 수신 끄기처럼 현재 울림·스누즈도 닫는다(시안 `toggleAlarm`, 사용자 해제 기록 없음). 지난 한 번 알람을 켜면 그 시각의 오늘(지났으면 내일)로 옮겨 “켜면 울린다”를 지킨다. **울림이 지난 한 번 알람은 꺼짐으로 보인다**(DI-05, S24+ 2026-12-02): 끄기·저절로 끝남·놓침으로 남은 회차가 없고 그 시각이 지났으면 오늘 목록의 스위치가 꺼짐이고, 켜면 위 규칙대로 옮겨 예약한다. 원장의 rule은 바꾸지 않고 엔진 요약(`AlarmSummary.spent`, 판정은 shared `ScheduleRule.isPast`)에서 표시만 끈다 — 계정 알람을 울린 기기마다 같은 끄기를 서버로 보내 충돌하지 않게. 울리는 중·스누즈 중에는 켜짐(끄면 그 울림이 닫힘). 편집기도 이런 알람을 꺼진 채로 연다(`EngineCore.LocalAlarm.spent` → `AlarmEdit.rule.enabled=false`): 시각을 바꿔 저장해도 켜지지 않는다(FR-001, 켜기는 스위치). 웹도 같은 규칙이다(`web/src/schedules/once.ts`: 알람 시간대 기준 그 시각이 지난 개인 한 번 알람은 꺼짐으로 보이고, 켜면 오늘·지났으면 내일로 옮겨 저장; 피크도 꺼진 채로 열려 편집 저장이 켜지 않는다. 409 비교의 기준은 서버 원값(켜짐)이라 다른 곳의 변경이 다시 켜지 않고, 다른 곳에서 켜서 앞으로 옮겼으면 그 켜짐을 따른다). 서버 투영에는 남은 회차 정보가 없지만 한 번 알람의 회차는 그 시각 하나뿐이라 시각으로 판단한다. 그룹 카드 스위치는 참여(A4)라 지금은 상태만 보인다.
  - **형식**: 남은 시간은 시안 `fmt.remain`(분 반올림, 하루 이상이면 분 생략), 오늘/내일/어제·남은 시간 단어는 계약 문구(`app.*`), 날짜는 Android CLDR skeleton(`MMMEd`·`MMMEEEEd`)이라 시안의 ko “10월 25일 일요일” 대신 “10월 25일 (일)”이 된다(kicker는 시안과 같은 “10월 24일 토요일”). TalkBack 시각은 12/24시간 설정과 무관하게 “오전 7시 30분”. 서머타임 배지는 시안처럼 다른 시간대 알람에만(14일 안, 시간 단위 탐색).
  - **준비 상태**: 방해 금지는 알람을 막을 때만(완전 무음, 또는 우선순위 모드에 알람 없음) “제한됨”. 알림은 Android 13+에서 아직 묻지 않았으면 “허용 필요”, 그 밖은 “꺼짐”. 해결은 결과 콜백 없이(A1 리뷰 L3) 알림 프롬프트(아직 물을 수 있을 때) 또는 그 항목의 시스템 화면을 열고, 화면이 없으면 앱 정보 → 설정, 그래도 없으면 안내 스낵바. 시스템 화면은 Larmu 전용이 있으면 그것(2026-12-02 사용자 요청 “설정에서 해당 앱으로 바로”): 정확한 알람·전체 화면 알림은 `package:` 화면, 알림은 앱(꺼진 것이 울림 채널뿐이면 그 채널) 알림 설정, **배터리는 Larmu 앱 정보**(삼성 배터리 > 제한 없음, AOSP 12+ 앱 배터리 사용량 > 제한 없음)를 먼저, 열리지 않으면 최적화 목록. 직접 예외 요청(`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`)은 PRD 5.2·`ManifestContractTest`대로 쓰지 않는다(사용자 결정 대기). 음량 → 소리 설정, 방해 금지 → 우선순위 설정은 앱 전용 화면이 없다. 목록과 소리 설정에는 Settings 강조 extra(`:settings:fragment_args_key`, 배터리 목록은 패키지 이름, 소리는 `alarm_volume`)를 붙인다 — 지원하지 않는 기기에서는 무시된다. 순서는 `AndroidPermissions.fixScreens`. 돌아오면(resume) 다시 읽는다. 시안의 “(시연)” 토스트·“시안은 바로” 문구는 쓰지 않고 시험 버튼은 `test.name`.
  - **알림 없이 울린 알람(P0 2026-12-02, notif-perm-fix 브랜치)**: S24+ 새 설치에서 로그인 직후 계정 동기화로 받은 알람이 알림 권한 없이 울렸다. 시스템이 FGS 알림과 전체 화면 인텐트를 둘 다 막아(`Suppressing notification … by user request`) 소리·진동만 나고 끌 화면이 없었고, 앱을 열어도 울림 화면으로 가지 않았다. 고친 것과 문서와 다르게 정한 것:
    ① **앱을 열면 울림 화면**: 전에는 울림이 시작되는 순간 앱 화면이 앞에 있을 때만 서비스가 울림 화면으로 넘겼다. 이제 `MainActivity`가 앞에 있는 동안(`repeatOnLifecycle(RESUMED)`) 울리는 회차가 있으면 늘 넘긴다(`RingingEntry`): 앞으로 올 때마다, 그리고 앞에 있는 동안 새 울림(제한 울림 포함)이 생길 때. 마감이 지난 제한 울림은 대사가 닫으므로 제외하고, 울림 화면도 같은 규칙(`RingingEntry.ringing`)으로 닫는다. 화면 전환은 활동마다 한 길이다. MainActivity는 스스로 넘기고, 서비스는 앱의 다른 화면(디버그용)에서만 넘긴다(전에는 둘 다 `startActivity`를 불렀다). 알림 설정과 상관없이 ‘앱 열기’가 늘 끄는 수단이다. 런처와 상태 표시줄의 다음 알람(`setAlarmClock` showIntent)도 이 길로 온다.
    ② **백그라운드에서 울림 화면을 직접 띄우지 않는다**: 공식 문서상 FGS를 실행 중인 앱도 액티비티 시작에서는 백그라운드다. 알람 브로드캐스트에도 쓸 수 있는 예외가 없고, 남은 예외인 화면 위 표시(SYSTEM_ALERT_WINDOW)는 PRD 5.2에서 쓰지 않기로 했다. PRD 6.3.5(백그라운드 Activity 강제 실행 금지)도 그대로 둔다.
    ③ **볼륨 키 기본값과 10분 자동 종료는 그대로**: 볼륨 키는 울림 화면 안에서만 받으므로, 화면을 못 띄우는 상황에서는 기본값을 바꿔도 소용이 없다. 자동 종료를 줄이면 깨우는 힘만 준다. 끄는 수단은 ①이 맡는다.
    ④ **알림 권한을 스스로 묻는다**(`RingReadinessAsk`): Android 13+에서 아직 묻지 않았으면(허용 필요), 이 기기에서 울릴 알람이 생기거나 **로그인한 직후** 다른 시트나 대화상자가 없을 때(로그인 뒤 알람 옮기기 시트 포함) 시스템 프롬프트를 한 번 띄운다. PRD 5.2는 ‘첫 시험/알람 활성화 맥락’에서 묻게 하는데, 로그인하면 계정의 알람이 이 기기로 오므로 로그인도 그 맥락으로 본다(오케스트레이터 결정 2026-12-02). 전에는 준비 상태의 ‘설정 열기’에서만 물었고, 로그인 경로는 그 시트를 권하는 저장 결과 화면을 건너뛴다. 이미 거부해 프롬프트를 더 띄울 수 없으면 설정 화면으로 저절로 보내지 않는다. 대신 알림이나 전체 화면 알림이 꺼진 채 **계정이 새 알람을 가져오면** 준비 상태 시트를 연다. 앱 세션마다 한 번이고, 이번 세션에 프롬프트를 이미 띄웠으면 열지 않는다(그 답이 사용자의 선택이다). 탭 루트에서 다른 시트나 대화상자가 없을 때만 열고, 다른 화면(설정, 초대, 그룹 등)에 있을 때 온 알람은 루트로 돌아올 때까지 미룬다. 도착은 알림이나 전체 화면이 꺼져 있던 때만 세고 그 뒤 고쳐지면 지운다. 편집기·저장 결과·비교 화면이 위에 있을 때 생긴 알람(여기서 저장한 것)과 다시 켠 알람은 세지 않는다.
    ⑤ **알림은 필수, 맨 앞**: 준비 상태 시트와 오늘의 준비 카드에서 알림을 정확한 알람보다 앞에 둔다(시안 READY_KEYS 순서와 다름). 시트에서는 꺼져 있을 때 ‘필수’(`app.ready.required`)를 붙이고, 이유 문구를 시안 키 `ready.why.notif` 대신 `app.ready.whyNotifRequired`(“꺼져 있으면 울릴 때 화면이 뜨지 않아요.”)로 쓴다. 웹은 그대로다.
    ⑥ **제한 표시**: 알림이 꺼져 있으면 오늘 머리의 다음 울림 아래에 “알림이 꺼져 있어 울릴 때 화면이 안 떠요”(`app.hero.noScreen`)를 보인다. 엔진은 울림 시작 때 `RING_SCREEN`(FULL_SCREEN·HEADS_UP·NONE, `limited`)을 남긴다(`RingingCapabilities.ringScreen`). 기기 전체의 조건이라 회차별 원장 상태로 저장하지는 않는다(엔진·원장 스키마 변경 없음).
  - **1분 시험 울림**: 60초 이상 남은 다음 정각 분. `startTestRing`은 엔진이 만들고 OS가 예약한 결과를 기다려(리뷰 M2) 예약됐을 때만 “1분 시험 울림 · {time}에 울려요”, 거절이면 실패 문구. 시험 표시는 알람을 만들기 전에 그 ID로 commit하고, 답을 기록한 뒤 시험 알람은 tombstone(리뷰 L1). 끝난 뒤 앱으로 돌아오면 가장 최근 것 하나만 “들렸나요”를 묻고(“네”만 성공, 닫으면 무응답), 10분 응답 없이 멈춘 것은 안내만, 울리지 못한 것·이전 것은 묻지 않고 닫는다. 답은 `TestRings`에 남겨 A7 기록이 읽는다.
  - **첫 시작**: 저장한 적 없고(`AppSettingsPort.onboarded`, A3가 첫 저장에서 켬) 알람도 없을 때 오늘 자리에 머리·탭 바 없이. 계정 버튼은 A6 계정 시트 전까지 자리 문구, 초대 버튼은 링크 붙여넣기 시트(A6). 원장을 처음 읽는 동안은 둘 다 그리지 않는다(깜박임 방지).
    2026-12-02 사용자 결정으로 첫 시작은 시안 `welcome`(로고+이름, 다이얼, 제목)과 다르다: 화면 폭을 채우는 워드마크 `Larmu.`와 한 줄 대사, 그 아래 같은 버튼 셋. 워드마크와 대사는 한 번 등장한다(0.9초, 첫 프레임부터 보임, 모션 줄이기면 정지) — “화면 안 개별 진입 없음”의 유일한 예외. [design/welcome](../design/welcome/README.md).
  - **저장 결과**: `Route.Result`를 오늘 위에(`Navigator.resetTo`, 시안 `stack = [today]`). 위험(정확한 알람·알림·전체 화면·음량·방해 금지, 배터리 제외)은 저장 때가 아니라 지금 준비 상태로 판단한다. 이름 칩은 개인 알람만, 편집기로 연다(A3 이관 1). 그사이 지워진 알람이면 오늘로.
  - **스낵바 문구**: 상태 홀더 메시지(`UiText`)는 컴포지션의 리소스 환경으로 읽는다(`UiText.load(environment)`) — 시스템 환경 조회는 desktop headless에서 실패하고 화면과 언어가 어긋날 수 있다.

- **알람 편집(A3, 2026-10-24)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) A3 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **범위**: 편집기는 이 기기의 개인 알람(로그인 전 원장)을 끝까지 다룬다. 그룹 알람의 편집(종류 = 그룹, 그룹 고르기, 내 설정)은 로그인·그룹이 생기는 A6·A4, 409 충돌과 오프라인 그룹 초안은 공유 도메인(`DefinitionMerge`·`DraftPolicy`) 위의 화면만 만들고 서버 쓰기·outbox 연결은 I3.
  - **소리 선택은 세 가지**: 시안대로 소리+진동·소리·진동. 처음에는 엔진·원장에 “소리만”이 없어 빼고 보였으나, 2026-10-24 사용자 결정으로 원장 v7·엔진 `SOUND_ONLY`를 더해 셋 다 보인다(위 결정/한계의 울림 방식 “소리만”).
  - **저장 규칙**: 이름을 비우면 `알람`(저장 때의 언어)으로 저장한다 — 공유 도메인이 제목 1~80자를 요구한다. 한 번 알람은 알람 시간대에서 그 시각이 아직 오면 오늘, 지났으면 내일. 반복 알람은 저장된 시작일을 지키되 오늘보다 늦지 않게. 편집은 꺼진 알람을 켜지 않는다(FR-001). 엔진은 제목만 바뀌면 같은 schedule version을 유지한다. **시각·반복·시간대를 바꾸지 않은 저장(이름·울림 방식·스누즈만)은 저장된 규칙을 그대로 보낸다**(A3 리뷰 L2, 오케스트레이터 결정 2026-10-24) — 이미 울린 한 번 알람이 이름만 바꿨다고 내일 다시 예약되거나, 시작일이 미래인 반복 알람이 오늘로 당겨지지 않는다. 시각·반복·시간대 중 하나라도 바꾸면 위 규칙으로 다시 정한다. 정의·울림 방식·스누즈는 한 트랜잭션으로 저장한다(A3 리뷰 L1).
  - **저장 뒤**: 첫 저장·준비 상태 위험(배터리 제외)·OS 예약 거절이면 결과 화면, 그 밖은 오늘 + 스낵바 “예약했어요 · {when}” + 실행 취소(저장 전 필드를 다시 저장, 새 알람은 삭제). 시안의 “그 뒤 변경” 판정은 단일 기기 로컬 알람이라 쓰지 않는다.
  - **[2026-12-02 휠로 대체 — 기록용]** **다이얼 관성**: 놓는 속도 × 300ms만큼(최대 4시간) 520ms 감속으로 더 돌고 5분에 멈춘다(시안 `motion.decay` 근사). 모션 줄이기에서는 관성이 없다.
  - **12시간 시계판, 휠 입력, 오늘은 다이얼 없음(2026-12-02 사용자 결정들)**: 시안의 24시간 링(위 자정·달, 오른쪽 6시, 아래 정오·해, 왼쪽 18시)이 표준 시계와 달라 헷갈리고, 숫자 직접 입력·−/+는 직관적이지 않다는 결정. 시안·위 A2/A3와 다르게 정한 것([design/dial-12h](../design/dial-12h/README.md)):
    ① **오늘**: 다이얼을 없앴다. 다음 울림은 큰 가는 숫자(`fs-ring`, 울림 화면과 같은 크기) 위에 날 문구, 아래에 남은 시간, 이어 이름과 보조 줄. 울릴 알람이 없으면 `다음 울림` + `켜진 알람 없음`, 알람이 하나도 없으면 `지금` + 지금 시각 큰 숫자 + 알람 만들기.
    ② **시계판**(`ClockDial`, 편집기·그룹 일정 편집기·저장 결과 — 첫 시작은 welcome-title로 다이얼이 없어짐): 12 위·3 오른쪽·6 아래·9 왼쪽, 한 바퀴 12시간. 숫자 12·3·6·9(24시간 표기면 오전 판 `0 3 6 9`·오후 판 `12 15 18 21`), 눈금 48개. 판은 고른 시각의 오전/오후. 지금 → 고른 시각 호는 켜진 알람의 다음 울림이 12시간 안일 때만(며칠 뒤 회차를 시계 한 바퀴로 그리지 않음). **표시 전용**: 시각은 아래 휠로 고르고, 시계판은 고른 시각으로 250 ms에 짧은 쪽으로 옮겨 간다(모션 줄이기면 바로). 끌기를 남기지 않은 이유: 휠과 같은 세로 끌기가 화면 위쪽 절반을 차지해 편집기 스크롤을 막고, 5분 스냅(다이얼)과 1분(휠)이 섞인다. 가운데는 비우고 “N 후 울려요”는 판 아래(가운데에 두면 숫자 9·3 사이에 끼어 “9 9시간”처럼 읽힘). 관리자 아닌 그룹 멤버의 잠긴 판은 전처럼 가운데에 시각.
    ③ **휠**(`Wheel`·`TimeWheels`): [오전/오후][시][분](ko는 오전/오후가 앞, en은 뒤), 24시간 표기는 [시 00–23][분]. 끌기·관성·행 스냅, 시·분은 끝에서 이어진다. **분은 1분 단위**(도메인은 분 단위 시각만 요구, 5분 스냅은 다이얼의 손맛이었을 뿐). 12시간 표기에서 시 휠이 11↔12를 지나면 오전↔오후가 바뀐다(시계처럼, 하루 시각으로 1시간). 분이 59→00으로 넘어가도 시는 그대로. 가운데 행이 값(굵고 크게), 위아래는 흐리게, 가운데 줄 뒤 띠. 행을 누르면 그 행으로(손가락을 움직이지 않고 뗐을 때만 — 취소·옆으로 밀기는 누름이 아님). 관성으로 도는 휠을 건드리면 그 자리에 멈추고 값을 고르지 않는다. 제스처마다 번호를 매겨 끊긴 관성이 새 끌기의 상태를 풀지 못하게 하고(리뷰 2026-12-02), 끝나면 화면의 값으로 맞춘다. TalkBack은 휠마다 조정 가능한 슬라이더(이름 `오전/오후`·`시`·`분`, 값 `오전`·`7시`·`30분`, 위/아래 쓸기·볼륨 키). 데스크톱은 ↑/↓와 마우스 휠, 포커스 테두리. 행 높이는 글자 크기를 따르고(최소 48dp) 150% 이상이면 3행만. 숫자 직접 입력 모드·−/+ 버튼·오전/오후 토글·다이얼 끌기와 그 TalkBack 동작은 없앴다(`EditDial`·`TimeEntry` 삭제). 시안 키 `edit.toDial`·`edit.toKeyboard`·`edit.dec`·`edit.inc`·`edit.dialA11y`는 시안 스냅숏(mobile.js)이 써서 계약에 남겼다(앱은 안 씀).
    ④ **해·달 = 일출·일몰**: 링 바깥에 해는 일출, 달은 일몰 시각 자리. 고른 시각의 판(오전/오후)에 속한 것은 진하게, 다른 판 것은 32%로 흐리게. 날짜는 다음 울림 날(없으면 오늘), 위치는 **알람 시간대의 대표 도시**(tzdb `zone.tab`, 퍼블릭 도메인 — 위치 권한 없음). 계산은 `:shared` `SunTimes`(NOAA 계산기 근사식, Meeus, ±72° 안에서 약 1분)와 `ZoneCoordinates`(생성기 `tools/zone-coordinates/generate.py`, 나라 코드도 같이). 백야·극야, 대표 위치가 없는 시간대(UTC·Etc/·zone.tab에 없는 옛 링크)는 해·달을 그리지 않는다. fixture `sunTimes.json`(서울·뉴욕 DST 시작/끝·레이캬비크·트롬쇠 백야/극야/춘분·롱이어비엔·오클랜드, sunrise-sunset.org 값을 timeanddate.com과 1분 안으로 교차 확인, 허용 2분).
    ⑤ **하늘**: 편집기(개인·그룹)는 **지금 하늘과 테마를 그대로** 쓴다. 고른 시각의 하늘로 바꾸던 미리보기(`SkyFollows`·`SkyPreview`·`LocalSkyPreview`, 시안 `setSky`)를 없앴다. 고른 시각은 시계판과 휠로만 보인다. 하늘 단계 시작 시각(밤 21·새벽 4·아침 8·황혼 17시)은 그대로.
    ⑥ **새 알람 기본 시각 = 지금**(시안 07:00 대신): 편집기를 연 순간의 이 기기 시각(분 단위)을 알람 시간대로(`Draft.newAt`). FAB·오늘 빈 상태·그룹 새 알람 모두 같은 편집기라 같다. 그대로 저장하면 다음 울림은 기존 규칙대로(그 시각이 지났으니 다음 날).
    ⑦ **반복 두 층**: [한 번][매일][평일][주말]은 밑줄 강조 글자(알약 아님), 20dp 아래 요일 7개는 원형 토글(44dp 원, 48dp 목표 — 일곱 개가 336dp라 줄이 좌우 여백으로 8dp씩 나간다, 한 글자 `weekdayShort.take(1)`, TalkBack은 요일 전체 이름; 일곱 칸이 48dp를 못 채우는 320dp 화면은 넷과 셋 두 줄). 빠른 선택을 누르면 요일이 그에 맞게 켜지고, 요일을 직접 바꾸면 맞는 빠른 선택이 밑줄(월–금이면 평일), 아니면 아무것도 없음. TalkBack은 두 줄을 `빠른 선택`·`반복 요일` 두 그룹으로 읽는다.
    ⑧ **같은 말 두 번 하지 않기**(편집 화면 점검): 지운 것 — `반복` 오른쪽 요일 요약, 시계판 가운데 `울릴 시각`과 큰 시각(휠이 보임), `다음 울림` 오른쪽 시간대 이름과 아래 `{zone} {time} 기준 · 위 시각은 {here} 기준` 줄(키 `app.edit.tzSet`·`tzShown` 삭제), 평범한 경우의 `다음 울림` 구역 전체(고른 시각·요일 그대로라 — 서머타임으로 밀리거나 겹치는 회차, 14일 안의 시계 변경이 있을 때만 보이고 줄은 알람 시간대 시각), `울릴 기기` 구역(정상·새 알람이면 통째로 숨김, 예약 실패·이 기기 받기 꺼짐일 때만 경고 줄 하나 — 아이콘 + 원인과 할 일 한 문장, 새 키 `app.edit.devFailed`·`devOff`), 저장된 개인 알람의 비활성 `개인 | 그룹` 스위치(종류는 못 바꿈), 그룹 알람 편집의 비활성 `개인 | 그룹` 스위치(그룹 이름 줄만). 남긴 것 — 시계판 안 남은 시간, 시간대 줄의 도시·UTC(다른 시간대면 `UTC 14:00`처럼 이 기기 시각을 그 줄에), 서머타임 줄·안내, 그룹 선택 이유, 소리 구역(소리 작업 중이라 손대지 않음).
    ⑨ **시간대 시트 = 전체 목록**: 길게 펼친 하단 시트(끌기 손잡이 유지, `LarmuBottomSheet(tall = true)`), 검색 칸, `이 기기`(기기 시간대), `최근 사용`(이 알람과 내 다른 알람들이 쓰는 시간대), `전체` — zone.tab의 시간대 중 공유 규칙(`Zones.requireIana`)을 통과하는 것 전부(해·달 좌표 표와 같은 목록, 약 400개 LazyColumn; 기기가 `GMT+09:00` 같은 오프셋 시간대면 `이 기기` 줄을 빼서 저장이 실패할 시간대를 고를 수 없게), 오늘의 UTC 오프셋 순(서→동) 다음 이름순. 행은 도시(Android는 ICU 현지화 이름), 나라(현지화, `LocaleFormat.countryName`), `UTC+9`, 서머타임 여부. 검색은 도시(현지화·ID), 나라(이름·코드), 오프셋(`UTC+9`·`GMT-3`·`+5:30`, `UTC`·`GMT`만 치면 +0). 시안의 다섯 곳 프리셋은 없앴다.
    ⑩ **지금 점**: 편집기는 알람 시간대의 지금이다(전에는 기기 시간대라 다른 시간대 알람에서 지금 점과 호가 어긋났다). 저장 결과는 기기 시간대 시각을 보이므로 해·달도 기기 시간대 시각 자리에 둔다. 시계판 가운데 여백은 판 크기의 20%(200% 글자에서 숫자 3·9 밑으로 글자가 들어가지 않게).
    ⑪ **세그먼트는 단어를 끊지 않는다**(dial 리뷰, 2026-12-02): 한 단어가 칸 폭보다 넓으면(360dp 휴대폰 영문 200%의 `Vibrate`) 단어 중간 줄바꿈 대신 선택지를 한 줄에 하나씩 세로로 쌓는다(전체 폭, 같은 썸, 48dp 이상). 영문 `소리+진동`은 `Sound+vibe`에서 `Both`로 줄였다(360dp 100%에서도 한 칸을 넘었음, 리뷰 2026-12-02, 시안 스냅숏 `i18n.js`도 같이). 한글과 영문 100%는 한 줄. 말줄임은 쓰지 않았다(선택지 이름이 잘리면 무엇을 고르는지 알 수 없음). **한글 어절도 한 단어**(DI-08, 2026-12-02 S24+): 한글·가나·한자는 글자 사이마다 줄을 바꿀 수 있어 `소리+진동`이 200%에서 `소리+진 / 동`으로 끊겼다(가장 좁은 폭이 한 글자라 쌓기 판정도 안 됨). 표시 문자열만 어절 안에 단어 결합자(U+2060)를 넣어 띄어쓰기에서만 줄을 바꾸고, 읽기·검색 문구는 원래 그대로. 중국어·일본어 선택지는 띄어쓰기가 없어 한 덩어리로 판단한다.
    ⑫ **기기 시간대가 바뀌면 바로**(DI-06, 2026-12-02 S24+ F10-06): 화면의 지금·기기 시간대(`LocalWallClock`)는 분 경계에서만 다시 읽어, 바꾼 뒤 최대 1분 동안 오늘이 옛 시간대 시각이고 새 알람이 옛 시간대로 시작했다. 이제 `TIMEZONE_CHANGED`·`TIME_SET`(앱이 떠 있는 동안 등록한 리시버, `TimeChanges`)과 앱 복귀(resume)마다 즉시 다시 읽는다. 데스크톱은 `ZoneWatcher`가 `/etc/localtime` 변경을 보고 JVM 기본 시간대를 다시 읽은 뒤 같은 `timeChanges`로 알린다(m10 병합 2026-12-03).
  - **[2026-12-02 전체 목록으로 대체 — 기록용, 위 ⑨]** **시간대 시트**: 검색 전에는 알람 시간대·이 기기 시간대·시안의 다섯 곳(서울·LA·런던·콜카타·애들레이드), 검색은 IANA 지역 ID(Etc/ 등 제외, 공유 검증 통과)와 현지 도시명에서 최대 40개.
  - **충돌 화면**: 시안의 네 줄(시각·반복·이름·시간대)에 시작일·켜짐을 더해 공유 필드마다 한 줄(웹 W2 비교 대화상자와 같음, I3 착수 조건 A3 리뷰 M-a). 시작일이 따로 줄이라 요일만 겹쳐도 내가 바꾼 시작일은 그대로 남고(한쪽만 바꾼 값이 이김), 켜짐도 고를 수 있다(전에는 줄이 없어 기본값으로 저장됐다). 반복 줄은 요일과 종료일을 함께 보인다. 공유 `DefinitionMerge`의 기본 조합이 유효하지 않으면 두 쪽이 다른 줄마다 선택지가 기본 쪽에 놓인 채 나오고, 고른 조합이 규칙이 될 때까지 저장을 막는다(자동 병합 없음, 웹과 같음 — 전에는 그 줄들을 하나씩 직접 골라야 했다). 저장 결과가 최신 그대로면 rev를 올리지 않는다.

- **그룹 알람의 내 설정·수신 동의(A4, 2026-10-24)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) A4 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **참여 끄기는 원장의 opt-out 행**(v9, I3 착수 조건 A4 리뷰 M2로 옮김 — 처음에는 shared/storage 동결 때문에 앱 저장소 `PrefsOptOuts`에 두었다): 끄기는 한 원장 트랜잭션에서 두 동의 철회, 이 기기에서 시작된 회차 닫기, `OPT_OUT` outbox 행(`PUT participation` optedIn=false, 확정 revision CAS)을 함께 쓴다(그래서 A4 리뷰 M1의 “표시 뒤 크래시” 복구 단계가 필요 없어졌다). 열린 행이 있으면 확정이 참여여도 이 기기에서 울리지 않는다. 보내는 순서와 서버 값: 같은 알람의 보내지 않은 동의 철회가 먼저 가고(서버에서 철회가 참여 revision을 올리므로, 먼저 보내면 409뿐), 그 답(또는 동기화가 가져온 같은 변경)이 꺼진 동의를 공유 `ConsentPolicy.revoke`로 철회한 값과 정확히 같으면(동의 하나든 둘이든 — 둘이면 revision +2, I3 리뷰 1) 끄기의 base를 그 revision으로 옮기고 새 멱등 키·새 시도로 바로 보낸다. 서버가 이미 참여 아님이면 행을 끝낸다. 그 밖의 변경(다른 곳에서 다시 참여, 간격 변경, 동의 켜기, 동의는 그대로 범위만 변경)은 D6대로 끄기를 버리고 서버 값을 따른다 — 이 기기에서 다시 울리고, 철회한 동의는 되살리지 않는다. 끄기는 그 답(그 알람·계정의 participation)을 읽어야만 끝난다 — 읽지 못하면 같은 키로 다시 보내고, 답 없이 끝내지 않는다(그 사이 다시 울리지 않게, I3 리뷰 3). 거절된 철회(400/409/422)는 끄기를 더 붙잡지 않는다. 다시 켜기로 취소는 한 번도 보내 보지 않은 행만(보내 봤으면 서버에 닿았을 수 있어 참여 켜기는 서버 쓰기). 로그아웃해도 철회처럼 남아 같은 계정으로 다시 로그인하면 보내고(재연결·재로그인 때 철회처럼 앞당김), 끄기가 남은 알람은 그 확정 동의 사본도 함께 남긴다 — 다시 로그인한 뒤 스냅숏보다 먼저 온 철회의 답도 그 사본을 기준으로 판정한다(I3 리뷰 2; 철회만 남은 알람은 P8대로 사본을 지우고 답이 사본이 된다). 이전 버전이 앱 저장소에 남긴 표시는 다음 전체 재조정이나 그 알람을 읽을 때 원장으로 한 번 옮기고(서버가 아직 참여라고 하면 끄기를 마저 해 큐에 넣고) 지운다.
  - **무엇이 이 기기에서 바로 되나**: 철회(스위치에서 즉시, 저장 무관), 참여 끄기, 보내기 전 참여 끄기의 취소(다시 켜기 — 서버는 아직 참여라 쓰기 불필요, 철회한 동의는 되살리지 않음), 이 기기 울림 방식, 동의 켜기(항상 확인 대기로 — 서버 CAS가 받아야 확정). **서버가 정하는 것**(참여 켜기, 범위, 스누즈 간격, `PUT participation`)은 I3 전에는 연결이 없어 “연결된 뒤 다시 시도하세요”(`offline.write`)이고 그 저장은 아무것도 적용하지 않는다(일부만 적용 없음). 단 참여 끄기와 함께 바꾼 범위·간격은 버리고 끄기만 적용하며, 스낵바가 그렇게 말한다(`app.toast.unjoinedOnly`·`unjoinedRevokedOnly`, A4 리뷰 L2 — 끄기가 막히면 안 되므로).
  - **확인 대기 동의를 끄면 철회로 보낸다**: 이미 CAS가 나갔을 수 있어 로컬에서 지우기만 하면 서버가 켤 수 있다(늦잠 쪽 위험).
  - **철회 안내의 무효화 건수 생략**: 시안 `consent.revokedNow/revokedOffline/revokedLine`의 `{n}`(나를 대상으로 대기 중이던 원격 명령 수)은 서버만 안다. 스낵바는 `consent.revoked`, 상태 줄은 `consent.revokeSync.queued`(서버에 알릴 때까지)만 보인다.
  - **그룹 편집 저장 뒤**: 결과 화면 없이 오늘 + 스낵바(끄기면 `toast.unjoined(Revoked)`, 아니면 `res.snack`/`res.snackOff`), 실행 취소 없음 — 시안도 멤버의 되돌리기는 서버 쓰기(`save.needConnection`). 오늘 카드 스위치는 시안대로 실행 취소가 있다(끄기의 실행 취소 = 보내기 전 취소).
  - **재동의 거절은 한쪽만(이관 2)**: 앱이 도는 동안 새로 생긴 거절은 스낵바 한 문장 + 보기(편집기), 그 알람의 결과 화면이 맨 위면 결과 화면 안내만. 앱 시작 때 이미 있던 거절은 카드 배지·편집기 상태 줄로만(다시 알리지 않음). 로컬 저장은 거절을 바로 만들지 않으므로(서버 CAS는 I3) 시안의 “저장 → 거절 → 결과 화면” 경로는 없다.
  - **그룹 이름**: 그룹 알람이 원장에 들어오는 동기화(I3) 전에는 “—”.

- **울림 화면·외부 진입(A5, 2026-10-24)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) A5 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **이 기기만 해제 = 보내지 않는 이 기기의 끝 상태**(공유 `MemberEvent.DismissedHere`, storage v8): 웹 ‘이 브라우저만 해제’와 같은 뜻이라 뒤에 온 본인 기기 SELF 스누즈·그룹 스누즈로 이 기기만 다시 울리지 않는다. 서버·그룹·다른 기기에는 남지 않는다(웹 탭은 계속 울림). 울림·스누즈 중에만 된다. ‘모두 해제(이 기기만)’는 지금 울리는 회차마다 같은 로컬 해제.
  - **울림 화면은 공유 UI**(`ring/RingScreen`): 엔진 알림 문구만 Android 리소스에 남기고, 화면 문구는 계약 키(`ring.*` 등)로 바꿨다. 잠금 해제 전에도 뜨도록 `RingingScreenPorts`(글래스·연결·로캘·햅틱·뒤로만)를 쓴다. 시안에 없는 제한 모드(정확한 알람 없음) 안내는 `app.ring.limited`로 남기고, 늦은 울림 문구는 시안대로 뺐다. 그룹 이름을 모르면(I1 전) 배지는 “그룹”.
  - **울림이 끝난 뒤**: 시안의 토스트(해제했어요·이 기기만 해제했어요·{min}분 뒤 다시 울려요 등)를 시스템 토스트로 보이고 울림 화면을 닫는다(원래 있던 곳으로). 시험 울림만 잠금 해제 상태에서 끝내면 앱 오늘을 열어 들렸나요를 묻는다(O9). 다른 알람이 아직 울리면 화면이 그 알람으로 바뀐다. 뒤로는 닫지 않고 `ring.backBlocked` 한 줄.
  - **오디오 포커스**(사용자 결정 2026-10-23 이행): 울림 화면이 앞에 오면(`onResume`) 포커스 없이 재생 중인 소리가 포커스를 다시 요청한다. 실패해도 재생은 계속.
  - **외부 진입(O9)**: 밖에서 열 수 있는 곳은 탭·설정·편집기(결과 화면 등은 앱 안 흐름에서만). **열린 화면은 닫지 않는다**(A5 리뷰 M1 — MainActivity가 exported라 다른 앱의 명시적 intent로도 올 수 있다): 탭 루트만 보일 때만 탭을 바꾸고, 그 위에 화면(편집 초안 등)이 열려 있으면 그대로 두고 탭은 그 아래로 바꾼다(닫으면 링크가 연 탭이 보임, `app.entry.underOpen` 한 줄). 시안·m4-m5-plan O9 ③의 “탭 루트 경로는 탭 전환”과 다른 점: 초안을 잃지 않는 쪽을 골랐고, 바닥만 바꿔 링크의 목적지도 닫은 뒤 보인다. 읽을 수 없는 링크는 열린 화면이 있으면 아무것도 바꾸지 않고 `app.entry.unknownKept`, 없으면 오늘 + `app.entry.unknown`.
  - **동시 울림에서 하나만 처리**(A5 리뷰 L2): 시안대로 `ring.nextStill`(“‘{name}’은 아직 울리고 있어요”, 잠금 중엔 일반 이름)을 화면 위 한 줄로 보이고, 마지막 울림을 끝낸 동작만 닫을 때의 토스트·시험 울림 뒤 앱 열기에 쓴다(먼저 끈 시험 울림이 남은 알람의 자동 종료 뒤 앱을 열지 않음).
  - **볼륨 키는 A8 설정**(사용자 결정 2026-10-24): 옵션 하나 “아무 동작 안 함 / 스누즈 / 해제”, 기본은 아무 동작 안 함(주머니 속 오조작 방지). 울림 화면이 그 값대로 동작하고, 잠금 해제 전에도 읽혀야 하므로 DE 저장소에 둔다. A5에서는 넣지 않았다(시스템 동작 그대로).

- **실제 로그인(I1, 2026-10-25, 진행 중 — 로컬 개발 서버 범위, 운영 배포는 사용자 결정 대기)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) I1 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **Firebase SDK 없이**: Credential Manager(`GetGoogleIdOption`, serverClientId = google-services.json의 웹 OAuth 클라이언트, P3)로 받은 Google ID 토큰을 Firebase가 직접 하는 REST 호출(`identitytoolkit … accounts:signInWithIdp`, `returnSecureToken`)로 Firebase ID 토큰과 바꾼다 — 서버가 검증하는 것은 Firebase 토큰이고, 그 뒤로는 서버 세션(90일)만 쓴다. 웹 클라이언트 ID·API 키는 빌드가 변형별 google-services.json(gitignore)에서 읽어 BuildConfig로(공개 식별자, 출력·로그 없음), 없으면 Google 로그인이 꺼진다.
  - **로그인 순서**(웹 W1과 같은 뜻): `POST /devices` → 403 `ENROLLMENT_REQUIRED`면 `POST /account/enroll`(16+ 확인은 시트에서 먼저, 정책 버전 `PolicyVersions`, 이름은 Google 이름 또는 주소 앞부분 1–40자, 표시 형식·시간대) → 같은 토큰으로 다시 `POST /devices`. 이 기기는 알람 받기로 등록을 청하고, 플랜 한도(422 `DEVICE_LIMIT_EXCEEDED`)면 받지 않는 채 로그인한다 — 기기 화면이 이유를 말한다(자동 축출 없음).
  - **세션**: 토큰은 앱 전용 CE 설정에만(로그·toString·백업 없음), 설치 ID는 로그아웃해도 유지. 로그인은 세션을 먼저 저장하고 그 세션으로 계정 이름을 읽는다(I1 리뷰 2). 401이면 화면 없이(이미 허용한 계정을 자동 선택) 다시 받아 한 번 갱신하고, 동시에 온 401은 하나로 합친다. 갱신은 거절된 그 계정만(P9, I1 리뷰 1): 그사이 다른 계정이 로그인했거나, 받은 토큰이 로그인 때와 다른 Google 신원(Firebase `localId`, 세션에 같이 저장)이면 서버에 묻지 않고, 서버가 다른 계정 세션을 내주면 저장하지 않고, 그 토큰으로 그 계정에 생긴 이 설치의 기기 행을 지운다(그 계정의 기기 수를 차지하지 않게, 그 세션도 함께 끝남 — 지우지 못하면 세션만 철회). 갱신은 이 기기의 수신을 그대로 둔다(FR-025, I1 리뷰 3): `POST /devices`에 `alarmEnabled`를 넣지 않아 서버가 저장된 값을 유지하고(s1d4, `be59e94`), 이 기기가 끄기를 들고 있을 때(대기 중인 끄기, 또는 서버가 마지막으로 답한 꺼짐)만 false를 보낸다. 응답의 수신 값이 이 기기의 현재 값이 된다. 대화형 로그인은 받기를 청한다(true, 한도면 false). **출시 조건**: 이 앱 변경은 s1d4가 들어간 서버가 운영에 배포된 뒤에만 낼 수 있다(운영은 `8b55630`, s1d4 미포함 — 옛 서버는 `alarmEnabled` 없는 등록을 받지 않는다). 로그아웃은 대기 중인 끄기를 먼저 보내 보고(backoff를 기다리던 것도 당겨서, 최대 10초 — I1 재리뷰 Low 2, 못 보내면 같은 계정의 다음 로그인 때 먼저), 서버 세션을 철회해 보고(오프라인이면 생략), 그다음 이 기기에서 계정 namespace(대기 철회·참여 끄기는 남김)·세션·초대 토큰을 지운다. 계정 삭제가 접수돼도 같은 정리를 한다(I1 리뷰 5).
  - **개발 서버**: 디버그 빌드만 `-PlarmuApiBaseUrl=…`(평문 HTTP 허용, Tailscale/LAN)과 `-PlarmuDevAuth=true`(서버 `AUTH_VERIFIER=dev-insecure`의 `dev:<설치>:<인증 시각>` 토큰, Google 없음). 릴리스는 `https://larmu.app/api/v1`과 Google만 — dev 토큰 클래스는 debug 소스 세트에만 있고 `checkReleaseApkBoundary`가 릴리스 dex에 없음을 검사한다(I1 리뷰 L7). play-services-auth가 끌어오는 fragment 1.2.5는 ActivityResult API의 lint(`lintVitalRelease`)에 걸려 1.5.7을 명시했다.
  - **로컬 개발 서버용 디버그 APK(화면 점검, 2026-10-29)**: `-PlarmuApiBaseUrl=http://<시험망 주소>:<포트>/api/v1 -PlarmuDevAuth=true -PlarmuFirebase=false`.
    `larmuFirebase=false`는 debug를 google-services.json 없이 빌드한다(FCM·Google 로그인 없음 — 운영 Firebase 프로젝트를 건드리지 않음, 릴리스에는 영향 없음).
    에뮬레이터·redroid 전 화면 점검 결과와 시안 비교표는 [docs/screens/emulator-2026-10-29](screens/emulator-2026-10-29/README.md).
  - **운영 서버 디버그 APK(I5/D10 실기기 준비, 2026-10-29)**: Tailscale 안 운영 서버(oracle-test3, Caddy `:80`)를 API로 쓰는 디버그 빌드 —
    `./gradlew :androidApp:assembleDebug -PlarmuApiBaseUrl=http://100.89.229.73/api/v1 -PlarmuDevAuth=false`. 제품 API는 `/api/v1`, 프로세스
    health는 `/api/health`. 디버그 빌드 타입만 평문 HTTP를 허용한다(`ALLOW_CLEARTEXT=true`, debug 매니페스트 `usesCleartextTraffic`). DEV_AUTH는
    끈다(운영 서버는 Google → Firebase 토큰만 받음). Firebase는 gitignore된 `androidApp/src/debug/google-services.json`(운영 Firebase 프로젝트
    `letsalarm-dev`, 패키지 `app.larmu.debug`)에서 빌드 때 읽어 FCM 리소스와 Google 웹 클라이언트 ID가 들어간다(파일이 없으면 Google 로그인·FCM이
    빠짐). 산출물은 `androidApp/build/outputs/apk/debug/androidApp-debug.apk`(debug 키 서명, 패키지 `app.larmu.debug`라 릴리스와 따로 설치됨). 다음
    빌드가 덮어쓰므로 보고한 파일은 `androidApp/build/outputs/i5/`에 따로 둔다. 설치는 오케스트레이터·사용자가 정한다.
  - **로그인 전 알람 이전(I3-5, 2026-10-28)**: 로그인하면 이 기기의 개인 알람을 고르게 하고(시안 `SH.migrate`), 고른 것은 `POST /imports` 하나로 보낸다(IMPORT outbox 행, import ID가 키). 서버가 받기 전까지는 이 기기의 알람으로 그대로 울리고 카드는 “저장 대기”(FR-003: 소유는 답 뒤에 옮김). 서버는 로컬 UUID가 비어 있으면 그대로 쓰므로 회차 ID(결정적)가 같다 — 그래서 답이 오면 그 알람의 모든 행(정의·버전·회차·회원 상태·저널·효과·표식·본 이벤트·예약·기기 설정·참여 사본)을 한 트랜잭션에서 계정 namespace로 옮기고 회원 행의 사용자를 계정 사용자로 바꾼다(`LocalLedger.moveAlarm`): 같은 회차 ID가 두 namespace에 있지 않고, 지금 울림·예약·기록이 그대로 이어진다. 보낸 뒤 이 기기에서 바꾸거나 지웠으면 그 변경은 가져온 내용을 base로 한 쓰기로 이어 보낸다 — 옮기기와 그 쓰기는 한 트랜잭션(리뷰 A4; 동기화가 먼저 온 경우의 옮기기·서버 정의 받기·쓰기도, 후속 A-L1). 옮길 때 revision은 답이 말한 값이 아니라 이전이 만든 1이다(리뷰 A2: 같은 키의 재시도 답은 지금의 revision을 주므로, 그 사이 웹에서 바뀌었으면 그 값은 동기화로 더 새것으로 오고, 이 기기의 변경은 1 위에서 409로 만나 비교된다 — 덮어쓰지 않음). 서버가 다른 ID를 주면(그 UUID가 이미 있음) 이 기기의 사본은 보통 삭제 규칙으로 내리고 계정 쪽은 동기화로 온다 — 그 경우 늦은 울림 창 안의 회차가 한 번 더 울 수 있다(한계, 서버가 UUID를 비어 있는 동안 지키므로 드묾). 같은 경우 이전을 기다리는 동안 이 기기에서 지운 알람은 서버의 새 ID로 되살아난다(한계: 서버는 받은 내용으로 만들었고, 다른 ID에는 그 삭제를 이어 보내지 않음). 답을 잃은 사이 웹에서 그 알람을 지워 삭제(이벤트든 스냅숏 묘비든)가 먼저 왔으면, 늦은 답은 계정 쪽 묘비 위로 옮기지 않고 이 기기의 사본을 내린다 — 지금 울림·스누즈는 해제로 기록하지 않고 멈추고, 예약과 Direct Boot 표식도 함께; 이전은 끝난다(그 전에는 늦은 답이 원장 충돌로 실패해 이전이 영영 열려 있었음). 답이 올 때까지는 이 기기의 알람으로 울린다. 답보다 동기화가 먼저 오면(답을 잃음, 같은 계정의 다음 로그인) 계정 알람의 ID가 이 기기 알람의 ID인 것은 그 알람을 가져온 것이므로 같은 방식으로 먼저 옮긴 뒤 서버 값을 받는다. 로그인한 동안 새로 만든 개인 알람도 같은 길로 계정에 간다(바로 울리고, ID 그대로 계정의 것이 됨). 로그아웃하면 아직 답이 없는 이전은 대기 행과 함께 사라지고 알람은 이 기기에 남는다. 스누즈 간격은 이전에 실리지 않아 서버 기본값이 될 수 있다(참여 쓰기로 다시 맞추는 것은 한계).
  - **서버 포트**(그룹·그룹 일정·기기·내 데이터): 프로세스 하나의 `AndroidNetwork`가 `LarmuApi`·세션과 함께 들고, 로그인·로그아웃·계정이 바뀌면 이전 계정의 그룹·기기 목록과 공개 revision·내보내기 파일을 버리고 다시 읽는다(I1 리뷰 5). 그룹을 만들거나 초대를 받기 전 이름이 다르면 계정 이름을 먼저 바꾼다(D3, `PATCH /account/profile`의 프로필 revision). 공개 쓰기는 마지막으로 읽은 공개 revision 위에, 초대 토큰은 요청 본문에만. 그룹 일정은 온라인이면 서버(`POST /alarms`·`PATCH /alarms/{id}`의 확정 revision).
  - **공개 끄기·기기 수신 끄기는 철회**(FR-025, I1 리뷰 4로 I3를 기다리지 않고 넣음): 오프라인이어도 이 기기에서 바로 꺼지고, 계정 namespace 원장의 철회 outbox(`SHARE_OFF`·`DEVICE_RECEIVE_OFF`)에 대기해 다른 행보다 먼저 가며 답과 함께만 끝난다(`OutboxSender`, 계정당 하나). 보내는 때: 대기 직후, 연결이 돌아올 때, 앱이 앞으로 올 때, 로그인 뒤(이 셋은 backoff를 기다리던 철회도 당김). 화면은 대기 중이면 꺼짐·대기 표시(기기 행 `offPending`, 수신 수에서 뺌)이고, 그 전에 시작된 서버 읽기가 켜짐을 들고 와도 되돌리지 않는다(수신은 클라이언트 fence 아래 원장에, 공개는 더 새 공개 revision만). 공개 revision의 출처는 원장 하나(`share_state`): 백그라운드에서 간 끄기의 답이 올린 revision이 다시 켜기 CAS의 base가 된다(I1 재리뷰 Low 1). 다시 켜기는 온라인에서만, 같은 대상의 끄기가 먼저 간 뒤에. 이 기기에서 울리는 계정 알람에 수신 끄기를 적용하는 것은 계정 알람이 원장에 들어오는 동기화(I3)와 함께.
  - **그룹 일정의 오프라인 초안·409 비교는 I3**: 계정 namespace의 알람 원장(I3)이 필요해, 지금은 저장 실패(확정 일정 그대로)로 답하고 초안을 남기지 않는다 — 편집기의 오프라인 초안 안내와 맞지 않는 점은 I3에서 해소. 권한 없음은 403·404(그룹에서 빠짐 — 서버가 숨김)·422 `GROUP_ARCHIVED`, 삭제된 알람(410)은 저장 실패.
  - **내 데이터의 서버 부분**: 재인증은 Credential Manager 계정 선택(대화형) → `POST /sessions/reauth`, 권리 호출의 401 `REAUTH_REQUIRED`·`REAUTH_STALE`은 세션 갱신이 아니라 재인증 시트로. 계정 데이터 요약(`GET /account/data`)도 최근 재인증이 필요해(D8) 재인증 뒤 다시 읽는다. 내보내기는 작업을 요청하고 1초마다 최대 30번 확인한 뒤 받은 JSON을 그대로 SAF로 저장, 링크가 유효한 동안 다시 받기 — 저장 창을 닫으면 실패가 아니라 “저장하지 않았어요”와 다시 받기(새 작업 없음), 그 파일은 요청한 계정에게만. 삭제 요청은 그룹별 승계 대상과 함께 보내고, 접수되면 이 기기에서 계정을 끝낸다(위 세션). 기기 화면의 무료 플랜 표시는 서버 한도(기기 3·울림 1·웹 세션 1)로 판정한다(웹 W7/W8과 같음).
  - **계정 기록은 I3로**: `GET /history/me`는 회차별 마지막 행동만 주고 적용된 그룹 명령에 효과 ID가 없어(`HistoryEffectDto`) 기기 줄과 같은 키로 합칠 수 없다 — 그대로 붙이면 같은 명령이 두 줄이 된다. 동기화(I3)로 효과가 원장에 들어오면 기기 줄이 되고, 서버 DTO에 효과 ID를 더할지는 그때 정한다(공유 프로토콜 동결).
  - **로그아웃 경고**는 보내지 않은 참여 끄기도 철회 수에 더한다(A4 리뷰 L4, 원장의 opt-out 행 — v9). **시험 알람 정리**: 앱 화면이 앞으로 올 때마다 답이 기록됐는데 아직 남은 시험 알람을 지운다(A2 재확인 L-b, 답은 기록에 남음). 계정 이전에서 시험 알람 빼기는 이전과 함께 I3.

- **계정 namespace(I3-3, 2026-10-25)**: 엔진은 두 namespace를 섞지 않고 함께 울린다 — 이 설치의 로컬(로그인 전에 만들어 이 기기에 남은 알람, 로그인해도 그대로 울림)과 로그인한 계정의 `account:<userId>`(동기화가 가져올 계정 알람). 알람·회차를 받는 모든 진입점(편집·스위치·울림·내 행동·서버 반영)은 그 알람·회차가 있는 namespace를 찾아 쓰고, 목록·기록·Direct Boot 사본·전체 재조정은 둘 다 다룬다(DE 사본은 회차만 알아 병합 때 회차로 namespace를 찾는다). 로그인하면 계정 namespace를 시작하고(다른 계정이 남아 있으면 먼저 끝냄: A→B, 서로의 대기 행도 섞이지 않음), 계정이 끝나면(로그아웃·원격 로그아웃·삭제) 그 계정의 울림을 이 기기에서 바로 멈추고(해제로 기록하지 않음) 예약과 DE 표식을 지운 뒤 namespace를 정리한다(대기 철회·참여 끄기는 남김, 삭제된 계정은 남김없이). 앱이 시작될 때 세션 저장소와 엔진의 계정을 맞춘다(그 사이 끝난 세션은 끝내고 모르는 세션은 시작). 맞추기는 실행될 때의 세션을 읽고 다른 세션 변경과 차례로 돈다(I3-3 리뷰 L2: 철회 푸시로 깬 프로세스에서 먼저 끝난 계정을 되살리지 않음). 계정을 끝낼 때는 세션을 먼저 지우고 namespace를 정리하므로, 그 사이 프로세스가 죽으면 다음 시작의 맞추기가 namespace를 끝낸다. 삭제된 계정이면(세션 저장소가 기억, 같은 계정이 다시 로그인하면 지움) 대기 행도 남기지 않는다. **지금 한계**: 로그인 뒤 새로 만든 개인 알람은 아직 로컬 namespace에 만들어진다(계정 개인 알람 쓰기 `ALARM_WRITE`는 I3-5).
- **계정 상태의 적용(I3-4, 2026-10-28)**: FCM과 `GET /sync`가 같은 길(공유 디코더·봉투 검증)로 계정 상태를 로그인한 계정의 namespace에만 적용한다 — `ALARM_UPSERT`(정의는 공유 aggregate reducer: 새것만, 묘비가 이김), `ALARM_DELETE`, `PARTICIPATION_CHANGED`·`CONSENT_CHANGED`(이 사용자의 것만, 새것만 — 이 기기의 대기 철회·참여 끄기가 여전히 이김), `SHARING_CHANGED`(공개 revision), 알람과 함께 온 이 사용자의 열린 회원 상태와 아직 유효한 원격 효과. ACK는 적용했거나 이미 가진 것이면 `APPLIED`(가진 revision), 더 새 값이 있으면 `STALE`; 잠금 해제 전이거나 그 계정이 이 기기에 없으면 ACK 없이 기다린다. 이제 증분은 상태 이벤트에서 멈추지 않는다. **이 기기의 바인딩**(웹·다른 기기가 고른 “울릴 기기”)은 이 기기의 알람별 수신 스위치가 되고, 끄면 지금 울림도 끝난다(해제로 기록하지 않음, 알람별 수신 스위치와 같음). 바인딩은 함께 온 참여가 받아들여질 때만 따른다 — 서버가 바인딩을 바꿀 때 참여 revision을 올리므로, 순서가 뒤바뀐 FCM이나 오래된 스냅숏의 바인딩은 되돌리지 못한다(I3-4 리뷰 M1). 알람과 함께 온 회원 상태와 효과는 항목마다 따로 중복을 판정한다(`<eventId>:state:<회차>`, `<eventId>:effect:<효과>` — 같은 회차의 상태와 효과, 효과 둘이 함께 와도 원격 해제·스누즈를 잃지 않음, 리뷰 H1). **바인딩 쓰기(I3-5)**: 계정 알람의 이 기기 수신 스위치를 바꾸면 바로 적용하고 이 기기의 바인딩으로 서버에 보낸다(`PUT /devices/{id}/alarm-bindings/{alarmId}`, 같은 `ALARM_WRITE` 행 — 알고 있는 바인딩 revision이 base, storage v12 `device_alarm_setting.binding_revision`). 동기화의 바인딩은 그 revision이 여기서 아는 것보다 클 때만 따르고(함께 온 참여가 새것이어도 바인딩이 오래되면 그대로), 서버 복원 뒤에는 revision과 관계없이 받는다(리뷰 Medium 2). 이 기기의 바인딩 쓰기가 아직 가는 중이면 동기화의 바인딩은 revision만 받고 스위치를 뒤집지 않는다(자기 쓰기의 메아리이거나, 이 쓰기가 409로 만날 다른 곳의 값). 409면 본문의 `currentRevision`을 받아 지금의 스위치 값을 그 위에 다시 보낸다 — 바인딩은 이 기기의 것이라 이 기기 스위치가 마지막 말이다(문서와 다른 결정, 리뷰 Major 1: v12 이전 설치는 revision을 몰라 base 0으로 보내고 늘 409를 받으므로, 버리면 스위치가 서버에 영영 닿지 않음). 409의 revision은 그대로 받는다(서버 복원 뒤에는 더 낮거나 0일 수 있음; 복원 스냅숏에 이 기기 바인딩이 없으면 아는 revision도 지운다, 후속 B-L1). **한계**: 이 기기가 오래 오프라인인 동안 웹의 “울릴 기기”에서 더 나중에 바꾼 값도, 이 기기의 대기 바인딩이 다시 보내지며 덮어쓴다. 바인딩이 422 `PARTICIPATION_REQUIRED`(참여하지 않음)나 403으로 거절되면 스위치를 그 변경 전 값으로 되돌린다(정의 거절과 같음, 후속 B-L2 — 꺼짐으로 돌아가면 지금 울림도 끝남). **한계**: 이 동작 전(`9afd628` 이전)에 큐에 들어가 있던 바인딩 행은 변경 전 값을 담지 않아, 거절돼도 스위치를 되돌리지 않는다(사유만 남고 스위치는 사용자가 둔 값). **스위치 화면은 두지 않았다**: 시안의 “울릴 기기”는 기기별 적용 상태만 보이고 알람별 스위치가 없다 — 쓰는 길만 있고, 화면에 내놓는 것은 디자인 결정(보고). 카드와 편집기는 이 기기가 계정 알람을 받지 않는 동안 “이 기기: 꺼짐”을 보인다(알람별 스위치와 이 기기 수신을 함께 반영). **이 기기 수신 끄기(FR-025)**: 계정 알람은 이 기기가 받을 때만 울린다 — 서버가 말한 이 기기의 `alarmEnabled`, 여기서 낸 끄기가 대기 중이면 끔, 모르면 켬. 끄기(기기 화면의 끄기 대기·서버 답·스냅숏·다른 곳에서 끔)가 되는 순간 계정 알람의 지금 울림이 끝나고(해제로 기록하지 않음) 예약이 사라지며, 다시 켜지면 다시 예약한다. 네트워크 쪽의 원장 호출은 모두 엔진을 거쳐 이 변화를 바로 판정한다. 이 설치의 로컬 알람은 이 스위치와 무관하게 울린다(로그인 전 알람은 이 기기의 것).
- **계정 개인 알람 쓰기(I3-5, 2026-10-28)**: 로그인한 계정의 개인 알람을 이 기기에서 바꾸면(편집·켜고 끄기·삭제) 바로 적용해 그대로 울리고(FR-015 로컬 반영) 카드에 “저장 대기”를 보인다. 정의는 `LOCAL_PENDING`, revision 표시는 바꾼 기준인 서버 revision에 그대로 둔다 — 그래야 그 사이 다른 곳에서 바뀐 값이 들어오고, 이 변경은 그 값과 409로 만난다. `ALARM_WRITE` 행이 변경을 나른다(payload `AlarmWrite`: `PATCH /alarms/{id}`의 내용과 `baseRevision`, 비교 화면용 base 내용과 그 일정 버전(이 기기 것, 보내지 않음); 삭제는 `DELETE ?baseRevision=`). **쓰기 순서(리뷰 A1·A5·Major 1, 정의·참여·바인딩 공통)**: aggregate(알람, `p:` 참여, `b:` 이 기기 바인딩)마다 첫 열린 행은 보내는 중일 수 있어(보내는 쪽이 표시를 남기지 않음) 절대 바꾸지 않는다. 그 사이의 변경은 뒤의 대기 행 하나가 받고(`selectDueOutbox`가 앞 행이 끝날 때까지 내주지 않음, 이후 변경은 그 행을 갱신), 앞 행의 답이 오면 답의 revision·내용 위로 옮겨 보내거나 서버가 이미 그 값이면 끝낸다. 답은 그 행의 키로 온 것만 받는다. 대가(결정): 오프라인에서 여러 번 바꾸면 서버 revision이 하나가 아니라 둘 오른다(첫 변경과 마지막 변경 — 첫 행이 이미 갔는지 알 수 없어서; 멤버·다른 기기는 첫 변경을 잠시 받는다). 답: 2xx는 서버 정의를 확정으로(같은 번호의 일정 버전은 서버 것, 서버 현재 버전보다 높은 로컬 버전은 버림 — 다른 곳의 변경이 동기화로 먼저 와도 같다), 409 `REVISION_CONFLICT`는 내 변경을 비교할 초안(`REVISION_CONFLICT`, base·내 것·최신)으로 두고 그동안 최신 서버 값으로 울린다(PRD 6.4: 비교 후 재적용, LWW 없음), 그 밖의 거절은 사유를 단 초안이고, 정책·권한 거절(422·403)이면 이 기기의 알람을 쓰기가 시작한 base(그 revision·일정 버전)로 되돌린다 — 거절된 내용이 이 기기에서만 울리지 않게(리뷰 A3; 버전을 모르면 같은 규칙의 마지막 버전). 서버에서 지워진 알람(410 `ALARM_DELETED`, 볼 수 없는 404)이면 되돌리지 않고 이 기기에서도 지운다(아는 revision 위의 묘비, 초안 없음 — 후속 A-L2). 그 밖의 4xx(400 등)는 초안만 남기고 내용은 그대로다. 비교·거절 초안의 “내 것”은 이 기기의 마지막 변경이고, 뒤에 기다리던 행도 함께 끝난다. 삭제는 다른 곳의 변경을 이긴다(최신 revision 위에 다시 보냄, 편집 뒤에 기다리던 삭제도). 스누즈 간격은 참여의 값이라 `PUT participation` 쓰기로 보내고 서버가 받은 뒤에 적용한다(409면 서버 값, D6 — 같은 base에서 고른 뒤의 선택도 함께 물러남). 편집기는 마지막으로 고른 간격(가는 중이면 그 값)을 보인다. 로그아웃 경고의 초안 수에 보내지 않은 변경도 센다. 열린 화면의 목록은 동기화·메시지·쓰기 답 뒤에 다시 읽는다.
- **그룹 알람 참여 켜기(2026-11-02, 화면 점검 결정 1)**: 가입 직후·그룹 화면·오늘 카드·편집기의 참여 켜기는 `PUT /alarms/{id}/participation`(`optedIn=true`, 알고 있는 revision — 행이 없으면 0, 원격 동의는 꺼진 채)을 `ALARM_WRITE` 참여 행으로 보낸다(같은 쓰기 순서 규칙: 앞 행은 바꾸지 않고 뒤에서 대기). **서버 답으로 참여가 확정되기 전에는 예약하지 않는다** — 그동안 스위치는 켜짐, 카드는 “저장 대기”. **오프라인이면 outbox에서 기다렸다 연결되면 보낸다**: PRD FR-008은 오프라인 끄기만 “즉시”로 정하고 켜기는 정하지 않았으며, 시안의 온라인 가드 목록(비일정 쓰기)에도 참여 켜기는 없다(시안 `toggleAlarm`은 바로 켜고 동기화 표시). 확정 전에 울리지 않으므로 FR-015의 “확정되지 않은 것으로 울리지 않음”과도 맞는다. 답이 오기 전에 다시 끄면 끄기가 뒤에서 기다렸다 답의 revision 위로 가고, 그 사이에는 울리지 않는다(다시 켜면 더 보내지 않음). 이 알람의 열린 참여 끄기·동의 철회가 있으면 그 뒤에 보낸다(`selectDueOutbox`). **409는 버리지 않고 서버 값 위로 다시 보낸다**(서버가 이미 참여 중이면 끝) — 켜기는 참여 여부만 바꾸고 나머지는 서버 값을 따르므로 다른 곳의 변경을 덮지 않는다(문서와 다른 결정: 참여 쓰기의 D6 “다른 곳이 이김”의 예외; 끄기 답으로 revision이 오른 경우 사용자의 켜기를 잃지 않으려고). 그 밖의 거절(404 등)은 조용히 끝나 스위치가 꺼짐으로 돌아간다. 편집기에서 참여와 동의를 함께 켜면 두 단계 시트를 거친 동의를 켜기와 함께 보낸다(`consentConfirmed`). 로그인 없는 설치는 쓸 서버가 없어 그대로 “연결이 필요해요”. **한계**: 이미 참여한 그룹 알람의 스누즈 간격·범위 변경 저장은 아직 서버 쓰기가 없어 “연결이 필요해요”로 끝난다.
- **화면 점검 결정 5(2026-11-02)**: 계정 카드의 주소는 서버 프로필의 `email`을 받자마자 가려(`ji•••@gmail.com`, `maskEmail`) 그 형태만 세션 저장소에 둔다 — 원문은 저장·로그하지 않고, 로그인 때 읽으므로 이미 로그인한 기기는 다음 로그인부터 보인다. 시간대 시트의 지명은 기기 ICU 그대로 쓰고 앱 쪽 지명 표를 두지 않는다(그래서 `Kolkata`처럼 번역이 없는 지명이 남을 수 있음).
- **그룹 일정 초안과 비교 화면(I3-5, 2026-10-29)**: 관리자의 그룹 일정 저장은 온라인이면 지금처럼 서버가 받고, 연결이 없으면 계정 원장에 초안으로만 둔다(FR-015: 이 기기에 적용하지 않음 — 확정 일정이 계속 울림, 공유 `DraftPolicy`: 다시 편집해도 처음 base·새 키) — 같은 `ALARM_WRITE` 행이 연결되면 보내고(새 알람은 임시 ID로 `POST /alarms`, 바꾼 것은 base 위 `PATCH`), 답이 오면 초안이 끝난다(오는 사이 다시 고쳤으면 서버 ID·새 revision 위에 이어 보냄). 409 `REVISION_CONFLICT`는 개인·그룹 모두 비교할 초안(base·내 것·최신, 그동안 최신이 울림)이 되고 카드에 “비교 필요”가 붙는다 — 카드를 누르면 편집기 대신 비교 화면(`Route.Conflict`, 공유 `ConflictScreen`·`ConflictPort`)이 열린다. 고른 대로 저장은 최신 revision 위에 다시 보내고(개인은 이 기기에 바로 적용, 그룹은 초안으로), 최신 그대로 두기는 내 변경을 버린다. **다시 편집**(리뷰 Medium 3, 웹 W2·`DraftPolicy.reedit`과 같음)은 편집기를 내 편집과 원래 base로 연다 — 그룹은 비교 초안이 편집기의 보관 초안이 되고, 개인은 `Route.Edit(reedit)`이 내 편집에서 시작한다. 다시 저장하면 원래 base 위로 가므로 서버가 다시 409로 답하고 비교가 돌아온다(사람이 보지 않은 최신 위에 저장하지 않음). 그동안 “비교 필요”는 사라지고 “저장 대기”가 된다(개인은 그 내용으로 이 기기에서 울림). 저장하지 않고 닫으면 비교는 그대로 남는다. 온라인 편집기 저장의 409도 바로 비교 화면으로 간다 — 비교의 base는 실제로 보낸 revision과 편집기가 연 내용이다(그 사이 동기화로 받은 확정본이 아님, 리뷰 Low 5). 개인 알람의 최신은 “다른 기기나 웹”이 저장한 것으로 보인다(누가·언제 저장했는지는 저장하지 않으므로 비교 머리글에 시간을 쓰지 않는다 — 그룹도 “다른 관리자”; 서버 DTO에는 `updatedAt`·`updatedByDisplayName`이 있어 원장에 두면 보일 수 있음). 역할 때문에 거절된 초안(403 ROLE_REQUIRED·FORBIDDEN, 비멤버에게 숨겨진 404 — 보관된 그룹의 422 `GROUP_ARCHIVED`는 최종)은 사유와 함께 남고, ROLE_CHANGED 힌트가 오면 그룹 목록을 다시 읽어 다시 관리자이면 그대로(같은 base·키) 다시 보낸다. 그 사이 다시 고친 초안이면 고친 내용만 새 키로 보낸다(옛 내용을 먼저 보내 revision이 둘 오르고 멤버가 옛 내용으로 울리지 않게, 리뷰 Low 4). 강등은 따로 할 일이 없다 — 서버가 받지 않으면 초안이 사유를 남긴다. 그룹을 나가 알람을 잊으면 그 초안과 보내지 않은 쓰기도 끝난다(`ALARM_GONE`).
- **그룹 이름(I3-5)**: 그룹 알람 카드의 그룹 이름은 서버가 마지막으로 준 그룹 목록(스냅숏의 그룹, 그룹 화면·메시지 확인·ROLE_CHANGED의 목록 읽기)에서 멤버십 epoch와 함께 계정별 앱 설정에 둔 값이다. 목록을 아직 못 읽었으면 비어 있고, 계정이 끝나면 지운다.
- **스냅숏(I3-4, 2026-10-28)**: 계정의 첫 동기화·410·RESYNC 힌트(기기 화면의 다시 보내기)는 `GET /sync/snapshot`을 받는다 — 이 기기 수신을 담아 클라이언트의 수신 울타리 안에서 적용하고(쓰기와 엇갈리면 다시 읽음), 멤버십 epoch 목록과 계정 이름도 함께 바꾼다. 엔진은 이 기기 수신(끄면 계정 알람의 지금 울림이 끝남) → 그룹별 공개 → 알람(새것만: 이 기기에 더 새 값이 있으면, 로그아웃 동안 참여 끄기를 위해 남긴 확정 동의 사본도 포함해 아무것도 바꾸지 않음 = STALE) → 30일 안의 묘비 순으로 적용하고, 계정이 더 보지 못하는 알람(그룹을 나감, 묘비 기간 전에 삭제됨)은 잊는다(묘비가 아님 — 다시 들어오면 돌아옴; 시작 안 한 회차는 놓고, 시작한 울림은 끝까지 둠; 그 알람의 기록 줄도 이 기기에서 사라진다). 그다음 cursor가 스냅숏의 cursor가 되고, 이 기기가 가진 각 알람의 revision을 `POST /sync/acks`의 `alarms`(G1)로 알린다. fetch 하나에 스냅숏은 한 번(그 직후 다시 필요하면 다음 fetch). DEVICE_DISABLED 힌트는 `GET /devices`로 이 기기 수신을 다시 읽는다. **서버 복원 감지**: cursor가 닿았던 가장 큰 eventSeq를 따로 둔다(storage v11 `sync_reached`, 410과 대기 행을 남기는 로그아웃에도 남고 삭제된 계정이면 지움). 스냅숏이 복원된 서버의 것인지는 공유 `SyncCursor.serverRestored`로 판정한다(서버 s1d6: 복원은 새 sync 세대(cursor 상위 비트)로 시작하고 그 전의 모든 cursor는 410 `FULL_SYNC_REQUIRED`·reason `SERVER_RESTORED`를 받는다 — 세대가 올랐거나 같은 세대에서 cursor가 뒤로 갔으면 복원). 그때 서버의 알람·참여·공개를 revision과 관계없이 받는다(이 기기의 묘비도 물러남). 남은 참여 끄기는 복원된 참여 위로 옮겨 다시 보낸다(이미 참여하지 않으면 끝) — 다른 곳의 변경이 끄기를 이기는 D6의 **의도적 예외**다: 복원으로 내려간 revision은 누군가의 결정이 아니라 서버가 끄기를 받기 전으로 돌아간 것이다. 복원된 알람의 일정 버전은 서버의 것이 정한다 — 복원 전에 이 기기에 쓴 더 높은 버전은 버리고, 같은 번호는 서버 내용으로(리뷰 M3). **cursor는 스냅숏만 만든다**: 증분은 있는 cursor만 앞으로 옮기고, 페이지의 ACK·위치는 그 페이지를 읽은 세션(epoch)이 아직 이 기기의 계정 세션일 때만 한 번에 쓴다 — 로그아웃·재로그인 사이에 읽은 페이지가 새 namespace에 cursor를 만들어 다음 로그인의 스냅숏을 건너뛰게 하지 않는다. fetch는 세션을 계정이 아니라 토큰으로 비교한다(리뷰 M2). **잊는 알람의 초안**: 계정이 더 보지 못하는 알람을 잊을 때 그 알람의 초안도 지운다 — 보내지 않은 쓰기와 함께 I3-5에서 다룬다. **동기화 계기**: 로그인 직후, 앱으로 돌아올 때, 연결이 돌아올 때 — 대기 행(철회 먼저) → 동기화(cursor가 없으면 스냅숏부터) → 그 동기화가 남긴 ACK·revision 보고. 실패하면 네트워크 조건의 WorkManager가 다시 한다. 그 밖에 FCM의 fetch 힌트와 FCM이 버린 메시지(I2).
  - **늦게 온 grant 답**(I3 재리뷰 L1): 참여 끄기 전에 보낸 이 기기의 동의 켜기 CAS의 200은 우리 쓰기라 끄기의 base를 그 revision으로 옮긴다(그 하나뿐인 변경일 때 — 더 있으면 D6 규칙). **보존한 동의 사본**(L2): 로그아웃 뒤 끄기를 위해 남긴 사본은 그 끄기가 끝나면(보냄·버림·이미 나감), 그 계정이 이 기기에 로그인해 있지 않고 그 알람에 대기 행이 더 없을 때 함께 지운다. 로그인 여부는 원장의 session 행이 아니라 세션 저장소가 말한다(I3-3 리뷰 L4: I3-3 전에 로그인한 설치는 맞추기 전까지 session 행이 없다 — 원장은 `LocalLedger(db, signedIn)` 포트로 묻고, 기본값만 session 행). 끄기의 답이 확정 사본보다 오래돼도(동기화가 먼저 옴) 끄기는 끝나고 더 새 값이 남는다. **동기화로 먼저 온 우리 grant 결과**(I3-3 리뷰 L3): 동의 켜기 CAS가 아직 200을 받지 못했을 때 그 결과(공유 `ConsentPolicy.setAllow`로 그 종류만 켠 쓰기 하나 — 각 동의 epoch + 1, 범위 유지, revision + 1, 그 밖에 바뀐 것 없음, 재리뷰 N2)가 동기화·FCM으로 먼저 오면 200과 같이 우리 쓰기로 보고 끄기의 base를 옮긴다. 그 밖의 변경이 섞였으면 D6. **grant CAS의 범위(b49b659 재리뷰 L-b 확인)**: 확인 대기 grant를 서버로 보내는 길은 아직 없다(대기 grant는 이 기기에만 있고 명령을 들이지 않는다 — 그 전송은 참여 쓰기와 함께 I3 남은 일). 그 길이 범위도 함께 보내게 되면 판정에 `ConsentPolicy.setScope` 결과도 더해야 한다 — 그때까지 같은 쓰기에서 범위까지 바뀐 값은 우리 쓰기로 보지 않는다(끄기를 버리는 쪽: 우리 것이라 잘못 보고 남의 변경 위에 끄기를 보내지 않음).
- **세션 철회(s1d5 연동, 2026-10-25 — 서버 s1d5가 운영에 배포된 뒤 출시)**: 계정이 일부러 끝낸 세션(401 `SESSION_REVOKED`, 또는 SESSION_REVOKED 푸시)은 화면 없이 갱신하지 않는다 — 갱신하면 이 기기를 다시 등록하게 된다. `SessionAuth.sessionRevoked`(클라이언트가 401 `SESSION_REVOKED`마다 부름)와 푸시가 같은 길로 간다: 그 세션이 아직 이 기기의 것일 때만 이 기기에서 계정을 끝내고(그 사이 다른 세션이면 무시, 한 번만 — I3-3 리뷰 L1: 계정이 아니라 그 세션의 토큰으로 비교하고, 로그인·갱신·끝내기·맞추기는 잠금 하나로 차례로 돌아 401과 푸시가 함께 와도 한 번, 같은 계정 재로그인의 새 세션은 끝내지 않음. 기다리는 동안 철회된 세션의 갱신은 받은 새 세션을 저장하지 않고 철회. 이 기기가 스스로 한 로그아웃·계정 삭제는 토큰이 아니라 그 계정의 지금 세션을 끝낸다 — 그 사이 만료 401로 갱신된 세션이 서버에서 철회되는 그 세션이다(2c54555 재리뷰 N1). 그 로그아웃·삭제가 진행되는 동안 그 계정에 온 철회 보고(서버가 받아들인 뒤 다른 요청의 401 SESSION_REVOKED)는 계정을 끝내되 안내하지 않는다 — 그 화면이 말한다(재리뷰 L-a). FCM 메시지의 ACK도 페이지처럼 그 메시지를 확인한 세션(epoch)이 아직 이 기기의 계정 세션일 때만 남긴다), 사유를 사람에게 알린다 — `SIGNED_OUT`·`REMOTE_SIGN_OUT`·`DEVICE_REMOVED`·`ACCOUNT_DELETED`·`REPLACED_BY_NEW_WEB_SESSION`마다 다른 문장, 모르는 사유는 일반 안내(`app.ended.*`, 대화상자 한 번). 이 기기가 스스로 로그아웃·계정 삭제를 했을 때는 그 화면이 말하므로 이 안내는 없다. 요청의 결과도 같은 뜻으로 읽는다(`Failure.revokedSession` → 그룹·일정·내 데이터는 로그아웃 상태). **남은 outbox 행**: 로그아웃과 같다 — 철회와 참여 끄기(와 그 기준 동의 사본)는 같은 계정의 다음 로그인 때 먼저 보내려고 남기고, 나머지 행(내 행동·ACK)은 버린다. 계정 삭제(`ACCOUNT_DELETED`, 또는 이 기기에서 요청한 삭제)는 다시 로그인할 일이 없으므로 대기 행까지 모두 지운다.
- **실제 FCM(I2, 2026-10-25, 로컬 범위 — 운영 전송 확인은 배포·실기기 지시 뒤)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) I2 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **FID로 등록(m3 “FID 재검토” 결론)**: firebase-messaging 25.1(2026-06)부터 등록 토큰 API(`getToken`·`onNewToken`)가 deprecated되고 Firebase installation ID 등록(`register()`·`onRegistered`, 매니페스트 `firebase_messaging_installation_id_enabled`)이 생겼다 — 26.0.1을 쓰고 FID만 쓴다(둘을 섞지 않음). FID는 기기 행의 기존 `pushToken`으로 올린다(`PATCH /devices/{id}`, 계정·기기·FID마다 한 번, 회전·새 로그인이면 다시). 못 올리면 앱이 열려 있을 때는 앱 복귀·연결 복구 때(MainActivity), FCM 콜백에서 생긴 것은 네트워크가 생기면 WorkManager가(`AccountSyncWorker`) 다시 올린다. 서버의 FCM 전송은 이전 기간 동안 `token` 필드가 FID도 받아 지금 그대로 동작하고, `fid` 필드(`Message.setFid`)로 바꾸는 것은 서버 몫(보고).
  - **로그인한 동안만 FCM**: 자동 초기화를 끄고(`firebase_messaging_auto_init_enabled=false`) 로그인 뒤에 켜고 등록, 계정이 끝나면(로그아웃·삭제·원격 로그아웃) 끄고 등록을 지운다 — 로그인 전 로컬 전용 설치는 FCM 백엔드에도 아무것도 보내지 않는다(PRD 8). Analytics는 넣지 않는다(FCM 전달 보고는 없음).
  - **Firebase SDK 설정은 플러그인 없이**: 빌드가 변형별 google-services.json(gitignore)에서 google-services 플러그인이 만들던 리소스(`google_app_id`·`google_api_key`·`gcm_defaultSenderId`·`project_id`, 공개 식별자)를 만들어 `FirebaseInitProvider`가 초기화한다. json이 없는 빌드는 FCM이 꺼진다.
  - **받은 메시지**: FCM 데이터 → 공유 디코더·봉투 검증(대상 설치·세션·멤버십 epoch·TTL) → 엔진의 공유 reducer — 지금 울리는 회차의 HIGH STOP/SNOOZE는 네트워크를 기다리지 않고 바로 적용된다. ACK(RECEIVED/APPLIED/UNSUPPORTED/STALE/FAILED, 전달 ≠ 적용)는 계정 outbox(`ACK` 행, 같은 메시지를 두 번 받아도 한 행)로 보낸다. 로그인 전·첫 잠금 해제 전에는 적용도 ACK도 없다(기기 식별을 추측하지 않음, 서비스는 direct-boot aware 아님). 다른 설치·계정 앞으로 온 메시지(`TARGET_MISMATCH`)는 ACK하지 않는다. FCM 콜백이 시작한 일은 그 안에서 끝낸다(그룹 다시 읽기·ACK 전송·증분·FID 업로드를 합쳐 최대 8초) — 남은 것은 보호 없는 백그라운드가 아니라 네트워크 조건이 걸린 WorkManager가 맡는다(I2 리뷰 M1). 작업은 하나(새 요청이 대기 중인 것을 바꿈 — 오프라인 동안 사슬이 길어지지 않게)이고, 증분 요청은 앱 설정의 카운터라 바뀐 요청에도 잃지 않으며 증분이 실패하지 않았을 때만 끝난다. 자기 backoff를 기다리는 행은 다음 계기(앱 복귀·다음 FCM·연결 복구)에 간다. 기다리게 된 메시지(그룹을 읽지 못함)는 증분을 요청해 둔다. FCM이 쌓인 메시지를 버리면(`onDeletedMessages`) 증분으로 읽는다. 그룹 메시지의 멤버십 epoch는 서버 그룹 목록에서 읽은 값(계정별 앱 설정, 목록마다 교체) — 메시지의 epoch가 그보다 크거나 모르는 그룹이면(다른 기기·웹에서 가입·재가입) 그룹 목록을 다시 읽고 다시 확인하며, 읽지 못하면 STALE ACK 없이 기다린다(I2 리뷰 M2). 검증된 SESSION_REVOKED가 이 세션이면 이 기기에서 계정을 끝낸다(다른 기기·웹에서 로그아웃).
  - **REST 증분(`GET /sync`)**: fetch 힌트(FCM에 다 싣지 못한 메시지 등)는 계정 cursor부터 페이지로 읽어 같은 검증·reducer로 적용하고 ACK를 페이지마다 한 행으로 보낸다. cursor가 없거나(첫 동기화) 410 `FULL_SYNC_REQUIRED`면 같은 fetch 안에서 스냅숏을 먼저 받는다(I3-4, 아래).
  - **서버 판단이 필요한 것(보고)**: 네이티브 세션은 철회돼도 401 `UNAUTHENTICATED`만 주어 앱이 만료와 구분하지 못한다. 원격 로그아웃 FCM을 받지 못한 채 401을 만나면 화면 없는 갱신의 `POST /devices`가 철회된 기기를 되살린다(서버가 철회된 설치의 재등록을 받음) — 원격 로그아웃이 남게 하려면 서버가 그 경우를 구별해 주어야 한다.

- **계정·설정·기기·내 데이터(A8, 2026-10-25)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) A8 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **표시 설정은 앱 전체에 바로**: 12/24·주 시작은 셸이 플랫폼 형식 위에 씌워 모든 화면이 같은 값을 읽고(알람 시각·회차는 그대로), 테마는 시스템 어두운 테마가 기본값을 정하고(ANDROID-CONVENTIONS 16) 설정이 그 위에 선다. 기본 시간대는 새 알람의 시간대(기존 알람은 그대로). **지역 형식 줄은 두지 않았다** — 시안 `set.langNote`대로 날짜·주 시작의 지역 기본값은 시스템 설정을 따르고, 주 시작만 따로 고른다(시안의 지역 형식 시트는 웹·데모 몫).
  - **언어**(ANDROID-CONVENTIONS 17): Android 13+는 시스템 앱별 언어(`LocaleManager`, `locales_config.xml` — 시스템 설정에서도 보임, 거기서 바꾸면 앱이 돌아올 때 다시 읽음 — A8 리뷰 L3), 그 아래는 앱이 Activity를 만들 때 컨텍스트에, 바꿀 때 프로세스 기본값에 씌운다(AppCompat 없이). 울림 화면도 같은 언어(DE 저장소라 잠금 해제 전에도).
    - **바꿀 때 Activity를 다시 만들지 않는다**(lang-flicker, 2026-12-02 — A8의 “다시 만든다”를 바꿈): 다시 만든 창이 첫 프레임을 그리기 전 검은 화면이 몇 프레임 보였다(S24+ 사용자 보고. WayDroid 13 0.2.0 약 80 ms, J2 Pro 11 0.2.1 0.5~0.8초, redroid 15는 재실행 동안 약 150 ms 멈춤. 창 배경색보다 앞이라 색으로 못 가림). MainActivity가 `configChanges="locale|layoutDirection|screenLayout"`로 변경을 직접 받고(13+ 앱별 언어 변경은 세 비트를 같이 올린다 — redroid 15 `wm_relaunch_resume_activity` 0x2104, 둘만 두면 여전히 재생성), 프로세스 기본 로캘을 먼저 맞춘 뒤(13+는 `onConfigurationChanged`, 그 아래는 `AndroidPrefs.update`) 공통 `ProvideAppLanguage`(shared/ui `text/`)의 정적 CompositionLocal 값(언어 태그)을 바꿔 아래 전체를 상태를 유지한 채 다시 구성한다(열린 화면·스크롤·내비게이션 그대로, 지연 목록·팝업 포함) — Compose 리소스는 문자열을 구성할 때 기본 로캘을 읽어서, 기본값만 바꾸면 건너뛰는(skip) 컴포저블은 옛 언어로 남는다. 리소스 환경을 직접 공급하는 API(`LocalComposeEnvironment`)는 라이브러리 internal이라 쓰지 않았다. 언어는 13+는 구성(`LocalConfiguration`)의 것, 그 아래는 저장된 선택. 시스템 설정에서 바꾼 앱별 언어는 `onConfigurationChanged`에서 다시 읽는다. 수정 뒤 검정 0·재실행 0(J2 Pro 11 양방향, redroid 15, 시스템 `cmd locale` 경로 포함); 울림 화면(AlarmActivity)은 그대로 재생성한다(울리는 중에는 언어를 바꿀 화면이 없다).
      - 리뷰 반영(2026-12-02): 13 미만에서 앱 언어를 고른 채 시스템 언어가 바뀌면 프레임워크가 기본 로캘을 시스템 것으로 되돌리므로 `onConfigurationChanged`에서 고른 언어를 다시 씌운다(고르지 않았으면 새 구성을 따름). `ProvideAppLanguage`는 보이는 언어의 텍스트 방향으로 `LocalLayoutDirection`도 준다(13 미만은 창 구성이 만들 때 방향 그대로라서). 다시 구성해도 안 바뀌는 플랫폼 언어 캐시(시간대 시트의 도시·국가 이름, 12/24 기본값)는 `LocalAppLanguage`를 `remember` 키에 넣는다. 알림 채널 이름도 구성 변경 때 다시 등록한다. 빈 로캘 목록은 기본 로캘로.
  - **볼륨 키**(사용자 결정 2026-10-24 이행): 설정 하나 “아무 동작 안 함 / 스누즈 / 해제”, 기본 아무 동작 안 함. 울림 화면이 맨 위 울림에 그 버튼과 같은 동작을 한 번(누르고 있어도 한 번), 스누즈를 다 썼거나 허용 안 되면 아무것도 안 함. 빠르게 여러 번 눌러도 한 번(A8 리뷰 M2: 같은 울림에는 다시 하지 않고, 동작 뒤 1초는 다음 울림에도 하지 않음 — 동시 울림에서 연타가 다음 울림까지 끄지 않게), 동작하는 동안은 키를 떼는 것도 받아 시스템 음량 패널이 뜨지 않는다. 아무 동작 안 함이면 시스템 음량 조절 그대로. 설정은 DE 저장소(`larmu.prefs`)라 잠금 해제 전에도 읽힌다.
  - **기기 한도는 서버 값**(`GET /devices`의 `alarmDeviceLimit`, 무료 3): 이미 넘은 계정은 그대로 두고 `dev.overBody`로 말하며 새 활성화만 막는다(422 → 다른 기기를 직접 끄라는 대화상자, 자동 축출 없음). 수신 스위치는 기기 화면에(A2 리뷰 L4): 켜기는 온라인·한도 안에서, 끄기는 바로(오프라인이면 철회처럼 대기·안내). 브라우저 행은 알람 기기가 아니고 보조 울림만 여기서 끈다(`PUT /devices/{id}/ringer`, `LarmuApi.setRinger`). 로그인 전에는 이 설치만(`dev.localOnly`), 로그인하면 서버 목록·스위치(I1 `AndroidDevicesPort`).
  - **보내지 못한 끄기**(`revocationErrors`, s1-verification 10 4번): 계정·설정에 따로 둔다. 응답이 없었던 것(오프라인·타임아웃)은 오류가 아니라 “연결되면 보내요”, 서버가 거절한 것은 오류와 앱 업데이트·문의 안내, 그 밖(5xx·429)은 “다시 보내는 중 · n번”. 이 기기에서는 이미 꺼져 있다는 것도 함께.
  - **내보내기·삭제의 재인증**(D8, W5 비고): 401 `REAUTH_REQUIRED`·`REAUTH_STALE`은 세션 갱신 대상이 아니다(`LarmuApi`가 그대로 돌려주고 화면이 Google 재확인을 연다). 로그인 전 내보내기는 이 기기 데이터만 JSON으로(서버 없음, SAF로 사용자가 고른 곳), 로그인 뒤는 재인증 → 서버 파일, 링크 15분 동안 다시 받기, 지나면 다시 인증. 이 기기 데이터 삭제는 이 설치의 로컬 namespace를 원장의 `purgeNamespace`로 지운다(예약 먼저 취소, 시험 울림 기록 포함) — 로그인 중에도 되고 계정 namespace는 그대로 남아 울린다(I3-3 리뷰 M1, 문구 `data.deleteLocalSub`와 같음). 계정·설정의 값과 첫 시작을 지났다는 표시는 지우지 않는다(A8 리뷰 확인: 지우는 것은 알람과 기록이고 설정은 데이터가 아니다. 시안 `deleteLocal`도 `onboarded`를 두어 지운 뒤에는 오늘의 빈 화면).
  - **계정 삭제**: 소유 그룹마다 넘겨받을 사람을 보이고(자동 승계 대상 이름 또는 내가 고른 사람, 없으면 보관) 보인 사람을 모두 `successors`에 명시해 보내며, 보내기 직전 멤버인지 다시 확인해 달라졌으면 다시 보이고 멈춘다(웹 W5). 접수 뒤 4단계 진행 화면, 뒤로는 확인과 같다.
  - **시안 문구 수정**(오케스트레이터 결정, 시안 스냅숏 `i18n.js`도 같은 커밋): `del.webToo` — 삭제 중 계정은 웹에서도 로그인할 수 없어(`ACCOUNT_DELETION_PENDING`) “진행 상태는 이 화면에서만…”으로, `reauth.body`·`reauth.bodyExport` — “(시연)” 제거(웹 `web.reauthExport`와 같은 뜻). 재인증 버튼 `reauth.acct`·`reauth.busy`는 웹과 같은 문구의 공통 키.

- **기록(A7, 2026-10-25)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) A7 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **이 기기 기록은 원장에서 읽는다**: 따로 기록 표를 두지 않고 공유 회차 member 상태(행동 journal·실행 표시·적용된 그룹 명령)에서 줄을 만든다 — 기록과 울림 상태가 어긋날 수 없고, storage를 바꾸지 않는다. 최근 7일은 회차의 예정 시각과 줄 시각 모두로 자른다. 삭제한 알람도 정의(이름)가 남아 있는 동안 지난 줄이 보인다.
  - **울리지 못한 회차는 줄이 없다**: 시안의 종류(해제·스누즈·자동 종료·결과 미확인·그룹 명령·시험)에 “울리지 않음”이 없고 응답도 아니어서 — 울린 뒤 응답 없이 끝난 것만 자동 종료. 결과 미확인은 다른 기기 결과가 계정 기록에 없을 때(I3)라 지금은 나오지 않는다.
  - **그룹 명령의 보낸 사람**: 이 기기는 원격 명령에 보낸 사람을 받지 않으므로 이 기기 줄은 언제나 “보낸 사람 비공개”, 이름은 계정 기록(공개 중인 보낸 사람만, G13)에서.
  - **시험 울림**: 답(들렸어요·안 들렸어요)만 줄이 되고 답한 시각에 둔다. 답 없음·울리지 못함·뒤 시험에 밀림은 줄이 없다. 이전 버전에서 시각 없이 남은 답도 줄이 없다.
  - **중복 1회**: 같은 행동(행동 ID·명령 ID·표시)을 이 기기와 계정에서 모두 읽으면 이 기기 줄 하나(범위·n회째 같은 자세한 값이 있어서). 계정만 아는 값은 채운다(A7 리뷰 M1): 그룹 명령의 보낸 사람(서버가 준 그대로 — G13, 공개 중인 보낸 사람만)과 서버가 받은 뒤의 전송 상태.

- **함께·그룹·초대(A6, 2026-10-24, 진행 중)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) A6 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **서버 호출은 `GroupsPort` 뒤**: 함께·그룹·멤버와 역할·그룹 만들기·초대 링크·초대 화면은 공유 UI(`together/`). Android는 I1부터 서버(`AndroidGroupsPort`), 로그인 전에는 목록이 비어 있고 모든 호출이 로그인 필요라 함께 탭은 로그인 전 화면만 보인다.
  - **초대 링크 기본값은 웹과 같다**(`InviteRules`): 7일 + 1회, 사용 횟수는 남은 자리(20명 − 멤버 수)까지 고른다. 자리가 없으면 만들지 않는다(`il.noSeats`). 링크는 만든 직후 시트에서만 보이고 메모리에만 있다(닫으면 사라짐).
  - **초대 토큰은 메모리에만**(`InviteTokens`): 화면 경로 키·저장 상태·로그에 넣지 않고, 경로에는 프로세스마다 다른 참조만 둔다. 프로세스가 다시 시작되면 `app.inv.reopen`(웹 `web.inv.reopen`과 같은 뜻). App Links(`https://larmu.app/invite`, `autoVerify` — 사이트의 `assetlinks.json`은 배포 몫)로 받은 intent에서는 data를 지운다. 시스템이 최근 작업의 시작 intent를 보관할 수 있는 점은 남는 위험으로 둔다(한 번 쓰는 7일 링크, 브라우저 기록과 같은 수준).
  - **초대 링크 붙여넣기**(시안에 없음): 함께 탭의 `wl.invite` 버튼은 링크를 붙여 넣는 시트로 같은 초대 화면을 연다(`inv.pasteBody`·`inv.badLink`). 첫 시작의 같은 버튼(시안은 데모 초대로 이동)은 뺐다(사용자 결정 2026-12-03, followup-023: 거의 안 쓰이는데 시선만 나눔). 받은 링크는 App Links로, 안 되는 경로(카톡 인앱 브라우저, APK 직접 설치)는 웹 초대 페이지의 ‘앱에서 열기’로 앱 초대 화면이 열린다. 시안(`design/final/js/mobile.js`)의 첫 시작 버튼은 시안 스냅숏이라 그대로 둔다.
  - **흐름**: 그룹 만들기 → 그 그룹 화면으로 바뀌고(뒤로는 함께) 초대 링크 시트가 한 번 열린다(`il.freshTitle`). 초대 → 가입하기 → 참여할 알람 고르기(모두 꺼진 채) → 완료하면 그룹 화면. 거절·나가기는 화면을 닫고 토스트. 링크만으로는 가입하지 않는다.
  - **시안과 다른 작은 점**: 초대 미리보기의 구슬은 서버가 계산한 색(`orb`, S1-d8), 없으면(이전 서버) 대체 규칙이고 가입 뒤엔 저장 색이다. 알람은 개수만 보인다(`inv.alarmsN`: 0·없음·이미 멤버면 숨김, 웹과 같음 — 이름·시각은 가입 뒤, PRD 5.3). 새 소유자 안내는 이 기기에서 확인을 누르면 그 변경에 대해서는 다시 보이지 않는다(계정·그룹별로 이 기기에 저장, 웹 `ownerSeen.*`와 같은 규칙 — 서버 기록 없음, 새 변경은 다시 보임). 본문은 웹 `OwnerNotice`와 같다(나감·계정 삭제·넘겨줌, 이전 소유자 이름이 없으면 익명 문구 — 공통 키 `own.leftAnon`·`own.transferBy`·`own.transferAnon`). 그룹 알람 줄은 내 해제·스누즈가 닿는 범위를 동의가 켜진 동안 표시한다(`b3702e2`, 바꾸는 곳은 편집기). 보관된 그룹은 읽기 전용(초대·역할 변경·일정 편집 없음, `canEditSchedule`에 포함).
  - **계정에 오기 전 회차는 계정의 것이 아니다**(S1-d9 앱 적용, 2026-11-30 S24+ 보고 “로그아웃 후 재로그인하면 지난 알람이 다시 울림”): 로그인 전에 울리고 해제한 회차는 가져오기로 계정 네임스페이스로 옮겨지지만(같은 회차 ID, 상태 포함) 서버에는 보고되지 않는다(가져오기는 정의만, 로컬 시기의 행동 행은 로컬 네임스페이스에 남음). 로그아웃이 계정 원장을 지우면 재로그인 스냅숏 뒤 같은 회차가 상태 없이 다시 계획돼 10분 안이면 늦게 울렸다(10~60분이면 놓침으로 기록). 이제 원장이 서버의 `ringableFrom`(알람이 계정에 온 시각)과 그룹 참여의 `optedInAt`을 저장하고(storage v13, 두 테이블 재구성), Reconciler가 받는 타임라인의 하한이 둘 중 늦은 것이다 — 그 전 회차는 이 기기가 기록한 것만 남는다(공유 `RingingContract.ringable`). 참여 비교는 서버 시각을 빼고(`sameState`).
  - **그룹을 나가면 그 알람은 바로 사라진다**(2026-11-02 화면 점검에서 찾음): 나가기 시트의 약속과 달리 예약이 남아 울렸다. 그룹 목록을 먼저 읽으면 서버의 마지막 `PARTICIPATION_CHANGED`(끝난 기간의 epoch)가 `STALE`로 버려졌기 때문이다. 나가기 성공은 커서를 지우고 바로 동기화해 스냅샷으로 잊고, 다른 기기·내보내기(강퇴)·재가입도 같은 이유로 놓치지 않도록 지금 그룹 목록과 epoch가 다른 그룹 메시지가 `STALE`이면 스냅샷을 다시 받는다. 이미 지나간 커서 뒤로 버려진 메시지는 되살리지 않는다(출시 전이라 옛 설치 복구는 없음).
  - **멤버십이 끝난 메시지는 언제 와도 스냅숏으로 정리한다**(Gemini 리뷰 1회차): 서버의 마지막 `PARTICIPATION_CHANGED`는 메시지만으로 멤버십 종료를 구별할 수 없다(`closesMembership`은 서버 내부 값). 그래서 그룹 메시지가 `STALE`이면서 지금 목록과 epoch가 다르거나, 적용됐는데 `optedIn=false`이면 `GET /groups`로 다시 읽어 epoch가 달라졌을 때 스냅숏을 받는다(FCM·`GET /sync` 공통 `PushReceiver.handle`). 그룹 안에서 알람 하나만 다른 기기에서 끈 경우는 목록이 같아 카드가 남는다. 목록을 못 읽으면 커서를 지워 다음 동기화의 스냅숏이 판단한다. 나가기·종료 뒤 스냅숏은 **이후에 읽은 것만** 적용한다(`SyncFetcher.needSnapshot`: 비행 중 스냅숏은 엔진 스레드에서 세대를 비교해 버림 — 그 그룹과 커서가 되살아나 다음 스냅숏을 건너뛰지 않게).
  - **참여 끄기가 전송 중일 수 있으면 취소하지 않는다**(Gemini 리뷰 1회차): `attempt=0`은 미전송의 증거가 아니다(보내는 쪽은 요청 전에 행을 표시하지 않음). 앞선 미거절 동의 철회에 막혀 한 번도 나가지 않은 행만 취소하고(`countRevokesBefore`), 그 밖에는 켜기(참여 쓰기)가 끄기 뒤에 기다렸다가 그 답의 revision 위로 간다.
  - **참여한 그룹 알람의 내 설정은 서버로 간다**(2026-11-02, 그룹 시험 전 공백): 스누즈 간격·범위·새 동의를 한 `PUT participation`에 담아 outbox로 보낸다(`LocalLedger.writeMySettings`, 온라인이든 아니든 저장 대기, 답이 와야 확정, 편집기는 대기 중에도 고른 값을 보임). 전에는 “연결이 필요해요”로 끝났고, 동의 켜기의 “확인 대기”는 어디로도 전송되지 않았다. 규칙: 동의 철회가 먼저 가고(철회한 동의는 본문에서 빠짐), 우리 철회의 답이면 그 revision으로 옮겨 새 키로 보낸다. 새 동의는 공유 `ReconsentCas` 그대로 — 그 사이에 다른 쓰기가 있었으면 거절(재동의 미반영)이고 함께 저장한 것도 버린다(D6). 다른 곳의 변경과 만난 409도 서버 값이 이기며, **스누즈·범위가 버려져도 따로 안내하지 않는다**(개인 알람 스누즈와 같음, 카드의 대기 표시만 사라지고 값이 돌아감). 참여를 쓰는 중 끄면 전송 중일 수 있는 쓰기가 먼저 가고 끄기가 그 답 위로 옮겨 간다(우리 쓰기라 D6 아님, 답을 잃고 동기화로 먼저 와도 같음, `selectDueOutbox`는 끄기 전 쓰기를 먼저, 끄기 뒤 쓰기를 나중에). 철회에 막혀 나간 적 없는 쓰기는 끄기와 함께 끝낸다. **그 쓰기가 재시도 대기 중이면 끄기의 서버 전송도 늦어진다**(이 기기에서는 바로 꺼짐, 동의 철회는 쓰기와 무관하게 먼저 나감): 재연결·복귀·로그아웃 때 끄기와 함께 당기고(`expediteRevocations`), 로그아웃으로 못 보내면 그 쓰기도 끄기와 함께 남아 다음 로그인에 같은 키로 다시 묻는다 — 서버에 반영됐을 수 있어 지우면 끄기가 옛 base로 409가 되어 알람이 다시 켜진다(로그아웃 경고의 “버려지는 변경”에서는 뺌). 참여 켜기(`AlarmWrite.join`)만 409 뒤 서버 값 위로 다시 가고, 그때도 동의·범위는 빼고 참여만 보낸다(`ReconsentCas`: 새 동의는 새 base로 다시 보내지 않음) — 켜기에 담았던 동의는 재동의 미반영으로 남아 2단계 동의부터 다시 받는다. 내 끄기의 답이 아닌 다른 쓰기가 끼어든 경우도 같다. 설정 쓰기는 다른 곳에서 참여를 껐으면 되살리지 않고 양보한다. 끄기가 다른 곳의 변경에 밀려 끝나면 그 뒤에 대기하던 쓰기도 같은 규칙을 따른다(켜기는 서버가 이미 참여 중이면 끝내고, 담았던 동의는 다시 묻는다. 끄기 뒤 설정은 버린다). 서버 복원도 같고, 복원으로 사라지는 “확인 대기”는 미반영으로 남긴다. 같은 키의 첫 요청이 아직 처리 중이라는 409(`IDEMPOTENCY_IN_PROGRESS`)와 408은 거절이 아니라 재시도이며(전에는 행이 끝나 끄기·설정이 사라질 수 있었다), 옮겨 간 행에 옛 요청의 거절이 와도 그 행은 끝나지 않는다. 켜기 답을 기다리는 동안의 다른 설정 변경은 여전히 “연결이 필요해요”(켜기 답이 먼저, 편집기는 확정값을 보이므로). 동의 철회는 스위치에서 바로 전송한다(전에는 다음 동기화까지 대기). 이전 빌드에 남은 “확인 대기”는 다음 저장에서 전송된다.
  - **서버가 참여를 거절해도 사유를 말하지 않는다**(2026-11-02 확인): 그룹 알람 `PUT participation`의 거절은 404(그룹에 없음)·410(삭제됨)·409(다른 곳에서 바뀜 — 서버 값을 따름)와, 앱이 보내지 않는 조합에 대한 400·422(`INVALID_SNOOZE_MINUTES`, `CONSENT_REQUIRED`, `CONSENT_CONFIRMATION_REQUIRED`)뿐이다. 참여 수 제한이나 보관된 그룹 거절이 없어 사용자가 조치할 사유가 없으므로 문구 없이 스위치만 서버 값으로 돌아간다(404는 다음 동기화가 그 알람을 정리).
  - **그룹 화면은 서버 값을 따른다**(A6 리뷰 High-2): 그룹·멤버 화면은 앞으로 돌아올 때마다 다시 읽고(서로 다른 화면 모델이라 한쪽의 변경이 다른 쪽에 남지 않게), 역할·공개 쓰기가 거절되면(403·404·409·422, 웹 W3) 다시 읽는다. 422 승계 대상 없음은 다시 읽은 뒤 다시 고르게 한다. 다시 읽기가 실패하면(오프라인) 보이던 것을 그대로 둔다.
  - **그룹 일정(관리자 편집·새 그룹 알람)**: 서버 쓰기는 `GroupSchedulePort` 뒤(온라인 = 서버, 오프라인 = 이 기기의 보내기 대기 초안 — 공유 `DraftPolicy`, 실제 전송·409 비교 연결은 I3, Android의 온라인 저장은 I1 `AndroidGroupSchedulePort`). 일정을 바꿀 수 있는지는 서버 그룹 목록의 내 역할(소유자·관리자, 보관된 그룹 제외)로 정한다. 새 알람의 종류 = 그룹은 로그인했고 관리자인 그룹이 있을 때만, 그 그룹들만 고른다. **시안과 다른 점**: 새 그룹 알람 편집기에는 “이 기기에서 울리는 방식”·“울릴 기기”를 두지 않는다 — 만든 사람도 참여가 꺼진 채 시작해 이 기기에서 울리지 않으므로(`edit.groupHint`), 소리·스누즈는 참여한 뒤 그룹 알람 편집기의 내 설정에서. 저장하면 “{group}에 알람을 만들었어요 · 참여를 켜야 내 기기에서 울려요”(`app.groupCreated`), 권한이 없으면 `app.editor.groupForbidden`. 관리자의 저장은 전부 또는 아무것도(A6 리뷰 High-1): 내 설정이 바뀌었으면 먼저 저장하고, 그것이 서버를 요구하는데(참여 켜기·범위·스누즈 간격) 연결이 없으면 일정 초안도 보관하지 않고 편집기에 둘 다 남긴 채 그 이유를 말한다(`app.editor.nothingSaved`). 그다음 일정 — 온라인이면 서버, 오프라인이면 초안으로 보관하고 편집기가 그 초안(base 포함)을 바로 안다. 반대 순서는 초안을 남긴 채 저장이 멈춰, 편집기가 저장 못 한 설정과 함께 열려 있게 된다. 참여하지 않은 관리자가 일정만 저장하면 “저장했어요 · 참여를 켜야 내 기기에서 울려요”(`app.savedJoinOff`). 초대 화면을 뒤로·✕로 닫아도 토큰을 놓고, 복원된 Activity가 다시 받은 시작 intent의 초대 링크도 지운다. 보관된 초안은 편집기 맨 위에 “보내기 대기 초안을 편집 중” 또는 거절 사유와 함께 보이고, 편집기는 그 초안에서 시작하며(다시 보낼 때도 처음 base revision — `DraftPolicy.reedit`), 초안 버리기로 확정 일정으로 돌아간다. 새 그룹 알람의 초안을 오늘 목록에서 다시 여는 것은 초안이 목록 항목이 되는 I3 몫. 충돌 화면의 작성자 머리글자는 그룹 구슬 위에 둔다(`ConflictCase.groupId`·`groupColor`).
  - **계정 시작(16+ → 로그인 → 알람 이전)**: 시안 `SH.age`·`SH.under16`·`SH.migrate`를 공유 시트(`AccountSheets`)로 — 첫 시작·함께·편집기·초대의 “계정으로 시작”이 모두 연다. 네 → 온라인일 때만 `AccountPort.signIn`(Google·서버 계정은 I1, 그 전 Android는 “준비 중”), 로그인 전에 만든 알람이 있으면 옮길 알람을 고른다(모두 선택된 채, 시트를 닫으면 모두 이 기기에). 아니요 → 이 기기에서 계속(첫 시작에서는 알람 만들기로). 시안의 Google 계정 선택 모사 화면은 두지 않는다 — Android는 시스템 Credential Manager가 그 자리다. 로그인하면 첫 시작은 끝난 것으로 본다. 정책 버전은 공유 `PolicyVersions`(웹 `policy.ts`와 같은 값, jvm 시험이 두 값을 대조).
  - **그룹 ‘지금 회차 응답’(D4)**: 서버가 보내는 행(내 것과 공개한 멤버)만 그리고, 그 밖은 “N명은 현황을 공개하지 않아요”로 수만 — 혹시 공개하지 않은 남의 행이 와도 그리지 않는다. 내 행은 공개를 끈 동안 “나만 보여요”. 업데이트 시각은 서버의 `publicUpdatedAt`(공개된 응답만). 오늘 회차가 없으면 카드도 없다. 응답 문구 `resp.snoozed`·`resp.missed`·`resp.expired`는 웹 `web.resp.*`와 같은 뜻의 공통 키로 더했다.
  - **공통 키**: 웹의 `web.inv.*`와 같은 뜻의 공통 키(`inv.gone`·`inv.notFound`·`il.noSeats`·`app.inv.reopen` 등)를 더했다 — 웹이 옮겨 쓸 수 있다. 구슬 색 규칙은 `tokens.json` `orb`(웹 Orb.tsx가 같은 팔레트와 `orb.examples`로 검사하도록 웹에 넘김).

- **웹 보조 울림 온보딩·스케줄러(W7·W8, 2026-10-23)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) W7·W8 상태. 문서와 다르거나 문서가 정하지 않아 정한 것:
  - **설정 저장**: “이 브라우저에서 울리기”는 브라우저 로컬·계정별 의도(`larmu.ring.on.<userId>`, 기본 꺼짐)이고 S1-d부터 서버 울림 등록을 따른다(아래 리뷰 반영). 알람별 끄기는 W2의 `larmu.ring.off.<userId>` 그대로 서버에 보내지 않는다(W-D6).
  - **켜기 흐름**: ① 보조 알람 한계(`wrs.limit1~4`·탭 잠재우기 예외) ② 알림 권한 — 버튼 클릭 안에서 바로 `Notification.requestPermission()`(사용자 제스처 밖에서는 브라우저가 묻지 않음), 창을 닫으면 “다시 눌러 허용”, 차단이면 브라우저별 되돌리는 법 + “다시 확인” ③ 2초 소리 시험(이 클릭이 페이지 소리 잠금도 푼다) → “들렸어요 · 켜기”. **켜기 직전에 울림 등록 포트**(`ringing/registration.ts`, 사용자 방향 2026-10-23: 울릴 수 있는 브라우저 수는 유료 플랜 한도, 서버 S1-d `PUT /devices/{webDeviceId}/ringer`·422 `RINGER_LIMIT_EXCEEDED`)를 부른다(처음엔 항상 허용, 2026-10-24부터 실제 `PUT ringer` — 아래 리뷰 반영). 거절이면 한도 화면(개정 8 시안 `wrl.*`: “울리는 브라우저는 {n}개까지예요” — `{n}`은 `GET /devices`의 `webRingerLimit`, 없으면 지금 울리는 브라우저 수, S1-d의 `PUT ringer`가 있는 서버는 항상 `webRingerLimit`을 준다). 끄기는 바로, 등록 해제를 알린다.
  - **권한 변경 감지**: Permissions API `change`(있는 브라우저) + `visibilitychange` + `focus`에서 `Notification.permission`을 다시 읽어 배너·패널에 반영(P6 이관 항목). 켜져 있는데 차단되면 배너 “알림이 차단돼 있어요 · 고치는 법”, 패널에 같은 안내.
  - **소리 잠금 해제**: 새로고침마다 페이지 첫 클릭·키 입력에서 `AudioContext.resume()`. `resume`이 끝나지 않는 환경(제스처 없음·일부 헤드리스)은 2초 뒤 잠긴 것으로 보고 “소리를 내지 못했어요”. 시험음은 합성음(오실레이터)이고 실제 울림 소리(자체 호스팅 파일)는 W9.
  - **모바일 판정(W-D9, 지금 결정)**: UA Client Hints `mobile` **또는** 주 포인터가 coarse **이면서** hover 불가(`(pointer: coarse) and (hover: none)` — 휴대폰·태블릿, Client Hints 없는 iOS Safari, `mobile=false`인 Android 태블릿 포함) **또는** 데스크톱 모드 iPadOS(`MacIntel` + 터치 포인트). P6의 “coarse 하나만”은 터치 화면이 달린 노트북·2-in-1(주 포인터가 마우스·트랙패드)에서 울림 설정을 숨겼다. W6에서 실기기로 다시 본다(O2).
  - **지원 조건**: 알림·Worker·EventSource·Web Locks·BroadcastChannel·IndexedDB(W11)가 모두 있어야 켤 수 있다(없으면 이유만 보이고 스위치 없음, 2.4 “대체 구현 안 함”).
  - **스케줄러(W8)**: 전용 Worker(`ringTimer.worker.ts`)는 기다리기만 한다 — 메시지 계약 `arm{at}`·`disarm` → `due{at, now}`·`tick{now}`(15초), 30초씩 끊어 다시 건다. 결정은 메인 스레드의 순수 함수(`ringing/ledger.ts`)가 서버 필드만으로 한다(회차 계산 0): 계획 시각 차수 0, 서버 스누즈(내 SELF·유효 그룹 effect 중 늦은 `until`)는 새 차수, **같은 `until`은 새 차수 없음**, 해제(내 SELF·그룹)는 끝, 놓침은 끝이 아님(뒤에 온 서버 스누즈면 다음 차수), 늦어도 `lateRingUntil` 폭 안이면 몇 분 늦었는지와 함께 울림, 지나면 missed(W10). 시계는 `serverNow`와 왕복 절반으로 보정한다.
  - **다시 읽기**: 시작·SSE 이벤트(1초 디바운스, `GET /events?cursor=`를 EventSource로, 401·410·429로 닫히면 30초 뒤 새 계획의 cursor로 다시 엶)·`visibilitychange`(보일 때)·`online`·15분(Worker tick 기준)·**절전 복귀**(tick이 45초 넘게 끊기거나 `due`가 45초 넘게 늦게 오면 먼저 서버 상태를 읽고 정한다 — 그 사이 휴대폰 해제면 울리지 않음). 실패하면 마지막 계획으로 계속 울리고 1분 뒤 다시 읽는다. 응답 `userId`가 다르면 멈추고 W13 연결점(지금은 프로필 다시 읽기)을 부른다.
  - **W9·W10 연결점**: 정한 차수는 `ringing/ringBus.ts`의 `emitRing`(W9 울림 화면·알림), 놓친 차수는 `emitMissed`(W10)로 넘긴다. **W9 전에는 아무것도 듣지 않으므로 켜도 소리·알림이 나지 않는다.**
  - **W11 다중 탭(2026-10-24)**: 이 브라우저에서 한 탭만 리더다(Web Lock `larmu:ringer:<userId>`). **리더 탭만** 서버 울림 등록을 확인하고(위 M1 규칙) 스케줄러를 돌리며, 따르는 탭은 서버에 묻지도 정하지도 않는다. 잠금을 얻을 때마다 IndexedDB(`larmu-ring-<userId>`)의 `leaderEpoch`를 +1 하고, 울림 시작·이어 울림·원장 쓰기는 readwrite 트랜잭션 CAS(epoch가 자기 것이고 그 회차·차수가 기대 상태일 때만)라서 잠금을 잃은 탭(얼었다 깨어남, bfcache 복귀)은 알아차리기 전에도 울리지 못한다. 리더는 Worker 타이머의 15초 tick마다 beat(원장 + BroadcastChannel `larmu:<userId>`), 90초 넘게 beat가 없으면 다른 탭이 `steal`로 이어받는다. 이전 리더는 잠금 요청의 `AbortError`·채널의 더 큰 epoch·`visibilitychange`/`resume` 때 원장의 더 큰 epoch에 바로 멈추고 따르는 탭이 되며, `pageshow`(bfcache)면 따르는 탭으로 시작해 잠금을 다시 요청한다. 리더가 울리는 중에 닫히면 다음 리더가 같은 차수를 처음 시작 시각 기준 10분 안에서 남은 시간만큼 이어 울린다(한 번만), 10분이 지나면 `missed`. SSE·`/ring-plan`도 리더만 쓴다(사용자당 SSE 3연결 한도에 탭 수만큼 걸리지 않음). 리더가 정한 울림·놓침은 채널로 따르는 탭에도 알린다(울림 화면은 모든 탭, 소리·알림은 리더 — W9; 지난 epoch의 메시지는 무시). **계획 캐시**도 같은 DB에 둔다: 마지막 `/ring-plan` 답과 그때 잰 시계 오프셋을 저장(펜싱)하고, 새로 고침·이어받기 때 네트워크가 없으면 그 범위(최대 48시간) 안에서 캐시로 서버 시계에 맞춰 정하고 알람별 끄기도 반영한다. “이 브라우저에서 울리기” 설정은 다른 탭에서 바꾸면 `storage` 이벤트로 따라간다. IndexedDB를 못 쓰는 환경(일부 비공개 모드)은 같은 규칙의 메모리 원장으로 이 탭만. 15초·90초는 제안값이고 실측은 T12b. 남은 것: 울림 화면·해제·스누즈의 탭 간 공유와 `freeze` 때 소리 멈춤(W9), 로그아웃·계정 전환 때 원장·캐시 지우기(W13, `RoundStore.clear`는 준비됨 — epoch는 남겨 옛 탭을 계속 막음), Playwright 탭 2~3개 시나리오(저장소에 Playwright가 없어 의존성 추가 승인이 필요 — 지금은 같은 시나리오를 Web Locks·BroadcastChannel 더블과 fake-indexeddb로 vitest에서 확인).
  - **W11 리뷰(alt2) 반려 반영(2026-10-24)** — 모두 실패 테스트로 먼저 재현:
    - **H1** 알람별 끄기(`larmu.ring.off.<userId>`)도 다른 탭의 `storage` 이벤트로 캐시를 버리고 다시 정한다(리더 탭만 스케줄하므로).
    - **H2** 새 리더가 등록 상태를 읽지 못하면(오프라인·서버 장애) 이 브라우저 설정이 켜져 있는 한 일단 스케줄러를 돌린다(캐시로 울림). 꺼짐·403처럼 서버가 분명히 답했을 때만 끈다.
    - **H3** 스케줄러 시작은 원장·캐시 계획·시계 오프셋만 채우고, 울릴지는 첫 읽기가 정한다(그 사이 휴대폰 해제가 이김). 읽기가 실패하면 캐시로 정하되, 캐시가 16분(15분 갱신 + 1분)보다 오래됐으면(살아 있는 리더가 갱신하지 않은 캐시) 절전 복귀처럼 늦은 창 1분 전까지 읽기를 기다린다. 첫 읽기 전에는 tick·알람별 끄기 변경도 결정하지 않는다.
    - **H4** 따르는 탭도 자기 tick 간격이 45초를 넘으면(PC 전체가 잠듦) 리더에게 처음부터 90초 유예를 준다(깨자마자 절전 전 beat로 빼앗지 않음).
    - **M1** 이 브라우저에서 끈 알람의 원장 행은 지우지 않고 `off`로 표시만 한다(울림·이어 울림·놓침 없음). 늦은 창 안에 다시 켜도 이미 울린 차수를 0차로 다시 시작하지 않는다. 행은 계획에서 빠질 때만 정리한다.
    - **M2** 스누즈(이 브라우저·서버)는 항상 다음 차수다. `snoozedHere` 상태를 없애고 시작 규칙(`mayStart`: 행 없음·이전 차수·같은 차수 `waiting`)을 IndexedDB·메모리 저장소가 함께 쓴다.
    - **M3** 울림 이벤트에 출처(`here`)를 넣는다: 리더가 정한 것은 `true`, 채널로 받은 것은 `false`(W9에서 소리·알림은 `true`만).
    - **L1** IndexedDB를 열 수 없으면(일부 비공개 창) 메모리로 대신하지 않고 지원하지 않음으로 본다: 켜기 직전에 확인해 “이 브라우저는 알람 기록을 저장할 수 없어서… 켤 수 없어요”, 이미 켜져 있었다면 이 브라우저 설정을 끄고 서버 등록도 푼다.
    - **L2** 잠금 요청마다 자기 grant를 두어, 늦게 끝난(해제·빼앗김·steal로 버린 대기) 요청이 새 리더십을 내려놓지 않는다. W9 작업 중 테스트 더블에서 이 순서로 리더가 계속 바뀌는 무한 반복을 발견해 함께 고쳤다(재현 테스트 포함).
    - **L3** bfcache에서 돌아오면 리더였든 아니든 잠금을 다시 요청한다.
    - **Playwright CI**: `.github/workflows/web-e2e.yaml` — `web/src/ringing`·e2e·mock·의존성이 바뀔 때만 도는 별도 워크플로(오케스트레이터 동의 2026-10-24, 원격 실행은 하지 않음). 러너에 설치된 Google Chrome을 쓰고 실패하면 `web/test-results`를 올린다. 토큰 CSS는 생성 파일(gitignore)이라 e2e 웹서버가 먼저 만든다.
    - **Playwright(오케스트레이터 승인)**: `@playwright/test` 1.64.1 devDependency, 브라우저는 내려받지 않고 설치된 Google Chrome(`channel: 'chrome'`). `pnpm -C web test:e2e`(Vite 개발 서버 + mock API `?mock=e2e&ringAt=…`, 한 워커). 시나리오 4개: 리더 탭을 닫으면 다음 탭이 같은 차수를 이어 울림(실제 Web Locks), 다른 탭에서 끈 알람을 리더가 울리지 않음(`storage`), 새로 고침 뒤 IndexedDB의 차수를 이어 울리고 다시 시작하지 않음(epoch 2), beat가 끊긴 리더를 빼앗고 다시 돌아온 리더는 따르며 울리지 않음(펜싱). **CDP 얼림은 헤드리스 Chrome에서 보이는 페이지에 효과가 없어**(`Page.setWebLifecycleState`가 성공해도 JS가 계속 돎) 리더의 메인 스레드를 50초 붙잡는 방식으로 대신했고, 무응답 기준은 `&stale=20000`으로만 줄인다(`RingingEnv.leaderStaleMs`, 제품 기본 90초). 실제 freeze·절전은 T12b 수동. mock은 e2e 모드에서 이 브라우저 행을 등록된 상태로 시작하고(실제 서버처럼 페이지를 넘어 유지) 울림 결정을 `window.__larmuRings`에 남긴다(개발 전용).
  - **W11 재확인(alt2) 조건부 승인 반영(2026-10-24)** — 모두 실패 테스트로 먼저 재현:
    - **M-a** 첫 `/ring-plan` 읽기에 15초 마감(`FIRST_READ_DEADLINE_MS`): 그때까지 답이 없으면(절전 직후 반쯤 열린 연결, 캡티브 포털) 읽기 실패와 같은 길 — 캐시로 정하거나 hold — 로 가고, 늦게 온 답은 그대로 반영한다. **다른 API 호출의 타임아웃(판단)**: 화면의 읽기·쓰기는 사용자가 진행 표시를 보며 기다리고 다시 누를 수 있으며(같은 멱등 키), 끝없이 기다리면 “응답 없음” 안내가 나오지 않는다. 그래서 `ApiClient` 기본 타임아웃(예: 30초 `AbortSignal.timeout`, 시간 초과 = `NO_ANSWER`, SSE 제외)이 필요하다고 보고 W6 마감 항목으로 넘긴다(울림 경로는 이번 마감으로 충분).
    - **M-b** e2e 시나리오 4를 다시 짰다: 울림 25초 전에 리더 A를 멈추고, B가 넘겨받아 그 회차를 새로 울린 뒤(`resumed: false`), 정시가 지나 깨어난 A가 아무것도 울리지 않는지 본다. 펜싱은 세 층이다 — 울림 시작 CAS(epoch·차수 상태), 원장 쓰기의 epoch 확인, 잠금을 잃은 리더의 정지. 하나만 꺼도 나머지가 막아 통과하고, 셋 다 끄면 A가 울려 실패하는 것을 확인했다.
    - **L-a** 절전 복귀 유예는 한 번의 침묵(마지막 beat)마다 한 번만 준다 — tick이 늘 45초 넘게 벌어지는 탭도 결국 넘겨받는다.
    - **L-b** IndexedDB 열기는 한 번 다시 시도한다. 영구 거부(`InvalidStateError`·`SecurityError`·`NotAllowedError` — 일부 비공개 창)만 지원 안 함으로 보고 설정을 끄며 서버 등록을 푼다. 그 밖의 실패는 이 페이지만 울리지 않고 “이 브라우저의 저장 공간을 열지 못해 이 페이지에서는 울리지 않아요. 새로 고치면 다시 시도해요.”(`web.ring.storageFailed`), 설정과 등록은 그대로. 켜기 직전 확인도 같은 규칙.
    - **L-c** steal로 리더가 된 탭은 절전 복귀처럼(`waking`) 시작한다: 첫 읽기가 실패하면 신선한 캐시라도 늦은 창 1분 전까지 읽기를 기다린다.
    - **L-d** epoch를 얻은 직후 그보다 큰 epoch를 이미 들었거나 저장소 epoch가 더 크면 리더가 되지 않고(읽기·SSE도 없음) 다시 줄을 선다.
    - **L-e** 이 브라우저에서 꺼져 있는 동안 늦은 창이 지난 회차는 `passed` — 다시 켜도 놓침으로 보고하지 않는다.
    - **W9로 넘긴 것**: 알람을 끄는 순간 울리던 소리 멈춤(끈 행은 결정에서 건너뛰므로 W9 view에서 빼서 멈춘다).
    - **넘기는 것**: W9 — freeze 때 소리 멈춤(`AudioContext.suspend`), 소리·알림은 `here`인 리더만. W13 — 이전 계정 DB(`larmu-ring-*`) 삭제, 같은 계정으로 다시 로그인한 뒤 `clear()`로 늦은 창 안 회차가 다시 울리지 않는지. W 후보 — `openRoundStore`의 `onversionchange`·`onblocked`(스키마를 올릴 때).
  - **W7·W8 리뷰 alt2 조건부 승인 반영(2026-10-24)**:
    - **H1 지난 until**: 서버 스누즈는 `until > now`일 때만 새 차수를 만든다. 이미 지난 `until`은 값만 기록하고(같은 값을 다시 받아도 무시) 아무것도 울리지 않는다 — 원래 계획 차수도(상태 `passed`, 끝 상태는 아님: 뒤에 미래 `until`이 오면 울림).
    - **M1 절전 복귀 직후 읽기 실패**: 늦게 울릴 차수가 있으면 바로 낡은 목록으로 울리지 않고 `online`·매 tick(15초) 재시도를 기다린다. 기다림은 가장 이른 `lateRingUntil`의 1분 전까지이고, 그때까지 못 읽으면 낡은 목록으로 울린다.
    - **M2 S1-d 연결**: 켜기는 등록 포트를 통해 실제 `PUT /devices/{이 브라우저}/ringer`(웹 `client.ts` `setRinger`). 422 `RINGER_LIMIT_EXCEEDED`면 `activeRingers`(이름·마지막 접속)를 보이고 “그 브라우저 끄고 여기서 울리기” → 그 행 `PUT ringer false` → 다시 켜기. 끄기는 이 브라우저부터 즉시 멈추고 서버 응답을 기다리며, 실패하면 “서버에 알리지 못했어요” + 다시 시도(다른 브라우저 한도에 남으므로). **서버 등록이 기준**이다: 로컬 `ring.on`은 이 브라우저의 의도이고, 시작할 때 `GET /devices`의 자기 행 `ringerEnabled=false`이거나 `/ring-plan`이 403 `RINGER_NOT_ENABLED`면 스케줄러를 멈추고(폴링도 멈춤) 로컬 설정을 끄고 “다른 곳에서 이 브라우저의 보조 울림을 껐어요”. SSE `event: user`(기기 목록 바뀜)도 다시 읽기 이유에 넣어 다른 곳의 끄기를 빨리 안다. 기기 화면의 다른 웹 행이 울리면 “보조 울림 켜짐 · 울림 끄기”.
    - **`SESSION_REVOKED` 안내**: 401 `SESSION_REVOKED` + `REPLACED_BY_NEW_WEB_SESSION`(일반 요청·`/sessions/reauth`)과 SSE `session-revoked`의 같은 사유는 모두 재로그인 대화상자 대신 로그인 화면의 사유 안내로 간다. `client.ts`는 `/sessions/reauth`의 401 중 `UNAUTHENTICATED`·`SESSION_REVOKED`를 세션 종료로 본다.
    - **L1 시계 보정**: `serverNow`를 쓰는 첫 쪽의 왕복만으로 오프셋을 잰다(잘린 목록을 이어 받는 시간은 넣지 않음, `fetchRingPlan`의 `onFirstPage`).
    - **문구**: 시안이 같은 화면 키(`wrl.*`·`dev.ringer*`)를 계약에 넣는 중이라 시안 문구를 옮긴 웹 키(`web.ring.limitSwitch`·`limitRow`·`switch`·`switched`·`offElsewhere`·`offFailed`, `web.dev.ringer*`)를 쓰고, 계약에 들어오면 바꾼다. 기기 화면의 한도 문구(`dev.count`·`dev.webNotCounted`·`dev.notAlarm`·`lim.devTitle`)에는 서버 `alarmDeviceLimit`을 `{n}`으로 넘긴다(공용 키의 `{n}` 전환은 문서 에이전트 작업). → 다음 반려 반영에서 바꿨다.
  - **W7·W8 재리뷰(alt2) 반려 반영(2026-10-24, 98632eb·86acfb3 대상)** — 모두 실패 테스트로 먼저 재현:
    - **H1 초대 토큰 유출**: Firebase 로그인 팝업은 `location.href`를 `redirectUrl`로 인증 도메인에 보낸다. 그래서 `/invite#<token>`의 첫 렌더에서 토큰을 페이지 메모리로 옮기고 주소를 `history.replaceState`로 `/invite`로 바꾼 뒤에야 로그인·가입을 연다. 새로 고치면 토큰이 없으므로 “초대 링크를 다시 열어 주세요”(`web.inv.reopen`). 수락·거절하면 메모리에서도 지운다. 다른 화면의 주소 파라미터(`?peek`·`?g`·`?tab`·개발용 `?mock`·`?dialog`·`?sky`)는 ID·화면 상태뿐이라 비밀이 없음을 grep으로 확인했다.
    - **M1 재로그인 때 울림이 꺼지던 문제**: 서버는 웹 로그인마다 새 WEB 기기 행을 만든다. 로컬 의도 `larmu.ring.on.<userId>`에 **등록한 기기 행 ID**를 저장하고(이전 값 `1`은 “행 모름”으로 보고 다시 등록), 시작할 때와 `/ring-plan` 403 `RINGER_NOT_ENABLED` 때 같은 규칙으로 정한다: 지금 `current` 행이 등록돼 있으면 울림(그 행을 저장) · **저장한 행과 같은 행인데 꺼져 있으면** “다른 곳에서 꺼짐”(로컬 끄기·안내) · **다른 행이면(다시 로그인)** 안내 없이 다시 등록, 422면 한도 화면(닫으면 이 브라우저 끄기, “그 브라우저 끄고 여기서 울리기”는 바꾸기). 등록 상태를 읽지 못하거나 등록이 실패하면(오프라인·5xx) 스케줄러를 돌리지 않고 1분부터 두 배씩 최대 15분 간격과 `online`에서 다시 확인한다(403과 등록 실패가 서로를 부르는 반복 방지). 개정 8 리뷰대로 무료(웹 로그인 1·울림 1)에서는 이전 브라우저가 로그아웃되며 등록도 풀리므로 422는 보통 나오지 않는다.
    - **L1**: `RingRuntime` effect 의존성에서 `t`·`toast`를 빼고 ref로 읽는다 — 언어를 바꿔도 스케줄러를 다시 만들지 않는다.
    - **문구 교체**(3afc618 계약): `web.dev.ringer*` → `dev.ringer*`, `web.ring.limitRow/limitSwitch/switch/switched/limitT` → `wrl.row/body/switch/switched/title`. 대응 키가 없는 `web.ring.limitBody`(다른 브라우저 목록이 없을 때)·`switchA11y`·`offElsewhere`·`offFailed`는 남겼다(`web.ring.limitT`는 7ab54c4 뒤 `wrl.title`로 바꾸고 지움). 쓰지 않게 된 `web.dev.ringerOn/Off/OffA11y/OffToast`·`web.ring.limitRow/limitSwitch/switch/switched`는 지웠다(grep 확인).
    - **기기 화면(개정 8)**: 켜져 있을 때 패널에 “울리는 브라우저 {n}/{max}개”(`wrl.count`, `activeWebRingers`/`webRingerLimit`), 표 아래에 `plan.freeLine`(시안대로 무료일 때만 — API에 플랜 이름이 없어 세 한도가 무료 플랜 값 3·1·1과 같을 때). 등록을 켜고 끄면 목록을 다시 읽는다. 수치가 들어가는 줄은 목록을 받기 전에는 보이지 않고(빈 `{n}` 없음), 한도 대화상자는 마지막으로 받은 목록의 값을 쓴다(이전 코드의 `?? 0` 폴백 제거 — 스위치는 목록이 있을 때만 보여 실제로는 “0대”가 나오지 않았지만 남겨 두지 않음). mock·테스트 백엔드의 한도는 무료 플랜 값(3대·1개·1개).
    - **청크**: 계약 문구가 늘어 첫 청크가 501 kB가 돼서, 일정 화면의 저장 충돌 대화상자를 처음 충돌할 때 불러오게 했다(496 kB).
- **웹 울림 화면·알림(W9)·놓친 알람(W10), 2026-10-24**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) W9·W10 상태. 정한 것:
  - **화면은 모든 탭, 결정은 리더**: 리더 탭이 원장에서 “울림 보기”(울리는 차수·스누즈 대기·놓친 알람)를 만들어 채널로 나누고, 새로 연 탭은 `hello`로 받는다. 어느 탭에서 누른 해제·스누즈든 리더가 처리한다(따르는 탭은 채널로 묻고 답을 기다림, 10초 안에 답이 없으면 “이 브라우저의 울리는 탭이 답하지 않아요”). 소리·알림은 리더(`here`)만.
  - **울림 대화상자**(design `ringDialog`): `alertdialog`, Esc·바깥 클릭으로 닫히지 않고 버튼으로만 끝남, 첫 포커스는 제목(Enter 해제는 버튼에 포커스가 있을 때만). 제목은 시각 + 알람 이름, 배지 ‘울리는 중’·개인/그룹(그룹 이름은 `GET /groups`로 읽힌 뒤)·‘보조 알람’. 큰 버튼 두 개 “스누즈 N분 · 이 브라우저만 · M번 남음”과 “해제 · 이 브라우저만”, 아래에 “내 기기 모두 스누즈/해제”(+ 같이 울리면 “모두 해제(이 브라우저만 · n개)”). 늦게 울리면 “N분 늦게 울려요”(원인 단정 없음), 이어 울리면 “울리던 다른 탭이 닫혀 이 탭이 이어서 울려요”, 스누즈 뒤면 “N번째”. “N분 뒤 저절로 멈춰요”는 처음 시작 시각 기준. 시안의 요일 줄은 `/ring-plan` 항목에 요일이 없어 넣지 않았다(이 브라우저 스누즈 남은 횟수만).
  - **‘이 브라우저만’**: 해제는 서버 호출 없이 원장에서 끝(같은 서버 `until`을 다시 받아도 다시 울리지 않음), 스누즈는 이 브라우저에서 센 횟수(회차당 3번, 서버 횟수와 따로)로 다음 차수를 내 참여 설정 간격 뒤에. 해제 안내는 이 알람이 적용된 Android 기기가 있으면(`GET /alarms/{id}/devices`의 ANDROID·받기 켜짐·APPLIED) “휴대폰은 따로 울려요”, 아니면 “휴대폰도 울리고 있다면 따로 꺼야 해요”.
  - **‘내 기기 모두’**: 리더가 SELF 행동(`POST /occurrences/{id}/actions`, 회차·차수·행동마다 한 번 만든 action ID — 다른 탭에서 다시 눌러도 같은 ID)을 보내고 곧바로 목록을 다시 읽는다. 온라인 전용(오프라인이면 “연결된 뒤에…”), 서버 스누즈 3번을 다 썼으면 스누즈 버튼을 끈다. 실패하면 “‘내 기기 모두’를 보내지 못했어요({code}). ‘이 브라우저만’은 지금도 돼요.”(새 웹 키). 이 브라우저가 보낸 것으로 서버가 멈춘 차수는 “휴대폰”이 아니라 “내 기기 모두”로 안내한다.
  - **서버가 멈춘 울림**: 다시 읽은 목록에서 휴대폰 해제·스누즈나 유효한 그룹 명령이 보이면 울림을 닫고 “휴대폰에서 해제해서…”/“그룹 명령으로…” 토스트, 스누즈면 띠 “{이름} · {시각}에 다시 울려요.” + 누가 스누즈했는지 + “스누즈 끝내기”(이 브라우저만 해제).
  - **소리·알림**: `RING_SOUND_AND_NOTIFICATIONS` — 처음엔 꺼 두었고 W9·W10 리뷰 뒤 켰다(아래). 리더만: 2초 패턴을 한 번 AudioBuffer로 만들어 반복(파일이 아니라 CSP·다운로드 없음), 페이지 소리가 잠겨 있으면 “소리가 꺼져 있어요” 띠·버튼(첫 클릭이 풀어 줌). 알림은 차수마다 하나(`tag` = 회차#차수, `requireInteraction`, 제목 “시각 · 이름”, 본문은 고정 문구라 그룹·멤버 정보 없음, 소리는 페이지가 내므로 `silent`), 누르면 이 탭으로. 페이지가 얼면(`freeze`) 소리를 바로 멈추고(`AudioContext.suspend`), 깨어난 뒤에는 여전히 리더일 때만 다시 낸다. 울리던 알람을 이 브라우저에서 끄면 그 순간 소리와 알림이 멈춘다(끈 행은 보기에서 빠짐).
  - **10분 자동 종료**: 응답이 없으면 처음 시작 시각부터 10분 뒤 닫힌다(원장 `missed`, 이 브라우저 로컬 기록만). 울렸던 것이라 놓친 알람 띠에는 나오지 않는다.
  - **놓친 알람(W10)**: 탭이 멈췄거나 PC가 잠들어 늦은 창(+10분)이 지나도록 울리지 못한 회차는 만료(+60분)까지 띠 “이 브라우저에서 놓친 알람 · 07:00 이름. 탭이 멈춰 있었거나…”와 소리 없는 알림 하나(`tag` = 회차#missed, 플래그를 따름). “확인”하면 원장에 기록돼 다른 탭·새로 고침에도 다시 뜨지 않는다. 휴대폰에서 이미 해제한 회차, 이 브라우저에서 꺼 둔 알람(W11 L-e `passed`)은 놓침이 아니다. 놓친 뒤 받은 서버 스누즈는 다음 차수로 울리고 띠는 남는다. 늦은 창 안이면 한 번 늦게 울린다(“N분 늦게 울려요”). 복귀 계기는 W8 그대로(보일 때·online·절전 감지·새로 고침).
  - **Playwright**: 시나리오 5 — 모든 탭에 울림 화면이 보이고, 따르는 탭에서 누른 해제를 리더가 처리해 모든 탭에서 닫힌다.
  - **W9·W10 리뷰(alt2) 조건부 승인 반영(2026-10-24)** — 모두 실패 테스트로 먼저 재현:
    - **S1** freeze 중 리더를 잃었던 탭이 다시 리더가 되면 suspended로 남은 AudioContext를 먼저 깨운 뒤 울린다. 깨우지 못하면 페이지 소리를 “잠김”으로 바꿔 띠·울림 화면이 “소리 켜기”를 보인다.
    - **S2** `pagehide`(탭 닫기·bfcache)에서 소리를 멈추고 알림을 닫는다 — 새 리더는 울리는 회차의 알림을 같은 `tag`로 다시 띄운다. **절충(재확인 L-β)**: 놓친 알람 알림도 같이 닫히는데 원장에는 이미 “알림 보냄”으로 남아(L5 한 번 규칙), 새로 고침하거나 리더가 바뀐 뒤에는 다시 띄우지 않고 **화면의 놓침 띠만** 남는다. 놓친 알림을 다시 띄우면 탭을 닫았다 열 때마다 같은 알림이 반복되므로 띠로 충분하다고 본다.
    - **L2** 따르는 탭의 누름에 리더가 먼저 접수(ack)를 보낸다. ack 뒤에는 서버 응답을 60초까지 기다리고(10초 무응답 안내는 리더가 답이 없을 때만), “내 기기 모두”는 서버 답이 오자마자 답한다(다시 읽기는 뒤에서).
    - **L3** “내 기기 모두”가 접수되면 그 차수를 원장에서 바로 멈춘다(해제, 또는 서버 `until`의 다음 차수 — 같은 `until`을 다시 읽어도 새 차수 없음). 다시 읽기가 실패해도 소리가 이어지지 않는다.
    - **L5** 놓친 알람의 무음 알림은 보인 뒤 원장에 기록해, 새로 고침·리더 교대 뒤에도 다시 뜨지 않는다.
    - **L4(확인)** 새 리더는 이전 리더의 action ID를 모르므로 새 ID에 마지막으로 읽은 `memberRevision`을 보낸다. 서버는 오래된 base의 두 번째 **스누즈**를 409 `MEMBER_REVISION_CONFLICT`로 막아 스누즈를 두 번 쓰지 않는다. **해제**는 공용 `ActionGate` 규칙대로 base를 보지 않고 받는다(해제가 이김, 끝 상태). 서버 테스트 `S1cTest.webSecondActionWithStaleBaseIsRefused`, 서버 코드는 바꾸지 않았다.
    - **L1** 메인 스레드만 멈춘 리더(freeze 이벤트 없음)는 오디오 스레드가 계속 재생해 새 리더와 함께 소리가 날 수 있다 — 웹에서 막을 수단이 없어 T12b 수동 확인 항목에 넣었다.
    - **플래그**: S1·S2 뒤 `RING_SOUND_AND_NOTIFICATIONS = true`(오케스트레이터 승인). e2e 6은 플래그를 켠 채 출력 기록 더블(`window.__larmuOutput`, mock 전용)로 리더만 소리·알림을 내고 해제에 둘 다 멈추는지 본다. 실제 소리·알림 표시는 사용자 PC 수동(6.1 표 T11·T12b). mock의 `?mock=ring-output`은 없앴다(플래그가 켜져 있음).
  - **W9·W10 재확인 승인(2026-10-24) 뒤 낮음 항목**: **L-α** 다시 리더가 돼 깨우는 `resume()`(울림 시작·freeze에서 돌아옴)도 `UNLOCK_TIMEOUT_MS`(2초)와 경쟁시켜, 답이 없으면 페이지 소리를 “잠김”으로 돌린다(안내 없이 무음이 되지 않게). **L-β** 위 S2의 절충. **L-δ** e2e 6에 리더 교대 단계 — 리더 탭을 닫으면 새 리더가 소리 1회·같은 `tag` 알림 1회(2초 더 지켜봐도 그대로), 그 뒤 새로 연 탭에서 누른 해제로 새 리더가 둘 다 멈춘다. L-γ·L-ε는 기록만([m4-m5-plan](m4-m5-plan.md) 5.6 O17·O18).
- **웹 가입·초대 수락·웹 세션 철회 안내(2026-10-23 사용자 결정)**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) “웹 가입·초대 수락 상태”. 정한 것:
  - **가입 순서**: 로그인 화면의 Google(연령 확인 없음, PRD 개정 9) → `POST /sessions/web`이 403 `ENROLLMENT_REQUIRED`면 가입 단계 → “계정 만들기” → `POST /account/enroll` → 같은 ID 토큰으로 `POST /sessions/web` → 프로필. 이미 계정이 있으면 가입 단계 없이 로그인된다(`enroll`은 기존 계정에서는 정책 버전만 다시 기록하므로 로그인마다 부르지 않는다). 가입 단계 전에는 서버에 아무것도 만들지 않고, ID 토큰은 이 단계 동안 메모리에만 둔다(취소·완료·실패 때 버림). 가입 단계에서 돌아가면 처음 로그인 화면이다. 웹 `client.ts` `enroll()`은 Kotlin `LarmuApi.enroll`과 같은 의미(세션·CSRF 없음, 401은 재로그인 대상 아님), 골든 `ProfileDto.enroll`·`ApiError.enrollmentRequired`.
  - **정책 버전**(`web/src/session/policy.ts`): `termsVersion`, `privacyVersion`은 `docs/legal/effective.json`의 `terms`, `privacy`를 그대로 읽는다(0.2.3부터 둘 다 `2026-12-04`, 사용자 결정 2026-12-03. 방침은 개정 B를 내보내는 웹 배포일로 바뀐다, 사용자 결정 2026-12-09)(연령 정책 버전은 PRD 개정 9로 보내지 않는다). Android 가입도 같은 값을 보내야 한다(A6 비고, `PolicyVersionsTest`). 그 전에 만든 계정은 `draft-2026-10`이 남고 다시 동의를 받지 않는다(같은 결정, 서버는 버전을 비교하지 않으며 `enroll`은 `ENROLLMENT_REQUIRED`일 때만 부른다).
  - **표시 이름**: Google 계정 이름을 서버 규칙(앞뒤 공백 제거·1~40 코드포인트·제어 문자 없음)에 맞춰 기본값으로 넣는다(제어 문자는 공백으로, 연속 공백은 하나로, 40자에서 자름). 남는 게 없으면 직접 입력한다(“표시 이름을 입력해 주세요”). 서버 400 `INVALID_DISPLAY_NAME`도 같은 안내. 계정 만들 때 `uiLanguage`는 지금 화면 언어, `formatLocale`·`displayZoneId`·`hourCycle`은 브라우저 값(앱 설정에서 바꿈).
  - **초대 수락 순서**: `/invite#<token>`은 로그인 없이 열리지만, 서버 미리보기(`POST /invites/preview`)가 세션을 요구해서(실패 예산이 계정별) **로그인(또는 가입)이 미리보기보다 먼저다**(지시의 “미리보기 → 로그인·가입 → 수락”과 다름). 로그인 전에는 토큰을 어떤 요청에도 보내지 않는다. 로그인 뒤 미리보기(토큰은 본문만) → 가입하면 공유되는 것 → “가입하기”(`POST /invites/accept`, 멱등 키, 응답 없던 재시도는 같은 키) 또는 “거절”(서버 호출 없음). 가입하면 그 그룹으로 가고 토큰은 주소창에서 사라진다(replace). 이미 멤버면 “그룹 열기” — 미리보기에 그룹 ID가 없어 같은 수락을 부른다(서버는 멤버의 수락에 그룹을 돌려주고 사용 횟수를 쓰지 않음). 오류: 404·410·429, 422 `GROUP_FULL`·`GROUP_LIMIT_EXCEEDED`. 골든 `InvitePreview.web`·`GroupDto.accepted`.
  - **초대 화면의 알람은 개수만(사용자 결정 2026-11-02, S1-d8)**: 시안에는 가입 전 알람 목록이 있었지만 PRD 5.3(알람 정의는 현재 멤버만)에 따라 가입 전에는 개수만 준다. 시안에서도 목록을 뺐다. `InvitePreview`에 선택 필드 `alarmCount`(지운 알람 제외)와 `orb`(서버가 계산한 0~5, 비회원에게 그룹 ID를 주지 않음)를 더했다. 웹은 “이 그룹의 알람 N개”(0개·이미 멤버면 숨김)와 구슬을 보이고, 필드가 없는 옛 서버면 둘 다 보이지 않는다. 성공한 미리보기는 계정·초대마다 시간당 30회로 제한한다(같은 링크로 개수 변화를 지켜보지 못하게, 메모리 안 제한이라 서버를 다시 시작하면 비워진다). 넘으면 기존 429이고 감사에는 경로 참조(가명)·코드만 남는다.
  - **다른 브라우저 로그인으로 철회(S1-d 14.2)**: 401 `SESSION_REVOKED` + `reason: REPLACED_BY_NEW_WEB_SESSION`이면 재로그인 대화상자 대신 로그인 화면으로 가서 “다른 브라우저에서 로그인해서 이 브라우저는 로그아웃됐어요. 여기서 다시 로그인하면 그 브라우저가 로그아웃돼요.”를 보인다(`client.ts`가 401 본문을 재로그인 훅에 넘긴다). `/sessions/reauth`의 같은 401·SSE `session-revoked`의 사유는 다음 수정(M2)에서 같은 처리로 맞춘다.
  - **문구**: 시안이 같은 화면의 키(`wsg.*` 가입, `wso.*` 철회 안내, `wrl.*` 울림 한도)를 고치는 중이라(다른 에이전트, 미커밋) 지금은 시안 문구를 옮긴 웹 키(`web.signup.*`, `web.sessionReplaced`)를 쓰고, 시안 키가 계약에 들어오면 바꾼다. 쓰지 않게 된 `web.enrollRequired`·`web.inv.inApp`은 지웠다(grep 확인).
  - **청크**: 초대 페이지와 울림 런타임(W8 스케줄러, 울리기를 켠 브라우저에서만)을 지연 로딩으로 옮겨 첫 청크를 500 kB 아래(498 kB)로 유지했다. 첫 청크에서 큰 몫은 두 언어 문구 전체라 언어별 분리를 W6에서 검토한다.
  - **로그인하는 쪽 안내(FR-031, PRD 개정 8 리뷰 2026-10-24)**: 로그인 화면(초대 페이지의 로그인 포함)에 로그인 전부터 “웹 로그인은 {n}곳까지예요. 넘으면 먼저 로그인한 다른 브라우저가 로그아웃돼요.”(`wso.loginNote`). 로그인 응답 `replaced[]`가 있으면 로그인한 모든 화면 위에 띠: “이전 브라우저({이름})에서 로그아웃됐어요.” — 이름 없는 브라우저가 하나라도 있으면 “다른 브라우저에서 로그아웃됐어요.”(시안 규칙), `wasRinging`인 브라우저가 있으면 “그 브라우저의 보조 울림도 꺼졌어요.”, “확인”을 누를 때까지 남는다(새로 고치면 사라짐 — 응답에만 있는 정보). `replaced`가 없고 `replacedWebSessions`만 있는 서버면 이름 없는 문구. 401 재로그인 대화상자에서 다시 로그인한 경우도 같은 띠. 다른 브라우저 로그인으로 로그아웃된 쪽은 사유(`web.sessionReplaced`) 아래에 `wso.body`를 붙이고 로그인 전 안내는 반복하지 않는다.
  - **브라우저 이름(오케스트레이터 결정 2026-10-24, 서버 S1-d3 `WebSessionRequest.deviceName`)**: 이 안내와 울림 한도 화면에 이름이 나오도록 웹이 로그인할 때(가입 직후·401 대화상자의 다시 로그인 포함) “Chrome · Windows” 같은 브라우저·OS 이름을 보내 새 웹 기기 행 이름으로 쓴다. 추출은 `web/src/platform/browserName.ts`(UA Client Hints의 저엔트로피 `brands`·`platform` 먼저, 없으면 user agent 문자열에서 브라우저와 OS만 — 버전·그 밖의 정보 없음). 모르면 보내지 않는다. **저장하지 않고 로그인마다 다시 만든다**: 서버는 로그인마다 새 행을 만들므로 다시 보낼 값이 매번 필요하고, 브라우저·OS가 바뀌면 따라가며, 브라우저에 관한 정보를 이 브라우저에 하나 더 남기지 않는다(같은 브라우저면 같은 값이 나온다). 사용자가 기기 화면에서 바꾼 이름은 그 행에만 남고 다음 로그인의 새 행은 다시 이 이름으로 시작한다. G3 이름 규칙이 S1-d3에서 엄격해져(Cc·Cf·Zl·Zp·짝 없는 서로게이트 금지) 웹 기기 이름 검사(`validDeviceName`)도 같은 규칙이다(표시 이름 규칙은 그대로).
  - **로그인 전 플랜 수치**: 로그인 전에는 계정의 플랜을 알 수 없어 `wso.loginNote`·`wso.body`의 `{n}`과 가입 단계의 `plan.freeLine`은 무료 플랜 값(`web/src/session/plan.ts` `FREE_PLAN`: 기기 3·울림 1·웹 로그인 1)을 쓴다. 새 계정은 무료로 시작하고 지금 플랜은 무료뿐이다. 유료 플랜이 생기면 로그인 뒤 서버 값으로 말하고 로그인 전 문구는 다시 정한다.
- **HTTP 출처에서 되는 것·안 되는 것(오케스트레이터 결정 2026-10-24)**: 운영은 HTTPS(`https://larmu.app`, I4)가 목표 그대로지만, 그 전까지 Tailscale 안 `http://100.x.y.z`는 **secure context가 아니다**. 시스템 Chrome에서 루프백으로 매핑한 `http://larmu.test`(비보안)와 `http://127.0.0.1`(보안)을 비교해 확인했다(e2e `plain-http.spec.ts`). Firefox·Safari는 직접 확인하지 않았고 표준의 `[SecureContext]` 표시를 따랐다.
  - **된다**: 관리 화면 전부(읽기·쓰기). 쓰기의 멱등 키와 action ID는 `crypto.getRandomValues`로 만든 UUIDv4(`api/uuid.ts`) — `crypto.randomUUID`는 비보안 출처에 없어 전에는 쓰기가 모두 실패했다. IndexedDB·localStorage·BroadcastChannel(탭 사이 세션 공유)·Worker·EventSource(SSE)·Web Audio도 된다. 세션 쿠키는 `WEB_COOKIE_SECURE=false`일 때만 붙는다(`.env.example` 기본값, Secure 쿠키는 HTTP로 오가지 않음).
  - **안 된다 — 웹 보조 울림 전체**: `navigator.locks`(Web Locks, 탭 하나만 울리게 하는 W11)가 없고, 알림 권한은 요청해도 늘 `denied`다. 울림 패널은 스위치 없이 “이 주소는 HTTPS가 아니어서 브라우저가 알림과 탭 사이 조율을 막아요…”(새 웹 키 `web.ring.insecure`, web-simple부터 `web.ring.insecureShort` “이 주소에선 보조 울림을 켤 수 없어요.” — 전에는 “최신 브라우저에서 써 주세요”로 잘못 안내했다).
  - **안 된다 — 그 밖**: 클립보드 API가 없어 초대 링크 “복사”는 실패 안내와 함께 주소를 선택해 둔다(직접 복사). UA Client Hints(`navigator.userAgentData`)가 없어 브라우저·OS 이름은 UA 문자열로, 휴대폰·태블릿 판정은 포인터와 화면 크기로만 한다. `crypto.subtle`·Service Worker도 없다(쓰지 않음).
  - **확인 안 함**: Google 로그인(Firebase 팝업)이 HTTP·IP 출처에서 되는지 — Firebase 승인 도메인 문제(위험 R3), 실제 로그인 시험은 하지 않았다.
  - HTTPS를 붙이면(I4) `WEB_COOKIE_SECURE=true`(`__Host-` 쿠키)와 HSTS를 함께 바꾼다 — 절차는 [deploy-plan](deploy-plan.md) 3.8(전환)·4.6(되돌리기).
- **I4 HTTPS 구현에서 정한 것(브랜치 `i4`, 2026-10-25, 사용자 승인: Cloudflare Tunnel + `larmu.app`, 베타 전 호스트 전체 Access, 예외 `/.well-known/assetlinks.json`)** — 배포는 별도 승인, 근거·검증은 deploy-plan 3.8:
  - `cloudflared`는 compose **프로필 `tunnel`**로만 뜬다(`.env` `COMPOSE_PROFILES=tunnel`). 토큰을 넣기 전에 이 compose를 배포해도 실패하며 재시작하는 컨테이너가 생기지 않게 하려는 것이다. 토큰은 `~/letsalarm/cloudflared.token`(600, 토큰만)에만 두고, 읽기 전용 마운트 + `TUNNEL_TOKEN_FILE`로 읽는다. env 파일이 아니라서 `docker inspect`에 나오지 않는다(리뷰 L4). 컨테이너는 파일 주인인 VM 사용자로 돈다.
  - 자원: backup에서 100MiB/0.05 CPU를 떼어 cloudflared(100MiB/0.05, `GOMEMLIMIT=80MiB`)에 줬다. 우리 앱 합계는 그대로이고 기존 서비스·OS 보호 몫은 건드리지 않는다.
  - 클라이언트 주소: Caddy `:8081`에서 `trusted_proxies static private_ranges` + `client_ip_headers CF-Connecting-IP`로 `{client_ip}`를 정한다. 그 값을 `X-Forwarded-For` 한 줄로 덮어쓰고, `CF-Connecting-IP`는 서버로 넘기지 않는다. 서버 코드는 바꾸지 않았다(마지막 항목만 믿는 기존 규칙, `ClientAddressTest`로 고정).
  - `/.well-known/*`는 정적 파일만 내주고 없으면 404다. Access 우회 경로가 앱 화면이나 API에 닿지 않게 하려는 것이다. `assetlinks.json`은 2026-12-01 릴리스 APK 작업에서 넣었다(위 "릴리스 APK").
  - deploy-plan 5.2 표의 경로 대상 `http://caddy:80`은 5.3대로 `http://caddy:8081`로 고쳤다.
  - Access 세션은 1주(웹 세션 7일과 같게)를 권장한다. 만료 뒤 열린 탭의 API·SSE는 Access 로그인 302가 CSP·CORS에 막혀 `NO_ANSWER`로만 보이고, 새로 고침하면 돌아온다(알려진 제약, deploy-plan 3.8 ②).
  - 개발 모드에서 보인 것: 세션 탭 채널을 처음 한 번만 만들어 두었더니 StrictMode의 시험 해제가 그것을 닫아, 개발 서버에서는 탭 사이 로그인·로그아웃 알림이 오가지 않았다(운영 빌드는 해당 없음). 채널을 effect에서 열도록 고쳤다(StrictMode 단위 테스트).
- **반응형·마감(W6), 2026-10-24**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) W6 상태. 정한 것:
  - **API 기본 시간 제한**: 모든 요청은 30초(내보내기 파일은 120초) 안에 답이 없으면 끊고 `NO_ANSWER`(끊긴 연결과 같음 — 쓰기는 같은 키로 다시 보낼 수 있음). 매달린 요청이 계획 읽기·버튼의 진행 상태를 붙잡지 않게. SSE는 이 클라이언트의 요청이 아니다.
  - **휴대폰·태블릿 판정**(O2): W7 규칙 그대로(UA-CH `mobile`, 터치 전용 포인터, 데스크톱 모드 iPadOS)에 **태블릿 구분**을 더했다 — 데스크톱 모드 iPadOS, 또는 터치 전용이면서 화면 짧은 변 600px 이상이면 태블릿(UA-CH `mobile`이면 늘 휴대폰). 태블릿은 배너·울림 패널이 “태블릿 브라우저…”(새 웹 키 `web.bannerTabletB`·`web.ring.tablet`). 실제 휴대폰·태블릿·2-in-1 확인은 남김(O2). e2e는 Chrome 기기 에뮬레이션에 실기기 값(안드로이드 태블릿 Chrome `mobile=false`, Safari는 UA-CH 없음, iPadOS 데스크톱 모드 `MacIntel`+터치, 터치 PC는 마우스가 주 포인터)을 덮어 확인 — 에뮬레이션 그대로는 태블릿도 `mobile=true`, `hasTouch`면 PC도 터치 전용이 돼서.
  - **768px 이하 전 화면**: e2e `responsive.spec.ts`가 360·390·768px에서 로그인·일정·일정 편집 시트·그룹·기기·계정·초대 화면을 열어 가로 넘침 0, 44px 미만 컨트롤 0(문장 속 링크 제외), 이름 없는 컨트롤 0을 확인한다(검사 자체가 넘침·작은 버튼·이름 없는 버튼을 잡는지도 확인).
  - **Safari/Firefox 대체**: CSS `linear()`가 없는 브라우저(Safari 17.2 미만, Firefox 112 미만)는 `var(--ease-*)`가 쓰인 곳에서 무효가 돼 애니메이션 단축 속성이 통째로 빠지므로, 토큰 생성기가 `@supports not (linear())`에 시안 `motion.js`와 같은 대체 곡선(감쇠비 0.9 미만은 살짝 튀는 `cubic-bezier(.3,1.3,.5,1)`, 그 밖 `cubic-bezier(.2,.9,.3,1)`)을 낸다. `color-mix()` 앞에 단색 대체 선언. `backdrop-filter`는 이미 `-webkit-` 접두와 `data-noblur` 대체가 있다. **지원 하한**: Chrome·Edge 111, Safari 15.4(`crypto.randomUUID`·`Object.hasOwn`·`:has()`), Firefox 121(`:has()`). `@property`가 없는 Firefox 128 미만은 하늘 색 전환이 부드럽지 않고 바로 바뀐다.
  - **번들**: 홈(일정) 화면도 자기 청크로 나누되 앱 시작과 함께 받기 시작(세션 확인과 나란히, 로그인한 첫 화면이 그 뒤를 기다리지 않음), React·zod는 lockfile이 바뀔 때만 바뀌는 별도 청크(배포 사이 캐시 유지). 첫 청크 499 kB → 앱 193 kB + react 187 kB + zod 93 kB. 로그인 화면은 나누지 않았다(로그아웃 때 제목 초점이 즉시 옮겨 가야 해서). 남은 큰 몫: 문구 계약 129 kB(웹이 쓰는 키는 약 절반 — 키 가지치기·언어별 분할은 이관 후보 O19).
  - **Pretendard**: 2 MB 가변 글꼴 전체(그리고 그 preload)를 저자가 배포하는 v1.3.9 **동적 부분 집합**(92조각, 수정 없음, unicode-range — OFL Reserved Font Name 문제 없음)으로 바꿨다. 화면 한 장의 한국어는 약 8조각·200 kB, 계약의 한국어 문구 전체도 약 23조각·630 kB. `@font-face` 규칙(`theme/pretendard.css`)은 공식 CSS에서 경로와 별칭만 바꿈. 모든 한글 음절·라틴·숫자가 조각에 있음을 테스트로 확인.
  - **“이름 외 N개”(R2)**: 다른 브라우저 여러 곳이 로그아웃되면 “이전 브라우저(첫 이름 외 N개)에서 로그아웃됐어요”(새 웹 키 `web.nameAndMore`), 이름이 하나도 없으면 “다른 브라우저”.
  - **내보내기 파일 이름**: `larmu-export-YYYY-MM-DD.json`(계정의 표시 시간대 날짜).
- **배너·문구·숨김 안내(W12), 2026-10-24**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) W12 상태. 배너·“웹에서 할 수 없는 것”·기기 웹 행은 이미 시안 키·문구라 바꿀 것이 없었다. **문서와 다른 결정**: 계획은 “탭이 숨겨질 때 1회”였지만, 숨겨진 탭의 토스트는 아무도 못 보므로 울리기가 켜진 탭이 처음 뒤로 갔다가 **돌아올 때** 한 번(브라우저당) 보인다.
- **세션·개인정보(W13), 2026-10-24**: 구성·검증은 [m4-m5-plan](m4-m5-plan.md) W13 상태. 정한 것:
  - **탭 사이 세션**: 쿠키 세션은 브라우저에 하나라 탭들이 함께 따른다(`BroadcastChannel('larmu:session')`). 한 탭의 로그아웃(또는 다른 브라우저 로그인으로 교체·“나중에”·계정 삭제 접수)은 다른 탭을 같은 사유로 로그인 화면에 보내고, 한 탭의 로그인은 다른 탭이 새 CSRF로 이어 가게 한다(그 탭의 “다시 로그인” 대화상자는 닫히고 기다리던 요청이 새 세션으로 다시 나감). 다른 계정으로 로그인하면 모든 탭이 그 계정으로 바뀐다. `/ring-plan`이 다른 계정을 말해도 같은 전환.
  - **남기는 것과 지우는 것**: 세션이 만료돼 “나중에”를 고르면 울리기 의도·알람별 끄기는 남기고(다시 로그인하면 이어짐), 캐시된 울림 계획(알람 제목 포함)은 지우고 원장은 키만 남긴다(W13 리뷰 L2 — 로그인하지 않은 브라우저에 제목을 두지 않음). 로그아웃·교체(서버가 이 브라우저 울림 등록을 푼 경우)는 울리기 의도·알람별 끄기·Firebase heartbeat DB(`firebase-heartbeat-database`)·마지막 울림 결정·초대 토큰도 지운다. 원장은 **제목 없이 키만**(회차·차수·끝난 방식·시각, 만료 전까지) 남긴다 — 같은 계정이 늦은 창 안에 다시 로그인했을 때 이미 울렸거나 이 브라우저에서 해제한 회차가 다시 울리지 않게(모두 지우면 다시 울리는 것을 테스트로 확인). 울리던 회차와 **이 브라우저에서 스누즈해 다음 차수를 기다리던 회차**는 `ended(stopped)`로 남긴다(리뷰 L1 — 그 다음 차수는 이 브라우저만 알던 것이라, 다시 로그인해도 울리지 않음). 키만 남은 행(`item` 없음)은 계획을 다시 읽기 전에는 울리지도, 이어 울리지도, 놓침이 되지도 않는다(`decide`가 건너뜀). 다른 탭은 끝낸 탭이 정리한 것을 다시 정리하지 않고 메모리만 비운다(`followed`). 계정 삭제가 접수되면 그 계정의 원장 DB를 지우고, 로그인할 때(다른 계정으로 바뀔 때 포함) 다른 계정의 설정·원장 DB를 지운다. 설정·메모리는 바로, DB는 그 뒤에(첫 청크에 넣지 않음). `ringBus`는 마지막 결정만 지운다(리스너는 화면과 함께 스스로 해제). 원장 DB는 다른 탭이 지우려 하면 연결을 놓는다(`onversionchange`).
  - **로그인 화면 안내**: 이 브라우저가 울리게 돼 있었는데 세션이 끝났으면 “로그인이 끝나 이 브라우저에서는 알람이 울리지 않아요.”(새 웹 키).
  - **W1·W2 리뷰 R1**: 로그인 교환 중 전역으로 재로그인을 막던 플래그를 없애고, 교환 자신의 프로필 요청에만 `relogin: false`를 준다. 그래서 Google 팝업이 열린 동안 401을 받은 다른 요청은 열린 대화상자에 합류해 로그인 뒤 다시 나간다.
  - **Caddy(배포 파일만, 운영 배포 안 함)**: CSP `default-src 'self'; script-src 'self' https://apis.google.com; style-src 'self'; img-src 'self' data:; font-src 'self'; connect-src 'self'` + Google Identity Toolkit·Secure Token, `frame-src https://<Firebase auth domain>`(`LARMU_FIREBASE_AUTH_DOMAIN` — **배포 전 `.env`에 필요**, compose 필수값이라 없으면 `config`·`up`이 멈춤(리뷰 M1)), `worker-src 'self'`, `object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'`. `Referrer-Policy: no-referrer`, `X-Content-Type-Options: nosniff`. 캐시 `/assets/*` 1년 immutable, `/fonts/*` 30일, 앱 페이지 `no-cache`; `/assets/*`·`/fonts/*`에 없는 파일은 앱 페이지가 아니라 404. zod는 eval 없이(`z.config({ jitless: true })`) — eval 가능 여부를 시험하는 것 자체가 CSP 위반으로 보고돼서. 울림 소리는 파일이 아니라 페이지에서 만든 AudioBuffer라 자체 호스팅할 파일이 없다.
  - **검증 방법**: 이 컨테이너의 `docker`는 호스트의 Docker라 Caddy 컨테이너를 띄우지 않았다. 대신 compose와 같은 Caddy 2.10.0 릴리스를 체크섬(sha512) 확인 뒤 받아 `caddy validate`, 그리고 e2e `caddy.spec.ts`가 그 바이너리를 이 테스트의 프로세스로 띄워 빌드된 앱에 헤더·404·캐시와 CSP 위반 0(로그인 화면, 울림 타이머 Worker)을 확인하고 인라인 스크립트가 막히는지 본다(`LARMU_CADDY` 없으면 건너뜀). CI 워크플로(`web-e2e.yaml`)는 tgz의 sha512를 **워크플로에 상수로 고정**하고, Caddy가 자기 릴리스 워크플로에서 Sigstore keyless로 서명한 checksums 파일을 cosign(v2.6.5, 바이너리 sha256도 상수로 고정)으로 검증한 뒤 그 파일에 고정 해시가 있는지까지 본다(리뷰 M2, 서명 주체 `caddyserver/caddy/.github/workflows/release.yml@refs/tags/v2.10.0`·발급자 GitHub Actions OIDC). 이 단계는 로컬에서 같은 스크립트로 통과, 다른 주체·변조 파일은 거부됨을 확인했다(원격 CI 실행은 안 함). Actions 자체의 커밋 SHA 고정은 이관 후보(m4-m5-plan 5.6 O15). 실제 Google 로그인 팝업과 로그인한 화면 전체를 CSP 아래에서 보는 것은 운영 배포 뒤 수동.
- **M10 Q1 QR 로그인 서버(브랜치 `m10-qr`, 2026-12-01, 사용자 결정 U12~U16 권장안)**: Flyway V9 `device_pairings`(+ `sessions.rotated_to`), `/api/v1/pairings` 6개(생성, 대기, preview, approve, complete, cancel)와 `POST /sessions/refresh`(U14). 설계와 다르게 정한 것은 [M10 계획](m10-linux-plan.md) 5.1 "구현 메모(Q1)" 표: 생성 본문에서 `alarmEnabled`/push 필드 제외, REJECTED는 200 상태로 알림, 완료 시점 한도 경합은 알람 받지 않고 로그인, 처음 스캔한 계정에 묶임, IPv6는 /64 비교, 갱신의 응답 유실 재생(2분). 운영 DB에 V9 적용은 별도 사용자 승인(W4).
- **M10 Q2 QR 로그인 Android 승인(브랜치 `m10-qr`, 2026-12-01, U12/U13/U15/U16 권장안)**: 기기 화면 "PC에서 로그인" → 카메라(CameraX 1.7.0 + zxing-core 3.5.4, 기기 안에서만 해석, GMS 불필요) 또는 시스템 카메라의 App Link `https://larmu.app/pair#<token>` → 공통 승인 화면(`:shared:ui` `PcSignInScreen`: PC 이름과 OS, 요청 시각, 다른 네트워크 경고, 숫자 3개 중 고르기, "이 PC에서도 알람 받기", 한도 초과면 "알람 받지 않고 로그인"). `CAMERA` 권한은 스캐너를 열 때만, `camera.any` required=false. 기기 목록에 PC 종류와 아이콘(시안 스냅숏에 없는 앱 추가 아이콘). 세부는 [M10 계획](m10-linux-plan.md) 5.1 Android "구현 메모(Q2)". 실기기 카메라 스캔과 App Links 검증(운영 `assetlinks.json`은 도메인 단위라 변경 불필요)은 남음.
- **웹 QR 로그인(브랜치 `web-qr`, 2026-12-09 사용자 결정, PRD 개정 14 FR-032)**: 웹 로그인 화면 Google 버튼 아래에 PC와 같은 QR·두 자리 숫자·남은 시간 막대를 보이고, 휴대폰 Larmu의 '웹이나 PC에서 로그인'으로 스캔·숫자 고르기·승인하면 그 브라우저가 `POST /sessions/web`과 같은 웹 세션(쿠키, CSRF, 웹 기기 행, FR-031 교체)을 받는다. 설계 표는 [M10 계획](m10-linux-plan.md) 5.1 "웹 QR 로그인". 지시와 다르게 정한 것: (1) 생성은 새 경로 `POST /pairings/web`(웹 Origin 필수, 기기 필드 없음)이고 완료는 같은 `POST /pairings/{id}/complete`가 행의 플랫폼으로 갈린다(WEB이면 웹 Origin 필수, 쿠키 설정). (2) Flyway **V13**이 필요하다(`device_pairings.platform` CHECK에 WEB 추가만). (3) 브라우저 요청 승인은 `alarmEnabled`를 읽지 않는다(0.2.3 앱은 스위치를 켠 채 보내므로 거부하면 옛 앱으로는 웹 QR을 쓸 수 없음). (4) 앱 진입 문구는 '웹·PC에서 로그인' 대신 **'웹이나 PC에서 로그인'**(가운데 점 금지), 두 쪽에 같이 쓰는 안내는 'PC' 대신 '화면'. (5) 휴대폰 브라우저·앱 내 브라우저·가입 단계·초대 페이지에는 QR을 두지 않는다. (6) 아무도 스캔하지 않은 QR이 3개 이어지면 '새 QR 보기'까지 쉰다(공개 페이지라 요청을 끝없이 만들지 않게). (7) QR 그리기는 `uqr` 0.1.3(MIT, 의존성 없음, 번들, 고지는 빌드의 third-party 생성). 서버 배포(V13 포함)와 웹 배포가 같이 필요하고, 브라우저 승인 화면 문구는 새 APK부터(0.2.3 앱도 'PC'로 보이며 승인은 된다).

- **오늘에서 알람 지우기(2026-12-02 사용자 결정)**: 편집 화면의 알람 삭제 말고도 오늘 카드를 길게 눌러 여러 개를 고르거나(삼성·구글 시계처럼 위가 선택 바: 개수, 전체 선택/전체 해제, 삭제, ✕) 옆으로 밀어 지운다. 공용 UI(`shared/ui` 오늘)라 Android·Desktop이 같다.
  - **누가 무엇을**: 개인 알람은 누구나. 그룹 알람은 그 그룹의 소유자·관리자만(편집 화면과 같은 `canEditSchedule`, 보관된 그룹 제외), 모든 멤버에게 적용되므로 확인 대화상자(`da.title`·`da.bodyGroup`)를 거치고 연결돼 있어야 한다(없으면 `offline.groupDelete`, 초안으로 남기지 않음 — 시안 `needsOnlineDelete`). 권한 없는 멤버의 그룹 알람은 밀리지도 선택되지도 않는다(선택 중엔 흐리게, 누를 수 없음). 그 사람에게는 카드 스위치(참여 끄기)가 그대로 길이다 — 밀기를 참여 끄기로 바꾸지 않았다.
  - **개인·그룹이 섞인 선택**: 그룹 알람이 하나라도 있으면 전체를 한 번 묻고(한 개면 이름, 여러 개면 “N개를 삭제할까요?”) 연결이 필요하며, 실행 취소는 없다. 일부만 되살리는 실행 취소를 두지 않으려는 것. 그룹 알람을 먼저 서버에서 지우고, 그중 하나라도 실패하면(연결 끊김, 권한 강등, 로그아웃) 거기서 멈춰 개인 알람은 지우지 않는다 — 되돌릴 수 없는 반쪽 삭제를 막으려는 것(리뷰 2026-12-02). 남은 것은 다시 보이고 선택에서 왔으면 선택된 채 남는다. 개인 알람만이면 묻지 않고 바로 지우고 스낵바에 실행 취소, 그 스낵바가 떠 있는 동안 또 지우면 하나로 합쳐(“N개를 삭제했어요”) 실행 취소가 모두 되살린다.
  - **실행 취소는 재생성**: 개인 알람 삭제는 편집 화면과 같은 엔진 경로(`deleteLocalAlarm`: DE 사본 먼저 취소 표시, 예약 해제, 계정 알람이면 outbox `ALARM_WRITE DELETE`)로 바로 하고, 실행 취소는 지우기 직전의 편집 값(`AlarmsPort.editable`: 이름·규칙·켜짐·울림 방식·스누즈 간격)으로 **새 알람**을 만든다(`savePersonal`, 로그인 중이면 새 알람처럼 import로 계정에 옮김). 삭제 전송을 보류하는 방식은 outbox의 “열린 첫 행은 이미 전송 중일 수 있어 바꾸지 않는다” 규칙과 맞지 않고, 지운 ID를 되살리는 것은 tombstone 규칙(NFR-004 부활0)에 어긋나서다. 그래서 되살린 알람은 ID가 새것이고 이 기기 수신 스위치(끔)·지운 알람의 기록 연결은 따라오지 않는다(기록은 지운 알람 이름으로 남음). 그룹 삭제는 서버 tombstone이라 되돌리지 않는다.
  - **그룹 삭제 경로**: `GroupSchedulePort.delete` 추가 — Android는 `DELETE /alarms/{id}`(이 기기의 확정 revision, 409면 응답의 최신 revision으로 한 번 더: 개인 알람처럼 삭제가 이김), 성공 응답의 tombstone을 엔진에 바로 적용(`AlarmDeleted`, 서버는 요청한 기기에 푸시하지 않음)하고 남은 초안을 지운다. 410은 동기화로 맞춘다. 엔진 `deleteLocalAlarm`은 이제 개인 알람만 받는다(그룹 알람이 들어오면 DE 취소 표시만 남고 예외가 나던 잠재 문제).
  - **밀기**: 가로 기울기 30° 안쪽(`tan 30°`)이고 터치 슬롭을 넘은 뒤에만 카드가 손가락을 따라온다(그 밖은 목록 스크롤). 손을 뗀 것만 놓기로 본다: 시스템이 터치를 가져가면(알림창, 울림 화면, 시스템 제스처 — Compose가 소비된 up으로 합성) 제자리로 돌아오고 지우지 않는다. 선을 넘겨 놓은 뒤 밀려 나가는 동안의 새 터치는 무시하고 삭제는 반드시 일어난다. 창 좌우 가장자리 24dp(또는 시스템 제스처 영역이 더 넓으면 그 폭)에서 시작한 끌기는 받지 않는다 — 예측형 뒤로가 우선. 카드 폭 40% 이상, 또는 20% 이상에서 같은 방향으로 빠르게(1000dp/s) 놓으면 지운다. 개인은 끝까지 밀려 나가고, 그룹은 제자리로 돌아오며 대화상자가 뜬다. 움직임은 손가락을 따라오는 카드와 체크 표시뿐(새 진입 모션 없음, 줄이기 설정이면 밀려 나가는 150ms도 생략).
  - **접근성**: 카드에 TalkBack 동작 “삭제”(사용자 지정 동작)와 길게 누르기 동작 “선택”. 선택 중 카드는 체크박스(편집 없는 이름)로 읽힌다. 시스템 뒤로·✕는 선택만 끝낸다(화면의 뒤로 처리기가 호스트보다 나중에 등록돼 먼저 받음, 다른 화면이 위에 오면 선택이 끝남).
  - **함께 > 그룹 화면**은 카드가 아니라 목록 행이라 이번에 넣지 않았다(같은 카드 구조일 때만이라는 지시).
  - **알려진 한계(순서)**: 계정 개인 알람을 지우고 실행 취소하면 outbox에 `ALARM_WRITE DELETE`(그 알람)와 `IMPORT`(새 알람)가 생기는데 집합(aggregate)이 달라 순서가 보장되지 않는다. 개인 알람 한도에 닿은 계정에서 DELETE가 백오프(5xx·오프라인 뒤) 중일 때 IMPORT가 먼저 가면 422로 거절될 수 있다. 저장소 outbox 순서 규칙을 바꾸는 일이라 이번에는 기록만 한다.
  - **문구**: 시안 키 `offline.groupDelete`(가운데점 제거, “연결된 뒤 삭제할 수 있어요”)와 `da.bodyGroup`(한 문장으로)을 줄였고 i18n.js 스냅샷도 같은 커밋에서 고쳤다. 새 앱 키 `app.sel.*`·`app.card.select`·`app.card.a11ySel`·`app.deleted`·`app.da.titleN`·`app.undoFailed`.
- **그룹 나가기와 삭제(PRD 개정 13, 사용자 결정 2026-12-09, 브랜치 group-leave)**: 넘겨받을 수 있는 멤버가 있으면 소유자는 넘기고 나가기만, 혼자면 그룹 삭제, 모두 넘겨받을 수 없으면 지금처럼 닫힘(보관). 지시에서 정해 달라고 한 것과 문서와 다르게 정한 것:
  - **삭제의 뜻(권장안대로)**: `DELETE /groups/{id}`는 한 트랜잭션에서 그룹 알람을 지움 표시하고(ALARM_DELETE) 소유자의 멤버십을 끝낸 뒤(닫는 PARTICIPATION_CHANGED, 대기 중 원격 효과 철회) 행을 지운다: 알람과 그 연쇄(버전, 참여, 기기 지정, 회차와 상태, 원격 효과, 실행, 적용 확인), 초대, 지난 기간까지의 멤버십, 그룹. 소유자의 다른 기기에는 참여 여부와 상관없이 확실히 알린다(리뷰 H2): 이 삭제의 ALARM_DELETE는 멤버십을 닫는 메시지로 보내 멤버십이 끝난 뒤에도 /sync·SSE·FCM이 배달하고, 그룹 없는 사용자 단위 `SYNC_FETCH_HINT(RESYNC)`(이미 나간 앱도 아는 이유)로 스냅숏을 받게 한다(삭제한 기기에는 보내지 않음, 그 기기는 스스로 스냅숏). 이미 쓴 sync_events는 30일 보존 그대로. 삭제와 동시에 그 그룹 행을 기다리던 요청(초대 수락·미리보기, 관리자 쓰기, 그룹 알람 만들기 등)은 404(초대는 `INVITE_NOT_FOUND`)다(리뷰 H1). 이미 나간 멤버의 그 그룹 회차 기록도 함께 지워진다. 복원 재적용은 소유자의 `MEMBERSHIP_ENDED` 항목 사유 `GROUP_DELETED`로 한다(원장 종류는 V2의 CHECK로 고정이라 새 종류를 두면 마이그레이션이 필요해 피했다). 마이그레이션 없음.
  - **보관 거절 판정은 미리보기 값**: `archive=true` 거절(422 `ARCHIVE_NOT_ALLOWED`)은 실시간 규칙이 아니라 그 소유자의 승계 미리보기(24시간 유지, 멤버 구성이 바뀌면 다시 계산)로 판정한다. 실시간이면 거절이 미리보기보다 새로운 접속 정보를 알려 주는 조회 수단이 되기 때문이다(S1-a 리뷰의 “접속 추적 금지”). 그래서 미리보기가 아무도 없다고 한 뒤 하루 안에 누군가 다시 접속해도 그 하루는 닫을 수 있고, 반대로 미리보기가 누군가를 가리킨 뒤 그 사람이 30일을 넘겨도 하루 동안은 닫지 못하고 넘겨야 한다(직접 고른 넘기기는 장기 미접속 멤버에게도 된다, 개정 6 그대로).
  - **혼자인 소유자의 옛 앱**: 이전 앱의 “보관하고 나가기”(혼자일 때 `archive=true` 또는 그냥 나가기)는 그대로 보관한다(멤버 0명의 닫힌 그룹이 남음). 새 앱과 웹은 삭제만 보인다. 새 앱은 `archive=true`를 미리보기가 아무도 없다고 할 때만 보낸다.
  - **‘보관’ 대신 ‘닫힌 그룹’**: 나간 소유자에게서는 그룹이 사라지고 남은 멤버는 나가기만 할 수 있어 ‘보관’이 동작과 맞지 않았다. 화면 문구만 바꿨다(그룹 목록·그룹 화면 `grp.archived` “닫힌 그룹”, “그룹 닫고 나가기”, 계정 삭제의 “그룹이 닫히고”, 자동 승계 규칙). 서버·API·코드의 `archived`, 키 이름(`ar.*`, `own.archiveLeave`)은 그대로다. 시안 키라 i18n.js 스냅숏도 같이 고쳤고, 용어집 `archive`를 닫힌 그룹으로 바꿨다. 더는 쓰지 않는 키 `own.leaveNone`·`own.noOneSub`·`web.delAutoNone`은 초안 언어 파일이 같은 키를 갖고 있어 지우지 않았다(문구도 그대로).
  - **웹에 나가기가 생겼다**: 지금까지 웹에는 그룹 나가기가 없었다(“그룹 만들기·나가기는 앱”). 이번 결정이 웹에도 걸려 있어 멤버와 권한 탭 끝에 그룹 나가기(혼자인 소유자는 그룹 삭제)를 넣었다. 소유자는 확인 대화상자의 “새 소유자” 선택(미리보기의 사람이 먼저, 아무도 없으면 “넘기지 않음” = 그룹 닫고 나가기)으로 고른다. 그룹 만들기는 여전히 앱만이다.
  - **개인정보처리방침**: 지금 문장과 어긋나지는 않는다(삭제는 보유 기간보다 빨리 파기하는 쪽). 그룹 삭제를 적어 두는 보완 초안만 [docs/legal/README.md](legal/README.md) “대기 중 개정 C”에 두었다.
- **Play 제출 전 정리(브랜치 `play-fixes`, 2026-12-09, docs/play)**:
  - **로그인 전 네트워크 없음(D1)**: 코드와 SDK 바이트코드로 확인했다(data-safety.md 7절). 시작 때 만들어지는 Firebase 구성요소는 `FirebaseMessaging`뿐이고 자동 초기화가 꺼져 있어 FID 발급도 토큰 동기화도 하지 않는다. 매니페스트 검사(`check<Variant>PlayManifest`, `assemble`과 `bundle` 뒤)가 병합 매니페스트의 `firebase_messaging_auto_init_enabled=false`를 확인한다. 실기기 실측은 사용자 몫(7.3).
  - **생체 권한 제거(P1)**: androidx.credentials 1.6.0이 끌어오는 androidx.biometric 1.1.0의 `USE_BIOMETRIC`, `USE_FINGERPRINT`를 메인 매니페스트에서 `tools:node="remove"`로 뺐다. 같은 매니페스트 검사가 다시 생기면 실패한다.
  - **운영 로그 문구(D3, PRD 6절 표와 다름)**: PRD는 “운영 로그 14일”을 설계로 적었지만 운영 Compose는 기간이 아니라 크기로 로그를 돌린다(`json-file` 10MB × 3). 14일을 지키는 장치가 없으므로 앱 문구 `data.retention`에서 14일을 빼고 방침과 같은 사실(“운영 로그에는 개인정보를 남기지 않아요”)로 바꿨다(ko, en, ja, 시안 스냅숏). 사용자 결정(2026-12-09)으로 크기 기준을 유지하고 PRD를 개정 15에서 실제에 맞췄다(문서와의 차이 없음). 처리방침 4절에도 크기 상한을 적었다.
  - **공개 계정 삭제 안내(D2)**: 지원 페이지에 `#delete` 절(ko, en, ja). 앱 경로는 계약 문구(`set.title` > `data.title` > `data.deleteAccount`)로 만들어 화면 이름이 바뀌면 같이 바뀐다. Play 콘솔 URL은 `https://larmu.app/en/support/#delete`.
- **웹 v4 V0 토대(브랜치 `web-v4`, 2026-12-10, [docs/web-v4-plan.md](web-v4-plan.md), 사용자 결정 U1~U13 모두 권장안)**: B2 시안(`design/web-v4/b2`, `tools`)을 master로 가져오고, 랜딩이 B2와 다르게 정했던 것을 B2 원본에 고쳤다(U4). 토큰 원본은 `ui-contract/b2-tokens.json`, 웹은 `web/src/generated/b2.css`(`--b2-*`)를 만들고 공개 사이트가 그것을 읽는다(`site-b2.mjs` 삭제). 플래그가 꺼져 있으면 랜딩과 앱 화면은 그대로다. 계획과 다르게 한 것:
  - **`shared/`도 가져옴**: U6은 B2와 `tools`만이지만 B2 페이지가 `design/web-v4/shared/`(가짜 데이터, 문구, 아이콘, Pretendard 경로)를 읽어서 그것도 가져왔다. A, B, C는 `web-v4-design` 브랜치에만 있다.
  - **토큰 이름은 B2 그대로**: 계획 1.1의 `sidebar`, `inspector`, `overlay-max` 대신 B2 CSS 이름(`side`, `insp`, `overlay`)을 키로 썼다(원본과 1:1 대조). `glass`는 `effect.glass-blur`와 `behavior.glass-idle-ms`로 나눴다(CSS 변수와 스크립트 값). `--dur-hold`(그룹 보류)는 `omitted`에 이유와 함께 뺐다.
  - **원본 수정이 계획 표보다 넓다**: 휴대폰 위 막대는 원래 스크롤과 함께 사라지는 막대라서 “뜰 때 불투명”이 의미 없었다. 화면 위에 붙게 하고 내용이 지나가면 불투명 면으로 바꿨다. 포커스 링 3:1 검사(계획 1.1)를 모든 바탕에 걸자 토스트(반전 면)와 울림 화면(어두운 하늘)이 미달이라 그 둘은 각자 바탕에 맞는 색(`--text-inverse-link`, `--ring-ink`)을 쓴다. 그룹 구슬 3:1 검사에서 B2 코랄과 개인 색이 하늘 아래쪽과 눌린 행에서 2.9라 한 단계 진하게 했다(`#E2643F` → `#D85A35`, `#8C88A8` → `#837F9A`).
  - **작은 컨트롤(U5 (b))**: `--control-h-sm` 36에 `--tap-min` 44를 더하고 작은 버튼, 세그먼트, 탭, 시각 ± 단추에 투명 가상 요소로 누르는 영역 44를 줬다. `responsive.spec.ts`가 누르는 영역을 재게 고치는 일은 그 컨트롤이 앱에 들어오는 V1 이후다.
  - **그룹 6색(U8)**: 서버 번호 0~5를 코랄, 바이올렛, 틸, 앰버, 로즈, 블루로 두고 새 셋(앰버, 로즈, 블루)을 B2 시스템 페이지 `아바타, 그룹 색 점`에 전시했다. 사용자 확인을 기다린다.
  - **플래그 틀을 V0에**: 계획은 플래그를 V2에 두었지만 지시대로 판정만 먼저 넣었다(`app/uiFlag.ts`, `uiV4()`, 읽는 곳 없음). 공개 페이지가 `app/config.ts`를 읽으므로 값이 아니라 함수로 두어 랜딩에서는 돌지 않는다.
  - **사이트의 스크롤바 모양**: V0 때는 B2 라이브 전 규칙(10px, 3px 테두리)이었고 V1에서 공용 CSS(`ds/b2-base.css`)로 옮기며 B2 라이브 규칙으로 맞췄다(랜딩과 정책 페이지의 스크롤바가 바뀐 것이 V1의 유일한 의도된 사이트 변화).
- **웹 v4 V1 컴포넌트(브랜치 `web-v4`, 2026-12-10, docs/web-v4-plan.md 3.4)**: `web/src/ds/`에 B2 컴포넌트 C0~C8(React), 공용 CSS `ds/b2-base.css`(사이트도 읽음)와 앱 CSS `ds/ds.css`, 개발 전용 카탈로그 `/v4-catalog.html`. 페이지는 아직 쓰지 않는다. 계획과 다르게 한 것:
  - **카탈로그 위치**: 계획의 `/_catalog`(옛 앱 셸 안) 대신 별도 문서. 옛 앱 CSS가 `.btn`, `.field`, `.seg`, `.toast`, `.panel`, `.orb`, `.opt` 등 B2와 같은 클래스 이름을 전역으로 써서 섞이기 때문이다. V2에서 이 충돌을 어떻게 풀지 정해야 한다(계획 3.4).
  - **44를 못 넘던 B2 컨트롤**: 스위치(28), 슬라이더(28), 달력 날짜(36)도 누르는 영역 44로(스위치는 투명 영역, 슬라이더는 입력 높이, 달력은 44 칸). B2 원본도 같이 고쳤다.
  - **사이트 토큰 부분집합**: 사이트는 `generated/b2-site.css`(사이트 CSS가 쓰는 토큰만)를 읽어 V0에서 늘었던 CSS를 되돌렸다.
- **웹 v4 V2 틀과 계정(브랜치 `web-v4`, 2026-12-10, docs/web-v4-plan.md 3.5)**: `?ui=v4` 뒤에 v4 틀(사이드바, 레일, 위 막대와 탭 막대)과 계정 화면. 옛 CSS는 `@layer legacy`(`theme/legacy.css`)로 묶었고, 플래그가 켜졌을 때 v4 요소는 `all: revert`, 옛 UI(`[data-v3]`)는 `all: revert-layer`로 서로의 규칙을 보지 않는다. 계획과 다르게 한 것:
  - **띠와 토스트**: 소유자 마크업은 그대로 두고 v4 CSS로 B2 모양만 입혔다(소유자는 각 화면 단계에서 옮긴다).
  - **시간대**: 계정 화면에서 바꾸지 않는다(U7 범위 밖, 앱에서).
  - **사이드바**는 랜드마크가 아니다(안의 nav가 랜드마크이고 탭 막대가 같은 nav, 폭에 따라 하나만 보임).
  - **로그인 중 계정 언어**(리뷰 반영, 플래그와 무관, PRD 개정 16): 로그인한 동안 화면은 계정 언어이고 세션 동안만이다(브라우저 저장값 `larmu.lang`은 계정 화면에서 직접 바꿀 때만 바뀜). 로그아웃하면 브라우저 언어로 돌아가고 랜딩도 그 언어. 전에는 로그인해도 저장된 선택이나 브라우저 언어 그대로였다.
- **웹 v4 V3 일정(브랜치 `web-v4`, 2026-12-10, docs/web-v4-plan.md 3.6)**: `?ui=v4`의 일정 화면(오늘 띠와 궤도, 하루 때로 나눈 행 목록, 인스펙터/겹침 패널/전체 화면 편집기, N과 Ctrl+Enter와 Esc). 로직은 옛 화면과 같은 훅(`schedules/useSchedules`, `useAlarmEditor`, `useConflictView`). 계획과 다르게 한 것:
  - **한 번 알람의 날짜**는 보여만 준다(앱과 같은 규칙: 그 시각의 다음, 날짜 선택 없음).
  - **웹에서 그룹 일정 만들기**가 생겼다(새 일정에서 내가 소유자나 관리자인 그룹). 계획 5.1은 지금 웹에도 있다고 적었지만 없던 기능이다.
  - **스누즈 간격**은 5, 10, 15분 세그먼트(시안의 1~30분 슬라이더 대신, 공용 도메인이 받는 값).
  - 주간은 V4에서 v4로 옮겼다(아래).
- **웹 v4 V4 주간(브랜치 `web-v4`, 2026-12-10, docs/web-v4-plan.md 3.7)**: 요일 7열 × 시간 격자(지금 선과 해, 주 이동, 빈 곳을 눌러 그 요일과 시각의 새 일정), 주 영역 560 미만은 요일 띠와 하루 목록, 말줄임 이름은 툴팁(U10). 옛 주간과 같은 규칙(서버 표시 날짜, 참여 안 함은 요청할 때만). 계획과 다르게 한 것:
  - **일정 칸**은 시안의 22px 대신 보이는 36, 누르는 영역 44(U5). 가까운 두 일정은 넓으면 반쪽씩 나란히, 아니면 아래로 민다(누르는 영역이 겹치지 않게).
- **웹 v4 V5 그룹과 초대(브랜치 `web-v4`, 2026-12-10, docs/web-v4-plan.md 3.8)**: 그룹 목록과 상세(머리, 더 보기 메뉴의 나가기 3갈래, 탭: 현황, 멤버와 권한, 초대 링크, 알람), 로그인한 뒤의 초대 카드. 로직은 옛 화면과 같은 훅(`groups/useGroup`). 계획과 다르게 한 것:
  - **목록과 상세를 나눴다**(`?g=`가 없으면 목록, 열면 기록이 쌓여 뒤로 가기로 목록).
  - **로그인 전 초대 페이지**(로그인, 가입)는 V7에서 옮긴다.
- **웹 v4 V6 기기와 울림(브랜치 `web-v4`, 2026-12-10, docs/web-v4-plan.md 3.9)**: 한도 고리, `이 브라우저` 묶음(울리기 스위치, 3단계 설정, 시험 울림), 다른 기기 목록(적용 상태, 다시 보내기, 알람 받기, 울림 끄기, 이름, 로그아웃), 울림 화면(하늘, 해, 끄기, N분 뒤 다시 ±, 범위). 로직은 옛 화면과 같은 훅(`devices/useDevices`, `ringing/useRingPanel`, `useRingSetup`, `useRingRound`). 계획과 다르게 한 것:
  - **울림 화면의 `다른 기기` 펼침은 범위 선택**(이 브라우저만, 내 기기 모두): 시제품은 `내 기기 모두 끄기` 단추 하나지만 웹은 다시 울림도 내 기기 모두로 보낼 수 있다.
  - **다른 기기 지우기를 `로그아웃`이라 부른다**(시안 문구, 같은 API).
  - **휴대폰, 태블릿 브라우저는 울림 안내 한 줄도 없다**(계획 5.2).
  - 그룹 5초 보류와 `나만 끄기`는 넣지 않았다(계획대로).
- **웹 v4 V7 로그인(브랜치 `web-v4`, 2026-12-10, docs/web-v4-plan.md 3.10)**: 하늘 위 카드 한 장(Google, 한도 한 줄, 휴대폰 QR, 언어와 테마), 가입 카드, 인앱 브라우저 안내, 로그인 전 초대 카드, 세션 대화상자(다시 로그인, 다른 곳에서 로그아웃됨) B2. 로직은 옛 화면과 같은 훅(`session/useSignIn`, `useQrSignIn`, `useInAppNotice`). 계획과 다르게 한 것:
  - **Google 단추는 지금 웹의 단추와 흐름**(사용자 결정 2026-12-02)에 B2 모양과 Google G 표시. 계획 5.1의 “Google이 그리는 단추 그대로”가 아니다.
  - **QR 코드 숫자는 늘 QR 아래**, 남은 시간은 막대만, 새 QR은 쉬고 있을 때만.
  - **로그인 전 초대 카드에도 QR**을 둔다.
  - 카드 아래에 약관, 처리방침, 지원 링크(가입 카드에는 없음, 같은 탭 이동으로 가입 중 상태를 잃지 않게).

## Larmu rename (2026-10-22, m4-m5-plan P1·P3)

사용자 결정 D1(전체 rename): Android뿐 아니라 shared(모든 하위 모듈)·server의 Kotlin 패키지까지 `dev.letsalarm.*` → `app.larmu.*`.
**바꾸면 데이터·호환이 깨지는 값은 유지**했고, 애매한 것은 유지 쪽으로 판단했다. 계획서 권장(Android만)과 다른 결정이다.

바꾼 것:

- Kotlin 패키지·디렉터리: `dev.letsalarm.android.*` → `app.larmu.*`(`.android` 단계를 없애 Android namespace `app.larmu`와 일치, `R`이 같은 패키지),
  `dev.letsalarm.{shared,storage,server}.*` → `app.larmu.{shared,storage,server}.*`. Android library namespace `app.larmu.shared`·`app.larmu.storage`·
  `app.larmu.shared.conformance`, SQLDelight `packageName` `app.larmu.storage`, 생성 fixture 소스 경로, Gradle `rootProject.name` `larmu`, 웹 패키지 `larmu-web`.
- applicationId `app.larmu`(debug `app.larmu.debug`, M0 스파이크 flavor `app.larmu.schedule(.debug)`). Application 클래스 `LarmuApp`, 테마 `Theme.Larmu.Ringing`,
  울림 `taskAffinity` `app.larmu.ringing`(스파이크·androidx-startup authority는 `${applicationId}` 기반이라 자동).
- 앱 내부 식별자: intent action `app.larmu.action.ALARM_TRIGGER`/`ALARM_ACTION`, PendingIntent data URI `larmu://…`, WorkManager unique work `larmu.reconcile`,
  스레드 `larmu-engine`, wake lock 태그 `larmu:ringing`, 로그 태그 `LarmuEngine`/`LarmuProbe`(probe 스크립트 필터 포함).
  applicationId가 바뀌면 새 앱(새 샌드박스·AlarmManager 등록·알림 채널)이라 기존 예약과 섞이지 않는다.
- 사용자 표시명: `app_name` "Larmu", debug 스파이크 "Larmu Spike", 웹 title·h1 "Larmu", 계정 내보내기 파일명 `larmu-export.json`,
  auth 예시의 `oAuthBrandDisplayName` "Larmu (dev)"(예시만 바꿨다. 실제 Firebase OAuth 브랜드는 다시 배포하지 않아 아직 "Let's alarm (dev)").
- 서버: 메인 클래스 `app.larmu.server.ApplicationKt`(installDist 시작 스크립트 → Docker `ENTRYPOINT /app/bin/server`), 로거 이름, 프로세스 내부 FirebaseApp 이름 `larmu`,
  테스트 system property `larmu.fixtures`/`larmu.runtimeClasspath`/`larmu.installDistLib`.
- 경계 검사 문자열: APK dex `Lapp/larmu/shared/domain/OccurrenceId;` 존재·`Lapp/larmu/shared/conformance/` 부재, `BoundaryTest`의 `app.larmu.storage.*`.
- 스파이크 스크립트(`docs/spikes/scripts/*.py`)의 패키지·컴포넌트·로그 태그.
- 구현 메모: 패키지 첫 단계 `app`이 서버의 `app: App` 변수 등과 겹쳐 완전 한정 이름(`app.larmu.…X`)이 변수 접근으로 해석된다.
  코드 안 완전 한정 이름은 import로 바꿨고, 이름이 겹치는 `shared.domain.AlarmRecord`는 `SharedAlarmRecord` 별칭으로 가져온다. 앞으로도 `app.larmu.` 완전 한정 표기는 쓰지 않는다.

유지한 것(바꾸지 않음)과 근거:

| 값 | 근거 |
|---|---|
| UUIDv5 namespace 입력 `urn:letsalarm:occurrence:v1`·`urn:letsalarm:effect:v1`과 그 상수(`Ids.kt`·`ActionGate.kt`), planAlgorithmVersion | 바꾸면 모든 회차·effect ID가 바뀌어 서버 DB·로컬 원장·멱등 키와 어긋난다 |
| `shared/fixtures/*.json` 기대값, `tools/reference.py` | 변경 0(재생성 결과도 동일). conformance 13 suite 수치가 rename 전과 같다 |
| 서버 DB 스키마·테이블명·Flyway V1/V2 | 구 이름이 들어 있지 않고 파일도 바이트 단위로 같다(체크섬 불변). 로컬 SQLDelight `.sq`·`.sqm`도 같다 |
| 토큰·키 형식, 프로토콜 메시지 `type`·버전 문자열 | 구 이름이 들어 있지 않아 바뀐 것이 없다(서버·구버전 앱 호환) |
| Firebase 프로젝트 ID `letsalarm-dev`(authDomain `letsalarm-dev.firebaseapp.com`), 테스트용 가짜 ID `letsalarm-test`, 프로젝트·Web 앱 표시 이름 | 프로젝트 ID는 바꿀 수 없다. 표시 이름 변경은 요청 범위 밖 |
| Firebase 구 Android 앱 `dev.letsalarm.android`·`.debug` | D4: 실제 로그인(I1) 검증 후 삭제(사용자 확인) |
| oracle-test3 Compose 프로젝트 `letsalarm`, `~/letsalarm`, VM 이미지 태그 `letsalarm-server:<ID>`, 볼륨 `letsalarm_*` | 운영 중인 배포·볼륨·런북과 같아야 한다 |
| 로컬 Compose 프로젝트 `lets-alarm`, 이미지 `lets-alarm-server:local`·`lets-alarm-postgres:local`, PITR 리허설 `letsalarm-pitr` | 로컬 볼륨 이름·AGENTS.md 검증 명령·리허설 스크립트와 묶여 있다(애매 → 유지) |
| 컨테이너 경로 `/var/lib/letsalarm/revocations`, pgBackRest repo 경로 `/letsalarm`, 백업 오류 문구 | 운영 볼륨 마운트·복원 런북(`reapply-revocations`)·백업 연속성. 이미지와 Compose를 동시에 바꿔야 해 이득이 없다 |
| 저장소 밖 `~/.config/letsalarm/`(Firebase 키·설정) | 기존 비밀 보관 위치(로컬·런북) |
| 에뮬레이터 호스트 `~/letsalarm-emu`, 이미지 `letsalarm-emu:api35-google_apis-r09`, 컨테이너 `letsalarm-emu-api*` | 시험 VM(10.0.11.3)에 이미 만들어진 자원 |
| 로컬 DB `ledger.db`, DE `engine-direct-boot.json`, 알림 채널 `alarm_ringing_v1`·`alarm_limited_v1` | 구 이름이 없어 그대로. applicationId 변경으로 새 샌드박스가 되므로 구 패키지 개발 설치의 데이터는 옮기지 않는다(버려도 됨, 구 앱은 기기에서 따로 지울 수 있다) |
| `design/` 시안(문구·localStorage 키 `letsalarm-final-v3` 등) | 구현 기준 보관본이며 제품 코드가 아니다. 키를 바꾸면 저장된 시연 상태만 초기화된다 |
| 문서 이력: `docs/m0~m3-*`, `docs/m2-plan.md`, `docs/spikes/m0-*.md`, `docs/spikes/evidence/`, PRD-SRS 개정5 제목, deploy/README의 과거 release 기록 | 당시 사실의 기록 |

검증(로컬, 2026-10-22): rename 전 저장소 백업 `~/backups/alarm-pre-rename-20261022T154754.tgz`(600). 결과는 [m4-m5-plan P1·P3](m4-m5-plan.md) 상태 칸에 적었다.
서버 메인 클래스명이 바뀌었으므로 oracle-test3는 다음 배포 때 새 이미지가 필요하다(이번에는 배포하지 않음, deploy/README).

## M1 shared 도메인 + 공통 fixture

계획·근거는 [docs/m1-plan.md](m1-plan.md), 검증 기록은 [docs/m1-verification.md](m1-verification.md).

- `shared` domain(UI/OS 비의존): 정의/스케줄 버전 타임라인·고정 IANA 계획(`OccurrencePlanner`, `WallTime`)·UUIDv5 회차 ID
  (`OccurrenceId`, 순수 Kotlin SHA-1)·대사(`Reconciler`, M0 `RecoveryPolicy`/`RingingContract` 재사용)·멤버 reducer(`MemberReducer`)·
  동의/fan-out(`Consent.kt`, `FanOutPlanner`)·MemberActionGate(`ServerMemberReducer`)·revision/epoch/멱등(`Revision.kt`).
- `shared` protocol: PRD 7.3 봉투/본문 DTO(kotlinx.serialization, decimal-string), FCM data 3,500B 판정과
  `SYNC_FETCH_HINT` 강등, 클라이언트 수신 디코드(`decodeForClient`/`decodeFcmForClient`)와 봉투 검증.
- `shared/conformance`(테스트 전용 모듈): fixture 판정 러너 1벌. `:shared` commonTest(JVM·Android unit)와 `:server` test만 의존하고
  앱 APK·서버 런타임에는 들어가지 않는다(`checkDebugApkBoundary` dex 스캔, BoundaryTest의 서버 runtime classpath 검사).
- `shared/storage`: SQLDelight v2 원장(정의·버전·회차 desired/applied·멤버 상태·journal·effect 적용·outbox·동의·cursor·session,
  계정 namespace 격리)과 `LocalLedger`. v1(M0 `reservation_ledger`)→v2 마이그레이션은 새 스키마와 구조 동일성을 테스트한다.
- 회차 ID: `uuid5(c55fd2f2-1569-5362-b84e-8ace7f38f41b, "<alarmId 소문자>|<scheduleVersion 십진>|<plannedAt UTC YYYY-MM-DDTHH:MM:SSZ>")`,
  namespace = `uuid5(NAMESPACE_URL, "urn:letsalarm:occurrence:v1")`, planAlgorithmVersion=1. 규칙 변경은 새 버전/namespace.
- fixture 기대값: 시간/ID/wire는 Python 표준 라이브러리 참조 구현(`shared/fixtures/tools/reference.py`)으로 생성, reducer/동의/gate/대사는 PRD 규칙 손계산.

M1에서 문서와 다르게(또는 문서가 정하지 않아) 정한 것:

- UUIDv5용 SHA-1은 외부 KMP 라이브러리 대신 common 순수 Kotlin 구현(의존성 추가 없음). 근거: FIPS 벡터·JDK `MessageDigest` 교차 검사·Python uuid 기대값.
- `enabled` 토글도 scheduleVersion을 올린다(재활성화 시 취소된 회차 ID 재생성 금지를 지키기 위해). 제목만 바꾸면 버전 유지.
- `effectiveAt`은 배타적: 버전 k는 `effectiveAt_k < plannedAt ≤ effectiveAt_(k+1)`을 소유. 로컬 시계가 뒤로 가도 effectiveAt은 직전+1ms로 단조 증가.
- 하루 전체가 건너뛰어진 경우(Pacific/Apia 2011-12-30) 같은 instant는 1회차, 실제 존재하는 뒤 날짜로 표기.
- 같은 알람의 새 버전 회차가 이미 시작/응답한 이전 버전 회차와 같은 instant면 취소(`DUPLICATE_INSTANT`, 이중 울림 방지).
- 스누즈 종료 시각은 회차 만료(plannedAt+60분) 이전이어야 한다. 울림 주기는 `min(시작+10분, 만료)`에 끝난다.
- 자동 종료(10분)와 지연 창 경과는 기기별 MISSED(미응답)이며 전파하지 않는다. 다른 본인 기기의 해제(DISMISSED)가 이를 덮고,
  다른 본인 기기의 이후 스누즈는 이 기기를 다시 울린다. 스누즈를 지난 뒤에 알게 되면 울리지 않는다.
- GROUP fan-out은 시작된 회차(plannedAt 이후)만, 수신 거절 사유는 대상별 skip. 발신자는 집계만 본다. 원격 effect의 actor ID는 발신자 공개 ON일 때만 수신 payload에 싣는다.
- 오프라인 본인 행동 기록 창 30일·클라이언트 시계 앞섬 허용 5분은 M1 가정(PRD 7.2의 30일 기록과 범위 검사를 구체화).
- 서버 409(동시 스누즈)는 확정 상태가 앞으로의 결정을 이기되 이미 실행한 로컬 정지는 되돌리지 않는다. 로컬 총 스누즈 수는 보수적으로(최대값) 센다.
- FCM 크기는 data 맵을 JSON 객체로 최종 직렬화한 UTF-8 바이트(escape 포함)로 잰다. decimal-string은 음수·선행 0·지수 표기를 거부한다.
- conformance 러너는 테스트 전용 모듈 `:shared:conformance`에 둔다(`:shared`의 commonTest가 이 모듈에, 이 모듈이 `:shared` main에 의존하는
  프로젝트 간 순환이지만 태스크 그래프는 비순환). 이를 위해 `Sha1`을 public으로 열었다(이름 기반 ID 전용, 보안 용도 아님).
- 계획 범위 상한: `plan` 창 ≤366일, `next` 개수 ≤100. 넘으면 예외이며 조용히 자르지 않는다(이전 400일 고정 상한은 100개 요청을 약 57개로 잘랐다).

프로토콜 호환 규칙(PRD 10절 90일 호환, M1 리뷰 반영):

- 클라이언트는 서버 메시지(FCM data·sync·SSE·snapshot)를 `ProtocolJson.tolerant`(미지 키 무시)로 읽는다. 서버는 클라이언트 요청을
  `ProtocolJson.strict`(미지 키 거부)로 읽어 `targetUserIds` 같은 필드 밀수를 막는다. 인코딩은 둘이 같다.
- 같은 schemaVersion 안에서 허용되는 변경: 기본값/nullable인 선택 필드 추가뿐. 필드 삭제·이름/타입/의미 변경, enum 값·메시지 타입 추가는
  파괴적 변경이므로 schemaVersion을 올린다. 구버전 앱은 더 높은 schemaVersion을 `UNSUPPORTED`로 ACK하고 기존 예약을 유지한 채 REST로 복구한다.
- 같은 schemaVersion인데 해석할 수 없는 메시지(미지 타입 등)는 서버 계약 위반으로 `FAILED` ACK. 서버는 구버전 설치(planAlgorithmVersion/
  engineCapabilities 보고 기준)에 90일간 이전 스키마를 보낸다(M3). 새 요청 필드는 서버를 먼저 배포한 뒤 클라이언트가 보낸다.
- decimal-string 범위 초과(19자리 > Long.MAX)·형식 오류는 `SerializationException`(400)으로 처리한다.
- **REST 응답 enum 확장(P9 리뷰, M4 이관)**: REST 응답에는 schemaVersion이 없다. 객체 필드 추가는 호환된다(Kotlin tolerant·웹 zod 모두 모르는 필드를 버리고, 웹 계약 테스트에서만 실패해 스키마 갱신을 알린다).
  **enum 값 추가는 호환되지 않는다**: 지금 클라이언트는 모르는 enum 값이 든 응답 전체를 읽지 못한다(Kotlin tolerant 디코딩도 실패, 웹 `z.enum`도 실패 → `UNREADABLE_ANSWER`·BACKOFF 반복).
  그래서 응답 enum 값은 그 값을 아는 클라이언트가 배포된 뒤에만 보내거나 새 필드로 낸다. 모르는 값을 UNKNOWN으로 받게 바꾸는 것(Kotlin `coerceInputValues`+UNKNOWN 항목, zod `.catch`)은 M4에서 정한다([m4-m5-plan](m4-m5-plan.md)).
- 로컬 원장 시각은 epoch ms 정수(정렬/인덱스), SQL은 Android API29 SQLite 3.22 범위(UPSERT 절 미사용). M0 `reservation_ledger` 행은 출시 전 스파이크 데이터라 마이그레이션에서 버린다.


## M2 Android 알람 엔진

계획·진행은 [docs/m2-plan.md](m2-plan.md), 검증 기록은 [docs/m2-verification.md](m2-verification.md).

- `androidApp/engine`: `EngineCore`(순수 Kotlin, 포트만 의존) + Android 어댑터. 계획·지연/누락/만료·울림/스누즈/해제 판정은 전부 shared
  (`LocalLedger.reconcileAlarm` → `Reconciler`, `MemberReducer`, `EffectGuard`)가 하고 Android는 OS 부작용 순서만 정한다.
  - 예약: `AndroidAlarmPort` — `setAlarmClock` 우선, 정확 권한 없음/예약 중 `SecurityException`이면 `setAndAllowWhileIdle`(기록 `ALLOW_WHILE_IDLE`).
    회차 ID data URI+고정 requestCode의 immutable PendingIntent 1개, 같은 회차 재등록은 교체(복구 이벤트마다 전체 재등록, OS 목록 조회 없음).
  - 트리거: `AlarmReceiver`(goAsync, 단일 엔진 스레드) → 원장 재대사로 판정(LATE_RING=새 울림 주기, RESUME_RING=기존 주기 재개, 그 외 STALE)·다음 2회차 보충 →
    `RingStarted` 기록 → `AlarmRingingService`(정확 권한 有) 또는 FGS 없는 제한 알림(無).
  - 울림: 단일 `AlarmRingingService`(`RingingPolicy` 타입), 진동 즉시·반복 waveform, 오디오 포커스 100ms×30 재시도, 회차별 deadline(10분 또는 만료),
    해제/스누즈/timeout 시 소리·진동·포커스·wake lock 일괄 해제, 진동 전용 모드는 오디오 없음. `AlarmActivity`(독립 task·showWhenLocked/turnScreenOn·
    finishAndRemoveTask, Back 무시)와 FSI, 앱 활성 시 내부 전환(`ForegroundTracker`).
  - 복구: `RecoveryReceiver`(BOOT/LOCKED_BOOT/USER_UNLOCKED/MY_PACKAGE_REPLACED/TIME_SET/TIMEZONE_CHANGED/정확 권한 변경)·MainActivity foreground·
    `ReconcileWorker`(WorkManager 고유 15분). 복구 경로는 예약만 하고(지연/재개는 즉시 트리거) FGS는 알람 트리거에서만 시작.
  - CE/DE: CE는 SQLDelight `ledger.db`(잠금 해제 후에만 연다). DE는 `engine-direct-boot.json`(AtomicFile fsync) — 회차별 compact 상태·모드·스누즈 분,
    명시 취소 표식, 본인 실행 이벤트 journal. 본인 이벤트는 `DE journal → CE 반영 → DE 재투영` 순서(write-ahead), 잠금 중에는 DE만으로
    `Reconciler.reconcilePinned` 판정 후 USER_UNLOCKED/BOOT_COMPLETED에서 CE로 멱등 병합.
  - 로컬 행동: `localAction` → shared reducer 사전 판정 → journal+outbox(`OccurrenceActionRequest`, actionId=멱등 키) 한 트랜잭션 → 울림 정지.
    서버 전송은 M3(`OutboxUploader` seam만, 행은 PENDING 유지). 수신 effect는 `applyRemoteEffect`가 로컬 현재 동의로 `EffectGuard` 적용(전송 경로 M3).
- shared 추가: `CompactOccurrence`(DE 사본↔`MemberOccurrence` 시드, 판정 아님), `Reconciler.reconcilePinned`, reconcile fixture `pinned` 2개 시나리오.
- storage v3(`2.sqm`): `device_alarm_setting`(기기별 소리/진동·수신 스위치), `os_reservation`(EXACT/INEXACT 기록). reconcile 입력 축소 쿼리, 수신 OFF 시 release.
- debug 전용 `EngineProbeReceiver`(exported, release 미포함)로 스크립트 시험: `docs/spikes/scripts/m2_probe.py`, 에뮬레이터 1회 실행 `m2_emulator_run.sh`.
- 고정 버전: SQLDelight android-driver 2.1.0(P11에서 2.3.2), WorkManager 2.10.5, Robolectric 4.16.1, androidx.test core/runner 1.7.0·ext.junit 1.3.0, JUnit 4.13.2.

M2에서 문서와 다르게(또는 문서가 정하지 않아) 정한 것:

- DE 최소 저장(§6.3.7 "시각/회차ID/모드/명시 취소")에 **울림/스누즈 phase·스누즈 횟수·cycleId·본인 실행 journal**을 더했다. 잠금 중 재부팅된 울림 재개,
  스누즈 재예약·3회 상한, 해제 후 재부팅 시 재울림 0을 CE 없이 shared 판정으로 지키기 위해서다. 제목·계정·토큰·동의는 넣지 않는다.
- 잠금 해제 전 본인 행동은 범위를 SELF로 기록한다(그룹 범위는 CE의 동의 사본이 필요, §6.3.7 "group 제어 보류").
- 스누즈 카운트다운(§6.3.9): **리뷰 반영으로 "monotonic 미구현" 결정을 철회하고 구현**했다. 본인 스누즈 때 `elapsedRealtime`+BOOT_COUNT를
  DE에 기록하고, 같은 부팅이면 shared `Reconciler`에 `MonotonicSnooze`(현재 벽시계로 환산한 만료)를 넘겨 TIME_SET 때 OS 예약을 다시 계산한다.
  재부팅·다른 스누즈·2초 미만 차이(벽시계/monotonic 읽기 지터)는 UTC `snoozeUntil`을 쓴다. 다른 기기/원격 스누즈는 UTC.
- 오디오 포커스를 3초(100ms×30) 안에 못 받으면 `AUDIO_FOCUS_DENIED`로 기록하고 **포커스 없이 재생**한다(포커스는 협조 규칙, 알람을 무음으로 두지 않음).
  단 **통화 중(`MODE_IN_CALL`/`MODE_IN_COMMUNICATION`)에는 포커스 요청·강제 재생을 하지 않고 진동만** 하다가 통화가 끝나면 소리를 시작하며,
  재생 중 통화가 시작되면 일시정지 후 재개한다(`AudioPolicy`, 리뷰 6).
  소리는 알람마다 고른 소리(아래 "알람음")이고, 합성 톤 `alarm_tone.wav`는 지웠다(2026-12-02).
- 제한 모드(정확 권한 없음)의 알림 채널은 1회성 알람 소리+진동을 낸다(FGS·루프 없음, 10분 `setTimeoutAfter`). 2026-12-02부터 채널이 울림 방식을 따른다(소리만·진동만 채널, 위 울림 방식 항목).
- **알람음(2026-12-01 사용자 결정, [docs/sound-plan.md](sound-plan.md))**: CC0 녹음 7개(풍경이 기본이자 대체음)와 Android '휴대폰 기본 알람음'
  (`system_default`), Android '휴대폰 소리 고르기'(그 기기의 그 알람만, URI). 소리는 **사람×알람 `Participation.sound`**(스누즈 분과 같은 자리,
  PRD 개정 11 승인 2026-12-02)다. 그룹 알람은 멤버마다 자기 소리, 소리만 바꿔도 그룹 정의 revision과 409가 생기지 않는다. 그룹 참여 요청과
  로그인 때 가져오기(`ImportAlarm.snoozeMinutes/sound`)도 고른 값을 싣는다. 가져온 뒤 그 사이 바꾼 값은 참여 설정 쓰기로 다시 보낸다(전에는
  로그인 전에 고른 스누즈 분이 서버 기본값으로 덮였다).
  서버 Flyway V12(V9 QR·V11 설치 키가 먼저 운영에 나가므로 V10은 비움), 원장 v14(`consent_state.sound`, `device_alarm_setting.sound_uri/title/missing`), `ParticipationUpdate.sound`는
  생략하면 유지(옛 클라이언트), 모르는 id는 보존하고 울릴 때만 대체음. 울림 순서는 `SoundSource.chain`(기기 소리 → 대체음 → 시스템, 또는
  고른 소리 → 시스템 → 대체음), 점점 커짐은 소리마다 고정값(`AlarmSound.ramp`, 250 ms마다 플레이어 음량, 시스템 음량은 그대로). 잠금 해제 전
  (Direct Boot)에는 기기 소리를 열지 않고 대체음, DE 사본에는 URI 없이 표시만. 제한 모드 알림 채널 소리는 알람별로 바뀌지 않는다(채널 고정).
  자산은 `ui-contract/sound/`(WAV와 OGG Vorbis, `tools/sound/prep.py`, 손실 확인은 design/sound/README), Android는 빌드가 OGG를 `res/raw`로
  복사, 웹은 Vite 자산(재생 가능하면 OGG, 아니면 WAV), 데스크톱은 WAV.
  출처는 설정 > 정보 > 오픈소스 라이선스(AboutLibraries 내보내기 + `AlarmSound.credit`).
- 트리거 처리 중 엔진 예외 시 **fail-open**: 1회 울리고(`RING_FAIL_OPEN`), 다음 대사가 실제 결과를 기록한다. 울림 방식은 DE 사본에 그 회차가 있으면 그 값(진동만은 진동만, 2026-12-02), 없으면 소리+진동.
- 프로세스가 울림 중 죽으면 `START_STICKY` 재시작 또는 다음 대사(앱 foreground/주기 작업)가 RESUME 즉시 트리거를 걸어 같은 cycle·같은 deadline으로 재개한다.
  null intent 재시작은 대사만 요청하고 `START_NOT_STICKY`로 끝낸다(복원할 상태가 새 프로세스에 없음, 리뷰 4). STICKY는 울림이 활성인 동안만.
- `startForegroundService` 뒤에는 정책 타입이 없어도(정확 권한이 트리거와 시작 사이에 회수됨) **반드시 `startForeground`를 호출**한다.
  `startForeground` 없이 멈추면 `ForegroundServiceDidNotStartInTimeException`으로 앱이 죽는다(AOSP API29~35 `bringDownServiceLocked`, redroid API35에서
  재현). `startForeground`는 정책 검사 전에 그 의무를 해제하므로 거부 예외(SecurityException 등) 뒤 stopSelf는 안전하다 → 제한 알림·진단 기록(리뷰 5).
- 앱 시작 대사는 MainActivity foreground에서만(수신기 때문에 뜬 프로세스마다 하지 않음). WorkManager는 on-demand 초기화(startup provider 제거, CE 해제 후만 사용).
- reconcile 입력은 열린 행+최근 2일 행만(`selectOccurrencesForReconcile`): 오래된 종료 행은 계획 후보가 될 수 없어 기록으로만 남긴다(기록 정리/보존은 M4/M3).
- 수신 불가(그룹 미참여·기기 수신 OFF) 알람의 회차는 **member_state가 전혀 없는 ARMED 행만** release(삭제)해 재참여 시 같은 회차 ID로
  다시 무장한다(그 ID에 관한 울림·스누즈 횟수·응답·journal·effect가 하나도 없을 때만 재사용이 안전). 그 밖의 행은 tombstone.
  **기기 수신 스위치 OFF는 본인 로컬 opt-out**이라 현재 울림/스누즈도 닫는다(`LOCAL_OPT_OUT` tombstone, 해제로 위장하지 않고 스누즈 횟수 등 member 상태 보존),
  다시 켜도 그 회차는 울리지 않는다(리뷰 1). 서버발 미참여/철회의 현재 울림 처리는 M3(검증 후 취소).
- DE journal 중 원장에 아직 회차가 없는 항목은 지우지 않고 다음 원장 갱신 뒤 다시 병합한다. 회차 만료+오프라인 기록 창(30일)을 넘으면
  `DE_JOURNAL_EXPIRED`로 기록하고 버린다(리뷰 2). 같은 대사에서 늦게 병합되면 해당 알람을 다시 판정한다.
- shared 계측 테스트 APK는 `testOptions.targetSdk=35`(API35 이미지의 Play Protect가 targetSdk 29 APK 설치를 막음).
- M0 debug 스파이크(`src/debug/.../spike`)는 M0 재현용으로 남겼다(별도 컴포넌트·채널, 엔진과 무관).

M2 검증 요약([docs/m2-verification.md](m2-verification.md)): 단위 shared 21/20·storage 12·androidApp 36·server 7, 단말 계측(공통 fixture 20+엔진 2)을
redroid API35와 공식 에뮬레이터 API29/31/32/33/34/35에서 통과. Direct Boot(재부팅→첫 해제 전 울림→UI 해제/스누즈→해제 후 병합)는 에뮬레이터 6개 API 통과.
리뷰(Gemini) 반영 후 단위 shared 21/20·storage 13·androidApp 47·server 7, redroid·에뮬레이터 API35 회귀 통과(m2-verification "리뷰 반영").
**실제 소리/진동 출력·OEM·실기기는 미검증이며 M2 해당 완료 조건은 아직 충족되지 않았다.** 볼륨 키 스누즈/해제는 M4로 이연.


## M3 서버 API/동기화/전달/백업

계획·API↔PRD 7.2 매핑·스키마·인가 매트릭스·워커 설계는 [docs/m3-plan.md](m3-plan.md), 검증 기록은 [docs/m3-verification.md](m3-verification.md).
배포·PITR·복구 런북은 [deploy/README.md](../deploy/README.md). oracle-test3에는 2026-10-18 재배포했다(release `20261018T084254Z`, Flyway V2, disabled fail-closed; [m3-verification 7절](m3-verification.md)).
  같은 날 16:04 UTC에 jackson2를 고친 release `20261018T160217Z`로 **Firebase 모드(`auth=FIREBASE, push=FCM`)로 전환**했다(스키마 변경 없음, [9절](m3-verification.md)).
  리뷰 반영(공개키 조회 실패 503) release `20261018T220405Z`를 22:06 UTC에 같은 방식으로 재배포했다([10절](m3-verification.md)).
  ID token 401/503 재분류와 보강 테스트를 담은 현재 release `20261018T223644Z`는 22:38 UTC에 배포했다([11·12절](m3-verification.md)).

- server `service/`: Accounts(enroll Google 전용(연령 확인 없음, 개정 9)·기기 로그인/플랜 한도(무료 3대, 개정 8 — 이전 5대)·세션 epoch·웹 쿠키/CSRF·재인증), Groups(초대 HMAC·역할/승계·탈퇴 epoch·공유),
  Alarms(CAS·버전·import·참여/동의·철회·바인딩·projection), Actions(`ServerMemberReducer`+`FanOutPlanner`를 잠금 순서 고정 트랜잭션으로 감쌈),
  Sync(로그/필터/snapshot), Rights(열람·export·삭제·철회 원장·재적용), Events(수신자 본인 payload·outbox enqueue). 판정은 모두 shared 호출.
- 워커: 전용 LISTEN 연결, NOTIFY 즉시 + 20초 백업 폴링, `FOR UPDATE SKIP LOCKED` batch50·lease 30초 commit 후 전송(병렬 4), lease owner 조건부 완료,
  전송 직전 재인가(세션/멤버십/동의 epoch·TTL), 지수 backoff+jitter, UNREGISTERED 토큰 제거, 3,500B 초과 `SYNC_FETCH_HINT`.
- 인증/전송 seam: `IdTokenVerifier`(firebase/dev-insecure/disabled), `AuthAdmin`, `PushSender`(fcm/log/disabled). 테스트는 가짜 구현, 운영 기본은 disabled.
- 백업: pgBackRest(PITR) 이미지·sidecar(healthcheck)·설정, 로컬 복원 리허설 스크립트, 외부 철회 원장 JSONL sink + `reapply-revocations`.
  **현재 oracle-test3 운영 백업은 일일 pg_dump뿐이라 RPO ≤5분(NFR-005)을 충족하지 못한다**(PITR은 OCI 자격증명 후 전환, compose.oracle.yaml 주석).
- Android: outbox 전송은 `sync/LedgerOutboxStore` + `:shared:client` `OutboxSender`(kind→API 경로·응답 판정, P9), FCM data→shared 디코드/검증→엔진은 `sync/ServerContract.kt`(`PushMessageAdapter`).
  HTTP 전송·FCM 서비스·로그인은 M4.
  - **울림 행동 즉시 전송(2026-12-02 실기기)**: 울림 화면·볼륨 키·알림 버튼의 해제/스누즈는 기록 직후 보낸다(`net/ActionSend.kt`) — 이 프로세스에서 바로 한 번,
    그리고 네트워크 조건 WorkManager(`ActionSendWorker`, Android 12+ expedited, 그 아래는 일반 작업이라 FGS 없음)가 열린 ACTION 행이 남는 동안 그 행의 backoff에 맞춰
    다시(한 실행 90초 안에서 20초 이내면 기다려 보내고, 아니면 WorkManager backoff 30초부터, 최대 10회). 첫 잠금 해제 전 행동은 USER_UNLOCKED 병합 뒤 같은 길로.
    이전에는 앱이 앞으로 오거나 FCM 콜백이 올 때만 보내서 잠금 화면 해제가 46초 늦게 갔고 같은 계정의 다른 기기가 계속 울렸다.
    서버는 행동 커밋 시 내 다른 Android 기기에 푸시를 넣는다: 최근 RINGING 실행 보고가 있는 기기에 HIGH STOP, 없으면 NORMAL MEMBER_STATE_CHANGED(`OwnDevicesStopTest`).
    Android는 아직 실행 보고(PRD 7.3: 시작·상태 변경·울리는 동안 20초)를 보내지 않아 지금은 항상 NORMAL 쪽이다(보고 과제).
  - **울림 실행 보고(ringing-report, 2026-12-02, PRD 7.3)**: 울림 FGS가 계정 알람 회차를 울리는 동안 `net/RingReports.kt`(`RingReporter`)가
    `POST /sync/acks` `executions`를 보낸다. 시작 즉시 RINGING, 울리는 동안 20초마다(shared `ExecutionReporting.HEARTBEAT`) 같은 RINGING을 다시 보내고,
    끝나면 STOPPED(해제·닫힘)/SNOOZED/TIMED_OUT을 보낸다. 서버의 30초 신선도 덕분에 다른 기기·그룹의 해제·스누즈가 이 폰에 HIGH STOP/SNOOZE로 오고,
    그룹 원격 스누즈의 ‘울림 증거’가 생긴다(서버 경로는 `RingingReportTest`).
    - RINGING은 바로 보내고 저장하지 않는다. 늦게 도착하면 울리지 않는 폰을 울린다고 말하게 되기 때문이다. 실패한 박동은 다음 박동이 대신한다.
      종료 보고는 계정 outbox(ACK 행)에 넣고 바로 한 번 보낸다. 오프라인이면 네트워크 조건 일반 작업(`ActionSendWorker.enqueueReport`,
      고유 `larmu.report-send`·KEEP·expedited 아님)이 연결되면 한 번 보낸다. 시간 초과·다른 곳의 정지는 본인 행동이 없어 행동 전송 작업이 따로 생기지 않기 때문이다.
      늦게 가도 `executionSeq`(벽시계 ms, 프로세스 안에서 단조 증가)가 더 크므로 그 뒤에 도착한 이전 박동이 덮지 못한다(서버는 낮은 seq를 버린다).
      박동과 종료의 seq 발급·‘보고함’ 기록·현재 울림 확인은 한 락 안에서 원자적으로 한다(리뷰 반영).
    - 박동은 서비스가 그 회차를 실제로 울리는 동안만 돈다(`RingingRegistry`의 FGS 울림, 서비스 종료 시 `dropAll`). WorkManager를 쓰지 않고 자체 wake lock도 없다.
      울림 서비스의 wake lock(최대 10분) 안에서 끝나며, 한 울림에 요청은 최대 약 30회다.
    - 로컬 알람(1분 시험 포함)과 첫 잠금 해제 전(Direct Boot, 세션이 없음)에는 보고하지 않는다. 잠금 해제 뒤에도 울리고 있으면 다음 박동부터 보고한다.
      제한 모드(정확 알람 권한 없음, FGS 없음)는 PRD대로 ‘활성 FGS’가 아니라서 보고하지 않는다.
    - 시계를 뒤로 돌린 뒤 새 프로세스에서 재개된 울림의 박동은 이전 seq보다 작아 서버가 버린다. 이때는 증거가 30초 뒤 만료되어 NORMAL로 돌아갈 뿐이다(보수적).
  - **그룹 5초 보류 정확도(개정 10 보완)**: 서버가 그룹 회차의 RINGING 보고 응답(`AckBatchResult.reach`)에 회차별
    `{occurrenceId, dismiss, snooze}` boolean을 싣는다. 값은 ‘이 멤버의 그룹 행동이 지금 다른 누군가에게 닿을 수 있는가’다(shared `FanOutPlanner.reaches`:
    fan-out과 같은 기준에서 시점 무관 조건만 본다. 발신자 본인의 참여·동의·GROUP 범위, 다른 멤버의 현재 멤버십·참여 epoch·그 행동 동의·이미 해제 아님).
    울림 화면은 신선한(45초 이내) 답이 ‘아무도 없음’이면 그 행동을 보류 없이 SELF로 즉시 보낸다(`GroupReach.scope`, 엔진 `localAction(selfOnly)`).
    기기는 마지막 답만 두고 박동이 응답 없이 끝나면(15초) 바로 지운다. 45초는 박동이 실패 없이 멈춘 경우의 상한이다. 화면은 표시·토스트·탭 전송을 한 판정으로 하고,
    가장 오래된 답이 45초를 넘는 순간 다시 판정한다.
    서버는 회차 개방 창(계획 시각−5분~만료) 밖, 현재 멤버십과 다른 참여 epoch, 사용자당 분당 20회(`REACH_PER_MINUTE`) 초과면 답하지 않는다.
    계획 시각−5분 전의 실행 보고는 아예 받지 않는다(리뷰 반영: 미래·지난 회차로 상대 동의를 상시 떠보는 것을 막음).
    답이 없거나 오래됐거나(오프라인·Direct Boot·구버전 서버) 박동이 실패하면 지금처럼 보류한다. 울림 화면의 볼륨 키도 같은 길이다. 알림 버튼은 바뀌지 않는다(원래 보류 없이 설정 범위로 즉시 전송).
    - **오케스트레이터 지시와 다른 결정**: 지시는 ring-plan/동기화 정보로 주라고 했지만 실행 보고 응답에 실었다. ring-plan은 웹 전용이고 웹은 GROUP 행동을 못 한다.
      동기화(상태 이벤트)로 주려면 다른 멤버의 동의·참여·탈퇴마다 모든 참여자에게 새 이벤트를 fan-out하고 로컬 원장 스키마를 바꿔야 한다. 그러면서도 FCM 지연 동안
      ‘아무도 없음’이 낡을 수 있다. 보고 응답은 울리는 동안 20초마다 새로 계산되고 DB·저장소 마이그레이션이 없으며 메모리에만 둔다(`GroupReaches`).
    - 개인정보: 사람·수·동의 여부를 개별로 주지 않고 boolean 둘만 준다. 그 행동을 보낼 자격이 없는 발신자(동의 끔·SELF 범위·미참여)는 항상 false 또는 응답 없음이라
      남의 동의를 떠볼 수 없다. 2인 그룹에서는 true가 곧 ‘상대가 동의함’을 뜻하지만, 행동 뒤 응답(`FanOutSummary.targeted`)도 이미 같은 수준을 알려 준다.
    - **배포 순서**: 서버 먼저(응답 필드 추가만, DB 변경 없음). 이전 앱은 `executions`를 보내지 않으니 응답에 `reach`가 생기지 않는다.
      새 앱이 이전 서버를 만나면 `reach`가 없으므로 보류를 유지하고, 실행 보고는 이전 서버도 이미 받는다.
- Firebase 개발 프로젝트 `letsalarm-dev`(Android `app.larmu`·`app.larmu.debug`(debug SHA-1·SHA-256, 2026-10-22 등록), 구 `dev.letsalarm.android`·`.debug`는 D4에 따라 유지, Web 앱). 설정 파일은 `~/.config/letsalarm/firebase/`(600)와
  gitignore된 `androidApp/src/debug/google-services.json`. Google 로그인 공급자는 2026-10-19 CLI(`firebase deploy --only auth`)로 활성화했고 FCM API(`fcm.googleapis.com`)는
  켜져 있다. 설정 파일을 다시 받아 `oauth_client`가 생겼다(m3-verification 4.1). 서비스 계정 키는 확보했다(로컬 `~/.config/letsalarm/firebase-admin-letsalarm-dev.json`, VM `~/letsalarm/firebase.env`, 둘 다 600).
  운영 Firebase 모드 첫 시도(2026-10-18 15:32 UTC)는 `google-http-client-jackson2` 누락으로 실패해 롤백했다(8절). 의존성과 회귀 테스트를 추가한 뒤 16:04 UTC에 전환했다(9절).
  가짜·만료·위조 토큰 로그인은 503 대신 401이다. 실제 Google 로그인 token과 실제 FCM 전송은 앱 로그인/기기 등록(M4) 이후에 검증한다.
  지원 이메일이 들어가는 auth용 `firebase.json`은 저장소에 두지 않는다. 예시는 플레이스홀더를 넣은 `deploy/firebase/firebase.auth.example.json`이고, 절차는 deploy/README에 있다.

M3에서 문서와 다르게(또는 문서가 정하지 않아) 정한 것:

- API DTO 계약을 shared `protocol/Api.kt`에 추가했다(로직 없음, 서버 strict/클라이언트 tolerant). 기존 M1 메시지·`AckRequest`는 바꾸지 않았다.
- `POST /devices`는 Firebase ID token으로 하는 **설치 로그인**(기기 등록/재사용+새 세션·sessionEpoch++)이다. 경로 추가: `POST /sessions/web`,
  `GET /sessions/csrf`, `POST /sessions/reauth`, `POST /invites/preview`(토큰은 본문으로만), `GET /account/profile`, `GET /devices|/groups|/groups/{id}|/alarms|/alarms/{id}`,
  `PATCH /groups/{id}/members/me`(승계 동의), `GET /api/health/ready`.
- `GET /account/deletion`은 **`GET /account/deletion/{jobId}` + `X-Deletion-Token`**(삭제 요청 시 1회 발급)으로 바꿨다. 삭제 요청 즉시 세션이 철회돼
  세션 기반 조회가 불가능하기 때문이다.
- Idempotency-Key 예외: 토큰을 발급하는 `POST /devices`·`/sessions/web`·`/sessions/reauth`(토큰을 receipt에 저장하지 않음), subject 기준 자연 멱등
  `POST /account/enroll`, eventId 기준 자연 멱등 `POST /sync/acks`. receipt는 **성공 응답만** 저장한다(실패는 롤백되어 재시도 시 재평가).
- 실행 보고는 `AckBatch.executions[]`(`ExecutionReport`: occurrenceId와 alarmId/scheduleVersion/plannedAt; 서버가 shared 계획으로 ID를 검증, reportedAt=서버 시각).
- 회차 행동은 occurrenceId만 받으므로 서버가 접근 가능한 알람을 clientActionAt 주변에서 shared `OccurrencePlanner`로 다시 계획해 ID를 찾고
  `occurrences`에 upsert한다(요청 필드 추가 없음, 위조 ID 404).
- 본인 행동 전파: 다른 본인 기기에 `STOP/SNOOZE_OCCURRENCE(source=SELF)`(그 회차가 울리는 기기만 HIGH)와 `MEMBER_STATE_CHANGED`(나머지 NORMAL) 두 이벤트를
  기록하고, 행동한 기기에는 push하지 않는다(동기 응답으로 확정).
- 멤버십 epoch는 탈퇴 시 +1, 재가입 시 다시 +1. 탈퇴 통지(`PARTICIPATION_CHANGED`, 철회된 effect)는 **직전 epoch**를 실어(closesMembership) 기기가 수락하며,
  이전 기간의 나머지 이벤트는 sync/SSE/워커 모두에서 제외된다.
- 그룹 알람 작성자도 자동 참여하지 않는다(모두 기본 OFF). 개인 알람은 소유자 참여가 고정(opt-out 422)이고 SELF 전용.
- 웹 세션은 WEB 기기 행(alarmEnabled=false)+HttpOnly/SameSite=Strict 쿠키, CSRF는 `X-CSRF-Token`=HMAC(sessionId)+Origin allowlist.
  요청이 `X-Expected-User`(userId)를 담으면 세션 계정과 비교해 다르면 CSRF 검사 전에 409 `ACCOUNT_MISMATCH`(web-fixes Codex H1, 웹 실행 취소).
  Tailscale/로컬 HTTP에서는 `WEB_COOKIE_SECURE=false`(공인 TLS 도입 시 `__Host-` Secure 쿠키).
- 재인증: 권리 API는 Google 로그인 시각(`auth_time`)으로부터 10분 이내만 허용(토큰 갱신으로 연장 불가, iat 미사용).
- 웹 쿠키 세션 생성·쿠키 기반 쓰기는 Origin 필수(allowlist). 레이트리밋 IP는 Caddy가 덮어쓴 `X-Forwarded-For`의 마지막 항목(신뢰 프록시 1단)만 사용.
- SSE는 Ktor SSE 플러그인 대신 `respondTextWriter`로 구현(스트림 전 401/410 반환). user/group 64-shard NOTIFY와 15초 heartbeat(세션 재검사).
  `event: group`은 비영속 새로고침 힌트이며 공유 ON 멤버의 변화에만 발생한다.
- firebase-admin 9.11.0의 기본 JSON factory(`ApiClientUtils`)는 `google-http-client-jackson2`의 `JacksonFactory`인데, POM은 이 모듈을 Firestore/Storage 쪽에만 맡긴다.
  그래서 두 클라이언트를 제외한 대신 `google-http-client-jackson2` 2.2.0(libraries-bom 26.88.1의 google-http-client와 같은 버전)을 직접 추가했다. 이 모듈이 jackson-core 2.18.2를 끌어오고 jackson-bom 2.18.2가 정렬해, Flyway가 요청한 jackson-databind·annotations도 2.15.2에서 2.18.2로 올라갔다(서버 테스트 67개·Flyway 검증 통과).
  `FirebaseRuntimeTest`(더미 서비스 계정으로 실제 SDK 초기화·401 경로·FCM mock 전송)와 `BoundaryTest`의 classpath 검사가 이 상태를 고정한다.
- 로그인 ID token 오류 분류(PRD 7.2 "401 세션, 503 일시 장애"):
  - SDK 호출 전 입력 검사(4096자 상한, compact JWT/base64url/UTF-8/JSON 객체·필드 타입, 필수 숫자 exp/iat/auth_time)와 SDK 장애 처리를 분리한다. 이 검사는 인증 성공 근거가 아니다. 검증은 계속 `verifyIdToken(idToken, true)`를 사용하며 서명 검증 뒤 사용자 조회로 철회·비활성을 확인한다.
  - 401 허용 목록: 토큰 형식·서명·aud/iss/sub/iat·tenant 결함 `INVALID_ID_TOKEN`, 만료 `ID_TOKEN_EXPIRED`, 철회·비활성 `ID_TOKEN_REVOKED`, SDK가 명확히 판정한 사용자 부재 `INVALID_ID_TOKEN`.
  - 503: disabled 모드 `AUTH_NOT_CONFIGURED`. 공개키 조회/파싱(`200 + []` 포함), 사용자 조회 네트워크·5xx·타임아웃·응답 파싱, 서버 자격증명/SDK/암호화 장애 및 알 수 없는 오류는 `AUTH_UNAVAILABLE`(재시도 가능). `INVALID_ID_TOKEN`이라도 기본 ErrorCode/원인 체인이 런타임 암호화 장애이면 503이며, 사용자 조회 5xx는 본문의 `USER_NOT_FOUND`보다 우선한다.
  - **알 수 없음의 기본값은 503**: 토큰 결함이라는 증거 없이 사용자 로그아웃을 유도하지 않는다. 503도 identity/세션을 발급하지 않는 인증 거부이므로 fail-closed다. 취소는 전파하고 JVM 치명적 Error는 인증 오류로 삼키지 않는다.
  - 응답은 code/messageKey/requestId만, WARN은 고정 분류/SDK enum만 담는다. token·상위 메시지·원인·스택을 응답/로그에 붙이지 않는다. Android outbox 분류도 5xx를 RETRY로 본다.
  - 고정 버전 소스별 분류표와 결정적 테스트 결과: [m3-verification 11절](m3-verification.md#11-firebase-id-token-오류-재분류--로컬-수정-운영-미배포-2026-10-19). PRD 오류 범주의 구체화이며 인증 정책·스키마·SDK 버전 변경은 없다.
  - 잔여 위험: 공개키 endpoint가 이상한 **200 객체**(빈 `{}` 또는 토큰 kid가 없는 키 목록)를 주면 SDK는 서명 불일치와 구분할 수 없어 401이 된다(11.2).
    SDK(firebase-admin·google-api-client·google-http-client·google-oauth-client) 업그레이드 때는 11.1 소스 대조를 다시 한다(deploy/README 업데이트 체크리스트).
- gax(`com.google.api.gax`)는 넣지 않았다. jdeps로 보면 firebase-admin 9.11.0에서 Firestore/Storage 래퍼를 뺀 누락 참조는 두 가지뿐이다.
  - `gax.paging.Page`: 목록 API의 `ListUsersPage`·`ListProviderConfigsPage`·`ListTenantsPage`·`ListVersionsPage`만 참조한다.
  - `FirestoreOptions`: `FirebaseOptions`의 Firestore 설정 메서드만 참조한다.
  우리가 호출하는 API는 `verifyIdToken(…, checkRevoked=true)`·`deleteUser`·`FirebaseMessaging.send`뿐이다. `FirebaseRuntimeTest`가 이 경로를 gax 없는 classpath에서 실행한다
  (삭제 성공/USER_NOT_FOUND/거부, FCM 성공/UNREGISTERED). 목록 API를 쓰게 되면 gax를 추가하고 테스트를 늘린다.
- Firebase Admin SDK 9.11.0은 Firestore/Storage를 제외하고 Netty를 4.2.18로 정렬했다. 이 버전은 registration token 대상 전송을 deprecated(FID 권장)하므로
  기기 주소 체계는 M4에서 재검토한다. 컨테이너에는 키를 base64 env(600 env 파일)로 준다(비root 컨테이너가 600 bind mount를 못 읽음).
- 외부 철회 원장은 DB 테이블 + 60초 주기 JSONL 디렉터리 sink(별도 볼륨)다. OCI Object Storage 업로드는 자격증명 이후. 복원 후 `server reapply-revocations <dir>`:
  원장 epoch를 기준으로 값 멱등(복원 상태가 원장보다 새면 유지, 낡았으면 원장 epoch까지 올림·행 없으면 OFF로 생성), 재적용은 원장을 다시 쓰지 않는다.
- 바인딩 변경은 participation revision을 올리고(중복 오인 방지) 해당 기기에만 바인딩을 투영·전송한다. 공식 리뷰 반영 내역은 m3-verification 6절.
- 감사 로그는 actor/target을 HMAC 축약 참조로만 저장하고, 403/429는 요청 트랜잭션과 별도로 기록한다(요청 롤백과 무관하게 남김).
- effect `APPLIED`는 대상의 첫 기기 ACK APPLIED로 전환하고 기기별 결과는 `effect_applications`에 둔다. 원격 스누즈 RINGING 증거는 대상 사용자의 그 회차 최신 실행 보고 1건.
- PRD 7.2 목록에 없는 Admin의 타 멤버 강제 제거(kick)는 구현하지 않았다. 서버는 schema 1만 보낸다(구버전 분기는 schema 2 도입 시).
- 저장소 루트에 `firebase.json`을 두지 않았다. auth 배포 설정에는 지원 이메일(개인정보)이 들어가고, 루트에 두면 플레이스홀더 값 그대로 실수로 배포될 수 있다.
  저장소에는 `deploy/firebase/firebase.auth.example.json`(이메일 자리 `<SUPPORT_EMAIL>`)만 두고, 실제 파일은 저장소 밖 임시 디렉터리에서 만들어 배포한 뒤 지운다.

## M10 Linux 데스크톱(2026-12-01, docs/m10-linux-plan.md)

Compose Desktop 앱, Linux x86_64. **실행 중이고 PC가 깨어 있을 때만 최선 노력으로 울린다**(종료·절전 중에는 울리지 않음, 깨어나면 6.3-9 지연 규칙: 10분 안 한 번 늦게 울림, 그 뒤 누락). 정시 SLI 밖(NFR-002).
U1~U16은 전부 권장안으로 확정(2026-12-01). 계획과 다른 구현 결정은 계획서 13절(D1~D26).

- 구조: 엔진·계정·동기화는 `:shared:engine`, 화면 모델과 서버 포트는 `:shared:appcore`로 옮겨 Android와 같은 코드를 쓴다(복제 없음). 데스크톱 고유는 예약(`WallTimer` 30초 UTC 재판정 + 시계 점프 감지 + logind `PrepareForSleep`), 울림(창·소리·D-Bus critical 알림), 인증, 상주.
- 원장: `$XDG_DATA_HOME/larmu/larmu.db`(SQLDelight JVM, 스키마 v15 `IN_PROCESS` 예약 — sound의 v14 다음, `14.sqm`). 설정 `$XDG_CONFIG_HOME/larmu/settings.properties`, 로그 `$XDG_STATE_HOME/larmu/engine.log`(PII 없음).
- 로그인: Google 브라우저(PKCE S256 + loopback `127.0.0.1:<임의 포트>`) → Identity Toolkit → `POST /devices`(DESKTOP, NATIVE 세션). 갱신은 Firebase refresh token(브라우저 없음). 저장은 Secret Service, 없으면 600 파일.
  QR 로그인(Q3, 기본): 로그인 창이 QR과 큰 숫자, 남은 시간 막대를 보이고 로그인된 Android가 스캔·승인하면 DESKTOP 세션을 받는다(`/pairings`, 대기 20초 long-poll, 거절·만료·만료 10초 전에는 새 QR, 창을 내리면 대기 중단). 아래 "Google로 로그인". QR 로그인 뒤 계정 이름과 가린 이메일, "내 계정이 아니에요"(즉시 로그아웃). QR 세션은 만료 7일 전부터 `/sessions/refresh`로 교체(U14, 같은 멱등 키로 재시도, 교체된 토큰의 SSE는 `session-revoked` 없이 닫힘).
  QR은 스캔 전일 때만 만료 10초 전 새것으로 바뀌고(스캔된 것은 만료까지 유지), 429·5xx·오프라인은 백오프, 승인 뒤 완료는 응답이 올 때까지 재시도.
  빌드 설정: `desktopApp/local.properties` 또는 Gradle 속성 `larmuDesktopClientId`, `larmuDesktopClientSecret`, `larmuFirebaseApiKey`, `larmuApiBaseUrl`(W1, W2). 저장소에 넣지 않는다.
  개발: `./gradlew :desktopApp:run -PlarmuDevAuth=true -PlarmuApiBaseUrl=http://<dev 서버>/api/v1`(dev 소스셋, 패키지 제외).
- 울림(0.2.0 뒤 master 병합, 2026-12-02): 공용 울림 화면 시안 D(시간, 둥근 끄기, N분 뒤 다시 알약, −/+ 길이). 그룹으로 가는 행동은 5초 보류와 "나만"(엔진 `holdGroup`, 보류가 끝나면 전송), 나머지 자기 행동은 바로 전송.
  소리는 알람의 소리(sound-plan): `ui-contract/sound/<id>.wav`를 패키지에 넣어 재생(램프는 소리별 값), `system_default`와 모르는 id는 기본 소리(풍경). 소리 고르기 미리듣기 5초. 이 PC의 소리를 고르는 기능은 없음.
- 0.2.2와 일본어 공개 뒤 master 병합(2026-12-03, a61383c):
  - 울리는 중 보고(ringing-report)는 **데스크톱도 한다**(결정). PC는 자기 회차를 혼자 울리는 기기다. 보고가 없으면 서버에 "지금 울림" 증거가 없어 그룹 스누즈가 이 PC를 건너뛰고(계속 울림), 다른 기기의 보류 판정(reach)도 이 PC를 모른다.
    공용 `RingReporter`를 `:shared:engine`으로 옮겨 Android(`RingReports`)와 데스크톱(`DesktopRingReports`)이 같이 쓴다. 울림 창에 보인 울림만 시작과 20초마다 RINGING, 끝은 계정 아웃박스로 보낸다(오프라인이면 송신기의 다음 차례, 데스크톱은 예약 작업이 없음). 종료할 때 박동은 멈춘다.
    서버 답의 reach로 울림 창도 아무에게도 가지 않는 그룹 행동은 보류 없이 내 기기만 보낸다(`selfOnly`). 화면 판정(`reaching`, `selfOnly`, `rememberReachJudgedAt`)은 `:shared:ui` `ring/RingReach.kt` 하나이고 Android `AlarmActivity`도 이것을 쓴다.
  - 계정 종료나 시작 직후 오늘 발행(logout-list): 공용 `AccountLedger(engine, publish)`의 `publish`가 같은 엔진 단계에서 목록을 발행한다(Android `AndroidAlarmsPort`, 데스크톱 `DesktopAlarmsPort`).
  - 그룹 저장 응답의 원장 반영과 자기 저장 ACK(group-list): 공용 `AccountGroupSchedulePort`에 옮겨 데스크톱도 같다.
  - 울림이 지난 1회 알람은 꺼짐(today-fixes DI-05): 오늘 카드(`toItem`)와 편집기(`editorRule`) 둘 다 공용.
  - 시간대나 시계 변경(DI-06): 데스크톱은 `ZoneWatcher`와 절전 복귀가 `DesktopGraph.timeChanges`를 보내고, 창이 앞으로 오면 lifecycle resume으로 다시 읽는다.
  - 언어: `ProvideAppLanguage`라 언어를 바꿔도 열린 화면과 스크롤이 남는다(전에는 `key(language)`로 오늘부터 다시 그림). 적용 태그는 `LanguageTags.platformTag`, 선택 없음이나 제공하지 않는 언어는 시스템(`followSystem`). 기기 정보 `uiLanguage`는 앱 언어 ID.
    날짜는 `DesktopLocaleFormat.DATE_PATTERNS`(언어별 표, 미리보기도 같은 표). deb는 `Recommends: fonts-noto-cjk`(일본어와 중국어 본문은 시스템 글꼴, AppImage 안내는 계획 6절).
  - ja가 공개라 데스크톱 전용 키 20개(`app.desk.*`, 준비 상태 `ready.autostart`·`background`·`sleep`과 이유)를 `l10n/ja.json`에 번역했다. 다른 모델 교차 검토가 필요하다.
  - 알림의 다시 버튼은 1분 테스트에 없다(ring-fixes DI-02, 창과 같게). DI-01 헤즈업과 DI-09 진동 재시작은 Android 전용이다.
  - 버전: 데스크톱 패키지는 Android와 따로 센다. 0.2.3 릴리스(2026-12-04)에 처음 내놓은 deb는 0.1.0, 첫 저장소 릴리스(2026-12-09)는 0.1.1이다(한 번 낸 버전은 다시 쓰지 않음).
- ubuntu-vm 0.1.1 실기 결함 수정(2026-12-09, 브랜치 `desktop-fixes`, 계획 D23~D26):
  - QR 로그인 창: 남은 시간 막대가 2초 단계로 움직이고 다시 그리기만 한다(250ms마다 창 전체를 그려 소프트웨어 렌더에서 CPU 약 18%였음). 하늘은 한 번만 그린다.
  - 다시 실행하면 창이 앞으로 온다: 두 번째 실행이 시작 ID를 넘기고 첫 프로세스가 X11 활성화(`_NET_STARTUP_ID`, `_NET_ACTIVE_WINDOW`)를 요청한다. AWT 내부 X11 호출이라 런처에 `--add-opens java.desktop/sun.awt`가 하나 더 있다.
  - 트레이는 StatusNotifierItem(GNOME AppIndicator 확장, KDE)이고 호스트가 없을 때만 AWT 트레이다. 아이콘과 메뉴를 호스트가 그려 잘림과 메뉴 위치 문제가 없다. 호스트가 늦게 뜨거나(로그인 직후 autostart) 사라지면 실행 중에 바꾼다. 엔진 로그 `TRAY_SNI`·`TRAY_XEMBED`·`TRAY_UNAVAILABLE`(바꿀 때마다).
  - 날짜: 패키지 런타임에 `jdk.localedata`(앱 언어만)를 넣어 월·요일이 앱 언어로 나온다(전에는 "Dec 9일 Wed"). `--self-check`가 확인한다.
  - Google 로그인 설정(`larmuDesktopClientId`, `larmuFirebaseApiKey`)이 없는 빌드는 "Google로 로그인"을 숨긴다. `larmu.db`는 600(기존 파일도).
- 동기화: `GET /events`(SSE)는 깨우는 신호, 적용은 공용 `SyncFetcher`(REST, 커서·ACK 규칙 동일). 15분 백업, 절전 복귀·창 열기 때 즉시. 410은 스냅숏, 429는 5분 폴링.
- 상주: 창을 닫아도 실행(설정에서 끔), 트레이(있을 때) 열기/종료, 없으면 첫 닫기 때 안내 1회. 설치본은 첫 시작에 XDG autostart를 켠다(`--background`).
  메인 창(최대 480×800, 최소 360×480)과 울림 창(최대 440×760)은 포인터가 있는 화면의 작업 영역 안에 맞춘다(1366×768·150%도 화면 안).
  숨긴 동안은 창과 그 컴포지션을 없앤다(엔진만 실행, 다시 열면 오늘부터). 다시 실행하거나 트레이에서 열면 가려지거나 최소화된 창도 앞으로 온다.
  알람이 남아 있을 때 "Larmu 종료"는 "종료하면 알람이 울리지 않아요"를 한 번 묻는다. 오늘 화면 다음 울림 아래에 "PC가 잠자거나 꺼지면 울리지 않아요".
  잠금, 소리, 연결(리뷰 2, D16~D22):
  - 잠금 판정: logind 세션을 `XDG_SESSION_ID` → 사용자의 Display 세션(`loginctl`) → `session/auto` 순서로 찾고, 실패하면 화면보호기 D-Bus로 본다. 모르면 알림에 이름 대신 "알람".
  - 소리 폴백: `pw-play`·`paplay`는 실제로 재생될 때만 성공으로 친다. 실패하면 다음 플레이어로 넘어가고, 모두 실패하면 `RING_SOUND_FAILED`를 남기고 준비 상태 "알람 음량"을 꺼짐으로 보인다. 음량 도구가 없으면 "확인".
  - 연결 상태: NetworkManager `State`(없으면 네트워크 인터페이스)로 판단하고, 다시 연결되면 바로 동기화한다.
  - 런타임 디렉터리: `$XDG_RUNTIME_DIR/larmu`(없으면 `/tmp/larmu-<사용자>`)가 내 소유의 실제 디렉터리인지 확인한다. 아니면 시작하지 않는다.
  - 키링: 키링 세션은 시작 뒤 따로 읽는다. 기본 컬렉션이 없으면 600 파일에 두고, 설정에 "키링 없음, 파일에 저장"을 보인다.
- 서버(L3): DESKTOP 세션도 `/sync/acks`, 회차 행동 SELF/GROUP 허용, iOS는 계속 403. Flyway 변경 없음.
- 패키지: `./gradlew :desktopApp:packageDeb :desktopApp:packageChecksums`(SHA256SUMS). AppImage는 `-Pappimagetool=<경로> -Pappimagetool.sha256=<hex>`로 `:desktopApp:packageAppImageFile`. 설치본 점검 `larmu --self-check`.
  데스크톱 ID는 하나(`app.larmu`): 메뉴 항목 `/usr/share/applications/app.larmu.desktop`(StartupWMClass, 창 WM_CLASS도 `app.larmu`), hicolor 아이콘 `app.larmu`(PNG 8크기와 SVG), 알림·autostart 같은 이름.
  메뉴·아이콘 캐시는 dpkg 트리거가 맡아 postinst에서 `xdg-desktop-menu`를 부르지 않는다. 고지 `/usr/share/doc/larmu/copyright`: 번들 OpenJDK(GPL-2.0 + Classpath exception, 원 고지는 `/opt/larmu/lib/runtime/legal`), 앱 라이브러리 전부(그룹별 라이선스, 빠진 그룹이 있으면 빌드 실패), Pretendard(OFL).
- 저장소(2026-12-09 사용자 결정, 계획 6.1, **2026-12-09 운영 배포, 데스크톱 0.1.1**, deploy/README 운영 기록 (15)): `https://larmu.app/apt`·`/rpm`(GPG RSA 4096, 지문 `0B68 2A42 52B3 1A46 5651  E9BA DA49 ED1E 10B5 E594`).
  `:desktopApp:packageRpm`은 deb의 완성 트리를 `packaging/rpm/larmu.spec`으로 `rpmbuild`(soname 의존성, CJK 글꼴 약한 의존성). deb·rpm의 설치 스크립트가 저장소와 키를
  **설치당 한 번** 등록하고(`/var/lib/larmu/repo-added`, 사용자가 지운 설정은 업그레이드 때 되살리지 않음) 제거 때 지운다. `deploy/linux-repo/publish.sh`가 서명·색인·최근 3개를, `vm-sync.sh`가 VM 폴더 반영(VM에 rsync 없음)을,
  `test-publish.sh`·`check-clients.sh`가 검증을 맡는다. 앱은 패키지 설치본만 하루 한 번 `/updates/linux.json`을 읽어 오늘·설정에 "새 버전이 있어요".
  비밀 키는 LXC `~/.larmu-signing/`에만(git·VM 금지, 백업은 사용자). 버전 `-PlarmuDesktopVersion=<x.y.z>`(기본은 `appVersion`).
- 크기(2026-12-02 실측): deb 74 MB, 설치 155 MB(jlink 런타임 + Skiko). 알람 소리 WAV(8.7 MB)가 들어간 뒤 deb 82 MB(2026-12-03). `--self-check` 통과, Xvfb에서 첫 화면 표시.
- 한계: Wayland에서는 울림 창이 앞으로 오지 않을 수 있어 소리와 알림이 1차 신호. 순정 GNOME은 트레이 없음. 실기 검증은 `docs/m10-linux-verification.md`(LXC 결과와 분리).
  deb의 `Depends`는 빌드 JDK(Debian 12 OpenJDK, 시스템 libjpeg·libpng 등을 링크)에서 나온다. `packageDeb` 뒤 `fixDebDepends`가 배포판마다 이름이 다른 4개를
  대체 의존성으로 바꾼다(`libasound2t64 | libasound2`, `libglib2.0-0t64 | libglib2.0-0`, `libpng16-16t64 | libpng16-16`, `libjpeg62-turbo | libjpeg62`, 계획 D11).
  Debian 12·Ubuntu 22.04·24.04 컨테이너에서 `apt install ./larmu_*.deb`와 `--self-check` 통과(2026-12-02, 검증 기록 1절).

## 스택 전환 결정(2026-12-21, ADR 0031·0032, PRD 개정 17)

- 사용자 결정(2026-12-21): Compose Multiplatform 화면 공유와 KMP "공통 로직 1벌"을 그만둔다. Android는 빈 프로젝트에서 새로 쓴다(알람 핵심 포함, `android/` 독립 Gradle 빌드, Compose·Navigation Compose·ViewModel·Hilt·Room·Retrofit·strings.xml, `app.larmu`·같은 릴리스 키로 업데이트).
  iOS·macOS는 SwiftUI(`apple/`, Swift 로직 `LarmuKit`). 서버는 Go로 새로 쓴다(`server-go/`, 스키마·Flyway V1~V13·`/api/v1` 유지, 마이그레이션은 Flyway CLI 일회성 컨테이너). 리눅스·윈도우는 Electron + 웹 v4, PoC 먼저, 착수는 Android·Go 뒤.
- 알람 로직은 서버(Go)·Android·Swift·데스크톱(TS)이 각자 구현하고, 언어 중립 `shared/fixtures`(의미는 앞으로 쓸 `SPEC.md`)를 구현별 러너로 돌려 CI에서 판정한다. 출시 차단 조건 7가지는 `docs/native-migration-plan.md` 3.4.
  위험: 같은 계산이 여러 언어에 있어 fixture가 덮지 못한 경로는 어긋날 수 있다(이전 Flutter 두 벌 실패와 같은 유형).
- 계획 결정 native D1~D12, server S1~S10, 데스크톱 6절은 모두 권장안. 문서: `docs/native-migration-plan.md`, `docs/server-go-plan.md`, `docs/desktop-platform-review.md`(c25c6b98 가져옴).
- 반영: ADR 0031·0032 채택, 0002·0025 대체됨, 0003·0006 일부 대체됨. AGENTS.md 모듈 지도에 동결 표시와 예정 폴더, PRD 개정 17. desktop-layout-plan·m10-linux-plan은 대체됨, m4-m5-plan·i18n-plan은 일부 대체/보류 표시.
- fixture 형식 확인: JSON·ISO-8601·IANA·문자열 enum·64비트 decimal-string이라 언어 중립. 다만 연산 의미가 Kotlin 러너에만 있고, 숫자·문자열 표기가 섞이고, `sunTimes`의 대표 좌표가 Kotlin 코드 안에 있어 SPEC 작성 때 정리한다.
- 다음: fixture SPEC → Go G1·Android R0(병행).

## 0.2.4 릴리스 준비 — 랜딩 Google 버튼 자리 (2026-12-21, 브랜치 `release-0.2.4`, 배포 전)

- 발견: 배포 전 확인에서 `VITE_LANDING_GIS=1` 번들의 넓은 화면(1440×900) 히어로가 Google 버튼이 나타날 때 움직였다(`.lp-gsi`가 `hidden`이었다가 GIS 스크립트가 온 뒤 보이고, 못 그리면 다시 숨음). e2e landing 시계 테스트(레이아웃 이동 0.01 미만)가 GIS 켬 실행에서만 매번 실패했다.
- 사용자 결정(2026-12-21): 먼저 고치고 배포. 랜딩 코드도 범위에 넣음. 이어서 "웹 빼고 전부 중단": 수정과 검증, 로컬 커밋까지만 하고 push·병합·운영 배포는 하지 않음.
- 고친 것: `.lp-gsi`는 첫 화면부터 자리를 잡고 보이지 않게(`data-wait`, `visibility: hidden`) 있다가 Google이 버튼을 그리면 보인다. 못 그리면(차단, 오프라인, 앱 웹뷰) 같은 자리를 빈 채로 유지한다. 슬롯은 버튼 높이 44px로 고정했다(넘치는 것은 바깥 12px까지만 그림). 스크립트가 없으면 자리도 없다. 목업에 `?gisWait=<ms>`를 추가했다(늦게 오는 Google).
- 테스트: 새 e2e "the hero keeps still for Google’s button"(1440·1280·1024·390, 늦게 또는 끝내 안 뜸, 목업과 GIS 켬 실행의 Google 대역·차단). 1초 이후 이동 0.01 미만, 전체 0.1 미만이다. 수정 전 코드에서는 실패한다(1440, 늦게: 0.0153). 언어 선택 e2e는 페이지 이동 직후 키 입력이 스크립트 초기화와 1ms 차이로 경쟁해 GIS 켬에서 실패하게 됐다. 확인 항목은 그대로 두고, 키 입력 전에 스크립트가 돈 것(달 버튼 표시)을 기다리게 했다. 시계 테스트는 고치지 않았다(주석만).
- 측정(배포 번들, 정적 서버, Google 대역 1.2초 지연·차단·API 끊김): 1초 이후 이동은 모든 경우 0.0000이다. 전체 CLS는 1440 0.001, 1280 0.001, 1024 0.027, 390 0.001이다. 1024의 0.027은 버튼과 무관하게 첫 0.1초에 머리 막대와 히어로 오른쪽 문단 폭이 바뀌는 이동이고, 수정 전에도 있었다(0.056). 실제 GIS(127.0.0.1은 승인 출처가 아니라 거부됨)도 실패 경로에서 이동 0, Google의 자리표시 버튼은 40px다.
- CI(run 50699437852): 이 수정 뒤 e2e 시계 테스트가 0.0118, 재실행 0.0104로 실패했다. 러너에 한글 글꼴이 없어 첫 화면이 네모 글자였다가 웹 글꼴(Pretendard)이 오면 제목·안내문 줄바꿈이 바뀌는데, 버튼 칸이 자리를 잡아 왼쪽 열이 가장 길어지면서 그 변화가 히어로 이동으로 드러났다. 로컬에서 한글 글꼴을 빼면 수정 후 0.016~0.018, 수정 전 0.012~0.014, 한글 글꼴이 있으면 둘 다 0.001 안팎이다. 사용자 결정(2026-12-21): CI e2e 6샤드에 고정한 Noto Sans KR을 설치한다(`.github/ci/install-ko-font.sh`, 커밋·해시 고정, shared UI의 Noto Sans JP와 같은 방식). 기준값 0.01은 그대로, 제품 CSS는 바꾸지 않는다. Noto Sans KR만 둔 로컬 글꼴 환경에서 시계 테스트 0.0002~0.0009, 시계·CLS 테스트 5회 반복 통과.
- 남은 것: 한글 글꼴이 없는 환경에서는 웹 글꼴이 올 때 히어로가 움직인다(위 0.016~0.018, CI는 이제 이를 재지 않음). 390×844에서 버튼이 보이면 버튼 칸(448~542px)이 휴대폰 그림 위쪽(446px)과 겹친다(수정 전과 같은 위치, 그림은 화면 비율로 고정, `posters.css`). 1024는 첫 0.1초 머리 막대·오른쪽 문단 폭 변화로 0.027 이동이 남는다(수정 전 0.056).

## 0.2.4 배포 (2026-12-21, 운영 기록 (18)·(19)·(20), master `21061c86`·`05b21628`·`31808638`)

- 사용자 승인 “지금 배포”로 재개. CI #17(`cf5dbf15`)이 시계 테스트에서 두 번 실패했다(0.0118, 0.0104). 러너에 한글 글꼴이 없어 첫 화면이 네모 글자였다가 웹 글꼴이 오면 줄바꿈이 바뀌고, 버튼 칸이 자리를 잡아 왼쪽 열이 가장 길어지면서 그 변화가 이동으로 드러났다(위 절).
  사용자 결정: CI e2e 6샤드에 고정한 Noto Sans KR(`.github/ci/install-ko-font.sh`, 기준값 0.01 그대로, 제품 CSS 그대로) → CI #18 초록 → `--no-ff` 병합 `21061c86`(worklog 충돌은 양쪽 유지) → 병합 커밋 CI #21 초록.
- (18) 00:57 UTC: 백업·복원 시험 뒤 서버(`--no-deps server`, Flyway V13), 웹(`--no-deps caddy backup`), 리눅스 0.1.2(publish·test-publish·vm-sync). APK·AAB 서명 지문이 assetlinks와 같고 생체 권한 없음.
- 운영 확인에서 **랜딩 Google 버튼이 끝내 보이지 않았다.** Google은 보이는 자리에서만 버튼 프레임 크기를 정하는데, `cf5dbf15`가 대기 자리를 `visibility: hidden`으로 두어 프레임이 0×0에 머물렀다. e2e 대역과 목업은 숨긴 자리에서도 크기가 생겨 놓쳤다. 롤백하지 않고 멈춰 보고했다(사이트 정상, 방침 서술은 사실과 맞음).
- 사용자 결정(2026-12-21): 고쳐서 웹만 다시 배포. 대기 자리를 `opacity: 0`·`pointer-events: none`·`aria-hidden`과 `inert`(지시에 더함: 0×0 프레임에 키보드 포커스가 가지 않게)로 바꾸고, 대역과 목업이 보이는 자리에서만 크기를 정하게 했다.
  고치기 전 코드로 새 테스트가 실패하는 것을 확인(목업 2, 대역 4, 배포 번들 caddy 1). CI #23 초록 → 병합 `05b21628` → (19) 01:34 UTC caddy·backup. 운영에서 진짜 버튼이 ko·en·ja 라이트·다크, 1440·1024·390에서 보이고 1초 이후 이동 0.
- (19) 뒤 운영 확인에서 다크 화면의 Google 버튼 둘레가 흰 사각형으로 보였다. 페이지는 다크, Google 프레임은 라이트 문서라 Chrome이 색 구성표가 다른 프레임을 불투명하게 칠한다. 버튼 칸에 `color-scheme: light`(`6b4fb6fe`, e2e가 칸의 값을 봄, CI #25 초록).
  사용자 승인(2026-12-21) → 병합 `31808638`(그사이 fixture-spec 병합 `4af96739`, 충돌 없음) → 병합 커밋 `build:release`, e2e caddy 12·landing GIS 켬 38 통과 → (20) 04:21 UTC caddy·backup.
  운영에서 ko·en·ja 다크(1440·1024·390) 모두 프레임 양옆이 페이지 배경과 같다(칸의 색 구성표를 되돌리는 CSS를 넣은 대조에서는 흰색, 측정이 흰 상자를 잡음). 버튼 2.5~3.6초 뒤 보임, CSP 0, 1초 이후 이동 0~0.0003.
- 남은 것:
  - `deploy/linux-repo/check-clients.sh`는 시험 장치가 0.1.0→0.1.1에 고정돼 0.1.1→0.1.2로 돌지 않는다. 이번에는 운영 주소로 debian:12 apt·fedora:41 dnf가 0.1.2를 보는지만 확인했다.
  - 확인 과정에서 생긴 WEB 페어링 1행과 감사 3건은 사용자 결정으로 그대로 둔다.
  - 한글 글꼴이 없는 환경의 웹 글꼴 교체 이동, 390 폭 버튼 칸과 휴대폰 그림 겹침, 1024 폭 첫 0.027 이동(위 절).

## fixture SPEC(2026-12-21, 브랜치 `fixture-spec`, native-migration-plan 3.3·3.4, server-go-plan G0)

- `shared/fixtures/SPEC.md`: 19개 스위트의 입력·출력·의미·경계 규칙(시간대·DST 틈과 겹침·Apia, 버전 창, 회차·effect UUIDv5, reducer 이벤트와 수신 검사 순서, epoch·revision guard, 정렬, 오류)을 언어 중립으로 적었다. 근거는 Kotlin 러너와 `shared/src/commonMain`, fixture가 판정하지 않는 세부는 규칙으로 올리지 않고 8절 "미정"에 모았다(tzdata 버전 고정, fixture 밖 입력 한도, instant 정밀도, reason 코드 순서, 키 엄격도 등).
- 표기 통일: 64비트 정수(version·scheduleVersion·revision·각종 epoch)를 모든 스위트에서 10진 문자열로, 32비트 개수·분·바이트는 JSON 숫자로. snoozeGate 행렬의 `own`/`remote`는 다른 스위트의 객체 키와 겹쳐 `ownSnoozeCount`/`remoteSnoozeCount`로, sound의 상수는 `constants` 객체로, wallTimeToUtc의 쓰지 않는 `alarmId`·`scheduleVersion`은 지웠다. reconcile은 `self`를 fixture에 적는다.
- `sunTimes` 대표 위치 표를 `shared/fixtures/data/zone-coordinates.json`(tzdb 2025b zone.tab에서 생성)으로 옮겼다. `tools/zone-coordinates/generate.py`가 zone.tab → JSON → `ZoneCoordinates.kt` 두 단계로 만들고 Kotlin 표는 바이트 그대로다. places 위도·경도는 손계산 값으로 적었다(오클랜드 추가).
- 매니페스트: 러너 폴더의 `fixture-manifest.json`(`runner`, `suites`: `"apply"` | `{"skip": 이유}` | 섹션 분할). Kotlin 러너 `shared/conformance/fixture-manifest.json`은 전부 적용, `ConformanceTest`가 fixture·매니페스트·러너 목록 일치를 검사한다.
- `shared/fixtures/tools/lint.py`(새로): 표기 규칙, `data/` 참조와 고아 파일, 추적되는 모든 매니페스트를 검사한다. CI 웹·계약 검사에 reference.py 다음 단계로 넣었다. Kotlin 러너는 64비트 키를 문자열로만, 32비트 키를 숫자로만 받도록 엄격해졌다.
- 적용 표(SPEC 7.4)는 계획 3.3 제안과 다르다: 서버는 단말 전용 recovery·reconcile·memberReducer와 클라이언트 전용 reconsent·draft·merge를 적용하지 않는 쪽으로 적었다(각 러너 매니페스트에서 확정).
- 리뷰(Codex) 반려 5건 반영: memberReducer에 서버 투영 섹션 `serverView`(확정 본인 상태 + 적용된 그룹 effect → 상태·dismissSource, 손계산, reference.py가 독립 공식으로 재검사)를 더하고 서버는 이 섹션만 적용하도록 적용 표를 고쳤다.
  reconsent의 서버 쪽 계약(철회 응답 revision·epoch는 `consent.policy`, 낡은 baseRevision의 409와 최신 participation은 server-go-plan 3.2 블랙박스 비교 시험)을 SPEC 5.5·7.4에 적었다.
  병합 기본 값(양쪽이 같은 값으로 바꾸면 그 값), 버전 창(후속 버전의 수락 순간 회차는 이전 버전 것, plan에 `edit-exactly-at-occurrence`·`deleted-exactly-at-occurrence` 추가), REJECTED의 흔적(거부된 effect 기록) 규칙을 실제 동작대로 고쳤다.
  섹션 단위 판정: lint는 `SECTIONS` 목록으로 모르는·빠진·빈 섹션을 거부하고, Kotlin 러너는 섹션마다 실행 수를 fixture와 대조한다. 모르는 op·kind·polar를 다른 연산으로 대신 실행하던 곳(`revision` alarmSequences·edits, consent policy, plan query, sunTimes polar)은 실패로 바꿨다. 음성 시험은 ConformanceTest `sectionsAndOpsAreChecked`.
- 2차 리뷰 반려 2건 반영: SPEC 4.2에 eventId 기록 순서(serverState·effect·effectRevoked는 처음 보는 eventId를 결과와 상관없이 먼저 기록, TERMINAL 거부 뒤 같은 이벤트는 DUPLICATE)를 적고 시나리오 `server-state-terminal-records-event`를 더했다(손계산, reference.py가 serverState만으로 된 시나리오를 독립 모델로 재검사).
  Kotlin 러너는 항목을 판정이 하나 이상 있을 때만 센다(빈 `edits.steps`는 실패). lint는 섹션 안의 항목 목록(`steps`, `cases`, `runs`, `views`, `ops`, `valid`, `invalid`)이 비면 거부한다.

## 새 Android 앱 R0(2026-12-21, 브랜치 `android-r0`, native-migration-plan 2.4 R0, ADR 0033·0034)

- `android/`: 루트와 따로 도는 Gradle 빌드(자체 settings·wrapper 9.9.4·카탈로그). 모듈 `:app`, `:core:logic`(순수 JVM), `:core:data`, `:core:alarm`, `:core:designsystem`, `:feature:today`(빈 자리).
  Hilt(KSP) 루트 `LarmuApp`, `@AndroidEntryPoint MainActivity`, Navigation Compose 타입 안전 경로 하나(`TodayRoute`)와 `@HiltViewModel`, 계약 문구 `R.string.today_title`을 보이는 빈 화면.
  `applicationId app.larmu`, 0.3.0 / versionCode 100(D10), debug `.debug`·기본 debug 키, release는 ADR 0027과 같은 `-PlarmuKeystore`(기본 `~/.larmu-secrets/keystore.properties`, 없으면 경고 후 서명 없이). `-PlarmuNext=true`면 `app.larmu.next`(옛 앱과 나란히).
  옛 앱 위 업데이트에 지킬 이름(컴포넌트, 예약 PendingIntent 식별, WorkManager 작업, 알림 채널, 권한, 가져올 저장소)은 `android/README.md`에 목록만 적었다(구현은 R5). `MainActivity`·`LarmuApp`은 처음부터 옛 이름이다.
- 문구·토큰 생성기 `ui-contract/scripts/android-res.mjs`(새로, 기존 생성물은 그대로): `android/core/designsystem/src/generated/`에 공개 언어 `strings.xml`(values·values-ko·values-ja, `languages.json` `android` 한정자, 키 단위 en 폴백, `{name}` → en 순서 `%N$s`, `.one` → `<plurals>`, aapt2 이스케이프: 따옴표·`\n`·앞뒤·연속 공백 ` `)과 `LarmuTokens.kt`.
  생성물은 커밋하고 `--check`가 원본과 대조(폴더에 생성기가 모르는 파일, `android/` 안 손글씨 문자열과 이름 겹침도 실패). `LarmuTokens.kt`는 옛 Gradle 생성기 출력과 머리말·패키지 말고 바이트가 같다(로컬 diff). 시험 `android-res.test.mjs` 10개.
- CI: 새 잡 `android (new app)`(`android/gradlew -p android test assembleDebug`, 플랫폼 37.2 설치, 디버그 APK 아티팩트 `android-next-debug-apk`), 웹·계약 검사 잡에 `android-res.mjs --check`와 생성기 시험.
- 문서: ADR 0033(0006 대체: 원본 그대로, 생성물은 플랫폼 표준 형식), 0034(`android/` 빌드·모듈 경계), AGENTS.md(`android/` 줄, 검증 목록, CI 흐름), ui-contract/README, 계획서 7절 반영 표시.
- 결정/한계:
  - Kotlin은 최신 2.5.0(2026-12-02)이 아니라 2.4.21: Hilt 2.61(최신)이 kotlin-metadata-jvm 2.3.21(읽기 상한 2.4)이라 `:app:hiltJavaCompileDebug`가 "Metadata version 2.5.0, maximum supported 2.4.0"으로 실패했다(로컬 확인). Dagger가 올리면 2.5로.
  - compileSdk는 37.2(최신 안정 플랫폼): Compose BOM 2026.12.00(Compose 1.13.1)이 37.1 이상을 요구한다(`checkDebugAarMetadata`). targetSdk·minSdk는 옛 앱과 같은 37·29.
  - Robolectric 4.18은 SDK 36·37을 Java 21에서만 돌린다. LXC·CI가 JDK 17이라 호스트 테스트는 SDK 35(`robolectric.properties`, 옛 앱과 같음).
  - 루트 `./gradlew -p android`는 루트 wrapper(Gradle 9.3.1)라 AGP 9.5(최소 Gradle 9.6)를 못 돈다. 명령은 `android/gradlew -p android …`.
  - AGP 9는 기본으로 debug 단위 테스트만 돈다(`test`에 release 단위 테스트 없음).
- 검증(로컬, LXC, larmu-heavy): `android/gradlew -p android test assembleDebug` 성공, `MainActivityTest` 3/3(en "Today", ko "오늘", ja "今日": Hilt Activity·ViewModel 주입, 내비게이션 시작 경로, 생성 리소스), 경고 없음.
  Kotlin 2.4.21에서 모듈 간 `@Inject` 주입(임시 실험, 커밋 안 함)도 Hilt 처리 통과. `android-res.mjs --check`, 생성기 시험 10/10, `strings.mjs --check`, `check-tokens.mjs`, `lint.py` 통과.
- 검증(redroid 15, API 35, 2026-12-21): 옛 디버그 앱 `app.larmu.debug`가 깔려 있어 로컬 debug(같은 debug 키라 덮어씀) 대신 `-PlarmuNext=true` 빌드(`app.larmu.next.debug`, versionCode 100, target 37)를 설치. 콜드 시작 0.95초, `MainActivity` resumed, crash 버퍼 0건,
  앱별 언어 en·ko·ja에서 "Today"·"오늘"·"今日" 화면 확인. 설치한 패키지만 지우고 컨테이너 중지(기존 패키지는 그대로).

## postgres `init: true`(2026-12-21, 브랜치 `pg-init`, 사용자 승인, 배포 안 함)

- `deploy/compose.yaml` postgres에 `init: true`: PID 1 postmaster가 pgBackRest 비동기 archive-push 고아 프로세스의 103 종료를 백엔드 충돌로 보고 연결을 모두 끊던 문제(server-go G1 CI 스모크 arm64에서 발견). 지금 운영(oracle, `compose.oracle.yaml`)은 archive·pgBackRest가 없어 해당하지 않고 바꾸지 않았다. PITR을 켤 때 함께 넣는다. 운영 적용 절차(백업 → `--no-deps postgres` → server·health → archive 확인 → 롤백)는 deploy/README에 준비 항목으로 적었다.

## 새 Android 앱 R1(2026-12-21, 브랜치 `android-r1`, native-migration-plan 2.4 R1·3.3·3.4)

- `:core:logic`(`app.larmu.core.logic`): `shared/fixtures/SPEC.md`와 fixture만 보고 새로 쓴 알람 로직(동결 `shared/domain`은 읽기만, 복사·의존 없음).
  `time`, `plan`(회차 창, UUIDv5), `ring`(지연 복구, 멤버 reducer, 대사), `sync`(revision·epoch, 기기 사본, 편집 CAS), `consent`(행동별 동의, 임시 동의, 재동의 CAS), `draft`(대기 초안, 3-way 병합), `protocol`(wire 코덱, FCM data, 수신 검사), `sound`, `sun`(NOAA 근사, 대표 장소 표는 빌드 때 `shared/fixtures/data`에서 복사).
  시간은 JDK `java.time`(kotlinx-datetime 안 씀, ADR 0034의 허용 목록 안), 라이브러리는 kotlinx-serialization-json 하나.
- 러너 `FixtureConformanceTest`와 매니페스트 `android/core/logic/fixture-manifest.json`(SPEC 7.4 단말 열, `sunTimes`·`sha1`·`stringEscaping` 적용, `sound` `resourcePath` 제외). SPEC 7.1대로 목록·섹션 판정 수·모르는 섹션/연산/키를 검사하고 실패를 모아 보고한다.
  SPEC 7.3 러너 표, 계획 3.3(R1 반영 줄), AGENTS.md(`android/` 줄, fixture를 고칠 때 돌릴 러너), `android/README.md`에 반영.
- 검증(로컬, LXC, larmu-heavy): `:core:logic:test` 적용 스위트 전부 통과(경고 없음), `lint.py`(두 매니페스트)·`reference.py` 통과.
  변이 검사: 스위트마다 한 줄씩 16곳을 깨뜨려 각각 실패로 잡힘(1곳은 동작이 바뀌지 않는 변이: 기본값 null 필드는 원래 쓰지 않음). 되돌린 뒤 다시 통과.
- CI 손질(따로 커밋):
  - Robolectric android-all을 두 Android 잡에서 캐시(`.github/actions/gradle` 입력 `robolectric`). 키는 Robolectric 버전과 테스트가 쓰는 SDK 목록이고, 캐시가 없을 때만 단위 테스트를 `--rerun`해서 그 run이 jar를 받아 저장한다.
  - 흔들리던 테스트 3개 안정화:
    - `DesktopBasicsTest`: EDT가 늦으면 폴링 사이에 0→2가 돼 하나를 놓쳤다.
    - `DesktopSoundPort` 미리듣기: 교체된 미리듣기의 start가 새 것보다 늦게 도는 실제 경합. 동결 모듈의 운영 코드 수정.
    - 웹 `ringScreen` P1-2: 울림이 대화상자보다 먼저 도착할 수 있었다.
  - 캐시 끈 run 50742167308에서 셋 다 통과. 다른 흔들림 `BackGestureUiTest[desktop]`(shared UI 나머지 샤드) 1건이 새로 보였다(이번 변경과 무관, 미조사).
- 리뷰(Codex) 반려 수정(2026-12-21):
  - 로캘: `Instants.format`·`WallClock.minuteLabel`·`MinuteText`·UUID hex가 `%d`·`%02x`를 버리고 ASCII로 조립(ar-EG에서 아랍 숫자가 나와 회차 ID·wire가 기기마다 달라졌다). 러너의 `%02d`도 정리.
    `LocaleIndependenceTest`가 ar-EG·fa-IR·th-TH-u-nu-thai·hi-IN-u-nu-deva·tr-TR에서 모든 적용 fixture를 다시 돌린다.
  - 같은 participation: `applyServer`·`revokeSettled`·`base`·`accept`·`reject`가 응답의 알람·사용자가 confirmed와 정확히 같은지 먼저 본다(SPEC 5.3, fixture `answers-for-another-row-are-errors` 둘).
  - memberReducer: 철회로 거부된 effect도 횟수를 기록에 남기고, 적용 뒤 철회·재전달된 effect는 적용된 채로 둔다. 확정 SNOOZED와 그것이 확인한 일지 SNOOZE의 동점은 확정 값(끝·도착 시각)이 이긴다(옛 동작).
  - 수신 검사: 멤버십이 없는 그룹의 메시지는 봉투가 epoch를 생략해도 STALE `MEMBERSHIP_EPOCH`(새 섹션 `leftGroup`).
  - 병합 유효성: 분 단위 시각·정규 IANA 이름을 더하고 SPEC 5.7 목록을 닫음. SPEC 6.3(명령만 TTL 120초, `NOT_JSON_OBJECT`), 8절(입력 한도는 옛 구현에만 있음, Go G2 전에 결정).
  - 러너 구멍: 적용 섹션이 fixture에서 빠짐, `plan` 기대의 필수 키 없음, `check` 옆 `op`, ERROR 기대의 입력 해석 실패를 각각 실패로. `RunnerSelfTest`가 일부러 깨뜨린 fixture로 확인.
  - 옛 Kotlin 러너(`shared/conformance`, 테스트 전용): 결함이 드러나는 두 섹션(memberReducer `revokedRedelivery`, protocol `leftGroup`)을 매니페스트 skip으로 빼고(`Conformance.skippedSections`, `ConformanceTest`가 이 둘만 허용), ERROR 기대(`applyServer`·`revokeSettled`·`accept`·`reject`)와 만들 수 없는 병합 내용(유효성 판정만)을 읽게 함. 동결 도메인은 고치지 않음.
  - 검증(로컬, LXC): `:core:logic:test`(러너 자체 시험 5, 로캘 3, fixture), `:shared:jvmTest --tests ConformanceTest` 6/6, `:server:test --tests SharedConformanceTest`, `lint.py`·`reference.py`.
    변이 실행(구현 6곳을 한 번에 수정 전 동작으로 되돌림)에서 실패를 확인한 것: 멤버십 검사 → `leftGroup` 2건, 스누즈 동점 순위 → `confirmed-snooze-*` 2건, REVOKED 집계 → `revoked-snooze-still-counts`,
    병합 유효성(분 단위·IANA) → merge 3건, 같은 participation 검사 → consent·reconsent `answers-for-another-row-are-errors`, `%d` 시각 표기 → `LocaleIndependenceTest` 2건. 되돌린 뒤 다시 통과.
    수정 전 구현에서도 통과하는 것(지금 동작을 확정하는 fixture, 변이로 확인하지 않음): validator `in-group-epoch-omitted`·`state-ttl-is-not-a-command-ttl`, forwardCompat `notAnObject`·`notJson`, `revoke-outside-the-grant-is-remembered`, `revokedRedelivery`(덮어쓰기 변이는 만들지 않음).
  - 남은 것: `DesktopBasicsTest`는 첫 요청이 EDT에서 돌았는지를 따로 확인하지 못한다(셈만 본다). `BackGestureUiTest[desktop]` 흔들림은 미조사.
- 2차 리뷰 반려 수정(2026-12-21):
  - 옛 러너가 forwardCompat `notAnObject`·`notJson`을 fixture에서 읽어 각각 `FAILED NOT_JSON_OBJECT`인지 본다(전에는 하드코딩한 `[1]`만, 키가 빠지면 실패).
  - 기대한 오류·거부 안에서 입력을 읽던 곳을 밖으로 뺐다. 옛 러너: 병합(내용을 먼저 읽고, `ScheduleRule`·`WeekdaySet`이 유효성으로 거부하는 `IllegalArgumentException`만 "유효한 병합 없음"으로 인정), `grantLocally`·`base` 응답, occurrenceId `invalid`, forwardCompat 엄격 디코드, actionRequests `invalid`. Android 러너: occurrenceId `invalid`, decimal.
  - 시험: 옛 러너 `brokenInputsFailInsteadOfPassingAsRefusals`(forwardCompat 두 키 삭제, 병합 `mine` 삭제, `grantLocally` 모르는 종류, occurrenceId 입력 삭제), Android `RunnerSelfTest`에 occurrenceId 입력 삭제.
    수정 전 러너로 돌리면 다섯(옛)·하나(Android) 모두 실패 없이 지나가 시험이 실패했고, 수정 뒤 각각 실패로 잡힌다(로컬, `ConformanceTest` 7/7, `:core:logic:test`).
## Go 서버 G1 뼈대(2026-12-21, 브랜치 `server-go-g1`, server-go-plan 5절 G1)

- `server-go/`(모듈 `larmu.app/server`): 설정(`Config.kt`와 같은 환경 변수·기본값·검사, 빈 값은 없음, Kotlin `toBoolean`·`toInt`, Java base64), `JDBC_URL` → pgx 변환(pgjdbc 규칙, 못 맞추는 매개변수는 거부), pgx 풀 16(최소 1, READ COMMITTED),
  Flyway 기록 읽기 전용 확인(최신 성공 버전이 정확히 V13이고 실패 행이 없어야 기동, 마이그레이션은 하지 않음), `GET /api/health`·`/api/health/ready`, 공통 HTTP 동작(요청 ID·no-store·nosniff, ApiError 본문, 엄격 JSON, 본문 128Ki자, `X-Forwarded-For` 마지막 값과 HMAC 참조, Ktor식 404/405·경로 처리, slog JSON, 메시지 없는 오류 로그).
- 기준 동작은 로컬 Kotlin 이미지(`lets-alarm-server:local`)를 임시 PostgreSQL에 붙여 실측해 시험으로 옮겼다(헤더, HEAD·OPTIONS 405, `//api//health` 200·끝 슬래시와 `.` 404, 엄격 JSON 경계, 본문 제한이 길이 없는 본문에서 UTF-16 글자 수인 것). Go가 더 엄격한 차이(따옴표 숫자·불리언, `1e0`, `01`, 문자열 안 탭)와 직접 연결 때 주소 표기 차이는 `server-go/README.md` "알려진 차이"(G7 차이 목록 후보).
- 버전(착수 시 최신 안정판): Go 1.27.5, pgx v5.13.0, testcontainers-go v0.45.0. 실행 이미지 distroless static-debian13 nonroot에 uid 10001(Kotlin 이미지와 같아 기존 `revocations` 볼륨 그대로). Flyway CLI는 Kotlin `flyway-core` 11.8.2와 같은 마이너인 `flyway/flyway:11.8.1-alpine`(11.8.2 다중 아키텍처 이미지 없음). `encoding/json/v2`는 Go 1.27에서도 실험 플래그(기본 켜짐)라 쓰지 않았고, sqlc는 첫 제품 쿼리(G3)에서 들인다.
- 이미지 `deploy/server-go.Dockerfile`(amd64·arm64), migrate 초안 `deploy/compose.server-go.yaml`(Flyway 일회성 서비스 + Go 서버, compose.yaml 위에 덧붙임, 어떤 배포에도 안 씀). CI: `server-go` 잡(gofmt·`go mod tidy -diff`·vet·test·build, Flyway 실제 적용 시험 포함), image 잡에 Go 이미지 빌드와 `.github/ci/server-go-smoke.sh`(이미지 사용자·볼륨 권한, postgres → migrate V13 → healthy, 두 번째 migrate는 "up to date").
- CI 스모크가 arm64에서 3번 중 2번 실패해 원인을 찾았다(Go 서버 문제 아님): compose.yaml의 PostgreSQL이 PID 1이라 pgBackRest 비동기 archive-push 프로세스가 postmaster 밑으로 들어가고, stanza가 없는 스모크에서 103으로 끝나면 postmaster가 이를 백엔드 충돌로 보고 모든 연결을 끊고 다시 시작해 migrate 연결이 끊겼다. 스모크에만 `.github/ci/compose.smoke.yaml`(postgres `init: true`)을 덧붙이고, 스모크 동안 PostgreSQL 충돌 재시작이 있으면 실패하게 했다. (정정 2026-12-21: 처음에 운영도 같다고 보고했으나 틀렸다. 지금 운영(oracle, `compose.oracle.yaml`)에는 archive·pgBackRest가 없어 이 재시작이 없다. 같은 구성은 `compose.yaml`(개발·리허설·CI, oracle PITR 전환의 기준)에 있고, 거기에 `init: true`를 넣는 일은 `pg-init` 브랜치로 따로 했다.)
- 리뷰 반려(Codex) 수정: 64비트 decimal string을 `,string` 대신 전용 타입 `httpx.DecimalLong`으로 받는다(`"01"`·`"-1"`·`"null"`·2^63 거부, 경로가 붙은 오류, fixture `protocol.json` decimal 절로 시험, `,string`은 엄격 디코더가 패닉으로 막음). `JDBC_URL` TLS는 pgJDBC 42.7.5 jar를 직접 돌려 맞췄다: sslmode 대소문자 무관, 검사하지 않는 모드에서는 sslrootcert를 넘기지 않음(pgx는 require+sslrootcert를 verify-ca로 바꿈), verify 모드에 sslrootcert 없음·`system`·못 읽는 파일·DER은 기동 거부, pgx의 홈 디렉터리·PGSSL* 기본값은 명시 값으로 덮음. README에 TLS 지원 표, 알려진 차이 7~9(Content-Type 400, readiness 4초, `SUCCESSION_INACTIVE_DAYS` 넘침), G2~G7 항목 3개.
- 2차 리뷰 반려(Codex) 수정: pgx v5.13.0이 읽는 환경 변수 25개와 `$HOME` 파일을 전부 막았다(`internal/db/pgxpin.go`). TLS는 `sslcertmode=allow`·`sslpassword=''`를 더 명시하고, `PGTARGETSESSIONATTRS`·프로토콜 버전·`PGCHANNELBINDING`·`PGREQUIREAUTH`는 pgJDBC 기본값으로, `PGPASSFILE`은 `passfile=''`로, `PGDATABASE`는 `dbname`을 늘 써서, `PGAPPNAME`·`PGOPTIONS`·`PGTZ`는 시작 매개변수를 `JDBC_URL`의 것으로 바꿔 막는다. `PGSERVICE`는 기동 거부. SNI는 pgJDBC를 Java 17에서 돌려 잰 규칙(점이 있는 LDH 이름만, IP·점 없는 이름·`_`는 안 보냄)과 같게 정하고, verify-full의 호스트 검사는 `VerifyConnection`으로 옮겼다. 비ASCII·`1.2.3` 같은 호스트와 빈 URL `user=`는 기동 거부.
  시험(`tls_test.go`): 설정 필드 대신 실제 TLS 핸드셰이크로 검사 수준과 SNI를 판정한다. 24개 변수를 엉뚱한 값으로 두고 HOME을 채운 채 pgproto3로 만든 가짜 PostgreSQL 서버에 실제로 붙어 결과가 깨끗한 환경과 같은지 보고, 대조 시험으로 pgx만 쓰면 `PGSSLCERTMODE=require`에 연결이 실패하고 `PGSSLSNI=0`에 SNI가 빠짐을 보인다. 고정을 하나씩 빼는 변이 확인에서 결과를 바꾸는 고정은 모두 시험이 잡았다. README TLS 표의 pgJDBC 열(sslrootcert 없음 → `~/.postgresql/root.crt`, 빈 값 → 실패, `system` → 일반 파일)을 고치고 환경 변수 표를 더했다. `SUCCESSION_INACTIVE_DAYS`는 1..106751만 받는다(넘치기 전에 검사, `-1000000000`이 양수로 넘쳐 통과하던 것을 막음).

## fixture 입력 한도를 규칙으로(2026-12-21, 브랜치 `spec-limits`, 사용자 결정, Go G2 선행)

- SPEC 8절 "fixture에 없는 입력 한도"를 규칙으로 올렸다. 값은 옛 구현(동결 Kotlin `shared`) 그대로: 계획 창 0~366일(경과 시간, `from ≤ until`)·`next` 개수 0~100(3.2, `OccurrencePlanner`), eventId 기억 처음 본 순서로 최근 64개(4.2, `SeenEvents`), 알람 제목 1~80 code point(5.1, `AlarmDefinition`). 2.6 상수 표에도 넣고 8절 행은 지웠다.
- 경계 fixture: `plan`에 통과 경계(`window-exactly-366-days`·`window-empty`·`next-count-zero`·`next-count-100`)와 새 섹션 `invalid`(366일+1ms, 뒤집힌 창, 101개, -1개), 기대값은 `reference.py`가 한도 검사와 함께 만든다. `memberReducer`에 `event-memory-keeps-64`(64개 기억, 다시 온 것은 순서 그대로, 65번째에 가장 오래된 것을 잊고 그것이 다시 오면 STALE), reference.py의 serverState 재검사도 64개 기억으로 바꿨다. `revision` `edits`에 제목 80자·81자·빈 제목·이모지 80개·81개·결합 문자 81 code point(`expect: "ERROR"`, 상태 그대로), 손계산.
- 러너: Kotlin `shared/conformance`와 새 Android `android/core/logic` 러너가 `plan` `invalid`와 `edits`의 `ERROR`를 판정한다. 매니페스트는 둘 다 `plan` 전체 적용이라 바꾸지 않았다. server-go에는 아직 러너가 없다(G2).
- 새 Android 구현이 한도를 지키지 않아 고쳤다(`AlarmRules` 상수, `AlarmPlan.between`·`next` 거부, `MemberReducer` 기억 64개, `AlarmEdits.edit` 제목 검사). `android-r2`는 core/logic을 건드리지 않고, 편집 화면이 이미 제목을 80 code point로 막는다.
- 리뷰 반려 수정: `reference.py`가 datetime(마이크로초)으로 창을 재서 366일+1ns와 1ns 뒤집힌 창을 받던 것을 정수 나노초 비교로 고쳤다(계획의 버전 경계·질의 필터도, `parse_utc`는 나노초가 남으면 잘라 내지 않고 오류). `invalid`에 그 두 경우를 더했다. 두 러너의 `plan` `invalid`·`edits` `ERROR` 판정은 IllegalArgumentException(구현의 `require`)만 거부로 인정하고 다른 예외는 실패로 낸다(Kotlin `Ctx.rejects`, Android `Item.refusesInput`). `memberReducer`에 `epoch-rejected-event-stays-seen`(epoch로 거부된 eventId가 맞는 epoch로 다시 와도 DUPLICATE, 옛 `Member.kt` serverState 순서)을 더했다.
- 2차 반려 수정: 나노초 정수에서 epoch가 0이라 `reference.py`의 `if deleted:`가 epoch 삭제 경계를 빠뜨렸다. 있음 판정을 모두 `is not None`으로 바꿨고(삭제 경계·종료일·serverView·serverState 재검사), `plan`에 `deleted-at-epoch-zero`(기대 0개)를 더했다. 생성기는 삭제 경계 케이스 셋의 손계산 `plannedAt`(`PLAN_HAND`)과 다르면 멈춘다.

## Go G2 1단계: internal/domain 시간·계획과 fixture 러너(2026-12-21, 브랜치 `server-go-g2`)

- `server-go/internal/domain`을 SPEC.md와 fixture로 새로 썼다(동결 Kotlin은 동작 확인용으로만 읽음, 표준 라이브러리만): instant(RFC 3339, 나노초), decimal string, 날짜·벽시계·요일 비트셋, `LoadZone`(`""`·`Local`·오프셋 꼴 거부)과 벽시계 → instant(`ZoneBounds`로 틈은 전이 전 오프셋, 겹침은 이른 순간), 회차 계획(`Timeline.Plan`·`Next`·`OccurrenceAt`, 한도 366일·100개, 같은 순간은 늦은 날짜), 회차·effect ID(UUIDv5), revision guard·epoch·prune, 조건부 편집(제목 1~80 code point), 영수증, 승계, 소리 id. 입력 거부는 `ErrInvalidInput`을 감싼 오류.
- 러너 `conformance_test.go`와 매니페스트 `server-go/internal/domain/fixture-manifest.json`: 스위트 목록 대조, 섹션별 판정 수, 판정 키 엄격(읽지 않은 키·모르는 섹션·매개변수·op·kind는 실패), 입력 거부는 `ErrInvalidInput`만 인정. 적용: wallTimeToUtc, plan(`invalid` 포함), occurrenceId, sha1, stringEscaping, revision(`alarmSequences` 빼고, `edits` ERROR 포함), succession, sound(`constants`·`ids`). 2단계(memberReducer `serverView`, snoozeGate, consent, consentMatrix, protocol)는 매니페스트에 "G2 phase 2"로 표시.
- tzdb: 러너가 2025b 이상(`America/Coyhaique`)인지 먼저 확인. CI `server-go` 잡이 시스템 tzdb와 Go 내장 tzdb(1.27.5 = 2026c)로 러너를 두 번 돌린다. `time/tzdata` 임포트는 시스템 tzdb가 없을 때만 쓰여 버전 고정이 아니다(운영 이미지 선택은 G8).
- 변이 확인(로컬): 틈·겹침, 창 한도·뒤집힘, `next` 100, 버전 창 아래·위 끝, 삭제 경계, 같은 순간, 위조 버전, 비활성, 제목 바이트 세기, 거부 오류 종류, +1ms, 제목만 편집, 승계 30일, epoch null, UUID 버전 비트, 소수 초, prune 경계, 소리 id 65자, 영수증 결과 22개 모두 러너가 실패. fixture 복사본으로 모르는 키·섹션·매개변수, 64비트 수 표기, 32비트 문자열, 모르는 kind·op, 빠진 섹션, 스위트 목록 차이, 판정 수 부족도 실패하는 것을 확인.
- AGENTS.md 러너 목록, SPEC.md 7.3 표, fixtures README에 Go 러너를 더했다.
- 1단계 리뷰 반려 수정:
  - `ParseInstant`와 러너의 시각 읽기는 오프셋을 RFC 3339 범위(시 00~23, 분 00~59)로만 받는다(`+24:00`·`+09:60` 거부).
  - `LoadZone`은 Go 1.27.5 zoneinfo.zip(tzdb 2026c)에서 생성한 정식 이름 595개(`zonenames.go`, Zone과 backward 링크, `Factory`·`GMT±0` 제외)만 받는다. `localtime`·`right/…`·`posix/…`·경로 꼴은 거부된다. 옛 Kotlin과의 차이(`SystemV/*`는 Kotlin만, `EST`·`HST`·`MST`·`ROC`는 Go만 받음)는 `server-go/README.md`.
  - 러너가 엄격해졌다. 빈 섹션(배열·객체)은 실패이고, 승계 `role`과 effect `type` 같은 열거 입력도 모르는 값이면 실패다. `OccurrenceAt` 재조회는 ID·버전·시각·날짜를 모두 비교한다.
  - tzdb는 이름이 있는지로 판정하던 방식을 버렸다. 이제 러너가 쓴 시간대마다 Go의 찾는 순서로 실제 출처를 정하고, 그 출처의 버전(`tzdata.zi`, GOROOT `update.bash` `DATA=`)을 읽는다. 출처가 섞이거나, 버전을 모르거나, 2025b보다 오래되면 실패한다.
  - server-go-plan 2절의 "`time/tzdata` 임포트로 버전 고정"은 틀린 내용이라 고쳤다. 운영 tzdb 선택은 7절 아래에 G8 결정 대기로 적었다(권장: Go 내장본 지정).
- 일회성 규칙에 끝 날짜가 있으면 거부한다(SPEC.md 3.2 규칙 검사, 5.7):
  - `plan`에 새 섹션 `invalidRules`를 더했다. 경우는 일회성 + 끝 날짜, 같은 날 끝 날짜, 두 번째 버전만 해당, 끝 날짜 < 시작 날짜 네 가지다. `reference.py`가 `check_rule`로 거부를 확인하고 만든다.
  - 세 러너(Kotlin, Android, Go)가 이 섹션을 판정한다.
  - 새 Android `ScheduleVersion`이 일회성 + 끝 날짜를 받던 것을 고쳤다(core:logic `AlarmPlan.kt`만).
  - 옛 Kotlin은 원래 거부한다(`Schedule.kt:58-59`).
- 변이 확인(로컬, Go):
  - `OccurrenceAt`가 돌려주는 버전 +1이나 시각 +1초
  - fixture 복사본: 빈 `plan.invalid`, 빈 `revision.prune`, 승계 `role` `OWNER`, effect `type` `SNOOZED`, `invalidRules`에 유효한 규칙
  - `ZONEINFO`: 일부 시간대만 있는 디렉터리(출처 섞임), `tzdata.zi` 없는 디렉터리, `# version 2024a`
  - 모두 실패로 잡혔다.
- 2차 반려 수정(tzdb 판정): 이름이 있는지가 아니라 실제로 읽힌 데이터로 판정한다(`conformance_tzdb_test.go`).
  - Go 1.27.5 `LoadLocation`과 같은 순서·읽기·`LoadLocationFromTZData`로 첫 출처를 정한다. 그 앞에 Go가 건너뛸 꼴(깨진 TZif, 압축 항목 등)로 이름을 가진 출처가 있으면 실패한다.
  - 정한 출처의 데이터와 도메인이 쓰는 위치를 1900~2100년 구간 목록으로 비교한다.
  - 내장본은 `VERSION`이 같은 GOROOT의 zoneinfo.zip으로 대조한다(`cmd/dist` `mktzdata`가 그 zip을 넣는다).
  - 디렉터리의 버전 줄은 `tzdata.zi`가 쓰인 시간대와 `America/Coyhaique`를 담을 때만 믿고, 2025b 이상이라는 출처는 `America/Coyhaique`를 실제로 읽을 수 있어야 한다.
  - 자체 시험 `tzdbcheck_test.go`: 깨뜨린 출처 13가지는 실패, 정상 4가지는 통과한다.
  - 실제 `ZONEINFO`로 리뷰 재현 디렉터리, 잘린 TZif, 버전 줄만, 섞인 출처, 압축 zip을 돌려 러너가 실패하는 것을 확인했다(로컬).
  - server-go-plan에 더한 것: 3.2절 6에 시간대 이름 차이(`SystemV/*`, `EST`·`HST`·`MST`·`ROC`)의 양방향 읽기·편집 비교 시험, 4.2절 4에 리허설에서 저장된 `alarm_versions.zone_id`·`users.display_zone_id`를 Go 목록과 대조하고 처리 방침을 정한 뒤 전환하는 항목.

## Go G2 2단계: 서버 행동과 wire 형식(2026-12-21, 브랜치 `server-go-g2`)

- `internal/domain`에 SPEC.md 4.2·5.2~5.4·6.3을 새로 썼다(동결 Kotlin은 동작 확인용으로만 읽음):
  - 멤버 투영 `ProjectMember`, 게이트 `RemoteSkip`·`OwnAllowed`, 본인 행동 수락 `AcceptOwnAction`
  - participation 동의·scope, GROUP 전파 `FanOutGroupAction`, 응답 공개 `ViewResponse`·`ViewGroup`
  - wire 봉투·본문(`ALARM_UPSERT`·`STOP_OCCURRENCE`·`SYNC_FETCH_HINT`) 인코딩과 엄격 디코딩, FCM data·크기, hint 강등 `ForRecipient`, `Priority`, `DecodeActionRequest`(`actionId`는 소문자 UUID, `Actions.kt:201`)
- 매니페스트의 임시 skip을 지웠다. 적용: memberReducer `serverView`, snoozeGate, consent `policy`·`fanOut`·`visibility`·`groupView`, consentMatrix, protocol `golden`·`oversize`·`sizeBoundary`·`decimal`·`priority`·`actionRequests`·`instants`. 건너뜀은 기기 쪽 섹션뿐이고 이유는 매니페스트에 있다.
- 러너가 fixture 값에 더해 보는 것:
  - effectId를 러너 자체 UUIDv5로 다시 계산한다.
  - 수락이 아닌 본인 행동은 상태·게이트가 그대로이고, 입력 게이트를 바꾸지 않는다.
  - FCM 크기를 러너 방식으로도 잰다.
  - 행동 요청을 필드마다 비교한다.
  - 행동 요청·decimal의 목록이 비면 실패한다.
- 변이 확인(로컬):
  - 도메인 변이 76개는 모두 fixture 러너나 단위 시험이 잡았다.
  - fixture 러너만으로는 잡히지 않은 변이가 있다. 같은 결과를 내는 사례만 있거나 경계 사례가 없어서다.
    - SPEC 규칙 7개: 30일·5분 경계, TERMINAL·REVISION 순서, 본인 스누즈의 remote 수, PERSONAL·CONSENT 순서, 전파 없음 순서, TTL 만료 상한, 대상 정렬.
      SPEC 문장대로 `rules_test.go`에 단위 시험으로 적었다. 옛 Kotlin도 같다(`ActionGate.kt:82,92-93,100,172-182`, `Consent.kt:97-99`).
    - 후보 중복 거부도 `rules_test.go`가 확인한다. 다만 이것은 SPEC에 없고, Go가 덧붙인 일관성 검사다. 옛 Kotlin은 보지 않는다(README 알려진 차이 11).
    - hint가 떼는 필드 2개와 서버 디코더의 엄격성(모르는 필드, 중복 키, 뒤에 붙은 데이터, 채널 불일치, `actionId`)은 `protocol_test.go`에 적었다.
  - fixture 복사본 결함 28가지도 모두 실패로 잡혔다: 빈 섹션, 모르는 키·열거값·매개변수·섹션, 표기 오류, 라벨 불일치, 기대값 변경.
- 1단계 남은 이슈 두 가지:
  - tzdb 러너는 디렉터리의 파일을 Go `readFile`처럼 10 MiB까지만 읽는다. Go 1.27.5로 확인했다(정확히 10 MiB는 쓰고, 1바이트 더 크면 다음 출처를 씀).
  - `TestTzdbCheck`는 `CI`가 설정되면 건너뛰지 않고 실패하고, CI `server-go` 잡에 `-v` 단계를 더했다.
- 문서: `server-go/README.md`에 2단계, fixture가 가르지 못하는 규칙, 알려진 차이 10·11(이스케이프, 입력 일관성 검사), G4 메모를 적었다.
- 리뷰 승인 뒤 문서 정정:
  - README 알려진 차이 11을 바로잡았다. Kotlin도 participation의 `snoozeMinutes`와 GROUP scope 동의를 검사한다(`Consent.kt:40,42-43`). Kotlin이 보지 않는 것은 후보 중복과 `OwnState`·게이트의 음수·SNOOZED인데 `snoozeUntil` 없음이다.
  - README 차이 12를 더했다. Go participation은 GROUP scope 동의 위반을 받아들이지만, 판정 결과는 같다.
  - server-go-plan §3.2 8에 행동 요청 경로 전체 비교(G4)를, §4.2 5에 SNOOZED·`own_snooze_until IS NULL` 행 수 대조를 더했다.

## 새 Android 앱 R2 1부: 편집·저장·예약(2026-12-21, 브랜치 `android-r2`, native-migration-plan 2.4 R2)

- 범위: R2를 둘로 나눠 1부(편집·저장·예약)에서 리뷰를 받는다. 2부는 울림 FGS·울림 화면·스누즈·해제, Direct Boot 사본, 복구 수신기(부팅·시간 변경·권한), 주기 대사, 권한 안내·제한 알림, 디버그 울림 기록.
- `:core:data`: Room `larmu.db`(alarm, schedule_version, occurrence, occurrence_event, os_reservation, 스키마 내보냄). 편집은 `:core:logic`의 `AlarmEdits`(규칙이 바뀌면 새 버전, revision CAS), 시간대는 만든 때 기기 것으로 고정,
  일회성은 그 시각의 다음 날짜, 울린 일회성은 꺼진 것으로 보이고 켜면 다음 날짜로, 편집은 꺼진 알람을 켜지 않는다(FR-001, 옛 앱 동작과 같음). 회차 사건은 reducer가 받은 것만 저장해 다시 돌리면 같은 상태.
- `:core:alarm`: `AlarmEngine`이 알람마다 `Reconciler` 결정을 적용(다음 2회차 예약, 계획 밖 회차 영구 취소, 지연 울림·놓침·종료, 원하지 않는 예약 취소). 같은 부팅·시각·정확 여부면 다시 묻지 않음.
  `AndroidOsAlarms`는 `setAlarmClock`, 정확 권한이 없으면 `setAndAllowWhileIdle`(제한). PendingIntent 식별은 옛 앱과 같다. `AlarmReceiver`는 아직 울리지 않고 로그와 대사만 한다.
- 화면: `:feature:today`(목록, 남은 시간, 켜기·끄기, 저장 알림), 새 `:feature:edit`(시각, 반복, 이름, 스누즈 간격, 울림 방식, 알람음, 삭제). 문구는 모두 계약 문구, 시각·요일 표기는 기기 로캘과 12/24시간.
- 버전 추가(착수 시 최신 안정판): Room 2.8.5, kotlinx-coroutines-test 1.11.0, AndroidX Test core 1.7.0. 근거는 `android/README.md` 버전 표.
- 검증: LXC `:core:data` 8, `:core:alarm` 13, `:app` 4 통과. CI #51 17개 잡 초록(재실행 없음). redroid: 매일 알람 저장 → AlarmManager alarm clock 2건, 끄기 0건·켜기 2건(예약까지만, 울림은 2부). 기록 `docs/android-next-verification.md`.
- redroid 시작 때 실수로 이 LXC의 로컬 docker `redroid` 컨테이너(3개월 전 종료된 것)를 `docker start`했다. 곧바로 종료(129)돼 원래 상태와 같다. 실제 시험은 VM의 `redroid-gms-intel`로 했고 끝에 중지했다.

## 새 Android 앱 R2 1부 리뷰 수정(2026-12-21, 브랜치 `android-r2`)

- 리뷰 반려 3건과 작은 남은 이슈 2건. 2부는 시작하지 않았다.
- 강제종료 복구(PRD 6.3.10): 대사가 예약 기록만 믿고 같은 부팅이면 다시 묻지 않았다. 이제 `FLAG_NO_CREATE`로 PendingIntent가 아직 있는지 확인하고, 프로세스의 첫 대사는 모든 예약을 다시 묻는다(Android 14 이하는 강제종료 뒤에도 PendingIntent가 남아 확인만으로는 모른다).
- 저장 스낵바: 알림을 키로 둔 효과 안에서 먼저 소비해 키가 null이 되며 스낵바가 시작하자마자 취소됐다. 스낵바가 사라진 뒤 소비한다(`NoticeSnackbar`). 화면을 떠나면 돌아왔을 때 다시 보인다.
- 새 알람 시각: 07:00 대신 기기 현재 시각(분 단위, 2026-12-02 사용자 결정).
- 제한 표시는 검사 결과가 아니라 OS가 실제로 받은 방식으로 정한다(검사와 호출 사이에 권한이 사라져도 맞게). 원장 선기록 시험은 AlarmManager가 불릴 때 원장에 회차가 있는지 본다.
- 검증: LXC `:core:alarm` 17, `:feature:today` 4(새로), `:app` 5 통과, 변이 확인. redroid: 현재 시각으로 열림, 스낵바 보임, `am force-stop` 뒤 알람 0건 → 다시 열기 2건, 같은 프로세스 다시 열기는 요청 없음. 기록 `docs/android-next-verification.md`.

## 새 Android 앱 R2 1부 2차 리뷰 수정(2026-12-21, 브랜치 `android-r2`)

- 반려 2건: "프로세스 첫 대사는 모두 다시 예약"이 (1) 메모리 회수 뒤 새 프로세스에서 정상 예약을 바꿔 늦추고(AlarmManager는 새 트리거를 적어도 5초 뒤로 둔다), (2) 지연 트리거가 띄운 새 프로세스에서 같은 지연 울림을 다시 불렀다.
- 일괄 재예약은 직전 종료가 처리하지 않은 강제종료일 때만(API 30+ `getHistoricalProcessExitReasons`의 `REASON_USER_REQUESTED`, 처리한 종료 시각은 기기 보호 SharedPreferences), Android 10은 프로세스마다. 이때 PendingIntent가 있으면 트리거가 지났거나 1분 안인 예약은 바꾸지 않는다(같은 사유가 최근 앱 밀어 닫기에도 쓰임). 그 밖의 종료 뒤에는 `FLAG_NO_CREATE` 확인만 믿는다.
- 수신기는 받은 회차 ID를 대사에 넘기고, 대사는 그 회차를 이미 된 시각으로는 다시 묻지 않는다. 시험이 로그를 바꿔 끼울 수 있게 `EngineLog` 바인딩을 `EngineLogModule`로 나눴다.
- 검증: LXC `:core:alarm` 25, `:app` 6 통과, 변이 9가지 모두 시험에 걸림. redroid: 강제종료 → 다시 열기 2건(`PENDING_INTENT_GONE`, `suspect=FORCE_STOPPED`), 신호 종료 → 다시 열기는 요청 없음. 기록 `docs/android-next-verification.md`.


## 새 Android 앱 R2 1부 3차 리뷰 수정(2026-12-21, 브랜치 `android-r2`, Hard problems)

- 반려: 처리한 강제종료를 종료 기록의 벽시계 시각으로 기억해(`ProcessExits`), 시계를 뒤로 돌린 뒤의 강제종료를 이미 처리한 것으로 봤다.
- 설계를 처음부터 다시 봤다. 종료 사유 `REASON_USER_REQUESTED`는 강제종료와 최근 앱 밀어 닫기를 가르지 못하고(그래서 1분 보호가 필요했다), API 29에는 없고, 처리 여부를 따로 기억해야 한다. 종료 기록의 식별 정보(pid·시각·사유 묶음)로 바꿔도 이 셋은 남아 택하지 않았다.
- 대신 JobScheduler 감시 작업(영속 아님, 10년 뒤, 실행되지 않음): 강제종료(AOSP는 `ACTION_PACKAGE_RESTARTED`에서 그 앱의 알람과 작업을 함께 지운다)와 재부팅이 지운다(4차 리뷰에서 바로잡음: 앱 비활성화·삭제도 지운다). 없으면 알람도 없으니 곧 울릴 것까지 다시 묻고, 모두 물은 뒤에만 다시 건다. 기억할 처리 여부도 시각도 없고 API 29~35+가 한 길이다.
- 그 밖의 증거: PendingIntent 없음(그대로), 다음 알람 시계가 우리 것보다 늦거나 없음(새로), 1분 넘게 지난 정확 알람 시계에 전달 기록 없음(새로). 증거 없이 기록만 바뀐 예약은 트리거 앞뒤 1분 밖에서만 다시 묻는다. 전에는 바뀐 기록을 보호 없이 다시 물어, 같은 시각 두 알람 중 하나의 트리거를 처리하는 대사가 다른 알람의 전달 중인 트리거를 지연 울림으로 다시 걸었다(두 번 옴).
- 전달: 메모리의 회차 ID 비교 대신 예약에 `delivered_at`을 적는다(다른 프로세스, 재부팅·강제종료·시계 되돌림 뒤에도 다시 묻지 않음). Room 스키마 버전 1을 그대로 고쳤다(R6 전 규칙).
- 검증: LXC `:core:alarm` 33(엔진 26·Robolectric 7), `:app` 7, `test` 전체 통과, 변이 24개 모두 시험에 걸림. redroid(Android 15): kill·`am stop-app`·최근 앱 밀어 닫기(트리거 11초 전) 뒤 알람 객체 그대로, 강제종료(트리거 39초 전 포함) 뒤 같은 시각으로 다시 예약되고 트리거가 제때 한 번 옴. 시계 되돌리기는 redroid에서 못 함(VM 커널 시계 공유). 기록 `docs/android-next-verification.md`.
- 2부가 맞물릴 것: 부팅·`MY_PACKAGE_REPLACED`·Android 15의 정지 해제 뒤 `BOOT_COMPLETED`·정확 알람 권한 허용 방송은 모두 `reconcileAll(원인)`만 부르면 된다(증거로 판단, 원인으로 판단하지 않음). 울림은 같은 회차의 두 번째 트리거를 한 울림으로 다뤄야 한다(시계를 앞으로 돌린 순간 등). DE 대사는 전달 기록을 CE와 맞춰야 한다. WorkManager를 넣으면 작업 ID 범위를 감시 작업 ID 아래로 둔다.

## 새 Android 앱 R2 1부 4차 리뷰 수정(2026-12-21, 브랜치 `android-r2`, Hard problems)

- 반려 2건, 둘 다 "사라졌다는 증거"를 너무 넓게 써서 정상 예약을 바꿨다(5초 넘게 늦어짐).
  - 다음 알람 시계를 모든 예약에 적용했다. Android 12에서 정확 권한을 회수하면 07:00 부정확 예약까지 바뀌었다.
  - 감시 작업 등록 거부 뒤의 일반 재시작을 강제종료로 봤다.
- 다음 알람 시계는 정확 알람 시계 예약에만, 예약마다 적용한다. 다음 알람 시계를 읽은 때보다 5초 넘게 남은 우리 것보다 다음 알람 시계가 늦거나 없으면 그것만 다시 묻는다. 부정확 예약은 PendingIntent 없음 같은 직접 증거로만 다시 묻는다.
- 감시 작업을 건 부팅 번호를 원장 `engine_state`에 적고, 거부되면 지운다. 이 부팅에 선 적 없는 감시 작업이 없는 것과 JobScheduler 무응답은 증거가 아니다. 무응답 때 1분 넘게 남은 것을 다시 묻던 것도 없앴다. Room 스키마 버전 1을 그대로 고쳤다.
- 정확 권한(같은 시나리오의 빈틈, 새 증거): 정확 권한이 지금 없으면 정확 알람 시계 예약을 모두 다시 묻는다. 회수하면 OS가 앱의 정확 알람을 모두 취소한다. 전에는 다른 앱의 더 이른 알람 시계가 가리면 1분 안 회차가 남아 울리지 않을 수 있었다.
- 문구: 감시 작업은 강제종료·재부팅뿐 아니라 앱 비활성화·삭제로도 지워진다(README, 주석, 3차 기록).
- 검증:
  - LXC: `:core:alarm` 41(엔진 34), `test` 전체 통과. 변이 33개 중 31개가 시험에 걸렸고, 살아남은 2개는 이중 장치다(부팅 번호 확인, 2부의 다시 울림에서만 닿는 전달 조건).
  - redroid(Android 15): kill 뒤 30초 전 재시작은 4건 모두 그대로였다. 거부 상태를 흉내 낸 재시작(감시 작업 취소 + 기록 비움)도 그대로였다. 비활성화는 감시 작업만 지우고 알람은 남겼고, 다시 켜면 모두 다시 묻는다(문서화한 비용). 강제종료 뒤에는 다시 예약했고, 트리거는 매번 한 번씩 왔다.
  - 정확 권한 회수는 API 35에서 재현할 수 없다(`USE_EXACT_ALARM`). 기록은 `docs/android-next-verification.md`.

## 새 Android 앱 R2 1부 5차 리뷰 수정(2026-12-22, 브랜치 `android-r2`, Hard problems 2차)

- 반려: 4차의 "정확 권한이 없으면 알람 시계를 모두 다시 요청"이 살아 있는 정확 예약을 부정확으로 바꿨다. API 31·32에서 `canScheduleExactAlarms()`는 회수(정확 알람 모두 취소, 프로세스 종료)뿐 아니라 배터리 최적화 예외 해제(취소 없음)로도 false가 된다.
- AOSP 12~16 `AlarmManagerService`와 `PendingIntentController`로 판단: 둘을 가를 공개 증거가 없다. 허용 방송만 있고 회수 방송은 없다. 감시 작업은 둘 다 그대로다. 프로세스 종료는 프로세스가 없었으면 기록이 없다. 다음 알람 시계는 다른 앱에 가려진다. 상태를 적어 두고 견주면 회수 뒤 다시 허용한 이력에 속는다.
  PendingIntent는 회수가 취소하지는 않지만 시스템이 약한 참조로만 갖고 있어, 알람과 프로세스가 사라지면 얼마 뒤 거둬진다. 없으면 증거(기존 규칙)이고, 아직 있다는 것은 증거가 아니다. API 33+는 `USE_EXACT_ALARM`이라 해당 없다.
- 설계(ADR 0035): 규칙을 더하지 않고 "권한 없음 = 증거"를 뺐다. 부정확 알람에 자기 PendingIntent(요청 코드 2)를 줘서 알람 시계를 교체하지 않게 하고, API 31·32에서는 알람 시계와 함께 요청한다(`BOTH`). 권한이 없을 때 대사는 OS에 요청하지 않고 원장만 `INEXACT`로 고친다. 알람 시계만 있던 기록에는 부정확 알람을 곁에 더한다. 권한이 돌아오면 기존 "기록이 계획과 다름" 규칙이 알람 시계를 다시 요청한다.
- 전달 기록을 시각으로 맞췄다. 한 회차에 트리거가 둘이 되면서, 스누즈를 요청한 뒤 도착한 앞 시각의 트리거가 스누즈 예약에 전달 기록을 남길 수 있었다(그 뒤 강제종료·재부팅을 복구하지 못함). 트리거가 요청된 시각(extra `at`)을 싣고, 원장은 그 시각의 예약에만 적는다.
- 전체 점검(강제종료, 시계 되돌리기, 감시 작업 거부, 정확 권한, 절전 예외, 트리거 중복, API 29~36): 새로 고칠 빈틈은 위 전달 기록 하나였다. 남는 것은 문서에 적었다(README 로컬 알람, ADR 0035 "받아들인 것").
- 검증: LXC `:core:alarm` 58(엔진 46·Robolectric 12, API 30·31·32·35), `:core:data` 8, `:app` 7. 변이 29개 모두 시험에 걸림. 시험의 가짜 OS는 권한 검사 답과 예약 상태를 따로 움직인다. CI #77 17개 잡 초록(`desktop` 잡은 플러그인 다운로드 실패로 한 번 다시 돌림).
  Android 12 에뮬레이터는 VM 디스크 가드(여유 9.84GiB, 기준 10GB) 때문에 못 돌렸다. 대신 redroid(Android 15)에 시험용 빌드(`SCHEDULE_EXACT_ALARM`만, 쌍을 모든 API에서)를 올려 확인했다: 회수(알람 시계만 사라짐, 프로세스 종료)와 예외 해제(아무것도 안 사라짐), 두 경우의 대사(요청 0건), 검사가 false인 채 살아 있는 알람 시계의 정시 트리거와 51초 뒤 부정확 트리거(한 번만 기록),
  회수 뒤 앱을 열지 않았을 때 부정확 알람이 죽은 프로세스에 트리거를 전달하는 것(창의 끝, 2분 2초 늦음), 회수 뒤 대사 없이 다시 허용했을 때 PendingIntent 증거로 쌍을 다시 요청하는 것. 출시 설정 그대로는 알람 시계 하나·트리거 한 번, 프로세스 종료 뒤 요청 0건, 강제종료 뒤 다시 요청. 기록은 `docs/android-next-verification.md`.
- PRD: 6.3.3 "PendingIntent는 회차 식별자별 유일"이 "회차와 예약 방식별 유일"이 된다. 문구 개정은 사용자 확인 대기(ADR 0035, 보고에 적음).
- 2부가 맞물릴 것:
  - `ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`를 받으면 `reconcileAll`만으로는 부족할 수 있다. 회수 뒤 대사 없이 다시 허용한 경우 기록이 `BOTH`인 채 알람 시계만 사라져 있고, 그 PendingIntent가 아직 거둬지지 않았고 다른 앱에 가려지면 알 수 없다. 이 방송에서는 이 부팅의 알람 시계 예약을 트리거 1분 밖에서 모두 다시 요청해야 한다(방송을 받았다는 것을 원장에 먼저 적어 대사가 끝나기 전에 죽어도 다음 대사가 이어 가게).
  - API 31·32에서는 울림마다 트리거가 두 번 올 수 있다(회차가 끝나 대사가 예약을 치우면 두 번째는 오지 않는다). 울림 시작은 회차당 한 번이어야 하고, 두 번째 트리거는 첫 번째 처리가 죽었을 때의 복구로 쓸 수 있다.
  - 정확 권한 검사가 false여도 알람 시계의 트리거는 올 수 있다(예외만 해제된 경우). FGS를 시작할지(ADR 0016 "정확 권한이 없으면 FGS 없음")는 검사 결과가 아니라 어느 예약의 트리거인지로 정할 수 있게, 필요하면 두 PendingIntent의 extras로 구분한다.
  - 부정확 알람은 창의 끝(최대 1시간)에 올 수 있어 늦은 울림 10분을 넘기면 놓침으로 기록된다(redroid에서는 두 번 다 창의 끝에 왔다). 제한 알림의 문구와 시점을 여기에 맞춘다.
  - R5: 옛 앱의 부정확 예약은 요청 코드 0이다. 새 앱이 그 회차를 요청하거나 취소하면 함께 지워진다(권한 없이 요청할 때는 시각이 같은 기록이 없으므로 취소).
  - 회차당 OS 예약이 둘이라 앱당 한도 500(PRD 6.3.2 "예약 상한 부하 시험")에 절반의 알람 수에서 닿는다. 부정확 알람이 거부되면 알람 시계만 남기도록 해 두었다.
## Go G3 1단계: 가입·세션과 비교 시험 틀(2026-12-22, 브랜치 `server-go-g3`)

- 라우트: `POST /account/enroll`, `GET /account/profile`, `POST /devices`, `POST /sessions/web`, `GET /sessions/csrf`, `POST /sessions/reauth`·`refresh`·`revoke`.
  - principal(Bearer·쿠키·CSRF·Origin·`X-Expected-User`), 403·429 감사 기록, 멱등 영수증, 요청마다 READ COMMITTED 트랜잭션 하나(40001·40P01은 3회까지)를 Kotlin(`Routes.kt`, `Accounts.kt`, `Core.kt`, `Db.kt`)대로 옮겼다.
  - 쿼리는 sqlc v1.31.1(`internal/store`, 스키마는 Flyway SQL 그대로), CI `server-go` 잡에 `sqlc diff`와 태그 붙은 코드의 `go vet`를 더했다.
  - 인증 검증기는 `disabled`·`dev-insecure`만. `firebase`는 2단계까지 기동 거부.
- 비교 시험 틀(계획서 3.2, `server-go/parity`, `-tags parity`):
  - Go는 `-tags testhooks` 빌드, Kotlin은 시험 소스 `ParityServer.kt`(+ Gradle `:server:parityClasspath`). 둘 다 실제 배선 위에 127.0.0.1 제어 포트만 더했다. 운영 바이너리에는 없고 production이면 기동 거부.
  - 실행마다 Flyway 템플릿 DB의 사본, 두 서버에 같은 무작위 마스터 키, K·G와 중간에 서버를 바꾸는 KG·GK.
  - 정규화는 무작위 값에 등장 순서로 이름을 붙이고, 해시·HMAC·감사 참조는 같은 키로 다시 계산해 맞을 때만 바꾼다. 끝난 DB의 암호문은 두 서버가 모두 열어 봐서 같아야 한다.
  - 시나리오 8개: enroll, devices, web, reauth, refresh, revoke, rate-limit, zone-names(알려진 차이).
- CI 첫 실행(run 50835294629): 7개 중 6개가 Kotlin과 글자까지 같았다. `web`에서 지우는 쿠키의 `Max-Age=0` 차이가 나와 Go를 맞췄다.
- 단위 시험: dev-insecure 토큰, 이름·로캘·trim·take 규칙, 쿠키 형식·파싱, 속도 제한, 암호화 형식, 운영 빌드에 갈고리 없음.
- README: 구성·버전(sqlc, google/uuid)·비교 시험 절, 알려진 차이 13~16(Unicode 판, 짝 없는 서로게이트, 쿠키 디코딩, firebase 기동 거부).
- 1단계 반려 수정(리뷰 3건):
  - 정규화: 해시·HMAC·감사 참조의 이름에 입력의 원래 글자를 쓴다(이름 없는 입력을 `?`로 가리지 않음). 무작위 UUID는 버전 4·RFC 변형만 `uuid4#n`으로 바꾸고, 버전 5는 다시 계산해 맞을 때만 `<uuid5:occurrence(…)>`, 그 밖의 UUID는 그대로 둔다. 합성 입력 자체 시험 2개를 넣고, 고치기 전 동작으로 되돌리면 둘 다 실패하는 것을 확인했다.
  - 알려진 차이: 교환 하나로 좁혔다(`parity/known.go`). 시간대 이름 17개를 이름마다 받는 서버·거부 상태와 코드(400 `INVALID_REQUEST`)·받는 쪽이 쓰는 행 수(`users` 1, `audit_events` 1)로 고정하고, 대조 값(`Asia/Seoul`) 실행과 비교해 나머지 차이는 모두 실패로 본다. 판정의 합성 입력 시험 13가지, 판정을 하나씩 빼면 해당 시험이 실패하는 것을 확인했다. 저장된 값을 다른 서버가 읽는 경로는 엄격한 교차 시나리오 `zone-stored-by-kotlin`(K·KG)·`zone-stored-by-go`(G·GK)로 나눴다. 덤프의 암호문 수와 갈고리가 연 수가 같은지도 본다.
  - 가입 로캘: JDK 17 `Locale.forLanguageTag` 규칙(`und`는 소문자만, extlang, 옛 태그, 대소문자)으로 맞췄다. OpenJDK 17.0.19 실측 60개 표를 시험으로 두고, 비교 시나리오 `locales`를 더했다.
- 1단계 2차 반려 수정(리뷰 2건):
  - 알려진 차이 판정: 받는 서버가 보낸 값을 응답의 선언한 필드(`displayZoneId`)와 선언한 열(`users.display_zone_id`)에 그대로 지켰는지 치환 전에 먼저 본다. 대조 실행도 대조 값을 지켜야 한다. 전에는 보낸 값 대신 대조 값을 저장해도 치환하면 같아져 통과했다. 교차 시나리오 `zone-stored-by-*`는 단계마다 응답과 DB 값을 직접 단언한다(`S.Stored`). 기존 계정에 다시 가입해도 시간대는 그대로라는 것도 단언한다(`Accounts.kt:191-198`). 합성 입력 6가지와 설정 검사 2가지를 더했고, 판정을 빼면 해당 시험이 실패한다. Go가 `EST`를 `Asia/Seoul`로 저장하게 일부러 깨뜨리면 `zone-known/EST`와 `zone-stored-by-go`가 실패하는 것도 확인했다.
  - 암호문 세기: 덤프 전체를 문자열로 찾지 않고 목록의 열(`parity/ciphers.go`)만 읽어 갈고리와 같은 키로 모은 뒤, 갈고리가 연 것과 집합으로 비교한다. 스키마의 bytea 열과 목록이 어긋나면 시작할 때 실패한다(목록에서 열 하나를 빼 확인).
  - G4 몫으로 기록: 회차·effect ID의 v5 이름이 정규화의 재계산 후보에 없다(README "G2~G7에서 다룰 항목").

## pgBackRest 고정 버전 2.59.3 → 2.60.2(2026-12-22, 브랜치 `pgbackrest-bump`)
- PGDG bookworm 저장소에서 `2.59.3-1.pgdg12+1`이 빠져(남은 것은 2.60.0~2.60.2) CI 이미지 잡 두 개가 모든 브랜치에서 실패했다. `deploy/postgres-pitr.Dockerfile`을 `2.60.2-1.pgdg12+1`로 올렸다. 운영 oracle은 pgBackRest를 쓰지 않으므로(`compose.oracle.yaml`, PITR 꺼짐) 개발·리허설·CI 이미지만 바뀐다.
- 릴리스 노트(2.60.0~2.60.2) 확인: 우리가 쓰는 명령(`stanza-create`·`stanza-upgrade`·`check`·`backup --type=full|diff`·`info --output=json`의 `label`·`stop`·비동기 `archive-push`·`restore --type=time --target-action=promote`)과 `pgbackrest.conf` 옵션에 이름·형식 변경이 없다. 2.60.0의 중요 변경(페이지 체크섬이 틀리면 restore·expire가 오류, `checksum-page-error`)은 데이터 체크섬이 켜진 클러스터에만 해당하는데, 우리 postgres 17은 `data_checksums=off`(initdb 기본)라 해당 없다. 2.60.2는 PostgreSQL 17 이상에서 동시 WAL 전환 뒤 `check`가 시간 초과하던 문제(`pitr-loop.sh`의 매시 `check`)와 비동기 archive-push의 다중 저장소 오류를 고쳤다.
- 로컬 확인(LXC, 시험용 이름·볼륨, 끝나고 지움): 2.59.3 이미지로 stanza·`check`·전체 백업을 만든 저장소와 데이터를 2.60.2 이미지가 이어받아 `pitr-loop.sh`의 stanza 줄·`check`·차등 백업·`pitr-health.sh`(ok)를 통과했고, 2.60.2로 시점 복구한 클러스터에 T 시점의 행만 남았다(10행).

## 새 Android 앱 R2 1부 6차 리뷰 수정(2026-12-22, 브랜치 `android-r2`, Hard problems 2차)

- 반려 둘(ADR 0035 설계 리뷰). 5차의 절전 예외 오인은 해결로 확인됐다.
  (1) 쌍의 한쪽만 사라져도 양쪽을 다시 요청했다. 알람 시계의 PendingIntent만 거둬진 채 트리거 2초 전에 대사가 돌면 살아 있는 부정확 알람까지 교체돼 5초 뒤로 밀린다.
  (2) AlarmManager 한도 500의 `IllegalStateException`이 대사 밖으로 나갔고, 쌍 때문에 알람 125개에서 닿았다.
- PRD 개정 18(사용자 결정, 6.3.3 "회차 식별자와 예약 방식별 유일, 회차당 최대 둘, 울림은 한 번")을 받으려고 master를 병합했다(충돌은 이 파일뿐이고 양쪽 절을 모두 뒀다). ADR 0035의 상태를 "채택(PRD 개정 18)"로 고쳤다.
  코드 커밋을 올린 뒤 위 pgBackRest 수정을 받으려고 한 번 더 병합했다(바뀐 것은 `deploy/postgres-pitr.Dockerfile`과 이 파일).
- 설계(ADR 0035 결정 1·2·6): 규칙을 회차 단위에서 알람 단위로 내렸다. 어댑터는 알람 하나를 요청하거나 취소하는 호출만 갖고, 엔진은 알람 시계와 부정확 알람이 서 있는지를 따로 판단해 사라진 쪽만 요청한다. 기록이 같은 트리거의 것이면 아무것도 취소하지 않는다.
  원장 기록은 서 있는 알람을 말한다(`ALARM_CLOCK`·`INEXACT`·`BOTH`·`FAILED`, 스키마 변경 없음).
  회차를 새로 묻는 경우(이 부팅의 기록 없음, 감시 작업 없음, 알람 시계가 1분 넘게 지났는데 전달 없음, 다른 트리거)는 그대로다. 다른 트리거가 1분 안일 때 기다리는 조건만 "두 알람이 모두 사라졌다는 증거가 없으면"으로 맞췄다.
- 쌍을 줄였다: API 31·32에서 1분 넘게 남은 회차 가운데 가장 이른 것과 그 뒤 2시간까지의 회차에만 부정확 알람을 곁에 둔다.
  근거: 회수 뒤 대사가 없어도 그 회차의 부정확 알람은 오고(최대 1시간 늦게), 그 대사가 나머지 회차에 부정확 알람을 건다. 그 대사보다 먼저 시각이 되는 회차만 자기 것이 필요하다. 트리거마다 대사가 돌아 다음 회차가 기준이 된다. OS 예약은 알람당 4에서 2 + 가까운 회차 수가 된다.
  "한도에 가까우면 쌍을 포기"는 택하지 않았다. AlarmManager가 가진 수는 물을 수 없고, 먼 회차의 쌍은 한도와 먼 때에도 쓸모가 없다.
- 한도: 어댑터가 `SecurityException`은 `NOT_ALLOWED`, 그 밖의 거절(`IllegalStateException` 포함)은 `REFUSED`로 돌려주고 그 요청으로 생긴 PendingIntent를 지운다. 엔진은 필요 없어진 예약을 먼저 지우고 이른 회차부터 묻는다.
  알람이 하나도 서지 못한 회차는 `FAILED`로 적고 실패 목록에 넣으며(저장 직후면 "예약 실패") 대사마다 다시 묻는다. AOSP 10~16에서 한도 검사는 옛 알람을 지우기 전이라 교체도 거절된다. 가짜 OS와 Robolectric shadow도 그렇게 만들었다.
- 변이 확인에서 살아남은 규칙 하나를 뺐다: 기록에 있던 부정확 알람이 사라지면 필요 없어도 다시 요청하던 것.
- 검증: LXC `:core:alarm` 79(엔진 63·Robolectric 16, API 30·31·32·34·35), `:core:data` 8, `:app` 7, `:core:logic` 13. 변이 55개 모두 시험에 걸림(최종 트리). 가짜 OS는 권한 검사 답, 두 알람과 각각의 PendingIntent, 한도, 거절을 따로 움직인다. CI #84는 15개 잡 초록에 이미지 잡 둘이 pgBackRest 고정 버전 때문에 실패했고(이 변경과 무관, 위 절), master를 한 번 더 병합한 뒤의 #85는 17개 잡 모두 초록이다. 에뮬레이터·redroid·실기기는 이번에 돌리지 않았다(Android 12 확인과 한도 실측은 `docs/android-next-verification.md`의 남은 확인).
- 받아들인 것(ADR 0035): 먼 회차에는 쌍이 없어 회수 뒤 기준 회차의 대사가 죽으면 다음 대사까지 비는 것, 같은 트리거의 기록에서는 필요 없어진 부정확 알람도 취소하지 않는 것, 한도에서 먼저 서 있던 먼 예약이 자리를 지키는 것(그 뒤 저장한 더 이른 알람이 "예약 실패").
- 사용자 결정으로 올릴 것(TASKS.md는 오케스트레이터가 고친다): 한도를 넘는 알람 수의 정책. 무료 플랜 한도(개인 100, 그룹 10개 × 50)는 알람당 2회차만으로 500을 넘을 수 있다. 가까운 회차를 위해 먼 예약을 밀어낼지, 미리 거는 회차 수를 줄일지를 PRD 6.3.2의 부하 시험과 함께 정해야 한다.
- 2부가 맞물릴 것(5차 목록에서 달라진 것):
  - 권한 허용 방송: 회수 뒤 대사 없이 다시 허용한 경우 기록은 알람 시계를 말하는데 실제로는 없다. 이제 먼 회차는 부정확 알람도 없으므로, 이 방송에서 이 부팅의 알람 시계를 트리거 1분 밖에서 모두 다시 요청하는 일이 더 중요해졌다.
  - 울림 시작은 회차당 한 번(PRD 6.3.3 개정 18). 쌍은 가까운 회차에만 있지만, 곁에 더한 부정확 알람은 어느 회차에나 있을 수 있다.
  - `FAILED` 기록과 실패 목록을 울림 준비 화면과 제한 알림에서 어떻게 보일지. 지금은 저장 직후의 "예약 실패"뿐이다.
  - 부팅·주기 대사가 들어오면 기준 회차의 대사가 죽었을 때 비는 시간이 주기 점검 간격으로 줄어든다.

## 새 Android 앱 R2 1부 7차 리뷰 수정(2026-12-22, 브랜치 `android-r2`, Hard problems 2차)

- 반려 하나(재리뷰). 6차의 "쌍 가운데 사라진 쪽만 다시 요청"과 "한도 예외 처리"는 확인됐다.
  교체 요청이 거절되면 살아 있는 기존 예약을 앱이 취소했다. 07:00 부정확 예약이 전달되지 않은 채 07:02에 대사가 돌면 `PLANNED`를 `LATE`로 바꾸려 하고, 한도에 걸리면 AlarmManager는 옛 알람을 그대로 두는데 엔진이 그것을 취소하고 `FAILED`로 적었다.
- 설계(ADR 0035 결정 5·6): 받아들여지지 않은 요청은 아무것도 바꾸지 않은 것으로 다룬다.
  - 엔진: 회차를 새로 요청했는데 새 트리거로 알람이 하나도 서지 못하면 아무것도 취소하지 않는다. 이 부팅에 요청해 아직 전달되지 않은 기록은 옛 트리거 그대로 두고 아직 서 있을 수 있는 알람만 말하게 한다(기존 증거 그대로, 1분 넘게 지난 알람 시계와 강제종료 뒤의 알람은 제외). 하나도 없을 때만 `FAILED`다. 대사마다 새로 요청하고, 그 전에 옛 알람이 오면 그 기록에 전달로 적힌다.
    새 트리거로 하나라도 서면 전과 같이 서지 못한 쪽의 옛 알람을 취소한다. 한쪽만 받아들여진 경우(알람 시계는 서고 부정확 알람의 교체는 거절)에 거절된 쪽을 남기는 길도 봤지만 택하지 않았다. 회차에는 이미 새 트리거의 알람이 있고, 남기면 원장에 없는 알람이 한도의 자리를 쓴다.
  - 어댑터: PendingIntent가 이미 있으면 그것으로 먼저 요청하고 받아들여진 뒤에만 extras를 고쳐 쓴다. 리뷰가 짚지 않은 틈이었다. extras를 먼저 고치면 거절돼 남은 옛 알람이 새 트리거의 종류·시각을 싣고 와서, 남긴 기록의 시각과 맞지 않는다(AOSP `PendingIntentController.getIntentSender`, `PendingIntentRecord.sendInner`).
  - 규칙 수: 어댑터 계약은 "거절은 아무것도 바꾸지 않는다" 하나로 줄었고, 엔진에는 남긴 기록이 말할 알람을 정하는 판단 하나(`stillHeld`)가 늘었다. 이 판단이 없으면 강제종료 뒤 거절된 예약이 서 있는 것으로 남는다(변이로 확인).
- "먼 회차는 알람 시계 하나"의 근거가 조건부라는 지적을 ADR "받아들인 것"에 적었다. 기준 회차의 부정확 알람이 창(1시간)보다 더 밀리는 경우는 백그라운드 제한, 앱 대기 버킷 할당량, Doze·배터리 세이버 할당량이다(AOSP 12~16 대조).
  쓰다가 사실 하나를 고쳤다: S 이상 대상 앱의 부정확 allow-while-idle 알람은 `FLAG_ALLOW_WHILE_IDLE_COMPAT`을 받아 대기 버킷 예외가 아니다(Rare 버킷이면 한 시간에 하나). 시험 둘로 고정했다: 창의 끝(1시간)에 오면 먼 회차에 알람이 걸리고, 더 밀려 먼 회차의 시각을 15분 넘기면 놓침으로 기록된다.
- 검증: LXC `:core:alarm` 95(엔진 76·Robolectric 19), `:app` 7, `:core:data` 8·`:core:logic` 13(입력 그대로라 UP-TO-DATE). 변이 71개 모두 시험에 걸림(6차의 55개와 새 16개, 코드 커밋과 같은 트리). CI #91(코드 커밋 `035bdafa`) 17개 잡 모두 초록. 에뮬레이터·redroid·실기기는 이번에 돌리지 않았다. 시험 목록은 `docs/android-next-verification.md`.
- 받아들인 것(ADR 0035에 더함): 한도에서는 트리거를 바꾸는 요청도 거절되므로 옛 알람이 오는 때에 울리고(앱을 열어도 늦은 울림이 당겨지지 않는다), 옛 알람이 없는 새 요청(스누즈)은 알람 없이 남을 수 있다. 정확 권한 회수와 백그라운드 제한이 겹치면 앱을 열 때까지 아무 알람도 오지 않는다.
- 사용자 결정으로 올릴 것(TASKS.md의 결정 대기 "알람 수가 Android OS 예약 한도(앱당 500)를 넘을 때"에 더할 내용, 오케스트레이터가 고친다): 한도에서 스누즈가 서지 못할 수 있다. 울린 알람이 비운 자리는 그 트리거의 대사가 가장 이른 실패 회차에 주기 때문에, 조금 뒤의 스누즈 요청이 다시 한도에 걸린다(API 33 이상은 다음 대사까지 스누즈가 없다). 가까운 회차 우선 정책을 정할 때 스누즈·늦은 울림이 쓸 자리를 남겨 두는 것을 함께 정해야 한다.
- 2부가 맞물릴 것(6차 목록에 더함):
  - 트리거가 왔을 때 울릴지는 그 회차의 지금 상태(계획·reducer)로 정한다. 트리거가 실은 종류(`kind`)로 정하면 안 된다. 거절 뒤에 남은 알람은 옛 종류·시각을 싣고 오고, 그것이 늦은 울림의 트리거가 된다.
  - 울림 준비 화면은 정확 권한과 함께 백그라운드 제한(`ActivityManager.isBackgroundRestricted()`)을 알려야 한다. 부정확 경로는 이 상태에서 앱을 열 때까지 오지 않는다.
## Go G3 2단계: Firebase ID 토큰 검증기(2026-12-22, 브랜치 `server-go-g3`, 사용자 결정 ADR 0036)
- `internal/auth`에 표준 라이브러리만으로 검증기를 썼다(`firebase.go` 형식·내용·서명, `googlekeys.go` 공개키 캐시, `serviceaccount.go` 서비스 계정 액세스 토큰, `lookup.go` checkRevoked).
  - 기준은 Firebase Admin Java SDK 9.11.0과 그 의존(google-api-client 2.7.2, google-oauth-client 1.36.0, google-http-client 2.2.0, google-auth-library 1.52.0) 소스, 그리고 Kotlin `Identity.kt`(`validateFormat`·`tokenErrorCode`·`identityOf`).
  - 순서: 형식(Kotlin) → SDK의 형 바인딩 → kid·alg·aud·iss·sub·exp·iat → 서명(키 전부, kid 무관) → `accounts:lookup`(없음 401 `INVALID_ID_TOKEN`, 비활성·validSince 401 `ID_TOKEN_REVOKED`, 그 밖 503).
  - 키 캐시는 `max-age − Age`, 만료 5분 전 갱신. 조회 재시도는 503에 4회(0.5·1·2·4초, Retry-After 60초 이하), 401이면 토큰을 새로 받는다.
- `AUTH_VERIFIER=firebase` 기동: 키 파일을 읽어 검사하고, 에뮬레이터 환경 변수가 있거나 프로젝트 ID가 없으면 기동을 거부한다(`cmd/server` `newVerifier`).
- 시험: 시험 안에서 만든 RSA·EC 키와 가짜 서버(키 문서·토큰 엔드포인트·Identity Toolkit). 변이 28개를 넣어 모두 시험이 잡았다.
- 문서: ADR 0036(0031의 인증 검증 부분만 대체), server-go-plan 0·2절·출처의 Firebase 줄, README 구성 표와 알려진 차이 16.
- 리뷰 반려 수정(2026-12-23): 키 문서를 한도+1바이트까지 읽어 1 MiB를 넘으면 실패, 객체 뒤에 공백 말고 다른 내용이 있어도 실패로 바꿨다(전에는 첫 객체만 읽고 나머지를 버려 1,048,578바이트 응답이 통과했다). 시험 9건 추가, 변이 5개가 모두 잡혔다. README 16의 사실 오류를 고쳤다: Kotlin도 기동 때 키 파일을 읽어 잘못된 PKCS#8 RSA 키에 기동하지 않고, OAuth 토큰 교환은 `FirebaseOptions`가 아니라 google-http-client 기본값(연결 20초, 읽기 20초)을 쓴다.
- 사용자 결정(2026-12-23): 알려진 차이 13(기기 이름 Unicode 판)은 Go 동작(17.0)을 수용한다. 16의 운영 자격 증명 형식은 G8 전환 리허설 때 VM에서 키 파일의 `type` 필드만 확인한다(오케스트레이터가 TASKS에 기록).

## Go G3 2단계: 기기·프로필 라우트와 봉인 영수증 비교(2026-12-22, 브랜치 `server-go-g3`)
- 라우트(Kotlin `Routes.kt` accountRoutes·deviceRoutes와 같은 순서·검사): `PATCH /account/preferences`, `PATCH /account/profile`, `GET /devices`, `PATCH /devices/{id}`, `DELETE /devices/{id}`(본문 읽지 않음, 영수증은 빈 본문), `POST /devices/{id}/resync`(기기마다 10분에 3번), `PUT /devices/{id}/ringer`.
  - 동작은 `Accounts.kt` updatePreferences·updateProfile·listDevices·updateDevice·resync·setRinger·liveDevices, `Events.kt` emitFetchHint를 따랐다(`internal/service/devices.go`, `events.go` `EmitFetchHint`). 경로 ID는 `Http.kt` parseUuid(36자, 대소문자 무관, 그 밖 404).
  - `GET /devices`의 `pendingAlarms`·`failedAlarms`는 알람 라우트가 없어 0이다(G4에서 `applyStates`, README).
- 비교 시험: 시나리오 7개(profile-edits, device-edits, device-removal, resync, ringer, sealed-receipts, refresh-limit)와 봉인 규칙 표(`receipt-seal-rule`). refresh-limit은 1단계에서 구현한 refresh 시간당 10회 한도를 처음 비교한다. 거부마다 Kotlin 기준 오류 코드를 손으로 적어 Go끼리도 코드를 확인한다.
  - 봉인 영수증 양방향: 두 서버에 `/_test/seal-receipt` 갈고리를 더해, 서비스하지 않는 구현이 봉인한 영수증을 서비스하는 구현이 재생한다. 다른 키로 봉인한 것은 410.
  - 정규화: 경로에 대문자로 보낸 이름 붙은 ID를 `upper(uuid4#n)`으로 바꾼다(자체 시험 추가).
  - 플랜 한도(422 `RINGER_LIMIT_EXCEEDED`)는 G3 라우트로 만들 수 없어 시험이 DB에서 플랜을 `PAID`→`FREE`로 바꾼다.
- 쿠키 디코딩(README 알려진 차이 15): `cookie-encoding`으로 Kotlin을 실측했다(CI #89). 퍼센트 인코딩·큰따옴표·`+`는 같고, 잘못된 이스케이프(`%zz`, 끝의 `%`)만 Kotlin 500(Ktor `URLDecodeException`을 처리하지 못함)·Go 401로 다르다. 이 둘은 Kotlin의 500을 따라 하지 않고 `cookie-malformed-escape/kotlin`·`/go`로 구현마다 따로 고정했다.
- 변이 확인(로컬, Go끼리 비교와 단위 시험): 15개가 모두 잡혔다(봉인 규칙·AAD·refresh 한도 포함). 처음에 살아남은 셋 가운데 둘(토큰 지우기, 세션이 만료된 브라우저의 목록)은 시나리오에 단언과 단계를 더해 잡았다. 나머지 하나는 경로 ID의 글자별 검사였는데 `uuid.Parse`와 겹치는 중복이라 지웠고, 대신 길이 검사의 변이를 단위 시험으로 잡았다. 응답 본문·DB 내용의 변이는 Kotlin과의 비교(CI)만 잡는다.

## Go G4 1단계: 알람 정의·가져오기·참여·연결·적용 상태(2026-12-23, 브랜치 `server-go-g4`)

- 착수: master `1ae04e74`에서 worktree `../alarm-servergo4`(sparse). 먼저 G3 재리뷰의 남은 이슈를 따로 커밋했다. README 알려진 차이 16의 `token_uri`를 JDK 17.0.19 `java.net.URI`와 Go 1.27.5 `url.Parse`로 재서 고쳤고(`|`·공백 등은 Kotlin만 기동 거부, `""`는 Go 기본 URI와 Java 빈 URI), `TestFirebaseSignature`가 혼자 돌아도 키를 만든다.
- 라우트 10개(Routes.kt:317-320·352-355·430-449·474-481 순서 그대로: 호출자 → 본문·엄격 디코딩 → 경로 ID → 영수증): `POST·GET /alarms`, `GET·PATCH·DELETE /alarms/{id}`, `GET /alarms/{id}/devices`, `PUT /alarms/{id}/participation`, `POST /alarms/{id}/consents/revoke`, `PUT /devices/{id}/alarm-bindings/{alarmId}`, `POST /imports`. `GET /devices`의 `pendingAlarms`·`failedAlarms`도 이제 센다.
  - 동작은 `service/Alarms.kt` create·update·delete·get·list·import·setParticipation·revokeConsent·setBinding·alarmDevices(:163-470)와 `ApplyStatus.kt`를 따랐다(`internal/service/alarms.go`, `applystatus.go`, 쿼리 `internal/store/queries/alarms.sql`, DTO `internal/api/alarms.go`).
  - 맞춘 순서: 만들기는 규칙 → 범위·그룹 → 제목(AlarmDefinition의 require). 고치기는 접근 검사 → 규칙 → GONE·CONFLICT → 제목. 가져오기는 가져오기 ID → 크기 → 항목마다 로컬 ID 길이(UTF-16) → 이미 있는 대응 → 한도 → 로컬 UUID(정규 소문자이고 빈 ID일 때만) → 버전 → 스누즈 → 소리 → 규칙 → 제목. 참여는 revision → 웹 동의 → 개인 규칙 → 스누즈 → 소리 → 동의 확인·scope. 연결은 기기 → 브라우저 → 알람 → 지움 → 참여 → revision.
  - 맞춘 값: `limit`은 Kotlin `toIntOrNull`(BMP 10진 숫자 전부, 부호, 앞자리 0)로 1..100, 커서는 `parseUuid`(36자, 대소문자 무관, 그 밖 404). DELETE 영수증은 빈 본문과 쿼리까지 포함한 URI에 묶인다. 요청 시각은 pgJDBC처럼 마이크로초 반올림으로 저장(`storedInstant`). `notifyGroup` 샤드는 `java.util.UUID.hashCode`(JDK 실측값 시험).
  - 엄격 JSON: 같은 이름의 멤버가 둘이면 값이 객체여도 마지막 하나만 남긴다(`httpx.lastWins`, kotlinx와 같음). README "G2~G7에서 다룰 항목"의 중복 키 항목을 닫았다.
  - 시각·날짜 DTO: kotlinx-datetime 0.6.2를 JVM에서 재서 거부 범위를 표로 시험했다(`api/alarms_test.go`). kotlinx만 받는 표기는 README 알려진 차이 18로 적었고, 오프셋 한도 ±18:00은 Go도 둔다.
- 비교 시험 시나리오 16개(`parity/g4_test.go`): alarms, alarm-list, alarm-limits, imports, participation, group-alarms, bindings, apply-states(모두 교차), 시간대 이름 알람 쪽 6개(`alarm-zones/*`, `alarm-zone-stored-by-*`, `alarm-zone-rename/*`). 그룹·멤버십, 기기 보고(`device_alarm_acks`), 전달 기록 상태, 한도 채우기용 알람은 G4 1단계 라우트가 쓰지 않아 시험이 DB에 직접 쓴다. 목록 순서가 무작위 ID에 기대지 않게, 목록에 나오는 무작위 ID 알람은 하나로 두고 나머지는 고정 ID로 가져온다.
  - Go끼리 비교가 처음에 잡은 것: `InsertParticipation`의 `CASE … THEN $15 END`에서 매개변수 형이 엇갈려(42P08) 알람을 만들 수 없었다. `$15::timestamptz`로 고쳤다(서비스에 DB 단위 시험이 없어 비교 시험이 처음 잡음).
  - 시나리오를 고친 것: 영수증은 쿼리까지 묶이므로 다른 쿼리로 재생하면 409다(Kotlin `request.uri`도 같음). 재생은 원래 쿼리로 보내고, 다른 쿼리는 409로 단언한다.
  - Go끼리 비교로는 보이지 않는 값(가져오기가 유지한 ID, 마이크로초 반올림, 버전마다 저장된 시간대)은 `S.Stored`와 응답으로 직접 단언한다.
- 변이 확인(로컬, Go끼리 비교): 10개 모두 잡혔다(만들기의 제목 순서, 가져오기의 한도 순서, 연결의 브라우저 검사 순서, `limit` 100, Member 쓰기, 동의 확인, DELETE 오류 코드, 참여의 스누즈 순서, 마이크로초 자르기, 대문자 로컬 UUID 유지). 응답 본문이나 DB 내용만 바뀌는 변이(적용 상태 판정, 새 멤버십 기간 처리 등)는 Kotlin과의 비교(CI)만 잡는다.
- README: 알려진 차이 17에 알람 쪽 결과(제목만 바꾸는 편집도 일정을 다시 보내므로 `SystemV/*` 알람은 Go에서 이름 바꾸기도 400), 새 차이 18, G4 1단계 시나리오 목록.
- CI #96(첫 push)의 Kotlin 비교: 다른 시나리오는 모두 Kotlin과 글자까지 같았고, `alarm-zone-stored-by-go`만 실패했다. Kotlin은 알람을 읽을 때 시간대를 검사해(`Core.kt:279-283`), Go가 `EST`로 저장한 알람이 있으면 그 사용자의 알람 조회·목록·편집·삭제가 400이다. 실제 차이라 Go만 도는 시나리오와 구현마다 고정한 `alarm-zone-unreadable/*`로 바꾸고 README 17에 롤백 위험과 권장안(Kotlin을 지울 때까지 Go도 Go만 받는 네 이름을 거부)을 적었다(결정 필요). 그 시나리오에서 목록에 무작위 ID 알람이 둘이라 순서가 실행마다 달라진 것도 고정 ID로 고쳤다.
- 남은 것: 그룹·초대·멤버는 G4 2단계. 회차 행동(429/400 순서), 회차·effect ID의 v5 정규화 후보, 계획·today·ring-plan·기록, 라벨의 CLDR 맞춤은 G4 3단계. 계약 골든은 4단계.
- 1단계 반려 수정(2026-12-28): 엄격 디코더가 중복 멤버의 앞 값을 한 번도 디코딩하지 않아, Kotlin이 400을 내는 본문(`"scope":"BOGUS","scope":"PERSONAL"`, 모르는 키가 든 앞 `schedule`, 앞 `localTime` `99:99`, 앞 `weekdays` 99999999999)을 Go가 받았다. kotlinx는 중복 멤버를 나올 때마다 디코딩하고 바꾸므로 앞 값의 serializer도 돈다. `DecodeStrict`가 이제 본문을 그대로 버릴 값(`reflect.New`)에 한 번 디코딩해 모든 값의 Unmarshaler와 Int 범위를 돌린 뒤 `lastWins` 사본을 읽는다(encoding/json은 중복 객체·목록 원소를 앞 값에 합치므로 결과는 버린다). 주석도 동작대로 고쳤다.
  - 시험: `TestDecodeStrictDecodesEveryOccurrence`(enum·중첩 객체·중첩 시각·Int 범위·목록 원소 7가지와 마지막 값 대조), `TestAlarmCreateRepeatedMembers`(리뷰의 4가지와 없는 날짜, `title` null), 비교 시나리오 `repeated-members`(Kotlin과 대조: 거부 9가지, 디코딩 뒤 규칙은 마지막 값만 본다는 대조 4가지를 DB 값으로 단언).
  - 버릴 값 디코딩을 빼는 변이: 단위 시험 12건과 시나리오의 거부 7건이 실패했다(`title` null과 `"01"`은 원래 모양 검사가 잡음). 되돌렸다.
  - Go 타입의 Unmarshaler는 enum·`HH:mm`·날짜·instant·decimal뿐이고 모두 kotlinx serializer가 보는 범위라, 디코딩 뒤 규칙(요일 0..127, 시간대, 스누즈 길이)을 앞 값에 적용해 잘못 거부하는 일은 없다(시나리오의 대조 4가지가 Kotlin과 확인).
  - README 17 보충: Go가 `EST`로 만든 그룹 알람이 있으면 Kotlin에서 그룹 멤버 전원의 알람 목록이 400, 기기 목록은 참여한 멤버만 400(`alarm-zone-unreadable-group/*`, 만든 Admin은 참여하지 않으면 200).
  - `apply-state-gaps`(교차): 앞 세션 보고 무시(같은 설치에서 다시 로그인), 연결을 끈 기기 OFF, 참여하지 않은 그룹 알람과 앞 멤버십 기간 OFF. 상태를 기기마다 단언하고, 판정 4곳(세션 epoch, 연결, 참여 없음, 멤버십 epoch)을 하나씩 뺀 변이가 모두 실패했다.
  - worklog의 시나리오 수를 16으로 바로잡았다(이 수정으로 20개).
- 사용자 결정 반영(2026-12-28, 1단계 반려 수정과 다른 커밋):
  - README 17: Kotlin을 지울 때(계획서 6절, S10)까지 Go도 `EST`·`HST`·`MST`·`ROC`를 모든 쓰기에서 거부한다. 알람 만들기·고치기·가져오기는 `toRule`, 계정 가입·환경설정의 `displayZoneId`는 `writableZone`에서 Kotlin이 쓰기에서 거부할 때와 같은 400 `INVALID_REQUEST`다(`internal/service/zones.go`, `TestZonesRefusedUntilS10`: 집합이 정확히 네 이름이고 `LoadZone`은 여전히 받는지도 본다). 도메인 `LoadZone`과 읽기는 그대로다.
  - 비교 시험: 구현마다 고정했던 네 이름은 엄격 교차로 바꿨다. 계정은 `zone-known/EST` 등 4개와 `zone-stored-by-go`를 지우고 `zones-refused-until-s10`(가입 4건 거부 뒤 계정 0개, 환경설정 4건 거부 뒤 시간대·revision 그대로)을, 알람은 `alarm-zone-stored-by-go`를 지우고 `alarm-zones-refused-until-s10`(만들기·고치기·가져오기 12건 거부 뒤 버전 그대로)을 넣었다. `alarm-zones/*`는 `SystemV/*`만 구현마다 고정한다. `alarm-zone-unreadable/*`·`-group/*`는 이제 어느 서버도 쓰지 않는 값을 DB에 넣어 거부 이유를 고정하는 시나리오로 남겼다.
  - 변이: `toRule`의 거부를 빼면 단위 시험 4건과 `alarm-zones-refused-until-s10`, `writableZone`의 거부를 빼면 단위 시험 4건과 `zones-refused-until-s10`이 실패했다. 되돌렸다.
  - README 18: 사용자 결정으로 수용. 비표준 시각·날짜 표기는 400 그대로다.
  - 계획서: 3.2 6에 결정, 4.2 4에 쓰기 목록(네 이름 제외)과 저장 값 보고, 6절 표에 S10에서 풀 항목(집합과 두 사용처 삭제, 두 시나리오를 "받음"으로)을 적었다. README 17에도 푸는 방법을 적었다.

## Go G4 2단계: 그룹·초대·멤버·승계·공유(2026-12-28, 브랜치 `server-go-g4`)

- 라우트 14개(`Routes.kt` groupRoutes, `GET /groups/{id}/occurrences`는 3단계): `POST`·`GET /groups`, `GET`·`PATCH`·`DELETE /groups/{id}`, `POST /groups/{id}/invites`, `POST /invites/preview`·`/invites/accept`, `GET /groups/{id}/succession-preview`·`/invites`, `DELETE /invites/{id}`, `PATCH /groups/{id}/members/me`·`/{uid}`, `DELETE /groups/{id}/members/me`, `PUT /groups/{id}/members/me/sharing`. 라우트의 읽는 순서(주체 → 본문·엄격 디코딩 → 경로 ID·쿼리 → 영수증)는 Kotlin과 같다. 초대 만들기의 빈 본문은 `{}`(`body.ifBlank`).
- 서비스(`internal/service/groups.go`)는 `Groups.kt`를 함수마다 따랐다: 검사 순서, 잠금 순서(그룹 행 → 멤버십 → 사용자), 보관(`archive`: 초대 철회, 알람 지움, 시스템 변경이라 `updated_by` NULL), 멤버십 끝내기(새 epoch, 공유 끔, 참여 끔과 두 동의 철회, 대기 효과 철회, 옛 epoch로 닫는 `PARTICIPATION_CHANGED`, 기록 `MEMBERSHIP_ENDED`에 이유와 Owner의 선택), 승계(`domain.SuccessionHeir`, 활동은 기기·브라우저 `last_seen_at`의 최댓값), 미리보기 보관(App마다, 멤버십 문자열이 같고 24시간 안이면 같은 답, 1만 개 넘으면 오래된 것 정리). 목록과 상세의 정렬은 `String.compareTo`처럼 UTF-16 단위(`compareUTF16`), 이름 검사는 `String.trim`과 `Char.isISOControl`. Kotlin처럼 `ORDER BY` 없는 조회(그룹 알람, 활동 멤버)는 DB 순서 그대로 둔다. `SHARING_CHANGED` 본문을 도메인에 더했다.
- sqlc `queries/groups.sql`(멤버십 잠금·재가입·끝내기, 그룹·초대 쓰기, 승계 후보: `LATERAL`로 최근 활동과 활동 여부를 함께 읽음, 그룹 지우기).
- 비교 시험 정규화: JSON 멤버 `"token":"…"`의 초대 토큰을 `invite#n`으로 부르고, 그 값으로 `code_hmac`을 다시 계산한다(`TestRenderNamesInviteTokens`, 정규식에서 이 대안을 빼면 실패).
- 비교 시나리오 5개(`parity/g4p2_test.go`, 모두 교차): `groups`, `invites`, `members`, `succession`, `group-delete`. 거부 77개의 Kotlin 오류 코드를 손으로 적었다(`g4p2Refusals`). 로컬은 Go끼리 통과(전체 비교 시험 98초).
- 단위 시험: `TestValidGroupName`, `TestValidColor`, `TestOrbIndex`, `TestCompareUTF16`.
- 변이(로컬, 상태 코드로 보이는 것): 미리보기 보관 없애기(`group-delete`의 Pair: 보관된 `ARCHIVE` 답으로 204), 보관 나가기 거부 없애기, 초대 실패를 세지 않기, 멤버 한도 없애기, 자기 역할 바꾸기 허용이 모두 실패했다. 되돌렸다.
- README: 맨 위 범위, 정규화, G4 2단계 시나리오 목록, "G2~G7에서 다룰 항목"에 3단계 읽기 경로 시간대(`prefs`의 `requireIana`, G4 1단계 재리뷰 남은 이슈).

## Go G4 3단계 앞부분: 계획·today·ring-plan과 라벨(2026-12-28, 브랜치 `server-go-g4`)

- 범위: G4 3단계 중 계획 읽기(`GET /alarms/{id}/plan`, `/plan`, `/ring-plan`, `/today`), 그 라벨, 읽기 경로의 시간대, 회차·effect ID의 v5 정규화. 회차 행동(429·400 판정 순서), 기록, 그룹 회차 조회는 뒷부분에서 한다.
- 라우트(`internal/server/plans.go`)는 `Routes.kt:450-473`의 순서(주체 → 경로 ID → `from` → `to`, 트랜잭션 안에서 렌더링 값)를 따른다. `from`·`to`는 `api.InstantIn`으로 읽고 400 `INVALID_FROM`·`INVALID_TO`(`instantParam`, 알려진 차이 18). ring-plan은 Kotlin처럼 REPEATABLE READ 읽기 전용 트랜잭션 하나에서 읽는다(`App.SnapshotReadTx`).
- 서비스(`internal/service/plans.go`)는 `Alarms.kt` `prefs`·`plan`·`schedulePlan`·`ringPlan`·`ringableOccurrences`·`remoteStops`·`today`와 `Plans.kt` `viewerAlarms`·`viewerOccurrences`·`capByInstant`를 함수마다 따랐다. `prefs`는 `Alarms.kt:477-486`의 순서(사용자 행 → 시간대 `writableZone` → 형식 로캘 → 시간 주기(대문자로) → UI 언어)이고, `plan`·`ringPlan`의 인자라 알람 확인보다 먼저다. 한도는 `Core.kt` Limits(31일·2,000개, 7일·200개). 저장된 일정을 도메인이 거부하면(Kotlin만 받는 `SystemV/*`) 400 `INVALID_REQUEST`다.
- 라벨(`internal/labels`, README '라벨'): JDK 17에서 Kotlin `Labels` 코드를 그대로 돌려 CLDR 자료를 표로 뽑는 생성기 `gen/LabelData.java`, JDK `Locale.forLanguageTag`·`Locale.Builder`·`findRegionOverride`를 옮긴 `langtag.go`, 표 찾기와 꼴 쓰기. 생성기는 표로 다시 만든 라벨을 Kotlin 코드의 라벨과 20만 건 대조한 뒤 `cldr.go`(언어 223, 레코드 286)와 golden 약 5천 줄을 쓴다. 도중에 고친 것: `DateTimeTextProvider` 캐시가 로캘마다 남아 메모리가 넘쳐 주기적으로 비움, CLDR 별칭 변이형(`zh-xiang` 등)과 parentLocales가 root로 보내는 문자(`sat-Deva` 등)를 표에 더함.
- CI: `labels` 잡(Temurin 17에서 `LabelData.java check`, 로컬 2분 45초).
- 정규화: 실행에 나온 알람 ID × schedule version × 초 단위 시각으로 회차 ID를, 행동 ID × 사용자 ID × `DISMISS`·`SNOOZE`로 effect ID를 다시 계산한다. 행 정렬에도 그 이름을 쓴다(그래서 트랜스크립트를 읽은 뒤 한 번 먼저 계산). 후보의 이름표는 실제로 쓰일 때만 만든다(전에는 미리 만들어 `plan-caps` 한 시나리오가 34초, 지금 5초). 자체 시험 `TestRenderRecomputesOccurrenceAndEffectIDs`: 후보 계산이나 정렬 키를 빼는 변이 4개가 모두 실패했다.
- 비교 시나리오(`parity/g4p3_test.go`): 교차 `plans`, `plan-labels`(형식 로캘 61개와 UI 언어 조합 11개), `group-plans`(참여·나가기·다시 가입), `ring-plan`(가져온 알람과 늦게 등록한 브라우저의 지난 회차 빠짐, 지운 알람의 앞 회차 유지, 브라우저 울림 꺼짐 403), `plan-caps`(29개·65개 알람이 한 시각: 174/200, 1950/2000에서 잘리고 `to`가 다음 시각), 구현마다 고정 `plan-zones/kotlin`(200)·`/go`(400). 결과 목록과 `truncated`·`to`는 단언도 한다(Go끼리 돌릴 때도 내용이 틀리면 실패). 로컬은 Go끼리 전체 비교 시험 통과.
- 단위 시험: `TestCapByInstant`(한 시각이 혼자 상한을 넘는 경우 포함), `TestRingable`, `TestWindow`, 라벨 `TestGolden`·`TestFormat`·`TestForLanguageTag`(파서 21건은 JDK 출력과 대조).
- 변이(로컬): 지난 회차 거르기 없애기, 브라우저 등록 시각 무시, ring-plan에서 지운 알람 빼기, ring-plan 창 31일, 시간 주기 대문자로 안 바꾸기, 렌더링 시간대 검사 없애기, 상한에서 뒤로 물리지 않기, ring-plan 상한 2,000, 기본 창 시작을 지금으로가 모두 시험에 걸렸다. 되돌렸다.
- README: 범위, '라벨' 절, 알려진 차이 17(읽기 경로: 네 이름은 두 서버 모두 400, `SystemV/*`는 Kotlin 200·Go 400)·18(`from`·`to`)·19(today의 같은 시각 순서는 두 서버 모두 DB 행 순서), "G2~G7에서 다룰 항목"(v5 정규화·읽기 경로 시간대 맞춤, G4 2단계 리뷰의 남은 이슈 둘: `requireManager` 잠금 순서, `endMembership`의 `journaled`).
- 리뷰 반려 수정(3a 첫 반려, 숫자 singleton): `isSingleton`이 영문자와 숫자를 받던 것을 JDK 17 `LanguageTag.isExtensionSingleton`처럼 영문자만 받게 고쳤다(`en-1-abc`는 `1`에서 파싱이 멈춰 `en`, `tl-1-abc`는 `tl`→`fil` 별칭, `en-1-ab-u-rg-gbzzzz-x-lvariant-ab`는 전에 `ErrLocale`로 500이던 것이 `en`). 시험: `TestForLanguageTag`에 숫자 singleton 10건(JDK 17.0.19 출력과 대조), `TestNumericSingletonLabels`(라벨이 singleton 앞 태그의 라벨과 같음). 생성기 `LabelData.java`의 무작위 태그에 아무 꼴의 하위 태그(숫자·영문 singleton, 1~8자 영숫자 등)를 15% 덧붙이고, golden에 라벨 없는 로캘 줄(C줄) 2만 개를 더했다(22,000줄 중 766줄이 숫자 singleton, `cldr.go`는 그대로, 20만 건 대조 통과). 옛 판정으로 되돌리면 `TestGolden`이 실패한다(전에는 통과했다). 파서 변이 다섯(extlang 2개까지, 숫자로 시작하는 변이형 없음, 사적 사용 하위 태그 2자 이상, extlang을 언어로 안 씀, 확장 하위 태그 7자까지)도 모두 `TestGolden`에 걸렸다. 비교 시나리오 `plan-labels`에 `tl-1-abc`, `sh-1-abc`, `en-1-ab-u-rg-gbzzzz-x-lvariant-ab`를 더했다(형식 로캘 64개).

## Go G4 3단계 뒷부분: 회차 행동·기록·그룹 회차 조회(2026-12-28, 브랜치 `server-go-g4`)

- 라우트(`internal/server/actions.go`): `POST /occurrences/{id}/actions`, `GET /history/me`, `GET /groups/{id}/occurrences`. 행동은 `Routes.kt:482-490` 순서(주체 → 행위자 → 엄격 디코딩 → 경로 ID → 웹 범위 → 영수증)이고, `actionId`의 정규 소문자 UUID 검사는 `Actions.kt:197-201`처럼 속도 제한(분당 60) 뒤다. 그래서 속도 제한과 잘못된 `actionId`가 겹치면 두 서버 모두 429다(계획서 3.2 8, 앞서 미뤄 둔 G4 항목).
- 서비스(`internal/service/actions.go`, `history.go`): `Actions.kt` `act`·`resolve`·`materialize`·`fanOut`과 `Alarms.kt` `history`·`memberView`·`senderNames`·`groupOccurrences`를 따랐다. 회차는 서버가 계획해서 만들 때만 받고(위조·낡은 ID 404), 게이트는 Java `UUID.compareTo` 순서(부호 있는 두 반쪽)로 잠근다(`javaUUIDCompare`, JDK로 확인한 시험). 웹 규칙(시계 ±5분, 열린 동안만, 같은 `actionId` 반복)과 GROUP 참여 확인(울린 기기가 있으면 비참여자도 끌 수 있음), 전파(동의·쿨다운·30초 울림 증거·effect ID 멱등·대상의 스누즈 분)는 도메인(G2)의 함수를 쓴다.
- sqlc `queries/actions.sql`, 본문 `SNOOZE_OCCURRENCE`·`MEMBER_STATE_CHANGED`(`domain/body.go`).
- 비교 시나리오(`parity/g4p3b_test.go`, 모두 교차): `actions`, `group-actions`, `group-occurrences`, `ring-plan-states`. 울림 보고와 명령 적용 보고는 G5 라우트라 DB에 쓴다. ring-plan의 본인 상태·스누즈 수·원격 수·`remoteStopped`·기록된 지난 회차 유지를 실제 데이터로 단언하고 Kotlin과 비교한다. 거부마다 Kotlin 오류 코드를 손으로 적었다(`g4p3bRefusals`).
- 정규화: 다시 계산한 회차·effect ID를 경로 안에서도 이름으로 바꾸고, 해시·감사 참조의 입력으로도 쓴다(영수증 `request_hash`의 경로, 감사 `target_ref`). 합성 입력 시험을 `TestRenderRecomputesOccurrenceAndEffectIDs`에 더했다.
- 단위 시험: `TestJavaUUIDCompare`, `TestStartOfDay`(산티아고 DST 날의 자정 없음 포함, JDK로 확인), `TestOffsetPage`.
- 변이(로컬 Go끼리): 서비스 14개(속도 제한과 `actionId` 순서 뒤집기, 웹 반복·시계·`NOT_STARTED` 없앰, 기록된 회차 접근 검사 없앰, `NOT_PARTICIPATING` 없앰, 울린 기기 무시, 있는 effect 다시 셈, 기록 30일 없앰, 나간 멤버에게 제목, 공유 없이 보낸 사람 이름, 모든 행 공유, 아무 기간의 참여자, 그날 지운 알람 빼기)와 정규화 2개가 모두 실패했다. 웹 `NOT_STARTED`는 처음에 잡히지 않아 웹 회차 전 끄기 경우를 더했다.
- README: 범위, 정규화, 3단계 뒷부분 시나리오 목록, 알려진 차이 17(`SystemV/*` 알람의 회차 행동은 Go 404, 그룹 회차 조회는 Go 400)·19(기록과 그룹 회차 조회의 같은 시각 순서), "G2~G7에서 다룰 항목"의 행동 요청과 v5 항목. 계획서 3.2 8에 결과.

## Go G4 4단계: 웹 계약 골든(2026-12-28, 브랜치 `server-go-g4`)

- 3b 리뷰 남은 이슈(먼저 따로 커밋): 웹 행동의 시계 검사(`service/actions.go`)가 `absDuration(clientAt.Sub(now)) > 5분`이라, 약 292년보다 먼 과거의 `clientActionAt`에서 `time.Time.Sub`가 가장 작은 Duration으로 포화하고 그 절댓값이 음수로 남아 통과했다(기록되지 않은 회차면 Kotlin 422 `CLIENT_TIME_RANGE`, Go 404). 시각끼리 비교하는 `outsideWebClock`(`clientAt.Before(now-5분) || clientAt.After(now+5분)`)으로 바꿨다. 단위 시험 `TestOutsideWebClock`(경계 ±5분·±1ns, 292년·293년, 1년, 9999년), 비교 시나리오 `actions`에 웹의 1년·9999년(기록 안 된 회차와 기록된 회차, 422 `CLIENT_TIME_RANGE`)과 앱의 1년(기록 안 된 회차 404, 기록된 회차 422)을 더했다. 옛 꼴로 되돌리면 단위 시험(1734년·1년)과 시나리오(웹 1년이 404)가 실패했다.
- 비교 시나리오 `web-contract`(`parity/g4p4_test.go`): Kotlin `WebContractTest`의 단계를 같은 순서로 Go에 있는 라우트만 두 서버에 보낸다. 비교 시험의 판정이 Kotlin·Go 골든의 대조이고, G 실행이 응답 본문을 같은 이름으로 `PARITY_WEB_CONTRACT_DIR`에 쓰고 manifest(`"server":"go"`, `pending`)를 쓴다. 골든 49개, 아직 없는 16개(QR 로그인·권리 G6, 동기화 G5, `ApiStatus`)는 `contractNotYet`에 이유와 함께 두고, 둘을 합치면 `WebContractTest`의 65개와 같아야 한다(`TestContractGoldensAreWebContractTests`가 Kotlin 소스에서 이름과 순서를 읽어 대조).
- `WebContractTest`와 다른 점: 플랜 한도는 DB로(ann PAID, 울림 거부 때 FREE, 교체는 네 번째 브라우저), 울림 보고는 `device_executions` 행, 목록·계획·ring-plan이 알람 ID 순이라 ann의 무작위 ID 알람은 하나(`AlarmDto.personal`은 cat의 것, ann의 개인 알람은 고정 ID로 먼저 가져옴), 승계 미리보기가 하나로 정해지게 bob과 cat의 가입을 1초 떨어뜨림, resync는 빈 본문.
- 웹 `test:contract`(`web/src/api/contract.golden.test.ts`): Go manifest이면 골든 없는 스키마가 `pending`과 정확히 같아야 하고, 신선도는 `server-go/{cmd,internal,parity,go.mod}`로, `ApiStatus.json`이 없으면 그 검사를 건너뛴다. Kotlin 골든의 검사는 그대로다.
- 확인(로컬): 시나리오 Go끼리 통과, 웹 검사 51개 통과(1개 건너뜀). 변이: `pending` 하나 빼기·더하기, `server` 빼기, 오래된 시각, 모르는 필드, 골든 하나 지우기에서 웹 검사가, 골든 하나 안 쓰기에서 시나리오가, 목록 순서 바꾸기에서 `TestContractGoldensAreWebContractTests`가 실패했다.
- CI `parity` 잡: 비교 시험(`PARITY_WEB_CONTRACT_DIR`)과 목록 대조 시험 뒤 `./.github/actions/web`과 `LARMU_WEB_CONTRACT_DIR=… pnpm -C web test:contract`. AGENTS.md 검증 줄, README '웹 계약 골든', 계획서 3.3 결과.

## Go G5 1단계: REST 동기화와 기기 보고(2026-12-28, 브랜치 `server-go-g5`)

- 라우트(`internal/server/sync.go`): `GET /sync`(`Routes.kt:497-506`: 주체 → `cursor` 400 `INVALID_CURSOR` → `limit` 400 `INVALID_LIMIT`), `GET /sync/snapshot`, `POST /sync/acks`(`Routes.kt:508-513`: CSRF를 보지 않는 주체 → 알람을 울리는 기기 → 엄격 디코딩). `principal`에 CSRF를 빼는 `principalNoCSRF`를 더했다.
- 서비스(`internal/service/sync.go`): `Sync.kt` `page`·`requireReplayable`·`snapshot`, `Events.kt` `deliverable`·`envelope`·`payloadFor`·`openOwnStates`·`validEffects`, `Actions.kt` `acks`·`recordExecution`·`groupReach`, `Revision.kt` `prune`을 함수마다 따랐다. 그룹 도달은 도메인 `GroupActionReaches`(`ActionGate.kt:239-240` `reaches`, 전파의 행위자 거부·대상 건너뜀 판정을 `actorRefusal`·`standingSkip`으로 떼어 함께 씀). sqlc `queries/sync.sql`(ACK·실행 기록 SQL은 Kotlin 문장 그대로).
- 비교 시나리오(`parity/g5_test.go`, 모두 교차): `sync-pages`, `sync-membership`, `sync-snapshot`, `sync-acks`, `sync-executions`. G4의 `group-actions`(울림 보고·명령 적용), `apply-states`·`apply-state-gaps`(정의 ACK·적용 보고), `web-contract`(울림 보고)의 DB 쓰기를 이 라우트로 바꿨다(배달 outbox 상태만 3단계까지 DB). `apply-states`의 "알람보다 새 revision의 적용" 경우는 라우트가 알람 revision으로 자르므로 그 동작(적용 2 → 1)을 보는 경우로 바꿨다.
- 웹 계약 골든: `SyncPage`·`ApiError.webAck`를 `web-contract`에 더하고 `contractNotYet`에서 지웠다(Go 골든 51개).
- 정규화: 대문자로 보낸 다시 계산한 ID(회차 ID)에 `upper(<uuid5:…>)` 이름(`TestRenderRecomputesOccurrenceAndEffectIDs`).
- 단위 시험: `TestRequireReplayable`, `TestKotlinTake`, `TestKeptVersions`, `TestDeliverable`, `TestPayloadFor`, 도메인 `TestGroupActionReaches`.
- 변이(로컬 Go끼리, 모두 실패): 닫는 이벤트 숨김, 적용된 명령 숨김(처음엔 안 잡혀 carol의 명령 적용 단계를 더함), 명령 만료 경계, 적용 revision 상한 없앰, 도달 한도 21, 늦은 보고 경계, 만료 뒤 도달, 삭제 표지 창, ACK `reason` 자르지 않음, ACK 라우트 CSRF 검사, 대문자 파생 ID 이름.
- README: 범위, G5 1단계 시나리오, 웹 계약 골든 수, 알려진 차이 17(`SystemV/*` 알람의 울림 보고는 Go `ignored`)·19(스냅숏의 순서), 계획서 3.3 결과.

## Go G5 2단계: 이벤트 스트림과 LISTEN 깨우기(2026-12-28, 브랜치 `server-go-g5`)

- `internal/hub`: `Events.kt` SyncHub(사용자·그룹·기기 힌트 샤드 64개씩, 그룹 샤드 Java `UUID.hashCode() & 63`, 연결 때 모두 깨우기), 스트림 한도(전체 200·사용자마다 3, Kotlin의 전체 한도 때 사용자 수가 줄어드는 버그는 따르지 않음), `Worker.kt` Listener(풀 밖 전용 연결, 채널 네 개, 1초→30초 백오프, 연결할 때마다 outbox 콜백과 모두 깨우기, 알림 버리기 갈고리). `notifyGroup`도 같은 샤드 함수를 쓴다.
- 라우트 `GET /events`(`internal/server/events.go`, `Routes.kt:599-670`): 세션 → 시작 커서(헤더 먼저) → 보존 로그 → 한도 → 응답(`Cache-Control` 두 번, `X-Accel-Buffering: no`, `retry: 15000`), 깨어날 때마다 세션·그룹 다시 읽기와 로그 끝까지, 힌트, 15초 heartbeat, `session-revoked`(refresh로 바꾼 토큰은 조용히 닫음). 서비스는 `internal/service/stream.go`와 `sync.sql`의 스트림 쿼리 다섯 개.
- 배선: `WORKER_ENABLED`면 main이 LISTEN을 띄우고 준비 상태가 그 연결을 본다(알려진 차이 6을 맞춤). SIGTERM 때 열린 스트림을 끝낸다(`RegisterOnShutdown`). `responseWriter`에 `FlushError`를 더해 쓰기 실패를 스트림이 안다.
- 시험 서버: Go `hooks.go`와 Kotlin `ParityServer.kt`(동결 모듈의 시험 소스, S5) 모두 reset마다 그 DB에 LISTEN을 띄우고 연결된 뒤 답한다. `POST /_test/listener {"drop"}`. `testdb.ApplySQL`로 SQL 직접 적용을 하니스와 `cmd/server` 시험이 같이 쓴다.
- 비교 시험: 스트림을 프레임 단위로 읽는 `S.Open`·`Stream.Next/Quiet/End`(`parity/stream_test.go`, heartbeat는 세기만). 시나리오(`parity/g5p2_test.go`) `events-stream`·`events-sessions`·`events-limit`(교차), `events-notify-loss`(K·G). 기대 프레임은 같은 기기의 `GET /sync` 응답에서 만들어 단언한다. 거부 코드는 `g5p2Refusals`.
- Go만 보는 시험: `internal/hub`(샤드 값은 OpenJDK 17로 잼), `TestListener`(실제 PostgreSQL, 끊김 뒤 다시 연결과 준비 상태), `TestServeWorkerStreams`(실제 `serve`).
- 변이(로컬, 12개 모두 실패): 깨울 때 세션을 다시 보지 않음, heartbeat 때 읽지 않음, 버리기 무시, 커서를 헤더보다 먼저, 사용자마다 4개, 사유 없는 끝에 프레임 없음, 종료 갈고리 없음, 준비 상태가 LISTEN을 안 봄, 기기 힌트 버림, 그룹 샤드 접기 없음, 연결 때 깨우기 없음, 한도를 floor보다 먼저.
- README: 구성 표(`internal/hub`), 비교 시험 LISTEN 갈고리, G5 2단계 절, 알려진 차이 6(맞춤)·20(한도 계수)·21(종료·끊김·응답 뒤 오류·구독 시점), G2~G7 항목에 G5 1단계 리뷰의 남은 이슈 둘(`GroupActionReaches` 500, 전달 ACK의 잠금 시점). 계획서 3.2 머리말.
- CI #113 비교 시험 로그 확인: 새 스트림 시나리오 4개는 K·G·KG·GK 기록이 바이트까지 같다. Kotlin은 응답을 시작한 뒤 `page`가 410을 던질 때와 서버를 멈출 때 열린 스트림마다 ERROR 로그를 남기고 Go는 남기지 않는다. README 알려진 차이 21에 실측으로 적었다.

## Go G5 3단계: 전달 워커와 시험 푸시 송신기(2026-12-28, 브랜치 `server-go-g5`)

- G5 2단계 리뷰 남은 이슈 두 건: 스트림이 가져가지 않은 깨우기를 종류·샤드마다 한 비트로 모은다(`Subscription.pending`, 크기는 3×64로 묶임, `TestPendingBounded`). 이벤트 스트림의 쓰기와 flush마다 10초 기한을 둔다(`frameWriteTimeout`). Kotlin도 Ktor Netty 기본 `responseWriteTimeoutSeconds = 10`(`WriteTimeoutHandler`)이라 동작을 맞추는 것이다. 읽지 않는 클라이언트 셋이 사용자 슬롯을 잡았다가 기한 뒤 돌려주는 것을 `TestStalledStreamsGiveSlotsBack`(net.Pipe)으로 확인했고, 기한을 빼면 실패한다. README 알려진 차이 21에 적었다.
- 전달 워커(`internal/worker`, `Worker.kt` DeliveryWorker): NOTIFY·poll로 깨어나 SKIP LOCKED와 lease로 꺼내고, 보내기 전마다 재인가(`service.PrepareDelivery`), 결과에 따라 sent·retry·dead와 주소 정리. `WORKER_ENABLED`면 `serve`가 띄운다(`PUSH_SENDER` `log`·`disabled`, `fcm`은 3단계 뒷부분까지 기동 거부). 송신기 인터페이스와 `disabled`·`log`는 `internal/push`.
- 비교 시험 갈고리: `/_test/worker`(동시 1개로 한 번 비우기), `/_test/pushes`(보낸 메시지), `/_test/push-results`(주소마다 결과 대본). Kotlin `ParityServer.kt`에 같은 갈고리와 기록 송신기를 더했다(시험 소스). 재시도 대기는 난수라 덤프에서 범위를 확인한 뒤 가린다(`parity/backoff.go`).
- 시나리오 6개(`push-delivery`·`push-retries`·`push-sessions`·`push-group`·`push-membership`·`push-leases`, 모두 교차). 처음 짠 기대값은 쓰기가 온 기기도 메시지를 받는다고 본 것이라 틀렸다(`excludeDevice`). 쓰는 설치를 따로 두고, 한 이벤트가 기기 하나에만 가게 다시 짰다. `apply-states`의 배달 상태도 DB 쓰기 대신 워커로 만든다.
- Go 시험: `internal/worker` 9개(실제 PostgreSQL), `internal/push`, `TestServeWorkerStreams`에 log 송신기와 NOTIFY 전송. 변이 21개 모두 잡힘(처음 두 개는 겹치는 조건이라 효과가 없어 고쳐 다시 넣음). README 알려진 차이 22(Kotlin의 보내기 10초 제한은 블로킹 FCM 호출을 끊지 못함).

## Go G5 3단계 뒷부분: FCM 송신기(2026-12-29, 브랜치 `server-go-g5`)

- 사용자 결정(2026-12-29): FCM 송신기는 Firebase Admin Go SDK로 만든다(구현 담당은 표준 라이브러리로 직접 쓰는 안을 권했음). ADR 0039, 계획서 2절의 Firebase 행과 외부 라이브러리 줄을 고쳤다.
- `internal/push/fcm.go`: SDK v4.23.0 `messaging` 위의 `push.FCM`. 자격 증명은 검증기와 같은 `FIREBASE_CREDENTIALS_B64`·`_FILE` 값을 같은 규칙으로 읽고(`firebaseAccount`), SDK에는 키 대신 `option.WithHTTPClient`를 준다. 그 transport가 `auth.API`(`internal/auth/googleapi.go`, 0036의 서비스 계정 토큰)를 거쳐 Java SDK 9.11.0의 재시도를 한다(503만, 0.5초부터 4회, `Retry-After` 60초 이하, 전송 오류는 재시도 안 함, 401·`invalid_token`이면 토큰 새로 받기). Go SDK의 자체 재시도(503과 전송 오류, 0초부터 4회)는 마지막 답이 그런 답일 때 context를 먼저 끊어 한 번만 시도하게 했다. 분류는 Go SDK 오류 대신 마지막 HTTP 답을 Java `MessagingErrorHandler`처럼 읽는다(첫 FcmError detail, 2xx는 첫 JSON 값만). 대응표는 코드 주석과 README 'G5 3단계 뒷부분'.
- Java SDK 동작은 9.11.0 jar 바이트코드로 확인했다. 확인 과정에서 처음 생각과 다른 사실 둘: Java는 500을 재시도하지 않고(503만), 전송 오류는 `handleIOException`으로 코드 없는 `FirebaseMessagingException`이 되어 Kotlin의 `catch IOException → "IO"`에 닿지 않는다(`FCM_ERROR`).
- `PUSH_SENDER=fcm`이 이제 기동한다. 자격 증명은 워커를 켜지 않아도 기동 때 읽고 검사한다(Kotlin `Application.kt:80`). `TestNewSender`.
- 비교 시험: 두 시험 서버에 가짜 FCM(`/_test/fcm`, `/_test/fcm-requests`)을 더했다. Kotlin은 운영 `FcmPushSender`를 `HttpTransport`를 바꾼 `FirebaseApp`(고정 액세스 토큰)에, Go는 운영 `push.FCM`을 transport를 바꾼 `auth.API`에 붙인다. 시나리오 `push-fcm`(K와 G만)이 wire(메서드·URL·FCM이 따르는 헤더·정규 JSON 본문), 답마다의 요청 수, 분류를 비교한다. `push-group`의 원격 스누즈 pass도 가짜 FCM으로 보내 HIGH 명령의 wire를 비교한다. 처음 짠 `APNS_AUTH_ERROR` 경우는 challenge 없는 401이라 두 SDK 모두 토큰을 새로 받는데 Kotlin 시험 서버의 고정 토큰은 새로 받을 수 없어, Bearer challenge를 붙였다.
- G5 3단계 앞부분 리뷰 남은 이슈: 재시도 대기 검사를 좁혔다. drain 앞뒤로 행을 읽어 바뀐 `next_attempt_at`을 그 drain과 그 행의 이번 시도 범위로만 확인하고(`checkRetries`), 확인한 값만 가린다. TIMEOUT 경계, NULL 해시, priority 값은 Kotlin과 같거나 DB CHECK로 닿지 않아 주석과 README 'G2~G7에서 다룰 항목'에만 적었다.
- 결과: 실행 파일이 14.1MB에서 40.5MB로 커졌다(amd64, 기호 제거). SDK 최상위 패키지가 Firestore·Storage 클라이언트를 함께 링크한다. ADR 0039 결과에 적었다. README 알려진 차이 23(요청의 나머지 헤더, 토큰 캐시, 1MiB, 리디렉션, 문자열 아닌 `errorCode`, 재시도를 다 쓴 뒤의 401, 프로젝트 ID 없음).
- 변이 12개(단위 시험)와 비교 시험의 `APNS_AUTH_ERROR` 변이 모두 잡힘.

## Go G6 1단계: QR 로그인(2026-12-29, 브랜치 `server-go-g6`)

- 첫 커밋(G5 3단계 뒷부분 리뷰 남은 이슈): 401의 `WWW-Authenticate`를 Java `HttpCredentialsAdapter`처럼 `Bearer` 접두어(공백 없이)로 본다. 매개변수 없는 `Bearer` challenge면 토큰을 새로 받지 않는다(`TestAPIRetries` 3건, `TestFirebaseSignature` 1건).
- QR 로그인 라우트 7개를 `Pairings.kt`·`Routes.kt` pairingRoutes대로 옮겼다: 한도와 수명, 검사 순서, 틀린 코드의 커밋된 422, 승인 휴대폰 세션 확인, 한도가 찬 PC의 알람 없는 로그인, 브라우저 완료의 쿠키 세션, 감사 기록, 커밋 뒤 긴 대기 깨우기.
- 코드 난수는 Kotlin `SecureRandom`(`twoDigits`, `Collections.shuffle`)과 같은 수식이다(JDK 17로 잰 표). 비교 시험에서는 두 서버가 대본(`/_test/pairing-draws`)대로 뽑는다. Kotlin은 시험 소스에서 `PairingsKt`의 `SecureRandom`만 바꾸는 보안 provider로 한다.
- 정규화: QR 토큰·poll 비밀의 이름(`qr#n`, `poll#n`)과 그 HMAC·sha256, 네트워크 참조(`net:127.0.0.1`, `X-Forwarded-For`마다 `ip:`·`net:`), 거부 기록의 질의 뺀 경로.
- 시나리오 6개(`parity/g6_test.go`)와 `web-contract`의 QR 단계를 넣었다. 웹 계약 골든 5개를 `contractNotYet`에서 지워 Go 골든이 56개가 됐다. G5 몫은 남지 않았다.
- Go만의 변경: 종료 때 긴 대기를 바로 풀어 지금 상태로 답한다(README 알려진 차이 24). 그대로 두면 25초 대기가 종료 제한 10초를 넘는다.
- 변이 11개 중 10개가 잡혔다. 잡히지 않은 하나(`seen`과 같을 때만 기다리기 빼기)는 결과가 같다.
- 첫 CI(#127)의 Kotlin 비교에서 두 가지가 드러나 고쳤다. PC 취소의 204에 Kotlin은 `respondText("")`라 `content-type: text/plain; charset=UTF-8`가 붙는다(Go도 `WriteEmpty`). 그리고 `X-Forwarded-For`가 없으면 Kotlin은 호스트 이름으로 주소 참조를 만든다(알려진 차이 2). 그래서 페어링 시나리오는 Caddy처럼 그 머리글을 보낸다(`S.ForwardedFor`). 손으로 적은 상태·오류 코드와 코드 대본은 Kotlin에서도 그대로 맞았다.
- 1단계 리뷰 남은 이슈(2단계 커밋에 함께): README의 상태 읽기 검사 순서 문장을 바로잡았다(경로 ID → `wait` → `seen`, 비밀은 서비스가 행을 읽은 뒤). 승인 라우트는 커밋이 성공했을 때만 긴 대기를 깨운다(Kotlin은 예외가 나서 깨우기에 닿지 않음).

## Go G6 2단계: 권리와 Firebase 계정 삭제(2026-12-29, 브랜치 `server-go-g6`)

- 권리 라우트 6개를 `Rights.kt`·`Routes.kt` 252-286대로 옮겼다: 데이터 열람, 내보내기 작업과 15분 받기 창, 승계 선택이 있는 계정 삭제, 일회용 토큰으로 읽는 삭제 상태(주소마다 1분 30회). 정기 작업의 권리 부분(`completeExports`, `processDeletions`)은 `App.CompleteExports`·`App.ProcessDeletions`이고 두 비교 시험 서버의 `/_test/rights-jobs`로 돈다(운영 고리는 3단계).
- `endMembership`에 Kotlin의 `journaled` 인자를 더하고 `departAccount`를 옮겼다(G4 2단계 리뷰 남은 이슈). 감사 기록의 빈 참조는 NULL로 고쳤다(Kotlin과 같게).
- Firebase 계정 삭제는 오케스트레이터가 전달한 기본값대로 Firebase Admin Go SDK v4.23.0의 `auth.Client.DeleteUser`다(ADR 0039 덧붙임, 계획서 §2 고침). SDK에는 키 대신 검증기의 `auth.API`를 쓰는 transport를 준다(같은 키·프로젝트·토큰). 쓰지 않는 토큰 소스를 함께 줘서 SDK가 Application Default Credentials를 찾으며 GCE 메타데이터를 부르지 않게 했다(FIFO 시험으로 확인). `FIREBASE_AUTH_EMULATOR_HOST`가 있으면 기동을 거부한다.
- Java SDK의 재시도를 하고 Go SDK의 재시도를 막는 처리를 FCM 송신기에서 `auth.SDKCall`·`auth.SDKTransport`로 옮겨 둘이 함께 쓴다. 답의 분류는 Java SDK 9.11.0 `AuthErrorHandler`를 바이트코드로 읽어 맞췄다(Jackson, 멤버마다 채우다 구문 오류에서 멈춤, `message`의 `:` 앞을 trim, `USER_NOT_FOUND`면 완료, 검사 예외가 아닌 예외는 경고 로그).
- 시나리오 `rights-export`·`rights-deletion`(교차), `deletion-status-limit`, `auth-deletion`(가짜 Identity Toolkit, 경우 20개, 요청 wire·요청 수·작업 결과)과 `web-contract`의 권리 단계를 넣었다. 권리 골든 8개를 `contractNotYet`에서 지워 Go 골든이 64개가 됐고 `ApiStatus`만 남았다.
- 변이 16개 모두 잡혔다(내보내기 만료 빼기는 처음에 잡히지 않아 `rights-export`에 행 단언을 더함). README 알려진 차이 25(요청마다 20초, 나머지 헤더, 1MiB·charset·Jackson 한도, 리디렉션, 128자 넘는 subject, 401과 토큰 캐시).

## Go G6 3단계: 비교 시험 샤드, 정기 작업·운영 명령(2026-12-29, 브랜치 `server-go-g6`)

- 비교 시험 잡을 샤드 두 개로 나눴다(`PARITY_SHARD`, `server-go/parity/shard.go`, 따로 커밋). G6 2단계 CI #131에서 잡 하나가 10분으로 가장 긴 잡이 됐기 때문이다. 시나리오는 목록 순서대로 번갈아 나누고(#131 시간으로 177초 대 177초), `web-contract`와 영수증 봉인 규칙은 웹 검사를 하는 첫 샤드에 고정한다. 각 시나리오는 한 샤드에서 전부, 전과 같은 순서로 돈다. 아티팩트는 `parity-1`·`parity-2`.
- 샤드 결과(CI #132): 비교 시험 1/2 5분 18초, 2/2 4분 17초(전에는 잡 하나 10분 4초). 잡 로그로 확인한 시나리오는 50개와 47개, 합 97개로 #131과 같은 집합이고 겹치지 않는다. `web-contract`와 영수증 봉인 규칙은 첫 샤드에서만 돈다.
- 앞부분(정기 작업): `internal/service/housekeeping.go`가 Kotlin `Housekeeping.runOnce`를 같은 순서로 옮겼다. 권리 작업, 철회 원장 내보내기(UTC 날짜별 JSONL, `Instant.toString` 표기), 옛 영수증 봉인(프로세스마다 한 번), 보존 문장 16개, 원장 파일 정리(링크·폴더는 남김), 페어링 만료·삭제, 한도 정리. 운영 `serve`가 `WORKER_ENABLED`일 때 60초마다 돌린다. G6 2단계 리뷰의 남은 이슈대로 운영 경로에 연결했고, `cmd/server` `TestServeHousekeeping`(운영 빌드 `serve`, 주기 50ms)으로 확인한다. 계획서 4.2 6(전환 조건)에 결과를 적었다.
- 비교 시험 갈고리 `/_test/housekeeping`(두 서버)과 reset의 `journalDir`(실행마다 폴더 하나, 전환해도 넘김)을 더했다. 시나리오 7개(모두 교차, `parity/g6p3_test.go`): 보존 규칙마다 행을 남기는 마지막 순간과 1ms 뒤를 돌리고(`edge`), 셈과 원장 폴더 내용을 교환으로 기록해 중간 상태도 비교한다. 기대는 규칙에서 손으로 정했다(끝나야 할 행은 앞에서 남고 뒤에서 0, 남을 행은 그대로, 원장 줄의 `at`과 파일 이름).
- 변이 12개(로컬)가 모두 잡혔다. 전달 상태 조건 빼기는 처음에 살아남아, 같은 순간에 들어간 재시도 대기 행을 시나리오에 더했다.
- README: 'G6 3단계 앞부분', 갈고리 목록, 알려진 차이 26(정기 작업 로그 모양), 차이 6 문장 갱신. `auth-deletion` 경우 수를 21개로 바로잡고 경우마다 결과를 다시 적었다(G6 2단계 리뷰).
- 뒷부분(운영 명령): `cmd/server/commands.go`(`unseal-receipts`, `reapply-revocations <dir>`, `start-sync-generation <dir> --after-restore`, 끝 상태 0·1·2)와 `internal/service/ops.go`(영수증 봉인 해제, 원장 읽기·다시 적용과 큐 정리, 동기화 세대와 그 파일), `queries/ops.sql`. 명령줄 메시지·효과 문구·로그의 수는 Kotlin `runCommand`와 같다. 마이그레이션 대신 스키마 확인(사용자 결정), 남는 인자·없는 폴더 거부, 원장의 붙은 줄 수리는 Go만의 동작이라 README 알려진 차이 27에 적었다.
- 3단계 앞부분 리뷰 남은 이슈: `TestShardsCoverScenarios`를 CI parity 잡의 `-run`에 넣었다. 정기 작업 주기를 Kotlin처럼 실행이 끝난 뒤 60초 쉬게 바꿨다(`restEvery`, `TestRestEvery`, Ticker로 되돌리면 실패). 원장 읽기 규칙을 정했다: 잘린 조각 뒤에 온전한 항목이 붙은 줄은 읽히는 항목만 쓰고 경고(잘린 항목은 표시되지 않아 다음 내보내기가 다시 씀), 그 밖의 읽을 수 없는 줄은 파일·줄로 명령 전체 거부(Kotlin은 어느 경우든 실패). 인스턴스가 여럿이면 `ProcessDeletions` 감사가 두 번 남을 수 있음을 README에 한 줄 적었다.
- 비교 시험: 갈고리 `/_test/command`(두 서버), 시나리오 4개(모두 교차, `parity/g6p3b_test.go`): 봉인 해제, 세대와 명령줄 거부, 손으로 쓴 원장 24항목의 다시 적용, 내보낸 원장으로 복원 뒤 다시 적용. 정규화에 row JSON 안의 초대 토큰(`\"token\":\"…\"`, 봉인 해제한 영수증)을 더했다(`TestRenderNamesUnsealedInviteTokens`).
- 변이 11개 중 10개가 잡혔다. 멤버십 끝의 `GREATEST`를 값 그대로로 바꾼 것은 같은 결과(앞의 epoch 검사 때문에 원장 epoch를 넘을 수 없음). 계획서 4.2 7에 Go 이미지 복구 런북의 migrate 순서를 적었다.
- 3단계 뒷부분 리뷰 반영(병합 전 수정): 원장의 잘린 조각은 `{"seq":N,`까지 온전하고 그 seq의 온전한 항목이 원장 어딘가에 있을 때만 버린다. seq를 읽을 수 없거나 온전한 항목이 없으면 명령 전체를 거부한다(늦게 커밋된 작은 seq가 잘린 항목을 다음 500개 묶음 밖으로 밀고 DB를 잃는 경우, `TestReadJournalRepairs`). 정규형이 아닌 원장 UUID로 항목을 건너뛰거나 Owner 선택을 무시할 때 seq와 종류만 경고로 남긴다. 변이 6개가 모두 잡혔다. 세대 파일이 깨지면 0으로 읽는 것은 Kotlin과 같아 그대로 둔다.


## 새 Android 앱 R2 2부 1단계: OS 예약 한도(2026-12-28, 브랜치 `android-r2b`, 사용자 결정, ADR 0037)
- 사용자 결정(2026-12-28): 가까운 회차부터 상한까지만 OS에 걸고 나머지는 계획에만, 울리거나 대사가 돌 때 채움, 스누즈·늦은 울림의 자리를 따로. PRD 6.3.2 부하 시험 함께.
- 구현(`AlarmEngine`, 새 `ReservationBudget`): 예산 전체 480, 계획 400(근거는 ADR 0037 결정 1: 500에서 예산이 세지 않는 알람 20, 진행 중인 울림 80. 400이면 알람 200개까지 다음 2회차 모두).
  - 진행 중인 울림이 먼저 자리를 받고, 계획 회차는 이른 순서로 넣다 들지 못한 첫 회차에서 멈춘다(API 31·32에서 둘을 쓰는 이른 회차를 하나를 쓰는 먼 회차가 앞지르지 않게). 넘는 회차는 대기이고 결과의 `deferred`에 든다(실패 아님, 저장 안내는 "예약됨").
  - 필요 없어진 예약과 대기로 밀려난 예약을 먼저 취소하고 묻는다. 트리거가 1분 안인 대기 회차는 서 있던 알람을 지킨다. 로그 `DEFERRED_DISARMED`, `DEFERRED`, `RECONCILED`의 `deferred`·`tookMs`.
  - 자리는 회차마다 대사 뒤 서 있을 수 있는 알람 수로 센다. 처음 계산(필요한 수와 기록의 수 가운데 큰 것)은 변이가 살아남아 따져 보니 틀렸다: 권한이 돌아온 대사에서 다시 요청한 알람 시계 옆에 남는 부정확 알람과, 쌍의 한쪽만 온 회차의 다른 쪽을 세지 못했다. 시험 둘로 고정했다.
- ADR 0037(새로): ADR 0035 결정 6의 "한도에 닿으면 가장 먼 회차가 알람 없이 남는다"와 받아들인 것 "먼저 서 있던 예약이 자리를 지킨다·스누즈가 서지 못한다"를 대체. 0035는 "일부 대체됨(→ 0037)". PRD 6.3.2 개정 문구는 제안만 적었다(오케스트레이터 몫).
- 부하 시험: LXC `ReservationBudgetTest`(12개, 그 가운데 알람 600개로 30시간). redroid에서 디버그 빌드 전용 시험용 수신기 `LoadProbeReceiver`(adb에서만, `android.permission.DUMP`)로 한도 500, 600개 첫 대사(400 예약, 800 대기, 2.7초), 같은 시각 100개의 연속 트리거 뒤 채우기를 확인했다.
- 부하 시험이 찾은 것: 같은 시각 트리거가 몰리면 대사(약 1초)를 하나씩 끝낼 때까지 방송이 기다려, 1분 넘게 늦게 닿은 회차를 앞선 대사가 사라진 것으로 보고 늦은 울림을 다시 요청했다(100개 중 66개). R2 1부부터 있던 동작이고, 2단계(울림)에서 수신기를 빨리 끝내고 울림을 상태로 정하는 것과 함께 고친다.
- 검증: LXC `:core:alarm` 107, `:app` 7, 변이 15개 모두 시험에 걸림(최종 코드). redroid 결과와 CI는 `docs/android-next-verification.md`.

## 새 Android 앱 R2 2부 1단계 리뷰 수정(2026-12-28, 브랜치 `android-r2b`)
- 반려 셋.
  - 1분 안 보호 예약이 선발 뒤에 덧붙어 예산 밖이었다. 이제 트리거가 온 회차와 1분 안 서 있는 예약을 먼저 넣고 예산에서 뺀 뒤 남은 자리로 고른다.
  - 대기로 밀면서 전달 기록을 지웠다(07:05 전달 뒤 시계를 06:50으로). 트리거가 온 회차는 대기로 밀지 않고, 대기로 밀리는 다른 예약도 전달 기록은 남긴다.
  - ADR 사실 오류. "대기 회차는 선 회차보다 늦다"는 같은 시각을 빠뜨렸다(07:00에 401개면 하나가 늦게 울림). 계획 회차를 같은 시각 묶음으로 통째로 넣거나 미루게 코드로 막았다. 아직 오지 않은 계획 트리거 가운데 가장 이른 시각만은 앞에 묻는 대사가 없어 계획 400을 넘어 남은 전체만큼 넣고, 그래도 남는 회차가 늦는 한계를 ADR "받아들인 것"에 적었다. "알람 200개에 다음 두 회차" 문구는 400이 OS 예약 수라는 점과 API 31·32에서 더 적다는 점으로 고쳤다.
- 검증: LXC `:core:alarm` 111(`ReservationBudgetTest` 16, 반려마다 시험), `:app` 7, 변이 21개 모두 시험에 걸림. 앞 커밋의 CI #99는 초록(웹 e2e 두 잡은 무관한 실패로 다시 돌림).
- 2단계로 넘기는 것(오케스트레이터 확인): 트리거가 오지 않을 때 대기 회차를 채우는 부팅·주기 대사, 같은 시각 트리거 100개의 중복 늦은 울림.

## 새 Android 앱 R2 2부 1단계 2차 리뷰 수정(2026-12-28, 브랜치 `android-r2b`)
- 반려 하나: 1분 보호를 다시 요청하는 회차에도 적용했다. API 31·32에서 강제종료 뒤 09:59:30에 앱을 열면 10:00 회차 300개가 모두 보호로 먼저 들어가고 쌍으로 다시 요청돼 600건, 한도에서 거절.
- 고친 것: 보호는 사라졌다는 증거(감시 작업, PendingIntent, 다음 알람 시계)가 없는 알람에만 한다(`mayStand`). 보호하는 회차가 옆에 다시 요청할 알람은 남은 전체 안에서 가까운 순으로 고르고, 자리가 없으면 서 있는 것만 지킨다(`KEPT_DUE` `BUDGET`). 알람이 모두 사라진 회차는 다른 회차처럼 예산 안에서 고른다(가까운 순, 같은 시각 묶음). ADR 0037 결정 2·4와 README.
- 검증: LXC `:core:alarm` 114(새 시험 3), `:app` 7. 앞 커밋 엔진에서는 새 시험 3개가 실패. 변이 5개 모두 잡힘(감시 작업 변이는 시험에 다른 앱의 알람 시계를 넣어 잡음).

## 새 Android 앱 R2 2부 2단계 앞부분: 울림(2026-12-28, 브랜치 `android-r2b`, ADR 0038)
- 범위(오케스트레이터 지시 1·2·3·6): 울림 서비스·화면, 회차 상태로 울림 판정, 수신기는 기록과 울림 시작만, 요청 직후 extras를 고치기 전에 온 트리거의 전달 기록, CI #101·#102 결과. 4(부팅·주기 대사)와 5(울림 준비 화면)는 2단계 뒷부분으로 나눴다.
- 트리거: `AlarmEngine.onTrigger`가 회차 하나만 읽는다. 늦은 울림이면 `RingStarted`를 먼저 적고 트리거 시각이 지난 예약을 전달로 적는다(`markDue`). 끊긴 울림은 같은 cycle로 재개하고, 이 프로세스가 울리고 있으면 아무것도 안 한다. 전체 대사는 `Reconciles`가 1초 묶음으로 돈다.
- 울림: `RingController`·`ActiveRings`·`AndroidRinger`·`AlarmRingingService`(ADR 0016 FGS 유형), 제한 알림, fail-open(남의 `CancellationException` 포함, 시험이 찾음), `RingPlayer`(포커스 3초, 통화 대기, 번들 소리와 램프, 소리만 진동 대체, 화면 꺼짐 뒤 진동), `RingingNotifications`(옛 채널 ID, 전체 화면 알림, 잠금 화면 일반 이름, 버튼은 `AlarmActionReceiver`).
- 모듈: 새 `:feature:ringing`에 `app.larmu.engine.AlarmActivity`·울림 화면(PRD 4)·`RingingTexts` 구현·채널 이름. ADR 0034는 "일부 대체됨(→ 0038)". ui-contract README 규칙 5에 새 앱 위치.
- 검증: LXC `:core:alarm` 140, `:app` 10, `:feature:ringing` 5, 변이 10개 모두 잡힘(중복 가드 하나 지움, 묶음 시험 강화). redroid에서 같은 시각 100개 → 3.8초 안에 모두 한 번씩 울림, 늦은 울림 재요청 0(1단계에서는 66개가 1분 넘게 늦음). 강제종료 뒤 재개, 앱 안 전환, 화면·알림 버튼. 재개된 울림 순서 문제를 찾아 고침. 결과는 `docs/android-next-verification.md`.
- 남은 것: 2단계 뒷부분(DE 사본, `RecoveryReceiver`, 주기 대사 `ReconcileWorker`, 울림 준비 화면의 정확 권한·백그라운드 제한·알림·전체 화면 알림, 디버그 울림 기록). 실기기 매트릭스 A는 그 뒤 한 번에.
- 오늘 함께 발견한 미결: redroid에서 백그라운드 FGS의 오디오 포커스가 거절돼 소리가 정시 + 3.1초에 시작한다(ADR 0016의 3초 재시도). 실기기에서 같은지 확인이 필요하다(5초 SLI).

## 새 Android 앱 R2 2부 2단계 앞부분 첫 리뷰 수정(2026-12-28, 브랜치 `android-r2b`, ADR 0038)
- 반려 1: 전달과 울림 기록 사이에 프로세스가 끝나면 울림을 놓쳤다. `onTrigger`의 전달·판정·울림을 한 트랜잭션으로 묶었다. 또 대사가 전달 기록만으로 늦은 울림·재개를 건너뛰지 않게 했다. 늦은 울림 판정은 원장에 울림이 없다는 뜻이다.
- 반려 2: 지난 cycle의 답이 스누즈 끝 울림과 타이머를 지웠다. 이제 답은 그 사람이 본 cycle에만 닿고, 거절된 답은 울림을 그대로 둔다. 예외는 `TERMINAL`·`FAIL_OPEN`·`ENGINE_FAILED`다. `ActiveRings.remove`는 cycle을 받는다.
- 반려 3: 포커스를 곧바로 받으면 진동이 미디어 준비 뒤에 시작했다. 진동을 먼저 시작하게 고쳤다. 소리만 울림은 그동안 진동하지 않는다.
- 함께: 시험만 쓰던 `reconcileAll(delivered)`를 지우고 23곳을 실제 경로로 옮겼다. 울리는 회차의 예약을 취소하던 것을 그대로 두게 했다. 시험을 옮기자 ADR 0037의 쌍 알람 규칙(거절된 스누즈를 다시 물어 줄 알람)과 어긋나는 것이 드러났다.
- 검증: LXC `:core:alarm` 149, `:app` 10, `:feature:ringing` 5, 변이 12개 모두 잡힘. redroid에서 같은 시각 100개를 회차마다 한 번 울림(재요청 0, `DISARMED` 0), 진동이 포커스보다 먼저(거절·받음 둘 다), 강제종료 뒤 재개 100과 시작 순서. 결과는 `docs/android-next-verification.md`.
- 받아들인 것: 시계를 되돌린 뒤 처리된 트리거는 제 시각을 다시 묻지 않는다. 제 시각이 다시 지난 뒤 대사가 돌 때 늦은 울림으로 묻는다(주기 대사는 2단계 뒷부분).

## 새 Android 앱 R2 2부 2단계 앞부분 2차 리뷰 수정(2026-12-28, 브랜치 `android-r2b`, ADR 0038 결정 6·9)
- 반려 1: 롤백 뒤 1분 안에 앱을 다시 열면 놓쳤다. 정확 알람이 온 뒤 트랜잭션이 롤백되면 PendingIntent는 남는데, 첫 대사가 그것을 보고 옛 예약을 `KEPT_DUE`로 뒀다.
  - 이제 시각이 지난 알람 시계는 트리거 기록 없이 PendingIntent만 남았으면 서 있지 않다(`TRIGGER_CAME`). 시각은 제 시각이고, 가깝게 요청했으면 요청 5초 뒤다(`FUTURITY`). 그러면 대사가 곧바로 늦은 울림을 묻는다.
  - 같은 시각 100개 묶음이 다시 묻지 않게, 이 프로세스에 같은 시각의 트리거가 왔으면 나머지는 오는 중으로 본다(`momentsHere`).
  - 다시 요청한 알람 시계는 `registeredAt`을 고친다. ADR 0035·0037은 이 부분만 0038로 일부 대체했다.
- 반려 2: 이전 알림의 버튼이 새 cycle을 껐다. cycle을 버튼 식별(data)에 넣어 cycle마다 PendingIntent를 따로 두고, 끝난 울림의 버튼은 취소한다. 옛 앱의 버튼(cycle은 extra)도 읽는다.
- 리뷰가 남긴 것: 쌍 예약은 두 알람이 모두 온 뒤에도 울림이 끝날 때까지 예산 1을 센다. ADR 0038 "받아들인 것"에 적었고, 2단계 뒷부분에서 고칠 수 있으면 고친다.
- 검증: LXC `:core:alarm` 157, `:app` 11, `:feature:ringing` 5, 변이 13개 모두 잡힘. redroid에서는 차가운 프로세스로 같은 시각 100개를 받아 회차마다 한 번 울렸다(+5.7초까지 왔고 재요청 0). 알림 버튼의 data에 cycle이 있고, 알림에서 누른 스누즈는 cycle 1 버튼을 취소했고, 다시 울릴 때는 cycle 2 버튼만 있었다. 결과는 `docs/android-next-verification.md`.


## 새 Android 앱 R2 2부 2단계 앞부분 3차 리뷰 수정(2026-12-28, 브랜치 `android-r2b`, Hard problems, ADR 0038 결정 9·10)
- 반려: `registeredAt`에 대사 시작 시각을 적었다. AlarmManager는 요청을 받은 때부터 5초를 세므로, 07:09:50에 시작해 07:09:53에 요청한 늦은 울림을 07:09:56 대사가 이미 온 것으로 보고 교체해 창 밖으로 밀었다. 같은 계열이 세 번 반려돼 사용자 결정으로 Hard problems가 판정 전체를 다시 봤다.
- 원칙(결정 10): 알람 시계를 바꿔서 놓칠 수 있는 것은 AlarmManager가 아직 들고 있는 알람뿐이다. 이미 놓은 알람의 방송은 다시 물어도 그대로 온다. 그래서 `firesBy` + `SLACK`까지는 바꾸지 않고, 그 뒤의 기다림은 근거가 있을 때 짧게만 한다. 두 번 울림은 회차 상태가 막는다.
- 고친 것:
  - `registeredAt`은 `SET` 뒤 읽은 시각이고, `firesBy` = max(트리거, `registeredAt` + 5초)다. "왔다"는 `firesBy` + `SLACK`부터, 1분 창의 끝은 `firesBy` + 1분이다.
  - 마감 가드(`TOO_LATE`), 늦은 울림·재개의 부정확 알람 규칙, 재확인(`recheckAt`, `Rechecks`, `Reconciles.at`)을 더했다.
  - 같은 시각 증거는 마지막 트리거 뒤 `SLACK`까지만 쓴다. 무작위 모델 시험이 1분 규칙의 놓침을 찾았다. "시작 전 시각만" 안은 기존 시험이 잡아 버렸다.
- 모델 시험 `ReservationModelTest`: 가짜 AlarmManager(받은 때부터 5초, 창, 자기 지연, 500 한도, 늦게 놓이는 PendingIntent, 강제종료·재부팅·권한 회수), 아무 때나 끝나는 프로세스, 막히는 방송 대기열, 사람의 답을 시드마다 섞는다. 두 번 울림, 기록이 말하는 알람 시계 밀기, 기한 안 울림·재개, 예산 안 거절을 매번 확인한다. 기본 280회(15초), `LARMU_MODEL_SEEDS`·`LARMU_MODEL_SEED`.
- 검증: LXC `:core:alarm` 167, 모델 1500회 세 번, 변이 8개 모두 잡힘(3차 리뷰 버그 그대로인 변이는 모델과 반례 시험이 함께 잡음). CI #115·#116에서 새 Android 잡은 초록이고, 웹 e2e 한 샤드씩(글꼴 다운로드 503, 웹 화면 시험)만 무관하게 실패했다. redroid에서는 차가운 프로세스로 같은 시각 100개를 받아 재요청 0으로 한 번씩 울렸다. 묶음 도중 `am crash`로 잃은 트리거 둘(롤백 1, 방송 유실 1)은 재확인이 +12.7초에 늦은 울림으로 물어 +19초에 울렸다. 결과는 `docs/android-next-verification.md`.
- 환경: 로컬 `:app:assembleDebug`가 KSP(Hilt)의 클래스 초기화 교착으로 한 번 멈췄다(CPU 0%, 두 KSP 작업자가 서로의 클래스 초기화를 기다림). 빌드를 끊자 그 daemon이 스스로 끝났고, `--max-workers=1`로 다시 빌드했다.
- 받아들인 것(ADR 0038): AlarmManager가 `SLACK`보다 늦으면 몇 초 밀 수 있음, 재확인은 프로세스 안에서만, 울림 창 끝 10초는 PendingIntent 위에 묻지 않음, 대기 중인 둘째 사본과 강제종료 뒤 첫 대사 중단의 몇 초, 대기열이 `SLACK`보다 막히면 남는 알람, 모델이 흉내 내지 않는 것(시계 변경, 업데이트, Direct Boot, 여러 사용자).

## 새 Android 앱 R2 2부 2단계 앞부분 4차 리뷰 수정(2026-12-29, 브랜치 `android-r2b`, Hard problems, ADR 0038 결정 10)
- 반려: `SLACK` 기다림과 마감 가드가 겹쳐 복구할 수 있는 울림을 놓쳤다. 07:09:47에 온 늦은 울림을 받은 프로세스가 기록 전에 끝났다. 07:09:48 대사는 `SLACK` 때문에 기다렸고, 07:09:53쯤 재확인은 가드에 걸려 07:10 마감을 넘겼다. 모델 시험은 기한 끝 1분 안의 고장을 예외로 빼고 자기 지연을 4.5초까지만 두어 이것을 보지 못했다. 3초 반례(3차 리뷰)는 해결로 확인받았다.
- 고친 것(엔진):
  - 기다림의 끝 `lastWait` = max(`firesBy`, 울림의 끝 − `RECHECK_LAG` − 10초). 알람 시계의 `SLACK` 기다림, 같은 시각 묶음의 기다림, 늦은 울림·재개의 부정확 알람의 1분 기다림과 그 재확인 시각이 이것을 넘지 않는다. 울림의 끝은 그 회차의 `Reconciler` 판정을 이분 탐색해 찾는다.
  - 기다려도 되는지는 그 회차를 판정할 때의 시계로 본다.
  - 한도로 거절된 알람 시계 교체 뒤, 아직 울릴 옛 알람 시계는 취소하지 않는다(ADR 0035 결정 5를 좁힘). 2000시드 모델 시험이 찾은 것으로, 3차 리뷰 전부터 있던 경로다.
- 고친 것(모델 시험):
  - 1분 예외를 "고장 뒤 가드가 닫히기 전에 판정한 대사가 있었는가"로 좁혔다. 그 밖의 예외는 셋이다: `SLACK`보다 긴 OS·프로세스 지연, 늦은 재확인 대사, 방송 대기열.
  - `SLACK`보다 긴 자기 지연, 창 끝 가까운 열기·닫힘·끊김, 몇 초 안의 다시 열기를 넣었다.
  - 약속 값은 모델이 따로 둔다. 변이 시험용 `LARMU_MODEL_ALL`을 더했다.
  - 고치기 전 엔진은 기본 시드에서도 실패한다(EXACT 4/100, SMALL 2/60).
- 문서: ADR 0038 결정 9·10과 "받아들인 것"의 마감 가드 문장(실제로 놓치는 세 경우)을 고쳤다. 4차 리뷰 표와 0035·0037에서 바뀌는 것, 0035·0037 상태 줄, ADR 목록, android/README도 고쳤다.
- 검증: LXC `:core:alarm` 174 통과(모델 기본 280회, 16초). 고친 엔진으로 모델 시험 구성마다 2000시드(1만 회) 통과. 고치기 전 엔진은 400시드에서 EXACT 8·SMALL 17·PAIRS 1이 실패하고, 기본 시드에서도 실패한다. 변이 여섯 가운데 M1·M3·M4는 모델이, M2·M5·M6은 경계 시험이 잡는다(M6은 2000시드 모델이 처음 찾은 동작). CI #121은 18개 잡이 모두 초록이다(`docs/android-next-verification.md`). redroid는 돌리지 않았다(창 끝 몇 초와 한도 거절의 경계라 그 시점을 만들 수 없다).

## 새 Android 앱 R2 2부 2단계 앞부분 5차 리뷰 수정(2026-12-29, 브랜치 `android-r2b`, Hard problems, ADR 0038 결정 10)
- 반려: 마감 가드와 OS 요청 사이에 Room 쓰기가 늦어지면 정상 울림을 놓쳤다. 07:09:49 대사가 살아 있는 예약(`firesBy` 07:09:49)의 교체를 허용했고, 가드를 지난 뒤 `ledger.ensure()`가 3초 걸려 AlarmManager가 07:09:52에 받았다. 07:09:53에 올 수 있던 알람 대신 새 알람이 07:10:01에 와서 창을 넘겼다. 모델 시험은 원장 읽기에만 지연을 넣어 이것을 보지 못했다. 4차 리뷰 반례는 해결로 확인받았다.
- 사용자 결정(2026-12-29): 이 건만 좁게 고친다. 다음 재리뷰는 이 수정만 보고, 그 뒤 새로 나오는 몇 초 단위 타이밍 경계는 반려하지 않고 ADR 0038 한계와 남은 이슈로 넘긴 다음 2-2a를 병합한다.
- 고친 것(엔진): 마감 가드를 AlarmManager에 묻기 직전에(원장을 쓴 뒤) 그때 시계로 다시 읽는다. 닫혔으면 묻지 않는다. 새로 묻는 회차에서 아직 받아들여진 요청이 없으면 두 알람의 PendingIntent를 보고 있는 것과 기록을 그대로 둔다. 그 뒤의 요청이면 그 요청만 뺀다. 다른 교체 조건은 다시 보지 않는다("왔다"는 시간이 갈수록 참이 되고, 1분 보호는 여유가 55초다).
- 고친 것(모델 시험): 대사의 원장 쓰기에 지연(2%는 1~7초)을 넣었다. 창 끝과 롤백 뒤 다시 열 때 기기가 바쁜 때(쓰기 1~3초, 알람 2~4.9초 늦음)를 넣었다. 들고 있는 알람 시계 위에 가드가 닫힌 뒤 늦은 울림·재개를 묻지 않는지 확인한다. "판정한 때"는 원장에 쓰기 시작한 때로 센다.
- 문서: ADR 0038 결정 10(5차 리뷰 반례, 시각 표, 마감 가드, `RECHECK_LAG`의 몫, 모델 시험), "받아들인 것"의 재확인·마감 가드 문장, 5차 리뷰 표를 고쳤다. ADR 목록과 android/README도 고쳤다.
- 검증: LXC `:core:alarm` 175 통과(모델 기본 280회, 16초). 고친 엔진으로 모델 시험 구성마다 2000시드(1만 회) 통과. 고치기 전 엔진은 기본 280회에서 3회, 구성마다 500시드에서 18/2500이 실패한다. 새 단위 시험(`theDeadlineGuardIsReadAgainAsAlarmManagerIsAsked`)도 고치기 전 엔진에서 실패한다. redroid는 돌리지 않았다(창 끝 몇 초의 경계라 그 시점을 만들 수 없다). CI #125는 18개 잡이 모두 초록이다(`docs/android-next-verification.md`).

## 새 Android 앱 R2 2부 2단계 뒷부분 1: 복구 수신기와 주기 대사(2026-12-29, 브랜치 `android-r2b`, ADR 0040)
- 2-2b를 셋으로 나눴다: 복구 수신기·주기 대사(이번), Direct Boot 사본, 울림 준비 화면. 시작 전에 Hard problems의 2-2a 수정(`92258a73..9aed18e6`, ADR 0038 결정 9·10)을 읽었다. 판정은 바꾸지 않았다.
- 복구 수신기 `app.larmu.engine.RecoveryReceiver`(옛 이름): BOOT_COMPLETED, LOCKED_BOOT_COMPLETED, MY_PACKAGE_REPLACED, TIME_SET, TIMEZONE_CHANGED, SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED. 잠금 해제 뒤면 `goAsync` 안에서 `reconcileAll`을 끝까지 돌리고 방송을 마친다(묶음 1초를 쓰지 않음). 잠금 해제 전에는 로그만. USER_UNLOCKED는 매니페스트 수신기에 오지 않아 뺐다.
- 주기 대사: WorkManager 고유 주기 작업(`larmu.reconcile`, `app.larmu.engine.ReconcileWorker`, 옛 이름), 15분, 첫 실행도 15분 뒤, `KEEP`. 앱 시작과 복구 수신기가 예약한다. WorkManager는 시작 초기화를 빼고 `LarmuApp`(`Configuration.Provider`, `HiltWorkerFactory`, JobScheduler ID 1000~99999)로 필요할 때 시작한다. 잠금 해제 전에는 부르지 않는다. work 2.12.0, androidx.hilt hilt-work 1.4.0.
- 쌍 예약의 예산 셈(ADR 0038 남은 것)은 확인만 했다. 더 세는 쪽이라 한도를 넘지 않는다. 고치려면 알람별 전달 기록과 `keptCount`를 바꿔야 해서(판정 변경) 결정 대기로 올렸다(ADR 0040 받아들인 것).
- 문서: ADR 0040(새로), ADR 목록, android/README(복구 절, 옛 이름 표, 버전 표), 검증 기록.
- 검증: LXC `:app` 17(새 `RecoveryTest` 6)·`:core:alarm` 175 통과, 변이 9개 모두 잡힘. redroid(Android 15)에서 시간대 변경·업데이트·재부팅 뒤 대사, 재부팅 뒤 정시 트리거와 울림 시작, WorkManager 주기 대사(15분 뒤 `PERIODIC`)를 확인했다. 시계 변경은 VM 커널 시계라 redroid에서 하지 않았다. 실제 소리·진동과 암호 잠금 기기는 실기기 몫.

## 새 Android 앱 R2 2부 2단계 뒷부분 1 첫 리뷰 수정(2026-12-29, 브랜치 `android-r2b`, ADR 0040 결정 1·5·6)
- 반려: 복구 수신기가 대사를 끝까지 돌리는 동안 같은 프로세스의 알람 방송이 기다렸다. 부팅 대사가 창 끝 가까이 물은 늦은 울림이 창이 닫힌 뒤 처리되어 울리지 않았다.
- 고친 것:
  - 복구 수신기는 대사를 WorkManager 작업(API 31+ expedited, 태그 `larmu.recover`)으로 넘기고 작업이 적히면 방송을 마친다. WorkManager 실패 때는 프로세스 안 묶음으로 돈다.
  - 트리거는 수신기가 맨 먼저 읽은 받은 때로 판정한다. 와서 기다리는 트리거가 있으면 새 대사를 시작하지 않는다. 기다려야 하는 트리거는 방송을 먼저 마친다. 예약 판정(ADR 0038 결정 9·10)은 그대로다.
- 남은 이슈(반려 아님)의 `goAsync` 제한 시간: 문서에 틀린 설명은 없었다. ADR 0040 결정 6에 맞게 적었다(받은 때부터 세고 초기화·뮤텍스 대기 포함, 전경 약 10초, 백그라운드는 더 김).
- 문서: ADR 0040(결정 1, 새 결정 5·6, 받아들인 것, 리뷰 표), ADR 0038 상태 줄(결정 1 보충), ADR 목록, android/README(트리거, 복구), 검증 기록.
- 검증: LXC `:core:alarm` 179·`:app` 22(+`RingingFlowTest` 5 다시)·`:feature:*` 9 통과, 변이 12개 모두 잡힘. redroid에서 600개 중 100개가 재부팅 중 지나간 뒤, 복구 방송은 작업이 적히자 끝나고 늦은 울림 100개가 회차마다 한 번 울렸다. 묶음 대사 중에 온 46개는 방송을 먼저 마쳤다.

## 새 Android 앱 R2 2부 2단계 뒷부분 1 2차 리뷰 수정(2026-12-29, 브랜치 `android-r2b`, Hard problems, ADR 0040 결정 7·8)
- 구현 담당이 두 번 반려돼 Hard problems로 올라왔다.
- 반려 3건:
  1. 대사가 원장을 읽은 뒤의 시계로, 그사이 받은 트리거의 회차를 놓침으로 확정했다.
  2. 마감이 지나도록 기다린 재개 트리거가 끝난 울림을 다시 울렸다. 컨트롤러는 FGS나 알림부터 불렀다.
  3. 함께 기다린 쌍의 두 트리거가 같은 cycle을 두 번 시작했다.
- 근본 원인:
  - "받은 때로 판정"이 트리거 쪽에만 있었다. 대사는 자기 시계로 그 회차를 닫을 수 있었다.
  - 울림이 끝났는지도 받은 때로 봤다.
  - 울림은 알람 코어를 놓은 뒤에야 울림 목록에 올랐다.
- 고친 것(ADR 0038의 예약 판정, 즉 마감 가드·`lastWait`·`firesBy`와 예산은 그대로):
  - 손(`Arrivals`): 수신기는 트리거를 손에 넣은 뒤 받은 때를 읽는다. 대사는 손에 있는 회차를 그대로 둔다(`LEFT_TO_TRIGGER`). 판정할 때와 묻기 직전에 보고, 예약은 남기고 예산에 센다. 대사의 시계는 앞당기지 않는다.
  - 근거: 대사는 쓰기 전에 시계를 읽고 손을 본다. 그 뒤에 받은 트리거는 받은 때가 대사의 시계보다 늦으므로, 대사가 닫은 것은 그 트리거에도 닫혀 있다. 시계를 되돌린 경우만 예외다.
  - 울림의 끝은 처리한 때로 본다. 알람 코어는 적기 전과 뒤에 보고, 끝났으면 `RING_OVER`(다음 대사가 시간 초과를 적음). 컨트롤러는 울리기 직전에 보고, 끝났으면 울림 목록에서 먼저 뺀 뒤 시간 초과를 적는다.
  - 알람 코어가 시작한 울림은 알람 코어 안에서 울림 목록에 올린다.
  - `lockAfterTriggers`는 손이 빌 때까지 기다린다.
- 모델 시험(`ReservationModelTest`)을 동시 실행 모델로 다시 썼다.
  - 프로세스 안 코루틴을 가상 시간에서 돌린다. 대사의 읽기·쓰기 중에 트리거가 닿는다.
  - 기다리는 트리거는 방송을 먼저 마치고, 쌍의 두 알람이 함께 기다린다. 알람 코어를 넘겨받은 트리거가 곧바로 돈다.
  - 복구 방송(WorkManager 작업, 다음 프로세스에서 다시)과 주기 대사를 넣었다.
  - 새 검사: 끝난 울림은 울리지 않음, 제때 받은 트리거는 울림.
- 2-2b-2 경계: ADR 0040 결정 8. 잠금 중 트리거도 같은 손과 알람 코어를 쓴다. 잠금 해제 뒤 합치기는 알람 코어 안에서 한 번에 하며, 사본의 `RingStarted`와 전달도 옮긴다.
- 문서: ADR 0040(상태, 결정 4·6, 새 결정 7·8, 받아들인 것, 리뷰 표), ADR 0038(상태 줄, 모델 시험), ADR 목록, android/README(트리거, 모델, 2-2b-2 경계), 검증 기록.
- 검증:
  - LXC: `:core:alarm` 184·`:app` 25 통과. 새 시험 7개 중 엔진·컨트롤러 5개는 고치기 전 코드에서 실패하고, 앱 2개는 컴파일되지 않는다. 변이 3개 모두 잡혔다.
  - 모델 시험: 고친 엔진은 구성마다 2000시드(1만 회) 통과. 고치기 전 엔진은 기본 280회에서 40회 실패한다(반려 1·2·3 모두).
  - redroid는 돌리지 않았다(몇 초 안의 경쟁).
  - CI [#137](https://github.com/jjyn0215/larmu/actions/runs/52494425253): 18개 잡 모두 초록. 이어서 ADR 0040 "받아들인 것"에 울림 목록과 컨트롤러 사이의 밀리초 틈을 적었다.

## 새 Android 앱 R2 2부 2단계 뒷부분 2: Direct Boot 사본(2026-12-29, 브랜치 `android-r2b`, ADR 0041)
- ADR 0040 결정 7·8(손, 경계) 위에서 구현했다. 예약 판정(마감 가드, `lastWait`, `firesBy`, 손, 울림 목록)은 그대로다.
- 사본: 기기 보호 저장소의 파일 하나(`alarm-direct-boot-v1.json`, `AtomicFile`). 대사가 묻거나 대기로 둔 회차, 울리고 있는 회차, 손의 회차와 그 예약, 알람마다 울리는 방식. 제목과 규칙은 담지 않는다.
- 쓰기: CE 대사가 끝날 때마다 새로 쓴다. 트리거, 답, 시간 초과는 원장 트랜잭션 안에서 사본의 그 회차를 고친다. 그래서 사본은 원장보다 뒤처지지 않는다(앞설 수는 있다).
- 첫 잠금 해제 전: 알람 코어가 호출마다 원장 대신 사본을 읽는다(`Reconciler`의 pinned 판정, 같은 판정 코드). 잠금 중 복구 방송은 JobScheduler job(`LockedReconcileService`, expedited)으로 넘기고, 알람 수신기는 같은 손과 컨트롤러로 넘긴다.
- 잠금 해제 뒤: 첫 호출이 알람 코어 안에서 한 트랜잭션으로 합친다(상태가 받는 사건만, 같은 부팅 기록이 없는 예약, 감시 작업의 부팅). 사본에서 시작한 울림은 제목을 받는다.
- ADR 0040 결정 7의 사실 오류는 문장으로 고쳤다(손은 판정할 때와 `apply`를 시작할 때 본다). 코드는 그대로다.
- 모델 시험에 잠긴 재부팅(잠금 중 job, 트리거, 잠금 해제 뒤 합치기)과 재부팅 때 사본 확인을 더했다.
- 문서: 새 ADR 0041, ADR 0040(상태, 결정 1·7, 받아들인 것), ADR 0038(받아들인 것, 모델 범위), ADR 목록, android/README, 검증 기록(매트릭스 A 부팅 행 포함).
- 검증: LXC `:core:alarm` 196·`:app` 26 통과, 모델 시험 구성마다 2000시드 통과, 변이 15개 모두 잡힘(감시 작업 부팅 변이는 시험을 더해 잡음). redroid에서 사본 파일(제목 없음)과 재부팅 중 지난 회차의 늦은 울림, 재부팅 뒤 정시 울림 시작을 확인했다. 실제 잠금 중 울림은 redroid에 잠금 암호가 없어 사용자 실기기 몫이다.

## 새 Android 앱 R2 2부 2단계 뒷부분 2 첫 리뷰 수정(2026-12-29, 브랜치 `android-r2b`, ADR 0041 결정 1·2·5)
- 반려 1(깨진 사본): JSON은 읽히지만 안의 사건이 바뀌지 않는 사본은 읽기 예외 처리 밖에서 실패해, 잠금 해제 뒤 첫 합치기가 실패하고 CE 원장으로도 복구하지 못했다. 읽기와 바꾸기(알람 설정 포함)를 한 번에 검사하고, 깨졌으면 빈 사본으로 보고 `.broken`으로 격리한다. 잠금 중이면 그 부팅은 잠금 해제까지 울리지 않는다(ADR 0041 결정 1, 받아들인 것). I/O 오류는 격리하지 않는다.
- 반려 2(교체 실패): `AtomicFile.finishWrite`는 rename 실패를 로그로만 남긴다. 쓴 뒤 파일을 다시 읽어 확인하고, 다르면 실패로 보고 메모리를 바꾸지 않는다. 다음 대사가 다시 쓴다.
- 모델 시험에 원장 사본 쓰기 실패와 재부팅 때 깨진 사본을 넣었다. 처음 2000시드의 실패 2건은 모델의 주입 조건(잠금 상태 대신 사본 종류로)과 받아들인 한계(뒤처진 사본으로 잠긴 재부팅 때 한 번 더 울림, ADR 0041)였다.
- 판정(ADR 0038·0040)은 그대로다.
- 검증: LXC `:core:alarm` 201·`:app` 26 통과, 모델 구성마다 2000시드 통과, 변이 6개 모두 잡힘(실패한 교체의 메모리 반영은 단위 시험만 잡음). redroid는 돌리지 않았다(기기에서 만들 수 없는 경로).

## 새 Android 앱 R2 2부 2단계 뒷부분 2 2차 리뷰 수정(2026-12-29, 브랜치 `android-r2b`, Hard problems, ADR 0041 결정 1·2·5)
- 2차 리뷰 반려 3건과 남은 이슈 1건을 사본 상태 기계(쓰기·읽기·확인·합치기)를 다시 세워 고쳤다. 판정(ADR 0038 마감 가드·`lastWait`·`firesBy`, ADR 0040 손·울림 목록)은 그대로다.
- 쓰기: 메모리가 따르는 사본이고 저장소가 따라온다. 확인되지 않은 쓰기(교체 안 됨, 다시 읽기 오류)는 되돌리지 않고 그 자리에서 세 번 쓴다. 그래도 안 되면 `unsynced`로 두고 재확인으로 5초 뒤, 그다음은 실패가 이어진 시간만큼(1분까지) 뒤에 대사를 걸어 통째로 다시 쓴다(반려 1·2). 재시도 대사가 다른 이유로 실패해도 다시 건다(같은 계열이라 함께 막음).
- 읽기: 입출력 오류는 모르는 사본이다. 메모리에 두지 않고 덮지 않는다. 잠금 중에는 호출이 실패하고(트리거 fail-open), 잠금 해제 뒤에는 합치기를 미룬다(남은 이슈 4).
- 깨진 사본: 회차 ID 검사(버전 0 등)를 더해 격리한다. 합치기는 원장과 맞는 것만 넣고, 두 번 이어서 실패하면 사본을 포기한다(반려 3). 리뷰가 든 외래 키 실패는 지금 스키마에서 재현되지 않았다(외래 키는 `schedule_version`에만 있음). 대신 원장에 없는 알람의 회차가 원장에 들어갔고, 버전 0 회차는 대사를 실패시켰다.
- 모델 시험에 사본 저장소의 결함(교체 안 됨, 확인 못 함, 읽기 오류, 잠긴 부팅 뒤 읽기 오류)과 깨진 사본(버전 0, 자기 ID가 아닌 회차, 원장에 없는 알람의 회차)을 넣었다. 처음 2000시드의 7건은 모델 쪽(받지 않은 쓰기의 기한 계산, 잠금 중 스누즈를 걸 대사가 끊긴 경우의 3분 규칙)이었다.
- 문서: ADR 0041(상태, 결정 1·2·5·7, 받아들인 것, 리뷰 표), ADR 목록, android/README, 검증 기록.
- 검증: LXC `:core:alarm` 209·`:app` 26 통과. 고치기 전 코드에서 새로 쓰거나 고친 단위 시험 9개가 모두 실패하고, 모델은 280회 중 113회 실패한다. 모델 구성마다 2000시드(1만 회) 통과. CI [#148](https://github.com/jjyn0215/larmu/actions/runs/52541799662) 18개 잡 모두 초록. redroid는 돌리지 않았다(저장소 오류는 기기에서 만들 수 없음).

## 새 Android 앱 R2 2부 2단계 뒷부분 2 3차 리뷰 수정(2026-12-30, 브랜치 `android-r2b`, Hard problems, ADR 0041 결정 1·2·5)
- 사용자 결정(2026-12-30): 좁게 고치고 종료 조건을 둔다. 다음 재리뷰는 이 수정만 보고, 그 뒤 드문 경계는 ADR 한계와 남은 이슈로 넘긴다.
- 반려 1: 잠금 해제 뒤 합치기가 사본을 읽지 못하고 같은 대사 끝(또는 트리거·답·시간 초과)의 읽기가 성공하면, 합치지 않은 사본을 원장의 사본으로 덮어 잠금 중 기록을 잃었다. 이제 `unmerged` 사본은 합치거나 포기할 때까지 덮지 않고(`awaitsMerge`, `why=UNMERGED`), 쓰기를 미룬 호출이 곧바로 재확인을 걸어 다음 대사가 먼저 합친다. 그 틈(재확인 대사까지, 동결되면 더 길다)에 잠긴 채 재부팅하는 경우는 ADR 0041 받아들인 것에 적었다.
- 반려 2(문서): 쓰기 실패 창의 "1분 남짓"은 상한이 아니다. 캐시 앱 동결이면 다음 트리거, job, 앱 열기까지 미뤄진다고 고쳤다.
- 남은 이슈: 파일이 있는데 열리지 않는 `FileNotFoundException`은 읽지 못함으로 본다(확인 읽기는 확인 못 함). `exists()`마저 틀리는 경우는 받아들인 것.
- 모델 시험: 잠금 해제 때 합치지 않은 사본의 읽기를 3~6번 실패시키고(그 사본을 둔 프로세스도 끝남), 합치기 전 쓰기가 그 사본의 회차와 사건을 모두 지니는지 저장소에서 검사한다.
- 문서: ADR 0041(상태, 결정 1·2·5·7, 받아들인 것, 리뷰 표), ADR 목록, android/README, 검증 기록.
- 검증: LXC `:core:alarm` 212·`:app` 26 통과. 고치기 전 코드에서 새 단위 시험 3개가 모두 실패하고, 모델은 280회 중 11회 실패한다. 모델 구성마다 2000시드(1만 회) 통과. CI [#152](https://github.com/jjyn0215/larmu/actions/runs/52553293230): 첫 시도의 `android (new app)` 잡이 KSP 다음 컴파일에서 멈춰 30분 제한에 걸렸고, 그 잡만 다시 돌려 18개 잡 모두 초록. redroid는 돌리지 않았다(저장소 오류는 기기에서 만들 수 없음).


## 새 Android 앱 R2 2부 2단계 뒷부분 3: 울림 준비 화면(2026-12-29, 브랜치 `android-r2b-ready`)
- ② 수정이 Hard problems로 넘어가, ③은 `android-r2b` `3437699b`에서 갈라진 따로 된 브랜치에서 했다. 엔진·사본·판정 코드(`AlarmEngine`, `DirectBoot`, `Arrivals`, `RingController`, 수신기)는 건드리지 않았다. 합치기는 오케스트레이터가 ② 승인 뒤에 한다.
- 울림 준비(PRD 4 기기 / 준비 상태, 시안 `ready`): 읽기와 상태는 `core:alarm` `ready/`(`Readiness`, `ReadinessReader`, `ReadinessMonitor`), 화면은 새 `:feature:readiness`. 검사는 정확한 알람, 알림(울림 채널 포함), 전체 화면 알림, 알람 음량, 배터리 최적화다. 백그라운드 제한은 배터리 행의 `제한됨`으로 보인다. 정상이 아니면 이유와 `설정 열기`(시스템 화면, 기기에 없으면 다음 화면), 묻지 않은 알림 권한은 권한 창을 한 번 띄운다. 앞에 올 때마다 다시 읽는다.
- 들어가는 곳: 오늘 머리의 방패(늘), 확인할 것이 있을 때만 띠, 저장 스낵바의 `울림 준비 확인`(정확 권한 없이 예약, 예약 실패, 첫 저장에 확인할 것이 있을 때 한 번).
- 울림 화면은 다시 잠그면 이름을 가린다. 전에는 잠금을 다른 이유로 다시 그릴 때만 읽었다. 이제 화면이 꺼지는 순간 가리고, 켜질 때·잠금 해제·시작·1초마다 다시 읽는다.
- 새 계약 문구는 넣지 않았다(ja가 shipped라 번역 없이 넣을 수 없음). 알람 음량은 PRD 4 준비 상태 목록에 있어 넣었다. 방해 금지와 시험 울림은 아직 없다. 새 ADR은 ② 수정과 번호가 겹치지 않게 쓰지 않았다.
- 검증: LXC 새·바꾼 시험 통과(`ReadinessTest` 7, `ReadinessScreenTest` 7, `:feature:today` 10, `:feature:ringing` 9, `MainActivityTest` 7, `AlarmActivityLockTest` 1, 전체 `:core:alarm` 208·`:app` 28), 변이 13개 모두 잡힘. redroid에서 띠·방패, 검사별 상태, 권한 창과 거부 뒤 설정 화면, 전체 화면·배터리 화면 열기, 첫 저장 스낵바, 임시 PIN으로 다시 잠갔을 때 이름이 가려지고 잠금 해제하면 돌아오는 것을 확인했다(PIN은 지움). 알람 음량 0은 redroid 범위(1~7) 밖이라 단위 시험으로만.

## 새 Android 앱 R2 2부 2단계 뒷부분 3 첫 리뷰 수정(2026-12-29, 브랜치 `android-r2b-ready`)
- 반려 1(울림 채널 중요도): 막힘만 보던 것을 중요도로 읽는다. 막힘은 알림 꺼짐, 높음 미만은 전체 화면 꺼짐(Android가 전체 화면 인텐트를 열지 않음, 모든 버전). 채널 때문이면 `설정 열기`가 그 채널의 설정 화면을 먼저 연다.
- 반려 2(화면을 켠 채 잠금): 제안된 `addKeyguardLockedStateListener`는 `SUBSCRIBE_TO_KEYGUARD_LOCKED_STATE`(signature·role·module, redroid에서 확인)가 있어야 해 쓸 수 없었다. 대신 창이 초점을 잃으면(전원 메뉴와 잠금 모드, 알림창) 바로 가리고 초점이 돌아와 잠금을 다시 읽을 때까지 둔다. 잠금 읽기는 250 ms마다, 시작된 상태에서 화면이 켜져 있을 때만 한다(화면이 꺼져도 돌던 1초 읽기를 멈춤).
- 울림 알림의 잠금 화면 버전: 이미 비공개와 제목 없는 공개 버전이었다(옛 앱과 같음). 시험으로 고정했다. redroid에서 보니 Android 기본값(잠금 화면에 모든 내용 표시)에서는 비공개 버전이 그대로 보여 이름이 나온다. 앱이 채널에 정한 잠금 화면 공개 범위는 시스템이 지운다. 결정이 필요한 남은 이슈로 보고했다.
- 검증: LXC `:core:alarm` 210·`:feature:readiness` 8·`:feature:ringing` 12·`:feature:today` 10·`:app` 28 통과, 변이 12개 모두 잡힘. redroid에서 전원 메뉴 첫 프레임부터 이름이 가려지고 잠금 모드 뒤에도 가린 채, PIN으로 풀면 이름. 채널 `Pop on screen`을 끄면 전체 화면 `Off`, 채널을 막으면 알림 `Off`, 둘 다 채널 설정 화면이 열림.

## 새 Android 앱 R2 2부 2단계 뒷부분 3 2차 리뷰 수정(2026-12-30, 브랜치 `android-r2b-ready`)
- 반려(막힌 채널인데 전체 화면 정상): 전체 화면 인텐트는 알림이 떠야 열리므로, 울림 채널이 막혔거나 앱 알림이 꺼졌으면 전체 화면 알림도 꺼짐이다. 막힌 채널이면 두 행 모두 채널 설정 화면, 앱 알림 때문이면 전체 화면 행도 알림 행과 같은 것(권한 창이나 앱 알림 설정)을 연다. 앱 알림이 꺼진 경우는 리뷰가 짚지 않았지만 같은 이유라 함께 고쳤다.
- 사용자 결정(2026-12-30): 울림 알림(FGS와 제한)은 늘 일반 이름(`ring.generic`)이고 알람 이름은 울림 화면에서만 보인다. Android 기본값(잠금 화면에 모든 내용 표시)에서는 공개 버전이 쓰이지 않고 채널의 잠금 화면 공개 범위도 시스템이 지워서다. 비공개와 공개 버전은 그대로 두고, `RingingTexts.title()`을 없앴다. 결정은 `android/README.md`와 `docs/android-next-verification.md`에 적었다(② 수정과 겹치지 않게 ADR은 쓰지 않음). PRD 4절은 오케스트레이터가 고친다.
- 제한 울림 채널 3개의 중요도는 울림 준비에 넣지 않았다(남은 이슈).
- 검증: LXC `:core:alarm` 211·`:feature:readiness` 9·`:feature:ringing` 12·`:feature:today` 10·`:app` 28 통과, 변이 13개 모두 잡힘. redroid에서 잠금 화면 기본값으로도 울림 알림이 `Alarm`이고 울림 화면에만 이름, 채널을 막으면 알림·전체 화면 모두 `Off`이고 둘 다 채널 설정, 앱 알림을 끄면 전체 화면 행이 권한 요청 뒤 앱 알림 설정을 여는 것을 확인했다.


## Go G7 1단계: 롤백 게이트, 복구 런북, Owner 선택 경고(2026-12-29, 브랜치 `server-go-g7`)

- 단계 나눔: 1단계 롤백 게이트와 넘겨받은 남은 이슈 2건, 2단계 Kotlin 시험 285개 범위표와 빈 곳 시나리오, 3단계 실서버 스모크 e2e(Kotlin·Go), 4단계 부하·메모리 측정(512m, NFR-006 축소판, CI).
- 넘겨받은 남은 이슈(따로 커밋): deploy/README "M3 복구 런북" 5·6과 일일 dump 복원 줄을 이미지별 순서로 고쳤다(Go: 복원 → `migrate` → `reapply-revocations` → `start-sync-generation`, 거부 때 끝 상태와 로그). 운영은 건드리지 않았다. `TestMaintenanceCommands`에 Owner 선택을 읽지 못하는 경우를 로그 경고(seq·종류만)부터 그룹 결과(보관, 읽힌 선택은 `TRANSFER`)까지 따라가는 경우를 더했다. 경고 줄을 끄는 변이가 잡혔다.
- 롤백 게이트: 엄격 교차 시나리오 `rollback-gate`(`parity/g7_test.go`). 계획서 4.3의 대상 여섯 가지(동기화 로그·푸시 대기열 JSON, 봉인 영수증, 갱신 재생 암호문, 푸시 토큰 암호문·색인, 초대·QR·설치 키 HMAC, 철회 원장 파일)를 앞 서버가 쓰고 전환 뒤 다른 서버가 읽고 쓴다. 단계마다 기대 상태와 값을 적었다. README 'G7 롤백 게이트'에 대상별로 게이트 단계와 같은 방향을 보는 G3~G6 교차 시나리오를 표로 적었다. 계획서 4.3·4.2 7에 결과를 적었다.
- 1단계 리뷰 반려 수정: PITR 복구 런북 5번의 Go `migrate` 줄이 `.env`의 `JDBC_URL`(compose `postgres`, 원래 볼륨)에 돌던 것을 고쳤다. 4번에서 복원 컨테이너 `<restored>`를 프로젝트 네트워크에 띄우고, 5·6번의 모든 명령이 그것을 가리키게 적었다(`migrate`는 `-e FLYWAY_URL=…<restored>…`, 서버 이미지 명령은 `-e JDBC_URL=…<restored>…`, 리허설 `pitr-rehearsal.sh`와 같은 방식). `migrate`는 G8에서 `compose.oracle.yaml`에 넣는 서비스 기준으로 고쳤다(지금은 없음). 일일 dump 복원은 운영 DB 자신이 대상이라 그대로 돌린다고 덧붙였다.

## Go G7 2단계 앞부분: Kotlin 시험 범위표와 빈 곳 시나리오(2026-12-29, 브랜치 `server-go-g7`)

- 범위표 `server-go/parity/coverage.md`: Kotlin 서버 `@Test` 284개마다 그 동작을 보는 비교 시나리오(`s:`)·Go 시험(`go:`)·2단계 뒷부분 시나리오(`g7:`)·해당 없음(`na`, 9줄: Gradle 경계 2, 스키마 이행 SQL 7)을 적었다. 1단계 기록의 "285개"는 284개가 맞다.
- 검사 `TestCoverageTable`·`TestCheckCoverage`(`parity/coverage_test.go`): Kotlin 소스의 `@Test` 목록과 표가 한 줄씩 같은지, 적은 시나리오와 Go 시험이 있는지 본다. CI `parity` 잡의 `-run`에 넣었다. `g7:` 참조 13개(시나리오 11개)는 뒷부분 몫이다.
- 빈 곳이던 Go 시험 5개: 비밀 같은 응답 필드의 봉인·허용 목록, 세대 파일을 못 쓸 때 되돌림, Firebase 네트워크 실패, Firebase 로그인 라우트, orb 계약 예시.
- 빈 곳 비교 시나리오 26개(23개 교차, `parity/g7p2{,s,p,t}_test.go`): 기기·세션 9, 동기화·행동 7, QR·권리·그룹 6, 시간(DST, 울림 하한, 재적용 기간) 4. 알람 목록·같은 순간의 ring-plan이 알람 ID 순이라 고정된 낮은 ID와 만드는 순서로 기록을 결정적으로 했다. 색 없는 그룹의 orb는 무작위 ID에서 나와 Go 시험이 맡는다.
- 변이 10개(로컬 Go끼리)가 모두 잡혔다. Go끼리 두 번 연속 26개 모두 통과.
- README 'G7 2단계 앞부분'.
- 2a 리뷰 반려(범위표 거짓 대응, 표본 28줄 중 3줄) 수정: 표 전체를 시험 본문의 단언 단위로 다시 대조했다. `.expect(`·`.expectCode(`·`assert…(`·`fail(`·`.revoked()`를 글자 그대로 세어 284개 시험에 2,338개, 단언마다 같은 상태의 같은 요청을 보내는 시나리오 단계나 같은 규칙의 Go 시험을 찾았다. 빈 곳이 있던 줄 81줄(참조를 더한 줄 75, 기존 참조에 단계·입력을 더한 줄 6).
- 더한 것: 새 시나리오 26개(`parity/g7p2g_test.go` 10, `g7p2h_test.go` 16, 23개 교차, 요청 단계 314곳·DB 확인 108곳), `revoke`에 전체 로그아웃 뒤 새 세션 확인 한 단계, 새 Go 시험 6개(Kotlin 라벨 문자열, 영수증 봉인 바이트, 크기 초과 강등, 동시 클레임, 끝난 페어링 긴 대기, 봉인 필드 검사의 합성 패키지), 기존 Go 시험에 Kotlin 입력 그대로의 사례(Firebase 21, 로캘 4, 명령줄 1, 재적용이 세대를 시작하지 않는다는 단언).
- 리뷰 남은 이슈: 봉인 필드 검사(`TestSecretLikeFieldsAreSealedOrAllowed`)가 소스를 형 검사(`go/types`)해 멤버 종류로 판정하게 바꿨다(이름 붙은 문자열 형, 포인터, 슬라이스, json 이름 없는 임베드 구조체의 멤버).
- 변이(로컬): 끝난 페어링 판정 빼기, 임베드 따라가기 빼기, 포인터 벗기기 빼기가 모두 잡혔다.

## Go G7 2단계 뒷부분: 동시성·권한 행렬·20명 전파(2026-12-29, 브랜치 `server-go-g7`)

- 범위표의 `g7:` 13줄을 맡는 비교 시나리오 14개(`parity/g7p2b_test.go` 12, `g7p2m_test.go` 2, 모두 교차): `race-device-limit`, `race-own-snooze`, `race-remote-snooze`, `race-invite`, `race-group-delete`, `race-pairing-complete`, `race-succession/{locks,leave-delete,owners,transfers}`, `race-web-sign-in`, `race-ringer`, `authorization-matrix`(143행), `fanout-twenty`. 표의 `g7:`를 모두 `s:`로 바꾸고 검사가 `g7:`를 거부하게 했다.
- 하니스(`parity/race_test.go`): 동시 구간은 상태·코드 개수(`Race`·`RaceBy`), 이긴 쪽과 상관없는 값(`invariant`, `state`), 이긴 쪽에 따라 달라지는 열만 빼거나 접은 셈 요약(`Count`·`CountWhere`, 없는 열은 실패)으로 기록하고, 앞뒤의 결정적인 부분은 그대로 바이트로 비교한다. 승계처럼 이긴 쪽이 쓰는 내용이 달라지는 경우는 그룹 행을 잡고 하나씩 보내 순서를 고정(`inOrder`)하고 두 순서를 모두 돌려 전부 비교한다. `PARITY_RACE_SERIAL=1`(로컬)로 두 승자 순서를 모두 확인했다. 여러 사람에게 가는 전파는 `DrainSorted`(이름표로 바꿔 정렬)로 기록한다.
- 정규화: 본문을 읽지 않는 라우트(resync)의 영수증 해시(빈 본문 위)도 다시 계산한다(`TestRenderRecomputesBodilessReceiptHashes`).
- 2a 재리뷰 남은 이슈: `pairing-gaps`가 QR 토큰을 poll 비밀로 보내는 세 요청, `rights-gaps`의 `groupId:"bad"` 400과 다른 그룹 멤버 승계자 선택의 대체 규칙, README 세는 법에 "호출되면 실패" 꼴을 세지 않는다는 한 줄.
- 변이(로컬): 잠금 빼기 4종(users 행 두 가지, 게이트+본인 상태, 그룹 행)과 삭제 때 넘기기 빼기, 셈 요약 접기 무시가 잡혔다. 본인 스누즈 잠금 변이는 처음에 살아남아(첫 판은 행 첫 삽입이 직렬화) 행이 있는 둘째 판을 더했다. 초대 행 잠금, 게이트 잠금만, `departAccount`의 그룹 잠금은 다른 잠금·조건부 UPDATE가 직렬화해 같은 결과다.
- 로컬 Go끼리 전체 365초 통과. README 'G7 2단계 뒷부분', 계획서 4.2 1 결과 줄.

## Go G7 3단계: 실서버 스모크 e2e(2026-12-29, 브랜치 `server-go-g7`)

- 계획서 3.4의 실서버 스모크: `web/smoke/server.spec.ts`, `web/playwright.smoke.config.ts`, `.github/ci/server-e2e.sh kotlin|go`, CI 잡 `smoke`(Kotlin·Go 두 개, push마다). 배포 compose 스택(Caddy·서버 이미지·PITR PostgreSQL, Go는 migrate·512m)을 `127.0.0.1:8088`에 띄우고 `dev-insecure`로 돈다.
- 단계: QR 로그인(휴대폰 미리보기·승인, 긴 대기), 웹에서 일정 만들기, 웹 울림 켜기(이벤트 스트림, 휴대폰이 만든 알람이 10초 안에 ring-plan에 옴), 그룹 초대와 두 번째 사람 가입, 로그아웃(revoke, 쿠키 무효, 기기 빠짐). 실행 내내 API 5xx와 CSP 위반이 없어야 한다.
- 로컬(Go 서버를 호스트에서, Caddy 컨테이너 앞에 둠): 통과 약 9초. 변이 두 개(스트림 envelope 프레임 빼기, 쿠키 `Path` 바꾸기)가 각각 울림 단계와 로그인 단계에서 잡혔고 되돌렸다.
- 2b 리뷰 남은 이슈: 동시성 셈 요약 네 곳(`race-own-snooze`·`race-remote-snooze`·`race-invite`·`race-web-sign-in`)이 `payload`·`response_body`를 통째로 빼지 않고 이긴 쪽에 따라 달라지는 값만 가린다(`maskedValues`·`maskedKeys`·`onlyWhere`, web-sign-in은 가릴 것이 없어 그대로 비교). 새 교차 시나리오 `race-group-full`(멤버 19명 그룹의 마지막 자리를 넷이 동시에 수락: `200 ×1, 422 GROUP_FULL ×3`), 수락의 그룹 행 잠금을 빼면 이 시나리오만 잡는다(`race-invite`는 통과). README 동등 변이 1이 `race-invite`에서만 성립한다고 밝혔다. `DrainSorted`의 uuid 가림은 그대로.
- README 'G7 3단계', 'G7 2단계 뒷부분' 갱신, 계획서 3.4 결과 줄, AGENTS.md 검증 목록 한 줄.

## Go G7 3단계 리뷰 뒤 정리와 CI checkout 제한(2026-12-30, 브랜치 `server-go-g7`)

- README 'G7 3단계': 스트림 없이 다시 읽는 때를 바로잡았다(15분 주기와, 스트림이 닫힌 뒤 30초 `EVENTS_RETRY_MS`, 둘 다 10초 창 밖). 스모크의 휴대폰 역할 요청도 5xx면 그 자리에서 실패한다.
- CI: `ci.yaml` 12곳과 `package.yaml` 1곳의 `actions/checkout`에 단계 제한 10분. 지난 CI 40번(checkout 1022번)에서 끝난 것 가운데 가장 느린 것이 301초였고 거의 다 35초 아래였다. 멈춘 fetch 4번(27~40분, 셋은 잡 제한에 끊김)은 이제 10분에 실패해 그 잡만 다시 돌린다. 재시도 래퍼는 넣지 않았다.

## Go G7 4단계: 부하·메모리 측정(2026-12-30, 브랜치 `server-go-g7`)

- 부하 생성기 `server-go/cmd/loadgen`(표준 라이브러리만)과 손으로 돌리는 워크플로 `.github/workflows/load.yaml`(`workflow_dispatch`, 서버마다 러너 하나), 스크립트 `.github/ci/server-load.sh kotlin|go`. 배포 compose 스택을 운영 한도 그대로 띄우고(Kotlin 2g, Go 512m·`GOMEMLIMIT 400MiB`, 둘 다 0.55 CPU, PostgreSQL 3g·0.60), Caddy 없이 서버 주소로 바로 보낸다(사람마다 `X-Forwarded-For`). GC 기록만 더 켠다.
- 기본 부하는 PRD NFR-006 목표(스트림 200, 20 req/s, 전파 100/s 버스트). 단계별 지연, 서버·PostgreSQL cgroup(메모리, CPU, CFS 제한), GC 요약, outbox 상태를 남긴다. 기대하지 않은 응답이나 끊긴 스트림, OOM이면 실패.
- 워크플로는 GitHub에 한 번 돌아야 dispatch가 되어(그 전에는 404) 이 브랜치·이 파일에만 거는 임시 push 트리거로 등록하고, 다음 커밋에서 뺐다. 그 push 실행이 기본 부하로 한 번 돌았다.
- 결과(1배 run 52568790321, 5배 run 52568802761, 실패 0): 서버 메모리 최대 Go 36.6·43.6 MiB, Kotlin 223.4·252.0 MiB. 1배 steady 읽기 p95 Go 1.3~2.1ms, Kotlin 31.5~34.6ms. 5배에서 Kotlin 서버는 CPU 한도(주기의 85% 제한), Go는 PostgreSQL이 한도(burst 주기의 99%)에 걸린다. GC 멈춤 합(1배) Kotlin 3.1초, Go 22ms.
- 권장: G8 리허설까지 512m 그대로, 운영 데이터로 잰 뒤 줄일지 정함. README 'G7 4단계', 계획서 4.2 3·4.4 결과 줄, AGENTS.md 검증 목록 한 줄.

## Go G8 1부 A: tzdb 고정, PITR 미도입 복구 경로, 운영 데이터 리허설 스크립트(2026-12-30, 브랜치 `server-go-g8`)

- 사용자 결정(2026-12-30): 운영 데이터 리허설 승인(계획서 4.2 2·4·5·6과 메모리), tzdb는 Go 내장본, PITR은 전환 뒤. 실제 전환(4.3)은 하지 않는다. 스크립트 리뷰가 승인된 뒤 VM에서 돌린다.
- tzdb(ADR 0042): 이미지가 빌드에 쓴 Go의 `lib/time/zoneinfo.zip`을 `/app/zoneinfo.zip`·`ZONEINFO`로 쓴다. 빌드는 Go의 tzdb 판과 `zonenames.go`가 다르면 멈춘다. `serve`는 DB 연결 전에 그 zip이 이름 595개를 모두 주는지 확인하고(운영은 `ZONEINFO`가 없어도 거부) 판·sha256을 로그에 남긴다. 새 명령 `server check-zone-names`(ok·write-refused·unknown). 이미지 스모크가 zip·환경·판정·로그·없는 zip 거부를 본다.
- deploy/README 복구 런북: 운영에 PITR이 없다는 것과 3·4번을 운영에서 못 쓴다는 것을 적고, 그동안의 경로(일일 dump, 위험 작업 직전 수동 dump, 원래 DB를 이름만 바꿔 두고 복원한 뒤 5·6번)를 적었다.
- 리허설: `deploy/rehearsal/send-go-image.sh`(LXC → VM `docker load`, CI 아티팩트 `server-go-image-arm64`), `data-rehearsal.sh`(VM, 복원 → 시간대 → SNOOZED → 읽기 비교 → 메모리 → 정기 작업 → 자격 증명 `type` → 정리와 운영 불변 확인), `compare_reads.py`(+단위 시험 11개, CI checks 잡). CI image arm64 잡이 `.github/ci/rehearsal-trial.sh`로 VM 모양의 가짜(Kotlin을 운영으로, `SystemV/EST5` 사람 하나)에 끝까지 돌린다.
- `docker compose run --rm` 대신 라벨 붙인 `docker run`: compose가 의존 서비스를 다시 만들지 않게, 운영 env의 Firebase·FCM·마스터 키가 리허설 서버에 들어가지 않게.
- 로컬 시험(LXC, Go 이미지를 운영 서버 자리에도 둔 가짜): 끝까지 통과(exit 0), 스크립트 프로세스에만 SIGTERM을 보내 끊어도 정리 뒤 남은 것 없음(exit 130, Ctrl-C와 같지 않았음: 아래 수정), `--cleanup`이 남은 DB·컨테이너·작업 폴더를 지움, DB가 남아 있으면 지우지 않고 멈춤.
- 발견: 저장소에 V10 마이그레이션 파일이 없다(커밋 `d8bef4f5`에서 비움, 계획서 출처에 이미 적힘). 리허설의 V13 확인은 버전 13 한 줄과 실패 0으로 본다.

## Go G8 1부 A 리뷰 반려 수정: Ctrl-C·ssh 끊김에도 정리(2026-12-30, 브랜치 `server-go-g8`)

- 반려: 터미널의 Ctrl-C는 프로세스 그룹 전체에 INT를 보낸다. 로그를 쓰는 `exec > >(tee …)`의 tee가 같은 그룹이라 먼저 죽고, 정리의 첫 출력이 끊긴 파이프에 써서 bash가 SIGPIPE로 끝났다. 그래서 컨테이너·`alarm_rehearsal`·작업 폴더가 남을 수 있었다(운영 PG 안에 개인정보 사본). 앞 로컬 시험은 스크립트 PID에만 신호를 보내 이 경로를 보지 못했다.
- 수정(`data-rehearsal.sh`): tee는 INT·TERM·HUP을 무시하고, 정리는 첫머리에서 INT·TERM·HUP·PIPE를 무시한다(두 번째 Ctrl-C도 정리를 멈추지 못함, 정리가 부르는 명령도 물려받음). HUP(ssh 끊김)에도 정리가 돌게 `trap 'exit 129' HUP`. 머리말 9번을 동작에 맞췄다.
- 함께: `.env`의 `DB_PASSWORD`가 작은따옴표 없이 `$`를 품으면 compose와 `env_get`이 다르게 읽으므로 아무것도 만들기 전에 멈춘다(값은 출력하지 않음, `--cleanup`에는 적용하지 않음). deploy/README에 실행 조건(트래픽이 적은 시간대, tmux·screen, 끊긴 뒤 `--cleanup`, 약 10분 동안 dev 로그인이 프로젝트 네트워크 안에서만 열림, `$` 암호)과 9번 정리 설명을 적었다.
- CI 시험(`rehearsal-trial.sh`): 끝까지 도는 실행 뒤 두 번 더 돌려 끊는다. 스크립트를 자기 프로세스 그룹(`set -m`, 터미널의 전경 작업처럼)으로 띄우고 그룹 전체에 신호를 보낸다: 두 서버가 뜬 뒤 INT(정리 중 두 번째 INT 포함) → 130, 정기 작업 컨테이너가 뜬 뒤 HUP → 129. 정리 확인·운영 불변 줄이 출력과 그 실행의 로그 둘 다에 있고, 끝까지 가지 않았으며, 컨테이너·DB·작업 폴더가 남지 않았는지 본다. `REHEARSAL_TRIAL_SCRIPT`로 다른 사본을 시험할 수 있다.
- 로컬 확인(LXC, Go 이미지를 운영 자리에도 둔 가짜, 시험 함수는 커밋한 파일에서 그대로 뽑아 씀): 고친 스크립트는 INT·HUP 둘 다 통과(정리 1초 안팎, 남은 것 없음). 고치기 전 스크립트(`88c81c11`)는 둘 다 141(SIGPIPE)로 끝나 시험이 실패했고, 출력에 `cleanup` 줄조차 없었다(정리가 첫 출력에서 죽음). `$` 암호 검사는 실행에서 멈추고 `--cleanup`·작은따옴표 값은 통과하는 것을 확인했다.
- 재리뷰 승인 뒤 작은 수정: docker CLI는 물려받은 INT 무시를 되돌리므로(Go `signal.Notify`) 정리 중 Ctrl-C가 `docker rm`·`dropdb`·확인 명령을 끊을 수 있다. 정리 확인 명령이 실패하면 빈 답이 아니라 LEFT로 친다(운영 확인은 끊기면 기록이 달라져 이미 CHANGED). deploy/README에 정리 중 Ctrl-C 금지를 적고, 스크립트 주석을 정정했다. CI 시험의 정리 중 두 번째 INT는 빼었다(docker 명령이 끊겨 LEFT로 나올 수 있어 시험이 흔들림).
- B 첫 시도(2026-12-30 17:30 KST): `send-go-image.sh`가 VM에 `docker load`는 했지만 ID 대조에서 멈췄다(스크립트 복사 전). CI 러너의 docker는 이미지 ID로 설정 digest를, VM의 docker 29.9.2(containerd snapshotter)는 매니페스트 digest를 낸다. 아티팩트 tar의 `index.json`이 그 태그의 매니페스트로 VM의 ID를 가리키고, 그 매니페스트 바이트가 그 digest로 해시되며 설정이 CI의 `image-id`인 것을 확인했다(같은 이미지). 스크립트가 이 관계를 확인하고 둘 중 하나를 받으며 VM의 ID로 명령을 내게 고쳤다.
- B 실행(2026-12-30 17:43~17:46 KST, VM, screen 안에서: VM에 tmux가 없고 호스트 패키지는 설치하지 않음): CI #165(`2681f235`)의 arm64 아티팩트를 `send-go-image.sh`로 로드(VM ID `8346fced3850`), 첫 시도가 남긴 `letsalarm-server-go:ae6052afb20a`는 지웠다. 결과: dump 169 KiB 복원·V13, 시간대 이름 1개 모두 ok(unknown·write-refused 없음), SNOOZED·끝 없음 0행, 활성 사용자 1명의 읽기 10종 각 2번 다름 0(그룹 목록이 비어 그룹 상세·회차는 운영 데이터로 못 봄), 메모리 Go 사본 10 MiB(최대 15)·Kotlin 사본 133 MiB(최대 151)·운영 Kotlin 169 MiB(최대 207), 정기 작업 1분 간격 2번·실패 0, 자격 증명 `type=service_account`(필드 project_id·private_key·client_email·token_uri), 정리 확인·운영 불변 확인 통과, 종료 0. 따로 확인: 라벨 컨테이너 0, `alarm_rehearsal` 없음, 작업 폴더 0, 운영 컨테이너 5개 그대로(재시작 없음).

## Go G8 2부 A: 운영 전환 준비(2026-12-30, 브랜치 `server-go-g8`)

- 사용자 결정(2026-12-30): G8 전환 승인("전환 준비 뒤 진행"), `mem_limit 512m`·`GOMEMLIMIT 400MiB`, 운영 데이터로 그룹 비교를 못 한 한계 수용(오케스트레이터 권장). 전환 실행(B)은 이 준비의 리뷰 승인 뒤.
- `deploy/compose.oracle.yaml`: `server`를 Go로(`SERVER_GO_IMAGE`, `pull_policy: never`, 512m·0.55 CPU, `GOMEMLIMIT`, `ZONEINFO`, 바이너리 헬스체크에 `start_interval 2s`), `migrate` 일회성 서비스(Flyway CLI 11.8.1 digest, 마이그레이션은 release의 `server/src/main/resources/db/migration`을 `create_host_path: false`로). `server`는 `migrate` 완료에 의존하지만 운영은 늘 `--no-deps`라 `run`으로 따로 돌린다(로컬 dry-run으로 server만 나오는 것 확인).
- `deploy/compose.oracle.kotlin.yaml`: 배포된 Kotlin compose(`31808638`)를 얼린 것(머리 주석만 다름, `config --hash server`가 원본과 같음). 롤백이 `.env`를 고치지 않게 Go 이미지는 새 변수 `SERVER_GO_IMAGE`로 두고 `SERVER_IMAGE`(Kotlin)는 남긴다. `.env.example`에 자리값.
- 스크립트(`deploy/release/`): `make-go-release.sh`(LXC, `git archive`로 배포 파일·마이그레이션만), `prepare-go.sh`(VM, release·마이그레이션=Kotlin jar·이미지·`.env.bak`+`SERVER_GO_IMAGE`·설정 해시=실행 중·dry-run·Flyway `info`/`validate` 읽기만), `cutover-go.sh`(screen·05~10시 KST 가드, 수동 dump+sha256, `migrate` "No migration necessary"와 기록 전후 같음, `up --no-deps --wait server`, `check-go.sh`, `up`부터 실패·신호면 즉시 `rollback-go.sh`), `check-go.sh`, `rollback-go.sh`. `send-go-image.sh --image-only`. 로그 tee는 리허설에서 배운 대로 INT·TERM·HUP을 무시하고 끝나기 전에 기다린다.
- Flyway CLI 출력 형식(`info` 표의 State 열, `Successfully validated 12 migrations`, `Schema "public" is up to date. No migration necessary.`)은 로컬 임시 postgres에 V1~V13을 적용해 확인했다(컨테이너·네트워크·이미지는 지움).
- CI: `web and contract checks`에 `compose.oracle.yaml`·`compose.oracle.kotlin.yaml` config 검사, image amd64 잡에 `.github/ci/cutover-trial.sh`(VM 모양 가짜에서 전환 → 손 롤백 → 건강해지지 않는 이미지 전환의 자동 롤백 → 확인 실패 전환의 자동 롤백, 매번 `current`·서버 이미지·Flyway 기록 확인, 출력에 DB 암호·마스터 키 없음).
- 문서: deploy/README "Go 서버 전환 런북"(바뀌는 것, `.env` 새 값 목록, 스크립트 표, 전환 순서, 확인 항목, 사용자 실기기 확인, 롤백), `deploy/release/README.md`, 계획서 4.3 준비 줄·4.4 결정 줄, `server-go/README.md` 'G8 2부', `compose.server-go.yaml` 머리말, AGENTS.md 검증 목록.
- CI에서 고친 것: (1) 재생성의 dry-run은 옛 컨테이너를 잠깐 `<id12>_letsalarm-server-1`로 보여서 "다른 컨테이너를 건드린다"로 멈췄다. 그 이름은 server로 친다(prepare·rollback). (2) `snap.sh`의 TCP 확인이 시간 제한 없이 `/dev/tcp`로 연결해서, 러너처럼 그 주소(VM의 Tailscale IP)가 패킷을 버리는 곳에서는 커널 SYN 재시도(약 2분)만큼 멈췄다(전환 시험의 snap 세 번으로 image amd64 잡이 16분). 확인마다 `timeout 3`. (3) `prepare-go.sh`는 `curl`·`python3`가 없으면 일찍 멈춘다(전환 뒤 `check-go.sh`가 쓰므로, 없으면 쓸데없이 롤백함).
- 리뷰 승인 뒤 전환 전 수정(안전 쪽): (1) 런북에 "롤백 실패" 손 절차(실패 줄과 로그 확인, `rollback-go.sh` 다시, 방금 healthy였던 Go로 임시 복구, Ctrl-C 금지, 바로 보고). (2) `check-go.sh --before <auth>`: 전환 뒤 확인 가운데 어느 서버에도 성립하는 공개 확인 전부(Kotlin 근거 `Routes.kt:221-224`·`155-158`, `auth/Identity.kt:100-128`)와 이미지 ID 규칙을 `prepare-go.sh`가 실행 중인 Kotlin 서버에 먼저 돌린다. 실패하면 prepare가 멈추고, 상태 파일을 마지막에 쓰므로 그 ID의 `cutover-go.sh`는 시작하지 않는다. (3) 이미지 ID 규칙: 컨테이너 `.Image`가 이미지 ID와 같거나 Docker가 그 digest를 같은 ID로 풀면 받는다(containerd 저장소). (4) 런북: 얼린 compose 롤백 뒤 `current`는 Go release에 남음(스크립트도 `NOTE`), 관찰 기간에 이전 release 폴더(caddy·backup bind mount 원본) 지우지 않음. 전환 시험에 "Kotlin 상대 사전 확인이 실패한 prepare는 상태 파일이 없고 cutover가 시작하지 않음"을 더했다.

## Go G8 2부 B: 운영 전환(2026-12-30 19:32 KST, release `20261230T103051Z`)

- 전환 전 수정 `d39a7e2d`(CI #172 초록, 전환 시험 215초에 새 경우 포함) 뒤, 사용자 승인(2026-12-30) 범위에서 실행했다. LXC에서 CI #172 arm64 아티팩트를 VM에 `docker load`(태그 `letsalarm-server-go:e451e61ee37b`, VM ID `1fbb83dc4f04`)하고 release를 보낸 뒤, VM screen에서 `prepare-go.sh` → `cutover-go.sh`(둘 다 종료 0).
- 결과: 롤백 없음. 중단 약 4초(밖에서 잰 502 두 번), Go healthy는 `up` 6초 뒤, `check-go.sh` 전부 통과(tzdb 2026c, 스키마 13, Firebase·FCM 준비, ERROR 0, `delivery_outbox` 비어 있음, 정기 작업, 두 주소의 공개 확인). 메모리 10 MiB(peak 25.9 MB). dump `alarm-20261230T103208-105716.dump`. 자세한 것은 deploy/README 운영 기록 (21).
- 이때 본 스크립트 버그(정보 출력만, 판정 아님): `check-go.sh`가 V2에서 지워진 `outbox` 테이블을 셈하려다 psql 오류를 찍었고, 정기 작업 줄의 `changed`가 비면 `None`으로 찍었다. 다음 커밋에서 고쳤다(이번 release의 사본은 그대로, 판정에는 영향 없음).

## Android R3-1: 인증·기기 등록(2026-12-30, ADR 0043)

- R3 계획 승인(R3-1~R3-5, 실기기 B, 그룹은 R4)과 결정 1~6(오케스트레이터·사용자 결정)을 ADR 0043에 적었다. 브랜치 `android-r3`.
- `:core:data`: 서버 API(Retrofit 3.0.0·OkHttp 5.5.1·kotlinx-serialization, `server-go` 몸체와 같은 모양, 판정은 `ApiResult` 한곳), 세션 저장소(CE `SharedPreferences`, 동기 쓰기, 처음 쓸 때 열기, 설치 ID `android-<uuid>`), ID 토큰(Credential Manager 1.6.0·googleid 1.2.1 → Identity Toolkit REST, debug 전용 dev 토큰), `AccountRepository`(가입·기기 한도·`SESSION_REVOKED`로 끝냄·그 밖의 401은 한 번 갱신, 갱신과 로그인은 한 줄로), 설치 키(옛 앱과 같은 SHA-256)와 기기 이름 다듬기. 정책 판은 `docs/legal/effective.json`을 빌드할 때 읽는다.
- `:app`: 빌드 속성 `-PlarmuApiBaseUrl`(debug 기본 에뮬레이터 호스트, release는 주지 않으면 로그인 없음), `-PlarmuDevAuth`(debug만), `-PlarmuFirebase`(`src/<buildType>/google-services.json`에서 그 applicationId의 웹 클라이언트와 API 키, 값은 출력하지 않음), debug만 평문 HTTP. 새 `:feature:account`(오늘 머리의 사람 아이콘)와 계약 문구 `app.acct.title`·`app.login.noGoogle`(ko·en·ja).
- CI `android contract (go)`(`.github/ci/android-contract.sh`): 배포 compose의 Go 서버(dev-insecure, `PUSH_SENDER=log`)를 127.0.0.1:18080에 열고 `:core:data`의 계약 시험 8개를 앱의 클라이언트로, 엄격 디코딩으로 돌린다. 하나도 안 돌았거나 건너뛰었으면 실패.
- 로컬(LXC): `:core:data` 27(계약 시험은 건너뜀), `:feature:account` 8, `:feature:today` 10, `:app` 28 통과. 결과는 `docs/android-next-verification.md`.

### R3-1 첫 리뷰 반영(2026-12-30)

- 백업·이전: Android 12+에서 `allowBackup=false`는 기기 간 이전을 막지 못한다. `data_extraction_rules.xml`(cloud-backup, device-transfer)과 `backup_rules.xml`로 앱 데이터의 모든 도메인을 뺐다(세션만 빼면 원장과 세션이 어긋나므로). 설치 ID는 `noBackupFilesDir` 파일로 옮기고, 세션은 저장할 때의 설치 ID에 묶어 다른 설치 ID에서는 읽지 않고 지운다. `BackupRulesTest`는 AGP가 Robolectric에 넘기는 병합 매니페스트를 읽는다(Robolectric의 `ApplicationInfo`는 `dataExtractionRulesRes`를 채우지 않음).
- 로그인 직후 프로필 읽기의 401을 공통 판정에 태웠다. 세션은 그 뒤에 저장한다.
- 401 갱신: 같은 토큰의 호출들이 갱신 하나와 그 결과를 함께 쓰고(실패해도 다시 시도하지 않음), 세션에 세대를 두어 기다리는 사이 다른 로그인이 되면 옛 요청을 새 토큰으로 보내지 않는다(`SESSION_CHANGED`). 사람이 필요한 갱신은 세션을 끝낸다(`app.ended.unknown`).
- 사람 없는 갱신은 Credential Manager 대신 Firebase 갱신 토큰(`securetoken.googleapis.com`)으로 한다. `GetGoogleIdOption` 1.2.1에는 계정 힌트가 없어(javap로 공개 메서드 확인) 로그인한 계정을 지정할 수 없고, activity 없이 부르면 화면이 뜰 수 있어서다. 데스크톱 M10 L8과 같은 방식. ADR 0043 결정 10, 갱신 토큰의 위험은 "받아들인 것".
- 계약 시험은 오류 몸체도 엄격히 읽는다(`apiCall(errors)`, `AccountRepository(errors)`), 이전 토큰 401의 코드까지 단언한다.
- dev 토큰(`DevIdTokens`, `DevAuthModule`)을 `:core:data` debug 소스셋으로 옮겼다(Hilt `@Multibinds`). 계약 시험은 `src/testDebug`로.
- 로컬(LXC): `:core:data` 45(+계약 8 건너뜀), `:app` 31, `:feature:account` 8, `:app:hiltJavaCompileRelease` 통과, 변이 9개 모두 잡힘. 결과는 `docs/android-next-verification.md`.

### R3-1 두 번째 리뷰 반영(2026-12-31)

- 401 갱신을 하나뿐인 자리 대신 지금 저장된 토큰마다 하나로 묶었다. tB 갱신 중에 늦게 온 tA의 401이 그 자리를 tA로 바꿔, 뒤의 tB 401이 첫 갱신에 합류하지 못하고 첫 갱신이 실패하면 tB를 다시 갱신하던 문제(리뷰의 반례). 이제 옛 토큰의 401은 돌고 있는 갱신에 합류하고, 이미 갱신됐으면 지금 토큰으로 다시 묻는다. 요청을 보낸 뒤에 끝난 실패는 함께 쓰고 다시 갱신하지 않는다.
- 몸체를 읽지 못한 401(`UNREADABLE_RESPONSE`)은 갱신하지 않는다(로그인 직후 프로필도). 계약 시험에서 계약과 다른 401 몸체가 갱신 뒤 성공에 가려지지 않게, 모르는 토큰의 401 그 자체도 엄격하게 단언한다.
- 휴대폰 이전 전부 빼기는 사용자 결정(2026-12-31)으로 확정, 대가와 함께 ADR 0043·android/README에 적었다. 설치 ID 위치를 바꾸기 전 시험 빌드의 재로그인과 설치 키 없는 기기의 새 기기 줄은 고치지 않고 적어 두었다(출시 전 빌드뿐, 옛 앱 설치 ID는 R5).
- 로컬(LXC): `:core:data` 49(+계약 8 건너뜀) 통과, 변이 5개 모두 잡힘. 결과는 `docs/android-next-verification.md`.

### R3-1 세 번째 리뷰 반영(2026-12-31)

- 갱신을 맡은 호출이 취소되면 실패로 적지 않는다(전에는 같은 토큰으로 이미 보낸 요청이 나중에 401을 받아도 갱신하지 않고 끝났다). 그 갱신을 기다리던 호출은 다시 판단해 스스로 갱신할 수 있다.
- 실패 기록을 하나뿐인 자리에서 토큰마다로 바꿨다. tA 갱신이 tB를 저장한 뒤 결과 적기가 늦는 사이 tB 갱신이 실패하면, tA의 성공이 그 기록을 지워 늦게 온 tB의 401이 같은 갱신을 다시 열던 문제. 이 순서를 시험에서 만들려고 결과를 적기 직전의 `settling` 고리(시험용)를 뒀다.
- 로컬(LXC): `:core:data` 52(+계약 8 건너뜀), 고치기 전 코드에서 새 시험 3개 실패, 변이 3개 모두 잡힘. CI #182 결과도 `docs/android-next-verification.md`에 적었다.

## 웹 V8 1: G8 뒤 웹만 바꾸는 배포 경로(2026-12-30, 브랜치 `web-v8`)

- G8 뒤 `current`는 Go release라 Kotlin 시기 `server/`·`server-runtime.Dockerfile`이 없어, 그것을 복사하던 옛 `prepare-web.sh`로는 웹 배포가 막혀 있었다(G8 남은 이슈). 새 경로: `make-web-release.sh`(LXC, 그 커밋의 deploy 파일·마이그레이션을 Go release와 같은 구성으로, `web/dist`는 파일마다 sha256 목록과 함께) → `prepare-web.sh`(다시 씀) → `up-web.sh`(다시 씀, cutover-go식 가드·자동 롤백·로그) → `check-web.sh`(새) → `rollback-web.sh`(새). 바꾸는 컨테이너는 caddy와 backup뿐이고(`--no-deps caddy backup`), server·postgres·cloudflared는 prepare가 설정 해시로, check가 컨테이너 ID·시작 시각으로 그대로인지 본다.
- VM의 지금 모양을 그대로 받는다: caddy와 backup은 Kotlin release `20261221T042002Z` 폴더에서 돈다(G8은 server만). prepare는 두 컨테이너가 만들어진 compose(라벨)를 찾아, current(Go release)의 compose와 폴더만 다르고 설정·파일이 같은지 확인한다. 그래서 첫 웹 배포의 롤백 대상은 current다. `rollback-web.sh`는 서버 쪽이 실행 중인 것과 같은 release만 받아, Kotlin release로 `current`를 옮기는 일을 막는다.
- G8 리뷰에서 나온 원칙을 웹에도: 공개 확인을 배포 전에 지금 웹 상대로 먼저(`check-web.sh --before`, 거짓 실패로 좋은 배포를 되돌리지 않게), 상태 파일은 prepare 끝에만, 롤백 실패 손 절차, 롤백 중 Ctrl-C 금지, 05~10시 KST 피함(Caddy가 휴대폰 API도 나름).
- CI 시험 `.github/ci/web-release-trial.sh`를 smoke go 잡에 넣었다(이미 Go 이미지와 웹 빌드가 있고, 가장 긴 잡보다 짧음). VM처럼 Kotlin release에서 caddy·backup, Go release에서 postgres·migrate·server를 띄우고, 실제 웹 빌드로 배포 → 손 롤백 → 닿지 않는 주소로 확인 실패 시 자동 롤백 → Kotlin release로의 롤백 거부 → `.env`의 서버 이미지가 바뀐 prepare 거부를 본다. Caddy의 포트가 VM Tailscale 주소에 고정이라 잡에서 그 주소를 러너 loopback에 더한다. 로컬 LXC는 디스크(3.7G)로 Go 이미지를 만들 수 없어 이 시험은 CI에서만 돌렸다.

## 웹 V8 2: v4 기본값과 6절 자동 검사(2026-12-30, 브랜치 `web-v8`)

- 빌드 기본값을 v4로(`app/uiFlag.ts` `buildDefaultV4`, `VITE_WEB_V4=0`이면 끔, vitest만 끔). `?ui=v3` 되돌림과 그 기억은 V8 뒤 2주(V9에서 지움). env 파일 대신 코드 기본값인 것은 `web/.env.*`가 `.gitignore` 비밀 구역이라서다. e2e는 Playwright 프로젝트 `v4`(새 spec과 `responsive.spec.ts`)와 `v3`(옛 spec, 저장소에 `{"v4":false}`)로 나눴다. 자세한 기록은 `docs/web-v4-plan.md` 3.11.
- 6.1 자동분: `e2e/v4/tokens.spec.ts`(계산값 날값, 화면 12개와 열린 상태 9개, 울림 화면, 1440과 390, 라이트와 다크, 심은 날값 10개를 먼저 잡아야 통과)와 `i18n-sheets.spec.ts`의 v4 넘침 검사(ko, en, ja, en-XA × v4 화면 9개, 1280 100%와 200%, 390). 날값은 목록 둘째 줄 들여쓰기(토큰의 합) 하나로 허용 목록에 넣었다. 넘침 검사가 찾은 것: 편집기 선택 칸의 말줄임(55% 고정), v4에서 빠져 있던 언어별 줄바꿈(V2의 `all: revert`), 좁은 띠에서 일본어가 글자 단위로 줄바꿈. 셋 다 CSS로 고쳤다.
- 간헐 실패: `responsive.spec.ts:137`은 Vite가 `react/jsx-dev-runtime`을 늦게 묶으며 React가 두 벌 실린 것(`optimizeDeps.include`), `landing.spec.ts:536`은 3D 무대가 주 스레드를 막아 Google 단추 준비가 5초를 넘긴 것(무대를 단추 준비 또는 3초 뒤로).
- 번들(gzip, vite 보고): 앱 첫 진입 JS 180.4KB(`app` 93.7, `react` 58.5, `zod` 26.5, `schemeCore` 1.1, `preload-helper` 0.7), V0 176.6KB에서 +3.8KB(기준 +20KB 이하). `app.css` 27.7KB(V0 27.5). v4 화면 CSS(`v4.css` 24.4KB)와 화면 청크는 지금처럼 지연 로드다.
- 스모크(`web/smoke/server.spec.ts`) 선택자를 v4로 바꿨다. 실서버 스택이 필요해 CI smoke 잡에서만 돈다.
- 로컬: v4 프로젝트 전체 390개 통과(15.3분), 넘침 검사 36개, 날값 검사 4개, `lint-b2` 0, vitest는 sparse checkout에 `server/`가 없어 `legal.test.ts` 하나만 실패(파일 없음). 이 LXC의 headless Chrome은 한 페이지로 dev 서버를 수십 번 열면 `net::ERR_INSUFFICIENT_RESOURCES`로 빈 화면이 된다(master도 같음, CI에서는 없음). 실기기 확인(6.1)은 사용자 몫으로 남았다.
- 첫 CI(#177)에서 스모크 두 잡이 같은 곳에서 실패했다: 새로 고친 뒤 "멤버와 권한" 탭 클릭이 먹지 않음. 추적을 보니 울리는 브라우저의 소리 잠김 띠가 첫 `pointerdown`에 사라지며 화면이 올라가 클릭이 다른 곳에 떨어졌다(실사용자도 겪는 앱 버그). 소리 풀기를 클릭으로 옮기고 단위 시험을 더했다(되돌리면 실패).
- 리뷰 남은 이슈 셋(배포 전): prepare-web·rollback-web은 postgres나 server 컨테이너가 없으면 멈춘다(없어도 되는 것은 프로필인 cloudflared뿐). make-web-release는 추적하지 않는 파일도 깨끗함 검사에 넣는다(gitignore된 것은 빼고). deploy README에 관찰 기간(~2027-01-27) 동안 Go release `20261230T103051Z`와 Kotlin release `20261221T042002Z`를 지우지 않는다고 적었다. CI 시험에 server 컨테이너가 없는 경우(prepare와 rollback 거부)와 추적하지 않는 파일(make-web-release 거부)을 더했다.

## 웹 V8 운영 배포(2026-12-31, 운영 기록 (22))

- 사용자 결정 “배포 뒤 확인”으로 master `1e03cd71`의 웹을 release `20261231T080512Z`로 냈다(17:07 KST). `make-web-release.sh` → VM screen `prepare-web.sh` → `up-web.sh`, G8 뒤 첫 웹 배포다. caddy·backup만 바뀌었고 server·postgres·cloudflared와 다른 서비스는 그대로다. `check-web.sh` 모두 통과, 밖에서 v4 기본과 `?ui=v3` 되돌림을 확인했다. 롤백은 `rollback-web.sh 20261230T103051Z`. 실기기 확인은 사용자 몫이다.

## Android R3-2 1단계: 계정 동기화 읽기(2026-12-31, 브랜치 `android-r3`)

- R3-1 병합(`d186940c`) 뒤 같은 브랜치를 master로 빨리 감고 시작했다. CI #187 결과와 ADR 0043 한계 한 줄(갱신 맡은 호출이 연달아 취소되면 재판단도 되풀이)을 먼저 적었다(`79ec3531`).
- R3-2를 둘로 나눴다(ADR 0044 결정 1). 1단계: 계정 원장과 읽기·ACK. 2단계: 계정 알람을 알람 코어에(판정·예약·울림 기록에 닿으므로 따로 리뷰).
- core:logic 본문을 11종 모두로(서버 `domain.EncodeBody`와 대조), 정의의 `ownerUserId`·`deletedAt`·`updatedAt`·`updatedByDisplayName`·`ringableFrom`과 참여의 `optedInAt`을 더하고, 계약 시험용 엄격 읽기를 뒀다.
- 계정 원장은 같은 `larmu.db`의 따로 된 표다. 서버가 원본이고, 스냅샷이 통째로 바꾸며, 이벤트는 종류마다 제 리비전으로 지킨다. 서버 이벤트에는 작성자 이름이 없어서(`alarmUpsertFor`) 원장에도 두지 않았다: 두면 이벤트로 만든 원장과 스냅샷 원장이 달라진다.
- 동기화는 페이지마다 한 트랜잭션(적용·ACK·cursor). 410, 힌트, 모르는 그룹 멤버십이면 cursor를 먼저 버리고 스냅샷. ACK는 1단계라 RECEIVED(서버 ACK는 덮어쓰기라 2단계의 APPLIED가 바꿈), 실패하면 남기고 계속 읽는다.
- 계약 시험: 스냅샷 뒤 쓰기를 증분으로 읽은 원장 = 새 스냅샷 원장, 모든 이벤트 ACK, 410(CI 스크립트가 쓰는 SQL 훅으로 `event_floor`를 올림). 원장이 Room이라 계약 잡도 Robolectric을 돌리므로 그 잡에 jar 캐시를 더했다. 로그인은 R3-1과 합쳐 25번(서버 한도 30).
- 로컬(LXC): `:core:logic` 통과, `:core:data` 74(+계약 10 건너뜀), `:app` `MainActivityTest` 7. 계약 시험은 서버가 있어야 해 CI에서만.


## 2026-12-31 — R3-2 1단계 첫 리뷰 반영 (Android, ADR 0044)

- 반려 4건: DB 버전, 동기화 중 세션 변경, 원격 스누즈 뒤 스냅샷·증분 차이, 엄격 모드의 검사 누락.
- DB를 버전 2로 올리고 R2의 버전 1에서 자동 마이그레이션한다. 버전 1 스키마 파일은 master 것으로 되돌리고, MigrationTestHelper 시험(호스트, 스키마는 시험 assets)을 더했다. 이제부터 스키마가 바뀌면 버전과 시험을 더한다.
- 동기화는 요청마다 그 토큰의 세션(계정, 기기 줄, epoch)을 붙잡아 두고, 그 세션이 아직 이 기기의 세션일 때만 스냅샷·페이지·410을 반영한다. 다르면 버리고 `SYNC_SESSION_CHANGED`로 끝낸다. 이벤트는 그 세션으로 검사한다(서버는 묻는 세션의 epoch를 봉투에 싣는다). ACK는 원장 계정의 세션으로만 보내고, 그사이 다른 계정이 로그인했으면 지우지 않는다. 앱은 세션 epoch가 바뀌어도 동기화를 다시 시작한다.
- Go의 `openOwnStates`는 회차 행에 게이트의 원격 스누즈 수를 싣고, 행동이 잠근 멤버마다 빈 행(NONE·0)을 만든다. 원장은 SNOOZE_OCCURRENCE 본문의 수를 자기 상태에 올리고(없고 회차 리비전 0이면 NONE·0 행), 빈 행은 두지 않는다. 계약 시험에 그룹 원격 스누즈를 넣었다(그룹·초대·동의, 실제 다음 분을 기다린 뒤 울림 보고와 그룹 스누즈, 증분과 스냅샷 원장 대조).
- 엄격 읽기(계약 시험)는 힌트·모르는 그룹으로 스냅샷에 넘어가기 전에 페이지 전체를 검사한다.
- LXC: `:core:data` 87 통과(계약 11 건너뜀), `MainActivityTest` 7, 변이 12개 모두 잡힘. 계약 시험은 CI에서만 돈다.
- CI #191: 따로 둔 원격 스누즈 계약 시험은 Go 서버에서 통과했지만, 계정 넷이 로그인 한도(주소마다 10분에 `POST /devices` 30번, 새 계정은 두 번)를 넘어 마지막 시험이 `RATE_LIMITED`. 원격 스누즈를 수렴 시험의 쓰기에 합쳐 계정을 셋(29번)으로 줄였다. 여유가 하나라, 계약 시험을 더하는 단계는 묶음 사이에 서버를 다시 띄워야 한다.

## 2026-12-31 — R3-2 1단계 두 번째 리뷰 반영 (Android, Hard problems, ADR 0044)

- 반려 2건: 원격 스누즈를 120초 뒤에 읽으면 증분과 스냅샷의 원격 스누즈 수가 다름(2회째), 갱신이 성공해도 `/sync`가 401이면 동기화와 갱신이 되풀이됨.
- 원격 스누즈 수의 뿌리: 대상에게 그 수를 싣는 것은 명령 SNOOZE_OCCURRENCE 하나(TTL 120초)이고, Go는 만료된 명령을 페이지에서 빼면서 cursor는 넘긴다. 회차가 열려 있으면 스냅샷에는 게이트 수가 남는다. 증분으로는 늘 전달된다고 보장할 수 없다.
- 고른 길은 (b): 원장의 수를 서버 값의 하한으로 정했다. 리비전과 따로 받은 것 가운데 가장 큰 값을 두고(같은·낡은 리비전도 올리고 새 리비전도 내리지 않음), 수렴은 그 수만 작거나 같은 것으로 정의했다(`disagreement`). 쓰는 곳을 확인했다: 2단계의 core:logic `MemberReducer` 스누즈 한도(`canSnooze`·`snoozesLeft`·`SNOOZE_LIMIT`)뿐이고 상태·다음 울림·울림 시작에는 쓰지 않는다. 낮은 수는 스누즈를 많아야 2번 더 허락할 뿐이다(`RemoteSnoozeLowerBoundTest`).
- (c) 서버 변경은 운영 배포와 이벤트 계약 변경이 필요해서 고르지 않았다. 서버는 바꾸지 않았다. (a) 다시 받기에 대해서는 처음에 "회차별 자기 상태 API가 없다"고 잘못 적었다(세 번째 리뷰가 바로잡음, 아래).
- 401: 갱신한 토큰으로 다시 물은 답도 401이면 세션을 끝낸다(ADR 0043 결정 8 보충, 결정 10의 "무한히 되풀이되는 길은 없다" 정정). 동기화 시작은 앱 앞으로와 새 로그인만으로 좁혔다(`AccountSync.starts`, 갱신은 시작하지 않음). 그 대신 다른 호출의 갱신에 응답을 버린 실행은 같은 `sync()` 안에서 한 번 더 돈다.
- 계약 시험: 같은 기기의 두 번째 원장(계정 그대로, 로그인 29번 그대로)이 원격 스누즈를 SQL 훅으로 만료시킨 뒤 읽고, 새 스냅샷과 수렴하는지 본다. 수렴 시험도 이제 SQL 훅이 있어야 돈다.
- LXC: `:core:data` 96(계약 10 건너뜀), `:core:logic` 14, `:app` 31 통과. 고치기 전 제품 코드로는 새 시험 9개 가운데 8개 실패(남은 하나는 경계 시험). 모델 2000 이력 통과.

## 2026-12-31 — R3-2 1단계 세 번째 리뷰 반영 (Android, 문서만, ADR 0044)

- 코드는 모두 통과했고, 반려는 ADR 0044의 사실 오류 하나였다. 사용자 결정으로 문서만 고치고 병합한다.
- `GET /ring-plan`은 Android 세션에도 조회 창 안의 회차마다 자기 상태·리비전·`remoteSnoozeCount`를 준다(server-go `plans.go` `RingPlan`). 그래서 "회차별 자기 상태를 주는 API가 없다"는 틀렸다. 근거를 "정확한 값은 ring-plan으로 다시 받을 수 있고, 1단계는 쓰지 않으므로 하한으로 충분하며, 2단계에서 스누즈 한도에 정확한 값이 필요하면 ring-plan을 검토한다"로 고치고, (a)를 고르지 않은 까닭, `android/README.md`, ADR 목록, 위 작업 기록도 맞췄다.
- 받아들인 것에 두 줄을 더했다: 서버가 거절한 추가 스누즈를 기기가 유지하는지는 R3-4에서 확인, 프록시가 돌려준 `HTTP_401`도 갱신 뒤면 세션을 끝내는 조건.

## 2026-12-31 — R3-2 2단계 1부: 계정 알람을 알람 코어로 (Android, ADR 0045)

- R3-2 1단계 병합(`05a49f8f`) 뒤 `android-r3`를 master로 빨리 감기해 이어 갔다. 2단계는 1부(알람 코어 연결, APPLIED)와 2부(오늘 화면, `alarms` 적용 보고, 원격 종료 때 울림 멈추기, 계약 시험)로 나눴다.
- 선발은 서버 `applyStates`와 같게 했다: 받는 세션과 원장 주인, 개인은 그 사람, 그룹은 참여를 켜고 epoch가 같을 때, 이 기기 바인딩이 꺼지면 뺌, 툼스톤은 시작한 울림만. 같은 ID의 로컬 알람이 이긴다.
- 계정 사건(자기 상태, 효과, 철회)은 계정 원장이 같은 트랜잭션에 인박스로 쓰고, 알람 코어가 자기 잠금 아래에서 대사 전에 회차 기록으로 넘겨받는다. 효과는 그때의 동의로 판정하고 그 동의를 함께 적어, 다시 읽어도 같은 판정이 난다. 회차 행에 사람과 멤버십 epoch를 둔다(DB 버전 3).
- ACK: 회차 사건은 알람 코어 판정(APPLIED·STALE과 이유), 나머지는 원장의 APPLIED·STALE. APPLIED는 알람 코어가 대사를 마칠 때까지 잡아 둔다.
- 원격 스누즈 수는 하한 그대로 썼다. ring-plan으로 다시 받기는 고르지 않았다: 수는 스누즈 한도에만 쓰이고, 하한이면 이 기기가 스누즈를 더 허락할 수 있을 뿐이며(서버가 거절, R3-4), ring-plan도 받은 뒤의 틈이 남아 하한이라는 성질이 바뀌지 않는다.
- 알람 코어 판정은 바꾸지 않았다. 바뀐 것은 입구(`AccountBook`), `Reconciler`에 `ringableFrom` 넘기기(로컬은 null), 회차를 만들 때의 사람, 사본의 사람·사건, 합치기의 "원장에 있는 알람"에 계정 알람.
- LXC: `:core:data` 119(계약 10 건너뜀), `:core:alarm` 229, `:app` 31 통과. 변이 19개 모두 잡힘.

## 2026-12-31 — R3-2 2단계 1부 첫 리뷰 반영 (Android, ADR 0045)

- 반려 4건: 회차 ID가 같으면 다른 주인·멤버십의 기록을 다시 씀, 버전 2가 읽은 해제가 버전 3 알람 코어로 넘어오지 않음, 페이지 커밋 직후 프로세스가 끝나면 다음 트리거가 인박스보다 먼저, 철회 ACK의 ID가 "이벤트:효과"라 Go가 무시.
- 회차의 주인은 표시 사건 `OwnerChanged`로 바꾼다. 다른 사람이면 처음부터 판정하고, 같은 사람의 새 epoch면 앞선 사건을 새 epoch로 옮겨 이어 간다. 리뷰는 "새로 시작"하라고 했지만 Go는 나갔다 다시 들어와도 회차의 멤버 상태를 이어 간다(`member_states`는 (회차, 사람)마다 한 줄이고 epoch를 다시 쓰지 않으며, 나가기·다시 들어오기는 멤버십만 바꿈). 새로 시작하면 서버가 해제로 보는 회차가 이 기기에서만 다시 울린다. 같은 ID의 로컬 알람이 있으면 계정 사건은 STALE `OTHER_OWNER`.
- DB 2→3 마이그레이션이 계정 cursor를 비운다. 다음 동기화가 스냅샷으로 모든 자기 상태·효과를 인박스에 넣는다. 스키마는 그대로.
- 알람 코어를 읽는 모든 호출(트리거, 답하기, 울림 시간 끝, 대사)이 잠금 아래에서 먼저 인박스를 넘겨받는다. 실패하면 fail-open(동기화의 대사만 실패). 잡힌 ACK는 동기화의 대사가 푼다.
- ACK는 서버 이벤트 ID만 쓴다. `SyncResult.Done.ignored`로 서버가 무시한 수를 센다. 계약 시험의 수렴 시험 끝에 참여의 원격 스누즈를 꺼서 철회를 만들고 그 ACK가 무시되지 않는지 본다(같은 계정).
- LXC: `:core:data` 130(계약 10 건너뜀), `:core:alarm` 234, `:app` 31 통과. 변이 13개 모두 잡힘.

## 2026-12-31 — R3-2 2단계 1부 두 번째 리뷰 반영 (Android, Hard problems, ADR 0045)

- 반려 3건(둘은 같은 문제 2회째): 앞 주인의 종료 표시가 새 주인의 울림을 막음, v2에서 받은 해제가 첫 스냅샷 전에는 울림을 막지 못함, 넘겨받기가 한 번 실패하면 이미 받은 해제보다 트리거가 먼저 울림.
- 종료 표시(`cancelled`·`finalized`)는 그때 주인의 상태와 계획으로 내린 것이라 주인을 바꿀 때 같은 트랜잭션에서 지운다(`LedgerStore.changeOwner`, 알람 코어와 넘겨받기 모두). 대사가 새 주인의 상태로 다시 내린다. 알람 코어는 그 알람이 아직 울릴 수 있는 회차만 가져온다(`mayRing`): 닫힌 회차와 다른 사람의 경계 전 회차는 앞 주인에게 두고 판정에서 뺀다(트리거는 `OTHER_OWNER`). 지우기만 하면 경계 전의 지난 회차를 새 사람이 늦게 울리게 되어 함께 막았다. 사본 합치기(ADR 0041 결정 5)도 주인이 같을 때만 종료 표시를 옮긴다.
- DB 2→3은 표시(`engine_state` `hand_over_account`)만 쓰고 cursor를 비운다. 알람 코어의 첫 호출이 넘겨받기 전에 계정 원장의 자기 상태·효과를 스냅샷과 같은 사건 ID로 인박스에 넣는다(`AccountHandoff.handOver`). 오프라인이어도 버전 2가 받은 해제가 첫 트리거부터 선다. SQL 안에서 만들기와 알람을 고를 때 따로 반영하기는 고르지 않았다(ADR 0045 결정 3).
- 넘겨받기에 실패한 트리거는 그 회차에 기다리는 사건을 쓰지 않고 적용해 보고(`AccountHandoff.dismisses`), 해제면 울리지 않는다(`DISMISSAL_WAITING`). 해제가 아니면 원장대로, 읽지 못하면 울린다. 근거: 해제는 member reducer에서 끝이라 따라도 놓치는 울림이 없고(ADR 0016), 스누즈·효과는 미룬 울림을 걸 대사도 넘겨받지 못해 따르면 놓칠 수 있다. 커밋된 것으로 판정하고 읽지 못하면 울린다(R2, ADR 0041). Room의 중첩 트랜잭션은 안쪽 실패가 바깥을 되돌리므로, 읽기는 트리거의 트랜잭션 앞에서 한다.
- LXC: `:core:data` 137(계약 10 건너뜀), `:core:alarm` 242, `:app` 31 통과. 고치기 전 코드에서 새 시험 `:core:data` 7/8, `AccountRingTest` 7/8 실패(통과한 것은 고친 뒤에도 지킬 경계). 변이 2개(합치기의 주인 확인, `mayRing`의 경계) 잡힘.
- CI #201은 `:app` `RingingFlowTest`의 원래 있던 경쟁으로 실패(울림이 목록에서 빠진 뒤 버튼을 취소하기 전에 시험이 확인). 시험이 둘을 함께 기다리게 고쳤고(제품 코드 그대로), CI #202는 모두 초록.
