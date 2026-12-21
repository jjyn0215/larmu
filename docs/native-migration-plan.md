# 네이티브 전환 계획 (native-migration-plan)

2026-12-21 · 개정 4 · 상태: **확정**(2026-12-21 사용자 결정: D1~D12 모두 권장안, 리눅스·윈도우 Electron + 웹 v4). 코드 변경 없음

표기: **[사실]**은 저장소나 출처로 확인한 것, **[추정]**은 확인하지 않은 판단이다. ADR은 [0031](adr/0031-native-apps-with-per-platform-logic.md)·[0032](adr/0032-desktop-electron.md)(채택).

## 0. 결정과 요약

사용자 결정(2026-12-21):

1. Compose Multiplatform 화면 공유를 그만둔다. Android는 일반 네이티브 Kotlin + Jetpack Compose, iOS·macOS는 SwiftUI. 웹(React)은 그대로다.
2. **Android는 빈 프로젝트에서 완전히 새로 쓴다.** 알람 핵심(예약, Direct Boot, FGS, 부팅 복구, 원장)까지 새로 쓰고 지금 코드는 참고만 한다.
   구조는 Jetpack Compose, Navigation Compose, ViewModel, Hilt, strings.xml.
3. **알람 로직은 플랫폼마다 따로 둔다.** 서버, 새 Android 앱, iOS·macOS(Swift)가 각자 구현하고, 일치는 `shared/fixtures`를 각 구현의 판정 러너로 CI에서 돌려 보장한다.
4. **서버는 Go로 새로 쓴다**(같은 날 결정). DB 스키마(Flyway `V1`~`V13`)와 `/api/v1` 계약은 그대로 두고, 알람 로직은 서버가 Go로 따로 가진다. 계획은 [server-go-plan](server-go-plan.md). 전환 전까지 운영 서버는 지금의 Kotlin Ktor(`shared` 도메인 사용)다.
5. 리눅스·윈도우는 **Electron + 웹 v4, PoC 먼저**(같은 날 결정, [desktop-platform-review](desktop-platform-review.md), ADR 0032). 착수는 Android·Go 뒤.

요약:

- 새 Android 앱은 저장소 최상위 `android/`의 **독립 Gradle 빌드**로 만든다. `applicationId app.larmu`와 지금 릴리스 키(ADR 0027)를 그대로 써서 옛 앱 위에 업데이트로 설치된다.
  옛 앱의 원장·설치 ID·세션을 첫 실행 때 가져온다.
- DB는 Room, 네트워크는 Retrofit + OkHttp(+ okhttp-sse), 설정은 DataStore, 백그라운드는 WorkManager. 근거는 2.3절.
- fixture 형식(JSON, ISO-8601, IANA, 문자열 enum, 64비트는 decimal-string)은 언어 중립이다. 다만 **각 연산의 의미가 Kotlin 러너 코드에만 있어** 명세 문서가 먼저 필요하다(3.2절).
- 출시 차단 조건: 구현마다 해당 fixture 전부 통과, fixture 목록과 러너 목록 일치, 단말 tzdb 판정은 실기기에서(3.4절).
- `shared/ui`·`engine`·`appcore`·`client`·`storage`·`desktopApp`은 지금부터 동결하고, 새 Android 앱 출시와 데스크톱 결정에 맞춰 지운다(6절).

---

## 1. 지금 상태 (참고용) [사실]

줄 수는 2026-12-21 master, 테스트 제외(`storage`는 `.sq`·`.sqm` 포함).

| 모듈 | 대상 | 본문 | 하는 일 | 쓰는 곳 |
|---|---|---|---|---|
| `shared`(domain·protocol) | jvm, android | 4,138 | 회차·시간대·reducer·epoch·동의·프로토콜·`ApiStatus` | 서버, 옛 Android, 데스크톱 |
| `shared/fixtures` + `conformance` | 테스트 | JSON 19개(약 239KB), 러너 1,059 | 공통 판정 | `:shared` commonTest, `:server` test |
| `shared/storage` | jvm, android | 3,217 | SQLDelight 원장(마이그레이션 14개) | 옛 Android, 데스크톱 |
| `shared/client` | jvm, android | 1,092 | Ktor 클라이언트 | 옛 Android, 데스크톱 |
| `shared/engine` | jvm, android | 3,537 | `EngineCore`, 계정·동기화 | 옛 Android, 데스크톱 |
| `shared/appcore` | jvm, android | 1,074 | 화면 포트 구현 | 옛 Android, 데스크톱 |
| `shared/ui` | android, desktop | 16,935 (+테스트 13,252) | 화면 20개·토큰·문구·내비게이션 | 옛 Android, 데스크톱 |
| `androidApp` | android | 4,329 (+테스트 6,882) | 예약·울림·DE·FGS·수신기·인증·FCM | — |
| `desktopApp` | jvm | 5,117 | 데스크톱 포트·울림 창·D-Bus·트레이 | — |

새 앱이 참고할 옛 앱의 계약(새 앱이 같은 동작을 다시 구현해야 하는 것):

- 정책: ADR 0016(정확 알람 권한, FGS 타입, 지연 복구 10/60분, 진동 먼저와 오디오 포커스 3초, fail-open, 헤드업, 화면 꺼짐 진동), ADR 0014·0015·0017(울림 화면 D, 울림 방식, 알람음).
- 매니페스트 진입점 [사실, `androidApp/src/main/AndroidManifest.xml`]: `.MainActivity`(App Links `/invite`·`/pair`), `.engine.AlarmActivity`, `.engine.AlarmReceiver`·`AlarmActionReceiver`·`RecoveryReceiver`
  (BOOT_COMPLETED, LOCKED_BOOT_COMPLETED, USER_UNLOCKED, MY_PACKAGE_REPLACED, TIME_SET, TIMEZONE_CHANGED, 정확 알람 권한 변경), `.engine.AlarmRingingService`(systemExempted|mediaPlayback), `.net.LarmuMessagingService`.
- 저장 위치 [사실]: 원장 `ledger.db`(SQLDelight), DE 파일(AtomicFile, device-protected), SharedPreferences 여러 개(세션·설치 ID, `larmu.app_settings`, DE 설정, 푸시, 동기화), 알림 채널 `alarm_ringing_v1`·`alarm_ringing_shown_v1`·`alarm_limited_v1`·`alarm_limited_sound_v1`·`alarm_limited_vibrate_v1`.
- 멀티플랫폼 때문에 생긴 우회(새 앱에서는 생기지 않는다): Compose MP 리소스(중국어 script 한정자 없음, 앱별 언어 직접 적용, assets 읽기와 DE 검사), UI 포트 27개, 직접 만든 화면 이동, 데스크톱 JVM에서 도는 UI 테스트.

