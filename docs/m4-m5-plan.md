# M4 Android UI · M5 웹 관리 — 구현 계획

작성 2026-10-22 · 상태: 계획 — P1·P3·P7 완료, M4 API 결정 D1~D9 확정(2026-10-22, [m4-api-gap 2.2](m4-api-gap.md)·PRD 개정 6), 웹 보조 울림 W-D1~W-D10 확정(2026-10-22, [web-ringing-plan](web-ringing-plan.md)·PRD 개정 7), 나머지 구현 전 · 기준: [PRD-SRS 개정 7](PRD-SRS.md) 3.2·4·5.2·6.4·6.5·9·10절, [design/final](../design/final/README.md)(상태 모델·토큰·모션·구현 단계 검증 항목),
[ANDROID-CONVENTIONS](../design/final/ANDROID-CONVENTIONS.md), [m2-verification](m2-verification.md) 6절(실기기 미검증), [m3-plan](m3-plan.md)·[m3-verification](m3-verification.md)(API·Firebase 모드).

M4 완료 조건(PRD 10): 온보딩/연령·알람/그룹/현황·행동별 동의/범위·기록/권리·ko/en/로캘/RTL 대비·접근성, 개인정보/약관 원고.
M5 완료 조건(PRD 개정 7, 4~5주): React 일정/참여/그룹/계정·데이터 관리/현황·Google 16+·서버 projection·CSRF·권리/문의 + **탭이 열려 있을 때만 울리는 보조 알람**(FR-030: 알림·소리·울림 화면·다중 탭·놓친 알람·모바일 브라우저 숨김), 웹 SELF 해제·스누즈, 서버 Web GROUP·ACK 403.
여기에 M4로 넘어온 것을 더한다: Android HTTP 전송·FCM 수신·Credential Manager 로그인·snapshot 대사(m3-plan 144), 볼륨 키 스누즈/해제(m2 리뷰 7),
design/final 이관 2건(개인 알람 이름 칩 CAS 경로 통일, 재동의 CAS 거절 시 결과 화면/스낵바 중복 표시 정리), **M2 실기기 완료 조건**(실제 소리·진동·OEM·Direct Boot 실기기).

로드맵(사용자 결정 2026-10-22, PRD 개정 6 10절): MVP(M4~M7, Android+웹) 뒤 **Desktop(M10, Compose Desktop, Windows·Linux 먼저)을 iOS(M9)보다 먼저** 하고, 그동안 iOS 준비(iPhone·Apple 개발자 계정·TestFlight 테스터)를 병행한다.
**iOS 화면은 SwiftUI**(로직은 KMP shared 공통), macOS 화면 방식(SwiftUI vs Compose Desktop)은 M10 착수 시 결정한다. 앱 이름 Larmu(영문 표기만)·패키지 `app.larmu`·도메인 `larmu.app`(Cloudflare, 사용자 소유), 초대 링크는 `https://larmu.app/invite#<token>`(fragment).
그래서 M4 화면·상태·토큰은 처음부터 공유 UI 모듈(§1.6)에 둔다. 도메인 `larmu.app`(Cloudflare)은 M5 HTTPS·Firebase 승인 도메인·개인정보처리방침 URL에 쓴다(§1.7, DNS 변경은 사용자 승인 후).

## 0. 현재 상태(출발점)

