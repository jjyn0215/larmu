# android/ — 새 Android 앱

2026-12-21 스택 전환(ADR [0031](../docs/adr/0031-native-apps-with-per-platform-logic.md))으로 빈 프로젝트에서 새로 쓰는 Android 앱이다. 계획은 [native-migration-plan](../docs/native-migration-plan.md) 2절, 모듈 경계는 ADR [0034](../docs/adr/0034-android-app-modules.md), 울림 정책은 ADR [0016](../docs/adr/0016-android-ringing-policy.md).
옛 앱(`androidApp`, 0.2.x)과 `shared/*`는 동결이고 이 빌드는 그것들에 의존하지 않는다(의존할 길도 없다: 루트 빌드와 따로 도는 독립 Gradle 빌드).

지금 단계: **R1**(`:core:logic` 알람 로직 + `shared/fixtures` 러너, 아래 절). R0은 빈 앱, 모듈 뼈대, Hilt, Navigation Compose, 생성된 문구·토큰, CI 잡. 다음은 R2(로컬 알람).

## 명령

저장소 최상위에서(이 폴더의 wrapper를 쓴다. 루트 `./gradlew`는 루트 빌드의 Gradle이라 AGP 9.5를 못 돌린다):

```sh
android/gradlew -p android test assembleDebug     # CI android-next 잡과 같은 명령(Firebase 없음)
android/gradlew -p android :core:logic:test       # fixture 러너만(실패하면 `스위트/케이스: 무엇 기대 <x> 실제 <y>` 목록)
node ui-contract/scripts/android-res.mjs --write  # ui-contract를 고친 뒤 생성물 다시 쓰기
node ui-contract/scripts/android-res.mjs --check  # 생성물이 원본과 같은지(CI web and contract checks 잡)
```

Android SDK 위치는 `android/local.properties`의 `sdk.dir`(gitignore의 비밀 구역) 또는 환경 변수 `ANDROID_HOME`으로 준다(CI는 `ANDROID_HOME`). 컴파일에 SDK 플랫폼 `android-37.2`가 필요하다(`sdkmanager 'platforms;android-37.2'`).

## 모듈

| 모듈 | 종류 | 내용 | 의존 |
|---|---|---|---|
| `:app` | Android 앱 | `Application`(Hilt 루트), `MainActivity`, 내비게이션 그래프, 매니페스트, 서명 | 전부 |
| `:core:logic` | **순수 Kotlin/JVM** | 알람 로직과 `shared/fixtures` 러너(R1). Android SDK 없음 | kotlinx-serialization-json만(시간은 JDK `java.time`) |
| `:core:data` | Android 라이브러리 | Room, DataStore, Retrofit, 리포지토리, 옛 앱 데이터 가져오기(R2·R3·R5) | `:core:logic` |
| `:core:alarm` | Android 라이브러리 | 예약, 수신기, 울림 FGS·Activity, DE 사본, 복구(R2) | `:core:logic`, `:core:data` |
| `:core:designsystem` | Android 라이브러리 | 테마, 토큰, 공용 컴포넌트, 모든 계약 문구(`R.string.*`) | — |
| `:feature:today` | Android 라이브러리 | 오늘 화면(R0은 빈 화면: 경로·Hilt ViewModel·계약 문구) | `:core:designsystem` |

다른 `:feature:*`(편집, 함께, 기록, 설정, 시작·로그인, QR 승인)는 그 단계에서 더한다. 기능 모듈이 늘어 같은 `android {}` 설정이 반복되면 그때 `build-logic` 컨벤션 플러그인으로 묶는다.

## 알람 로직과 fixture 러너 (R1, native-migration-plan 3.3·3.4)

`:core:logic`(`app.larmu.core.logic`)은 옛 `shared/domain`을 옮기지 않고 `shared/fixtures/SPEC.md`와 fixture만 보고 새로 썼다. 패키지:
`time`(instant 표기, 벽시계 → instant), `plan`(회차 계획, UUIDv5 회차 ID), `ring`(지연 복구, 멤버 reducer, 대사), `sync`(revision·epoch, 기기 사본, 편집 CAS),
`consent`(행동별 동의, 임시 동의, 오프라인 재동의), `draft`(대기 초안, 3-way 병합), `protocol`(wire 코덱, FCM data, 수신 검사), `sound`(알람음 id), `sun`(일출·일몰, 시간대 대표 장소).