---

## 2. 새 Android 앱

### 2.1 위치

**저장소 최상위 `android/`에 독립 Gradle 빌드**(자체 `settings.gradle.kts`, wrapper, 버전 카탈로그)를 둔다. Android Studio 새 프로젝트 템플릿과 같은 모양이다.

| 안 | 장점 | 단점 |
|---|---|---|
| **`android/` 독립 빌드** | 빈 프로젝트에서 시작한다는 결정과 맞다. KMP 플러그인·`enableAndroid` 플래그·`:shared` 의존이 들어올 길이 없다. 옛 `androidApp`과 `shared/*`를 지울 때 새 앱 빌드가 흔들리지 않는다. 버전(AGP·Kotlin·Compose)을 따로 올린다 | Gradle 빌드가 둘(CI 잡 따로, 카탈로그 중복) |
| 지금 빌드의 새 모듈(`:androidNext`) | CI·카탈로그 공유 | 루트 빌드의 KMP 설정과 플래그를 물려받고, 실수로 `:shared`를 의존해도 빌드가 막지 않는다 |

`android/` 안의 모듈 (Now in Android 구성을 1인 규모로 줄임, [nowinandroid](https://github.com/android/nowinandroid), [모듈화 가이드](https://developer.android.com/topic/modularization)):

| 모듈 | 내용 | 의존 |
|---|---|---|
| `:core:logic` | **순수 Kotlin/JVM**. 회차 계획, 회차 ID(UUIDv5), 지연 복구, 대사(reconcile), 멤버 reducer, 동의·스누즈 게이트, revision·epoch, 프로토콜 코덱. fixture 러너가 여기 있다 | kotlinx-datetime, kotlinx-serialization만. Android SDK 없음 |
| `:core:data` | Room(원장·outbox), DataStore, Retrofit API, 리포지토리, 옛 앱 데이터 가져오기 | `:core:logic` |
| `:core:alarm` | 알람 핵심: AlarmManager 예약, 수신기, 울림 FGS, 울림 Activity, DE 사본, 부팅·시간 변경 복구, WorkManager 대사 | `:core:logic`, `:core:data` |
| `:core:designsystem` | 테마·토큰(`tokens.json` 생성물)·공용 컴포넌트·글꼴 | — |
| `:feature:*` | 오늘, 편집, 함께(그룹), 기록, 설정, 시작·로그인, QR 승인 | 위 core |
| `:app` | `Application`, Hilt 루트, 내비게이션 그래프, 매니페스트 | 전부 |

`:core:logic`을 Android 모듈이 아닌 JVM 모듈로 두는 이유: fixture 러너와 단위 테스트가 Robolectric 없이 빠르게 돌고, Android SDK가 로직에 섞이지 않게 빌드가 막는다.

### 2.2 같은 패키지명·서명으로 업데이트되게

| 항목 | 방법 |
|---|---|
| 패키지 | `applicationId = "app.larmu"`, debug는 지금과 같은 `.debug` 접미사 |
| 서명 | 지금 릴리스 키(`-PlarmuKeystore`, 기본 `~/.larmu-secrets/keystore.properties`, ADR 0027). Play 앱 서명 키도 같은 키라 Play·직접 전달 모두 업데이트로 깔린다. `assetlinks.json`·Firebase 지문은 그대로 |
| 버전 | `versionCode`는 옛 앱이 낸 값보다 크게. 0.2.3 = 7, 0.2.4 준비분 = 8 [사실]. 새 앱은 예를 들어 0.3.0 = 100부터(옛 앱 긴급 수정이 9~99를 쓸 수 있게) |
| 개발 중 나란히 설치 | 실기기에서 옛 앱과 함께 쓰려고 개발 빌드에 `app.larmu.next`(debug `app.larmu.next.debug`)를 쓴다. Firebase에 그 앱 ID를 따로 등록하거나 FCM 없이 빌드. 업데이트 시험(R5)부터는 `app.larmu`로 |
| 매니페스트 진입점 | **옛 클래스 이름을 그대로 둔다**: `app.larmu.MainActivity`, `app.larmu.engine.AlarmReceiver`·`AlarmActionReceiver`·`RecoveryReceiver`·`AlarmRingingService`·`AlarmActivity`. AlarmManager 예약은 앱 업데이트 뒤에도 남고 옛 컴포넌트 이름을 가리킨다. 홈 화면 바로가기도 런처 Activity 이름에 묶인다. 이름을 지키면 업데이트 직후 울릴 예약이 빈 곳으로 가지 않는다. 그래도 `MY_PACKAGE_REPLACED`에서 전부 다시 대사한다 |
| 알림 채널 | 채널 ID를 그대로 쓴다(사용자가 채널별로 바꾼 소리·중요도가 남는다) |
| 권한 | `USE_EXACT_ALARM`(API 33+)·`SCHEDULE_EXACT_ALARM`(32 이하)은 업데이트 뒤에도 유지된다. 매니페스트 권한 목록은 옛 앱과 같게 시작하고 줄일 때만 바꾼다 |
| 데이터 가져오기 | 첫 실행(그리고 `MY_PACKAGE_REPLACED`) 때 한 번: `ledger.db`를 **읽기 전용**으로 열어 정의·회차 상태·예약 원장·outbox·멱등 ID를 Room으로 옮기고, SharedPreferences의 **설치 ID·세션 토큰·기기 ID·epoch**, 앱 설정, DE 설정을 DataStore로 옮긴다. 완료 표시를 원자적으로 쓰고 그 전까지 옛 파일을 지우지 않는다(다시 실행해도 같은 결과). 실패하면 옛 파일을 남기고 서버 동기화로 복구하되, 로그인 안 한 로컬 알람이 있으면 실패를 화면에 알린다 |
| 설치 ID | 반드시 옛 값을 쓴다. 서버의 기기 행 재사용과 무료 기기 한도(PRD 7.1, 설치 멱등)가 여기에 걸린다 |
| 되돌리기 | Play는 `versionCode`를 내릴 수 없다. 옛 코드로 돌아가려면 옛 코드를 더 큰 `versionCode`로 다시 내야 하고, 새 앱이 쓴 Room DB를 옛 앱이 읽지 못한다. 그래서 가져오기는 옛 `ledger.db`를 지우지 않고 남겨 둔다(옛 코드 재출시 때 그 시점 데이터로 돌아감, 그 뒤 변경은 서버 동기화로) |

### 2.3 스택

| 영역 | 선택 | 근거 |
|---|---|---|
| UI | Jetpack Compose(Compose BOM) | 사용자 결정 |
| 화면 이동 | Navigation Compose(타입 안전 경로) | 사용자 결정. 예측형 뒤로는 시스템 기본 애니메이션을 쓴다 |
| 상태 | ViewModel + `StateFlow`, `collectAsStateWithLifecycle` | 공식 아키텍처 가이드([Guide to app architecture](https://developer.android.com/topic/architecture)) |
| DI | Hilt(+ `hilt-work`). 수신기·서비스는 `@AndroidEntryPoint` | 사용자 결정. **규칙**: Direct Boot 중(잠금 해제 전)에도 `Application`과 Hilt 그래프가 만들어지므로, 싱글턴 생성자에서 자격 증명 암호화 저장소(일반 DataStore·Room)를 열지 않는다. DE 경로가 쓰는 의존은 device-protected 저장소만 쓴다 |
| 로컬 DB | **Room** | Jetpack 표준, 컴파일 시 SQL 검사, `Flow` 쿼리, 마이그레이션 시험 도구(`MigrationTestHelper`), 내보낸 스키마 JSON으로 리뷰. 원장의 CAS는 `@Transaction`과 조건부 `UPDATE … WHERE revision = ?`로 쓴다. Now in Android도 Room을 쓴다 |
| DE 사본 | device-protected 저장소의 작은 파일(DataStore 또는 AtomicFile) | Room 파일은 자격 증명 저장소에 두고, 잠금 해제 전 울릴 최소 정보만 DE에 둔다(옛 앱과 같은 원칙, PRD 6.3.7) |
| 설정 | Jetpack DataStore(Preferences) | SharedPreferences 대체로 공식 권장 |
| 네트워크 | **Retrofit + OkHttp + kotlinx-serialization 변환기** | Android에서 가장 널리 쓰는 HTTP 조합. Now in Android도 같다. 인터셉터로 세션·재인증·`ApiStatus` 판정을 한곳에 둔다 |
| 실시간 | OkHttp `okhttp-sse` | 서버 SSE를 앞에 있을 때만 연결(PRD 6.2) |
| 백그라운드 | WorkManager | 대사·outbox 재시도·동기화(PRD NFR-010) |
| 푸시 | Firebase Cloud Messaging | 지금 서버 계약 그대로 |
| 로그인 | Credential Manager + Google ID 토큰 → 서버 | 옛 앱과 같은 흐름. GMS 없는 기기(J2 Pro)에서는 로그인 불가를 알리고 로컬 알람은 그대로 |
| QR | CameraX + zxing-core | GMS 없이 동작(옛 앱과 같음) |
| 문자열 | `res/values*/strings.xml`(+`plurals`), `ui-contract` 생성기가 `android/`로 출력 | 사용자 결정. 원본은 `ui-contract/i18n/strings.json` 하나(ADR 0006 원칙). 중국어는 `values-b+zh+Hans`·`b+zh+Hant`, 앱별 언어는 `locales_config` + `AppCompatDelegate.setApplicationLocales` |
| 토큰·글꼴 | `tokens.json` → Kotlin 상수 생성, Pretendard `res/font` | 생성기 검사(`check-tokens.mjs`) 유지 |
| 테스트 | JUnit, Robolectric + Compose UI test, Room `MigrationTestHelper`, Hilt testing, 계측 테스트(에뮬레이터) | CI는 호스트 테스트, 계측 APK는 빌드만(지금과 같은 방식) |

### 2.4 옛 앱과 기능이 같아질 때까지

기능 기준은 PRD 3.2 FR 목록과 옛 앱 0.2.x 동작이다. 단계마다 `android/`만 바뀌므로 따로 병합한다. 옛 앱은 그동안 계속 배포 대상이다. 규모 S(1~2일)·M(3~5일)·L(1~2주)·XL(2주+) [추정].

| 단계 | 내용 | 통과 조건 | 규모 |
|---|---|---|---|
| **R0** | 빈 프로젝트, 모듈 뼈대, Hilt, CI 잡(`android/` 빌드·테스트), 생성기의 Android `res`·토큰 출력 | CI 초록, 빈 앱 설치 | M |
| **R1** | `:core:logic` + fixture 러너. 3.3절 매니페스트의 Android 대상 스위트 전부 | **해당 fixture 전부 통과(차단)** | XL |
| **R2** | 로컬 알람(로그인 없이): 편집·저장, 예약, 울림 FGS·울림 화면, 스누즈·해제, DE, 부팅·시간 변경 복구, 지연 복구, 권한 안내·제한 알림 | 2.5절 실기기 매트릭스 A(로컬) | XL |
| **R3** | 계정: 로그인, 기기 등록·한도, 동기화(스냅샷·cursor·SSE), outbox·멱등, FCM, 세션 철회, 기기 목록 | Go 서버(전환 뒤, server-go-plan 5.1)에 대해 계약 시험 + 실기기 B | L |
| **R4** | 그룹·초대·동의·원격 행동·현황·기록, 권리(내보내기·삭제), QR 승인, 언어·설정·알람음, 시작 화면·법률 문서 링크 | 기능 대조표 전부, 실기기 C | XL |
| **R5** | 옛 앱 데이터 가져오기(2.2절), 옛 앱 위 업데이트 시험 | 실기기 D(업데이트) | M |
| **R6** | 기능 대조 리뷰, Play 비공개 테스트 트랙과 직접 전달 APK로 베타, 단계적 출시 | 베타 기간 동안 울림 실패·크래시 0건 보고, 출시 차단 조건(3.4) 충족 | L |
| **R7** | 옛 `androidApp` 삭제(6절 일정) | 새 앱 전면 출시 뒤 되돌림 기간 경과 | S |

### 2.5 실기기 검증 계획

기기: S24+(Android 17), A40(Android 11), IMUZ K11(Android 15 AOSP), J2 Pro(LineageOS Android 11, GMS 없음, USB). 보조: redroid 15·공식 에뮬레이터.
결과는 `docs/android-next-verification.md`(새 문서)에 기기·OS·빌드·시각·증거(울림 로그, 화면 녹화)를 적고, CI·에뮬레이터 결과와 나눠 적는다(AGENTS.md).
새 앱은 디버그 빌드에 **울림 기록 화면**(예약 시각, 실제 오디오·진동 시작 시각, 지연, 경로)을 두어 측정한다.

| 묶음 | 시나리오 | 확인 | 기기 |
|---|---|---|---|
| A 로컬 | 정시 울림(소리·진동·소리만), 잠금 화면, 화면 꺼짐, 무음·DND·음량 0, 정확 알람 권한 회수(API 32 이하 경로), 알림 권한 거부 | 5초 안 시작(PRD 1절 SLI), 제한 표시 | 4대 |
| A Doze | `adb shell dumpsys deviceidle force-idle` 뒤 울림, 밤새 충전기 없이 둔 뒤 아침 울림, 삼성 배터리 최적화 기본값 | 정시, 대사 기록 | 4대(Doze는 S24+·A40 우선) |
| A 부팅 | 재부팅 뒤 **잠금 해제 전** 울림(DE), 해제 뒤 원장 대사, 재부팅 중 지난 회차(10분 안 지연 울림, 그 뒤 놓침) | ADR 0016 지연 복구 | 4대 |
| A 시간대·시계 | 시간대 수동 변경(서울↔LA·카트만두), 시계 앞뒤로 옮기기, DST 경계 회차(시간대 바꿔 재현) | 회차가 IANA 계획대로, 중복·누락 없음 | 4대 |
| B 계정 | 로그인, 다른 기기에서 해제 → 이 기기 정지(FCM), 오프라인 해제 → 재연결 뒤 전송, 세션 철회 | 원격 정지·ACK | S24+·A40·K11(GMS), J2 Pro는 로그인 불가 안내와 로컬 동작만 |
| C 기능 | 기능 대조표 순회, 언어 전환(ko·en·ja), 글꼴 200%, TalkBack | 화면·문구 | S24+·A40 |
| D 설치 | (1) 옛 앱 0.2.x에 알람·로그인 상태로 새 앱 **업데이트**: 설치 ID·세션·알람 유지, 업데이트 직후 다가오는 회차 울림. (2) 삭제 후 **재설치**: 로컬 알람 없음, 로그인하면 서버에서 복구, 같은 기기로 인식되는지. (3) 업데이트 중 울리는 중이던 회차 | 데이터 이전·기기 한도 | 4대 |

---

## 3. 알람 로직: 플랫폼별 구현과 fixtures

### 3.1 구성

| 구현 | 언어 | 위치 | 비고 |
|---|---|---|---|
| 서버 | Go(전환 전까지 Kotlin) | `server-go/internal/domain`(전환 전 운영은 `shared`) | [server-go-plan](server-go-plan.md) |
| 새 Android | Kotlin | `android/core/logic` | `:shared`를 의존하지 않는다 |
| iOS·macOS | Swift | `apple/LarmuKit`(Swift 패키지) | 4절 |
| 리눅스·윈도우 | TypeScript | Electron 메인 프로세스 | 5절, ADR 0032 |
| 옛 Android·데스크톱 0.1.x | Kotlin | `shared/*` | 퇴역까지 유지(6절) |

위험(한 번만 적는다): 같은 계산이 여러 언어로 나뉘면 구현끼리 어긋날 수 있고, 이 저장소의 이전 앱(Flutter, Dart와 Kotlin 두 벌)이 그렇게 실패했다(PRD 6.1·12절). fixture가 덮지 못한 경로의 차이는 CI가 잡지 못하며, 도메인 규칙을 바꿀 때마다 모든 구현과 fixture를 함께 고쳐야 한다.

### 3.2 fixture 형식은 언어 중립인가 (확인 결과)

**형식은 언어 중립이다** [사실, 19개 파일 확인]:

- UTF-8 JSON. 시각은 ISO-8601 UTC(`2026-10-13T07:00:00Z`), 시간대는 IANA 이름, 벽시계는 `"07:00"`·`LocalDateTime` 문자열, enum은 대문자 문자열로 wire 프로토콜과 같다(`DISMISS`, `SNOOZE`, `REGISTER`, `LATE_RING` …).
- 64비트 정수(epoch 등)는 decimal-string(`"sessionEpoch": "4"`)이라 JS·Swift에서도 정밀도 손실이 없다.
- 일부 기대값은 Kotlin과 따로 쓴 Python `tools/reference.py`(zoneinfo, uuid, hashlib)가 만든다(`wallTimeToUtc`, `plan`, `occurrenceId`, `sha1`, `consentMatrix`, `protocol`). 나머지는 손계산.
- Gradle `generateFixtures`의 hex 임베드는 Kotlin/Native용 전달 방식일 뿐 형식이 아니다.

**고쳐야 할 점** [사실]:

| 문제 | 내용 | 조치 |
|---|---|---|
| 의미가 코드에만 있음 | `ops`·`steps`·`event`·`check` 이름(`applyServer`, `revokeSettled`, `grantLocally`, `ringStarted`, `localAction` …)과 각 `check` 필드의 뜻이 Kotlin 러너(`shared/conformance`, 1,059줄)에만 정의돼 있다 | **`shared/fixtures/SPEC.md`**: 스위트마다 입력 필드, 연산, 판정 규칙, 허용 오차. R1·I2 전에 쓴다 |
| 숫자 표기가 섞임 | 같은 종류 값이 숫자(`"version": 1`)와 문자열(`"sessionEpoch": "4"`)로 섞이고 Kotlin 러너는 둘 다 받는다(`jsonPrimitive.content`) | SPEC에 필드별 타입을 적고, 엄격한 디코더(Swift `Codable`)를 쓰는 러너는 느슨하게 읽거나 fixture를 정리 |
| 데이터가 Kotlin 안에 있음 | `sunTimes`는 위치 없는 경우 `zone.tab` 대표 좌표를 쓰는데 그 표가 `shared/.../ZoneCoordinates.kt`(생성물)에 있다 | 표를 언어 중립 데이터(예: `shared/fixtures/data/zone-coordinates.json` 또는 `ui-contract`)로 빼고 각 구현이 같은 표를 쓴다 |
| Kotlin 사정용 스위트 | `stringEscaping`(Kotlin 코드 생성 이스케이프), `sha1`(공통 코드의 자체 SHA-1) | 구현이 자체 SHA-1·UUIDv5를 쓰면 적용, 아니면 "해당 없음(이유)" |
| 플랫폼 전용 항목 | `sound.json`의 `resourcePath`(데스크톱 자원 경로), `resolve`(시스템 알람음 유무) | 플랫폼별 항목은 SPEC에서 적용 대상을 표시 |
| 단말 tzdb | 호스트 JVM 테스트는 호스트 tzdb를 쓴다(fixtures README) | 단말 판정은 실기기·시뮬레이터에서 따로(3.4) |

### 3.3 러너 위치와 매니페스트

| 러너 | 위치 | 실행 | fixture 읽는 법 |
|---|---|---|---|
| 서버 | Go: `server-go/internal/domain/conformance_test.go`(server-go-plan 3.1). Kotlin 서버가 있는 동안은 `shared/conformance` + `SharedConformanceTest.kt`도 | CI Go 잡(+ 전환 전 JVM 잡) | 디렉터리 직접 읽기 |
| 새 Android | `android/core/logic/src/test/.../FixtureConformanceTest.kt` | CI `android/` 잡(호스트 JVM) | Gradle이 저장소의 `shared/fixtures` 경로를 시스템 속성으로 넘기고 테스트 입력으로 선언 |
| 새 Android(단말) | `android/core/logic` 계측 테스트 또는 디버그 빌드의 자체 판정 화면 | 실기기 4대(출시 전) | fixture를 assets로 복사 |
| Swift | `apple/LarmuKit/Tests/LarmuKitTests/FixtureConformanceTests.swift` | CI macOS 잡(`swift test`, 시뮬레이터) | `#filePath` 기준 상대 경로로 `shared/fixtures` |
| TS(데스크톱, 채택 시) | 데스크톱 패키지의 vitest | CI 웹·데스크톱 잡 | 디렉터리 직접 읽기 |

각 러너는 **매니페스트**(스위트 → `적용`/`해당 없음: 이유`)를 갖는다. fixture 디렉터리에 매니페스트에 없는 파일이 있거나, 매니페스트의 스위트 파일이 없거나, `적용` 스위트의 케이스가 하나라도 실행되지 않으면 실패한다(지금 서버 테스트의 "fixture set and runners differ" 검사를 모든 러너로).

적용 표(제안, SPEC 작성 때 확정):

| 스위트 | 서버 | Android·Swift | TS 데스크톱 |
|---|---|---|---|
| wallTimeToUtc, plan, occurrenceId, recovery, reconcile, memberReducer, revision, protocol, snoozeGate, consentMatrix | 적용 | 적용 | 적용 |
| consent, reconsent, draft, merge, succession, sound | 서버 쪽 규칙만(fan-out, 승계, 정책) | 단말 쪽 규칙(임시 동의, 초안, 3-way 병합, 소리 해석) | 단말 쪽 |
| sunTimes | 해당 없음 | 적용(편집 다이얼) | 화면이 쓰면 적용 |
| sha1, stringEscaping | 구현에 따라 | 구현에 따라 | 구현에 따라 |

R1 반영(2026-12-21, 브랜치 `android-r1`): 새 Android 러너와 매니페스트 `android/core/logic/fixture-manifest.json`. 적용은 SPEC 7.4 단말 열 그대로이고, `sunTimes`·`sha1`·`stringEscaping`도 적용, `sound` `resourcePath`(데스크톱 자원 경로)는 제외. "새 Android(단말)" 행(실기기 판정)은 출시 전(R6 전)에 한다.

### 3.4 출시 차단 조건

어느 구현이든 아래를 모두 만족해야 그 플랫폼을 출시한다.

1. 출시 커밋의 CI에서 그 구현의 러너가 매니페스트의 `적용` 스위트를 전부 통과한다.
2. 매니페스트와 fixture 목록이 일치한다(3.3).
3. `shared/fixtures`나 `SPEC.md`를 바꾸는 커밋은 **모든** 러너가 통과해야 병합한다. CI는 브랜치 push마다 전부 돌므로(AGENTS.md CI 흐름) 경로 필터를 걸지 않는다.
4. 기대값은 fixture에 손으로 쓰거나 `reference.py`처럼 별도 구현으로 만든다. 어느 한 구현의 출력을 기대값으로 복사하지 않는다(버그가 기대값이 된다).
5. 단말 tzdb: Android는 실기기 4대에서 단말 판정, iOS는 시뮬레이터(CI)와 TestFlight 실기기의 디버그 자체 판정으로 `wallTimeToUtc`·`plan`을 확인한다.
6. 계획 알고리즘 버전(`planAlgorithmVersion`)을 올리려면 모든 구현과 fixture가 같은 변경에 들어 있어야 한다. 서버가 모르는 버전을 보내는 클라이언트는 기존 계약의 복구 경로를 따른다(ADR 0005).
7. 통과는 계산 일치일 뿐이다. 실제 울림은 실기기 매트릭스로 따로 승인한다(AGENTS.md "예약 성공을 실제 울림으로 보고 금지").

### 3.5 서버

서버는 Go로 새로 쓴다. 기능 전수, Go 구성, 동등성 보증(Go fixture 러너, 두 서버 블랙박스 비교, 계약 골든, 실서버 스모크), 전환·롤백, 단계, Kotlin `server/`·`shared` 정리 시점은 [server-go-plan](server-go-plan.md)에 있다.
이 문서와 맞물리는 점: 출시 차단 조건(3.4)을 Go 서버에도 그대로 적용하고, `shared/fixtures/SPEC.md`는 Go·Android·Swift 러너가 함께 쓴다. 새 Android 앱의 서버 통합(R3)은 Go 전환 뒤에 한다(server-go-plan 5.1).

---|---|
| DB | PostgreSQL, Flyway 마이그레이션 `V1`~`V13` 12개(`V10` 없음, `server/src/main/resources/db/migration`), Exposed·HikariCP |
| 서버 도메인 | `shared`(domain·protocol) 사용, 서버 쪽 fixture 판정 |
| API 계약 | `/api/v1/...`, `/api/health`, SSE, 상태 판정 `ApiStatus` |
| 계약 테스트 | `WebContractTest`가 쓴 골든을 웹 `pnpm -C web test:contract`가 대조, 앱 쪽은 클라이언트 계약 테스트 |
| 푸시 | Firebase Admin Java SDK → FCM(HIGH/NORMAL, payload 3,500B 경계) |
| 워커 | 같은 프로세스의 전달 워커(NOTIFY + `SKIP LOCKED`) |
| 운영 | oracle-test3 Compose 프로젝트 `letsalarm`, Caddy, 서버 이미지 amd64·arm64, 백업·복구(ADR 0009·0010) |

---

## 4. iOS·macOS (Swift)

| 항목 | 내용 |
|---|---|
| 위치 | 저장소 최상위 `apple/`: Xcode 프로젝트(iOS·macOS 대상, SwiftUI 공유 코드 + 플랫폼 파일), 로직은 Swift 패키지 `apple/LarmuKit` |
| 로직 | `LarmuKit`이 계획·회차 ID·복구·대사·reducer·동의·프로토콜을 Swift로 구현, 3.3절 러너 통과 |
| 화면 | SwiftUI, `@Observable`, `NavigationStack`, Swift Concurrency. iOS 26+(PRD FR-023) |
| 원장 | 로컬 SQLite 원장. 라이브러리는 착수 때 정함(7절 D6) |
| 네트워크 | URLSession(+ SSE 직접 파싱), 앞에 있을 때만 SSE(PRD 6.2) |
| 알람(iOS) | AlarmKit(iOS·iPadOS 26+, [AlarmKit](https://developer.apple.com/documentation/alarmkit), [WWDC25 230](https://developer.apple.com/videos/play/wwdc2025/230/)). 시스템 행동은 AppIntent → 원장·outbox |
| 알람(macOS) | AlarmKit 문서상 대상은 iOS·iPadOS·Mac Catalyst이고 네이티브 macOS는 없다 [사실, 위 문서]. 실행 중·깨어 있을 때 최선 노력(앱 안 타이머 + UserNotifications + 소리, ADR 0025 원칙) |
| 인증 | Google Sign-In → 서버(옛 Android와 같은 흐름), 토큰은 Keychain |
| 푸시 | FCM → APNs, silent push 미수신을 동기화 성공으로 세지 않음(PRD 6.4) |
| 문구·토큰 | `ui-contract` 생성기에 String Catalog(`.xcstrings`)와 Swift 토큰 출력 추가 |
| 빌드 | Mac·iPhone 없음(PRD 6.5). 공개 저장소는 GitHub 표준 호스트 러너가 무료이고 macOS 26·Xcode 26 이미지가 정식이다([GitHub-hosted runners](https://docs.github.com/en/actions/reference/runners/github-hosted-runners), [macOS 26 GA](https://github.blog/changelog/2026-02-26-macos-26-is-now-generally-available-for-github-hosted-runners/)). 컴파일·시뮬레이터 테스트·fixture 판정은 CI로 된다 |
| 서명·실기기 | Apple 개발자 계정(US$99/년), 인증서는 GitHub 비밀. 알람 신뢰성은 시뮬레이터로 승인하지 않는다(PRD 9.1): iOS 26+ iPhone 또는 TestFlight 참여자 필요. AlarmKit이 iOS 26.2에서 울리지 않았다는 보고가 있어([Apple 포럼](https://developer.apple.com/forums/thread/809398)) OS 버전별로 본다 |

단계(제안): **I0** `apple/LarmuKit` + Swift 러너(CI macOS 잡, 계정·기기 불필요) → **I1** Apple 계정, AlarmKit 스파이크 1~2주(PRD 6.5) → **I2** SwiftUI 뼈대·로그인·목록 → **I3** 예약·울림·outbox·동기화·그룹, TestFlight 베타 → **M1** macOS.
착수 시점은 7절 D7.

---

## 5. 리눅스·윈도우 재검토와 맞물리는 부분

[desktop-platform-review](desktop-platform-review.md)의 권장안(2026-12-21 채택, ADR 0032, PoC 먼저, Android·Go 뒤 착수): 웹 v4 React 화면 + Electron, 울림 엔진은 메인 프로세스의 TypeScript, OS 오디오, 0.1.x와 같은 패키지 이름·저장소로 업그레이드. 이 계획과 맞물리는 것만 적는다.

| 맞물림 | 내용 |
|---|---|
| 로직 구현 수 | 권장안이 채택되면 TS가 네 번째 클라이언트 구현이 된다(서버, Android, Swift, TS). 그 문서도 `shared/fixtures`를 TS와 기존 JVM 양쪽에서 판정하고 불일치를 CI 실패로 둔다고 적었다(4절 4항) → **3.2절 SPEC과 3.3절 매니페스트 방식을 함께 쓴다** |
| 문서의 전제 | 그 문서는 "서버 Kotlin과 `shared`를 규칙 기준으로 유지"를 전제로 했다. 서버가 Go로 바뀌므로 기준은 Kotlin 코드가 아니라 **fixture와 SPEC**이 된다 |
| PRD 예외 | 그 문서는 TS 포팅을 "공통 로직 1벌"의 예외로 적었다. 이 계획(ADR 0031)이 그 원칙 자체를 바꾸므로 예외가 아니라 일반 규칙이 된다 |
| 데이터 이전 | 데스크톱 0.1.x의 `larmu.db`(SQLDelight)·설치 ID·세션 이전은 Android의 2.2절과 같은 원칙(읽기 전용 가져오기, 설치 ID 유지, 완료 표시, 옛 파일 보존) |
| 서버 계약 | 데스크톱 QR(`POST /pairings`), SSE, 기기 유형 `DESKTOP`은 Go 서버도 그대로 지킨다(`/api/v1` 고정). PKCE loopback은 데스크톱 앱이 Google과 직접 하므로 서버 기능이 아니다 |
| 문구·토큰 | `ui-contract` 생성물: Android `res`, Apple String Catalog, 웹(데스크톱 화면도 웹 v4면 웹 생성물). Compose 리소스 출력은 Compose 데스크톱이 남을 때만 |
| `shared/ui`·`desktopApp` | Electron이면 데스크톱 0.1.x 사용자 이전이 끝난 뒤 지운다. Compose 유지면 데스크톱 전용으로 남긴다(6절) |
| macOS | 데스크톱 재검토 범위 밖, Swift(4절) |

---

## 6. 옛 모듈 정리 일정

지금부터 아래 모듈은 **동결**한다: 새 기능을 넣지 않고 옛 Android 0.2.x·데스크톱 0.1.x의 울림·보안·서버 계약 대응 수정만 한다.

| 모듈 | 지금 쓰는 곳 | 지우는 조건 | 방법 |
|---|---|---|---|
| `androidApp` | 옛 Android | 새 앱(R6) 전면 출시 + 되돌림 기간(7절 D9) 경과 | 마지막 커밋에 태그(`android-legacy-final`)를 달고 폴더·CI 잡·APK 검사 삭제 |
| `shared/ui` | 옛 Android, 데스크톱 | `androidApp` 삭제 **그리고** 데스크톱 결정이 Compose가 아님(이전 완료) | 삭제. 데스크톱이 Compose로 남으면 `desktopApp` 아래로 옮겨 데스크톱 전용 |
| `shared/appcore` | 옛 Android, 데스크톱 | `shared/ui`와 같음 | 같음 |
| `shared/engine` | 옛 Android, 데스크톱 | `shared/ui`와 같음 | 같음 |
| `shared/client` | 옛 Android, 데스크톱 | `shared/ui`와 같음(서버는 안 씀) | 같음 |
| `shared/storage` | 옛 Android, 데스크톱 | `shared/ui`와 같음 | 같음. 새 앱 R5의 가져오기는 옛 스키마를 SQL로 직접 읽으므로 이 모듈에 의존하지 않는다 |
| `desktopApp` | 데스크톱 0.1.x | 데스크톱 결정 + 새 데스크톱으로 0.1.x 이전 완료 | 삭제(apt·rpm 저장소는 ADR 0026에 따라 새 패키지로) |
| `shared`(domain·protocol) + `conformance` | Kotlin 서버(전환 전), 위 모듈들 | Kotlin 서버 삭제 **그리고** 위 옛 모듈 삭제 | 삭제(server-go-plan 6절) |
| Kotlin `server/` | 운영 서버(Go 전환 전) | Go 전환 + 관찰 4주 | 태그 후 삭제, `server-go/` → `server/`(server-go-plan 6절) |
| `shared/fixtures` | 모든 러너 | 지우지 않는다 | 이름을 `fixtures/`(최상위)로 옮길지는 선택 |

CI·문서는 지우는 커밋에서 함께 고친다(AGENTS.md 검증 목록, `ci.yaml` 잡, 경계 검사 `checkUiBoundary`·`checkEngineBoundary`·`checkAppcoreBoundary`·`checkDesktopBoundary`·`checkReleaseApkBoundary`).

---

## 7. 문서 개정

### 7.1 ADR

| ADR | 처리 | 시점 |
|---|---|---|
| 0002 기술 스택 | **0031로 대체**(공통 로직 한 벌 → 플랫폼별 구현 + fixture, 화면은 네이티브, 서버 Kotlin Ktor·Exposed → Go) | 0031 채택 때 |
| 0003 모듈 경계 | **해당 부분을 0031이 대체**: "`shared` 도메인을 플랫폼에 복제하지 않는다", "Android와 데스크톱은 엔진·계정·동기화·화면 모델을 같은 코드로", `shared/ui`·`appcore`·`engine`·`client`·`storage`가 앱의 기반이라는 줄. 서버 경계·`ApiStatus` 하나·"예약 성공을 울림으로 보고 금지"는 남는다. `android/`·`apple/` 모듈 경계는 R0·I0 때 새 ADR | 0031 채택 때(부분), R0(→ 0034)·I0(새 경계) |
| 0006 UI 계약 | 새 ADR로 대체: 원본 그대로, 생성물을 Android `res`·Apple String Catalog·웹으로, "공통 Compose 화면" 삭제 | R0(→ 0033) |
| 0016 Android 정책 | 유지. 새 앱이 같은 정책을 다시 구현한다 | — |
| 0018 다국어 | 중국어 지역 흉내 규칙을 새 앱에서 바꾸면 대체 | R4 |
| 0025 데스크톱 | 데스크톱 결정 ADR이 대체 | 데스크톱 결정 때 |
| 0027 릴리스 APK | 유지(같은 키). versionCode 줄만 새 앱 값으로 이어 적음 | R6 |
| 0005 프로토콜 호환 | 유지(`/api/v1`·wire 고정, Go 서버도 따름) | — |
| 0009 배포 원칙 | 유지. Go 전환 때 `migrate`(Flyway CLI 일회성) 서비스와 메모리 상한을 운영 기록에 적음 | Go 전환 때 |

반영(2026-12-21): [0031](adr/0031-native-apps-with-per-platform-logic.md)·[0032](adr/0032-desktop-electron.md) 채택, 0002·0025 대체됨, 0003·0006 일부 대체됨, [ADR 색인](adr/README.md) 갱신. 0030은 `precommit` 브랜치(미병합)가 쓰고 있다.
R0 반영(2026-12-21, 브랜치 `android-r0`): [0033](adr/0033-ui-contract-platform-outputs.md)이 0006을 대체(원본 그대로, 생성물을 Android `res`·Apple String Catalog·웹으로), [0034](adr/0034-android-app-modules.md)가 `android/` 빌드와 모듈 경계.

### 7.2 AGENTS.md에서 바뀔 줄 (2026-12-21: 모듈 지도의 지위·동결 표시·예정 폴더는 반영, 검증 명령은 폴더가 생길 때. R0에서 `android/` 줄·검증 목록·CI 잡 반영)

| 지금 | 바뀐 뒤 | 시점 |
|---|---|---|
| `shared/domain: UI/OS 비의존 공통 시간·회차·reducer·epoch·프로토콜. 플랫폼에 복제 금지.` | `shared/domain: Go 전환 전 Kotlin 서버와 옛 앱이 쓰는 Kotlin 도메인. 새 앱은 의존하지 않고 각자 구현하며, 일치는 shared/fixtures 러너로 판정(ADR 0031).` | 0031 채택 |
| `fixtures: shared/fixtures가 모든 플랫폼 공통 입력 원본. …` | `fixtures: 모든 구현(서버, android/, apple/, 데스크톱)의 공통 입력 원본. 의미는 shared/fixtures/SPEC.md, 각 러너는 매니페스트로 적용 스위트를 선언하고 목록이 다르면 실패.` | SPEC 작성 |
| (없음) | `android/: 새 Android 앱(독립 Gradle 빌드). Compose, Navigation Compose, ViewModel, Hilt, Room, Retrofit, strings.xml. applicationId app.larmu, 릴리스 키 ADR 0027. :shared 의존 금지. 알람 정책은 ADR 0016.` | R0(반영) |
| `androidApp: …`, `shared/ui: …`, `shared/engine(M10): …`, `shared/appcore(M10): …`, `shared/client: …`, `desktopApp(M10): …` | 각 줄 앞에 `동결(ADR 0031): 옛 앱용, 수정만.` 삭제 때 줄도 삭제 | 0031 채택 / 6절 |
| (없음) | `apple/: iOS·macOS SwiftUI 앱과 Swift 로직 패키지 LarmuKit. 검증은 CI macOS 잡.` | I0 |
| 검증 목록 | `android/` 빌드·테스트(`android/gradlew -p android test assembleDebug`: 루트 `./gradlew`는 루트 빌드의 Gradle이라 `android/`의 wrapper를 쓴다), Swift `swift test`(CI macOS) 추가. 옛 모듈 명령은 삭제 때 뺌 | R0(반영), I0 |
| `server: shared 도메인 의존, …` | `server-go/: Go 서버(net/http, pgx+sqlc, slog). 스키마는 Flyway SQL 그대로(migrate 컨테이너), /api/v1 고정, 알람 로직은 internal/domain + fixture 러너.` Kotlin `server/`는 삭제 전까지 동결 | G1 / server-go-plan 6절 |

### 7.3 PRD (개정 17, 2026-12-21 반영)

| 위치 | 고칠 내용 |
|---|---|
| 머리말·1절 플랫폼 행 | 앱 로직은 KMP 공통 → 플랫폼별 구현 + 공통 fixture. 화면: Android Jetpack Compose, iOS·macOS SwiftUI, 리눅스·윈도우 결정 대기 |
| 4절(139·158행) | Compose Multiplatform 공유 UI 문장 삭제, 문구는 ui-contract에서 생성한 플랫폼 리소스 |
| 6.1 대안 표·"공통 로직 1벌" 문단·최종 스택 | 선정안을 "플랫폼별 네이티브 앱 + 플랫폼별 로직 + 언어 중립 fixture"로. "Android/Swift에서 계획 로직을 복제하지 않는다"를 "각 구현이 fixture 판정을 통과한다"로. 서버는 Go(net/http, pgx, Flyway SQL 유지, Firebase Admin Go SDK) |
| 6.2 컴포넌트 표 | shared 도메인 행을 Go 서버 도메인으로, SQLDelight 원장 행을 플랫폼별 원장(Android Room, Apple 미정)으로 |
| 6.3 | 회차 ID는 "서버·Android·iOS·Desktop이 같은 UUIDv5 규칙(fixture `occurrenceId`)으로" |
| 6.5 iOS·Desktop 행 | Swift 로직, macOS SwiftUI, 리눅스·윈도우 Electron(PoC 먼저) |
| NFR-012 | "KMP 공통 fixture가 서버 JVM/Android/iOS·Desktop에서 동일 결과" → "각 구현의 러너가 같은 fixture에서 동일 결과, 3.4절 출시 차단 조건". SQLDelight migration 검증 → 플랫폼별 DB 마이그레이션 검증 |
| 9.1 "KMP 동일성" 행 | "fixture 동일성(구현별 러너)", 단말 tzdb 판정 포함 |
| 10절 | M4 문구, 새 Android R0~R7, Go 서버 G0~G9, iOS I0~I3, macOS M1, 데스크톱 Electron PoC |
| 12절 부록 | "KMP shared 도메인+Compose UI" → "플랫폼별 구현 + 공통 fixture 판정" |

---

## 8. 사용자 결정 항목

**사용자 결정(2026-12-21): 모두 권장안.** 서버(Go) 쪽은 [server-go-plan](server-go-plan.md) 7절(S1~S10), 리눅스·윈도우는 [desktop-platform-review](desktop-platform-review.md) 6절과 ADR 0032.

| # | 결정 | 선택지 | 권장 | 이유 |
|---|---|---|---|---|
| D1 | 새 Android 앱 위치 | `android/` 독립 Gradle 빌드 / 지금 빌드의 새 모듈 | **`android/` 독립 빌드** | 빈 프로젝트, `:shared` 차단, 옛 모듈 삭제와 무관(2.1) |
| D2 | 옛 앱 유지 범위(재작성 동안) | 0.2.4 출시 후 울림·보안·서버 대응만 / 기능 계속 추가 | **0.2.4는 재개 때 그대로 내고, 그 뒤는 울림·보안·서버 계약 대응만** | 같은 기능을 두 앱에 넣지 않음 |
| D3 | 옛 앱 데이터 가져오기 범위 | 원장 전체 + 설치 ID·세션·설정 / 설치 ID·세션만(알람은 서버에서) | **원장 전체 + 설치 ID·세션·설정** | 로그인 안 한 로컬 알람이 서버에 없음 |
| D4 | 새 앱 디자인 기준 | 지금 화면(시안 A) 그대로 / 웹 v4 B2 적용 | **기능이 같아질 때까지 지금 화면, B2는 R6 뒤 비교** | 기능 대조와 디자인 변경을 섞지 않음(TASKS의 B2 결정 대기와 같은 순서) |
| D5 | fixture SPEC 작성 시점 | R1 전 / R1과 함께 | **R1 전(R0과 병행)** | Android·Swift·TS 러너가 같은 문서를 기준으로 |
| D6 | Apple 원장 라이브러리 | GRDB / SwiftData / Core Data | **I1 스파이크에서 결정(후보 GRDB: SQL 원장·마이그레이션·조건부 갱신을 직접 다룸, SwiftData는 Apple 기본이지만 그 제어가 약함)** [추정] | 원장 CAS·마이그레이션 요구 |
| D7 | iOS 착수 시점 | 지금 I0 / Android R4 뒤 / R6 뒤 | **I0(Swift 러너, CI만)은 SPEC 뒤 바로, I1 이후는 Android R6 뒤** | I0은 계정·기기 없이 되고 fixture 방식을 일찍 확인. 화면 작업 둘을 동시에 벌이지 않음 |
| D8 | Apple 계정 가입 | 지금 / I1 직전 | **I1 직전** | 연회비는 쓸 때부터 |
| D9 | 옛 `androidApp` 삭제 시점 | 새 앱 100% 출시 직후 / 4주 뒤 | **100% 출시 4주 뒤** | 옛 코드 재출시로 되돌릴 기간 |
| D10 | 새 앱 첫 버전 번호 | 0.3.0·versionCode 100 / 이어서 9 | **0.3.0, versionCode 100** | 옛 앱 긴급 수정용 번호를 남김 |
| D11 | macOS 울림 | 네이티브 macOS 최선 노력 / Mac Catalyst + AlarmKit | **네이티브 macOS 최선 노력, Catalyst는 M1 착수 때 재검토** | AlarmKit은 네이티브 macOS에 없음 |
| D12 | 단말 tzdb 판정을 출시 차단으로 | 차단 / 참고 | **차단(Android 실기기 4대, iOS TestFlight 1대 이상)** | 호스트 tzdb 통과가 단말을 보장하지 않음 |

---

## 출처

저장소: `AGENTS.md`, `docs/adr/0002·0003·0005·0006·0016·0025·0026·0027`, `docs/PRD-SRS.md`(개정 16), `shared/fixtures/README.md`와 JSON 19개, `shared/conformance`, `server/src/test/.../SharedConformanceTest.kt`,
`androidApp/build.gradle.kts`·`AndroidManifest.xml`·`engine/EngineHost.kt`·`net/AndroidSessionStore.kt`, `server/src/main/resources/db/migration`, `.github/workflows/ci.yaml`, `desktop-review` 브랜치 `docs/desktop-platform-review.md`.

외부(2026-12-21 검색):
- [Now in Android](https://github.com/android/nowinandroid), [Guide to app architecture](https://developer.android.com/topic/architecture), [Modularization](https://developer.android.com/topic/modularization)
- [AlarmKit](https://developer.apple.com/documentation/alarmkit), [WWDC25 230](https://developer.apple.com/videos/play/wwdc2025/230/), [AlarmKit iOS 26.2 보고](https://developer.apple.com/forums/thread/809398)
- [GitHub-hosted runners](https://docs.github.com/en/actions/reference/runners/github-hosted-runners), [macOS 26 GA](https://github.blog/changelog/2026-02-26-macos-26-is-now-generally-available-for-github-hosted-runners/)

확인하지 못한 것: AlarmManager 예약이 업데이트 뒤 사라진 컴포넌트를 가리킬 때의 동작(2.2에서 이름을 지키는 이유, R5 실기기로 확인), Room으로의 가져오기 시간(원장 크기별), GRDB·SwiftData 비교(D6).