| 영역 | 있는 것 | 없는 것 |
|---|---|---|
| shared domain/protocol | 계획·회차 ID·reducer·동의 epoch·fan-out·revision/멱등, PRD 7.3 메시지, `protocol/Api.kt` API DTO(서버 strict / 클라 tolerant) | UI용 projection 헬퍼(현지 형식은 플랫폼), outbox 재시도 정책의 공통화 여부 확인 |
| shared/storage(v3) | 정의·버전·회차·member·journal·effect·outbox(ACTION/CONSENT_REVOKE/ALARM_WRITE/IMPORT/ACK/SESSION_REVOKE)·consent(pending_revoke)·cursor·session, `owner_ns` 격리, `purgeNamespace` | 대기 초안(base 스냅숏), 임시 동의(pending grant), 기기 수신 끄기·응답 공개 끄기 철회 항목, 기록 조회 쿼리, 앱 설정 |
| androidApp | M2 엔진(`engine/`), `sync/ServerContract.kt`(outbox→경로 매핑·FCM 디코드 seam), 최소 Compose `MainActivity`, ko/en strings | HTTP 클라이언트·FCM 서비스·로그인·화면 전부, 테마, 내비게이션 |
| server | M3 `/api/v1` 전 경로(devices·sessions/web·reauth·csrf·groups·invites·alarms·participation·consents/revoke·bindings·today·plan·history/me·sync·snapshot·events(SSE)·account/*), Firebase 모드 운영 중 | 화면 대비 API 공백은 P7에서 점검 완료([m4-api-gap](m4-api-gap.md)), 보강은 S1 |
| web | Vite+React19+TS 빈 골격, `apiBaseUrl=/api/v1` | 전부 |
| 식별자 | (출발점) applicationId `dev.letsalarm.android`(`.debug`), compile/targetSdk 35, Firebase `letsalarm-dev`에 구 패키지 등록. **P1·P3로 `app.larmu`(`.debug`) 전환·Firebase 등록 완료(2026-10-22)** | compile/targetSdk 상향(P2) |

## 1. 작업 분해

규모: S ≤1일, M 2~4일, L 5일+(1인 기준, 에이전트 실행 시간 아님). 의존은 작업 ID.

### 1.1 선행(P) — 순서대로, M4/M5 병렬 착수 전에 끝낸다

| ID | 작업 | 입력 | 산출물 | 완료 조건 | 규모 | 의존 |
|---|---|---|---|---|---|---|
| P1 | **패키지 rename** `app.larmu` — **완료 2026-10-22**(아래 상태, D1=전체) | 사용자 결정(앱 이름·패키지) | androidApp `namespace`/`applicationId`=`app.larmu`(debug `app.larmu.debug`), Kotlin 패키지 `app.larmu.*`로 이동, manifest `taskAffinity`·authority·채널 ID·DE 파일 경로·`checkDebugApkBoundary`의 dex 문자열, 프로브 스크립트(`docs/spikes/scripts`)의 패키지명, 사용자 표시명 `Larmu`(app_name·웹 title) | `:androidApp:testDebugUnitTest :androidApp:assembleDebug` 통과, APK `aapt dump badging` 패키지 확인, 구 패키지 문자열 grep 0(문서 이력 제외) | M | — |
| P2 | **compile/targetSdk 상향 + 동작 변경 대응** — **완료 2026-10-23(로컬·에뮬레이터 API35/36), `direct_boot`·API37은 V단계 이관**(사용자 결정, 아래 상태·4.2 D11) | Play 대상 API 요구(제출 시점 재확인), Android 16(API 36)·17(API 37) behavior changes 문서 | `compileSdk/targetSdk` 최신 안정(37, SDK/AGP 미지원이면 36)·AGP/Kotlin/Compose/activity 등 필요한 최소 상향, `docs/m4-sdk-changes.md`(변경 항목별 영향·대응·시험) | 아래 체크리스트 각 항목에 "영향 없음/수정/시험"이 기록됨, 단위 테스트·assemble·에뮬레이터 API35/36(+37 이미지가 있으면) 엔진 계측 회귀 통과 | M~L | P1 |
| P3 | **Firebase 앱 재등록**(letsalarm-dev) — **완료 2026-10-22**(아래 상태) | P1 패키지, debug keystore SHA-1/256 | `app.larmu`·`app.larmu.debug` Android 앱 등록, 새 `google-services.json`(gitignore 유지, 저장소 밖 원본 600), Web 앱 설정값(공개 config)을 `web/.env.local`(gitignore)로 | `oauth_client`(type 3 = 웹 클라이언트 ID)가 들어 있음, 비밀 원문 출력 없음, 구 패키지 앱은 M4 통합 확인 뒤 삭제(사용자 확인) | S | P1 |
| P4 | **UI 계약(단일 출처)**: 토큰·문자열 — **로컬 완료 2026-10-23**(아래 상태) | `design/final/css/tokens.css`, `js/i18n.js`(836키 ko/en) | `ui-contract/tokens.json`(하늘 4단계×테마·잉크/유리/블러 없음 대체·타이포·간격·모서리·모션 스프링), `ui-contract/i18n/{en,ko}.json`(키 `a.b`→Android `a_b`), 생성기 2개: Gradle 태스크(→ `:shared:ui` build/generated `LarmuTokens.kt` + Compose MP 리소스 `composeResources/values*/strings.xml`), web은 JSON 직접 import + 빌드 시 CSS 변수 생성. 엔진 알림·울림 Activity 문자열은 기존 Android `res/values*`에 유지 | 생성물 결정적(두 번 실행 diff 0), ko/en 키 누락 0 검사, `{app}`→`Larmu` 치환, 기존 엔진 strings.xml 키와 충돌 0 | M | P1 |
| P11 | **Android 빌드 플러그인 정리**(P2 임시 플래그 제거) — **완료 2026-10-23(로컬·에뮬레이터 API35/36 `instrumented`), `direct_boot`·API37은 V단계 이관**(사용자 결정, 아래 상태·4.2 D11) | [m4-sdk-changes](m4-sdk-changes.md) 1절 | KMP 모듈(`:shared`·`:shared:storage`·`:shared:conformance`, 이후 새 KMP 모듈)을 `com.android.kotlin.multiplatform.library`로, 앱을 AGP built-in Kotlin으로 이전하고 `android.builtInKotlin=false`·`android.newDsl=false` 삭제, KGP를 AGP 9 공식 호환 버전으로 상향·Compose MP 호환 확인, `LibraryExtension`·`archives` 경고 정리. **AGENTS.md 검증 명령 변경 포함**(`:shared:testDebugUnitTest` 등 태스크 이름이 바뀜) | 두 플래그 없이 AGENTS.md 검증 명령(새 이름) 전부 통과, conformance 결과 기존과 같음, APK 경계·서버 runtime classpath 검사 통과, **P2 에뮬레이터 회귀의 `instrumented`(EngineDeviceTest·shared 계측)·`direct_boot` 통과**(SQLDelight 2.3.2·androidx.sqlite 2.6.2의 ART 경로, 리뷰 2026-10-23) | M | P2 |
| P10 | **공유 UI 모듈 `:shared:ui`**(§1.6) — **로컬 완료 2026-10-23**(아래 상태) | §1.6 | KMP 모듈(android + desktop JVM 타깃. iOS 화면은 SwiftUI라 이 모듈에 iOS 타깃을 두지 않음, macOS는 M10 결정), 플랫폼 포트 인터페이스, Compose MP 리소스 파이프라인(P4 생성기 출력처), `-PenableDesktop` 플래그 | android·desktop 둘 다 컴파일, desktop JVM에서 Compose UI 테스트 1개 통과, 서버 runtime classpath·APK 경계 검사에 위반 0 | M | P4 |
| P5 | **Compose 테마·공용 컴포넌트 기반**(`:shared:ui` commonMain, 블러·예측형 뒤로는 androidMain) — **로컬 완료 2026-10-23**(아래 상태) | P4 생성물, 이식 메모 | `ui/theme`(SkyTokens·AppColors·AppTypography·Dimens, Pretendard 글꼴 리소스·OFL 고지), 하늘 배경(보간)·유리(API31+ 블러 / 29~30·lowRam·절전 → solid 토큰), 리플, 스낵바, 대화상자, 하단 시트(손잡이), 스위치·세그먼트·배지·적용 상태 아이콘, edge-to-edge·예측형 뒤로 기본. **비고(P4·P10 리뷰 이관, 2026-10-23)**: L2 블러 반경의 역할 대응(glass 22 등)·`saturate(140%/150%)` 토큰화, L4 이름 붙은 인자 문자열 생성 함수(`LarmuStringArgs` 위치 인자 대체), APK 중복 .cvr 제거(androidApp packaging에서 Java 리소스 `composeResources/**` 제외, Compose MP Android 읽기 경로가 assets 우선인지·androidHostTest가 Java 리소스 사본에 의존하는지 확인), `{n}` 복수형(plurals). M4 이관: R10(per-app locale·RTL과 Compose MP 리소스, 기기 확인), `checkUiBoundary` configuration cache 대응(`doLast`의 `projectDir` 참조) | 컴포넌트 카탈로그 debug 화면 1개, Compose UI 테스트(desktop JVM 우선 + Robolectric 일부: 접근 이름·48dp·fontScale 2.0 잘림 없음), 블러 분기 단위 테스트 | L | P10, P2 |
| P6 | **React 테마·공용 기반** — **로컬 완료·Review(alt2) 조건부 승인 → 조건 반영 2026-10-23**(아래 상태) | P4 생성물 | `web/src/theme`(CSS 변수·`data-sky`/`data-theme`/`data-noblur`), 라우터·레이아웃(사이드 내비, 고정 배너 "탭이 열려 있을 때만 보조로 울려요" — 꺼짐·알림 차단·모바일 문구 포함, 개정 7), 공용 컴포넌트(표·사이드 피크·대화상자·역할 메뉴·스위치·배지), i18n 로더 | `pnpm -C web build`·타입 검사 통과, vitest(컴포넌트 role/aria) 통과 | M | P4 |
| P7 | **API 공백 점검·계약 고정** | 화면 32개 × `/api/v1` 경로, `protocol/Api.kt` | 표: 화면 동작 → 경로·DTO·오류 코드(409/410/422/403 WEB_ACTION_NOT_SUPPORTED). 공백 목록(예: Owner 승계 "수락 요청" 흐름 vs 서버 successor 모델, export 파일 링크 15분, 웹 초대 목록, 기기 "최근 연결" 시각) → 서버 보강은 **별도 작업 S1**로 분리 | 공백마다 "서버 추가 / 화면 축소 / 사용자 결정" 중 하나로 판정 | S | — |
| P8 | **storage v4 + shared 보강**(§3 매핑) | §3 표 | `3.sqm`: `definition_draft`, `consent_state` 임시 동의 열, outbox kind `DEVICE_RECEIVE_OFF`·`SHARE_OFF`(CHECK 변경), `app_preference`, 기록 조회 쿼리. shared: 3-way 비교(`DefinitionMerge`), 초안 전이, 철회 우선 순서 정책 | `:shared:jvmTest :shared:storage:jvmTest` 통과, v3→v4 마이그레이션 구조 동일성 테스트, fixture 추가(3-way 비교·초안 재전송·CAS 거절 채택) | M | P7 |
| P9 | **API 클라이언트(단일 출처)** — **로컬 완료·Review(alt2) 승인 2026-10-23**(master `1f2971e`, [s1-verification 10.6](s1-verification.md) M4 착수 조건 상태, README 결정 기록, 이관은 §5.4) | `protocol/Api.kt`, `ServerContract.kt` | Android: `:shared:client`(KMP, ktor-client + shared protocol, 저장소·UI 비의존, 서버 미의존) — 인증 헤더·Idempotency-Key·오류 분류(401 재인증/403·404·410 terminal/429·5xx backoff)·outbox 전송기. Web: `web/src/api`(fetch + 쿠키·`X-CSRF-Token`, zod 스키마) | client 단위 테스트(MockEngine), `BoundaryTest`에 서버 runtime classpath에 `:shared:client` 없음 추가, web 계약 테스트(아래 2.2) | M | P7 |

**P1·P3 상태(2026-10-22, 로컬 검증 · 운영 배포 안 함)**
- P1: D1=전체 rename. Kotlin 패키지 `app.larmu.*`(Android는 `.android` 단계 없이 namespace와 일치), applicationId `app.larmu`/`app.larmu.debug`, Gradle `rootProject.name` `larmu`. 유지 목록·근거는 README "Larmu rename".
  검증: `:shared:jvmTest` 24·`:shared:testDebugUnitTest` 23·`:server:test` 100(서버 전용 플래그 재실행도 24·100)·`:shared:storage:jvmTest` 13·`:androidApp:testDebugUnitTest` 49, 실패/skip 0.
  `:androidApp:assembleDebug` + `checkDebugApkBoundary` 통과, `aapt dump badging` `package: name='app.larmu.debug'`·label `Larmu`, APK 전체에서 `letsalarm` 0바이트.
  conformance 13 suite(369 cases·1216 checks/대상)가 shared JVM·Android unit·서버 JVM 모두 rename 전 기준선과 같다. `pnpm -C web build`(title `Larmu`)·Compose `config --quiet` 통과.
  `docker build`(GRADLE_MAX_WORKERS=2) 179초, 이미지 시작 스크립트 메인 클래스 `app.larmu.server.ApplicationKt`, `/app/lib` 85 jar에 구 패키지 0, `--network none` 기동 시 설정 파싱 뒤 DB 연결 거부에서만 멈춤(설정·클래스 오류 없음).
  저장소 grep: 남은 `letsalarm`/`Let's alarm`은 전부 유지 목록 또는 문서 이력(바꿀 것 0).
- P3: `letsalarm-dev`에 `app.larmu`("Larmu Android")·`app.larmu.debug`("Larmu Android debug", debug keystore SHA-1·SHA-256) 등록. 구 `dev.letsalarm.android(.debug)`는 D4대로 유지.
  `google-services.json`(프로젝트 전체 4 client)을 `~/.config/letsalarm/firebase/`(600, 이전 파일 `.bak-20261022`)와 gitignore된 `androidApp/src/debug/`에 반영.
  `oauth_client`: `app.larmu.debug` type1 1·type3 1(Android client 인증서 = debug SHA-1), `app.larmu` type3 1(SHA 없음). Web client(type 3) ID는 1개로 공통.
  Web SDK 설정은 바뀌지 않았고 값은 `web/.env.local`(gitignore, 600, `VITE_FIREBASE_*`)에 두었다. 실제 Google 로그인은 I1에서 검증.

**P2 상태(2026-10-23)** — **완료(로컬·에뮬레이터 API35/36), `direct_boot`·API37은 V단계 이관**(사용자 결정 2026-10-23, 결과 `f50cab0`, 시험 목록은 4.2 D11): compile/targetSdk 37·AGP 9.1.1·Gradle 9.3.1, 로컬 검증 통과([m4-sdk-changes](m4-sdk-changes.md)). 에뮬레이터 회귀(2026-10-23, [m4-sdk-changes](m4-sdk-changes.md) 5절): API35·36에서 `instrumented`(Back 포함)·`sound_background_hardening`·`screen_off_fsi`·`lock_screen_fsi`·`landscape_two_rings`(+sw600·제스처 Back) 통과. **`direct_boot`은 실험 VM 메모리 가드로 미완**(API36은 첫 해제 전 DE 울림·잠금 위 울림 UI까지 확인), **API37은 에뮬레이터가 게스트 RAM 4GB를 강제해 이 VM에서 실행 불가** — 실기기 V단계로 이관(사용자 결정). 발견: Android 15에서 targetSdk ≥ 35 앱의 백그라운드 알람 오디오 포커스가 거부된다(P2 이전부터, targetSdk 35 대조군 동일. 소리는 3초 뒤 포커스 없이 재생 — A5에서 울림 화면이 보일 때 포커스 재요청(사용자 결정, A5 행)). Review(alt2) 조건부 승인 조건 중 남은 회귀는 V단계 D11.
아래 체크리스트 결과는 m4-sdk-changes 2절에 있다(시험 항목은 회귀 통과 전까지 열림).

**P11 시기·순서(2026-10-23 판단)** — 기한은 AGP 10 또는 compileSdk 38 상향 전, 늦어도 M4 종료 전이다. 순서는 **P10 전**을 권장한다(P2 → P11 → P10 → P5).
- P10이 먼저면 새 `:shared:ui`를 `com.android.library`+`androidTarget()`로 만들었다가 P11에서 다시 옮겨야 한다. P11 뒤면 처음부터 새 플러그인으로 만든다(새 KMP 모듈을 만드는 P9 `:shared:client`도 같은 이유로 P11 뒤가 낫다).
- P5는 Compose MP 위에서 테마·컴포넌트와 Compose UI 테스트(Robolectric 포함)를 만든다. P11의 KGP 상향으로 Compose MP 버전이 바뀔 수 있고 테스트 태스크 이름도 바뀌므로, **늦어도 P5 전**에 끝낸다.
- P11이 늦어지면 P10·P5는 임시 플래그 상태로 진행하되, P11에 새 모듈 이전을 더한다.

**P11 상태(2026-10-23)** — **완료(로컬·에뮬레이터 API35/36), `direct_boot`·API37은 V단계 이관**(사용자 결정 2026-10-23: P11 뒤 빌드의 `instrumented`는 API35·36 통과, `direct_boot`은 P2와 같은 VM 사유로 4.2 D11에서). 두 플래그 삭제, KMP 모듈 3개 → `com.android.kotlin.multiplatform.library`, 앱 → built-in Kotlin, KGP 2.4.20·Compose MP 1.9.3·SQLDelight 2.3.2([m4-sdk-changes](m4-sdk-changes.md) 6절).
새 태스크 이름 `:shared:testAndroidHostTest`·`:shared:assembleAndroidDeviceTest`(AGENTS.md·README·CI 반영). 테스트 수와 conformance(17 suite·453 cases·1,612 checks, 세 대상 suite별 동일)가 이전과 같고,
APK 경계·서버 runtime classpath 검사는 일부러 넣은 위반을 잡은 뒤 되돌렸다. 리뷰 반영: SQLDelight 런타임 변경(androidx.sqlite 2.5.1 → 2.6.2) 기록, CI SDK 줄 37.0/36.0.0, 서버 `kotlin-reflect` 2.4.20 정렬, Compose MP 1.9.3 조합은 확인 필요(낮음).
완료는 P2 에뮬레이터 회귀의 `instrumented`·`direct_boot` 통과(P11 뒤 빌드한 APK로) 후. P10 `:shared:ui`·P9 `:shared:client`는 처음부터 새 플러그인으로 만든다.

**P4 상태(2026-10-23)** — **로컬 완료·Review(alt2) 승인**. `ui-contract/`(tokens.json·i18n/{en,ko}.json 968키·추출/비교 스크립트·README), Gradle `generateUiContract`(`gradle/ui-contract.gradle.kts`, P10에서 `:shared:ui`에 연결), 웹 `web/scripts/gen-tokens-css.mjs`(+`node --test`, `build`·`dev` 앞에서 실행).
생성물 두 번 실행 diff 0(Gradle·웹), ko/en 키·자리표시자 불일치·`{app}` 잔존·이름 충돌·엔진 strings.xml 충돌은 생성기가 실패로 막는다(일부러 넣은 7종 검출 확인). i18n JSON = `design/final/js/i18n.js` 추출과 바이트 동일(`--check`), tokens.json = tokens.css·motion.js 스프링·블러 반경(172값, 변조 8종 검출). 웹 CSS는 tokens.css 148값·`@property` 초기값·motion.js `linear()`/길이와 같다.
엔진 strings.xml과 겹친 6개 때문에 엔진 쪽 `ready_*`·`scope_*` 8개 이름을 `diag_ready_*`·`ring_scope_*`로 바꿔 충돌 0(문구·위치 그대로, README 결정 기록).
리뷰(alt2) 승인 후속(2026-10-23): 문구 원본을 `ui-contract/i18n/strings.json`(키 → ko/en 짝)으로 옮기고 i18n.js는 시안 스냅샷으로 얼림(시안 키 포함·값 동일만 검사, `strings.mjs --check`), 생성기 입력 교체(결정성·오류 7종 유지), tokens.css에만 있는 `[data-sky]`·`[data-theme]` 블록도 실패(L1), AGENTS.md 검증 목록 추가.

**P10 상태(2026-10-23)** — **로컬 완료·Review(alt2) 승인**. `shared/ui`: `com.android.kotlin.multiplatform.library`(android, `androidResources` 켬) + `jvm("desktop")`, iOS 타깃 없음. `-PenableDesktop`(기본값 = enableAndroid, `-PenableAndroid=false -PenableDesktop=true`면 Android SDK 없이 UI만), 서버 전용 플래그에서는 모듈 제외.
`generateUiContract`를 이 모듈로 옮겨 Kotlin 소스·Compose MP 리소스 디렉터리로 연결(Res 패키지 `app.larmu.ui.resources`). 포트 골격 `app.larmu.ui.platform`(§1.6 9개 + `ProvidePlatformPorts`), androidMain `AndroidSharePort`, desktopMain `PreviewPorts`(가짜). androidApp이 `:shared:ui`에 의존.
검증: android(assembleDebug)·desktop 컴파일, `:shared:ui:desktopTest` 3개(Compose UI 1 + 968키×ko/en 리소스 왕복 + 토큰) 통과. 경계: `checkUiBoundary`(의존 허용 목록·androidMain 밖 `android.*`/`androidx.activity`, 매 컴파일 전), APK(UI 포함·데스크톱 코드·skiko 없음·ko/en 문자열 표), 서버 BoundaryTest(UI jar·클래스) — 일부러 넣은 위반 5종을 모두 잡고 되돌림. docker 이미지 `/app/lib` 85개 = 서버 installDist, UI·Compose 0.
남은 것은 P5 행 비고(이관)로 넘김: APK 중복 .cvr, L2·L4, 복수형, R10, configuration cache.

**P5 상태(2026-10-23)** — **Review(alt2) 조건부 승인 → M1~M5·L1·L7·L8 반영, 기기 확인 대기**(커밋 `ba731e4` 계약, `d5b1229` 코드, 반영 `ec39969`·`6e86238`). `:shared:ui` commonMain: `ui/theme`(SkyTokens·AppColors·AppTypography·Dimens·Motion·`LarmuTheme`·`AppText`), `sky`(하늘 배경), `glass`(GlassPolicy·배경 기록·역할별 블러), `components`(리플·버튼·스위치·세그먼트·배지·적용 상태 아이콘/줄·스낵바·대화상자·하단 시트·`LarmuRoot`/`Overlay`), `text/UiText`.
androidMain: `AndroidGlassCapability`(API 31+·lowRam·절전, 절전 브로드캐스트), `AndroidBackPort`(PredictiveBackHandler), `enableLarmuEdgeToEdge`·`SystemBarsFollowSky`, `rememberSystemReduceMotion`. 포트 확장: `BackPort.PredictiveHandler`, `GlassCapability.backdropEffect`(기본 구현이 있어 PreviewPorts 그대로).
androidApp: MainActivity·AlarmActivity edge-to-edge, debug 카탈로그 `app.larmu.catalog.ComponentCatalogActivity`(“Larmu Catalog”), packaging에서 Java 리소스 `composeResources/**` 제외, APK 경계 검사를 release에도(글꼴·OFL assets, Java 사본 0, 카탈로그·스파이크는 debug만).
비고 처리: L2 `tokens.json backdrop`(역할 9개 → blur 토큰·saturate%·선택자, check-tokens가 app.css·web.css 규칙과 대조, 변조 5종 검출), L4 생성 `LarmuText`(이름 붙은 인자 → `UiText`), 복수형 `<키>.one`(en one, Compose `<plurals>`, 변조 5종 검출, 8키 적용), .cvr 중복 제거(Compose MP 1.9.3 바이트코드로 읽기 경로 확인), configuration cache(`checkUiBoundary` 저장·위반 검출 확인), R10은 로캘 출처만 확인(아래).
검증(순차, 로컬): AGENTS.md 목록 전체 — `:shared:jvmTest`·`:shared:testAndroidHostTest`·`:shared:client:jvmTest`·`:server:test`(148, BoundaryTest 포함) → `test:contract`(37), `:shared:storage:jvmTest`, `:androidApp:assembleDebug`·`assembleRelease`(경계 검사), `:shared:ui:desktopTest` 27개(접근 이름·역할, 48dp, fontScale 2.0 ko/en 잘림 없음, 4단계 × 하늘 따라/항상 어둡게 색·픽셀, 밤→아침이 새벽 경유, 모션 줄이기, 블러 분기, 시트·대화상자·스낵바, LarmuText·복수형), `:androidApp:testDebugUnitTest` 56개(Robolectric 블러 분기 API 29/30/31/35·lowRam·절전 6개 포함), `strings.mjs --check`·`check-tokens.mjs`·`test:gen`, compose config, 서버 이미지(`/app/lib` 85개, UI·Compose 0).
웹 `build`·`test`는 HEAD 웹 코드 + 이 계약 변경을 깨끗한 worktree에서 통과(78개) — 메인 트리의 `shell.test.tsx` 6개 실패는 웹 에이전트의 미커밋 작업(`useSession`) 때문이었다.
APK(새 빌드, R8 없음): debug 34,107,460 → **37,784,156 B**, release 27,159,002 → **30,371,423 B**(+3.21 MB: 글꼴 압축 3,175,940 B, dex +299 KB, Java 사본 .cvr 약 44 KB 제거).
남은 것: 기기(카탈로그로 API 31+ 블러·API 29~30 solid·예측형 뒤로·edge-to-edge·3버튼 내비, A40 성능 R7), R10 기기 확인(Compose MP 문자열은 `Locale.current` = Java 기본 로캘을 따름: API 33+ 앱별 언어는 따를 것으로 보이나 미확인, API 29–32는 AppCompat이 없어 A 작업에서 로캘 적용 필요), 시안 `(s)`·수량 두 개 문구 복수형(디자인 변경), 세그먼트 화살표 키(M10), 하늘 단계 시작 시각 tokens.json 이전(P6 비고, 오케스트레이터 결정).
리뷰 반영(2026-10-23): **M1** 글꼴 무압축(androidApp `androidResources { noCompress += "ttf" }`, APK에 STORED·4바이트 정렬, 압축되면 경계 검사 실패) — 출력 삭제 후 전체 패키징으로 debug 37,784,156 → **41,381,400 B**, release 30,371,423 → **34,202,587 B**(글꼴 몫 +3,563,396 B, 나머지 +267,768 B는 이번 코드). 기기에 저장되는 설치 크기도 글꼴 몫만큼 늘고, 다운로드 크기는 스토어 전송 압축으로 비슷할 것으로 본다(확인 필요).
**M2** 가장 위 모달 아래의 오버레이도 inert, **M3** 시트 아래 여백 `WindowInsets.ime ∪ navigationBars`(인자 `insets`, 스크롤 영역 밖), **M4** 하늘 전환은 그리기 단계만: `LocalSky.colors`는 State, 잉크·유리·선은 `LiveColors`(ColorProducer — AppText·유리·Canvas가 그릴 때 읽음), `LocalAppColors`는 목표 테마(반전 때 한 번만 바뀜), 블러 층은 크기·위치·효과가 바뀔 때만 다시 기록(원본 층을 참조) — 전환 중 재합성은 단계 이름 1회·테마 반전 1회뿐(테스트).
**M5** Compose MP 리소스 provider를 androidApp manifest에서 `directBootAware="true"`로 병합(README P5 결정, 아래 A5 착수 조건), **L1** 시트·대화상자가 닫히면 `returnFocusTo`로 포커스 복귀, **L7** check-tokens 대비 검사(단계별 글자 토큰 × 하늘·글로·유리, 4.5:1, 최저 4.59 = 새벽 ink-3, 변조 4종 검출), **L8** 화면이 재개될 때 애니메이션 설정 다시 읽음, 하늘 단계는 tokens.json 시작 시각(`SkyStage.ofMinute`).
**L6** 웹 `.one`(PluralRules)은 W3·W4(`4597df7`, 웹 에이전트)에서 i18n 로더가 처리했다. 검증은 AGENTS.md 목록 전체 다시(desktop 31·androidApp 59·server 148·웹 142·계약 39).
**기기 확인 항목(P5)**: 카탈로그로 API 31+ 블러·API 29~30 solid·예측형 뒤로·edge-to-edge·3버튼 내비 · **M1** 콜드 스타트(울림 Activity 포함)·PSS를 글꼴 무압축 전후로 · **M4** 하늘 전환·다이얼 단계 변경 중 프레임 시간 · **L3** 블러 그리기 경로(오프셋·3σ 여백)를 카탈로그 스크린숏으로(데스크톱·Robolectric은 효과 없이 분기만 봄) · **L4** `clipPath` 둥근 모서리 계단(보이면 GraphicsLayer outline clip으로) · R10 앱별 언어 · 잠금 해제 전 공유 문자열 · **L-c** 시트·대화상자를 닫은 뒤 TalkBack 접근성 포커스도 연 요소로 돌아가는지(`requestFocus`는 입력 포커스만 옮긴다) · M3 실제 `WindowInsets.ime`과 포커스된 입력란이 키보드 위로 스크롤되는지.
리뷰 재확인 **승인**(2026-10-23). 후속: **L-a** 전환 중간에 글자·유리 픽셀이 시작·끝 색과 다른지 확인하는 테스트와, 전환 동안 화면 전체 재합성 0(Recomposer `changeCount`, AppText 내부 재합성까지 — 색을 구성 단계에서 읽는 변조를 잡음), **L-b** 대화상자 테두리를 `LiveColors.line`으로 그림, 문자열 왕복 테스트는 `generateUiContract`가 읽은 strings.json 스냅숏(`build/generated/ui-contract/source/strings.json`)을 읽는다(다른 에이전트의 동시 수정으로 실패하던 경쟁 상태 해소).

**P6 상태(2026-10-23)** — **로컬 완료·Review(alt2) 조건부 승인, 조건 반영**(커밋 `a0af800`, 반영은 그 뒤 `fix(p6)` 커밋). `web/src`: `theme`(ThemeProvider가 `<html>`에 `data-sky`·`data-theme`·`data-noblur`, 하늘 단계는 브라우저 시계·시안 `phaseOf`, 단계 목록·테마는 tokens.json, 항상 어둡게·블러 설정은 브라우저 로컬, Pretendard OFL), `i18n`(strings.json 직접 import, `.ko`/`.en`, `{name}`),
`router`(History API, `?peek=` 등 URL 상태), `layout`(건너뛰기 링크·고정 배너 5상태·사이드 내비·피크 자리), `components`(표·사이드 피크·대화상자·역할 메뉴·스위치·배지·버튼·아이콘·로고·리플), `a11y`(inert·Tab 가두기·Esc·포커스 복귀). 화면은 자리표시, 개발 전용 `/_catalog`.
검증: `pnpm -C web build`(tsc 포함)·`test` 12파일 66개·`test:gen`, `strings.mjs --check`·`check-tokens.mjs`, `:shared:ui:desktopTest`(HEAD + 새 키 2개를 깨끗한 worktree에서 — 작업 트리는 다른 에이전트의 생성기 변경 중), 헤드리스 Chrome 6장(1440·1280·640@2x=200%): 가로 넘침 0·이름 없는 컨트롤 0·44px 미만 0.
W 작업에 넘기는 것: 배너 입력(`ShellStatusContext`: 세션 W1·울리기 설정 W7), 피크 URL 상태(`useSearchParam('peek')`), 표 카드·피크 시트는 768px 이하에서 이미 동작(W6은 캘린더·Safari/Firefox 확인). 결정·한계는 README “웹 테마·공용 기반(P6)”.
리뷰 반영(2026-10-23): [조건] 769–1099px 피크를 오른쪽 **모달 서랍**으로(inert·Tab 가두기·Esc·바깥 누름·포커스 복귀 — 비모달 겹침은 가려진 행·버튼에 포커스가 가서 WCAG 2.2 2.4.11, 본문 패딩은 769px에서 본문이 약 113px만 남아 불가), 피크 안에서 연 대화상자·메뉴의 Esc가 그 층만 닫게(포털 React 이벤트가 비모달 피크로 거슬러 오던 결함, 테스트가 잡음을 확인),
배너 안 유리 버튼 테두리 `--line-strong`(오케스트레이터 결정, 시안 반영은 나중), 같은 URL 이동은 history에 쌓지 않음(replace), 계약에 없는 키는 키 문자열 표시 + 개발 모드 경고 1회. vitest 12파일 78개. 이관은 W2·W6·W7·W12·W13 행 비고.
나중(오케스트레이터 알림 뒤): 하늘 단계 시작 시각을 tokens.json `sky.stages.*.from`으로 옮겨 웹 `sky.ts`가 읽기(P5의 tokens.json 작업 뒤), ui-contract/README 1항 정책 변경.

**P2 조사 체크리스트(targetSdk 36/37)** — 각 항목을 공식 behavior changes 문서로 확인해 `m4-sdk-changes.md`에 기록:
- [ ] edge-to-edge 강제·opt-out 제거(36) → P5에서 전 화면 인셋 처리, 울림 Activity 포함
- [ ] 예측형 뒤로 기본 활성·`onBackPressed`/`KEYCODE_BACK` 미전달(36) → `AlarmActivity`의 Back 무시를 `OnBackPressedCallback`/`OnBackInvokedCallback`으로 이전, 볼륨 키 처리와 충돌 확인
- [ ] 대화면(sw600dp+) 방향·크기 조정 제한 무시(36) → 울림·다이얼 화면 가로/분할 화면 깨짐 확인
- [ ] JobScheduler/WorkManager 실행 할당량 변화(36) → `ReconcileWorker` 15분 주기 영향
- [ ] 오디오 포커스·백그라운드 오디오 제한(15 이후 강화분, 17 신규 여부) → `AudioPolicy` 재검증
- [ ] FGS 타입·`systemExempted`·`mediaPlayback` 조건, FSI(`canUseFullScreenIntent`) 변경 여부
- [ ] 정확 알람(`USE_EXACT_ALARM`/`SCHEDULE_EXACT_ALARM`) 정책 변경 여부
- [ ] 로컬 네트워크 접근 권한(17 대상 시 강제 여부) → 개발용 LAN 서버 접속, Tailscale 100.x는 해당 여부
- [ ] Safer Intents·intent redirection 보호 → `EngineProbeReceiver`(debug)·PendingIntent
- [ ] `elegantTextHeight` 무시 등 텍스트 레이아웃 변화 → 200% 글꼴 화면 재확인
- [ ] One UI 9(S24+, Android 17)의 OEM 추가 제한은 실기기 V단계에서

### 1.2 M4 화면 묶음(A) — Android Agent

화면 키는 `design/final` 목록. 각 묶음 공통 완료 조건: ko/en·12/24·fontScale 2.0·RTL 의사 로캘·TalkBack 이름/순서·모션 줄이기 분기·블러 없음 분기, Compose UI 테스트, 시안 대비 스크린샷(에뮬레이터 API35·A40급 API30) 첨부.

| ID | 묶음 | 화면 | 핵심 | 규모 | 의존 |
|---|---|---|---|---|---|
| A1 | 앱 골격 — **로컬 완료·리뷰 조건 처리, 재확인 대기 2026-10-23**(아래 A1 상태) | 탭(오늘/함께/기록)·떠 있는 알약 탭 바·FAB·설정 진입, 내비게이션(공유 요소·예측형 뒤로), 상태 홀더(ViewModel↔`LocalLedger`/엔진 `EngineHost`), 온라인 가드(`requireOnline`) | 엔진과는 기존 포트만 사용, UI가 판정하지 않음 · **P5 리뷰 L5**: 내용 층 유리는 하늘만 흐린다 — 스크롤 내용 위에 뜨는 탭 바·FAB 유리는 `Overlay`(비모달) 층에 둬야 그 아래 내용을 흐린다(README P5) | M | P5 |
| A2 | 첫 시작·오늘·준비 상태 — **Review(alt2) 조건부 승인 → 조건 처리, 재확인 대기 2026-10-24**(아래 A2 상태) | welcome·today·readiness·result | 무연령 "바로 만들기", 다음 울림·남은 시간·배지(OFF/저장 대기/원격 미확인/DST/다른 시간대), 준비 상태 진단+해결 버튼+1분 시험 울림 "들렸나요", 첫 저장 결과 화면 · **A1 리뷰 L3**: 권한·설정 화면에서 돌아온 결과는 콜백(`AndroidPermissions` 대기 콜백은 Activity 재생성·프로세스 종료 때 사라짐)에 기대지 말고 화면이 resume될 때 상태를 다시 읽는다. 시스템 설정 `startActivity`의 `ActivityNotFoundException`(OEM)은 앱 정보 화면·안내로 대신한다(5.5 O10) | M | A1 |
| A3 | 알람 편집 — **완료·리뷰 승인 2026-10-24**(아래 A3 상태) | edit·edit-new·edit-kb·conflict·draft | 24시간 커스텀 다이얼(semantics slider·5분 스냅·관성)+`TimeInput`, 요일·시간대 시트(IANA 검색)·DST 미리보기, 개인/그룹, 소리·스누즈, 저장=스낵바+실행 취소, 409 3-way 비교, 오프라인 그룹 초안, **개인 알람 이름 칩도 편집기 저장 경로(CAS·초안)로 통일**(이관 1) · **A1 리뷰**: 로컬 개인 알람 저장 경로는 `requireOnline`을 쓰지 않는다(FR-015, 오프라인에서도 저장)를 테스트로 고정, L6 탭 루트에 입력란이 생기면 IME가 보일 때 탭 바·FAB를 숨긴다(5.5 O12) | L | A1, P8 |
| A4 | 동의·범위 — **로컬 완료·리뷰 대기 2026-10-24**(아래 A4 상태) | consent(2단계)·편집기 수신 허용/범위 | 철회 즉시 반영(epoch++·로컬 차단·outbox), 켜기는 2단계 후 저장(임시 epoch), CAS 거절 → snapshot 채택·"재동의 미반영" 배지·스낵바, **결과 화면과 스낵바 중 한쪽만**(이관 2) · A1 리뷰 L6(IME와 탭 바, A3과 같게) | M | A3, P8 |
| A5 | 울림 UI 보강 — **로컬 완료·리뷰 대기 2026-10-24**(아래 A5 상태) | ring·ring-multi | M2 `AlarmActivity`를 시안으로 교체(엔진 경로 불변): 궤도 링·해제(크림)/스누즈(유리)·항상 "이 기기만 해제"·범위 표시·오프라인 "2분" 문구·동시 울림 목록·"모두 해제(이 기기만)"·잠금화면 일반 이름, **볼륨 키 스누즈/해제**(설정 옵션). '이 기기만 해제'(로컬 해제)는 그 회차에서 이 기기의 끝 상태로 둔다. 같은 회차에 다른 본인 기기의 SELF 스누즈나 그룹 스누즈가 나중에 와도 이 기기는 다시 울리지 않는다(웹 '이 브라우저만 해제'와 같은 의미, web-ringing-plan 2.4 대사 ④). shared 도메인에는 아직 '로컬 해제' 개념이 없으므로, A5에서 로컬 해제 기록·reducer 규칙·fixture를 함께 정한다. **오디오 포커스(사용자 결정 2026-10-23)**: Android 15+는 targetSdk ≥ 35 앱의 백그라운드 FGS 포커스 요청을 거부한다(AOSP HardeningEnforcer, P2 `f50cab0`) — 지금은 약 3초 재시도 뒤 포커스 없이 재생하므로, 울림 화면이 보일 때(앱이 전면) 포커스를 다시 요청한다. **착수 조건(P5 리뷰 M5)**: 울림 화면이 `:shared:ui` 문자열을 쓰므로 Compose MP 리소스 provider가 directBootAware여야 한다(P5에서 manifest 병합·Robolectric 확인 완료). P2 `direct_boot` 회귀에 잠금 해제 전 울림 화면의 공유 문자열 표시 확인을 더하고, Compose MP를 올릴 때마다 그 provider와 리소스 읽기가 APK assets 밖(CE 저장소)을 쓰지 않는지 다시 본다. **착수 조건(A1 리뷰 M-b)**: 울림·알림에서 앱으로 들어오는 외부 진입 경로(5.5 O9)를 이 묶음에서 먼저 넣는다. | M | A1 |
| A6 | 계정·그룹 — **로컬 완료·재리뷰 대기 2026-10-25**(아래 A6 상태) | age·migrate·together·group·members·group-new·leave-owner·owner-new·invite | 16+ 자기 확인 → Credential Manager → 이전 선택, 그룹 만들기(구슬 색 서버 저장)·초대 링크(공유 시트/복사, `https://larmu.app/invite#<token>`, **기본 7일 + 1회, 사용 횟수는 남은 자리까지 선택** — 웹 W3와 같게, 2026-10-23)·딥링크 초대 미리보기(링크만으로 가입 금지)·역할·**소유권 직접 넘기기(즉시)·소유자 나가기(자동 승계 대상 표시)/보관·새 소유자 배너**(D1), 그룹 만들기·초대 수락의 이름 칸 = 계정 표시 이름(D3), **웹 가입 정책 버전과 같은 값**(`agePolicyVersion` `2026-10`, `termsVersion`·`privacyVersion` `draft-2026-10` — README “웹 가입·초대 수락”), 공개 OFF 멤버 비노출 규칙 · **착수 조건(A1 리뷰 M-b)**: 초대 링크(App Links) 외부 진입 경로(5.5 O9) — A5가 먼저 넣었으면 초대 `Route`만 더한다 | L | A1, P9 (로그인 실연동은 I1) |
| A7 | 기록 — **로컬 완료·리뷰 대기 2026-10-25**(아래 A7 상태) | history | 날짜별 본인 응답·스누즈·자동 종료·미확인, 로컬 기록/계정 기록 캐시 분리, 그룹 상세에는 허용 응답만, 중복 1회 표시 | S~M | A1, P8 |
| A8 | 설정·기기·권리 — **로컬 완료·리뷰 대기 2026-10-25**(아래 A8 상태) | settings·devices·device-limit·data·delete | 언어(per-app locale)·12/24·지역 형식·주 시작·테마, 응답 공개, 기기 n/5·422 흐름(자동 축출 없음), 내 데이터(재인증→export→SAF 저장, 10~15분 다시 받기는 재인증 D8), 이 기기 데이터 삭제, 계정 삭제(소유 그룹 승계자 선택 단계 D1 → 재인증 → 4단계), 로그아웃(철회 우선 전송·초안 경고), 개인정보/약관 원고 화면 · **W5 비고(2026-10-23)**: 재인증은 `POST /sessions/reauth`(새 기기 로그인·`/sessions/web`은 `reauth_at`을 세우지 않음). Kotlin `LarmuApi`는 지금 모든 401에서 `SessionAuth.reauthenticate`를 부르므로 401 `REAUTH_REQUIRED`·`REAUTH_STALE`은 세션 재인증 대상에서 빼야 한다(웹은 W5에서 뺐다). 삭제 승계자는 보인 사람(자동 포함)을 `successors`에 명시하고, 요청 직전에 멤버인지 다시 확인(웹 W5와 같게). 시안 `reauth.body*`의 “(시연)” 문구 정리 · **`del.webToo` 사실과 다름, 문구 수정 필요**(삭제 중 계정은 로그인 불가 `ACCOUNT_DELETION_PENDING`; 웹은 `web.delStatusHere` “진행 상태는 이 화면에서만…”을 씀, 오케스트레이터 결정 2026-10-23). 기기 한도는 `alarmDeviceLimit`(무료 3, 이미 넘는 계정은 n>한도이며 `dev.overBody`), 플랜 줄 `plan.freeLine`, 웹 행 보조 울림 끄기(`dev.ringer*`, `PUT /devices/{id}/ringer {enabled:false}` — shared/client 메서드 추가, 개정 8) · **볼륨 키(사용자 결정 2026-10-24)**: 설정 옵션 하나 “아무 동작 안 함 / 스누즈 / 해제”, 기본 아무 동작 안 함(주머니 속 오조작 방지). 울림 화면(AlarmActivity)이 그 값대로 동작하고, 잠금 해제 전에도 읽히도록 DE 저장소에 둔다 | L | A1, P9 |

**A1 상태(2026-10-23)** — **로컬 완료, Review(alt2) 조건부 승인 → 조건 처리 → 재확인 조건부 승인(R1) → 처리, 재확인 대기**. `:shared:ui` commonMain: `nav`(`Route`·`Navigator` 백 스택 — 탭 전환은 스택 비움, 뒤로 = 화면 pop → 함께/기록은 오늘로 → 오늘 루트는 시스템(홈), 프로세스 종료 뒤 복원 · `LarmuNavHost` — push/pop/tab 전환(시안 수치·motion.js 스프링 곡선), 예측형 뒤로는 같은 전환을 `SeekableTransitionState`로 진행률에 묶음(이전 화면 미리보기·X ±20·scale .9 → 확정 160ms .86·모서리 36·가장자리 화살표, 모션 줄이기는 반투명만), 항목별 SaveableState·owner(나가면 정리, 탭 루트 유지), 공유 요소 `sharedNavElement`·`sharedNavBounds`), `icons`(시안 아이콘 54개 경로), 골격 컴포넌트(`AppHead`·`SubBar`·`GlassIconButton`·`Avatar`·`FloatingTabBar`·`Fab`), `app`(`LarmuApp` — 시계 분 단위 하늘 단계 → 테마 → 앱 수준 SharedTransitionLayout → `LarmuRoot`, 탭 바·FAB는 비모달 `Overlay`(BAR 20, 내용까지 흐림 — P5 L5), 스낵바(탭 바 위), `OnlineGuard`(`requireOnline`), `ShellViewModel`(준비 상태 수, 엔진 포트만 보관), A2~A8 자리 화면).
포트 추가: `ConnectivityPort`·`AccountPort`. androidMain: `AndroidConnectivity`(검증된 기본 네트워크)·`AndroidLocaleFormat`·`AndroidHaptics`·`AndroidPermissions`(알림 런타임 요청, 나머지는 시스템 화면 → 돌아오면 응답). androidApp: `AndroidPlatformPorts`(엔진 = `EngineHost`·`RingingCapabilities`, 로그인 I1·파일 A8 전에는 '없음'), MainActivity가 `LarmuApp`을 띄움(앞으로 올 때 재조정 유지), M2 진단 화면은 debug `EngineDiagnosticsActivity`(“Larmu M2”)로.
리뷰 조건 처리(2026-10-23): **M-a** 항목별 owner `NavEntryOwner` — ViewModelStore·SavedStateRegistry·Lifecycle, 기본 factory `SavedStateViewModelFactory`와 CreationExtras(`SAVED_STATE_REGISTRY_OWNER`·`VIEW_MODEL_STORE_OWNER`)로 화면 ViewModel이 `createSavedStateHandle()`을 쓴다. 값은 항목의 SaveableState에 저장돼 프로세스 종료 뒤 복원되고, 항목이 스택을 떠나면 DESTROYED·ViewModel 정리·저장 값 삭제. Lifecycle: 맨 위 = 부모(Activity) 상태, 스택 아래·전환 중인 항목·보이지 않는 탭 루트 = CREATED(STARTED 미만), 나간 항목 = DESTROYED. **재확인 R1**: 설정 변경(회전·다크 모드·글꼴·언어·폴더블)으로 Activity가 DESTROYED가 돼도 항목 owner는 CREATED로 남아 새 Activity를 따른다 — 부모 DESTROYED는 CREATED로 읽고, DESTROYED는 스택에서 빠질 때(`retainOnly`)와 저장소 정리(`clearAll`)만 만든다. **L2** 같은 사유가 표시·대기 중이면 오프라인 스낵바를 다시 넣지 않음. **L5** 제스처 확정은 바로 pop하고 확정 애니메이션은 그 뒤에 마저 그린다 — 확정 애니메이션 중 뒤로도 각각 pop(두 번 눌러 두 화면). M-b·L1·L3·L4·L6·Navigation 3은 5.5로 이관.
검증: desktop 53개(+ 내비게이션 단위 6·호스트 6(저장 상태·ViewModel 정리·예측형 뒤로 미리보기/취소/확정·탭 루트 뒤로·빠른 연속 뒤로·공유 요소)·항목 owner 2(SavedStateHandle 생성·프로세스 종료 뒤 복원·제거 시 정리·Lifecycle, Activity 재생성 뒤 같은 owner가 RESUMED로)·골격 7(탭 바/FAB·머리 동작 이름·시계별 하늘·fontScale 2.0 ko/en·RTL·온라인 가드·같은 사유 중복 없음)), androidApp 62개(+ MainActivity 골격 실행·재생성 생존·`recreate()` 뒤 맨 위 화면 RESUMED, 준비 상태 대응), 나머지 AGENTS.md 목록. 기기 확인(남음): 예측형 뒤로 실제 제스처·3버튼 내비, 공유 요소 프레임, 시안 대비 스크린샷(에뮬레이터 API35·API30급), TalkBack 순서, **L4** push 화면에서 탭 루트로 예측형 뒤로할 때 미리보기 중에는 탭 바가 숨어 있다가 확정 뒤 나타남(`visible = top.route.isTab`) — 시안 동작과 비교.

**A2 상태(2026-10-24)** — **로컬 완료, Review(alt2) 조건부 승인 → 조건 처리(`5ed115e`), 재확인 대기**(리뷰 단위: ① 오늘 `8a27068`, ② 준비 상태·1분 시험 울림, ③ 첫 시작·저장 결과 — ②③은 같은 셸·포트 파일이라 한 커밋 `62c0f83`, RTL 시험 `fdd377e`). `:shared:ui` commonMain:
① `today`(히어로 = 이 기기의 가장 가까운 울림: 표시용 24시간 다이얼 `Dial24`(지금 점·목표·하루 안이면 호)·“다음 울림 · {day}”·남은 시간·이름·배지, 준비 상태 띠, 종류 필터, 알람 카드(큰 시각 `BigTime`·이름 · 요일·배지·켜기 스위치·누르면 편집), 빈 상태), `format`(남은 시간·12/24시간·말하는 시각·오늘/내일/어제·요일·날짜·시간대 이름), 포트 `AlarmsPort`(엔진이 원장에서 목록·다음 울림·스누즈·OS 예약 거절을 읽음, 화면은 정렬·표시만) · ② `readiness`(6항목 상태 정상/허용 필요/꺼짐/확인 필요/제한됨·이유·해결, 1분 시험 울림, 들렸나요), `PermissionPort.openFix`(콜백 없음, resume 때 다시 읽음 — A1 리뷰 L3, 화면이 없으면 앱 정보 → 설정, 그래도 없으면 안내) · ③ `start`(첫 시작, `AppSettingsPort.onboarded`), `result`(`Route.Result` + `Navigator.resetTo`).
androidApp: `EngineCore.alarmSummaries`·`setAlarmEnabled`(개인 켜기/끄기 = 새 schedule version, 끄면 현재 스누즈도 닫음, 지난 한 번 알람은 오늘/내일로)·`lastRingEnd`, `TestRings`(시험 울림 알람 ID와 답, 목록에서 제외), `AndroidAlarmsPort`·`AndroidAppSettings`(프로세스 하나), `RingingCapabilities.dndBlocksAlarms`·`states()`.
검증: desktop 80개(+ 형식 3·오늘 모델 2·오늘 화면 7·준비 상태 8·첫 시작/결과 6·내비게이션 1, 기존 셸 시험은 새 kicker로 갱신), androidApp 70개(+ 엔진 3: 요약·스위치·울림 끝, 알람 포트 1, 해결 화면·대체 경로·시험 선택 4, 준비 상태 매핑 갱신), `assembleDebug`, `strings.mjs --check`, `pnpm -C web test:gen`. shared·storage·client·server는 바꾸지 않아 그 시험은 돌리지 않음. desktop 스크린숏으로 시안 01·04와 구조 대조(커밋하지 않음).
넘기는 것: **A3** 첫 저장에서 `settings.setOnboarded()`, 저장 뒤 `navigator.resetTo(Route.Result(id, updated, first))`(스낵바 저장은 결과 화면 조건 밖일 때), 이름 칩은 편집기로 연다. **A4** 그룹 카드의 참여 스위치(지금은 상태만 표시). **A7** 시험 울림 기록은 `TestRings.result`(들림만 성공). **I1** 계정 이전에서 `TestRings` ID 제외, 그룹 이름(`AlarmGroupRef.name`, 지금 빈 값)·`AlarmSync.WAITING`(LOCAL_PENDING)·`devices` 수, 로그인 뒤 결과 화면의 기기별 적용 상태 줄. 기기 확인(남음): 시안 대비 스크린샷(에뮬레이터 API35·API30급), TalkBack 순서, 해결 버튼이 여는 실제 화면(삼성 DND·배터리·전체 화면 알림), 알림 권한 묻기 → 거부 → 설정 흐름, 1분 시험 울림 → 울림 화면 → 앱 복귀 → 들렸나요.
리뷰 조건 처리(2026-10-24, 실패 시험 먼저): **M1** OS가 예약을 거절한 회차(`NextRing.failed`)는 울림으로 말하지 않는다 — 히어로는 그 회차를 적용 실패 배지와 함께 두되(시안 applySummary 'failed': 숨기면 문제가 안 보임) 남은 시간·호 대신 “이 기기에 예약하지 못했어요 · 울리지 않을 수 있어요”, 켜기 토스트는 실패 문구, 결과 화면은 “저장했어요”·실패 안내·울림 준비 확인하기(다음 울림 줄 없음). **M2** `startTestRing`은 suspend로 엔진 결과(예약됨 {time} / OS 거절 / CE 잠김)를 돌려주고, 예약됐을 때만 “{time}에 울려요”. **L1** 시험 알람은 ID를 먼저 `TestRings`에 commit으로 표시한 뒤 그 ID로 만들고, 답(또는 닫힘)을 기록한 뒤 tombstone — 원장에 표시를 두는 것은 storage 동결이라 I1. **L5** 그룹 알람 스위치 거부(엔진)·그룹 카드 스위치 비활성(화면) 시험. **L2** 방해 금지 매핑(필터 × 기본 정책) Robolectric 시험. 검증: desktop 85개, androidApp 74개, `assembleDebug`.
리뷰 이관: **L2** 취침 모드·삼성 모드처럼 자기 정책을 가진 자동 규칙은 공개 API의 기본 정책과 다를 수 있음 → 기기 확인. **L3** 직접 알림을 끈 앱에서 프롬프트가 대화상자 없이 거부되고 rationale도 false면 알림 설정 화면으로 이어 보낸다 → 기기에서 동작 확인 뒤 구현(지금은 두 번째 해결부터 설정 화면). **L4** 이 기기 수신 스위치(`AlarmSummary.receiving`)를 `AlarmItem`에 넣어 “켜짐인데 울리지 않음”을 구분 → A3(편집기 기기 줄)/A8(기기 화면).

**A3 상태(2026-10-24)** — **완료·리뷰 승인 2026-10-24**(리뷰 단위: ① 개인 알람 편집기 `98f8b80`, ② 409 비교·오프라인 그룹 초안 결과 `058884c`). `:shared:ui` commonMain:
① `editor`(EditorScreen — ✕·저장 앱 바, 편집 다이얼 `EditDial`(손잡이 끌기 5분 단위·단계마다 틱 햅틱·튕기면 관성(최대 4시간, 5분에 멈춤, 모션 줄이기 없음)·화살표 ±5분·Page Up/Down ±1시간·TalkBack 하루 슬라이더(값 = 말하는 시각)), 시각 직접 입력(다이얼 아래 −/칸/+, 키보드 모드 큰 칸, 12시간이면 오전·오후, RTL에서도 시→분), 반복(지역 주 순서 요일 + 매일·평일·주말·한 번), 이름(40자), 시간대 시트(IANA 지역 ID, ID·현지 도시명 검색, 오프셋·서머타임 표시), 다음 울림 3개(이 기기 시각, 서머타임 틈·겹침 줄, 서머타임 안내, 시간대 환산), 소리+진동/소리/진동(소리만은 2026-10-24 사용자 결정으로 추가, README 결정/한계)·스누즈 5/10/15, 이 기기 줄(수신 스위치 반영 — A2 리뷰 L4), 삭제), `EditorViewModel`(초안·원본을 항목 SavedStateHandle에 보관 — 프로세스 종료 뒤 복원), 편집 중 하늘이 고른 시각의 단계를 따라감(`SkyPreview`), 공용 `LarmuTextField`·`SubBar` 시작 아이콘. 저장(로컬 우선 FR-015, `requireOnline` 없음): 첫 저장·준비 상태 위험·OS 거절이면 결과 화면(첫 저장은 `onboarded` 설정), 그 밖은 오늘 + “예약했어요 · {when}” + 실행 취소(저장 전 값 복원, 새 알람은 삭제). ✕·뒤로는 변경이 있으면 묻는다. 탭 바·FAB는 키보드가 보이면 숨김(A1 리뷰 L6). ② `conflict`(ConflictScreen — 공유 `DefinitionMerge` 3-way, 겹친 항목은 최신 유지/내 변경 선택(기본 최신), 한쪽만 바꾼 항목은 그 값과 누가, 반복에 시작일 포함, 기본 조합이 무효면 명시 선택 전 저장 막음, rev +1 계산), `result/DraftResultScreen`(오프라인 그룹 초안: 보내기 대기/보내지 못함 × 새 알람/변경, 확정 일정이 계속 울림, “예약했어요” 없음).
androidApp: `EngineCore.saveLocalAlarm`(제목·규칙은 공유 편집기 — 규칙이 바뀔 때만 새 schedule version, 울림 방식·스누즈, 그룹 거부)·`localAlarm`, `AlarmsPort.editable/savePersonal/delete`.
검증: desktop 109개(+ 편집기 모델 5·편집기 화면 12·충돌/초안 6·셸 1(L6)), androidApp 75개(+ 엔진 편집 저장 1, 알람 포트 편집·삭제), `assembleDebug`, `strings.mjs --check`. desktop 렌더링으로 시안 02(편집)·05(충돌)와 구조 대조.
넘기는 것: **A4** 그룹 알람 편집기의 내 설정(참여·범위·수신 동의)과 오늘 그룹 카드의 참여 스위치. **A6** 그룹 알람 만들기(종류 = 그룹: 로그인·관리자일 때, 그룹 고르기, 관리자 아님 잠금 안내, 편집기의 초안 안내·버리기, 충돌 화면 작성자 구슬). **I3** 저장 409 → 충돌 화면, 오프라인 그룹 저장 → 초안 결과 화면, 초안 outbox 재전송(공유 `DraftPolicy`). **I1** 계정 개인 알람 편집은 LOCAL_PENDING + outbox CAS(`AlarmSync.WAITING`). **A8** 이 기기 수신 스위치. **결정됨(2026-10-24)**: 시안의 소리 “소리만(진동 없이)”을 원장 v7·엔진 `SOUND_ONLY`로 더해 세 가지가 보인다(ringmode, 들리지 않을 때 진동 대신 — README 결정/한계). 기기 확인(남음): 다이얼 끌기·관성·틱 햅틱 손맛, IME 위 이름 칸과 시간대 검색, 시안 대비 스크린샷(에뮬레이터 API35·API30급), TalkBack 슬라이더 조작, **다이얼 위에서 시작한 스크롤**(리뷰 L3: 다이얼 전체가 터치 영역이고 누르는 즉시 시각이 바뀜 — 시안도 pointerdown 즉시 설정·`touch-action: none`. 문제가 되면 링 영역에서만, touch slop을 지난 뒤에만 반응).
리뷰 처리(2026-10-24, 승인): **L1** `saveLocalAlarm`의 정의·울림 방식·스누즈 저장을 한 트랜잭션으로. **L2**(오케스트레이터 결정) 시각·반복·시간대를 바꾸지 않은 저장은 저장된 규칙 그대로(`Draft.rule(now, saved)`, 미리보기도 같은 규칙) — 모델·ViewModel 테스트. **L3** 위 기기 확인. **L4** `ReadinessUiTest` 185초 → 38초: 실제 시간 대기가 아니라 큰 창에서 시트 애니메이션 프레임마다 그리는 비용이었다(가상 시계는 테스트당 약 2초) — 모션을 다루지 않는 테스트는 모션 줄이기로. **M-a**는 I3 착수 조건(I3 행).

**A4 상태(2026-10-24)** — **로컬 완료·리뷰 조건부 승인 → 반영 2026-10-24**(아래 리뷰 처리). 동의 모델은 [s1-verification](s1-verification.md) 10절(사실마다 출처 하나: 확정 = 서버 값, 미전송 철회 = 열린 CONSENT_REVOKE outbox 행, 오프라인 켜기 = 대기 grant + CAS). `:shared:ui` commonMain:
`platform/Participation.kt`(`ParticipationPort` — 그룹 알람 읽기·철회·참여 켜고 끄기·내 설정 저장, `ConsentState` 켜짐/확인 대기/철회 전송 대기/재동의 미반영/꺼짐, `ParticipationResult` 적용/연결 필요/실패), `editor/GroupEditorScreen`·`GroupEditorViewModel`(멤버 편집기: 일정 잠금 — 다이얼은 보기만, `edit.lockedB`+`edit.locked`, 요일·이름·시간대 비활성, 종류 = 그룹 고정 + `edit.groupRev`; 소리·스누즈; 그룹에서 나의 설정 — 참여 스위치와 `edit.optOutRevokes`, 범위(그룹 전체는 그 동의가 켜졌을 때만, `scope.needConsent`), 수신 동의 두 개와 상태 줄(`consent.provisional`·`casRejected`·`retry`·`revokeSync.queued`)·`consent.revokeRule`; 초안·원본은 항목 SavedStateHandle), `editor/ConsentSheet`(2단계: 위험 3개 확인 또는 모두 확인 → 최종 요약 4줄 → 허용하기는 초안에만, 저장해야 적용), 오늘 그룹 카드 참여 스위치(A2 이관 — 끄기 즉시·실행 취소, 그룹이 끈 알람은 비활성)와 `badge.consentRejected`, 결과 화면 안내(`consent.casRejected`·`consent.provisional`), 셸의 재동의 거절 스낵바(**결과 화면과 한쪽만**, 이관 2). 끄기(철회)는 스위치에서 바로 — 저장과 무관, 편집을 버려도 남는다.
androidApp: `EngineCore.groupAlarm/revokeConsent/optOut/cancelOptOut/saveGroupSettings`(철회 = `revokeConsentLocally` 즉시 차단 + outbox 한 트랜잭션, 확인 대기 grant도 철회로 — 이미 보냈을 수 있어서; 참여 끄기 = 이 기기 울림·스누즈 닫기(수신 스위치와 같은 tombstone)·미시작 회차 해제 + 두 동의 철회, 대기 표시 `LocalOptOuts`; 켜기 = `grantConsentLocally`(확인 대기), 명시 저장이 `unmet` 지움), `AlarmSummary.consentRejected/consentProvisional`, `AndroidParticipationPort`(참여 켜기·범위·스누즈 간격은 서버 `PUT participation` → I3 전에는 `NeedsConnection`, 저장은 전부 적용 아니면 없음).
검증: desktop 119개(+ 그룹 편집기·동의 시트·오늘 스위치·거절 안내 8, A2의 그룹 스위치 테스트는 참여 스위치로 바꿈), androidApp 82개(+ 엔진 4, 포트 Robolectric 3), `assembleDebug`, `strings.mjs --check`(새 키 없음). A1 리뷰 L6: 그룹 편집기도 탭 루트 밖이라 탭 바·FAB 없음(A3과 같음).
넘기는 것: **I3** 대기 참여 끄기 전송(`PUT participation` optedIn=false·`baseRevision`, D6 CAS 충돌 처리는 I3에서) 뒤 `LocalOptOuts`에서 지우기, 보내기 전에만 다시 켜기로 취소, 대기 grant CAS(철회 outbox 뒤) → 거절 `rejectConsentGrant`면 카드 배지·스낵바가 따라옴, 온라인이면 참여 켜기·범위·스누즈 간격 서버 쓰기. **A6** 관리자 일정 편집(잠금 해제), **I1** 그룹 이름(지금 “—”). **ringmode 병합에서 완료(2026-10-24)**: `AndroidParticipationPort`의 울림 방식 이분 매핑을 `RingStyle.mode()`·`RingingMode.style()` 전수 매핑으로 바꾸고 그룹 편집기 세 모드 왕복 테스트(`theRingingChoiceRoundTripsEveryMode`)를 더했다(그룹 편집기는 공용 `SoundSection`이라 세 선택지·음량 0 안내도 같다, 리뷰 L3). 참여 끄기 대기 표시의 원장 이전은 I3 착수 조건(리뷰 M2). 기기 확인(남음): 시트·편집기 시안 대비 스크린샷, TalkBack 순서(위험 확인 체크박스·요약 줄).
리뷰 처리(2026-10-24, 조건부 승인): **M1** 참여 끄기는 표시(prefs) → DE → 원장 순이라 그 사이에 프로세스가 죽으면 동의 철회가 만들어지지 않았다 — `EngineCore.finishOptOut`이 전체 재조정과 그룹 알람 읽기마다 표시가 있는데 동의가 켜져 있거나 확인 대기, 또는 울림·스누즈가 열려 있으면 남은 일을 마저 한다(멱등), “표시 뒤 크래시”·“읽기에서 마무리” 테스트. **M2** 원장 participation outbox 이전은 I3 착수 조건(I3 행). **L1** 재시작(엔진 테스트 + 실제 `PrefsOptOuts` Robolectric)·Direct Boot 재조정 테스트. **L2** 참여 끄기와 함께 바꾼 범위·간격을 버리면 스낵바 `app.toast.unjoinedOnly`·`unjoinedRevokedOnly`. **L3** 울림 방식 이분 매핑은 ringmode 병합에서 전수 매핑으로 바뀌었다(위). **L4** 로그아웃 경고의 미전송 참여 끄기 수는 I1 행.

**A5 상태(2026-10-24)** — **로컬 완료·리뷰 대기**(리뷰 단위: ① 외부 진입 경로 O9 `ab6842f`, ② 이 기기만 해제 `07f078d`, ③ 울림 화면·오디오 포커스). 착수 조건 처리: **O9**(5.5) — MainActivity `singleTop`·`onNewIntent`, intent `larmu://app/<route>` → `AppEntry`(한 번만 적용, 적용한 id는 저장 상태), 복원한 스택 위에 `Navigator.enter`(열린 화면은 닫지 않음 — 탭 루트만 보이면 탭 전환, 화면이 열려 있으면 그대로 두고 탭은 그 아래로(A5 리뷰 M1), 같은 화면이 맨 위면 다시 넣지 않음), 밖에서 열 수 있는 곳은 탭·설정·편집기, 읽을 수 없는 링크는 오늘 + `app.entry.unknown`; 재생성·프로세스 종료 복원 때 기존 intent를 다시 적용하지 않음. 시험 울림을 잠금 해제 상태에서 울림 화면으로 끝내면 앱 오늘이 열려 들렸나요를 묻는다. **로컬 해제** — 공유 `MemberEvent.DismissedHere`·`Mark.DismissedHere`(울림·스누즈 중에만, 보내지 않음, 이 기기의 끝 상태 — 뒤에 온 본인 기기 SELF·그룹 스누즈로 다시 울리지 않음, `dismissSource`는 그대로), fixture 3개·판정 러너, storage v8(`7.sqm`, `execution_mark`에 `DISMISSED_HERE`, 행 보존), DE 저널 `DISMISSED_HERE`, `EngineCore.dismissHere`(CE·잠금 해제 전 모두). **Direct Boot 공용 문자열** — 울림 화면이 `:shared:ui` 문자열을 쓰고, 첫 표시 때 `ALARM_UI_STRINGS`(sharedStrings·unlocked)를 남겨 `m2_probe.direct_boot`가 잠금 해제 전 확인(D11). **오디오 포커스** — 울림 화면 `onResume`에 `AlarmRingingService.screenVisible()`: 포커스 없이 재생 중이면 다시 요청(`AudioPolicy.askAgainWhenVisible`, 통화 중·재생 전 제외, 한 번).
`:shared:ui` `ring/RingScreen`(시안 `ring`·`ring-multi`: 울리는 중·개인/그룹/시험·오프라인 배지, 궤도 링 — 10분 자동 종료까지 해가 한 바퀴, 후광은 모션 줄이기면 없음, 시·분 세로 쌓기(RTL도 시→분), 이름·요일·스누즈 n/3회, 같이 울리는 알람 목록, 그룹 범위·오프라인·제한 모드 안내, 유리 스누즈(남은 횟수 점, 다 쓰면 비활성)·크림 해제(범위 표기, 시험은 이 기기만), 모두 해제(이 기기만 · n개)·이 기기만 해제, 자동 종료 카운트다운, 잠금 화면은 일반 이름만), `ring/RingFeedback`(버튼별 안내 문구). androidApp: `AlarmActivity`가 공유 화면을 이 시각의 하늘 아래 띄움(`RingingScreenPorts` — 잠금 해제 전에도 되는 포트만, 앱 포트를 건드리면 오류), 잠금 상태 1초마다 다시 읽기(해제하면 이름·요일이 나타남), 회차 세부(`EngineCore.ringDetails`), 뒤로 = `ring.backBlocked` 한 줄, 마지막 울림을 끝내면 시스템 토스트(시안 문구). 옛 울림 화면 Android 문자열 5개 삭제. 기기 회귀 스크립트: `m2_probe.tap_text`가 content-desc도 보고, 스누즈 문구 형식·`landscape_two_rings` 판정을 새 화면에 맞춤.
검증: shared(fixture 포함) 84, storage 43, server 172, androidApp 106(+ 진입 5·로컬 해제 2·참여 끄기 재시작 등 A4 리뷰분·포커스 1·울림 화면 1·`opensAppAfter` 1), desktop 132(+ 진입 2·내비 1·울림 화면 7), `assembleDebug`·`assembleDebugAndroidTest`, `strings.mjs --check`. Robolectric 주의: Compose Activity를 파괴한 테스트는 끝에 메인 루퍼를 한 번 비운다(남은 프레임 예약이 다음 테스트의 Compose를 멈춤).
**A5 리뷰(Gemini, 조건부 승인 2026-10-24) 반영**: **M1** 외부 진입이 열린 편집기·초안을 지우던 것 — `Navigator.enter`는 열린 화면을 닫지 않고(다른 탭은 그 아래로, `EntryOutcome.UNDER_OPEN_SCREENS` + `app.entry.underOpen`), 읽을 수 없는 링크는 열린 화면이 있으면 그대로 + `app.entry.unknownKept`(오늘을 열었다고 하지 않음). 다른 앱의 명시적 intent(MainActivity exported) Robolectric 시험 포함. **L1** 잠금 중 스누즈 TalkBack 레이블의 빈 범위(`, ,`) → `ring.snoozeA11yLocked`. **L2** 동시 울림에서 하나만 처리하면 `ring.nextStill`(잠금 중엔 일반 이름)을 보이고, 닫을 때의 토스트·시험 뒤 앱 열기는 마지막 울림을 끝낸 동작만 기록(`RingSession`). **L3** `lastRingEnd`가 이 기기만 해제의 시각을 조회 시각 대신 `Mark.DismissedHere` 시각으로. 각 항목은 수정 전 코드에서 실패 확인(M1 desktop·Robolectric, L1, L3; L2는 새 `RingSession`·`ringFeedback(next)` 단위 시험). 검증: desktop 135, androidApp 109, shared·storage·client·server·`assembleDebug`·`strings.mjs --check`·`check-tokens` 통과.
넘기는 것: **I3** 이 기기만 해제는 보내지 않는다(서버 상태 불변, 웹 탭은 계속 울림 — web-ringing-plan 2.3). **A7** 기록 화면의 ‘이 기기만 해제’(기기 기록). **A8** 볼륨 키 설정(사용자 결정 2026-10-24, A8 행 — 아무 동작 안 함 / 스누즈 / 해제, 기본 아무 동작 안 함, DE 저장소; 지금 울림 화면에서 볼륨 키는 시스템 동작). 시안과 다른 점 4개(제한 모드 안내·늦게 울림 문구 생략·토스트·그룹 이름)는 오케스트레이터 승인. 기기 확인(남음): 시안 대비 스크린샷(울림·동시 울림·잠금·큰 글꼴), TalkBack 순서(제목 → 버튼), D11 `direct_boot`(공용 문자열·이 기기만 해제 병합), `landscape_two_rings`(새 판정), Android 15+ 실기기에서 `AUDIO_FOCUS_REGAINED`.

**A6 상태(2026-10-25)** — **로컬 완료·반려 반영 `07fce76`, 재리뷰 대기**(리뷰 단위 ① 구슬 색 계약 `6645769`, ② 함께·그룹·초대 `db4f3f6`, ③ 그룹 일정 편집·초안 안내 `42bc725`, ④ 계정 시작·정책 버전·지금 회차 응답 `dfe667b`). `:shared:ui` `platform/Groups.kt`(`GroupsPort`·`GroupSummary`·`GroupView`·`InviteRules`, D1–D3), `together/`: 함께(로그인 전 안내 / 그룹 카드 — 구슬·이름·멤버·내 역할·다음 울림·참여 n/m·공개 배지, 머리 `tg.kicker`), 그룹(새 소유자 안내 D1·그룹 알람과 내 참여 스위치·멤버·공개 토글(켜기는 설명 시트·온라인, 끄기는 즉시)·규칙·나가기 — 소유자는 자동 승계 대상 이름/넘기고 나가기/보관, 대상이 그사이 사라지면 다시 고름), 멤버와 역할(소유자만 역할 시트, 소유자 지정은 바로 넘김 D1), 그룹 만들기(이름 30·구슬 6색·계정 표시 이름 D3·시작 규칙·10개 한도), 초대 링크 시트(7일 + 1회, 사용 횟수 남은 자리까지·공유·복사·회수), 초대(로그인 전 안내 / 미리보기 — 초대한 사람·멤버·남은 날·공유되는 것·표시 이름 → 가입 → 참여할 알람 고르기, 거절, 거부 사유 4종·한도·오프라인), 링크 붙여넣기 시트. 경로 `Group`·`Members`·`GroupNew`·`Invite(ref)`, `Navigator.replace`. **O9 초대 링크**: MainActivity App Links 필터(`https://larmu.app/invite`, `autoVerify`), `AppEntries.read` → `InviteTokens` 참조 → `Route.Invite`, intent에서 토큰 제거. Android `SignedOutGroups`(I1 전). 검증: desktop 146(+ 함께 11), androidApp 110(+ 초대 링크 진입 1), `assembleDebug`, `strings.mjs --check`, `check-tokens`.
③ `platform/GroupSchedule.kt`(`GroupSchedulePort` — 저장: 서버 Saved / 오프라인 Drafted / Forbidden, 보관 초안 읽기·버리기; Android `SignedOutSchedules`), 편집기 “누구와 울릴까요”(새 알람만, 로그인·관리자인 그룹이 있을 때 그룹, 그 그룹 칩(구슬), 안 되는 이유 `edit.groupNeedLogin`·`edit.groupNoAdmin`, `edit.groupHint`, 그룹이면 소리·기기 칸 없음), 그룹 알람 편집기의 관리자 일정 편집(다이얼·요일·이름·시간대, 역할은 서버 그룹 목록, 보관된 그룹 제외)·초안 안내(편집 중 / 거절 + 초안 버리기, 오프라인 관리자 `draft.offline`)·보관 초안에서 시작·재전송은 처음 base, `Route.DraftResult`(오프라인 저장 → 보내기 대기 결과), 충돌 머리글 작성자 구슬. 검증: desktop 153(+ 그룹 일정 7), androidApp 110, `assembleDebug`, `strings.mjs --check`, `pnpm -C web test:gen`.
④ `together/AccountSheets`(16+ 자기 확인 → `AccountPort.signIn` → 로그인 전 알람 이전 선택 / 16세 미만은 이 기기에서 계속, 첫 시작·함께·편집기·초대에서 열림, 로그인 뒤 `then`대로 오늘·함께·그 자리), 공유 `protocol.PolicyVersions`(웹 `policy.ts`와 같은 값 — `PolicyVersionsTest`), `GroupsPort.occurrences` + 그룹 ‘지금 회차 응답’ 카드(D4: 내 행·공개한 멤버만, 나머지는 수, 내 비공개 행은 나만 보여요, `publicUpdatedAt`). 검증: shared(+ 정책 버전 1)·storage·client·server·`test:contract`, desktop 158(+ 계정 4·지금 1, 첫 시작 1 갱신), androidApp 110, `assembleDebug`, `strings.mjs --check`, `test:gen`.
**A6 리뷰(Gemini, 반려 2026-10-25) 반영**: **High-1** 오프라인 동시 저장 — 내 설정을 먼저 저장하고, 서버가 필요한데 연결이 없으면 일정 초안도 보관하지 않음(`Outcome.NothingSaved`, 전부 또는 아무것도), 초안을 보관하면 `kept`(base 포함)를 바로 갱신. **High-2** 그룹·멤버 화면은 resume 때 다시 읽기, 역할·공개 쓰기 거절(`GroupResult.Failed`)과 422 `SuccessorGone`은 다시 읽기(승계는 다시 읽은 뒤 다시 고름). **M3** 복원된 Activity의 시작 intent에서도 초대 링크 제거, 초대 화면이 스택에서 빠지면(뒤로·✕) 토큰 해제(NavHost). **M4** 새 소유자 안내: 사유별 본문(웹과 같은 공통 키), 확인한 변경은 이 기기에 저장(`AppSettingsPort.ownerNoticeSeen`). **L5** 보관된 그룹은 초대·역할 변경 없음(`canEditSchedule`에 `!archived`). **L6** 참여하지 않은 관리자의 일정 저장 스낵바 `app.savedJoinOff`. 각 항목은 수정 전 코드에서 실패 확인(desktop 9개 + Robolectric 1개). 검증: desktop 167, androidApp 111, `assembleDebug`, `strings.mjs --check`, `test:gen`.
I1로 넘김: `AccountPort.signIn`(Credential Manager → Firebase → `POST /account/enroll`에 `PolicyVersions`·16+ 확인, 세션)·`moveToAccount`(로컬 알람 이전), Android `GroupsPort`·`GroupSchedulePort`의 `:shared:client` 연결. I3로 넘김: 초안 전송·409 비교 연결, 새 그룹 알람 초안의 목록 항목. 배포 몫: `assetlinks.json`. A6 기기 확인(남음): App Links 검증(배포 뒤), 공유 시트·복사, 구슬·카드 시안 대비 스크린샷, TalkBack(카드 한 문장, 역할 시트 라디오, 이전 체크 행). 배포 몫: `https://larmu.app/.well-known/assetlinks.json`(App Links 검증).
**A7 상태(2026-10-25)** — **로컬 완료·리뷰 대기**. `:shared:ui` `platform/History.kt`(`HistoryPort` — 최근 7일, `HistoryEntry`(키·시각·알람·종류 해제/스누즈/자동 종료/결과 미확인/그룹 명령/시험·출처 이 기기/계정·범위·이 기기만·스누즈 n회째·분·그룹 전송 상태·적용된 명령과 보낸 사람·시험 답), `mergeHistory` — 같은 키는 한 줄(이 기기 것을 남김)), `history/DeviceHistory`(공유 `MemberOccurrence`에서: journal의 내 해제·스누즈(순서대로 n회째, 다시 울릴 때까지 분, 그룹 범위면 전송 상태), `Mark.DismissedHere` → 이 기기만 해제, 울린 뒤의 `Mark.Miss` → 자동 종료(울리지 못한 회차는 응답이 아니라 줄 없음), 적용된 그룹 명령(보낸 사람은 이 기기가 모름 → 비공개 문구)), `history/HistoryScreen`(필터 전체·해제·스누즈·자동 종료(결과 미확인 포함)·그룹 명령·시험, 날짜별 목록 최신순, 줄마다 출처 아이콘 이름, 빈 상태, 그룹 명령 안내, 앞으로 올 때마다 다시 읽기). androidApp `AndroidHistoryPort`(엔진 스레드에서 `EngineCore.history(since)` — 정의가 있는 모든 알람(삭제된 것 포함)의 최근 회차 member 상태 — 와 `TestRings.answers`; 시험 알람의 자체 해제는 줄로 두지 않고 답만 “시험 울림”), `TestRings.record`에 답한 시각 저장. 그룹 상세의 허용 응답만(D4)은 A6 ‘지금 회차 응답’. 검증: desktop 171(+ 기록 4), androidApp 113(+ 엔진 기록 1·시험 답 1), `assembleDebug`, `strings.mjs --check`.
넘기는 것: **I1–I3** 계정 기록(`GET /history` → `HistoryEntry`(출처 계정, 키 = 행동 ID), 결과 미확인 줄, 그룹 명령 보낸 사람 이름은 공개 중일 때만 — `mergeHistory`로 합침). 기기 확인(남음): 시안 대비 스크린샷, TalkBack 줄 읽기(합쳐진 한 줄 + 출처).

**A8 상태(2026-10-25)** — **로컬 완료·리뷰 대기**(리뷰 단위 ① 클라이언트 `f1af619`, ② 설정·기기·내 데이터 — 이 커밋). ① `LarmuApi.setRinger`(`PUT /devices/{id}/ringer`), 401 `REAUTH_REQUIRED`·`REAUTH_STALE`은 세션 재인증 없이 그대로(W5 비고). ② `:shared:ui` `platform/Settings.kt`(`AppPrefs` — 언어·12/24·주 시작·테마·기본 시간대·볼륨 키, `AppSettingsPort.prefs`), `platform/Devices.kt`(`DevicesPort` — 서버 한도·초과·수신 스위치·브라우저 보조 울림), `platform/Rights.kt`(`RightsPort` 내보내기·재인증·삭제, `PendingPort` 보내지 못한 철회·로그아웃 경고, `AccountPort.signOut`), 셸이 12/24·주 시작·테마를 앱 전체에 씌움, `settings/`(SettingsScreen — 계정·언어와 표시(언어·주 시작 시트, 12/24·테마 세그먼트, 기본 시간대 시트)·기기와 울림(기기 n/한도, 준비 상태, 볼륨 키)·그룹 응답 공개(설명 시트)·원격 해제·스누즈 받기 목록·보내지 못한 끄기(오프라인/거절/재시도 구분)·내 데이터·운영자·로그아웃(대기 경고)·버전; DevicesScreen; DataScreen(이 기기·계정 요약, 내보내기 상태와 재인증 시트, 이 기기 데이터 삭제); DeleteAccountScreen(소유 그룹 승계자, 재인증, 직전 재확인, 4단계 진행)·`LocalExport`(이 기기 JSON)). 경로 `Devices`·`Data`·`DeleteAccount`. androidApp `AndroidPrefs`(DE 저장소)·`AppLanguage`(13+ `LocaleManager`, 그 아래 컨텍스트 씌우기·다시 만들기)·`locales_config.xml`, AlarmActivity 볼륨 키·언어·테마, MainActivity SAF 저장(`CreateDocument`), `SignedOutDevices`(이 설치), `AndroidRightsPort`(이 기기 요약·내보내기·삭제 — `EngineCore.deleteLocalData`), `AndroidPendingPort`(`EngineCore.revocationErrors`·`logoutWarning`), `AlarmItem.remoteAllowed`. 시안 키 `del.webToo`·`reauth.body*` 문구 수정(스냅숏 포함). 검증: shared:client 23(+ 2), desktop 179(+ 설정 7·내보내기 1, 글꼴 2배 검사는 설정 화면 전체 높이로), androidApp 116(+ 설정 저장·볼륨 키 2·이 기기 데이터 삭제 1), `assembleDebug`, `strings.mjs --check`, `check-tokens`, `test:gen`, `pnpm -C web test`.
**A7·A8 리뷰(Gemini, 조건부 승인 2026-10-25) 반영**: **M1** `mergeHistory`가 같은 키의 계정 줄에서 보낸 사람(서버 값 그대로, G13)·받은 뒤의 전송 상태·기기 이름을 채움. **M2** 볼륨 키 연타는 한 번(같은 울림 다시 안 함, 동작 뒤 1초 조용), `onKeyUp`도 소비. **L3** Android 13+ 시스템 앱별 언어를 MainActivity가 다시 읽음(`AndroidPrefs.syncLanguage`). 확인 요청: 이 기기 데이터 삭제는 설정·첫 시작 표시를 남김(의도, README). 각 항목은 수정 전 실패 확인(desktop 1, Robolectric 2).
넘기는 것: **I1** 로그인 뒤 `DevicesPort`(`devices`·`updateDevice`·`setRinger`), `RightsPort`의 서버 부분(재인증 `POST /sessions/reauth`, `/account/export`·`/account/deletion`·`/account/data`), `AccountPort.signOut`(철회 먼저, `purgeNamespace`), 로그인 전 알람 이전 뒤의 이 기기 데이터 범위. 기기 확인(남음): 앱별 언어(Android 13+ 시스템 설정과 맞물림, Android 11 A40의 다시 만들기), 볼륨 키(잠금 화면·첫 잠금 해제 전), SAF 저장, 시안 대비 스크린샷, TalkBack(세그먼트·스위치 이름).

**I1 상태(2026-10-25)** — **로컬 범위 완료**(로컬 개발 서버·MockEngine 범위, 운영 서버·실기기 시험은 배포 결정·지시 뒤). ① 로그인: androidApp `net/`(`AndroidNetwork` — 프로세스 하나의 `LarmuApi`(OkHttp, O6)·`SessionStore`·`AccountService`; `IdTokens` — `GoogleIdTokens`(Credential Manager `GetGoogleIdOption` → Identity Toolkit `accounts:signInWithIdp`로 Firebase ID 토큰, SDK 없음)·`DevIdTokens`(디버그 `-PlarmuDevAuth`); `AccountService` — `POST /devices` → `ENROLLMENT_REQUIRED`면 enroll(정책 버전·이름·형식) → 다시 등록, 한도면 받지 않는 채, `SessionAuth`(화면 없는 갱신, 동시 401 하나로), 로그아웃(세션 철회 시도·지움); `AndroidAccountPort`), 빌드 설정(BuildConfig `API_BASE_URL`·`ALLOW_CLEARTEXT`·`DEV_AUTH`·google-services.json의 웹 클라이언트 ID·API 키, 디버그 평문 허용), 의존성(ktor-client-okhttp, androidx.credentials 1.6.0 + play-services-auth, googleid 1.2.1). 검증: androidApp 125(+ 로그인 7), `assembleDebug`(APK 경계 검사).
② 서버 포트: `AndroidGroupsPort`(목록·그룹·만들기·초대 만들기/목록/회수/미리보기/수락·역할·승계 미리보기·나가기/보관·공개·지금 회차 응답, D3 이름 먼저, 거절 코드 → 화면 결과), `AndroidGroupSchedulePort`(온라인 `POST`·`PATCH /alarms`, 403 → 권한 없음), `AndroidDevicesPort`(`GET /devices` 정렬·서버 한도, 수신 `PATCH`, 422 → 한도, 웹 행 `PUT ringer`), `AndroidRightsPort` 서버 부분(재인증 D8 `POST /sessions/reauth`, 내보내기 작업 확인·SAF 저장·다시 받기, 삭제 요청 승계 대상·세션 지움, `REAUTH_*` → 재인증 시트), `AndroidPlatformPorts`의 로그인 전 고정 포트 제거. ③ 로컬: 로그아웃 경고에 보내지 않은 참여 끄기(A4 L4), 답이 기록된 시험 알람을 화면 시작 때 지움(A2 재확인 L-b). 검증: androidApp 136(+ 서버 포트 9, 로그아웃 경고 1, 시험 알람 정리 1), `assembleDebug`.
③ 리뷰 반려 반영(2026-10-25, 실패 시험 먼저): High-1 갱신은 거절된 계정만(다른 신원 토큰은 묻지 않음, 다른 계정 세션은 철회·저장 안 함), High-2 세션 저장 → 프로필(시험 서버가 모든 인증 경로의 토큰 검사), High-3 갱신이 이 기기 수신을 그대로(원장 값, 모르면 갱신 안 함 — 서버의 “수신 그대로” 재등록은 없음, README 보고), M-4 공개 끄기·기기 수신 끄기를 바로 적용·계정 namespace 철회 outbox(`AccountLedger`, `OutboxSender` 계정당 하나, 대기 직후·연결 복구·앱 복귀·로그인 뒤 전송), M-5 로그아웃(대기 끄기 먼저 → 세션 철회 → namespace·세션 정리)·계정 삭제 접수 뒤 같은 정리·포트 캐시를 계정별로, M-6 일정 권한 없음 404·422 매핑, 계정 데이터 요약을 재인증 뒤 다시 읽기, 저장 창 닫기는 다시 받기, 무료 플랜은 서버 한도로, L-7 dev 토큰 debug 전용(릴리스 dex 검사), fragment 1.5.7(`lintVitalRelease`). 검증: androidApp 146(+ 세션 4·끄기 대기 2·포트 4), storage 51, desktop 184(+ 내 데이터 2), `assembleDebug`, `assembleRelease`(`lintVitalRelease`·`checkReleaseApkBoundary`), `strings.mjs --check`, `check-tokens`, `test:gen`.
④ 재리뷰 승인 뒤(2026-10-25): s1d4(`be59e94`)에 맞춰 갱신의 `POST /devices`는 `alarmEnabled` 생략(이 기기가 끄기를 들고 있을 때만 false) — **s1d4 서버가 운영에 배포된 뒤에만 출시 가능**(운영 `8b55630`), Low 1 공개 revision은 원장 하나, Low 2 로그아웃은 `resume()`(backoff 중인 철회도). 시험 격리: `EngineHost`·`AndroidNetwork`가 자기 Application에 묶임(앞 시험의 남은 작업이 다음 시험의 DB를 잡던 순서 의존 실패).
남은 I1: 운영 서버에서 200·세션 확인(배포 결정 뒤, 실기기 시험은 지시 뒤). I3로 넘김: 계정 기록(`GET /history/me`에 적용 명령의 효과 ID가 없어 기기 줄과 합칠 수 없음 — README), 오프라인 공개 끄기·수신 끄기·그룹 일정 초안(원장 outbox·계정 namespace), 계정 A→B 격리(엔진 네임스페이스), 로그인 전 알람 이전과 거기서 `TestRings` 빼기, 알람 목록의 그룹 이름(그룹 알람이 원장에 들어온 뒤).

**I2 상태(2026-10-25)** — **로컬 범위 완료**(MockEngine·Robolectric, 운영 전송 1건 확인은 배포·실기기 지시 뒤). androidApp `net/Push.kt`(`PushChannel`·`FirebasePushChannel` — FID 등록(firebase-messaging 26.0.1, 25.1+ `register()`·`onRegistered`), 로그인한 동안만(자동 초기화 끔); `PushRegistration` — FID를 기기 행 `pushToken`에 계정·기기·FID마다 한 번; `MembershipEpochs` — 그룹 목록의 멤버십 epoch; `LarmuMessagingService`), `net/PushReceiver.kt`(`PushReceiver` — FCM 데이터 → 공유 검증·reducer(엔진) → ACK outbox, 원격 로그아웃 → 계정 끝, 힌트·동기화 몫 상태 → 증분; `SyncFetcher` — `GET /sync` cursor 페이지, 동기화 몫 이벤트 앞에서 멈춤, cursor 없음·410 → 스냅숏 필요(I3)), `sync/ServerContract.kt`의 어댑터가 FCM·REST 이벤트를 같은 경로로. 빌드: google-services.json에서 Firebase 리소스(플러그인 없이). m3 “FID 재검토” 결론: 클라이언트는 FID, 서버 `setFid` 전환은 서버 몫. 검증: androidApp 151(+ FCM 수신·증분·FID 5, 그룹 epoch 1), `assembleDebug`, `assembleRelease`(`lintVitalRelease`·`checkReleaseApkBoundary`). 남은 I2: 운영에서 실제 전송 1건 이상 확인(배포·실기기 지시 뒤), HIGH 정지 지연 측정(D10).

**I3 상태(2026-10-25)** — **진행 중**(리뷰 단위로 나눠 보고). ① 착수 조건 A3 M-a(`a8705b7`): 409 비교는 공유 필드마다 한 줄(시각·반복(요일+종료일)·시작일·이름·시간대·켜짐, 웹 W2와 같음), 기본 조합이 무효면 다른 줄마다 기본 쪽에 놓인 선택지 — 시작일이 요일 충돌에 끌려가지 않고, 켜짐도 고른다. ② 착수 조건 A4 M2: 참여 끄기를 원장 `OPT_OUT` outbox 행으로(storage v9 `8.sqm`, 같은 트랜잭션에서 동의 철회·시작 회차 닫기), 같은 알람의 미전송 동의 철회 뒤에 보내고(철회가 서버 참여 revision을 올림), 동의만 끈 변경 하나면 base를 옮김(새 멱등 키), 그 밖의 서버 변경은 D6대로 끄기를 버림, 로그아웃해도 남음, 이전 prefs 표시는 한 번 옮기고 지움. 검증: storage 51(+ opt-out 7, 마이그레이션 v8→v9 1), client 23, androidApp 138, desktop 182, `assembleDebug`.

### 1.3 M5 웹 묶음(W) — Web Agent

공통 완료 조건: ko/en, 키보드 탐색·aria 역할(README 접근성), 모든 쓰기 온라인 전용 가드, **GROUP 해제/스누즈 UI·요청 0과 `/sync/acks` 호출 0**(정적 검사: `/occurrences/` POST는 `requestedScope=SELF_DEVICES`만, 개정 7), 1280px·**768px 이하**(내비→상/하단, 표→카드, 캘린더→일별, 피크→전체 화면 시트).

| ID | 묶음 | 화면 | 핵심 | 규모 | 의존 |
|---|---|---|---|---|---|
| W1 | 로그인·세션 — **로컬 완료·Review(alt2) 반려 → 반영, 재리뷰 대기 2026-10-23**(아래 상태) | 16+ 확인 → Firebase JS Google 로그인 → `POST /sessions/web`, CSRF 획득·재시도, 401 재인증 | 쿠키 HttpOnly/SameSite=Strict는 서버 책임, 웹은 토큰 저장 0 | M | P6, P9 |
| W2 | 일정 — **로컬 완료·Review(alt2) 반려 → 반영, 재리뷰 대기 2026-10-23**(아래 상태) | web(표)·web-cal(주간 캘린더)·web-peek | 서버 projection(`/today`·`/alarms/{id}/plan`, locale·displayZoneId 전달)만 표시, 웹은 회차 계산 0, 피크 `?peek=id`, `baseRevision` CAS → 409 비교 대화상자(앱과 같은 규칙), 피크에 알람별 “이 브라우저에서 울리기” 행(브라우저 로컬, 개정 7) · **P6 이관(2026-10-23)**: 피크 닫기 history — 지금은 X·Esc로 닫으면 `?peek` 삭제를 push해 Back이 피크를 다시 연다. 같은 앱 안에서 연 피크는 `history.back()`, 링크로 들어온 피크는 replace 등으로 정한다 | L | W1 |
| W3 | 그룹 — **완료(리뷰 승인) 2026-10-23**(아래 W3·W4 상태) | web-groups(현황)·web-members(멤버와 권한·역할 메뉴·소유권 넘기기 확인 대화상자(즉시))·그룹 알람 탭·초대 | 업데이트 시각 = 공개 응답 최댓값, 비공개 멤버 비노출(서버가 행을 주지 않음 D4), 응답 공개 켜기 설명 대화상자, 새 소유자 안내 | M~L | W1 |
| W4 | 참여·동의 — **완료(리뷰 승인) 2026-10-23**(아래 W3·W4 상태) | 알람별 참여, 범위·수신 동의는 **읽기 전용 + 철회(끄기)만**(D9), 켜기는 “앱에서 켜세요” 안내 | 철회는 `consents/revoke`·앱과 같은 문구(서버 확정 후 표시), 오프라인이면 차단. 웹에 2단계 동의 화면 없음 | S~M | W2 |
| W5 | 기기·계정·데이터 — **로컬 완료·리뷰 대기 2026-10-23**(아래 W5 상태) | web-devices, 계정·데이터(export 재인증→진행→JSON, 삭제: 소유 그룹 승계자 선택 → 재인증 → 4단계), 문의·운영자 | 기기 수신 끄기, 15분 링크 만료·10분 뒤 다시 받기 재인증 처리, 웹 행 “보조 알람 · 탭이 열려 있을 때만”(5대·적용 상태 제외). 웹 임시 키(`web.dev.ringer*`·`web.ring.limitRow/limitSwitch/switch/switched/limitT`)를 시안 키 `dev.ringer*`·`wrl.*`로 바꾸고, 기기 화면에 `wrl.count`·`plan.freeLine`(개정 8) — **반영 2026-10-24**(아래 W7·W8 재리뷰 반려 반영) | M | W1 |
| W6 | 반응형·마감 | 768px 이하 전 화면, Safari/Firefox 모션 대체, 배포 경로, 모바일 브라우저에서 울림 설정 숨김(`pointer:coarse`+UA Client Hints `mobile`) | `pnpm -C web build`, Caddy 배포본에 포함 · **P6 이관(2026-10-23)**: 모바일 판정(`web/src/platform/media.ts`, UA-CH `mobile` 또는 `(pointer: coarse)`) — 태블릿에 ‘휴대폰 브라우저’ 문구가 뜨고 터치 위주 2-in-1 PC에서 울림 설정이 숨겨질 수 있음, W12 배너 문구와 함께 판정·문구 재검토 · **W11 재확인 이관(2026-10-24), 출시 전 필수(W9·W10 리뷰)**: `ApiClient` 기본 타임아웃(예: 30초 `AbortSignal.timeout`, 시간 초과 = `NO_ANSWER`, SSE 제외 — 걸린 `/ring-plan` 요청 하나가 한 번에 하나만 도는 다시 읽기를 막으면 SSE·휴대폰 해제 반영이 멈춤) · **W5 리뷰 이관(2026-10-23)**: 내보내기 파일명에 날짜 넣기(지금 `larmu-export.json` 고정, 서버 `Content-Disposition`도 같은 이름) · **재리뷰 R2(2026-10-24, 선택)**: 로그인 뒤 띠에서 이름 있는 브라우저와 없는 브라우저가 섞이면 지금은 “다른 브라우저”로만 말한다 — “{이름} 외 N개”로 나열하는 문구(시안·계약 키 필요) | M | W2~W5, W12 |
| W7 | 보조 울림 온보딩(개정 7) — **로컬 완료·리뷰 대기 2026-10-23**(아래 W7·W8 상태) | 기기 화면 “이 브라우저에서 울리기”(기본 꺼짐, 개정 8부터 켜기·끄기는 서버 울림 등록, 알람별 끄기만 브라우저 로컬) → ① 보조 알람 한계 ② 알림 권한(버튼 클릭 안에서 `Notification.requestPermission`, 거부 시 브라우저별 되돌리는 법) ③ 소리 시험(`AudioContext.resume` + 2초 재생 “들렸나요”), 탭 잠재우기 예외 안내 | design `web-ring-setup`·`web-ring-denied` · **P6 이관(2026-10-23)**: 알림 권한 변경 감지 — 브라우저 설정에서 바꾼 권한을 `navigator.permissions.query({name: 'notifications'})`의 change·`visibilitychange`로 다시 읽어 배너 입력(`ShellStatusContext.notificationPermission`)에 반영. 웹 임시 키(`web.dev.ringer*`·`web.ring.limitRow/limitSwitch/switch/switched/limitT`)를 시안 키 `dev.ringer*`·`wrl.*`로 바꾸고, 기기 화면에 `wrl.count`·`plan.freeLine`(개정 8) — **반영 2026-10-24**(아래 W7·W8 재리뷰 반려 반영) | M | W1, S1-c |
| W8 | 스케줄러 — **로컬 완료·리뷰 대기 2026-10-23**(아래 W7·W8 상태; IndexedDB 캐시는 W11로) | 전용 Worker: 다음 울림까지 `setTimeout`(30초씩 끊어 재설정) + 15초 확인, `serverNow`로 시계 보정, 절전 복귀 감지. 목록 갱신: 시작·SSE·`visibilitychange`·`online`·15분, IndexedDB 캐시(48시간) | 판정은 서버 필드만(회차 계산 0), vitest 가짜 시계 | L | S1-c |
| W9 | 울림 화면·알림 — **로컬 완료·리뷰 대기 2026-10-24**(아래 W9·W10 상태, 소리·알림 플래그 꺼짐) | 웹 울림 대화상자(`alertdialog`, Esc 무시, 첫 포커스 제목, Enter 해제는 버튼 포커스일 때만): 해제/스누즈 ‘이 브라우저만’(이 브라우저에서 센 3회, 서버 스누즈 횟수와 따로) + 보조 ‘내 기기 모두’(SELF, 온라인 전용) + “휴대폰은 따로 울려요”(이 알람이 적용된 Android 기기가 있을 때만, 없으면 “휴대폰도 울리고 있다면 따로 꺼야 해요”), 그룹 전체 없음. 알림 `requireInteraction`·`tag`=회차#차수, 본문은 알람 이름만, 소리 미허용 띠, 10분 자동 종료, 휴대폰 SELF·유효 그룹 명령(`remoteStopped{type, until}`)이면 정지, 그룹 스누즈 띠 | design `web-ring`·`web-ring-multi`·`web-ring-snoozed`·`web-ring-again`·`web-ring-stopped`·`web-ring-group`·`web-sound-locked` | L | W8 |
| W10 | 놓친 알람 — **로컬 완료·리뷰 대기 2026-10-24**(아래 W9·W10 상태) | 탭 복귀·새로고침(`document.wasDiscarded`)·절전 복귀: `lateRingUntil`(+10분) 이내 한 번 지연 울림, `expiresAt`(+60분) 이내 소리 없는 알림 + 띠, 휴대폰에서 이미 해제한 회차 제외 | design `web-ring-late`·`web-missed` | M | W8 |
| W11 | 다중 탭 — **로컬 완료·리뷰 대기 2026-10-24**(아래 W11 상태) | Web Locks 리더(`larmu:ringer:<userId>`)·리더 생존(전용 Worker가 15초 beat, 90초 넘게 끊기면 `steal`로 이어받음 — Chrome의 1분 타이머 묶음보다 길게, 값은 M5 실측)·**펜싱**(원장 `leaderEpoch`를 `steal` 때 +1, 울림 시작·이어 울림은 readwrite 트랜잭션 CAS, 이전 리더는 `AbortError`·`resume`/`visibilitychange`의 더 큰 epoch·BroadcastChannel의 더 큰 epoch에 소리·알림을 멈추고 따르는 탭)·BroadcastChannel 상태 공유·IndexedDB 회차 원장(키 `{occurrenceId, cycle}`, 상태 `ringing(startedAt)/dismissed/snoozed(until)/stopped/missed`)·**서버 상태 대사**(차수 시작 직전, 해제 > 더 늦게 받은 서버 스누즈 `until` > 로컬 스누즈, 같은 `until`은 새 차수 없음). **울리는 중 리더 탭 닫기 → `startedAt+10분` 안이면 이어 울림**, **스누즈 `until`에 다음 차수로 다시 울림** | Playwright 탭 2~3개(울리는 중 리더 닫기·스누즈 재울림·**휴대폰 스누즈를 먼저 받은 뒤 웹 타이머 도달**·**같은 `until` 반복 수신** 포함), freeze·절전 탭·깨어난 이전 리더·5분 넘게 숨긴 리더는 수동(T12b) | M | W8 |
| W12 | 배너·문구 교체 | `web.bannerB` 등 배너·`web.cannot1/2`·`dev.webNever` 교체(design/final i18n 기준), 탭이 숨겨질 때 1회 “탭을 닫거나 PC가 잠들면 울리지 않아요” | 키 추가는 `ui-contract` 요청 목록 · **P6 이관(2026-10-23)**: 모바일 판정·‘휴대폰 브라우저’ 문구는 W6과 함께 · **W7·W8 리뷰 반영 이관(2026-10-24)**: 문서 에이전트가 시안 공용 키(`wsg.*`·`wso.*`·`wrl.*`·`dev.ringer*`·`plan.freeLine`, 기기 한도 `{n}`)를 계약에 넣은 뒤, 임시 웹 키(`web.signup.*`·`web.sessionReplaced`·`web.ring.limitSwitch`·`limitRow`·`switch`·`switchA11y`·`switched`·`web.dev.ringer*`)를 그 키로 바꾸고 지운다 — `wrl.*`·`dev.ringer*`·`plan.freeLine`은 **반영 2026-10-24**(`switchA11y`는 대응 키가 없어 남김), `wso.*`(로그인하는 쪽 안내)도 **반영 2026-10-24**, 가입은 시안대로 `web.signup.*`를 유지(7ab54c4 표) | S | P4 |
| W13 | 세션·개인정보 — **로컬 완료·리뷰 대기 2026-10-24**(아래 W13 상태) | 로그아웃·401·`SESSION_REVOKED`·계정 전환 → BroadcastChannel로 모든 탭에 알려 회차 캐시·원장 삭제·울림 중지, `/ring-plan` 응답 `userId`가 다르면 버림, CSP `worker-src 'self'`, 소리 파일 자체 호스팅 | **P6 이관(2026-10-23)**: Caddy CSP(`script-src 'self'`·`style-src 'self'` — P6 번들은 인라인 스크립트·스타일 속성 없이 동작, `worker-src 'self'`)·`Cache-Control`(index.html no-cache, 해시 붙은 `/assets/*` immutable), 없는 `/fonts/*` 등 정적 경로가 SPA fallback으로 index.html 200을 받는 것(404로) · **W1·W2 이관(2026-10-23)**: 로그아웃·계정 전환 때 Firebase heartbeat IndexedDB(`firebase-heartbeat-database`, 날짜·UA)와 `larmu.ring.off.<userId>` 정리 · **W1·W2 리뷰 R1(2026-10-23)**: 로그인 교환 중 재로그인을 막는 `exchanging` 플래그가 Google 팝업 시간까지 걸려, 그 사이 401을 받은 다른 읽기(피크 `/devices`·plan 다시 받기)가 대기 중인 재로그인에 합류하지 못하고 “불러오지 못했어요”로 남음 — 전역 플래그 대신 교환 안의 profile 요청에만 재로그인 안 함 옵션 · **W5 이관(2026-10-23)**: 계정 삭제 접수(세션이 모두 끝남)도 로그아웃과 같은 정리 대상(회차 캐시·울림 중지·다른 탭 알림), 지금은 CSRF만 지우고 재로그인 대화상자를 막음 · **W3·W4 리뷰 L1(2026-10-23)**: Caddy 응답 헤더 `Referrer-Policy: no-referrer`(웹 `index.html`에는 같은 값의 meta가 이미 있음 — 초대 링크 등 주소가 다른 사이트로 새지 않게) · **W7·W8 리뷰 L2(2026-10-24)**: 로그아웃·계정 전환 정리에 `ringing/ringBus.ts`의 마지막 결정(`lastRingEvents`)과 리스너도 넣는다 · **재리뷰 R1(2026-10-24)**: `/invite`의 메모리 토큰(`groups/InvitePage.tsx` `heldToken`)은 수락·거절 없이 다른 화면으로 가도 남으므로, 로그아웃·계정 전환 때 `forgetInviteToken()`으로 지운다 | S | W1 |

**W1·W2 상태(2026-10-23)** — **로컬 완료·Review(alt2) 반려 → 반영, 재리뷰 대기**(커밋 `60c8ebd`, 반영은 그 뒤 `fix(w1,w2)` 커밋). W1: Firebase JS(12.19.0, 필요할 때 따로 불러옴)를 메모리 지속성으로 쓰고 ID 토큰을 읽은 즉시 로그아웃 → `POST /sessions/web`(쿠키는 서버, CSRF는 클라이언트 메모리, 웹 저장 토큰 0), 시작 때 `GET /sessions/csrf`+`/account/profile`, 16+ 자기 확인 뒤 Google, `ENROLLMENT_REQUIRED`·삭제 중·팝업 차단·오프라인 안내, 401은 “다시 로그인” 대화상자(같은 계정이면 같은 키로 한 번 재전송, 다른 계정이면 버리고 화면 초기화), 로그아웃.
W2: 서버 projection만 표시(`/alarms`·`/groups`·`/plan`(G11, 표시 시간대·로캘·시간제)·피크의 `/alarms/{id}/plan`·`/devices`, 웹 회차 계산 0) — 표·주간 캘린더(서버 `displayLocalDate`로 배치)·피크(`?peek=id`, 열 때 push·바꿀 때 replace·닫을 때 back), `baseRevision` CAS 저장(온라인만, 내용마다 Idempotency-Key 하나), 409 비교 대화상자(shared `DefinitionMerge`의 TS 이식, `shared/fixtures/merge.json`을 vitest가 같이 돌림, D5 이름은 있을 때만), 개인 알람 켜기/끄기, 피크의 “이 브라우저에서 울리기”(브라우저 로컬).
검증: `pnpm -C web build`(tsc 포함)·`test` 16파일 113개·`test:gen`·`test:contract` 37개(골든이 소스보다 새것임을 확인, 서버 계약 변경 없음), `strings.mjs --check`(1,006키)·`:shared:ui:desktopTest`(HEAD + 새 키, 깨끗한 worktree), 헤드리스 Chrome mock 스크린숏 7장(1440·1280·640@2x): 가로 넘침 0·이름 없는 컨트롤 0·44px 미만 0. 실제 Google 로그인·운영 서버 확인은 하지 않음(I4).
리뷰(alt2) 반려 반영: H1 409 “다시 편집”·Esc는 원래 기준·초안 유지(시안 H3·`DraftPolicy.reedit`, 재저장하면 다시 409 비교), M1 세션 끝점·로그인 교환 중 401은 재로그인을 부르지 않음, M2 `/plan` 오류는 “불러오지 못했어요”, L1 README 문구, L2 피크 plan도 같은 view, L3 결과가 최신과 같으면 PATCH 없음 — 모두 실패 테스트로 먼저 재현.
넘기는 것: W4 그룹 알람 참여 스위치와 피크 기기 표의 “다시 보내기” — 메서드가 Kotlin `LarmuApi`에는 있고 웹 `client.ts`에만 없음(participation PUT은 W4 전에, resync는 피크 기기 표 작업 때 추가), 웹 가입(enroll)은 사용자 결정 대기, W6 코드 분할(본 번들 gzip 147KB)·Google 공식 버튼 모양, W13 다른 탭 로그아웃·`ring.off` 정리. 결정·한계는 README “웹 로그인·일정(W1·W2)”.

**W3·W4 상태(2026-10-23)** — **완료, 리뷰 승인**(커밋 `feat(w3,w4)`·`fix(w3,w4)`). W3 그룹(`web/src/groups`): 그룹 목록·머리·탭(현황/멤버와 권한/알람, `?g=`·`?tab=` replace), 현황은 오늘 회차의 서버 행만(D4 비공개 멤버 행 없음·`hiddenCount`)과 “업데이트” = `publicUpdatedAt`, 멤버와 역할(소유자의 역할 메뉴, 소유자 선택은 alertdialog 뒤 즉시 넘김 D1, 다른 멤버 참여는 표시 안 함 D6), 초대 링크 만들기(7일 + 기본 1회, 사용 횟수는 남은 자리까지 선택, 자리 0이면 “자리 없음”, 응답 없던 만들기의 재시도는 같은 멱등 키, 토큰은 만든 때 한 번만 보임, `https://larmu.app/invite#<token>`)·목록·회수, 역할 바꾸기·넘기기 403/404/422와 응답 공개 409는 이유별 안내 후 그룹 상세·목록 다시 불러오기, 응답 공개(켤 때 설명 대화상자, 끌 때 즉시), G9b 새 소유자 안내(소유자만, 사유별 문구, “확인”은 브라우저 로컬). `/invite`는 로그인 없이 열리는 경계 페이지(초대 수락·웹 가입은 사용자 결정 대기 — 토큰을 보내지 않고 “앱에서 여세요”).
W4 참여·동의: 웹 `client.ts`에 `setParticipation`(Kotlin `LarmuApi`와 같은 의미, PUT·`baseRevision`, 골든 `ParticipationDto.optOut`·`ApiError.webGrant` 추가), 표·피크·그룹 알람 탭의 참여 스위치(일시정지 알람도 켜고 끌 수 있음 — 결정 2026-10-23, 끄면 원격 동의도 서버가 철회, 문구는 앱과 같음, 409는 서버 값 채택 후 안내), 피크의 범위·원격 받기 읽기 전용 + 끄기(`consents/revoke`), 켜기는 “켜기는 앱에서”. 쓰기는 모두 온라인 전용. `succession-preview`는 부르지 않는다(웹에 나가기 흐름 없음, W5 계정 삭제에서 소유자만·흐름당 한 번).
검증: `pnpm -C web build`·`test` 19파일 142개·`test:gen`·`test:contract` 39개(`WebContractTest` 다시 실행, flock), `strings.mjs --check`(1,024키)·`:shared:ui:desktopTest`, mock 스크린숏 8장(1440·1280·640@2x): 가로 넘침 0·44px 미만 0.
리뷰 alt2 조건부 수정(2026-10-23, `fix(w3,w4)`): 역할·넘기기 403/404/422와 응답 공개 409 → 이유별 안내 + 다시 불러오기, 일시정지 알람 참여 켜고 끄기, 초대 7일 + 기본 1회·횟수 선택·자리 없음·재시도 같은 키, `no-referrer` meta. 검증: `test` 19파일 152개·`build`·`test:gen`·`test:contract` 39개(`WebContractTest` 뒤), `strings.mjs --check`(1,032키)·`check-tokens`·`:shared:ui:desktopTest`(깨끗한 worktree), mock 스크린숏 2장(1440·640@2x): 가로 넘침 0·44px 미만 0.
넘기는 것: 웹 그룹 만들기·나가기는 지금 범위 아님(시안 없음, W5 이후 사용자 결정), 구슬 색 6개·옛 그룹 색 규칙은 웹 코드에 있음 → **M4 Android 그룹 화면 전에 ui-contract로 옮김**, `Referrer-Policy` 헤더는 W13 Caddy, G9b 이름(design Q2) TODO, 초대 수락·웹 가입 사용자 결정. 결정·한계는 README “웹 그룹·참여(W3·W4)”.

**W5 상태(2026-10-23)** — **로컬 완료·리뷰 대기**(커밋은 아래 `feat(w5)`). 기기(`web/src/devices`): 내 기기 표(이름·적용 상태(G1 개수)·마지막 접속, 머리에 “알람 받을 기기 n/5 · 웹은 5대에 세지 않음”), 웹 행은 “보조 알람 · 탭이 열려 있을 때만”·“5대에 안 셈”(W-D7, “이 브라우저”는 지금 세션 행만 O1), 받기 켜기·끄기(시안대로, 6번째는 422 대화상자 — 오케스트레이터 결정 2026-10-23: D9는 기기 받기에 적용하지 않음), 이름 바꾸기(G3, 서버 규칙 먼저 검사), 실패·대기 알람이 있는 휴대폰과 일정 피크의 `FAILED` 행에 “다시 보내기”(웹 `client.ts` `resyncDevice` = Kotlin과 같은 POST, 골든 `ApiError.resyncWeb`·`resyncOff`). 계정·데이터(`web/src/account`): 프로필 읽기 전용, 본인 확인(Google 팝업 → `POST /sessions/reauth`, 401 `REAUTH_REQUIRED`·`REAUTH_STALE`은 재로그인 대상 아님), 내보내기(202 → 상태 → 파일 그대로 저장, 15분 링크·10분 재인증, 만료면 다시 인증), 계정 삭제(“계정 삭제”로 흐름 시작 → 소유 그룹마다 미리보기 한 번 → 선택 → 본인 확인 → 요청 직전 멤버 재확인(무효면 다시 고름) → 보인 승계자 명시 → 4단계 상태(상태 토큰, “진행 상태는 이 화면에서만” 안내) → “확인 · 로그아웃”, 접수 뒤 재로그인 대화상자 없음), 운영자·문의는 출시 전 자리표시(D7). 그룹·기기·계정 페이지는 지연 로딩(첫 청크 484 kB)·청크 도착 뒤 `<h1>` 초점.
검증: `pnpm -C web build`·`test` 21파일 172개·`test:gen`·`test:contract`(`WebContractTest` 뒤, 골든 +8: `DeviceDto.renamed`·`ApiError.resyncWeb`·`resyncOff`·`reauthRequired`·`JobStatus.pending`·`ready`·`deletion`·`JobAccepted.deletion`), `:server:test`, `strings.mjs --check`(1,066키)·`check-tokens`·`:shared:ui:desktopTest`(깨끗한 worktree), mock 스크린숏 10장(1440·1280 en·640@2x): 가로 넘침 0·이름 없는 컨트롤 0·44px 미만 0.
리뷰 alt2 조건부 승인 반영(2026-10-23): 응답 없는 삭제 요청은 같은 본문·키로만 다시 보내고 그동안의 401은 재로그인 대상이 아님(“접수됐을 수 있어요” + 로그아웃, M1), 승계 미리보기는 페이지 안에서 기억하고 멤버 구성이 바뀔 때만 다시 받음(L1), `/sessions/reauth` 401 `UNAUTHENTICATED`는 세션 재로그인(L2), 다시 받기 뒤 `REAUTH_REQUIRED`면 “다시 확인해 주세요”(L3). 같은 날 결정: 기기 받기 켜기 허용(6번째는 422 대화상자), 삭제 접수 화면은 `web.delStatusHere`.
넘기는 것: 기기 화면 “이 브라우저에서 울리기” 패널(W7), 삭제 접수 뒤 브라우저 정리(W13 로그아웃과 같은 범위: 회차 캐시·울림·다른 탭), 상태 토큰은 메모리에만 있어 탭을 닫으면 웹에서 진행 상태를 다시 볼 수 없음(결정 2026-10-23: 그대로 두고 접수 화면에 그렇게 안내, `del.webToo` 수정은 A8), Kotlin 401 `REAUTH_REQUIRED` 처리(A8 비고). 결정·한계는 README “웹 기기·계정·데이터(W5)”.

**W7·W8 상태(2026-10-23)** — **로컬 완료·리뷰 대기**(커밋은 아래 `feat(w7,w8)`). W7(`web/src/ringing`): 기기 화면 “이 브라우저에서 울리기” 패널(기본 꺼짐·브라우저 로컬, 켜면 권한·소리·울릴 알람 수, 차단이면 고치는 법, 모바일·미지원이면 이유만), 켜기 3단계(한계 → 클릭 안에서 알림 권한 → 2초 소리 시험) + **울림 등록 포트**(지금 항상 허용, S1-d 한도 화면 준비), 끄기 즉시, 배너·기기 웹 행(“이 브라우저에서 켜짐/꺼짐”, 지금 세션 행만)·피크 알람별 행이 실제 설정을 따름, 권한 변경 감지, 페이지 첫 상호작용에서 소리 잠금 해제, 모바일 판정 규칙 결정(O2). W8: 전용 Worker 타이머(30초 조각·15초 tick, 메시지 계약 단위 테스트), 서버 필드만으로 차수 결정(ledger 순수 함수: 서버 스누즈 새 차수·같은 until 무시·해제 끝·놓침 뒤 스누즈·늦은 창), `serverNow` 시계 보정, 다시 읽기(시작·SSE·보일 때·online·15분·절전 복귀 먼저 대사), 다른 계정 응답이면 정지, W9(`emitRing`)·W10(`emitMissed`)·W13 연결점.
검증: `pnpm -C web build`(Worker 별도 청크 0.57 kB, 첫 청크 497 kB)·`test` 26파일 211개·`test:gen`·`test:contract`, `strings.mjs --check`·`:shared:ui:desktopTest`(깨끗한 worktree), mock 스크린숏 7장(1440·640@2x, DevTools로 알림 권한 설정): 가로 넘침 0·이름 없는 컨트롤 0·44px 미만 0. 실제 백그라운드 탭·절전·알림 표시·소리는 자동 테스트로 단정하지 않는다(web-ringing-plan 6.1 수동 표).
리뷰 alt2 조건부 승인 반영(2026-10-24, 커밋은 아래 `fix(w7,w8)`): H1 지난 `until`은 기록만(새 차수·원래 차수 모두 울리지 않음), M1 절전 복귀 직후 읽기 실패는 `online`·tick 재시도를 늦은 창 1분 전까지 기다린 뒤 낡은 목록으로, M2 S1-d 연결(실제 `PUT ringer`, 422 `activeRingers`에서 그 브라우저 끄고 여기서 울리기, 서버 등록 기준으로 로컬 설정 동기화·403 `RINGER_NOT_ENABLED`면 정지·폴링 중지·안내, 끄기는 응답을 기다리고 실패하면 다시 시도, 기기 화면에서 다른 브라우저 울림 끄기, 한도는 서버 값), `SESSION_REVOKED`+사유는 일반 요청·`/sessions/reauth`·SSE 모두 사유 안내, L1 첫 쪽 왕복으로 시계 보정.
재리뷰(alt2) 반려 반영(2026-10-24, 98632eb·86acfb3 대상, 커밋은 아래 `fix(w7,w8)` 두 번째): H1 초대 토큰을 첫 렌더에서 메모리로 옮기고 주소를 `/invite`로 바꾼 뒤에야 Google 팝업을 엶(새로 고치면 “링크를 다시 열어 주세요”), M1 로컬 의도에 등록한 기기 행 ID를 저장 — 같은 행이 꺼졌을 때만 “다른 곳에서 꺼짐”, 다른 행(다시 로그인)이면 조용히 다시 등록·422면 한도 화면(시작·`/ring-plan` 403 모두), L1 `t`·`toast`는 ref로(언어 변경에 스케줄러 재시작 없음), 시안 키 교체(`dev.ringer*`·`wrl.*`)와 기기 화면 `wrl.count`·`plan.freeLine`, 기기 화면 수치는 목록을 받은 뒤에만(빈 `{n}`·“0대” 없음), mock·테스트 한도는 무료 3대. README W7·W8 “재리뷰 반려 반영”.
넘기는 것: W9 울림 화면·알림·실제 소리(그 전에는 켜도 울리지 않음), W10 놓친 알람, W13 계정 전환·로그아웃 정리.

**W11 상태(2026-10-24)** — **재확인 조건부 승인 → 조건 반영, 확인 대기**(커밋은 아래 `feat(w11)`, 반영은 `fix(w11)` 두 개). `web/src/ringing`: `leader.ts`(Web Lock 리더, Worker tick 15초 beat, 90초 무응답 `steal`, `AbortError`·채널의 더 큰 epoch·깨어날 때 원장의 더 큰 epoch·bfcache 복귀에 즉시 따르는 탭, 리더의 울림·놓침 공유 — 지난 epoch 무시), `roundStore.ts`(IndexedDB 계정별 DB: 회차 행 `occurrenceId`, `leaderEpoch`·beat·계획 캐시 meta, 잠금마다 epoch+1, 울림 시작·이어 울림·원장·계획 쓰기 CAS/펜싱, 메모리 대체), `ledger.ts`(울림 10분 자동 종료 → `missed`, 다른 epoch의 울림은 남은 시간만 한 번 이어 울림), `scheduler.ts`(원장·계획 캐시에서 시작, 스토어가 허락한 차수만 알림, 펜싱되면 정지), `RingRuntime.tsx`(리더 탭만 등록 확인·스케줄러, 설정의 탭 간 `storage` 동기화). 의존성 `fake-indexeddb` 6.2.6(devDependency, 오케스트레이터 승인). Playwright 탭 2~3개 시나리오는 저장소에 Playwright가 없어 vitest로 대신 확인했다 — 여러 탭: 리더 하나·다음 탭 이어받기·얼린 리더 steal·펜싱·bfcache·울림 공유(Web Locks·BroadcastChannel 더블 + fake-indexeddb), 리더 닫힘 뒤 이어 울림·새로 고침 뒤 다시 울리지 않음·오프라인 새로 고침(공유 원장으로 스케줄러 둘), 스누즈 재울림·휴대폰 스누즈 선수신·같은 `until`·놓침 뒤 서버 스누즈(원장·스케줄러, 한 탭). 실제 브라우저 탭으로 보는 Playwright는 의존성 추가 승인이 필요하다. 수동(T12b): freeze·절전 탭, 깨어난 이전 리더, 5분 넘게 숨긴 리더, 15초·90초 실측. 넘기는 것: 울림 화면·해제·스누즈의 탭 간 공유와 `freeze` 때 소리 멈춤(W9), 로그아웃·계정 전환 때 원장·캐시 지우기(W13).
리뷰 alt2 반려 반영(2026-10-24, `fix(w11)`): H1 알람별 끄기의 탭 간 `storage` 동기화, H2 등록 상태를 못 읽으면 설정대로 일단 울림, H3 시작은 채우기만 하고 첫 읽기가 결정(오래된 캐시는 절전 복귀처럼 대기), H4 따르는 탭의 절전 복귀 유예, M1 끈 알람 행 유지(`off`), M2 스누즈는 항상 다음 차수(`mayStart` 공용), M3 울림 이벤트 출처 `here`, L1 IndexedDB 없으면 지원 안 함(켜기 전 확인·켜져 있었으면 끄고 등록 해제), L2 잠금 grant별 처리(무한 재획득 버그 포함), L3 bfcache 복귀 때 항상 재요청. Playwright(Chrome 채널, 4개 시나리오 — CDP 얼림은 헤드리스에서 효과가 없어 메인 스레드 붙잡기로 대신). 자세한 것은 README W11 “리뷰 반려 반영”.
재확인 조건부 승인 반영(2026-10-24, 두 번째 `fix(w11)`): M-a 첫 읽기 15초 마감(넘으면 실패와 같은 길), M-b e2e 시나리오 4 재작성(울리기 전 리더 정지 → 새 리더가 울림 → 깨어난 옛 리더는 안 울림, 펜싱 세 층을 모두 끄면 실패), L-a 침묵마다 유예 한 번, L-b IndexedDB 한 번 재시도·영구 거부만 끄고 등록 해제, L-c steal 리더는 waking으로 시작, L-d epoch를 얻자마자 더 큰 epoch가 있으면 리더 안 됨, L-e 꺼진 동안 늦은 창이 지난 회차는 `passed`. Playwright CI는 `web-e2e.yaml`(ringing 변경 때만). 기본 API 타임아웃은 W6로(README).

**W9·W10 상태(2026-10-24)** — **조건부 승인 → 조건 반영, 확인 대기**(커밋은 아래 `feat(w9,w10)`, 조건 반영 `fix(w9,w10)`; 소리·알림 플래그 켬). `web/src/ringing`: `RingScreen.tsx`(울림 대화상자), `RingBands.tsx`(소리 잠김·스누즈 대기·놓친 알람 띠), `commands.ts`·리더의 `ask`/`answer`(어느 탭에서 누르든 리더가 처리), `output.ts`(리더만 소리 반복·알림, `RING_SOUND_AND_NOTIFICATIONS = false`), 원장 `dismissHere`·`snoozeHere`(항상 다음 차수)·`viewOf`·`stoppedBy`·`ackMissed`·`missedDue`, 스케줄러 `act`·`onView`·`onStopped`·`sentHere`, `sound.ts` 울림음(2초 AudioBuffer 반복)·`suspend`/`resume`. W11에서 넘겨받은 것: freeze 때 소리 멈춤, `here`인 리더만 소리·알림, 알람을 끄는 순간 소리 멈춤. 새 웹 키 `web.ring.actFailed`·`web.ring.noLeader`. 시안과 다른 점: 요일 줄 없음(ring-plan에 요일이 없음), 그룹 배지는 그룹 이름을 읽은 뒤. 넘기는 것: 실제 소리·알림을 켜는 것(W11 승인 뒤 플래그), 실제 브라우저·OS 알림 표시와 얼림은 수동(web-ringing-plan 6.1·T12b).
리뷰 alt2 조건부 승인 반영(2026-10-24, `fix(w9,w10)`): S1 freeze 뒤 다시 리더가 되면 suspended AudioContext를 깨운 뒤 울림(실패하면 소리 잠김 안내), S2 `pagehide`에 소리·알림 정리, L2 리더의 접수 ack(그 뒤 60초)·“내 기기 모두”는 서버 답 즉시 응답, L3 “내 기기 모두” 접수 즉시 원장에서 그 차수 멈춤, L5 놓친 알람 알림은 한 번(원장 기록), L4 오래된 base의 두 번째 스누즈는 서버가 409로 막음(해제는 규칙상 받음, 서버 코드 무변경), L1 메인 스레드만 멈춘 리더의 소리는 T12b 수동 항목. 그 뒤 `RING_SOUND_AND_NOTIFICATIONS = true`(오케스트레이터 승인) — e2e 6이 플래그를 켠 채 리더만 소리·알림을 내는지 본다. 실제 소리·알림 표시는 사용자 PC 수동(T11·T12b). 재확인 **승인**(2026-10-24) 뒤 낮음 항목(`fix(w9)`): L-α 깨우는 `resume()`을 잠금 해제 시간 제한과 경쟁(넘으면 잠김 안내), L-β pagehide가 놓친 알람 알림도 닫는 절충을 README에, L-δ e2e 6에 리더 교대(새 리더가 소리·같은 tag 알림 각 1회), L-γ·L-ε는 5.6 O17·O18 기록.

**W13 상태(2026-10-24)** — **로컬 완료·리뷰 대기**(커밋은 아래 `feat(w13)`). 세션 탭 공유: `BroadcastChannel('larmu:session')`로 로그인(`signedIn`)·로그아웃(`signedOut` + 사유)을 알리고, 다른 탭은 따라 로그인 화면으로 가거나(사유 그대로), 같은 계정이면 CSRF를 새로 받아 열린 “다시 로그인” 대화상자를 닫고 요청을 다시 보내며, 다른 계정이면 그 계정으로 바뀐다(`/ring-plan` 계정 불일치도 같은 전환). 정리(`session/forgetAccount.ts`): 만료(“나중에”)는 이 페이지의 메모리만(마지막 울림 결정·초대 토큰), 로그아웃·다른 브라우저 로그인으로 교체는 울리기 설정·알람별 끄기·Firebase heartbeat DB·원장(같은 계정 재로그인 대비 키만 남김, `RoundStore.forget`), 계정 전환·삭제 접수는 원장 DB 삭제, 로그인 때 다른 계정의 설정·원장 삭제. 로그인 화면 “로그인이 끝나 이 브라우저에서는 알람이 울리지 않아요”. R1: 로그인 교환의 자기 요청만 재로그인 안 함(`relogin: false`), 다른 401은 열린 대화상자에 합류. Caddy(`deploy/`만, 배포 안 함): CSP·`Referrer-Policy`·`nosniff`, `/assets/*` immutable·`/fonts/*` 30일·페이지 `no-cache`, 없는 `/assets/*`·`/fonts/*`는 404, `LARMU_FIREBASE_AUTH_DOMAIN`(배포 전 `.env`에 필요). zod는 eval 없이(`jitless`). 검증: e2e `caddy.spec.ts`(같은 버전 Caddy를 체크섬 확인 뒤 이 테스트의 프로세스로 띄워 헤더·404·CSP 위반 0·Worker·인라인 스크립트 차단). 넘기는 것: 실제 Google 로그인 팝업이 CSP 아래에서 열리는지(운영 배포 뒤 수동), 로그인한 화면 전체를 CSP 아래에서 보는 것(API가 있는 환경). 리뷰 조건부 승인 반영(2026-10-24, `fix(w13)`): M1 `LARMU_FIREBASE_AUTH_DOMAIN`을 compose 두 파일에서 필수값으로(PITR 리허설 스크립트는 자리값), M2 CI의 Caddy tgz sha512를 워크플로 상수로 고정하고 Caddy checksums 파일의 Sigstore keyless 서명을 cosign(sha256 고정)으로 검증, L1 로그아웃 때 이 브라우저에서 스누즈한 회차도 `ended(stopped)`로 남기고 `decide`는 `item` 없는 행을 건너뜀, L2 만료(“나중에”)도 캐시된 계획을 지우고 원장은 키만(울리기 의도·알람별 끄기는 유지), L3 쓰지 않던 `switched` 단계 정리(다른 탭을 따르는 정리는 `followed` — 메모리만). HSTS는 I4 비고. 이관: O15·O16(5.6).

**W12 상태(2026-10-24)** — **로컬 완료·리뷰 대기**(커밋은 아래 `feat(w12)`). 배너·문구: 웹이 쓰는 키가 이미 design/final 문구다 — 상단 배너 `web.bannerB`+`web.banner`(꺼짐·거부·로그아웃·휴대폰 변형 포함), 일정 화면 “웹에서 할 수 없는 것” `web.cannot1/2`, 기기 웹 행 `dev.webAssist` + 지금 브라우저면 “이 브라우저에서 켜짐/꺼짐”(시안 `webring.js` `webRowSub`; 옛 `settings.js`의 `dev.webNever`는 같은 문구), 임시 웹 키는 W5·W7에서 시안 키로 바꿈. 숨김 안내: 울리기가 켜진 탭이 처음 뒤로 갔다가 **돌아올 때** 한 번(브라우저당, `larmu.ring.hiddenHint`) 토스트 “탭이 뒤에 있어도 울려요 · 탭을 닫거나 브라우저가 탭을 잠재우거나 PC가 잠들면 울리지 않아요.”(새 웹 키 `web.ring.hiddenHint`) — 숨겨진 동안 띄운 토스트는 보이지 않으므로 계획의 “숨겨질 때”를 “돌아올 때”로 바꿈(README). 검증: `ringScreen.test` [W12](숨김 → 돌아옴에 1회, 다시 숨겨도 없음, 울리기 꺼짐이면 없음).

**W6 상태(2026-10-24)** — **로컬 완료·리뷰 대기**(커밋은 아래 `feat(w6)`). API 기본 시간 제한(요청 30초·내보내기 파일 120초 → `NO_ANSWER`, W9·W10 리뷰의 출시 차단 항목). 휴대폰·태블릿 판정: W7 규칙 + 태블릿 구분(데스크톱 모드 iPadOS, 터치 전용이면서 짧은 변 600px 이상; UA-CH `mobile`이면 휴대폰), 태블릿 문구 `web.bannerTabletB`·`web.ring.tablet`. 768px 이하: e2e `responsive.spec.ts`(360·390·768px × 로그인·일정·편집 시트·그룹·기기·계정·초대 — 가로 넘침·44px 미만·이름 없는 컨트롤 0, 검사 자체의 양성 대조 포함, 휴대폰·태블릿·터치 PC 배너는 Chrome 기기 에뮬레이션 + 실기기 값). Safari/Firefox: 토큰 생성기가 `linear()` 미지원용 대체 곡선(`motion.js`와 같음, `gen-tokens-css.test`), `color-mix()` 앞 단색 대체, 지원 하한 Chrome·Edge 111·Safari 15.4·Firefox 121(README). 번들: 홈 화면 청크 분리(시작과 함께 받음)·React/zod 별도 청크 — 첫 청크 499 kB → 193 kB(+ vendor 280 kB). Pretendard: 2 MB 전체 + preload → 저자 배포 동적 부분 집합 92조각(수정 없음, 화면 한 장 약 200 kB). “이름 외 N개”(`web.nameAndMore`), 내보내기 파일 이름에 날짜. 넘기는 것: 실제 휴대폰·태블릿·2-in-1·Safari·Firefox 확인(O2·T11), 문구 계약 129 kB 줄이기(O19).

**웹 가입·초대 수락 상태(2026-10-23, 사용자 결정)** — **로컬 완료·리뷰 대기**(커밋은 아래 `feat(web)`). 가입: 16+ 확인 → Google → 403 `ENROLLMENT_REQUIRED`면 가입 단계(Google 이름을 서버 규칙에 맞춘 표시 이름, 약관 안내) → `POST /account/enroll`(웹 `client.ts` `enroll`, Kotlin과 같은 의미, 정책 버전 `2026-10`·`draft-2026-10`) → 같은 토큰으로 세션. 초대: `/invite#<token>` 로그인 전에는 토큰을 보내지 않고 그 자리에서 로그인·가입 → 미리보기(본문) → 가입하기/거절, 이미 멤버면 그룹 열기, 오류별 안내(서버 미리보기가 세션을 요구해 로그인이 미리보기보다 먼저). 다른 브라우저 로그인으로 철회(401 `SESSION_REVOKED`+사유)면 재로그인 대화상자 대신 사유와 “다시 로그인하면 그 브라우저가 로그아웃돼요”. 골든 +4(`ApiError.enrollmentRequired`·`ProfileDto.enroll`·`InvitePreview.web`·`GroupDto.accepted`).
검증: `pnpm -C web test` 28파일 228개·`build`·`test:contract` 57개(`WebContractTest` 뒤), `strings.mjs --check`·`:shared:ui:desktopTest`(깨끗한 worktree — 메인 트리는 다른 에이전트의 미커밋 시안 변경으로 검사가 실패함), mock 스크린숏 5장.
로그인하는 쪽 안내(FR-031, 2026-10-24, 커밋은 아래 `feat(web)` 두 번째): 로그인 전 웹 로그인 한도 안내(`wso.loginNote`), 로그인 응답 `replaced[]`의 이전 브라우저 로그아웃·울림 꺼짐 띠(`wso.replaced`·`replacedAnon`·`replacedRinger`, “확인”까지 모든 화면), 로그아웃된 쪽 `wso.body`, 가입 단계 `plan.freeLine`(무료 값), 기기 화면 `plan.freeLine`은 무료 한도일 때만. 로그인 전 수치는 무료 플랜 값(README).

넘기는 것: 시안 키 `wsg.*`·`wso.*`가 계약에 들어오면 웹 키를 바꿈, `/sessions/reauth`·SSE 철회 사유(M2), 가입 화면의 플랜 한도 줄(`plan.freeLine`, S1-d 값 연결 때).

웹 보조 울림(W7~W13)은 약 9~13일이라 M5가 2~3주 → **4~5주**가 됐다(PRD 개정 7, 버퍼에서 약 3주). 결정 W-D1~W-D10은 [web-ringing-plan 8절](web-ringing-plan.md).

### 1.4 통합(I)

| ID | 작업 | 완료 조건 | 규모 | 의존 |
|---|---|---|---|---|
| S1 | 서버 보강(P7 공백분 + §1.7 쿠키/Origin/`CF-Connecting-IP`·Caddy 정적 문서 경로) | `:server:test` 통과, Flyway 변경 시 별도 승인, oracle-test3 배포는 사용자 확인 후 | S~M | P7 |
| S1-c | 웹 보조 울림 서버(개정 7, **S1-b와 같은 창**) — **구현됨(로컬), 운영 미배포**(master `92a53fb`, [s1-verification](s1-verification.md) 12절): `GET /ring-plan`(C1, G11 `/plan`과 계산 함수 공유)·웹 세션 SELF action 허용·GROUP 403(C2)·`/sync/acks` 웹 403 유지(C3)·shared `RingPlanResponse`/`RingPlanItem` 새 DTO(C6, 오케스트레이터 직렬 작업)·테스트(C7). Flyway 없음 | `:server:test`(`ringPlanOnlyOptedInWithOwnState`·`ringPlanUserIdAndRemoteStopped`·`webSelfActionAllowedGroupForbidden`(미래 회차·만료 뒤 거부, `baseMemberRevision` 필수, 같은 `actionId` 멱등)·`webAcksStillForbidden`·C5 이벤트 로그 고정) | M(3~5일) | G11 계산 함수(S1-b와 같은 창, Flyway 승인과 무관) |
| S1-d | 플랜별 사용 한도·웹 울림 브라우저 등록·웹 세션 상한(PRD 개정 8) — **구현됨(로컬, master `93437ff`), Flyway V5 운영 미적용(승인 대상)**([s1-verification](s1-verification.md) 14절): `PlanTable`(무료 기기 3·울림 1·웹 세션 1), `PUT /devices/{id}/ringer`(422 `RINGER_LIMIT_EXCEEDED`, `/ring-plan` 403 `RINGER_NOT_ENABLED`), 새 웹 로그인이 가장 오래된 웹 세션 철회(401 `SESSION_REVOKED`+`REPLACED_BY_NEW_WEB_SESSION`) | `:server:test`(`S1dTest` 11), 매트릭스 136, `WebContractTest` 골든, V4→V5 마이그레이션 | M | S1-c |
| I1 | Android 실제 Google 로그인 — **진행 중 2026-10-25**(아래 I1 상태, 로컬 개발 서버 범위; 운영 서버 실기기 시험은 배포 결정 뒤) | Credential Manager(`GetGoogleIdOption`, serverClientId=P3 웹 클라이언트 ID) → Firebase Auth → ID token → `POST /account/enroll`·`/devices`, 운영 서버에서 200·세션 저장, 로그아웃·재로그인·계정 A→B 격리(`owner_ns`) · **A1 리뷰 L1**: 온라인 판정(`VALIDATED`)을 실제 접속에서 검토(5.5 O11) · **A2 이관**: 계정 이전에서 `TestRings` 시험 알람 제외(표시를 원장으로 옮기는 것은 storage 동결 해제 때, 리뷰 L1), 앱 시작 때 결과가 기록됐는데 아직 살아 있는 시험 알람을 tombstone하는 정리 단계(재확인 L-b: 답 기록과 삭제 사이에 프로세스가 죽은 경우) · **A4 리뷰 L4**: 로그아웃 경고(`LogoutWarning`)에 보내지 않은 참여 끄기도 센다 | M | P3, P9, A6 |
| I2 | 실제 FCM | `FirebaseMessagingService` → `PushMessageAdapter`(기존), 토큰/FID 등록·회전(m3 "FID 재검토" 결론 포함), HIGH 현재 울림 STOP/SNOOZE·NORMAL state·`SYNC_FETCH_HINT` → REST 증분, 실제 전송 1건 이상 운영에서 확인 | M | I1 |
| I3 | 동기화 대사 | outbox 전송(철회 우선)·cursor 증분·410 → snapshot 전체 대사·로컬 해제 원장 보존, 앱 foreground 재연결 · **착수 조건(A3 리뷰 M-a)**: 409 비교(`conflict/ConflictModel.kt`)를 서버에 잇기 전에 ① 기본 조합이 무효일 때 `needsChoice`에 ENABLED가 들어가면 줄로 보여 주거나 그 경우(`mine.enabled != base.enabled`)를 거부한다(지금은 줄이 없어 기본값으로 저장됨) ② 반복 줄이 REPEAT와 START_DATE를 묶는 규칙(REPEAT는 양쪽, START_DATE는 내 쪽만 바꾼 경우 줄 기본값이 내 시작일 변경을 덮음 — 공유 의미는 한쪽만 바꾼 값이 이김)을 웹 W2 비교 대화상자와 맞추고 README에 적는다. 두 경우 모두 테스트 · **착수 조건(A4 리뷰 M2)**: 참여 끄기 대기 표시(`PrefsOptOuts`)를 원장 participation outbox로 옮긴다 — storage v8(`7.sqm`, ringmode v7 뒤), `baseRevision` CAS, 같은 트랜잭션에서 두 동의 철회(그러면 A4 M1의 복구 단계가 필요 없어진다), 표시 뒤 서버 참여 값이 바뀌면(다른 기기·웹에서 다시 참여) 표시를 버리고 서버 값을 따른다(D6), 기존 prefs 표시 이전 | M | I1, P8 |
| I4 | 웹 실연동 | `https://larmu.app`(§1.7)에서 웹 로그인·Secure 쿠키·CSRF·쓰기·Web GROUP 403, privacy/terms URL 응답 확인, **웹 보조 울림 1회 실제 확인**(알림·Web Locks는 HTTPS/localhost에서만) · 비고(W13 리뷰): HTTPS를 붙일 때 Caddy `web_headers`에 `Strict-Transport-Security`를 HTTPS 응답에만 더한다(지금은 Tailscale HTTP라 넣지 않음), 배포 `.env`에 `LARMU_FIREBASE_AUTH_DOMAIN`(compose 필수값) | S~M | W1, S1, S1-c, D3 |
| I5 | E2E 스모크 | 2명×2기기+웹(풀 3명×2기기는 M6): 그룹 생성→초대→참여→GROUP 해제/스누즈 동의 ON/OFF·공개 ON/OFF·철회, **웹 탭 + 휴대폰 동시 울림·휴대폰 해제로 탭 정지·웹 ‘내 기기 모두’로 휴대폰 정지** | M | I2, I3, I4 |

### 1.5 실기기·ARTEMIS(V) — §4

### 1.6 Desktop 확장 대비 UI 구조

| 층 | 위치 | 내용 |
|---|---|---|
| 공통 UI | `:shared:ui` commonMain | 화면 Composable, 화면 상태·프레젠터(StateFlow, 판정은 shared 호출), 토큰·테마·공용 컴포넌트, 문자열(Compose MP 리소스), 내비게이션(**A1에서 자체 구현으로 결정** — README A1, ViewModel은 JetBrains lifecycle-viewmodel-compose, M10에서 Navigation 3 재검토 5.5 O13) |
| 플랫폼 포트 | `:shared:ui` commonMain 인터페이스 | `EnginePort`(예약·시험 울림·준비 상태 조회), `PermissionPort`, `AuthPort`(Android Credential Manager / Desktop 브라우저 OAuth), `SharePort`, `FileSavePort`(SAF / 파일 선택기), `BackPort`, `GlassCapability`(블러 가능 여부), `Haptics`, `LocaleFormat`(12/24·지역 형식·주 시작) |
| Android 구현 | `:shared:ui` androidMain + `androidApp` | 블러(RenderEffect), `PredictiveBackHandler`, 권한 런처, per-app locale, edge-to-edge. 엔진·FGS·DE·`AlarmActivity`·FCM·Receiver는 `androidApp`에 그대로(울림 화면 Composable만 공통에서 가져다 씀) |
| Desktop 구현 | `:shared:ui` desktopMain(M4는 컴파일·테스트만) | M10에서 엔진·트레이·패키징 추가. M4에서는 포트를 가짜로 채운 미리보기 실행까지만 |

- 비용: P10 약 3~5일 추가(모듈·리소스 파이프라인·포트), Android 전용 API를 포트 뒤로 넣는 간접층, Compose MP 리소스와 per-app locale 연동 검증(S), 빌드 시 desktop 타깃 컴파일 추가(작음).
- 이득: M10에서 화면 재작성 없음, Compose UI 테스트를 Robolectric보다 가벼운 desktop JVM에서 돌릴 수 있음(공용 LXC에 유리).
- 규칙: `:shared:ui`는 `:shared`·`:shared:storage`(common API)·`:shared:client`만 의존, `android.*`/`androidx.activity` 직접 import는 androidMain에서만(정적 검사). 서버는 `:shared:ui` 미의존(BoundaryTest). AGENTS.md의 "androidApp: Compose UI" 규칙과 다르므로 README·AGENTS.md 갱신 대상으로 기록한다. → AGENTS.md는 2026-10-22 갱신(D9).
- iOS(M9)는 SwiftUI 화면 + shared 로직(사용자 결정 2026-10-22)이라 `:shared:ui`를 iOS로 빌드하지 않는다. macOS 화면 방식은 M10 착수 시 결정.
- 대안(비권장): UI를 `androidApp`에 두고 M10에 이전 — 지금은 싸지만 M10에서 화면 전체를 다시 옮기고 Android 의존을 걷어내야 한다.

### 1.7 웹 HTTPS·도메인(`larmu.app`)

`.app`은 HSTS 프리로드 TLD라 HTTPS만 가능하다. DNS·Cloudflare 설정 변경은 사용자 승인 후에만 한다.

| 항목 | 계획 |
|---|---|
| 노출 방식 | 권장: **Cloudflare Tunnel**(`cloudflared`를 Compose 프로젝트 `letsalarm` 안 컨테이너로) — VM 방화벽·호스트 포트·기존 서비스 변경 없이 아웃바운드 연결만 사용. 대안: VM 80/443 공개(방화벽 변경이라 금지 대상, 승인 필요) |
| 경로 | `https://larmu.app/`(웹), `/api/v1`·`/api/health`(Caddy가 prefix 보존, 같은 출처라 CORS 불필요), Tailscale IP:80 내부 경로는 운영 점검용으로 유지 |
| 서버 설정 | `WEB_COOKIE_SECURE=true` + `__Host-` 쿠키, Origin allowlist에 `https://larmu.app`, 레이트리밋 IP는 터널 뒤 `CF-Connecting-IP`를 Caddy에서 한 번만 신뢰하도록 변경(현행 XFF 마지막 항목 규칙 갱신, S1) |
| Firebase | 승인 도메인에 `larmu.app` 추가(`localhost`는 개발용 유지), 웹 앱 config는 `web/.env.local`·배포 env |
| 정적 문서 | `https://larmu.app/privacy`·`/terms`·`/support`(ko/en, Play Console 개인정보처리방침 URL), 운영자·문의 이메일은 D7 |
| 앱 링크 | 초대 `https://larmu.app/invite#<token>`(토큰은 fragment라 Caddy·Cloudflare 접근 로그에 남지 않음, App Links는 경로 `/invite`만 매칭, m4-api-gap 2.3) + `/.well-known/assetlinks.json`(`app.larmu` 서명 SHA-256; debug·업로드 키·Play 앱 서명 키) → Android App Links, 앱 없으면 웹 초대 미리보기 |
| 공개 시점 | 공개되면 위협 모델이 Tailscale 내부 → 인터넷으로 바뀐다(레이트리밋·감사 로그·업타임 감시 PRD M7 항목 앞당김). 시점은 D3 |

## 2. 병렬 진행(Implementation 에이전트 2개)

### 2.1 순서

```
주1~2: P1 → P2 → P11 ∥ (P3, P7) → P4 → P10 → P8 ∥ P9   (직렬 위주, Android 에이전트 1 + 오케스트레이터. P11은 P10·P9의 새 모듈보다 먼저)
주2~ : [Android 에이전트] P5 → A1 → A2/A5 → A3 → A4 → A6/A7/A8 → I1~I3
       [Web 에이전트]     P6 → W1 → W2 → W3/W4 → W5 → W7/W8 → W9~W11 → W12/W13 → W6 → I4   (W7~ 는 S1-c 뒤)
주5~ : I5, V
```

Web 에이전트는 P4 직후 P6부터 띄울 수 있고, W1 이후는 P9(API 클라이언트·계약 테스트)가 끝난 뒤 진행한다. 동시 에이전트는 Implementation 2 + 리뷰/계획 1 이하.

### 2.2 파일·모듈 소유

| 경로 | 소유 | 다른 쪽 규칙 |
|---|---|---|
| `androidApp/**`·`shared/ui/**` | Android | Web 수정 금지 |
| `web/**` | Web | Android 수정 금지 |
| `ui-contract/**`(토큰·문자열) | P4 이후 Android 에이전트, **2026-10-23부터 웹은 웹 접두사 새 키 추가만**(오케스트레이터 결정, [ui-contract/README](../ui-contract/README.md) 1항) | 웹은 `web.*`·`wr.*` 등 웹 접두사의 **새 키만** `strings.json`에 직접 더한다. 기존 키의 수정·삭제와 공용 키(`common.*`·화면 영역 접두)는 Android 쪽이 하고, 웹은 필요한 것을 보고로 넘긴다. 그 밖의 `ui-contract/**`(tokens.json·스크립트)는 Android 쪽 또는 오케스트레이터가 정한 작업에서만. 커밋 전 `strings.mjs --check`·`:shared:ui:desktopTest`, 다른 에이전트가 같은 파일을 고치는 중이면 줄을 골라 커밋하지 않고 순서를 맞춘다 |
| `shared/**`·`shared/storage/**`·`shared/client/**` | P8/P9 이후 **동결**, 변경은 오케스트레이터가 별도 작업으로 직렬 실행 | DTO 추가는 "선택 필드만"(README 호환 규칙) |
| `server/**`·`deploy/**` | S1 작업자(한 번에 1개) | 두 에이전트 모두 수정 금지 |
| `README.md`·`docs/**` | 각자 자기 절(`docs/m4-*.md`, `docs/m5-*.md`)만, README 반영은 오케스트레이터 | — |

### 2.3 공유물 단일 출처

| 공유물 | 출처 | Android | Web | 일치 검사 |
|---|---|---|---|---|
| API 계약 | `shared/protocol/Api.kt`(서버 strict) | 같은 DTO(`:shared:client`) | zod 스키마+TS 타입(수동, PRD 10 "OpenAPI 생성 P1") | `:server:test`의 `WebContractTest`가 실제 라우트 응답 골든 JSON을 `server/build/web-contract/`에 쓰고, `pnpm -C web test:contract`가 그 JSON을 zod로 파싱(필드 누락·타입 불일치 실패). 골든은 생성물이라 저장소에 두지 않음 |
| 문자열 | `ui-contract/i18n/strings.json`(키 → ko/en, i18n.js는 시안 스냅샷) | 생성 Compose MP 리소스(`%1$s` 순서 고정, plurals) | JSON 직접 import | 생성기의 키 누락·자리표시자 개수 검사 |
| 토큰 | `ui-contract/tokens.json`(값은 `design/final/css/tokens.css`에서 1회 이관) | 생성 `LarmuTokens.kt`(`:shared:ui`) | 생성 CSS 변수 | tokens.css ↔ tokens.json 값 비교 스크립트(이관 시 1회 + 디자인 변경 시) |
| 오류 문구 | 서버 `messageKey` | 같은 키를 i18n에 | 같음 | 서버 messageKey 목록 ↔ i18n 키 존재 검사 |

### 2.4 빌드·자원 규칙(공용 LXC 4코어·12GiB)

- Gradle은 **동시에 1개**(Android 에이전트만 실행). `nice -n 10 ./gradlew --max-workers=2 …`, 끝나면 `./gradlew --stop`. Web 에이전트는 pnpm/vite/vitest만.
- `:server:test`(Testcontainers)는 오케스트레이터가 정한 시점에만. 에뮬레이터·redroid는 10.0.11.3 VM(교대 사용, 동시에 둘 다 띄우지 않음).
- 각 에이전트는 작업 묶음 끝에만 전체 검증 명령, 중간엔 해당 모듈 테스트만.

## 3. design/final 상태 모델 ↔ shared/storage 매핑

| 시안 상태 | 이미 있음(M1~M3) | 새로 필요(P8) |
|---|---|---|
| 확정 일정 `def`+`revision` | `alarm_definition`(CONFIRMED)·`schedule_version`·`revision_mark`, `AlarmAggregateReducer`, `AlarmEditor` | — |
| 대기 초안 `{baseDef, baseRev, draft, at}` | `sync_state LOCAL_PENDING/CONFLICT`+`base_revision`(개인 오프라인 편집용, 정의 자체를 덮어씀) | **`definition_draft`**(owner_ns, alarm_id, base_def_json, base_revision, draft_def_json, created_at, status PENDING/REJECTED·reject_code). 그룹 초안은 확정 정의를 바꾸지 않고 예약하지 않음(신규 그룹 초안 revision 0). 개인 알람은 기존 방식(로컬 즉시 적용+LOCAL_PENDING) 유지하되 3-way 비교용 base 스냅숏은 같은 테이블에 저장. shared `DefinitionMerge.threeWay(base, mine, latest)` — 양쪽 변경 필드 기본 최신, fixture로 고정 |
| 동의 `allowRemote*`·`consentEpoch`·`consentSource`·`consentPending` | `consent_state`(allow·epoch·pending_revoke), `LocalConsent`, `ConsentPolicy`, `revokeConsentLocally`(+CONSENT_REVOKE outbox) | `consent_state`에 `pending_grant_dismiss/snooze`·`pending_grant_epoch`(임시), `source`(SNAPSHOT/LOCAL_REVOKE/EXPLICIT). CAS 거절 시 서버 snapshot 값 채택 전이를 shared에 추가(fixture: 거절→OFF·SELF·서버 epoch) |
| 계정 캐시 | `owner_ns`=계정 namespace, `purgeNamespace` | 로그아웃 전 경고용 카운트 쿼리(미전송 초안·철회), 기록 캐시 조회. 초안은 사용자가 "버리고 로그아웃"할 때만 purge |
| 철회 outbox(동의 철회·기기 수신 끄기·응답 공개 끄기) | `outbox`(CONSENT_REVOKE, SESSION_REVOKE), 멱등 키·재시도 | outbox kind **`DEVICE_RECEIVE_OFF`·`SHARE_OFF`** 추가, `due()`에 **철회류 우선 정렬**, **계정 purge에서 철회류 제외**(같은 계정 재로그인 때 먼저 전송, 다른 계정은 조회 안 함). 토큰·멤버·일정은 넣지 않음 |
| 기기 로컬(`installation`·로컬 알람·로컬 기록·설정·준비 상태) | `session.installation_id`, 로컬 owner_ns, `device_alarm_setting`, `os_reservation`, M2 준비 상태 진단 | **`app_preference`**(언어·12/24·지역 형식·주 시작·테마·볼륨 키 동작·첫 저장 여부·"미적용 결과 1회 표시" 기록) — UI 전용, 계정 purge 대상 아님 |
| 기록(로컬/계정) | `member_state`·`action_journal`·`execution_mark`·`effect_application` | 날짜 범위 기록 조회 쿼리(회차+본인 상태+전달 상태 SERVER_ACCEPTED/연결되면/보내지 않음), 보존 정리(M2 이연) |
| 기기 적용 상태(저장 대기→서버 저장→전달됨→적용됨/실패/꺼짐) | 서버 `effect_applications`·ACK, 로컬 `occurrence.applied` | 다른 기기 상태는 서버 projection(`GET /devices`)만 표시. 로컬 계산 금지 |

원칙: 판정(초안 전이·3-way·동의 전이·철회 우선)은 shared 1벌, Android는 저장·표시, 웹은 서버 결과 표시. 웹은 영속 오프라인 초안 없음(시안 결정).

## 4. 검증 계획

### 4.1 자동 테스트

| 수준 | 대상 | 도구 |
|---|---|---|
| shared/storage | 3-way 비교·초안 전이·CAS 거절 채택·철회 우선·v3→v4 마이그레이션 | `:shared:jvmTest :shared:storage:jvmTest`, 공통 fixture(+Android 계측) |
| client | 오류 분류·backoff·Idempotency-Key 재사용·401 재인증 | `:shared:client` MockEngine |
| Android UI | 화면 상태별 렌더, semantics(이름·역할·48dp), fontScale 2.0·RTL·ko/en, 블러/모션 줄이기 분기, 뒤로 처리 | Robolectric + Compose UI test(`createComposeRule`), 스크린샷 비교는 선택(도입 시 Roborazzi 1개만) |
| Android 계측 | 엔진 회귀(M2 계측 그대로) + 로그인 없는 핵심 흐름(생성→예약→울림 화면→해제) | 에뮬레이터 API29/31/33/35/36(+37) |
| 웹 | 컴포넌트·가드·계약 | vitest + Testing Library, `test:contract`, `pnpm build` |
| 서버 | S1 변경·`WebContractTest`·Web GROUP·ACK 403·S1-c | `:server:test` |

### 4.2 실기기 3대(무선 디버깅+Tailscale, 이 LXC의 adb)

| 기기 | 역할 |
|---|---|
| Galaxy S24+ (Android 17, One UI 9) | 최신 OS·targetSdk 동작, 삼성 절전, 블러 경로, FCM/로그인 |
| Galaxy A40 (Android 11) | API30: 블러 없음·POST_NOTIFICATIONS 없음·SCHEDULE_EXACT_ALARM 불필요 경로, 저사양 성능, 삼성 구형 절전 |
| IMUZ K11 (Android 15 AOSP) | 비삼성 AOSP 동작. **GMS 유무 먼저 확인**(`pm list packages com.google.android.gms`) — 없으면 로컬 전용·FCM 미지원 안내(FR-027) 기기로 지정 |

| # | 항목(M2 이월 포함) | 방법 | 합격 |
|---|---|---|---|
| D1 | 실제 소리·진동 출력 | 기본 알람 URI·내장 톤, 소리/진동 전용 모드, 사람 청취+녹음(타 기기 마이크) | 시작~정지 실제 출력, 10분 timeout 정리 |
| D2 | 무음·진동 모드·음량 0·DND(알람 허용/전체 차단)·채널 차단 | 각 설정 × 소리 모드 | 정책대로 들림/제한 진단 표시, 우회 없음 |
| D3 | 삼성 절전(절전 모드·사용 안 하는 앱 절전·딥 슬립 목록)·AOSP 배터리 제한 | 설정 후 6h/12h 방치 알람 | 정시 울림 또는 진단 안내 정확 |
| D4 | 재부팅·잠금(PIN, 첫 해제 전 Direct Boot) | 예정 전/울림 중/스누즈 중 재부팅 | DE 울림·해제 후 병합·중복 0 |
| D5 | 화면 OFF·Doze·최근 앱 스와이프·강제 종료 | 각 1회 이상 | 강제 종료는 "울림 불가 + 재실행 대사"가 기대값 |
| D6 | FSI 토글(API34+)·잠금화면 일반 이름·알림 액션 버튼·볼륨 키 | 설정 끄기/켜기 | 진단 일치, 대체 경로 동작 |
| D7 | 통화 중 울림(소리+진동: 진동만→종료 후 소리, 소리만: 짧은 대신 진동 0.2초/2초→종료 후 소리·진동 멈춤) | 실제 통화 | `AudioPolicy` 기대대로 |
| D12 | 소리만(ringmode, README 결정/한계) | S24+·A40·K11 각각: 소리만 알람의 실제 소리·무진동, 알람 음량 0(대신 진동 → 음량 올리면 멈춤, 편집기 음량 0 안내), 무음·진동 모드, **DND가 알람을 막을 때**(대신 진동하지 않음 — `ZenModeHelper`가 소리·진동을 함께 막는지, 준비 상태 DND 안내가 보이는지), 소리+진동과 동시 울림 | 소리가 들리는 동안 진동 0, 들리지 않는 동안만 대신 진동, `SOUND_ONLY_VIBRATION` 기록 일치 |
| D8 | 정시율 | debug 프로브로 기기당 ≥100회(1~2분 간격 배치 + 실제 아침 알람 7일), planned vs 트리거·`AUDIO_STARTED` 기록 | 보고만(KPI 판정·2주 1만 회는 M6). 예약 성공을 울림으로 세지 않음 |
| D9 | UI: 200% 글꼴·TalkBack 다이얼·햇빛 가독성(가는 숫자)·블러 비용(S24+ 프레임, A40 solid) | 수동 + `dumpsys gfxinfo` | 잘림 0, 프레임 저하 기록 |
| D10 | 로그인·FCM 실연동(GMS 기기) | I1/I2 시나리오 | 운영 서버 확인, HIGH 현재 울림 정지 지연 측정(보고만) |
| D11 | P2·P11 이관 회귀(사용자 결정 2026-10-23: 실험 VM 메모리 한계) | S24+(Android 17)·IMUZ K11(Android 15)에서 P2 프로브(`docs/spikes/scripts/p2_probe.py`, 재현은 m4-sdk-changes 5절): **`direct_boot`**(두 기기 — 예정 전 재부팅 → 첫 해제 전 DE 울림·잠금 위 울림 UI·해제 후 병합 중복 0, 울림 화면의 `:shared:ui` 문자열 표시 — A5 조건), **API37 전 항목**(S24+ — `instrumented`(EngineDeviceTest·shared 계측), `sound_background_hardening`(포커스 허가 판정), `screen_off_fsi`, `lock_screen_fsi`, `landscape_two_rings`(+sw600·제스처 Back), `gesture_back_ringing`) | 에뮬레이터 API35·36과 같은 합격 기준, 결과는 기기별로 m4-verification에 |

기록: FR/NFR ID·빌드 해시·기기·OS·권한·예정/관측 시각·결과·증거 경로를 `docs/m4-verification.md`에. 에뮬레이터·redroid 결과와 섞지 않는다.

### 4.3 ARTEMIS 시범(화면 흐름 회귀 전용)

- 대상: 에뮬레이터(google_apis) 1대 우선, 그다음 S24+ 1대. redroid는 GMS/화면 차이로 제외.
- 시나리오 6개 이내: 첫 시작→로컬 알람 생성→오늘 확인 / 편집·요일·시간대 / 준비 상태→시험 울림 화면 진입 / 기록 / 설정 언어 ko↔en / (시험 계정) 그룹 만들기→초대 링크.
- 제외: 정시성·실제 소리·Direct Boot 판정(엔진 검증 아님), 실계정·실데이터·실명 화면(캡처가 Gemini로 감). 시험 계정·시드 데이터만, API 키는 로컬 env(출력 금지).
- 산출: 시나리오별 통과/실패·스크린샷 경로·소요 시간, 수동 테스트 대비 발견 결함 수로 계속 쓸지 판단(M4 말).

### 4.4 리뷰 운용

| 대상 | 1차 | 2차(필요 시) |
|---|---|---|
| P1·P2·P8·P9(공통 기반·저장소·SDK) | Review(Gemini) | Review(alt, codex) — 마이그레이션·동의 전이 등 고위험만 |
| M4 묶음(A) — Claude 작성 | Review(Gemini) | Review(alt, codex)는 A4·A5·I3만 |
| M5 묶음(W) — 작성 계열이 Claude면 | Review(Gemini) | Review(alt2, Claude)는 쓰지 않음(같은 계열) |
| Codex가 작성한 코드 | Review(alt2, Claude) 또는 Review(Gemini) | — |

리뷰는 묶음 단위(2~3묶음마다 1회), 지적은 먼저 실패 테스트로 재현 후 수정(M2 관례). 같은 문제 2회 실패 시 Hard problems.

## 5. 위험·미결

### 5.1 위험

| # | 위험 | 대응 |
|---|---|---|
| R1 | targetSdk 37용 SDK/AGP 미지원·플러그인 호환 깨짐 | P2 첫날 확인, 안 되면 36(Play 요구 충족)으로 하고 37은 실기기(S24+)에서 targetSdk 36 앱으로 동작 확인 |
| R2 | 예측형 뒤로 기본화가 울림 화면 Back 무시를 깸 | P2 체크리스트, A5에서 계측 테스트 |
| R3 | 웹 Google 로그인은 Tailscale IP HTTP 출처에서 쓰기 어렵다(Firebase 승인 도메인·Secure 쿠키). HTTP 출처에서 되는 것·안 되는 것은 README(2026-10-24: 쓰기 키는 `getRandomValues` UUIDv4, 웹 보조 울림은 HTTPS에서만) | W1은 `localhost`로 개발, 운영은 `https://larmu.app`(§1.7) 전환 후 I4. 터널 도입 전까지 운영 웹 로그인 시험 보류 |
| R4 | K11에 GMS가 없으면 로그인·FCM 시험 불가 | 로컬 전용 기기로 역할 변경, GMS 기기는 S24+·A40·에뮬레이터 |
| R5 | 패키지 rename 중 UUIDv5 namespace(`urn:letsalarm:occurrence:v1`)·DB 이름·Compose 프로젝트명까지 바꾸면 회차 ID·운영이 깨짐 | rename 범위에서 명시 제외(아래), grep 예외 목록 |
| R6 | 두 에이전트의 `ui-contract`·shared 동시 수정 충돌 | 2.2 소유 규칙, 요청은 오케스트레이터 경유 |
| R7 | 커스텀 다이얼·블러·하늘 보간 성능 | 블러는 **API 31+ 저사양 기기(IMUZ K11 등)**에서 측정한다(A40은 Android 11이라 항상 solid — P5 리뷰 L2). 다이얼·하늘 보간은 A40. 기준 미달이면 solid 토큰·보간 단순화, 성능 등급 기준을 GlassPolicy에 넣을지는 측정 뒤 |
| R8 | LXC 과부하·세션 한도 | 2.4 규칙, 묶음을 작게, 에이전트 3개 이하 |
| R10 | Compose MP 리소스가 Android per-app locale(`setApplicationLocales`)·RTL을 따르지 않을 가능성 | P10에서 먼저 확인, 안 되면 Android 쪽만 `LocalConfiguration` 기반 로케일 주입 어댑터 |
| R11 | 공개 도메인 노출로 공격면 증가(현재 내부 HTTP 전제) | Cloudflare Access·레이트리밋·감사 로그 확인 후 공개, 외부 업타임 감시 앞당김 |
| R9 | 철회 outbox "암호화된 로컬 원장"(시안 검증 항목) 해석 | 기본은 Android CE 저장소(FBE) + 토큰 미저장으로 충족한다고 보고 README에 기록. SQLCipher는 도입하지 않음(결정 D5) |

rename 제외(바꾸지 않음): 회차 ID namespace 문자열·planAlgorithmVersion, 서버 DB/Compose 프로젝트 `letsalarm`·`~/letsalarm`·Firebase 프로젝트 ID `letsalarm-dev`, 프로토콜 필드명. 실제 적용한 유지 목록·근거는 [README "Larmu rename"](../README.md#larmu-rename-2026-10-22-m4-m5-plan-p1p3).

### 5.2 사용자 결정 필요

| # | 질문 | 권장 |
|---|---|---|
| D1 | rename 범위: Android만(`app.larmu`) vs shared·server Kotlin 패키지(`dev.letsalarm.*`)와 Gradle `rootProject.name`까지 | **결정(2026-10-22): 전체** — P1 완료. (당초 권장: **Android만 지금**, 나머지는 사용자 비노출이라 유지(혼재는 README에 기록). 전체 rename은 병렬 착수 전이 아니면 충돌이 커서 지금 아니면 출시 후) |
| D2 | targetSdk 목표 37(최신) vs 36(Play 최소) | 37 시도, 안 되면 36 |
| D3 | `larmu.app` 공개 방식·시점: Cloudflare Tunnel(`letsalarm` Compose 안 `cloudflared`, 방화벽 무변경) vs VM 80/443 공개, 공개 시점 M5 통합(I4) vs M7 베타 직전. Cloudflare Access로 베타 전 접근 제한할지 | Tunnel + I4 시점 공개하되 베타 전까지 Cloudflare Access(허용 계정만)로 제한. DNS·터널 토큰 발급은 사용자 작업 |
| D4 | Firebase 구 패키지(`dev.letsalarm.android(.debug)`) 앱 삭제 시점 | I1 통과 후 삭제 |
| D5 | 철회 outbox 암호화: CE 저장소로 충족 vs SQLCipher 추가 | CE 저장소로 충족 |
| D6 | 웹 멤버 표의 타 멤버 참여 여부 노출(시안 미결) | 숨김 유지(시안 기본) |
| D7 | 개인정보처리방침·약관 원고·운영자 이름·문의 이메일 | 원고 초안은 에이전트가 작성, 실제 이름/이메일은 사용자 입력(출시 전) |
| D8 | ARTEMIS용 Gemini API 키·시험 Google 계정 2~3개 준비 | 사용자 준비, 키는 로컬 env |
| D9 | 공유 UI 모듈(`:shared:ui`, §1.6) 채택과 AGENTS.md 모듈 규칙 갱신 | **결정(2026-10-22): 채택** — AGENTS.md 모듈 규칙 갱신 완료, 모듈 골격은 P10 |

위 표와 번호 체계가 다른 **M4 API 공백 결정**([m4-api-gap 2.2](m4-api-gap.md)의 D1~D9)은 2026-10-22 모두 확정됐다: D1 소유권 자동 승계(나가기·계정 삭제 시 Admin→Member 가입 순, 삭제 진행 중·30일 미접속 제외, 없으면 보관, 직접 넘기기 즉시·수락 단계 없음), D2 그룹 색 서버 저장, D3 그룹별 표시 이름 없음, D4 비공개 행 미전송, D5 409 수정자 표시, D6 CAS 보수 유지, D7 초대 수락 재인증 없음, D8 내보내기 10~15분 재인증, D9 웹 동의 읽기 전용·철회만. 작업 반영: A6·A8·W3·W4·W5(위 표), 서버 S1-a G9(교체)·S1-b Flyway 묶음(G3·D2·D5·G9b). 로드맵·SwiftUI·초대 링크 형식은 문서 머리말·§1.6·§1.7.

### 5.3 열린 항목 — M4/M5 이관 후보(웹 보조 울림 리뷰, 2026-10-22)

| # | 항목 | 지금 | 처리 |
|---|---|---|---|
| O1 | 기기 목록에 웹 행이 여러 개일 때 “이 브라우저에서 켜짐/꺼짐” | 시안은 모든 웹 행에 붙음(시드는 웹 행 1개) | W5에서 **현재 세션의 웹 행에만** 붙이고 다른 웹 행은 “보조 알람 · 탭이 열려 있을 때만”. 개정 8부터는 울림 등록이 서버에 있어 다른 웹 행도 `ringerEnabled`로 “보조 울림 켜짐”·끄기를 보일 수 있다(무료는 웹 세션 1개라 보통 웹 행이 하나) |
| O2 | 모바일 브라우저 판정 | **W7에서 규칙 결정(2026-10-23)**: UA-CH `mobile` 또는 `(pointer: coarse) and (hover: none)` 또는 데스크톱 모드 iPadOS(README W7·W8). **W6(2026-10-24)**: 태블릿 구분(짧은 변 600px·데스크톱 모드 iPadOS)과 문구, Chrome 에뮬레이션 + 실기기 값 e2e | W6에서 실제 기기(태블릿·2-in-1·iPad)로 확인하고 필요하면 조정 |
| O3 | C5: 휴대폰 SELF 행동·그룹 effect가 그 사용자 이벤트 로그에 `MEMBER_STATE_CHANGED` 등으로 남아 웹 세션 `/sync`·SSE로 읽히는지 | **확인됨(S1-c)**: SELF는 `MEMBER_STATE_CHANGED`+STOP/SNOOZE(SELF), 그룹 effect는 STOP/SNOOZE(GROUP_REMOTE)로 남고 웹 `/sync`·SSE로 읽힘 | `S1cTest.phoneSelfAndGroupEffectsReachTheWebSessionLog`([s1-verification](s1-verification.md) 12절) |

### 5.4 M4 이관 후보 — P9 API 클라이언트 리뷰(2026-10-23)

| # | 항목 | 지금 | 처리 |
|---|---|---|---|
| O4 | 웹 재로그인이 다른 계정으로 끝나는 경우(다중 탭) | `web/src/api`는 재로그인 뒤 같은 키로 한 번 재전송하고, ring-plan만 `userId`가 다르면 버린다. 다른 탭에서 계정이 바뀐 것을 쓰기 전에 알아채는 장치는 없다 | W1·W11: 재로그인 결과 `userId`를 로그인 계정과 비교해 다르면 재전송하지 않고 전 탭에 알림(BroadcastChannel), 서버 영수증이 (user, key) 단위라 다른 계정에는 새 쓰기가 되는 점을 테스트로 고정 |
| O5 | release R8/minify와 release APK 크기 기준 | debug만 빌드(R8 미적용). P9 ktor-client로 debug APK 약 +2.7 MB, P10 UI 포함 45,324,065 B. P5 새 빌드(출력 삭제 후 전체 패키징): debug 37,784,156 B·**release 30,371,423 B**(Pretendard 압축 3.18 MB 포함, 이전 27,159,002 B) | M4 안에서 release 빌드 타입에 R8(ktor·kotlinx-serialization·SQLDelight keep 규칙) 켜고, release APK 크기 기준선을 정해 CI에서 넘으면 실패 · **AAB(P5 리뷰 L-d)**: 출시를 AAB로 하면 bundletool이 만든 APK에서도 Pretendard가 무압축(Stored)인지 확인한다(지금 Stored 검사는 Gradle APK에만 있음) · **A1 재확인 2 L1**: R8 적용 시 테스트 지원 함수 `topNavEntryLifecycleState()`(`:shared:ui` androidMain, `@VisibleForTesting`, 앱 코드 호출 없음)가 release dex에서 빠지는지 확인 |
| O6 | ktor 엔진 선택 | `:shared:client`는 엔진 없이 `HttpClient`를 받는다(테스트는 MockEngine) | I1: Android 엔진(OkHttp 또는 Android/CIO)·Desktop 엔진을 정하고 실제 접속(Tailscale·HTTPS, Android 17 로컬 네트워크 권한) 시험, `SessionAuth` 구현(동시 401 재인증 합치기)·재로그인/재연결 때 `OutboxSender.resume()` 연결 |
| O7 | REST 응답 enum 확장 | 모르는 enum 값이 든 응답은 Kotlin·웹 모두 통째로 못 읽음(README 호환 규칙) | 모르는 값을 UNKNOWN으로 받을지(Kotlin `coerceInputValues`+UNKNOWN, zod `.catch`) 정하고 DTO별로 적용 |
| O8 | 302/307 리다이렉트를 받은 쓰기 | `ApiStatus`는 3xx를 REJECTED로 읽어 일반 outbox 행을 끝낸다(Caddy·서버는 지금 리다이렉트를 내지 않음) | I1 실제 접속에서 리다이렉트가 없는지 확인, 생기면 BACKOFF로 바꿀지 결정 |

### 5.5 A1 앱 골격 리뷰 이관(Review alt2, 2026-10-23)

| # | 항목 | 지금 | 처리 |
|---|---|---|---|
| O9 | **외부 진입 경로(M-b, A5·A6 착수 조건)** — **반영 2026-10-24(A5 `ab6842f`, 초대 링크 App Links는 A6)** — 알림·울림 → 앱(A5), 초대 링크 `https://larmu.app/invite#<token>`(A6, App Links) | `MainActivity`에 `launchMode`·`onNewIntent`·intent → `Route` 처리가 없다. 알림이나 링크로 들어오면 Activity가 하나 더 쌓이거나 들어갈 화면이 없다 | ① MainActivity `singleTop`(또는 같은 동작: 이미 떠 있으면 새 인스턴스 없이 `onNewIntent`), `onNewIntent`에서 `setIntent` 후 처리. ② intent → `Route` 해석은 androidApp(플랫폼)이 하고, 공통 진입 지점은 `LarmuApp(pendingRoute)` — 한 번만 소비하는 값(소비 콜백)으로 넘겨 재생성·재구성 때 다시 적용되지 않게 한다(처리한 intent는 저장 상태에 표시). 런처 intent는 경로가 아니다. ③ **복원과의 우선순위**: 저장된 스택을 먼저 복원하고 외부 경로를 그 위에 적용(탭 루트 경로는 탭 전환, 화면 경로는 push, 같은 화면이 맨 위면 다시 넣지 않음) — 편집 중이던 초안은 아래에 남는다. **A5 리뷰 M1**: 탭 루트 위에 화면이 열려 있으면 탭 전환 대신 그 아래 탭만 바꾼다(열린 화면을 닫지 않음, README). 해석할 수 없는 링크는 오늘 + 안내, 충돌 없음. ④ 테스트: Robolectric — 냉시작 intent → 경로, 실행 중 `onNewIntent` → Activity 1개·경로 1번, 설정 변경 재생성 → 다시 적용 안 함, 프로세스 종료 복원 + intent → 복원 스택 위 경로, 잘못된 링크. desktop — `LarmuApp(pendingRoute)` 소비 1회 |
| O10 | 권한 결과 콜백(L3) | `AndroidPermissions.waiting`은 composition에 remember한 포트 안에 있어 설정 화면에 다녀오는 사이 Activity 재생성·프로세스 종료 때 사라진다. `startActivity`는 `ActivityNotFoundException`을 처리하지 않는다 | A2(A2 행): resume 때 상태를 다시 읽고, 시스템 화면이 없으면 앱 정보 화면·안내 |
| O11 | 온라인 판정(L1) | `AndroidConnectivity`는 `VALIDATED`가 없으면 오프라인 — 캡티브 포털, 검증 프로브가 막힌 망, 사설 DNS 문제가 있는 망에서는 서버에 닿아도 서버 쓰기가 막힐 수 있다 | I1: 실제 접속(Tailscale 포함)에서 확인하고, “INTERNET만 있음”은 시도를 허용해 실패를 outbox·오류로 처리할지 결정 |
| O12 | IME와 탭 바(L6) | 탭 바는 `navigationBars` 인셋만 쓴다. 지금 탭 루트에는 입력란이 없다 | A3·A4: 탭 루트에 입력란이 생기면 IME가 보일 때 탭 바·FAB를 숨긴다 |
| O13 | Navigation 3 | 자체 내비게이션(README A1): Compose MP 1.9.3 범위에서 타당 | M10: Navigation 3(`predictivePopTransitionSpec`이 swipeEdge를 받음)을 Compose MP에서 쓸 수 있으면(MP 판 버전 확인) 교체를 다시 본다 |
| O14 | 웹 기기 행 이름(오케스트레이터 결정 2026-10-24, PRD 개정 8 재확인) | 웹 세션 행에 이름이 없어 기기 목록에는 플랫폼 이름만 보이고, FR-031 띠는 대개 “다른 브라우저에서 로그아웃됐어요”가 된다 | **서버 S1-d3**: `POST /sessions/web` 요청 선택 필드 `deviceName`(웹 기기 행 이름, 기기 이름 규칙 G3에 맞지 않으면 무시 — s1-verification 14.9, 리뷰 중). **M5**: 웹이 로그인할 때 브라우저·OS 이름(예: “Chrome · Windows”)을 만들어 보낸다. 시안의 웹 행 이름은 이 작업 뒤의 모습 |

### 5.6 웹 이관 후보 — W9~W13 리뷰(2026-10-24)

| # | 항목 | 지금 | 처리 |
|---|---|---|---|
| O15 | GitHub Actions 커밋 SHA 고정(W13 리뷰 M2) | 워크플로는 `actions/checkout@v4` 같은 태그를 쓴다. 내려받는 Caddy·cosign은 해시 상수로 고정 | CI 정비 때 모든 워크플로의 `uses:`를 커밋 SHA(+ 태그 주석)로 바꾸고 갱신 방법(Dependabot 등)을 정한다 |
| O16 | 다른 계정의 그룹 소유 표시 키(W13 리뷰) | 로그인 때 다른 계정의 울리기 설정·원장은 지우지만 `larmu.ownerSeen.<userId>.<groupId>`(소유권 승계 안내를 본 표시)는 남는다(제목·이름 없음) | 다음 웹 정리 작업에서 `welcomeAccount`가 다른 `userId`의 `ownerSeen` 키도 지우게 하고 테스트 |
| O17 | “내 기기 모두” 스누즈 응답에 `snoozeUntil`이 없을 때(W9 재확인 L-γ, 기록만) | `RingRuntime`이 클라이언트가 계산한 `body.snoozeUntil`로 그 차수를 멈춘다. 서버 값과 다르면 다음 계획 읽기에서 차수가 하나 더 생기지만 울리는 것은 서버 `until`에 한 번뿐(중복 없음) | 서버 응답이 늘 `state.snoozeUntil`을 주는지 계약 테스트로 확인되면 대체 경로를 지운다 |
| O18 | 거부된 두 번째 스누즈 안내(W9 재확인 L-ε, 기록만) | 오래된 base로 보낸 두 번째 스누즈는 서버가 409 `MEMBER_REVISION_CONFLICT`로 막고 웹은 `actFailed` 안내를 띄운다. 그 뒤 계획을 다시 읽으면 스누즈 상태로 바로잡힌다 | M6 웹 매트릭스에서 문구가 혼란스러우면 “이미 다른 기기에서 처리했어요” 류로 바꿀지 디자인과 정한다 |
| O19 | 문구 계약 크기(W6) | 웹 첫 청크에 `ui-contract/i18n/strings.json` 전체(129 kB, ko·en)가 들어간다. 웹 소스가 쓰는 키(문자열 그대로 + `role.`·`st.`·`error.` 같은 템플릿 접두 + `.one` 복수형)는 약 절반(66 kB) | 빌드 때 웹이 쓰는 키만 남기는 가지치기(타입이 `StringKey`라 키는 문자열이나 접두 템플릿으로만 쓰임 — 빠진 키를 잡는 검사와 함께) 또는 언어별 분할 중 하나를 정해 적용 |

## 6. 첫 주 착수 추천

1. **P1 패키지 rename**(D1 답 받은 뒤) → 바로 **P3 Firebase 재등록**(콘솔/CLI는 사용자 확인 하에). 이어서 **P10 `:shared:ui` 골격**(D9).
2. **P2 targetSdk 상향 조사·적용**(체크리스트 문서 + 엔진 계측 회귀) — 이후 모든 UI 작업의 바닥.
3. **P7 API 공백 점검**(읽기 전용, Planning 에이전트로 P1·P2와 병렬 가능) → 결과로 P8/S1 범위 확정.

P4(UI 계약)는 2주 차 초에 시작해 끝나는 대로 Web 에이전트(P6)를 띄운다. `larmu.app` 터널·DNS(D3)는 사용자 승인만 받으면 W1과 병행 가능(S1에 서버 설정 포함).