- 시간은 `kotlinx-datetime` 대신 JDK `java.time`을 쓴다. ADR 0034가 허용한 두 라이브러리 중 하나를 쓰지 않은 것이다. JVM에서는 kotlinx-datetime도 `java.time`에 맡기므로 결과(DST 공백·중복 처리 SPEC 2.4, tzdb)가 같고, Android(minSdk 29)에는 `java.time`이 기본으로 있어 예약·Room과 변환이 없다.
- 러너: `src/test/.../conformance/FixtureConformanceTest.kt`. Gradle이 저장소의 `shared/fixtures`와 매니페스트를 시스템 속성으로 넘기고 테스트 입력으로 선언한다(fixture를 고치면 다시 돈다).
  매니페스트 [`core/logic/fixture-manifest.json`](core/logic/fixture-manifest.json)이 스위트·섹션별 적용과 제외 이유를 적는다(SPEC 7.4의 단말 열, `sunTimes`·`sha1`·`stringEscaping`도 적용, `sound` `resourcePath`는 데스크톱 경로라 제외).
- 러너는 SPEC 7.1대로 fixture 목록과 매니페스트가 다르거나, 적용 섹션의 판정 수가 원소 수와 다르거나, 모르는 섹션·`event`·`op`·`kind`나 `check`·`expected`의 모르는 키가 있으면 실패한다(동결된 `shared/conformance`와 달리 모르는 키도 실패).
- 시간대 대표 장소 표(`sun`)는 빌드 때 `shared/fixtures/data/zone-coordinates.json`을 바이트 그대로 자원으로 복사한다(`zoneTable` 태스크).
- `protocol` 본문 DTO는 fixture가 판정하는 것(ALARM_UPSERT, STOP_OCCURRENCE, SYNC_FETCH_HINT, fixture에 있는 필드)만 있다. 다른 형식의 본문과 서버 계약의 나머지 필드는 R3(동기화)에서 Go 서버 계약에 맞춰 더한다.
- 단말 tzdb 판정(계획 3.4-5, 실기기 4대)은 R1 범위 밖이다(계획 3.3 "새 Android(단말)" 행).

## 문구와 토큰 (ADR [0033](../docs/adr/0033-ui-contract-platform-outputs.md))

원본은 `ui-contract/`다. `core/designsystem/src/generated/`는 `ui-contract/scripts/android-res.mjs`가 쓰고 손으로 고치지 않는다(CI가 `--check`로 대조, 생성기가 모르는 파일이 있어도 실패).

- `res/values*/strings.xml`: `strings.json`(ko/en)과 공개 언어의 `l10n/<id>.json`. en이 `values/`, 나머지는 `languages.json`의 `android` 한정자(`values-ko`, `values-ja`, 중국어는 `values-b+zh+Hans`·`b+zh+Hant`). 번역은 최신 en에서 번역한 키만 넣고 나머지는 Android가 `values/`(en)로 채운다. draft 언어는 넣지 않는다.
- 리소스 이름은 키의 `.`·`-`를 `_`로(`today.title` → `R.string.today_title`, `app.larmu.core.designsystem.R`). `{name}`은 en 문장에 처음 나오는 순서로 `%N$s`, `.one`이 있는 키는 `<plurals>`(기본 키가 `other`, `{n}`이 수량).
- `kotlin/…/token/LarmuTokens.kt`: `tokens.json`의 색·크기·간격·모서리·블러·스프링(옛 `:shared:ui`의 `LarmuTokens`와 같은 모양, 같은 값).
- `android/` 안에서 손으로 쓴 문자열이 생성된 이름과 겹치면 `--check`가 실패한다(같은 이름은 경고 없이 앱 쪽이 이긴다).

## 패키지와 서명

| 빌드 | applicationId | 서명 |
|---|---|---|
| release | `app.larmu` | 옛 앱과 같은 릴리스 키(ADR [0027](../docs/adr/0027-android-release-apk.md)): `-PlarmuKeystore=<경로>`, 기본 `~/.larmu-secrets/keystore.properties`(저장소 밖, 값은 로그에 쓰지 않음). 없으면 경고하고 서명 없이 빌드 |
| debug | `app.larmu.debug` | Android 기본 debug 키 |
| `-PlarmuNext=true` | `app.larmu.next`, debug `app.larmu.next.debug` | 위와 같음 |

버전은 0.3.0 / versionCode 100(D10). R8은 끈다(ADR 0027).
**주의:** 옛 디버그 앱(`app.larmu.debug`)이 같은 debug 키로 깔린 기기에 그냥 debug를 설치하면 옛 디버그 앱을 덮어쓴다(데이터 가져오기는 R5). 옛 앱과 나란히 쓰려면 `-PlarmuNext=true`로 빌드한다. CI가 만든 APK는 러너의 debug 키라 이 LXC에서 만든 옛 디버그 앱 위에 설치되지 않는다.

## 옛 앱 위 업데이트에 지킬 이름 (R5에서 구현, native-migration-plan 2.2)

옛 앱 `androidApp`(0.2.4) 기준 [사실, `androidApp/src/main/AndroidManifest.xml`과 소스]. AlarmManager 예약·WorkManager 작업·바로가기·알림 채널 설정은 앱 업데이트 뒤에도 남아 옛 이름을 가리키므로, 새 앱이 같은 이름으로 받거나 `MY_PACKAGE_REPLACED`에서 정리해야 한다.

| 종류 | 옛 이름 | 지금(R0) |
|---|---|---|
| Application | `app.larmu.LarmuApp` | 같은 이름 |
| 런처 Activity | `app.larmu.MainActivity`(App Links `https://larmu.app/invite`·`/pair`, `autoVerify`) | 같은 이름, App Links 없음 |
| 울림 Activity | `app.larmu.engine.AlarmActivity`(directBootAware, showWhenLocked, turnScreenOn) | 없음 |
| 수신기 | `app.larmu.engine.AlarmReceiver`(예약 트리거), `app.larmu.engine.AlarmActionReceiver`(알림 행동), `app.larmu.engine.RecoveryReceiver`(BOOT_COMPLETED, LOCKED_BOOT_COMPLETED, USER_UNLOCKED, MY_PACKAGE_REPLACED, TIME_SET, TIMEZONE_CHANGED, SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED), 모두 directBootAware | 없음 |
| 서비스 | `app.larmu.engine.AlarmRingingService`(FGS `systemExempted\|mediaPlayback`, directBootAware), `app.larmu.net.LarmuMessagingService`(FCM) | 없음 |
| 예약 PendingIntent | `AlarmReceiver`, action `app.larmu.action.ALARM_TRIGGER`, data `larmu://occurrence/<occurrenceId>`, requestCode 0, `FLAG_IMMUTABLE`(extras `kind`·`alarmId`는 식별에 안 들어감). 알림 행동은 action `app.larmu.action.ALARM_ACTION` | 없음. 같은 식별로 만들어야 옛 예약을 덮어쓰거나 취소한다 |
| WorkManager | 작업 클래스 `app.larmu.engine.ReconcileWorker`(고유 `larmu.reconcile`, 주기), `app.larmu.net.AccountSyncWorker`(`larmu.account-sync`), `app.larmu.net.ActionSendWorker`(`larmu.action-send`, `larmu.report-send`) | 없음. 클래스가 없으면 WorkManager가 그 작업을 실패시키므로 같은 이름으로 두거나 고유 이름으로 취소한다 |
| 알림 채널 | `alarm_ringing_v1`, `alarm_ringing_shown_v1`, `alarm_limited_v1`, `alarm_limited_sound_v1`, `alarm_limited_vibrate_v1` | 없음. 같은 ID를 쓴다(사용자가 바꾼 소리·중요도 유지) |
| 권한 | INTERNET, ACCESS_NETWORK_STATE, SCHEDULE_EXACT_ALARM(maxSdk 32), USE_EXACT_ALARM, USE_FULL_SCREEN_INTENT, FOREGROUND_SERVICE(+SYSTEM_EXEMPTED, MEDIA_PLAYBACK), RECEIVE_BOOT_COMPLETED, POST_NOTIFICATIONS, VIBRATE, WAKE_LOCK, CAMERA(카메라 기능 선택) | 없음. 옛 앱과 같게 시작하고 줄일 때만 바꾼다 |

가져올 저장소(R5, 지우지 않고 읽기 전용): CE `ledger.db`(SQLDelight 원장), DE `files/engine-direct-boot.json`(AtomicFile), SharedPreferences `larmu.session`(세션·설치 ID), `larmu.app_settings`, DE `larmu.prefs`, `larmu.push`, `larmu.memberships`, `larmu.devicename`, `larmu.account-sync`, `larmu.opt_outs`, `larmu.test_rings`.

## 버전 (2026-12-21 고정)

같은 날 Google Maven·Maven Central·Gradle 메타데이터에서 고른 최신 안정판(alpha·beta·rc 제외)이다. 올릴 때는 이 표와 `gradle/libs.versions.toml`을 함께 고친다.

| 항목 | 버전 | 근거·호환 |
|---|---|---|
| Gradle | 9.9.4 | 최신 안정판. AGP 9.5의 최소 Gradle은 9.6.0 |
| AGP | 9.5.3 | 최신 안정판(9.7은 alpha). JDK 17, Build Tools 36.0.0, 최대 API 37. Kotlin은 AGP 내장 Kotlin(`kotlin-android` 플러그인 없음) |
| Kotlin(KGP, Compose 컴파일러 플러그인) | 2.4.21 | 2.4.x 최신. **최신 2.5.0(2026-12-02)은 쓰지 않는다**: 2.5.0이 쓰는 클래스 메타데이터 2.5를 최신 Hilt 2.61(kotlin-metadata-jvm 2.3.21, 읽기 상한 2.4)이 읽지 못해 `:app:hiltJavaCompileDebug`가 실패했다(2026-12-21 로컬 확인, "Provided Metadata instance has version 2.5.0, while maximum supported version is 2.4.0"). Dagger가 kotlin-metadata-jvm을 올리면 2.5로 올린다. 의존성이 요구하는 `kotlin-stdlib`은 가장 높은 것이 2.4.10(`kotlinx-serialization-core-jvm:1.13.0`), 그다음 2.3.21(`hilt-android:2.61`)이고 모두 2.4.21로 해석된다(`:app:dependencyInsight`, releaseRuntimeClasspath). 2.4.21 고정이 그 요구를 충족한다. 내장 Kotlin이 루트 빌드에 올린 KGP를 쓴다 |
| KSP | 2.3.16 | 최신 안정판. 2.3.x는 Kotlin 버전과 따로 가고 KGP 2.2.10+를 요구, 2.3.16이 AGP 내장 Kotlin의 작업 의존 오류를 고쳤다 |
| Hilt(Dagger) | 2.61 | 최신 안정판. KSP로 처리 |
| AndroidX Hilt(`hilt-lifecycle-viewmodel-compose`) | 1.4.0 | 최신 안정판. `hiltViewModel()`이 이 아티팩트로 옮겨 갔다 |
| Compose BOM | 2026.12.00 | 최신. Compose 1.13.1·Material3 1.5.0. **compileSdk 37.1 이상 필요** → 37.2로 컴파일 |
| Activity Compose | 1.13.1 | 최신 안정판 |
| Navigation Compose | 2.10.2 | 최신 안정판. 타입 안전 경로(kotlinx-serialization) |
| Lifecycle | 2.11.1 | 최신 안정판(`collectAsStateWithLifecycle`, ViewModel Compose) |
| kotlinx-serialization | 1.13.0 | 최신 안정판(경로 객체) |
| JUnit | 4.13.2 | Robolectric·Compose 테스트 규칙이 JUnit 4 |
| Robolectric | 4.18.1 | 최신 안정판(4.19는 beta). SDK 37 지원 |
| SDK | min 29 / target 37 / compile 37.2 | min·target은 옛 앱과 같게(같은 기기에 업데이트). compile은 Compose 요구 |
